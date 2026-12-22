@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_chevron_right
import notifly.shared.generated.resources.symbol_expand_more
import org.jetbrains.compose.resources.painterResource
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.Currencies
import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtPayment
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.debtStatuses
import ph.notifly.domain.model.inCurrency
import ph.notifly.domain.model.linkedToDebts
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

enum class FeeKind(val label: String) { TRANSFER(TRANSFER_FEES), CARD("Card charges"), OTHER("Other fees and borrowing costs") }

/** The rows behind one [kind]'s total, newest first; each row's amount is only its fee. */
data class FeeGroup(val kind: FeeKind, val sources: List<Transaction>) {
    val total = sources.sumOf { it.amountMinor }
}

/** Expense categories that count as fees: those the person marked, and the sub-categories of a marked one. */
internal fun feeCategories(categories: List<Category>): List<Category> {
    val marked = categories.filter { it.countsAsFees && it.type == TransactionType.EXPENSE }.map { it.id }.toSet()
    return categories.filter { it.type == TransactionType.EXPENSE && (it.id in marked || it.parentId in marked) }
}

/**
 * Confirmed fees from [start] to [end], counted like Stats: [rows] are personal-share rows in one currency. Each row lands in
 * one group. A transfer gives only its recorded fee, whatever its category; an expense counts when its category does, as a
 * card charge if one of [cardIds] paid it. Rows in [debtLinked] are left out: a repayment mixes principal with interest and
 * nothing recorded says how much is which. Groups without rows are left out.
 */
internal fun feeGroups(rows: List<Transaction>, categories: List<Category>, cardIds: Set<Long>, debtLinked: Set<Long>,
                       start: LocalDate, end: LocalDate, zone: TimeZone): List<FeeGroup> {
    val counted = feeCategories(categories)
    val ids = counted.map { it.id }.toSet()
    val names = counted.map { it.name.lowercase() }.toSet()
    // confirmedByDate turns a transfer into an expense for its fee, so its real type has to be read first.
    val transfers = rows.filter { it.type == TransactionType.TRANSFER }.map { it.id }.toSet()
    fun kind(t: Transaction): FeeKind? = when {
        t.id in transfers -> FeeKind.TRANSFER
        t.type != TransactionType.EXPENSE || t.id in debtLinked -> null
        !(t.categoryId?.let { it in ids } ?: (t.category.lowercase() in names)) -> null
        t.accountId in cardIds -> FeeKind.CARD
        else -> FeeKind.OTHER
    }
    val byKind = rows.confirmedByDate(zone).filter { (date, _) -> date in start..end }.map { it.second }
        .sortedByDescending { it.occurredAt }.groupBy(::kind)
    return FeeKind.entries.mapNotNull { kind -> byKind[kind]?.let { FeeGroup(kind, it) } }
}

/** Unpaid debts the person owes that have a fee or interest entered. These are plans, never part of a [FeeGroup]. */
internal fun plannedDebtCosts(statuses: List<DebtStatus>): List<Debt> = statuses
    .filter { it.debt.direction == DebtDirection.I_OWE && !it.paidOff && it.debt.extraCostMinor > 0 }
    .map { it.debt }.sortedBy { it.name.lowercase() }

data class FeeInsightsState(
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val today: LocalDate? = null,
    val groups: List<FeeGroup> = emptyList(),
    val planned: List<Debt> = emptyList(),
    /** Names of the marked categories, without the sub-categories that follow them. */
    val categories: List<String> = emptyList(),
    val accountNames: Map<Long, String> = emptyMap(),
    val accountIcons: Map<Long, String> = emptyMap(),
    val currency: String = Currencies.DEFAULT,
    val hideAmounts: Boolean = true,
    val loaded: Boolean = false,
) {
    val total get() = groups.sumOf { it.total }
}

/** Opens on [start]..[end], the span Stats showed, or this month without one. */
class FeeInsightsModel(repository: TransactionRepository, preferences: AppPreferences, ledger: LedgerRepository, debts: DebtRepository?,
                       start: LocalDate? = null, end: LocalDate? = null, private val currency: String = Currencies.DEFAULT,
                       computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val window = MutableStateFlow<ClosedRange<LocalDate>?>(if (start != null && end != null && start <= end) start..end else null)
    private val debtData = if (debts == null) flowOf(emptyList<Debt>() to emptyList<DebtPayment>())
        else combine(debts.observeDebts(), debts.observePayments(), ::Pair)
    val state = combine(
        combine(repository.observePersonalSpending(debts), repository.observeAll(), ::Pair),
        combine(debtData, repository.observePurchaseShares(), repository.observePurchaseRefunds(), ::Triple),
        combine(ledger.observeAccounts(), ledger.observeCategories(), ::Pair),
        combine(preferences.hideAmounts, localToday(), ::Pair), window,
    ) { (rows, gross), (debt, shares, refunds), (accounts, categories), (hide, today), requested ->
        val (list, links) = debt
        val range = requested ?: LocalDate(today.year, today.month, 1)..today
        val cards = accounts.filter { it.type == AccountType.CARD }.map { it.id }.toSet()
        FeeInsightsState(range.start, range.endInclusive, today,
            groups = feeGroups(rows.inCurrency(currency), categories, cards, linkedToDebts(list, links), range.start, range.endInclusive,
                TimeZone.currentSystemDefault()),
            // Debts are in pesos only.
            planned = if (currency == Currencies.DEFAULT) plannedDebtCosts(debtStatuses(list, links, gross, today, shares, refunds)) else emptyList(),
            categories = categories.filter { it.countsAsFees }.map { it.name }.sortedBy { it.lowercase() },
            accountNames = accounts.associate { it.id to it.name }, accountIcons = accountIcons(accounts),
            currency = currency, hideAmounts = hide, loaded = true)
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), FeeInsightsState())

    fun select(range: ClosedRange<LocalDate>) { window.value = range }
}

/**
 * Recorded fees for a span, grouped by where they were charged, with the transactions behind each group; then the fee and
 * interest entered on unpaid debts, kept apart because no transaction recorded them.
 */
@Composable
fun FeeInsightsScreen(model: FeeInsightsModel, appLabels: Map<String, String> = emptyMap()) {
    ReadContent(model, Modifier.fillMaxSize()) {
        val s by model.state.collectAsState()
        FeeInsightsContent(s, appLabels, model::select, model::navigate)
    }
}

@Composable
internal fun FeeInsightsContent(s: FeeInsightsState, appLabels: Map<String, String>, select: (ClosedRange<LocalDate>) -> Unit, navigate: (String) -> Unit) {
    val start = s.start; val end = s.end; val today = s.today
    if (!s.loaded || start == null || end == null || today == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.semantics { contentDescription = "Loading fees" })
        }
        return
    }
    var open by rememberSaveable { mutableStateOf(emptyList<FeeKind>()) }
    val hidden = s.hideAmounts
    val span = dateRangeLabel(start..end, today)
    val note = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stackAmount = maxWidth < TransactionRowStackWidth
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.lg,
            bottom = Space.lg + LocalBottomNavigationClearance.current), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item {
                val spans = datePresets(today).map { it.label to it.range } + ("This year" to LocalDate(today.year, Month.JANUARY, 1)..today)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    if (spans.none { it.second == start..end }) FilterChip(selected = true, onClick = {}, label = { Text(span) })
                    spans.forEach { (label, range) ->
                        FilterChip(selected = range == start..end, onClick = { select(range) }, label = { Text(label) })
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
                    Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text("Recorded · $span", style = MaterialTheme.typography.titleMedium)
                        Text(money(s.total, s.currency), style = MaterialTheme.typography.headlineMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                        Text("Confirmed transactions only. Transfer amounts aren't counted, and neither are repayments linked to a debt, " +
                            "because they mix principal and interest.", style = note, color = muted)
                    }
                }
            }
            if (s.groups.isEmpty()) item {
                Text("No fees recorded for $span.", Modifier.padding(horizontal = Space.xs, vertical = Space.sm),
                    style = MaterialTheme.typography.bodyMedium, color = muted)
            }
            s.groups.forEach { group ->
                val expanded = group.kind in open
                item(key = "group:${group.kind}") {
                    val rotation by animateFloatAsState(if (expanded) 180f else 0f, label = "expand")
                    val count = "${group.sources.size} ${if (group.sources.size == 1) "transaction" else "transactions"}"
                    AmountRow(group.kind.label, count, money(group.total, s.currency), stackAmount, hidden,
                        Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                        icon = { Icon(painterResource(Res.drawable.symbol_expand_more), null, Modifier.rotate(rotation)) }) {
                        open = if (expanded) open - group.kind else open + group.kind
                    }
                }
                if (expanded) items(group.sources, key = { it.id }) { t ->
                    TransactionRow(t, appLabels, { navigate("edit/${t.id}") }, modifier = Modifier.animateItem(), accountNames = s.accountNames,
                        accountIcons = s.accountIcons, hideAmount = hidden, stackAmount = stackAmount)
                }
            }
            item {
                ListItem(
                    onClick = { navigate("categories") },
                    modifier = Modifier.padding(top = Space.sm).clip(MaterialTheme.shapes.large),
                    content = { Text("Fee categories") },
                    supportingContent = { Text(if (s.categories.isEmpty()) "None yet. To count card interest, annual fees or loan fees, open an expense category and turn on Counts as fees and borrowing costs."
                        else s.categories.joinToString()) },
                    trailingContent = { Icon(painterResource(Res.drawable.symbol_chevron_right), null) },
                )
            }
            if (s.currency == Currencies.DEFAULT) {
                item { SectionHeader("Planned debt costs", topPadding = Space.md) }
                item {
                    Text(if (s.planned.isEmpty()) "No unpaid debt you owe has a fee or interest entered."
                        else "What you entered for debts you still owe, over their whole term. Not part of the recorded total. " +
                            "A cost you also recorded as a transaction shows in both places.",
                        Modifier.padding(horizontal = Space.xs), style = note, color = muted)
                }
                items(s.planned, key = { "debt:${it.id}" }) { debt ->
                    val parts = if (debt.feeMinor == 0L) "Interest and fees, as entered"
                        else listOfNotNull("Fee ${money(debt.feeMinor)}", debt.interestMinor.takeIf { it > 0 }?.let { "interest ${money(it)}" }).joinToString(" · ")
                    AmountRow(debt.name, parts, money(debt.extraCostMinor), stackAmount, hidden, moneyInSupport = debt.feeMinor > 0,
                        icon = { Icon(painterResource(Res.drawable.symbol_chevron_right), null) }) { navigate("debt/${debt.id}") }
                }
            }
        }
    }
}

@Composable
private fun AmountRow(title: String, supporting: String, amount: String, stackAmount: Boolean, hidden: Boolean, modifier: Modifier = Modifier,
                      moneyInSupport: Boolean = false, icon: @Composable () -> Unit, open: () -> Unit) {
    val figure: @Composable () -> Unit = {
        Text(amount, style = MaterialTheme.typography.titleMedium.tabular(), color = MaterialTheme.colorScheme.onSurface, modifier = hiddenMoneyModifier(hidden))
    }
    ListItem(
        onClick = open,
        modifier = modifier.clip(MaterialTheme.shapes.large),
        content = { Text(title) },
        supportingContent = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(supporting, style = MaterialTheme.typography.bodyMedium.tabular(), modifier = hiddenMoneyModifier(hidden && moneyInSupport))
                if (stackAmount) figure()
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (!stackAmount) figure()
                icon()
            }
        },
    )
}
