@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.ui.semantics.heading
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.balance
import ph.notifly.ui.theme.tabular
import kotlin.time.Instant

private val WideButton = Modifier.fillMaxWidth().heightIn(min = 56.dp)

private fun Transaction.day() = occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date

/** Installments fully covered by money paid so far; partial payments don't round up. */
internal fun DebtStatus.coveredCount(): Int =
    (0 until (debt.installmentCount ?: 0)).count { installmentCovered(it) }

/** When a card plan's next installment reaches the card's bill. Card plans are never overdue. */
private fun billWords(due: kotlinx.datetime.LocalDate, today: kotlinx.datetime.LocalDate): String = when (val d = daysBetween(today, due)) {
    0 -> "Bills today"
    1 -> "Bills tomorrow"
    else -> "Bills in $d days"
}

/**
 * Lists debts you owe and money owed to you, with what is left on each. Remaining amounts move only
 * with confirmed payments; payments still in review show on their own pending line.
 */
@Composable
fun DebtsScreen(model: DebtsModel, snackbar: SnackbarHostState? = null, demo: Boolean = false, animated: Boolean = true) {
    val s by model.state.collectAsState()
    var filter by rememberSaveable { mutableStateOf(DebtDirection.entries.size) }
    var showPaidOff by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = { TopAppBar(title = { Text("Debts", Modifier.semantics { heading() }) }, subtitle = { if (demo) Text("Demo") },
            actions = { if (snackbar != null) UndoAction(); SettingsAction() }, scrollBehavior = scrollBehavior) },
        snackbarHost = { if (snackbar != null) AppSnackbarHost(snackbar) },
        floatingActionButton = { AddTransactionFab("Add debt", expanded = LocalBottomNavigationClearance.current == 0.dp && !listState.canScrollBackward) { model.navigate("debt-edit/0") } },
    ) { padding ->
        ReadContent(model, Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                if (s.loaded && s.statuses.isEmpty()) {
                    EmptyState("Nothing owed.", "Add a loan, an installment plan, or money between you and someone else. Payments come from your transactions.",
                        Modifier.fillMaxSize())
                } else if (s.loaded) LazyColumn(Modifier.widthIn(max = WideWidth).fillMaxSize().padding(horizontal = 16.dp), state = listState,
                    contentPadding = PaddingValues(top = 12.dp, bottom = FAB_CLEARANCE)) {
                    item { DebtSummary(s) }
                    val sections = listOf(DebtDirection.I_OWE to s.owe, DebtDirection.OWED_TO_ME to s.owed).filter { it.second.isNotEmpty() }
                    if (sections.size > 1) item {
                        FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = filter == DebtDirection.entries.size, onClick = { filter = DebtDirection.entries.size }, label = { Text("All") })
                            DebtDirection.entries.forEach { d ->
                                FilterChip(selected = filter == d.ordinal, onClick = { filter = d.ordinal }, label = { Text(d.sectionTitle()) })
                            }
                        }
                    }
                    sections.filter { filter == DebtDirection.entries.size || filter == it.first.ordinal }.forEach { (direction, rows) ->
                        item(key = "header:$direction") {
                            SectionHeader(direction.sectionTitle(), action = if (direction == DebtDirection.I_OWE && s.canComparePayoff) { {
                                TextButton(onClick = { model.navigate("debt-payoff") }) { Text("Compare payoff") }
                            } } else null)
                        }
                        items(rows.sortedWith(compareBy({ it.nextDue == null }, { it.nextDue?.dueOn }, { it.debt.name.lowercase() })), key = { "debt:" + it.debt.id }) {
                            DebtRow(it, s.today, s.hideAmounts, animated, if (animated) Modifier.animateItem() else Modifier) { model.navigate("debt/${it.debt.id}") }
                        }
                    }
                    if (s.paidOff.isNotEmpty()) {
                        item(key = "paid-off") {
                            ListItem(onClick = { showPaidOff = !showPaidOff }, modifier = Modifier.padding(top = 16.dp),
                                content = { Text("Paid off (${s.paidOff.size})", style = MaterialTheme.typography.titleSmall) },
                                trailingContent = { Icon(painterResource(Res.drawable.symbol_expand_more), if (showPaidOff) "Hide paid off" else "Show paid off",
                                    Modifier.rotate(if (showPaidOff) 180f else 0f)) })
                        }
                        if (showPaidOff) items(s.paidOff, key = { "debt:" + it.debt.id }) {
                            DebtRow(it, s.today, s.hideAmounts, animated, if (animated) Modifier.animateItem() else Modifier) { model.navigate("debt/${it.debt.id}") }
                        }
                    }
                }
            }
        }
    }
}

private fun DebtDirection.sectionTitle() = if (this == DebtDirection.I_OWE) "You owe" else "Owed to you"

/** Open ring plus words, the same way the Home balance shows money it isn't counting yet. */
@Composable
private fun PendingLine(minor: Long, hidden: Boolean, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.tertiary) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatusMark(confirmed = false, size = 14.dp)
        Text("${money(minor)} pending · not counted", style = MaterialTheme.typography.bodySmall.tabular(), color = color,
            modifier = hiddenMoneyModifier(hidden))
    }
}

@Composable
private fun DebtSummary(s: DebtsState) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val owing = s.owe.isNotEmpty() || s.owed.isEmpty()
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge, colors = brandCardColors()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (owing) "You owe" else "Owed to you", style = MaterialTheme.typography.labelLarge)
            Text(splitMoney(if (owing) s.oweMinor.coerceAtLeast(0) else s.owedMinor.coerceAtLeast(0), LocalContentColor.current.copy(alpha = 0.55f)),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold).tabular(),
                modifier = hiddenMoneyModifier(s.hideAmounts))
            val pending = if (owing) s.owePendingMinor else s.owedPendingMinor
            if (pending > 0) PendingLine(pending, s.hideAmounts)
            if (owing && s.owed.isNotEmpty()) Row {
                Text("Owed to you ", style = MaterialTheme.typography.bodyMedium, color = muted)
                Text(money(s.owedMinor.coerceAtLeast(0)), style = MaterialTheme.typography.bodyMedium.tabular(), color = muted,
                    modifier = hiddenMoneyModifier(s.hideAmounts))
            }
            s.nextDue?.let { (status, due) ->
                Text("Next · ${status.debt.name} · ${dueWords(due.dueOn, s.today)}", style = MaterialTheme.typography.bodySmall,
                    color = if (due.dueOn < s.today) MaterialTheme.colorScheme.tertiary else muted)
            }
        }
    }
}

/** What the row says under the name: schedule progress or open balance, plus any pending payment. */
private fun DebtStatus.summaryLine(today: kotlinx.datetime.LocalDate, hidden: Boolean): String {
    val base = when {
        debt.billedToCard -> if (paidOff) "Fully billed to card" else
            "${coveredCount()} of ${debt.installmentCount} billed" + (nextDue?.let { " · " + billWords(it.dueOn, today) }.orEmpty())
        sharedPurchase && overpaidMinor > 0 -> if (hidden) "Owed to them" else "Owed to them · ${money(overpaidMinor)}"
        paidOff -> if (overpaidMinor > 0 && !hidden) "Paid off · overpaid ${money(overpaidMinor)}" else "Paid off"
        debt.kind == DebtKind.INSTALLMENT -> "${coveredCount()} of ${debt.installmentCount} paid" + (nextDue?.let { " · " + dueWords(it.dueOn, today) }.orEmpty())
        else -> "Open balance"
    }
    val pending = if (pendingMinor > 0 && !paidOff) if (hidden) " · payment pending" else " · ${money(pendingMinor)} pending" else ""
    return base + pending
}

@Composable
private fun DebtRow(status: DebtStatus, today: kotlinx.datetime.LocalDate, hidden: Boolean, animated: Boolean, modifier: Modifier, open: () -> Unit) {
    val debt = status.debt
    val payable = status.sharedPurchase && status.overpaidMinor > 0
    val settled = status.paidOff && !payable
    val line = status.summaryLine(today, hidden)
    val overdue = status.overdueDays(today) > 0
    val fraction by animateFloatAsState(status.percentPaid / 100f, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    BoxWithConstraints(modifier) {
        val stackAmount = maxWidth < TransactionRowStackWidth
        val amount: @Composable () -> Unit = {
            Text(money(if (payable) status.overpaidMinor else status.remainingMinor), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
        }
        ListItem(
            onClick = open,
            modifier = Modifier.semantics {
                contentDescription = listOfNotNull(debt.name, if (hidden || settled) null else "${money(if (payable) status.overpaidMinor else status.remainingMinor)} left", line).joinToString(", ")
            },
            leadingContent = { AppIcon(null, debt.counterparty.ifBlank { debt.name }) },
            content = { Text(debt.name, style = MaterialTheme.typography.titleMedium) },
            supportingContent = {
                Column {
                    Text(line, style = MaterialTheme.typography.bodySmall,
                        color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (stackAmount && !settled) amount()
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        color = MaterialTheme.accents.confirmed, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {})
                }
            },
            trailingContent = if (settled || !stackAmount) { {
                if (settled) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { StatusMark(confirmed = true) }
                else amount()
            } } else null,
        )
    }
}

/** Edit, close early or reopen, and delete, kept out of the way of the payment actions. */
@Composable
internal fun DebtDetailActions(model: DebtsModel, status: DebtStatus) {
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val debt = status.debt
    Box {
        IconTooltip("More options") { IconButton(onClick = { menu = true }) { Icon(painterResource(Res.drawable.symbol_more_vert), "More options") } }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Edit") }, onClick = { menu = false; model.navigate("debt-edit/${debt.id}") })
            if (debt.paidOffAt != null) DropdownMenuItem(text = { Text("Reopen") }, onClick = { menu = false; model.markPaidOff(debt, false) })
            else if (!status.paidOff) DropdownMenuItem(text = { Text("Mark paid off") }, onClick = { menu = false; model.markPaidOff(debt, true) })
            DropdownMenuItem(text = { Text("Delete", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false
                // A debt from a shared purchase can't be restored, so only that one asks first.
                if (status.sharedPurchase) confirmDelete = true else model.delete(debt)
            })
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, title = { Text("Delete ${debt.name}?") },
        text = { Text("Linked payments stay in your transactions. This action cannot be undone.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { confirmDelete = false; model.delete(debt) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } })
}

/** One debt: what is left, the facts it was set up with, linked payments, and the schedule. */
@Composable
fun DebtDetailScreen(model: DebtsModel, s: DebtsState, id: Long, animated: Boolean = true) {
    ReadContent(model, Modifier.fillMaxSize()) { DebtDetailContent(model, s, id, animated) }
}

@Composable
private fun DebtDetailContent(model: DebtsModel, s: DebtsState, id: Long, animated: Boolean) {
    val status = s.statuses.find { it.debt.id == id }
    var linking by rememberSaveable { mutableStateOf(false) }
    var returning by rememberSaveable { mutableStateOf(false) }
    var changingCredit by rememberSaveable { mutableStateOf<Long?>(null) }
    if (status == null) {
        if (s.loaded) EmptyState("This debt is gone.", "It may have been deleted.", Modifier.fillMaxSize())
        return
    }
    val debt = status.debt
    val hidden = s.hideAmounts
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp + LocalBottomNavigationClearance.current)) {
        item { DebtHero(status, hidden, animated) }
        item { DebtFacts(model, s, status) }
        if (debt.billedToCard) item {
            Text("Each installment counts as billed on its date. Paying the card pays it, so there are no payments to record here.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp).padding(horizontal = 4.dp))
        } else {
            item {
                BoxWithConstraints(Modifier.padding(top = 16.dp)) {
                    FlowRow(maxItemsInEachRow = if (maxWidth < (360 * LocalDensity.current.fontScale).dp) 1 else 2,
                        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { model.navigate("pay-debt/${debt.id}") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Record payment") }
                        OutlinedButton(onClick = { linking = true }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Link existing") }
                    }
                }
            }
            if (status.sharedPurchase && status.overpaidMinor > 0) item {
                OutlinedButton(onClick = { returning = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Link return to friend") }
            }
            item { SectionHeader("Payments") }
            if (status.payments.isEmpty()) item {
                Text("No payments linked yet. Record one, or link a transaction you already have.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            }
        }
        items(status.payments, key = { "payment:" + it.id }) { t ->
            PaymentRow(t, status.counted(t), debt.direction, hidden, open = { model.navigate("edit/${t.id}") },
                changeCredit = { changingCredit = t.id }, unlink = { model.unlink(debt, t) })
        }
        val count = debt.installmentCount
        if (debt.kind == DebtKind.INSTALLMENT && count != null && debt.firstDueOn != null) {
            item { SectionHeader("Schedule") }
            items(count, key = { "due:$it" }) { n -> ScheduleRow(status, n, s.today, hidden) }
        }
    }
    if (linking) LinkSheet(model, s, status, onDismiss = { linking = false })
    if (returning) LinkSheet(model, s, status, onDismiss = { returning = false }, returning = true)
    // Looked up live, so a payment unlinked or deleted elsewhere closes the dialog instead of editing a stale row.
    status.payments.find { it.id == changingCredit }?.let { t ->
        CreditDialog("Change amount counted", "Save", t, status.counted(t), hidden, onDismiss = { changingCredit = null }) { minor ->
            model.setCredit(debt, t, minor); changingCredit = null
        }
    }
}

@Composable
private fun DebtHero(status: DebtStatus, hidden: Boolean, animated: Boolean) {
    val debt = status.debt
    val fraction by animateFloatAsState(status.percentPaid / 100f, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (status.sharedPurchase && status.overpaidMinor > 0) "Owed to them" else if (debt.billedToCard) "Left to bill" else if (debt.direction == DebtDirection.I_OWE) "Left to pay" else "Left to collect", style = MaterialTheme.typography.labelLarge)
            AnimatedMoney(if (status.sharedPurchase && status.overpaidMinor > 0) status.overpaidMinor else status.remainingMinor.coerceAtLeast(0), hidden, "debt-remaining:${debt.id}", true,
                style = MaterialTheme.typography.balance,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = MaterialTheme.typography.balance.fontSize),
                modifier = Modifier.fillMaxWidth())
            if (status.pendingMinor > 0 && !status.paidOff) PendingLine(status.pendingMinor, hidden, LocalContentColor.current)
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                color = MaterialTheme.accents.confirmed, trackColor = LocalContentColor.current.copy(alpha = 0.16f), drawStopIndicator = {})
            Text("${if (debt.billedToCard) "Billed" else "Paid"} ${money(status.paidMinor)} of ${money(debt.totalPayableMinor)} · ${status.percentPaid}%",
                style = MaterialTheme.typography.bodySmall.tabular(), modifier = hiddenMoneyModifier(hidden))
            if (status.paidOff && !(status.sharedPurchase && status.overpaidMinor > 0)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusMark(confirmed = true, size = 16.dp)
                Text(if (debt.billedToCard) "Fully billed to card" else if (status.overpaidMinor > 0 && !hidden) "Paid off · overpaid ${money(status.overpaidMinor)}" else "Paid off",
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
internal fun Fact(label: String, value: String, money: Boolean, hidden: Boolean, stackValue: Boolean = false, onClick: (() -> Unit)? = null) {
    if (stackValue) {
        Column(Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .then(if (onClick != null) Modifier.clickableRow(onClick) else Modifier).padding(horizontal = 4.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.bodyMedium.tabular(),
                color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = if (money) hiddenMoneyModifier(hidden) else Modifier)
        }
        return
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if (onClick != null) Modifier.clickableRow(onClick) else Modifier).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium.tabular(), textAlign = androidx.compose.ui.text.style.TextAlign.End,
            color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f).then(if (money) hiddenMoneyModifier(hidden) else Modifier))
    }
}

@Composable
private fun Modifier.clickableRow(onClick: () -> Unit) = clip(MaterialTheme.shapes.small).clickable(onClick = onClick)

@Composable
private fun DebtFacts(model: DebtsModel, s: DebtsState, status: DebtStatus) {
    val debt = status.debt
    val hidden = s.hideAmounts
    val owe = debt.direction == DebtDirection.I_OWE
    Column(Modifier.padding(top = 16.dp)) {
        if (debt.counterparty.isNotBlank() && debt.counterparty != debt.name) Fact(if (owe) "Lender" else "Borrower", debt.counterparty, false, hidden)
        debt.cardAccountId?.let { card ->
            Fact("Billed to", s.accountNames[card] ?: "A removed card", false, hidden,
                onClick = if (card in s.accountNames) { { model.navigate("account/$card") } } else null)
        }
        // Borrowed + fee + interest add up to the total cost exactly; interest is never estimated.
        Fact(if (owe) "Borrowed" else "Lent", money(debt.principalMinor), true, hidden)
        if (debt.feeMinor > 0 && !debt.feeUpfront) Fact("Fee", money(debt.feeMinor), true, hidden)
        val interestLabel = if (debt.feeMinor > 0) "Interest" else "Interest and fees"
        if (debt.interestMinor > 0) Fact(interestLabel, money(debt.interestMinor), true, hidden)
        else if (!status.sharedPurchase) Fact(interestLabel, "None entered", false, hidden)
        Fact("Total to repay", money(debt.totalPayableMinor), true, hidden)
        // An upfront fee sits outside the total to repay, so it follows it and leads to the total cost.
        if (debt.feeUpfront && debt.feeMinor > 0) {
            Fact("Fee · paid upfront", money(debt.feeMinor), true, hidden)
            debt.totalCostMinor?.let { Fact("Total cost · with fee", money(it), true, hidden) }
        }
        val count = debt.installmentCount
        val each = debt.installmentMinor
        if (debt.kind == DebtKind.INSTALLMENT && count != null && each != null) {
            val every = if (debt.repeat == BillRepeat.WEEKLY) "weekly" else "monthly"
            Fact("Schedule", if (hidden) "$count payments, $every" else "$count × ${money(each)} $every", false, hidden)
            status.nextDue?.let { Fact(if (debt.billedToCard) "Next billed" else "Next due", "${shortDate(it.dueOn)} · ${it.index + 1} of $count", false, hidden) }
            val left = status.remainingInstallments()
            if (left.isNotEmpty()) {
                val runs = left.amountRuns()
                Fact("${if (debt.billedToCard) "Left to bill" else "Payments left"} · ${left.size}",
                    runs.joinToString(" + ") { (n, amount) -> if (n == 1) money(amount) else "$n × ${money(amount)}" }, true, hidden, stackValue = runs.size > 1)
            }
            debt.extraCostPerPaymentMinor?.takeIf { it > 0 }?.let { Fact("Extra cost per payment", money(it), true, hidden) }
        }
        if (debt.paidBeforeMinor > 0) Fact("Paid before tracking", money(debt.paidBeforeMinor), true, hidden)
        debt.disbursementTransactionId?.let { txId -> s.transactions.find { it.id == txId } }?.let { t ->
            Fact(if (owe) "Received as" else "Sent as", "${t.title} · ${shortDate(t.day())}", false, hidden) { model.navigate("edit/${t.id}") }
        }
        if (debt.note.isNotBlank()) Fact("Note", debt.note, false, hidden)
    }
}

/** A linked payment showing what it counts toward the debt; its menu changes that amount or unlinks it. */
@Composable
private fun PaymentRow(t: Transaction, counted: Long, direction: DebtDirection, hidden: Boolean, open: () -> Unit,
                       changeCredit: () -> Unit, unlink: () -> Unit) {
    val review = t.status == TransactionStatus.NEEDS_REVIEW
    val sign = if (direction == DebtDirection.I_OWE) "−" else "+"
    var menu by remember { mutableStateOf(false) }
    BoxWithConstraints {
        val stackAmount = maxWidth < TransactionRowStackWidth
        val amount: @Composable () -> Unit = {
            Text(sign + money(counted), style = MaterialTheme.typography.titleMedium.tabular(),
                color = if (direction == DebtDirection.I_OWE) MaterialTheme.accents.expense else MaterialTheme.accents.income,
                modifier = hiddenMoneyModifier(hidden))
        }
        ListItem(
            onClick = open,
            leadingContent = { Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { StatusMark(confirmed = !review) } },
            content = { Text(t.title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = {
                Column {
                    Text(shortDate(t.day()) + if (review) " · Needs review · counts once confirmed" else "", style = MaterialTheme.typography.bodySmall,
                        color = if (review) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                    if (counted < t.amountMinor) Text("Part of ${money(t.amountMinor)}", style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
                    if (stackAmount) amount()
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!stackAmount) amount()
                    Box {
                        IconTooltip("Payment options") { IconButton(onClick = { menu = true }) { Icon(painterResource(Res.drawable.symbol_more_vert), "Payment options for ${t.title}") } }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("Change amount counted") }, onClick = { menu = false; changeCredit() })
                            DropdownMenuItem(text = { Text("Unlink payment", color = MaterialTheme.colorScheme.error) }, onClick = { menu = false; unlink() })
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun ScheduleRow(status: DebtStatus, n: Int, today: kotlinx.datetime.LocalDate, hidden: Boolean) {
    val debt = status.debt
    val each = debt.installmentMinor ?: return
    val due = debt.dueOn(n)
    val amount = if (n == (debt.installmentCount ?: 0) - 1) (debt.totalPayableMinor - each * n).coerceAtLeast(0)
        else minOf(each, debt.totalPayableMinor - each * n).coerceAtLeast(0)
    val covered = status.installmentCovered(n)
    val next = status.nextDue?.index == n
    ListItem(
        leadingContent = { Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { StatusMark(confirmed = covered) } },
        content = { Text(shortDate(due) + if (due.year != today.year) " ${due.year}" else "", style = MaterialTheme.typography.bodyLarge) },
        supportingContent = if (next || covered) { {
            Text(if (debt.billedToCard) (if (covered) "Billed" else billWords(due, today)) else if (covered) "Paid" else dueWords(due, today), style = MaterialTheme.typography.bodySmall,
                color = if (!covered && due < today) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
        } } else null,
        trailingContent = { Text(money(amount), style = MaterialTheme.typography.bodyLarge.tabular(), modifier = hiddenMoneyModifier(hidden)) },
    )
}

/** Shows recent suggestions first, with search across all unlinked payment history. */
@Composable
private fun LinkSheet(model: DebtsModel, s: DebtsState, status: DebtStatus, onDismiss: () -> Unit, returning: Boolean = false) {
    val debt = status.debt
    val type = if (returning) TransactionType.EXPENSE else debt.direction.paymentType
    val target = if (returning) status.overpaidMinor else status.nextDue?.amountMinor ?: debt.installmentMinor
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(searching) { if (searching) listState.scrollToItem(0) }
    var crediting by rememberSaveable { mutableStateOf<Long?>(null) }
    s.transactions.find { it.id == crediting }?.let { t ->
        val start = if (returning) minOf(t.amountMinor, status.overpaidMinor) else if (status.remainingMinor > 0) minOf(t.amountMinor, status.remainingMinor) else t.amountMinor
        CreditDialog("Count toward ${debt.name}", "Link", t, start, s.hideAmounts, onDismiss = { crediting = null }) { minor ->
            if (returning) model.linkReturn(debt, t, minor) else model.link(debt, t, minor.takeIf { it < t.amountMinor }); crediting = null; onDismiss()
        }
    }
    val candidates = remember(s.transactions, s.linked, debt, target, s.today) {
        debtLinkCandidates(type, target, debt.name, s.transactions, s.linked, s.today)
    }
    val suggested = candidates.filter { isDebtSuggestion(it, target, debt.name) }
    val history = remember(s.transactions, s.linked, debt, target) {
        debtLinkHistory(type, target, debt.name, s.transactions, s.linked)
    }
    val needle = query.trim()
    val matches = remember(history, needle, s.accountNames) {
        val matches = transactionSearch(needle, s.accountNames)
        history.filter { t -> matches(t) || shortDate(t.day()).contains(needle, ignoreCase = true) }
    }
    val noun = if (type == TransactionType.EXPENSE) "expenses" else "income"
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(state = listState, modifier = Modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Text("Link a payment to ${debt.name}", style = MaterialTheme.typography.titleLarge)
                Text(if (searching) "Unlinked $noun from all history." else "Unlinked $noun from the last 60 days.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!searching) {
                if (suggested.isNotEmpty()) {
                    item { SectionHeader("Suggested", topPadding = 16.dp) }
                    items(suggested, key = { "s:" + it.id }) { t -> CandidateRow(t, s.hideAmounts, s.accountNames) { crediting = t.id } }
                }
                val rest = candidates.filter { it !in suggested }
                items(rest, key = { "r:" + it.id }) { t -> CandidateRow(t, s.hideAmounts, s.accountNames) { crediting = t.id } }
                if (candidates.isEmpty()) item {
                    Text("Nothing to link from the last 60 days.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
                }
                item { TextButton(onClick = { searching = true }, modifier = Modifier.fillMaxWidth()) { Text("Search all history") } }
            } else {
                item {
                    SectionHeader("All history", topPadding = 16.dp)
                    OutlinedTextField(query, { query = it }, label = { Text("Search $noun") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp), leadingIcon = { Icon(painterResource(Res.drawable.symbol_search), null) })
                }
                if (matches.isEmpty()) item {
                    Text(if (history.isEmpty()) "No unlinked $noun in your history." else "No $noun match that search.",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp))
                }
                items(matches, key = { "all:" + it.id }) { t -> CandidateRow(t, s.hideAmounts, s.accountNames) { crediting = t.id } }
            }
            item {
                Button(onClick = { model.navigate("pay-debt/${debt.id}"); onDismiss() }, modifier = WideButton.padding(top = 16.dp)) { Text("Record a new payment") }
            }
        }
    }
}

/**
 * Asks how much of [t] counts toward a debt, starting at [initialMinor], so a payment made in kind,
 * e.g. 5,000 of a 6,000 dinner, can count only the agreed part. Used to link and to change a link.
 */
@Composable
private fun CreditDialog(title: String, confirmLabel: String, t: Transaction, initialMinor: Long, hidden: Boolean,
                         onDismiss: () -> Unit, onConfirm: (Long) -> Unit) {
    var amount by rememberSaveable(t.id, hidden) { mutableStateOf(if (hidden) "" else amountText(initialMinor.coerceIn(1, t.amountMinor))) }
    var edited by rememberSaveable(t.id, hidden) { mutableStateOf(false) }
    val minor = parseAmountMinor(amount)
    val error = when {
        minor == null || minor <= 0 -> "Enter an amount above zero."
        minor > t.amountMinor -> if (hidden) "Enter at most the transaction amount." else "Enter at most ${money(t.amountMinor)}."
        else -> null
    }
    val showError = error != null && (edited || amount.isNotBlank())
    val hint = if (showError) error else if (hidden) "Enter the amount to count. Hidden amounts stay hidden." else "Up to ${money(t.amountMinor)}"
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Count all of ${t.title}, or only the part you agreed on.", style = MaterialTheme.typography.bodyMedium)
                MoneyField(amount, { amount = it; edited = true }, label = { Text("Amount to count") }, isError = showError,
                    supportingText = hint?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { minor?.let(onConfirm) }, enabled = error == null) { Text(confirmLabel) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
private fun CandidateRow(t: Transaction, hidden: Boolean, accountNames: Map<Long, String>, link: () -> Unit) {
    val review = t.status == TransactionStatus.NEEDS_REVIEW
    ListItem(
        leadingContent = { StatusMark(confirmed = !review) },
        content = { Column {
            Text(t.title, style = MaterialTheme.typography.titleMedium)
            Text(money(t.amountMinor), style = MaterialTheme.typography.bodySmall.tabular(), modifier = hiddenMoneyModifier(hidden))
        } },
        supportingContent = { Text(listOfNotNull(shortDate(t.day()), accountNames[t.accountId],
            if (review) "Needs review · counts once confirmed" else null).joinToString(" · "), style = MaterialTheme.typography.bodySmall) },
        trailingContent = { TextButton(onClick = link) { Text("Link") } },
    )
}

/**
 * Creates or edits a debt. Installments use an exact total or each payment times the count;
 * open balances default the total to the amount. On Save, each invalid field shows its error and the
 * first one takes focus, which scrolls it into view.
 */
@Composable
fun DebtEditorScreen(model: DebtEditorModel) {
    ReadContent(model, Modifier.fillMaxSize()) { DebtEditorScreenContent(model) }
}

@Composable
private fun DebtEditorScreenContent(model: DebtEditorModel) {
    val s by model.state.collectAsState()
    var showDate by rememberSaveable { mutableStateOf(false) }
    val focus = remember { List(7) { FocusRequester() } }
    val (nameFocus, principalFocus, installmentFocus, countFocus, totalFocus) = focus
    val paidBeforeFocus = focus[5]
    val feeFocus = focus[6]
    LaunchedEffect(s.nameError, s.principalError, s.installmentError, s.countError, s.totalError, s.paidBeforeError, s.feeError) {
        when {
            s.nameError != null -> nameFocus.requestFocus()
            s.principalError != null -> principalFocus.requestFocus()
            s.installmentError != null -> installmentFocus.requestFocus()
            s.countError != null -> countFocus.requestFocus()
            s.totalError != null -> totalFocus.requestFocus()
            s.feeError != null -> feeFocus.requestFocus()
            s.paidBeforeError != null -> paidBeforeFocus.requestFocus()
        }
    }
    val owe = s.direction == DebtDirection.I_OWE
    val saveEnabled = s.ready && !s.saving
    StickyActionScaffold(actions = {
        Button(onClick = model::save, enabled = saveEnabled, modifier = WideButton) { Text("Save debt") }
    }, topBarAction = { TextButton(onClick = model::save, enabled = saveEnabled) { Text("Save debt") } }) { contentModifier ->
        Column(contentModifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (s.error != null && !s.ready) Text(s.error!!, color = MaterialTheme.colorScheme.error)
            if (s.reviewingLoan) Text("Read from a loan image. Check every term before saving. Missing amounts stay blank; the note holds the dated repayments and charge breakdown.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.contradictions.forEach { message ->
                Surface(color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(message, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                }
            }
            if (s.reviewingLoan && s.imageHandle.isNotBlank()) {
                val image = remember(s.imageHandle) { reviewImageBitmap(s.imageHandle) }
                if (image != null) {
                    var showImage by rememberSaveable { mutableStateOf(false) }
                    FilledTonalButton(onClick = { showImage = true }) {
                        Icon(painterResource(Res.drawable.symbol_image), null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("View image")
                    }
                    if (showImage) LoanImageDialog(image) { showImage = false }
                } else Text("The image is no longer open. Share it again to compare.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.paidPaymentDrafts > 0) {
                Text("Payment drafts from this image need review. Check dates and accounts, or discard duplicates. If Already paid includes a payment, keep it unlinked or subtract its amount before linking. Otherwise, link the confirmed payment to the debt or add its amount to Already paid, once only.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { model.navigate("account-review") }) { Text("Review paid payments") }
            }
            s.error?.takeIf { s.ready }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Segments(listOf("I owe", "Owed to me"), s.direction.ordinal) { model.edit(direction = DebtDirection.entries[it]) }
            MoneylessField(s.name, { model.edit(name = it) }, "Name", s.nameError, nameFocus, placeholder = if (owe) "SLoan, salary loan, Mama" else "Who owes you")
            MoneylessField(s.counterparty, { model.edit(counterparty = it) }, if (owe) "Lender or person (optional)" else "Person (optional)", null, null)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Segments(listOf("Installments", "Open balance"), s.kind.ordinal) { model.edit(kind = DebtKind.entries[it]) }
                Text(if (s.kind == DebtKind.INSTALLMENT) "A fixed payment on a schedule, with reminders." else "Pay any amount, any time. No due dates.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            }
            AmountField(s.principal, { model.edit(principal = it) }, if (owe) "Amount borrowed" else "Amount lent", s.principalError, principalFocus,
                unverified = DebtField.PRINCIPAL in s.unverified, onAcknowledge = { model.acknowledge(DebtField.PRINCIPAL) })
            if (s.kind == DebtKind.INSTALLMENT) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    AmountField(s.installment, { model.edit(installment = it) }, "Each payment", s.installmentError, installmentFocus, Modifier.weight(1.4f),
                        unverified = DebtField.INSTALLMENT in s.unverified, onAcknowledge = { model.acknowledge(DebtField.INSTALLMENT) })
                    val countUnverified = DebtField.COUNT in s.unverified
                    Column(Modifier.weight(1f)) {
                        OutlinedTextField(s.count, { value -> model.edit(count = value.filter(Char::isDigit).take(3)) }, label = { Text("Payments") },
                            singleLine = true, isError = s.countError != null,
                            supportingText = (s.countError ?: if (countUnverified) UNVERIFIED_HINT else null)?.let { text ->
                                { Text(text, color = if (s.countError == null) MaterialTheme.colorScheme.tertiary else Color.Unspecified) }
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().focusRequester(countFocus))
                        if (countUnverified) MatchesImageButton("Payments", { model.acknowledge(DebtField.COUNT) })
                    }
                }
                Segments(listOf("Weekly", "Monthly"), if (s.repeat == BillRepeat.WEEKLY) 0 else 1) {
                    model.edit(repeat = if (it == 0) BillRepeat.WEEKLY else BillRepeat.MONTHLY)
                }
                if (s.canBillToCard && (s.cards.isNotEmpty() || s.cardAccountId != null)) {
                    ChoiceField("Billed to card (optional)", s.cards.find { it.id == s.cardAccountId }?.name ?: "None",
                        listOf<Account?>(null) + s.cards.sortedByDescending { it.pinned },
                        supporting = if (s.billedToCard) "Record the full purchase on this card. Each installment counts as billed on its date; paying the card pays it."
                            else "For a purchase paid in installments on a credit card.",
                        label = { it?.name ?: "None" }) { model.edit(cardAccountId = it?.id) }
                }
                AmountField(s.total, { model.edit(total = it) }, if (s.reviewingLoan) "Total to repay" else "Total to repay (optional)", s.totalError, totalFocus,
                    supporting = if (s.reviewingLoan) "Use the printed total or the complete schedule's exact sum."
                        else "Leave blank to use each payment × count. An exact total preserves the final payment adjustment.",
                    unverified = DebtField.TOTAL in s.unverified, onAcknowledge = { model.acknowledge(DebtField.TOTAL) })
                OutlinedTextField(if (s.firstDueConfirmed) shortDate(s.firstDue) + " ${s.firstDue.year}" else "Choose first installment date", {}, readOnly = true,
                    label = { Text(if (s.billedToCard) "First billed on" else "First due date") }, modifier = Modifier.fillMaxWidth(),
                    trailingIcon = { IconTooltip("Choose date") { IconButton(onClick = { showDate = true }) {
                        Icon(painterResource(Res.drawable.symbol_calendar_today), "Choose date") } } })
            } else {
                AmountField(s.total, { model.edit(total = it) }, "Total to repay (optional)", s.totalError, totalFocus,
                    supporting = "Leave blank if it's the same as the amount.",
                    unverified = DebtField.TOTAL in s.unverified, onAcknowledge = { model.acknowledge(DebtField.TOTAL) })
            }
            AmountField(s.fee, { model.edit(fee = it) }, "Fee (optional)", s.feeError, feeFocus,
                supporting = "Processing or installment fee, if the lender charges one.",
                unverified = DebtField.FEE in s.unverified, onAcknowledge = { model.acknowledge(DebtField.FEE) })
            if (s.fee.isNotBlank() && s.preview?.feeMinor.let { it != null && it > 0 }) {
                SettingsRow("Fee paid upfront", "Paid at the start, so it isn't in the total to repay.", checked = s.feeUpfront,
                    onCheckedChange = { model.edit(feeUpfront = it) })
            }
            s.preview?.let { CostEstimate(it, s.repeat) }
            if (!s.billedToCard) AmountField(s.paidBefore, { model.edit(paidBefore = it) }, "Already paid before tracking (optional)", s.paidBeforeError, paidBeforeFocus,
                supporting = "Counts toward what's paid without adding old transactions.",
                unverified = DebtField.PAID_BEFORE in s.unverified, onAcknowledge = { model.acknowledge(DebtField.PAID_BEFORE) })
            if (!s.billedToCard) {
                val options = listOf<Transaction?>(null) + (listOfNotNull(s.transactions.find { it.id == s.disbursementId }) + s.disbursementCandidates).distinctBy { it.id }
                ChoiceField(if (owe) "Money received (optional)" else "Money sent (optional)",
                    s.transactions.find { it.id == s.disbursementId }?.let { "${it.title} · ${shortDate(it.day())}" } ?: "None", options,
                    searchable = true, emptyLabel = "transactions", searchText = { it?.title.orEmpty() },
                    supporting = if (owe) "Link the loan's cash-in so Stats doesn't count it as income." else "Link the money you sent so Stats doesn't count it as spending.",
                    label = { t -> t?.let { "${it.title} · ${shortDate(it.day())} · ${money(it.amountMinor)}" } ?: "None" }) { model.edit(disbursementId = it?.id) }
            }
            MoneylessField(s.note, { model.edit(note = it) }, "Note (optional)", null, null, singleLine = false)
        }
    }
    if (showDate) {
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = s.firstDue.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds())
        DatePickerDialog(onDismissRequest = { showDate = false },
            confirmButton = { TextButton(onClick = {
                pickerState.selectedDateMillis?.let { ms -> model.confirmFirstDue(Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date) }
                showDate = false
            }) { Text("OK") } },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } }) { PickerTypography { DatePicker(state = pickerState) } }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun Segments(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        labels.forEachIndexed { i, label ->
            ToggleButton(checked = selected == i, onCheckedChange = { choose(i) }, shapes = when (i) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }, modifier = Modifier.semantics {
                role = androidx.compose.ui.semantics.Role.RadioButton
                this.selected = selected == i
            }) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
private fun MoneylessField(value: String, onChange: (String) -> Unit, label: String, error: String?, focus: FocusRequester?,
                           placeholder: String? = null, singleLine: Boolean = true) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = singleLine, isError = error != null,
        supportingText = error?.let { { Text(it) } }, placeholder = placeholder?.let { { Text(it) } },
        modifier = Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier))
}

@Composable
private fun AmountField(value: String, onChange: (String) -> Unit, label: String, error: String?, focus: FocusRequester,
                        modifier: Modifier = Modifier.fillMaxWidth(), supporting: String? = null,
                        unverified: Boolean = false, onAcknowledge: () -> Unit = {}) {
    Column(modifier) {
        MoneyField(value, onChange, label = { Text(label) },
            isError = error != null, placeholder = { Text("0.00") },
            supportingText = (error ?: if (unverified) UNVERIFIED_HINT else supporting)?.let { text ->
                { Text(text, color = if (error == null && unverified) MaterialTheme.colorScheme.tertiary else Color.Unspecified) }
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().focusRequester(focus))
        if (unverified) MatchesImageButton(label, onAcknowledge)
    }
}

private const val UNVERIFIED_HINT = "Not checked against a printed total"

@Composable
private fun MatchesImageButton(label: String, onAcknowledge: () -> Unit) {
    TextButton(onClick = onAcknowledge, modifier = Modifier.semantics { contentDescription = "${label.removeSuffix(" (optional)")} matches image" }) {
        Icon(painterResource(Res.drawable.symbol_check), null, Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Matches image")
    }
}

/** What borrowing costs beyond the principal, spread per payment: the amount to set aside each period to offset it. */
@Composable
private fun CostEstimate(debt: Debt, repeat: BillRepeat) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val every = if (repeat == BillRepeat.WEEKLY) "week" else "month"
    val perPayment = debt.extraCostPerPaymentMinor
    Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("Total to repay ${money(debt.totalPayableMinor)}", style = MaterialTheme.typography.titleSmall.tabular())
        if (debt.extraCostMinor > 0) {
            val parts = listOfNotNull(
                debt.interestMinor.takeIf { it > 0 }?.let { "interest ${money(it)}" },
                debt.feeMinor.takeIf { it > 0 }?.let { "fee ${money(it)}${if (debt.feeUpfront) " upfront" else ""}" })
            Text("Extra cost ${money(debt.extraCostMinor)} · " + parts.joinToString(" + "), style = MaterialTheme.typography.bodySmall.tabular(), color = muted)
            if (perPayment != null) Text("Save about ${money(perPayment)} a $every to offset it.",
                style = MaterialTheme.typography.bodyMedium.tabular().copy(fontWeight = FontWeight.Medium))
        }
    }
}
