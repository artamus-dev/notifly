package ph.notifly.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyTheme
import ph.notifly.ui.theme.ThemeMode
import java.io.File

/** Synthetic setup facts only; the app's secure window keeps system screenshots blank, so captures come from Compose. */
@RunWith(AndroidJUnit4::class)
class SetupGuideEvidenceTest {
    @get:Rule val compose = createComposeRule()
    private val store = object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            transform(state.value).also { state.value = it }
    }
    private val transactions = DemoTransactions(emptyList())
    private val model = SetupGuideModel(AppPreferences(store), DemoLedger(transactions), DemoAllowList(), DemoBills(), DemoDebts(), DemoGoals())
    private val state = SetupGuideState(SetupFacts(listeningApps = 2, unlinkedFinanceApps = 1, accounts = 1, bills = 1),
        read = setOf("REVIEW"), skipped = setOf("DEBT"), loaded = true)
    private val progress = state.progress(accessOn = true, backgroundOn = false)

    private fun capture(name: String, dark: Boolean, fontScale: Float, root: Int = 0, prepare: () -> Unit = {}, content: @Composable () -> Unit) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                NotiflyTheme(themeMode = if (dark) ThemeMode.DARK else ThemeMode.LIGHT) { Surface(Modifier.fillMaxSize()) { content() } }
            }
        }
        compose.waitForIdle()
        prepare()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        val runId = InstrumentationRegistry.getArguments().getString("evidenceRunId") ?: "manual"
        require(runId.matches(Regex("[A-Za-z0-9_-]+")))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val directory = File(context.getExternalFilesDir(null), "setup-guide-evidence/$runId").apply { mkdirs() }
        val roots = compose.onAllNodes(isRoot())
        val image = roots[if (root < 0) roots.fetchSemanticsNodes().size - 1 else root].captureToImage().asAndroidBitmap()
        File(directory, "$name-${if (dark) "dark" else "light"}-font$fontScale.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Composable private fun guide(demo: Boolean = false) =
        SetupGuideScreen(model, state, progress, demo, {}, {}, {}, {})

    @Test fun guideLight() = capture("guide", false, 1f) { guide() }
    @Test fun guideDarkLarge() = capture("guide", true, 1.3f) { guide() }
    @Test fun guideEndLight() = capture("guide-end", false, 1f, prepare = {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Skipped (1)"))
        compose.onNodeWithText("Skipped (1)").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Hide from Home"))
    }) { guide() }
    @Test fun guideDemoDark() = capture("guide-demo", true, 1f) { guide(demo = true) }
    @Test fun demoKeepsSkippedStepsVisibleWithoutSkipControls() {
        compose.setContent { NotiflyTheme { guide(demo = true) } }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Track a debt"))
        compose.onNodeWithText("Track a debt").assertExists()
        compose.onNodeWithText("Loans, installments and money owed to you.").assertExists()
        compose.onNodeWithText("Skipped (1)").assertDoesNotExist()
        compose.onNodeWithText("More options").assertDoesNotExist()
    }
    @Test fun sheetLight() = capture("guide-review-tapped", false, 1f, root = -1, prepare = {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Review and confirm drafts"))
        compose.onNodeWithText("Review and confirm drafts").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Open review queue").fetchSemanticsNodes().isNotEmpty() }
    }) { guide() }
    @Test fun homeCardsLight() = capture("home-cards", false, 1f) {
        Column(Modifier.padding(16.dp)) {
            HomeSetupCard(progress, offerTour = true, open = {}, skip = {}, startTour = {})
            HomeTourCard({}, {})
        }
    }
    @Test fun homeCardsDarkLarge() = capture("home-cards", true, 1.3f) {
        Column(Modifier.padding(16.dp)) {
            HomeSetupCard(progress, offerTour = true, open = {}, skip = {}, startTour = {})
            HomeTourCard({}, {})
        }
    }
}
