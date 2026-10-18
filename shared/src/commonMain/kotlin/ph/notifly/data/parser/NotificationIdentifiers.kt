package ph.notifly.data.parser

import ph.notifly.domain.model.IdentifierType
import ph.notifly.domain.model.NotificationIdentifier

/** Explicitly labeled identifiers, independent of financial classification. */
object NotificationIdentifiers {
    private val secret = Regex("(?i)(?<![\\p{L}\\p{N}_])(?:otp|pin|one[\\s-]+time[\\s-]+(?:password|passcode)|verification[\\s-]+code)(?![\\p{L}\\p{N}_])")
    private val label = Regex("(?i)(?<![\\p{L}\\p{N}_])(?<kind>reference|ref\\.?|transaction|txn|order)(?![\\p{L}\\p{N}_])(?<suffix>\\s*(?:id|number|no\\.?|code)(?![\\p{L}\\p{N}_]))?(?<separator>\\s*[:#=]\\s*|\\s+)")
    private val value = Regex("[^\\s,;:!?()\\[\\]{}\"'<>]+")
    private val code = Regex("[A-Za-z0-9](?:[A-Za-z0-9._/-]*[A-Za-z0-9])?")
    private val masked = Regex("(?i)x{2,}")
    private val missing = setOf("none", "null", "unknown", "pending", "unavailable", "n/a", "na", "not", "see", "is", "number", "code", "id")

    fun extract(text: String): List<NotificationIdentifier>? {
        if (text.isBlank() || text.length > 8192 || secret.containsMatchIn(text)) return null
        val labels = label.findAll(text).toList()
        return labels.mapNotNull { hit ->
            val start = hit.range.last + 1
            val match = value.find(text, start)?.takeIf { it.range.first == start }
                ?: return@mapNotNull null
            val token = match.value.trimEnd('.')
            if (token.length !in 1..128 || !code.matches(token) || masked.containsMatchIn(token) ||
                token.lowercase() in missing || match.range.last + 1 < text.length &&
                text[match.range.last + 1] in ",:") return@mapNotNull null
            if (labels.any { other -> other !== hit && other.range.first in start..match.range.last })
                return@mapNotNull null
            // A whitespace-only label is too ambiguous to distinguish metadata from prose.
            val separator = hit.groups["separator"]!!.value
            if (hit.groups["suffix"] == null && separator.none { it in ":#=" })
                return@mapNotNull null
            val kind = hit.groups["kind"]!!.value.lowercase().trimEnd('.')
            NotificationIdentifier(when (kind) {
                "reference", "ref" -> IdentifierType.REFERENCE
                "transaction", "txn" -> IdentifierType.TRANSACTION
                else -> IdentifierType.ORDER
            }, token)
        }.distinct().toList().takeIf { it.isNotEmpty() }
    }
}
