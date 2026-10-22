package ph.notifly.android.service

import android.app.AlarmManager
import android.app.Application
import android.app.job.JobScheduler
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class BillReminderReceiverTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val scheduler get() = context.getSystemService(JobScheduler::class.java)
    private val alarms get() = context.getSystemService(AlarmManager::class.java)

    @Test fun alarmFireSchedulesCheckJobToReadSavedTimeAndRearm() {
        BillReminderReceiver().onReceive(context, Intent(context, BillReminderReceiver::class.java))

        assertEquals(1, scheduler.allPendingJobs.size)
    }

    @Test fun bootCompletedSchedulesCheckJobToReadSavedTimeAndRearm() {
        BillReminderReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertEquals(1, scheduler.allPendingJobs.size)
    }

    @Test fun scheduleKeepsBillTimeAndUsesConfiguredRoutineTime() {
        scheduleBillReminders(context, 18 * 60 + 25)
        val scheduled = shadowOf(alarms).scheduledAlarms
        assertEquals(2, scheduled.size)
        val times = scheduled.map { java.time.Instant.ofEpochMilli(it.triggerAtTime).atZone(java.time.ZoneId.systemDefault()).toLocalTime() }.toSet()
        assertEquals(setOf(java.time.LocalTime.of(9, 0), java.time.LocalTime.of(18, 25)), times)
        scheduleBillReminders(context, 20 * 60 + 10)
        assertEquals(2, shadowOf(alarms).scheduledAlarms.size)
    }

    @Test fun unrelatedBroadcastDoesNotEnqueueWork() {
        BillReminderReceiver().onReceive(context, Intent("unrelated"))
        assertTrue(scheduler.allPendingJobs.isEmpty())
    }
}
