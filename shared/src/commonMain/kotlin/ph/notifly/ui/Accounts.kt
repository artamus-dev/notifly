package ph.notifly.ui

import ph.notifly.data.local.ManualBalance
import ph.notifly.domain.model.*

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

/** An account looks like its first linked app; accounts without one have no entry. */
fun accountIcons(accounts: List<Account>): Map<Long, String> =
    accounts.mapNotNull { a -> a.linkedApps.minOrNull()?.let { a.id to it } }.toMap()

/** Keeps known IDs in their saved positions, then appends new accounts in repository order. */
internal fun homeAccountOrder(accounts: List<AccountBalance>, ids: List<Long>): List<AccountBalance> {
    val byId = accounts.associateBy { it.account.id }
    val saved = ids.distinct().mapNotNull(byId::get)
    val known = ids.toSet()
    return saved + accounts.filter { it.account.id !in known }
}

fun accountBalances(accounts: List<Account>, rows: List<Transaction>): List<AccountBalance> = accounts.map { account ->
    val movement = rows.filter { it.status == TransactionStatus.CONFIRMED && it.currency == "PHP" &&
        it.occurredAt > account.balanceAsOf }.sumOf { row ->
        when {
            row.type == TransactionType.TRANSFER && row.toAccountId == account.id -> row.amountMinor
            row.accountId != account.id -> 0L
            row.type == TransactionType.INCOME -> row.amountMinor
            row.type == TransactionType.TRANSFER -> -row.amountMinor - row.feeMinor
            else -> -row.amountMinor
        }
    }
    AccountBalance(account, account.balanceMinor + if (account.type == AccountType.CARD) -movement else movement)
}

internal fun Account.pickerLabel(): String = listOfNotNull(name, cardType?.takeIf { it.isNotBlank() },
    lastFour?.let { "Ending $it" }).joinToString(" · ")
