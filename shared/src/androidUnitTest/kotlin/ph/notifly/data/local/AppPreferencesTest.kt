package ph.notifly.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import org.junit.Test
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.WeekendRule
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import okio.IOException
import okio.FileSystem
import okio.Path.Companion.toOkioPath

class AppPreferencesTest {
    @Test fun categoryChoiceCountsSurviveRecreationAndStayOutOfBackup() = runBlocking {
        val store = memoryStore()
        val prefs = AppPreferences(store)
        assertEquals(emptyMap(), prefs.categoryChoices.first())
        repeat(5) { prefs.categoryChoices.first() }
        assertEquals(emptyMap(), prefs.categoryChoices.first())
        prefs.rememberCategoryChoice(4)
        prefs.rememberCategoryChoice(4)
        prefs.rememberCategoryChoice(7)
        prefs.rememberCategoryChoice(0)
        assertEquals(mapOf(4L to 2L, 7L to 1L), AppPreferences(store).categoryChoices.first())
        val restored = AppPreferences(memoryStore())
        restored.restore(prefs.backup())
        assertEquals(emptyMap(), restored.categoryChoices.first())
    }

    @Test fun notificationSettingsPersistAndBackupExcludesDeliveryHistory() = runBlocking {
        val store = memoryStore()
        val prefs = AppPreferences(store)
        assertEquals(ph.notifly.domain.model.NotificationSettings(), prefs.notificationSettings.first())
        prefs.setReviewReminders(true)
        prefs.setCaptureAlerts(true)
        prefs.setBudgetAlerts(true)
        prefs.setWeeklySummary(true)
        prefs.setNotificationTime(20 * 60 + 15)
        prefs.setBudgetAlertPercent(90)
        prefs.setSummaryDay(5)
        prefs.setGoalReminders(true)
        prefs.markRoutineNotificationSent("2026-10-19", "2026-10-12", setOf("2026-10-01:monthly:90"))
        prefs.setCaptureAlertSent(true)
        val expected = ph.notifly.domain.model.NotificationSettings(true, true, true, true, 1215, 90, 5, goalReminders = true)
        assertEquals(expected, AppPreferences(store).notificationSettings.first())
        val restored = AppPreferences(memoryStore())
        restored.restore(prefs.backup())
        assertEquals(expected, restored.notificationSettings.first())
        assertEquals(null, restored.routineNotificationSent.first())
        assertEquals(null, restored.weeklySummarySent.first())
        assertEquals(emptySet(), restored.budgetAlertsSent.first())
        assertEquals(false, restored.captureAlertSent.first())
        assertFailsWith<IllegalArgumentException> { prefs.setNotificationTime(1440) }
        assertFailsWith<IllegalArgumentException> { prefs.setBudgetAlertPercent(0) }
        assertFailsWith<IllegalArgumentException> { prefs.setSummaryDay(8) }
        Unit
    }

    @Test fun recentSearchesAreLocalOrderedBoundedAndClearable() = runBlocking {
        val store = memoryStore()
        val preferences = AppPreferences(store)
        preferences.rememberSearch("  Coffee, tea\n₱  ")
        preferences.rememberSearch(" ")
        assertEquals(listOf("Coffee, tea\n₱"), AppPreferences(store).recentSearches.first())
        preferences.rememberSearch("Other")
        preferences.rememberSearch("coffee, tea\n₱")
        assertEquals(listOf("coffee, tea\n₱", "Other"), preferences.recentSearches.first())
        preferences.clearRecentSearch("Other")
        assertEquals(listOf("coffee, tea\n₱"), preferences.recentSearches.first())
        repeat(12) { preferences.rememberSearch("Query $it") }
        assertEquals((11 downTo 2).map { "Query $it" }, preferences.recentSearches.first())
        preferences.clearRecentSearch()
        assertEquals(emptyList(), AppPreferences(store).recentSearches.first())
    }
    @Test fun savedViewsKeepExactChoicesValidateNamesAndSurviveBackup() = runBlocking {
        val store = memoryStore()
        val preferences = AppPreferences(store)
        val view = SavedLedgerView("a", "  Coffee: ₱ runs, 2026  ", needsReview = true, types = setOf(TransactionType.EXPENSE),
            accountIds = setOf(3L, 99L), categories = setOf("Food, drink:", "Café"), sourceApps = setOf("ph.bank", null),
            date = "range:2026-01-01..2026-01-31", query = "latte|oat:milk")
        preferences.saveLedgerView(view)
        assertEquals(listOf(view.copy(name = "Coffee: ₱ runs, 2026")), AppPreferences(store).savedLedgerViews.first())
        assertFailsWith<IllegalArgumentException> { preferences.saveLedgerView(view.copy(id = "b", name = "coffee: ₱ RUNS, 2026")) }
        assertFailsWith<IllegalArgumentException> { preferences.saveLedgerView(view.copy(id = "b", name = " ")) }
        assertFailsWith<IllegalArgumentException> { preferences.saveLedgerView(view.copy(id = "b", name = "x".repeat(MAX_SAVED_VIEW_NAME + 1))) }
        preferences.saveLedgerView(view.copy(id = "b", name = "Other", date = "preset:last30"))
        assertFailsWith<IllegalArgumentException> { preferences.renameLedgerView("b", "COFFEE: ₱ runs, 2026") }
        assertFailsWith<IllegalArgumentException> { preferences.renameLedgerView("missing", "Anything") }
        preferences.renameLedgerView("b", " Renamed ")
        val backup = preferences.backup()
        preferences.deleteLedgerView("a")
        assertEquals(listOf("Renamed"), preferences.savedLedgerViews.first().map { it.name })
        preferences.restore(backup)
        assertEquals(listOf("Coffee: ₱ runs, 2026", "Renamed"), preferences.savedLedgerViews.first().map { it.name })
        repeat(MAX_SAVED_VIEWS - 2) { preferences.saveLedgerView(SavedLedgerView("n$it", "View $it")) }
        assertFailsWith<IllegalArgumentException> { preferences.saveLedgerView(SavedLedgerView("over", "One too many")) }
        preferences.saveLedgerView(SavedLedgerView("a", "Edited in place"))
        assertEquals(MAX_SAVED_VIEWS, preferences.savedLedgerViews.first().size)
    }

    @Test fun malformedSavedViewsAreSkippedWithoutLosingTheRest() = runBlocking {
        val store = memoryStore()
        val preferences = AppPreferences(store)
        preferences.saveLedgerView(SavedLedgerView("ok", "Good", categories = setOf("", "Food"), sourceApps = setOf("", null), date = "preset:last7"))
        assertEquals(setOf("", "Food"), preferences.savedLedgerViews.first().single().categories)
        assertEquals(setOf("", null), preferences.savedLedgerViews.first().single().sourceApps)
        store.updateData { prefs -> prefs.toMutablePreferences().also {
            val key = stringPreferencesKey("saved_ledger_views")
            it[key] = "bad:row|" + it[key] + "|x:Zm9v:0:0:NOPE::::::"
        } }
        assertEquals(listOf("Good"), preferences.savedLedgerViews.first().map { it.name })
        preferences.saveLedgerView(SavedLedgerView("two", "Second"))
        val kept = store.data.first()[stringPreferencesKey("saved_ledger_views")]!!.split('|')
        assertEquals(true, "bad:row" in kept)
        assertEquals(true, "x:Zm9v:0:0:NOPE::::::" in kept)
        assertEquals(listOf("Good", "Second"), preferences.savedLedgerViews.first().map { it.name })
    }

    private fun failingStore(error: Throwable) = object : DataStore<Preferences> {
        override val data = flow<Preferences> { throw error }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
            transform(emptyPreferences())
    }

    private fun memoryStore() = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) =
            transform(state.value).also { state.value = it }
    }

    @Test fun appearanceAndHomeOrderSurviveReopeningStore() = runBlocking {
        val file = File.createTempFile("notifly", ".preferences_pb")
        file.delete()
        val firstScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val secondScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        try {
            // Okio supports atomic replacement on Windows as well as Android.
            val first = AppPreferences(PreferenceDataStoreFactory.create(scope = firstScope,
                storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file.toOkioPath() }))
            assertEquals(Appearance(), first.appearance.first())
            assertEquals(emptyList(), first.homeAccountOrder.first())
            first.setPalette(NotiflyPalette.Wallpaper)
            first.setThemeMode(ThemeMode.DARK)
            first.setHomeAccountOrder(listOf(8L, 3L, 12L))
            firstScope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
            firstScope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            val reopened = AppPreferences(PreferenceDataStoreFactory.create(scope = secondScope,
                storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) { file.toOkioPath() }))
            assertEquals(NotiflyPalette.Wallpaper, reopened.palette.first())
            assertEquals(ThemeMode.DARK, reopened.themeMode.first())
            assertEquals(Appearance(NotiflyPalette.Wallpaper, ThemeMode.DARK), reopened.appearance.first())
            assertEquals(listOf(8L, 3L, 12L), reopened.homeAccountOrder.first())
        } finally {
            firstScope.cancel()
            secondScope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
            secondScope.coroutineContext[kotlinx.coroutines.Job]!!.join()
            file.delete()
        }
    }

    @Test fun usageStatisticsDefaultsOffAndPersistsIndependently() = runBlocking {
        val store = memoryStore()
        val preferences = AppPreferences(store)
        assertEquals(false, preferences.usageStatistics.first())
        preferences.setCrashReporting(true)
        assertEquals(false, preferences.usageStatistics.first())
        preferences.setUsageStatistics(true)
        assertEquals(true, AppPreferences(store).usageStatistics.first())
        preferences.setCrashReporting(false)
        assertEquals(true, preferences.usageStatistics.first())
        preferences.setUsageStatistics(false)
        assertEquals(false, preferences.usageStatistics.first())
    }

    @Test fun ioReadFailuresUseDefaults() = runBlocking {
        val preferences = AppPreferences(failingStore(IOException("read failed")))

        assertEquals(NotiflyPalette.Ube, preferences.palette.first())
        assertEquals(false, preferences.onboardingComplete.first())
        assertEquals(false, preferences.keepRawText.first())
        assertEquals(false, preferences.crashReporting.first())
        assertEquals(false, preferences.usageStatistics.first())
        assertEquals(emptyList(), preferences.homeAccountOrder.first())
    }

    @Test fun unreadableLockSettingsStayLockedInsteadOfReadingAsNoPin() = runBlocking {
        val preferences = AppPreferences(failingStore(IOException("read failed")))

        assertEquals(PinState.Unreadable, preferences.pinState.first())
        assertEquals(true, preferences.pinSet.first())
        assertEquals(false, preferences.biometricUnlock.first())
        assertEquals(PinResult.Unavailable, preferences.verifyPin("123456"))
        assertFailsWith<IOException> { preferences.lockoutSeconds() }
        // Non-IO failures are unreadable too: the gate must never fall open.
        assertEquals(PinState.Unreadable, AppPreferences(failingStore(IllegalStateException("broken"))).pinState.first())
    }

    @Test fun halfWrittenOrUndecodablePinIsUnreadableNotOk() = runBlocking {
        val hashOnly = memoryStore().also { store ->
            store.updateData { it.toMutablePreferences().apply { set(stringPreferencesKey("pin_hash"), "AAAA") } }
        }
        val saltOnly = memoryStore().also { store ->
            store.updateData { it.toMutablePreferences().apply { set(stringPreferencesKey("pin_salt"), "AAAA") } }
        }
        val garbage = memoryStore().also { store ->
            store.updateData { it.toMutablePreferences().apply {
                set(stringPreferencesKey("pin_hash"), "***"); set(stringPreferencesKey("pin_salt"), "AAAA")
            } }
        }
        listOf(hashOnly, saltOnly, garbage).forEach { store ->
            val preferences = AppPreferences(store)
            assertEquals(PinState.Unreadable, preferences.pinState.first())
            assertEquals(PinResult.Unavailable, preferences.verifyPin("123456"))
        }
        val fresh = AppPreferences(memoryStore())
        assertEquals(PinState.None, fresh.pinState.first())
        assertEquals(false, fresh.pinSet.first())
        assertEquals(PinResult.Ok, fresh.verifyPin("123456"))
    }

    @Test fun lockStateRecoversWhenTheStoreReadsAgain() = runBlocking {
        val backing = memoryStore().also { it.updateData { prefs -> prefs } }
        val real = AppPreferences(backing)
        real.setPin("123456")
        var healthy = false
        val flaky = object : DataStore<Preferences> {
            override val data = flow { if (!healthy) throw IOException("transient") else emitAll(backing.data) }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = backing.updateData(transform)
        }
        val preferences = AppPreferences(flaky)
        assertEquals(PinState.Unreadable, preferences.pinState.first())
        healthy = true
        assertEquals(PinState.Set, preferences.pinState.first())
        assertEquals(PinResult.Wrong, preferences.verifyPin("000000"))
        assertEquals(PinResult.Ok, preferences.verifyPin("123456"))
    }

    @Test fun nonIoReadFailuresAreRethrown() {
        val preferences = AppPreferences(failingStore(IllegalStateException("broken store")))

        assertFailsWith<IllegalStateException> { runBlocking { preferences.palette.first() } }
    }

    @Test fun paySchedulesRoundTripAndUnreadableValuesReadAsNone() = runBlocking {
        val prefs = AppPreferences(memoryStore())
        val weekly = PaySchedule.EveryWeeks(LocalDate(2026, 10, 5), 2, WeekendRule.FRIDAY_BEFORE)
        prefs.setPaySchedule(weekly)
        assertEquals(weekly, prefs.paySchedule.first())
        val monthly = PaySchedule.MonthDays(listOf(15, 31), WeekendRule.AS_SCHEDULED)
        prefs.setPaySchedule(monthly)
        assertEquals(monthly, prefs.paySchedule.first())
        prefs.setPaySchedule(null)
        assertEquals(null, prefs.paySchedule.first())
        assertEquals(null, decodePaySchedule("weeks:3:2026-10-05:FRIDAY_BEFORE"))
        assertEquals(null, decodePaySchedule("days:0:FRIDAY_BEFORE"))
        assertEquals(null, decodePaySchedule("garbage"))
    }

    @Test fun payScheduleKeepsPaydayExceptionsAndDropsUnreadableOnes() = runBlocking {
        val prefs = AppPreferences(memoryStore())
        val moved = PaySchedule.MonthDays(listOf(10, 25), WeekendRule.FRIDAY_BEFORE,
            mapOf(LocalDate(2026, 12, 25) to LocalDate(2026, 12, 24)))
        prefs.setPaySchedule(moved)
        assertEquals(moved, prefs.paySchedule.first())
        // Builds without payday exceptions still read the schedule itself.
        assertEquals("days:10,25:FRIDAY_BEFORE", moved.encode())
        assertEquals("2026-12-25>2026-12-24", moved.encodeExceptions())
        val restored = AppPreferences(memoryStore())
        restored.restore(prefs.backup())
        assertEquals(moved, restored.paySchedule.first())
        prefs.setPaySchedule(moved.copy(exceptions = emptyMap()))
        assertEquals(moved.copy(exceptions = emptyMap()), prefs.paySchedule.first())
        assertEquals(moved, decodePaySchedule("days:10,25:FRIDAY_BEFORE", "2026-12-25>2026-12-24,bad>2026-01-01,2026-11-26>2026-11-24"))
        assertEquals(moved.copy(exceptions = emptyMap()), decodePaySchedule("days:10,25:FRIDAY_BEFORE", "2026-12-25>2027-02-01"))
    }

    @Test fun pinVerifiesLocksOutAndClearsBiometrics() = runBlocking {
        val prefs = AppPreferences(memoryStore())
        assertEquals(false, prefs.pinSet.first())
        assertFailsWith<IllegalArgumentException> { prefs.setPin("12a456") }
        prefs.setPin("123456")
        prefs.setBiometricUnlock(true)
        assertEquals(true, prefs.pinSet.first())
        assertEquals(true, prefs.biometricUnlock.first())
        assertEquals(PinResult.Ok, prefs.verifyPin("123456"))
        val now = kotlin.time.Clock.System.now()
        repeat(4) { assertEquals(PinResult.Wrong, prefs.verifyPin("000000", now)) }
        assertEquals(PinResult.LockedFor(30), prefs.verifyPin("000000", now))
        assertEquals(PinResult.LockedFor(30), prefs.verifyPin("123456", now))
        assertEquals(30L, prefs.lockoutSeconds(now))
        assertEquals(0L, prefs.lockoutSeconds(now + kotlin.time.Duration.parse("31s")))
        assertEquals(PinResult.Ok, prefs.verifyPin("123456", now + kotlin.time.Duration.parse("31s")))
        fun lockOut(at: kotlin.time.Instant): PinResult = runBlocking {
            repeat(4) { assertEquals(PinResult.Wrong, prefs.verifyPin("000000", at)) }
            prefs.verifyPin("000000", at)
        }
        var at = now + kotlin.time.Duration.parse("1m")
        assertEquals(PinResult.LockedFor(30), lockOut(at))
        at += kotlin.time.Duration.parse("31s")
        assertEquals(PinResult.LockedFor(60), lockOut(at))
        at += kotlin.time.Duration.parse("61s")
        assertEquals(PinResult.LockedFor(120), lockOut(at))
        repeat(5) { at += kotlin.time.Duration.parse("2h"); lockOut(at) }
        at += kotlin.time.Duration.parse("2h")
        assertEquals(PinResult.LockedFor(3840), lockOut(at))
        at += kotlin.time.Duration.parse("2h")
        assertEquals(PinResult.Ok, prefs.verifyPin("123456", at))
        assertEquals(PinResult.LockedFor(30), lockOut(at))
        at += kotlin.time.Duration.parse("31s")
        assertEquals(PinResult.LockedFor(60), lockOut(at))
        prefs.resetPinFailures()
        assertEquals(60L, prefs.lockoutSeconds(at))
        at += kotlin.time.Duration.parse("61s")
        assertEquals(PinResult.LockedFor(30), lockOut(at))
        prefs.clearPin()
        assertEquals(false, prefs.pinSet.first())
        assertEquals(false, prefs.biometricUnlock.first())
    }
}
