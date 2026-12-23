package ph.notifly.android

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.first
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.core.component.KoinComponent
import org.koin.core.context.startKoin
import ph.notifly.data.diagnostics.CrashReporting
import ph.notifly.data.local.AppPreferences
import ph.notifly.di.androidModule
import ph.notifly.di.sharedModule
import ph.notifly.android.widget.publishWidgetPreviews
import ph.notifly.android.widget.refreshWidgets
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository

class NotiflyApplication : Application(), KoinComponent {
    private val preferences: AppPreferences by inject()
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val bills: BillRepository by inject()
    private val debts: DebtRepository by inject()
    private val goals: GoalRepository by inject()
    private val planner: ph.notifly.domain.repository.PlannerRepository by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val launches = MutableStateFlow(0L)

    /** An unchanged selection is still reconciled on the next Activity launch after a PM failure. */
    fun reconcileLauncherIcon() { launches.value += 1 }

    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@NotiflyApplication)
            properties(mapOf("debug" to BuildConfig.DEBUG))
            modules(sharedModule, androidModule)
        }
        scope.launch { getKoin().get<ph.notifly.domain.repository.ServerSync>() }
        scope.launch { getKoin().get<ph.notifly.data.local.ScheduledBackupRunner>().recoverInterrupted() }
        val scheduler = getSystemService(android.app.job.JobScheduler::class.java)
        scheduler.schedule(android.app.job.JobInfo.Builder(1,
            android.content.ComponentName(this, ph.notifly.android.service.CaptureMaintenanceService::class.java))
            .setPeriodic(java.util.concurrent.TimeUnit.HOURS.toMillis(6))
            .setPersisted(true)
            .build())
        ph.notifly.android.service.createNotificationChannels(this)
        scope.launch {
            val scheduledBackups = preferences.scheduledBackup.map { it != null }.distinctUntilChanged()
            combine(preferences.notificationSettings, preferences.billReminderDays, scheduledBackups, ::Triple).collect { (settings, lead, backsUp) ->
                ph.notifly.android.service.reconcileScheduledBackup(this@NotiflyApplication, backsUp)
                val enabled = setOfNotNull(
                    ph.notifly.android.service.NotificationChannelType.DUE.takeIf { lead != null },
                    ph.notifly.android.service.NotificationChannelType.REVIEW.takeIf { settings.reviewReminders || settings.logExpiryReminders },
                    ph.notifly.android.service.NotificationChannelType.CAPTURED.takeIf { settings.captureActions },
                    ph.notifly.android.service.NotificationChannelType.GOAL.takeIf { settings.goalReminders },
                    ph.notifly.android.service.NotificationChannelType.CAPTURE.takeIf { settings.captureAlerts },
                    ph.notifly.android.service.NotificationChannelType.BUDGET.takeIf { settings.budgetAlerts },
                    ph.notifly.android.service.NotificationChannelType.SUMMARY.takeIf { settings.weeklySummary },
                    ph.notifly.android.service.NotificationChannelType.BACKUP.takeIf { settings.backupReminders || backsUp },
                ).map { it.id }.toSet()
                ph.notifly.android.service.CaptureNotifications.reconcilePrivacy {
                    if (!settings.captureActions) ph.notifly.android.service.CaptureNotifications.invalidateAll(this@NotiflyApplication)
                    val manager = getSystemService(android.app.NotificationManager::class.java)
                    manager.activeNotifications.filter { it.notification.channelId !in enabled }.forEach { manager.cancel(it.tag, it.id) }
                    ph.notifly.android.service.BillReminderService.cancelDisabledReviewReminders(this@NotiflyApplication, settings)
                }
                ph.notifly.android.service.checkAndRescheduleBillReminders(this@NotiflyApplication, settings.minuteOfDay)
            }
        }

        scope.launch {
            preferences.crashReporting.combine(preferences.usageStatistics) { crash, usage -> crash to usage }
                .distinctUntilChanged().collect { (crash, usage) ->
                    CrashReporting.setEnabled(crash, this@NotiflyApplication, BuildConfig.SENTRY_DSN, usage)
                }
        }
        scope.launch {
            preferences.hideAmounts.combine(preferences.pinSet) { hidden, pin -> hidden to pin }
                .distinctUntilChanged()
                .collect { (hidden, pin) ->
                    if (hidden || pin) {
                        ph.notifly.android.service.CaptureNotifications.redactActive(this@NotiflyApplication, hidden, pin)
                        val manager = getSystemService(android.app.NotificationManager::class.java)
                        manager.activeNotifications
                            .filter { active -> ph.notifly.android.service.NotificationChannelType.entries.any { it.id == active.notification.channelId } &&
                                active.notification.channelId != ph.notifly.android.service.NotificationChannelType.CAPTURED.id }
                            .forEach { manager.cancel(it.tag, it.id) }
                    }
                }
        }
        scope.launch {
            // Live widget sessions collect these themselves; this covers the ones that have gone idle.
            val transactionChanges = transactions.observeAll().onEach {
                if (preferences.notificationSettings.first().captureActions) {
                    ph.notifly.android.service.CaptureNotifications.retireChangedUndo(this@NotiflyApplication)
                }
            }
            merge(transactionChanges, ledger.observeDrafts(), ledger.observeAccounts(), bills.observeBills(),
                bills.observePayments(), debts.observeDebts(), debts.observePayments(), goals.observeGoals(), goals.observeEntries(), planner.observeTodos(), preferences.appearance,
                preferences.hideAmounts, preferences.pinSet, preferences.paySchedule)
                .collectLatest { delay(500); refreshWidgets(this@NotiflyApplication) }
        }
        scope.launch { publishWidgetPreviews(this@NotiflyApplication) }
        scope.launch {
            val launcher = LauncherIcons(packageManager, packageName)
            preferences.appearance.combine(launches) { appearance, _ -> appearance }
                .collect { launcher.apply(it) }
        }
    }
}
