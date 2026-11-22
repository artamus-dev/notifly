package ph.notifly.data.local

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import ph.notifly.domain.repository.ServerSync

/** Android owns the work across app process death. The ledger queue owns all payload data. */
class ServerSyncJob : JobService() {
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val network = if (Build.VERSION.SDK_INT >= 28) params.network else null
        running[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            val retry = withContext(Dispatchers.IO) {
                val sync = GlobalContext.get().get<ServerSync>() as AndroidServerSync
                sync.upload(network, background = true)
            }
            running.remove(params.jobId)
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        running.values.forEach { it.cancel() }
        running.clear()
        super.onDestroy()
    }

    companion object {
        private const val IMMEDIATE = 20301
        private const val PERIODIC = 20302

        internal fun enqueue(context: Context) = schedule(context, IMMEDIATE)
        internal fun keepScheduled(context: Context) = schedule(context, PERIODIC)

        internal fun cancel(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            scheduler.cancel(IMMEDIATE)
            scheduler.cancel(PERIODIC)
        }

        @Synchronized
        private fun schedule(context: Context, id: Int) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(id) != null) return
            val job = JobInfo.Builder(id, ComponentName(context, ServerSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            if (id == PERIODIC) job.setPeriodic(15 * 60_000L)
            scheduler.schedule(job.build())
        }
    }
}
