package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

@RunWith(AndroidJUnit4::class)
class LoanReviewUiTest {
    @get:Rule val compose = createComposeRule()

    private fun review(dark: Boolean, partial: Boolean) {
        val transactions = DemoTransactions()
        val debts = DemoDebts()
        val before = runBlocking { debts.observeDebts().first() }
        val draft = if (partial) LoanDraft("[TEST] GLoan", paymentPrincipalMinor = 5_025,
            totalPayableMinor = 118_000, monthlyPaymentMinor = 6_555, paidMinor = 13_110, paymentCount = 18,
            nextDueOn = LocalDate(2030, 11, 10)) else LoanDraft("[TEST] SLoan", principalMinor = 120_000,
            monthlyPaymentMinor = 41_400, paymentCount = 3, payments = listOf(
                LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true),
                LoanDraftPayment(2, 41_400, LocalDate(2030, 10, 24), false),
                LoanDraftPayment(3, 41_399, LocalDate(2030, 11, 24), false)))
        val model = DebtEditorModel(debts, transactions, 0, initialDraft = draft.toDebtReviewDraft(paidPaymentDrafts = 1))
        try {
            compose.setContent {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { DebtEditorScreen(model) }
                }
            }
            compose.waitUntil { model.state.value.ready }
            compose.onNodeWithText(draft.name).assertExists()
            compose.onNodeWithText("Save debt").assertIsEnabled()
            compose.onNodeWithText("Review paid payments").assertHasClickAction()
            if (partial) {
                compose.onNodeWithText("Choose first installment date").performScrollTo().assertExists()
                compose.onNodeWithText("Save debt").performClick()
                compose.onNodeWithText("Enter an amount above zero, with at most two decimal places.").assertExists()
                org.junit.Assert.assertEquals(before, runBlocking { debts.observeDebts().first() })
            } else {
                compose.onNodeWithText("Total to repay").performScrollTo().assertExists()
                compose.onNodeWithText("Save debt").performClick()
                compose.waitUntil { runBlocking { debts.observeDebts().first().any { it.name == draft.name } } }
                val debt = runBlocking { debts.observeDebts().first().single { it.name == draft.name } }
                org.junit.Assert.assertEquals(124_199L, debt.totalPayableMinor)
                org.junit.Assert.assertEquals(41_400L, debt.paidBeforeMinor)
            }
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun sloanLight() = review(dark = false, partial = false)
    @Test fun sloanDark() = review(dark = true, partial = false)
    @Test fun gloanLight() = review(dark = false, partial = true)
    @Test fun gloanDark() = review(dark = true, partial = true)
}
