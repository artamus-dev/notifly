package ph.notifly.domain.model

/** A local, source-specific pattern for extracting one explicitly marked PHP amount. */
data class NotificationTemplate(
    val id: Long = 0,
    val sourceApp: String,
    val pattern: String,
    val type: TransactionType,
    val merchant: String? = null,
    val enabled: Boolean = true,
) {
    fun validate() {
        require(sourceApp.isNotBlank()) { "Choose an allowed app." }
        require(pattern.length <= MAX_PATTERN_LENGTH) { "Template is too long." }
        require(pattern.countOccurrences(AMOUNT_TOKEN) == 1) { "Use {amount} exactly once." }
        require(pattern.replace(AMOUNT_TOKEN, "").count { !it.isWhitespace() } >= 3) {
            "Include fixed message wording around the amount."
        }
        require(type == TransactionType.INCOME || type == TransactionType.EXPENSE) {
            "Templates cannot infer transfers."
        }
        require(merchant == null || merchant.length <= MAX_MERCHANT_LENGTH) { "Merchant name is too long." }
    }

    companion object {
        const val AMOUNT_TOKEN = "{amount}"
        const val MAX_PATTERN_LENGTH = 500
        const val MAX_MERCHANT_LENGTH = 80
        const val MAX_PER_SOURCE = 100
    }
}

private fun String.countOccurrences(token: String): Int = windowed(token.length).count { it == token }
