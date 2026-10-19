package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.time.Instant

enum class AccountType { BANK, CARD, WALLET }

data class Account(
    val id: Long = 0,
    val name: String,
    val type: AccountType,
    val cardType: String? = null,
    val lastFour: String? = null,
    val freeTransfer: Boolean = false,
    val balanceMinor: Long = 0,
    val balanceAsOf: Instant = Instant.fromEpochMilliseconds(Long.MIN_VALUE),
    val dueDate: Int? = null,
    val statementDate: Int? = null,
    val archived: Boolean = false,
    val linkedApps: Set<String> = emptySet(),
    val creditLimitMinor: Long? = null,
    /** "Lock funds": savings you don't plan to touch, shown on Home but left out of the headline balance and accounts total. */
    val excludedFromBalance: Boolean = false,
) {
    /**
     * Checks account fields without changing them.
     * @throws IllegalArgumentException if the name is blank, a supplied last-four value is not four ASCII
     * digits, a supplied billing day is outside 1–31, or a supplied credit limit in centavos is not positive.
     * Card type, billing days, and credit limit must all be null for non-card accounts, and card debt can't be
     * excluded from the balance: hiding what you owe would overstate what you have.
     */
    fun validate() {
        require(name.isNotBlank()) { "Enter an account name." }
        require(lastFour == null || lastFour.matches(Regex("[0-9]{4}"))) { "Enter exactly four digits." }
        require(dueDate == null || dueDate in 1..31) { "Due day must be 1–31." }
        require(statementDate == null || statementDate in 1..31) { "Statement day must be 1–31." }
        require(creditLimitMinor == null || creditLimitMinor > 0) { "Enter a credit limit above zero." }
        require(!excludedFromBalance || type != AccountType.CARD) { "Card debt can't be locked." }
        require(type == AccountType.CARD || (cardType == null && dueDate == null && statementDate == null && creditLimitMinor == null))
    }
}

/** [parentId] makes this a sub-category, one level deep; it spends against its parent's budget and has none of its own. */
data class Category(val id: Long = 0, val name: String, val type: TransactionType,
    val archived: Boolean = false, val budgetMinor: Long? = null, val parentId: Long? = null)

data class BudgetGroup(val id: Long = 0, val name: String, val fixedLimitMinor: Long? = null,
    val incomeBasisPoints: Int? = null, val categoryIds: Set<Long> = emptySet()) {
    fun limit(plannedIncomeMinor: Long?): Long? = when {
        fixedLimitMinor != null -> fixedLimitMinor
        incomeBasisPoints != null && plannedIncomeMinor != null -> plannedIncomeMinor / 10_000 * incomeBasisPoints + (plannedIncomeMinor % 10_000) * incomeBasisPoints / 10_000
        else -> null
    }
    fun validate() {
        require(name.isNotBlank()) { "Enter a group name." }
        require((fixedLimitMinor != null) xor (incomeBasisPoints != null)) { "Choose a fixed limit or a percentage of planned income." }
        require(fixedLimitMinor == null || fixedLimitMinor > 0) { "Enter a limit above zero." }
        require(incomeBasisPoints == null || incomeBasisPoints in 1..10_000) { "Enter a percentage from 0.01% to 100%." }
    }
}

data class FinancialConfiguration(val monthlyCapMinor: Long? = null, val plannedIncomeMinor: Long? = null) {
    fun validate() {
        require(monthlyCapMinor == null || monthlyCapMinor > 0) { "Enter a monthly allocation cap above zero." }
        require(plannedIncomeMinor == null || plannedIncomeMinor > 0) { "Enter planned monthly income above zero." }
    }
}

val DEFAULT_EXPENSE_CATEGORIES = listOf("Food", "Transport", "Bills", "Shopping", DEBT_PAYMENTS_CATEGORY, "Other")
const val INTEREST_CATEGORY = "Interest"
const val CASHBACK_CATEGORY = "Cashback"
val DEFAULT_INCOME_CATEGORIES = listOf("Salary", "Business", INTEREST_CATEGORY, CASHBACK_CATEGORY, "Refunds", "Gifts", "Other")

data class CapturedDraft(
    val id: Long = 0, val captureId: Long? = null, val title: String, val amountMinor: Long,
    val type: TransactionType, val inbound: Boolean?, val occurredAt: Instant, val sourceApp: String,
    val accountId: Long? = null, val toAccountId: Long? = null,
    val accountHint: String? = null,
    /** Only a TRANSFER carries a fee. */
    val feeMinor: Long = 0,
    val identifiers: List<NotificationIdentifier>? = null,
)

fun billingDate(year: Int, month: Int, day: Int): LocalDate {
    require(day in 1..31)
    val last = LocalDate(year, month, 1).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
    return LocalDate(year, month, minOf(day, last.day))
}

/** Only linked accounts are candidates. An explicit contradictory identifier prevents fallback. */
fun resolveAccount(accounts: List<Account>, sourceApp: String, body: String): Account? {
    val candidates = accounts.filter { !it.archived && sourceApp in it.linkedApps }
    return matchAccount(candidates, body, true)
}

private fun matchAccount(candidates: List<Account>, body: String, allowSingle: Boolean): Account? {
    val identifiers = Regex("(?i)(?:ending(?:\\s+in)?|ends(?:\\s+in)?|(?:account|acct|card)(?:\\s+(?:number|no\\.?))?)\\s*[:#*xX. -]*([0-9]{4,})\\b")
        .findAll(body).map { it.groupValues[1].takeLast(4) }.toSet()
    if (identifiers.isNotEmpty()) return candidates.filter { it.lastFour in identifiers }.singleOrNull()
    val named = candidates.filter { Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(it.name)}(?![\\p{L}\\p{N}])").containsMatchIn(body) }
    return named.singleOrNull() ?: candidates.singleOrNull().takeIf { named.isEmpty() && allowSingle }
}

/** For a transfer, separate the named counterparty from the notification's own account. */
fun resolveTransactionAccounts(accounts: List<Account>, sourceApp: String, body: String,
    type: TransactionType, inbound: Boolean?): Pair<Account?, Account?> {
    if (type != TransactionType.TRANSFER || inbound == null) return resolveAccount(accounts, sourceApp, body) to null
    val from = Regex("(?is)\\bfrom\\s+(.+?)(?=\\s+to\\s+|[;\\n]|$)").find(body)
    val to = Regex("(?is)\\bto\\s+(.+?)(?=\\s+from\\s+|[;\\n]|$)").find(body)
    val counterparty = if (inbound) from else to
    val ownSegment = (if (inbound) to else from)?.groupValues?.get(1)
        ?: counterparty?.let { body.removeRange(it.range) } ?: body
    val own = resolveAccount(accounts, sourceApp, ownSegment)
    val other = counterparty?.groupValues?.get(1)?.let { text ->
        matchAccount(accounts.filter { !it.archived && it.id != own?.id }, text, false)
    }
    return if (inbound) other to own else own to other
}
