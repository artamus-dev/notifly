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

@OptIn(ExperimentalCoroutinesApi::class)
class LogRecoveryTest {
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
