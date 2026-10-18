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

    @Test fun alarmFireSchedulesCheckJobAndRearmsAlarm() {
        BillReminderReceiver().onReceive(context, Intent(context, BillReminderReceiver::class.java))

        assertEquals(1, scheduler.allPendingJobs.size)
        assertTrue(shadowOf(alarms).scheduledAlarms.isNotEmpty())
    }

    @Test fun bootCompletedRearmsAlarm() {
        BillReminderReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))

        assertTrue(shadowOf(alarms).scheduledAlarms.isNotEmpty())
    }
}
