package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import org.junit.Rule
import org.junit.Test
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.test.assertEquals

class NetPositionUiTest {
    @get:Rule val compose = createComposeRule()

    private val zone = TimeZone.currentSystemDefault()
    private val today = LocalDate(2026, 3, 15)
    private fun at(date: LocalDate) = date.atStartOfDayIn(zone)
    private fun row(id: Long, amount: Long, type: TransactionType, date: LocalDate, account: Long) =
        Transaction(id = id, title = "[TEST] Row $id", amountMinor = amount, type = type, status = TransactionStatus.CONFIRMED,
            category = "Other", occurredAt = at(date), sourceApp = null, captureId = null, accountId = account)

    private val trend = netPositionTrend(
        listOf(Account(1, "[TEST] Payroll bank", AccountType.BANK, balanceMinor = 1_250_000, balanceAsOf = at(LocalDate(2025, 11, 1))),
            Account(2, "[TEST] Rewards card", AccountType.CARD, balanceMinor = 180_000, balanceAsOf = at(LocalDate(2025, 11, 1))),
            Account(3, "[TEST] Emergency fund", AccountType.BANK, balanceMinor = 3_000_000, balanceAsOf = at(LocalDate(2026, 1, 20)), excludedFromBalance = true),
            Account(4, "[TEST] Unused wallet", AccountType.WALLET)),
        listOf(row(1, 2_500_000, TransactionType.INCOME, LocalDate(2026, 1, 15), 1), row(2, 640_000, TransactionType.EXPENSE, LocalDate(2026, 2, 3), 2),
            row(3, 900_000, TransactionType.EXPENSE, LocalDate(2026, 2, 20), 1)),
        listOf(Debt(1, "[TEST] Salary loan", direction = DebtDirection.I_OWE, kind = DebtKind.OPEN, principalMinor = 2_000_000,
            totalPayableMinor = 2_200_000, createdAt = at(LocalDate(2026, 2, 10)))),
        emptyList(), today, zone, months = 6)

    private fun show(dark: Boolean, fontScale: Float, hidden: Boolean = false) {
        var mode by mutableStateOf(dark)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = if (mode) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize()) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp).testTag("net-fixture")) {
                            NetPositionCard(trend, hidden) { 1f }
                        }
                    }
                }
            }
        }
    }

    private fun capture(name: String) {
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.getExternalFilesDir(null), "net-position-evidence/$runId").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use {
            check(compose.onNodeWithTag("net-fixture").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun showsTodayCoveragePickedMonthsAndBreakdown() {
        show(dark = false, fontScale = 1f)
        assertEquals(1_250_000 + 2_500_000 - 900_000 - 820_000 + 3_000_000 - 2_200_000L, trend.points.last().totalMinor)
        compose.onNodeWithText(money(trend.points.last().totalMinor)).assertIsDisplayed()
        compose.onNodeWithText("Today · Covers 4 of 5 accounts and debts").assertIsDisplayed()
        compose.onNodeWithText("Show breakdown").performScrollTo().performClick()
        compose.onNodeWithText("[TEST] Unused wallet").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Account · Set a balance to include it").assertExists()
        compose.onNodeWithText("Account · Locked").assertExists()
        compose.onNodeWithText("Not counted").assertExists()
        capture("light-1.0-today")
        val chart = compose.onNodeWithContentDescription("Net position chart", substring = true)
        fun previous() {
            val action = chart.fetchSemanticsNode().config[SemanticsActions.CustomActions].first { it.label == "Previous month" }
            compose.runOnIdle { action.action() }
        }
        previous()
        compose.onNodeWithText("Feb 28 2026 · Covers 4 of 5 accounts and debts").assertExists()
        // Dec 31: only the bank and card count; the loan and emergency fund came later.
        repeat(2) { previous() }
        compose.onNodeWithText("Dec 31 2025 · Covers 2 of 5 accounts and debts").assertExists()
        compose.onNodeWithText("[TEST] Salary loan").performScrollTo()
        compose.onNodeWithText("Debt you owe · Tracked from Feb 10 2026").assertExists()
    }

    @Test fun largeTextDarkAndHiddenAmounts() {
        show(dark = true, fontScale = 2f, hidden = true)
        compose.onNodeWithText(money(trend.points.last().totalMinor)).assertDoesNotExist()
        compose.onAllNodesWithContentDescription("Amount hidden").onFirst().assertExists()
        compose.onNodeWithContentDescription("Net position chart. Today: Amount hidden", substring = true).assertExists()
        capture("dark-2.0-hidden")
    }

    @Test fun accountTrendNamesTheBalanceAndStartsAtCoverage() {
        val card = Account(2, "[TEST] Rewards card", AccountType.CARD, balanceMinor = 180_000, balanceAsOf = at(LocalDate(2026, 1, 20)))
        val rows = listOf(row(1, 640_000, TransactionType.EXPENSE, LocalDate(2026, 2, 3), 2))
        val balance = accountBalances(listOf(card), rows).single()
        compose.setContent {
            NotiflyTheme(themeMode = ThemeMode.LIGHT) {
                Surface { Column(Modifier.padding(16.dp).testTag("net-fixture")) {
                    AccountTrend(accountTrend(balance, rows, today, zone, months = 6), card = true, hidden = false)
                } }
            }
        }
        compose.onNodeWithText("Debt today: ${money(820_000)}").assertIsDisplayed()
        compose.onNodeWithText("Jan 31 2026").assertIsDisplayed()
        capture("light-account-trend")
    }
}
