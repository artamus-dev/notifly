package ph.notifly.ui

import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.parser.NotificationParser
import ph.notifly.data.parser.ParseOutcome
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.CaptureRepository
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.Space

data class LogState(val captures: List<RawCapture> = emptyList(), val filter: CaptureResult? = null, val keepRaw: Boolean = false,
    val retentionDays: Int = RawCapture.DEFAULT_RETENTION_DAYS)
class LogModel(private val captures: CaptureRepository, private val preferences: AppPreferences,
               computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val filter = MutableStateFlow<CaptureResult?>(null)
    val state = combine(captures.observeLog(), filter, preferences.keepRawText, preferences.logRetentionDays) { rows, f, keep, days ->
        LogState(rows.filter { f == null || it.result == f }
            .sortedByDescending { it.capturedAt }, f, keep, days)
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LogState())
    init { work { captures.purgeExpired() } }
    fun filter(value: CaptureResult?) { filter.value = value }
    /** Updates retention and permanently redacts stored bodies when retention is disabled. */
    fun retain(value: Boolean) = work {
        preferences.setKeepRawText(value)
        if (!value) captures.redactBodies()
    }
    fun clear() = work { captures.clearLog() }
    /** Asks first, through [confirm] with the number of entries, when a shorter time would delete some right away. */
    fun keepFor(days: Int, confirm: (Int) -> Unit) = work {
        val cutoff = Clock.System.now() - days.days
        val stale = captures.observeLog().first().count { it.capturedAt < cutoff }
        if (stale > 0) confirm(stale) else applyRetention(days)
    }
    fun applyRetention(days: Int) = work { preferences.setLogRetentionDays(days); captures.purgeExpired() }
}

private fun CaptureResult.label() = when (this) {
    CaptureResult.PARSED -> "Parsed"
    CaptureResult.NEEDS_REVIEW -> "Needs review"
    CaptureResult.UNRECOGNIZED -> "Not recognized"
    CaptureResult.IGNORED -> "Ignored"
    CaptureResult.BILL -> "Bill"
    CaptureResult.STATEMENT -> "Card statement"
}

private fun CaptureResult?.icon() = when (this) {
    null -> Res.drawable.symbol_list
    CaptureResult.PARSED -> Res.drawable.symbol_check
    CaptureResult.NEEDS_REVIEW -> Res.drawable.symbol_pending_actions
    CaptureResult.UNRECOGNIZED -> Res.drawable.symbol_help
    CaptureResult.IGNORED -> Res.drawable.symbol_clear
    CaptureResult.BILL -> Res.drawable.symbol_event_upcoming
    CaptureResult.STATEMENT -> Res.drawable.symbol_credit_card
}

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun LogScreen(model: LogModel, appLabels: Map<String, String> = emptyMap(), isDebugBuild: Boolean = false,
              twoPane: Boolean = false, demo: Boolean = false, onMessage: (String) -> Unit = {}) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedCaptureId by rememberSaveable { mutableStateOf<Long?>(null) }
    var clear by remember { mutableStateOf(false) }
    var shorten by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val parser = remember { NotificationParser() }
    val saveCsv = rememberCsvSaver(csv = { s.captures.toCsv() }, onMessage = onMessage)
    val listContent: @Composable () -> Unit = {
    Column(Modifier.fillMaxSize()) {
        val filters = listOf(null) + CaptureResult.entries.filter { it != CaptureResult.IGNORED && it != CaptureResult.UNRECOGNIZED } + CaptureResult.UNRECOGNIZED
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.lg, vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            filters.forEach { result ->
                FilterChip(
                    selected = s.filter == result,
                    onClick = { model.filter(result) },
                    leadingIcon = { Icon(painterResource(result.icon()), contentDescription = null, Modifier.size(FilterChipDefaults.IconSize)) },
                    label = { Text(result?.label() ?: "All") },
                )
            }
        }
        Column(Modifier.padding(horizontal = Space.lg)) {
            SettingsGroup {
                SettingsRow("Keep raw text on device", checked = s.keepRaw, onCheckedChange = model::retain)
                // The setting is shared with the real log, which demo mode can't count or warn about.
                if (demo) SettingsRow("Keep log entries for", "Switch off demo mode to change how long entries are kept")
                else SettingsChoiceRow("Keep log entries for", s.retentionDays, RawCapture.RETENTION_CHOICES, { "$it days" }) { days ->
                    if (days != s.retentionDays) model.keepFor(days) { count -> shorten = days to count }
                }
            }
            Text("Raw text stays on device and is removed with its log entry after ${s.retentionDays} days. Text that mentions a one-time password, PIN or verification code is never kept. Exports contain metadata only.", Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isDebugBuild) IconTooltip("Export CSV") { IconButton(onClick = {
                val tab = s.filter?.exportName() ?: "all"
                saveCsv("${tab}_${Clock.System.now().epochSeconds}.csv")
            }, enabled = s.captures.isNotEmpty()) {
                Icon(painterResource(Res.drawable.symbol_file_download), contentDescription = "Export CSV")
            } }
            IconTooltip("Clear log") { IconButton(onClick = { clear = true }, enabled = s.captures.isNotEmpty(), colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Icon(painterResource(Res.drawable.symbol_delete), contentDescription = "Clear log")
            } }
        }
        HorizontalDivider(Modifier.padding(horizontal = Space.lg, vertical = Space.xs))
        TextButton(onClick = { model.navigate("account-review") }) { Text("Assign accounts") }
        ReadErrorBanner(read.failed && read.loaded, model::retryRead, Modifier.padding(horizontal = Space.lg))
        if (read.failed && !read.loaded) {
            ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        } else if (s.captures.isEmpty()) {
            val filter = s.filter
            if (filter == null) EmptyState("Nothing here yet", "Notifications from your allowed apps will show up here.", Modifier.fillMaxSize())
            else EmptyState("No ${filter.label().lowercase()} captures", "Try another result type.", Modifier.fillMaxSize()) {
                TextButton(onClick = { model.filter(null) }) { Text("Show all") }
            }
        } else LazyColumn(Modifier.weight(1f).padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(s.captures, key = { it.id }) { capture ->
                val color = when (capture.result) {
                    CaptureResult.PARSED -> MaterialTheme.accents.income
                    CaptureResult.NEEDS_REVIEW -> MaterialTheme.colorScheme.tertiary
                    CaptureResult.UNRECOGNIZED -> MaterialTheme.colorScheme.error
                    CaptureResult.IGNORED -> MaterialTheme.colorScheme.onSurfaceVariant
                    CaptureResult.BILL, CaptureResult.STATEMENT -> MaterialTheme.colorScheme.tertiary
                }
                val isSelected = selectedCaptureId == capture.id
                val isExpanded = !twoPane && (expanded == capture.id || selectedCaptureId == capture.id)
                val rotation by animateFloatAsState(if (isExpanded) 180f else 0f)
                Card(onClick = {
                    if (twoPane) selectedCaptureId = if (isSelected) null else capture.id
                    else { expanded = if (isExpanded) null else capture.id; selectedCaptureId = null }
                }, colors = brandCardColors(),
                    modifier = Modifier.fillMaxWidth().animateItem().semantics {
                        stateDescription = if (twoPane && isSelected) "Selected" else if (isExpanded) "Expanded" else "Collapsed"
                        customActions = listOf(CustomAccessibilityAction(if (twoPane) {
                            if (isSelected) "Clear selection" else "Select capture"
                        } else if (isExpanded) "Collapse details" else "Expand details") {
                            if (twoPane) selectedCaptureId = if (isSelected) null else capture.id
                            else { expanded = if (isExpanded) null else capture.id; selectedCaptureId = null }
                            true
                        })
                    }) {
                    Column(Modifier.padding(bottom = Space.sm)) {
                        val label = appLabels[capture.sourceApp] ?: capture.sourceApp
                        val headline = "$label · ${capture.result.label()}"
                        // ListItem merges its own subtree; clearing it lets the headline join the card's announcement.
                        Box(Modifier.clearAndSetSemantics { text = AnnotatedString(headline) }) {
                            ListItem(
                                leadingContent = { AppIcon(remember(capture.sourceApp, appLabels) { appLabels.packageFor(capture.sourceApp) }, label) },
                                headlineContent = { Text(headline, color = color) },
                                trailingContent = { Icon(painterResource(Res.drawable.symbol_expand_more), contentDescription = null, modifier = Modifier.rotate(rotation)) },
                                colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                            )
                        }
                        CaptureDetail(
                            capture, label, parser, isExpanded,
                            onAddTransaction = { model.navigate("from-log/${capture.id}") },
                            onTeachTemplate = appLabels.packageFor(capture.sourceApp)?.takeIf { capture.result == CaptureResult.UNRECOGNIZED }?.let {
                                // With two apps sharing the label the sender is unknown, so the editor leaves the app unset.
                                { model.navigate("notification-template/0" + (appLabels.uniquePackageFor(capture.sourceApp)?.let { pkg -> "?sourceApp=$pkg" } ?: "")) }
                            },
                        )
                    }
                }
            }
        }
    }
    }
    if (twoPane) {
        val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
        ListDetailPaneScaffold(directive,
            calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(), null),
            listPane = { TouchSafePane { listContent() } },
            detailPane = { TouchSafePane {
                val capture = s.captures.find { it.id == selectedCaptureId }
                if (capture != null) {
                    val label = appLabels[capture.sourceApp] ?: capture.sourceApp
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg)) {
                        Text("$label · ${capture.result.label()}", style = MaterialTheme.typography.titleLarge)
                        CaptureDetail(
                            capture, label, parser, expanded = true,
                            onAddTransaction = { model.navigate("from-log/${capture.id}") },
                            onTeachTemplate = appLabels.packageFor(capture.sourceApp)?.takeIf { capture.result == CaptureResult.UNRECOGNIZED }?.let {
                                // With two apps sharing the label the sender is unknown, so the editor leaves the app unset.
                                { model.navigate("notification-template/0" + (appLabels.uniquePackageFor(capture.sourceApp)?.let { pkg -> "?sourceApp=$pkg" } ?: "")) }
                            },
                        )
                    }
                } else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Select a capture", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } })
    } else listContent()
    shorten?.let { (days, count) -> AlertDialog(onDismissRequest = { shorten = null }, title = { Text("Keep log entries for $days days?") },
        text = { Text("$count older log ${if (count == 1) "entry is" else "entries are"} deleted now. This action cannot be undone. Your transactions remain.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { shorten = null; model.applyRetention(days) }) { Text("Delete older") } },
        dismissButton = { TextButton(onClick = { shorten = null }) { Text("Cancel") } }) }
    if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear notification log?") },
        text = { Text("This removes the local log. Your transactions remain.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { clear = false; model.clear() }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } })
}

@Composable
private fun CaptureDetail(
    capture: RawCapture,
    label: String,
    parser: NotificationParser,
    expanded: Boolean,
    onAddTransaction: () -> Unit,
    onTeachTemplate: (() -> Unit)?,
) {
    val highlight = MaterialTheme.colorScheme.tertiaryContainer
    val onHighlight = MaterialTheme.colorScheme.onTertiaryContainer
    val body = capture.body ?: "Raw text not retained"
    Text(buildAnnotatedString {
        append(body)
        listOfNotNull(capture.matchedAmount, capture.matchedDirection).filter { it.isNotEmpty() }.forEach { match ->
            val start = body.indexOf(match, ignoreCase = true)
            if (start >= 0) addStyle(SpanStyle(background = highlight, color = onHighlight, fontWeight = FontWeight.Bold), start, start + match.length)
        }
    }, modifier = Modifier.padding(horizontal = Space.lg).animateContentSize(), maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
    AnimatedVisibility(expanded) {
        val draft = remember(capture.body) { capture.body?.let { (parser.parse(it) as? ParseOutcome.Parsed)?.draft } }
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text("Amount: ${capture.matchedAmount ?: "Not identified"}")
            Text("Direction: ${capture.matchedDirection ?: "Not identified"}")
            Text("Merchant: ${draft?.merchant ?: "Not available"}")
            capture.identifiers.orEmpty().forEach { Text("${it.type.label} ID: ${it.value}") }
            Text("Source: $label")
            Text("Captured: ${localDateTimeLabel(capture.capturedAt, is24HourClock())}")
            Text(capture.reason)
            if (capture.result == CaptureResult.UNRECOGNIZED) OutlinedButton(onClick = onAddTransaction) { Text("Create transaction manually") }
            if (onTeachTemplate != null) OutlinedButton(onClick = onTeachTemplate) { Text("Teach a template for this app") }
        }
    }
}

private fun CaptureResult.exportName() = when (this) {
    CaptureResult.PARSED -> "parsed"
    CaptureResult.NEEDS_REVIEW -> "needs_review"
    CaptureResult.UNRECOGNIZED -> "unrecognized"
    CaptureResult.IGNORED -> "ignored"
    CaptureResult.BILL -> "bill"
    CaptureResult.STATEMENT -> "statement"
}
