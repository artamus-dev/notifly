package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class SankeyLegendUiTest {
    @get:Rule val compose = createComposeRule()

    private val incomeLabel = "International salary and consulting income"
    private val expenseLabel = "Household and utility payments"
    private val window = WindowInsights(
        days = 7,
        start = LocalDate(2026, 10, 12),
        current = CashFlow(income = 1_000_000L, spent = 120_000L),
        previous = CashFlow(),
        daily = List(7) { 0L },
        categories = listOf(CategorySpend(expenseLabel, 120_000L, 0L)),
        largest = emptyList(),
        dailyIncome = List(7) { 0L },
        incomeCategories = listOf(CategorySpend(incomeLabel, 1_000_000L, 0L)),
    )

    private fun verify(width: Int, dark: Boolean) {
        val hidden = mutableStateOf(true)
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                    Surface(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Column {
                            Box(Modifier.width(width.dp).testTag("flow-fixture")) {
                                IncomeExpenseFlowCard(window, "selected period", hidden.value, emptyMap())
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        compose.onNodeWithTag("flow-fixture").assertWidthIsEqualTo(width.dp)
        val description = compose.onNodeWithContentDescription(
            "Income to spending flow for selected period", substring = true,
        ).fetchSemanticsNode().config.toString()
        assertFalse(description.contains(money(1_000_000L)))
        compose.onNodeWithText(money(1_000_000L), useUnmergedTree = true).assertDoesNotExist()

        compose.runOnIdle { hidden.value = false }
        compose.onAllNodesWithText(money(1_000_000L)).onFirst().performScrollTo().assertIsDisplayed()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "sankey-evidence/$runId").apply { mkdirs() }
        val theme = if (dark) "dark" else "light"
        File(directory, "sankey-$width-$theme.png").outputStream().use {
            check(compose.onNodeWithTag("flow-fixture").captureToImage().asAndroidBitmap()
                .compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        for (label in listOf(incomeLabel, expenseLabel)) {
            compose.onNodeWithText(label).performScrollTo().assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse("Clipped label height: $label", layout.didOverflowHeight)
            assertEquals(label.length, layout.getLineEnd(layout.lineCount - 1))
            for (line in 0 until layout.lineCount) {
                assertTrue("Clipped label width: $label", layout.getLineRight(line) <= layout.size.width)
            }
        }
    }

    @Test fun narrowLight() = verify(360, false)
    @Test fun narrowDark() = verify(360, true)
    @Test fun expandedLight() = verify(840, false)
    @Test fun expandedDark() = verify(840, true)
}
