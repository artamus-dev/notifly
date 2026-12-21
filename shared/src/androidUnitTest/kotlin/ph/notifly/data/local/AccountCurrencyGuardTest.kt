package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.*
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class AccountCurrencyGuardTest {
    @Test fun currencyCannotChangeWhileABillOrDraftReferencesTheAccount() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            val ledger = db.ledgerDao()
            val free = ledger.saveAccount(Account(name = "[TEST] Free", type = AccountType.BANK, currency = "USD"))
            val billed = ledger.saveAccount(Account(name = "[TEST] Billed", type = AccountType.BANK, currency = "USD"))
            db.billDao().save(Bill(name = "[TEST] Bill", amountMinor = 1_000, accountId = billed,
                startsOn = LocalDate(2026, 1, 1), repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, createdAt = Instant.parse("2026-01-01T00:00:00Z")).toEntity())
            val message = "Currency can't change once the account has transactions or is used by bills, goals or plans."
            assertEquals(message, assertFailsWith<IllegalArgumentException> {
                ledger.saveAccount(ledger.accounts().first { it.id == billed }.toDomain(emptyList()).copy(currency = "EUR"))
            }.message)
            ledger.saveAccount(ledger.accounts().first { it.id == free }.toDomain(emptyList()).copy(currency = "EUR"))
            assertEquals("EUR", ledger.accounts().first { it.id == free }.currency)
        } finally { db.close() }
    }

    @Test fun nonPesoPurchasesCannotBeSharedOrRefunded() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            val usd = db.ledgerDao().saveAccount(Account(name = "[TEST] Dollars", type = AccountType.BANK, currency = "USD"))
            val repo = TransactionRepositoryImpl(db.transactionDao(), bills = db.billDao(), database = db)
            val at = Instant.parse("2026-01-10T12:00:00Z")
            fun row(type: TransactionType, minor: Long) = Transaction(title = "[TEST] row", amountMinor = minor, currency = "USD", type = type,
                status = TransactionStatus.CONFIRMED, category = "Other", occurredAt = at, accountId = usd, sourceApp = null, captureId = null)
            val purchase = repo.upsert(row(TransactionType.EXPENSE, 10_000))
            val credit = repo.upsert(row(TransactionType.INCOME, 2_000))
            val debt = Debt(name = "[TEST] share", counterparty = "[TEST] friend", direction = DebtDirection.OWED_TO_ME,
                kind = DebtKind.OPEN, principalMinor = 4_000, totalPayableMinor = 4_000, createdAt = at)
            assertFailsWith<IllegalArgumentException> { repo.sharePurchase(purchase, debt) }
            assertFailsWith<IllegalArgumentException> { repo.linkPurchaseRefund(purchase, credit, 2_000, 0) }
        } finally { db.close() }
    }
}
