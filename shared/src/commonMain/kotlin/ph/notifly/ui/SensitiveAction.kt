package ph.notifly.ui

import androidx.compose.runtime.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.PinState

@Composable
expect fun ProtectSensitiveWindow()

/** A fresh PIN check at the point of disclosure, including after returning from a file picker. */
@Composable
fun rememberSensitiveAction(onCancel: () -> Unit = {}): ((() -> Unit) -> Unit) {
    val cancel by rememberUpdatedState(onCancel)
    val preferences = koinInject<AppPreferences>()
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    if (pending != null) Dialog(onDismissRequest = { pending = null; cancel() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LockScreen(preferences::verifyPin, preferences::lockoutSeconds,
            onUnlock = { val action = pending; pending = null; action?.invoke() },
            biometric = false, authenticateBiometric = {})
    }
    if (unavailable) androidx.compose.material3.AlertDialog(
        onDismissRequest = { unavailable = false },
        title = { androidx.compose.material3.Text("Couldn't verify app lock") },
        text = { androidx.compose.material3.Text("Close this screen and try again before continuing.") },
        confirmButton = { androidx.compose.material3.TextButton(onClick = { unavailable = false }) { androidx.compose.material3.Text("Close") } },
    )
    return { action -> scope.launch {
        val state = try { preferences.pinState.first() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { PinState.Unreadable }
        when (state) {
            PinState.None -> action()
            PinState.Set -> pending = action
            else -> { cancel(); unavailable = true }
        }
    }; Unit }
}
