package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.*
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BugReportModelTest {
    @Test fun validatesRetainsFailedDraftAndPreventsDuplicateSubmissions() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val result = CompletableDeferred<Boolean>()
        val reports = mutableListOf<String>()
        val reporter = object : ErrorReporter {
            override fun report(throwable: Throwable, site: ErrorSite) = Unit
            override suspend fun reportBug(comments: String): Boolean {
                reports += comments
                return result.await()
            }
        }
        val saved = SavedStateHandle()
        val model = BugReportModel(reporter, saved)
        try {
            model.edit("   ")
            model.submit()
            runCurrent()
            assertEquals(BugReportError.DESCRIPTION, model.error)
            assertTrue(reports.isEmpty())
            model.edit(" [TEST] Cannot open Settings ")
            model.edit("x".repeat(4097))
            assertEquals(" [TEST] Cannot open Settings ", model.description)
            model.submit()
            model.submit()
            runCurrent()
            assertTrue(model.submitting)
            assertEquals(listOf("[TEST] Cannot open Settings"), reports)
            result.complete(false)
            runCurrent()
            assertFalse(model.submitting)
            assertEquals(BugReportError.DELIVERY, model.error)
            assertEquals(model.description, BugReportModel(reporter, saved).description)
            assertFalse(model.submitted)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun successClearsDraftAndDoesNotResendAfterRestoration() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        var reports = 0
        val reporter = object : ErrorReporter {
            override fun report(throwable: Throwable, site: ErrorSite) = Unit
            override suspend fun reportBug(comments: String): Boolean { reports++; return true }
        }
        val saved = SavedStateHandle()
        val model = BugReportModel(reporter, saved)
        try {
            model.edit("[TEST] A reproducible issue")
            model.submit()
            runCurrent()
            assertTrue(model.submitted)
            assertEquals("", model.description)
            val restored = BugReportModel(reporter, saved)
            restored.submit()
            runCurrent()
            assertTrue(restored.submitted)
            assertEquals(1, reports)
            restored.viewModelScope.cancel()
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun onlyUnsentTextCountsAsUnsaved() {
        val model = BugReportModel(ErrorReporter.None, SavedStateHandle())
        assertFalse(model.dirty)
        model.edit("[TEST] crash")
        assertTrue(model.dirty)
        model.edit("")
        assertFalse(model.dirty)
    }
}
