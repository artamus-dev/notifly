package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.tabular

private fun monthLabel(month: LocalDate) = "${month.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${month.year}"

private fun monthsBetween(from: LocalDate, to: LocalDate) = (to.year - from.year) * 12 + (to.month.ordinal - from.month.ordinal)

private fun PayoffExclusion.words() = when (this) {
    PayoffExclusion.OPEN_BALANCE -> "Open balance with no payment schedule"
    PayoffExclusion.CARD_PLAN -> "Billed to a card, so paying the card pays it"
    PayoffExclusion.SHARED_PURCHASE -> "Shared purchase with no payment schedule"
    PayoffExclusion.INCOMPLETE_SCHEDULE -> "Schedule is incomplete. Edit the debt to include it."
}

/**
 * A what-if for debts you owe: put an extra amount toward them each month, in one of two orders, and compare payoff
 * months with the current schedule. Nothing is saved; debts, payments and the ledger never change here.
 */
@Composable
fun DebtPayoffScreen(model: DebtsModel) {
    val s by model.state.collectAsState()
    ReadContent(model, Modifier.fillMaxSize()) {
        if (!s.loaded) return@ReadContent
        val eligible = s.payoff.eligible
        if (eligible.isEmpty()) {
            EmptyState("Nothing to compare.", "Payoff scenarios need a debt you owe with a payment schedule.", Modifier.fillMaxSize())
            return@ReadContent
        }
        var extraText by rememberSaveable { mutableStateOf("") }
        var orderIndex by rememberSaveable { mutableStateOf(0) }
        val extra = if (extraText.isBlank()) 0L else parseFeeMinor(extraText)
        val order = PayoffOrder.entries[orderIndex]
        val current = remember(eligible, s.today) { simulatePayoff(eligible, s.today) }
        val plan = remember(eligible, s.today, extra, order) { simulatePayoff(eligible, s.today, extra ?: 0L, order) }
        val noCostEntered = eligible.filter { it.debt.extraCostMinor == 0L }.map { it.debt.id }.toSet()
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp + LocalBottomNavigationClearance.current),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("A what-if for debts you owe. Nothing here changes your debts or transactions.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
            }
            item {
                MoneyField(extraText, { extraText = it }, label = { Text("Extra each month (optional)") }, isError = extra == null,
                    placeholder = { Text("0.00") }, supportingText = { Text(if (extra == null) "Enter an amount like 1,000.00." else "Added on top of your scheduled payments.") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
            if (eligible.size > 1) item {
                Segments(listOf("Smallest balance first", "Highest cost first"), orderIndex) { orderIndex = it }
            }
            item { PayoffSummary(current, plan, extra != null && extra > 0) }
            item { SectionHeader("Payoff order") }
            items(plan.order, key = { "plan:$it" }) { id ->
                val now = current.paidOffIn[id]
                val then = plan.paidOffIn[id]
                val line = when {
                    then == null -> "Not paid off within 100 years"
                    now != null && then < now -> "Paid off ${monthLabel(then)} · was ${monthLabel(now)}"
                    else -> "Paid off ${monthLabel(then)}"
                }
                val status = eligible.first { it.debt.id == id }
                BoxWithConstraints {
                    val stackAmount = maxWidth < TransactionRowStackWidth
                    val amount: @Composable () -> Unit = {
                        Text(money(status.remainingMinor), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(s.hideAmounts))
                    }
                    ListItem(
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        leadingContent = { AppIcon(null, status.debt.counterparty.ifBlank { status.debt.name }) },
                        content = { Text(status.debt.name, style = MaterialTheme.typography.titleMedium) },
                        supportingContent = {
                            Column {
                                Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (order == PayoffOrder.COSTLIEST_FIRST && id in noCostEntered) Text("No interest or fee entered · ranked as no cost",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                                if (stackAmount) amount()
                            }
                        },
                        trailingContent = if (stackAmount) null else amount,
                    )
                }
            }
            if (s.payoff.excluded.isNotEmpty()) {
                item { SectionHeader("Not included") }
                items(s.payoff.excluded, key = { "excluded:" + it.first.debt.id }) { (status, reason) ->
                    ListItem(
                        leadingContent = { AppIcon(null, status.debt.counterparty.ifBlank { status.debt.name }) },
                        content = { Text(status.debt.name, style = MaterialTheme.typography.titleMedium) },
                        supportingContent = { Text(reason.words(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    )
                }
            }
            item {
                Column(Modifier.padding(top = 16.dp).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Starts from what's left today. Payments in review aren't counted.",
                        "Scheduled payments stay the same. Extra money pays a debt off from its last payment, and money freed by a cleared debt moves to the next one.",
                        "Highest cost compares interest and fees per peso borrowed over each debt's term.",
                        "Totals are what you entered. Paying early may not lower interest; any rebate depends on your lender and isn't counted.",
                    ).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}

@Composable
private fun PayoffSummary(current: PayoffResult, plan: PayoffResult, hasExtra: Boolean) {
    val now = current.debtFreeIn
    val then = plan.debtFreeIn
    val sooner = if (now != null && then != null) monthsBetween(then, now) else 0
    val headline = then?.let(::monthLabel) ?: "Not within 100 years"
    Card(Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)) {
        Column(Modifier.padding(22.dp).semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull("Debt-free $headline",
                now?.let { "on current schedule ${monthLabel(it)}" }, if (sooner > 0) "$sooner months sooner" else null).joinToString(", ")
        }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (hasExtra) "Debt-free with extra" else "Debt-free", style = MaterialTheme.typography.labelLarge)
            Text(headline, style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold).tabular())
            if (hasExtra && now != null) Text("Current schedule: ${monthLabel(now)}", style = MaterialTheme.typography.bodyMedium)
            Text(when {
                !hasExtra -> "Add an extra amount to see how much sooner."
                sooner > 0 -> "${if (sooner == 1) "1 month" else "$sooner months"} sooner"
                else -> "Same month: the extra doesn't finish any month sooner."
            }, style = MaterialTheme.typography.bodySmall)
        }
    }
}
