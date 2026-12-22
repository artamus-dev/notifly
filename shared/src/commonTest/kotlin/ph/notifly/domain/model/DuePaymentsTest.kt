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

private val ZONE = TimeZone.of("Asia/Manila")
private val TODAY = LocalDate.parse("2030-11-12")
private fun day(text: String) = LocalDate.parse(text)
private val EPOCH = Instant.fromEpochMilliseconds(0)

private fun card(id: Long = 7, dueDate: Int? = 25, archived: Boolean = false) =
    Account(id = id, name = "[TEST] Card $id", type = AccountType.CARD, dueDate = dueDate, statementDate = 5, archived = archived)

private fun bill(name: String, due: String, amount: Long = 100_000, accountId: Long? = null,
    status: TransactionStatus = TransactionStatus.CONFIRMED, replacedBy: Long? = null, id: Long = 0) =
    Bill(id = id, name = name, amountMinor = amount, accountId = accountId, startsOn = day(due), repeat = BillRepeat.ONCE,
        status = status, replacedByDebtId = replacedBy, createdAt = EPOCH)

private fun statement(balance: Long = 1_000_000, due: String = "2030-11-25", closing: String = "2030-11-05", cardId: Long = 7) =
    CardStatement(cardAccountId = cardId, closingOn = day(closing), closingBalanceMinor = balance, minimumDueMinor = 0, dueOn = day(due))

private fun stmtStatus(statement: CardStatement, paid: Long = 0, current: Boolean = true) =
    StatementStatus(statement, paid, statement.dueOn, current)

private fun payment(amount: Long, on: String = "2030-11-10", type: TransactionType = TransactionType.TRANSFER, to: Long? = 7) =
    Transaction(title = "[TEST] payment", amountMinor = amount, currency = "PHP", type = type, status = TransactionStatus.CONFIRMED,
        category = "Transfer", occurredAt = day(on).atStartOfDayIn(ZONE), sourceApp = null, captureId = null, accountId = 1,
        toAccountId = to, feeMinor = 0)

private fun plan(name: String = "[TEST] Phone", first: String = "2030-11-20", each: Long = 33_334, count: Int = 3,
    total: Long = 100_000, cardId: Long? = null, paid: List<Transaction> = emptyList()) =
    DebtStatus(Debt(name = name, direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT, principalMinor = total,
        totalPayableMinor = total, installmentMinor = each, installmentCount = count, repeat = BillRepeat.MONTHLY,
        firstDueOn = day(first), cardAccountId = cardId, createdAt = EPOCH), paid, today = TODAY)

private fun due(bills: List<Bill> = emptyList(), debts: List<DebtStatus> = emptyList(), cards: List<CardOwed> = emptyList(),
    statements: List<StatementStatus> = emptyList(), today: LocalDate = TODAY) = duePayments(bills, debts, cards, statements, today)

class DuePaymentsTest {
    @Test fun `a bill charged to a card is listed but not totaled and a cash bill is`() {
        val list = due(listOf(bill("Netflix", "2030-11-15", 50_000, accountId = 7), bill("Rent", "2030-11-16", 20_000)),
            cards = listOf(CardOwed(card(), 0)))
        assertEquals(2, list.size)
        assertTrue((list[0] as BillDuePayment).chargedToCard)
        assertFalse(list[0].counted)
        assertTrue(list[1].counted)
        val summary = list.summary(TODAY)
        assertEquals(20_000, summary.dueSoonMinor)
        assertEquals(1, summary.dueSoonCount)
        assertEquals("Rent", summary.next?.name)
    }

    @Test fun `a replaced bill is excluded everywhere`() {
        val replaced = bill("Old plan", "2030-11-15", replacedBy = 5, id = 1)
        val detected = bill("Maybe", "2030-11-15", status = TransactionStatus.NEEDS_REVIEW, replacedBy = 5, id = 2)
        assertTrue(due(listOf(replaced)).isEmpty())
        assertTrue(dueCalendar(listOf(replaced), emptyList(), emptyList(), emptyList(), emptyList(), TODAY, day("2030-11-01"), day("2030-11-30")).isEmpty())
        assertEquals(0, dueNeedingAttention(emptyList(), listOf(replaced, detected), TODAY))
        val live = bill("Maybe", "2030-11-15", status = TransactionStatus.NEEDS_REVIEW, id = 3)
        assertEquals(1, dueNeedingAttention(emptyList(), listOf(replaced, live), TODAY))
    }

    @Test fun `attention counts overdue charged-to-card bills and detections`() {
        val list = due(listOf(bill("Netflix", "2030-11-01", accountId = 7)), cards = listOf(CardOwed(card(), 0)))
        assertEquals(1, dueNeedingAttention(list, emptyList(), TODAY))
        assertEquals(3, dueNeedingAttention(list, emptyList(), TODAY, statementDrafts = 2))
        val lateLoan = InstallmentDuePayment(plan(first = "2030-10-01", each = 30_000, total = 90_000), InstallmentDue(0, day("2030-10-01"), 30_000))
        assertEquals(1, dueNeedingAttention(list + lateLoan, emptyList(), TODAY))
    }

    @Test fun `a current statement is due on its due date for what is still due`() {
        val s = stmtStatus(statement(), paid = 400_000)
        val entry = due(cards = listOf(CardOwed(card(), 5_000)), statements = listOf(s)).single() as CardDuePayment
        assertEquals(day("2030-11-25"), entry.dueOn)
        assertEquals(600_000, entry.amountMinor)
        assertFalse(entry.owed)
        assertFalse(entry.overdue(TODAY))
    }

    @Test fun `a current statement is overdue once its due date passes`() {
        val s = stmtStatus(statement())
        val today = day("2030-11-26")
        val entry = due(cards = listOf(CardOwed(card(), 0)), statements = listOf(s), today = today).single()
        assertTrue(entry.overdue(today))
        assertEquals(1, dueNeedingAttention(listOf(entry), emptyList(), today))
        assertEquals(1_000_000, listOf(entry).summary(today).overdueMinor)
    }

    @Test fun `a fully paid current statement is omitted and never falls back to the estimate`() {
        val s = stmtStatus(statement(), paid = 1_000_000)
        assertTrue(due(cards = listOf(CardOwed(card(), 500_000)), statements = listOf(s)).isEmpty())
    }

    @Test fun `an owed card is the estimate minus unbilled card plans and is never overdue`() {
        val unbilled = plan(first = "2031-01-20", each = 30_000, total = 90_000, cardId = 7)
        val entry = due(debts = listOf(unbilled), cards = listOf(CardOwed(card(), 100_000))).single() as CardDuePayment
        assertTrue(entry.owed)
        assertEquals(10_000, entry.amountMinor)
        assertEquals(day("2030-11-25"), entry.dueOn)
        assertFalse(entry.overdue(day("2031-06-01")))
    }

    @Test fun `an owed card rolls to next month after its due day`() {
        val today = day("2030-11-26")
        assertEquals(day("2030-12-25"), nextCardDue(25, today))
        assertEquals(day("2030-11-26"), nextCardDue(26, today))
    }

    @Test fun `an owed card is omitted when nothing is left to pay or it has no due day`() {
        val unbilled = plan(first = "2031-01-20", each = 30_000, total = 90_000, cardId = 7)
        assertTrue(due(debts = listOf(unbilled), cards = listOf(CardOwed(card(), 90_000))).isEmpty())
        assertTrue(due(cards = listOf(CardOwed(card(), -1))).isEmpty())
        assertTrue(due(cards = listOf(CardOwed(card(dueDate = null), 100_000))).isEmpty())
        assertTrue(due(cards = listOf(CardOwed(card(archived = true), 100_000))).isEmpty())
    }

    @Test fun `summary totals overdue apart and includes day 30 but not day 31`() {
        val list = due(listOf(
            bill("Late", "2030-11-10", 10_000), bill("Edge", "2030-12-12", 20_000),
            bill("Past edge", "2030-12-13", 40_000), bill("Today", "2030-11-12", 80_000)))
        val s = list.summary(TODAY)
        assertEquals(10_000, s.overdueMinor)
        assertEquals(1, s.overdueCount)
        assertEquals(100_000, s.dueSoonMinor)
        assertEquals(2, s.dueSoonCount)
        assertEquals("Today", s.next?.name)
        assertNull(emptyList<DuePayment>().summary(TODAY).next)
    }

    @Test fun `next skips entries that are not counted`() {
        val list = due(listOf(bill("Netflix", "2030-11-13", accountId = 7), bill("Rent", "2030-11-20")), cards = listOf(CardOwed(card(), 0)))
        assertEquals("Rent", list.summary(TODAY).next?.name)
    }

    @Test fun `grouped splits overdue, this week through today plus 6, and later`() {
        val g = due(listOf(bill("A", "2030-11-11"), bill("B", "2030-11-12"), bill("C", "2030-11-18"), bill("D", "2030-11-19"))).grouped(TODAY)
        assertEquals(listOf("A"), g.overdue.map { it.name })
        assertEquals(listOf("B", "C"), g.thisWeek.map { it.name })
        assertEquals(listOf("D"), g.later.map { it.name })
        assertEquals(4, g.all.size)
    }

    @Test fun `calendar installments stay exact when the total is not each times count`() {
        val entries = dueCalendar(emptyList(), emptyList(), listOf(plan()), emptyList(), emptyList(), TODAY, day("2030-11-01"), day("2031-02-28"))
        assertEquals(listOf(33_334L, 33_334L, 33_332L), entries.map { it.payment.amountMinor })
        assertTrue(entries.all { it.payment is InstallmentDuePayment && !it.paid })
    }

    @Test fun `calendar marks installments covered by payments as paid`() {
        val paid = plan(paid = listOf(payment(33_334, type = TransactionType.EXPENSE, to = null)))
        val entries = dueCalendar(emptyList(), emptyList(), listOf(paid), emptyList(), emptyList(), TODAY, day("2030-11-01"), day("2031-02-28"))
        assertEquals(listOf(true, false, false), entries.map { it.paid })
        assertEquals(CalendarTotals(dueMinor = 66_666, paidMinor = 33_334), entries.totals())
    }

    @Test fun `calendar leaves out a card plan and respects the range`() {
        val inRange = dueCalendar(emptyList(), emptyList(), listOf(plan(), plan("[TEST] Card plan", cardId = 7)), emptyList(), emptyList(),
            TODAY, day("2030-12-01"), day("2030-12-31"))
        assertEquals(1, inRange.size)
        assertEquals(day("2030-12-20"), inRange.single().payment.dueOn)
    }

    @Test fun `calendar statements carry their outcome amounts and totals skip carried and uncounted`() {
        val paid = stmtStatus(statement(1_000_000, due = "2030-11-05", closing = "2030-10-05"), paid = 1_000_000, current = false)
        val due = stmtStatus(statement(1_000_000, due = "2030-11-20"), paid = 400_000)
        val partly = stmtStatus(statement(300_000, due = "2030-11-10", closing = "2030-10-10"), paid = 100_000, current = false)
        val unpaid = stmtStatus(statement(200_000, due = "2030-11-15", closing = "2030-10-15"), paid = 0, current = false)
        val charged = bill("Netflix", "2030-11-12", 50_000, accountId = 7)
        val entries = dueCalendar(listOf(charged), emptyList(), emptyList(), listOf(CardOwed(card(), 0)),
            listOf(paid, due, partly, unpaid), TODAY, day("2030-11-01"), day("2030-11-30"))
        val byDue = entries.filter { it.payment is CardDuePayment }.associateBy { it.payment.dueOn.toString() }
        assertTrue(byDue.getValue("2030-11-05").paid)
        assertEquals(1_000_000, byDue.getValue("2030-11-05").payment.amountMinor)
        assertEquals(600_000, byDue.getValue("2030-11-20").payment.amountMinor)
        assertFalse(byDue.getValue("2030-11-20").paid)
        assertTrue(byDue.getValue("2030-11-10").carried)
        assertEquals(300_000, byDue.getValue("2030-11-10").payment.amountMinor)
        assertTrue(byDue.getValue("2030-11-15").carried)
        assertEquals(200_000, byDue.getValue("2030-11-15").payment.amountMinor)
        assertEquals(CalendarTotals(dueMinor = 600_000, paidMinor = 1_000_000), entries.totals())
        assertIs<BillDuePayment>(entries.first { it.payment.dueOn == day("2030-11-12") }.payment)
    }

    @Test fun `calendar adds owed cards without a statement`() {
        val entries = dueCalendar(emptyList(), emptyList(), emptyList(), listOf(CardOwed(card(), 80_000)), emptyList(),
            TODAY, day("2030-11-01"), day("2030-11-30"))
        val owed = entries.single().payment as CardDuePayment
        assertTrue(owed.owed)
        assertEquals(80_000, owed.amountMinor)
        assertEquals(CalendarTotals(80_000, 0), entries.totals())
    }

    private fun goalStatus(name: String, target: Long = 50_000, per: Long = 10_000, archived: Boolean = false) =
        GoalStatus(
            Goal(name = name, targetMinor = target, plan = GoalPlan.BY_CONTRIBUTION, perCadenceMinor = per,
                archivedAt = if (archived) EPOCH else null, createdAt = EPOCH, startedOn = day("2030-01-01")),
            emptyList(), PaySchedule.MonthDays(listOf(5, 15), WeekendRule.AS_SCHEDULED), TODAY)

    @Test fun `set-asides never start before today, skip archived goals and use the ask`() {
        val list = plannedSetAsides(listOf(goalStatus("B"), goalStatus("A", target = 4_000), goalStatus("Gone", archived = true)),
            TODAY, day("2030-11-01"), day("2030-12-05"))
        assertEquals(listOf("A", "B", "A", "B"), list.map { it.goal.name })
        assertEquals(listOf("2030-11-15", "2030-11-15", "2030-12-05", "2030-12-05"), list.map { it.on.toString() })
        assertTrue(list.all { it.on >= TODAY })
        assertEquals(4_000L, list.first().amountMinor)
        assertEquals(10_000L, list[1].amountMinor)
    }

    @Test fun `set-asides are empty without a schedule`() {
        val noSchedule = goalStatus("A").copy(schedule = null)
        assertTrue(plannedSetAsides(listOf(noSchedule), TODAY, day("2030-11-01"), day("2030-12-31")).isEmpty())
    }
}
