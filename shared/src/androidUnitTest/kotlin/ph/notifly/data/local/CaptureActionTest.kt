package ph.notifly.data.local

import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.repository.TransactionRepositoryImpl
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock

@RunWith(RobolectricTestRunner::class)
class CaptureActionTest {
    @Test fun confirmAndUndoAreAtomicAndRejectStaleSnapshots() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            db.ledgerDao().insertLinks(listOf(AccountAppEntity(1, "test.wallet")))
            val dao = db.transactionDao()
            val repo = TransactionRepositoryImpl(dao)
            val id = repo.upsert(Transaction(title = "[TEST] Coffee", amountMinor = 500,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW,
                category = "Other", occurredAt = Clock.System.now(), sourceApp = "test.wallet",
                captureId = 42, accountId = 1))
            val candidate = assertNotNull(repo.captureActionCandidate(42))
            assertEquals(0L, repo.observeConfirmedNetMinor().first())
            val confirmed = assertNotNull(repo.confirmCapture(candidate))
            assertNull(repo.confirmCapture(candidate))
            assertEquals(-500L, repo.observeConfirmedNetMinor().first())
            assertEquals("UPSERT", dao.pendingChanges().single().operation)
            db.ledgerDao().renameTransactions(assertNotNull(confirmed.categoryId), confirmed.category)
            assertTrue(repo.undoCapture(confirmed))
            assertFalse(repo.undoCapture(confirmed))
            assertEquals(0L, repo.observeConfirmedNetMinor().first())
            assertEquals("DELETE", dao.pendingChanges().single().operation)
            val refreshed = assertNotNull(repo.captureActionCandidate(42))
            repo.upsert(refreshed.copy(note = "Changed"))
            assertNull(repo.confirmCapture(refreshed))
            assertEquals(TransactionStatus.NEEDS_REVIEW, repo.byId(id)?.status)
            db.ledgerDao().insertLinks(listOf(AccountAppEntity(2, "test.wallet")))
            assertNull(repo.captureActionCandidate(42))
        } finally { db.close() }
    }

    @Test fun unresolvedDraftWithSameReferenceBlocksConfirmation() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            db.ledgerDao().insertLinks(listOf(AccountAppEntity(1, "test.wallet")))
            val repo = TransactionRepositoryImpl(db.transactionDao())
            val references = listOf(NotificationIdentifier(IdentifierType.REFERENCE, "TEST-123"))
            repo.upsert(Transaction(title = "[TEST] Purchase", amountMinor = 500,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW,
                category = "Other", occurredAt = Clock.System.now(), sourceApp = "test.wallet",
                captureId = 42, accountId = 1, identifiers = references))
            val candidate = assertNotNull(repo.captureActionCandidate(42))
            val row = assertNotNull(db.transactionDao().byCaptureId(42).singleOrNull())
            val duplicateId = db.transactionDao().upsertRow(row.copy(id = 0, captureId = 44))
            assertNull(repo.captureActionCandidate(42))
            db.transactionDao().deleteRow(duplicateId)
            db.ledgerDao().insertDraft(CapturedDraftEntity(captureId = 43, title = "[TEST] Draft",
                amountMinor = 500, type = "EXPENSE", inbound = false, occurredAtMillis = 1,
                sourceApp = "test.other", accountId = null, toAccountId = null, accountHint = null,
                identifiers = encodeIdentifiers(references)))
            assertNull(repo.captureActionCandidate(42))
            assertNull(repo.confirmCapture(candidate))
            db.transactionDao().upsertRow(row.copy(amountMinor = 0))
            assertNull(repo.captureActionCandidate(42))
        } finally { db.close() }
    }

    @Test fun editThenRestoreValuesStillInvalidatesUndo() = runTest {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
            .setDriver(AndroidSQLiteDriver()).build()
        try {
            db.seedTestAccounts()
            db.ledgerDao().insertLinks(listOf(AccountAppEntity(1, "test.wallet")))
            val repo = TransactionRepositoryImpl(db.transactionDao())
            repo.upsert(Transaction(title = "[TEST] Purchase", amountMinor = 500,
                type = TransactionType.EXPENSE, status = TransactionStatus.NEEDS_REVIEW,
                category = "Other", occurredAt = Clock.System.now(), sourceApp = "test.wallet",
                captureId = 42, accountId = 1))
            val confirmed = assertNotNull(repo.confirmCapture(assertNotNull(repo.captureActionCandidate(42))))
            repo.upsert(confirmed.copy(note = "Changed"))
            repo.upsert(confirmed)
            val current = assertNotNull(repo.byId(confirmed.id))
            assertEquals(confirmed.copy(revision = current.revision), current)
            assertTrue(current.revision > confirmed.revision)
            assertFalse(repo.undoCapture(confirmed))
            assertEquals(TransactionStatus.CONFIRMED, repo.byId(confirmed.id)?.status)
        } finally { db.close() }
    }
}
