package ph.notifly.data.parser

import kotlinx.datetime.LocalDate

/** The labeled figures of a card statement notice. At least one amount is present; null means the notice didn't say. */
data class StatementNotice(val closingOn: LocalDate?, val closingBalanceMinor: Long?, val minimumDueMinor: Long?, val dueOn: LocalDate?)

/**
 * Reads a bank's card statement notice. Every figure must sit directly after its own label: an amount or date that is
 * merely nearby stays missing, and so does a label that appears with two different values.
 */
class CardStatementParser(private val amounts: NotificationParser = NotificationParser(),
                          private val bills: BillReminderParser = BillReminderParser(amounts)) {
    private val statement = Regex("""(?i)\b(?:e-?)?(?:statement|SOA)\b""")
    private val cardWord = Regex("""(?i)\b(?:credit\s+card|card|visa|master\s*card|jcb|amex|american\s+express|unionpay)\b""")
    private val loan = Regex("""(?i)\bloan\b""")
    private val paid = Regex(
        """(?i)\bpayment\b[^\n]{0,60}\b(?:received|posted|successful|processed|credited)\b|\breceived\b[^\n]{0,30}\bpayment\b|""" +
            """\bthank you for\b[^\n]{0,20}\bpayment\b|\b(?:you|fully|was|been)\s+paid\b""",
    )
    private val minimumLabel = Regex("""(?i)\bmin(?:imum|\.)?\s+(?:(?:required|monthly|total|amount|amt\.?|balance|payment)\s+){0,3}(?:due|payment(?:\s+amount)?)\b""")
    private val totalLabel = Regex("""(?i)\b(?:total\s+(?:(?:amount|amt\.?|balance|payment)\s+)?due|statement\s+balance|closing\s+balance|(?:amount|amt\.?)\s+due)\b""")
    /** "Minimum monthly amount due" is not the total, and neither is an installment or what an older statement or a partial payment left. */
    private val otherAmount = Regex("""(?i)\b(?:min(?:imum|\.)?|past|previous|overdue|remaining|unpaid|installment|monthly)(?:\s+[a-z]+){0,2}\s*$""")
    /** "Total and minimum amount due: A and B" pairs two amounts with one label, so neither can be told apart. Labels stacked above their amounts are the same. */
    private val sharedLabel = Regex("""(?i)\b(?:total|min(?:imum|\.)?|amount|amt\.?|balance|payment|due)\s*(?:\band\b|\bor\b|[,&/|+:–—-])?\s*(?:(?:the|your)\s+)?$""")
    private val afterLabel = Regex("""(?i)[\s:=–—-]*(?:(?:is|of|ay|na)\b[\s:]*)?""")
    /** A dash right after the label separates it from the amount; any other dash before the amount is a minus sign. */
    private val minus = Regex("""[-–—]$|\S\s*[-–—]""")
    private val credit = Regex("""(?i)^\s*CR\b""")
    private val dueLabel = Regex("""(?i)(?:\bdue(?:\s+date)?|\bon or before|\bbago|\bhuling araw|\bpay(?:ment)?\s+by)\W*(?:(?:on|by|is|ay|sa|ng)\W+)?$""")
    private val closingLabel = Regex(
        """(?i)\b(?:(?:statement|SOA)(?:\s+of\s+account)?\s+(?:dated?|as\s+of)|closing(?:\s+date)?|cut-?\s?off(?:\s+date)?|billing\s+date)\W*(?:(?:is|on|of|ay)\W+)?$""",
    )

    /**
     * Returns the notice's figures, or null unless it is about a card's statement and states a total or minimum due in
     * pesos. A payment confirmation is never a statement. Dates without a year resolve around [today]: a closing date is
     * the latest one not after it, a due date the next one from a week before it.
     */
    fun parse(body: String, today: LocalDate): StatementNotice? {
        if (body.length > 8192 || paid.containsMatchIn(body)) return null
        val minimumLabels = minimumLabel.findAll(body).toList()
        val hasMinimum = minimumLabels.isNotEmpty()
        if (!hasMinimum && !statement.containsMatchIn(body)) return null
        if (!cardWord.containsMatchIn(body) && (!hasMinimum || loan.containsMatchIn(body))) return null
        val totalLabels = totalLabel.findAll(body).filterNot { otherAmount.containsMatchIn(body.substring(0, it.range.first)) }.toList()
        val total = amount(body, totalLabels)
        val minimum = amount(body, minimumLabels)
        if (total == null && minimum == null) return null
        return StatementNotice(
            closingOn = labeledDate(body, closingLabel) { month, day -> latest(month, day, today) }?.takeIf { it <= today },
            closingBalanceMinor = total, minimumDueMinor = minimum,
            dueOn = labeledDate(body, dueLabel) { month, day -> bills.upcoming(month, day, today) },
        )
    }

    /** The one peso amount written right after any of [labels]. Zero is a real figure; a credit balance is not an amount due. */
    private fun amount(body: String, labels: List<MatchResult>): Long? {
        val money = AmountContexts.find(body).map { it.match }.associateBy { it.range.first }
        return labels.filterNot { sharedLabel.containsMatchIn(body.substring(0, it.range.first)) }.mapNotNull { label ->
            val start = afterLabel.matchAt(body, label.range.last + 1)?.range?.last?.plus(1) ?: (label.range.last + 1)
            val match = money[start]?.takeIf { amounts.supportedCurrency(body, it) } ?: return@mapNotNull null
            if (minus.containsMatchIn(body.substring(label.range.last + 1, start)) || credit.containsMatchIn(body.substring(match.range.last + 1))) return@mapNotNull null
            runCatching { amounts.toMinorUnits(match.groupValues[1] + match.groupValues.getOrNull(2).orEmpty()) }.getOrNull()
        }.distinct().singleOrNull()
    }

    private fun labeledDate(body: String, label: Regex, yearless: (Int, Int) -> LocalDate?): LocalDate? =
        bills.dates(body, yearless).filter { (at, _) -> label.containsMatchIn(body.substring(0, at).takeLast(40)) }
            .map { it.second }.distinct().singleOrNull()

    private fun latest(month: Int, day: Int, today: LocalDate): LocalDate? = listOf(today.year, today.year - 1)
        .firstNotNullOfOrNull { y -> runCatching { LocalDate(y, month, day) }.getOrNull()?.takeIf { it <= today } }
}
