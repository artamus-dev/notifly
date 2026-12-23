package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.Space

class MerchantRulesModel(private val rules: MerchantRuleRepository, private val ledger: LedgerRepository,
                         transactions: TransactionRepository) : ScreenModel() {
    data class State(val loaded: Boolean = false, val rules: List<MerchantRule> = emptyList(),
        val categories: List<Category> = emptyList(), val conflictedIds: Set<Long> = emptySet(),
        val accounts: List<Account> = emptyList())
    val state = combine(rules.observe(), ledger.observeCategories(), transactions.observeAll(), ledger.observeAccounts()) { all, categories, history, accounts ->
        val active = categories.filter { !it.archived }.mapTo(HashSet()) { it.id }
        val conflicted = HashSet<Long>()
        history.filter { it.type != TransactionType.TRANSFER }.sortedByDescending { it.occurredAt }.take(500)
            .distinctBy { it.title to it.type }
            .forEach { t -> (all.matchFor(t.title, t.type, active) as? RuleMatch.Conflict)?.rules?.forEach { conflicted += it.id } }
        State(true, all, categories, conflicted, accounts)
    }.flowOn(Dispatchers.Default).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), State())
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    private val mutablePreview = MutableStateFlow<RulePreview?>(null)
    val preview = mutablePreview.asStateFlow()
    private var previewJob: Job? = null

    fun save(rule: MerchantRule) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        work { try { rules.save(rule); navigate("merchant-rules") } finally { mutableBusy.value = false } }
    }
    fun delete(id: Long) = work { rules.delete(id); navigate("merchant-rules") }
    fun setEnabled(rule: MerchantRule, on: Boolean) = work { rules.save(rule.copy(enabled = on)) }
    /** Counts what [rule] would match; null clears the count. */
    fun refreshPreview(rule: MerchantRule?) {
        previewJob?.cancel()
        if (rule == null) { mutablePreview.value = null; return }
        previewJob = work { mutablePreview.value = rules.preview(rule) }
    }
    fun applyToWaiting(rule: MerchantRule) = work {
        val changed = rules.applyToWaiting(rule)
        mutableEvents.emit(UiEvent.Message(if (changed == 0) "Nothing to apply" else "Applied to $changed in review", unchanged = changed == 0))
        mutablePreview.value = rules.preview(rule)
    }
}

@Composable
fun MerchantRulesScreen(model: MerchantRulesModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    val visible = remember(s.rules) { s.rules.filter { it.visible }.sortedBy { it.pattern } }
    val byName = remember(s.categories) { s.categories.associateBy { it.id } }
    fun subtitle(rule: MerchantRule) = buildList {
        add(byName[rule.categoryId].let { if (it == null) "Category deleted" else if (it.archived) "Category archived" else it.name })
        add(if (rule.type == TransactionType.INCOME) "Income" else "Expense")
        if (rule.accountId != null) {
            val account = s.accounts.find { it.id == rule.accountId }
            add(if (account == null || account.archived || rule.sourceApp !in account.linkedApps) "Account unavailable"
                else "${account.name} from ${appLabels[rule.sourceApp] ?: rule.sourceApp}")
        }
        if (rule.source == MerchantRuleSource.LEARNED && !rule.settled) add("Paused · confirm the same category twice to resume")
        if (rule.id in s.conflictedIds) add("Overlaps another rule")
    }.joinToString(" · ")
    @Composable
    fun Section(title: String, list: List<MerchantRule>) {
        if (list.isEmpty()) return
        Column {
            SettingsSection(title)
            SettingsGroup {
                list.forEach { rule ->
                    SettingsRow(if (rule.match == MerchantMatch.EXACT) rule.pattern else "Contains “${rule.pattern}”", subtitle(rule),
                        onClick = { model.navigate("merchant-rule/${rule.id}") })
                }
            }
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { ReadErrorBanner(read.failed && read.loaded, model::retryRead) }
        if (!s.loaded && read.failed) item { ReadErrorState(model::retryRead) }
        item { Button(onClick = { model.navigate("merchant-rule/0") }, Modifier.fillMaxWidth()) { Text("Add rule") } }
        if (s.loaded && visible.isEmpty()) item {
            Text("Confirm the same category for a merchant twice and Notifly remembers it. You can also add a rule yourself.")
        }
        item { Section("Set by you", visible.filter { it.enabled && it.source == MerchantRuleSource.MANUAL }) }
        item { Section("Learned", visible.filter { it.enabled && it.source == MerchantRuleSource.LEARNED }) }
        item { Section("Off", visible.filter { !it.enabled }) }
    }
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun MerchantRuleEditorScreen(model: MerchantRulesModel, id: Long, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val preview by model.preview.collectAsState()
    val read by model.readState.collectAsState()
    if (!s.loaded && read.failed) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    if (!s.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = "Loading rule" })
        }
        return
    }
    val original = s.rules.find { it.id == id }
    if (id != 0L && original == null) {
        if (read.failed) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else EmptyState("This rule is gone.", "It may have been deleted.", Modifier.fillMaxSize()) {
            FilledTonalButton(onClick = { model.navigate("merchant-rules") }) { Text("Back to Merchant rules") }
        }
        return
    }
    var merchant by rememberSaveable(id) { mutableStateOf(original?.pattern.orEmpty()) }
    var contains by rememberSaveable(id) { mutableStateOf(original?.match == MerchantMatch.CONTAINS) }
    var income by rememberSaveable(id) { mutableStateOf(original?.type == TransactionType.INCOME) }
    var categoryId by rememberSaveable(id) { mutableStateOf(original?.categoryId) }
    var sourceApp by rememberSaveable(id) { mutableStateOf(original?.sourceApp) }
    var accountId by rememberSaveable(id) { mutableStateOf(original?.accountId) }
    var enabled by rememberSaveable(id) { mutableStateOf(original?.enabled ?: true) }
    var merchantError by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var categoryError by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var accountError by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var saveAttempt by rememberSaveable(id) { mutableIntStateOf(0) }
    var showDelete by remember(id) { mutableStateOf(false) }
    val type = if (income) TransactionType.INCOME else TransactionType.EXPENSE
    val match = if (contains) MerchantMatch.CONTAINS else MerchantMatch.EXACT
    val pattern = normalizeMerchant(merchant)
    val merchantFocus = remember { FocusRequester() }
    val formState = rememberLazyListState()
    LaunchedEffect(saveAttempt) {
        if (merchantError != null) {
            formState.animateScrollToItem(1)
            merchantFocus.requestFocus()
        } else if (categoryError != null) formState.animateScrollToItem(4)
        else if (accountError != null) formState.animateScrollToItem(6)
    }
    val draft = if (pattern.isEmpty() || categoryId == null) null else MerchantRule(id, pattern, match, type, categoryId!!, MerchantRuleSource.MANUAL)
        ?.copy(accountId = accountId.takeIf { sourceApp != null }, sourceApp = sourceApp.takeIf { accountId != null })
    LaunchedEffect(pattern, match, type, categoryId, accountId, sourceApp) { model.refreshPreview(draft) }
    val unchanged = original != null && pattern == original.pattern && match == original.match && categoryId == original.categoryId &&
        accountId == original.accountId && sourceApp == original.sourceApp
    val save: () -> Unit = {
        saveAttempt++
        merchantError = if (pattern.isEmpty()) "Enter a merchant name." else null
        categoryError = if (categoryId == null) "Choose a category." else null
        accountError = if (sourceApp != null && accountId == null) "Choose an account." else null
        if (draft != null && accountError == null) model.save(
            if (original != null && original.source == MerchantRuleSource.LEARNED && unchanged) original.copy(enabled = enabled)
            else draft.copy(enabled = enabled, settled = true, candidateId = null, streak = 0))
    }
    StickyActionScaffold(actions = {
        Button(enabled = !busy, onClick = save, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (busy) "Saving…" else "Save rule") }
    }, topBarAction = { TextButton(enabled = !busy, onClick = save) { Text(if (busy) "Saving…" else "Save rule") }
    }) { contentModifier ->
        LazyColumn(contentModifier, state = formState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { ReadErrorBanner(read.failed && read.loaded, model::retryRead) }
            item { OutlinedTextField(merchant, { merchant = it; merchantError = null }, label = { Text("Merchant name") },
                modifier = Modifier.fillMaxWidth().focusRequester(merchantFocus), singleLine = true, isError = merchantError != null,
                supportingText = merchantError?.let { { Text(it) } }) }
            item { Segments(listOf("Exact name", "Contains"), if (contains) 1 else 0) { contains = it == 1 } }
            item {
                if (original == null) Segments(listOf("Expense", "Income"), if (income) 1 else 0) {
                    if ((it == 1) != income) { income = it == 1; categoryId = null }
                } else Text("Type: ${if (income) "Income" else "Expense"}")
            }
            item {
                val choices = s.categories.filter { it.type == type && (!it.archived || it.id == categoryId) }.recommended(LocalCategoryChoices.current)
                ChoiceField("Category", s.categories.find { it.id == categoryId }?.name ?: "Choose a category", choices,
                    error = categoryError, label = { it.name }) { categoryId = it.id; categoryError = null }
            }
            item {
                val apps = remember(s.accounts, appLabels) {
                    s.accounts.filter { !it.archived }.flatMap { it.linkedApps }.distinct().sortedBy { (appLabels[it] ?: it).lowercase() }
                }
                ChoiceField("Account for app", sourceApp?.let { appLabels[it] ?: it } ?: "None", listOf<String?>(null) + apps,
                    label = { it?.let { app -> appLabels[app] ?: app } ?: "None" }) {
                    if (it != sourceApp) { sourceApp = it; accountId = null; accountError = null }
                }
            }
            sourceApp?.let { app ->
                item {
                    AccountPicker("Account", accountId,
                        s.accounts.filter { (!it.archived && app in it.linkedApps) || it.id == original?.accountId && app == original.sourceApp },
                        error = accountError, searchable = false) { accountId = it; accountError = null }
                }
                item {
                    Text("Captures from this app go to this account unless the notification shows a different card or account number.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (original != null) item { SettingsGroup { SettingsRow("Rule on", "When off, Notifly won't prefill this category",
                checked = enabled, onCheckedChange = { enabled = it }) } }
            preview?.takeIf { draft != null }?.let { p ->
                item { Text("Matches ${p.confirmed} confirmed and ${p.waiting} in review", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (p.waiting > 0 && unchanged && original != null) item {
                    FilledTonalButton(enabled = !busy, onClick = { model.applyToWaiting(original) }) { Text("Apply to ${p.waiting} in review") }
                }
            }
            if (original != null) item {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), enabled = !busy,
                    onClick = { showDelete = true }) { Text("Delete rule") }
            }
        }
    }
    if (showDelete && original != null) AlertDialog(onDismissRequest = { showDelete = false },
        title = { Text("Delete this rule?") },
        text = { Text("Notifly stops prefilling this category. Transactions keep their categories.") },
        confirmButton = { TextButton(onClick = { showDelete = false; model.delete(original.id) },
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { showDelete = false }) { Text("Cancel") } })
}
