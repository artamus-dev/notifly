package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Test
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.FakeCaptureRepository
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class BillSourceTextTest {
    @Test fun reviewHidesTheSourceOnceItsBodyIsGone() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val captures = FakeCaptureRepository()
        val captureId = captures.record(RawCapture(sourceApp = "[TEST] Telco", capturedAt = Clock.System.now(),
            body = "[TEST] Bill due", result = CaptureResult.PARSED, reason = "[TEST]"))
        val demo = DemoBills()
        val bills = object : BillRepository by demo {
            override suspend fun byId(id: Long) = demo.byId(id)?.copy(captureId = captureId)
        }
        val model = BillEditorModel(bills, DemoLedger(DemoTransactions()), 5, captures = captures)
        try {
            runCurrent()
            assertTrue(model.state.value.reviewing)
            assertEquals("[TEST] Bill due", model.state.value.sourceText)
            model.edit(name = "[TEST] Edited")
            captures.redactBodies()
            runCurrent()
            assertNull(model.state.value.sourceText, "retention off hides the body")
            assertEquals("[TEST] Edited", model.state.value.name, "edits survive")
        } finally { model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }
}
