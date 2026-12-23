package ph.notifly.ui

import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.review_drafts_assigned
import notifly.shared.generated.resources.review_drafts_discarded
import notifly.shared.generated.resources.symbol_clear
import notifly.shared.generated.resources.symbol_check
import notifly.shared.generated.resources.symbol_delete
import notifly.shared.generated.resources.symbol_expand_more
import notifly.shared.generated.resources.symbol_star
import notifly.shared.generated.resources.symbol_star_filled
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.SavedStateHandle
import androidx.savedstate.SavedState
import androidx.savedstate.read
import androidx.savedstate.savedState
import kotlinx.coroutines.flow.*
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.repository.*
import kotlin.time.Clock
import kotlinx.datetime.todayIn
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.tabular

class LedgerSettingsModel(private val ledger: LedgerRepository, apps: AllowListRepository,
                          private val transactions: TransactionRepository? = null, preferences: AppPreferences? = null,
                          statements: CardStatementRepository? = null, private val debts: DebtRepository? = null,
                          private val goals: GoalRepository? = null, private val rules: MerchantRuleRepository? = null,
                          captures: CaptureRepository? = null) : ScreenModel() {
    val statementCounts: StateFlow<Map<Long, Int>?> = (statements?.observeStatements() ?: flowOf(emptyList()))
        .map<_, Map<Long, Int>?> { list -> list.groupingBy { it.cardAccountId }.eachCount() }
        .guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), if (statements == null) emptyMap() else null)
    data class State(val accounts: List<Account> = emptyList(), val categories: List<Category> = emptyList(),
        val apps: List<AllowedApp> = emptyList(), val drafts: List<CapturedDraft> = emptyList(), val loaded: Boolean = false,
        val installedPackages: Set<String> = emptySet(), val hideAmounts: Boolean = true,
        val budgetCadence: BudgetCadence = BudgetCadence.MONTHLY,
        /** Log entries behind [drafts], by capture ID; only the review screen loads them. */
        val captures: Map<Long, RawCapture> = emptyMap(),
        val logRetentionDays: Int = RawCapture.DEFAULT_RETENTION_DAYS)
    val state = combine(ledger.observeAccounts(), ledger.observeCategories(), apps.observeAll(), ledger.observeDrafts()) { a, c, apps, drafts ->
        State(a, c, apps, drafts, true)
    }.combine(apps.observeInstalled()) { state, installed ->
        state.copy(installedPackages = installed.mapTo(mutableSetOf()) { it.packageName })
    }.combine(preferences?.hideAmounts ?: flowOf(false)) { state, hidden ->
        state.copy(hideAmounts = hidden)
    }.combine(ledger.observeFinancialConfiguration()) { state, config ->
        state.copy(budgetCadence = config.period.cadence)
    }.combine(captures.linkedTo(ledger.observeDrafts().map { all -> all.mapNotNull { it.captureId }.toSet() })) { state, linked ->
        state.copy(captures = linked)
    }.combine(preferences?.logRetentionDays ?: flowOf(RawCapture.DEFAULT_RETENTION_DAYS)) { state, days ->
        state.copy(logRetentionDays = days)
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), State())
    /** Accounts that any transaction touches; their currency is locked. The DAO enforces the same rule on save. */
    val accountsWithTransactions: StateFlow<Set<Long>> = (transactions?.observeAll() ?: flowOf(emptyList()))
        .map { rows -> rows.flatMapTo(mutableSetOf()) { listOfNotNull(it.accountId, it.toAccountId) } as Set<Long> }
        .guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    data class CategoryDeletion(val usage: LedgerRepository.CategoryUsage? = null, val error: String? = null)
    private val mutableCategoryDeletion = MutableStateFlow<CategoryDeletion?>(null)
    val categoryDeletion = mutableCategoryDeletion.asStateFlow()
    fun save(account: Account) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        work { try { ledger.saveAccount(account); navigate("accounts") } finally { mutableBusy.value = false } }
    }
    fun save(category: Category) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        work { try { ledger.saveCategory(category); navigate("categories") } finally { mutableBusy.value = false } }
    }
    /** [closure] is null while loading; [failed] still lets the person archive, since archiving is reversible. */
    data class ClosureCheck(val account: Account? = null, val closure: AccountClosure? = null, val failed: Boolean = false)
    private val mutableClosureCheck = MutableStateFlow<ClosureCheck?>(null)
    val closureCheck = mutableClosureCheck.asStateFlow()
    private var closureJob: kotlinx.coroutines.Job? = null
    fun checkClosure(account: Account) {
        closureJob?.cancel()
        mutableClosureCheck.value = ClosureCheck(account)
        closureJob = work {
            try {
                val rows = transactions?.observeAll()?.first().orEmpty()
                val today = Clock.System.todayIn(kotlinx.datetime.TimeZone.currentSystemDefault())
                val plans = debts?.let { debtStatuses(it.observeDebts().first(), it.observePayments().first(), rows, today) }.orEmpty()
                mutableClosureCheck.value = ClosureCheck(account, accountClosure(account, rows, ledger.observeDrafts().first(), plans,
                    goals?.observeGoals()?.first().orEmpty(), rules?.observe()?.first().orEmpty()))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { mutableClosureCheck.value = ClosureCheck(account, failed = true); throw e } // work() reports it
        }
    }
    fun dismissClosureCheck() { closureJob?.cancel(); mutableClosureCheck.value = null }
    fun deleteAccount(id: Long) = work { ledger.deleteAccount(id); navigate("accounts") }
    fun setPinned(account: Account, pinned: Boolean) = work { ledger.saveAccount(account.copy(pinned = pinned)) }
    fun prepareCategoryDeletion(id: Long) {
        mutableCategoryDeletion.value = CategoryDeletion()
        work {
            try { mutableCategoryDeletion.value = CategoryDeletion(usage = ledger.categoryUsage(id)) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { mutableCategoryDeletion.value = CategoryDeletion(error = e.message ?: "Couldn't check attached records.") }
        }
    }
    fun deleteCategory(id: Long, destinationId: Long?) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        mutableCategoryDeletion.value = mutableCategoryDeletion.value?.copy(error = null)
        work {
            try { ledger.deleteCategory(id, destinationId); mutableCategoryDeletion.value = null; navigate("categories") }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: IllegalArgumentException) { mutableCategoryDeletion.value = mutableCategoryDeletion.value?.copy(error = e.message ?: "Choose a valid destination.") }
            catch (e: Exception) { mutableCategoryDeletion.value = mutableCategoryDeletion.value?.copy(error = "Couldn't delete the category. Try again.") }
            finally { mutableBusy.value = false }
        }
    }
    fun discardDraft(id: Long) = deleting {
        val draft = ledger.observeDrafts().first().find { it.id == id } ?: return@deleting
        ledger.deleteDraft(id)
        recordDiscard(draft.sourceApp, draft.type)
        mutableEvents.emit(UiEvent.Message(getPluralString(Res.plurals.review_drafts_discarded, 1, 1), onUndo = { ledger.restoreDraft(draft) }, retryUndo = true))
    }
    fun reviewDrafts(ids: Set<Long>, accountId: Long? = null, onDone: () -> Unit = {}) : kotlinx.coroutines.Job {
        if (ids.isEmpty() || !mutableBusy.compareAndSet(false, true)) return work {}
        return work {
            val repository = requireNotNull(transactions) { "Account assignment is unavailable." }
            val changed = repository.atomically {
                val current = ledger.observeDrafts().first().associateBy { it.id }
                val selected = ids.map { requireNotNull(current[it]) { "A selected draft no longer exists. Select again." } }
                if (accountId == null) selected.forEach { ledger.deleteDraft(it.id) }
                else {
                    require(ledger.observeAccounts().first().any { it.id == accountId && !it.archived }) { "Choose an active account." }
                    val compatible = selected.filter { it.type != TransactionType.TRANSFER }
                    require(compatible.isNotEmpty()) { "Transfers must be assigned individually." }
                    fun confirmed(draft: CapturedDraft) = Transaction(title = draft.title,
                        amountMinor = draft.amountMinor, type = draft.type, status = TransactionStatus.CONFIRMED,
                        category = "Other", occurredAt = draft.occurredAt, sourceApp = draft.sourceApp,
                        captureId = draft.captureId, accountId = accountId, identifiers = draft.identifiers)
                    val proposed = compatible.map { it to confirmed(it) }
                    // Every draft counts, selected or not, so narrowing the selection cannot split a matching group.
                    val pending = current.values.map { it to confirmed(it) }
                    val existing = repository.observeAll().first()
                    require(proposed.none { (draft, transaction) -> existing.any { transaction.hasDuplicateReference(it) } ||
                        pending.any { (other, candidate) -> other.id != draft.id && transaction.hasDuplicateReference(candidate) } }) {
                        "Review duplicates one by one before assigning and confirming."
                    }
                    proposed.forEach { (draft, transaction) -> ledger.confirmDraft(draft.id, transaction) }
                    return@atomically compatible
                }
                selected
            }
            if (accountId == null) changed.forEach { recordDiscard(it.sourceApp, it.type) }
            else recordConfirmations(changed.map { it.sourceApp to it.type })
            onDone()
            val text = getPluralString(if (accountId == null) Res.plurals.review_drafts_discarded else Res.plurals.review_drafts_assigned,
                changed.size, changed.size)
            mutableEvents.emit(if (accountId == null) UiEvent.Message(text, retryUndo = true,
                onUndo = { repository.atomically { changed.forEach { ledger.restoreDraft(it) } } }) else UiEvent.Message(text))
        }.apply { invokeOnCompletion { mutableBusy.value = false } }
    }
}

/**
 * Offers the catalog's accounts for apps the user allowed. Nothing is created without confirmation, and every
 * created account starts at zero. [packages] limits the targets; null means every listening finance app the catalog knows.
 */
class AccountSetupModel(private val catalog: AppCatalogRepository, private val ledger: LedgerRepository,
    apps: AllowListRepository, private val packages: Set<String>?, private val savedStateHandle: SavedStateHandle? = null) : ScreenModel() {
    data class Row(val account: CatalogAccount, val added: Boolean, val checked: Boolean, val existing: List<Account> = emptyList(), val selectedId: Long? = null, val choice: String = "SKIP", val newName: String = account.name)
    data class Group(val app: CatalogApp, val rows: List<Row>)
    data class State(val groups: List<Group> = emptyList(), val loaded: Boolean = false) {
        val pending get() = groups.any { g -> g.rows.any { !it.added } }
        val selected get() = groups.sumOf { g -> g.rows.count { it.checked } }
    }
    private val legacyExcluded = savedStateHandle?.get<SavedState>("account-setup-exclusions")?.read {
        val packages = getStringList("packages")
        val types = getStringList("types")
        packages.zip(types).mapNotNull { (pkg, type) -> AccountType.entries.firstOrNull { it.name == type }?.let { pkg to it } }.toSet()
    }.orEmpty()
    private val choices = MutableStateFlow(savedStateHandle?.get<SavedState>("account-setup-choices")?.read {
        val packages = getStringList("packages")
        val types = getStringList("types")
        val actions = getStringList("actions")
        val ids = getStringList("ids")
        packages.indices.mapNotNull { i ->
            val type = types.getOrNull(i)?.let { name -> AccountType.entries.firstOrNull { it.name == name } } ?: return@mapNotNull null
            val action = actions.getOrNull(i)?.takeIf { it in setOf("CREATE", "LINK", "SKIP") } ?: return@mapNotNull null
            (packages[i] to type) to (action to ids.getOrNull(i)?.toLongOrNull())
        }.toMap()
    } ?: legacyExcluded.associateWith { "SKIP" to null })
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    val state = combine(catalog.observe(), ledger.observeAccounts(), apps.observeInstalled(), choices) { known, accounts, allowed, selected ->
        val wanted = allowed.filter { if (packages == null) it.listening && it.finance else it.packageName in packages }.map { it.packageName }.toSet()
        State(known.filter { it.finance && it.packageName in wanted }.map { app ->
            Group(app, app.accounts.map { wanted ->
                val linked = accounts.any { !it.archived && it.type == wanted.type && app.packageName in it.linkedApps }
                val key = app.packageName to wanted.type
                val candidates = accounts.filter { !it.archived && it.currency == Currencies.DEFAULT && it.type == wanted.type }
                val saved = selected[key]
                val selection = when {
                    linked -> "LINKED"
                    saved?.first == "LINK" && candidates.any { it.id == saved.second } -> "LINK"
                    saved?.first == "LINK" -> "SKIP"
                    saved != null -> saved.first
                    candidates.isEmpty() -> "CREATE"
                    else -> "SKIP"
                }
                val selectedId = saved?.second.takeIf { selection == "LINK" }
                Row(wanted, linked, selection == "CREATE" || selection == "LINK", candidates, selectedId, selection,
                    nextAvailableAccountName(wanted.name, accounts))
            })
        }, true)
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), State())
    fun toggle(app: CatalogApp, account: CatalogAccount) {
        val row = state.value.groups.firstOrNull { it.app.packageName == app.packageName }?.rows?.firstOrNull { it.account.type == account.type } ?: return
        choose(app, account.type, if (row.choice == "CREATE") "SKIP" else "CREATE")
    }
    fun createNew(app: CatalogApp, account: CatalogAccount) = choose(app, account.type, "CREATE")
    fun linkExisting(app: CatalogApp, account: CatalogAccount, id: Long?) {
        choose(app, account.type, if (id == null) "SKIP" else "LINK", id)
    }
    fun skip(app: CatalogApp, account: CatalogAccount) = choose(app, account.type, "SKIP")
    private fun choose(app: CatalogApp, type: AccountType, action: String, id: Long? = null) {
        val key = app.packageName to type
        choices.value = choices.value + (key to (action to id))
        val entries = choices.value.entries.toList()
        savedStateHandle?.set("account-setup-choices", savedState {
            putStringList("packages", entries.map { it.key.first })
            putStringList("types", entries.map { it.key.second.name })
            putStringList("actions", entries.map { it.value.first })
            putStringList("ids", entries.map { it.value.second?.toString().orEmpty() })
        })
    }
    /** Creates the checked accounts, then calls [onDone]. The package keeps one primary, so an existing catch-all never moves silently. */
    fun create(onDone: () -> Unit) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        work { try { createChecked(onDone) } finally { mutableBusy.value = false } }
    }
    private suspend fun createChecked(onDone: () -> Unit) {
        var created = 0
        for (group in state.value.groups) {
            val pkg = group.app.packageName
            val selected = choices.value
            val accounts = ledger.observeAccounts().first()
            val pickedRows = group.rows.map { row ->
                val raw = selected[pkg to row.account.type] ?: (row.choice to row.selectedId)
                val stale = raw.first == "LINK" && accounts.none { it.id == raw.second && !it.archived && it.currency == Currencies.DEFAULT && it.type == row.account.type }
                val choice = if (stale) "SKIP" to null else raw
                row.copy(choice = choice.first, selectedId = choice.second.takeIf { choice.first == "LINK" },
                    checked = !row.added && choice.first in setOf("CREATE", "LINK"))
            }.filter { it.checked }
            if (pickedRows.isEmpty()) continue
            val previousDefault = accounts.filter { !it.archived && pkg in it.linkedApps }.singleOrNull()
            if (previousDefault != null && pkg !in previousDefault.primaryApps) {
                // Preserve the existing catch-all when adding accounts; a new or newly linked one is not promoted.
                ledger.saveAccount(previousDefault.copy(primaryApps = previousDefault.primaryApps + pkg))
            }
            for (row in pickedRows) row.selectedId?.let { id ->
                val latest = requireNotNull(ledger.observeAccounts().first().firstOrNull { it.id == id && !it.archived && it.currency == Currencies.DEFAULT && it.type == row.account.type }) {
                    "The selected account is no longer available. Choose another account."
                }
                if (pkg !in latest.linkedApps) ledger.saveAccount(latest.copy(linkedApps = latest.linkedApps + pkg))
            }
            val picked = pickedRows.filter { it.choice == "CREATE" }.map { it.account }
            if (picked.isEmpty()) continue
            val existing = ledger.observeAccounts().first()
            val linked = existing.filter { !it.archived && pkg in it.linkedApps }
            val primary = if (linked.isEmpty())
                group.app.accounts.let { all -> all.firstOrNull { it.primary } ?: all.first() }.takeIf { it in picked } ?: picked.first()
            else null
            for (account in picked) {
                val latest = ledger.observeAccounts().first()
                ledger.saveAccount(Account(name = nextAvailableAccountName(account.name, latest), type = account.type, freeTransfer = account.freeTransfer, linkedApps = setOf(pkg),
                    primaryApps = if (account == primary) setOf(pkg) else emptySet()))
                created++
            }
        }
        if (created > 0) mutableEvents.emit(UiEvent.Message(if (created == 1) "1 account added" else "$created accounts added"))
        onDone()
    }
}

internal fun nextAvailableAccountName(name: String, accounts: List<Account>): String {
    val existing = accounts.mapTo(HashSet()) { it.name.lowercase() }
    if (name.lowercase() !in existing) return name
    var suffix = 2
    while ("$name ($suffix)".lowercase() in existing) suffix++
    return "$name ($suffix)"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ChoiceField(title: String, value: String, options: List<T>,
    error: String? = null, searchable: Boolean = false, emptyLabel: String = "options",
    searchText: (T) -> String = { it.toString() }, supporting: String? = null,
    leading: (@Composable (T) -> Unit)? = null,
    section: ((T) -> String)? = null,
    label: (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf(TextFieldValue(value)) }
    var searching by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(expanded, searchable) {
        if (expanded && searchable) {
            withFrameNanos { }
            query = query.copy(selection = TextRange(0, query.text.length))
        }
    }
    val search = query.text.trim()
    val filtered = if (searchable && searching && search.isNotEmpty()) options.filter {
        label(it).contains(search, ignoreCase = true) || searchText(it).contains(search, ignoreCase = true)
    } else options
    fun close() { expanded = false; query = TextFieldValue(value); keyboard?.hide() }
    ExposedDropdownMenuBox(expanded, { shouldExpand ->
        if (shouldExpand) {
            query = TextFieldValue(value, selection = TextRange(0, value.length))
            searching = false
            expanded = true
        } else close()
    }) {
        OutlinedTextField(
            value = if (searchable && expanded) query else TextFieldValue(value),
            onValueChange = { if (searchable) {
                if (it.text != query.text) searching = true
                query = it
            } },
            readOnly = !searchable,
            singleLine = true,
            label = { Text(title) }, isError = error != null,
            leadingIcon = leading?.let { content -> options.find { label(it) == value }?.let { item -> { content(item) } } },
            supportingText = (error ?: supporting)?.let { { Text(it) } },
            trailingIcon = {
                if (searchable && expanded && query.text.isNotEmpty()) IconButton(
                    onClick = { query = TextFieldValue(""); searching = true; expanded = true },
                    modifier = Modifier.semantics { contentDescription = "Clear search" }) {
                    Icon(painterResource(Res.drawable.symbol_clear), contentDescription = null)
                } else ExposedDropdownMenuDefaults.TrailingIcon(expanded)
            },
            keyboardOptions = KeyboardOptions(imeAction = if (searchable) ImeAction.Done else ImeAction.Default),
            keyboardActions = KeyboardActions(onDone = { close() }),
            modifier = Modifier.onFocusChanged { if (searchable && expanded && !it.isFocused) close() }
                .menuAnchor(if (searchable) ExposedDropdownMenuAnchorType.PrimaryEditable
                else ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth())
        ExposedDropdownMenu(expanded, { close() }) {
            if (filtered.isEmpty()) DropdownMenuItem(
                text = { Text(if (options.isEmpty()) "No $emptyLabel available" else "No matching $emptyLabel") },
                enabled = false, onClick = {})
            val sectionOf = section?.takeIf { !(searchable && searching && search.isNotEmpty()) && options.size > 5 && options.map(it).distinct().size > 1 }
            ChoiceMenuItems(filtered, sectionOf, leading, label) { choose(it); close() }
        }
    }
}

internal val PickerSection.title get() = when (this) {
    PickerSection.SUGGESTED -> "Suggested"
    PickerSection.PINNED -> "Pinned"
    PickerSection.FREQUENT -> "Frequently used"
    PickerSection.ALL -> "All accounts"
}

/** The options behind [ChoiceField] and [ChoiceChip], with a heading before each new [section]. */
@Composable
private fun <T> ChoiceMenuItems(items: List<T>, section: ((T) -> String)?, leading: (@Composable (T) -> Unit)?,
    label: (T) -> String, choose: (T) -> Unit) {
    items.forEachIndexed { index, item ->
        if (section != null && (index == 0 || section(items[index - 1]) != section(item))) DropdownMenuItem(
            text = { Text(section(item), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) },
            enabled = false, onClick = {})
        DropdownMenuItem(
            text = { Text(label(item)) }, modifier = Modifier.heightIn(min = 48.dp),
            leadingIcon = leading?.let { content -> { content(item) } },
            onClick = { choose(item) })
    }
}

/** A chip that opens [ChoiceField]'s menu, for changing a value in place. [description] is its accessible name. */
@Composable
internal fun <T> ChoiceChip(text: String, description: String, options: List<T>, label: (T) -> String, enabled: Boolean = true,
    emptyLabel: String = "options", leading: (@Composable (T) -> Unit)? = null, section: ((T) -> String)? = null,
    choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    // A menu is its own window, so it would stay above the lock screen.
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) expanded = false }
    Box {
        AssistChip(onClick = { expanded = true }, enabled = enabled,
            label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { Icon(painterResource(Res.drawable.symbol_expand_more), null, Modifier.size(AssistChipDefaults.IconSize)) },
            modifier = Modifier.semantics { contentDescription = description })
        DropdownMenu(expanded, { expanded = false }) {
            if (options.isEmpty()) DropdownMenuItem(text = { Text("No $emptyLabel available") }, enabled = false, onClick = {})
            ChoiceMenuItems(options, section?.takeIf { options.size > 5 && options.map(it).distinct().size > 1 }, leading, label) {
                expanded = false
                choose(it)
            }
        }
    }
}

@Composable
internal fun AccountPicker(title: String, selected: Long?, accounts: List<Account>, error: String? = null, searchable: Boolean = true,
    suggested: Set<Long> = emptySet(), frequent: List<Long> = emptyList(), note: String? = null, choose: (Long) -> Unit) {
    val account = accounts.find { it.id == selected }
    val ordered = remember(accounts, suggested, frequent) { pickerSections(accounts, suggested, frequent) }
    val sectionLabel = remember(ordered) { ordered.associate { (kind, a) -> a.id to kind.title } }
    ChoiceField(title, account?.pickerLabel() ?: "Choose an account", ordered.map { it.second }, error, searchable = searchable, emptyLabel = "accounts",
        supporting = listOfNotNull(note, account?.let { listOfNotNull(it.type.name.lowercase().replaceFirstChar { c -> c.uppercase() },
            it.cardType, it.lastFour?.let { digits -> "Ending $digits" }).joinToString(" · ") }).joinToString(" · ").ifEmpty { null },
        leading = { AccountSymbol(it) }, section = { sectionLabel[it.id].orEmpty() }, label = { it.pickerLabel() }) { choose(it.id) }
}

@Composable
fun AccountsScreen(model: LedgerSettingsModel) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    var showArchived by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { ReadErrorBanner(read.failed && read.loaded, model::retryRead) }
        if (!s.loaded && read.failed) item { ReadErrorState(model::retryRead) }
        item { Button(onClick = { model.navigate("account/0") }, Modifier.fillMaxWidth()) { Text("Add account") } }
        if (s.loaded && s.accounts.isEmpty()) item { Text("Add a bank, card or wallet account before creating transactions.") }
        val (archived, active) = s.accounts.sortedByDescending { it.pinned }.partition { it.archived }
        if (active.isNotEmpty()) item { SettingsGroup { active.forEach { AccountsRow(model, it) } } }
        if (archived.isNotEmpty()) {
            item(key = "archived") {
                ListItem(onClick = { showArchived = !showArchived }, modifier = Modifier.padding(top = Space.lg),
                    content = { Text("Archived (${archived.size})", style = MaterialTheme.typography.titleSmall) },
                    trailingContent = { Icon(painterResource(Res.drawable.symbol_expand_more), if (showArchived) "Hide archived" else "Show archived",
                        Modifier.rotate(if (showArchived) 180f else 0f)) })
            }
            if (showArchived) item { SettingsGroup { archived.forEach { AccountsRow(model, it) } } }
        }
    }
}

@Composable
private fun AccountsRow(model: LedgerSettingsModel, account: Account) =
    SettingsRow(account.name, account.type.name.lowercase().replaceFirstChar { it.uppercase() } +
        (account.lastFour?.let { " · Ending $it" } ?: "") + if (account.archived) " · Archived" else "",
        onClick = { model.navigate("account/${account.id}") },
        leadingContent = { AccountIcon(account, if (account.archived) Modifier.alpha(0.38f) else Modifier, size = 40.dp) },
        trailingContent = { IconToggleButton(checked = account.pinned, onCheckedChange = { model.setPinned(account, it) }) {
            Icon(painterResource(if (account.pinned) Res.drawable.symbol_star_filled else Res.drawable.symbol_star),
                contentDescription = if (account.pinned) "Unpin ${account.name}" else "Pin ${account.name}")
        } })

internal fun balanceInput(text: String, currency: String = Currencies.DEFAULT): Long? {
    val clean = text.trim()
    val magnitude = clean.removePrefix("-")
    val minor = parseFeeMinor(magnitude, currency) ?: return null
    return if (clean.startsWith("-")) -minor else minor
}

/** Drafts survive a fold or resize; an unknown saved name falls back to the default instead of crashing restore. */
internal val AccountTypeSaver = Saver<AccountType, String>(
    save = { it.name },
    restore = { saved -> AccountType.entries.firstOrNull { it.name == saved } ?: AccountType.WALLET },
)
internal val StringSetSaver = Saver<Set<String>, List<String>>(save = { it.toList() }, restore = { it.toSet() })

/** Cards stay in pesos; every other type keeps the chosen currency. */
internal fun accountCurrency(type: AccountType, picked: String): String =
    if (type == AccountType.CARD || !Currencies.isSupported(picked)) Currencies.DEFAULT else picked

/**
 * Edits an account, or creates one when [id] is zero; a missing nonzero ID shows an unavailable message.
 * Balances accept signed amounts in the account currency. Card credit limits must be positive, or blank to remove the limit.
 * Invalid input stays in the form; an invalid credit limit scrolls into view. Valid saves go through [model].
 */
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun AccountEditorScreen(model: LedgerSettingsModel, id: Long) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val statementCounts by model.statementCounts.collectAsState()
    val read by model.readState.collectAsState()
    val closureCheck by model.closureCheck.collectAsState()
    val usedAccounts by model.accountsWithTransactions.collectAsState()
    if (!s.loaded && read.failed) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    if (!s.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = "Loading account" })
        }
        return
    }
    val original = s.accounts.find { it.id == id }
    if (id != 0L && original == null) {
        if (read.failed) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else EmptyState("This account is gone.", "It may have been deleted.", Modifier.fillMaxSize()) {
            FilledTonalButton(onClick = { model.navigate("accounts") }) { Text("Back to Accounts") }
        }
        return
    }
    var name by rememberSaveable(id) { mutableStateOf(original?.name.orEmpty()) }
    var type by rememberSaveable(id, stateSaver = AccountTypeSaver) { mutableStateOf(original?.type ?: AccountType.WALLET) }
    var pickedCurrency by rememberSaveable(id) { mutableStateOf(original?.currency ?: Currencies.DEFAULT) }
    val currency = accountCurrency(type, pickedCurrency)
    val currencyLocked = id != 0L && id in usedAccounts
    var cardType by rememberSaveable(id) { mutableStateOf(original?.cardType.orEmpty()) }
    var creditLimit by rememberSaveable(id) { mutableStateOf(original?.creditLimitMinor?.let { amountText(it) }.orEmpty()) }
    var creditLimitError by rememberSaveable(id) { mutableStateOf(false) }
    val formState = rememberLazyListState()
    val nameFocus = remember { FocusRequester() }
    val lastFourFocus = remember { FocusRequester() }
    val limitFocus = remember { FocusRequester() }
    val dueFocus = remember { FocusRequester() }
    val statementFocus = remember { FocusRequester() }
    val balanceFocus = remember { FocusRequester() }
    var lastFour by rememberSaveable(id) { mutableStateOf(original?.lastFour.orEmpty()) }
    var free by rememberSaveable(id) { mutableStateOf(original?.freeTransfer ?: false) }
    var pinned by rememberSaveable(id) { mutableStateOf(original?.pinned ?: false) }
    var amount by rememberSaveable(id) { mutableStateOf(amountText(original?.balanceMinor ?: 0, original?.currency ?: Currencies.DEFAULT)) }
    var due by rememberSaveable(id) { mutableStateOf(original?.dueDate?.toString().orEmpty()) }
    var statement by rememberSaveable(id) { mutableStateOf(original?.statementDate?.toString().orEmpty()) }
    var archived by rememberSaveable(id) { mutableStateOf(original?.archived ?: false) }
    var lockFunds by rememberSaveable(id) { mutableStateOf(original?.excludedFromBalance ?: false) }
    var links by rememberSaveable(id, stateSaver = StringSetSaver) { mutableStateOf(original?.linkedApps ?: emptySet()) }
    var primary by rememberSaveable(id, stateSaver = StringSetSaver) { mutableStateOf(original?.primaryApps ?: emptySet()) }
    var changeLinks by rememberSaveable(id) { mutableStateOf(original?.linkedApps.isNullOrEmpty()) }
    var reconcile by rememberSaveable(id) { mutableStateOf(original == null) }
    var error by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var nameError by rememberSaveable(id) { mutableStateOf(false) }
    var lastFourError by rememberSaveable(id) { mutableStateOf(false) }
    var dueError by rememberSaveable(id) { mutableStateOf(false) }
    var statementError by rememberSaveable(id) { mutableStateOf(false) }
    var balanceError by rememberSaveable(id) { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var saveAttempt by rememberSaveable(id) { mutableIntStateOf(0) }
    /** The account Save would write, or null while the balance or credit limit cannot be read. */
    fun formAccount(): Account? {
        val balance = balanceInput(amount, currency) ?: return null
        val limit = creditLimit.takeIf { type == AccountType.CARD && it.isNotBlank() }?.let { parseAmountMinor(it) ?: return null }
        return Account(id, name, type, cardType.trim().takeIf { type == AccountType.CARD && it.isNotEmpty() },
            lastFour.trim().takeIf { it.isNotEmpty() }, free, balance,
            if (reconcile) Clock.System.now() else original?.balanceAsOf ?: Clock.System.now(),
            due.takeIf { it.isNotBlank() }?.toIntOrNull().takeIf { type == AccountType.CARD },
            statement.takeIf { it.isNotBlank() }?.toIntOrNull().takeIf { type == AccountType.CARD },
            archived, if (currency == Currencies.DEFAULT) links else emptySet(),
            primaryApps = if (currency == Currencies.DEFAULT) primary.intersect(links) else emptySet(), creditLimitMinor = limit,
            excludedFromBalance = lockFunds && type != AccountType.CARD, pinned = pinned, currency = currency)
    }
    val save: () -> Unit = {
        saveAttempt++
        val balance = balanceInput(amount, currency)
        val limit = creditLimit.takeIf { type == AccountType.CARD && it.isNotBlank() }?.let(::parseAmountMinor)
        creditLimitError = type == AccountType.CARD && creditLimit.isNotBlank() && limit == null
        val dueDay = due.takeIf { it.isNotBlank() }?.toIntOrNull()
        val statementDay = statement.takeIf { it.isNotBlank() }?.toIntOrNull()
        nameError = name.isBlank() || s.accounts.any { it.id != id && it.name.equals(name.trim(), true) }
        lastFourError = lastFour.isNotEmpty() && !lastFour.matches(Regex("[0-9]{4}"))
        dueError = type == AccountType.CARD && due.isNotBlank() && dueDay !in 1..31
        statementError = type == AccountType.CARD && statement.isNotBlank() && statementDay !in 1..31
        balanceError = balance == null
        error = when {
            nameError || lastFourError || balanceError || dueError || statementError -> null
            else -> null
        }
        if (error == null && !nameError && !lastFourError && !balanceError && !dueError && !statementError && !creditLimitError && balance != null) {
            val account = requireNotNull(formAccount())
            try { account.validate(); model.save(account) } catch (e: IllegalArgumentException) { error = e.message }
        }
    }
    LaunchedEffect(saveAttempt) {
        val firstInvalid = when {
            nameError -> 1 to nameFocus
            lastFourError -> 3 to lastFourFocus
            creditLimitError -> 4 to limitFocus
            dueError -> 6 to dueFocus
            statementError -> 7 to statementFocus
            balanceError -> (if (type == AccountType.CARD) 8 else 5) to balanceFocus
            else -> null
        }
        if (firstInvalid != null) {
            formState.animateScrollToItem(firstInvalid.first)
            firstInvalid.second.requestFocus()
        }
    }
    StickyActionScaffold(actions = {
        Button(enabled = !busy, onClick = save, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (busy) "Saving…" else "Save account") }
    }, topBarAction = { TextButton(enabled = !busy, onClick = save) { Text(if (busy) "Saving…" else "Save account") }
    }) { contentModifier ->
        LazyColumn(contentModifier, state = formState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { ReadErrorBanner(read.failed && read.loaded, model::retryRead) }
            item { OutlinedTextField(name, { name = it; nameError = false }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth().focusRequester(nameFocus), singleLine = true,
                isError = nameError, supportingText = if (nameError) ({ Text(if (name.isBlank()) "Enter an account name." else "Choose a unique account name.") }) else null) }
            item { ChoiceField("Type", type.name.lowercase().replaceFirstChar { it.uppercase() }, AccountType.entries,
                label = { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }) { type = it; pickedCurrency = accountCurrency(it, pickedCurrency) } }
            item { OutlinedTextField(lastFour, { lastFour = it; lastFourError = false }, label = { Text("Last four digits (optional)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().focusRequester(lastFourFocus), singleLine = true,
                isError = lastFourError, supportingText = if (lastFourError) ({ Text("Enter exactly four digits.") }) else null) }
            if (type == AccountType.CARD) {
                item { MoneyField(creditLimit, { creditLimit = it; creditLimitError = false },
                    label = { Text("Credit limit (PHP, optional)") }, isError = creditLimitError,
                    supportingText = { Text(if (creditLimitError) "Enter a credit limit above zero with at most two decimal places."
                        else "Used to show how much of your limit is used on Home.") },
                    modifier = Modifier.fillMaxWidth().focusRequester(limitFocus)) }
                item {
                    // Free text saved before the picker stays selectable so editing never drops it.
                    val legacy = cardType.trim().takeIf { it.isNotEmpty() && CardNetwork.of(it) == null }
                    ChoiceField("Card network (optional)", cardType.trim().ifEmpty { "None" },
                        listOf("") + CardNetwork.entries.map { it.label } + listOfNotNull(legacy),
                        supporting = "Shown as a logo so cards stand apart from accounts at the same bank.",
                        leading = { CardNetworkMark(it, size = 24.dp) },
                        label = { it.ifEmpty { "None" } }) { cardType = it }
                }
                item { OutlinedTextField(due, { due = it; dueError = false }, label = { Text("Monthly due day (1–31, optional)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().focusRequester(dueFocus), singleLine = true,
                    isError = dueError, supportingText = if (dueError) ({ Text("Due day must be 1–31.") }) else null) }
                item { OutlinedTextField(statement, { statement = it; statementError = false }, label = { Text("Monthly statement day (1–31, optional)") },
                    supportingText = { Text(if (statementError) "Statement day must be 1–31." else "Days beyond the end of a month use its last day.") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth().focusRequester(statementFocus), singleLine = true,
                    isError = statementError) }
            }
            if (type != AccountType.CARD) item {
                val label = { c: Currency -> "${c.code} · ${c.name}" }
                val current = Currencies.all.first { it.code == currency }
                if (currencyLocked) OutlinedTextField(label(current), {}, enabled = false, readOnly = true, singleLine = true,
                    label = { Text("Currency") }, supportingText = { Text("Currency can't change once the account has transactions.") },
                    modifier = Modifier.fillMaxWidth())
                else ChoiceField("Currency", label(current), Currencies.all, label = label,
                    supporting = "Amounts in this account use this currency. Other currencies are never added to your peso totals.") {
                    pickedCurrency = it.code
                    if (it.code != Currencies.DEFAULT) { links = emptySet(); primary = emptySet() }
                }
            }
            item { MoneyField(amount, { amount = it; reconcile = true }, currency = currency,
                label = { Text(if (type == AccountType.CARD) "Debt owed ($currency)" else "Balance ($currency)") },
                isError = balanceError, supportingText = { Text(if (balanceError) Currencies.digits(currency).let { if (it == 0) "Enter a whole-number balance." else "Enter a balance with at most $it decimal places." } else if (type == AccountType.CARD) "Negative debt represents credit." else "Enter the balance at your last reconciliation.") },
                signed = true, modifier = Modifier.fillMaxWidth().focusRequester(balanceFocus)) }
            item { SettingsGroup {
                if (id != 0L && currency == "PHP") SettingsRow("Compare with statement", "Match transactions and save a dated comparison",
                    onClick = { model.navigate("reconcile/$id") })
                SettingsRow("Set balance as of now", "Only later confirmed transactions will change this balance",
                    checked = reconcile, onCheckedChange = { reconcile = it })
                if (type != AccountType.CARD) SettingsRow("Lock funds",
                    "Keep savings out of your Home balance and hide this account's amount until you tap its lock",
                    checked = lockFunds, onCheckedChange = { lockFunds = it })
                SettingsRow("Free transfers", "Otherwise, a transfer fee is required when recording transfers", checked = free, onCheckedChange = { free = it })
                SettingsRow("Pin to top of account lists", "Show this account first in lists and pickers", checked = pinned, onCheckedChange = { pinned = it })
            } }
            val linkable = s.apps.filter { it.packageName in links || (it.finance && it.packageName in s.installedPackages) }
            if (currency != Currencies.DEFAULT) item {
                Text("Alerts are read in pesos only, so accounts in other currencies don't link apps.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
            item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Linked finance apps", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (linkable.isNotEmpty()) TextButton(onClick = { changeLinks = !changeLinks }) { Text(if (changeLinks) "Done" else "Change") }
            } }
            if (linkable.isNotEmpty() && !changeLinks) item {
                val names = linkable.filter { it.packageName in links }.joinToString { it.label }
                Text(names.ifBlank { "No apps selected" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (linkable.isEmpty()) item {
                TextButton(onClick = { model.navigate("finance-apps") }) { Text("Choose finance apps") }
            }
            if (linkable.isNotEmpty() && changeLinks) item { SettingsGroup {
                linkable.forEach { app ->
                    SettingsRow(app.label, "Linking does not enable notification access",
                        checked = app.packageName in links, onCheckedChange = { checked ->
                            links = if (checked) links + app.packageName else links - app.packageName
                            if (!checked) primary = primary - app.packageName
                        })
                }
            } }
            if (linkable.isNotEmpty()) item { SettingsGroup {
                linkable.filter { it.packageName in links }.forEach { app ->
                    SettingsRow("Primary for ${app.label}", "Fallback when an alert does not identify an account",
                        checked = app.packageName in primary, onCheckedChange = { checked -> primary = if (checked) primary + app.packageName else primary - app.packageName })
                }
            } }
            }
            if (original != null) item { SettingsGroup { SettingsRow("Archived", "Keep history; hide from new transactions", checked = archived,
                onCheckedChange = { if (it && !original.archived) model.checkClosure(formAccount() ?: original) else archived = it }) } }
            error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (original != null) item { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { deleting = true }, enabled = !busy) { Text("Delete unused account") } }
        }
    }
    closureCheck?.let { check ->
        val closure = check.closure
        LaunchedEffect(closure) { if (closure?.clear == true) { archived = true; model.dismissClosureCheck() } }
        if (original != null && closure?.clear != true) ArchiveAccountDialog(check.account ?: original, check, s.hideAmounts,
            open = { route -> model.dismissClosureCheck(); model.navigate(route) },
            archive = { archived = true; model.dismissClosureCheck() }, dismiss = model::dismissClosureCheck)
    }
    val countsPending = statementCounts == null && original?.type == AccountType.CARD
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete account?") },
        text = {
            val n = statementCounts?.get(id) ?: 0
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Accounts with transactions or captured drafts must be archived instead." +
                    if (n > 0) " Its $n saved ${if (n == 1) "statement" else "statements"} will be deleted too." else "")
                if (countsPending) CircularProgressIndicator()
            }
        },
        confirmButton = { TextButton(enabled = !countsPending, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { deleting = false; model.deleteAccount(id) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } })
}

private fun plural(n: Int, one: String, many: String) = "$n ${if (n == 1) one else many}"

@Composable
private fun ClosureItem(text: String, action: Pair<String, () -> Unit>? = null) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.tabular())
        action?.let { (label, onClick) -> TextButton(onClick = onClick) { Text(label) } }
    }

/** Lists what still points at [account] before it is archived. Archiving changes none of it, so nothing here blocks. */
@Composable
private fun ArchiveAccountDialog(account: Account, check: LedgerSettingsModel.ClosureCheck, hideAmounts: Boolean,
                                 open: (String) -> Unit, archive: () -> Unit, dismiss: () -> Unit) {
    val c = check.closure
    AlertDialog(onDismissRequest = dismiss, title = { Text("Archive ${account.name}?") },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text("Its transactions and balance stay as they are. New transactions and captures won't use it.")
            when {
                check.failed -> Text("Couldn't check what still uses this account. You can still archive it.", color = MaterialTheme.colorScheme.error)
                c == null -> CircularProgressIndicator(Modifier.semantics { contentDescription = "Checking account" })
                else -> {
                    Text("Before you archive", style = MaterialTheme.typography.titleSmall)
                    if (c.reviews > 0) ClosureItem(plural(c.reviews, "transaction", "transactions") + " in review", "Review" to { open("transactions?filter=review:${account.id}") })
                    if (c.drafts > 0) ClosureItem(plural(c.drafts, "captured draft", "captured drafts") + " not assigned", "Assign" to { open("account-review") })
                    if (c.balanceMinor != 0L) ClosureItem((if (account.type == AccountType.CARD) "Debt owed" else "Balance") +
                        if (hideAmounts) " isn't zero" else ": ${money(c.balanceMinor, account.currency)}")
                    if (c.cardPlans > 0) ClosureItem(plural(c.cardPlans, "installment plan", "installment plans") + " will keep reaching this card's bill")
                    if (c.goals > 0) ClosureItem(plural(c.goals, "savings goal", "savings goals") + " will keep showing this account")
                    if (c.rules > 0) ClosureItem(plural(c.rules, "merchant rule", "merchant rules") + " will stop assigning this account")
                    if (c.linkedApps > 0) ClosureItem("Alerts from " + plural(c.linkedApps, "linked app", "linked apps") + " will stop coming here")
                }
            }
        } },
        confirmButton = { TextButton(enabled = c != null || check.failed, onClick = archive) { Text("Archive") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

private val categoryOrder = compareBy<Category>({ it.archived }, { it.name.lowercase() })

/** Each top-level category in [categoryOrder] followed by its sub-categories; a sub whose parent is missing counts as top-level. */
internal fun List<Category>.nested(): List<Category> {
    val ids = mapTo(HashSet()) { it.id }
    val subs = filter { it.parentId in ids }.groupBy { it.parentId }
    return filter { it.parentId !in ids }.sortedWith(categoryOrder).flatMap { listOf(it) + subs[it.id].orEmpty().sortedWith(categoryOrder) }
}

@Composable
fun CategoriesScreen(model: LedgerSettingsModel) {
    val s by model.state.collectAsState()
    val read by model.readState.collectAsState()
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    val categories = remember(s.categories, type) { s.categories.filter { it.type == type }.nested() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { ReadErrorBanner(read.failed && read.loaded, model::retryRead) }
        if (!s.loaded && read.failed) item { ReadErrorState(model::retryRead) }
        item { Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            listOf(TransactionType.INCOME, TransactionType.EXPENSE).forEach { item ->
                FilterChip(type == item, { type = item },
                    shape = MaterialTheme.shapes.small,
                    leadingIcon = if (type == item) { { Icon(painterResource(Res.drawable.symbol_check), null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
                    label = { Text(item.name.lowercase().replaceFirstChar { it.uppercase() }) })
            }
        } }
        item { Button(onClick = { model.navigate("category/0/${type.name}") }, Modifier.fillMaxWidth()) { Text("Add category") } }
        if (s.loaded && categories.isEmpty()) item { Text("Add a ${type.name.lowercase()} category to organize your transactions.") }
        if (categories.isNotEmpty()) item { SettingsGroup {
            val parents = categories.mapNotNull { it.parentId }.toSet()
            categories.forEach { category ->
                Box(if (category.parentId in categories.map { it.id }) Modifier.padding(start = Space.lg) else Modifier) {
                    SettingsRow(category.name, if (category.archived) "Archived" else category.budgetMinor?.let { "${budgetPeriodAdjective(s.budgetCadence)} budget · ${if (s.hideAmounts) "Amount hidden" else money(it)}" }
                        ?: if (category.id in parents) "Has sub-categories" else null,
                        onClick = { model.navigate("category/${category.id}/${type.name}") })
                }
            }
        } }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
fun CategoryEditorScreen(model: LedgerSettingsModel, id: Long, type: TransactionType) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val deletion by model.categoryDeletion.collectAsState()
    val read by model.readState.collectAsState()
    if (!s.loaded && read.failed) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    if (!s.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = "Loading category" })
        }
        return
    }
    val original = s.categories.find { it.id == id }
    if (id != 0L && original == null) {
        if (read.failed) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else EmptyState("This category is gone.", "It may have been deleted.", Modifier.fillMaxSize()) {
            FilledTonalButton(onClick = { model.navigate("categories") }) { Text("Back to Categories") }
        }
        return
    }
    var name by rememberSaveable(id) { mutableStateOf(original?.name.orEmpty()) }
    var archived by rememberSaveable(id) { mutableStateOf(original?.archived ?: false) }
    var nameError by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var parentId by rememberSaveable(id) { mutableStateOf(original?.parentId) }
    var countsAsFees by rememberSaveable(id) { mutableStateOf(original?.countsAsFees ?: false) }
    val nameFocus = remember { FocusRequester() }
    val formState = rememberLazyListState()
    var saveAttempt by rememberSaveable(id) { mutableIntStateOf(0) }
    LaunchedEffect(saveAttempt) {
        if (nameError != null) {
            formState.animateScrollToItem(0)
            nameFocus.requestFocus()
        }
    }
    val save: () -> Unit = {
        saveAttempt++
        nameError = when {
            name.isBlank() -> "Enter a category name."
            s.categories.any { it.id != id && it.type == type && it.name.equals(name.trim(), true) } -> "This category already exists."
            else -> null
        }
        if (nameError == null) model.save(Category(id, name.trim(), type, archived, original?.budgetMinor.takeIf { parentId == null }, parentId,
            countsAsFees = countsAsFees))
    }
    var showDelete by remember(id) { mutableStateOf(false) }
    var destinationId by remember(id) { mutableStateOf<Long?>(null) }
    StickyActionScaffold(actions = {
        Button(enabled = !busy, onClick = save, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (busy) "Saving…" else "Save category") }
    }, topBarAction = { TextButton(enabled = !busy, onClick = save) { Text(if (busy) "Saving…" else "Save category") }
    }) { contentModifier ->
        LazyColumn(contentModifier, state = formState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { ReadErrorBanner(read.failed && read.loaded, model::retryRead) }
            item { OutlinedTextField(name, { name = it; nameError = null }, enabled = original?.name != "Other", label = { Text("Name") },
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus), singleLine = true, isError = nameError != null,
                supportingText = nameError?.let { { Text(it) } }) }
            if (s.categories.none { it.parentId == id && id != 0L } && original?.name != "Other") item {
                val parents = s.categories.filter { it.type == type && it.parentId == null && it.id != id && (!it.archived || it.id == parentId) }
                    .recommended(LocalCategoryChoices.current)
                ChoiceField("Parent category", parents.find { it.id == parentId }?.name ?: "None", listOf<Category?>(null) + parents,
                    supporting = "Group this under another category. Its spend and budget roll up into the parent.",
                    label = { it?.name ?: "None" }) { parentId = it?.id }
            }
            if (type == TransactionType.EXPENSE) item { SettingsGroup {
                val feeParent = s.categories.find { it.id == parentId }?.takeIf { it.countsAsFees }
                if (feeParent != null) SettingsRow("Counts as fees and borrowing costs", "On because it is on for ${feeParent.name}", checked = true)
                else SettingsRow("Counts as fees and borrowing costs", "Adds its expenses to Fees and borrowing costs in Stats, such as card interest or an annual fee",
                    checked = countsAsFees, onCheckedChange = { countsAsFees = it })
            } }
            if (original != null) item { SettingsGroup { SettingsRow("Archived", "Preserve history and budgets; hide from new entries",
                checked = archived, onCheckedChange = if (original.name != "Other") { { archived = it } } else null) } }
            if (original != null && original.name != "Other") item {
                TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), enabled = !busy, onClick = { showDelete = true; destinationId = null; model.prepareCategoryDeletion(id) }) {
                    Text("Delete category")
                }
            }
        }
    }
    if (showDelete) {
        val usage = deletion?.usage
        val attached = (usage?.transactions ?: 0) + (usage?.bills ?: 0)
        FoldAwareBottomSheet(onDismissRequest = { if (!busy) showDelete = false }) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Delete ${original!!.name}?", style = MaterialTheme.typography.titleLarge)
                if (usage == null) CircularProgressIndicator()
                else {
                    Text("${usage.transactions} ${if (usage.transactions == 1) "transaction" else "transactions"} · ${usage.bills} ${if (usage.bills == 1) "bill" else "bills"} attached.")
                    if (s.categories.any { it.parentId == id }) Text("Its sub-categories become top-level categories.")
                    if (attached > 0) Text("Records will be moved to the selected category. The source category’s budget and group membership will be removed; the destination keeps its settings.")
                    else Text("The source category’s budget and group membership will be removed.")
                    if (attached > 0) {
                        Text("Move records to", style = MaterialTheme.typography.titleSmall)
                        val targets = s.categories.filter { it.id != id && it.type == type && !it.archived }.sortedWith(categoryOrder)
                        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                            targets.forEachIndexed { index, category ->
                                val selected = destinationId == category.id
                                SegmentedListItem(
                                    selected = selected, onClick = { destinationId = category.id }, enabled = !busy,
                                    shapes = ListItemDefaults.segmentedShapes(index, targets.size),
                                    colors = ListItemDefaults.segmentedColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    ),
                                    modifier = Modifier.fillMaxWidth().semantics { role = Role.RadioButton; this.selected = selected },
                                    trailingContent = { RadioButton(selected = selected, onClick = null, enabled = !busy) },
                                    content = { Text(category.name) },
                                )
                            }
                        }
                        if (destinationId == null) Text("Choose a category to continue.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else Text("This category has no attached records.")
                }
                deletion?.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { showDelete = false }, enabled = !busy, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    Button(onClick = { model.deleteCategory(id, destinationId) },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                        enabled = !busy && usage != null && (attached == 0 || destinationId != null), modifier = Modifier.weight(1f)) {
                        Text(if (busy) "Deleting…" else if (attached > 0) "Move and delete" else "Delete category")
                    }
                }
            }
        }
    }
}

/** Pre-checked catalog accounts per app. Skipping, or finishing with nothing missing, creates nothing. */
@Composable
fun AccountSetupScreen(model: AccountSetupModel, onDone: () -> Unit) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val read by model.readState.collectAsState()
    if (read.failed && !read.loaded) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    StickyActionScaffold(actions = {
        Button(onClick = { model.create(onDone) }, enabled = s.loaded && !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (s.selected > 0) "Save account choices" else "Done") }
        if (s.pending && s.selected > 0) TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Skip") }
    }) { modifier ->
        LazyColumn(modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            item(key = "intro", contentType = "intro") {
                Text("Add the accounts these apps are known for. They start at zero and link to the app, so alerts find them.",
                    Modifier.padding(vertical = Space.sm), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.groups.forEach { group ->
                item(key = group.app.packageName, contentType = "app") {
                    ListItem(headlineContent = { Text(group.app.label, style = MaterialTheme.typography.titleMedium) },
                        leadingContent = { AppIcon(group.app.packageName, group.app.label) })
                }
                items(group.rows, key = { group.app.packageName + it.account.type }, contentType = { "account" }) { row ->
                    val enabled = !row.added && row.existing.isEmpty()
                    if (row.existing.isNotEmpty() && !row.added) {
                        Column(Modifier.fillMaxWidth()) {
                            ListItem(
                                headlineContent = { Text(row.account.name) },
                                supportingContent = { Text(row.account.type.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            )
                            SettingsGroup {
                                Column(Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                                    Text(when (row.choice) {
                                        "CREATE" -> "Selected: Create ${row.newName}"
                                        "LINK" -> "Selected: Link ${row.existing.firstOrNull { it.id == row.selectedId }?.name.orEmpty()}"
                                        else -> "Selected: Skip this account"
                                    }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    AccountPicker("Link existing account", row.selectedId, row.existing, searchable = true) {
                                        model.linkExisting(group.app, row.account, it)
                                    }
                                    Text("New account name: ${row.newName}", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Button(onClick = { model.createNew(group.app, row.account) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                        Text("Create new account")
                                    }
                                    OutlinedButton(onClick = { model.skip(group.app, row.account) },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                                        Text("Skip this account")
                                    }
                                }
                            }
                        }
                    } else {
                        ListItem(
                            headlineContent = { Text(row.account.name) },
                            supportingContent = { Text(if (row.added) "Already linked" else row.account.type.name.lowercase().replaceFirstChar { it.uppercase() }) },
                            modifier = if (enabled) Modifier.toggleable(row.checked, true, Role.Checkbox) { model.toggle(group.app, row.account) } else Modifier,
                            trailingContent = if (row.added) ({ Checkbox(true, onCheckedChange = null, enabled = false) })
                                else ({ Checkbox(row.checked, onCheckedChange = null, enabled = enabled) }),
                        )
                    }
                }
            }
        }
    }
}
