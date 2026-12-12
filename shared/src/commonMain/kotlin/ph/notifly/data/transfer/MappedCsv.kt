package ph.notifly.data.transfer

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.*

enum class MappedDateFormat(val label: String) { ISO("2026-03-31"), DAY_FIRST("31/03/2026"), MONTH_FIRST("03/31/2026") }

/** Which CSV columns hold what. Column names only; amounts are never stored here. [amount] is signed (negative = expense); otherwise [debit] and [credit] are separate columns. */
data class ColumnMapping(val name: String, val date: String, val description: String, val amount: String? = null,
    val debit: String? = null, val credit: String? = null, val reference: String? = null, val dateFormat: MappedDateFormat = MappedDateFormat.ISO) {
    fun isComplete() = date.isNotBlank() && description.isNotBlank() && (!amount.isNullOrBlank() || (!debit.isNullOrBlank() && !credit.isNullOrBlank()))
}

/** One file row: a draft, or the reason it can't be imported. The reason never echoes cell contents. */
data class MappedRow(val line: Int, val entry: TransactionCsv.Entry?, val problem: String?)

object MappedCsv {
    fun headers(csv: String): List<String> {
        require(csv.length <= TransactionCsv.MAX_CHARS) { "CSV is too large. Use a file under 5 million characters." }
        return TransactionCsv.records(csv.removePrefix("\uFEFF"), TransactionCsv.MAX_MAPPED_COLUMNS).firstOrNull()?.map { it.trim() }
            ?: throw IllegalArgumentException("This CSV is empty. Choose another file.")
    }

    /** Parses every row on its own, so one bad row doesn't block the rest. */
    fun decode(csv: String, mapping: ColumnMapping, zone: TimeZone = TimeZone.currentSystemDefault()): List<MappedRow> {
        require(csv.length <= TransactionCsv.MAX_CHARS) { "CSV is too large. Use a file under 5 million characters." }
        val records = TransactionCsv.records(csv.removePrefix("\uFEFF"), TransactionCsv.MAX_MAPPED_COLUMNS)
        val header = records.firstOrNull()?.map { it.trim() } ?: throw IllegalArgumentException("This CSV is empty. Choose another file.")
        require(records.size <= TransactionCsv.MAX_ROWS + 1) { "Import up to 10,000 transactions at a time." }
        fun index(column: String?) = column?.takeIf { it.isNotBlank() }?.let { c -> header.indexOf(c).also { require(it >= 0) { "A mapped column is missing from this file." } } }
        require(mapping.isComplete()) { "Choose the date, description and amount columns." }
        val date = index(mapping.date)!!; val description = index(mapping.description)!!
        val amount = index(mapping.amount); val debit = index(mapping.debit); val credit = index(mapping.credit); val reference = index(mapping.reference)
        return records.drop(1).mapIndexed { i, f ->
            val line = i + 2
            fun bad(why: String) = MappedRow(line, null, "Row $line: $why")
            if (f.size != header.size) return@mapIndexed bad("wrong number of columns.")
            val day = parseDate(f[date].trim(), mapping.dateFormat) ?: return@mapIndexed bad("unreadable date.")
            val title = f[description].trim()
            if (title.isEmpty()) return@mapIndexed bad("missing description.")
            val signed: Long? = if (amount != null) parseMinor(f[amount]) else {
                val out = f[debit!!].trim().let { if (it.isEmpty()) 0L else parseMinor(it)?.let { v -> kotlin.math.abs(v) } }
                val inn = f[credit!!].trim().let { if (it.isEmpty()) 0L else parseMinor(it)?.let { v -> kotlin.math.abs(v) } }
                if (out == null || inn == null || (out != 0L) == (inn != 0L)) null else if (out != 0L) -out else inn
            }
            // No amount means no transaction; never invent one.
            if (signed == null || signed == 0L) return@mapIndexed bad("no readable amount.")
            val ref = reference?.let { f[it].trim() }?.takeIf { it.isNotEmpty() }
            val at = day.atStartOfDayIn(zone)
            MappedRow(line, TransactionCsv.Entry(Transaction(title = title, amountMinor = kotlin.math.abs(signed),
                type = if (signed < 0) TransactionType.EXPENSE else TransactionType.INCOME, status = TransactionStatus.NEEDS_REVIEW,
                category = "Other", occurredAt = at, sourceApp = null, captureId = null, accountId = 0,
                identifiers = ref?.let { listOf(NotificationIdentifier(IdentifierType.REFERENCE, it)) }), accountName = null), null)
        }
    }

    private val amountPattern = Regex("""(\(|-)?[\s]*(?:PHP|₱)?[\s]*(\d{1,3}(?:,\d{3})+|\d{1,15})(?:\.(\d{1,2}))?\)?""", RegexOption.IGNORE_CASE)

    /** Exact decimal parsing in minor units; thousands commas allowed, `(12.00)` and `-12.00` are negative. No floating point. */
    internal fun parseMinor(text: String): Long? {
        val m = amountPattern.matchEntire(text.trim()) ?: return null
        val whole = m.groupValues[2].replace(",", "").toLongOrNull() ?: return null
        val cents = m.groupValues[3].padEnd(2, '0').toLongOrNull() ?: 0L
        if (whole > (Long.MAX_VALUE - 99) / 100) return null
        val minor = whole * 100 + cents
        return if (m.groupValues[1].isNotEmpty()) -minor else minor
    }

    private fun parseDate(text: String, format: MappedDateFormat): LocalDate? = try {
        val p = text.split('-', '/').map { it.trim().toInt() }
        require(p.size == 3)
        when (format) {
            MappedDateFormat.ISO -> LocalDate(p[0], p[1], p[2])
            MappedDateFormat.DAY_FIRST -> LocalDate(p[2], p[1], p[0])
            MappedDateFormat.MONTH_FIRST -> LocalDate(p[2], p[0], p[1])
        }
    } catch (_: IllegalArgumentException) { null }
}
