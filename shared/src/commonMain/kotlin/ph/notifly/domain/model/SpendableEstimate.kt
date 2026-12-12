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
 * Keys under which the person's choices are stored: [account] opts a spending account out, [due] leaves one due
 * payment out. Stale keys for deleted rows are ignored.
 */
object SpendableKeys {
    fun account(id: Long) = "account:$id"
    fun due(payment: DuePayment): String = when (payment) {
        is BillDuePayment -> "bill:${payment.bill.id}"
        is InstallmentDuePayment -> "debt:${payment.status.debt.id}"
        is CardDuePayment -> "card:${payment.account.id}"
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

/** Accounts that count: not cards, not locked funds, not archived, and not opted out. */
fun spendingAccounts(accounts: List<Account>, choices: Set<String>): List<Account> =
    accounts.filter { it.type != AccountType.CARD && !it.excludedFromBalance && !it.archived && SpendableKeys.account(it.id) !in choices }

/**
 * Estimates what can be spent from today until [PaySchedule]'s next payday.
 *
 * [balances] maps account IDs to confirmed balances. Review rows are passed as [pending] and only reported. Due payments
 * count once, as listed by [duePayments]; ones due on or after the payday wait for it. Goal reserves apply when
 * [SpendableKeys.GOAL_RESERVES] is chosen, for goals whose account is null or a spending account.
 */
fun spendableEstimate(
    schedule: PaySchedule?,
    accounts: List<Account>,
    balances: Map<Long, Long>,
    dues: List<DuePayment>,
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
    val obligations = dues.filter { it.counted && it.dueOn < payday }
        .map { SpendableObligation(it, SpendableKeys.due(it) in choices) }
    val reserves = if (SpendableKeys.GOAL_RESERVES !in choices) emptyList()
    else plannedSetAsides(goals, today, today, payday.minus(1, DateTimeUnit.DAY))
        .filter { it.goal.accountId == null || it.goal.accountId in ids }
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
