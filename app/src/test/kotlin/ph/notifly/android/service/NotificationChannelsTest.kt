package ph.notifly.android.service

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.NotificationChannel
import android.app.PendingIntent
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class NotificationChannelsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Test fun allTypesHaveIndependentChannelsAndExistingDueIdIsPreserved() {
        createNotificationChannels(context)
        assertEquals(5, manager.notificationChannels.size)
        assertEquals("reminders_v2", NotificationChannelType.DUE.id)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(NotificationChannelType.DUE.id).importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(NotificationChannelType.REVIEW.id).importance)
        createNotificationChannels(context)
        assertEquals(5, manager.notificationChannels.size)
    }

    @Test fun postingUsesChosenChannelPrivatePublicVersionAndCorrectRoute() {
        NotificationChannelType.entries.forEach { channel ->
            assertTrue(BillReminderService.postReminder(context, 5, "Private title", "Private detail", "Generic public text", "settings", channel))
            val active = manager.activeNotifications.single { it.notification.channelId == channel.id }
            val notification = active.notification
            assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
            assertEquals("Generic public text", notification.publicVersion.extras.getString(Notification.EXTRA_TITLE))
            assertNull(notification.publicVersion.extras.getString(Notification.EXTRA_TEXT))
            val intent = shadowOf(notification.contentIntent).savedIntent
            assertEquals("settings", intent.getStringExtra(ph.notifly.android.MainActivity.EXTRA_ROUTE))
            assertTrue(shadowOf(notification.contentIntent).flags and PendingIntent.FLAG_IMMUTABLE != 0)
        }
        assertEquals(5, manager.activeNotifications.size)
    }

    @Test fun blockedAppDoesNotPostOrClaimTestSuccess() {
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(BillReminderService.sendTestReminder(context))
        assertFalse(BillReminderService.postReminder(context, 5, "Title", "Detail", "Generic", "settings", NotificationChannelType.REVIEW))
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun blockedReviewChannelStaysBlockedAndDoesNotBlockOtherTypes() {
        createNotificationChannels(context)
        manager.createNotificationChannel(NotificationChannel(NotificationChannelType.REVIEW.id, "Review reminders", NotificationManager.IMPORTANCE_NONE))
        assertFalse(BillReminderService.postReminder(context, 5, "Review", "Detail", "Generic", "settings", NotificationChannelType.REVIEW))
        assertTrue(BillReminderService.postReminder(context, 5, "Budget", "Detail", "Generic", "budgets", NotificationChannelType.BUDGET))
        assertEquals(NotificationManager.IMPORTANCE_NONE, manager.getNotificationChannel(NotificationChannelType.REVIEW.id).importance)
        assertEquals(1, manager.activeNotifications.size)
    }
}
