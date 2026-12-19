@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space

internal data class ReviewQueueItem(val id: Long, val title: String, val subtitle: String, val sourceApp: String? = null)

/** Shares the transaction list's contextual selection pattern across non-transaction review rows. */
@Composable
internal fun ReviewQueue(rows: List<ReviewQueueItem>, busy: Boolean, intro: String, empty: String,
    open: (Long) -> Unit, rowActions: (@Composable (ReviewQueueItem) -> Unit)? = null,
    actions: @Composable RowScope.(Set<Long>, () -> Unit) -> Unit) {
    var selected by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    val locked = LocalAppLocked.current
    val unverifiedPackages = LocalUnverifiedMessagingPackages.current
    LaunchedEffect(rows) { selected = selected.intersect(rows.map { it.id }.toSet()) }
    LaunchedEffect(locked) { if (locked) selected = emptySet() }
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = selected.isNotEmpty(),
        onBackCompleted = { if (!busy) selected = emptySet() })
    Column(Modifier.fillMaxSize()) {
        if (selected.isNotEmpty()) TopAppBar(title = { Text(selected.size.toString(),
            Modifier.semantics { contentDescription = "${selected.size} selected" }, maxLines = 1) },
            navigationIcon = { IconButton(enabled = !busy, onClick = { selected = emptySet() }) {
                Icon(painterResource(Res.drawable.symbol_clear), "Clear selection")
            } }, actions = {
                val allSelected = rows.all { it.id in selected }
                val selectLabel = if (allSelected) "Clear all" else "Select all"
                IconTooltip(selectLabel) { IconButton(enabled = !busy, onClick = {
                    selected = if (allSelected) emptySet() else rows.map { it.id }.toSet()
                }) {
                    Icon(painterResource(if (allSelected) Res.drawable.symbol_deselect else Res.drawable.symbol_select_all), selectLabel)
                } }
                actions(selected) { selected = emptySet() }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant))
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item { Text(intro, style = MaterialTheme.typography.bodyMedium) }
            if (rows.isEmpty()) item { Text(empty) }
            else if (selected.isEmpty()) item { TextButton(enabled = !busy && !locked,
                onClick = { selected = rows.map { it.id }.toSet() }) { Text("Select all") } }
            items(rows, key = { it.id }) { row ->
                val checked = row.id in selected
                val color by animateColorAsState(if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
                    else MaterialTheme.colorScheme.surface, label = "review-selection")
                val leading: @Composable () -> Unit = { Crossfade(checked, label = "review-avatar") {
                    if (it) Icon(painterResource(Res.drawable.symbol_check_circle), null, Modifier.size(40.dp)) else StatusMark(false)
                } }
                val toggle = { if (!busy && !locked) selected = if (checked) selected - row.id else selected + row.id }
                val unverified = row.sourceApp in unverifiedPackages
                val modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "${row.title}, ${row.subtitle}${if (unverified) ", Unverified source" else ""}"
                }
                val supporting: @Composable () -> Unit = { Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    if (unverified) UnverifiedSourceBadge(Modifier.clearAndSetSemantics {})
                    Text(row.subtitle)
                } }
                val colors = ListItemDefaults.colors(containerColor = color, selectedContainerColor = color)
                if (selected.isNotEmpty()) ListItem(checked = checked, onCheckedChange = { toggle() }, modifier = modifier,
                    colors = colors, leadingContent = leading, supportingContent = supporting, content = { Text(row.title) })
                else ListItem(onClick = { if (!busy && !locked) open(row.id) }, onLongClick = { toggle() }, onLongClickLabel = "Select for review",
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
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text("Assign account") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(note)
            ChoiceField("Account", account?.name ?: "Choose an active account", accounts.filterNot { it.archived }, label = { it.name }) { selected = it.id }
        } }, confirmButton = { TextButton(enabled = account != null && !busy && canApply, onClick = { account?.let { apply(it.id) } }) { Text(confirm) } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun ReviewDeleteDialog(count: Int, kind: String, busy: Boolean, dismiss: () -> Unit, delete: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text("Delete $count ${if (count == 1) kind else "${kind}s"}?") },
        text = { Text("This action cannot be undone.") },
        confirmButton = { TextButton(enabled = !busy, onClick = delete,
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text("Cancel") } })
}

@Composable
fun AccountReviewScreen(model: LedgerSettingsModel) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    var discardId by remember { mutableStateOf<Long?>(null) }
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) discardId = null }
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(s.drafts.map { ReviewQueueItem(it.id, it.title, "${if (s.hideAmounts) "Amount hidden" else money(it.amountMinor)} · ${it.type.name.lowercase().replaceFirstChar { c -> c.uppercase() }}" +
            (it.accountHint?.let { hint -> " · Ending $hint" } ?: ""), it.sourceApp) }, busy,
            "Long-press to select drafts. Assignment confirms income/expense drafts using Other category. Transfers and duplicates need individual review.",
            "No drafts need account assignment.", open = { model.navigate("draft/$it") }, rowActions = { row ->
                IconTooltip("Discard draft") { IconButton(enabled = !busy && !locked, onClick = { discardId = row.id }, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(Res.drawable.symbol_delete), "Discard ${row.title}", tint = MaterialTheme.colorScheme.error)
                } }
            }) { ids, clear ->
            var assigning by remember { mutableStateOf(false) }
            var deleting by remember { mutableStateOf(false) }
            IconTooltip("Assign selected drafts") { IconButton(enabled = !busy, onClick = { assigning = true }) {
                Icon(painterResource(Res.drawable.symbol_account_balance_wallet), "Assign selected drafts")
            } }
            IconTooltip("Delete selected drafts") { IconButton(enabled = !busy, onClick = { deleting = true }) {
                Icon(painterResource(Res.drawable.symbol_delete), "Delete selected drafts")
            } }
            if (assigning) {
                val count = s.drafts.count { it.id in ids && it.type != TransactionType.TRANSFER }
                ReviewAccountDialog(s.accounts, busy, "Assigns an account to $count income and expense drafts in the Other category and confirms them. Transfers are skipped. Duplicates need individual review.",
                    "Assign and confirm", { assigning = false }, canApply = count > 0) { account -> model.reviewDrafts(ids, account) { assigning = false; clear() } }
            }
            if (deleting) ReviewDeleteDialog(ids.size, "draft", busy, { deleting = false }) {
                model.reviewDrafts(ids) { deleting = false; clear() }
            }
        }
    }
    s.drafts.find { it.id == discardId }?.let { draft ->
        AlertDialog(onDismissRequest = { discardId = null }, title = { Text("Discard draft?") }, text = { Text(draft.title) },
            confirmButton = { TextButton(onClick = { model.discardDraft(draft.id); discardId = null },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Discard") } },
            dismissButton = { TextButton(onClick = { discardId = null }) { Text("Cancel") } })
    }
}

@Composable
fun BillReviewScreen(model: BillsModel) {
    val s by model.state.collectAsState()
    val busy by model.reviewBusy.collectAsState()
    val accounts by model.reviewAccounts.collectAsState()
    ReadContent(model, Modifier.fillMaxSize()) {
        ReviewQueue(s.detected.map { ReviewQueueItem(it.id, it.name, if (s.hideAmounts) "Amount hidden" else money(it.amountMinor), it.sourceApp) }, busy,
            "Long-press to select detected bills. Assigning an account leaves them in review; confirming a bill does not record a payment.",
            "No bills need review.", open = { model.navigate("bill/$it") }) { ids, clear ->
            var assigning by remember { mutableStateOf(false) }
            var deleting by remember { mutableStateOf(false) }
            IconTooltip("Confirm selected bills") { IconButton(enabled = !busy, onClick = { model.reviewBills(ids, BillReviewAction.CONFIRM, onDone = clear) }) {
                Icon(painterResource(Res.drawable.symbol_check), "Confirm selected bills")
            } }
            IconTooltip("Assign account to bills") { IconButton(enabled = !busy, onClick = { assigning = true }) {
                Icon(painterResource(Res.drawable.symbol_account_balance_wallet), "Assign account to bills")
            } }
            IconTooltip("Delete selected bills") { IconButton(enabled = !busy, onClick = { deleting = true }) {
                Icon(painterResource(Res.drawable.symbol_delete), "Delete selected bills")
            } }
            if (assigning) ReviewAccountDialog(accounts, busy, "Assign an account to ${ids.size} bills. They stay in review.", "Assign", { assigning = false }) {
                model.reviewBills(ids, BillReviewAction.ACCOUNT, it) { assigning = false; clear() }
            }
            if (deleting) ReviewDeleteDialog(ids.size, "bill", busy, { deleting = false }) {
                model.reviewBills(ids, BillReviewAction.DELETE) { deleting = false; clear() }
            }
        }
    }
}
