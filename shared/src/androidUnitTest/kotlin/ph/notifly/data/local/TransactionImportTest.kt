package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
class TransactionImportTest {
    @Test fun importsAreAtomicAppendOnlyDeduplicatedDrafts() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val dao = db.transactionDao()
            val repository = TransactionRepositoryImpl(dao)
            val original = Transaction(title = "Salary", amountMinor = 10000, type = TransactionType.INCOME,
                status = TransactionStatus.CONFIRMED, category = "Income",
                occurredAt = Instant.parse("2026-10-01T12:00:00Z"), sourceApp = "wallet", captureId = 7, accountId = 1,
                identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "001-IMPORT")))
            val id = repository.upsert(original)
            val new = original.copy(id = id, title = "Another transaction")
            val csv = TransactionCsv.encode(listOf(original, new, new))
            val progress = mutableListOf<Int>()
            assertEquals(1, repository.importTransactions(TransactionCsv.decode(csv).map { it.copy(accountId = 1) }) { progress.add(it) })
            assertEquals(listOf(0, 1, 2, 3), progress)
            assertEquals(2, repository.observeAll().first().size)
            assertEquals(original.copy(id = id, categoryId = repository.byId(id)?.categoryId), repository.byId(id))
            val imported = repository.observeAll().first().single { it.id != id }
            assertEquals(TransactionStatus.NEEDS_REVIEW, imported.status)
            assertNull(imported.captureId)
            assertNull(imported.identifiers)
            assertEquals(10000L, repository.observeConfirmedNetMinor().first())
            assertEquals(1, dao.pendingChanges().size)
            assertEquals(0, repository.importTransactions(TransactionCsv.decode(csv).map { it.copy(accountId = 1) }))
            repository.upsert(imported.copy(status = TransactionStatus.CONFIRMED))
            assertEquals(0, repository.importTransactions(TransactionCsv.decode(csv).map { it.copy(accountId = 1) }))
            progress.clear()
            val before = repository.observeAll().first()
            assertFailsWith<IllegalArgumentException> {
                repository.importTransactions(listOf(new.copy(title = "Should roll back"), new.copy(currency = "USD"))) { progress.add(it) }
            }
            assertEquals(listOf(0, 1), progress)
            assertEquals(before, repository.observeAll().first())
            progress.clear()
            assertEquals(0, repository.importTransactions(emptyList()) { progress.add(it) })
            assertEquals(listOf(0), progress)
            assertFailsWith<CancellationException> {
                repository.importTransactions(listOf(new.copy(title = "[TEST] Cancelled import"))) { processed ->
                    if (processed == 1) throw CancellationException("[TEST] Cancel import")
                }
            }
            assertEquals(before, repository.observeAll().first())
        } finally { db.close() }
    }

    @Test fun importsKeepArchivedCategoriesAndNameTheRowThatFails() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            val dao = db.transactionDao()
            val archived = dao.categoryForName("[TEST] Old", "EXPENSE")
            db.ledgerDao().saveCategory(archived.toDomain().copy(archived = true))
            val repository = TransactionRepositoryImpl(dao)
            val row = Transaction(title = "[TEST] Lunch", amountMinor = 500, type = TransactionType.EXPENSE,
                status = TransactionStatus.NEEDS_REVIEW, category = "[test] old",
                occurredAt = Instant.parse("2026-10-01T12:00:00Z"), sourceApp = null, captureId = null, accountId = 1)
            assertEquals(1, repository.importTransactions(listOf(row)))
            assertEquals(archived.id, repository.observeAll().first().single().categoryId)
            assertTrue(dao.categoryById(archived.id)!!.archived)
            // Outside imports, new rows still cannot use an archived category.
            assertFailsWith<IllegalArgumentException> { dao.validated(row.copy(category = "[TEST] Old").toEntity().copy(id = 99)) }

            val error = assertFailsWith<IllegalArgumentException> {
                repository.importTransactions(listOf(row.copy(title = "[TEST] Other"), row.copy(title = "[TEST] Lost", accountId = 404)))
            }
            assertEquals("Transaction 2 of 2 can't be imported. Choose an account.", error.message)
            assertFalse(error.message.orEmpty().contains("[TEST]"))
            assertEquals(1, repository.observeAll().first().size)
        } finally { db.close() }
    }
}
