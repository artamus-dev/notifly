package ph.notifly.ui

import kotlinx.coroutines.test.runTest
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*
import kotlin.test.*

class ImportCurrencyTest {
    private val usd = 5L

    private fun model(vararg accounts: Account): TransactionImportModel {
        val transactions = DemoTransactions(emptyList())
        return TransactionImportModel(transactions, object : ph.notifly.domain.repository.LedgerRepository by DemoLedger(transactions) {
            override fun observeAccounts() = kotlinx.coroutines.flow.flowOf(accounts.toList())
        })
    }

    private val accounts = arrayOf(Account(1, "Wallet", AccountType.WALLET), Account(usd, "Dollar savings", AccountType.BANK, currency = "USD"),
        Account(6, "Yen", AccountType.BANK, currency = "JPY"))

    private suspend fun TransactionImportModel.mapped(csv: String) {
        readCsv(csv); applyMapping()
    }

    private fun TransactionImportModel.key() = importAccountKey(entries.first(), false)

    @Test fun mappedBankCsvIsReadAtTheTargetAccountsScale() = runTest {
        val m = model(*accounts)
        m.mapped("Date,Description,Amount\n2026-12-01,Coffee,-12.50\n2026-12-02,Pay,1200\n")
        assertEquals("PHP", m.entries.first().transaction.currency)
        m.buildPreview(mapOf(m.key() to usd))
        assertEquals(listOf(1250L, 120_000L), m.entries.map { it.transaction.amountMinor })
        assertTrue(m.entries.all { it.transaction.currency == "USD" })
        assertEquals(2, m.preview!!.size)
        assertTrue(m.preview!!.all { it.transaction.accountId == usd })
        assertTrue(m.currencyRejected.isEmpty())
    }

    @Test fun mappedYenAccountRejectsFractionalRowsInsteadOfRounding() = runTest {
        val m = model(*accounts)
        m.mapped("Date,Description,Amount\n2026-12-01,Ramen,-1200\n2026-12-02,Bad,-12.50\n")
        m.buildPreview(mapOf(m.key() to 6L))
        assertEquals(listOf(1200L), m.entries.map { it.transaction.amountMinor })
        assertEquals(1, m.invalidRows.size)
    }

    @Test fun mappedYenOnlyFileStillReachesTheAccountStep() = runTest {
        val m = model(*accounts)
        m.mapped("Date,Description,Amount\n2026-12-01,Ramen,-1200\n")
        assertEquals(1, m.entries.size)
    }

    @Test fun notiflyRowsInAnotherCurrencyThanTheirAccountAreRejectedPerRow() = runTest {
        val m = model(*accounts)
        val base = Transaction(title = "[TEST] Lunch", amountMinor = 1_000, type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED,
            category = "Food", occurredAt = kotlin.time.Instant.fromEpochMilliseconds(1_700_000_000_000), sourceApp = null, captureId = null, accountId = 1)
        m.readCsv(TransactionCsv.encode(listOf(base.copy(id = 1), base.copy(id = 2, title = "[TEST] Dollars", currency = "USD", amountMinor = 2_000)),
            accounts = listOf(accounts[0])))
        assertEquals(2, m.entries.size)
        m.buildPreview(m.entries.associate { importAccountKey(it, false) to 1L })
        assertEquals(listOf("[TEST] Lunch"), m.preview!!.map { it.transaction.title })
        assertEquals(1, m.currencyRejected.size)
        assertTrue("USD" in m.currencyRejected.single() && "PHP" in m.currencyRejected.single())
    }

    @Test fun everyRowRejectedLeavesNoPreview() = runTest {
        val m = model(*accounts)
        val usdRow = Transaction(title = "[TEST] Dollars", amountMinor = 2_000, currency = "USD", type = TransactionType.EXPENSE,
            status = TransactionStatus.CONFIRMED, category = "Food", occurredAt = kotlin.time.Instant.fromEpochMilliseconds(1_700_000_000_000),
            sourceApp = null, captureId = null, accountId = 1)
        m.readCsv(TransactionCsv.encode(listOf(usdRow.copy(id = 1))))
        m.buildPreview(m.entries.associate { importAccountKey(it, false) to 1L })
        assertNull(m.preview)
        assertNotNull(m.error)
    }
}
