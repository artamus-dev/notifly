package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus

/** Money the person said arrives on [on]; shown beside the spendable estimate, never added to it. */
data class ExpectedIncome(val id: Long = 0, val name: String, val amountMinor: Long, val on: LocalDate, val accountId: Long? = null) {
    /** @throws IllegalArgumentException with a message for the user when a field is invalid. */
    fun validate() {
        require(name.isNotBlank()) { "Enter a name." }
        require(amountMinor > 0) { "Enter an amount above zero." }
    }
}

/**
 * Keys under which the person's choices are stored: [account] opts a spending account out, [due] leaves one dated
 * payment out, so the next occurrence still counts. Stale keys for deleted rows are ignored.
 */
object SpendableKeys {
    fun account(id: Long) = "account:$id"
    fun due(payment: DuePayment): String = when (payment) {
        is BillDuePayment -> "bill:${payment.bill.id}:${payment.dueOn}"
        is InstallmentDuePayment -> "debt:${payment.status.debt.id}:${payment.dueOn}"
        is CardDuePayment -> "card:${payment.account.id}:${payment.dueOn}"
    }
    const val GOAL_RESERVES = "setting:goalReserves"
}

enum class SpendableMissing { PAY_SCHEDULE, SPENDING_ACCOUNT }

/** One due payment before payday, with whether the person left it out. */
data class SpendableObligation(val payment: DuePayment, val excluded: Boolean)

sealed interface SpendableEstimate {
    /** Nothing is estimated while an input is missing; [missing] names each one. */
    data class InsufficientData(val missing: List<SpendableMissing>) : SpendableEstimate

    /**
     * [spendableMinor] is [balanceMinor] less the counted obligations and [reserveMinor]; negative means a shortfall and is never clamped.
     * [pendingMinor] and [expectedIncome] are shown apart and never part of [spendableMinor].
     * [otherCurrencyAccounts] are left out rather than converted.
     */
    data class Estimate(
        val payday: LocalDate,
        val accounts: List<Account>,
        val balanceMinor: Long,
        val obligations: List<SpendableObligation>,
        val reserves: List<PlannedSetAside>,
        val reserveMinor: Long,
        val pendingMinor: Long,
        val pendingCount: Int,
        val expectedIncome: List<ExpectedIncome>,
        val spendableMinor: Long,
        val perDayMinor: Long?,
    ) : SpendableEstimate {
        val obligationMinor get() = obligations.filter { !it.excluded }.sumOf { it.payment.amountMinor }
        val shortfall get() = spendableMinor < 0
    }
}

/** Accounts that count: peso accounts that are not cards, not locked funds, not archived, and not opted out. */
fun spendingAccounts(accounts: List<Account>, choices: Set<String>): List<Account> =
    accounts.filter { it.currency == Currencies.DEFAULT && it.type != AccountType.CARD && !it.excludedFromBalance && !it.archived && SpendableKeys.account(it.id) !in choices }

/**
 * Estimates what can be spent from today until [PaySchedule]'s next payday.
 *
 * [balances] maps account IDs to confirmed balances. Review rows are passed as [pending] and only reported. Overdue
 * payments from [dues] count, then every unpaid occurrence [calendar] lists from today through the day before payday
 * (a weekly bill counts each week); card-charged ones stay out. Goal reserves apply when [SpendableKeys.GOAL_RESERVES]
 * is chosen: a set-aside this pay period's payday asked for and not yet made, for goals whose account is null or a
 * spending account.
 */
fun spendableEstimate(
    schedule: PaySchedule?,
    accounts: List<Account>,
    balances: Map<Long, Long>,
    dues: List<DuePayment>,
    calendar: (LocalDate, LocalDate) -> List<CalendarDue>,
    goals: List<GoalStatus>,
    income: List<ExpectedIncome>,
    pending: List<Transaction>,
    choices: Set<String>,
    today: LocalDate,
): SpendableEstimate {
    val spending = spendingAccounts(accounts, choices)
    val missing = buildList {
        if (schedule == null) add(SpendableMissing.PAY_SCHEDULE)
        if (spending.isEmpty()) add(SpendableMissing.SPENDING_ACCOUNT)
    }
    if (missing.isNotEmpty() || schedule == null) return SpendableEstimate.InsufficientData(missing)
    val payday = schedule.periodOn(today).next
    val ids = spending.mapTo(mutableSetOf()) { it.id }
    val overdue = dues.filter { it.counted && it.overdue(today) }
    // The calendar lists a part-paid payment at its full amount; [dues] carries what is still owed for the same dated payment.
    val owed = dues.associateBy { SpendableKeys.due(it) }
    val upcoming = calendar(today, payday.minus(1, DateTimeUnit.DAY)).filter { it.payment.counted && !it.paid && !it.carried }
        .map { owed[SpendableKeys.due(it.payment)] ?: it.payment }
    val obligations = (overdue + upcoming).sortedWith(compareBy({ it.dueOn }, { it.name.lowercase() }))
        .map { SpendableObligation(it, SpendableKeys.due(it) in choices) }
    val periodStart = schedule.periodOn(today).start
    val reserves = if (SpendableKeys.GOAL_RESERVES !in choices) emptyList()
    else goals.mapNotNull { status ->
        val ask = status.askMinor ?: return@mapNotNull null
        val goal = status.goal
        val asked = goal.archivedAt == null && periodStart >= goal.startedOn && schedule.goalDays(goal.cadence, periodStart, periodStart).isNotEmpty()
        val made = status.entries.any { it.goalId == goal.id && it.kind == GoalEntryKind.SET_ASIDE && (it.on >= periodStart || it.reminderOn == periodStart) }
        PlannedSetAside(goal, periodStart, ask).takeIf { asked && !made && (goal.accountId == null || goal.accountId in ids) }
    }.sortedWith(compareBy({ it.goal.name.lowercase() }, { it.goal.id }))
    val balance = spending.sumOf { balances[it.id] ?: 0L }
    val counted = obligations.filter { !it.excluded }.sumOf { it.payment.amountMinor }
    val reserve = reserves.sumOf { it.amountMinor }
    val spendable = balance - counted - reserve
    val pendingRows = pending.filter { it.status == TransactionStatus.NEEDS_REVIEW && it.accountId in ids }
    val pendingNet = pendingRows.sumOf {
        when (it.type) { TransactionType.INCOME -> it.amountMinor; TransactionType.EXPENSE -> -it.amountMinor; TransactionType.TRANSFER -> -it.feeMinor }
    }
    val days = today.daysUntil(payday)
    return SpendableEstimate.Estimate(
        payday = payday, accounts = spending, balanceMinor = balance, obligations = obligations, reserves = reserves,
        reserveMinor = reserve, pendingMinor = pendingNet, pendingCount = pendingRows.size,
        expectedIncome = income.filter { it.on >= today && it.on < payday }.sortedBy { it.on },
        spendableMinor = spendable, perDayMinor = if (spendable > 0 && days > 0) spendable / days else null,
    )
}
