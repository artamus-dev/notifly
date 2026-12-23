package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.diagnostics.ErrorReporter

internal enum class BugReportError { DESCRIPTION, DELIVERY }

internal class BugReportModel(private val reporter: ErrorReporter, private val saved: SavedStateHandle) : ViewModel() {
    var description by mutableStateOf(saved.get<String>("description") ?: "")
        private set
    var error by mutableStateOf(if (saved.get<Boolean>("invalid") == true) BugReportError.DESCRIPTION else null)
        private set
    var submitting by mutableStateOf(false)
        private set
    var submitted by mutableStateOf(saved.get<Boolean>("submitted") ?: false)
        private set

    /** A report being sent is no longer the person's to lose. */
    val dirty: Boolean get() = description.isNotBlank() && !submitting && !submitted

    fun finish() {
        if (submitted) {
            submitted = false
            saved["submitted"] = false
        }
    }

    fun edit(value: String) {
        if (submitting || submitted || value.length > 4096) return
        description = value
        saved["description"] = value
        error = null
        saved["invalid"] = false
    }

    fun submit() {
        if (submitting || submitted) return
        if (description.isBlank() || description.length > 4096) {
            error = BugReportError.DESCRIPTION
            saved["invalid"] = true
            return
        }
        submitting = true
        error = null
        viewModelScope.launch {
            try {
                if (reporter.reportBug(description.trim())) {
                    submitted = true
                    saved["submitted"] = true
                    description = ""
                    saved.remove<String>("description")
                } else error = BugReportError.DELIVERY
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = BugReportError.DELIVERY
            } finally {
                submitting = false
            }
        }
    }
}

@Composable
internal fun BugReportScreen(model: BugReportModel, available: Boolean, enabled: Boolean, onBack: () -> Unit) {
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(model.error) {
        if (model.error == BugReportError.DESCRIPTION) {
            scroll.animateScrollTo(0)
            input.requestInputMode(InputMode.Keyboard)
            focus.requestFocus()
        }
    }
    val sendEnabled = available && enabled && !model.submitting
    val sendLabel = stringResource(if (model.submitting) Res.string.bug_sending else Res.string.bug_send)
    StickyActionScaffold(actions = {
        Button(onClick = { if (model.submitted) onBack() else model.submit() },
            enabled = model.submitted || sendEnabled, modifier = Modifier.fillMaxWidth()) {
            Text(if (model.submitted) stringResource(Res.string.bug_done) else sendLabel)
        }
    }, topBarAction = {
        TextButton(onClick = { if (model.submitted) onBack() else model.submit() }, enabled = model.submitted || sendEnabled) {
            Text(if (model.submitted) stringResource(Res.string.bug_done) else sendLabel)
        }
    }) { contentModifier ->
        Column(contentModifier.verticalScroll(scroll).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (model.submitted) {
                Text(stringResource(Res.string.bug_queued), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Text(stringResource(Res.string.bug_queued_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(stringResource(Res.string.bug_intro), style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(value = model.description, onValueChange = model::edit,
                    label = { Text(stringResource(Res.string.bug_description)) },
                    supportingText = {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(if (model.error == BugReportError.DESCRIPTION) Res.string.bug_required else Res.string.bug_hint))
                            Text(stringResource(Res.string.bug_count, model.description.length),
                                modifier = Modifier.align(Alignment.End))
                        }
                    }, isError = model.error == BugReportError.DESCRIPTION,
                    minLines = 4, maxLines = 8, enabled = !model.submitting,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus))
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(Res.string.bug_privacy_title), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(Res.string.bug_privacy), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(Res.string.privacy_responsible), style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { uriHandler.openUri(PRIVACY_POLICY_URL) }) {
                            Text(stringResource(Res.string.privacy_policy))
                        }
                    }
                }
                if (!available || !enabled) {
                    Text(stringResource(if (!available) Res.string.bug_unavailable else Res.string.bug_enable),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = onBack) { Text(stringResource(Res.string.bug_settings)) }
                }
                if (model.submitting) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (model.error == BugReportError.DELIVERY) {
                    Text(stringResource(Res.string.bug_failed), color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        }
    }
}
