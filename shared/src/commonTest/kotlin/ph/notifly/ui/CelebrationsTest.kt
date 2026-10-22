package ph.notifly.ui

import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtKind
import ph.notifly.domain.model.DebtStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CelebrationsTest {
    private fun snap(goals: Map<Long, GoalMark> = emptyMap(), debts: Map<Long, DebtMark> = emptyMap()) =
        CelebrationSnapshot(goals, debts)

    private fun goal(saved: Long, target: Long = 10_000) = GoalMark("Trip", saved, target)

    @Test
    fun firstEmissionIsSilent() {
        val after = snap(goals = mapOf(1L to goal(10_000)))
        assertTrue(celebrationsBetween(null, after).isEmpty())
    }

    @Test
    fun goalReachedIsOneBig() {
        val before = snap(goals = mapOf(1L to goal(5_000)))
        val after = snap(goals = mapOf(1L to goal(10_000)))
        val result = celebrationsBetween(before, after)
        assertEquals(1, result.size)
        val c = result.single()
        assertEquals(CelebrationSize.BIG, c.size)
        assertEquals("goal-reached:1", c.key)
        assertEquals("You did it!", c.title)
        assertEquals(10_000L, c.amountMinor)
        assertEquals("goal/1", c.route)
    }

    @Test
    fun milestoneCrossedIsSmall() {
        val before = snap(goals = mapOf(1L to goal(2_000)))
        val after = snap(goals = mapOf(1L to goal(5_500)))
        val result = celebrationsBetween(before, after)
        assertEquals(1, result.size)
        val c = result.single()
        assertEquals(CelebrationSize.SMALL, c.size)
        assertEquals("goal-50:1", c.key)
        assertEquals("50% there", c.title)
        assertNull(c.amountMinor)
    }

    @Test
    fun reachedSkipsMilestone() {
        val before = snap(goals = mapOf(1L to goal(2_000)))
        val after = snap(goals = mapOf(1L to goal(10_000)))
        val result = celebrationsBetween(before, after)
        assertEquals(listOf("goal-reached:1"), result.map { it.key })
    }

    @Test
    fun iOwePaidOffIsBig() {
        val before = snap(debts = mapOf(2L to DebtMark("Loan", false, DebtDirection.I_OWE, 5_000)))
        val after = snap(debts = mapOf(2L to DebtMark("Loan", true, DebtDirection.I_OWE, 10_000)))
        val result = celebrationsBetween(before, after)
        assertEquals(1, result.size)
        val c = result.single()
        assertEquals(CelebrationSize.BIG, c.size)
        assertEquals("debt-paid:2", c.key)
        assertEquals("Paid off!", c.title)
        assertEquals(10_000L, c.amountMinor)
        assertEquals("debt/2", c.route)
    }

    @Test
    fun owedToMePaidBackIsSmall() {
        val before = snap(debts = mapOf(2L to DebtMark("Ana", false, DebtDirection.OWED_TO_ME, 5_000)))
        val after = snap(debts = mapOf(2L to DebtMark("Ana", true, DebtDirection.OWED_TO_ME, 10_000)))
        val result = celebrationsBetween(before, after)
        assertEquals(1, result.size)
        val c = result.single()
        assertEquals(CelebrationSize.SMALL, c.size)
        assertEquals("debt-paid:2", c.key)
        assertEquals("Paid back", c.title)
        assertNull(c.amountMinor)
    }

    @Test
    fun reopenedDebtIsSilent() {
        val before = snap(debts = mapOf(2L to DebtMark("Loan", true, DebtDirection.I_OWE, 10_000)))
        val after = snap(debts = mapOf(2L to DebtMark("Loan", false, DebtDirection.I_OWE, 5_000)))
        assertTrue(celebrationsBetween(before, after).isEmpty())
    }

    @Test
    fun moreThanBulkLimitIsSilent() {
        val before = snap(goals = (1L..4L).associateWith { goal(0) })
        val after = snap(goals = (1L..4L).associateWith { goal(5_000) })
        assertTrue(celebrationsBetween(before, after).isEmpty())
    }

    @Test
    fun newIdOnlyInAfterIsSilent() {
        val before = snap()
        val after = snap(goals = mapOf(9L to goal(6_000)), debts = mapOf(9L to DebtMark("Loan", true, DebtDirection.I_OWE, 10_000)))
        assertTrue(celebrationsBetween(before, after).isEmpty())
    }

    @Test
    fun goalCreatedAlreadyReachedCelebrates() {
        val result = celebrationsBetween(snap(), snap(goals = mapOf(9L to goal(12_000))))
        assertEquals(listOf("goal-reached:9"), result.map { it.key })
    }

    @Test
    fun bigSortsBeforeSmall() {
        val before = snap(
            goals = mapOf(1L to goal(2_000)),
            debts = mapOf(2L to DebtMark("Loan", false, DebtDirection.I_OWE, 5_000)),
        )
        val after = snap(
            goals = mapOf(1L to goal(5_500)),
            debts = mapOf(2L to DebtMark("Loan", true, DebtDirection.I_OWE, 10_000)),
        )
        val result = celebrationsBetween(before, after)
        assertEquals(listOf(CelebrationSize.BIG, CelebrationSize.SMALL), result.map { it.size })
    }

    @Test
    fun debtClosedEarlyWithBalanceLeftCelebratesWithoutAnAmount() {
        fun open(paidOffAt: kotlin.time.Instant?) = DebtStatus(Debt(id = 1, name = "Mama", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN,
            principalMinor = 500_000, totalPayableMinor = 500_000, paidBeforeMinor = 50_000, paidOffAt = paidOffAt,
            createdAt = kotlin.time.Instant.fromEpochMilliseconds(0)), emptyList())
        val before = celebrationSnapshot(emptyList(), listOf(open(null)))
        val after = celebrationSnapshot(emptyList(), listOf(open(kotlin.time.Instant.fromEpochMilliseconds(1))))
        val result = celebrationsBetween(before, after).single()
        assertEquals("debt-paid:1", result.key)
        assertNull(result.amountMinor)
    }

    @Test
    fun debtPaidInFullShowsWhatWasPaid() {
        fun debt(paidBefore: Long) = DebtStatus(Debt(id = 1, name = "Loan", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN,
            principalMinor = 500_000, totalPayableMinor = 500_000, paidBeforeMinor = paidBefore,
            createdAt = kotlin.time.Instant.fromEpochMilliseconds(0)), emptyList())
        val result = celebrationsBetween(celebrationSnapshot(emptyList(), listOf(debt(0))), celebrationSnapshot(emptyList(), listOf(debt(500_000)))).single()
        assertEquals(500_000L, result.amountMinor)
    }

    @Test fun archivedThenRestoredReachedGoalDoesNotReplay() {
        val original = nextCelebrationState(null, snap(goals = mapOf(4L to goal(10_000)))).first
        val archived = nextCelebrationState(original, CelebrationSnapshot(emptyMap(), emptyMap(), original.knownGoalIds)).first
        val restored = nextCelebrationState(archived, snap(goals = mapOf(4L to goal(10_000))))
        assertTrue(restored.second.isEmpty())
    }

    @Test fun deletedThenUndoneReachedGoalDoesNotReplay() {
        val original = nextCelebrationState(null, snap(goals = mapOf(4L to goal(10_000)))).first
        val deleted = nextCelebrationState(original, snap()).first
        val restored = nextCelebrationState(deleted, snap(goals = mapOf(4L to goal(10_000))))
        assertTrue(restored.second.isEmpty())
    }

    @Test fun staggeredRestorationSuppressesCatchupUntilSavedProgressReturns() {
        val original = nextCelebrationState(null, snap(goals = mapOf(4L to goal(10_000)))).first
        val deleted = nextCelebrationState(original, snap()).first
        val restoredAtZero = nextCelebrationState(deleted, snap(goals = mapOf(4L to goal(0))))
        assertTrue(restoredAtZero.second.isEmpty())
        assertEquals(mapOf(4L to 10_000L), restoredAtZero.first.pendingGoalRestorations)

        val caughtUp = nextCelebrationState(restoredAtZero.first, snap(goals = mapOf(4L to goal(10_000))))
        assertTrue(caughtUp.second.isEmpty())
        assertTrue(caughtUp.first.pendingGoalRestorations.isEmpty())

        val withdrawn = nextCelebrationState(caughtUp.first, snap(goals = mapOf(4L to goal(0)))).first
        val completedAgain = nextCelebrationState(withdrawn, snap(goals = mapOf(4L to goal(10_000))))
        assertEquals(listOf("goal-reached:4"), completedAgain.second.map { it.key })
    }

    @Test fun continuouslyPresentGoalCanCelebrateAfterGenuineRecompletion() {
        val completed = nextCelebrationState(null, snap(goals = mapOf(4L to goal(10_000)))).first
        val withdrawn = nextCelebrationState(completed, snap(goals = mapOf(4L to goal(0)))).first
        val completedAgain = nextCelebrationState(withdrawn, snap(goals = mapOf(4L to goal(10_000))))
        assertEquals(listOf("goal-reached:4"), completedAgain.second.map { it.key })
    }

    @Test fun genuinelyNewAlreadyReachedGoalStillCelebrates() {
        val before = nextCelebrationState(null, snap(goals = mapOf(4L to goal(5_000)))).first
        val after = nextCelebrationState(before, snap(goals = mapOf(4L to goal(5_000), 9L to goal(12_000))))
        assertEquals(listOf("goal-reached:9"), after.second.map { it.key })
    }

    @Test fun celebrationHistorySurvivesSnapshotRetryWhileGoalIsAbsent() = runTest {
        var attempts = 0
        val absent = snap()
        val restored = snap(goals = mapOf(4L to goal(10_000), 9L to goal(10_000)))
        val emitted = mutableListOf<String>()
        flow {
            attempts++
            if (attempts == 1) {
                emit(snap(goals = mapOf(4L to goal(10_000))))
                emit(absent)
                error("repository read failed")
            }
            emit(absent)
            emit(restored)
        }.retryOnReadFailure()
            .runningFold<CelebrationSnapshot, Pair<CelebrationSnapshot?, List<Celebration>>>(null to emptyList()) { (before, _), after ->
                nextCelebrationState(before, after)
            }
            .collect { emitted += it.second.map(Celebration::key) }

        assertEquals(listOf("goal-reached:9"), emitted)
        assertEquals(2, attempts)
    }

    @Test fun observationRetriesExceptionsAndKeepsLastValueUntilRecovery() = runTest {
        var attempts = 0
        val observed = mutableListOf<String>()
        val collector = launch {
            flow {
                attempts++
                emit("last-known")
                if (attempts == 1) error("repository read failed")
                emit("recovered")
            }.retryOnReadFailure().collect { observed += it }
        }
        runCurrent()
        assertEquals(listOf("last-known"), observed)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf("last-known", "last-known", "recovered"), observed)
        collector.cancel()
    }

    @Test fun observationCancellationDoesNotRetry() = runTest {
        var attempts = 0
        assertFailsWith<CancellationException> {
            flow<Unit> { attempts++; throw CancellationException("collector stopped") }
                .retryOnReadFailure().collect {}
        }
        assertEquals(1, attempts)
    }

    @Test fun finalCardBillingDoesNotCountAsRepaymentCelebration() {
        val cardPlan = Debt(id = 3, name = "Card plan", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
            principalMinor = 500, totalPayableMinor = 500, installmentMinor = 500, installmentCount = 1,
            firstDueOn = kotlinx.datetime.LocalDate(2025, 1, 1), cardAccountId = 7,
            createdAt = kotlin.time.Instant.fromEpochMilliseconds(0))
        val before = DebtStatus(cardPlan, emptyList(), today = kotlinx.datetime.LocalDate(2024, 12, 31))
        val after = DebtStatus(cardPlan, emptyList(), today = kotlinx.datetime.LocalDate(2025, 1, 1))
        assertTrue(celebrationsBetween(celebrationSnapshot(emptyList(), listOf(before)), celebrationSnapshot(emptyList(), listOf(after))).isEmpty())
    }

}
