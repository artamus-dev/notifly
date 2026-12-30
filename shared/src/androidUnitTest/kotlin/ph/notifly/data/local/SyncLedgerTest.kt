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

/** Two phones and an in-memory server that follows `docs/PROTOCOL.md` section 8. */
@RunWith(RobolectricTestRunner::class)
class SyncLedgerTest {
    private data class Stored(val revision: Long, val content: SyncContent?, val device: Int, val changeId: Long, val problem: String? = null)

    private class Server {
        val rows = linkedMapOf<String, Stored>()
        val done = mutableMapOf<Pair<Int, Long>, OutgoingResult>()
        var head = 0L

        fun wire(device: Int, syncId: String, row: Stored) = RemoteRow(syncId, row.revision, row.content == null && row.problem == null, row.content,
            row.problem, row.changeId.takeIf { row.device == device })

        fun apply(device: Int, change: OutgoingChange): OutgoingResult = done[device to change.changeId] ?: run {
            val current = rows[change.syncId]
            when {
                current == null && change.baseRevision > 0 -> OutgoingResult.UnknownBase
                current != null && current.revision != change.baseRevision -> OutgoingResult.Conflict(wire(device, change.syncId, current))
                else -> {
                    rows[change.syncId] = Stored(++head, change.content, device, change.changeId)
                    OutgoingResult.Applied(head).also { done[device to change.changeId] = it }
                }
            }
        }

        fun put(syncId: String, content: SyncContent?, problem: String? = null) { rows[syncId] = Stored(++head, content, 0, 0, problem) }
    }

    private class Phone(val device: Int, val server: Server) {
        val db = Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext()).setDriver(AndroidSQLiteDriver()).build()
        val dao = db.transactionDao()
        val repository = TransactionRepositoryImpl(dao, bills = db.billDao(), database = db)
        val ledger = SyncLedger(db, repository)

        suspend fun pair() {
            ledger.beginPairing("server")
            dao.all().filter { it.syncContent() != null }.forEach { dao.enqueue(PendingChangeEntity(transactionId = it.id, operation = "UPSERT")) }
        }

        suspend fun download(pageSize: Int = 2) {
            do {
                val after = ledger.cursor()
                val rows = server.rows.entries.sortedBy { it.value.revision }.filter { it.value.revision > after }
                val last = rows.size <= pageSize
                ledger.receive(after, rows.take(pageSize).map { server.wire(device, it.key, it.value) }, server.head, last)
            } while (!last)
        }

        suspend fun upload(loseReply: Boolean = false) {
            while (true) {
                val batch = ledger.outgoing(100) { _, _ -> false }
                if (batch.isEmpty()) return
                val results = batch.map { it to server.apply(device, it) }
                if (loseReply) return
                ledger.delivered(results)
            }
        }

        suspend fun sync() { download(); upload() }
        suspend fun items() = ledger.observeItems().first()
        suspend fun approve(link: Boolean = true) = ledger.approveMerge(assertNotNull(ledger.observeMerge().first()), link)
        suspend fun net() = repository.observeConfirmedNetMinor().first()
        suspend fun edit(id: Long, amount: Long) = dao.saveLocally(dao.byId(id)!!.copy(amountMinor = amount))
        suspend fun add(amount: Long = 1_000, title: String = "[TEST] Lunch", type: String = "EXPENSE", status: String = "CONFIRMED", to: Long? = null) =
            dao.saveLocally(TransactionEntity(title = title, amountMinor = amount, currency = "PHP", type = type, status = status, category = "Other",
                occurredAtMillis = 1_790_000_000_000, sourceApp = null, captureId = null, note = "[TEST] private", accountId = 1, toAccountId = to))
    }

    private fun phones(block: suspend (Phone, Phone, Server) -> Unit) = runTest {
        val server = Server()
        val first = Phone(1, server); val second = Phone(2, server)
        try {
            listOf(first, second).forEach { it.db.seedTestAccounts(); it.pair(); it.sync() }
            block(first, second, server)
        } finally { first.db.close(); second.db.close() }
    }

    /** Both phones hold the same agreed transaction. */
    private suspend fun shared(a: Phone, b: Phone): Pair<Long, Long> {
        val mine = a.add(); a.sync(); b.sync()
        b.ledger.accept(b.items(), 2)
        b.sync(); a.sync()
        assertTrue(a.items().isEmpty() && b.items().isEmpty() && a.dao.pendingChanges().isEmpty() && b.dao.pendingChanges().isEmpty())
        return mine to b.dao.all().single().id
    }

    @Test fun newTransactionWaitsAndIsAddedOnceToTheChosenAccount() = phones { a, b, server ->
        a.add(); a.add(status = "NEEDS_REVIEW", title = "[TEST] Draft"); a.sync()
        assertEquals(1, server.rows.size)
        b.sync(); b.sync()
        val item = b.items().single()
        assertEquals(SyncReviewKind.NEW, item.kind)
        assertTrue(b.dao.all().isEmpty())
        assertEquals(0, b.net())
        b.ledger.accept(listOf(item), 2)
        assertEquals(2, b.dao.all().single().accountId)
        assertEquals(-1_000, b.net())
        b.sync(); a.sync()
        assertEquals(1, server.head) // Accepting is not an edit, so nothing goes back.
        assertTrue(b.items().isEmpty() && b.dao.pendingChanges().isEmpty())
        assertFailsWith<IllegalArgumentException> { b.ledger.accept(listOf(item), 2) }
        assertEquals(1, b.dao.all().size)
    }

    @Test fun accountNamesTravelWithoutRaisingAReview() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.add(700, "[TEST] Move", "TRANSFER", to = 2)
        assertNull(a.ledger.outgoing(100) { _, _ -> false }.single().accounts)
        assertEquals(SyncAccountNames("Maya", "MariBank"), a.ledger.outgoing(100, accountNames = true) { _, _ -> false }.single().accounts)
        a.sync()
        a.db.ledgerDao().enqueueAccountName(1)
        assertEquals(2, a.dao.pendingChanges().size)
        val before = server.head
        a.sync(); b.sync()
        assertEquals(before + 2, server.head)
        assertEquals(listOf(SyncReviewKind.NEW), b.items().map { it.kind }) // Only the transfer, which is new there.
        assertEquals(1_000 to 1_000L, a.dao.byId(mine)!!.amountMinor.toInt() to b.dao.byId(theirs)!!.amountMinor)
        a.repository.delete(mine)
        assertNull(a.ledger.outgoing(100, accountNames = true) { _, _ -> false }.single().accounts)
    }

    @Test fun accountMoveRightAfterAnUploadIsStillSent() = phones { a, _, server ->
        val id = a.add(); a.sync()
        a.dao.saveLocally(a.dao.byId(id)!!.copy(accountId = 2))
        a.download()
        assertEquals("MariBank", a.ledger.outgoing(100, accountNames = true) { _, _ -> false }.single().accounts?.account)
        a.upload()
        assertEquals(2, server.head)
        assertTrue(a.items().isEmpty() && a.dao.pendingChanges().isEmpty())
    }

    @Test fun accountMoveSurvivesAnotherPhoneSendingTheSameRow() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.dao.saveLocally(a.dao.byId(mine)!!.copy(accountId = 3))
        b.edit(theirs, 1_000); b.sync() // Same content, new revision.
        a.download()
        val sent = a.ledger.outgoing(100, accountNames = true) { _, _ -> false }.single()
        assertEquals("GCash" to server.head, sent.accounts?.account to sent.baseRevision)
        a.upload(); b.sync(); a.sync()
        assertTrue(a.items().isEmpty() && b.items().isEmpty() && a.dao.pendingChanges().isEmpty() && b.dao.pendingChanges().isEmpty())
    }

    @Test fun accountNamesAreQueuedPerAccountAndOnlyForConfirmedRows() = phones { a, _, _ ->
        a.add(); val moved = a.add(700, "[TEST] Move", "TRANSFER", to = 2); a.add(status = "NEEDS_REVIEW", title = "[TEST] Draft")
        a.sync()
        a.db.ledgerDao().enqueueAccountName(2)
        assertEquals(moved, a.dao.pendingChanges().single().transactionId)
        a.db.ledgerDao().enqueueAccountName(1)
        assertEquals(2, a.dao.pendingChanges().size)
    }

    @Test fun renameDoesNotTurnAnotherPhonesEditIntoAConflict() = phones { a, b, _ ->
        val (mine, _) = shared(a, b)
        b.db.ledgerDao().saveAccount(Account(2, "[TEST] Savings", AccountType.BANK))
        a.edit(mine, 2_000); a.sync(); b.sync()
        b.db.ledgerDao().enqueueAccountName(2)
        assertTrue(b.dao.pendingChanges().isEmpty())
        assertEquals(SyncReviewKind.CHANGED, b.items().single().kind)
    }

    @Test fun bulkAcceptIsAllOrNothing() = phones { a, b, server ->
        repeat(5) { a.add(title = "[TEST] $it") }; a.sync(); b.sync()
        val items = b.items()
        assertEquals(5, items.size)
        server.put(server.rows.keys.last(), items.last().theirs!!.copy(amountMinor = 7)); b.download()
        assertFailsWith<IllegalArgumentException> { b.ledger.accept(items, 1) }
        assertTrue(b.dao.all().isEmpty())
        assertFailsWith<IllegalArgumentException> { b.ledger.accept(b.items(), 99) }
        assertTrue(b.dao.all().isEmpty())
        b.ledger.accept(b.items(), 1)
        assertEquals(5, b.dao.all().size)
    }

    @Test fun transferNeedsBothAccountsAndStaysOutOfSpending() = phones { a, b, _ ->
        a.add(type = "TRANSFER", to = 2); a.sync(); b.sync()
        assertFailsWith<IllegalArgumentException> { b.ledger.accept(b.items(), 1) }
        b.ledger.accept(b.items(), 1, 3)
        assertEquals(3, b.dao.all().single().toAccountId)
        assertEquals(0, b.net())
        b.sync()
        assertTrue(b.items().isEmpty() && b.dao.pendingChanges().isEmpty())
    }

    @Test fun ignoredTransactionStaysIgnoredHereAndKeptElsewhere() = phones { a, b, server ->
        val id = a.add(); a.sync(); b.sync()
        b.ledger.discard(b.items()); b.sync()
        assertEquals(1, server.head)
        a.edit(id, 2_000); a.sync(); b.sync()
        assertTrue(b.items().isEmpty() && b.dao.all().isEmpty())
        a.repository.delete(id); a.sync(); b.sync()
        assertTrue(b.items().isEmpty())
    }

    @Test fun remoteEditWaitsThenEitherVersionWins() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.edit(mine, 2_000); a.sync(); b.sync()
        assertEquals(SyncReviewKind.CHANGED, b.items().single().kind)
        assertEquals(-1_000, b.net())
        b.ledger.useTheirs(b.items().single())
        assertEquals(2_000, b.dao.byId(theirs)!!.amountMinor)
        assertEquals("[TEST] private", a.dao.byId(mine)!!.note)
        b.sync(); assertEquals(2, server.head)

        a.edit(mine, 3_000); a.sync(); b.sync()
        b.ledger.keepMine(b.items().single()); b.sync()
        assertEquals(2_000, server.rows.values.single().content!!.amountMinor)
        a.sync()
        assertEquals(SyncReviewKind.CHANGED, a.items().single().kind)
        assertEquals(3_000, a.dao.byId(mine)!!.amountMinor)
    }

    @Test fun editsOnBothPhonesConflictAndNeitherIsLost() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.edit(mine, 2_000); b.dao.saveLocally(b.dao.byId(theirs)!!.copy(amountMinor = 5_000, accountId = 3))
        a.sync(); b.sync(); b.sync()
        val item = b.items().single()
        assertEquals(SyncReviewKind.BOTH_CHANGED, item.kind)
        assertEquals(2_000 to 5_000L, item.theirs!!.amountMinor.toInt() to item.mine!!.amountMinor)
        assertEquals(2_000, server.rows.values.single().content!!.amountMinor)
        assertEquals(-5_000, b.net())
        b.ledger.useTheirs(item)
        assertEquals("GCash", b.ledger.outgoing(100, accountNames = true) { _, _ -> false }.single().accounts?.account)
        b.sync(); a.sync()
        assertEquals(2_000, b.dao.byId(theirs)!!.amountMinor)
        assertEquals(3, server.head)
        assertTrue(listOf(a, b).all { it.items().isEmpty() && it.dao.pendingChanges().isEmpty() })
    }

    @Test fun uploadThatLosesTheRaceBecomesAConflict() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        b.edit(theirs, 5_000); b.download()
        a.edit(mine, 2_000); a.sync()
        b.upload()
        assertEquals(SyncReviewKind.BOTH_CHANGED, b.items().single().kind)
        assertEquals(2_000, server.rows.values.single().content!!.amountMinor)
        b.ledger.keepMine(b.items().single()); b.sync()
        assertEquals(5_000, server.rows.values.single().content!!.amountMinor)
    }

    @Test fun sameEditOnBothPhonesNeedsNoDecision() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.edit(mine, 2_000); b.edit(theirs, 2_000)
        a.sync(); b.sync(); a.sync()
        assertTrue(listOf(a, b).all { it.items().isEmpty() && it.dao.pendingChanges().isEmpty() })
        assertEquals(3, server.head) // Sent once more, because it may carry an account the content does not show.
    }

    @Test fun remoteDeletionWaitsForApproval() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.repository.delete(mine); a.sync(); b.sync()
        assertEquals(SyncReviewKind.DELETED, b.items().single().kind)
        assertEquals(-1_000, b.net())
        b.ledger.useTheirs(b.items().single())
        assertNull(b.dao.byId(theirs))
        b.sync()
        assertEquals(2, server.head)
        assertTrue(b.items().isEmpty() && b.dao.pendingChanges().isEmpty())
    }

    @Test fun keepingADeletedTransactionRestoresItElsewhereAsNew() = phones { a, b, _ ->
        val (mine, theirs) = shared(a, b)
        a.repository.delete(mine); b.edit(theirs, 4_000); a.sync(); b.sync()
        assertEquals(SyncReviewKind.CHANGED_HERE_DELETED_THERE, b.items().single().kind)
        b.ledger.keepMine(b.items().single()); b.sync(); a.sync()
        assertEquals(SyncReviewKind.NEW, a.items().single().kind)
        assertEquals(4_000, a.items().single().theirs!!.amountMinor)
    }

    @Test fun deletedHereAndEditedElsewhereCanGoEitherWay() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        b.repository.delete(theirs); a.edit(mine, 2_000); a.sync(); b.sync()
        assertEquals(SyncReviewKind.DELETED_HERE_CHANGED_THERE, b.items().single().kind)
        b.ledger.useTheirs(b.items().single())
        assertEquals(SyncReviewKind.NEW, b.items().single().kind)
        b.ledger.accept(b.items(), 1)
        val again = b.dao.all().single().id
        b.repository.delete(again); a.edit(mine, 3_000); a.sync(); b.sync()
        b.ledger.keepMine(b.items().single()); b.sync()
        assertNull(server.rows.values.single().content)
    }

    @Test fun copyMovedBackToReviewIsNotDuplicated() = phones { a, b, _ ->
        val (mine, theirs) = shared(a, b)
        b.dao.saveLocally(b.dao.byId(theirs)!!.copy(status = "NEEDS_REVIEW")); a.edit(mine, 2_000); a.sync(); b.sync()
        assertFailsWith<IllegalArgumentException> { b.ledger.useTheirs(b.items().single()) }
        b.edit(theirs, 1_000).also { b.dao.saveLocally(b.dao.byId(theirs)!!.copy(status = "CONFIRMED")) }
        assertEquals(SyncReviewKind.BOTH_CHANGED, b.items().single().kind)
        b.ledger.useTheirs(b.items().single())
        assertEquals(2_000, b.dao.all().single().amountMinor)
    }

    @Test fun lostReplyIsNotMistakenForAnotherDevice() = phones { a, _, server ->
        val id = a.add(); a.download(); a.upload(loseReply = true)
        a.edit(id, 2_000)
        a.sync()
        assertTrue(a.items().isEmpty() && a.dao.pendingChanges().isEmpty())
        assertEquals(2_000, server.rows.values.single().content!!.amountMinor)
        a.repository.delete(id); a.download(); a.upload(loseReply = true); a.sync()
        assertTrue(a.items().isEmpty() && a.dao.pendingChanges().isEmpty())
        assertNull(server.rows.values.single().content)
    }

    @Test fun lostReplyThenTheSameEditElsewhereDoesNotStopSync() = phones { a, b, server ->
        val (mine, theirs) = shared(a, b)
        a.edit(mine, 2_000); a.download(); a.upload(loseReply = true)
        b.edit(theirs, 2_000); b.sync()
        a.sync(); b.sync(); a.sync()
        assertTrue(listOf(a, b).all { it.items().isEmpty() && it.dao.pendingChanges().isEmpty() })
        assertEquals(2_000, server.rows.values.single().content!!.amountMinor)
    }

    @Test fun unconfirmingWithdrawsAndAnUnsentDeletionIsDropped() = phones { a, _, server ->
        val id = a.add(); a.sync()
        a.dao.saveLocally(a.dao.byId(id)!!.copy(status = "NEEDS_REVIEW")); a.sync()
        assertNull(server.rows.values.single().content)
        a.repository.delete(a.add()); a.sync()
        assertEquals(1, server.rows.size)
        assertTrue(a.dao.pendingChanges().isEmpty())
    }

    @Test fun deletingBeforeReviewWithdrawsTheRow() = phones { a, b, _ ->
        val id = a.add(); a.sync(); b.download()
        a.repository.delete(id); a.sync(); b.sync()
        assertTrue(b.items().isEmpty() && b.dao.all().isEmpty())
    }

    @Test fun staleDecisionIsRefused() = phones { a, b, _ ->
        val (mine, theirs) = shared(a, b)
        a.edit(mine, 2_000); a.sync(); b.sync()
        val shown = b.items().single()
        a.edit(mine, 3_000); a.sync(); b.sync()
        assertFailsWith<IllegalArgumentException> { b.ledger.useTheirs(shown) }
        assertFailsWith<IllegalArgumentException> { b.ledger.keepMine(shown) }
        val current = b.items().single()
        b.edit(theirs, 9_000)
        assertFailsWith<IllegalArgumentException> { b.ledger.useTheirs(current) }
        assertEquals(9_000, b.dao.byId(theirs)!!.amountMinor)
    }

    @Test fun invalidRowIsSetAsideWithoutBlockingOthers() = phones { a, b, server ->
        server.put("00000000-0000-4000-8000-000000000001", null, "Only peso transactions can sync.")
        a.add(); a.sync(); b.sync()
        assertEquals(setOf(SyncReviewKind.INVALID, SyncReviewKind.NEW), b.items().map { it.kind }.toSet())
        val invalid = b.items().single { it.kind == SyncReviewKind.INVALID }
        assertNull(invalid.theirs)
        assertEquals("Only peso transactions can sync.", invalid.reason)
        b.ledger.discard(listOf(invalid))
        assertEquals(SyncReviewKind.NEW, b.items().single().kind)
    }

    @Test fun replacedOrRestoredServerStopsWithoutWriting() = phones { a, b, server ->
        shared(a, b)
        server.head = 0
        val before = b.db.syncDao().state()
        assertFailsWith<ServerHistoryChanged> { b.download() }
        assertEquals(before, b.db.syncDao().state())
        server.rows.clear(); server.head = 50
        b.edit(b.dao.all().single().id, 2_000)
        b.download()
        assertFailsWith<ServerHistoryChanged> { b.upload() }
        assertEquals(1, b.dao.pendingChanges().size)
    }

    @Test fun badPageRollsBackWithItsCursor() = phones { _, b, _ ->
        val content = SyncContent("[TEST]", 1, "PHP", TransactionType.EXPENSE, "Other", 1, 0)
        val row = RemoteRow("00000000-0000-4000-8000-000000000001", 5, false, content)
        assertFailsWith<IllegalArgumentException> { b.ledger.receive(0, listOf(row, row.copy(syncId = "00000000-0000-4000-8000-000000000002", revision = 4)), 9, true) }
        assertEquals(0, b.ledger.cursor())
        assertTrue(b.items().isEmpty())
    }

    @Test fun mergeWaitsForApprovalAndLinksIdenticalRowsOnce() = runTest {
        val server = Server()
        val a = Phone(1, server); val b = Phone(2, server)
        try {
            a.db.seedTestAccounts(); b.db.seedTestAccounts()
            a.pair(); a.sync()
            a.add(); a.add(); a.add(700, "[TEST] Only there"); a.sync()
            b.add(); b.add(300, "[TEST] Only here"); b.add(500, "[TEST] Pay", "INCOME")
            b.pair(); b.sync()
            assertEquals(3, server.head)
            val preview = assertNotNull(b.ledger.observeMerge().first())
            assertEquals(MergePreview(2, 1_790_000_000_000, 1_790_000_000_000, 500, 300, 2, 1, 0,
                separate = MergePreview(3, 1_790_000_000_000, 1_790_000_000_000, 500, 1_300, 3, 1, 0)), preview)
            b.add(1, "[TEST] Later")
            assertFailsWith<IllegalArgumentException> { b.ledger.approveMerge(preview, true) }
            b.approve(); b.sync()
            assertNull(b.ledger.observeMerge().first())
            assertEquals(6, server.head)
            assertEquals(2, b.items().size)
        } finally { a.db.close(); b.db.close() }
    }

    @Test fun restoredDeletionWaitsForApproval() = phones { a, b, server ->
        val (mine, _) = shared(a, b)
        val other = a.add(2_000, "[TEST] Dinner"); a.sync(); b.sync(); b.ledger.accept(b.items(), 2)
        a.dao.deleteLocally(mine)
        a.dao.saveLocally(a.dao.byId(other)!!.copy(status = "NEEDS_REVIEW"))
        a.db.syncDao().saveState(a.db.syncDao().state().copy(cursor = 0, comparing = true, compared = false)) // As a verified restore leaves it.
        a.sync()
        assertEquals(2, server.rows.values.count { it.content != null })
        val preview = assertNotNull(a.ledger.observeMerge().first())
        assertEquals(0 to 2, preview.uploads to preview.deletions)
        a.approve(); a.sync()
        assertEquals(0, server.rows.values.count { it.content != null })
        assertTrue(a.dao.pendingChanges().isEmpty())
    }

    @Test fun pairingAgainWithTheSameServerDuplicatesNothing() = phones { a, b, server ->
        val (_, theirs) = shared(a, b)
        b.edit(theirs, 2_000); b.pair(); b.sync()
        val item = b.items().single()
        assertEquals(SyncReviewKind.BOTH_CHANGED, item.kind)
        assertEquals(1, server.rows.size)
        b.ledger.keepMine(item)
        b.ledger.observeMerge().first()?.let { b.ledger.approveMerge(it, true) }
        b.sync()
        assertEquals(1, server.rows.size)
        assertEquals(2_000, server.rows.values.single().content!!.amountMinor)
    }

    @Test fun uploadsFromBeforeTwoWaySyncAreRecognized() = runTest {
        val server = Server()
        val a = Phone(1, server)
        try {
            a.db.seedTestAccounts()
            val id = a.add()
            a.dao.acknowledge(a.dao.pendingChanges().single().id)
            val row = RemoteRow("00000000-0000-4000-8000-000000000001", 1, false, a.dao.byId(id)!!.syncContent(), ownTransactionId = id)
            a.ledger.receive(0, listOf(row), 1, true)
            assertTrue(a.items().isEmpty())
            assertFalse(a.ledger.awaitsApproval())
            a.edit(id, 2_000)
            assertEquals(1, a.ledger.outgoing(100) { _, _ -> false }.single().baseRevision)
        } finally { a.db.close() }
    }

    @Test fun likelyDuplicateIsOnlyFlagged() = phones { a, b, _ ->
        a.add(title = "[TEST] Jollibee"); a.sync(); b.add(title = "[TEST] Lunch out"); b.sync()
        assertEquals("[TEST] Lunch out", b.items().single().possibleDuplicate)
        assertEquals(1, b.dao.all().size)
    }

    @Test fun oneSplitLineCannotDeleteTheRest() = phones { a, b, _ ->
        shared(a, b)
        val id = b.dao.all().single().id
        b.repository.allocate(listOf(b.repository.byId(id)!!), listOf(SplitLine(600, "Other", null, "", id), SplitLine(400, "Food", null, "")))
        b.sync()
        a.sync()
        a.ledger.accept(a.items().filter { it.kind == SyncReviewKind.NEW }, 1)
        a.ledger.useTheirs(a.items().single())
        a.repository.delete(a.dao.all().first().id); a.sync(); b.sync()
        val before = b.dao.all()
        assertFailsWith<IllegalArgumentException> { b.ledger.useTheirs(b.items().first { it.kind == SyncReviewKind.DELETED }) }
        assertEquals(before, b.dao.all())
    }

    @Test fun rowMovedBackToReviewIsNotAddedTwice() = phones { a, b, _ ->
        val (mine, theirs) = shared(a, b)
        b.edit(theirs, 2_000)
        a.dao.saveLocally(a.dao.byId(mine)!!.copy(status = "NEEDS_REVIEW")); a.sync()
        b.sync(); b.ledger.keepMine(b.items().single()); b.sync(); a.sync()
        assertFailsWith<IllegalArgumentException> { a.ledger.accept(a.items(), 1) }
        assertEquals(1, a.dao.all().size)
        a.dao.saveLocally(a.dao.byId(mine)!!.copy(status = "CONFIRMED"))
        a.ledger.useTheirs(a.items().single()); a.sync(); b.sync()
        assertEquals(2_000, a.dao.all().single().amountMinor)
        assertTrue(a.items().isEmpty() && b.items().isEmpty() && a.dao.pendingChanges().isEmpty())
    }

    @Test fun categoryCaseAndServerTrimmingAreNotDifferences() = phones { a, _, server ->
        val content = SyncContent("[TEST] Lunch", 1_000, "PHP", TransactionType.EXPENSE, "OTHER", 1_790_000_000_000, 0)
        server.put("00000000-0000-4000-8000-000000000001", content); a.sync()
        a.ledger.accept(a.items(), 1); a.sync()
        assertEquals(1, server.head)
        assertTrue(a.dao.pendingChanges().isEmpty())
        assertTrue(content.copy(title = "[TEST] Lunch\uFEFF").sameAs(content))
    }

    @Test fun olderPairingKeepsIgnoredTransactionsWhenPairedAgain() = phones { a, b, _ ->
        b.db.syncDao().saveState(b.db.syncDao().state().copy(serverId = null)) // Paired before two-way sync existed.
        b.ledger.connected("server")
        a.add(); a.sync(); b.sync(); b.ledger.discard(b.items())
        b.ledger.endPairing(); b.pair(); b.sync()
        assertTrue(b.items().isEmpty())
    }

    @Test fun takingARenamedSplitKeepsTheAccountMoveOfEveryLine() = phones { a, b, _ ->
        shared(a, b)
        val id = b.dao.all().single().id
        b.repository.allocate(listOf(b.repository.byId(id)!!), listOf(SplitLine(600, "Other", null, "", id), SplitLine(400, "Food", null, "")))
        b.sync(); a.sync()
        a.ledger.accept(a.items().filter { it.kind == SyncReviewKind.NEW }, 1)
        a.ledger.useTheirs(a.items().single())
        a.sync(); b.sync()
        b.dao.saveLocally(b.dao.byId(id)!!.copy(accountId = 3))
        a.dao.all().forEach { a.dao.saveLocally(a.dao.byId(it.id)!!.copy(title = "[TEST] Renamed")) }; a.sync(); b.download()
        b.ledger.useTheirs(b.items().first())
        assertEquals(listOf("GCash", "GCash"), b.ledger.outgoing(100, accountNames = true) { _, _ -> false }.map { it.accounts?.account })
        b.sync(); a.sync()
        assertTrue(listOf(a, b).all { it.items().isEmpty() && it.dao.pendingChanges().isEmpty() })
    }

    @Test fun acceptingADeletionKeepsTheAccountMoveOfAnotherRow() = phones { a, b, _ ->
        val (kept, copy) = shared(a, b)
        val gone = a.add(500, "[TEST] Snack"); a.sync(); b.sync()
        b.ledger.accept(b.items(), 1); b.sync()
        a.edit(kept, 700); a.repository.delete(gone); a.sync(); b.sync()
        b.dao.saveLocally(b.dao.byId(copy)!!.copy(amountMinor = 700, accountId = 3))
        b.ledger.useTheirs(b.items().single { it.kind == SyncReviewKind.DELETED })
        assertEquals(listOf("GCash"), b.ledger.outgoing(100, accountNames = true) { _, _ -> false }.map { it.accounts?.account })
        b.sync(); a.sync()
        assertTrue(listOf(a, b).all { it.items().isEmpty() && it.dao.pendingChanges().isEmpty() })
    }

    @Test fun oneSplitLineCannotRenameTheRest() = phones { a, b, _ ->
        shared(a, b)
        val id = b.dao.all().single().id
        b.repository.allocate(listOf(b.repository.byId(id)!!), listOf(SplitLine(600, "Other", null, "", id), SplitLine(400, "Food", null, "")))
        b.sync(); a.sync()
        a.ledger.accept(a.items().filter { it.kind == SyncReviewKind.NEW }, 1)
        a.ledger.useTheirs(a.items().single())
        val (first, second) = a.dao.all().sortedBy { it.id }
        a.dao.saveLocally(first.copy(title = "[TEST] Renamed")); a.sync(); b.sync()
        val before = b.dao.all()
        assertFailsWith<IllegalArgumentException> { b.ledger.useTheirs(b.items().single()) }
        assertEquals(before, b.dao.all())
        assertTrue(b.dao.pendingChanges().isEmpty())
        a.dao.saveLocally(second.copy(title = "[TEST] Renamed")); a.sync(); b.sync()
        b.ledger.useTheirs(b.items().first())
        assertEquals(setOf("[TEST] Renamed"), b.dao.all().map { it.title }.toSet())
        assertTrue(b.items().isEmpty() && b.dao.pendingChanges().isEmpty())
    }
}
