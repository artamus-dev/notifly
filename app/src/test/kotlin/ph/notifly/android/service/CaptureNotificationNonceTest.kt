package ph.notifly.android.service

import android.app.Application
import android.app.Notification
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class CaptureNotificationNonceTest {
    @Test fun renderedActionsAndPublicContentFollowPrivacyAndConfirmationState() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val row = ph.notifly.domain.model.Transaction(id = 4, title = "Example merchant", amountMinor = 12345,
            type = ph.notifly.domain.model.TransactionType.EXPENSE,
            status = ph.notifly.domain.model.TransactionStatus.NEEDS_REVIEW, category = "Other",
            occurredAt = kotlin.time.Instant.fromEpochMilliseconds(0), sourceApp = "test.bank", captureId = 7, accountId = 2)
        fun render(hidden: Boolean, pin: Boolean, undo: Boolean) =
            CaptureNotifications.render(context, 7, row, hidden, pin, "Example bank", undo, "generation")
        val normal = render(false, false, false)
        assertEquals(listOf("Confirm", "Edit"), normal.actions.map { it.title.toString() })
        assertEquals("Example merchant", normal.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(normal.extras.getString(Notification.EXTRA_TEXT)!!.contains("123.45"))
        assertEquals("Notifly has an update", normal.publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertNull(normal.publicVersion.extras.getString(Notification.EXTRA_TEXT))
        val hidden = render(true, false, false)
        assertEquals(listOf("Open review"), hidden.actions.map { it.title.toString() })
        assertFalse(hidden.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("123.45"))
        assertEquals("Transaction needs review", hidden.extras.getString(Notification.EXTRA_TITLE))
        val locked = render(false, true, false)
        assertTrue(CaptureNotifications.needsRedaction(normal, hidden = false, pin = true))
        assertFalse(CaptureNotifications.needsRedaction(locked, hidden = false, pin = true))
        assertTrue(CaptureNotifications.needsRedaction(locked, hidden = true, pin = true))
        assertFalse(CaptureNotifications.needsRedaction(hidden, hidden = true, pin = false))
        assertEquals(listOf("Confirm", "Edit"), locked.actions.map { it.title.toString() })
        assertEquals("Transaction needs review", locked.extras.getString(Notification.EXTRA_TITLE))
        assertFalse(locked.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("123.45"))
        assertEquals(listOf("Undo"), render(false, false, true).actions.map { it.title.toString() })
    }

    @Test fun dismissalAndReplacementInvalidateOnlyTheirOwnGeneration() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        CaptureNotifications.invalidateAll(context)
        val first = CaptureNotifications.nextNonce(context, 7)
        val second = CaptureNotifications.nextNonce(context, 7)
        assertNotEquals(first, second)
        assertFalse(CaptureNotifications.invalidate(context, 7, first))
        assertTrue(CaptureNotifications.invalidate(context, 7, second))
        assertFalse(CaptureNotifications.invalidate(context, 7, second))
        val third = CaptureNotifications.nextNonce(context, 7)
        CaptureNotifications.invalidateAll(context)
        assertFalse(CaptureNotifications.invalidate(context, 7, third))
    }
}
