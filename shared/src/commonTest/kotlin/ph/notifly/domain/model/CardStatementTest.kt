package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val ZONE = TimeZone.of("Asia/Manila")
private fun day(text: String) = LocalDate.parse(text)

// Statement day 5, due day 25; card 7 is paid from account 1.
private fun card(statementDate: Int? = 5, id: Long = 7, type: AccountType = AccountType.CARD) =
    Account(id = id, name = "[TEST] Card", type = type, statementDate = statementDate, dueDate = 25)

// ₱10,000 closing on Nov 5 2030, ₱1,000 minimum, due Nov 25.
private fun statement(closing: String = "2030-11-05", balance: Long = 1_000_000, minimum: Long = 100_000, due: String = "2030-11-25",
    cardId: Long = 7) = CardStatement(cardAccountId = cardId, closingOn = day(closing), closingBalanceMinor = balance,
    minimumDueMinor = minimum, dueOn = day(due))

private var nextId = 1L
private fun pay(amount: Long, on: String = "2030-11-10", status: TransactionStatus = TransactionStatus.CONFIRMED,
    type: TransactionType = TransactionType.TRANSFER, currency: String = "PHP", from: Long = 1, to: Long? = 7, fee: Long = 0,
    at: Instant = day(on).atStartOfDayIn(ZONE)) =
    Transaction(id = nextId++, title = "[TEST] payment", amountMinor = amount, currency = currency, type = type, status = status,
        category = "Transfer", occurredAt = at, sourceApp = null, captureId = null, accountId = from, toAccountId = to, feeMinor = fee)

private fun status(rows: List<Transaction>, today: String = "2030-11-12", statements: List<CardStatement> = listOf(statement()),
    card: Account = card()) = statementStatuses(card, statements, rows, day(today), ZONE).first()

class CardStatementTest {
    @Test fun `a full payment pays the statement`() {
        val s = status(listOf(pay(1_000_000)))
        assertEquals(1_000_000, s.paidMinor)
        assertEquals(0, s.stillDueMinor)
        assertEquals(StatementOutcome.PAID, s.outcome)
    }

    @Test fun `a partial payment leaves the remainder due`() {
        val s = status(listOf(pay(400_000)))
        assertEquals(600_000, s.stillDueMinor)
        assertEquals(StatementOutcome.DUE, s.outcome)
        assertTrue(s.minimumMet)
    }

    @Test fun `the minimum is met exactly at the minimum and not below it`() {
        assertTrue(status(listOf(pay(100_000))).minimumMet)
        assertFalse(status(listOf(pay(99_999))).minimumMet)
    }

    @Test fun `several payments add up`() {
        val s = status(listOf(pay(300_000, "2030-11-08"), pay(200_000, "2030-11-20")))
        assertEquals(500_000, s.paidMinor)
        assertEquals(500_000, s.stillDueMinor)
    }

    @Test fun `a payment on the closing date or before is not counted`() {
        val s = status(listOf(pay(500_000, "2030-11-05"), pay(500_000, "2030-10-30")))
        assertEquals(0, s.paidMinor)
        assertEquals(1_000_000, s.stillDueMinor)
    }

    @Test fun `a payment on the next statement day counts and the day after does not`() {
        val s = status(listOf(pay(100_000, "2030-12-05"), pay(200_000, "2030-12-06")), today = "2030-12-05")
        assertEquals(100_000, s.paidMinor)
        assertEquals(day("2030-12-05"), s.paymentsThrough)
    }

    @Test fun `an overpayment leaves nothing due and is not carried to a newer statement`() {
        val older = statement()
        val newer = statement(closing = "2030-12-05", balance = 500_000, minimum = 50_000, due = "2030-12-25")
        val list = statementStatuses(card(), listOf(older, newer), listOf(pay(1_500_000, "2030-11-10")), day("2030-12-10"), ZONE)
        assertEquals(0, list[1].stillDueMinor)
        assertEquals(1_500_000, list[1].paidMinor)
        assertEquals(0, list[0].paidMinor)
        assertEquals(500_000, list[0].stillDueMinor)
    }

    @Test fun `a newer statement makes the older one not current`() {
        val older = statement()
        val newer = statement(closing = "2030-12-05", due = "2030-12-25")
        val noPay = statementStatuses(card(), listOf(newer, older), emptyList(), day("2030-12-10"), ZONE)
        assertEquals(listOf(day("2030-12-05"), day("2030-11-05")), noPay.map { it.statement.closingOn })
        assertTrue(noPay[0].current)
        assertFalse(noPay[1].current)
        assertEquals(StatementOutcome.UNPAID, noPay[1].outcome)
        val partly = statementStatuses(card(), listOf(older, newer), listOf(pay(100_000, "2030-11-20")), day("2030-12-10"), ZONE)
        assertEquals(StatementOutcome.PARTLY_PAID, partly[1].outcome)
    }

    @Test fun `an older statement's window ends at the newer closing when that is earlier`() {
        val older = statement()
        val newer = statement(closing = "2030-11-20", due = "2030-12-10")
        val list = statementStatuses(card(), listOf(older, newer), listOf(pay(100_000, "2030-11-20"), pay(50_000, "2030-11-21")),
            day("2030-11-22"), ZONE)
        assertEquals(day("2030-11-20"), list[1].paymentsThrough)
        assertEquals(100_000, list[1].paidMinor)
        assertEquals(50_000, list[0].paidMinor)
    }

    @Test fun `an older statement's window ends at the next statement day when that is earlier`() {
        val older = statement()
        val newer = statement(closing = "2031-01-05", due = "2031-01-25")
        val list = statementStatuses(card(), listOf(older, newer), emptyList(), day("2031-01-10"), ZONE)
        assertEquals(day("2030-12-05"), list[1].paymentsThrough)
    }

    @Test fun `a statement with no balance is paid`() {
        val s = status(emptyList(), statements = listOf(statement(balance = 0, minimum = 0)))
        assertEquals(StatementOutcome.PAID, s.outcome)
    }

    @Test fun `rows that are not confirmed PHP transfers into the card are ignored`() {
        val rows = listOf(
            pay(100_000, status = TransactionStatus.NEEDS_REVIEW),
            pay(100_000, status = TransactionStatus.DUPLICATE),
            pay(100_000, currency = "USD"),
            pay(100_000, type = TransactionType.EXPENSE),
            pay(100_000, type = TransactionType.INCOME, from = 7, to = null),
            pay(100_000, from = 7, to = 7),
            pay(100_000, from = 7, to = 1),
            pay(100_000, to = 9),
        )
        assertEquals(0, status(rows).paidMinor)
    }

    @Test fun `a fee on the payment is not part of what was paid`() {
        assertEquals(300_000, status(listOf(pay(300_000, fee = 1_500))).paidMinor)
    }

    @Test fun `editing or removing a payment changes the result`() {
        val payment = pay(300_000)
        assertEquals(700_000, status(listOf(payment)).stillDueMinor)
        assertEquals(500_000, status(listOf(payment.copy(amountMinor = 500_000))).stillDueMinor)
        assertEquals(1_000_000, status(emptyList()).stillDueMinor)
    }

    @Test fun `a statement stops being current after the next statement day`() {
        assertTrue(status(emptyList(), today = "2030-12-05").current)
        assertFalse(status(emptyList(), today = "2030-12-06").current)
    }

    @Test fun `a card without a statement day keeps the closing day's cycle`() {
        val s = status(emptyList(), card = card(statementDate = null))
        assertEquals(day("2030-12-05"), s.paymentsThrough)
        assertEquals(day("2030-12-05"), nextStatementDay(day("2030-11-05"), null))
    }

    @Test fun `statement day 31 clamps to short months`() {
        assertEquals(day("2031-02-28"), nextStatementDay(day("2031-01-31"), 31))
        assertEquals(day("2030-03-31"), nextStatementDay(day("2030-02-28"), 31))
        assertEquals(day("2032-02-29"), nextStatementDay(day("2032-01-31"), 31))
    }

    @Test fun `a payment is dated in the given zone`() {
        // 16:30Z on Nov 5 is 00:30 on Nov 6 in Manila.
        val at = Instant.parse("2030-11-05T16:30:00Z")
        assertEquals(100_000, status(listOf(pay(100_000, at = at))).paidMinor)
        val utc = statementStatuses(card(), listOf(statement()), listOf(pay(100_000, at = at)), day("2030-11-12"), TimeZone.UTC).first()
        assertEquals(0, utc.paidMinor)
    }

    @Test fun `overdue only when current, still due and past the due date`() {
        val unpaid = status(emptyList())
        assertFalse(unpaid.overdue(day("2030-11-25")))
        assertTrue(unpaid.overdue(day("2030-11-26")))
        assertFalse(status(listOf(pay(1_000_000))).overdue(day("2030-11-26")))
        val older = statementStatuses(card(), listOf(statement(), statement(closing = "2030-12-05", due = "2030-12-25")),
            emptyList(), day("2030-12-10"), ZONE)[1]
        assertFalse(older.overdue(day("2030-12-10")))
    }

    @Test fun `validate accepts a good statement and each message names its problem`() {
        val today = day("2030-11-12")
        statement().validate(today)
        statement(closing = "2030-11-12", due = "2030-11-30").validate(today)
        fun message(s: CardStatement) = assertFailsWith<IllegalArgumentException> { s.validate(today) }.message
        assertEquals("The closing date can't be in the future.", message(statement(closing = "2030-11-13", due = "2030-11-30")))
        assertEquals("Enter a closing balance of ₱0 or more.", message(statement(balance = -1, minimum = -1)))
        assertEquals("Enter a minimum due of ₱0 or more.", message(statement(minimum = -1)))
        assertEquals("The minimum due can't be more than the closing balance.", message(statement(minimum = 1_000_001)))
        assertEquals("The due date must be after the closing date.", message(statement(due = "2030-11-05")))
    }

    @Test fun `suggestedClosingOn is the latest statement day on or before today`() {
        assertEquals(day("2030-11-05"), suggestedClosingOn(5, day("2030-11-05")))
        assertEquals(day("2030-11-05"), suggestedClosingOn(5, day("2030-11-20")))
        assertEquals(day("2030-10-20"), suggestedClosingOn(20, day("2030-11-05")))
        assertEquals(day("2030-12-31"), suggestedClosingOn(31, day("2031-01-15")))
        assertEquals(day("2030-02-28"), suggestedClosingOn(31, day("2030-03-10")))
        assertEquals(day("2030-02-28"), suggestedClosingOn(31, day("2030-02-28")))
    }

    @Test fun `suggestedDueOn is the first due day after closing`() {
        assertEquals(day("2030-11-25"), suggestedDueOn(day("2030-11-05"), 25))
        assertEquals(day("2030-12-05"), suggestedDueOn(day("2030-11-20"), 5))
        assertEquals(day("2030-12-05"), suggestedDueOn(day("2030-11-05"), 5))
        assertEquals(day("2030-02-28"), suggestedDueOn(day("2030-01-31"), 30))
        assertNull(suggestedDueOn(day("2030-11-05"), null))
    }

    @Test fun `currentStatements keeps only current statements of cards`() {
        val accounts = listOf(card(id = 7), card(id = 8), card(id = 9), card(id = 3, type = AccountType.BANK))
        val statements = listOf(
            statement(cardId = 7),
            statement(cardId = 8, closing = "2030-09-05", due = "2030-09-25"),
            statement(cardId = 3),
        )
        val result = currentStatements(accounts, statements, listOf(pay(100_000)), day("2030-11-12"), ZONE)
        assertEquals(setOf(7L), result.keys)
        assertEquals(100_000, result.getValue(7).paidMinor)
    }
}
