package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType

class MonthlyReportTest {
    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 12, 21)
    private val november = LocalDate(2026, 11, 1)
    private val accounts = listOf(
        Account(id = 1, name = "[TEST] Wallet", type = AccountType.WALLET),
        Account(id = 2, name = "[TEST] Bank", type = AccountType.BANK),
        Account(id = 3, name = "[TEST] Card", type = AccountType.CARD),
    )

    private fun tx(id: Long, day: String, amount: Long, type: TransactionType = TransactionType.EXPENSE, account: Long = 1, to: Long? = null,
               fee: Long = 0, status: TransactionStatus = TransactionStatus.CONFIRMED, category: String = "Food", title: String = "[TEST] $category") =
        Transaction(id = id, title = title, amountMinor = amount, type = type, status = status, category = category,
            occurredAt = LocalDate.parse(day).atTime(LocalTime(12, 0)).toInstant(zone), sourceApp = null, captureId = null,
            accountId = account, toAccountId = to, feeMinor = fee, note = "secret note")

    /** The refunded purchase (id 4) is stored at 40,000 and counts 25,000 after a 15,000 refund. */
    private val gross = listOf(
        tx(1, "2026-11-03", 100_000, TransactionType.INCOME, category = "Salary"),
        tx(2, "2026-11-05", 30_000),
        tx(3, "2026-11-06", 20_000, account = 2),
        tx(4, "2026-11-12", 40_000, category = "Shopping"),
        tx(5, "2026-11-07", 50_000, TransactionType.TRANSFER, account = 1, to = 2, fee = 1_500, category = "Transfer"),
        tx(6, "2026-11-08", 10_000, TransactionType.TRANSFER, account = 2, to = 3, category = "Transfer"),
        tx(7, "2026-11-09", 7_000, status = TransactionStatus.NEEDS_REVIEW),
        tx(8, "2026-10-31", 9_999),
        tx(9, "2026-12-01", 8_888),
    )
    private val net = gross.map { if (it.id == 4L) it.copy(amountMinor = 25_000) else it }

    private fun report(selected: Set<Long> = emptySet(), month: LocalDate = november, now: LocalDate = today, excluded: Set<Long> = emptySet(),
                       rows: List<Transaction> = net, stored: List<Transaction> = gross) =
        monthlyReport(rows, stored, accounts, excluded, month, now, zone, selected)

    @Test fun allAccountsFollowStatsSemantics() {
        val r = report()
        assertEquals(100_000, r.income)
        assertEquals(30_000 + 20_000 + 25_000 + 1_500L, r.spent)
        assertEquals(r.income - r.spent, r.net)
        assertEquals(15_000, r.adjustments)
        assertEquals(1_500, r.transferFees)
        assertEquals(60_000, r.transfersWithin)
        assertEquals(0, r.transfersOut + r.transfersIn)
        assertEquals(1, r.unconfirmed)
        val stats = rangeInsights(net, LocalDate(2026, 11, 1), LocalDate(2026, 11, 30), zone)
        assertEquals(stats.current.income, r.income)
        assertEquals(stats.current.spent, r.spent)
        assertEquals(stats.categories, r.expenseCategories)
        assertEquals(stats.incomeCategories, r.incomeCategories)
    }

    @Test fun transactionTableReconcilesWithTotals() {
        val r = report()
        assertEquals(r.income, r.rows.filter { it.kind == ReportRowKind.INCOME }.sumOf { it.amountMinor })
        assertEquals(r.spent, r.rows.filter { it.kind == ReportRowKind.EXPENSE }.sumOf { it.amountMinor })
        assertEquals(60_000, r.rows.filter { it.kind == ReportRowKind.TRANSFER }.sumOf { it.amountMinor })
        assertEquals(r.rows.sortedBy { it.date }, r.rows)
        assertTrue(r.rows.none { it.amountMinor <= 0 })
        assertTrue(r.rows.single { it.title.startsWith("Transfer fee") }.category == TRANSFER_FEES)
    }

    @Test fun walletOnlyShowsTransferOutOfTheSelection() {
        val r = report(setOf(1))
        assertEquals(100_000, r.income)
        assertEquals(30_000 + 25_000 + 1_500L, r.spent)
        assertEquals(50_000, r.transfersOut)
        assertEquals(0, r.transfersIn + r.transfersWithin)
        assertEquals(1, r.unconfirmed)
        assertEquals(listOf("[TEST] Wallet"), r.accountNames)
    }

    @Test fun bankOnlyShowsTransfersInAndOutWithNoFeeOfItsOwn() {
        val r = report(setOf(2))
        assertEquals(0, r.income)
        assertEquals(20_000, r.spent)
        assertEquals(50_000, r.transfersIn)
        assertEquals(10_000, r.transfersOut)
        assertEquals(0, r.transfersWithin)
        assertEquals(0, r.transferFees)
        assertEquals(0, r.unconfirmed)
    }

    @Test fun twoAccountsSplitTransfersByWhereTheirEndsSit() {
        val r = report(setOf(1, 2))
        assertEquals(50_000, r.transfersWithin)
        assertEquals(10_000, r.transfersOut)
        assertEquals(0, r.transfersIn)
        val wallet = r.accountLines.single { it.name == "[TEST] Wallet" }
        assertEquals(100_000, wallet.income)
        assertEquals(30_000 + 25_000 + 1_500L, wallet.spent)
        assertEquals(50_000, wallet.transfersOut)
    }

    @Test fun pendingAndDuplicateRowsNeverCount() {
        val duplicate = tx(10, "2026-11-10", 5_000, status = TransactionStatus.DUPLICATE)
        val r = report(rows = net + duplicate, stored = gross + duplicate)
        assertEquals(76_500, r.spent)
        assertEquals(2, r.unconfirmed)
    }

    @Test fun disbursementsAreLeftOutLikeStats() {
        val r = report(excluded = setOf(2, 1))
        assertEquals(0, r.income)
        assertEquals(20_000 + 25_000 + 1_500L, r.spent)
    }

    @Test fun currentMonthStopsToday() {
        val r = report(month = LocalDate(2026, 12, 1), rows = net + tx(11, "2026-12-22", 1_234), stored = gross + tx(11, "2026-12-22", 1_234))
        assertTrue(r.inProgress)
        assertEquals(today, r.end)
        assertEquals(8_888, r.spent)
        assertFalse(report().inProgress)
        assertEquals(LocalDate(2026, 11, 30), report().end)
    }

    @Test fun emptyMonthHasZeroTotalsAndNoRows() {
        val r = report(month = LocalDate(2026, 3, 1))
        assertEquals(0, r.income + r.spent + r.transfersWithin + r.adjustments)
        assertTrue(r.rows.isEmpty() && r.accountLines.isEmpty() && r.expenseCategories.isEmpty())
    }

    @Test fun amountsPastDoublePrecisionStayExact() {
        val big = 9_007_199_254_740_993L
        val r = report(rows = listOf(tx(1, "2026-11-02", big)), stored = listOf(tx(1, "2026-11-02", big)))
        assertEquals(big, r.spent)
        val texts = layoutReport(r, ReportSections(), today).flatMap { it.ops }.filterIsInstance<ReportOp.Text>().map { it.text }
        assertTrue(money(big) in texts)
    }

    @Test fun lastCompletedMonthCrossesTheYear() {
        assertEquals(LocalDate(2025, 12, 1), lastCompletedMonth(LocalDate(2026, 1, 5)))
        assertEquals(LocalDate(2026, 11, 1), lastCompletedMonth(today))
    }

    @Test fun tableStopsAtTheCapButTotalsCountEveryRow() {
        val many = (1..MAX_REPORT_ROWS + 1).map { tx(it.toLong() + 100, "2026-11-02", 1) }
        val r = report(rows = many, stored = many)
        assertEquals(MAX_REPORT_ROWS + 1L, r.spent)
        assertEquals(MAX_REPORT_ROWS, r.rows.size)
        assertEquals(MAX_REPORT_ROWS + 1, r.rowCount)
        assertTrue(r.rowsTruncated)
    }

    private fun texts(r: MonthlyReport, sections: ReportSections = ReportSections()) =
        layoutReport(r, sections, today).flatMap { it.ops }.filterIsInstance<ReportOp.Text>().map { it.text }

    @Test fun layoutPrintsTheModelsFiguresAndNeverNotes() {
        val r = report()
        val printed = texts(r)
        listOf(r.income, r.spent, r.net, r.transfersWithin).forEach { assertTrue(money(it) in printed, "missing ${money(it)}") }
        assertTrue(printed.none { "secret" in it })
        assertTrue("Notifly monthly report · November 2026" in printed.first { it.startsWith("Notifly") })
    }

    @Test fun sectionsCanBeLeftOut() {
        val r = report()
        assertTrue("Transactions" in texts(r))
        val summaryOnly = texts(r, ReportSections(categories = false, accounts = false, transactions = false))
        assertTrue(listOf("Transactions", "Accounts", "Spending by category").none { it in summaryOnly })
        assertTrue("Summary" in summaryOnly && "Transfers" in summaryOnly)
    }

    @Test fun longTablesPaginateInsideTheMarginsWithPageNumbers() {
        val many = (1..400).map { tx(it.toLong() + 100, "2026-11-${(it % 28 + 1).toString().padStart(2, '0')}", it.toLong()) }
        val r = report(rows = many, stored = many)
        val pages = layoutReport(r, ReportSections(), today)
        assertTrue(pages.size > 5)
        pages.forEachIndexed { i, page ->
            assertTrue(page.ops.filterIsInstance<ReportOp.Text>().any { it.text == "Page ${i + 1} of ${pages.size}" })
            assertTrue(page.ops.filterIsInstance<ReportOp.Text>().all { it.y in 0f..REPORT_PAGE_HEIGHT.toFloat() })
        }
        pages.drop(1).forEach { assertTrue(it.ops.filterIsInstance<ReportOp.Text>().any { t -> t.text == "Amount" }, "table header repeats") }
    }

    @Test fun aTransferWithNoDestinationStaysVisibleWhenEveryAccountIsChosen() {
        val orphan = tx(12, "2026-11-10", 3_000, TransactionType.TRANSFER, account = 1, to = null, category = "Transfer")
        val r = report(rows = net + orphan, stored = gross + orphan)
        assertEquals(3_000, r.transfersOut)
        assertTrue("Transferred with no destination account" in texts(r))
        assertFalse("Transferred with no destination account" in texts(report()))
    }

    @Test fun lineBreaksInTitlesNeverReachTheDocument() {
        val multi = tx(13, "2026-11-11", 500, title = "[TEST] first\nsecond\r\nthird")
        val printed = texts(report(rows = net + multi, stored = gross + multi))
        assertTrue("[TEST] first second third" in printed)
        assertTrue(printed.none { '\n' in it || '\r' in it })
    }

    @Test fun manyAccountNamesWrapOntoSeveralLines() {
        val names = (1..12).map { "[TEST] Account number $it" }
        val lines = wrapAccountNames(names)
        assertTrue(lines.size > 1 && lines.all { it.length <= 90 })
        assertEquals(names, lines.flatMap { it.split(", ") })
    }

    @Test fun subsetReportNamesTheSelectionAndAllAccountsSaysSo() {
        assertTrue("Accounts: All accounts" in texts(report()))
        assertTrue("Accounts: [TEST] Wallet" in texts(report(setOf(1))))
        assertTrue("Transferred out of the selection" in texts(report(setOf(1))))
        assertFalse("Transferred out of the selection" in texts(report()))
    }
}
