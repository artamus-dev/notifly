package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.NotificationSettings
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class ApprovedPolishModelTest {
    @Test fun ledgerSettingsObserveHidePreferenceWithoutChangingLedgerData() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val preferences = AppPreferences(object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        })
        preferences.setHideAmounts(true)
        val model = LedgerSettingsModel(DemoLedger(DemoTransactions()), DemoAllowList(), preferences = preferences)
        val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect() }
        try {
            assertTrue(model.state.value.hideAmounts)
            runCurrent()
            assertTrue(model.state.value.loaded)
            assertTrue(model.state.value.hideAmounts)
            val before = model.state.value
            preferences.setHideAmounts(false)
            runCurrent()
            assertFalse(model.state.value.hideAmounts)
            assertEquals(before.copy(hideAmounts = false), model.state.value)
            preferences.setHideAmounts(true)
            runCurrent()
            assertEquals(before, model.state.value)
        } finally {
            collector.cancel()
            model.viewModelScope.cancel()
            runCurrent()
            Dispatchers.resetMain()
        }
    }

    @Test fun notificationTimesRespectTheClockAtMidnightNoonAndEvening() {
        for ((minute, expected) in listOf(0 to "12:00 AM", 720 to "12:00 PM", 1085 to "6:05 PM")) {
            val settings = NotificationSettings(reviewReminders = true, minuteOfDay = minute)
            assertEquals("1 of 7 on · Daily at $expected", notificationSummary(null, settings, true, false))
            val canonical = "${(minute / 60).toString().padStart(2, '0')}:${(minute % 60).toString().padStart(2, '0')}"
            assertEquals("1 of 7 on · Daily at $canonical", notificationSummary(null, settings, true, true))
            assertEquals(minute, settings.minuteOfDay)
        }
        assertEquals("Blocked in Android settings · 1 of 7 on",
            notificationSummary(null, NotificationSettings(reviewReminders = true), false, false))
    }
}
