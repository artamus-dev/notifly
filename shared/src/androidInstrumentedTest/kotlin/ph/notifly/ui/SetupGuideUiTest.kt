package ph.notifly.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.data.local.AppPreferences
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class SetupGuideUiTest {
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

    private fun showGuide(demo: Boolean) = compose.setContent {
        NotiflyTheme { SetupGuideScreen(model, state, state.progress(accessOn = true, backgroundOn = false), demo, {}, {}, {}, {}) }
    }
    private fun scrollTo(text: String) { compose.onNode(hasScrollAction()).performScrollToNode(hasText(text)) }

    @Test fun demoKeepsSkippedStepsVisibleWithoutSkipControls() {
        showGuide(demo = true)
        scrollTo("Track a debt")
        compose.onNodeWithText("Track a debt").assertExists()
        compose.onNodeWithText("Loans, installments and money owed to you.").assertExists()
        compose.onNodeWithText("Skipped (1)").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("More options for", substring = true).assertCountEquals(0)
    }
    @Test fun skippedStepsStayCollapsedUntilOpened() {
        showGuide(demo = false)
        assertTrue(compose.onAllNodesWithContentDescription("More options for", substring = true).fetchSemanticsNodes().isNotEmpty())
        scrollTo("Skipped (1)")
        compose.onNodeWithText("Track a debt").assertDoesNotExist()
        compose.onNodeWithText("Skipped (1)").performClick()
        scrollTo("Track a debt")
        scrollTo("Hide from Home")
    }
    @Test fun tappingAStepOpensItsSheet() {
        showGuide(demo = false)
        scrollTo("Review and confirm drafts")
        compose.onNodeWithText("Review and confirm drafts").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Open review queue").fetchSemanticsNodes().isNotEmpty() }
    }
}
