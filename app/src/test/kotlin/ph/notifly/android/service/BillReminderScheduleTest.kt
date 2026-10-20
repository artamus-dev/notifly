package ph.notifly.android.service

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class BillReminderScheduleTest {
    private val manila = TimeZone.of("Asia/Manila")
    private val newYork = TimeZone.of("America/New_York")

    // Manila is UTC+8 with no DST: 09:00 local is 01:00 UTC.
    @Test fun beforeNineSchedulesToday() =
        assertEquals(Instant.parse("2026-10-17T01:00:00Z"), nextReminderAt(Instant.parse("2026-10-17T00:30:00Z"), manila))

    @Test fun exactlyNineSchedulesTomorrow() =
        assertEquals(Instant.parse("2026-10-18T01:00:00Z"), nextReminderAt(Instant.parse("2026-10-17T01:00:00Z"), manila))

    @Test fun afterNineSchedulesTomorrow() =
        assertEquals(Instant.parse("2026-10-18T01:00:00Z"), nextReminderAt(Instant.parse("2026-10-17T15:00:00Z"), manila))

    // US DST ends 2026-11-01: 09:00 is UTC-4 on Oct 31 and UTC-5 on Nov 1.
    @Test fun staysAtNineAcrossDstChange() =
        assertEquals(Instant.parse("2026-11-01T14:00:00Z"), nextReminderAt(Instant.parse("2026-10-31T14:00:00Z"), newYork))

    @Test fun slotNotPassedBeforeNine() = assertFalse(reminderSlotPassed(Instant.parse("2026-10-17T00:59:00Z"), manila))

    @Test fun slotPassedAtNineAndAfter() {
        assertTrue(reminderSlotPassed(Instant.parse("2026-10-17T01:00:00Z"), manila))
        assertTrue(reminderSlotPassed(Instant.parse("2026-10-17T15:00:00Z"), manila))
    }

    @Test fun customTimeUsesMinutesAndRollsToNextDay() {
        val now = Instant.parse("2026-10-17T10:24:00Z")
        assertFalse(reminderSlotPassed(now, manila, 18, 25))
        assertTrue(reminderSlotPassed(now + kotlin.time.Duration.parse("1m"), manila, 18, 25))
        assertEquals(Instant.parse("2026-10-17T10:25:00Z"), nextReminderAt(now, manila, 18, 25))
        assertEquals(Instant.parse("2026-10-18T10:25:00Z"), nextReminderAt(Instant.parse("2026-10-17T10:25:00Z"), manila, 18, 25))
    }
}
