package ph.notifly.domain.model

import kotlin.test.*
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class ScheduledBackupTest {
    private val now = Instant.parse("2026-11-17T04:00:00Z")
    private fun saved(at: Instant, issue: ScheduledBackupIssue? = null) = ScheduledBackup("folder", "sealed", at, issue = issue)

    @Test fun dueAfterAWeekAFailureOrAClockSetBack() {
        assertFalse(saved(now - 7.days + 1.hours).isDue(now))
        assertTrue(saved(now - 7.days).isDue(now))
        assertTrue(saved(now, ScheduledBackupIssue.SAVE).isDue(now))
        assertTrue(saved(now + 1.days).isDue(now))
    }

    @Test fun skippedRunsTurnLateButAFailureKeepsItsReason() {
        assertNull(saved(now - 9.days).problem(now))
        assertEquals(ScheduledBackupIssue.LATE, saved(now - 10.days).problem(now))
        assertEquals(ScheduledBackupIssue.FOLDER, saved(now - 10.days, ScheduledBackupIssue.FOLDER).problem(now))
    }
}
