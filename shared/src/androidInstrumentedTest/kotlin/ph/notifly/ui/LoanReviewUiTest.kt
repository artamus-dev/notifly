package ph.notifly.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.cancel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDate
import org.junit.Rule
import ph.notifly.data.share.ReviewImageStore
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
            nextDueOn = LocalDate(2030, 11, 10),
            contradictions = listOf(LoanContradiction(LoanContradiction.Kind.PAID_ABOVE_TOTAL, 213_110, 118_000))) else LoanDraft("[TEST] SLoan", principalMinor = 120_000,
            monthlyPaymentMinor = 41_400, paymentCount = 3, payments = listOf(
                LoanDraftPayment(1, 41_400, LocalDate(2030, 9, 24), true),
                LoanDraftPayment(2, 41_400, LocalDate(2030, 10, 24), false),
                LoanDraftPayment(3, 41_399, LocalDate(2030, 11, 24), false)))
        // A tall synthetic image, like a scrolling loan screenshot; the partial case uses a handle already released.
        val handle = if (partial) "[TEST] released" else ReviewImageStore.put(syntheticStatement())
        val model = DebtEditorModel(debts, transactions, 0, initialDraft = draft.toDebtReviewDraft(paidPaymentDrafts = 1, imageHandle = handle))
        try {
            compose.setContent {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) { DebtEditorScreen(model) }
                }
            }
            compose.waitUntil { model.state.value.ready }
            capture("loan-review-${if (partial) "gloan" else "sloan"}-${if (dark) "dark" else "light"}")
            compose.onNodeWithText(draft.name).assertExists()
            compose.onNodeWithText("Save debt").assertIsEnabled()
            compose.onNodeWithText("Review paid payments").assertHasClickAction()
            if (partial) {
                compose.onNodeWithText("Amount Paid reads ₱2,131.10, more than its total of ₱1,180.00", substring = true).assertExists()
                compose.onNodeWithText("The image is no longer open. Share it again to compare.").assertExists()
                compose.onNodeWithText("Choose first installment date").performScrollTo().assertExists()
                compose.onNodeWithText("Save debt").performClick()
                compose.onNodeWithText("Enter an amount above zero, with at most two decimal places.").assertExists()
                org.junit.Assert.assertEquals(before, runBlocking { debts.observeDebts().first() })
            } else {
                compose.onNodeWithText("View image").performScrollTo().performClick()
                compose.onNodeWithText("Loan image").assertExists()
                compose.onNodeWithContentDescription("Shared loan image").assertExists()
                Thread.sleep(600) // the dialog window fades in outside the Compose clock
                capture("loan-image-${if (dark) "dark" else "light"}")
                compose.onNodeWithContentDescription("Close").performClick()
                compose.onNodeWithText("Loan image").assertDoesNotExist()
                compose.onNodeWithText("Total to repay").performScrollTo().assertExists()
                compose.onAllNodesWithText("Not checked against a printed total")[0].assertExists()
                compose.onNodeWithText("Save debt").performClick()
                compose.onNodeWithText("Confirm or correct the highlighted amounts.").assertExists()
                compose.onAllNodesWithText("Matches image")[0].performScrollTo()
                capture("loan-fields-${if (dark) "dark" else "light"}")
                org.junit.Assert.assertEquals(before, runBlocking { debts.observeDebts().first() })
                while (compose.onAllNodesWithText("Matches image").fetchSemanticsNodes().isNotEmpty()) {
                    compose.onAllNodesWithText("Matches image")[0].performScrollTo().performClick()
                    compose.waitForIdle()
                }
                compose.onNodeWithText("Save debt").performClick()
                compose.waitUntil { runBlocking { debts.observeDebts().first().any { it.name == draft.name } } }
                val debt = runBlocking { debts.observeDebts().first().single { it.name == draft.name } }
                org.junit.Assert.assertEquals(124_199L, debt.totalPayableMinor)
                org.junit.Assert.assertEquals(41_400L, debt.paidBeforeMinor)
            }
        } finally { model.viewModelScope.cancel(); ReviewImageStore.release(handle) }
    }

    private fun syntheticStatement(): android.graphics.Bitmap {
        val bitmap = android.graphics.Bitmap.createBitmap(1080, 6000, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = android.graphics.Paint().apply { color = android.graphics.Color.BLACK; textSize = 56f; isAntiAlias = true }
        (0 until 45).forEach { row -> canvas.drawText("[TEST] Loan details row ${row + 1}   P414.00", 60f, 140f + row * 130f, paint) }
        return bitmap
    }

    private fun capture(name: String) {
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "evidence/$runId").apply { mkdirs() }
        compose.waitForIdle()
        val image = checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
        File(directory, "$name.png").outputStream().use { check(image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun sloanLight() = review(dark = false, partial = false)
    @Test fun sloanDark() = review(dark = true, partial = false)
    @Test fun gloanLight() = review(dark = false, partial = true)
    @Test fun gloanDark() = review(dark = true, partial = true)
}
