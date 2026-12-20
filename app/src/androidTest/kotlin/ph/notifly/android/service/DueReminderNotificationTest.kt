package ph.notifly.android.service

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.koin.core.context.GlobalContext
import ph.notifly.data.local.AppPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val SUMMARY_ID = -13

@RunWith(AndroidJUnit4::class)
class DueReminderNotificationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    private val preferences get() = GlobalContext.get().get<AppPreferences>()
    private var lead: Int? = null

    // The app removes due reminders while bill reminders are off, so the test turns them on first.
    @Before fun allowNotifications() = runBlocking {
        if (Build.VERSION.SDK_INT >= 33) InstrumentationRegistry.getInstrumentation().uiAutomation
            .grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        lead = preferences.billReminderDays.first()
        preferences.setBillReminderDays(3)
        Thread.sleep(1_000)
        clearTestNotifications()
    }

    // Only this test's IDs, so a real-data device keeps its own notifications.
    private fun clearTestNotifications() = (testIds + SUMMARY_ID).forEach { manager.cancel(it) }

    // Pass -e keepNotifications true to leave them posted for a shade screenshot.
    @After fun clear() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("keepNotifications") == "true") return@runBlocking
        clearTestNotifications()
        preferences.setBillReminderDays(lead)
    }

    private fun reminder(id: Long, days: Int, name: String) = DueReminder(DueKind.BILL, id, LocalDate(2026, 12, 20 + days),
        days.toLong(), false, 900_000 + id.toInt(), "[TEST] $name due ${if (days == 0) "today" else "in $days days"}",
        "Tap to mark it paid", "A bill is due", "bills")

    private val testIds = listOf(900_001, 900_002, 900_000 + 987_654)

    private fun active(): List<StatusBarNotification> =
        manager.activeNotifications.filter { it.tag == null && it.id in testIds + SUMMARY_ID }

    private fun waitFor(condition: () -> Boolean) {
        repeat(50) { if (condition()) return; Thread.sleep(100) }
        assertTrue("condition not met: ${active().map { it.id }}", condition())
    }

    @Test fun groupedRemindersOfferSnoozesAndSurviveASiblingSnooze() {
        val today = reminder(1, 0, "Water")
        val later = reminder(2, 3, "Internet")
        dueRemindersToPost(listOf(later, today), emptyMap(), emptySet(), 0).forEach { assertTrue(postDueReminder(context, it)) }
        refreshDueSummary(context, setOf(today.key, later.key))
        waitFor { active().size == 3 }

        val summary = active().single { it.notification.flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0 }
        assertEquals("ph.notifly.DUE", summary.notification.group)
        assertEquals(listOf("Snooze 1 hour"), active().single { it.id == today.notificationId }.notification.actions.map { it.title.toString() })
        assertEquals(listOf("Snooze 1 hour", "Remind tomorrow"),
            active().single { it.id == later.notificationId }.notification.actions.map { it.title.toString() })
        assertTrue(active().single { it.id == today.notificationId }.notification.sortKey <
            active().single { it.id == later.notificationId }.notification.sortKey)

        if (InstrumentationRegistry.getArguments().getString("keepNotifications") == "true") return
        manager.cancel(today.notificationId)
        refreshDueSummary(context, gone = setOf(today.key))
        Thread.sleep(1_000)
        assertTrue("the remaining reminder must not be cancelled with the summary", active().any { it.id == later.notificationId })

        manager.cancel(later.notificationId)
        refreshDueSummary(context, gone = setOf(later.key))
        waitFor { active().isEmpty() }
    }

    @Test fun staleSnoozeOnlyClearsTheReminder() = runBlocking {
        // No bill with this id exists, as after a deletion: snoozing must store nothing.
        val gone = reminder(987_654, 2, "Deleted")
        assertTrue(postDueReminder(context, gone))
        waitFor { active().any { it.id == gone.notificationId } }
        active().single { it.id == gone.notificationId }.notification.actions.first().actionIntent.send()
        waitFor { active().none { it.id == gone.notificationId } }
        Thread.sleep(500)
        assertTrue(gone.key !in preferences.dueReminderSnoozes.first())
    }
}
