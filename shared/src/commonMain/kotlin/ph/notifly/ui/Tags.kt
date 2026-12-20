package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_delete
import notifly.shared.generated.resources.symbol_edit
import notifly.shared.generated.resources.symbol_sell
import org.jetbrains.compose.resources.painterResource
import ph.notifly.domain.model.MAX_TAG_NAME
import ph.notifly.domain.model.TAG_SEPARATOR
import ph.notifly.domain.model.Tag
import ph.notifly.domain.model.tagKey
import ph.notifly.domain.repository.TransactionRepository
import ph.notifly.ui.theme.Space

/** Settings → Tags: every tag with how many transactions carry it. Renaming or deleting never changes a transaction. */
class TagsModel(private val repository: TransactionRepository) : ScreenModel() {
    data class Row(val tag: Tag, val count: Int)
    data class State(val loaded: Boolean = false, val rows: List<Row> = emptyList())
    val state = combine(repository.observeTags(), repository.observeTransactionTags()) { tags, links ->
        val counts = links.values.flatten().groupingBy { it }.eachCount()
        State(true, tags.map { Row(it, counts[it.id] ?: 0) })
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), State())
    fun create(name: String) = work { repository.createTag(name); mutableEvents.emit(UiEvent.Message("Tag added")) }
    fun rename(id: Long, name: String) = work { repository.renameTag(id, name); mutableEvents.emit(UiEvent.Message("Tag renamed")) }
    fun delete(id: Long) = work { repository.deleteTag(id); mutableEvents.emit(UiEvent.Message("Tag deleted")) }
}

internal fun tagCount(count: Int) = if (count == 1) "1 transaction" else "$count transactions"

/** Shared name check for create and rename, so the field shows the same rule the repository enforces. */
internal fun tagNameError(name: String, tags: List<Tag>, ownId: Long? = null): String? {
    val clean = name.trim()
    return when {
        clean.isEmpty() -> null
        TAG_SEPARATOR in clean -> "Tag names can't contain “$TAG_SEPARATOR”."
        tags.any { it.id != ownId && tagKey(it.name) == tagKey(clean) } -> "A tag with this name already exists."
        else -> null
    }
}

@Composable
internal fun TagNameField(value: String, onValueChange: (String) -> Unit, error: String?, modifier: Modifier = Modifier) =
    OutlinedTextField(value, { onValueChange(it.take(MAX_TAG_NAME).trimEnd { c -> c.isHighSurrogate() }) }, modifier.fillMaxWidth(),
        label = { Text("Tag name") }, singleLine = true, isError = error != null,
        supportingText = { Text(error ?: "${value.length}/$MAX_TAG_NAME") })

/** Creates ([ownId] null) or renames a tag. */
@Composable
internal fun TagNameDialog(tags: List<Tag>, ownId: Long?, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(ownId) { mutableStateOf(initial) }
    val error = tagNameError(name, tags, ownId)
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (ownId == null) "New tag" else "Rename tag") },
        text = { TagNameField(name, { name = it }, error) },
        confirmButton = { TextButton(enabled = name.isNotBlank() && error == null, onClick = { onSave(name.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

@Composable
fun TagsScreen(model: TagsModel) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    var naming by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf<Long?>(null) }
    // Dialogs have their own window above the lock screen, so close them when the app locks.
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) { naming = null; deleting = null } }
    val tags = s.rows.map { it.tag }
    if (!s.loaded && read.failed) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { ReadErrorBanner(read.failed && s.loaded, model::retryRead) }
        item { Button(onClick = { naming = 0L }, Modifier.fillMaxWidth()) { Text("Add tag") } }
        item {
            Text("Tags group transactions across categories, such as a trip or a project. Renaming or deleting a tag never changes an amount, category or review status.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (s.loaded && s.rows.isNotEmpty()) item {
            SettingsGroup {
                s.rows.forEach { (tag, count) ->
                    SettingsRow(tag.name, tagCount(count), titleMaxLines = 2,
                        leadingContent = { Icon(painterResource(Res.drawable.symbol_sell), null) },
                        trailingContent = { Row {
                            IconTooltip("Rename ${tag.name}") { IconButton(onClick = { naming = tag.id }) {
                                Icon(painterResource(Res.drawable.symbol_edit), "Rename ${tag.name}") } }
                            IconTooltip("Delete ${tag.name}") { IconButton(onClick = { deleting = tag.id }) {
                                Icon(painterResource(Res.drawable.symbol_delete), "Delete ${tag.name}", tint = MaterialTheme.colorScheme.error) } }
                        } })
                }
            }
        }
        if (s.loaded && s.rows.isEmpty()) item {
            EmptyState("No tags yet", "Add one here, or from a transaction's details or a selection in Transactions.")
        }
    }
    naming?.let { id ->
        val original = s.rows.find { it.tag.id == id }?.tag
        if (id == 0L || original != null) TagNameDialog(tags, original?.id, original?.name.orEmpty(), { naming = null }) { name ->
            naming = null
            if (original == null) model.create(name) else model.rename(id, name)
        }
    }
    deleting?.let { id ->
        val row = s.rows.find { it.tag.id == id }
        if (row != null) AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete “${row.tag.name}”?") },
            text = { Text("Removes the tag from ${tagCount(row.count)}. The transactions stay, with the same amounts, categories, review status and missions.") },
            confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                onClick = { deleting = null; model.delete(id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } })
    }
}

/** Tags of one saved transaction. Changes save immediately and never touch the transaction itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TransactionTags(tags: List<Tag>, selected: Set<Long>, onToggle: (Long, Boolean) -> Unit, onCreate: (String) -> Unit,
                             modifier: Modifier = Modifier) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) picking = false }
    val chosen = tags.filter { it.id in selected }
    Column(modifier.fillMaxWidth().padding(vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text("Tags", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() })
        if (chosen.isEmpty()) Text("None", style = MaterialTheme.typography.bodyLarge)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            chosen.forEach { tag ->
                AssistChip(onClick = { picking = true }, label = { Text(tag.name) },
                    leadingIcon = { Icon(painterResource(Res.drawable.symbol_sell), null, Modifier.size(AssistChipDefaults.IconSize)) })
            }
        }
        TextButton(onClick = { picking = true }, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (chosen.isEmpty()) "Add tags" else "Edit tags") }
    }
    if (picking) TagPickerSheet(tags, selected, onToggle, onCreate) { picking = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TagPickerSheet(tags: List<Tag>, selected: Set<Long>, onToggle: (Long, Boolean) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val error = tagNameError(name, tags)
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        Text("Tags", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = Space.xxl).semantics { heading() })
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.xxl, vertical = Space.sm), verticalAlignment = androidx.compose.ui.Alignment.Top) {
            TagNameField(name, { name = it }, error, Modifier.weight(1f))
            TextButton(enabled = name.isNotBlank() && error == null, onClick = { onCreate(name.trim()); name = "" },
                modifier = Modifier.padding(start = Space.sm, top = Space.sm)) { Text("Add") }
        }
        if (tags.isEmpty()) Text("No tags yet. Name one above.", Modifier.padding(horizontal = Space.xxl),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(Modifier.padding(bottom = Space.xxl)) {
            items(tags, key = { it.id }) { tag ->
                val checked = tag.id in selected
                ListItem(headlineContent = { Text(tag.name) }, leadingContent = { Checkbox(checked, onCheckedChange = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.toggleable(checked, role = Role.Checkbox) { onToggle(tag.id, it) })
            }
        }
    }
}

/** Bulk add ([attach]) or remove of one tag. Adding accepts a new name; removing offers only tags the selection has. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BulkTagDialog(attach: Boolean, tags: List<Tag>, count: Int, busy: Boolean, onDismiss: () -> Unit, onApply: (String) -> Unit) {
    var name by rememberSaveable(attach) { mutableStateOf("") }
    val existing = tags.find { tagKey(it.name) == tagKey(name) }
    val error = if (attach && existing == null) tagNameError(name, tags) else null
    val ready = name.isNotBlank() && error == null && (attach || existing != null)
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(if (attach) "Add tag" else "Remove tag") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(if (attach) "Adds the tag to ${tagCount(count)}. Amounts, categories, review status and missions stay unchanged."
                else "Removes the tag from the selected transactions that have it. Nothing else changes.")
            if (attach) TagNameField(name, { name = it }, error)
            if (tags.isEmpty() && !attach) Text("The selected transactions have no tags.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                tags.forEach { tag ->
                    FilterChip(tagKey(tag.name) == tagKey(name), onClick = { name = tag.name }, label = { Text(tag.name) })
                }
            }
        } },
        confirmButton = { TextButton(enabled = ready && !busy, onClick = { onApply(name.trim()) },
            colors = if (attach) ButtonDefaults.textButtonColors() else ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
            Text(if (busy) "Applying…" else if (attach) "Add tag" else "Remove tag") } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Cancel") } })
}
