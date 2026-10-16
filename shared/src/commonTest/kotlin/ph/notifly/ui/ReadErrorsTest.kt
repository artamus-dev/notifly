package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import ph.notifly.domain.repository.TransactionRepository
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ReadErrorsTest {
    @Test fun aFailedObservationKeepsTheLastDataThenRecoversOnRetry() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions()
        val before = demo.observeAll().first().size
        var subscriptions = 0
        val flaky = object : TransactionRepository by demo {
            override fun observeAll() = flow {
                subscriptions++
                emit(demo.observeAll().first())
                if (subscriptions == 1) throw IllegalStateException("database closed")
                emitAll(demo.observeAll())
            }
        }
        val model = TransactionsModel(flaky, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        try {
            val collector = launch { model.state.collect {} }
            runCurrent()
            assertEquals(ReadState(failed = true, loaded = true), model.readState.value)
            assertEquals(before, model.state.value.rows.size, "the last good rows stay on screen")

            demo.upsert(demo.byId(2)!!.copy(id = 0, title = "[TEST] after the failure"))
            model.retryRead()
            runCurrent()
            assertEquals(ReadState(failed = false, loaded = true), model.readState.value)
            assertEquals(2, subscriptions)
            assertEquals(before + 1, model.state.value.rows.size)
            collector.cancel()
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun failingBeforeAnyDataIsNotAnEmptyLedger() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions()
        val broken = object : TransactionRepository by demo {
            override fun observeAll() = flow<List<ph.notifly.domain.model.Transaction>> { throw IllegalStateException("disk error") }
        }
        val empty = object : TransactionRepository by demo {
            override fun observeAll() = flowOf(emptyList<ph.notifly.domain.model.Transaction>())
        }
        val failing = TransactionsModel(broken, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val legitimatelyEmpty = TransactionsModel(empty, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        try {
            val collectors = listOf(launch { failing.state.collect {} }, launch { legitimatelyEmpty.state.collect {} })
            runCurrent()
            assertEquals(ReadState(failed = true, loaded = false), failing.readState.value)
            assertEquals(ReadState(failed = false, loaded = true), legitimatelyEmpty.readState.value)
            assertTrue(legitimatelyEmpty.state.value.rows.isEmpty())
            collectors.forEach { it.cancel() }
        } finally { failing.viewModelScope.cancel(); legitimatelyEmpty.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun cancellingTheModelIsNotAReadFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val demo = DemoTransactions()
        val model = TransactionsModel(demo, DemoLedger(demo), computeDispatcher = StandardTestDispatcher(testScheduler))
        val collector = launch { model.state.collect {} }
        runCurrent()
        model.viewModelScope.cancel()
        runCurrent()
        assertFalse(model.readState.value.failed)
        collector.cancel()
        runCurrent()
        Dispatchers.resetMain()
    }
}
