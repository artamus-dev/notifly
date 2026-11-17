package ph.notifly.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import ph.notifly.domain.model.*
import kotlin.random.Random
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class BillReplaceTest {
    private val now = Clock.System.now()
    private fun today() = now.toLocalDateTime(TimeZone.currentSystemDefault()).date
    private val rows = demoRows(Random(7))
    private val template = rows.first { it.type == TransactionType.EXPENSE && it.status == TransactionStatus.CONFIRMED }

    private fun loan(id: Long, name: String) = Debt(id, name, direction = DebtDirection.I_OWE, kind = DebtKind.OPEN,
        principalMinor = 1_000_000, totalPayableMinor = 1_000_000, createdAt = now)
    private fun bill(id: Long = 1, app: String? = "[TEST].bank", name: String = "[TEST] Loan") = Bill(id, name, 100_000, startsOn = today(),
        repeat = BillRepeat.MONTHLY, status = TransactionStatus.CONFIRMED, sourceApp = app, createdAt = now)
    private fun expense(id: Long, amount: Long) = template.copy(id = id, title = "[TEST] bill expense $id", amountMinor = amount, status = TransactionStatus.CONFIRMED)

    @Test fun replacementSplitsMovingAlreadyLinkedAndBlocked() {
        val bill = bill()
        val a = expense(101, 300_000)
        val b = expense(102, 200_000)
        val c = expense(103, 50_000)
        val target = DebtStatus(loan(10, "[TEST] Target"), emptyList())
        val other = loan(11, "[TEST] Other")
        val day = today()
        val payments = listOf(
            BillPayment(1, bill.id, day, a.id, now), BillPayment(2, bill.id, day.plus(1, DateTimeUnit.MONTH), b.id, now),
            BillPayment(3, bill.id, day.plus(2, DateTimeUnit.MONTH), null, now),
        )
        val result = debtReplacement(bill, payments, listOf(a, b), target, listOf(DebtPayment(1, 10, b.id, now)), listOf(target.debt, other))
        assertEquals(listOf(a), result.moving)
        assertEquals(listOf(b), result.alreadyLinked)
        assertNull(result.blockedBy)
        assertEquals(target.remainingMinor - a.amountMinor, result.remainingAfterMinor)

        val blocked = debtReplacement(bill, payments + BillPayment(4, bill.id, day.plus(3, DateTimeUnit.MONTH), c.id, now), listOf(a, b, c), target,
            listOf(DebtPayment(2, 11, c.id, now)), listOf(target.debt, other))
        assertEquals("[TEST] Other", blocked.blockedBy)
    }

    @Test fun replacingLinksPaidExpensesAndHidesTheBill() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions(rows)
        val debts = DemoDebts(rows)
        val bills = DemoBills()
        val model = BillEditorModel(bills, DemoLedger(transactions), 0L, transactions = transactions, debts = debts)
        try {
            val debtId = debts.save(loan(0, "[TEST] Loan target"))
            val billId = bills.save(bill(0))
            val txId = transactions.upsert(expense(0, 300_000))
            bills.settle(billId, today(), txId)
            suspend fun remaining() = debtStatuses(debts.observeDebts().first(), debts.observePayments().first(), transactions.observeAll().first(), today())
                .single { it.debt.id == debtId }.remainingMinor
            val before = remaining()
            var done = false
            model.replaceWithDebt(bills.byId(billId)!!, debtId) { done = true }
            runCurrent()
            assertTrue(done)
            assertEquals(debtId, debts.observePayments().first().single { it.transactionId == txId }.debtId)
            assertEquals(debtId, bills.byId(billId)!!.replacedByDebtId)
            assertEquals(before - 300_000, remaining())
            debts.unlink(txId)
            transactions.delete(txId)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun anExpenseLinkedElsewhereBlocksTheReplacement() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions(rows)
        val debts = DemoDebts(rows)
        val bills = DemoBills()
        val model = BillEditorModel(bills, DemoLedger(transactions), 0L, transactions = transactions, debts = debts)
        val events = mutableListOf<UiEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.events.collect { events += it } }
        try {
            val targetId = debts.save(loan(0, "[TEST] Loan target"))
            val otherId = debts.save(loan(0, "[TEST] Loan other"))
            val billId = bills.save(bill(0))
            val txId = transactions.upsert(expense(0, 300_000))
            bills.settle(billId, today(), txId)
            debts.link(otherId, txId)
            model.replaceWithDebt(bills.byId(billId)!!, targetId)
            runCurrent()
            assertNull(bills.byId(billId)!!.replacedByDebtId)
            assertEquals(otherId, debts.observePayments().first().single { it.transactionId == txId }.debtId)
            assertTrue((events.single() as UiEvent.Message).text.contains("already linked"))
            debts.unlink(txId)
            transactions.delete(txId)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun aReplacedBillStopsDetectionFromProposingItAgain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val transactions = DemoTransactions(rows)
        val debts = DemoDebts(rows)
        val bills = DemoBills()
        val model = BillEditorModel(bills, DemoLedger(transactions), 0L, transactions = transactions, debts = debts)
        try {
            val debtId = debts.save(loan(0, "[TEST] Loan target"))
            val billId = bills.save(bill(0))
            model.replaceWithDebt(bills.byId(billId)!!, debtId)
            runCurrent()
            assertEquals(debtId, bills.byId(billId)!!.replacedByDebtId)
            val detected = bill(0, name = "[test] loan").copy(status = TransactionStatus.NEEDS_REVIEW, detected = true, startsOn = today().plus(10, DateTimeUnit.DAY))
            assertFalse(bills.recordDetected(detected))
            assertTrue(bills.recordDetected(detected.copy(sourceApp = "[TEST].other")))
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
