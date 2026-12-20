package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun day(text: String) = LocalDate.parse(text)

// Paydays on the 15th and 30th: Mar 15, Mar 30, Apr 15, Apr 30 ...
private val MONTH_DAYS = PaySchedule.MonthDays(listOf(15, 30), WeekendRule.AS_SCHEDULED)

// Fortnightly from Fri Jan 2 2026: Jan 16, Jan 30, Feb 13 ...
private val FORTNIGHTLY = PaySchedule.EveryWeeks(day("2026-01-02"), 2, WeekendRule.AS_SCHEDULED)

private fun goal(
    name: String = "Emergency fund",
    target: Long = 1_000_000,
    plan: GoalPlan = GoalPlan.BY_DATE,
    deadline: LocalDate? = day("2026-04-15"),
    perCadence: Long? = null,
    cadence: GoalCadence = GoalCadence.EVERY_PAYDAY,
    paused: Boolean = false,
) = Goal(id = 1, name = name, targetMinor = target, plan = plan, deadline = deadline, perCadenceMinor = perCadence,
    cadence = cadence, paused = paused, createdAt = Instant.fromEpochMilliseconds(0), startedOn = day("2026-03-01"))

private fun entry(kind: GoalEntryKind, amount: Long, on: String) =
    GoalEntry(goalId = 1, kind = kind, amountMinor = amount, on = day(on), createdAt = Instant.fromEpochMilliseconds(0))

private fun status(goal: Goal, vararg entries: GoalEntry, schedule: PaySchedule? = MONTH_DAYS, today: LocalDate = day("2026-03-01")) =
    GoalStatus(goal, entries.toList(), schedule, today)

class GoalsTest {
    @Test fun `by-date ask rounds up to whole peso`() {
        // ₱10,000 over 3 paydays: 333,334 centavos rounds up to ₱3,334.
        assertEquals(333_400, status(goal()).askMinor)
    }

    @Test fun `by-date ask recomputes from what is left`() {
        val s = status(goal(), entry(GoalEntryKind.SET_ASIDE, 300_000, "2026-03-15"), today = day("2026-03-16"))
        // Mar 30 and Apr 15 remain: 700,000 over 2 paydays.
        assertEquals(350_000, s.askMinor)
    }

    @Test fun `withdrawal reduces saved and never goes below zero`() {
        val s = status(goal(), entry(GoalEntryKind.SET_ASIDE, 500_000, "2026-03-15"), entry(GoalEntryKind.WITHDRAWAL, 200_000, "2026-03-16"))
        assertEquals(300_000, s.savedMinor)
        assertEquals(700_000, s.remainingMinor)
        assertEquals(0, status(goal(), entry(GoalEntryKind.WITHDRAWAL, 800_000, "2026-03-16")).savedMinor)
    }

    @Test fun `reached when saved meets target and reports overshoot`() {
        val s = status(goal(), entry(GoalEntryKind.SET_ASIDE, 1_200_000, "2026-03-15"))
        assertEquals(GoalState.REACHED, s.state)
        assertEquals(200_000, s.overMinor)
        assertNull(s.askMinor)
    }

    @Test fun `overdue after the deadline and when no paydays are left before it`() {
        assertEquals(GoalState.OVERDUE, status(goal(), today = day("2026-04-16")).state)
        assertEquals(GoalState.OVERDUE, status(goal(deadline = day("2026-03-20")), today = day("2026-03-16")).state)
    }

    @Test fun `needs schedule when no schedule is set`() {
        assertEquals(GoalState.NEEDS_SCHEDULE, status(goal(), schedule = null).state)
    }

    @Test fun `monthly cadence skips the rest of a month already past its first payday`() {
        // Mar 15 is already behind us, so March has no monthly day; April's first payday is Apr 15.
        val s = status(goal(cadence = GoalCadence.MONTHLY, deadline = day("2026-04-30")), today = day("2026-03-20"))
        assertEquals(listOf(day("2026-04-15")), s.daysLeft)
    }

    @Test fun `by-contribution finishes on the nth payday`() {
        // ₱10,000 at ₱3,000 per payday is 4 paydays: Mar 15, Mar 30, Apr 15, Apr 30.
        val s = status(goal(plan = GoalPlan.BY_CONTRIBUTION, deadline = null, perCadence = 300_000))
        assertEquals(day("2026-04-30"), s.finishOn)
        assertFalse(s.overCap)
    }

    @Test fun `by-contribution counts fortnightly paydays`() {
        // Mar 13, Mar 27, Apr 10, Apr 24: the 4th is Apr 24.
        val s = status(goal(plan = GoalPlan.BY_CONTRIBUTION, deadline = null, perCadence = 300_000), schedule = FORTNIGHTLY)
        assertEquals(day("2026-04-24"), s.finishOn)
    }

    @Test fun `by-contribution is over cap when it cannot finish within fifty years`() {
        val s = status(goal(target = 100_000_000_000, plan = GoalPlan.BY_CONTRIBUTION, deadline = null, perCadence = 1))
        assertNull(s.finishOn)
        assertTrue(s.overCap)
    }

    @Test fun `milestones report the highest percent crossed`() {
        assertEquals(50, milestoneCrossed(20, 55, 100))
        assertEquals(75, milestoneCrossed(74, 75, 100))
        assertNull(milestoneCrossed(80, 100, 100))
    }

    @Test fun `cadence matters only when a month has more than one payday`() {
        assertFalse(PaySchedule.MonthDays(listOf(15), WeekendRule.AS_SCHEDULED).cadenceMatters(day("2026-03-01")))
        assertTrue(MONTH_DAYS.cadenceMatters(day("2026-03-01")))
    }

    @Test fun `validate rejects a blank name and a by-date goal without a deadline`() {
        assertFailsWith<IllegalArgumentException> { goal(name = "  ").validate() }
        assertFailsWith<IllegalArgumentException> { goal(deadline = null).validate() }
    }
    @Test fun `next set-aside is the next payday with the amount it asks`() {
        assertEquals(PlannedSetAside(goal(), day("2026-03-15"), 333_400), status(goal()).nextSetAside)
    }

    @Test fun `recording today's set-aside moves next set-aside to the following payday`() {
        val s = status(goal(), entry(GoalEntryKind.SET_ASIDE, 300_000, "2026-03-15"), today = day("2026-03-15"))
        // Mar 30 and Apr 15 remain for the 700,000 left.
        assertEquals(PlannedSetAside(goal(), day("2026-03-30"), 350_000), s.nextSetAside)
        assertEquals(350_000, s.askMinor)
        val early = entry(GoalEntryKind.SET_ASIDE, 300_000, "2026-03-14").copy(reminderOn = day("2026-03-15"))
        assertEquals(day("2026-03-30"), status(goal(), early, today = day("2026-03-15")).nextSetAside?.on)
    }

    @Test fun `finish date and next set-aside agree after recording on payday`() {
        val byAmount = goal(plan = GoalPlan.BY_CONTRIBUTION, deadline = null, perCadence = 500_000)
        val s = status(byAmount, entry(GoalEntryKind.SET_ASIDE, 500_000, "2026-03-15"), today = day("2026-03-15"))
        assertEquals(day("2026-03-30"), s.nextSetAside?.on)
        assertEquals(day("2026-03-30"), s.finishOn)
    }

    @Test fun `next set-aside caps a per-payday plan at what is left and is absent when not active`() {
        val byAmount = goal(plan = GoalPlan.BY_CONTRIBUTION, deadline = null, perCadence = 200_000)
        assertEquals(50_000, status(byAmount, entry(GoalEntryKind.SET_ASIDE, 950_000, "2026-03-01")).nextSetAside?.amountMinor)
        assertNull(status(goal(paused = true)).nextSetAside)
        assertNull(status(goal(), schedule = null).nextSetAside)
        assertNull(status(goal(), entry(GoalEntryKind.SET_ASIDE, 1_000_000, "2026-03-01")).nextSetAside)
    }

    @Test fun `set-asides total by account label, unknown labels counting as none`() {
        fun kept(id: Long, accountId: Long?, amount: Long) = goal().copy(id = id, accountId = accountId).let { g ->
            GoalStatus(g, if (amount > 0) listOf(entry(GoalEntryKind.SET_ASIDE, amount, "2026-03-01").copy(goalId = id)) else emptyList(), MONTH_DAYS, day("2026-03-01"))
        }
        val totals = setAsideByAccount(listOf(kept(1, 7, 100_000), kept(2, 7, 50_000), kept(3, 8, 400_000), kept(4, null, 30_000),
            kept(5, 99, 20_000), kept(6, 7, 0)), known = setOf(7L, 8L))
        assertEquals(listOf(SetAsideByAccount(8, 400_000, 1), SetAsideByAccount(7, 150_000, 2), SetAsideByAccount(null, 50_000, 2)), totals)
    }
}
