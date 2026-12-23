@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * [amount] is already masked when amounts are hidden. [at] is when the alert arrived and orders the queue by day.
 * [capture] is the notification log entry behind the row, when it still exists.
 */
internal data class ReviewQueueItem(val id: Long, val title: String, val amount: String, val at: Instant,
    val details: List<String> = emptyList(), val sourceApp: String? = null, val capture: RawCapture? = null)

private const val SNIPPET_CHARS = 200

/** The log entries [ids] point to. A log read failure only hides them, so it never blocks the review queue. */
internal fun CaptureRepository?.linkedTo(ids: Flow<Set<Long>>): Flow<Map<Long, RawCapture>> =
    if (this == null) flowOf(emptyMap())
    else combine(observeLog(), ids) { log, wanted -> log.filter { it.id in wanted }.associateBy { it.id } }
        .catch { emit(emptyMap()) }.distinctUntilChanged()

/** "Today", "Yesterday" or "Sat, Dec 20", with the year when it is not this year. */
@Composable
private fun reviewDayLabel(date: LocalDate, today: LocalDate): String {
    val shortDate = rememberLocalShortDate()
    val weekdays = stringArrayResource(Res.array.weekday_short)
    return when (date) {
        today -> stringResource(Res.string.review_today)
        today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.review_yesterday)
        // String arrays load after the first frame on some targets.
        else -> listOfNotNull(weekdays.getOrNull(date.dayOfWeek.ordinal), shortDate(date), date.year.toString().takeIf { date.year != today.year })
            .joinToString(", ")
    }
}

/**
 * Shares the transaction list's contextual selection pattern across non-transaction review rows. [before] adds rows
 * above the queue that take no part in selection; a null [intro] or [empty] shows nothing. Rows are grouped by the day
 * they arrived, newest first, and [hideAmounts] also hides notification text, which can state the amount.
 */
@Composable
internal fun ReviewQueue(rows: List<ReviewQueueItem>, busy: Boolean, intro: String?, empty: String?, appLabels: Map<String, String>, hideAmounts: Boolean,
    open: (Long) -> Unit, rowActions: (@Composable (ReviewQueueItem) -> Unit)? = null,
    before: LazyListScope.() -> Unit = {},
    actions: @Composable RowScope.(Set<Long>, () -> Unit) -> Unit) {
    var selected by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    val locked = LocalAppLocked.current
    val unverifiedPackages = LocalUnverifiedMessagingPackages.current
    LaunchedEffect(rows) { selected = selected.intersect(rows.map { it.id }.toSet()) }
    LaunchedEffect(locked) { if (locked) selected = emptySet() }
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = selected.isNotEmpty(),
        onBackCompleted = { if (!busy) selected = emptySet() })
    val zone = TimeZone.currentSystemDefault()
    val now = remember(rows) { Clock.System.now() }
    val today = now.toLocalDateTime(zone).date
    val days = remember(rows, zone) { rows.sortedByDescending { it.at }.groupBy { it.at.toLocalDateTime(zone).date }.toList() }
    val is24Hour = is24HourClock()
    val stacked = LocalDensity.current.fontScale > 1.2f
    Column(Modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) TopAppBar(title = {
            val selectedLabel = pluralStringResource(Res.plurals.selected_count, selected.size, selected.size)
            Text(selected.size.toString(), Modifier.semantics { contentDescription = selectedLabel }, maxLines = 1) },
            navigationIcon = { IconButton(enabled = !busy, onClick = { selected = emptySet() }) {
                Icon(painterResource(Res.drawable.symbol_clear), stringResource(Res.string.clear_selection))
            } }, actions = {
                val allSelected = rows.all { it.id in selected }
                val selectLabel = stringResource(if (allSelected) Res.string.clear_all else Res.string.select_all)
                IconTooltip(selectLabel) { IconButton(enabled = !busy, onClick = {
                    selected = if (allSelected) emptySet() else rows.map { it.id }.toSet()
                }) {
                    Icon(painterResource(if (allSelected) Res.drawable.symbol_deselect else Res.drawable.symbol_select_all), selectLabel)
                } }
                actions(selected) { selected = emptySet() }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = Space.lg)) {
            before()
            if (intro != null) item { Text(intro, Modifier.padding(horizontal = Space.lg), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (rows.isEmpty()) { if (empty != null) item { Text(empty, Modifier.padding(Space.lg)) } }
            else if (selected.isEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.xs, top = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                    Text(pluralStringResource(Res.plurals.review_count, rows.size, rows.size), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(enabled = !busy && !locked, onClick = { selected = rows.map { it.id }.toSet() }) { Text(stringResource(Res.string.select_all)) }
                }
            }
            days.forEach { (date, items) ->
                stickyHeader(key = "day:$date") {
                    Text(reviewDayLabel(date, today), Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                        .padding(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.xs).semantics { heading() },
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(items, key = { it.id }) { row ->
                    val unverifiedLabel = stringResource(Res.string.unverified_source)
                    val selectForReview = stringResource(Res.string.review_select_for_review)
                    val checked = row.id in selected
                    val color by animateColorAsState(if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                        else MaterialTheme.colorScheme.surface, label = "review-selection")
                    val source = row.sourceApp?.let { appLabels[it] ?: it }
                    val leading: @Composable () -> Unit = { Crossfade(checked, label = "review-avatar") {
                        if (it) Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
                        else AppIcon(row.sourceApp, source ?: row.title)
                    } }
                    val toggle = { if (!busy && !locked) selected = if (checked) selected - row.id else selected + row.id }
                    val unverified = row.sourceApp in unverifiedPackages
                    val local = row.at.toLocalDateTime(zone)
                    // A title such as "Payment from Gmail" already names the app.
                    val details = (listOfNotNull(formatTime("${local.hour}:${local.minute}", is24Hour),
                        source?.takeUnless { row.title.contains(it, ignoreCase = true) }) + row.details).joinToString(" · ")
                    val snippet = row.capture?.body?.takeUnless { hideAmounts }?.replace(Regex("\\s+"), " ")?.trim()?.take(SNIPPET_CHARS)?.ifEmpty { null }
                    val expiry = row.capture?.expiringInDays(now)?.let {
                        if (it == 0) stringResource(Res.string.review_log_expired) else pluralStringResource(Res.plurals.review_log_expiring, it, it)
                    }
                    val description = listOfNotNull(row.title, row.amount, details, unverifiedLabel.takeIf { unverified }, snippet, expiry).joinToString(", ")
                    val modifier = Modifier.fillMaxWidth().semantics { contentDescription = description }
                    val amount: @Composable () -> Unit = {
                        Text(row.amount, style = if (hideAmounts) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium.tabular(),
                            color = if (hideAmounts) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                    }
                    val supporting: @Composable () -> Unit = { Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        if (stacked) amount()
                        if (unverified) UnverifiedSourceBadge(Modifier.clearAndSetSemantics {})
                        Text(details, style = MaterialTheme.typography.bodyMedium)
                        if (snippet != null) Text(snippet, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (expiry != null) Text(expiry, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
                    } }
                    val action = rowActions.takeIf { selected.isEmpty() }
                    val trailing: (@Composable () -> Unit)? = if (stacked && action == null) null else { {
                        Column(horizontalAlignment = Alignment.End) {
                            if (!stacked) amount()
                            action?.invoke(row)
                        }
                    } }
                    val colors = ListItemDefaults.colors(containerColor = color, selectedContainerColor = color)
                    val title: @Composable () -> Unit = { Text(row.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    if (selected.isNotEmpty()) ListItem(checked = checked, onCheckedChange = { toggle() }, modifier = modifier,
                        colors = colors, leadingContent = leading, trailingContent = trailing, supportingContent = supporting, content = title)
                    else ListItem(onClick = { if (!busy && !locked) open(row.id) }, onLongClick = { toggle() }, onLongClickLabel = selectForReview,
                        modifier = modifier, colors = colors, leadingContent = leading, trailingContent = trailing,
                        supportingContent = supporting, content = title)
                }
                val supporting: @Composable () -> Unit = { Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    if (unverified) UnverifiedSourceBadge(Modifier.clearAndSetSemantics {})
                    Text(row.subtitle, style = LocalTextStyle.current.tabular())
                } }
                val colors = ListItemDefaults.colors(containerColor = color, selectedContainerColor = color)
                if (selected.isNotEmpty()) ListItem(checked = checked, onCheckedChange = { toggle() }, modifier = modifier,
                    colors = colors, leadingContent = leading, supportingContent = supporting, content = { Text(row.title) })
                else ListItem(onClick = { if (!busy && !locked) open(row.id) }, onLongClick = { toggle() }, onLongClickLabel = selectForReview,
                    modifier = modifier, colors = colors, leadingContent = leading,
                    trailingContent = rowActions?.let { action -> { action(row) } },
                    supportingContent = supporting, content = { Text(row.title) })
            }
        }
    }
}

@Composable
internal fun ReviewAccountDialog(accounts: List<Account>, busy: Boolean, note: String, confirm: String,
    dismiss: () -> Unit, canApply: Boolean = true, apply: (Long) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<Long?>(null) }
    val account = accounts.find { it.id == selected && !it.archived }
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(stringResource(Res.string.review_assign_account)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(note, style = LocalTextStyle.current.tabular())
            ChoiceField(stringResource(Res.string.account), account?.name ?: stringResource(Res.string.review_choose_active_account), accounts.filter { !it.archived && it.currency == Currencies.DEFAULT }, label = { it.name }) { selected = it.id }
        } }, confirmButton = { TextButton(enabled = account != null && !busy && canApply, onClick = { account?.let { apply(it.id) } }) { Text(confirm) } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(Res.string.cancel)) } })
}

@Composable
private fun ReviewDeleteDialog(count: Int, title: PluralStringResource, busy: Boolean, dismiss: () -> Unit, delete: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(pluralStringResource(title, count, count)) },
        text = { Text(stringResource(Res.string.review_cannot_undo)) },
        confirmButton = { TextButton(enabled = !busy, onClick = delete,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(Res.string.delete)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(Res.string.cancel)) } })
}

@Composable
fun AccountReviewScreen(model: LedgerSettingsModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    var discardId by remember { mutableStateOf<Long?>(null) }
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) discardId = null }
    val amountHidden = stringResource(Res.string.amount_hidden)
    val typeLabels = TransactionType.entries.associateWith { stringResource(it.typeLabel) }
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(s.drafts.map { ReviewQueueItem(it.id, it.title, if (s.hideAmounts) amountHidden else money(it.amountMinor), it.occurredAt,
            listOfNotNull(typeLabels.getValue(it.type), it.accountHint?.let { hint -> stringResource(Res.string.review_ending, hint) }), it.sourceApp, s.captures[it.captureId]) }, busy,
            stringResource(Res.string.review_drafts_intro),
            stringResource(Res.string.review_drafts_empty), appLabels, s.hideAmounts, open = { model.navigate("draft/$it") }, rowActions = { row ->
                IconTooltip(stringResource(Res.string.review_discard_draft)) { IconButton(enabled = !busy && !locked, onClick = { discardId = row.id }, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(Res.drawable.symbol_delete), stringResource(Res.string.review_discard_named, row.title), tint = MaterialTheme.colorScheme.error)
                } }
            }) { ids, clear ->
            var assigning by remember { mutableStateOf(false) }
            var deleting by remember { mutableStateOf(false) }
            val assignSelected = stringResource(Res.string.review_assign_selected_drafts)
            IconTooltip(assignSelected) { IconButton(enabled = !busy, onClick = { assigning = true }) {
                Icon(painterResource(Res.drawable.symbol_account_balance_wallet), assignSelected)
            } }
            val deleteSelected = stringResource(Res.string.review_delete_selected_drafts)
            IconTooltip(deleteSelected) { IconButton(enabled = !busy, onClick = { deleting = true }) {
                Icon(painterResource(Res.drawable.symbol_delete), deleteSelected)
            } }
            if (assigning) {
                val count = s.drafts.count { it.id in ids && it.type != TransactionType.TRANSFER }
                ReviewAccountDialog(s.accounts, busy, pluralStringResource(Res.plurals.review_assign_drafts_note, count, count),
                    stringResource(Res.string.review_assign_and_confirm), { assigning = false }, canApply = count > 0) { account -> model.reviewDrafts(ids, account) { assigning = false; clear() } }
            }
            if (deleting) ReviewDeleteDialog(ids.size, Res.plurals.review_delete_drafts, busy, { deleting = false }) {
                model.reviewDrafts(ids) { deleting = false; clear() }
            }
        }
    }
    s.drafts.find { it.id == discardId }?.let { draft ->
        AlertDialog(onDismissRequest = { discardId = null }, title = { Text(stringResource(Res.string.review_discard_draft_title)) }, text = { Text(draft.title) },
            confirmButton = { TextButton(onClick = { model.discardDraft(draft.id); discardId = null },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(Res.string.review_discard)) } },
            dismissButton = { TextButton(onClick = { discardId = null }) { Text(stringResource(Res.string.cancel)) } })
    }
}

@Composable
fun BillReviewScreen(model: BillsModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    val busy by model.reviewBusy.collectAsState()
    val accounts by model.reviewAccounts.collectAsState()
    val amountHidden = stringResource(Res.string.amount_hidden)
    val localDate = rememberLocalShortDate()
    var reviewing by rememberSaveable { mutableStateOf<Long?>(null) }
    val onlyDrafts = s.detected.isEmpty() && s.statementDrafts.isNotEmpty()
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(s.detected.map { ReviewQueueItem(it.id, it.name, if (s.hideAmounts) amountHidden else money(it.amountMinor), it.createdAt,
            listOf(stringResource(Res.string.statement_draft_due, localDate(it.nextDue ?: it.startsOn))), it.sourceApp, s.captures[it.captureId]) }, busy,
            stringResource(Res.string.bills_review_intro).takeUnless { onlyDrafts },
            stringResource(Res.string.bills_review_empty).takeUnless { onlyDrafts }, appLabels, s.hideAmounts, open = { model.navigate("bill/$it") },
            before = { statementDraftRows(s, appLabels) { reviewing = it } }) { ids, clear ->
            var assigning by remember { mutableStateOf(false) }
            var deleting by remember { mutableStateOf(false) }
            val confirmSelected = stringResource(Res.string.bills_confirm_selected)
            IconTooltip(confirmSelected) { IconButton(enabled = !busy, onClick = { model.reviewBills(ids, BillReviewAction.CONFIRM, onDone = clear) }) {
                Icon(painterResource(Res.drawable.symbol_check), confirmSelected)
            } }
            val assignBills = stringResource(Res.string.bills_assign_account)
            IconTooltip(assignBills) { IconButton(enabled = !busy, onClick = { assigning = true }) {
                Icon(painterResource(Res.drawable.symbol_account_balance_wallet), assignBills)
            } }
            val deleteBills = stringResource(Res.string.bills_delete_selected)
            IconTooltip(deleteBills) { IconButton(enabled = !busy, onClick = { deleting = true }) {
                Icon(painterResource(Res.drawable.symbol_delete), deleteBills)
            } }
            if (assigning) ReviewAccountDialog(accounts, busy, pluralStringResource(Res.plurals.bills_assign_note, ids.size, ids.size), stringResource(Res.string.review_assign), { assigning = false }) {
                model.reviewBills(ids, BillReviewAction.ACCOUNT, it) { assigning = false; clear() }
            }
            if (deleting) ReviewDeleteDialog(ids.size, Res.plurals.review_delete_bills, busy, { deleting = false }) {
                model.reviewBills(ids, BillReviewAction.DELETE) { deleting = false; clear() }
            }
        }
    }
    StatementDraftReview(s, model, appLabels, reviewing) { reviewing = null }
}
