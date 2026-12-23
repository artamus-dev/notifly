@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.*
import notifly.shared.generated.resources.Res
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular

/**
 * A pull-up sheet with [account]'s balance and its transactions, newest first. It opens part-way showing the most
 * recent rows; dragging it up or scrolling the list expands it to full height and keeps scrolling through history.
 * [rows] is every transaction in display order; the sheet keeps those that touch this account.
 */
@Composable
internal fun AccountSheet(account: AccountBalance, rows: List<Transaction>, accountNames: Map<Long, String>,
                          hidden: Boolean, loaded: Boolean, split: CardDebtSplit? = null,
                          statements: List<StatementStatus> = emptyList(), unbilledMinor: Long = 0, today: LocalDate? = null,
                          estimateOn: (LocalDate) -> Long? = { null }, saveStatement: (CardStatement, done: (saved: Boolean) -> Unit) -> Unit = { _, done -> done(false) },
                          deleteStatement: (CardStatement) -> Unit = {}, payCard: ((amountMinor: Long?) -> Unit)? = null, dismiss: () -> Unit, open: (Transaction) -> Unit,
                          confirm: (Transaction) -> Unit, details: () -> Unit,
                          batchBusy: Boolean = false, deleteReview: (Set<Long>, () -> Unit) -> Unit,
                          adjust: (targetMinor: Long, record: Boolean) -> Unit, reset: () -> Unit,
                          reconcile: (() -> Unit)? = null) {
    val history = remember(account, rows) { accountHistory(account, rows) }
    val trend = remember(account, rows, today) {
        today?.let { accountTrend(account, rows, it, TimeZone.currentSystemDefault()) }.orEmpty()
    }
    val pending = history.filterIsInstance<AccountHistoryItem.Row>().map { it.transaction }
        .filter { it.status == TransactionStatus.NEEDS_REVIEW }
    var selectedIds by rememberSaveable(account.account.id, stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    val selected = selectedIds.intersect(pending.map { it.id }.toSet())
    val selecting = selected.isNotEmpty()
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(pending) { selectedIds = selected; if (!selecting) deleting = false }
    var adjusting by rememberSaveable(account.account.id) { mutableStateOf(false) }
    val card = account.account.type == AccountType.CARD
    val currentSelecting by rememberUpdatedState(selecting)
    val sheetState = rememberModalBottomSheetState(confirmValueChange = remember {
        { value -> value != SheetValue.Hidden || !currentSelecting }
    })
    FoldAwareBottomSheet(onDismissRequest = { if (selecting) selectedIds = emptySet() else dismiss() }, sheetState = sheetState) {
        ReorderBackHandler(selecting) { selectedIds = emptySet() }
        if (selecting) TopAppBar(
            title = { Text(selected.size.toString(), Modifier.semantics { contentDescription = "${selected.size} transactions selected" }) },
            navigationIcon = { IconTooltip("Cancel selection") { IconButton(onClick = { selectedIds = emptySet() }) {
                Icon(painterResource(Res.drawable.symbol_clear), "Cancel selection")
            } } },
            actions = {
                val allSelected = selected.size == pending.size
                val label = if (allSelected) "Clear all" else "Select all"
                IconTooltip(label) { IconButton(onClick = { selectedIds = if (allSelected) emptySet() else pending.map { it.id }.toSet() }) {
                    Icon(painterResource(if (allSelected) Res.drawable.symbol_deselect else Res.drawable.symbol_select_all), label)
                } }
                IconTooltip("Delete selected transactions") { IconButton(onClick = { deleting = true }, enabled = !batchBusy) {
                    Icon(painterResource(Res.drawable.symbol_delete), "Delete selected transactions", tint = MaterialTheme.colorScheme.error)
                } }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        )
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = Space.lg, end = Space.lg, bottom = Space.xl)) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                        AppIcon(account.account.linkedApps.minOrNull().orEmpty(), account.account.name)
                        Column(Modifier.weight(1f)) {
                            Text(account.account.name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(if (card) "Debt owed" else "Balance", account.account.cardType?.takeIf { it.isNotBlank() },
                                account.account.lastFour?.let { "Ending $it" }, "Archived".takeIf { account.account.archived }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!selecting) UndoAction()
                    }
                    AnimatedMoney(account.estimate, hidden, "sheet-${account.account.id}", loaded,
                        style = MaterialTheme.typography.headlineMedium.tabular(), modifier = Modifier.padding(top = Space.sm),
                        currency = account.account.currency)
                    Text(account.manual?.let { "${if (card) "Debt" else "Balance"} set ${shortDate(it.setAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)}, plus confirmed transactions since" }
                        ?: "Estimated from confirmed transactions",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AccountTrend(trend, card, hidden, account.account.currency)
                    split?.takeIf { statements.none { s -> s.current } }?.let { CardDebtBreakdown(it, account.creditUtilizationPercent, hidden) }
                    if (account.account.excludedFromBalance) Text("Locked · not counted in your Home balance",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (card && payCard != null) FilledTonalButton(onClick = {
                            val stillDue = statements.firstOrNull { it.current }?.stillDueMinor ?: 0L
                            payCard(stillDue.takeIf { it > 0 } ?: (account.estimate - unbilledMinor).takeIf { it > 0 })
                        }) { Text("Pay card") }
                        FilledTonalButton(onClick = { adjusting = true }) { Text("Adjust balance") }
                        OutlinedButton(onClick = details) { Text(if (card) "Edit account & limit" else "Edit account") }
                    }
                    if (reconcile != null) Button(onClick = reconcile, modifier = Modifier.fillMaxWidth()) { Text("Compare with statement") }
                }
            }
            if (card && today != null) item(key = "statement") {
                CardStatementSection(account, statements, unbilledMinor, today, hidden, estimateOn, saveStatement, deleteStatement)
            }
            item(key = "heading") { SectionHeader("Transactions", topPadding = Space.lg) }
            if (history.none { it is AccountHistoryItem.Row }) item(key = "empty") {
                Text("No transactions in this account yet.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(Space.xs))
            }
            items(history, key = { item -> when (item) {
                is AccountHistoryItem.Row -> "t:${item.transaction.id}"
                is AccountHistoryItem.BalanceSet -> "set"
            } }) { item ->
                when (item) {
                    is AccountHistoryItem.Row -> {
                        val t = item.transaction
                        AccountHistoryRow(item, account.account, accountNames, hidden,
                            { if (!selecting) open(t) }, { if (!selecting) confirm(t) },
                            selecting = selecting, selected = t.id in selected,
                            select = { if (t.status == TransactionStatus.NEEDS_REVIEW) selectedIds =
                                if (t.id in selected) selected - t.id else selected + t.id })
                    }
                    is AccountHistoryItem.BalanceSet -> BalanceSetRow(item, card, hidden, account.account.currency)
                }
            }
        }
        if (deleting && selecting) AlertDialog(
            onDismissRequest = { deleting = false }, title = { Text("Delete ${transactionCount(selected.size)}?") },
            text = { Text("You can undo this until you leave Home.") },
            confirmButton = { TextButton(enabled = !batchBusy,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                onClick = { deleteReview(selected) { selectedIds = emptySet() }; deleting = false }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
    if (adjusting) AdjustBalanceDialog(account, hidden, dismiss = { adjusting = false },
        reset = { reset(); adjusting = false }) { target, record -> adjust(target, record); adjusting = false }
}

/**
 * Splits the debt of a card without a current statement into installments not billed yet and the rest. The rest is
 * not the statement balance, so it also holds anything charged since the last one.
 */
@Composable
private fun CardDebtBreakdown(split: CardDebtSplit, utilization: Int?, hidden: Boolean) {
    Column(Modifier.padding(top = Space.sm)) {
        Fact("Billed so far", money(split.billedMinor), true, hidden)
        Fact("Unbilled installments", money(split.unbilledMinor), true, hidden)
        Text("Billed so far includes charges since your last statement, so it may be more than the statement asks for." +
            if (utilization != null) " Utilization counts the whole debt." else "",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Space.xs))
    }
}

/** One row of an account's history: money in or out of this account, and its running balance when it counts. */
@Composable
private fun AccountHistoryRow(item: AccountHistoryItem.Row, account: Account, accountNames: Map<Long, String>,
                              hidden: Boolean, open: () -> Unit, confirm: () -> Unit,
                              selecting: Boolean, selected: Boolean, select: () -> Unit) {
    val t = item.transaction
    val pending = t.status == TransactionStatus.NEEDS_REVIEW
    val date = shortDate(t.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)
    val detail = when {
        t.type != TransactionType.TRANSFER -> t.category
        t.toAccountId == account.id -> "From ${accountNames[t.accountId].orEmpty()}"
        else -> "To ${t.toAccountId?.let(accountNames::get).orEmpty()}" + if (t.feeMinor > 0 && !hidden) " · incl. ${money(t.feeMinor, account.currency)} fee" else ""
    }
    val status = when {
        t.status == TransactionStatus.DUPLICATE -> "Duplicate · not counted"
        pending -> "Needs review · not counted"
        item.balanceAfter == null -> "Before set balance · not counted"
        else -> null
    }
    val signed = (if (item.movement > 0) "+" else if (item.movement < 0) "−" else "") + money(kotlin.math.abs(item.movement), account.currency)
    val afterLabel = if (account.type == AccountType.CARD) "debt" else "balance"
    val description = listOfNotNull(t.title, if (hidden) "Amount hidden" else signed, detail, date, status,
        item.balanceAfter?.let { if (hidden) null else "$afterLabel after ${money(it, account.currency)}" }).joinToString(", ")
    val container by animateColorAsState(if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f)
        else MaterialTheme.colorScheme.surfaceContainerLow, label = "selection")
    val colors = ListItemDefaults.colors(containerColor = container, selectedContainerColor = container)
    val leading: @Composable () -> Unit = {
        Crossfade(selected, label = "avatar") { checked ->
            if (checked) Icon(painterResource(Res.drawable.symbol_check_circle), null,
                Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            else Icon(painterResource(when {
                t.type == TransactionType.TRANSFER -> Res.drawable.symbol_swap_horiz
                item.movement >= 0 -> Res.drawable.symbol_south_west
                else -> Res.drawable.symbol_north_east
            }), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    val supporting: @Composable () -> Unit = {
            Text(listOfNotNull(detail.takeIf { it.isNotBlank() }, date, status).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (status != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics {})
    }
    val trailing: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(signed, style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden).clearAndSetSemantics {},
                        color = when {
                            item.movement > 0 -> MaterialTheme.accents.income
                            item.movement < 0 -> MaterialTheme.accents.expense
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        })
                    item.balanceAfter?.let {
                        Text(money(it, account.currency), style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden).clearAndSetSemantics {})
                    }
                }
                if (pending && !selecting) IconTooltip("Confirm ${t.title}") {
                    IconButton(onClick = confirm, modifier = Modifier.semantics { contentDescription = "Confirm ${t.title}" }) {
                        StatusMark(confirmed = false)
                    }
                } else if (pending) Spacer(Modifier.size(48.dp))
            }
    }
    val content: @Composable () -> Unit = { Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.clearAndSetSemantics {}) }
    val modifier = Modifier.semantics { contentDescription = description }
    if (selecting && pending) ListItem(checked = selected, onCheckedChange = { select() }, modifier = modifier, colors = colors,
        leadingContent = leading, supportingContent = supporting, trailingContent = trailing, content = content)
    else ListItem(onClick = open, onLongClick = if (pending) select else null, onLongClickLabel = "Select transaction",
        modifier = modifier, colors = colors, leadingContent = leading, supportingContent = supporting,
        trailingContent = trailing, content = content)
}

/** Marks where the balance was set; rows below it are kept for reference but no longer move the estimate. */
@Composable
private fun BalanceSetRow(item: AccountHistoryItem.BalanceSet, card: Boolean, hidden: Boolean, currency: String) {
    val date = shortDate(item.at.toLocalDateTime(TimeZone.currentSystemDefault()).date)
    val label = if (card) "Debt set" else "Balance set"
    ListItem(modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label $date" + if (hidden) "" else ", ${money(item.balanceMinor, currency)}" },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        leadingContent = { Icon(painterResource(Res.drawable.symbol_account_balance), null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer) },
        supportingContent = { Text("$date · earlier rows don't count", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer) },
        trailingContent = { Text(money(item.balanceMinor, currency), style = MaterialTheme.typography.titleSmall.tabular(),
            color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = hiddenMoneyModifier(hidden)) },
        content = { Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer) })
}

/**
 * Takes a signed target balance (debt for cards) and how to apply it: set it outright, leaving income and spending
 * alone, or record the difference as a transaction that counts toward them. Starts blank while amounts are hidden.
 * Archived accounts can only be set, since new transactions need an active account. [reset] clears a set balance.
 */
@Composable
internal fun AdjustBalanceDialog(account: AccountBalance, hidden: Boolean, dismiss: () -> Unit, reset: () -> Unit,
                                 save: (targetMinor: Long, record: Boolean) -> Unit) {
    var text by rememberSaveable { mutableStateOf(if (hidden) "" else amountText(account.estimate, account.account.currency)) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val canRecord = !account.account.archived
    var record by rememberSaveable { mutableStateOf(false) }
    val card = account.account.type == AccountType.CARD
    val target = run {
        // parseAmountMinor rejects zero and negatives, both real balances here.
        val magnitude = text.trim().removePrefix("-")
        val minor = parseFeeMinor(magnitude, account.account.currency)
        minor?.let { if (text.trim().startsWith("-")) -it else it }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Adjust ${account.account.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Enter what the app shows now.")
                MoneyField(
                    value = text, onValueChange = { text = it; invalid = false },
                    label = { Text(if (card) "Debt owed" else "Balance") }, signed = true, currency = account.account.currency, isError = invalid,
                    supportingText = when {
                        invalid -> { { Text(Currencies.digits(account.account.currency).let { if (it == 0) "Enter a whole amount." else "Enter an amount with at most $it decimal places." }) } }
                        hidden || target == null -> null
                        else -> { { Text("Change: ${(if (target >= account.estimate) "+" else "−") + money(kotlin.math.abs(target - account.estimate), account.account.currency)}" +
                            if (card) " debt" else "") } }
                    },
                )
                Column(Modifier.selectableGroup()) {
                    AdjustOption(selected = !record, enabled = true, title = "Set balance only",
                        body = "Start from this ${if (card) "debt" else "balance"}. Earlier transactions stop moving it, and income and spending totals don't change.") { record = false }
                    AdjustOption(selected = record, enabled = canRecord, title = "Record as a transaction",
                        body = if (canRecord) "Add the difference as a confirmed “$BALANCE_ADJUSTMENT”. It shows in history and counts toward income or spending."
                            else "Unarchive the account to record transactions in it.") { record = true }
                }
            }
        },
        confirmButton = { TextButton(onClick = {
            if (target == null) invalid = true else save(target, record && canRecord)
        }) { Text("Save") } },
        dismissButton = {
            Row {
                if (account.manual != null) TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = reset) { Text("Reset") }
                TextButton(onClick = dismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun AdjustOption(selected: Boolean, enabled: Boolean, title: String, body: String, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = select)
        .padding(vertical = Space.xs), verticalAlignment = Alignment.Top) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.padding(top = 2.dp, end = Space.sm))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
