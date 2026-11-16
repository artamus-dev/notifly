package ph.notifly.ui

import kotlin.test.*
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class BackupStatusTest {
    private val now = Instant.parse("2026-11-17T04:00:00Z")

    @Test fun emptyLedgerWithoutBackupHasNoStatus() = assertNull(backupStatus(null, null, now))

    @Test fun neverBackedUpTurnsStaleThirtyDaysAfterTheFirstTransaction() {
        assertEquals(BackupStatus("No backup yet", stale = false), backupStatus(null, now - 29.days - 23.hours, now))
        assertEquals(BackupStatus("No backup yet", stale = true), backupStatus(null, now - 30.days, now))
    }

    @Test fun ageCountsFromTheLastBackupNotTheLedger() {
        assertEquals(BackupStatus("Last backup less than a day ago", stale = false), backupStatus(now - 2.hours, now - 400.days, now))
        assertEquals(BackupStatus("Last backup 1 day ago", stale = false), backupStatus(now - 1.days, null, now))
        assertEquals(BackupStatus("Last backup 29 days ago", stale = false), backupStatus(now - 29.days, null, now))
        assertEquals(BackupStatus("Last backup 43 days ago", stale = true), backupStatus(now - 43.days, null, now))
    }

    @Test fun clockSetBackwardNeverShowsANegativeAge() =
        assertEquals(BackupStatus("Last backup less than a day ago", stale = false), backupStatus(now + 5.days, null, now))
}
