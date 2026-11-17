package ph.notifly.ui

import androidx.compose.material3.SnackbarHostState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class UndoSnackbarTest {
    @Test fun transientFailureOffersRetryAndRestoresOnce() = runTest {
        val snackbar = SnackbarHostState()
        var attempts = 0
        var restored = 0
        val event = UiEvent.Message("2 transactions deleted", onUndo = {
            if (++attempts == 1) error("temporary storage failure")
            restored++
        }, retryUndo = true)
        val job = launch { snackbar.showMessage(event) { fail("Bulk recovery must use its original closure") } }
        runCurrent()
        assertEquals("Undo", snackbar.currentSnackbarData?.visuals?.actionLabel)
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertEquals(1, attempts)
        assertEquals(0, restored)
        assertEquals("Retry", snackbar.currentSnackbarData?.visuals?.actionLabel)
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(2, attempts)
        assertEquals(1, restored)
        assertNull(snackbar.currentSnackbarData)
    }

    @Test fun dismissingRetryStopsRecovery() = runTest {
        val snackbar = SnackbarHostState()
        var attempts = 0
        val job = launch { snackbar.showMessage(UiEvent.Message("Deleted", onUndo = {
            attempts++
            error("temporary failure")
        }, retryUndo = true)) {} }
        runCurrent()
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertEquals("Retry", snackbar.currentSnackbarData?.visuals?.actionLabel)
        snackbar.currentSnackbarData!!.dismiss()
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(1, attempts)
    }

    @Test fun conflictsRemainExplicitAndDoNotOfferRetry() = runTest {
        val snackbar = SnackbarHostState()
        var attempts = 0
        val job = launch { snackbar.showMessage(UiEvent.Message("Deleted", onUndo = {
            attempts++
            throw IllegalArgumentException("Related data changed.")
        }, retryUndo = true)) {} }
        runCurrent()
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertEquals("Related data changed.", snackbar.currentSnackbarData?.visuals?.message)
        assertNull(snackbar.currentSnackbarData?.visuals?.actionLabel)
        snackbar.currentSnackbarData!!.dismiss()
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(1, attempts)
    }

    @Test fun cancellationPropagatesWithoutRetry() = runTest {
        val snackbar = SnackbarHostState()
        val job = async { snackbar.showMessage(UiEvent.Message("Deleted", onUndo = {
            throw CancellationException("cancel recovery")
        }, retryUndo = true)) {} }
        runCurrent()
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertFailsWith<CancellationException> { job.await() }
        assertNull(snackbar.currentSnackbarData)
    }

    @Test fun otherUndoActionsKeepTheirExistingFailureBehavior() = runTest {
        val snackbar = SnackbarHostState()
        var attempts = 0
        val job = launch { snackbar.showMessage(UiEvent.Message("Changed", onUndo = {
            attempts++
            error("failure")
        })) {} }
        runCurrent()
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertNull(snackbar.currentSnackbarData?.visuals?.actionLabel)
        snackbar.currentSnackbarData!!.dismiss()
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(1, attempts)
    }

    @Test fun otherValidationErrorsKeepTheGenericMessage() = runTest {
        val snackbar = SnackbarHostState()
        val job = launch { snackbar.showMessage(UiEvent.Message("Changed", onUndo = {
            throw IllegalArgumentException("Callback details")
        })) {} }
        runCurrent()
        snackbar.currentSnackbarData!!.performAction()
        runCurrent()
        assertEquals("Couldn't restore the transaction. Try again.", snackbar.currentSnackbarData?.visuals?.message)
        assertNull(snackbar.currentSnackbarData?.visuals?.actionLabel)
        snackbar.currentSnackbarData!!.dismiss()
        runCurrent()
        assertTrue(job.isCompleted)
    }
}
