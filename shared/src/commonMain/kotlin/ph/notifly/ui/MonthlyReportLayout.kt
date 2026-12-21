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
             maxWidth: Float? = null, muted: Boolean = false) { ops += ReportOp.Text(x, y, text, size, bold, align, maxWidth, muted) }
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

private fun typeLabel(type: AccountType) = when (type) { AccountType.BANK -> "Bank"; AccountType.CARD -> "Card"; AccountType.WALLET -> "Wallet" }

/** Lays [report] out on A4 pages. Every figure comes from [report]; this adds no totals of its own. */
internal fun layoutReport(report: MonthlyReport, sections: ReportSections, created: LocalDate): List<ReportPage> {
    val p = Pages()
    p.text(MARGIN, "Monthly report", 20f, bold = true); p.y += 24f
    p.text(MARGIN, reportPeriodLabel(report), 13f); p.y += LINE + 2f
    p.text(MARGIN, "Accounts: ${reportAccountsLabel(report)}", 10f, muted = true, maxWidth = RIGHT - MARGIN); p.y += LINE
    p.text(MARGIN, "Created ${dateWithYear(created)}. Confirmed transactions only.", 10f, muted = true); p.y += LINE

    p.heading("Summary")
    p.pair("Income", money(report.income))
    p.pair(if (report.transferFees > 0) "Spent, including ${money(report.transferFees)} transfer fees" else "Spent", money(report.spent))
    p.rule(); p.y += 4f
    p.pair("Net", money(report.net), bold = true)
    if (report.adjustments != 0L) p.note("Spent counts your share, after ${money(report.adjustments)} of refunds, shared costs and repayments.")

    p.heading("Transfers")
    p.note("Moves between accounts are not income or spending. Their fees count as spending.")
    p.pair(if (report.allAccounts) "Moved between your accounts" else "Moved between selected accounts", money(report.transfersWithin))
    if (!report.allAccounts) {
        p.pair("Transferred out of the selection", money(report.transfersOut))
        p.pair("Transferred into the selection", money(report.transfersIn))
    }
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
