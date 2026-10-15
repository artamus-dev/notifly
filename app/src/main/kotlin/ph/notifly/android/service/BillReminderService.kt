package ph.notifly.android.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.koin.android.ext.android.inject
import ph.notifly.android.MainActivity
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.debtStatuses
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.money
import kotlin.time.Clock

/**
 * Posts due-date reminders for confirmed bills and installment debts, once per occurrence.
 * Notification text carries the name only, plus the amount unless amounts are hidden or a PIN is set.
 */
class BillReminderService : JobService() {
    private val bills: BillRepository by inject()
    private val debts: DebtRepository by inject()
    private val transactions: TransactionRepository by inject()
    private val preferences: AppPreferences by inject()
    private val reporter: ErrorReporter by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    /**
     * Starts reminder work asynchronously and returns true while it runs.
     * Caught non-cancellation failures request a retry; cancellation is rethrown.
     */
    override fun onStartJob(params: JobParameters): Boolean {
        job = scope.launch {
            val retry = try { withContext(Dispatchers.IO) { remind() }; false }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { reporter.report(e, ErrorSite.CAPTURE_MAINTENANCE); true }
            jobFinished(params, retry)
        }
        return true
    }

    /**
     * Posts reminders for confirmed bills due from today through the configured lead time, inclusive,
     * using the local date. Disabled reminders or denied notification permission do nothing.
     * Suppresses occurrences already marked reminded and records each due date after posting.
     * Amounts are omitted when hidden or a PIN is set; preference, notification, and storage failures propagate.
     */
    private suspend fun remind() {
        val lead = preferences.billReminderDays.first() ?: return
        if (!canPostReminders(this)) return
        val quiet = preferences.hideAmounts.first() || preferences.pinSet.first()
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        bills.observeBills().first().filter { it.status == TransactionStatus.CONFIRMED }.forEach { bill ->
            val due = bill.nextDue ?: return@forEach
            val days = due.toEpochDays() - today.toEpochDays()
            if (days > lead || days < 0 || bill.remindedFor == due) return@forEach
            val whenText = when (days) { 0L -> "today"; 1L -> "tomorrow"; else -> "in $days days" }
            postReminder(this, bill.id.toInt(), "${bill.name} due $whenText",
                if (quiet) "Tap to mark it paid" else "${money(bill.amountMinor)} · Tap to mark it paid",
                "A bill is due $whenText", "bills")
            bills.markReminded(bill.id, due)
        }
        val statuses = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first())
        statuses.forEach { status ->
            val debt = status.debt
            val due = status.nextDue ?: return@forEach
            val days = due.dueOn.toEpochDays() - today.toEpochDays()
            if (days > lead || days < 0 || debt.remindedFor == due.dueOn) return@forEach
            val whenText = when (days) { 0L -> "today"; 1L -> "tomorrow"; else -> "in $days days" }
            val id = DEBT_NOTIFICATION_OFFSET + debt.id.toInt()
            postReminder(this, id, "${debt.name} payment due $whenText",
                if (quiet) "Tap to record it" else "${money(due.amountMinor)} · Tap to record it",
                "A payment is due $whenText", "debt/${debt.id}")
            debts.markReminded(debt.id, due.dueOn)
        }
    }

    /** Cancels current reminder work and requests rescheduling by returning true. */
    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }
    /** Cancels all service coroutine work before destruction. */
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    internal companion object {
        /** High importance so reminders sound and vibrate; the silent "bill_reminders" channel is deleted on first use. */
        const val CHANNEL = "reminders_v2"
        private const val LEGACY_CHANNEL = "bill_reminders"
        /** Keeps debt notification IDs clear of bill IDs, which share this channel. */
        const val DEBT_NOTIFICATION_OFFSET = 1 shl 30
        const val TEST_NOTIFICATION_ID = Int.MAX_VALUE

        /** True when the app may post at all: the Android 13 permission and the app-level switch both allow it. */
        fun canPostReminders(context: Context): Boolean =
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

        /**
         * Posts one private reminder: [title] and [text] show unlocked, only [publicTitle] on the lock screen.
         * Tapping opens [route] in the app, or just the app when null.
         */
        fun postReminder(context: Context, id: Int, title: String, text: String, publicTitle: String, route: String?) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.deleteNotificationChannel(LEGACY_CHANNEL)
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Bill and debt due dates"
                enableVibration(true)
            })
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (route != null) intent.putExtra(MainActivity.EXTRA_ROUTE, route)
            val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val public = Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(publicTitle).build()
            manager.notify(id, Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title).setContentText(text)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
                .setContentIntent(open).setAutoCancel(true).build())
        }

        /** Posts a ledger-free test reminder; returns false, posting nothing, when notifications are not allowed. */
        fun sendTestReminder(context: Context): Boolean {
            if (!canPostReminders(context)) return false
            postReminder(context, TEST_NOTIFICATION_ID, "Test reminder", "Reminders are working.", "Test reminder", null)
            return true
        }
    }
}
