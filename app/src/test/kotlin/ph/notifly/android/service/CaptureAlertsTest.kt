package ph.notifly.android.service

import android.app.Application
import android.app.NotificationManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.source.NotificationEvent
import ph.notifly.domain.source.TransactionSource
import ph.notifly.domain.model.ScheduledBackupIssue
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [27], application = Application::class)
class CaptureAlertsTest {
    private val prefs = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })
    private var access = false
    private var listening = true
    private val source = object : TransactionSource {
        override val id = "test"
        override val connection = MutableStateFlow("Disconnected")
        override fun isAvailable() = access
        override fun observe(): Flow<RawCapture> = emptyFlow()
        override suspend fun capture(event: NotificationEvent) = Unit
    }
    private val apps = object : AllowListRepository {
        override fun observeAll() = flowOf(listOf(AllowedApp("test.app", "[TEST]", "bank", listening)))
        override suspend fun isAllowed(packageName: String) = listening
        override suspend fun blockedSenderLabels(packageName: String) = emptyList<String>()
        override suspend fun setMessagingSettings(packageName: String, unverifiedSource: Boolean, blockedSenderLabels: List<String>) = Unit
        override suspend fun setListening(packageName: String, listening: Boolean) = Unit
        override suspend fun setFinance(packageName: String, finance: Boolean) = Unit
        override suspend fun setCategory(packageName: String, categoryId: Long?) = Unit
        override suspend fun incrementCapturedCount(packageName: String) = Unit
    }
    private val manager get() = ApplicationProvider.getApplicationContext<Application>().getSystemService(NotificationManager::class.java)
    private lateinit var service: BillReminderService

    @Before fun setup() = runBlocking {
        startKoin { modules(module {
            single { prefs }
            single<TransactionSource> { source }
            single<AllowListRepository> { apps }
        }) }
        service = Robolectric.buildService(BillReminderService::class.java).create().get()
        prefs.completeOnboarding()
    }
    @After fun cleanup() { service.onDestroy(); stopKoin() }

    @Test fun offStaysQuietAndAccessLossAlertsOnceUntilRecovery() = runBlocking {
        service.checkCaptureAlert()
        assertTrue(manager.activeNotifications.isEmpty())
        prefs.setCaptureAlerts(true)
        service.checkCaptureAlert()
        assertEquals(NotificationChannelType.CAPTURE.id, manager.activeNotifications.single().notification.channelId)
        assertTrue(prefs.captureAlertSent.first())
        manager.cancelAll()
        service.checkCaptureAlert()
        assertTrue(manager.activeNotifications.isEmpty())
        access = true
        service.checkCaptureAlert()
        assertFalse(prefs.captureAlertSent.first())
        access = false
        service.checkCaptureAlert()
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test fun failedWeeklyBackupAlertsOncePerStretchWithRemindersOff() = runBlocking {
        val now = Clock.System.now()
        prefs.saveScheduledBackup("[TEST] folder", "[TEST] sealed", "[TEST] file", now)
        service.checkScheduledBackup(now)
        assertTrue(manager.activeNotifications.isEmpty())
        prefs.failScheduledBackup(ScheduledBackupIssue.FOLDER)
        service.checkScheduledBackup(now)
        assertEquals(NotificationChannelType.BACKUP.id, manager.activeNotifications.single().notification.channelId)
        manager.cancelAll()
        prefs.failScheduledBackup(ScheduledBackupIssue.SAVE)
        service.checkScheduledBackup(now)
        assertTrue(manager.activeNotifications.isEmpty())
        prefs.saveScheduledBackup("[TEST] folder", "[TEST] sealed", "[TEST] file", now)
        service.checkScheduledBackup(now)
        service.checkScheduledBackup(now + 10.days)
        assertEquals(1, manager.activeNotifications.size)
        prefs.clearScheduledBackup()
        service.checkScheduledBackup(now + 10.days)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun jobIsScheduledOnceAndCancelledWhenOff() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val scheduler = context.getSystemService(android.app.job.JobScheduler::class.java)
        reconcileScheduledBackup(context, on = true)
        val first = scheduler.allPendingJobs.single()
        assertTrue(first.isPersisted && first.isRequireBatteryNotLow)
        reconcileScheduledBackup(context, on = true)
        assertSame(first, scheduler.allPendingJobs.single())
        reconcileScheduledBackup(context, on = false)
        assertTrue(scheduler.allPendingJobs.isEmpty())
    }

    @Test fun disconnectedListenerAloneAndNoAllowedAppsDoNotProveFailure() = runBlocking {
        prefs.setCaptureAlerts(true)
        access = true
        service.checkCaptureAlert()
        assertTrue(manager.activeNotifications.isEmpty())
        access = false
        listening = false
        service.checkCaptureAlert()
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
