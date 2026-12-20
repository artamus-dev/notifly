package ph.notifly.domain.model

data class Currency(val code: String, val name: String, val digits: Int)

/** Curated ISO 4217 currencies with their minor-unit digits. Amounts stay `Long` minor units of the account's currency. */
object Currencies {
    const val DEFAULT = "PHP"

    val all: List<Currency> = listOf(
        Currency("PHP", "Philippine peso", 2), Currency("USD", "US dollar", 2), Currency("EUR", "Euro", 2),
        Currency("GBP", "Pound sterling", 2), Currency("JPY", "Japanese yen", 0), Currency("KRW", "South Korean won", 0),
        Currency("SGD", "Singapore dollar", 2), Currency("HKD", "Hong Kong dollar", 2), Currency("AUD", "Australian dollar", 2),
        Currency("CAD", "Canadian dollar", 2), Currency("AED", "UAE dirham", 2), Currency("SAR", "Saudi riyal", 2),
        Currency("QAR", "Qatari riyal", 2), Currency("KWD", "Kuwaiti dinar", 3), Currency("BHD", "Bahraini dinar", 3),
        Currency("CNY", "Chinese yuan", 2), Currency("TWD", "New Taiwan dollar", 2), Currency("MYR", "Malaysian ringgit", 2),
        Currency("THB", "Thai baht", 2), Currency("NZD", "New Zealand dollar", 2), Currency("CHF", "Swiss franc", 2),
    )

    private val byCode = all.associateBy { it.code }
    private val factors = longArrayOf(1, 10, 100, 1000)

    fun isSupported(code: String): Boolean = code in byCode

    /** @throws IllegalArgumentException if [code] is not in [all]. */
    fun digits(code: String): Int = requireNotNull(byCode[code]) { "Unsupported currency $code." }.digits

    /** Minor units per major unit: 1, 10, 100 or 1000. */
    fun factor(code: String): Long = factors[digits(code)]
}

/** Rows in one currency; peso-only features call this with [Currencies.DEFAULT] so unlike amounts are never summed. */
fun List<Transaction>.inCurrency(code: String = Currencies.DEFAULT): List<Transaction> = filter { it.currency == code }
