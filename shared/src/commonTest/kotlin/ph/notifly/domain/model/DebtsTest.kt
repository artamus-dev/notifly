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

private val ZONE = TimeZone.UTC
private fun day(text: String) = LocalDate.parse(text)

// 12 × ₱1,850 on an ₱18,000 loan, first due Jun 12.
private fun loan(paidBefore: Long = 0, paidOffAt: Instant? = null) = Debt(id = 1, name = "SLoan", direction = DebtDirection.I_OWE,
    kind = DebtKind.INSTALLMENT, principalMinor = 1_800_000, totalPayableMinor = 2_220_000, paidBeforeMinor = paidBefore,
    installmentMinor = 185_000, installmentCount = 12, repeat = BillRepeat.MONTHLY, firstDueOn = day("2026-06-12"),
    paidOffAt = paidOffAt, createdAt = Instant.fromEpochMilliseconds(0))

private fun tx(id: Long, amountMinor: Long, on: String = "2026-07-12", status: TransactionStatus = TransactionStatus.CONFIRMED,
    type: TransactionType = TransactionType.EXPENSE, title: String = "GCash payment") =
    Transaction(id = id, title = title, amountMinor = amountMinor, type = type, status = status, category = "Debt payments",
        occurredAt = day(on).atStartOfDayIn(ZONE), sourceApp = null, captureId = null, accountId = 1)

// A ₱36,000 phone at 0% for 12 months, billed to card 7 from Nov 5.
private fun cardPlan(total: Long = 3_600_000) = Debt(id = 9, name = "Phone", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
    principalMinor = 3_600_000, totalPayableMinor = total, installmentMinor = 300_000, installmentCount = 12,
    repeat = BillRepeat.MONTHLY, firstDueOn = day("2026-11-05"), createdAt = Instant.fromEpochMilliseconds(0), cardAccountId = 7)

class DebtsTest {
    @Test fun `shared refund balance stays exact when paid and refunded exceed long max`() {
        val debt = loan().copy(id = 7, direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN,
            principalMinor = Long.MAX_VALUE, totalPayableMinor = Long.MAX_VALUE)
        val payment = tx(10, Long.MAX_VALUE, type = TransactionType.INCOME)
        val status = debtStatuses(listOf(debt), listOf(DebtPayment(id = 1, debtId = 7, transactionId = 10,
            linkedAt = Instant.fromEpochMilliseconds(0))), listOf(payment), day("2026-07-12"),
            listOf(PurchaseShare(2, 7, Long.MAX_VALUE)), listOf(PurchaseRefund(2, 11, 0, Long.MAX_VALUE))).single()
        assertEquals(-Long.MAX_VALUE, status.remainingMinor)
        assertEquals(Long.MAX_VALUE, status.overpaidMinor)
        assertEquals(Long.MAX_VALUE, status.paidMinor)
        assertEquals(100, status.percentPaid)
    }

    @Test fun `friend refund reduces shared receivable and reveals overpayment`() {
        val debt = loan().copy(id = 7, direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN,
            principalMinor = 40_000, totalPayableMinor = 40_000)
        val payment = tx(10, 30_000, type = TransactionType.INCOME)
        val status = debtStatuses(listOf(debt), listOf(DebtPayment(debtId = 7, transactionId = 10,
            linkedAt = Instant.fromEpochMilliseconds(0))), listOf(payment), day("2026-07-12"),
            listOf(PurchaseShare(2, 7, 40_000)), listOf(PurchaseRefund(2, 11, 10_000, 20_000))).single()
        assertEquals(20_000, status.refundedMinor)
        assertEquals(10_000, status.overpaidMinor)
        val returned = tx(12, 10_000, type = TransactionType.EXPENSE)
        val after = debtStatuses(listOf(debt), listOf(
            DebtPayment(debtId = 7, transactionId = 10, linkedAt = Instant.fromEpochMilliseconds(0)),
            DebtPayment(debtId = 7, transactionId = 12, linkedAt = Instant.fromEpochMilliseconds(0))),
            listOf(payment, returned), day("2026-07-12"), listOf(PurchaseShare(2, 7, 40_000)),
            listOf(PurchaseRefund(2, 11, 10_000, 20_000))).single()
        assertEquals(0, after.overpaidMinor)
        assertEquals(0, after.remainingMinor)
    }

    @Test fun `a card plan counts installments billed by date, not payments`() {
        val before = DebtStatus(cardPlan(), emptyList(), today = day("2026-11-04"))
        assertEquals(0, before.billedMinor)
        assertEquals(3_600_000, before.unbilledMinor)
        assertEquals(InstallmentDue(0, day("2026-11-05"), 300_000), before.nextDue)
        val third = DebtStatus(cardPlan(), emptyList(), today = day("2027-01-05"))
        assertEquals(900_000, third.billedMinor)
        assertEquals(2_700_000, third.unbilledMinor)
        assertEquals(day("2027-02-05"), third.nextDue?.dueOn)
        assertTrue(third.installmentCovered(2))
        assertFalse(third.installmentCovered(3))
    }

    @Test fun `a card plan's last installment takes the rounding and then it is fully billed`() {
        // ₱36,000.11 over 12: the last installment is ₱3,000.11.
        val last = DebtStatus(cardPlan(total = 3_600_011), emptyList(), today = day("2027-09-05"))
        assertEquals(3_300_000, last.billedMinor)
        assertEquals(InstallmentDue(11, day("2027-10-05"), 300_011), last.nextDue)
        val done = DebtStatus(cardPlan(total = 3_600_011), emptyList(), today = day("2027-10-05"))
        assertEquals(3_600_011, done.billedMinor)
        assertTrue(done.paidOff)
        assertEquals(0, done.unbilledMinor)
        assertNull(done.nextDue)
    }

    @Test fun `a card plan is never due, overdue or on the bills tab`() {
        val s = DebtStatus(cardPlan(), emptyList(), today = day("2026-12-01"))
        assertFalse(s.needsAttention(day("2026-12-01")))
        assertEquals(0, s.overdueDays(day("2026-12-01")))
        assertEquals(listOf(1L), debtPaymentsDue(listOf(s, DebtStatus(loan(), emptyList()))).map { it.first.debt.id })
    }

    @Test fun `closing a card plan early leaves nothing unbilled`() {
        val s = DebtStatus(cardPlan().copy(paidOffAt = Instant.fromEpochMilliseconds(1)), emptyList(), today = day("2026-12-01"))
        assertEquals(0, s.unbilledMinor)
    }

    @Test fun `unbilled amounts add up per card`() {
        val today = day("2026-12-05")
        val statuses = debtStatuses(listOf(cardPlan(), cardPlan().copy(id = 10), cardPlan().copy(id = 11, cardAccountId = 8), loan()),
            emptyList(), emptyList(), today)
        assertEquals(mapOf(7L to 6_000_000L, 8L to 3_000_000L), unbilledByCard(statuses))
    }

    @Test fun `only installments you owe can be billed to a card, without paid-before or money received`() {
        cardPlan().validate()
        assertFailsWith<IllegalArgumentException> { cardPlan().copy(direction = DebtDirection.OWED_TO_ME).validate() }
        assertFailsWith<IllegalArgumentException> { cardPlan().copy(kind = DebtKind.OPEN).validate() }
        assertFailsWith<IllegalArgumentException> { cardPlan().copy(paidBeforeMinor = 300_000).validate() }
        assertFailsWith<IllegalArgumentException> { cardPlan().copy(disbursementTransactionId = 1).validate() }
    }

    @Test fun `only confirmed payments reduce what is left`() {
        val s = DebtStatus(loan(), listOf(tx(1, 185_000), tx(2, 185_000, status = TransactionStatus.NEEDS_REVIEW)))
        assertEquals(2_035_000, s.remainingMinor)
        assertEquals(185_000, s.pendingMinor)
        assertEquals(8, s.percentPaid)
    }

    @Test fun `interest is the gap between total and principal`() = assertEquals(420_000, loan().interestMinor)

    @Test fun `a fee inside the total is split from interest, an upfront fee adds to the cost`() {
        val inside = loan().copy(feeMinor = 60_000)
        assertEquals(360_000, inside.interestMinor)
        assertEquals(420_000, inside.extraCostMinor)
        assertEquals(35_000, inside.extraCostPerPaymentMinor)
        val upfront = loan().copy(feeMinor = 60_000, feeUpfront = true)
        assertEquals(420_000, upfront.interestMinor)
        assertEquals(480_000, upfront.extraCostMinor)
        assertEquals(40_000, upfront.extraCostPerPaymentMinor)
    }

    @Test fun `bills tab lists only unpaid installments you owe, soonest first`() {
        val later = loan().copy(id = 2, name = "B", firstDueOn = day("2026-08-01"))
        val owedToMe = loan().copy(id = 3, direction = DebtDirection.OWED_TO_ME)
        val open = loan().copy(id = 4, kind = DebtKind.OPEN, installmentMinor = null, installmentCount = null, repeat = null, firstDueOn = null)
        val paidOff = loan(paidOffAt = Instant.fromEpochMilliseconds(1)).copy(id = 5)
        val due = debtPaymentsDue(listOf(later, owedToMe, open, paidOff, loan()).map { DebtStatus(it, emptyList()) })
        assertEquals(listOf(1L, 2L), due.map { it.first.debt.id })
    }

    @Test fun `a fee inside the total can't exceed the extra it holds`() {
        assertFailsWith<IllegalArgumentException> { loan().copy(feeMinor = 500_000).validate() }
        loan().copy(feeMinor = 500_000, feeUpfront = true).validate()
        loan().copy(feeMinor = 420_000).validate()
    }

    @Test fun `next due follows money paid, not payment count`() {
        assertEquals(InstallmentDue(0, day("2026-06-12"), 185_000), DebtStatus(loan(), emptyList()).nextDue)
        // A partial payment leaves the same installment due for the rest.
        assertEquals(InstallmentDue(0, day("2026-06-12"), 85_000), DebtStatus(loan(), listOf(tx(1, 100_000))).nextDue)
        // One catch-up payment covering two installments moves two dates on.
        assertEquals(InstallmentDue(2, day("2026-08-12"), 185_000), DebtStatus(loan(), listOf(tx(1, 370_000))).nextDue)
    }

    @Test fun `paid before tracking counts without backfilled transactions`() {
        val s = DebtStatus(loan(paidBefore = 1_110_000), emptyList())
        assertEquals(1_110_000, s.remainingMinor)
        assertEquals(6, s.nextDue?.index)
        assertTrue(s.installmentCovered(5))
        assertFalse(s.installmentCovered(6))
    }

    @Test fun `overpaying marks the debt paid off and reports the excess`() {
        val s = DebtStatus(loan(paidBefore = 2_200_000), listOf(tx(1, 185_000)))
        assertTrue(s.paidOff)
        assertEquals(165_000, s.overpaidMinor)
        assertEquals(100, s.percentPaid)
        assertNull(s.nextDue)
    }

    @Test fun `closing early stops reminders even with money left`() {
        val s = DebtStatus(loan(paidOffAt = Instant.fromEpochMilliseconds(1)), emptyList())
        assertTrue(s.paidOff)
        assertFalse(s.needsAttention(day("2026-12-01")))
    }

    @Test fun `attention starts on the due date`() {
        val s = DebtStatus(loan(), emptyList())
        assertFalse(s.needsAttention(day("2026-06-11")))
        assertTrue(s.needsAttention(day("2026-06-12")))
        assertEquals(3, s.overdueDays(day("2026-06-15")))
    }

    @Test fun `open balances have no schedule`() {
        val iou = Debt(name = "Mama", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN, principalMinor = 500_000,
            totalPayableMinor = 500_000, createdAt = Instant.fromEpochMilliseconds(0))
        iou.validate()
        assertNull(DebtStatus(iou, listOf(tx(1, 100_000))).nextDue)
        assertEquals(400_000, DebtStatus(iou, listOf(tx(1, 100_000))).remainingMinor)
    }

    @Test fun `validation rejects totals below the amount and incomplete schedules`() {
        assertFailsWith<IllegalArgumentException> { loan().copy(totalPayableMinor = 1).validate() }
        assertFailsWith<IllegalArgumentException> { loan().copy(firstDueOn = null).validate() }
        assertFailsWith<IllegalArgumentException> { loan().copy(repeat = BillRepeat.YEARLY).validate() }
        assertFailsWith<IllegalArgumentException> { loan().copy(paidBeforeMinor = 2_220_001).validate() }
        loan().validate()
    }

    @Test fun `statuses join links and skip vanished transactions`() {
        val links = listOf(DebtPayment(1, 1, 10, Instant.fromEpochMilliseconds(0)), DebtPayment(2, 1, 99, Instant.fromEpochMilliseconds(0)))
        val s = debtStatuses(listOf(loan()), links, listOf(tx(10, 185_000)), day("2026-06-01")).single()
        assertEquals(listOf(10L), s.payments.map { it.id })
    }

    @Test fun `a partial credit counts only the agreed part, confirmed or pending`() {
        // ₱5,000 of a ₱6,000 dinner counted toward the loan; ₱500 of a ₱1,000 pending one.
        val links = listOf(DebtPayment(1, 1, 10, Instant.fromEpochMilliseconds(0), creditedMinor = 500_000),
            DebtPayment(2, 1, 11, Instant.fromEpochMilliseconds(0), creditedMinor = 50_000))
        val s = debtStatuses(listOf(loan()), links, listOf(tx(10, 600_000), tx(11, 100_000, status = TransactionStatus.NEEDS_REVIEW)), day("2026-06-01")).single()
        assertEquals(500_000, s.confirmedMinor)
        assertEquals(50_000, s.pendingMinor)
        assertEquals(2_220_000 - 500_000, s.remainingMinor)
    }

    @Test fun `a credit never counts more than its transaction after the amount is edited down`() {
        val s = DebtStatus(loan(), listOf(tx(10, 400_000)), credits = mapOf(10L to 500_000))
        assertEquals(400_000, s.counted(s.payments.single()))
        assertEquals(400_000, s.confirmedMinor)
    }

    @Test fun `candidates exclude linked and wrong type, ranking exact amount then name then newest`() {
        val rows = listOf(
            tx(1, 185_000, on = "2026-09-01", title = "Shopee"),
            tx(2, 99_000, on = "2026-09-20", title = "SLoan repayment"),
            tx(3, 185_000, on = "2026-09-10", title = "Grocery"),
            tx(4, 185_000, on = "2026-09-15", type = TransactionType.INCOME),
            tx(5, 185_000, on = "2026-09-25", title = "Linked already"),
            tx(6, 50_000, on = "2026-09-30", title = "Coffee"),
            tx(7, 185_000, on = "2026-06-01", title = "Too old"),
        )
        val ids = debtLinkCandidates(TransactionType.EXPENSE, 185_000, "SLoan", rows, setOf(5L), day("2026-10-01"), ZONE).map { it.id }
        assertEquals(listOf(3L, 1L, 2L, 6L), ids)
    }

    @Test fun `search history keeps older matching type rows and excludes linked rows`() {
        val rows = listOf(
            tx(1, 185_000, on = "2020-06-01", title = "Old SLoan"),
            tx(2, 50_000, on = "2026-09-30", title = "Coffee"),
            tx(3, 185_000, on = "2026-09-25", title = "Linked SLoan"),
            tx(4, 185_000, on = "2026-09-15", type = TransactionType.INCOME),
        )
        assertEquals(listOf(1L, 2L), debtLinkHistory(TransactionType.EXPENSE, 185_000, "SLoan", rows, setOf(3L)).map { it.id })
    }

    @Test fun `payment and disbursement types follow direction`() {
        assertEquals(TransactionType.EXPENSE, DebtDirection.I_OWE.paymentType)
        assertEquals(TransactionType.INCOME, DebtDirection.I_OWE.disbursementType)
        assertEquals(TransactionType.INCOME, DebtDirection.OWED_TO_ME.paymentType)
        assertEquals(TransactionType.EXPENSE, DebtDirection.OWED_TO_ME.disbursementType)
    }
}
