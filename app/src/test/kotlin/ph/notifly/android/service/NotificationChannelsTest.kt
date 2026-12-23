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
import ph.notifly.domain.model.NotificationSettings
import ph.notifly.ui.RoutineNotificationKind
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class NotificationChannelsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Test fun allTypesHaveIndependentChannelsAndExistingDueIdIsPreserved() {
        createNotificationChannels(context)
        assertEquals(8, manager.notificationChannels.size)
        assertEquals("reminders_v2", NotificationChannelType.DUE.id)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(NotificationChannelType.DUE.id).importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(NotificationChannelType.REVIEW.id).importance)
        createNotificationChannels(context)
        assertEquals(8, manager.notificationChannels.size)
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
        assertEquals(8, manager.activeNotifications.size)
    }

    @Test fun turningOffOneReviewTypeKeepsTheOtherPosted() {
        fun post() = listOf(RoutineNotificationKind.REVIEW, RoutineNotificationKind.LOG_EXPIRY).forEach {
            assertTrue(BillReminderService.postReminder(context, BillReminderService.notificationIdFor(it), "[TEST] $it", "Detail", "Generic", "log",
                NotificationChannelType.REVIEW))
        }
        fun titles() = manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TITLE) }
        post()
        BillReminderService.cancelDisabledReviewReminders(context, NotificationSettings(reviewReminders = true))
        assertEquals(listOf<String?>("[TEST] REVIEW"), titles())
        post()
        BillReminderService.cancelDisabledReviewReminders(context, NotificationSettings(logExpiryReminders = true))
        assertEquals(listOf<String?>("[TEST] LOG_EXPIRY"), titles())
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

    @Test fun goalReminderIsPrivateAndLockDropsTheDirectAction() {
        val goal = ph.notifly.domain.model.Goal(id = 3, name = "Japan trip", targetMinor = 15_000_000,
            plan = ph.notifly.domain.model.GoalPlan.BY_DATE, deadline = kotlinx.datetime.LocalDate(2027, 6, 1),
            createdAt = kotlin.time.Instant.fromEpochMilliseconds(0), startedOn = kotlinx.datetime.LocalDate(2026, 10, 1))
        val day = kotlinx.datetime.LocalDate(2026, 10, 30)
        fun posted() = manager.activeNotifications.single { it.notification.channelId == NotificationChannelType.GOAL.id }.notification

        assertTrue(postGoalReminder(context, goal, 250_000, day, quiet = false, locked = false))
        assertEquals(Notification.VISIBILITY_PRIVATE, posted().visibility)
        assertEquals("Goal reminder", posted().publicVersion.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(listOf("Set aside ₱2,500.00", "Skip"), posted().actions.map { it.title.toString() })

        assertTrue(postGoalReminder(context, goal, 250_000, day, quiet = true, locked = true))
        assertNull(posted().actions)
        assertFalse(posted().extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("2,500"))
    }
}
