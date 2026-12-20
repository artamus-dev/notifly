package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.data.local.PinState
import ph.notifly.data.local.SavedLedgerView
import ph.notifly.data.share.AccurateOcrModel
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.WeekendRule
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DemoPreferencesIsolationTest {
    private class MemoryStore : DataStore<Preferences> {
        private val values = MutableStateFlow(emptyPreferences())
        override val data = values
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(values.value).also { values.value = it }
    }

    private class FakeOcrModel : AccurateOcrModel {
        var downloads = 0
        var deletes = 0
        override suspend fun download(onProgress: (Int) -> Unit): Boolean {
            downloads++
            return true
        }
        override suspend fun delete() {
            deletes++
        }
    }

    @Test
    fun inMemoryDemoPreferencesAreIsolatedFromRealPreferences() = runTest {
        val real = AppPreferences(MemoryStore())
        real.setPalette(NotiflyPalette.Ube)
        real.setThemeMode(ThemeMode.DARK)
        val realSchedule = PaySchedule.MonthDays(listOf(15, 30), WeekendRule.FRIDAY_BEFORE)
        real.setPaySchedule(realSchedule)
        real.setBillReminderDays(1)
        real.setReviewReminders(false)
        real.setGoalReminders(false)
        real.setHideAmounts(true)

        val demo = AppPreferences.inMemory(real.appearance.first())
        assertEquals(Appearance(NotiflyPalette.Ube, ThemeMode.DARK), demo.appearance.first())
        assertFalse(demo.hideAmounts.first())
        assertNull(demo.paySchedule.first())

        demo.setPalette(NotiflyPalette.Wallpaper)
        demo.setThemeMode(ThemeMode.LIGHT)
        demo.setPaySchedule(PaySchedule.EveryWeeks(LocalDate(2026, 10, 5), 2, WeekendRule.MONDAY_AFTER))
        demo.setBillReminderDays(3)
        demo.setReviewReminders(true)
        demo.setGoalReminders(true)
        demo.setCaptureActions(true)
        demo.setCaptureAlerts(true)
        demo.setBudgetAlerts(true)
        demo.setWeeklySummary(true)
        demo.setBackupReminders(true)
        demo.setHideAmounts(false)
        demo.setHideRewards(true)
        demo.setHomeAccountOrder(listOf(42L, 7L))
        demo.saveLedgerView(SavedLedgerView(id = "demo-view", name = "Demo view", needsReview = true))
        demo.rememberSearch("coffee")

        assertEquals(Appearance(NotiflyPalette.Ube, ThemeMode.DARK), real.appearance.first())
        assertEquals(realSchedule, real.paySchedule.first())
        assertEquals(1, real.billReminderDays.first())
        assertFalse(real.notificationSettings.first().reviewReminders)
        assertFalse(real.notificationSettings.first().goalReminders)
        assertFalse(real.notificationSettings.first().captureActions)
        assertFalse(real.notificationSettings.first().captureAlerts)
        assertFalse(real.notificationSettings.first().budgetAlerts)
        assertFalse(real.notificationSettings.first().weeklySummary)
        assertFalse(real.notificationSettings.first().backupReminders)
        assertTrue(real.hideAmounts.first())
        assertFalse(real.hideRewards.first())
        assertTrue(real.homeAccountOrder.first().isEmpty())
        assertTrue(real.savedLedgerViews.first().isEmpty())
        assertTrue(real.recentSearches.first().isEmpty())
    }

    @Test
    fun demoSettingsModelGuardsSecurityTelemetryOcrAndOnboarding() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val real = AppPreferences(MemoryStore())
        real.completeOnboarding()
        real.setPin("123456")
        val demoPrefs = AppPreferences.inMemory(Appearance(NotiflyPalette.Ube, ThemeMode.SYSTEM))
        val ocr = FakeOcrModel()
        val model = SettingsModel(demoPrefs, ocr, demo = true)
        try {
            model.setPin("654321")
            model.clearPin("123456")
            model.biometric(true)
            model.crashReporting(true)
            model.usageStatistics(true)
            model.accurateOcr(true)
            model.accurateOcr(false)
            model.restartOnboarding()
            runCurrent()

            assertEquals(PinState.Set, real.pinState.first())
            assertEquals(PinState.None, demoPrefs.pinState.first())
            assertFalse(demoPrefs.biometricUnlock.first())
            assertFalse(demoPrefs.crashReporting.first())
            assertFalse(demoPrefs.usageStatistics.first())
            assertFalse(demoPrefs.accurateOcr.first())
            assertEquals(0, ocr.downloads)
            assertEquals(0, ocr.deletes)
            assertTrue(real.onboardingComplete.first())
        } finally {
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun demoDataModelRetainsSeededPreferencesUntilCleared() = runTest {
        val model = DemoDataModel()
        val first = model.data(seed = 123, initialAppearance = Appearance(NotiflyPalette.Ube, ThemeMode.DARK))
        val same = model.data(seed = 123, initialAppearance = Appearance(NotiflyPalette.Wallpaper, ThemeMode.LIGHT))
        assertSame(first, same)
        first.preferences.setPalette(NotiflyPalette.Wallpaper)
        assertEquals(NotiflyPalette.Wallpaper, same.preferences.palette.first())

        model.clear()
        val afterClear = model.data(seed = 123, initialAppearance = Appearance(NotiflyPalette.Ube, ThemeMode.DARK))
        assertNotSame(first, afterClear)
        assertEquals(NotiflyPalette.Ube, afterClear.preferences.palette.first())
    }
}
