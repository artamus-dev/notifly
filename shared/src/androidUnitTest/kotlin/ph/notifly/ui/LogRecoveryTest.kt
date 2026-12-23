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
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.repository.CaptureRepository
import kotlin.test.*
import kotlin.time.Duration.Companion.days

@OptIn(ExperimentalCoroutinesApi::class)
class LogRecoveryTest {
    @Test fun shorterRetentionAsksOnlyWhenItWouldDeleteEntriesNow() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val preferences = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
        })
        val captures = DemoCaptures()
        val model = LogModel(captures, preferences, UnconfinedTestDispatcher(testScheduler))
        try {
            captures.record(RawCapture(0, "[TEST] app", kotlin.time.Clock.System.now() - 10.days, null, CaptureResult.UNRECOGNIZED, reason = "[TEST]"))
            val asked = mutableListOf<Int>()
            model.keepFor(14) { asked += it }.join()
            assertEquals(14, preferences.logRetentionDays.first())
            model.keepFor(7) { asked += it }.join()
            assertEquals(listOf(1), asked)
            assertEquals(14, preferences.logRetentionDays.first())
            model.applyRetention(7).join()
            assertEquals(7, preferences.logRetentionDays.first())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun failedLogReadCanRetryAndRetainsVisibleRowsAfterARefreshFailure() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val store = object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
        }
        val failure = MutableStateFlow(true)
        val rows = listOf(RawCapture(1, "[TEST] app", kotlin.time.Clock.System.now(), null, CaptureResult.UNRECOGNIZED, reason = "[TEST] not recognized"))
        val captures = object : CaptureRepository by DemoCaptures() {
            override fun observeLog(filter: CaptureResult?) = failure.map { failed ->
                check(!failed) { "[TEST] log read failed" }
                rows
            }
        }
        val model = LogModel(captures, AppPreferences(store), StandardTestDispatcher(testScheduler))
        val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            runCurrent()
            assertEquals(ReadState(failed = true), model.readState.value)
            failure.value = false
            model.retryRead()
            runCurrent()
            assertEquals(rows, model.state.value.captures)
            failure.value = true
            runCurrent()
            assertEquals(ReadState(failed = true, loaded = true), model.readState.value)
            assertEquals(rows, model.state.value.captures)
            failure.value = false
            model.retryRead()
            runCurrent()
            assertEquals(ReadState(loaded = true), model.readState.value)
        } finally {
            collect.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }
}
