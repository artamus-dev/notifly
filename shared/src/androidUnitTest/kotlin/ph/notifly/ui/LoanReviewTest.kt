package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.*
import org.junit.Test
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
class LoanReviewTest {
    @Test fun exactScheduleIsReviewedRestoredAndSavedWithoutMovingMoney() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val transactions = DemoTransactions()
        val before = transactions.observeAll().first()
        val loan = LoanDraft("[TEST] SLoan", principalMinor = 120_000, monthlyPaymentMinor = 41_400, paymentCount = 3,
            startedOn = LocalDate(2030, 8, 24), fees = mapOf("Admin fee" to 0), payments = listOf(
                LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true),
                LoanDraftPayment(2, 41_400, LocalDate(2030, 10, 24), false),
                LoanDraftPayment(3, 41_401, LocalDate(2030, 11, 24), false)))
        val saved = SavedStateHandle()
        val editor = DebtEditorModel(debts, transactions, 0, savedState = saved, initialDraft = loan.toDebtReviewDraft(paidPaymentDrafts = 1))
        try {
            runCurrent()
            assertTrue(editor.state.value.reviewingLoan)
            assertEquals(1, editor.state.value.paidPaymentDrafts)
            assertEquals(124_201L, editor.state.value.totalMinor)
            assertEquals("414.00", editor.state.value.paidBefore)
            assertTrue(editor.state.value.note.contains("Start date: 2030-08-24"))
            val restored = DebtEditorModel(debts, transactions, 0, savedState = saved)
            try {
                runCurrent()
                assertEquals(editor.state.value, restored.state.value)
                restored.save(); runCurrent()
                val debt = debts.observeDebts().first().single { it.name == loan.name }
                assertEquals(124_201L, debt.totalPayableMinor)
                assertEquals(41_400L, debt.paidBeforeMinor)
                val final = DebtStatus(debt.copy(paidBeforeMinor = 82_800), emptyList()).nextDue!!
                assertEquals(41_401L, final.amountMinor)
                assertEquals(LocalDate(2030, 11, 24), final.dueOn)
                assertEquals(before, transactions.observeAll().first())
                val reopened = DebtEditorModel(debts, transactions, debt.id)
                try {
                    runCurrent()
                    assertEquals(124_201L, reopened.state.value.totalMinor)
                } finally { reopened.viewModelScope.cancel() }
            } finally { restored.viewModelScope.cancel() }
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun partialStatementRequiresOriginalPrincipalAndFirstInstallmentDate() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val before = debts.observeDebts().first()
        val loan = LoanDraft("[TEST] GLoan", paymentPrincipalMinor = 5_025, monthlyPaymentMinor = 6_555,
            totalPayableMinor = 118_000, paidMinor = 13_110, paymentCount = 18, nextDueOn = LocalDate(2030, 11, 10))
        val editor = DebtEditorModel(debts, DemoTransactions(), 0, initialDraft = loan.toDebtReviewDraft())
        try {
            runCurrent()
            assertEquals("", editor.state.value.principal)
            assertFalse(editor.state.value.firstDueConfirmed)
            editor.save(); runCurrent()
            assertNotNull(editor.state.value.principalError)
            assertEquals(before, debts.observeDebts().first())
            editor.edit(principal = "1000.00")
            editor.save(); runCurrent()
            assertTrue(editor.state.value.error!!.contains("first installment"))
            assertEquals(before, debts.observeDebts().first())
            editor.confirmFirstDue(LocalDate(2030, 1, 10))
            editor.save(); runCurrent()
            val debt = debts.observeDebts().first().single { it.name == loan.name }
            assertEquals(LocalDate(2030, 1, 10), debt.firstDueOn)
            assertTrue(debt.note.contains("Principal in this payment: 50.25 PHP"))
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }
    @Test fun partialScheduleRequiresAnExplicitTotalInsteadOfExtrapolatingPayments() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val debts = DemoDebts()
        val before = debts.observeDebts().first()
        val loan = LoanDraft("[TEST] partial", principalMinor = 120_000, monthlyPaymentMinor = 41_400,
            paymentCount = 3, payments = listOf(LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true)))
        val editor = DebtEditorModel(debts, DemoTransactions(), 0, initialDraft = loan.toDebtReviewDraft(paidPaymentDrafts = 1))
        try {
            runCurrent()
            assertEquals("", editor.state.value.paidBefore)
            assertEquals(1, editor.state.value.paidPaymentDrafts)
            assertTrue(editor.state.value.note.contains("If it is not included, link the confirmed payment"))
            assertEquals("", editor.state.value.total)
            editor.save(); runCurrent()
            assertEquals("Enter the total to repay from your loan documents.", editor.state.value.totalError)
            assertEquals(before, debts.observeDebts().first())
        } finally { editor.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun coveredCountAgreesWithTheFinalInstallmentAtTheExactTotal() {
        val debt = Debt(name = "[TEST] cents", direction = DebtDirection.I_OWE, kind = DebtKind.INSTALLMENT,
            principalMinor = 120_000, totalPayableMinor = 124_201, installmentMinor = 41_400,
            installmentCount = 3, createdAt = kotlin.time.Instant.fromEpochMilliseconds(0))
        for ((paid, expected) in listOf(124_200L to 2, 124_201L to 3, 124_202L to 3)) {
            val status = DebtStatus(debt.copy(paidBeforeMinor = paid), emptyList())
            assertEquals(expected, status.coveredCount())
            assertEquals(expected == 3, status.installmentCovered(2))
        }
    }

}
