package ph.notifly.ui

import kotlinx.coroutines.test.runTest
import ph.notifly.data.transfer.ReportPdfRows
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

class ReportImportModelTest {
    private val wallet = Account(1, "Wallet", AccountType.WALLET)

    private fun draft(title: String, minor: Long, day: String = "2026-12-06") = TransactionCsv.Entry(Transaction(title = title, amountMinor = minor,
        type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW, category = "Food", currency = "PHP",
        occurredAt = Instant.parse("${day}T00:00:00Z"), sourceApp = null, captureId = null, accountId = 0), accountName = "Wallet")

    private fun model(existing: List<Transaction>): TransactionImportModel {
        val transactions = DemoTransactions(existing)
        return TransactionImportModel(transactions, object : ph.notifly.domain.repository.LedgerRepository by DemoLedger(transactions) {
            override fun observeAccounts() = kotlinx.coroutines.flow.flowOf(listOf(wallet))
        })
    }

    @Test fun reimportingAReportMatchesOnMerchantAndAmountNotAmountAlone() = runTest {
        val lunch = Transaction(1, "Lunch", 25_000, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED, category = "Food",
            occurredAt = Instant.parse("2026-12-06T12:00:00Z"), sourceApp = null, captureId = null, accountId = 1)
        val m = model(listOf(lunch))
        m.readReport(ReportPdfRows(listOf(draft("Lunch", 25_000), draft("Dinner", 25_000), draft("Lunch", 25_100)), listOf("Row 4: transfers can't be imported.")))
        assertEquals(3, m.entries.size)
        assertEquals(1, m.invalidRows.size)
        m.buildPreview(mapOf(importAccountKey(m.entries.first(), false) to 1L))
        assertEquals(listOf(ImportMatchKind.MATCHED, ImportMatchKind.POSSIBLE_DUPLICATE, ImportMatchKind.NEW), m.preview!!.map { it.match.kind })
        // A different merchant with the same amount is only a possible duplicate: held back until the person chooses.
        assertEquals(setOf(1), m.excluded)
        assertTrue(m.preview!!.all { it.transaction.status == TransactionStatus.NEEDS_REVIEW })
    }

    @Test fun anEmptyReportShowsAMessageAndKeepsItsProblems() = runTest {
        val m = model(emptyList())
        m.readReport(ReportPdfRows(emptyList(), listOf("Row 1: no readable amount.")))
        assertTrue(m.entries.isEmpty())
        assertTrue(m.error!!.contains("Row 1: no readable amount."), "the reason is part of the message: ${m.error}")
    }
}
