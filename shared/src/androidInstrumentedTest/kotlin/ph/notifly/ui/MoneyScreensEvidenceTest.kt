package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode

/** Isolated demo repositories; captures never read the installed app's ledger. */
@RunWith(AndroidJUnit4::class)
class MoneyScreensEvidenceTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(dark: Boolean, scale: Float) {
        val data = DemoDataModel.Data(731)
        val preferences = AppPreferences(object : DataStore<Preferences> {
            override val data = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(emptyPreferences())
        })
        val transactions = TransactionsModel(data.transactions, data.ledger)
        val goals = GoalsModel(DemoGoals(), data.ledger, preferences)
        val debts = DebtsModel(data.debts, data.transactions, data.ledger, preferences)
        var screen by mutableIntStateOf(0)
        try {
            compose.setContent {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
                        Surface(Modifier.fillMaxSize()) {
                            // Keep the models subscribed while moving between their list and detail.
                            val gs = goals.state.collectAsState().value
                            val ds = debts.state.collectAsState().value
                            when (screen) {
                                0 -> TransactionsScreen(transactions)
                                1 -> GoalsScreen(goals, animated = false)
                                2 -> GoalDetailScreen(goals, gs, 1, animated = false)
                                3 -> DebtsScreen(debts, animated = false)
                                else -> DebtDetailScreen(debts, ds, 3, animated = false)
                            }
                        }
                    }
                }
            }
            compose.waitUntil(10_000) { transactions.state.value.rows.isNotEmpty() && goals.state.value.loaded && debts.state.value.loaded }
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val run = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
            require(run.matches(Regex("[A-Za-z0-9_-]+")))
            val directory = File(context.getExternalFilesDir(null), "money-screens/$run").apply { mkdirs() }
            listOf("transactions", "goals", "goal-detail", "debts", "debt-detail").forEachIndexed { index, name ->
                compose.runOnIdle { screen = index }
                compose.waitForIdle()
                val image = compose.onRoot().captureToImage().asAndroidBitmap()
                File(directory, "$name-${if (dark) "dark" else "light"}-$scale.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                when (index) {
                    1 -> {
                        compose.onNodeWithText("Set aside by account").assertIsDisplayed()
                        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Japan trip"))
                        compose.onNodeWithText("Japan trip").assertIsDisplayed()
                    }
                    2 -> compose.onAllNodesWithText("Set aside").onFirst().assertExists()
                    3 -> compose.onNodeWithText("All").assertIsDisplayed()
                    4 -> compose.onNodeWithText("Record payment").assertExists()
                }
                if (index == 2 || index == 4) {
                    val primary = compose.onAllNodes(hasText(if (index == 2) "Set aside" else "Record payment") and hasClickAction()).onFirst()
                        .fetchSemanticsNode().boundsInRoot
                    val secondary = compose.onNodeWithText(if (index == 2) "Take out" else "Link existing")
                        .fetchSemanticsNode().boundsInRoot
                    val stacked = image.width / context.resources.displayMetrics.density - 32 < 360 * scale
                    check(if (stacked) secondary.top >= primary.bottom else secondary.left >= primary.right) {
                        "Actions must stack only when width and font scale require it: $primary, $secondary"
                    }
                }
                if (index == 3) {
                    compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("BPI Salary Loan", substring = true))
                    File(directory, "debts-row-${if (dark) "dark" else "light"}-$scale.png").outputStream().use {
                        check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
        } finally {
            transactions.viewModelScope.cancel()
            goals.viewModelScope.cancel()
            debts.viewModelScope.cancel()
        }
    }

    @Test fun lightNormal() = capture(false, 1f)
    @Test fun darkLargeText() = capture(true, 1.5f)
}
