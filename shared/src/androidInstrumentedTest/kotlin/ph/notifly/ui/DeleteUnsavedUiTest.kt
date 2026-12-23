package ph.notifly.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import ph.notifly.ui.theme.NotiflyTheme

@RunWith(AndroidJUnit4::class)
class DeleteUnsavedUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun deletingANoteAsksOnlyWhenEditsWouldBeLost() {
        val planner = DemoPlanner()
        val note = runBlocking { planner.observeNotes().first().first() }
        val model = NoteEditorModel(planner, note.id)
        compose.setContent { NotiflyTheme { NoteEditorScreen(model) } }
        compose.runOnIdle { model.edit { copy(body = "[TEST] unsaved") } }
        compose.onNodeWithText("Delete note").performScrollTo().performClick()
        compose.onNodeWithText("Your unsaved edits are lost even if you undo this.").assertIsDisplayed()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { runBlocking { assertNotNull(planner.note(note.id)) } }

        compose.runOnIdle { model.edit { copy(body = note.body) } }
        compose.onNodeWithText("Delete note").performScrollTo().performClick()
        compose.waitUntil { runBlocking { planner.note(note.id) == null } }
        compose.runOnIdle { runBlocking { assertNull(planner.note(note.id)) } }
    }
}
