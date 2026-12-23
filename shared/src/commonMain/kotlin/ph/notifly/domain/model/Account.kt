package ph.notifly.domain.model

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.time.Duration.Companion.days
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
    /** Apps for which this account catches alerts that name no account. Always a subset of [linkedApps]. */
    val primaryApps: Set<String> = emptySet(),
    val creditLimitMinor: Long? = null,
    /** "Lock funds": savings you don't plan to touch, shown on Home but left out of the headline balance and accounts total. */
    val excludedFromBalance: Boolean = false,
    val pinned: Boolean = false,
    /** ISO 4217 code; every transaction on this account is stored in this currency's minor units. */
    val currency: String = Currencies.DEFAULT,
) {
    /**
     * Checks account fields without changing them.
     * @throws IllegalArgumentException if the name is blank, a supplied last-four value is not four ASCII
     * digits, the currency is unsupported or not PHP on a card or an app-linked account, a supplied billing day is outside 1–31, or a supplied credit limit in centavos is not positive.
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
        require(linkedApps.containsAll(primaryApps)) { "A primary app must be linked." }
        require(Currencies.isSupported(currency)) { "Choose a supported currency." }
        require(currency == Currencies.DEFAULT || type != AccountType.CARD) { "Cards are in pesos only." }
        require(currency == Currencies.DEFAULT || (linkedApps.isEmpty() && primaryApps.isEmpty())) {
            "Apps can only be linked to peso accounts. Unlink them first." }
        require(type == AccountType.CARD || (cardType == null && dueDate == null && statementDate == null && creditLimitMinor == null))
    }
}

/**
 * [parentId] makes this a sub-category, one level deep; it spends against its parent's budget and has none of its own.
 * [countsAsFees] marks an expense category as holding fees and borrowing costs; its sub-categories count with it.
 */
data class Category(val id: Long = 0, val name: String, val type: TransactionType,
    val archived: Boolean = false, val budgetMinor: Long? = null, val parentId: Long? = null, val rollover: Rollover = Rollover(),
    val countsAsFees: Boolean = false)

data class BudgetGroup(val id: Long = 0, val name: String, val fixedLimitMinor: Long? = null,
    val incomeBasisPoints: Int? = null, val categoryIds: Set<Long> = emptySet(), val rollover: Rollover = Rollover()) {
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

/** [monthlyCapMinor] and [plannedIncomeMinor] are amounts per [period], whatever its length. */
data class FinancialConfiguration(val monthlyCapMinor: Long? = null, val plannedIncomeMinor: Long? = null,
    val period: BudgetPeriod = BudgetPeriod(), val capRollover: Rollover = Rollover()) {
    fun validate() {
        require(monthlyCapMinor == null || monthlyCapMinor > 0) { "Enter an allocation cap above zero." }
        require(plannedIncomeMinor == null || plannedIncomeMinor > 0) { "Enter planned income above zero." }
    }
}

val DEFAULT_EXPENSE_CATEGORIES = listOf("Food", "Transport", "Bills", "Shopping", "Delivery", "Clothing", DEBT_PAYMENTS_CATEGORY, "Other")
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

/**
 * Capture is peso-only, so accounts in another currency are never candidates.
 * Linked accounts are candidates; explicit card network plus last four can identify an unlinked card.
 * An explicit contradictory identifier prevents fallback.
 * [primaryFallback] lets the primary catch an alert that names no account; transfers turn it off, because a
 * guess there would move money between the wrong accounts.
 */
fun resolveAccount(accounts: List<Account>, sourceApp: String, body: String, primaryFallback: Boolean = true): Account? {
    val cards = cardIdentifiers(body)
    if (primaryFallback && cards.isNotEmpty()) return matchCardIdentifiers(accounts.filter { !it.archived && it.currency == Currencies.DEFAULT }, cards)
    val candidates = accounts.filter { !it.archived && it.currency == Currencies.DEFAULT && sourceApp in it.linkedApps }
    return matchAccount(candidates, body, candidates.defaultFor(sourceApp, primaryFallback))
}

/**
 * The one card a statement notice is about, or null when it could be none or several. An app's primary card never
 * counts here: a statement on the wrong card is worse than no draft.
 */
fun resolveStatementCard(accounts: List<Account>, sourceApp: String, body: String): Account? =
    resolveAccount(accounts.filter { it.type == AccountType.CARD }.map { it.copy(primaryApps = emptySet()) }, sourceApp, body)

/** The primary, when [resolveAccount] picks it only because an alert names none of several linked accounts. */
fun primaryFallbackAccount(accounts: List<Account>, sourceApp: String, body: String): Account? =
    resolveAccount(accounts, sourceApp, body)?.takeIf {
        resolveAccount(accounts.map { it.copy(primaryApps = emptySet()) }, sourceApp, body) == null
    }

private const val DEFAULT_ACCOUNT_NOTE = "No account in the alert, so "
private const val DEFAULT_ACCOUNT_NOTE_END = " Check the account. "

/** Prefixed to a capture reason when the account is a default rather than something the alert said. */
fun defaultAccountNote(name: String, fromHistory: Boolean): String =
    "$DEFAULT_ACCOUNT_NOTE$name was used${if (fromHistory) ", as for this merchant before" else ""}.$DEFAULT_ACCOUNT_NOTE_END"

fun String.hasDefaultAccountNote(): Boolean = startsWith(DEFAULT_ACCOUNT_NOTE)

fun String.withoutDefaultAccountNote(): String = if (hasDefaultAccountNote()) substringAfterLast(DEFAULT_ACCOUNT_NOTE_END) else this

/** The account that catches [pkg] alerts naming no account: the only linked one, else (if [primary]) the one marked primary. */
fun List<Account>.defaultFor(pkg: String, primary: Boolean = true): Account? {
    val linked = filter { !it.archived && pkg in it.linkedApps }
    return linked.singleOrNull() ?: if (primary) linked.singleOrNull { pkg in it.primaryApps } else null
}

private val cardIdentifierPattern = Regex(
    "(?i)\\b(Master\\s*card|Visa|JCB|American\\s+Express|Amex|UnionPay|Diners\\s+Club|Discover)\\b" +
        "(?:\\s+card)?(?:\\s+(?:ending(?:\\s+in)?|ends(?:\\s+in)?))?\\s*[:#*xX. -]*([0-9]{4})\\b",
)

private fun cardIdentifiers(body: String): List<Pair<String, String>> = cardIdentifierPattern.findAll(body)
    .map { normalizeCardNetwork(it.groupValues[1]) to it.groupValues[2] }.toList()

private fun normalizeCardNetwork(value: String): String = value.lowercase().filterNot { it.isWhitespace() }
    .let { if (it == "amex") "americanexpress" else it }

private fun matchCardIdentifiers(candidates: List<Account>, identifiers: List<Pair<String, String>>): Account? =
    candidates.filter { account -> account.type == AccountType.CARD && identifiers.any { (network, digits) ->
        account.lastFour == digits && account.cardType?.let(::normalizeCardNetwork) == network
    } }.singleOrNull()

private val accountIdentifierPattern =
    Regex("(?i)(?:ending(?:\\s+in)?|ends(?:\\s+in)?|(?:account|acct|card)(?:\\s+(?:number|no\\.?))?)\\s*[:#*xX. -]*([0-9]{4,})\\b")

/** The last four digits [resolveAccount] would key on: a card network's digits first, then an account or card number. */
fun printedLastFour(body: String): String? = cardIdentifiers(body).firstOrNull()?.second
    ?: accountIdentifierPattern.find(body)?.groupValues?.get(1)?.takeLast(4)

private fun matchAccount(candidates: List<Account>, body: String, fallback: Account?): Account? {
    val cards = cardIdentifiers(body)
    if (cards.isNotEmpty()) return matchCardIdentifiers(candidates, cards)
    val identifiers = accountIdentifierPattern.findAll(body).map { it.groupValues[1].takeLast(4) }.toSet()
    if (identifiers.isNotEmpty()) return candidates.filter { it.lastFour in identifiers }.singleOrNull()
    val named = candidates.filter { Regex("(?i)(?<![\\p{L}\\p{N}])${Regex.escape(it.name)}(?![\\p{L}\\p{N}])").containsMatchIn(body) }
    return named.singleOrNull() ?: fallback.takeIf { named.isEmpty() }
}

/** For a transfer, separate the named counterparty from the notification's own account. */
fun resolveTransactionAccounts(accounts: List<Account>, sourceApp: String, body: String,
    type: TransactionType, inbound: Boolean?): Pair<Account?, Account?> {
    if (type != TransactionType.TRANSFER || inbound == null) return resolveAccount(accounts, sourceApp, body, primaryFallback = type != TransactionType.TRANSFER) to null
    val from = Regex("(?is)\\bfrom\\s+(.+?)(?=\\s+to\\s+|[;\\n]|$)").find(body)
    val to = Regex("(?is)\\bto\\s+(.+?)(?=\\s+from\\s+|[;\\n]|$)").find(body)
    val counterparty = if (inbound) from else to
    val ownSegment = (if (inbound) to else from)?.groupValues?.get(1)
        ?: counterparty?.let { body.removeRange(it.range) } ?: body
    val own = resolveAccount(accounts, sourceApp, ownSegment, primaryFallback = false)
    val other = counterparty?.groupValues?.get(1)?.let { text ->
        matchAccount(accounts.filter { !it.archived && it.currency == Currencies.DEFAULT && it.id != own?.id }, text, null)
    }
    return if (inbound) other to own else own to other
}

enum class AccountGuess { LAST_FOUR, NAME, ONLY_LINKED, HISTORY, DEFAULT }

/** Why capture assigned [account]; mirrors the order [matchAccount] tries. */
fun explainGuess(account: Account, accounts: List<Account>, sourceApp: String, accountHint: String?): AccountGuess = when {
    accountHint != null && account.lastFour == accountHint -> AccountGuess.LAST_FOUR
    sourceApp in account.linkedApps && accounts.count { !it.archived && sourceApp in it.linkedApps } == 1 -> AccountGuess.ONLY_LINKED
    else -> AccountGuess.NAME
}

/** Most-used non-archived account for confirmed transactions with the same app and title; null on tie or no history. [inbound] counts the receiving side of transfers. */
fun historyGuess(accounts: List<Account>, transactions: List<Transaction>, sourceApp: String?, title: String, inbound: Boolean = false): Account? =
    historyLeaders(accounts, transactions, sourceApp, title, inbound).singleOrNull()

/** The peso accounts tied for most use by [historyGuess]'s count, by name; more than one is a tie. Capture is peso-only. */
fun historyLeaders(accounts: List<Account>, transactions: List<Transaction>, sourceApp: String?, title: String, inbound: Boolean = false): List<Account> {
    if (sourceApp == null || title.isBlank()) return emptyList()
    val live = accounts.filter { !it.archived && it.currency == Currencies.DEFAULT }.associateBy { it.id }
    val counts = transactions.filter { it.status == TransactionStatus.CONFIRMED && it.sourceApp == sourceApp &&
        it.title.trim().equals(title.trim(), ignoreCase = true) }
        .mapNotNull { if (inbound) it.toAccountId else it.accountId }.filter { it in live }
        .groupingBy { it }.eachCount()
    val best = counts.maxOfOrNull { it.value } ?: return emptyList()
    return counts.filterValues { it == best }.keys.mapNotNull { live[it] }.sortedBy { it.name.lowercase() }
}

/** The note for an account tie, which never preselects: "Used Maya and BPI equally. Pick one." */
fun tieNote(tied: List<Account>): String? = when {
    tied.size < 2 -> null
    tied.size == 2 -> "Used ${tied[0].name} and ${tied[1].name} equally. Pick one."
    else -> "Used several accounts equally. Pick one."
}

/** Top account IDs by confirmed use (either side of a transfer) in the last 90 days. */
fun frequentAccountIds(transactions: List<Transaction>, now: Instant, limit: Int = 3): List<Long> =
    transactions.filter { it.status == TransactionStatus.CONFIRMED && it.occurredAt >= now - 90.days }
        .flatMap { listOfNotNull(it.accountId, it.toAccountId) }
        .groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key })
        .take(limit).map { it.key }

enum class PickerSection { SUGGESTED, PINNED, FREQUENT, ALL }

/** Each account appears once, in its highest section: suggested, pinned, frequent (given order), then the rest A–Z. */
fun pickerSections(accounts: List<Account>, suggested: Set<Long>, frequent: List<Long>): List<Pair<PickerSection, Account>> {
    val byName = accounts.sortedBy { it.name.lowercase() }
    val byId = accounts.associateBy { it.id }
    val placed = mutableSetOf<Long>()
    val out = mutableListOf<Pair<PickerSection, Account>>()
    fun add(section: PickerSection, list: List<Account>) = list.forEach { if (placed.add(it.id)) out += section to it }
    add(PickerSection.SUGGESTED, byName.filter { it.id in suggested })
    add(PickerSection.PINNED, byName.filter { it.pinned })
    add(PickerSection.FREQUENT, frequent.mapNotNull { byId[it] })
    add(PickerSection.ALL, byName)
    return out
}
