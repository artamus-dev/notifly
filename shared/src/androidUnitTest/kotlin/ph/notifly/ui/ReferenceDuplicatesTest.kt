package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.room.useWriterConnection
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Instant
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.*
import ph.notifly.data.repository.CaptureRepositoryImpl
import ph.notifly.domain.model.*

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReferenceDuplicatesTest {
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())
    private fun row(status: TransactionStatus = TransactionStatus.NEEDS_REVIEW, ref: String = "TEST/001") =
        Transaction(title = "[TEST] receipt", amountMinor = 12_345, type = TransactionType.EXPENSE, status = status,
            category = "Other", occurredAt = Instant.fromEpochMilliseconds(1_700_000_000_000), sourceApp = "test.bank",
            captureId = null, accountId = 1, identifiers = listOf(NotificationIdentifier(IdentifierType.REFERENCE, ref)))

    @Test fun confirmedMatchStaysCountedAndNewCaptureDoesNotSyncOrMoveBalances() = runTest {
        val h = harness()
        try {
            h.seed()
            val first = h.transactions.upsert(row(TransactionStatus.CONFIRMED))
            val queue = h.db.transactionDao().pendingChanges()
            val capture = RawCapture(fingerprint = "test-first-event", sourceApp = "test.wallet", capturedAt = row().occurredAt,
                body = null, result = CaptureResult.PARSED, reason = "[TEST] parsed", identifiers = row().identifiers)
            val incoming = CapturedDraft(title = "[TEST] shared image", amountMinor = 12_345, type = TransactionType.EXPENSE,
                inbound = false, occurredAt = row().occurredAt, sourceApp = "test.wallet", accountId = 1, identifiers = row().identifiers)
            val captures = CaptureRepositoryImpl(h.db.rawCaptureDao(), database = h.db)
            captures.recordDraft(capture, incoming)
            assertEquals(-1L, captures.recordDraft(capture, incoming))
            val rows = h.transactions.observeAll().first()
            assertEquals(2, rows.size)
            assertEquals(TransactionStatus.CONFIRMED, h.transactions.byId(first)!!.status)
            assertEquals(TransactionStatus.DUPLICATE, rows.single { it.id != first }.status)
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())
            assertEquals(queue, h.db.transactionDao().pendingChanges())
            assertTrue(rows.all { it.identifiers == row().identifiers })
            assertEquals(1, h.db.rawCaptureDao().observeLog(null).first().size)
        } finally { h.close() }
    }

    @Test fun reviewThreeCandidatesResolutionRetriesAndLateCaptureStaySafe() = runTest {
        val h = harness()
        try {
            h.seed()
            val ids = (1..3).map { h.transactions.upsert(row().copy(title = "[TEST] candidate $it")) }.toSet()
            val keep = ids.last()
            assertEquals(2, h.transactions.observeByStatus(TransactionStatus.DUPLICATE).first().size)
            assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
            assertFailsWith<IllegalArgumentException> { h.transactions.upsert(h.transactions.byId(ids.first())!!.copy(status = TransactionStatus.CONFIRMED)) }
            assertFailsWith<IllegalArgumentException> { h.transactions.upsert(h.transactions.byId(keep)!!.copy(status = TransactionStatus.CONFIRMED)) }
            h.db.ledgerDao().saveAccount(Account(2, "[TEST] Bank", AccountType.BANK))
            assertFailsWith<IllegalArgumentException> { h.transactions.upsert(h.transactions.byId(ids.first())!!.copy(
                type = TransactionType.TRANSFER, toAccountId = 2, status = TransactionStatus.NEEDS_REVIEW)) }
            val late = h.transactions.upsert(row().copy(title = "[TEST] late"))
            assertFailsWith<IllegalArgumentException> { h.transactions.resolveDuplicates(keep, ids) }
            assertEquals(4, h.transactions.observeAll().first().size)
            val currentIds = ids + late
            assertEquals(keep, h.transactions.resolveDuplicates(keep, currentIds))
            val queue = h.db.transactionDao().pendingChanges()
            assertEquals(keep, h.transactions.resolveDuplicates(keep, currentIds))
            assertEquals(queue, h.db.transactionDao().pendingChanges())
            assertFailsWith<IllegalArgumentException> { h.transactions.resolveDuplicates(ids.first(), currentIds) }
            assertEquals(listOf(keep), h.transactions.observeAll().first().map { it.id })
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())
            val again = h.transactions.upsert(row().copy(title = "[TEST] later posting"))
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(again)!!.status)
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())
        } finally { h.close() }
    }

    @Test fun resolutionRollsBackDeletesAndQueueWhenRetainedWriteFails() = runTest {
        val h = harness()
        try {
            h.seed()
            val first = h.transactions.upsert(row(TransactionStatus.CONFIRMED))
            val second = h.transactions.upsert(row().copy(title = "[TEST] new"))
            val before = h.transactions.observeAll().first()
            val queue = h.db.transactionDao().pendingChanges()
            h.db.useWriterConnection { it.usePrepared("CREATE TRIGGER fail_keep BEFORE UPDATE ON transactions BEGIN SELECT RAISE(ABORT, 'test disk full'); END") { s -> s.step() } }
            assertFails { h.transactions.resolveDuplicates(second, setOf(first, second)) }
            assertEquals(before, h.transactions.observeAll().first())
            assertEquals(queue, h.db.transactionDao().pendingChanges())
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())
        } finally { h.close() }
    }

    @Test fun importsRetainIdempotencyAndDistinctReferencesWhileDetectingChangedReceipts() = runTest {
        val h = harness()
        try {
            h.seed()
            val rows = listOf(row(), row(ref = "TEST/002"), row().copy(title = "[TEST] another source", sourceApp = "test.wallet"))
            assertEquals(3, h.transactions.importTransactions(rows))
            assertEquals(0, h.transactions.importTransactions(rows))
            assertEquals(0, h.transactions.importTransactions(rows.map { it.copy(identifiers = null) }))
            assertEquals(1, h.transactions.observeByStatus(TransactionStatus.DUPLICATE).first().size)
            assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
        } finally { h.close() }
    }

    @Test fun replacingConfirmedCandidateUsesNormalBillAndDebtDeletionRules() = runTest {
        val h = harness()
        try {
            h.seed()
            val first = h.transactions.upsert(row(TransactionStatus.CONFIRMED))
            val billId = h.bills.save(Bill(name = "[TEST] bill", amountMinor = 12_345, accountId = 1,
                startsOn = kotlinx.datetime.LocalDate(2026, 1, 1), repeat = BillRepeat.ONCE,
                status = TransactionStatus.CONFIRMED, createdAt = row().occurredAt))
            h.bills.settle(billId, kotlinx.datetime.LocalDate(2026, 1, 1), first)
            h.debts.link(h.debt("[TEST] loan"), first)
            val second = h.transactions.upsert(row().copy(title = "[TEST] chosen"))
            assertFailsWith<IllegalArgumentException> { h.bills.settle(billId, kotlinx.datetime.LocalDate(2026, 1, 1), second) }
            h.transactions.resolveDuplicates(second, setOf(first, second))
            assertTrue(h.bills.observePayments().first().isEmpty())
            assertTrue(h.debts.observePayments().first().isEmpty())
            assertEquals(0, h.bills.byId(billId)!!.settled)
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())
            assertEquals(setOf("DELETE", "UPSERT"), h.db.transactionDao().pendingChanges().map { it.operation }.toSet())
        } finally { h.close() }
    }

    @Test fun competingResolutionsCommitOnlyOneChoice() = runTest {
        val h = harness()
        try {
            h.seed()
            val ids = (1..3).map { h.transactions.upsert(row().copy(title = "[TEST] race $it")) }.toSet()
            val results = listOf(ids.first(), ids.last()).map { keep -> async(Dispatchers.Default) {
                runCatching { h.transactions.resolveDuplicates(keep, ids) }
            } }.awaitAll()
            assertEquals(1, results.count { it.isSuccess })
            assertEquals(1, h.transactions.observeAll().first().size)
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())
        } finally { h.close() }
    }

    @Test fun bulkConfirmationRejectsDuplicateGroupsAtomicallyAndFiltersKeepThemVisible() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger)
        try {
            h.seed()
            val first = h.transactions.upsert(row())
            val second = h.transactions.upsert(row())
            val ordinary = h.transactions.upsert(row(ref = "TEST/OTHER"))
            val selected = h.transactions.observeAll().first()
            val queue = h.db.transactionDao().pendingChanges()
            model.confirmAll(selected).join()
            assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(first)!!.status)
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(second)!!.status)
            assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(ordinary)!!.status)
            assertEquals(queue, h.db.transactionDao().pendingChanges())
            assertTrue(TransactionFilters(needsReview = true).matches(h.transactions.byId(second)!!, kotlinx.datetime.TimeZone.UTC))
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun confirmedGroupMemberStaysEditableWhileUnconfirmedMembersStillNeedResolution() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        try {
            h.seed()
            val original = h.transactions.upsert(row(TransactionStatus.CONFIRMED))
            val peer = h.transactions.upsert(row().copy(title = "[TEST] repeat"))
            suspend fun EditorModel.awaitGroup() = withContext(Dispatchers.Default) {
                withTimeout(15_000) { state.first { it.duplicateCandidates.size == 2 } } }
            val editor = h.editor(original).also { it.awaitGroup() }
            editor.edit(title = "[TEST] corrected", category = "Food")
            assertNull(with(h) { editor.saveAndAwait() }.error)
            val saved = h.transactions.byId(original)!!
            assertEquals("[TEST] corrected" to "Food", saved.title to saved.category)
            assertEquals(TransactionStatus.CONFIRMED, saved.status)
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(peer)!!.status)
            assertEquals(2, h.transactions.observeAll().first().size)
            assertEquals(-12_345L, h.transactions.observeConfirmedNetMinor().first())

            val duplicate = h.editor(peer).also { it.awaitGroup() }
            duplicate.edit(title = "[TEST] promoted")
            duplicate.save()
            assertEquals("Choose which duplicate transaction to keep before confirming.", duplicate.state.value.error)
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(peer)!!.status)
        } finally { h.close(); Dispatchers.resetMain() }
    }

    @Test fun duplicateTimestampsUseTheLocalZone() {
        val at = Instant.parse("2023-11-14T22:13:20Z")
        assertEquals("Nov 15, 2023, 6:13 AM", localDateTimeLabel(at, is24Hour = false, kotlinx.datetime.TimeZone.of("Asia/Manila")))
        assertEquals("Nov 14, 2023, 22:13", localDateTimeLabel(at, is24Hour = true, kotlinx.datetime.TimeZone.UTC))
    }

    @Test fun assigningACapturedDraftStillDetectsItsReferenceBeforeConfirmation() = runTest {
        val h = harness()
        try {
            h.seed()
            val original = h.transactions.upsert(row())
            val draft = h.db.ledgerDao().insertDraft(CapturedDraftEntity(captureId = 42, title = "[TEST] unassigned",
                amountMinor = 12_345, type = "EXPENSE", inbound = false, occurredAtMillis = row().occurredAt.toEpochMilliseconds(),
                sourceApp = "test.wallet", accountId = null, toAccountId = null, accountHint = null, identifiers = encodeIdentifiers(row().identifiers)))
            val assigned = h.db.ledgerDao().confirmDraft(draft, row(TransactionStatus.CONFIRMED).toEntity())
            assertNull(h.db.ledgerDao().draft(draft))
            assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(original)!!.status)
            assertEquals(TransactionStatus.DUPLICATE, h.transactions.byId(assigned)!!.status)
            assertEquals(42L, h.transactions.byId(assigned)!!.captureId)
            assertEquals(0L, h.transactions.observeConfirmedNetMinor().first())
            assertTrue(h.db.transactionDao().pendingChanges().isEmpty())
        } finally { h.close() }
    }

    @Test fun duplicateTransfersStayOutsideBalanceSyncAndProgressUntilResolved() = runTest {
        val h = harness()
        try {
            h.seed()
            h.db.ledgerDao().saveAccount(Account(2, "[TEST] Bank", AccountType.BANK))
            val transfer = row(TransactionStatus.CONFIRMED).copy(type = TransactionType.TRANSFER, toAccountId = 2, feeMinor = 100)
            val first = h.transactions.upsert(transfer)
            val second = h.transactions.upsert(transfer.copy(title = "[TEST] repeated transfer"))
            val duplicate = h.transactions.byId(second)!!
            assertEquals(TransactionStatus.DUPLICATE, duplicate.status)
            assertEquals(-100L, h.transactions.observeConfirmedNetMinor().first())
            assertFailsWith<IllegalArgumentException> { duplicate.toSyncTransaction() }
            val copied = duplicate.toEntity().toDomain()
            assertEquals(duplicate, copied, "backup's existing string storage retains the status and identifiers")
            h.transactions.resolveDuplicates(second, setOf(first, second))
            assertEquals(-100L, h.transactions.observeConfirmedNetMinor().first())
        } finally { h.close() }
    }
}
