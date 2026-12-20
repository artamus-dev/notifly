package ph.notifly.android.service

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class DueRemindersTest {
    private val manila = TimeZone.of("Asia/Manila")
    private val today = LocalDate(2026, 12, 20)

    private fun reminder(id: Long, days: Long, reminded: Boolean, kind: DueKind = DueKind.BILL) = DueReminder(kind, id,
        LocalDate.fromEpochDays(today.toEpochDays() + days), days, reminded, id.toInt(), "t", "x", "p", "bills")

    @Test fun firstReminderPostsOnceThenWaitsForTheDueDay() {
        val early = reminder(1, days = 3, reminded = false)
        assertEquals(listOf(early), dueRemindersToPost(listOf(early), emptyMap(), emptySet(), 0))
        assertEquals(emptyList(), dueRemindersToPost(listOf(early.copy(reminded = true)), emptyMap(), emptySet(), 0))
    }

    @Test fun dueDayRemindsAgainOnlyOnce() {
        val due = reminder(1, days = 0, reminded = true)
        assertEquals(listOf(due), dueRemindersToPost(listOf(due), emptyMap(), emptySet(), 0))
        assertEquals(emptyList(), dueRemindersToPost(listOf(due), emptyMap(), setOf(due.key), 0))
    }

    @Test fun activeSnoozeHoldsAndEndedSnoozeReposts() {
        val due = reminder(1, days = 0, reminded = true)
        assertEquals(emptyList(), dueRemindersToPost(listOf(due), mapOf(due.key to 500L), emptySet(), 499))
        assertEquals(listOf(due), dueRemindersToPost(listOf(due), mapOf(due.key to 500L), setOf(due.key), 500))
    }

    @Test fun soonestDuePostsFirstSoItShowsOnTop() {
        val later = reminder(1, days = 5, reminded = false)
        val today = reminder(2, days = 0, reminded = false, kind = DueKind.CARD)
        val soon = reminder(3, days = 1, reminded = false, kind = DueKind.DEBT)
        assertEquals(listOf(today, soon, later), dueRemindersToPost(listOf(today, later, soon), emptyMap(), emptySet(), 0))
    }

    @Test fun keyChangesWithDueDateAndKind() {
        val bill = reminder(1, days = 2, reminded = false)
        assertEquals("B:1:${bill.dueOn.toEpochDays()}", bill.key)
        assertEquals(false, bill.key == bill.copy(dueOn = bill.dueOn.plusDays(30)).key)
        assertEquals(false, bill.key == bill.copy(kind = DueKind.DEBT).key)
    }

    @Test fun tomorrowIsNotOfferedOnTheDueDay() {
        assertEquals(listOf(DueSnooze.HOUR), snoozeOptions(0))
        assertEquals(listOf(DueSnooze.HOUR, DueSnooze.TOMORROW), snoozeOptions(1))
    }

    @Test fun snoozeEndsInAnHourOrAtTomorrowsReminderTime() {
        val now = Instant.parse("2026-12-20T15:30:00Z") // 23:30 in Manila
        assertEquals(Instant.parse("2026-12-20T16:30:00Z"), snoozeUntil(DueSnooze.HOUR, now, manila))
        assertEquals(Instant.parse("2026-12-21T01:00:00Z"), snoozeUntil(DueSnooze.TOMORROW, now, manila))
        assertEquals(Instant.parse("2026-12-21T01:00:00Z"), snoozeUntil(DueSnooze.TOMORROW, Instant.parse("2026-12-19T23:00:00Z"), manila))
    }

    private fun LocalDate.plusDays(days: Int) = LocalDate.fromEpochDays(toEpochDays() + days)
}
