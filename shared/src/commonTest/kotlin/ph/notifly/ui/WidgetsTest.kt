package ph.notifly.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.time.Instant
import ph.notifly.domain.model.Account
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.BillRepeat
import ph.notifly.domain.model.CapturedDraft
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.model.StatementStatus
import ph.notifly.domain.model.Debt
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtKind
import ph.notifly.domain.model.DebtStatus
import ph.notifly.domain.model.PaySchedule
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.WeekendRule
import ph.notifly.domain.model.nextCardDue

class WidgetsTest {
    private val zone = TimeZone.UTC
    private val today = LocalDate(2026, 10, 14) // a Wednesday
    private val created = Instant.fromEpochMilliseconds(0)

    private fun at(day: String, hour: Int = 12) = LocalDate.parse(day).atTime(LocalTime(hour, 0)).toInstant(zone)

    private fun row(id: Long, day: String, amountMinor: Long, hour: Int = 12, captureId: Long? = id,
        status: TransactionStatus = TransactionStatus.CONFIRMED, type: TransactionType = TransactionType.EXPENSE, feeMinor: Long = 0) =
        Transaction(id = id, title = "[TEST] row $id", amountMinor = amountMinor, type = type, status = status, category = "Food",
            occurredAt = at(day, hour), sourceApp = "test.app", captureId = captureId, accountId = 1, feeMinor = feeMinor)

    @Test
    fun capturesKeepTodaysCapturesAndDraftsNewestFirst() {
        val rows = listOf(
            row(1, "2026-10-14", 100, hour = 9),
            row(2, "2026-10-14", 200, hour = 11, status = TransactionStatus.NEEDS_REVIEW),
            row(3, "2026-10-14", 300, captureId = null),  // manual entry
            row(4, "2026-10-13", 400),                    // yesterday
        )
        val drafts = listOf(CapturedDraft(id = 7, title = "[TEST] draft", amountMinor = 500, type = TransactionType.EXPENSE,
            inbound = null, occurredAt = at("2026-10-14", 10), sourceApp = "test.app"))
        val captures = capturesOn(rows, drafts, today, zone)
        assertEquals(listOf("edit/2", "draft/7", "edit/1"), captures.map { it.route })
        assertEquals(listOf(false, false, true), captures.map { it.confirmed })
    }

    @Test
    fun cardDueClampsToShortMonthsAndRollsForward() {
        assertEquals(LocalDate(2026, 10, 20), nextCardDue(20, today))
        assertEquals(LocalDate(2026, 10, 14), nextCardDue(14, today))
        assertEquals(LocalDate(2026, 11, 3), nextCardDue(3, today))
        assertEquals(LocalDate(2027, 2, 28), nextCardDue(31, LocalDate(2027, 2, 1)))
    }

    @Test
    fun duesMergeSourcesOverdueFirstWithinFiveDays() {
        fun bill(id: Long, name: String, startsOn: String, accountId: Long? = null) = Bill(id = id, name = name, amountMinor = 1_000,
            accountId = accountId, startsOn = LocalDate.parse(startsOn), repeat = BillRepeat.MONTHLY,
            status = TransactionStatus.CONFIRMED, createdAt = created)
        val bills = listOf(
            bill(1, "[TEST] Late", "2026-10-10"),
            bill(2, "[TEST] Edge", "2026-10-19"),   // today + 5: inside
            bill(3, "[TEST] Far", "2026-10-20"),    // today + 6: outside
            bill(4, "[TEST] Card bill", "2026-10-25", accountId = 9),
            bill(5, "[TEST] Detected", "2026-10-15").copy(status = TransactionStatus.NEEDS_REVIEW),
        )
        val debt = DebtStatus(Debt(id = 3, name = "[TEST] Loan", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
            principalMinor = 10_000, totalPayableMinor = 10_000, installmentMinor = 2_500, installmentCount = 4,
            repeat = BillRepeat.MONTHLY, firstDueOn = LocalDate(2026, 10, 16), createdAt = created), emptyList())
        val card = AccountBalance(Account(id = 8, name = "[TEST] Card", type = AccountType.CARD, dueDate = 17), 42_000)
        val billedCard = AccountBalance(Account(id = 9, name = "[TEST] Billed card", type = AccountType.CARD, dueDate = 15), 1_000)
        val paidCard = AccountBalance(Account(id = 10, name = "[TEST] Paid card", type = AccountType.CARD, dueDate = 15), 0)

        val dues = duesWithin(bills, listOf(debt), listOf(card, billedCard, paidCard), today)
        assertEquals(listOf("[TEST] Late", "[TEST] Billed card", "[TEST] Loan", "[TEST] Card", "[TEST] Edge"), dues.map { it.name })
        assertEquals(listOf("bills", "account/9", "debt/3", "account/8", "bills"), dues.map { it.route })
        assertEquals(42_000, dues[3].amountMinor)
        assertEquals(listOf(false, true, false, true, false), dues.map { it.owed })
    }

    @Test
    fun replacedBillIsNotListedAndCardChargedBillIs() {
        fun bill(id: Long, name: String, accountId: Long? = null, replacedByDebtId: Long? = null) = Bill(id = id, name = name,
            amountMinor = 1_000, accountId = accountId, startsOn = LocalDate(2026, 10, 15), repeat = BillRepeat.MONTHLY,
            status = TransactionStatus.CONFIRMED, createdAt = created, replacedByDebtId = replacedByDebtId)
        val bills = listOf(bill(1, "[TEST] Replaced", replacedByDebtId = 5), bill(2, "[TEST] On card", accountId = 9))
        val card = AccountBalance(Account(id = 9, name = "[TEST] Card", type = AccountType.CARD), 0)
        assertEquals(listOf("[TEST] On card"), duesWithin(bills, emptyList(), listOf(card), today).map { it.name })
    }

    @Test
    fun cardDuesLeaveOutInstallmentsNotBilledYet() {
        // ₱12,000 owed on the card, ₱9,000 of it a plan's three installments still to bill.
        val plan = Debt(id = 4, name = "[TEST] Phone", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
            principalMinor = 1_200_000, totalPayableMinor = 1_200_000, installmentMinor = 300_000, installmentCount = 4,
            repeat = BillRepeat.MONTHLY, firstDueOn = LocalDate(2026, 10, 5), createdAt = created, cardAccountId = 8)
        val card = AccountBalance(Account(id = 8, name = "[TEST] Card", type = AccountType.CARD, dueDate = 17), 1_200_000)
        // Built without a date: the dues list bills it as of today itself.
        val dues = duesWithin(emptyList(), listOf(DebtStatus(plan, emptyList())), listOf(card), today)
        assertEquals(listOf("[TEST] Card"), dues.map { it.name })
        assertEquals(300_000, dues.single().amountMinor)
        // Once every billed installment is paid, the card drops off even though it still holds the plan.
        val paid = card.copy(estimate = 900_000)
        assertEquals(emptyList(), duesWithin(emptyList(), listOf(DebtStatus(plan, emptyList())), listOf(paid), today))
    }

    private val day2030 = LocalDate(2030, 6, 10)

    private fun statusFor(cardId: Long, dueOn: LocalDate, closingMinor: Long, paidMinor: Long = 0) = StatementStatus(
        CardStatement(cardAccountId = cardId, closingOn = LocalDate(2030, 5, 20), closingBalanceMinor = closingMinor,
            minimumDueMinor = 0, dueOn = dueOn), paidMinor, LocalDate(2030, 6, 20), current = true)

    private fun testCard(id: Long, estimate: Long, archived: Boolean = false) =
        AccountBalance(Account(id = id, name = "[TEST] Card $id", type = AccountType.CARD, dueDate = 14, archived = archived), estimate)

    @Test
    fun statementCardShowsAmountStillDueNotTheEstimate() {
        val dues = duesWithin(emptyList(), emptyList(), listOf(testCard(8, 900_000)), day2030,
            statements = mapOf(8L to statusFor(8, LocalDate(2030, 6, 12), 500_000, paidMinor = 100_000)))
        assertEquals(listOf("account/8"), dues.map { it.route })
        assertEquals(LocalDate(2030, 6, 12), dues.single().dueOn)
        assertEquals(400_000, dues.single().amountMinor)
        assertEquals(false, dues.single().owed)
    }

    @Test
    fun paidStatementDropsCardThatStillHasDebt() {
        val dues = duesWithin(emptyList(), emptyList(), listOf(testCard(8, 900_000)), day2030,
            statements = mapOf(8L to statusFor(8, LocalDate(2030, 6, 12), 500_000, paidMinor = 500_000)))
        assertEquals(emptyList(), dues)
    }

    @Test
    fun overdueStatementIsListed() {
        val dues = duesWithin(emptyList(), emptyList(), listOf(testCard(8, 900_000)), day2030,
            statements = mapOf(8L to statusFor(8, LocalDate(2030, 6, 8), 500_000)))
        assertEquals(listOf(LocalDate(2030, 6, 8)), dues.map { it.dueOn })
        assertEquals(false, dues.single().owed)
    }

    @Test
    fun cardWithoutStatementStillShowsOwed() {
        val dues = duesWithin(emptyList(), emptyList(), listOf(testCard(8, 900_000), testCard(9, 700_000)), day2030,
            statements = mapOf(9L to statusFor(9, LocalDate(2030, 6, 12), 500_000)))
        // Card 9's statement is due on the 12th, before card 8's due day on the 14th.
        assertEquals(listOf("account/9", "account/8"), dues.map { it.route })
        assertEquals(listOf(false, true), dues.map { it.owed })
        assertEquals(900_000, dues.last().amountMinor)
    }

    @Test
    fun archivedStatementCardAndFarStatementAreLeftOut() {
        val dues = duesWithin(emptyList(), emptyList(), listOf(testCard(8, 900_000, archived = true), testCard(9, 700_000)), day2030,
            statements = mapOf(8L to statusFor(8, LocalDate(2030, 6, 12), 500_000), 9L to statusFor(9, LocalDate(2030, 6, 16), 500_000)))
        assertEquals(emptyList(), dues)
    }

    @Test
    fun fortnightBudgetCountsConfirmedSpendAndKeepsPendingApart() {
        // Paid every other Monday from Oct 5: this period runs Oct 5 to Oct 18.
        val schedule = budgetSchedule(BudgetCadence.FORTNIGHTLY, LocalDate(2026, 10, 5), null)
        val rows = listOf(
            row(1, "2026-10-05", 1_000),
            row(2, "2026-10-14", 2_000),
            row(3, "2026-10-04", 9_999),                                                    // previous period
            row(4, "2026-10-13", 700, status = TransactionStatus.NEEDS_REVIEW),
            row(5, "2026-10-12", 50_000, type = TransactionType.INCOME),
            row(6, "2026-10-12", 80_000, type = TransactionType.TRANSFER, feeMinor = 15),  // fee counts, principal doesn't
        )
        val drafts = listOf(
            CapturedDraft(title = "[TEST] draft", amountMinor = 300, type = TransactionType.EXPENSE, inbound = null,
                occurredAt = at("2026-10-14"), sourceApp = "test.app"),
            CapturedDraft(title = "[TEST] old draft", amountMinor = 4_000, type = TransactionType.EXPENSE, inbound = null,
                occurredAt = at("2026-10-01"), sourceApp = "test.app"),
        )
        val left = budgetLeft(rows, drafts, schedule, 10_000, today, zone)
        assertEquals(LocalDate(2026, 10, 5), left.period.start)
        assertEquals(LocalDate(2026, 10, 19), left.period.next)
        assertEquals(3_015, left.spentMinor)
        assertEquals(1_000, left.pendingMinor)
        assertEquals(6_985, left.leftMinor)
        assertEquals(5, left.daysLeft)
        assertEquals(1_397, left.perDayMinor)
    }

    @Test
    fun payScheduleCadenceFollowsTheSavedScheduleAndMonthlyUsesTheAnchorDay() {
        val pay = PaySchedule.MonthDays(listOf(15, 30), WeekendRule.FRIDAY_BEFORE)
        assertEquals(pay, budgetSchedule(BudgetCadence.PAY_SCHEDULE, today, pay))
        assertEquals(PaySchedule.MonthDays(listOf(6), WeekendRule.AS_SCHEDULED), budgetSchedule(BudgetCadence.MONTHLY, LocalDate(2026, 9, 6), null))
    }

    @Test
    fun overspendLeavesNothingPerDay() {
        val schedule = budgetSchedule(BudgetCadence.WEEKLY, LocalDate(2026, 10, 12), null)
        val left = budgetLeft(listOf(row(1, "2026-10-13", 12_000)), emptyList(), schedule, 10_000, today, zone)
        assertEquals(-2_000, left.leftMinor)
        assertEquals(0, left.perDayMinor)
    }

    @Test
    fun proratesTheMonthlyCapByPeriodLength() {
        val schedule = budgetSchedule(BudgetCadence.FORTNIGHTLY, LocalDate(2026, 10, 5), null)
        val period = budgetLeft(emptyList(), emptyList(), schedule, 1, today, zone).period
        assertEquals(1_380_821, proratedLimit(3_000_000, period, BudgetCadence.FORTNIGHTLY))
        assertEquals(3_000_000, proratedLimit(3_000_000, period, BudgetCadence.MONTHLY))
    }
}
