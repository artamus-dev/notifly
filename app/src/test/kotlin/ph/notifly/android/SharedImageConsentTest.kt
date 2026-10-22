package ph.notifly.android

import android.net.Uri
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34], application = android.app.Application::class)
class SharedImageConsentTest {
    @Test fun aShareWaitsForUnlockAndExplicitApprovalAndCannotQueueAdditionalWork() {
        val savedState = androidx.lifecycle.SavedStateHandle()
        val model = LaunchViewModel(savedState)
        val request = PendingImageShare(Uri.parse("content://com.example.test/image"), "com.example.sender")
        assertTrue(model.offerShare(request))
        val restored = assertNotNull(LaunchViewModel(savedState).pendingShare.value)
        assertEquals(request.uri, restored.uri)
        assertEquals(request.sender, restored.sender)
        assertTrue(restored.restored)
        assertNull(model.approveShare(unlocked = false))
        assertEquals(request, model.pendingShare.value)
        assertFalse(model.importing.value)
        assertFalse(model.offerShare(request))
        assertEquals(request, model.approveShare(unlocked = true))
        assertTrue(model.importing.value)
        assertNull(model.pendingShare.value)
        assertNull(LaunchViewModel(savedState).pendingShare.value)
        assertFalse(model.offerShare(request))
        assertNull(model.approveShare(unlocked = true))
    }

    @Test fun cancellingShareClearsSavedRequestAndAllowsAnotherShare() {
        val savedState = androidx.lifecycle.SavedStateHandle()
        val model = LaunchViewModel(savedState)
        val request = PendingImageShare(Uri.parse("content://com.example.test/image"), "com.example.sender")
        assertTrue(model.offerShare(request))

        model.clearPendingShare()

        assertNull(model.pendingShare.value)
        val restored = LaunchViewModel(savedState)
        assertNull(restored.pendingShare.value)
        val nextRequest = request.copy(uri = Uri.parse("content://com.example.test/next"))
        assertTrue(restored.offerShare(nextRequest))
        assertEquals(nextRequest, restored.pendingShare.value)
    }
}
