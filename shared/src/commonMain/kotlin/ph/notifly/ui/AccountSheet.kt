@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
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
                          hidden: Boolean, loaded: Boolean, split: CardDebtSplit? = null, dismiss: () -> Unit, open: (Transaction) -> Unit,
                          confirm: (Transaction) -> Unit, details: () -> Unit,
                          adjust: (targetMinor: Long, record: Boolean) -> Unit, reset: () -> Unit) {
    val history = remember(account, rows) { accountHistory(account, rows) }
    var adjusting by rememberSaveable(account.account.id) { mutableStateOf(false) }
    val card = account.account.type == AccountType.CARD
    FoldAwareBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState()) {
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
                    }
                    AnimatedMoney(account.estimate, hidden, "sheet-${account.account.id}", loaded,
                        style = MaterialTheme.typography.headlineMedium.tabular(), modifier = Modifier.padding(top = Space.sm))
                    Text(account.manual?.let { "${if (card) "Debt" else "Balance"} set ${shortDate(it.setAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)}, plus confirmed transactions since" }
                        ?: "Estimated from confirmed transactions",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    split?.let { CardDebtBreakdown(it, account.creditUtilizationPercent, hidden) }
                    if (account.account.excludedFromBalance) Text("Locked · not counted in your Home balance",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        FilledTonalButton(onClick = { adjusting = true }) { Text("Adjust balance") }
                        OutlinedButton(onClick = details) { Text(if (card) "Edit account & limit" else "Edit account") }
                    }
                }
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
                    is AccountHistoryItem.Row -> AccountHistoryRow(item, account.account, accountNames, hidden,
                        { open(item.transaction) }, { confirm(item.transaction) })
                    is AccountHistoryItem.BalanceSet -> BalanceSetRow(item, card, hidden)
                }
            }
        }
    }
    if (adjusting) AdjustBalanceDialog(account, hidden, dismiss = { adjusting = false },
        reset = { reset(); adjusting = false }) { target, record -> adjust(target, record); adjusting = false }
}

/**
 * Splits a card's debt into installments not billed yet and the rest. The rest is not the statement balance:
 * the app keeps no statements, so it also holds anything charged since the last one.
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
                              hidden: Boolean, open: () -> Unit, confirm: () -> Unit) {
    val t = item.transaction
    val pending = t.status == TransactionStatus.NEEDS_REVIEW
    val date = shortDate(t.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)
    val detail = when {
        t.type != TransactionType.TRANSFER -> t.category
        t.toAccountId == account.id -> "From ${accountNames[t.accountId].orEmpty()}"
        else -> "To ${t.toAccountId?.let(accountNames::get).orEmpty()}" + if (t.feeMinor > 0 && !hidden) " · incl. ${money(t.feeMinor)} fee" else ""
    }
    val status = when {
        pending -> "Needs review · not counted"
        item.balanceAfter == null -> "Before set balance · not counted"
        else -> null
    }
    val signed = (if (item.movement > 0) "+" else if (item.movement < 0) "−" else "") + money(kotlin.math.abs(item.movement))
    val afterLabel = if (account.type == AccountType.CARD) "debt" else "balance"
    val description = listOfNotNull(t.title, if (hidden) "Amount hidden" else signed, detail, date, status,
        item.balanceAfter?.let { if (hidden) null else "$afterLabel after ${money(it)}" }).joinToString(", ")
    ListItem(onClick = open, modifier = Modifier.semantics { contentDescription = description },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        leadingContent = {
            Icon(painterResource(when {
                t.type == TransactionType.TRANSFER -> Res.drawable.symbol_swap_horiz
                item.movement >= 0 -> Res.drawable.symbol_south_west
                else -> Res.drawable.symbol_north_east
            }), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        },
        supportingContent = {
            Text(listOfNotNull(detail.takeIf { it.isNotBlank() }, date, status).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (status != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics {})
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(signed, style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden).clearAndSetSemantics {},
                        color = when {
                            item.movement > 0 -> MaterialTheme.accents.income
                            item.movement < 0 -> MaterialTheme.accents.expense
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        })
                    item.balanceAfter?.let {
                        Text(money(it), style = MaterialTheme.typography.labelSmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden).clearAndSetSemantics {})
                    }
                }
                if (pending) IconTooltip("Confirm ${t.title}") {
                    IconButton(onClick = confirm, modifier = Modifier.semantics { contentDescription = "Confirm ${t.title}" }) {
                        StatusMark(confirmed = false)
                    }
                }
            }
        },
        content = { Text(t.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clearAndSetSemantics {}) })
}

/** Marks where the balance was set; rows below it are kept for reference but no longer move the estimate. */
@Composable
private fun BalanceSetRow(item: AccountHistoryItem.BalanceSet, card: Boolean, hidden: Boolean) {
    val date = shortDate(item.at.toLocalDateTime(TimeZone.currentSystemDefault()).date)
    val label = if (card) "Debt set" else "Balance set"
    ListItem(modifier = Modifier.semantics(mergeDescendants = true) {
            contentDescription = "$label $date" + if (hidden) "" else ", ${money(item.balanceMinor)}" },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        leadingContent = { Icon(painterResource(Res.drawable.symbol_account_balance), null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer) },
        supportingContent = { Text("$date · earlier rows don't count", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer) },
        trailingContent = { Text(money(item.balanceMinor), style = MaterialTheme.typography.titleSmall.tabular(),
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
    var text by rememberSaveable { mutableStateOf(if (hidden) "" else amountText(account.estimate)) }
    var invalid by rememberSaveable { mutableStateOf(false) }
    val canRecord = !account.account.archived
    var record by rememberSaveable { mutableStateOf(false) }
    val card = account.account.type == AccountType.CARD
    val target = run {
        // parseAmountMinor rejects zero and negatives, both real balances here.
        val magnitude = text.trim().removePrefix("-")
        val minor = parseAmountMinor(magnitude) ?: 0L.takeIf { Regex("""0+(\.0{1,2})?""").matches(magnitude) }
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
                    label = { Text(if (card) "Debt owed" else "Balance") }, signed = true, isError = invalid,
                    supportingText = when {
                        invalid -> { { Text("Enter an amount with at most two decimal places.") } }
                        hidden || target == null -> null
                        else -> { { Text("Change: ${(if (target >= account.estimate) "+" else "−") + money(kotlin.math.abs(target - account.estimate))}" +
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
