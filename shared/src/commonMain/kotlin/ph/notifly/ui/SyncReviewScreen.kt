package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.ServerSync
import ph.notifly.domain.repository.SyncReviewRepository
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

/** What the rest of the app shows about versions waiting for a decision. */
internal data class SyncAttention(val incoming: Int = 0, val differences: Int = 0, val merge: Boolean = false, val reconcileIds: Set<Long> = emptySet()) {
    val any get() = incoming + differences > 0 || merge
}

internal val LocalSyncAttention = compositionLocalOf { SyncAttention() }

internal fun SyncReviewRepository.observeAttention(): Flow<SyncAttention> = combine(observeItems(), observeMerge()) { items, merge ->
    val incoming = items.count { it.kind == SyncReviewKind.NEW }
    SyncAttention(incoming, items.size - incoming, merge != null, items.mapNotNull { it.mine?.id }.toSet())
}.flowOn(Dispatchers.Default)

data class SyncReviewState(val items: List<SyncReviewItem> = emptyList(), val merge: MergePreview? = null, val accounts: List<Account> = emptyList(),
    val hideAmounts: Boolean = true)

class SyncReviewModel(private val repository: SyncReviewRepository, ledger: LedgerRepository, preferences: AppPreferences,
                      private val sync: ServerSync? = null) : ScreenModel() {
    val state = combine(repository.observeItems(), repository.observeMerge(), ledger.observeAccounts(), preferences.hideAmounts, ::SyncReviewState)
        .flowOn(Dispatchers.Default).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SyncReviewState())
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutableProblem = MutableStateFlow<String?>(null)
    /** Why the last decision was refused. */
    val problem = mutableProblem.asStateFlow()
    fun clearProblem() { mutableProblem.value = null }

    fun approve(preview: MergePreview, link: Boolean) = decide(send = true) { repository.approveMerge(preview, link) }
    fun accept(items: List<SyncReviewItem>, account: Long, to: Long? = null, onDone: () -> Unit = {}) = decide(onDone) { repository.accept(items, account, to) }
    fun ignore(items: List<SyncReviewItem>, onDone: () -> Unit = {}) = decide(onDone) { repository.discard(items) }
    fun useTheirs(item: SyncReviewItem, to: Long?, onDone: () -> Unit) = decide(onDone) { repository.useTheirs(item, to) }
    fun keepMine(item: SyncReviewItem, onDone: () -> Unit) = decide(onDone) { repository.keepMine(item) }

    private fun decide(onDone: () -> Unit = {}, send: Boolean = false, block: suspend () -> Unit) {
        if (!mutableBusy.compareAndSet(false, true)) return
        mutableProblem.value = null
        work {
            // Shown where the decision was made; a snackbar would sit behind the open dialog.
            try { block(); onDone() } catch (error: IllegalArgumentException) { mutableProblem.value = error.message }
        }.invokeOnCompletion { mutableBusy.value = false }
            .also { if (send) sendAfterApproval() }
    }

    /** Approval changes no transaction, so nothing else would start the first upload. */
    private fun sendAfterApproval() = work {
        busy.first { !it }
        if (repository.observeMerge().first() == null) sync?.sync()
    }
}

/** One Home line that opens the review; differences come first because this phone's totals may be out of date. */
@Composable
internal fun SyncAttentionLine(open: () -> Unit) {
    val attention = LocalSyncAttention.current
    if (!attention.any) return
    val text = when {
        attention.differences > 0 -> pluralStringResource(Res.plurals.sync_attention_differences, attention.differences, attention.differences)
        attention.merge -> stringResource(Res.string.sync_attention_merge)
        else -> pluralStringResource(Res.plurals.sync_attention_incoming, attention.incoming, attention.incoming)
    }
    ListItem(onClick = open, modifier = Modifier.padding(top = Space.sm).clip(MaterialTheme.shapes.large),
        leadingContent = { StatusMark(confirmed = false) },
        trailingContent = { Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null, modifier = mirroredIconModifier()) },
        content = { Text(text, style = MaterialTheme.typography.bodyMedium) })
}

@Composable
fun SyncReviewScreen(model: SyncReviewModel) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val locked = LocalAppLocked.current
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    LaunchedEffect(locked) { if (locked) openId = null }
    LaunchedEffect(openId) { model.clearProblem() }
    val hidden = stringResource(Res.string.amount_hidden)
    val typeLabels = TransactionType.entries.associateWith { stringResource(it.typeLabel) }
    val date = rememberSyncDate()
    val duplicateNote = stringResource(Res.string.sync_possible_duplicate)
    val (incoming, differences) = s.items.partition { it.kind == SyncReviewKind.NEW }
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(incoming.map { item -> item.theirs!!.let { ReviewQueueItem(item.id, it.title,
            if (s.hideAmounts) hidden else money(it.amountMinor), Instant.fromEpochMilliseconds(it.occurredAtMillis),
            listOfNotNull(typeLabels.getValue(it.type), duplicateNote.takeIf { item.possibleDuplicate != null })) } }, busy,
            intro = stringResource(Res.string.sync_incoming_intro).takeIf { incoming.isNotEmpty() },
            empty = stringResource(Res.string.sync_review_empty).takeIf { s.items.isEmpty() && s.merge == null },
            appLabels = emptyMap(), hideAmounts = s.hideAmounts,
            open = { openId = it },
            before = {
                s.merge?.let { merge -> item(key = "merge") { Column {
                    MergeCard(merge, s.hideAmounts, busy || locked) { model.approve(merge, it) }
                    ProblemText(model)
                } } }
                if (differences.isNotEmpty()) {
                    item(key = "differences") { Column {
                        SectionHeader(stringResource(Res.string.sync_needs_reconciliation), topPadding = 0.dp)
                        Text(stringResource(Res.string.sync_differences_intro), style = MaterialTheme.typography.bodyMedium)
                    } }
                    items(differences, key = { "difference-${it.id}" }) { item ->
                        ListItem(onClick = { if (!busy && !locked) openId = item.id }, modifier = Modifier.fillMaxWidth(),
                            leadingContent = { StatusMark(false) },
                            supportingContent = { Text(kindText(item.kind)) },
                            content = { Text(item.mine?.title ?: item.theirs?.title ?: stringResource(Res.string.sync_unreadable_title)) })
                    }
                    if (incoming.isNotEmpty()) item(key = "incoming") { SectionHeader(stringResource(Res.string.sync_incoming_title)) }
                }
            }) { ids, clear ->
            val chosen = incoming.filter { it.id in ids }
            var assigning by remember { mutableStateOf(false) }
            var ignoring by remember { mutableStateOf(false) }
            val add = stringResource(Res.string.sync_add_selected)
            IconTooltip(add) { IconButton(enabled = !busy, onClick = { model.clearProblem(); assigning = true }) {
                Icon(painterResource(Res.drawable.symbol_account_balance_wallet), add)
            } }
            val ignore = stringResource(Res.string.sync_ignore_selected)
            IconTooltip(ignore) { IconButton(enabled = !busy, onClick = { model.clearProblem(); ignoring = true }) {
                Icon(painterResource(Res.drawable.symbol_visibility_off), ignore)
            } }
            if (assigning) {
                val rows = chosen.filter { it.theirs!!.type != TransactionType.TRANSFER }
                val problem by model.problem.collectAsState()
                ReviewAccountDialog(s.accounts, busy, listOfNotNull(problem, bulkNote(rows.mapNotNull { it.theirs }, chosen.size - rows.size, s.hideAmounts, date)).joinToString("\n"),
                    stringResource(Res.string.sync_add), { assigning = false }, canApply = rows.isNotEmpty()) { account ->
                    model.accept(rows, account) { assigning = false; clear() }
                }
            }
            if (ignoring) IgnoreDialog(chosen.size, busy, model, { ignoring = false }) { model.ignore(chosen) { ignoring = false; clear() } }
        }
    }
    // Keyed by revision: a newer version from the server replaces what the dialog was deciding about.
    s.items.find { it.id == openId }?.let { item -> key(item.id, item.revision) {
        if (item.kind == SyncReviewKind.NEW) IncomingDialog(item, s, busy, date, model) { openId = null }
        else DifferenceDialog(item, s, busy, date, model) { openId = null }
    } }
}

@Composable
private fun rememberSyncDate(): (Long) -> String {
    val short = rememberLocalShortDate()
    return remember(short) { { millis -> Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault()).date.let { "${short(it)}, ${it.year}" } } }
}

@Composable
private fun bulkNote(rows: List<SyncContent>, transfers: Int, hide: Boolean, date: (Long) -> String): String {
    val parts = mutableListOf(pluralStringResource(Res.plurals.sync_add_note, rows.size, rows.size))
    if (rows.isNotEmpty()) {
        parts += stringResource(Res.string.sync_date_range, date(rows.minOf { it.occurredAtMillis }), date(rows.maxOf { it.occurredAtMillis }))
        listOf(TransactionType.INCOME to Res.string.sync_total_income, TransactionType.EXPENSE to Res.string.sync_total_expense).forEach { (type, label) ->
            val matching = rows.filter { it.type == type }
            if (matching.isNotEmpty()) parts += stringResource(label, totalText(exactTotal(matching.map { it.amountMinor }), hide))
        }
    }
    if (transfers > 0) parts += pluralStringResource(Res.plurals.sync_transfers_skipped, transfers, transfers)
    return parts.joinToString("\n")
}

/** Null when the sum does not fit; it is never approximated. */
internal fun exactTotal(amounts: List<Long>): Long? = amounts.fold(0L as Long?) { sum, amount -> sum?.takeIf { it <= Long.MAX_VALUE - amount }?.plus(amount) }

@Composable
private fun totalText(minor: Long?, hide: Boolean) = when {
    hide -> stringResource(Res.string.amount_hidden)
    minor == null -> stringResource(Res.string.review_total_overflow)
    else -> money(minor)
}

@Composable
private fun kindText(kind: SyncReviewKind) = stringResource(when (kind) {
    SyncReviewKind.NEW -> Res.string.sync_kind_new
    SyncReviewKind.CHANGED -> Res.string.sync_kind_changed
    SyncReviewKind.DELETED -> Res.string.sync_kind_deleted
    SyncReviewKind.BOTH_CHANGED -> Res.string.sync_kind_both_changed
    SyncReviewKind.CHANGED_HERE_DELETED_THERE -> Res.string.sync_kind_changed_here_deleted_there
    SyncReviewKind.DELETED_HERE_CHANGED_THERE -> Res.string.sync_kind_deleted_here_changed_there
    SyncReviewKind.INVALID -> Res.string.sync_kind_invalid
})

@Composable
private fun MergeCard(merge: MergePreview, hide: Boolean, busy: Boolean, approve: (Boolean) -> Unit) {
    val date = rememberSyncDate()
    var link by rememberSaveable { mutableStateOf(true) }
    val outcome = merge.separate?.takeIf { !link } ?: merge
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(Res.string.sync_merge_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(Res.string.sync_merge_body), style = MaterialTheme.typography.bodyMedium)
            Text(pluralStringResource(Res.plurals.sync_merge_uploads, outcome.uploads, outcome.uploads))
            outcome.firstMillis?.let { first ->
                Text(stringResource(Res.string.sync_date_range, date(first), date(outcome.lastMillis ?: first)))
                Text(stringResource(Res.string.sync_total_income, totalText(outcome.inMinor, hide)), style = LocalTextStyle.current.tabular())
                Text(stringResource(Res.string.sync_total_expense, totalText(outcome.outMinor, hide)), style = LocalTextStyle.current.tabular())
            }
            if (merge.deletions > 0) Text(pluralStringResource(Res.plurals.sync_merge_deletions, merge.deletions, merge.deletions))
            Text(pluralStringResource(Res.plurals.sync_merge_incoming, outcome.incoming, outcome.incoming))
            if (merge.conflicts > 0) Text(pluralStringResource(Res.plurals.sync_attention_differences, merge.conflicts, merge.conflicts))
            if (merge.matches > 0) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(link, enabled = !busy, role = Role.Checkbox) { link = it },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Checkbox(link, null, enabled = !busy)
                Text(pluralStringResource(Res.plurals.sync_merge_matches, merge.matches, merge.matches), Modifier.weight(1f))
            }
            Button(enabled = !busy, onClick = { approve(link) }) { Text(stringResource(Res.string.sync_merge_start)) }
        }
    }
}

@Composable
private fun IgnoreDialog(count: Int, busy: Boolean, model: SyncReviewModel, dismiss: () -> Unit, ignore: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(pluralStringResource(Res.plurals.sync_ignore_title, count, count)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { Text(stringResource(Res.string.sync_ignore_body)); ProblemText(model) } },
        confirmButton = { TextButton(enabled = !busy, onClick = ignore) { Text(stringResource(Res.string.sync_ignore)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(Res.string.cancel)) } })
}

private fun choices(accounts: List<Account>, except: Long? = null) = accounts.filter { !it.archived && it.currency == Currencies.DEFAULT && it.id != except }

@Composable
private fun IncomingDialog(item: SyncReviewItem, s: SyncReviewState, busy: Boolean, date: (Long) -> String, model: SyncReviewModel, dismiss: () -> Unit) {
    val theirs = item.theirs ?: return
    val transfer = theirs.type == TransactionType.TRANSFER
    var from by rememberSaveable { mutableStateOf<Long?>(null) }
    var to by rememberSaveable { mutableStateOf<Long?>(null) }
    var ignoring by rememberSaveable { mutableStateOf(false) }
    if (ignoring) return IgnoreDialog(1, busy, model, { ignoring = false }) { model.ignore(listOf(item), dismiss) }
    val account = choices(s.accounts).find { it.id == from }
    val ready = account != null && (!transfer || choices(s.accounts, from).any { it.id == to })
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(theirs.title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(listOfNotNull(if (s.hideAmounts) stringResource(Res.string.amount_hidden) else money(theirs.amountMinor),
                stringResource(theirs.type.typeLabel), theirs.category.takeUnless { transfer }, date(theirs.occurredAtMillis)).joinToString(" · "), style = LocalTextStyle.current.tabular())
            if (theirs.feeMinor > 0) Text("${stringResource(Res.string.sync_field_fee)}: ${if (s.hideAmounts) stringResource(Res.string.amount_hidden) else money(theirs.feeMinor)}", style = LocalTextStyle.current.tabular())
            item.possibleDuplicate?.let { Text(stringResource(Res.string.sync_duplicate_named, it), color = MaterialTheme.colorScheme.tertiary) }
            AccountPicker(stringResource(if (transfer) Res.string.sync_from_account else Res.string.account), from, choices(s.accounts)) { from = it }
            if (transfer) AccountPicker(stringResource(Res.string.sync_to_account), to, choices(s.accounts, from)) { to = it }
            ProblemText(model)
        } },
        confirmButton = { TextButton(enabled = ready && !busy, onClick = { model.accept(listOf(item), account!!.id, to.takeIf { transfer }, dismiss) }) {
            Text(stringResource(Res.string.sync_add)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = { model.clearProblem(); ignoring = true }) { Text(stringResource(Res.string.sync_ignore)) } })
}

@Composable
private fun DifferenceDialog(item: SyncReviewItem, s: SyncReviewState, busy: Boolean, date: (Long) -> String, model: SyncReviewModel, dismiss: () -> Unit) {
    val theirs = item.theirs
    val mine = item.mine
    val deletedThere = item.kind == SyncReviewKind.DELETED || item.kind == SyncReviewKind.CHANGED_HERE_DELETED_THERE
    val needsAccount = mine != null && mine.type != TransactionType.TRANSFER && theirs?.type == TransactionType.TRANSFER
    var to by rememberSaveable { mutableStateOf<Long?>(null) }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() },
        title = { Text(mine?.title ?: theirs?.title ?: stringResource(Res.string.sync_unreadable_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(kindText(item.kind))
            item.reason?.let { Text(it) }
            if (mine != null && theirs != null) Differences(mine, theirs, s.hideAmounts, date)
            else (theirs?.let { listOf(it.amountMinor, it.type, it.occurredAtMillis) } ?: mine?.let { listOf(it.amountMinor, it.type, it.occurredAt.toEpochMilliseconds()) })
                ?.let { (amount, type, time) -> Text(listOf(if (s.hideAmounts) stringResource(Res.string.amount_hidden) else money(amount as Long),
                    stringResource((type as TransactionType).typeLabel), date(time as Long)).joinToString(" · "), style = LocalTextStyle.current.tabular()) }
            if (needsAccount) AccountPicker(stringResource(Res.string.sync_to_account), to, choices(s.accounts, mine.accountId)) { to = it }
            Text(stringResource(when {
                item.kind == SyncReviewKind.DELETED_HERE_CHANGED_THERE -> Res.string.sync_choice_deleted_here
                item.kind == SyncReviewKind.INVALID -> if (mine != null) Res.string.sync_choice_invalid else Res.string.sync_ignore_body
                deletedThere -> Res.string.sync_choice_deleted_there
                else -> Res.string.sync_choice_versions
            }), style = MaterialTheme.typography.bodySmall)
            ProblemText(model)
            // Stacked full-width: the two outcomes are equal choices with labels too long to share a row.
            if (item.kind != SyncReviewKind.INVALID) OutlinedButton(enabled = !busy && (!needsAccount || to != null), modifier = Modifier.fillMaxWidth(),
                onClick = { model.useTheirs(item, to.takeIf { needsAccount }, dismiss) },
                colors = if (deletedThere) ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error) else ButtonDefaults.outlinedButtonColors()) {
                Text(stringResource(when {
                    deletedThere -> Res.string.sync_delete_here
                    item.kind == SyncReviewKind.DELETED_HERE_CHANGED_THERE -> Res.string.sync_bring_back
                    else -> Res.string.sync_use_theirs
                }))
            }
            if (item.kind == SyncReviewKind.INVALID && mine == null) OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(),
                onClick = { model.ignore(listOf(item), dismiss) }) { Text(stringResource(Res.string.sync_ignore)) }
            else OutlinedButton(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = { model.keepMine(item, dismiss) }) {
                Text(stringResource(if (item.kind == SyncReviewKind.DELETED_HERE_CHANGED_THERE) Res.string.sync_delete_everywhere else Res.string.sync_keep_mine))
            }
        } },
        confirmButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(Res.string.sync_decide_later)) } })
}

@Composable
private fun ProblemText(model: SyncReviewModel) {
    val problem by model.problem.collectAsState()
    problem?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error) }
}

/** Lists only the fields that differ, this phone first. */
@Composable
private fun Differences(mine: Transaction, theirs: SyncContent, hide: Boolean, date: (Long) -> String) {
    val hidden = stringResource(Res.string.amount_hidden)
    val mineAt = mine.occurredAt.toEpochMilliseconds()
    val sameDay = date(mineAt) == date(theirs.occurredAtMillis)
    fun time(millis: Long) = date(millis) + if (sameDay) Instant.fromEpochMilliseconds(millis).toLocalDateTime(TimeZone.currentSystemDefault()).time
        .let { " ${it.hour.toString().padStart(2, '0')}:${it.minute.toString().padStart(2, '0')}:${it.second.toString().padStart(2, '0')}" } else ""
    listOf(
        Triple(stringResource(Res.string.sync_field_title), mine.title, theirs.title),
        Triple(stringResource(Res.string.sync_field_amount), if (hide) hidden else money(mine.amountMinor), if (hide) hidden else money(theirs.amountMinor))
            .takeIf { mine.amountMinor != theirs.amountMinor },
        Triple(stringResource(Res.string.sync_field_fee), if (hide) hidden else money(mine.feeMinor), if (hide) hidden else money(theirs.feeMinor))
            .takeIf { mine.feeMinor != theirs.feeMinor },
        Triple(stringResource(Res.string.sync_field_type), stringResource(mine.type.typeLabel), stringResource(theirs.type.typeLabel)),
        Triple(stringResource(Res.string.category), mine.category, theirs.category).takeUnless { mine.type == TransactionType.TRANSFER && theirs.type == mine.type },
        Triple(stringResource(Res.string.sync_field_date), time(mineAt), time(theirs.occurredAtMillis)).takeIf { mineAt != theirs.occurredAtMillis },
    ).filterNotNull().filter { (_, here, there) -> here.trim() != there.trim() || here == hidden }
        .forEach { (label, here, there) ->
            val hereText = stringResource(Res.string.sync_this_phone, here)
            val thereText = stringResource(Res.string.sync_other_device, there)
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(hereText, style = LocalTextStyle.current.tabular())
                Text(thereText, style = LocalTextStyle.current.tabular())
            }
        }
}
