@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.koalaplot.core.pie.DefaultSlice
import io.github.koalaplot.core.pie.PieChart
import io.github.koalaplot.core.style.KoalaPlotTheme
import io.github.koalaplot.core.util.ExperimentalKoalaPlotApi
import kotlin.math.abs
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.balance

/**
 * Shows insights for the selected day window, then an Expenses or Income tab, then budgets for the
 * current month. Renders nothing until the selected window is available. Selection and navigation,
 * including to budget setup, go through [model]; [appLabels] maps source package names to app display labels.
 */
@Composable
fun InsightsScreen(model: InsightsModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Charts and meters redraw from zero for new data: a visit, a tab switch or a window change.
    val growth = remember(tab, s.days) { Animatable(0f) }
    LaunchedEffect(growth) { growth.animateTo(1f, tween(700, easing = EmphasizedDecelerate)) }
    val grow: () -> Float = { growth.value }
    val w = s.selected ?: return
    val hidden = s.hideAmounts
    val categorySlots = categoryColorSlots(s.windows.flatMap { window ->
        (if (tab == 0) window.categories else window.incomeCategories).map { it.category }
    }, MaterialTheme.accents.categories.size)
    val full = StaggeredGridItemSpan.FullLine
    LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(360.dp), Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.lg + LocalBottomNavigationClearance.current),
        verticalItemSpacing = Space.md, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        item(span = full) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                INSIGHT_WINDOWS.forEachIndexed { index, days ->
                    SegmentedButton(
                        selected = s.days == days,
                        onClick = { model.days(days) },
                        shape = SegmentedButtonDefaults.itemShape(index, INSIGHT_WINDOWS.size),
                        label = { Text("$days days") },
                    )
                }
            }
        }
        if (s.pending > 0) item(span = full) {
            ListItem(
                onClick = { model.navigate("transactions") },
                modifier = Modifier.clip(MaterialTheme.shapes.large),
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
                leadingContent = { StatusMark(confirmed = false) },
                content = { Text("${s.pending} awaiting review ${if (s.pending == 1) "isn't" else "aren't"} counted", color = MaterialTheme.colorScheme.onTertiaryContainer) },
                supportingContent = { Text("Confirm them to include them here", color = MaterialTheme.colorScheme.onTertiaryContainer) },
            )
        }
        item { Box(Modifier.padding(top = 12.dp)) { CashFlowCard(w, hidden, s.loaded) } }
        if (s.accounts.isNotEmpty()) item { Box(Modifier.padding(top = 12.dp)) { AccountsCard(s.accounts, hidden) } }
        item(span = full) {
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf("Expenses", "Income").forEachIndexed { i, title ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(title) })
                }
            }
        }
        if (tab == 0) {
            item { Box(Modifier.padding(top = 12.dp)) {
                DailyBarsCard("Daily spending", w.daily, w.dailyAverage, w.start, w.days, "No spending in the last ${w.days} days",
                    MaterialTheme.colorScheme.primary, hidden, grow)
            } }
            item { Box(Modifier.padding(top = 12.dp)) { PaceCard(s.windows, s.days, model::days, hidden) } }
            item { Box(Modifier.padding(top = 12.dp)) {
                CategoryCard("Spending by category", w.days, w.categories, w.current.spent, "spending", "spent", lowerIsBetter = true, hidden, grow, categorySlots)
            } }
            if (w.largest.isNotEmpty()) {
                item(span = full) { SectionHeader("Largest expenses · last ${w.days} days", topPadding = 12.dp) }
                items(w.largest, key = { it.id }, span = { full }) { t -> TransactionRow(t, appLabels, { model.navigate("edit/${t.id}") }, hideAmount = hidden) }
            }
            s.month?.let { month ->
                item(span = full) { SectionHeader("This month", topPadding = 12.dp) }
                item { BudgetCard(month, s.budget, hidden, grow) { model.navigate("budgets") } }
                if (s.categoryBudgets.isNotEmpty() || s.groupBudgets.isNotEmpty()) item { CategoryBudgetCard(month, s.categoryBudgets, s.groupBudgets, hidden, grow) { model.navigate("budgets") } }
            }
        } else if (w.current.income == 0L) {
            item(span = full) { EmptyState("No income in the last ${w.days} days", "Confirmed income shows up here.") }
        } else {
            item { Box(Modifier.padding(top = 12.dp)) {
                DailyBarsCard("Daily income", w.dailyIncome, w.dailyIncomeAverage, w.start, w.days, "No income in the last ${w.days} days",
                    MaterialTheme.accents.income, hidden, grow)
            } }
            item { Box(Modifier.padding(top = 12.dp)) {
                CategoryCard("Income by category", w.days, w.incomeCategories, w.current.income, "income", "received", lowerIsBetter = false, hidden, grow, categorySlots)
            } }
            item(span = full) { SectionHeader("Largest income · last ${w.days} days", topPadding = 12.dp) }
            items(w.largestIncome, key = { it.id }, span = { full }) { t -> TransactionRow(t, appLabels, { model.navigate("edit/${t.id}") }, hideAmount = hidden) }
        }
    }
}

internal fun shortDate(date: LocalDate) = "${date.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${date.day}"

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
        change == null -> (if (compared == null) "New" else "Nothing in the $compared") to neutral
        change == 0L -> (if (compared == null) "No change" else "Same as the $compared") to neutral
        else -> "${if (change > 0) "▲" else "▼"} ${abs(change)}%${compared?.let { " vs $it" }.orEmpty()}" to
            if ((change > 0) == lowerIsBetter) MaterialTheme.accents.expense else MaterialTheme.accents.income
    }
    Text(text, style = MaterialTheme.typography.bodySmall.tabular(), color = color,
        modifier = Modifier.semantics { contentDescription = text.replace("▲", "up").replace("▼", "down") })
}

/** Shows signed net cash flow, income, and spending against the preceding equally sized window. */
@Composable
private fun CashFlowCard(w: WindowInsights, hidden: Boolean, loaded: Boolean) {
    val net = w.current.net
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Net cash flow · last ${w.days} days", style = MaterialTheme.typography.titleMedium)
            val color = when {
                net > 0 -> MaterialTheme.accents.income
                net < 0 -> MaterialTheme.accents.expense
                else -> MaterialTheme.colorScheme.onSurface
            }
            CountUpMoney(net, "insights-net", loaded, hidden, color.copy(alpha = 0.55f), MaterialTheme.typography.balance,
                prefix = if (net > 0) "+" else "", color = color)
            Text("Previous ${w.days} days: ${signedMoney(w.previous.net)}", style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = hiddenMoneyModifier(hidden))
            HorizontalDivider(Modifier.padding(vertical = Space.md))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                Column(Modifier.weight(1f)) {
                    Text("Money in", style = MaterialTheme.typography.labelMedium)
                    Text(money(w.current.income), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    Change(w.current.income, w.previous.income, null, lowerIsBetter = false)
                }
                Column(Modifier.weight(1f)) {
                    Text("Money out", style = MaterialTheme.typography.labelMedium)
                    Text(money(w.current.spent), style = MaterialTheme.typography.titleMedium.tabular(), modifier = hiddenMoneyModifier(hidden))
                    Change(w.current.spent, w.previous.spent, null)
                }
            }
            Text("Compared with the previous ${w.days} days. Transfer amounts aren't counted; fees count as spending.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Space.sm))
        }
    }
}

/** Bar per day for [values] (oldest first, [days] entries) with a dashed [average] line; tap a bar to read it. */
@Composable
private fun DailyBarsCard(title: String, values: List<Long>, average: Long, start: LocalDate, days: Int, emptyText: String,
                          bar: Color, hidden: Boolean, grow: () -> Float) {
    var picked by remember(title, days, start) { mutableStateOf<Int?>(null) }
    val peak = values.max()
    val detail = picked?.let { "${shortDate(start.plus(it, DateTimeUnit.DAY))}: ${money(values[it])}" }
        ?: if (peak == 0L) emptyText
        else "Average ${money(average)}/day (dashed line) · peak ${money(peak)} on ${shortDate(start.plus(values.indexOf(peak), DateTimeUnit.DAY))}"
    val showsAmount = peak > 0L || picked != null
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    val guide = MaterialTheme.colorScheme.outline
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = if (showsAmount) hiddenMoneyModifier(hidden) else Modifier)
            Canvas(Modifier.fillMaxWidth().height(128.dp)
                .pointerInput(days, start) {
                    detectTapGestures { tap ->
                        val index = (tap.x / size.width * days).toInt().coerceIn(0, days - 1)
                        picked = if (picked == index) null else index
                    }
                }
                .semantics { contentDescription = "$title chart. ${if (hidden && showsAmount) "Amount hidden" else detail}" }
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
                Text(shortDate(start), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Today", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        Text("${money(w.dailyAverage)}/day", style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = hiddenMoneyModifier(hidden))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(money(w.current.spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                        Change(w.current.spent, w.previous.spent, "previous ${w.days} days")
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
private fun BudgetCard(m: MonthInsights, budget: Long?, hidden: Boolean, grow: () -> Float, edit: () -> Unit) {
    val amount = hiddenMoneyModifier(hidden)
    val spent = m.flow.spent
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Monthly budget", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = edit) { Text(if (budget == null) "Set budget" else "Edit") }
            }
            if (budget == null) {
                Text("You've spent ${money(spent)} so far this month.", style = LocalTextStyle.current.tabular(), modifier = amount)
                Text("At this pace: ${money(m.projected)} by month end. Set a budget to see what's left per day.",
                    style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
            } else {
                val over = spent > budget
                val trendingOver = m.projected > budget
                Meter(ratio(spent, budget), if (over || trendingOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, grow = grow)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("${money(spent)} spent", style = MaterialTheme.typography.titleSmall.tabular(), modifier = amount)
                    Text("of ${money(budget)}", style = LocalTextStyle.current.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
                }
                Text(if (over) "Over budget by ${money(spent - budget)}."
                    else "${money(budget - spent)} left · about ${money(m.perDayLeft(budget))}/day for ${m.daysLeft} day${if (m.daysLeft == 1) "" else "s"}",
                    style = LocalTextStyle.current.tabular(), modifier = amount)
                Text(if (trendingOver) "At this pace: ${money(m.projected)} by month end, ${money(m.projected - budget)} over."
                    else "At this pace: ${money(m.projected)} by month end, within budget.",
                    style = MaterialTheme.typography.bodySmall.tabular(), modifier = amount,
                    color = if (trendingOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Money in this month: ${money(m.flow.income)}", style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = amount)
        }
    }
}

/** Splits [total] across [categories] with a donut and meters, each compared with the previous window; [noun] and [caption] word the unit. */
@Composable
private fun CategoryCard(title: String, days: Int, categories: List<CategorySpend>, total: Long, noun: String, caption: String,
                         lowerIsBetter: Boolean, hidden: Boolean, grow: () -> Float, categorySlots: Map<String, Int>) {
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text("Last $days days · change vs the $days days before", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (categories.isEmpty()) Text("No $noun in the last $days days.")
            if (categories.size > 1) ShareDonut(categories.map { it.category to it.spent }, caption, title, hidden, categorySlots)
            categories.forEachIndexed { i, c ->
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(c.category, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(money(c.spent), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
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
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(a.account.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(money(a.netValue), style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                    }
                    Meter(ratio(a.netValue, total), sliceColor(i))
                    Text("${a.netValue * 100 / total}% of balances${if (a.account.archived) " · Archived" else ""}${if (a.account.excludedFromBalance) " · Locked" else ""}", style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (owing.isNotEmpty()) Text("Not shown: ${money(owing.sumOf { -it.netValue })} owed on " +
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
internal fun categoryColorSlots(names: List<String>, size: Int): Map<String, Int> {
    val slots = mutableMapOf<String, Int>()
    names.distinct().sorted().forEach { name ->
        val start = name.hashCode().ushr(1) % size
        // ponytail: eight generated hues; expand the generator palette if larger category sets need unique hues.
        slots[name] = (0 until size).map { (start + it) % size }.firstOrNull { it !in slots.values } ?: start
    }
    return slots
}

@Composable
private fun categoryColor(name: String, slots: Map<String, Int>) =
    slots[name]?.let { MaterialTheme.accents.categories[it] } ?: MaterialTheme.colorScheme.outline

/**
 * Part-to-whole donut for [shares], largest first, totalled in the hole above [caption]. Tapping a
 * slice shows that slice in the hole instead. The rows after it are its legend and table view, so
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
                Text(money(amount), style = MaterialTheme.typography.titleSmall.tabular(), maxLines = 1, modifier = hiddenMoneyModifier(hidden))
                Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        },
        maxPieDiameter = 176.dp,
        forceCenteredPie = true,
        pieAnimationSpec = KoalaPlotTheme.animationSpec,
    )
}

/**
 * Shows monthly category budgets in descending spending-to-budget ratio order, with remaining or
 * overspent amounts. [budgets] maps category names to limits in centavos; missing spending counts
 * as zero. The Manage action invokes [manage].
 *
 */
@Composable
private fun CategoryBudgetCard(m: MonthInsights, budgets: Map<String, Long>, groups: List<GroupBudgetInsight>, hidden: Boolean, grow: () -> Float, manage: () -> Unit) {
    val rows = budgets.map { (category, budget) -> Triple(category, m.categories[category] ?: 0L, budget) } +
        groups.map { group -> Triple("Group · ${group.name}", group.categories.sumOf { m.categories[it] ?: 0L }, group.limit) }
    val sorted = rows.sortedByDescending { (_, spent, budget) -> budgetUtilizationOrder(spent, budget) }
    Card(Modifier.fillMaxWidth(), colors = brandCardColors()) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Category budgets · this month", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = manage) { Text("Manage") }
            }
            sorted.forEach { (category, spent, budget) ->
                val over = spent > budget
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(category, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text("${money(spent)} of ${money(budget)}", style = MaterialTheme.typography.titleSmall.tabular(), modifier = hiddenMoneyModifier(hidden))
                    }
                    Meter(if (budget == 0L && over) 1f else ratio(spent, budget), if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary, grow = grow)
                    Text(if (over) "Over by ${money(spent - budget)}" else "${money(budget - spent)} left",
                        style = MaterialTheme.typography.bodySmall.tabular(), modifier = hiddenMoneyModifier(hidden),
                        color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** Zero allocation with spending is most urgent; zero with no spending is unused. */
internal fun budgetUtilizationOrder(spent: Long, budget: Long): Long = when {
    budget <= 0L -> if (spent > 0L) Long.MAX_VALUE else 0L
    spent > Long.MAX_VALUE / 1000 -> Long.MAX_VALUE
    else -> spent * 1000 / budget
}
