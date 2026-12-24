package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@OptIn(ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)
class ConfirmFeelTest {
    private fun row(id: Long = 0, status: TransactionStatus = TransactionStatus.NEEDS_REVIEW, reference: String? = null) = Transaction(
        id = id, title = "[TEST] row", amountMinor = 100L, type = TransactionType.EXPENSE, status = status, category = "Other",
        occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = 1,
        identifiers = reference?.let { listOf(NotificationIdentifier(IdentifierType.REFERENCE, it)) })

    private fun preferences() = AppPreferences(object : DataStore<Preferences> {
        val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    })

    private class Harness(val scope: TestScope, val transactions: DemoTransactions, preferences: AppPreferences) {
        val time = TestTimeSource()
        private val dispatcher = StandardTestDispatcher(scope.testScheduler)
        // The demo ledger seeds a draft of its own.
        private val ledger = object : LedgerRepository by DemoLedger(transactions) {
            override fun observeDrafts() = flowOf(emptyList<CapturedDraft>())
        }
        val queue = TransactionsModel(transactions, ledger, initialFilters = TransactionFilters(needsReview = true),
            computeDispatcher = dispatcher)
        val home = HomeModel(transactions, DemoAllowList(), preferences, ledger,
            computeDispatcher = dispatcher, slipTime = time)
        val events = mutableListOf<UiEvent>()
        val confirmed get() = events.count { it == UiEvent.Confirmed }
        init {
            val collect = UnconfinedTestDispatcher(scope.testScheduler)
            scope.backgroundScope.launch(collect) { queue.events.collect { events += it } }
            scope.backgroundScope.launch(collect) { home.events.collect { events += it } }
            scope.backgroundScope.launch(collect) { queue.state.collect {} }
        }
        suspend fun byId(id: Long) = transactions.byId(id)!!
        val listed get() = queue.state.value.rows.associate { it.id to it.status }
    }

    private fun feelTest(vararg rows: Transaction, block: suspend TestScope.(Harness) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions(emptyList())
        rows.forEach { demo.upsert(it) }
        val h = Harness(this, demo, preferences())
        try {
            runCurrent()
            block(h)
        } finally { h.queue.viewModelScope.cancel(); h.home.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    private suspend fun Harness.ids() = transactions.observeAll().first().map { it.id }.sorted()

    @Test fun eachConfirmByThePersonIsAnnouncedOnce() = feelTest(row(), row(), row(), row(), row()) { h ->
        val (ring, recent, slip, first, second) = h.ids()
        h.queue.confirm(h.byId(ring)); runCurrent()
        assertEquals(1, h.confirmed)
        h.home.confirm(h.byId(recent)); runCurrent()
        assertEquals(2, h.confirmed)
        val shown = h.byId(slip)
        h.home.slip.show(shown)
        h.time += 1.seconds
        h.home.confirmSlip(shown); runCurrent()
        assertEquals(3, h.confirmed)
        h.queue.confirmAll(listOf(h.byId(first), h.byId(second))); runCurrent()
        assertEquals(4, h.confirmed, "Confirm all vibrates once, not once a row")
    }

    @Test fun aRefusedConfirmIsNeverAnnounced() = feelTest(row(reference = "[TEST] ref"), row(reference = "[TEST] ref"),
        row(status = TransactionStatus.CONFIRMED)) { h ->
        val (duplicate, _, done) = h.ids()
        h.queue.confirm(h.byId(duplicate)); runCurrent()
        assertTrue(h.events.any { it is UiEvent.Navigate })
        h.queue.confirm(row(id = 999)); runCurrent()
        h.home.confirm(row(id = 999)); runCurrent()
        h.queue.confirm(h.byId(done)); runCurrent()
        h.home.confirm(h.byId(done)); runCurrent()
        h.queue.confirmAll(listOf(h.byId(duplicate))); runCurrent()
        assertEquals(0, h.confirmed)
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.byId(duplicate).status)
    }

    @Test fun aConfirmedQueueRowStaysListedJustLongEnoughToShowItsTick() = feelTest(row(), row()) { h ->
        val (one, two) = h.ids()
        h.queue.confirm(h.byId(one)); runCurrent()
        assertEquals(TransactionStatus.CONFIRMED, h.byId(one).status, "The save is not delayed")
        assertTrue(h.events.any { it is UiEvent.Message && it.undoable }, "Undo is not held back")
        assertEquals(TransactionStatus.CONFIRMED, h.listed[one])
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.listed[two])
        advanceTimeBy(STAMP_HOLD + 1.milliseconds); runCurrent()
        assertEquals(setOf(two), h.listed.keys)
    }

    @Test fun aHeldRowShowsOnlyWhatIsStored() = feelTest(row(), row(reference = "[TEST] ref"), row(reference = "[TEST] ref")) { h ->
        val (one, duplicate, _) = h.ids()
        h.queue.confirm(h.byId(duplicate)); runCurrent()
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.listed[duplicate])
        h.queue.confirm(h.byId(one)); runCurrent()
        h.events.filterIsInstance<UiEvent.Message>().last().undo!!.let { h.transactions.upsert(it) }
        runCurrent()
        assertEquals(TransactionStatus.NEEDS_REVIEW, h.listed[one], "Undo while the row is held puts the ring back")
        advanceTimeBy(STAMP_HOLD + 1.milliseconds); runCurrent()
        assertEquals(3, h.listed.size)
    }

    @Test fun theSlipRowIsHeldForItsTickAndKeepsItsPlace() = feelTest(row(), row()) { h ->
        val order = slipOrder(h.queue.state.value)
        val shown = order[1]
        h.home.slip.pin(shown.id)
        h.home.slip.show(shown)
        h.time += 1.seconds
        h.queue.stamp(setOf(shown.id)) { h.home.confirmSlip(shown) }; runCurrent()
        val current = h.home.slip.current(slipOrder(h.queue.state.value))!!
        assertEquals(shown.id to TransactionStatus.CONFIRMED, current.id to current.status)
        advanceTimeBy(STAMP_HOLD + 1.milliseconds); runCurrent()
        assertEquals(order[0].id, h.home.slip.current(slipOrder(h.queue.state.value))!!.id)
    }

    @Test fun aCelebrationAndItsConfirmVibrateOnce() {
        val time = TestTimeSource()
        val buzz = ConfirmBuzz(time)
        var count = 0
        fun play(celebration: Boolean) = buzz.play(celebration) { count++ }
        play(false); time += 200.milliseconds; play(true)
        assertEquals(1, count)
        time += 2.seconds
        play(true); time += 200.milliseconds; play(false)
        assertEquals(2, count)
        // Each buzz stands in for one other only, so the next confirm is felt.
        play(false); play(false)
        assertEquals(4, count)
        time += 2.seconds
        play(false); time += 2.seconds; play(true)
        assertEquals(6, count)
    }

    @Test fun theQueueIsOnlyCalledCheckedWhenNothingWaitsAndNothingElseNarrowsIt() {
        val checked = TransactionsState(filters = TransactionFilters(needsReview = true), nothingToReview = true)
        assertTrue(checked.everyPingChecked(failed = false))
        assertTrue(checked.copy(filters = checked.filters.copy(hideRewards = true)).everyPingChecked(failed = false))
        assertFalse(checked.everyPingChecked(failed = true))
        assertFalse(TransactionsState().everyPingChecked(failed = false), "Still loading")
        assertFalse(checked.copy(filters = TransactionFilters()).everyPingChecked(failed = false))
        assertFalse(checked.copy(query = "rent").everyPingChecked(failed = false))
        assertFalse(checked.copy(filters = checked.filters.copy(types = setOf(TransactionType.INCOME))).everyPingChecked(failed = false))
        // A hidden reward still waits for review.
        assertFalse(checked.copy(nothingToReview = false).everyPingChecked(failed = false))
        assertFalse(checked.copy(rows = listOf(row(1))).everyPingChecked(failed = false))
    }

    @Test fun theModelKnowsWhenNothingIsLeftToReview() = feelTest(row(), row(status = TransactionStatus.CONFIRMED)) { h ->
        assertFalse(h.queue.state.value.nothingToReview)
        val pending = h.queue.state.value.rows.single()
        h.queue.confirm(pending); runCurrent()
        advanceTimeBy(STAMP_HOLD + 1.milliseconds); runCurrent()
        assertTrue(h.queue.state.value.everyPingChecked(h.queue.readState.value.failed))
    }

    @Test fun suggestingAccountsForDraftsReadsTheLedgerOnceHoweverManyWait() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            suspend fun reads(drafts: Int): Int {
                var reads = 0
                val history = listOf(row(1, TransactionStatus.CONFIRMED).copy(sourceApp = "[TEST] app"))
                val counted = object : List<Transaction> by history {
                    override fun iterator() = history.iterator().also { reads++ }
                }
                val demo = DemoTransactions(emptyList())
                val repository = object : TransactionRepository by demo {
                    override fun observeAll() = flowOf<List<Transaction>>(counted)
                }
                val waiting = List(drafts) { CapturedDraft(id = it + 1L, title = "[TEST] row", amountMinor = 100,
                    type = TransactionType.EXPENSE, inbound = false, occurredAt = Clock.System.now(), sourceApp = "[TEST] app") }
                val ledger = object : LedgerRepository by DemoLedger(demo) {
                    override fun observeDrafts() = flowOf(waiting)
                }
                val model = TransactionsModel(repository, ledger, initialFilters = TransactionFilters(needsReview = true),
                    computeDispatcher = StandardTestDispatcher(testScheduler))
                val collector = backgroundScope.launch { model.state.collect {} }
                runCurrent()
                assertEquals(drafts, model.state.value.accountSuggestions.size)
                assertEquals(listOf(1L), model.state.value.accountSuggestions[-1L])
                collector.cancel(); model.viewModelScope.cancel(); runCurrent()
                return reads
            }
            assertEquals(reads(1), reads(50))
        } finally { Dispatchers.resetMain() }
    }
}
