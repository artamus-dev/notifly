package ph.notifly.ui

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import ph.notifly.domain.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

private val ZONE = TimeZone.of("Asia/Manila")
private val CLOSING = LocalDate.parse("2030-11-05")

private fun card(balance: Long = 0, asOf: Instant = Instant.fromEpochMilliseconds(Long.MIN_VALUE)) =
    Account(id = 7, name = "[TEST] Card", type = AccountType.CARD, balanceMinor = balance, balanceAsOf = asOf, statementDate = 5, dueDate = 25)

private var nextId = 1L
private fun charge(amount: Long, on: String, status: TransactionStatus = TransactionStatus.CONFIRMED) =
    Transaction(id = nextId++, title = "[TEST] charge", amountMinor = amount, type = TransactionType.EXPENSE, status = status,
        category = "Shopping", occurredAt = LocalDate.parse(on).atStartOfDayIn(ZONE), sourceApp = null, captureId = null, accountId = 7)

// Six installments of ₱1,000 billed to card 7, the first on Nov 20 2030.
private fun plan() = Debt(id = 1, name = "[TEST] Phone", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
    principalMinor = 600_000, totalPayableMinor = 600_000, installmentMinor = 100_000, installmentCount = 6,
    repeat = BillRepeat.MONTHLY, firstDueOn = LocalDate.parse("2030-11-20"), createdAt = Instant.fromEpochMilliseconds(0), cardAccountId = 7)

private fun status(closing: Long, paid: Long) = StatementStatus(
    CardStatement(cardAccountId = 7, closingOn = CLOSING, closingBalanceMinor = closing, minimumDueMinor = 0, dueOn = LocalDate.parse("2030-11-25")),
    paidMinor = paid, paymentsThrough = LocalDate.parse("2030-12-05"), current = true)

class CardStatementsTest {
    @Test fun `estimate counts confirmed rows through the closing day only`() {
        val rows = listOf(charge(300_000, "2030-11-01"), charge(200_000, "2030-11-05"), charge(900_000, "2030-11-06"),
            charge(50_000, "2030-11-02", TransactionStatus.NEEDS_REVIEW))
        assertEquals(500_000L, statementEstimate(card(), rows, emptyList(), CLOSING, ZONE))
    }

    @Test fun `estimate subtracts installments not billed by the closing date`() {
        val rows = listOf(charge(600_000, "2030-11-01"))
        assertEquals(0L, statementEstimate(card(), rows, listOf(plan()), CLOSING, ZONE))
        // The Nov 20 installment is billed by a Dec 5 statement, so only five remain unbilled.
        assertEquals(100_000L, statementEstimate(card(), rows, listOf(plan()), LocalDate.parse("2030-12-05"), ZONE))
    }

    @Test fun `estimate ignores plans billed to another card`() {
        val other = plan().copy(cardAccountId = 8)
        assertEquals(600_000L, statementEstimate(card(), listOf(charge(600_000, "2030-11-01")), listOf(other), CLOSING, ZONE))
    }

    @Test fun `estimate is unknown when a plan was created after the closing day`() {
        val rows = listOf(charge(600_000, "2030-11-01"))
        val after = plan().copy(createdAt = LocalDate.parse("2030-11-06").atStartOfDayIn(ZONE))
        assertNull(statementEstimate(card(), rows, listOf(after), CLOSING, ZONE))
        val before = plan().copy(createdAt = LocalDate.parse("2030-11-05").atStartOfDayIn(ZONE))
        assertEquals(0L, statementEstimate(card(), rows, listOf(before), CLOSING, ZONE))
        assertEquals(600_000L, statementEstimate(card(), rows, listOf(after.copy(cardAccountId = 8)), CLOSING, ZONE))
    }

    @Test fun `estimate is unknown when the set balance is after the closing day`() {
        val setLater = LocalDate.parse("2030-11-10").atStartOfDayIn(ZONE)
        assertNull(statementEstimate(card(100_000, setLater), listOf(charge(1, "2030-11-01")), emptyList(), CLOSING, ZONE))
        val setOnClosing = LocalDate.parse("2030-11-06").atStartOfDayIn(ZONE)
        assertNull(statementEstimate(card(100_000, setOnClosing), emptyList(), emptyList(), CLOSING, ZONE))
    }

    @Test fun `estimate starts from a set balance that is before the closing day`() {
        val setEarlier = LocalDate.parse("2030-11-01").atStartOfDayIn(ZONE)
        val rows = listOf(charge(999, "2030-10-30"), charge(200_000, "2030-11-03"), charge(500_000, "2030-11-20"))
        assertEquals(1_200_000L, statementEstimate(card(1_000_000, setEarlier), rows, emptyList(), CLOSING, ZONE))
    }

    @Test fun `charges since the statement are debt beyond what it still asks for`() {
        assertEquals(600_000L, chargesSinceStatement(1_500_000, 200_000, status(closing = 1_000_000, paid = 300_000)))
    }

    @Test fun `an overpaid statement does not hide charges`() {
        assertEquals(500_000L, chargesSinceStatement(300_000, 0, status(closing = 1_000_000, paid = 1_200_000)))
    }

    @Test fun `charges are negative when the ledger is below the statement`() {
        assertEquals(-500_000L, chargesSinceStatement(500_000, 0, status(closing = 1_000_000, paid = 0)))
    }
}
