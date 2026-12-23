package ph.notifly.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.parser.NotificationTemplateParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.repository.NotificationTemplateRepository
import ph.notifly.ui.theme.Space

/** Preview result for a message the standard parser already accepts; templates only run when it refuses. */
private val StandardParsing = ParseOutcome.Unrecognized("Standard parsing handles this message.")

class NotificationTemplatesModel(private val repository: NotificationTemplateRepository) : ScreenModel() {
    val templates: StateFlow<List<NotificationTemplate>> = repository.observe()
        .guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun save(template: NotificationTemplate) = work {
        try {
            repository.save(template)
            navigate("notification-templates")
        } catch (error: IllegalArgumentException) {
            mutableEvents.emit(UiEvent.Message(error.message ?: "Check the template and try again.", unchanged = true))
        }
    }

    fun setEnabled(template: NotificationTemplate, enabled: Boolean) =
        work { repository.save(template.copy(enabled = enabled)) }

    fun delete(id: Long) = work { repository.delete(id); navigate("notification-templates") }
}

@Composable
fun NotificationTemplatesScreen(model: NotificationTemplatesModel, allowedApps: List<AllowedApp>) {
    val templates by model.templates.collectAsState()
    val read by model.readState.collectAsState()
    if (!read.loaded) {
        if (read.failed) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val apps = remember(allowedApps) { allowedApps.associateBy { it.packageName } }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        if (read.failed) item { ReadErrorBanner(true, model::retryRead) }
        item {
            Text("Templates recognize one explicit amount from one allowed app. They stay on this device and always create drafts for review.")
        }
        item {
            Button(
                onClick = { model.navigate("notification-template/0") },
                modifier = Modifier.fillMaxWidth(),
                enabled = allowedApps.any { it.listening },
            ) { Text("Add template") }
        }
        if (allowedApps.none { it.listening }) item {
            Text("Allow a notification app before adding templates.")
        }
        if (templates.isEmpty()) item {
            Text("No templates yet. Use exact message text and replace only the amount with {amount}.")
        }
        items(templates, key = { it.id }) { template ->
            val appLabel = apps[template.sourceApp]?.label ?: template.sourceApp
            SettingsGroup {
                SettingsRow(
                    template.merchant?.takeIf { it.isNotBlank() } ?: appLabel,
                    "$appLabel · ${template.pattern}",
                    onClick = { model.navigate("notification-template/${template.id}") },
                )
                SettingsRow("Template on", "${if (template.enabled) "On" else "Off"} · Tap to change", checked = template.enabled,
                    onCheckedChange = { model.setEnabled(template, it) })
            }
        }
    }
}

@Composable
fun NotificationTemplateEditorScreen(
    model: NotificationTemplatesModel,
    id: Long,
    allowedApps: List<AllowedApp>,
    appLabels: Map<String, String>,
    initialSource: String? = null,
    onMessage: (String) -> Unit,
) {
    val templates by model.templates.collectAsState()
    val read by model.readState.collectAsState()
    if (!read.loaded) {
        if (read.failed) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    val original = templates.find { it.id == id }
    if (id != 0L && original == null) {
        EmptyState("This template is gone.", "It may have been deleted.", Modifier.fillMaxSize()) {
            TextButton(onClick = { model.navigate("notification-templates") }) { Text("Back to templates") }
        }
        return
    }

    val appChoices = remember(allowedApps, original?.sourceApp) {
        allowedApps.filter { it.listening || it.packageName == original?.sourceApp }.sortedBy { it.label.lowercase() }
    }
    val appChoicePackages = remember(appChoices) { appChoices.mapTo(HashSet()) { it.packageName } }
    var sourceApp by rememberSaveable(id) {
        mutableStateOf((original?.sourceApp ?: initialSource)?.takeIf { it in appChoicePackages })
    }
    var pattern by rememberSaveable(id) { mutableStateOf(original?.pattern.orEmpty()) }
    var merchant by rememberSaveable(id) { mutableStateOf(original?.merchant.orEmpty()) }
    var type by rememberSaveable(id) { mutableStateOf(original?.type ?: TransactionType.EXPENSE) }
    var enabled by rememberSaveable(id) { mutableStateOf(original?.enabled ?: true) }
    var sample by remember(id) { mutableStateOf("") }
    var showDelete by rememberSaveable(id) { mutableStateOf(false) }
    var attempt by rememberSaveable(id) { mutableIntStateOf(0) }
    val clipboard = LocalClipboardManager.current
    val preview = remember(sourceApp, pattern, merchant, type, sample, templates, allowedApps) {
        val candidate = sourceApp?.let {
            NotificationTemplate(sourceApp = it, pattern = pattern, type = type, merchant = merchant.ifBlank { null })
        }
        if (candidate == null || sample.isBlank()) null else runCatching {
            // The capture path: standard parsing first, then this app's other enabled templates and the user's other finance apps.
            val financeApps = allowedApps.filter { it.finance && it.packageName != candidate.sourceApp }.map { it.label }
            if (NotificationParser().parse(sample, financeApps) !is ParseOutcome.Unrecognized) StandardParsing
            else NotificationTemplateParser().parse(
                sample,
                templates.filter { it.sourceApp == candidate.sourceApp && it.id != id } + candidate,
                financeApps,
            )
        }.getOrNull()
    }
    var validation by rememberSaveable(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(attempt) {
        if (attempt > 0 && validation != null) onMessage(validation!!)
    }
    val save = {
        attempt++
        val value = sourceApp?.let {
            NotificationTemplate(sourceApp = it, pattern = pattern, type = type, merchant = merchant.trim().ifBlank { null }, enabled = enabled)
        }
        validation = when {
            value == null -> "Choose an allowed app."
            else -> runCatching { value.validate() }.exceptionOrNull()?.message
        }
        if (value != null && validation == null) model.save(value.copy(id = original?.id ?: 0))
    }
    StickyActionScaffold(actions = {
        Button(onClick = save, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text("Save template")
        }
    }) { contentModifier ->
        LazyColumn(
            contentModifier,
            contentPadding = PaddingValues(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            if (read.failed) item { ReadErrorBanner(true, model::retryRead) }
            if (appChoices.isNotEmpty()) item {
                ChoiceField(
                    "Allowed app",
                    sourceApp?.let { appLabels[it] ?: it } ?: "Choose an app",
                    appChoices,
                    label = { it.label },
                ) { sourceApp = it.packageName; validation = null }
            } else item { Text("Allow a notification app before adding templates.") }
            item {
                OutlinedTextField(
                    value = pattern,
                    onValueChange = { pattern = it; validation = null },
                    label = { Text("Message template") },
                    supportingText = { Text("Use stable wording and {amount} exactly once. Leave out names, account numbers, and notification IDs. No code or regular expressions run.") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 5,
                    isError = validation != null,
                )
            }
            item {
                Text("Direction")
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    Segments(listOf("Expense", "Income"), if (type == TransactionType.INCOME) 1 else 0) {
                        type = if (it == 1) TransactionType.INCOME else TransactionType.EXPENSE
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = merchant,
                    onValueChange = { merchant = it },
                    label = { Text("Merchant (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
            }
            item {
                OutlinedTextField(
                    value = sample,
                    onValueChange = { sample = it },
                    label = { Text("Synthetic example") },
                    supportingText = { Text("Use invented details. This example is only checked on this screen; it is not saved or sent.") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 5,
                )
            }
            if (sample.isNotBlank()) item {
                val matched = preview as? ParseOutcome.Parsed
                Text(
                    when {
                        preview == null -> "No match. The capture will stay unrecognized."
                        preview === StandardParsing -> "Standard parsing already handles this message, so this template would not run."
                        preview is ParseOutcome.Unrecognized -> preview.reason
                        matched != null -> "Matches as ${if (matched.draft.type == TransactionType.INCOME) "income" else "expense"}. It will still need review."
                        else -> "No match. The capture will stay unrecognized."
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = {
                    val result = when (preview) {
                        StandardParsing -> "handled by standard parsing"
                        is ParseOutcome.Parsed -> "matched"
                        is ParseOutcome.Unrecognized -> "ambiguous or blocked"
                        else -> "unrecognized"
                    }
                    val direction = matched?.draft?.type?.name ?: "none"
                    clipboard.setText(AnnotatedString(
                        "Notifly parser feedback\nResult: $result\nDirection: $direction\nMessage text, amount, merchant, and app identity omitted.",
                    ))
                    onMessage("Copied sanitized parser feedback")
                }) { Text("Copy sanitized feedback") }
            }
            if (original != null) item {
                SettingsGroup {
                    SettingsRow("Template on", "When off, future captures stay with standard parsing", checked = enabled,
                        onCheckedChange = { enabled = it })
                }
                TextButton(
                    onClick = { showDelete = true },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Delete template") }
            }
            if (validation != null) item { Text(validation!!, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (showDelete && original != null) AlertDialog(
        onDismissRequest = { showDelete = false },
        title = { Text("Delete this template?") },
        text = { Text("Future captures from this app will use standard parsing only.") },
        confirmButton = {
            TextButton(onClick = { showDelete = false; model.delete(original.id) },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } },
    )
}
