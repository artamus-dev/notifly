package ph.notifly.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DueReminderStateTest {
    private fun store() = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(state.value).also { state.value = it }
    }

    @Test fun snoozesAndDueDayMarksRoundTripAndLapseWithTheirPayment() = runTest {
        val prefs = AppPreferences(store())
        prefs.setDueReminderSnooze("B:1:20500", 1_000L)
        prefs.setDueReminderSnooze("C:7:20501", 2_000L)
        prefs.markDueDayReminded("D:3:20500")
        assertEquals(mapOf("B:1:20500" to 1_000L, "C:7:20501" to 2_000L), prefs.dueReminderSnoozes.first())

        prefs.setDueReminderSnooze("B:1:20500", null)
        prefs.retainDueReminderState(setOf("C:7:20501"))
        assertEquals(mapOf("C:7:20501" to 2_000L), prefs.dueReminderSnoozes.first())
        assertEquals(emptySet(), prefs.dueDayRemindersSent.first())
    }

    @Test fun deliveryStateStaysOutOfBackups() = runTest {
        val prefs = AppPreferences(store())
        prefs.setDueReminderSnooze("B:1:20500", 1_000L)
        prefs.markDueDayReminded("B:1:20500")
        val backup = prefs.backup()
        assertFalse("due_snoozes" in backup || "due_day_sent" in backup)
    }
}
