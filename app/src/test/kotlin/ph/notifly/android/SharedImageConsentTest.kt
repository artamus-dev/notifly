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
        val model = LaunchViewModel(androidx.lifecycle.SavedStateHandle())
        val request = PendingImageShare(Uri.parse("content://com.example.test/image"), null)
        assertTrue(model.offerShare(request))
        assertNull(model.approveShare(unlocked = false))
        assertEquals(request, model.pendingShare.value)
        assertFalse(model.importing.value)
        assertFalse(model.offerShare(request))
        assertEquals(request, model.approveShare(unlocked = true))
        assertTrue(model.importing.value)
        assertNull(model.pendingShare.value)
        assertFalse(model.offerShare(request))
        assertNull(model.approveShare(unlocked = true))
    }
}
