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
                "^${Regex.escape(before.replace(Regex("\\s+"), " "))}($AMOUNT)${Regex.escape(after.replace(Regex("\\s+"), " "))}$",
                RegexOption.IGNORE_CASE,
            )
            val match = expression.matchEntire(normalizedBody) ?: return@mapNotNull null
            val raw = match.groupValues[1]
            val minor = runCatching { amounts.toMinorUnits(raw) }.getOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
            template to (raw to minor)
        }
        if (candidates.isEmpty()) return null
        if (candidates.size != 1) return ParseOutcome.Unrecognized(
            "More than one local template matched. No transaction was drafted; disable or refine the overlapping templates.",
        )
        val (template, amount) = candidates.single()
        val (raw, minor) = amount
        if (financeApps.any { app -> containsWholeLabel(normalizedBody, app) }) return ParseOutcome.Unrecognized(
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
                inbound = inbound,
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
        if (Regex("(?i)\\b(?:USD|EUR|GBP)\\b|[$€£]").containsMatchIn(body)) return false
        val inbound = AmountContexts.inbound.any { containsWholeLabel(body, it) }
        val outbound = AmountContexts.outbound.any { containsWholeLabel(body, it) }
        return !(inbound && outbound)
    }

    private fun containsWholeLabel(body: String, label: String): Boolean {
        val normalized = label.trim()
        if (normalized.isEmpty()) return false
        return Regex("(?i)(?<![A-Za-z0-9])${Regex.escape(normalized)}(?![A-Za-z0-9])")
            .containsMatchIn(body)
    }

    private companion object {
        const val AMOUNT = "(?:[0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.[0-9]{1,2})?(?:[kK])?"
    }
}
