package ph.notifly.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CancellationException
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.Transaction

/**
 * Undoable actions taken on the current screen, newest last. A view model so rotation keeps them; leaving the screen,
 * locking the app or making a change without Undo drops them, so an old Undo never overwrites something newer.
 */
internal class UndoStack : ViewModel() {
    private val actions = mutableStateListOf<UiEvent.Message>()
    private var screen: String? = null
    val size get() = actions.size
    val latest get() = actions.lastOrNull()
    var busy by mutableStateOf(false)
        private set

    fun show(screen: String) {
        if (this.screen != screen) { actions.clear(); this.screen = screen }
    }

    fun push(event: UiEvent.Message, screen: String) {
        show(screen)
        actions.add(event)
    }

    fun clear() = actions.clear()

    /** Reverses the newest action. Returns what to tell the person when that failed; a retryable action then stays on top. */
    suspend fun undo(restoreTransaction: suspend (Transaction) -> Unit): String? {
        val event = latest
        if (busy || event == null) return null
        busy = true
        var keep = false
        try {
            event.undo?.let { restoreTransaction(it) }
            event.onUndo?.invoke()
            return null
        } catch (e: CancellationException) { throw e }
        catch (e: IllegalArgumentException) {
            return e.message?.takeIf { event.retryUndo } ?: getString(Res.string.undo_gone)
        } catch (_: Exception) {
            keep = event.retryUndo
            return getString(if (keep) Res.string.undo_retry else Res.string.undo_gone)
        } finally {
            if (!keep) actions.indexOfFirst { it === event }.takeIf { it >= 0 }?.let(actions::removeAt)
            busy = false
        }
    }
}

internal class UndoControl(val stack: UndoStack, val undo: () -> Unit)

internal val LocalUndo = staticCompositionLocalOf<UndoControl?> { null }

/** Top bar Undo. It covers nothing and has no timer; the box around it stays composed so screen readers announce each action. */
@Composable
internal fun UndoAction() {
    val control = LocalUndo.current ?: return
    val latest = control.stack.latest
    Box(Modifier.semantics {
        liveRegion = LiveRegionMode.Polite
        if (latest != null) contentDescription = latest.text
    }) {
        if (latest != null) TextButton(enabled = !control.stack.busy, onClick = control.undo) {
            val count = control.stack.size
            Text(if (count > 1) stringResource(Res.string.undo_count, count) else stringResource(Res.string.undo), maxLines = 1)
        }
    }
}

/** Asks before a delete that Undo can only partly reverse: the saved record comes back, the form's unsaved edits don't. */
@Composable
internal fun DeleteUnsavedDialog(title: String, onDelete: () -> Unit, onDismiss: () -> Unit, confirm: String = "Delete") =
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { Text("Your unsaved edits are lost even if you undo this.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = onDelete) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
