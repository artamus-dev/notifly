package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.time.Instant

enum class GoalPlan { BY_DATE, BY_CONTRIBUTION }

/** MONTHLY asks once per calendar month, at its first payday. */
enum class GoalCadence { EVERY_PAYDAY, MONTHLY }

enum class GoalEntryKind { SET_ASIDE, WITHDRAWAL }

enum class GoalState { ACTIVE, PAUSED, REACHED, OVERDUE, NEEDS_SCHEDULE }

data class Goal(
    val id: Long = 0,
    val name: String,
    val targetMinor: Long,
    val plan: GoalPlan,
    val deadline: LocalDate? = null,       // required for BY_DATE, null otherwise
    val perCadenceMinor: Long? = null,     // required for BY_CONTRIBUTION, null otherwise
    val cadence: GoalCadence = GoalCadence.EVERY_PAYDAY,
    val accountId: Long? = null,           // label only, see ADR 0007
    val remind: Boolean = true,
    val paused: Boolean = false,
    val remindedFor: LocalDate? = null,
    val archivedAt: Instant? = null,
    val createdAt: Instant,
    val startedOn: LocalDate,
)

/**
 * Checks user-entered fields without modifying the goal.
 *
 * @throws IllegalArgumentException with a message for the user when a field is invalid.
 */
fun Goal.validate() {
    require(name.isNotBlank()) { "Enter a name." }
    require(name.trim().length <= 40) { "Keep the name to 40 characters." }
    require(targetMinor > 0) { "Enter a target above zero." }
    when (plan) {
        GoalPlan.BY_DATE -> {
            require(deadline != null) { "Choose a deadline." }
            require(perCadenceMinor == null) { "Goals by date don't take a per-payday amount." }
        }
        GoalPlan.BY_CONTRIBUTION -> {
            require(perCadenceMinor != null && perCadenceMinor > 0) { "Enter an amount above zero." }
            require(deadline == null) { "Goals by amount don't take a deadline." }
        }
    }
}

/** [reminderOn] is the payday whose reminder action recorded this set-aside, so a repeated tap records it once. */
data class GoalEntry(
    val id: Long = 0, val goalId: Long, val kind: GoalEntryKind, val amountMinor: Long, val on: LocalDate, val createdAt: Instant,
    val reminderOn: LocalDate? = null,
) {
    init { require(amountMinor > 0) { "Enter an amount above zero." } }
}

const val GOAL_MAX_YEARS = 50

fun wholePesoUp(minor: Long): Long = if (minor <= 0L) 0L else ((minor + 99) / 100) * 100

/** Days this cadence asks for a set-aside within from..to inclusive. */
fun PaySchedule.goalDays(cadence: GoalCadence, from: LocalDate, to: LocalDate): List<LocalDate> =
    if (cadence == GoalCadence.EVERY_PAYDAY) paydays(from, to)
    else paydays(LocalDate(from.year, from.month, 1), to)
        .groupBy { it.year to it.month }
        .values.map { it.first() }
        .filter { it >= from }

/** True when some month has more than one payday, so the cadence choice matters. */
fun PaySchedule.cadenceMatters(today: LocalDate): Boolean =
    paydays(today, today.plus(1, DateTimeUnit.YEAR)).groupBy { it.year to it.month }.values.any { it.size > 1 }

fun milestoneCrossed(beforeMinor: Long, afterMinor: Long, targetMinor: Long): Int? {
    if (afterMinor >= targetMinor) return null
    return listOf(75, 50, 25).firstOrNull { m -> beforeMinor * 100 < m * targetMinor && m * targetMinor <= afterMinor * 100 }
}

data class GoalStatus(val goal: Goal, val entries: List<GoalEntry>, val schedule: PaySchedule?, val today: LocalDate) {
    val savedMinor: Long get() = netOf(entries.filter { it.goalId == goal.id }).coerceAtLeast(0)
    val remainingMinor: Long get() = (goal.targetMinor - savedMinor).coerceAtLeast(0)
    val overMinor: Long get() = (savedMinor - goal.targetMinor).coerceAtLeast(0)
    val fraction: Float get() = (savedMinor.coerceAtMost(goal.targetMinor) * 1000 / goal.targetMinor).toInt() / 1000f

    val daysLeft: List<LocalDate> by lazy {
        val deadline = goal.deadline
        if (schedule == null || goal.plan != GoalPlan.BY_DATE || deadline == null) emptyList()
        else schedule.goalDays(goal.cadence, today, deadline)
    }

    val state: GoalState by lazy {
        when {
            savedMinor >= goal.targetMinor -> GoalState.REACHED
            goal.paused -> GoalState.PAUSED
            schedule == null -> GoalState.NEEDS_SCHEDULE
            goal.plan == GoalPlan.BY_DATE && (goal.deadline?.let { today > it } == true || daysLeft.isEmpty()) -> GoalState.OVERDUE
            else -> GoalState.ACTIVE
        }
    }

    val askMinor: Long? by lazy {
        if (state != GoalState.ACTIVE) null
        else when (goal.plan) {
            GoalPlan.BY_DATE -> wholePesoUp(ceilDiv(remainingMinor, daysLeft.size.toLong())).coerceAtMost(remainingMinor)
            GoalPlan.BY_CONTRIBUTION -> goal.perCadenceMinor?.let { minOf(it, remainingMinor) }
        }
    }

    val plannedMinor: Long? by lazy {
        val deadline = goal.deadline
        if (goal.plan != GoalPlan.BY_DATE || schedule == null || deadline == null) null
        else {
            val size = schedule.goalDays(goal.cadence, goal.startedOn, deadline).size
            val base = goal.targetMinor - netOf(entries.filter { it.goalId == goal.id && it.on == goal.startedOn })
            if (size == 0) null else wholePesoUp(ceilDiv(base.coerceAtLeast(0), size.toLong()))
        }
    }

    val behindPlan: Boolean get() {
        val ask = askMinor
        val planned = plannedMinor
        return ask != null && planned != null && ask > planned
    }

    val finishOn: LocalDate? by lazy {
        val per = goal.perCadenceMinor
        when {
            goal.plan == GoalPlan.BY_DATE -> goal.deadline
            state != GoalState.ACTIVE || schedule == null || per == null -> null
            else -> {
                val n = ceilDiv(remainingMinor, per)
                val dates = schedule.goalDays(goal.cadence, today, today.plus(GOAL_MAX_YEARS, DateTimeUnit.YEAR))
                if (n > dates.size) null else dates[(n - 1).toInt()]
            }
        }
    }

    val overCap: Boolean get() = goal.plan == GoalPlan.BY_CONTRIBUTION && state == GoalState.ACTIVE && finishOn == null

    val monthlyEquivalentMinor: Long? by lazy {
        val ask = askMinor
        val s = schedule
        if (ask == null || s == null) null
        else {
            val perYear = s.goalDays(GoalCadence.EVERY_PAYDAY, today, today.plus(1, DateTimeUnit.YEAR).minus(1, DateTimeUnit.DAY)).size.toLong()
            when {
                perYear == 0L -> null
                goal.cadence == GoalCadence.EVERY_PAYDAY -> wholePesoUp(ceilDiv(ask * perYear, 12))
                else -> wholePesoUp(ceilDiv(ask * 12, perYear))
            }
        }
    }

    fun reminderDue(): Boolean =
        goal.remind && state == GoalState.ACTIVE && goal.archivedAt == null && goal.remindedFor != today &&
            schedule?.goalDays(goal.cadence, today, today)?.isNotEmpty() == true

    /**
     * The next payday the plan asks for a set-aside on, with the amount it asks there. A payday counts as done once a
     * set-aside is recorded for it or on it, so recording today's moves this on to the following payday.
     */
    val nextSetAside: PlannedSetAside? by lazy { nextPlanned() }

    private fun nextPlanned(): PlannedSetAside? {
        val s = schedule ?: return null
        if (state != GoalState.ACTIVE || goal.archivedAt != null) return null
        val end = if (goal.plan == GoalPlan.BY_DATE) goal.deadline ?: return null else today.plus(1, DateTimeUnit.YEAR)
        val setAsides = entries.filter { it.goalId == goal.id && it.kind == GoalEntryKind.SET_ASIDE }
        val open = s.goalDays(goal.cadence, maxOf(today, goal.startedOn), end)
            .dropWhile { day -> setAsides.any { it.reminderOn == day || it.on >= day } }
        val on = open.firstOrNull() ?: return null
        val amount = when (goal.plan) {
            GoalPlan.BY_DATE -> wholePesoUp(ceilDiv(remainingMinor, open.size.toLong())).coerceAtMost(remainingMinor)
            GoalPlan.BY_CONTRIBUTION -> minOf(goal.perCadenceMinor ?: return null, remainingMinor)
        }
        return PlannedSetAside(goal, on, amount)
    }
}

/** What is set aside toward goals kept under one account label; a null [accountId] means no account is named. */
data class SetAsideByAccount(val accountId: Long?, val setAsideMinor: Long, val goals: Int)

/**
 * Totals what is set aside across goals by the account each one names, named accounts first and largest first.
 * A label is not a balance: these totals never come from, or move, any account. Labels naming an account not in
 * [known] count as no account named.
 */
fun setAsideByAccount(statuses: List<GoalStatus>, known: Set<Long>): List<SetAsideByAccount> =
    statuses.filter { it.savedMinor > 0 }
        .groupBy { it.goal.accountId?.takeIf { id -> id in known } }
        .map { (id, group) -> SetAsideByAccount(id, group.sumOf { it.savedMinor }, group.size) }
        .sortedWith(compareBy<SetAsideByAccount>({ it.accountId == null }, { -it.setAsideMinor }, { it.accountId }))

private fun netOf(entries: List<GoalEntry>): Long =
    entries.sumOf { if (it.kind == GoalEntryKind.SET_ASIDE) it.amountMinor else -it.amountMinor }

private fun ceilDiv(a: Long, b: Long) = (a + b - 1) / b
