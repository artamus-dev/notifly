package ph.notifly.data.parser

import ph.notifly.domain.model.TransactionType

/**
 * Reads label/value receipts (Amount, Fee, Total, To) as `OcrRows` rebuilds them, one row per line.
 * Shared images only; notification text never comes here.
 *
 * A value must fill the rest of its labelled row and read cleanly: no OCR repair inside amounts, and
 * no field is computed from the others (never total minus fee).
 */
class ReceiptParser(private val rules: NotificationParser = NotificationParser()) {
    private val amountLabel = Regex("""(?i)^amount(?:\s+(?:sent|paid|transferred|received))?(?![a-z])""")
    private val totalLabel = Regex("""(?i)^total(?:\s+amount)?(?:\s+(?:sent|paid|transferred|debited))?(?![a-z])""")
    private val feeLabel = Regex("""(?i)^(?:(?:transaction|service|convenience|transfer)\s+)?fee(?![a-z])""")
    private val payeeLabel = Regex("""(?i)^(?:sent to|paid to|send to|to|recipient|receiver|merchant|biller)\s*[:\-]?\s+(.+)$""")
    // Currency is optional only when centavos are printed, so a bare count or ID is never an amount.
    private val value = Regex("""(?i)^\s*[:\-]?\s*-?\s*(PHP|₱|P)?\s*([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(\.[0-9]{2})?\s*$""")
    private val foreign = Regex("""(?i)(?<![a-z])(?:USD|EUR|GBP)(?![a-z])|[$€£]""")
    private val transferWords = listOf("transfer", "fund transfer", "send money", "express send")

    /**
     * Null when the text has no labelled amount row, so the caller can try the notification parser.
     * Failed, pending or foreign-currency receipts are [ParseOutcome.Unrecognized].
     */
    fun parse(text: String, financeApps: Collection<String> = emptyList()): ParseOutcome? {
        val rows = text.lines().map { it.trim() }
        val amounts = labelled(rows, amountLabel)
        val totals = labelled(rows, totalLabel)
        if (amounts.isEmpty() && totals.isEmpty()) return null
        if (rows.any { foreign.containsMatchIn(it) }) return ParseOutcome.Unrecognized("Receipt is not in pesos.")
        if (has(text, AmountContexts.incomplete)) return ParseOutcome.Unrecognized("Receipt shows a failed, pending or cancelled transaction.")

        val chosen = amounts.ifEmpty { totals }
        val (matched, amountMinor) = chosen.first()
        if (amountMinor <= 0) return ParseOutcome.Unrecognized("Amount is outside the supported range.")
        val fee = labelled(rows, feeLabel).map { it.second }.distinct().singleOrNull()?.takeIf { amounts.isNotEmpty() } ?: 0L

        val inWord = AmountContexts.inbound.firstOrNull { has(text, listOf(it)) }
        val outWord = AmountContexts.outbound.firstOrNull { has(text, listOf(it)) }
        val transferWord = transferWords.firstOrNull { has(text, listOf(it)) }
        if (inWord == null && outWord == null && transferWord == null) {
            return ParseOutcome.Unrecognized("No payment wording on the receipt.")
        }
        val merchant = rows.firstNotNullOfOrNull { payeeLabel.find(it)?.groupValues?.get(1)?.trim() }
            ?.takeIf { it.length <= 40 && it.any(Char::isLetter) }
        val mentionedApp = merchant?.let { rules.mentionedApp(it, financeApps) }
        val ambiguous = inWord != null && outWord != null
        val inbound = when {
            ambiguous -> null
            inWord != null -> true
            else -> false
        }
        val type = when {
            mentionedApp != null -> TransactionType.TRANSFER
            inbound == true -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }
        val notes = buildList {
            add("Read from the receipt's labelled rows.")
            if (amounts.isEmpty()) add("Only a total is shown; the fee was not separated.")
            if (chosen.map { it.second }.distinct().size > 1) add("The receipt shows more than one amount.")
            if (mentionedApp != null) add("Mentions $mentionedApp, another of your finance apps. Probably a transfer — counting it would double your spending.")
            if (fee > 0 && type != TransactionType.TRANSFER) add("The receipt also shows a fee of ${matchedFee(rows)}; it is not included.")
            when {
                ambiguous -> add("Both inbound and outbound wording appear. Direction needs a human.")
                inWord == null && outWord == null -> add("Only transfer wording; check the direction.")
            }
        }
        val draft = TransactionDraft(
            amountMinor = amountMinor,
            currency = "PHP",
            type = type,
            merchant = merchant,
            matchedAmount = matched,
            matchedDirection = inWord ?: outWord ?: transferWord!!,
            amountConfidence = if (chosen.map { it.second }.distinct().size > 1) Confidence.LOW else Confidence.HIGH,
            directionConfidence = if (ambiguous || (inWord == null && outWord == null)) Confidence.LOW else Confidence.HIGH,
            merchantConfidence = if (merchant == null) Confidence.LOW else Confidence.HIGH,
            inbound = inbound,
            feeMinor = if (type == TransactionType.TRANSFER) fee else 0L,
        )
        return ParseOutcome.Parsed(draft, notes.joinToString(" "))
    }

    /** (value text, minor units) for each row whose whole remainder after [label] is one clean amount. */
    private fun labelled(rows: List<String>, label: Regex): List<Pair<String, Long>> = rows.mapNotNull { row ->
        val head = label.find(row) ?: return@mapNotNull null
        val rest = row.substring(head.range.last + 1)
        val m = value.find(rest) ?: return@mapNotNull null
        val (currency, whole, cents) = m.destructured
        if (currency.isEmpty() && cents.isEmpty()) return@mapNotNull null
        val minor = runCatching { rules.toMinorUnits(whole + cents) }.getOrNull() ?: return@mapNotNull null
        rest.trim().trimStart(':', '-').trim() to minor
    }

    private fun matchedFee(rows: List<String>) = labelled(rows, feeLabel).first().first

    private fun has(text: String, words: List<String>) =
        words.any { Regex("(?i)(?<![a-z0-9_])${Regex.escape(it)}(?![a-z0-9_])").containsMatchIn(text) }
}
