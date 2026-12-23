package ph.notifly.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class UndoActionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun countsActionsAnnouncesThemAndUndoesNewestFirst() {
        val stack = UndoStack()
        val undone = mutableListOf<String>()
        fun act(name: String) = stack.push(UiEvent.Message("$name discarded", onUndo = { undone += name }), "screen")
        compose.setContent {
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalUndo provides UndoControl(stack) { scope.launch { stack.undo {} } }) {
                NotiflyTheme { Row { UndoAction() } }
            }
        }
        compose.onNodeWithText("Undo", substring = true).assertDoesNotExist()
        compose.runOnIdle { act("[TEST] First") }
        compose.onNodeWithText("Undo").assertTouchHeightIsEqualTo(48.dp)
        compose.runOnIdle { act("[TEST] Second") }
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            .assertContentDescriptionEquals("[TEST] Second discarded")
        compose.onNodeWithText("Undo (2)").performClick()
        compose.onNodeWithText("Undo").performClick()
        compose.onNodeWithText("Undo", substring = true).assertDoesNotExist()
        compose.runOnIdle { assertEquals(listOf("[TEST] Second", "[TEST] First"), undone) }
    }
}
