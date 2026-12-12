package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val TODAY = LocalDate.parse("2030-11-12")
private val EPOCH = Instant.fromEpochMilliseconds(0)
private val SCHEDULE = PaySchedule.MonthDays(listOf(15, 30), WeekendRule.AS_SCHEDULED)

private fun acct(id: Long, type: AccountType = AccountType.BANK, locked: Boolean = false, archived: Boolean = false) =
    Account(id = id, name = "[TEST] $id", type = type, excludedFromBalance = locked, archived = archived)

private fun bill(id: Long, due: String, amount: Long, card: Boolean = false) =
    BillDuePayment(Bill(id = id, name = "[TEST] bill $id", amountMinor = amount, startsOn = LocalDate.parse(due),
        repeat = BillRepeat.ONCE, status = TransactionStatus.CONFIRMED, createdAt = EPOCH), LocalDate.parse(due), card)

private fun row(amount: Long, account: Long, type: TransactionType = TransactionType.EXPENSE,
    status: TransactionStatus = TransactionStatus.NEEDS_REVIEW) =
    Transaction(title = "[TEST]", amountMinor = amount, type = type, status = status, category = "Food",
        occurredAt = TODAY.atStartOfDayIn(TimeZone.UTC), sourceApp = null, captureId = null, accountId = account)

private fun goal(id: Long, ask: Long, accountId: Long? = null, started: String = "2030-10-01") =
    GoalStatus(Goal(id = id, name = "[TEST] goal $id", targetMinor = 10_000_000, plan = GoalPlan.BY_CONTRIBUTION, perCadenceMinor = ask,
        accountId = accountId, createdAt = EPOCH, startedOn = LocalDate.parse(started)), emptyList(), SCHEDULE, TODAY)

private fun GoalStatus.madeOn(day: String) = copy(entries = listOf(GoalEntry(goalId = goal.id, kind = GoalEntryKind.SET_ASIDE, amountMinor = 1, on = LocalDate.parse(day), createdAt = EPOCH)))

private fun estimate(
    schedule: PaySchedule? = SCHEDULE, accounts: List<Account> = listOf(acct(1)), balances: Map<Long, Long> = mapOf(1L to 1_000_000L),
    dues: List<DuePayment> = emptyList(), income: List<ExpectedIncome> = emptyList(), pending: List<Transaction> = emptyList(),
    choices: Set<String> = emptySet(), goals: List<GoalStatus> = emptyList(), later: List<DuePayment> = emptyList(),
) = spendableEstimate(schedule, accounts, balances, dues,
    { from, to -> (dues.filter { !it.overdue(TODAY) } + later).filter { it.dueOn in from..to }.map { CalendarDue(it, paid = false) } },
    goals, income, pending, choices, TODAY)

class SpendableEstimateTest {
    @Test fun subtractsObligationsBeforePaydayOnly() {
        val result = assertIs<SpendableEstimate.Estimate>(estimate(dues = listOf(
            bill(1, "2030-11-14", 200_000), bill(2, "2030-11-15", 300_000), bill(3, "2030-11-10", 50_000))))
        assertEquals(LocalDate.parse("2030-11-15"), result.payday)
        assertEquals(750_000, result.spendableMinor)
    }

    @Test fun cardChargedBillNeverCountsTwice() {
        val result = assertIs<SpendableEstimate.Estimate>(estimate(dues = listOf(bill(1, "2030-11-14", 200_000, card = true))))
        assertEquals(1_000_000, result.spendableMinor)
    }

    @Test fun excludedObligationIsListedButNotCounted() {
        val due = bill(1, "2030-11-14", 200_000)
        val result = assertIs<SpendableEstimate.Estimate>(estimate(dues = listOf(due), choices = setOf(SpendableKeys.due(due))))
        assertEquals(1_000_000, result.spendableMinor)
        assertTrue(result.obligations.single().excluded)
    }

    @Test fun shortfallIsNegativeNotClamped() {
        val result = assertIs<SpendableEstimate.Estimate>(estimate(dues = listOf(bill(1, "2030-11-14", 1_250_000))))
        assertEquals(-250_000, result.spendableMinor)
        assertTrue(result.shortfall)
        assertNull(result.perDayMinor)
    }

    @Test fun cardsLockedArchivedAndOptedOutAccountsAreNotSpending() {
        val accounts = listOf(acct(1), acct(2, AccountType.CARD), acct(3, locked = true), acct(4, archived = true), acct(5), acct(6, AccountType.WALLET))
        val balances = accounts.associate { it.id to 100_000L }
        val result = assertIs<SpendableEstimate.Estimate>(estimate(accounts = accounts, balances = balances, choices = setOf(SpendableKeys.account(5))))
        assertEquals(listOf(1L, 6L), result.accounts.map { it.id })
        assertEquals(200_000, result.balanceMinor)
    }

    @Test fun missingInputsAreNamed() {
        assertEquals(listOf(SpendableMissing.PAY_SCHEDULE), assertIs<SpendableEstimate.InsufficientData>(estimate(schedule = null)).missing)
        assertEquals(listOf(SpendableMissing.SPENDING_ACCOUNT), assertIs<SpendableEstimate.InsufficientData>(estimate(accounts = emptyList())).missing)
    }

    @Test fun pendingRowsAreReportedButNeverCounted() {
        val result = assertIs<SpendableEstimate.Estimate>(estimate(pending = listOf(row(40_000, 1), row(10_000, 1, TransactionType.INCOME),
            row(99, 9), row(5, 1, status = TransactionStatus.CONFIRMED))))
        assertEquals(1_000_000, result.spendableMinor)
        assertEquals(-30_000, result.pendingMinor)
        assertEquals(2, result.pendingCount)
    }

    @Test fun expectedIncomeStaysApartAndOnlyBeforePayday() {
        val soon = ExpectedIncome(name = "[TEST] gig", amountMinor = 500_000, on = LocalDate.parse("2030-11-14"))
        val after = soon.copy(name = "[TEST] later", on = LocalDate.parse("2030-11-15"))
        val result = assertIs<SpendableEstimate.Estimate>(estimate(income = listOf(after, soon)))
        assertEquals(listOf(soon), result.expectedIncome)
        assertEquals(1_000_000, result.spendableMinor)
    }

    @Test fun perDayRoundsDownAndDropsOnPayday() {
        assertEquals(333_333, assertIs<SpendableEstimate.Estimate>(estimate()).perDayMinor)
        val onPayday = spendableEstimate(SCHEDULE, listOf(acct(1)), mapOf(1L to 1_000_000L), emptyList(), { _, _ -> emptyList() }, emptyList(), emptyList(), emptyList(), emptySet(), LocalDate.parse("2030-11-15"))
        assertFalse((onPayday as SpendableEstimate.Estimate).payday == LocalDate.parse("2030-11-15"))
    }

    @Test fun incomeValidationRejectsBlankAndNonPositive() {
        assertFalse(runCatching { ExpectedIncome(name = " ", amountMinor = 1, on = TODAY).validate() }.isSuccess)
        assertFalse(runCatching { ExpectedIncome(name = "x", amountMinor = 0, on = TODAY).validate() }.isSuccess)
    }

    @Test fun everyUnpaidOccurrenceBeforePaydayCounts() {
        val result = assertIs<SpendableEstimate.Estimate>(estimate(dues = listOf(bill(1, "2030-11-13", 100_000)),
            later = listOf(bill(1, "2030-11-14", 100_000))))
        assertEquals(800_000, result.spendableMinor)
    }

    @Test fun excludingOneDatedPaymentKeepsTheNextOne() {
        val first = bill(1, "2030-11-13", 100_000)
        val next = bill(1, "2030-11-14", 100_000)
        val result = assertIs<SpendableEstimate.Estimate>(estimate(dues = listOf(first), later = listOf(next), choices = setOf(SpendableKeys.due(first))))
        assertEquals(900_000, result.spendableMinor)
    }

    @Test fun paidAndCarriedEntriesAreSkipped() {
        val due = bill(1, "2030-11-13", 100_000)
        val result = spendableEstimate(SCHEDULE, listOf(acct(1)), mapOf(1L to 1_000_000L), emptyList(),
            { _, _ -> listOf(CalendarDue(due, paid = true), CalendarDue(due, paid = false, carried = true)) }, emptyList(), emptyList(), emptyList(), emptySet(), TODAY)
        assertEquals(1_000_000, assertIs<SpendableEstimate.Estimate>(result).spendableMinor)
    }

    @Test fun goalReserveCountsThisPeriodsUnmadeSetAside() {
        val on = setOf(SpendableKeys.GOAL_RESERVES)
        val off = assertIs<SpendableEstimate.Estimate>(estimate(goals = listOf(goal(1, 50_000))))
        assertEquals(1_000_000, off.spendableMinor)
        val reserved = assertIs<SpendableEstimate.Estimate>(estimate(goals = listOf(goal(1, 50_000)), choices = on))
        assertEquals(950_000, reserved.spendableMinor)
        assertEquals(50_000, reserved.reserveMinor)
    }

    @Test fun goalReserveSkipsMadeSetAsidesAndOutsideAccounts() {
        val on = setOf(SpendableKeys.GOAL_RESERVES)
        val accounts = listOf(acct(1), acct(2, locked = true))
        val made = goal(1, 50_000).madeOn("2030-11-01")
        val outside = goal(2, 70_000, accountId = 2)
        val inside = goal(3, 20_000, accountId = 1)
        val notStarted = goal(4, 90_000, started = "2030-11-10")
        val result = assertIs<SpendableEstimate.Estimate>(estimate(accounts = accounts, goals = listOf(made, outside, inside, notStarted), choices = on))
        assertEquals(listOf(3L), result.reserves.map { it.goal.id })
        assertEquals(980_000, result.spendableMinor)
    }

    @Test fun partPaidPaymentCountsOnlyWhatIsStillOwed() {
        val remaining = bill(1, "2030-11-13", 60_000)
        val result = spendableEstimate(SCHEDULE, listOf(acct(1)), mapOf(1L to 1_000_000L), listOf(remaining),
            { _, _ -> listOf(CalendarDue(bill(1, "2030-11-13", 100_000), paid = false)) }, emptyList(), emptyList(), emptyList(), emptySet(), TODAY)
        assertEquals(940_000, assertIs<SpendableEstimate.Estimate>(result).spendableMinor)
    }
}
