package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.Category
import ph.notifly.domain.model.Tag
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

val INSIGHT_WINDOWS = listOf(7, 15, 30)

/** Transfers move money between the user's own accounts, so they are neither money in nor money out. */
data class CashFlow(val income: Long = 0L, val spent: Long = 0L) {
    val net get() = income - spent
}

/** Transfer fees count as spending but have no category; they get their own share so categories sum to [CashFlow.spent]. */
const val TRANSFER_FEES = "Transfer fees"

data class CategorySpend(val category: String, val spent: Long, val previous: Long)

/** An inclusive date window and its comparison period. */
data class WindowInsights(
    val days: Int,
    val start: LocalDate,
    val current: CashFlow,
    val previous: CashFlow,
    /** Spending per day, oldest first; always [days] entries. */
    val daily: List<Long>,
    val categories: List<CategorySpend>,
    val largest: List<Transaction>,
    /** Income per day, oldest first; always [days] entries. */
    val dailyIncome: List<Long> = List(days) { 0L },
    val incomeCategories: List<CategorySpend> = emptyList(),
    val largestIncome: List<Transaction> = emptyList(),
    val end: LocalDate = start.plus(days - 1, DateTimeUnit.DAY),
    /** Where the comparison window starts; null when it is simply the span before [start]. */
    val previousStart: LocalDate? = null,
) {
    val dailyAverage get() = current.spent / days
    val dailyIncomeAverage get() = current.income / days
}

/** A span of spending or income: [from]..[to] inclusive, summed in [amount]. */
data class Bar(val from: LocalDate, val to: LocalDate, val amount: Long)

data class YearWeekday(val day: DayOfWeek, val spent: Long)

data class FrequentPlace(val title: String, val count: Int, val total: Long)

data class YearInsights(
    val year: Int,
    /** True for the current year: months after today are null and no-spend days count only up to today. */
    val toDate: Boolean,
    val flow: CashFlow,
    val confirmed: Int,
    val captured: Int,
    /** Spending for each calendar month, January first; null for months after today. */
    val monthlySpend: List<Long?>,
    val categories: List<CategorySpend>,
    val frequent: FrequentPlace?,
    val largest: Transaction?,
    val busiestWeekday: YearWeekday?,
    val noSpendDays: Int,
    val elapsedDays: Int,
)

data class MonthInsights(val flow: CashFlow, val day: Int, val length: Int, val categories: Map<String, Long> = emptyMap()) {
    val daysLeft get() = length - day + 1
    /** Straight-line projection of month-to-date spending. */
    val projected get() = flow.spent * length / day
    /** What can still be spent per day, today included, without exceeding [budget]. */
    fun perDayLeft(budget: Long) = (budget - flow.spent).coerceAtLeast(0L) / daysLeft
}

/** Whole-percent change, or null when there is nothing to compare against. */
fun percentChange(current: Long, previous: Long): Long? =
    if (previous == 0L) null else (current - previous) * 100 / previous

/**
 * Donut slices for [sorted] shares, largest first: the first [limit] keep their names and the rest
 * fold into one trailing "N more" slice. Not named "Other": that is also a real category.
 */
fun chartSlices(sorted: List<Pair<String, Long>>, limit: Int): List<Pair<String, Long>> =
    if (sorted.size <= limit) sorted
    else sorted.take(limit) + ("${sorted.size - limit} more" to sorted.drop(limit).sumOf { it.second })

/**
 * Sub-category names to their parent's, and the id of each parent that has subs, for expenses and income separately:
 * names are only unique within a type. A sub whose parent is missing stays top-level.
 */
internal class CategoryTree(
    val parentOf: Map<String, String>, val parentIds: Map<String, Long>,
    val incomeParentOf: Map<String, String>, val incomeParentIds: Map<String, Long>, val subsOf: Map<Long, Set<String>>,
)

internal fun categoryTree(categories: List<Category>): CategoryTree {
    val byId = categories.associateBy { it.id }
    val links = categories.mapNotNull { sub -> sub.parentId?.let(byId::get)?.takeIf { it.type == sub.type }?.let { sub to it } }
    fun parentOf(type: TransactionType) = links.filter { it.first.type == type }.associate { (sub, parent) -> sub.name to parent.name }
    fun parentIds(type: TransactionType) = links.filter { it.first.type == type }.associate { (_, parent) -> parent.name to parent.id }
    return CategoryTree(parentOf(TransactionType.EXPENSE), parentIds(TransactionType.EXPENSE),
        parentOf(TransactionType.INCOME), parentIds(TransactionType.INCOME),
        links.groupBy({ it.second.id }, { it.first.name }).mapValues { it.value.toSet() })
}

private fun Map<String, String>.top(category: String) = this[category] ?: category

private fun cashFlow(rows: List<Transaction>) = CashFlow(
    rows.filter { it.type == TransactionType.INCOME }.sumOf { it.amountMinor },
    rows.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amountMinor },
)

/** NEEDS_REVIEW rows never count: insights describe the same money as the headline balance. */
data class TagSpend(val tag: Tag, val spent: Long)

/**
 * Confirmed spending per tag from [start] to [end], counted like Spending by category: expenses at their personal share and
 * transfer fees. A transaction with several tags counts under each, so the totals can overlap. Tags with no spending are left out.
 */
internal fun tagSpending(rows: List<Transaction>, tags: List<Tag>, links: Map<Long, Set<Long>>, start: LocalDate, end: LocalDate,
                         zone: TimeZone): List<TagSpend> {
    val totals = HashMap<Long, Long>()
    rows.confirmedByDate(zone).forEach { (date, t) ->
        if (date in start..end && t.type == TransactionType.EXPENSE) links[t.id].orEmpty().forEach { totals[it] = (totals[it] ?: 0L) + t.amountMinor }
    }
    return tags.mapNotNull { tag -> totals[tag.id]?.takeIf { it > 0 }?.let { TagSpend(tag, it) } }.sortedByDescending { it.spent }
}

internal fun List<Transaction>.confirmedByDate(zone: TimeZone) = filter { it.status == TransactionStatus.CONFIRMED }
    .map { if (it.type == TransactionType.TRANSFER) it.copy(type = TransactionType.EXPENSE,
        amountMinor = it.feeMinor, feeMinor = 0, title = "Transfer fee · ${it.title}", category = "Transfer fees") else it }
    .filter { it.amountMinor > 0 }
    .map { it.occurredAt.toLocalDateTime(zone).date to it }

/**
 * Summarizes confirmed cash flow over [days] calendar days ending on [today], compared with the
 * preceding equally sized window. [zone] assigns occurrence dates; later dates and transfer principal are excluded.
 * Amounts stay in minor units. Daily spending includes zero-spend days, oldest first; categories
 * hold current-window expenses plus a [TRANSFER_FEES] share, in descending total order. [WindowInsights.largest] holds
 * up to three expenses, largest first. Use a positive [days] for a meaningful window and daily average.
 */
fun windowInsights(rows: List<Transaction>, today: LocalDate, days: Int, zone: TimeZone, parentOf: Map<String, String> = emptyMap(),
                   incomeParentOf: Map<String, String> = emptyMap()): WindowInsights =
    rangeInsights(rows, today.minus(days - 1, DateTimeUnit.DAY), today, zone, parentOf = parentOf, incomeParentOf = incomeParentOf)

/** Month to date against the same elapsed days last month, capped at that month's end. */
internal fun monthWindowInsights(rows: List<Transaction>, today: LocalDate, zone: TimeZone,
                                 parentOf: Map<String, String> = emptyMap(), incomeParentOf: Map<String, String> = emptyMap()): WindowInsights {
    val first = LocalDate(today.year, today.month, 1)
    return rangeInsights(rows, first, today, zone, first.minus(1, DateTimeUnit.MONTH), parentOf, incomeParentOf)
}

/**
 * [windowInsights] for any [start]..[end] span. The comparison window starts at [previousStart] and runs for the
 * same number of days, capped before [start]; by default that is the span immediately before [start].
 * [parentOf] and [incomeParentOf] map an expense or income sub-category name to its parent's: they are reported under the parent.
 */
fun rangeInsights(
    rows: List<Transaction>,
    start: LocalDate,
    end: LocalDate,
    zone: TimeZone,
    previousStart: LocalDate = start.minus(start.daysUntil(end) + 1, DateTimeUnit.DAY),
    parentOf: Map<String, String> = emptyMap(),
    incomeParentOf: Map<String, String> = emptyMap(),
): WindowInsights {
    val days = start.daysUntil(end) + 1
    val previousEnd = minOf(previousStart.plus(days - 1, DateTimeUnit.DAY), start.minus(1, DateTimeUnit.DAY))
    val dated = rows.confirmedByDate(zone)
    val current = dated.filter { (date, _) -> date in start..end }
    val previous = dated.filter { (date, _) -> date in previousStart..previousEnd }.map { it.second }
    val expenses = current.filter { it.second.type == TransactionType.EXPENSE }
    val byDay = expenses.groupBy({ it.first }, { it.second.amountMinor }).mapValues { it.value.sum() }
    val previousByCategory = previous.filter { it.type == TransactionType.EXPENSE }
        .groupBy { parentOf.top(it.category) }.mapValues { (_, rows) -> rows.sumOf { it.amountMinor } }
    val income = current.filter { it.second.type == TransactionType.INCOME }
    val incomeByDay = income.groupBy({ it.first }, { it.second.amountMinor }).mapValues { it.value.sum() }
    val previousIncomeByCategory = previous.filter { it.type == TransactionType.INCOME }
        .groupBy { incomeParentOf.top(it.category) }.mapValues { (_, rows) -> rows.sumOf { it.amountMinor } }
    return WindowInsights(
        days = days,
        start = start,
        end = end,
        previousStart = previousStart,
        current = cashFlow(current.map { it.second }),
        previous = cashFlow(previous),
        daily = (0 until days).map { byDay[start.plus(it, DateTimeUnit.DAY)] ?: 0L },
        categories = (expenses.groupBy { parentOf.top(it.second.category) }
            .map { (category, rows) -> CategorySpend(category, rows.sumOf { it.second.amountMinor }, previousByCategory[category] ?: 0L) } +
            CategorySpend(TRANSFER_FEES, current.sumOf { it.second.feeMinor }, previous.sumOf { it.feeMinor }))
            // A user category may share the fee share's name; merge rather than list it twice.
            .groupBy { it.category }.map { (category, shares) -> CategorySpend(category, shares.sumOf { it.spent }, shares.sumOf { it.previous }) }
            .filter { it.spent > 0 }
            .sortedByDescending { it.spent },
        largest = expenses.map { it.second }.sortedByDescending { it.amountMinor }.take(3),
        dailyIncome = (0 until days).map { incomeByDay[start.plus(it, DateTimeUnit.DAY)] ?: 0L },
        incomeCategories = income.groupBy { incomeParentOf.top(it.second.category) }
            .map { (category, rows) -> CategorySpend(category, rows.sumOf { it.second.amountMinor }, previousIncomeByCategory[category] ?: 0L) }
            .sortedByDescending { it.spent },
        largestIncome = income.map { it.second }.sortedByDescending { it.amountMinor }.take(3),
    )
}

/**
 * The shares of [parent]'s total over [start]..[end] (spending, or income when [income]): what was tagged on [parent]
 * itself first, then each of [subs] that has any, largest first. The shares sum to the parent's rolled-up figure in
 * [rangeInsights], and the comparison window is the one [rangeInsights] would use.
 */
fun subcategoryBreakdown(
    rows: List<Transaction>, parent: String, subs: Set<String>, start: LocalDate, end: LocalDate, zone: TimeZone,
    income: Boolean = false, previousStart: LocalDate = start.minus(start.daysUntil(end) + 1, DateTimeUnit.DAY),
): List<CategorySpend> {
    val flat = rangeInsights(rows, start, end, zone, previousStart).let { if (income) it.incomeCategories else it.categories }
    return listOfNotNull(flat.firstOrNull { it.category == parent }) + flat.filter { it.category != parent && it.category in subs }
}

/**
 * Summarizes confirmed income and expenses from the month's first day through [today], inclusive,
 * using occurrence dates in [zone]. Transfer principal and later dates are excluded; fees count as spending.
 */
fun monthInsights(rows: List<Transaction>, today: LocalDate, zone: TimeZone, parentOf: Map<String, String> = emptyMap()): MonthInsights {
    val first = LocalDate(today.year, today.month, 1)
    return periodInsights(rows, first, first.plus(1, DateTimeUnit.MONTH), today, zone, parentOf)
}

/** [monthInsights] for any period from [start] up to [next] (exclusive), counted through [today]. */
fun periodInsights(rows: List<Transaction>, start: LocalDate, next: LocalDate, today: LocalDate, zone: TimeZone,
                   parentOf: Map<String, String> = emptyMap()): MonthInsights {
    val period = rows.confirmedByDate(zone).filter { (date, _) -> date >= start && date <= today && date < next }.map { it.second }
    val categories = period.filter { it.type == TransactionType.EXPENSE }
        .groupBy { parentOf.top(it.category) }.mapValues { (_, rows) -> rows.sumOf { it.amountMinor } }
    return MonthInsights(cashFlow(period), start.daysUntil(today) + 1, start.daysUntil(next), categories)
}

/** Bars over [values] starting at [start]: single days up to 62, 7-day chunks up to 186, calendar months beyond. */
fun barBuckets(values: List<Long>, start: LocalDate): List<Bar> {
    fun dateAt(i: Int) = start.plus(i, DateTimeUnit.DAY)
    val groups: List<IntRange> = when {
        values.size <= 62 -> values.indices.map { it..it }
        values.size <= 186 -> values.indices.chunked(7) { it.first()..it.last() }
        else -> values.indices.groupBy { dateAt(it).year * 12 + dateAt(it).month.ordinal }.values.map { it.first()..it.last() }
    }
    return groups.map { Bar(dateAt(it.first), dateAt(it.last), values.subList(it.first, it.last + 1).sum()) }
}

/** Years that have at least one confirmed row, newest first. */
fun insightYears(rows: List<Transaction>, zone: TimeZone): List<Int> =
    rows.filter { it.status == TransactionStatus.CONFIRMED }
        .map { it.occurredAt.toLocalDateTime(zone).date.year }.distinct().sortedDescending()

/**
 * Confirmed cash flow for calendar [year], through [today] when it is the current year. Transfers and fees follow
 * [windowInsights]; NEEDS_REVIEW rows never count. Disbursements must already be removed from [rows].
 */
fun yearInsights(rows: List<Transaction>, year: Int, today: LocalDate, zone: TimeZone, parentOf: Map<String, String> = emptyMap()): YearInsights {
    val toDate = year == today.year
    val start = LocalDate(year, Month.JANUARY, 1)
    val end = if (toDate) today else LocalDate(year, Month.DECEMBER, 31)
    val yearRows = rows.filter { row ->
        row.status == TransactionStatus.CONFIRMED && row.occurredAt.toLocalDateTime(zone).date.let { it.year == year && it <= end }
    }
    val dated = yearRows.confirmedByDate(zone)
    val expenses = dated.filter { it.second.type == TransactionType.EXPENSE }
    val spendByMonth = expenses.groupBy { it.first.month.ordinal }.mapValues { (_, list) -> list.sumOf { it.second.amountMinor } }
    val categories = (expenses.groupBy { parentOf.top(it.second.category) }
        .map { (category, list) -> CategorySpend(category, list.sumOf { it.second.amountMinor }, 0L) } +
        CategorySpend(TRANSFER_FEES, dated.sumOf { it.second.feeMinor }, 0L))
        .groupBy { it.category }.map { (category, shares) -> CategorySpend(category, shares.sumOf { it.spent }, 0L) }
        .filter { it.spent > 0 }
        .sortedByDescending { it.spent }
    val elapsedDays = start.daysUntil(end) + 1
    return YearInsights(
        year = year,
        toDate = toDate,
        flow = cashFlow(dated.map { it.second }),
        confirmed = yearRows.size,
        captured = yearRows.count { it.captureId != null },
        monthlySpend = List(12) { month -> if (toDate && month > today.month.ordinal) null else spendByMonth[month] ?: 0L },
        categories = categories,
        frequent = expenses.groupBy { it.second.title }
            .map { (title, list) -> FrequentPlace(title, list.size, list.sumOf { it.second.amountMinor }) }
            .maxWithOrNull(compareBy({ it.count }, { it.total })),
        largest = expenses.maxByOrNull { it.second.amountMinor }?.second,
        busiestWeekday = expenses.groupBy { it.first.dayOfWeek }
            .map { (day, list) -> YearWeekday(day, list.sumOf { it.second.amountMinor }) }
            .maxByOrNull { it.spent },
        noSpendDays = elapsedDays - expenses.map { it.first }.distinct().size,
        elapsedDays = elapsedDays,
    )
}
