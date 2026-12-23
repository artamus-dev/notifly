package ph.notifly.android.service

import android.Manifest
import android.app.Notification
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
import ph.notifly.android.R
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.model.NotificationSettings
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.GoalStatus
import ph.notifly.domain.model.problem
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.domain.repository.CardStatementRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.source.TransactionSource
import ph.notifly.ui.ExpiringReviews
import ph.notifly.ui.RoutineNotificationKind
import ph.notifly.ui.BACKUP_STALE_DAYS
import ph.notifly.ui.backupStatus
import ph.notifly.ui.expiringReviews
import ph.notifly.ui.observePersonalSpending
import ph.notifly.ui.routineNotification
import kotlin.time.Clock

/**
 * Posts due reminders, one daily routine notification, and detected capture-access alerts.
 * All channels use private lock-screen text; hidden amounts and app lock also suppress summary amounts.
 */
class BillReminderService : JobService() {
    private val bills: BillRepository by inject()
    private val captures: CaptureRepository by inject()
    private val debts: DebtRepository by inject()
    private val goals: GoalRepository by inject()
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val statementRepo: CardStatementRepository by inject()
    private val apps: AllowListRepository by inject()
    private val source: TransactionSource by inject()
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
        val settings = preferences.notificationSettings.first()
        scheduleBillReminders(this, settings.minuteOfDay)
        createNotificationChannels(this)
        checkCaptureAlert()
        checkScheduledBackup(Clock.System.now())
        if (!canPostReminders(this)) return
        val quiet = preferences.hideAmounts.first() || preferences.pinSet.first()
        val now = Clock.System.now()
        val zone = TimeZone.currentSystemDefault()
        val today = now.toLocalDateTime(zone).date
        if (!settings.backupReminders) getSystemService(NotificationManager::class.java).cancel(NotificationChannelType.BACKUP.id, BACKUP_NOTIFICATION_ID)
        else if (reminderSlotPassed(now, zone)) checkBackupReminder(now)
        if ((settings.reviewReminders || settings.budgetAlerts || settings.weeklySummary || settings.logExpiryReminders) &&
            reminderSlotPassed(now, zone, settings.minuteOfDay / 60, settings.minuteOfDay % 60) &&
            preferences.routineNotificationSent.first() != today.toString()) {
            val rows = transactions.observePersonalSpending(debts).first()
            val disbursements = debts.observeDebts().first().mapNotNull { it.disbursementTransactionId }.toSet()
            val drafts = ledger.observeDrafts().first()
            val retentionDays = preferences.logRetentionDays.first()
            val expiring = if (settings.logExpiryReminders) expiringReviews(captures.observeLog().first(), transactions.observeAll().first(), drafts, bills.observeBills().first(), now, retentionDays)
                else ExpiringReviews()
            val notice = routineNotification(settings, today, zone, rows.filter { it.status == TransactionStatus.NEEDS_REVIEW || it.id !in disbursements },
                drafts, ledger.observeCategories().first(), ledger.observeBudgetGroups().first(),
                ledger.observeFinancialConfiguration().first(), preferences.routineNotificationSent.first(),
                preferences.weeklySummarySent.first(), preferences.budgetAlertsSent.first(), quiet,
                RoutineNotificationKind.entries.filter { notificationChannelEnabled(this, channelFor(it)) }.toSet(),
                preferences.paySchedule.first(), expiring, preferences.logExpirySent.first(), retentionDays)
            if (notice != null && postReminder(this, notificationIdFor(notice.kind), notice.title, notice.text,
                    getString(R.string.notification_public_update), notice.route, channelFor(notice.kind))) {
                preferences.markRoutineNotificationSent(today.toString(), notice.summaryWeek, notice.budgetKeys,
                    logExpiry = notice.kind == RoutineNotificationKind.LOG_EXPIRY)
            }
        }
        if (preferences.goalReminders.first() && reminderSlotPassed(now, zone) && notificationChannelEnabled(this, NotificationChannelType.GOAL)) {
            val schedule = preferences.paySchedule.first()
            val entries = goals.observeEntries().first()
            val locked = preferences.pinSet.first()
            goals.observeGoals().first().forEach { goal ->
                val status = GoalStatus(goal, entries, schedule, today)
                val ask = status.askMinor
                if (status.reminderDue() && ask != null && postGoalReminder(this, goal, ask, today, quiet, locked)) goals.markReminded(goal.id, today)
            }
        }
        val lead = preferences.billReminderDays.first()
        if (lead == null) {
            preferences.retainDueReminderState(emptySet())
            return armDueSnoozeAlarm(this, emptyList(), now.toEpochMilliseconds())
        }
        armDueSnoozeAlarm(this, preferences.dueReminderSnoozes.first().values, now.toEpochMilliseconds())
        if (!reminderSlotPassed(now, zone) || !notificationChannelEnabled(this, NotificationChannelType.DUE)) return
        val candidates = loadDueReminders(this, bills, debts, transactions, ledger, statementRepo, preferences, today, zone, lead, quiet)
        val current = candidates.map { it.key }.toSet()
        preferences.retainDueReminderState(current)
        val gone = cancelStaleDueReminders(this, current)
        val snoozes = preferences.dueReminderSnoozes.first()
        val posted = dueRemindersToPost(candidates, snoozes, preferences.dueDayRemindersSent.first(), now.toEpochMilliseconds())
            .filter { reminder ->
                if (!postDueReminder(this, reminder)) return@filter false
                if (!reminder.reminded) when (reminder.kind) {
                    DueKind.BILL -> bills.markReminded(reminder.itemId, reminder.dueOn)
                    DueKind.DEBT -> debts.markReminded(reminder.itemId, reminder.dueOn)
                    DueKind.CARD -> preferences.markCardReminded(reminder.itemId, reminder.dueOn)
                }
                if (reminder.days == 0L) preferences.markDueDayReminded(reminder.key)
                if (reminder.key in snoozes) preferences.setDueReminderSnooze(reminder.key, null)
                true
            }.map { it.key }.toSet()
        refreshDueSummary(this, posted, gone)
        armDueSnoozeAlarm(this, preferences.dueReminderSnoozes.first().values, now.toEpochMilliseconds())
    }

    internal suspend fun checkCaptureAlert() {
        val hasProblem = !source.isAvailable() && apps.observeAll().first().any { it.listening }
        if (!hasProblem) {
            preferences.setCaptureAlertSent(false)
            getSystemService(NotificationManager::class.java).cancel(NotificationChannelType.CAPTURE.id, CAPTURE_NOTIFICATION_ID)
        } else if (preferences.notificationSettings.first().captureAlerts && preferences.onboardingComplete.first() &&
            !preferences.captureAlertSent.first() && postReminder(this, CAPTURE_NOTIFICATION_ID,
                getString(R.string.capture_alert_title), getString(R.string.capture_alert_text),
                getString(R.string.notification_public_attention), "settings", NotificationChannelType.CAPTURE)) {
            preferences.setCaptureAlertSent(true)
        }
    }

    /** Alerts once per stretch of failed or skipped weekly backups, whether or not backup reminders are on. */
    internal suspend fun checkScheduledBackup(now: kotlin.time.Instant) {
        if (preferences.scheduledBackup.first()?.problem(now) == null) {
            preferences.setScheduledBackupAlertSent(false)
            getSystemService(NotificationManager::class.java).cancel(NotificationChannelType.BACKUP.id, SCHEDULED_BACKUP_NOTIFICATION_ID)
        } else if (!preferences.scheduledBackupAlertSent.first() && postReminder(this, SCHEDULED_BACKUP_NOTIFICATION_ID,
                getString(R.string.scheduled_backup_title), getString(R.string.scheduled_backup_text),
                getString(R.string.notification_public_attention), "settings", NotificationChannelType.BACKUP)) {
            preferences.setScheduledBackupAlertSent(true)
        }
    }

    /** One reminder per stale period: a verified backup re-arms it, and it never names amounts, counts or dates. */
    private suspend fun checkBackupReminder(now: kotlin.time.Instant) {
        val last = preferences.lastBackup.first()
        val sent = preferences.backupReminderSent.first()
        if (last == null && sent) return
        // shortcut: loads every transaction for one timestamp, only while no backup exists and no reminder was sent; add a MIN query if it shows in profiles.
        val firstAdded = if (last == null) transactions.observeAll().first().minOfOrNull { it.createdAt } else null
        if (backupStatus(last, firstAdded, now)?.stale != true) {
            getSystemService(NotificationManager::class.java).cancel(NotificationChannelType.BACKUP.id, BACKUP_NOTIFICATION_ID)
        } else if (!sent && postReminder(this, BACKUP_NOTIFICATION_ID,
                getString(R.string.backup_reminder_title, BACKUP_STALE_DAYS), getString(R.string.backup_reminder_text),
                getString(R.string.backup_reminder_public), "settings", NotificationChannelType.BACKUP)) {
            preferences.markBackupReminderSent(last)
        }
    }

    /** Cancels current reminder work and requests rescheduling by returning true. */
    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return true }
    /** Cancels all service coroutine work before destruction. */
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    internal companion object {
        /** High importance so reminders sound and vibrate; the silent "bill_reminders" channel is deleted on first use. */
        const val CHANNEL = "reminders_v2"
        /** Keeps debt notification IDs clear of bill IDs, which share this channel. */
        const val DEBT_NOTIFICATION_OFFSET = 1 shl 30
        /** Offsets keep bill, debt, goal and card IDs apart. Due reminder summary uses -13. */
        const val CARD_NOTIFICATION_OFFSET = 1 shl 28
        const val TEST_NOTIFICATION_ID = Int.MAX_VALUE
        private const val ROUTINE_NOTIFICATION_ID = -10
        private const val CAPTURE_NOTIFICATION_ID = -11
        private const val BACKUP_NOTIFICATION_ID = -12
        private const val SCHEDULED_BACKUP_NOTIFICATION_ID = -14
        /** Log expiry shares the review channel, so its own ID lets each type be turned off separately. */
        private const val LOG_EXPIRY_NOTIFICATION_ID = -15

        fun notificationIdFor(kind: RoutineNotificationKind) =
            if (kind == RoutineNotificationKind.LOG_EXPIRY) LOG_EXPIRY_NOTIFICATION_ID else ROUTINE_NOTIFICATION_ID

        /** Removes the posted reminder of whichever type on the shared review channel is off. */
        fun cancelDisabledReviewReminders(context: Context, settings: NotificationSettings) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val tag = NotificationChannelType.REVIEW.id
            if (!settings.reviewReminders) manager.cancel(tag, notificationIdFor(RoutineNotificationKind.REVIEW))
            if (!settings.logExpiryReminders) manager.cancel(tag, notificationIdFor(RoutineNotificationKind.LOG_EXPIRY))
        }

        private fun channelFor(kind: RoutineNotificationKind) = when (kind) {
            RoutineNotificationKind.REVIEW, RoutineNotificationKind.LOG_EXPIRY -> NotificationChannelType.REVIEW
            RoutineNotificationKind.BUDGET -> NotificationChannelType.BUDGET
            RoutineNotificationKind.SUMMARY -> NotificationChannelType.SUMMARY
        }

        /** True when the app may post at all: the Android 13 permission and the app-level switch both allow it. */
        fun canPostReminders(context: Context): Boolean =
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
                context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

        /**
         * Posts one private reminder: [title] and [text] show unlocked, only [publicTitle] on the lock screen.
         * Tapping opens [route] in the app, or just the app when null.
         */
        fun postReminder(context: Context, id: Int, title: String, text: String, publicTitle: String, route: String?,
            channel: NotificationChannelType = NotificationChannelType.DUE, customize: (Notification.Builder) -> Unit = {}): Boolean {
            createNotificationChannels(context)
            if (!notificationChannelEnabled(context, channel)) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction("ph.notifly.NOTIFICATION.${channel.id}.$id")
            if (route != null) intent.putExtra(MainActivity.EXTRA_ROUTE, route)
            val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val public = Notification.Builder(context, channel.id).setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(publicTitle).build()
            manager.notify(if (channel == NotificationChannelType.DUE) null else channel.id, id, Notification.Builder(context, channel.id)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title).setContentText(text)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(public)
                .setContentIntent(open).setAutoCancel(true).also(customize).build())
            return true
        }

        /** Posts a ledger-free test reminder; returns false, posting nothing, when notifications are not allowed. */
        fun sendTestReminder(context: Context): Boolean {
            if (!canPostReminders(context)) return false
            val title = context.getString(R.string.test_reminder_title)
            return postReminder(context, TEST_NOTIFICATION_ID, title, context.getString(R.string.test_reminder_text), title, null)
        }
    }
}
