package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.SavedLedgerView
import ph.notifly.data.transfer.TransactionCsv
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TagsTest {
    private val day = Instant.parse("2026-10-05T04:00:00Z")
    private fun row(title: String = "[TEST] purchase", amount: Long = 500, status: TransactionStatus = TransactionStatus.CONFIRMED) =
        Transaction(title = title, amountMinor = amount, type = TransactionType.EXPENSE, status = status, category = "Other",
            occurredAt = day, sourceApp = null, captureId = null, accountId = 1)
    private fun harness() = LedgerHarness(Room.inMemoryDatabaseBuilder<AppDatabase>(ApplicationProvider.getApplicationContext())
        .setDriver(AndroidSQLiteDriver()).build())

    @Test fun taggingNeverChangesTheTransactionOrItsSync() = runTest {
        val h = harness()
        try {
            h.seed()
            val repo = h.transactions
            val id = repo.upsert(row().copy(todoId = null))
            val before = h.db.transactionDao().byId(id)!!
            val queued = h.db.transactionDao().pendingChanges().size
            val trip = repo.createTag(" [TEST] Trip ")
            assertEquals("[TEST] Trip", repo.observeTags().first().single().name)
            assertFailsWith<IllegalArgumentException> { repo.createTag("[test] trip") }
            assertFailsWith<IllegalArgumentException> { repo.createTag("[TEST] a|b") }
            assertFailsWith<IllegalArgumentException> { repo.createTag("   ") }
            assertFailsWith<IllegalArgumentException> { repo.createTag("x".repeat(MAX_TAG_NAME + 1)) }
            val work = repo.createTag("[TEST] Work")
            repo.setTransactionTags(id, setOf(trip, work))
            assertEquals(before, h.db.transactionDao().byId(id))
            assertEquals(queued, h.db.transactionDao().pendingChanges().size)
            assertEquals(mapOf(id to setOf(trip, work)), repo.observeTransactionTags().first())
            // Editing the row keeps its tags.
            repo.upsert(repo.byId(id)!!.copy(title = "[TEST] edited"))
            assertEquals(setOf(trip, work), repo.observeTransactionTags().first()[id])
            assertFailsWith<IllegalArgumentException> { repo.renameTag(work, "[TEST] TRIP") }
            repo.renameTag(work, "[TEST] Office")
            assertEquals(listOf("[TEST] Office", "[TEST] Trip"), repo.observeTags().first().map { it.name })
            repo.deleteTag(trip)
            assertEquals(mapOf(id to setOf(work)), repo.observeTransactionTags().first())
            assertEquals("[TEST] edited", repo.byId(id)!!.title)
            assertFailsWith<IllegalArgumentException> { repo.setTransactionTags(id, setOf(trip)) }
        } finally { h.close() }
    }

    @Test fun deleteUndoRestoresTagsAndSkipsDeletedOnes() = runTest {
        val h = harness()
        try {
            h.seed()
            val repo = h.transactions
            val id = repo.upsert(row())
            val tag = repo.createTag("[TEST] Trip")
            repo.setTransactionTags(id, setOf(tag))
            val undo = repo.atomically { repo.deleteRecoverably(listOf(repo.byId(id)!!)) }
            assertTrue(repo.observeTransactionTags().first().isEmpty())
            undo()
            assertEquals(mapOf(id to setOf(tag)), repo.observeTransactionTags().first())
            val again = repo.atomically { repo.deleteRecoverably(listOf(repo.byId(id)!!)) }
            repo.deleteTag(tag)
            again()
            assertNotNull(repo.byId(id))
            assertTrue(repo.observeTransactionTags().first().isEmpty())
        } finally { h.close() }
    }

    @Test fun resolvingDuplicatesMovesTagsToTheKeptTransaction() = runTest {
        val h = harness()
        try {
            h.seed()
            val repo = h.transactions
            val ref = listOf(ph.notifly.domain.model.NotificationIdentifier(ph.notifly.domain.model.IdentifierType.REFERENCE, "TEST/TAG"))
            val ids = (1..2).map { repo.upsert(row(status = TransactionStatus.NEEDS_REVIEW).copy(identifiers = ref)) }
            val tag = repo.createTag("[TEST] Trip")
            repo.setTransactionTags(ids.first(), setOf(tag))
            assertEquals(ids.last(), repo.resolveDuplicates(ids.last(), ids.toSet()))
            assertEquals(mapOf(ids.last() to setOf(tag)), repo.observeTransactionTags().first())
        } finally { h.close() }
    }

    @Test fun bulkTaggingCreatesFiltersAndUndoes() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val h = harness()
        val model = TransactionsModel(h.transactions, h.ledger, zone = TimeZone.UTC)
        try {
            h.seed()
            val ids = listOf(row("[TEST] hotel"), row("[TEST] taxi", status = TransactionStatus.NEEDS_REVIEW), row("[TEST] groceries"))
                .map { h.transactions.upsert(it) }
            val rows = ids.take(2).map { h.transactions.byId(it)!! }
            val events = mutableListOf<UiEvent.Message>()
            val collector = launch(UnconfinedTestDispatcher()) { model.events.collect { events += it as UiEvent.Message } }
            val stateCollector = launch(UnconfinedTestDispatcher()) { model.state.collect {} }
            model.changeTag(rows, "[TEST] Trip", attach = true).join()
            val tag = h.transactions.observeTags().first().single()
            assertEquals("Tagged 2 transactions “[TEST] Trip”", events.last().text)
            assertEquals(TransactionStatus.NEEDS_REVIEW, h.transactions.byId(ids[1])!!.status)
            model.filter(TransactionFilters(tagIds = setOf(tag.id)))
            val filtered = withContext(Dispatchers.Default) { withTimeout(15_000) { model.state.first { it.filters.tagIds.isNotEmpty() && it.tagNames.isNotEmpty() } } }
            assertEquals(ids.take(2).toSet(), filtered.rows.map { it.id }.toSet())
            model.changeTag(rows, "[test] trip", attach = true).join()
            assertEquals("Selected transactions already have “[TEST] Trip”", events.last().text)
            model.changeTag(rows.take(1), "[TEST] Trip", attach = false).join()
            assertEquals(mapOf(ids[1] to setOf(tag.id)), h.transactions.observeTransactionTags().first())
            events.last().onUndo!!()
            assertEquals(setOf(ids[0], ids[1]), h.transactions.observeTransactionTags().first().keys)
            collector.cancel(); stateCollector.cancel()
        } finally { model.viewModelScope.cancel(); h.close(); Dispatchers.resetMain() }
    }

    @Test fun csvCarriesTagsAndImportReusesThemIgnoringCase() = runTest {
        val h = harness()
        try {
            h.seed()
            val repo = h.transactions
            val existing = repo.createTag("[TEST] Trip")
            val rows = listOf(row("[TEST] hotel").copy(id = 1), row("[TEST] taxi").copy(id = 2))
            val csv = TransactionCsv.encode(rows, tags = mapOf(1L to listOf("[TEST] trip", "=[TEST] Work")))
            assertTrue(csv.lines().first().endsWith(",fee_minor,tags"))
            val entries = TransactionCsv.decodeEntries(csv)
            assertEquals(listOf(listOf("=[TEST] Work", "[TEST] trip"), emptyList()), entries.map { it.tags })
            val outcome = repo.importBatch(entries.map { it.transaction.copy(accountId = 1) }, tags = entries.map { it.tags })
            assertEquals(2, outcome.inserted)
            val tags = repo.observeTags().first()
            assertEquals(listOf("=[TEST] Work", "[TEST] Trip"), tags.map { it.name })
            val links = repo.observeTransactionTags().first()
            assertEquals(1, links.size)
            assertEquals(tags.map { it.id }.toSet(), links.values.single())
            assertTrue(existing in links.values.single())
            // A v3 file still imports, without tags.
            val v3 = csv.lines().joinToString("\n") { it.substringBeforeLast(',') }
            assertTrue(TransactionCsv.decodeEntries(v3).all { it.tags.isEmpty() })
            val tooLong = csv.replace("=[TEST] Work", "x".repeat(MAX_TAG_NAME + 1))
            assertEquals("Invalid transaction at CSV row 2. Check its fields and try again.",
                assertFailsWith<IllegalArgumentException> { TransactionCsv.decodeEntries(tooLong) }.message)
        } finally { h.close() }
    }

    @Test fun savedViewsKeepTagsAndStillReadOlderViews() = runTest {
        val key = stringPreferencesKey("saved_ledger_views")
        val store = object : DataStore<Preferences> {
            val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        }
        val prefs = AppPreferences(store)
        prefs.saveLedgerView(SavedLedgerView("1", "[TEST] Trip", tagIds = setOf(3L, 4L)))
        assertEquals(setOf(3L, 4L), prefs.savedLedgerViews.first().single().tagIds)
        val legacy = store.state.value[key]!!.substringBeforeLast(':')
        store.updateData { it.toMutablePreferences().apply { this[key] = legacy } }
        assertEquals(SavedLedgerView("1", "[TEST] Trip"), prefs.savedLedgerViews.first().single())
        val view = TransactionFilters(tagIds = setOf(9L)).toSavedView("2", "Gone", "", LocalDate(2026, 10, 5))
        assertEquals(1, view.unmatchedChoices(TransactionsState(tagNames = mapOf(1L to "[TEST] Trip"))))
        assertEquals(setOf(9L), view.toFilters(LocalDate(2026, 10, 5), false).tagIds)
    }

    @Test fun spendingByTagCountsConfirmedSpendingUnderEachTag() {
        val zone = TimeZone.UTC
        val trip = Tag(1, "[TEST] Trip"); val work = Tag(2, "[TEST] Work"); val idle = Tag(3, "[TEST] Idle")
        val rows = listOf(
            row().copy(id = 1, amountMinor = 1_000),
            row().copy(id = 2, amountMinor = 250, status = TransactionStatus.NEEDS_REVIEW),
            row().copy(id = 3, type = TransactionType.TRANSFER, amountMinor = 9_000, feeMinor = 15, toAccountId = 2),
            row().copy(id = 4, type = TransactionType.INCOME, amountMinor = 7_000),
            row().copy(id = 5, amountMinor = 300, occurredAt = Instant.parse("2026-09-01T04:00:00Z")),
        )
        val links = mapOf(1L to setOf(1L, 2L), 2L to setOf(1L), 3L to setOf(2L), 4L to setOf(1L), 5L to setOf(1L))
        val result = tagSpending(rows, listOf(trip, work, idle), links, LocalDate(2026, 10, 1), LocalDate(2026, 10, 31), zone)
        assertEquals(listOf(TagSpend(work, 1_015), TagSpend(trip, 1_000)), result)
    }

    @Test fun ledgerLinksOpenATagForTheCardsDates() {
        assertEquals(TransactionFilters(tagIds = setOf(5L), dates = LocalDate(2026, 10, 1)..LocalDate(2026, 10, 31)),
            ledgerLinkFilters("tag:5:2026-10-01:2026-10-31"))
        assertEquals(TransactionFilters(needsReview = true), ledgerLinkFilters("review"))
        assertEquals(TransactionFilters(), ledgerLinkFilters("tag:x:2026-10-01:2026-10-31"))
        assertEquals(TransactionFilters(), ledgerLinkFilters("tag:5:2026-10-31:2026-10-01"))
        assertEquals(TransactionFilters(), ledgerLinkFilters(null))
    }
}
