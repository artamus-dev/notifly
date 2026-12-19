package ph.notifly.data.parser

import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.model.TransactionType

/** Executes only literal templates with one numeric amount slot. User text is always regex-escaped. */
class NotificationTemplateParser(private val amounts: NotificationParser = NotificationParser()) {
    fun parse(body: String, templates: List<NotificationTemplate>, financeApps: Collection<String> = emptyList()): ParseOutcome? {
        val normalizedBody = body.trim().replace(Regex("\\s+"), " ")
        if (!safeForTemplate(normalizedBody)) return null
        val candidates = templates.filter { it.enabled }.mapNotNull { template ->
            runCatching { template.validate() }.getOrNull() ?: return@mapNotNull null
            val (before, after) = template.pattern.split(NotificationTemplate.AMOUNT_TOKEN, limit = 2)
            val expression = Regex(
                // The slot must cover the whole number: fixed text may not take digits, a decimal part or a K suffix from it.
                "^${Regex.escape(before.replace(Regex("\\s+"), " "))}(?<![0-9])(?<![0-9][.,])($AMOUNT)(?![0-9])(?![.,][0-9])(?![kK])" +
                    "${Regex.escape(after.replace(Regex("\\s+"), " "))}$",
                RegexOption.IGNORE_CASE,
            )
            val match = expression.matchEntire(normalizedBody) ?: return@mapNotNull null
            val raw = match.groupValues[1]
            val minor = runCatching { amounts.toMinorUnits(raw) }.getOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            if (!safeAroundAmount(normalizedBody, match.groups[1]!!.range, raw)) return@mapNotNull null
            template to (raw to minor)
        }
        if (candidates.isEmpty()) return null
        if (candidates.size != 1) return ParseOutcome.Unrecognized(
            "More than one local template matched. No transaction was drafted; disable or refine the overlapping templates.",
        )
        val (template, amount) = candidates.single()
        val (raw, minor) = amount
        if (financeApps.any { app -> amounts.appNames(app).any { containsWholeLabel(normalizedBody, it) } }) return ParseOutcome.Unrecognized(
            "This message mentions another finance app. Check whether it is a transfer before creating a transaction.",
        )
        val inbound = template.type == TransactionType.INCOME
        return ParseOutcome.Parsed(
            TransactionDraft(
                amountMinor = minor,
                currency = "PHP",
                type = template.type,
                merchant = template.merchant?.takeIf { it.isNotBlank() },
                matchedAmount = raw,
                matchedDirection = "Your local template: ${if (inbound) "income" else "expense"}",
                amountConfidence = Confidence.HIGH,
                directionConfidence = Confidence.LOW,
                merchantConfidence = if (template.merchant.isNullOrBlank()) Confidence.LOW else Confidence.HIGH,
                // Direction stays unknown to capture so a template draft is never paired into an automatic transfer.
                inbound = null,
            ),
            "Matched your local template. Confirm the amount, direction, and account before adding it.",
        )
    }

    private fun safeForTemplate(body: String): Boolean {
        if (body.isBlank() || body.length > 4096) return false
        if (AmountContexts.transactionStatus(body) != null) return false
        if (AmountContexts.find(body).any { it.blocked }) return false
        if (Regex("(?i)\\b(?:pending|cancelled|canceled|hold|preauth|pre-auth|statement|balance|invoice|receipt|bill|due|transfer|own account)\\b|to your account|between your accounts")
                .containsMatchIn(body)) return false
        if (amounts.selfTransferHints.any { containsWholeLabel(body, it) }) return false
        // Templates take a bare number, so any other explicit currency must refuse instead of becoming pesos.
        if (Regex("(?i)\\b(?:$FOREIGN_CODES)\\b|[$€£¥₩₹฿₫]").containsMatchIn(body)) return false
        val inbound = AmountContexts.inbound.any { containsWholeLabel(body, it) }
        val outbound = AmountContexts.outbound.any { containsWholeLabel(body, it) }
        return !(inbound && outbound)
    }

    /**
     * The standard parser only sees amounts it can read as PHP, so a bare number slot is checked as if it were
     * written "PHP 125.00": wording that makes that amount scheduled, pending, a balance or otherwise incomplete
     * must refuse even though no standard amount context exists in the original text.
     */
    private fun safeAroundAmount(body: String, slot: IntRange, raw: String): Boolean {
        val before = body.substring(0, slot.first)
        val marked = if (Regex("(?i)(?:PHP|₱|(?<![A-Za-z])P)\\s*$").containsMatchIn(before)) "" else "PHP "
        return AmountContexts.find(before + marked + raw + body.substring(slot.last + 1)).none { it.blocked }
    }

    private fun containsWholeLabel(body: String, label: String): Boolean {
        val normalized = label.trim()
        if (normalized.isEmpty()) return false
        return Regex("(?i)(?<![A-Za-z0-9])${Regex.escape(normalized)}(?![A-Za-z0-9])")
            .containsMatchIn(body)
    }

    private companion object {
        const val FOREIGN_CODES = "USD|EUR|GBP|SGD|JPY|CNY|HKD|AUD|CAD|NZD|KRW|AED|SAR|THB|MYR|IDR|VND|INR|CHF|TWD|QAR|KWD|BHD|OMR|BND|MOP"
        const val AMOUNT = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]{1,2})?(?:[kK])?"
    }
}
