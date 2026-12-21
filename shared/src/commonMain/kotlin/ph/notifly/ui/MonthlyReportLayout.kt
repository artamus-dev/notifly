package ph.notifly.ui

import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.AccountType

/** A4 in PDF points. */
internal const val REPORT_PAGE_WIDTH = 595
internal const val REPORT_PAGE_HEIGHT = 842

internal enum class ReportAlign { LEFT, RIGHT }

/** Drawing instructions in page points; the platform renderer only paints them. */
internal sealed interface ReportOp {
    /** [maxWidth] makes the renderer cut the text with an ellipsis; [muted] is secondary text. */
    data class Text(val x: Float, val y: Float, val text: String, val size: Float, val bold: Boolean = false,
                    val align: ReportAlign = ReportAlign.LEFT, val maxWidth: Float? = null, val muted: Boolean = false) : ReportOp
    data class Rule(val x1: Float, val x2: Float, val y: Float) : ReportOp
}

internal data class ReportPage(val ops: List<ReportOp>)

private const val MARGIN = 40f
private const val RIGHT = REPORT_PAGE_WIDTH - MARGIN
private const val TOP = 56f
private const val BOTTOM = REPORT_PAGE_HEIGHT - 52f
private const val LINE = 15f

private val WHITESPACE = Regex("\\s+")

private class Pages {
    val done = mutableListOf<MutableList<ReportOp>>()
    var ops = mutableListOf<ReportOp>().also { done += it }
    var y = TOP

    /** Starts a new page when [height] more points would pass the bottom margin; returns whether it did. */
    fun need(height: Float): Boolean {
        if (y + height <= BOTTOM) return false
        ops = mutableListOf<ReportOp>().also { done += it }
        y = TOP
        return true
    }
    fun text(x: Float, text: String, size: Float = 10f, bold: Boolean = false, align: ReportAlign = ReportAlign.LEFT,
             maxWidth: Float? = null, muted: Boolean = false) {
        // Titles can hold line breaks; a PDF text run is one line.
        ops += ReportOp.Text(x, y, text.replace(WHITESPACE, " "), size, bold, align, maxWidth, muted)
    }
    fun rule() { ops += ReportOp.Rule(MARGIN, RIGHT, y - 11f) }
    fun heading(title: String) {
        need(LINE * 3)
        y += 10f
        text(MARGIN, title, 13f, bold = true)
        y += LINE + 2f
    }
    fun pair(label: String, value: String, bold: Boolean = false, muted: Boolean = false) {
        need(LINE)
        text(MARGIN, label, bold = bold, muted = muted, maxWidth = 360f)
        text(RIGHT, value, bold = bold, align = ReportAlign.RIGHT, muted = muted)
        y += LINE
    }
    fun note(text: String) {
        // Notes are one line each; the builder keeps them short.
        need(LINE)
        text(MARGIN, text, 9f, muted = true, maxWidth = RIGHT - MARGIN)
        y += LINE
    }
}

internal fun reportPeriodLabel(report: MonthlyReport) =
    if (report.inProgress) "${shortDate(report.start)} – ${shortDate(report.end)}, ${report.end.year} (in progress)" else reportMonthLabel(report.start)

internal fun reportAccountsLabel(report: MonthlyReport) = if (report.allAccounts) "All accounts" else report.accountNames.joinToString(", ")

/** Transfer figures as labelled lines: the same ones the preview and the PDF show. */
internal fun reportTransferLines(report: MonthlyReport): List<Pair<String, Long>> = buildList {
    add((if (report.allAccounts) "Moved between your accounts" else "Moved between selected accounts") to report.transfersWithin)
    if (!report.allAccounts) {
        add("Transferred out of the selection" to report.transfersOut)
        add("Transferred into the selection" to report.transfersIn)
    // Only a transfer with no destination account lands here when every account is chosen.
    } else if (report.transfersOut != 0L) add("Transferred with no destination account" to report.transfersOut)
}

/** Packs account names into lines of at most [limit] characters so a long selection is never cut off. */
internal fun wrapAccountNames(names: List<String>, limit: Int = 90): List<String> {
    val lines = mutableListOf<String>()
    names.forEach { name ->
        val last = lines.lastOrNull()
        if (last != null && last.length + 2 + name.length <= limit) lines[lines.lastIndex] = "$last, $name" else lines += name
    }
    return lines
}

private fun typeLabel(type: AccountType) = when (type) { AccountType.BANK -> "Bank"; AccountType.CARD -> "Card"; AccountType.WALLET -> "Wallet" }

/** Lays [report] out on A4 pages. Every figure comes from [report]; this adds no totals of its own. */
internal fun layoutReport(report: MonthlyReport, sections: ReportSections, created: LocalDate): List<ReportPage> {
    val p = Pages()
    p.text(MARGIN, "Monthly report", 20f, bold = true); p.y += 24f
    p.text(MARGIN, reportPeriodLabel(report), 13f); p.y += LINE + 2f
    val accountLines = if (report.allAccounts) listOf("All accounts") else wrapAccountNames(report.accountNames)
    accountLines.forEachIndexed { i, line ->
        p.need(LINE)
        p.text(MARGIN, if (i == 0) "Accounts: $line" else line, 10f, muted = true, maxWidth = RIGHT - MARGIN); p.y += LINE
    }
    p.text(MARGIN, "Created ${dateWithYear(created)}. Confirmed transactions only.", 10f, muted = true); p.y += LINE

    p.heading("Summary")
    p.pair("Income", money(report.income))
    p.pair(if (report.transferFees > 0) "Spent, including ${money(report.transferFees)} transfer fees" else "Spent", money(report.spent))
    p.rule(); p.y += 4f
    p.pair("Net", money(report.net), bold = true)
    if (report.adjustments != 0L) p.note("Spent counts your share, after ${money(report.adjustments)} of refunds, shared costs and repayments.")

    p.heading("Transfers")
    p.note("Moves between accounts are not income or spending. Their fees count as spending.")
    reportTransferLines(report).forEach { (label, amount) -> p.pair(label, money(amount)) }
    if (report.unconfirmed > 0) p.note("${report.unconfirmed} ${if (report.unconfirmed == 1) "row" else "rows"} waiting for review are not included.")

    if (sections.categories) {
        if (report.expenseCategories.isNotEmpty()) { p.heading("Spending by category"); report.expenseCategories.forEach { p.pair(it.category, money(it.spent)) } }
        if (report.incomeCategories.isNotEmpty()) { p.heading("Income by category"); report.incomeCategories.forEach { p.pair(it.category, money(it.spent)) } }
    }

    if (sections.accounts && report.accountLines.isNotEmpty()) {
        p.heading("Accounts")
        val columns = listOf(280f to "Income", 365f to "Spent", 460f to "Transfers in", RIGHT to "Transfers out")
        fun header() {
            p.need(LINE * 2)
            columns.forEach { (x, label) -> p.text(x, label, 9f, bold = true, align = ReportAlign.RIGHT) }
            p.text(MARGIN, "Account", 9f, bold = true); p.y += LINE
        }
        header()
        report.accountLines.forEach { line ->
            if (p.need(LINE)) header()
            p.text(MARGIN, "${line.name} · ${typeLabel(line.type)}", maxWidth = 150f)
            listOf(line.income, line.spent, line.transfersIn, line.transfersOut).forEachIndexed { i, value ->
                p.text(columns[i].first, money(value), 9f, align = ReportAlign.RIGHT)
            }
            p.y += LINE
        }
    }

    if (sections.transactions && report.rows.isNotEmpty()) {
        p.heading("Transactions")
        fun header() {
            p.need(LINE * 2)
            p.text(MARGIN, "Date", 9f, bold = true); p.text(92f, "Title", 9f, bold = true); p.text(262f, "Category", 9f, bold = true)
            p.text(372f, "Account", 9f, bold = true); p.text(RIGHT, "Amount", 9f, bold = true, align = ReportAlign.RIGHT); p.y += LINE
        }
        header()
        report.rows.forEach { row ->
            if (p.need(LINE)) header()
            p.text(MARGIN, shortDate(row.date), 9f)
            p.text(92f, row.title, 9f, maxWidth = 164f)
            p.text(262f, row.category, 9f, maxWidth = 104f)
            p.text(372f, row.account, 9f, maxWidth = 104f)
            p.text(RIGHT, when (row.kind) {
                ReportRowKind.INCOME -> money(row.amountMinor)
                ReportRowKind.EXPENSE -> money(-row.amountMinor)
                ReportRowKind.TRANSFER -> money(row.amountMinor)
            }, 9f, align = ReportAlign.RIGHT, muted = row.kind == ReportRowKind.TRANSFER)
            p.y += LINE
        }
        if (report.rowsTruncated) p.note("Showing the first ${report.rows.size} of ${report.rowCount} rows. Totals above include every row.")
    }

    val total = p.done.size
    return p.done.mapIndexed { index, ops ->
        ReportPage(ops + ReportOp.Text(MARGIN, REPORT_PAGE_HEIGHT - 30f, "Notifly monthly report · ${reportPeriodLabel(report)}", 8f, muted = true) +
            ReportOp.Text(RIGHT, REPORT_PAGE_HEIGHT - 30f, "Page ${index + 1} of $total", 8f, align = ReportAlign.RIGHT, muted = true))
    }
}
