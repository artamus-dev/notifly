package ph.notifly.data.transfer

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.math.roundToInt
import ph.notifly.domain.model.*

/** What a Notifly monthly report PDF yields: draft rows, one line per row that could not be read, and [notes] about the report as a whole. */
data class ReportPdfRows(val entries: List<TransactionCsv.Entry>, val problems: List<String>, val notes: List<String> = emptyList())

/**
 * Reads the transaction table of Notifly's own monthly report, the only PDF layout supported. The layout is
 * recognized by its title, its footer on every page and its table header at fixed columns; anything else is
 * rejected with [PdfUnsupported]. Rows come back as `NEEDS_REVIEW` drafts with the account's name and no reference.
 */
object ReportPdfImport {
    private const val FOOTER = "Notifly monthly report · "
    private val PAGE = Regex("Page (\\d+) of (\\d+)")
    private val DATE = Regex("([A-Z][a-z]{2}) (\\d{1,2})")
    private const val TRUNCATED = "Showing the first "
    private val TRUNCATION = Regex("Showing the first (\\d+) of (\\d+) rows")
    private const val FEE_PREFIX = "Transfer fee · "
    private const val NOT_A_REPORT = "This PDF isn't a Notifly monthly report. Only reports saved from Notifly can be imported."
    private const val COLUMN_TOLERANCE = 0.75f
    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

    fun read(pages: List<List<PdfRun>>, zone: TimeZone = TimeZone.currentSystemDefault()): ReportPdfRows {
        if (pages.isEmpty() || pages.first().none { it.text == "Monthly report" }) throw PdfUnsupported(NOT_A_REPORT)
        val footers = pages.map { page -> page.singleOrNull { it.text.startsWith(FOOTER) }?.text ?: throw PdfUnsupported(NOT_A_REPORT) }
        if (footers.distinct().size != 1) throw PdfUnsupported(NOT_A_REPORT)
        pages.forEachIndexed { i, page ->
            val marker = page.singleOrNull { PAGE.matches(it.text) }?.text?.let { PAGE.matchEntire(it)!!.groupValues } ?: throw PdfUnsupported(NOT_A_REPORT)
            if (marker[1].toInt() != i + 1 || marker[2].toInt() != pages.size) throw PdfUnsupported(NOT_A_REPORT)
        }
        val year = Regex("(\\d{4})").findAll(footers.first().removePrefix(FOOTER)).lastOrNull()?.value?.toInt() ?: throw PdfUnsupported(NOT_A_REPORT)

        val entries = mutableListOf<TransactionCsv.Entry>()
        val problems = mutableListOf<String>()
        val notes = mutableListOf<String>()
        var tables = 0
        var rowNumber = 0
        for (page in pages) {
            val header = headerY(page) ?: continue
            tables++
            page.filter { it.y > header + 1f && !it.text.startsWith(FOOTER) && !PAGE.matches(it.text) }
                .groupBy { (it.y * 2f).roundToInt() }.toSortedMap().values.forEach { row ->
                    if (row.size == 1 && row[0].text.startsWith(TRUNCATED)) {
                        // The report stops its table at a row limit while its totals count every row.
                        val counts = TRUNCATION.find(row[0].text)?.destructured
                        notes += if (counts != null) "The report lists only its first ${counts.component1()} of ${counts.component2()} rows. The rest can't be imported."
                            else "The report lists only part of its rows. The rest can't be imported."
                        return@forEach
                    }
                    if (++rowNumber > TransactionCsv.MAX_ROWS) throw PdfUnsupported("Import up to 10,000 transactions at a time.")
                    when (val parsed = parse(row, year, zone)) {
                        is Parsed.Draft -> entries += parsed.entry
                        is Parsed.Bad -> problems += "Row $rowNumber: ${parsed.why}"
                    }
                }
        }
        if (tables == 0) throw PdfUnsupported("This report has no transaction table. Export it again with transactions included.")
        return ReportPdfRows(entries, problems, notes.distinct())
    }

    private fun headerY(page: List<PdfRun>): Float? = page.filter { it.text == "Date" && near(it.x, DATE_X) }.map { it.y }.firstOrNull { y ->
        listOf("Title" to TITLE_X, "Category" to CATEGORY_X, "Account" to ACCOUNT_X).all { (label, x) -> page.any { near(it.y, y) && it.text == label && near(it.x, x) } } &&
            page.any { near(it.y, y) && it.text == "Amount" }
    }

    private fun near(a: Float, b: Float) = kotlin.math.abs(a - b) <= COLUMN_TOLERANCE

    private sealed interface Parsed {
        class Draft(val entry: TransactionCsv.Entry) : Parsed
        class Bad(val why: String) : Parsed
    }

    private fun parse(row: List<PdfRun>, year: Int, zone: TimeZone): Parsed {
        fun at(x: Float) = row.filter { near(it.x, x) }
        val date = at(DATE_X).singleOrNull() ?: return Parsed.Bad("unreadable date.")
        val title = at(TITLE_X).singleOrNull()?.text?.trim().orEmpty()
        val category = at(CATEGORY_X).singleOrNull()?.text?.trim().orEmpty()
        val account = at(ACCOUNT_X).singleOrNull()?.text?.trim().orEmpty()
        val amounts = row.filter { r -> listOf(DATE_X, TITLE_X, CATEGORY_X, ACCOUNT_X).none { near(r.x, it) } }
        if (category == "Transfer" && account.contains(" → ") || title.startsWith(FEE_PREFIX)) return Parsed.Bad("transfers and their fees can't be imported from a report. Add them in Notifly.")
        val amount = amounts.singleOrNull() ?: return Parsed.Bad("no readable amount.")
        val match = DATE.matchEntire(date.text) ?: return Parsed.Bad("unreadable date.")
        val month = MONTHS.indexOf(match.groupValues[1]) + 1
        val day = try { LocalDate(year, month.takeIf { it > 0 } ?: return Parsed.Bad("unreadable date."), match.groupValues[2].toInt()) }
            catch (_: IllegalArgumentException) { return Parsed.Bad("unreadable date.") }
        if (title.isEmpty()) return Parsed.Bad("missing description.")
        if (account.isEmpty()) return Parsed.Bad("missing account.")
        // The report cuts long text with an ellipsis; a cut name can't stand for the account or merchant it came from.
        if (listOf(title, category, account).any { it.endsWith("…") }) return Parsed.Bad("text was cut off in the PDF.")
        val text = amount.text.trim().replace('−', '-')
        val currency = currencyOf(text) ?: return Parsed.Bad("no readable amount.")
        val signed = MappedCsv.parseMinor(text, currency)?.takeIf { it != 0L } ?: return Parsed.Bad("no readable amount.")
        return Parsed.Draft(TransactionCsv.Entry(Transaction(title = title, amountMinor = kotlin.math.abs(signed),
            type = if (signed < 0) TransactionType.EXPENSE else TransactionType.INCOME, status = TransactionStatus.NEEDS_REVIEW,
            category = category.ifEmpty { "Other" }, currency = currency, occurredAt = day.atStartOfDayIn(zone), sourceApp = null, captureId = null,
            accountId = 0, identifiers = null), accountName = account))
    }

    /** `₱` means pesos; any other currency is written as its code. Anything else has no known scale. */
    private fun currencyOf(amount: String): String? {
        val body = amount.removePrefix("-")
        if (body.startsWith("₱")) return "PHP"
        val code = Regex("([A-Z]{3}) ").find(body)?.takeIf { it.range.first == 0 }?.groupValues?.get(1)
        return code?.takeIf(Currencies::isSupported)
    }

    private const val DATE_X = 40f
    private const val TITLE_X = 92f
    private const val CATEGORY_X = 262f
    private const val ACCOUNT_X = 372f
}
