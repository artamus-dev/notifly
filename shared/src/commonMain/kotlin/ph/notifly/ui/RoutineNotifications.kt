package ph.notifly.ui

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import ph.notifly.domain.model.*

enum class RoutineNotificationKind { REVIEW, BUDGET, SUMMARY }

data class RoutineNotification(
    val kind: RoutineNotificationKind, val title: String, val text: String, val route: String,
    val summaryWeek: String? = null, val budgetKeys: Set<String>? = null,
)

/** Exact ceiling of a percentage of a positive minor-unit limit, without overflowing multiplication. */
internal fun budgetThresholdMinor(limit: Long, percent: Int): Long {
    require(limit > 0 && percent in 1..100)
    return limit / 100 * percent + ((limit % 100) * percent + 99) / 100
}

/** One routine notice per local day. Weekly summaries take precedence, then budget alerts, then reviews. */
fun routineNotification(
    settings: NotificationSettings, today: LocalDate, zone: TimeZone, rows: List<Transaction>, drafts: List<CapturedDraft>,
    categories: List<Category>, groups: List<BudgetGroup>, config: FinancialConfiguration,
    lastRoutineDate: String?, lastSummaryWeek: String?, sentBudgetKeys: Set<String>, quiet: Boolean,
    availableKinds: Set<RoutineNotificationKind> = RoutineNotificationKind.entries.toSet(),
): RoutineNotification? {
    if (lastRoutineDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { it >= today } == true) return null
    val pending = rows.count { it.status == TransactionStatus.NEEDS_REVIEW } + drafts.size
    val monday = today.minus(today.dayOfWeek.ordinal, DateTimeUnit.DAY)
    val previousMonday = monday.minus(7, DateTimeUnit.DAY)
    if (settings.weeklySummary && RoutineNotificationKind.SUMMARY in availableKinds &&
        today.dayOfWeek.ordinal + 1 >= settings.summaryDay &&
        (lastSummaryWeek?.let { runCatching { LocalDate.parse(it) }.getOrNull() }?.let { it < previousMonday } != false)) {
        val week = rows.confirmedByDate(zone).filter { (date, _) -> date >= previousMonday && date < monday }
        if (week.isNotEmpty() || pending > 0) {
            val spent = week.filter { it.second.type == TransactionType.EXPENSE }.sumOf { it.second.amountMinor }
            val spending = if (quiet) "Your recorded spending is ready to review." else "${money(spent)} recorded spending last week."
            return RoutineNotification(RoutineNotificationKind.SUMMARY, "Your weekly summary",
                "$spending $pending transaction${if (pending == 1) "" else "s"} need${if (pending == 1) "s" else ""} review.",
                "insights?start=$previousMonday&end=${monday.minus(1, DateTimeUnit.DAY)}", summaryWeek = previousMonday.toString())
        }
    }
    if (settings.budgetAlerts && RoutineNotificationKind.BUDGET in availableKinds) {
        val month = monthInsights(rows, today, zone, categoryTree(categories).parentOf)
        val monthKey = LocalDate(today.year, today.month, 1).toString()
        val limits = buildList {
            config.monthlyCapMinor?.let { add(Triple("monthly", it, month.flow.spent)) }
            categories.filter { it.type == TransactionType.EXPENSE && it.parentId == null }.forEach { category ->
                category.budgetMinor?.let { add(Triple("category:${category.id}", it, month.categories[category.name] ?: 0L)) }
            }
            groupBudgetInsights(groups, categories, config.plannedIncomeMinor).forEach { group ->
                add(Triple("group:${group.id}", group.limit, group.categories.sumOf { month.categories[it] ?: 0L }))
            }
        }
        val crossed = limits.filter { (_, limit, spent) -> limit > 0 && spent >= budgetThresholdMinor(limit, settings.budgetPercent) }
            .map { (id, _, _) -> "$monthKey:$id:${settings.budgetPercent}" }.toSet()
        if ((crossed - sentBudgetKeys).isNotEmpty()) {
            val count = (crossed - sentBudgetKeys).size
            return RoutineNotification(RoutineNotificationKind.BUDGET, "Budget threshold reached",
                "$count budget${if (count == 1) " has" else "s have"} reached ${settings.budgetPercent}% of the monthly limit in confirmed spending.",
                "budgets", budgetKeys = sentBudgetKeys.filter { it.startsWith("$monthKey:") }.toSet() + crossed)
        }
    }
    if (settings.reviewReminders && RoutineNotificationKind.REVIEW in availableKinds && pending > 0) {
        return RoutineNotification(RoutineNotificationKind.REVIEW, "$pending transaction${if (pending == 1) "" else "s"} to review",
            "Review captured transactions before they count toward your balance.",
            if (drafts.isNotEmpty()) "account-review" else "transactions?filter=review")
    }
    return null
}
