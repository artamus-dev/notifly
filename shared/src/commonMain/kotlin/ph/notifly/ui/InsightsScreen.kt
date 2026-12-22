@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringArrayResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.animation.core.Animatable
import ph.notifly.domain.model.Currencies
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.koalaplot.core.pie.DefaultSlice
import io.github.koalaplot.core.pie.PieChart
import io.github.koalaplot.core.style.KoalaPlotTheme
import io.github.koalaplot.core.util.ExperimentalKoalaPlotApi
import io.androidpoet.drafter.sankey.SankeyChart
import io.androidpoet.drafter.sankey.SankeyChartRenderer
import io.androidpoet.drafter.sankey.model.SankeyData
import io.androidpoet.drafter.sankey.model.SankeyLink
import io.androidpoet.drafter.sankey.model.SankeyNode
import io.androidpoet.drafter.theme.DrafterTheme
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.satSub
import ph.notifly.domain.model.BudgetCadence
import ph.notifly.domain.model.PayPeriod
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.sankeyPalettes
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.balance
import ph.notifly.ui.theme.voice

/**
 * Shows a period overview and current-month budgets, then Expenses or Income analysis, followed by
 * supplementary flow, account balances and year review. Renders nothing until the selected window is available. Selection and navigation,
 * including to budget setup, go through [model]; [appLabels] maps source package names to app display labels.
 */
@Composable
fun InsightsScreen(model: InsightsModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var picking by rememberSaveable { mutableStateOf(false) }
    // Charts and meters redraw from zero for new data: a visit, a tab switch or a range change.
    val growth = remember(tab, s.range) { Animatable(0f) }
    LaunchedEffect(growth) { growth.animateTo(1f, tween(700, easing = EmphasizedDecelerate)) }
    val grow: () -> Float = { growth.value }
    if (read.failed && !read.loaded) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    val w = s.selected ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    val span = rangeNoun(w, s.range)
    val compared = comparedNoun(w, s.range)
    val rolling = s.range as? InsightRange.Rolling
    val pay = s.payPeriod.takeIf { s.range == InsightRange.PayCycle }
    val hidden = s.hideAmounts
    val categorySlots = categoryColorSlots(s.windows.map { window ->
        (if (tab == 0) window.categories else window.incomeCategories).map { it.category }
    } + listOf((if (tab == 0) w.categories else w.incomeCategories).map { it.category }), MaterialTheme.accents.categories.size)
    if (picking) RangePickerDialog(s.range as? InsightRange.Custom, w, today, onDismiss = { picking = false }) { model.select(it) }
    val full = StaggeredGridItemSpan.FullLine
    CompositionLocalProvider(LocalInsightCurrency provides s.currency) {
    LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(360.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.lg + LocalBottomNavigationClearance.current),
        verticalItemSpacing = Space.md, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        if (read.failed) item(span = full) { ReadErrorBanner(true, model::retryRead) }
        if (s.otherCurrencies.isNotEmpty()) item(span = full) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                (listOf(Currencies.DEFAULT) + s.otherCurrencies).forEach { code ->
                    FilterChip(selected = s.currency == code, onClick = { model.selectCurrency(code) }, label = { Text(code) })
                }
            }
        }
        item(span = full) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                FilterChip(selected = s.range == InsightRange.CalendarMonth,
                    onClick = { model.select(InsightRange.CalendarMonth) }, label = { Text("This month") })
                FilterChip(
                    selected = s.range == InsightRange.PayCycle,
                    onClick = { if (s.hasPaySchedule) model.select(InsightRange.PayCycle) else model.navigate("pay-schedule") },
                    label = { Text(if (s.hasPaySchedule) "Pay period" else "Set pay period") },
                    leadingIcon = { Icon(painterResource(Res.drawable.symbol_payments), null, Modifier.size(18.dp)) },
                )
                INSIGHT_WINDOWS.forEach { days ->
                    FilterChip(selected = rolling?.days == days, onClick = { model.days(days) }, label = { Text("$days days") })
                }
                val custom = s.range as? InsightRange.Custom
                FilterChip(
                    selected = custom != null,
                    onClick = { picking = true },
                    label = { Text(custom?.let { "${shortDate(it.start)} – ${shortDate(it.end)}" } ?: "Custom") },
                    leadingIcon = { Icon(painterResource(Res.drawable.symbol_date_range), null, Modifier.size(18.dp)) },
                )
            }
        }
        if (s.pending > 0) item(span = full) {
            ListItem(
                onClick = { model.navigate("transactions?filter=review") },
                modifier = Modifier.clip(MaterialTheme.shapes.large),
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                leadingContent = { StatusMark(confirmed = false) },
                content = { Text("${s.pending} awaiting review ${if (s.pending == 1) "isn't" else "aren't"} counted", color = MaterialTheme.colorScheme.onTertiaryContainer) },
                supportingContent = { Text("Confirm them to include them here", color = MaterialTheme.colorScheme.onTertiaryContainer) },
            )
        }
        item(span = full) { CashFlowCard(w, span, compared, hidden, s.loaded) }
        item(span = full) {
            Text("Spending reflects your share after refunds on the purchase date. Shared repayments and refunds are excluded from income.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (pay != null) item(span = full) { PayPeriodCard(pay, w, today, hidden) { model.navigate("pay-schedule") } }
        s.month?.let { month ->
            item(span = full) {
                SectionHeader(if (s.budgetCadence == BudgetCadence.MONTHLY) "This month's budgets" else "${budgetPeriodAdjective(s.budgetCadence)} budgets", topPadding = Space.md)
            }
            item { BudgetCard(month, s.budget, s.capCarry, s.budgetCadence, s.budgetPeriod, hidden, grow) { model.navigate("budgets") } }
            if (s.categoryBudgets.isNotEmpty() || s.groupBudgets.isNotEmpty()) item {
                CategoryBudgetCard(month, s.categoryBudgets, s.categoryCarry, s.groupBudgets, s.budgetCadence, hidden, grow) { model.navigate("budgets") }
            }
        }
        item(span = full) {
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf("Expenses", "Income").forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                }
            }
        }
        val bucketEnd = if (w.end == today) "Today" else shortDate(w.end)
        if (tab == 0) {
            item { Box(Modifier.padding(top = 12.dp)) {
                CategoryCard("Spending by category", span, compared, w.categories, w.current.spent, "spending", "spent", lowerIsBetter = true, hidden, grow, categorySlots,
                    s.parentIds) { model.navigate("insights/category/$it?start=${w.start.toEpochDays()}&end=${w.end.toEpochDays()}${w.previousStart?.let { p -> "&prev=${p.toEpochDays()}" }.orEmpty()}&cur=${s.currency}") }
            } }
            item { Box(Modifier.padding(top = 12.dp)) {
                DailyBarsCard(barCadence(w.days), "spending", barBuckets(w.daily, w.start), shortDate(w.start), bucketEnd, "No spending in $span",
                    MaterialTheme.colorScheme.primary, hidden, grow)
            } }
            if (rolling != null) item { Box(Modifier.padding(top = 12.dp)) { PaceCard(s.windows, rolling.days, model::days, hidden) } }
            if (s.tagSpending.isNotEmpty()) item { Box(Modifier.padding(top = 12.dp)) {
                TagSpendCard(s.tagSpending, span, hidden) { model.navigate("transactions?filter=tag:$it:${w.start}:${w.end}") }
            } }
            if (w.largest.isNotEmpty()) {
                item(span = full) { SectionHeader("Largest expenses · $span", topPadding = 12.dp) }
                items(w.largest, key = { it.id }, span = { full }) { t -> TransactionRow(t, appLabels, { model.navigate("edit/${t.id}") }, hideAmount = hidden) }
            }
        } else if (w.current.income == 0L) {
            item(span = full) { EmptyState("No income in $span", "Confirmed income shows up here.") }
        } else {
            item { Box(Modifier.padding(top = 12.dp)) {
                CategoryCard("Income by category", span, compared, w.incomeCategories, w.current.income, "income", "received", lowerIsBetter = false, hidden, grow, categorySlots,
                    s.incomeParentIds) { model.navigate("insights/category/$it?start=${w.start.toEpochDays()}&end=${w.end.toEpochDays()}${w.previousStart?.let { p -> "&prev=${p.toEpochDays()}" }.orEmpty()}&cur=${s.currency}") }
            } }
            item { Box(Modifier.padding(top = 12.dp)) {
                DailyBarsCard(barCadence(w.days), "income", barBuckets(w.dailyIncome, w.start), shortDate(w.start), bucketEnd, "No income in $span",
                    MaterialTheme.accents.income, hidden, grow)
            } }
            item(span = full) { SectionHeader("Largest income · $span", topPadding = 12.dp) }
            items(w.largestIncome, key = { it.id }, span = { full }) { t -> TransactionRow(t, appLabels, { model.navigate("edit/${t.id}") }, hideAmount = hidden) }
        }
        item(span = full) { SectionHeader("More stats", topPadding = Space.md) }
        if (s.currency == Currencies.DEFAULT) item(span = full) {
            ListItem(
                onClick = { model.navigate("weekly-summary") },
                modifier = Modifier.clip(MaterialTheme.shapes.large),
                content = { Text("Weekly summary") },
                supportingContent = { Text("Last week's changes, fees, reviews and statement reminders") },
                trailingContent = { Icon(painterResource(Res.drawable.symbol_chevron_right), null) },
            )
        }
        item(span = full) {
            ListItem(
                onClick = { model.navigate("insights/fees?start=${w.start.toEpochDays()}&end=${w.end.toEpochDays()}&cur=${s.currency}") },
                modifier = Modifier.clip(MaterialTheme.shapes.large),
                content = { Text("Fees and borrowing costs") },
                supportingContent = { Text(if (s.currency == Currencies.DEFAULT) "Transfer fees, card charges and what your debts cost" else "Transfer fees and other charges") },
                trailingContent = { Icon(painterResource(Res.drawable.symbol_chevron_right), null) },
            )
        }
        if (w.current.income > 0L || w.current.spent > 0L) item(span = full) {
            IncomeExpenseFlowCard(w, span, hidden)
        }
        s.netPosition?.takeIf { it.items.isNotEmpty() && s.currency == Currencies.DEFAULT }?.let { net -> item(span = full) { NetPositionCard(net, hidden, grow) } }
        if (s.accounts.isNotEmpty()) item { AccountsCard(s.accounts, hidden) }
        if (s.years.isNotEmpty() && s.currency == Currencies.DEFAULT) item(span = full) { YearCard(s.years, s.yearConfirmed, today) { model.navigate("year/$it") } }

    }
    }
}

private val LocalInsightCurrency = compositionLocalOf { Currencies.DEFAULT }

/** Insights reports one currency at a time; every amount on these screens is in [LocalInsightCurrency]. */
@Composable
private fun insightMoney(minor: Long) = money(minor, LocalInsightCurrency.current)

/** Shows confirmed income flowing through the selected period into spending and any remainder. */
@Composable
internal fun IncomeExpenseFlowCard(
    window: WindowInsights,
    span: String,
    hidden: Boolean,
) {
    val flow = incomeExpenseSankeyData(window)
    val renderer = remember(flow.data) {
        SankeyChartRenderer(flow.data.copy(nodes = flow.data.nodes.map { it.copy(label = "") }))
    }
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Where money went · $span", style = MaterialTheme.typography.titleMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Column(Modifier.weight(1f)) {
                    Text("Income", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(insightMoney(window.current.income), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                }
                Column(Modifier.weight(1f)) {
                    Text("Spent", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(insightMoney(window.current.spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                }
                if (window.current.income > window.current.spent) Column(Modifier.weight(1f)) {
                    Text("Left over", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(insightMoney(window.current.income - window.current.spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                }
            }
            val currency = LocalInsightCurrency.current
            DrafterTheme(dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
                SankeyChart(
                    renderer = renderer,
                    modifier = Modifier.fillMaxWidth().height(300.dp).semantics {
                        contentDescription = "Income to spending flow for $span. " +
                            (if (hidden) "Amounts hidden. " else "") +
                            flow.legend.joinToString { item ->
                                if (hidden) item.label else "${item.label} ${money(item.amount, currency)}"
                            }
                    },
                    animate = true,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Space.md),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
                maxItemsInEachRow = 2,
            ) {
                flow.legend.forEach { item ->
                    Row(Modifier.fillMaxWidth(0.48f), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(item.color))
                        Spacer(Modifier.width(Space.sm))
                        Column(Modifier.weight(1f)) {
                            Text(item.label, style = MaterialTheme.typography.labelSmall)
                            Text(insightMoney(item.amount), style = MaterialTheme.typography.bodySmall.tabular(),
                                modifier = hiddenMoneyModifier(hidden))
                        }
                    }
                }
            }
            if (window.current.spent > window.current.income) {
                Text("Spending above income is the gap between this period’s spending and income.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Creates a balanced three-column flow using exact Long sums. Drafter needs Float link widths, so
 * only the final, dimensionless chart weights use floating-point division.
 */
@Composable
private fun incomeExpenseSankeyData(
    window: WindowInsights,
): IncomeExpenseSankey {
    data class Bucket(val label: String, val amount: Long, val color: Color)

    val (incomeColors, expenseColors) = MaterialTheme.accents.sankeyPalettes()
    fun topBuckets(shares: List<CategorySpend>, colors: List<Color>): List<Bucket> {
        val sorted = shares.filter { it.spent > 0L }.sortedByDescending { it.spent }
        val shown = if (sorted.size <= 6) sorted else sorted.take(5)
        val indices = sankeyBucketColorIndices(shown.map { it.category }, colors.size)
        fun bucket(share: CategorySpend) = Bucket(share.category, share.spent, colors[indices.getValue(share.category)])
        if (sorted.size <= 6) return sorted.map(::bucket)
        val visible = shown.map(::bucket)
        return visible + Bucket("Other categories", sorted.drop(5).sumOf { it.spent }, colors.last())
    }

    val income = topBuckets(window.incomeCategories, incomeColors)
    val expenses = topBuckets(window.categories, expenseColors)
    val incomeTotal = window.current.income
    val expenseTotal = window.current.spent
    val balance = sankeyBalanceAmounts(incomeTotal, expenseTotal)
    val throughput = balance.throughput
    val nodes = mutableListOf<SankeyNode>()
    val links = mutableListOf<SankeyLink>()
    val legend = mutableListOf<FlowLegendItem>()
    fun addNode(id: String, label: String, column: Int, amount: Long, color: Color) {
        nodes += SankeyNode(id, label, column = column, color = color)
        legend += FlowLegendItem(label, amount, color)
    }

    income.forEachIndexed { index, bucket ->
        val id = "income_$index"
        addNode(id, bucket.label, column = 0, amount = bucket.amount, color = bucket.color)
        links += SankeyLink(id, "inflow", sankeyWeight(bucket.amount, throughput))
    }
    val unlistedIncome = incomeTotal - income.sumOf { it.amount }
    if (unlistedIncome > 0L) {
        addNode("income_other", "Other income", column = 0, amount = unlistedIncome, color = incomeColors.first())
        links += SankeyLink("income_other", "inflow", sankeyWeight(unlistedIncome, throughput))
    }
    val spendingAboveIncome = balance.spendingAboveIncome
    if (spendingAboveIncome > 0L) {
        addNode("spending_above_income", "Spending above income", column = 0, amount = spendingAboveIncome,
            color = expenseColors.first())
        links += SankeyLink("spending_above_income", "inflow", sankeyWeight(spendingAboveIncome, throughput))
    }
    addNode("inflow", "Available", column = 1, amount = throughput, color = MaterialTheme.colorScheme.outline)

    expenses.forEachIndexed { index, bucket ->
        val id = "expense_$index"
        addNode(id, bucket.label, column = 2, amount = bucket.amount, color = bucket.color)
        links += SankeyLink("inflow", id, sankeyWeight(bucket.amount, throughput))
    }
    val unlistedExpense = expenseTotal - expenses.sumOf { it.amount }
    if (unlistedExpense > 0L) {
        addNode("expense_other", "Other spending", column = 2, amount = unlistedExpense,
            color = expenseColors.last())
        links += SankeyLink("inflow", "expense_other", sankeyWeight(unlistedExpense, throughput))
    }
    val leftOver = balance.leftOver
    if (leftOver > 0L) {
        addNode("left_over", "Left over", column = 2, amount = leftOver, color = incomeColors.first())
        links += SankeyLink("inflow", "left_over", sankeyWeight(leftOver, throughput))
    }
    return IncomeExpenseSankey(SankeyData(nodes = nodes, links = links), legend)
}

private data class FlowLegendItem(val label: String, val amount: Long, val color: Color)
private data class IncomeExpenseSankey(val data: SankeyData, val legend: List<FlowLegendItem>)

internal fun sankeyWeight(part: Long, whole: Long): Float =
    if (part <= 0L || whole <= 0L) 0f else (part.toDouble() / whole.toDouble()).toFloat()

internal data class SankeyBalanceAmounts(
    val throughput: Long,
    val spendingAboveIncome: Long,
    val leftOver: Long,
)

internal fun sankeyBalanceAmounts(income: Long, spending: Long) = SankeyBalanceAmounts(
    throughput = maxOf(income, spending),
    spendingAboveIncome = (spending - income).coerceAtLeast(0L),
    leftOver = (income - spending).coerceAtLeast(0L),
)

/** One parent category's spend split across itself and its sub-categories, over a window chosen with the chips. */
@Composable
fun CategoryBreakdownScreen(model: CategoryBreakdownModel) {
    ReadContent(model, Modifier.fillMaxSize()) { CategoryBreakdownScreenContent(model) }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
private fun CategoryBreakdownScreenContent(model: CategoryBreakdownModel) {
    val s by model.state.collectAsState()
    val growth = remember(s.start, s.end) { Animatable(0f) }
    LaunchedEffect(growth) { growth.animateTo(1f, tween(700, easing = EmphasizedDecelerate)) }
    val start = s.start; val end = s.end; val today = s.today
    if (!s.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = "Loading category insights" })
        }
        return
    }
    val read by model.readState.collectAsState()
    if (start == null || end == null || today == null) {
        if (!read.failed) EmptyState("This category is gone.", "It may have been deleted.", Modifier.fillMaxSize()) {
            FilledTonalButton(onClick = { model.navigate("insights") }) { Text("Back to Stats") }
        }
        return
    }
    val days = start.daysUntil(end) + 1
    val span = if (end == today && days in INSIGHT_WINDOWS) "the last $days days" else "${shortDate(start)} – ${shortDate(end)}"
    val compared = s.previousStart?.let { p -> "${shortDate(p)} – ${shortDate(minOf(p.plus(days - 1, DateTimeUnit.DAY), start.minus(1, DateTimeUnit.DAY)))}" } ?: "the span before"
    val slots = categoryColorSlots(listOf(s.shares.map { it.category }), MaterialTheme.accents.categories.size)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.lg,
        bottom = Space.lg + LocalBottomNavigationClearance.current), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        item { Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            INSIGHT_WINDOWS.forEach { n ->
                FilterChip(selected = end == today && days == n, onClick = { model.days(n) }, label = { Text("$n days") })
            }
            if (end != today || days !in INSIGHT_WINDOWS) FilterChip(selected = true, onClick = {}, label = { Text(span) })
        } }
        item { CompositionLocalProvider(LocalInsightCurrency provides s.currency) { CategoryCard(s.parent, span, compared, s.shares, s.total, if (s.income) "income" else "spending",
            if (s.income) "received" else "spent", lowerIsBetter = !s.income, s.hideAmounts, { growth.value }, slots) } }
    }
}

/** Words for the range as the figures describe it, e.g. "the last 7 days" or "Mar 1 – Apr 15". */
private fun rangeNoun(w: WindowInsights, range: InsightRange) = when (range) {
    InsightRange.CalendarMonth -> "this month"
    is InsightRange.Rolling -> "the last ${w.days} days"
    InsightRange.PayCycle -> "this pay period"
    is InsightRange.Custom -> "${shortDate(w.start)} – ${shortDate(w.end)}"
}

/** The span the figures are compared with; a pay period compares with the same point in the last one. */
private fun comparedNoun(w: WindowInsights, range: InsightRange) = when (range) {
    InsightRange.CalendarMonth -> "the same point last month"
    is InsightRange.Rolling, is InsightRange.Custom -> "the previous ${w.days} days"
    InsightRange.PayCycle -> "the same point last pay period"
}

private fun barCadence(days: Int) = when {
    days <= 62 -> "Daily"
    days <= 186 -> "Weekly"
    else -> "Monthly"
}

private fun weekdayShort(date: LocalDate) = date.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }

/** Stops the picker at today; [lastMillis] is today's UTC midnight, matching the picker's date millis. */
internal class NotAfter(private val lastMillis: Long) : SelectableDates {
    override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= lastMillis
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangePickerDialog(current: InsightRange.Custom?, w: WindowInsights, today: LocalDate, onDismiss: () -> Unit, onPick: (InsightRange.Custom) -> Unit) {
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = (current?.start ?: w.start).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        initialSelectedEndDateMillis = (current?.end ?: w.end).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        selectableDates = NotAfter(today.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()),
    )
    DatePickerDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(enabled = picker.selectedStartDateMillis != null && picker.selectedEndDateMillis != null, onClick = {
            val start = picker.selectedStartDateMillis ?: return@TextButton
            val end = picker.selectedEndDateMillis ?: return@TextButton
            onPick(InsightRange.Custom(Instant.fromEpochMilliseconds(start).toLocalDateTime(TimeZone.UTC).date,
                Instant.fromEpochMilliseconds(end).toLocalDateTime(TimeZone.UTC).date))
            onDismiss()
        }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }) {
        PickerTypography { DateRangePicker(state = picker, title = null, headline = null, showModeToggle = false) }
    }
}

/** The pay period in view: when the next payday lands and what is left of the period's income until then. */
@Composable
private fun PayPeriodCard(pay: PayPeriod, w: WindowInsights, today: LocalDate, hidden: Boolean, edit: () -> Unit) {
    val daysLeft = today.daysUntil(pay.next)
    val left = w.current.income - w.current.spent
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Next payday", style = MaterialTheme.typography.labelMedium)
                    Text("${weekdayShort(pay.next)} ${shortDate(pay.next)} · in $daysLeft ${if (daysLeft == 1) "day" else "days"}",
                        style = MaterialTheme.typography.titleMedium.tabular())
                }
                TextButton(onClick = edit) { Text("Edit schedule") }
            }
            Text("Spent since ${shortDate(pay.start)}: ${insightMoney(w.current.spent)}", style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
            if (left > 0L) Text("${insightMoney(left)} left · about ${insightMoney(left / daysLeft)}/day until payday",
                style = MaterialTheme.typography.bodyMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
        }
    }
}

/** Entry to the year-in-review deck: a line for the newest year with confirmed rows, and a chip per year. */
@Composable
private fun YearCard(years: List<Int>, confirmed: Int, today: LocalDate, open: (Int) -> Unit) {
    val latest = years.first()
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("Year in review", style = MaterialTheme.typography.titleMedium)
            Text(if (latest == today.year) "Your $latest so far" else "Your $latest", style = MaterialTheme.typography.voice)
            Text("$confirmed confirmed ${if (confirmed == 1) "transaction" else "transactions"}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                years.forEach { year -> AssistChip(onClick = { open(year) }, label = { Text("$year") }) }
            }
        }
    }
}

internal fun shortDate(date: LocalDate) = "${date.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${date.day}"

internal fun dateWithYear(date: LocalDate) = "${shortDate(date)} ${date.year}"

/** [shortDate] with month abbreviations from the app's locale; screens not yet localized keep [shortDate]. */
@Composable
internal fun rememberLocalShortDate(): (LocalDate) -> String {
    val months = stringArrayResource(Res.array.month_short)
    return remember(months) { { date -> "${months[date.month.ordinal]} ${date.day}" } }
}

/** Display-only ratio for progress bars; money itself stays in Long. */
internal fun ratio(part: Long, whole: Long) = if (whole <= 0L) 0f else
    (part.coerceIn(0L, whole).toULong() * 1000UL / whole.toULong()).toInt() / 1000f

/** The brand's flat 6dp bar: no gap or stop dot, so a full budget reads as one solid line. */
@Composable
internal fun Meter(progress: Float, color: Color, modifier: Modifier = Modifier, grow: () -> Float = { 1f }) {
    LinearProgressIndicator(progress = { progress * grow() }, modifier = modifier.fillMaxWidth().height(6.dp), color = color,
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, gapSize = 0.dp, drawStopIndicator = {})
}

/**
 * Percent change against the previous window; [compared] names that window, or null for the terse form.
 * A zero previous value shows a neutral empty/new label instead of a percentage.
 * [lowerIsBetter] makes decreases favorable; false makes increases favorable.
 */
@Composable
private fun Change(current: Long, previous: Long, compared: String?, lowerIsBetter: Boolean = true) {
    val change = percentChange(current, previous)
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    val (text, color) = when {
        change == null && current == 0L -> (if (compared == null) "—" else "Nothing in either period") to neutral
        change == null -> (if (compared == null) "New" else "Nothing in $compared") to neutral
        change == 0L -> (if (compared == null) "No change" else "Same as $compared") to neutral
        else -> "${if (change > 0) "▲" else "▼"} ${abs(change)}%${compared?.let { " vs $it" }.orEmpty()}" to
            if ((change > 0) == lowerIsBetter) MaterialTheme.accents.expense else MaterialTheme.accents.income
    }
    Text(text, style = MaterialTheme.typography.bodySmall.tabular(), color = color,
        modifier = Modifier.semantics { contentDescription = text.replace("▲", "up").replace("▼", "down") })
}

/** Shows signed net cash flow, income, and spending against the preceding equally sized window. */
@Composable
private fun CashFlowCard(w: WindowInsights, span: String, compared: String, hidden: Boolean, loaded: Boolean) {
    val net = w.current.net
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Income less spending · $span", style = MaterialTheme.typography.titleMedium)
            val color = when {
                net > 0 -> MaterialTheme.accents.income
                net < 0 -> MaterialTheme.accents.expense
                else -> MaterialTheme.colorScheme.onSurface
            }
            CountUpMoney(net, "insights-net", loaded, hidden, color.copy(alpha = 0.55f), MaterialTheme.typography.balance,
                prefix = if (net > 0) "+" else "", color = color, currency = LocalInsightCurrency.current)
            Text("Net for $compared: ${signedMoney(w.previous.net, LocalInsightCurrency.current)}", style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
            HorizontalDivider(Modifier.padding(vertical = Space.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                Column(Modifier.weight(1f)) {
                    Text("Money in", style = MaterialTheme.typography.labelMedium)
                    Text(insightMoney(w.current.income), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    Change(w.current.income, w.previous.income, null, lowerIsBetter = false)
                }
                Column(Modifier.weight(1f)) {
                    Text("Money out", style = MaterialTheme.typography.labelMedium)
                    Text(insightMoney(w.current.spent), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    Change(w.current.spent, w.previous.spent, null)
                }
            }
            Text("Compared with $compared. Transfer amounts aren't counted; fees count as spending.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Space.sm))
        }
    }
}

/**
 * One bar per bucket from [barBuckets] with a dashed average line; tap a bar to read its span. [cadence] is
 * Daily, Weekly or Monthly and names the bars; [startLabel] and [endLabel] sit under the chart's ends.
 */
@Composable
private fun DailyBarsCard(cadence: String, noun: String, bars: List<Bar>, startLabel: String, endLabel: String, emptyText: String,
                          bar: Color, hidden: Boolean, grow: () -> Float) {
    val title = "$cadence $noun"
    val values = bars.map { it.amount }
    val days = values.size
    var picked by remember(title, bars) { mutableStateOf<Int?>(null) }
    val peak = values.max()
    val average = values.sum() / days
    val unit = when (cadence) { "Daily" -> "day"; "Weekly" -> "week"; else -> "month" }
    fun span(bucket: Bar) = if (bucket.from == bucket.to) shortDate(bucket.from) else "${shortDate(bucket.from)} – ${shortDate(bucket.to)}"
    val detail = picked?.let { "${span(bars[it])}: ${insightMoney(values[it])}" }
        ?: if (peak == 0L) emptyText
        else "Average ${insightMoney(average)} per $unit (dashed line) · peak ${insightMoney(peak)} ${if (unit == "day") "on" else "in"} ${span(bars[values.indexOf(peak)])}"
    val showsAmount = peak > 0L || picked != null
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    val guide = MaterialTheme.colorScheme.outline
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (showsAmount) hiddenMoneyModifier(hidden) else Modifier)
            Canvas(Modifier.fillMaxWidth().height(128.dp)
                .pointerInput(bars) {
                    detectTapGestures { tap ->
                        val index = (tap.x / size.width * days).toInt().coerceIn(0, days - 1)
                        picked = if (picked == index) null else index
                    }
                }
                .semantics {
                    val context = if (hidden && showsAmount) {
                        "${picked?.let { span(bars[it]) } ?: span(bars[values.indexOf(peak)])}: Amount hidden"
                    } else detail
                    contentDescription = "$title chart. $context"
                    customActions = listOf(
                        CustomAccessibilityAction("Next $unit") { picked = ((picked ?: -1) + 1) % days; true },
                        CustomAccessibilityAction("Previous $unit") { picked = ((picked ?: days) - 1 + days) % days; true },
                        CustomAccessibilityAction("Show average and peak") { picked = null; true },
                    )
                }
            ) {
                val g = grow()
                val slot = size.width / days
                val barWidth = slot * 0.6f
                val scale = if (peak == 0L) 0f else size.height / peak
                val radius = CornerRadius(minOf(barWidth / 2, 4.dp.toPx()))
                values.forEachIndexed { i, value ->
                    val height = maxOf(value * scale, 2.dp.toPx()) * stagger(g, i, days)
                    drawRoundRect(
                        color = when {
                            value == 0L -> empty
                            picked == null || picked == i -> bar
                            else -> bar.copy(alpha = 0.35f)
                        },
                        topLeft = Offset(i * slot + (slot - barWidth) / 2, size.height - height),
                        size = Size(barWidth, height),
                        cornerRadius = radius,
                    )
                }
                if (peak > 0L) {
                    val y = size.height - average * scale
                    drawLine(guide.copy(alpha = guide.alpha * g), Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(startLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(endLabel, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Share of the entrance sweep spent staggering bar starts left to right; the last bar still finishes with the sweep. */
private const val STAGGER_SPREAD = 0.4f

/** Entrance progress 0..1 of bar [i] of [n] given overall [grow]. */
private fun stagger(grow: Float, i: Int, n: Int) = ((grow - STAGGER_SPREAD * i / n) / (1f - STAGGER_SPREAD)).coerceIn(0f, 1f)

/**
 * Shows spending totals and daily averages for [windows], ordered shortest to longest by the caller.
 * [selected] is a day count; tapping a row passes its day count to [select]. The first and last
 * averages are compared only when the last window has prior cash flow and a nonzero daily average.
 *
 * @throws NoSuchElementException if [windows] is empty.
 * @throws ArithmeticException if a window has zero days.
 */
@Composable
private fun PaceCard(windows: List<WindowInsights>, selected: Int, select: (Int) -> Unit, hidden: Boolean) {
    val recent = windows.first()
    val baseline = windows.last()
    // Without history before the longest window its average is diluted by days that predate any data.
    val change = if (baseline.previous == CashFlow()) null else percentChange(recent.dailyAverage, baseline.dailyAverage)
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(top = Space.xl, bottom = 10.dp)) {
            Column(Modifier.padding(start = Space.xl, end = Space.xl, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Spending pace", style = MaterialTheme.typography.titleMedium)
                Text(when {
                    change == null -> "Average spending per day. A pace comparison appears once you have over ${baseline.days} days of history."
                    abs(change) < 5 -> "Your last ${recent.days} days match your ${baseline.days}-day daily average."
                    change > 0 -> "Your last ${recent.days} days cost $change% more per day than your ${baseline.days}-day average."
                    else -> "Your last ${recent.days} days cost ${-change}% less per day than your ${baseline.days}-day average."
                }, style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            windows.forEach { w ->
                Row(
                    Modifier.fillMaxWidth()
                        .selectable(selected = w.days == selected, onClick = { select(w.days) }, role = Role.Tab)
                        .background(if (w.days == selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0f))
                        .padding(horizontal = Space.xl, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Last ${w.days} days", style = MaterialTheme.typography.bodyLarge)
                        Text("${insightMoney(w.dailyAverage)}/day", style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = hiddenMoneyModifier(hidden))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(insightMoney(w.current.spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                        Change(w.current.spent, w.previous.spent, "the previous ${w.days} days")
                    }
                }
            }
        }
    }
}

/**
 * Shows month-to-date spending and its month-end projection against [budget], in centavos.
 * A null budget shows a setup prompt; otherwise shows the remainder or overspend and daily allowance,
 * including today. The budget action invokes [edit].
 *
 * @throws ArithmeticException if [m] has a zero day, or zero days left when computing the allowance.
 */
@Composable
private fun BudgetCard(m: MonthInsights, budget: Long?, carry: Long, cadence: BudgetCadence, period: PayPeriod?, hidden: Boolean, grow: () -> Float, edit: () -> Unit) {
    val amount = hiddenMoneyModifier(hidden)
    val spent = m.flow.spent
    val monthly = cadence == BudgetCadence.MONTHLY
    val soFar = if (monthly) "this month" else thisBudgetPeriod(cadence)
    val end = if (monthly) "month end" else "period end"
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${budgetPeriodAdjective(cadence)} budget", style = MaterialTheme.typography.titleMedium)
                    if (!monthly && period != null) Text("${shortDate(period.start)} – ${shortDate(period.next.minus(1, DateTimeUnit.DAY))}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = edit) { Text(if (budget == null) "Set budget" else "Edit") }
            }
            if (budget == null) {
                Text("You've spent ${insightMoney(spent)} so far $soFar.", style = LocalTextStyle.current.tabular(), modifier = amount)
                Text("At this pace: ${insightMoney(m.projected)} by $end. Set a budget to see what's left per day.",
                    style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
            } else {
                val over = spent > budget || budget < 0L
                val trendingOver = m.projected > budget
                // A meter would show carried-over deficits even with figures hidden.
                if (!hidden) Meter(if (budget <= 0L && over) 1f else ratio(spent, budget), if (over || trendingOver) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary, grow = grow)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                    Text("${insightMoney(spent)} spent", style = MaterialTheme.typography.titleSmall.tabular(), modifier = amount)
                    Text("of ${insightMoney(budget)}", style = LocalTextStyle.current.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
                }
                // Hidden amounts keep one layout, so carry-over can't show through which rows appear.
                if (carry != 0L && !hidden) Text(carryText(carry), style = MaterialTheme.typography.bodySmall.tabular(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
                Text(if (over) "Over budget by ${insightMoney(satSub(spent, budget))}."
                    else "${insightMoney(satSub(budget, spent))} left · about ${insightMoney(m.perDayLeft(budget))}/day for ${m.daysLeft} day${if (m.daysLeft == 1) "" else "s"}",
                    style = LocalTextStyle.current.tabular(), modifier = amount)
                Text(if (trendingOver) "At this pace: ${insightMoney(m.projected)} by $end, ${insightMoney(satSub(m.projected, budget))} over."
                    else "At this pace: ${insightMoney(m.projected)} by $end, within budget.",
                    style = MaterialTheme.typography.bodySmall.tabular(), modifier = amount,
                    color = if (trendingOver && !hidden) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Income $soFar: ${insightMoney(m.flow.income)}", style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
        }
    }
}

/**
 * Splits [total] across [categories] with a donut and meters, each compared with the previous window; [noun] and [caption] word the unit.
 * A category named in [parentIds] has sub-categories: its row is tappable and calls [open] with its id.
 */
@Composable
private fun CategoryCard(title: String, span: String, compared: String, categories: List<CategorySpend>, total: Long, noun: String, caption: String,
                         lowerIsBetter: Boolean, hidden: Boolean, grow: () -> Float, categorySlots: Map<String, Int>,
                         parentIds: Map<String, Long> = emptyMap(), open: (Long) -> Unit = {}) {
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text("${span.replaceFirstChar { it.uppercase() }} · change vs $compared", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (categories.isEmpty()) Text("No $noun in $span.")
            if (categories.size > 1) ShareDonut(categories.map { it.category to it.spent }, caption, title, hidden, categorySlots)
            categories.forEachIndexed { i, c ->
                val parentId = parentIds[c.category]
                Column(Modifier.then(if (parentId == null) Modifier else Modifier.clip(MaterialTheme.shapes.small)
                    .clickable(onClickLabel = "Show ${c.category} breakdown") { open(parentId) }),
                    verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.category, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            if (parentId != null) Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null, modifier = mirroredIconModifier(),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(insightMoney(c.spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                    }
                    Meter(ratio(c.spent, total), categoryColor(c.category, categorySlots), grow = grow)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${c.spent * 100 / total}% of $noun", style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        Change(c.spent, c.previous, null, lowerIsBetter)
                    }
                }
            }
        }
    }
}

/**
 * Splits positive balances, largest first, into shares of their total. Card debt and overdrafts
 * can't be a slice, so their sum is noted under the rows instead.
 */
/** Tags can overlap, so this lists totals without shares of a whole. */
@Composable
private fun TagSpendCard(rows: List<TagSpend>, span: String, hidden: Boolean, open: (Long) -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(vertical = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Column(Modifier.padding(horizontal = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Spending by tag", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text("$span · A transaction with several tags counts under each, so these totals can overlap.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            rows.forEach { (tag, spent) ->
                ListItem(headlineContent = { Text(tag.name) },
                    leadingContent = { Icon(painterResource(Res.drawable.symbol_sell), null) },
                    trailingContent = { Text(insightMoney(spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable(onClickLabel = "Show ${tag.name} transactions", role = Role.Button) { open(tag.id) }
                        .padding(horizontal = Space.sm))
            }
        }
    }
}

@Composable
private fun AccountsCard(balances: List<AccountBalance>, hidden: Boolean) {
    val funded = balances.filter { it.netValue > 0 }.sortedByDescending { it.netValue }
    val total = funded.sumOf { it.netValue }
    val owing = balances.filter { it.netValue < 0 }
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text("Balance by account", style = MaterialTheme.typography.titleMedium)
                Text("Where your confirmed money sits today", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (funded.isEmpty()) Text("No account has a positive balance.")
            if (funded.size > 1) ShareDonut(funded.map { it.account.name to it.netValue }, "in accounts", "Balance by account", hidden)
            funded.forEachIndexed { i, a ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(a.account.name, style = MaterialTheme.typography.bodyLarge)
                        Text(insightMoney(a.netValue), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                    }
                    Meter(ratio(a.netValue, total), sliceColor(i))
                    Text("${a.netValue * 100 / total}% of balances${if (a.account.archived) " · Archived" else ""}${if (a.account.excludedFromBalance) " · Locked" else ""}", style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (owing.isNotEmpty()) Text("Not shown: ${insightMoney(owing.sumOf { -it.netValue })} owed on " +
                if (owing.size == 1) owing.single().account.name else "${owing.size} accounts",
                style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = hiddenMoneyModifier(hidden))
        }
    }
}

/** Ramp step for the [index]th largest share; shares past the ramp fold into one neutral slice. */
@Composable
private fun sliceColor(index: Int) = MaterialTheme.accents.chart.getOrElse(index) { MaterialTheme.colorScheme.outline }

/** Stable across windows and shared by the donut and its rows. */
internal fun categoryColorSlots(windows: List<List<String>>, size: Int): Map<String, Int> {
    val groups = windows.map { it.distinct() }
    val slots = mutableMapOf<String, Int>()
    groups.flatten().distinct().sorted().forEach { name ->
        val taken = groups.filter { name in it }.flatMap { group -> group.mapNotNull { slots[it] } }.toSet()
        val start = name.hashCode().ushr(1) % size
        // ponytail: greedy per name; a window with more categories than hues (16 generated) still reuses them. Expand the generator palette if that matters.
        slots[name] = (0 until size).map { (start + it) % size }.firstOrNull { it !in taken } ?: start
    }
    return slots
}

/** Distinct palette indices for visible Sankey buckets, skipping first (other/left-over nodes) and last (Other categories). */
internal fun sankeyBucketColorIndices(names: List<String>, paletteSize: Int): Map<String, Int> {
    if (paletteSize <= 2) return names.associateWith { 0 }
    // ponytail: small income partitions still wrap when visible > paletteSize - 2; expand palette if that matters.
    return categoryColorSlots(listOf(names), paletteSize - 2).mapValues { it.value + 1 }
}

@Composable
private fun categoryColor(name: String, slots: Map<String, Int>) =
    slots[name]?.let { MaterialTheme.accents.categories[it] } ?: MaterialTheme.colorScheme.outline

/**
 * Part-to-whole donut for [shares], largest first, with [caption] in the hole and the exact amount below.
 * Tapping a slice shows its label and amount instead. The rows after it are its legend and table view, so
 * the ring carries no labels of its own.
 */
@OptIn(ExperimentalKoalaPlotApi::class)
@Composable
private fun ShareDonut(shares: List<Pair<String, Long>>, caption: String, chart: String, hidden: Boolean, categorySlots: Map<String, Int>? = null) {
    val slices = chartSlices(shares, if (categorySlots == null) MaterialTheme.accents.chart.size else MaterialTheme.accents.categories.size)
    val total = slices.sumOf { it.second }
    var picked by remember(slices) { mutableStateOf<Int?>(null) }
    val colors = slices.mapIndexed { index, (name, _) -> if (categorySlots != null) categoryColor(name, categorySlots) else sliceColor(index) }
    val (label, amount) = picked?.let { slices[it] } ?: (caption to total)
    val values = slices.map { ratio(it.second, total) }
    PieChart(
        values = values,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = "$chart chart. " + slices.joinToString { (name, value) -> "$name ${value * 100 / total}%" }
        },
        slice = { i ->
            // The gap comes off both ends, so thin slices get at most a quarter of their sweep (×360°/4) each side.
            DefaultSlice(if (picked == null || picked == i) colors[i] else colors[i].copy(alpha = 0.35f), gap = minOf(1.5f, values[i] * 90f),
                clickable = true, onClick = { picked = if (picked == i) null else i })
        },
        labelConnector = {},
        holeSize = 0.7f,
        holeContent = { padding ->
            Column(Modifier.fillMaxSize().padding(padding), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        maxPieDiameter = 176.dp,
        forceCenteredPie = true,
        pieAnimationSpec = KoalaPlotTheme.animationSpec,
    )
    Text(insightMoney(amount), style = MaterialTheme.typography.titleMedium.tabular(), textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().then(hiddenMoneyModifier(hidden)))
}

/**
 * Shows monthly category budgets in descending spending-to-budget ratio order, with remaining or
 * overspent amounts. [budgets] maps category names to limits in centavos; missing spending counts
 * as zero. The Manage action invokes [manage].
 *
 */
@Composable
private fun CategoryBudgetCard(m: MonthInsights, budgets: Map<String, Long>, carries: Map<String, Long>, groups: List<GroupBudgetInsight>, cadence: BudgetCadence, hidden: Boolean, grow: () -> Float, manage: () -> Unit) {
    val rows = budgets.map { (category, budget) -> BudgetRow(category, m.categories[category] ?: 0L, budget, carries[category] ?: 0L) } +
        groups.map { group -> BudgetRow("Group · ${group.name}", group.categories.sumOf { m.categories[it] ?: 0L }, group.limit, group.carry) }
    val sorted = if (hidden) rows else rows.sortedByDescending { (_, spent, budget) -> budgetUtilizationOrder(spent, budget) }
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Category budgets · ${if (cadence == BudgetCadence.MONTHLY) "this month" else thisBudgetPeriod(cadence)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = manage) { Text("Manage") }
            }
            sorted.forEach { (category, spent, budget, carry) ->
                val over = spent > budget || budget < 0L
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(category, style = MaterialTheme.typography.bodyLarge)
                        Text("${insightMoney(spent)} of ${insightMoney(budget)}", style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                        if (carry != 0L && !hidden) Text(carryText(carry), style = MaterialTheme.typography.bodySmall.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
                    }
                    if (!hidden) Meter(if (budget <= 0L && over) 1f else ratio(spent, budget), if (over) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary, grow = grow)
                    Text(if (over) "Over by ${insightMoney(satSub(spent, budget))}" else "${insightMoney(satSub(budget, spent))} left",
                        style = MaterialTheme.typography.bodySmall.tabular(), modifier = hiddenMoneyModifier(hidden),
                        color = if (over && !hidden) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

private data class BudgetRow(val name: String, val spent: Long, val budget: Long, val carry: Long)

private fun carryText(carry: Long) =
    if (carry > 0L) "Includes ${money(carry)} carried over" else "Includes ${money(-carry)} overspending carried"

/** Zero allocation with spending is most urgent; zero with no spending is unused. */
internal fun budgetUtilizationOrder(spent: Long, budget: Long): Long = when {
    budget <= 0L -> if (spent > 0L) Long.MAX_VALUE else 0L
    spent > Long.MAX_VALUE / 1000 -> Long.MAX_VALUE
    else -> spent * 1000 / budget
}
