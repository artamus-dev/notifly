package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.*
import org.junit.*
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File
import kotlin.time.Clock

/** Synthetic in-memory ledger only; captures the actual Compose surface at phone and tablet widths. */
@RunWith(AndroidJUnit4::class)
class StatsControlsTest {
    @get:Rule val compose = createComposeRule()

    private fun checkStats(dark: Boolean, width: Int, fontScale: Float, hideAmounts: Boolean = false) {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val first = LocalDate(today.year, today.month, 1)
        val at = first.atTime(12, 0).toInstant(TimeZone.currentSystemDefault())
        fun row(id: Long, type: TransactionType, amount: Long, category: String) = Transaction(
            id = id, title = "[TEST] $category", amountMinor = amount, type = type,
            status = TransactionStatus.CONFIRMED, category = category, occurredAt = at,
            sourceApp = null, captureId = null, accountId = 1)
        val transactions = DemoTransactions(listOf(
            row(1, TransactionType.INCOME, 4250050, "Pay"),
            row(2, TransactionType.EXPENSE, 123456, "Food"),
            row(3, TransactionType.EXPENSE, 68750, "Transport"),
        ))
        val store = object : DataStore<Preferences> {
            private val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
                transform(state.value).also { state.value = it }
        }
        val ledger = DemoLedger(transactions)
        runBlocking {
            val food = ledger.observeCategories().first().first { it.name == "Food" && it.type == TransactionType.EXPENSE }
            ledger.saveBudgetPlan(FinancialConfiguration(monthlyCapMinor = 275000), mapOf(food.id to 150000L), emptyList())
        }
        val preferences = AppPreferences(store)
        if (hideAmounts) runBlocking { preferences.setHideAmounts(true) }
        val model = InsightsModel(transactions, preferences, ledger)
        try {
            compose.setContent {
                // Shrinks a layout wider than the device to fit; otherwise its first column would be off screen.
                val fit = minOf(LocalDensity.current.density, LocalWindowInfo.current.containerSize.width / width.toFloat())
                CompositionLocalProvider(LocalDensity provides Density(fit, fontScale)) {
                    NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                        Surface(Modifier.requiredSize(width.dp, 800.dp).testTag("stats")) { InsightsScreen(model) }
                    }
                }
            }
            compose.waitUntil(10_000) { model.state.value.loaded }
            compose.mainClock.advanceTimeBy(1500)
            compose.runOnIdle {
                Assert.assertEquals(InsightRange.CalendarMonth, model.state.value.range)
                Assert.assertEquals(first, model.state.value.selected!!.start)
                Assert.assertEquals(192206L, model.state.value.selected!!.current.spent)
            }
            compose.onNodeWithText("This month").assertIsSelected()
            val directory = File(ApplicationProvider.getApplicationContext<android.content.Context>()
                .getExternalFilesDir(null), "stats-evidence").apply { mkdirs() }
            fun capture(name: String) {
                compose.waitForIdle()
                val image = compose.onNodeWithTag("stats").captureToImage().asAndroidBitmap()
                File(directory, "stats-$width-${if (dark) "dark" else "light"}-$name.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            capture("overview")
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("Monthly budget"))
            compose.onNodeWithText("Monthly budget").assertIsDisplayed()
            list.performScrollToNode(hasText("Spending by category"))
            compose.onNodeWithText("Spending by category").assertIsDisplayed()
            if (!hideAmounts) {
                val layouts = mutableListOf<TextLayoutResult>()
                compose.onAllNodesWithText(money(192206)).onLast()
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
                Assert.assertTrue(layouts.isNotEmpty() && layouts.none { it.hasVisualOverflow })
            }
            capture("categories")
            list.performScrollToNode(hasContentDescription("Daily spending chart.", substring = true))
            val actions = compose.onNodeWithContentDescription("Daily spending chart.", substring = true)
                .fetchSemanticsNode().config[SemanticsActions.CustomActions]
            Assert.assertEquals(listOf("Next day", "Previous day", "Show average and peak"), actions.map { it.label })
            compose.runOnIdle { Assert.assertTrue(actions.first().action()) }
            if (hideAmounts) {
                val first = compose.onNodeWithContentDescription("Daily spending chart.", substring = true)
                    .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
                compose.runOnIdle { Assert.assertTrue(actions.first().action()) }
                val second = compose.onNodeWithContentDescription("Daily spending chart.", substring = true)
                    .fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
                Assert.assertNotEquals(first.substringAfter("chart. ").substringBefore(": Amount hidden"),
                    second.substringAfter("chart. ").substringBefore(": Amount hidden"))
                Assert.assertTrue(first.endsWith("Amount hidden") && second.endsWith("Amount hidden"))
                Assert.assertFalse(first.contains(money(123456)) || second.contains(money(123456)))
            }
            list.performScrollToNode(hasText("More stats"))
            compose.onNodeWithText("More stats").assertIsDisplayed()
            capture("more")
            list.performScrollToNode(hasText("Income", substring = false) and hasClickAction())
            compose.onNodeWithText("Income", substring = false).performClick()
            list.performScrollToNode(hasText("Income by category"))
            compose.onNodeWithText("Income by category").assertIsDisplayed()
            list.performScrollToNode(hasText("Monthly budget"))
            compose.onNodeWithText("Monthly budget").assertIsDisplayed()
            compose.runOnIdle { model.days(7) }
            compose.waitUntil { model.state.value.range == InsightRange.Rolling(7) }
            compose.runOnIdle { model.select(InsightRange.Custom(first, today)) }
            compose.waitUntil { model.state.value.range is InsightRange.Custom }
            compose.runOnIdle { model.select(InsightRange.CalendarMonth) }
            compose.waitUntil { model.state.value.range == InsightRange.CalendarMonth }
        } finally { model.viewModelScope.cancel() }
    }

    @Test fun phoneLight() = checkStats(false, 360, 1.5f)
    @Test fun phoneDark() = checkStats(true, 360, 1.5f)
    @Test fun tabletLight() = checkStats(false, 840, 1.5f)
    @Test fun tabletDark() = checkStats(true, 840, 1.5f)
    @Test fun hiddenChartActionsKeepDatesAndHideValues() = checkStats(false, 360, 1f, hideAmounts = true)
}
