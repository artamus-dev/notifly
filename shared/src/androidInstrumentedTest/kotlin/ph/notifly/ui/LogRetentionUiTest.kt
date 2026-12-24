package ph.notifly.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinApplication
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.ui.theme.NotiflyTheme
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

@RunWith(AndroidJUnit4::class)
class LogRetentionUiTest {
    @get:Rule val compose = createComposeRule()
    // KoinApplication reuses a Koin that an earlier test left running.
    @Before fun stopLeftoverKoin() = stopKoin()
    private val preferences = AppPreferences(object : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data = state
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) = transform(state.value).also { state.value = it }
    })
    private fun kept() = runBlocking { preferences.logRetentionDays.first() }
    private fun show(demo: Boolean) {
        val captures = DemoCaptures()
        runBlocking { captures.record(RawCapture(sourceApp = "[TEST] app", capturedAt = Clock.System.now() - 10.days, body = null,
            result = CaptureResult.UNRECOGNIZED, reason = "[TEST]")) }
        val model = LogModel(captures, preferences)
        compose.setContent {
            KoinApplication(application = { modules(module { single { preferences } }) }) {
                NotiflyTheme { Surface { LogScreen(model, demo = demo) } }
            }
        }
    }

    @Test fun shorteningNamesWhatIsDeletedAndCancelKeepsTheSetting() {
        show(demo = false)
        fun choose(days: Int) {
            compose.onNodeWithText("Keep log entries for").performClick()
            compose.onNodeWithText("$days days").performClick()
        }
        choose(14)
        compose.waitUntil(5_000) { kept() == 14 }
        compose.onNodeWithText("Delete older").assertDoesNotExist()
        choose(7)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Keep log entries for 7 days?").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("1 older log entry is deleted now.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(14, kept())
        choose(7)
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Delete older").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Delete older").performClick()
        compose.waitUntil(5_000) { kept() == 7 }
    }

    @Test fun demoModeCannotChangeTheRealLogsRetention() {
        show(demo = true)
        compose.onNodeWithText("Switch off demo mode to change how long entries are kept").assertIsDisplayed()
        compose.onNodeWithText("Keep log entries for").performClick()
        compose.onNodeWithText("7 days").assertDoesNotExist()
        assertEquals(30, kept())
    }
}
