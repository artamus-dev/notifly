package ph.notifly.ui

import ph.notifly.data.local.ManualBalance
import ph.notifly.domain.model.*
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

enum class UtilizationLevel { NORMAL, ATTENTION, WARNING, ALERT }

fun utilizationLevel(percent: Int): UtilizationLevel = when {
    percent >= 75 -> UtilizationLevel.ALERT
    percent >= 50 -> UtilizationLevel.WARNING
    percent >= 30 -> UtilizationLevel.ATTENTION
    else -> UtilizationLevel.NORMAL
}

data class AccountBalance(val account: Account, val estimate: Long) {
    val manual get() = account.balanceAsOf.takeIf { it.toEpochMilliseconds() != Long.MIN_VALUE }
        ?.let { ManualBalance(account.balanceMinor, it) }
    val netValue get() = if (account.type == AccountType.CARD) -estimate else estimate

    /**
     * Estimated debt as a percentage of the credit limit, rounded down and capped at 1000 for a "999+%" label.
     * Negative estimates count as zero; returns null for non-card accounts or absent/nonpositive limits.
     * All money arithmetic stays in Long.
     */
    val creditUtilizationPercent: Int? get() {
        val limit = account.creditLimitMinor?.takeIf { it > 0 && account.type == AccountType.CARD } ?: return null
        val debt = estimate.coerceAtLeast(0L)
        val whole = debt / limit
        if (whole >= 10) return 1000
        val remainder = debt % limit
        // Compare against rounded-up thresholds to avoid overflowing debt * 100, even at Long.MAX_VALUE.
        val fraction = (1..99).lastOrNull { p -> remainder >=
            (limit / 100) * p + ((limit % 100) * p + 99) / 100 } ?: 0
        return whole.toInt() * 100 + fraction
    }
}

/**
 * A card's debt split by whether a statement has asked for it: [unbilledMinor] is installments billed to the
 * card that haven't billed yet, [billedMinor] the rest, including purchases since the last statement. Utilization
 * uses the whole debt, which is what the bank holds against the limit.
 */
data class CardDebtSplit(val unbilledMinor: Long, val billedMinor: Long)

/** Null unless a card has unbilled installments; [unbilledMinor] is capped at the debt so the billed part is never negative. */
fun AccountBalance.debtSplit(unbilledMinor: Long?): CardDebtSplit? {
    if (account.type != AccountType.CARD || unbilledMinor == null || unbilledMinor <= 0) return null
    val unbilled = minOf(unbilledMinor, estimate.coerceAtLeast(0L)).takeIf { it > 0 } ?: return null
    return CardDebtSplit(unbilled, estimate - unbilled)
}

/** Peso accounts only: balances in other currencies are never added to a peso total. */
fun List<AccountBalance>.pesoOnly() = filter { it.account.currency == Currencies.DEFAULT }

/** Net total of the peso accounts that count toward the headline balance; locked accounts are left out. */
fun List<AccountBalance>.countedNet() = pesoOnly().filter { !it.account.excludedFromBalance }.sumOf { it.netValue }

/** Net total of the locked peso accounts, shown beside the headline instead of inside it. */
fun List<AccountBalance>.lockedNet() = pesoOnly().filter { it.account.excludedFromBalance }.sumOf { it.netValue }

/** Each non-peso currency's net balance across its unarchived, unlocked accounts, sorted by code; never added to a peso total. */
fun List<AccountBalance>.otherCurrencyNet(): List<Pair<String, Long>> =
    filter { it.account.currency != Currencies.DEFAULT && !it.account.archived && !it.account.excludedFromBalance }
        .groupBy { it.account.currency }.map { (code, list) -> code to list.sumOf { it.netValue } }.sortedBy { it.first }

/** Signed total of review rows ([TransactionStatus.NEEDS_REVIEW]) shown under the headline; rows on locked accounts are left out like their balances. */
fun pendingNet(rows: List<Transaction>, accounts: List<AccountBalance>): Long {
    val locked = accounts.filter { it.account.excludedFromBalance }.map { it.account.id }.toSet()
    return rows.filter { it.status == TransactionStatus.NEEDS_REVIEW && it.accountId !in locked && it.currency == Currencies.DEFAULT }.sumOf {
        when (it.type) { TransactionType.INCOME -> it.amountMinor; TransactionType.EXPENSE -> -it.amountMinor; TransactionType.TRANSFER -> -it.feeMinor }
    }
}

/** What still points at an account the person is about to archive; archiving changes none of it. */
data class AccountClosure(val reviews: Int = 0, val drafts: Int = 0, val balanceMinor: Long = 0, val cardPlans: Int = 0,
                          val goals: Int = 0, val rules: Int = 0, val linkedApps: Int = 0) {
    val clear get() = this == AccountClosure()
}

/** [plans] are debt statuses; only unpaid plans billed to [account] count. Goals and rules count while active. */
fun accountClosure(account: Account, rows: List<Transaction>, drafts: List<CapturedDraft>, plans: List<DebtStatus>,
                   goals: List<Goal>, rules: List<MerchantRule>): AccountClosure {
    val id = account.id
    return AccountClosure(
        reviews = rows.count { it.status != TransactionStatus.CONFIRMED && (it.accountId == id || it.toAccountId == id) },
        drafts = drafts.count { it.accountId == id || it.toAccountId == id },
        balanceMinor = accountBalances(listOf(account), rows).single().estimate,
        cardPlans = plans.count { it.debt.cardAccountId == id && !it.paidOff },
        goals = goals.count { it.accountId == id && it.archivedAt == null },
        rules = rules.count { it.accountId == id && it.enabled },
        linkedApps = account.linkedApps.size)
}

/** Default Home order: cards first, then other accounts, locked accounts last; by name within each group. */
internal val autoAccountOrder: Comparator<AccountBalance> = compareBy<AccountBalance>(
    { it.account.excludedFromBalance }, { it.account.type != AccountType.CARD }, { it.account.name.lowercase() }, { it.account.id })

/** An account looks like its first linked app; accounts without one have no entry. */
fun accountIcons(accounts: List<Account>): Map<Long, String> =
    accounts.mapNotNull { a -> a.linkedApps.minOrNull()?.let { a.id to it } }.toMap()

/** Keeps known IDs in their saved positions, then appends the rest in [autoAccountOrder]; no saved IDs means fully automatic. */
internal fun homeAccountOrder(accounts: List<AccountBalance>, ids: List<Long>): List<AccountBalance> {
    val byId = accounts.associateBy { it.account.id }
    val saved = ids.distinct().mapNotNull(byId::get)
    val known = ids.toSet()
    return saved + accounts.filter { it.account.id !in known }.sortedWith(autoAccountOrder)
}

/** Whether [row] moves [account]'s estimate: confirmed rows in the account's own currency after its set balance. */
internal fun countsToward(row: Transaction, account: Account) =
    row.status == TransactionStatus.CONFIRMED && row.currency == account.currency && row.occurredAt > account.balanceAsOf

/** Change to the displayed figure, which is debt for cards: money in lowers it. */
internal fun Account.balanceDelta(movement: Long) = if (type == AccountType.CARD) -movement else movement

fun accountBalances(accounts: List<Account>, rows: List<Transaction>): List<AccountBalance> {
    val byId = accounts.withIndex().groupBy { it.value.id }
    val movements = LongArray(accounts.size)
    for (row in rows) {
        if (row.status != TransactionStatus.CONFIRMED) continue
        fun add(id: Long?) {
            byId[id]?.forEach { (index, account) ->
                if (row.currency == account.currency && row.occurredAt > account.balanceAsOf) movements[index] += accountMovement(row, account)
            }
        }
        add(row.accountId)
        // A self-transfer follows accountMovement's destination-first rule exactly once.
        if (row.type == TransactionType.TRANSFER && row.toAccountId != row.accountId) add(row.toAccountId)
    }
    return accounts.mapIndexed { index, account ->
        AccountBalance(account, account.balanceMinor + account.balanceDelta(movements[index]))
    }
}

sealed interface AccountHistoryItem {
    /** [balanceAfter] is the estimate right after this row, or null when the row does not move it. */
    data class Row(val transaction: Transaction, val movement: Long, val balanceAfter: Long?) : AccountHistoryItem
    /** Where the user set the balance; rows below it no longer move the estimate. */
    data class BalanceSet(val balanceMinor: Long, val at: Instant) : AccountHistoryItem
}

/**
 * [balance]'s rows newest first, as supplied, with a running balance on rows that count toward it and a
 * marker where its balance was set. Walks back from the current estimate, so it agrees with the tile.
 */
fun accountHistory(balance: AccountBalance, rows: List<Transaction>): List<AccountHistoryItem> {
    val account = balance.account
    var running = balance.estimate
    val manual = balance.manual
    var markerPlaced = manual == null
    return buildList {
        rows.filter { it.accountId == account.id || it.toAccountId == account.id }.forEach { row ->
            if (!markerPlaced && row.occurredAt <= manual!!.setAt) { add(AccountHistoryItem.BalanceSet(manual.minor, manual.setAt)); markerPlaced = true }
            val movement = accountMovement(row, account)
            if (countsToward(row, account)) {
                add(AccountHistoryItem.Row(row, movement, running))
                running -= account.balanceDelta(movement)
            } else add(AccountHistoryItem.Row(row, movement, null))
        }
        if (!markerPlaced) add(AccountHistoryItem.BalanceSet(manual!!.minor, manual.setAt))
    }
}

/**
 * The transaction that moves [balance]'s estimate to [targetMinor], or null when it already matches.
 * Cards hold debt, so lowering it is money in. Stamped [at], after any set balance so it counts.
 * @throws IllegalArgumentException if the difference does not fit in a Long.
 */
fun balanceAdjustment(balance: AccountBalance, targetMinor: Long, at: Instant): Transaction? {
    val current = balance.estimate
    val delta = targetMinor - current
    require(((targetMinor xor current) and (targetMinor xor delta)) >= 0 && delta != Long.MIN_VALUE) { "That adjustment is too large." }
    if (delta == 0L) return null
    val moneyIn = (balance.account.type == AccountType.CARD) == (delta < 0)
    return Transaction(title = BALANCE_ADJUSTMENT, amountMinor = abs(delta),
        type = if (moneyIn) TransactionType.INCOME else TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
        category = BALANCE_ADJUSTMENT, occurredAt = maxOf(at, balance.account.balanceAsOf + 1.milliseconds),
        sourceApp = null, captureId = null, accountId = balance.account.id)
}

const val BALANCE_ADJUSTMENT = "Balance adjustment"

internal fun Account.pickerLabel(): String = listOfNotNull(name, cardType?.takeIf { it.isNotBlank() },
    lastFour?.let { "Ending $it" }).joinToString(" · ")
