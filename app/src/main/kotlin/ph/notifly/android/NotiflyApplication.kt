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
import kotlinx.coroutines.flow.merge
import org.koin.android.ext.android.inject
import org.koin.android.ext.koin.androidContext
import org.koin.core.component.KoinComponent
import org.koin.core.context.startKoin
import ph.notifly.data.diagnostics.CrashReporting
import ph.notifly.data.local.AppPreferences
import ph.notifly.di.androidModule
import ph.notifly.di.sharedModule
import androidx.glance.appwidget.GlanceAppWidgetManager
import ph.notifly.android.widget.BillsWidgetReceiver
import ph.notifly.android.widget.BudgetWidgetReceiver
import ph.notifly.android.widget.CapturesWidgetReceiver
import ph.notifly.android.widget.refreshWidgets
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository

class NotiflyApplication : Application(), KoinComponent {
    private val preferences: AppPreferences by inject()
    private val transactions: TransactionRepository by inject()
    private val ledger: LedgerRepository by inject()
    private val bills: BillRepository by inject()
    private val debts: DebtRepository by inject()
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
        val scheduler = getSystemService(android.app.job.JobScheduler::class.java)
        scheduler.schedule(android.app.job.JobInfo.Builder(1,
            android.content.ComponentName(this, ph.notifly.android.service.CaptureMaintenanceService::class.java))
            .setPeriodic(java.util.concurrent.TimeUnit.HOURS.toMillis(6))
            .setPersisted(true)
            .build())
        // ponytail: JobScheduler can't fire at a fixed hour. Switch to AlarmManager inexact at 9am if users want a fixed time.
        scheduler.schedule(android.app.job.JobInfo.Builder(2,
            android.content.ComponentName(this, ph.notifly.android.service.BillReminderService::class.java))
            .setPeriodic(java.util.concurrent.TimeUnit.HOURS.toMillis(12))
            .setPersisted(true)
            .build())

        scope.launch {
            preferences.crashReporting.collect { enabled ->
                CrashReporting.setEnabled(enabled, this@NotiflyApplication, BuildConfig.SENTRY_DSN)
            }
        }
        scope.launch {
            preferences.hideAmounts.combine(preferences.pinSet) { hidden, pin -> hidden || pin }
                .distinctUntilChanged()
                .collect { quiet ->
                    if (quiet) {
                        val manager = getSystemService(android.app.NotificationManager::class.java)
                        manager.activeNotifications
                            .filter { it.notification.channelId == ph.notifly.android.service.BillReminderService.CHANNEL }
                            .forEach { manager.cancel(it.id) }
                    }
                }
        }
        scope.launch {
            // Live widget sessions collect these themselves; this covers the ones that have gone idle.
            merge(transactions.observeAll(), ledger.observeDrafts(), ledger.observeAccounts(), bills.observeBills(),
                bills.observePayments(), debts.observeDebts(), debts.observePayments(), preferences.appearance,
                preferences.hideAmounts, preferences.pinSet, preferences.paySchedule)
                .collectLatest { delay(500); refreshWidgets(this@NotiflyApplication) }
        }
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM) scope.launch {
            // The platform rate-limits this; a rejected call just keeps the previous preview.
            val manager = GlanceAppWidgetManager(this@NotiflyApplication)
            runCatching { manager.setWidgetPreviews(CapturesWidgetReceiver::class) }
            runCatching { manager.setWidgetPreviews(BillsWidgetReceiver::class) }
            runCatching { manager.setWidgetPreviews(BudgetWidgetReceiver::class) }
        }
        scope.launch {
            val launcher = LauncherIcons(packageManager, packageName)
            preferences.appearance.combine(launches) { appearance, _ -> appearance }
                .collect { launcher.apply(it) }
        }
    }
}
