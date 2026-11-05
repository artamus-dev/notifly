package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BulkBusyTest {
    @Test fun aSecondTapWhileABatchRunsDoesNothingAndFailureKeepsTheSelection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions()
        val review = (1..4).map { demo.upsert(demo.byId(2)!!.copy(id = 0, title = "[TEST] pending $it", status = TransactionStatus.NEEDS_REVIEW)) }
        var writes = 0
        var failOnThird = true
        val repository = object : TransactionRepository by demo {
            override suspend fun upsert(transaction: Transaction): Long {
                writes++
                if (failOnThird && writes == 3) throw IllegalStateException("storage failed")
                return demo.upsert(transaction)
            }
        }
        val model = TransactionsModel(repository, DemoLedger(demo))
        val events = mutableListOf<UiEvent>()
        val collector = launch { model.events.collect { events += it } }
        try {
            val rows = review.map { demo.byId(it)!! }
            var cleared = 0
            model.confirmAll(rows) { cleared++ }
            assertTrue(model.batchBusy.value)
            model.confirmAll(rows) { cleared++ }
            model.deleteAll(rows) { cleared++ }
            runCurrent()

            assertEquals(3, writes, "the duplicate taps must not start more writes")
            assertEquals(0, cleared, "a failed batch keeps the selection")
            assertFalse(model.batchBusy.value)
            assertEquals(1, events.size)
            assertEquals("Couldn't save or load data. Please try again.", (events.single() as UiEvent.Message).text)
            // Delete never ran: nothing was removed by the ignored tap.
            assertEquals(review.size, review.count { demo.byId(it) != null })

            failOnThird = false
            writes = 0
            model.confirmAll(rows) { cleared++ }
            runCurrent()
            assertEquals(1, cleared)
            assertTrue(review.all { demo.byId(it)!!.status == TransactionStatus.CONFIRMED })
            // This deliberately non-atomic fake kept the first two writes; only two rows still need confirmation.
            assertEquals("2 transactions confirmed", (events.last() as UiEvent.Message).text)
        } finally { collector.cancel(); model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }
}
