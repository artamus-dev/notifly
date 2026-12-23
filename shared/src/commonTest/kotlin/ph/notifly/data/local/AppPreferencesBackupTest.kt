package ph.notifly.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import ph.notifly.ui.theme.NotiflyPalette
import kotlin.io.encoding.Base64
import kotlin.test.*

class AppPreferencesBackupTest {
    private fun store() = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(state.value).also { state.value = it }
    }

    @Test fun roundTripRestoresSettingsButNeverThePin() = runTest {
        val source = AppPreferences(store())
        source.setPalette(NotiflyPalette.Evergreen)
        source.setPin("123456")
        val backup = source.backup()
        assertFalse("pin" in backup)

        val target = AppPreferences(store())
        target.setPin("654321")
        target.restore(backup)
        assertEquals(NotiflyPalette.Evergreen, target.palette.first())
        assertTrue(target.pinSet.first())
    }

    @Test fun logRetentionIsBackedUpAndAnUnlistedValueFallsBackToTheDefault() = runTest {
        val source = AppPreferences(store())
        assertEquals(30, source.logRetentionDays.first())
        source.setLogRetentionDays(7)
        assertFailsWith<IllegalArgumentException> { source.setLogRetentionDays(8) }
        val target = AppPreferences(store())
        target.restore(source.backup())
        assertEquals(7, target.logRetentionDays.first())
        target.restore("log_retention_days=${Base64.encode("0".encodeToByteArray())}")
        assertEquals(30, target.logRetentionDays.first())
    }

    @Test fun craftedPinKeysAreIgnoredAndMalformedFilesChangeNothing() = runTest {
        val prefs = AppPreferences(store())
        prefs.setPalette(NotiflyPalette.Evergreen)
        prefs.restore("pin_hash=${Base64.encode("x".encodeToByteArray())}")
        assertFalse(prefs.pinSet.first())

        prefs.setPalette(NotiflyPalette.Evergreen)
        assertFails { prefs.restore("palette=${Base64.encode("Ube".encodeToByteArray())}\nhide_amounts=${Base64.encode("maybe".encodeToByteArray())}") }
        assertEquals(NotiflyPalette.Evergreen, prefs.palette.first())
    }

    @Test fun scheduledBackupSetupStaysOnTheDeviceAndSurvivesARestore() = runTest {
        val at = kotlin.time.Instant.fromEpochMilliseconds(1_700_000_000_000)
        val prefs = AppPreferences(store())
        prefs.saveScheduledBackup("[TEST] folder", "[TEST] sealed", "[TEST] file", at)
        val before = prefs.scheduledBackup.first()
        val backup = prefs.backup()
        assertFalse("scheduled_backup" in backup)
        prefs.restore(backup + "\nscheduled_backup_folder=${Base64.encode("elsewhere".encodeToByteArray())}")
        assertNotNull(before)
        assertEquals(before, prefs.scheduledBackup.first())

        val other = AppPreferences(store())
        other.restore(backup + "\nscheduled_backup_folder=${Base64.encode("elsewhere".encodeToByteArray())}")
        assertNull(other.scheduledBackup.first())
    }

    @Test fun lastBackupStaysOnTheDeviceWhileTheReminderChoiceTravels() = runTest {
        val at = kotlin.time.Instant.fromEpochMilliseconds(1_700_000_000_000)
        val source = AppPreferences(store())
        source.setBackupReminders(true)
        source.setLogExpiryReminders(true)
        source.markRoutineNotificationSent("2026-10-19", logExpiry = true)
        source.markBackupReminderSent(null)
        assertTrue(source.backupReminderSent.first())
        source.setLastBackup(at)
        assertFalse(source.backupReminderSent.first(), "A new backup re-arms the reminder")
        source.markBackupReminderSent(null)
        assertFalse(source.backupReminderSent.first(), "A check that began before the backup must not disarm it")
        val backup = source.backup()
        assertFalse("notification_log_expiry_sent" in backup)
        assertFalse("last_verified_backup" in backup)

        val target = AppPreferences(store())
        val earlier = kotlin.time.Instant.fromEpochMilliseconds(1_600_000_000_000)
        target.setLastBackup(earlier)
        target.restore(backup)
        assertEquals(earlier, target.lastBackup.first())
        assertTrue(target.notificationSettings.first().backupReminders)
        assertTrue(target.notificationSettings.first().logExpiryReminders)
    }
}
