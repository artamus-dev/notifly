package ph.notifly.android.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import ph.notifly.data.local.ScheduledBackupRunner
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite

private const val SCHEDULED_BACKUP_JOB_ID = 4

/** Checks daily whether the weekly backup is due; a failed one is tried again the next day. */
class ScheduledBackupService : JobService() {
    private val runner: ScheduledBackupRunner by inject()
    private val reporter: ErrorReporter by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            try { runner.runIfDue() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { reporter.report(e, ErrorSite.CAPTURE_MAINTENANCE) }
            runBillReminderCheck(this@ScheduledBackupService)
            jobFinished(params, false)
        }
        return true
    }

    /** The runner finishes or cleans up on its own, so a stopped job needs no early retry. */
    override fun onStopJob(params: JobParameters): Boolean = false
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}

internal fun reconcileScheduledBackup(context: Context, on: Boolean) {
    val scheduler = context.getSystemService(JobScheduler::class.java)
    if (!on) return scheduler.cancel(SCHEDULED_BACKUP_JOB_ID)
    // Scheduling again would restart the period, so frequent app starts could keep the check from ever running.
    if (scheduler.getPendingJob(SCHEDULED_BACKUP_JOB_ID) != null) return
    scheduler.schedule(JobInfo.Builder(SCHEDULED_BACKUP_JOB_ID, ComponentName(context, ScheduledBackupService::class.java))
        .setPeriodic(TimeUnit.DAYS.toMillis(1))
        .setRequiresBatteryNotLow(true)
        .setPersisted(true)
        .build())
}
