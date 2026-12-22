@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

internal data class ReviewQueueItem(val id: Long, val title: String, val subtitle: String, val sourceApp: String? = null)

/**
 * Shares the transaction list's contextual selection pattern across non-transaction review rows. [before] adds rows
 * above the queue that take no part in selection; a null [intro] or [empty] shows nothing.
 */
@Composable
internal fun ReviewQueue(rows: List<ReviewQueueItem>, busy: Boolean, intro: String?, empty: String?,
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
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            before()
            if (intro != null) item { Text(intro, style = MaterialTheme.typography.bodyMedium) }
            if (rows.isEmpty()) { if (empty != null) item { Text(empty) } }
            else if (selected.isEmpty()) item { TextButton(enabled = !busy && !locked,
                onClick = { selected = rows.map { it.id }.toSet() }) { Text(stringResource(Res.string.select_all)) } }
            items(rows, key = { it.id }) { row ->
                val unverifiedLabel = stringResource(Res.string.unverified_source)
                val selectForReview = stringResource(Res.string.review_select_for_review)
                val checked = row.id in selected
                val color by animateColorAsState(if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    else MaterialTheme.colorScheme.surface, label = "review-selection")
                val leading: @Composable () -> Unit = { Crossfade(checked, label = "review-avatar") {
                    if (it) Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(40.dp)) else StatusMark(false)
                } }
                val toggle = { if (!busy && !locked) selected = if (checked) selected - row.id else selected + row.id }
                val unverified = row.sourceApp in unverifiedPackages
                val modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "${row.title}, ${row.subtitle}${if (unverified) ", $unverifiedLabel" else ""}"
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
fun AccountReviewScreen(model: LedgerSettingsModel) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    var discardId by remember { mutableStateOf<Long?>(null) }
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) discardId = null }
    val amountHidden = stringResource(Res.string.amount_hidden)
    val typeLabels = TransactionType.entries.associateWith { stringResource(it.typeLabel) }
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(s.drafts.map { ReviewQueueItem(it.id, it.title, "${if (s.hideAmounts) amountHidden else money(it.amountMinor)} · ${typeLabels.getValue(it.type)}" +
            (it.accountHint?.let { hint -> " · " + stringResource(Res.string.review_ending, hint) } ?: ""), it.sourceApp) }, busy,
            stringResource(Res.string.review_drafts_intro),
            stringResource(Res.string.review_drafts_empty), open = { model.navigate("draft/$it") }, rowActions = { row ->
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
    var reviewing by rememberSaveable { mutableStateOf<Long?>(null) }
    val onlyDrafts = s.detected.isEmpty() && s.statementDrafts.isNotEmpty()
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(s.detected.map { ReviewQueueItem(it.id, it.name, if (s.hideAmounts) amountHidden else money(it.amountMinor), it.sourceApp) }, busy,
            stringResource(Res.string.bills_review_intro).takeUnless { onlyDrafts },
            stringResource(Res.string.bills_review_empty).takeUnless { onlyDrafts }, open = { model.navigate("bill/$it") },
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
