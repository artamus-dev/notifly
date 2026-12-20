package ph.notifly.domain.model

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private fun day(text: String) = LocalDate.parse(text)
private val TODAY = day("2026-07-15")

private fun debt(id: Long, name: String, principal: Long, total: Long, each: Long, count: Int, first: String,
                 repeat: BillRepeat = BillRepeat.MONTHLY, paidBefore: Long = 0, fee: Long = 0, upfront: Boolean = false) =
    Debt(id = id, name = name, direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT, principalMinor = principal,
        totalPayableMinor = total, paidBeforeMinor = paidBefore, installmentMinor = each, installmentCount = count,
        repeat = repeat, firstDueOn = day(first), feeMinor = fee, feeUpfront = upfront, createdAt = Instant.fromEpochMilliseconds(0))

private fun status(d: Debt) = DebtStatus(d, emptyList(), today = TODAY)

class DebtPayoffTest {
    @Test fun `remaining installments sum exactly and keep the final payment's rounding`() {
        // ₱10,000 over 3: 3,333.33 twice, then 3,333.34.
        val s = status(debt(1, "Loan", 1_000_000, 1_000_000, 333_333, 3, "2026-08-01", paidBefore = 100_000))
        val dues = s.remainingInstallments()
        assertEquals(listOf(233_333L, 333_333L, 333_334L), dues.map { it.amountMinor })
        assertEquals(s.remainingMinor, dues.sumOf { it.amountMinor })
        assertEquals(listOf(1 to 233_333L, 1 to 333_333L, 1 to 333_334L), dues.amountRuns())
    }

    @Test fun `a total below payment times count shortens the last installment`() {
        val dues = status(debt(1, "Loan", 500_000, 550_000, 200_000, 3, "2026-08-01")).remainingInstallments()
        assertEquals(listOf(2 to 200_000L, 1 to 150_000L), dues.amountRuns())
    }

    @Test fun `open balances and paid off debts have no remaining installments`() {
        val open = debt(1, "Friend", 100_000, 100_000, 1, 1, "2026-08-01").copy(kind = DebtKind.OPEN)
        assertTrue(status(open).remainingInstallments().isEmpty())
        assertTrue(status(debt(2, "Done", 100, 100, 100, 1, "2026-08-01", paidBefore = 100)).remainingInstallments().isEmpty())
    }

    @Test fun `total cost adds an upfront fee and equals the total when the fee is inside it`() {
        assertEquals(1_150_000L, debt(1, "A", 1_000_000, 1_100_000, 1, 1, "2026-08-01", fee = 50_000, upfront = true).totalCostMinor)
        assertEquals(1_100_000L, debt(1, "A", 1_000_000, 1_100_000, 1, 1, "2026-08-01", fee = 50_000).totalCostMinor)
        assertEquals(null, debt(1, "A", Long.MAX_VALUE, Long.MAX_VALUE, 1, 1, "2026-08-01", fee = 1, upfront = true).totalCostMinor)
    }

    @Test fun `candidates exclude open balances, card plans and debts owed to you`() {
        val open = debt(1, "Friend", 100_000, 100_000, 1, 1, "2026-08-01").copy(kind = DebtKind.OPEN)
        val card = debt(2, "Phone", 300_000, 300_000, 100_000, 3, "2026-08-01").copy(cardAccountId = 9)
        val owed = debt(3, "Lent", 100_000, 100_000, 50_000, 2, "2026-08-01").copy(direction = DebtDirection.OWED_TO_ME)
        val loan = debt(4, "Loan", 100_000, 100_000, 50_000, 2, "2026-08-01")
        val result = payoffCandidates(listOf(open, card, owed, loan).map(::status))
        assertEquals(listOf(4L), result.eligible.map { it.debt.id })
        assertEquals(listOf(1L to PayoffExclusion.OPEN_BALANCE, 2L to PayoffExclusion.CARD_PLAN), result.excluded.map { it.first.debt.id to it.second })
    }

    @Test fun `current schedule ends with the last due month and counts overdue payments now`() {
        val late = status(debt(1, "Late", 300_000, 300_000, 100_000, 3, "2026-05-10"))
        val result = simulatePayoff(listOf(late), TODAY)
        // May, Jun and Jul all fall due by the end of July.
        assertEquals(day("2026-07-01"), result.paidOffIn[1])
        val ahead = status(debt(2, "Ahead", 300_000, 300_000, 100_000, 3, "2026-08-10"))
        assertEquals(day("2026-10-01"), simulatePayoff(listOf(ahead), TODAY).debtFreeIn)
    }

    @Test fun `extra shortens from the end and rolls freed payments to the next debt`() {
        val small = status(debt(1, "Small", 200_000, 200_000, 100_000, 2, "2026-07-20"))
        val big = status(debt(2, "Big", 1_200_000, 1_200_000, 100_000, 12, "2026-07-20"))
        val baseline = simulatePayoff(listOf(small, big), TODAY)
        assertEquals(day("2026-08-01"), baseline.paidOffIn[1])
        assertEquals(day("2027-06-01"), baseline.debtFreeIn)
        val plan = simulatePayoff(listOf(small, big), TODAY, 100_000, PayoffOrder.SMALLEST_FIRST)
        assertEquals(listOf(1L, 2L), plan.order)
        // Jul: Small's 100k plus the 100k extra clear it. Aug: Big gets 100k + 100k extra + Small's freed 100k (800k left);
        // from Sep, 200k a month: 600k, 400k, 200k, cleared in Dec.
        assertEquals(day("2026-07-01"), plan.paidOffIn[1])
        assertEquals(day("2026-12-01"), plan.paidOffIn[2])
    }

    @Test fun `no debt-free month while a debt runs past the limit`() {
        val short = status(debt(1, "Short", 100_000, 100_000, 100_000, 1, "2026-08-01"))
        val far = status(debt(2, "Far", 100_000, 100_000, 100_000, 1, "2130-01-01"))
        val result = simulatePayoff(listOf(short, far), TODAY)
        assertEquals(day("2026-08-01"), result.paidOffIn[1])
        assertEquals(null, result.debtFreeIn)
    }

    @Test fun `costliest first ranks by stated cost per peso per day`() {
        // Same cost and term; the smaller principal costs more per peso.
        val a = status(debt(1, "A", 1_000_000, 1_100_000, 100_000, 11, "2026-08-01"))
        val b = status(debt(2, "B", 500_000, 600_000, 100_000, 6, "2026-08-01"))
        val c = status(debt(3, "C", 400_000, 400_000, 100_000, 4, "2026-08-01"))
        assertEquals(listOf(2L, 1L, 3L), payoffOrder(listOf(a, b, c), PayoffOrder.COSTLIEST_FIRST, TODAY))
        assertEquals(listOf(3L, 2L, 1L), payoffOrder(listOf(a, b, c), PayoffOrder.SMALLEST_FIRST, TODAY))
    }

    @Test fun `fraction comparison is exact near long max`() {
        assertEquals(0, compareFractions(Long.MAX_VALUE, Long.MAX_VALUE, 1, 1))
        assertEquals(-1, compareFractions(Long.MAX_VALUE - 1, Long.MAX_VALUE, 1, 1))
        assertEquals(1, compareFractions(2, 3, 1, 2))
        assertEquals(0, compareFractions(0, 5, 0, 7))
    }
}
