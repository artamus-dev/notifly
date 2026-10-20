package ph.notifly.ui

import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.symbol_clear
import notifly.shared.generated.resources.symbol_check
import notifly.shared.generated.resources.symbol_delete
import notifly.shared.generated.resources.symbol_star
import notifly.shared.generated.resources.symbol_star_filled
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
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
import ph.notifly.domain.model.*
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.repository.*
import kotlin.time.Clock
import ph.notifly.ui.theme.Space

class LedgerSettingsModel(private val ledger: LedgerRepository, apps: AllowListRepository) : ScreenModel() {
    data class State(val accounts: List<Account> = emptyList(), val categories: List<Category> = emptyList(),
        val apps: List<AllowedApp> = emptyList(), val drafts: List<CapturedDraft> = emptyList(), val loaded: Boolean = false)
    val state = combine(ledger.observeAccounts(), ledger.observeCategories(), apps.observeAll(), ledger.observeDrafts()) { a, c, apps, drafts ->
        State(a, c, apps, drafts, true)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), State())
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
            catch (e: Exception) { mutableCategoryDeletion.value = mutableCategoryDeletion.value?.copy(error = "Couldn't delete the category. Please try again.") }
            finally { mutableBusy.value = false }
        }
    }
    fun discardDraft(id: Long) = work {
        val draft = ledger.observeDrafts().first().find { it.id == id }
        ledger.deleteDraft(id)
        draft?.let { recordDiscard(it.sourceApp, it.type) }
    }
}

/**
 * Offers the catalog's accounts for apps the user allowed. Nothing is created without confirmation, and every
 * created account starts at zero. [packages] limits the targets; null means every listening finance app the catalog knows.
 */
class AccountSetupModel(private val catalog: AppCatalogRepository, private val ledger: LedgerRepository,
    apps: AllowListRepository, private val packages: Set<String>?, private val savedStateHandle: SavedStateHandle? = null) : ScreenModel() {
    data class Row(val account: CatalogAccount, val added: Boolean, val checked: Boolean)
    data class Group(val app: CatalogApp, val rows: List<Row>)
    data class State(val groups: List<Group> = emptyList(), val loaded: Boolean = false) {
        val pending get() = groups.any { g -> g.rows.any { !it.added } }
        val selected get() = groups.sumOf { g -> g.rows.count { it.checked } }
    }
    private val unchecked = MutableStateFlow(savedStateHandle?.get<SavedState>("account-setup-exclusions")?.read {
        val packages = getStringList("packages")
        val types = getStringList("types")
        packages.zip(types).mapNotNull { (pkg, type) -> AccountType.entries.firstOrNull { it.name == type }?.let { pkg to it } }.toSet()
    } ?: emptySet())
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    val state = combine(catalog.observe(), ledger.observeAccounts(), apps.observeAll(), unchecked) { known, accounts, allowed, off ->
        val wanted = packages ?: allowed.filter { it.listening && it.finance }.map { it.packageName }.toSet()
        State(known.filter { it.finance && it.packageName in wanted }.map { app ->
            val missing = missingAccounts(app, accounts)
            Group(app, app.accounts.map { Row(it, it !in missing, it in missing && app.packageName to it.type !in off) })
        }, true)
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), State())
    fun toggle(app: CatalogApp, account: CatalogAccount) {
        val key = app.packageName to account.type
        val exclusions = if (key in unchecked.value) unchecked.value - key else unchecked.value + key
        unchecked.value = exclusions
        if (exclusions.isEmpty()) savedStateHandle?.remove<SavedState>("account-setup-exclusions")
        else savedStateHandle?.set("account-setup-exclusions", savedState {
            putStringList("packages", exclusions.map { it.first })
            putStringList("types", exclusions.map { it.second.name })
        })
    }
    /** Creates the checked accounts, then calls [onDone]. The package keeps one primary, so an existing catch-all never moves silently. */
    fun create(onDone: () -> Unit) {
        if (mutableBusy.value) return
        mutableBusy.value = true
        work { try { createChecked(onDone) } finally { mutableBusy.value = false } }
    }
    private suspend fun createChecked(onDone: () -> Unit) {
        val existing = ledger.observeAccounts().first()
        var created = 0
        for (group in state.value.groups) {
            val picked = group.rows.filter { it.checked }.map { it.account }
            if (picked.isEmpty()) continue
            val pkg = group.app.packageName
            val linked = existing.filter { !it.archived && pkg in it.linkedApps }
            val primary = when {
                linked.any { pkg in it.primaryApps } || linked.size > 1 -> null
                linked.size == 1 -> { ledger.saveAccount(linked.single().let { it.copy(primaryApps = it.primaryApps + pkg) }); null }
                else -> group.app.accounts.let { all -> all.firstOrNull { it.primary } ?: all.first() }.takeIf { it in picked } ?: picked.first()
            }
            for (account in picked) {
                ledger.saveAccount(Account(name = account.name, type = account.type, freeTransfer = account.freeTransfer, linkedApps = setOf(pkg),
                    primaryApps = if (account == primary) setOf(pkg) else emptySet()))
                created++
            }
        }
        if (created > 0) mutableEvents.emit(UiEvent.Message(if (created == 1) "1 account added" else "$created accounts added"))
        onDone()
    }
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
            filtered.forEachIndexed { index, item ->
                if (sectionOf != null && (index == 0 || sectionOf(filtered[index - 1]) != sectionOf(item))) DropdownMenuItem(
                    text = { Text(sectionOf(item), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) },
                    enabled = false, onClick = {})
                DropdownMenuItem(
                    text = { Text(label(item)) }, modifier = Modifier.heightIn(min = 48.dp),
                    leadingIcon = leading?.let { content -> { content(item) } },
                    onClick = { choose(item); close() }) }
        }
    }
}

@Composable
internal fun AccountPicker(title: String, selected: Long?, accounts: List<Account>, error: String? = null, searchable: Boolean = true,
    suggested: Set<Long> = emptySet(), frequent: List<Long> = emptyList(), note: String? = null, choose: (Long) -> Unit) {
    val account = accounts.find { it.id == selected }
    val ordered = remember(accounts, suggested, frequent) { pickerSections(accounts, suggested, frequent) }
    val sectionLabel = remember(ordered) { ordered.associate { (kind, a) -> a.id to when (kind) {
        PickerSection.SUGGESTED -> "Suggested"
        PickerSection.PINNED -> "Pinned"
        PickerSection.FREQUENT -> "Frequently used"
        PickerSection.ALL -> "All accounts"
    } } }
    ChoiceField(title, account?.pickerLabel() ?: "Choose an account", ordered.map { it.second }, error, searchable = searchable, emptyLabel = "accounts",
        supporting = listOfNotNull(note, account?.let { listOfNotNull(it.type.name.lowercase().replaceFirstChar { c -> c.uppercase() },
            it.cardType, it.lastFour?.let { digits -> "Ending $digits" }).joinToString(" · ") }).joinToString(" · ").ifEmpty { null },
        leading = { AccountSymbol(it) }, section = { sectionLabel[it.id].orEmpty() }, label = { it.pickerLabel() }) { choose(it.id) }
}

@Composable
fun AccountsScreen(model: LedgerSettingsModel, animationsEnabled: Boolean = true) {
    val s by model.state.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { Button(onClick = { model.navigate("account/0") }, Modifier.fillMaxWidth()) { Text("Add account") } }
        if (s.loaded && s.accounts.isEmpty()) item { Text("Add a bank, card or wallet account before creating transactions.") }
        if (s.accounts.isNotEmpty()) item { SettingsGroup {
            s.accounts.sortedByDescending { it.pinned }.forEach { account ->
                SettingsRow(account.name, account.type.name.lowercase().replaceFirstChar { it.uppercase() } +
                    (account.lastFour?.let { " · Ending $it" } ?: "") + if (account.archived) " · Archived" else "",
                    onClick = { model.navigate("account/${account.id}") },
                    trailingContent = { PinStarToggle(account.pinned, "Unpin ${account.name}", "Pin ${account.name}", animationsEnabled) { model.setPinned(account, it) } })
            }
        } }
    }
}

/** Star that pops filled with a spring and settles a check inside when pinned; unpinning shrinks back to the outline. */
@Composable
internal fun PinStarToggle(pinned: Boolean, unpinLabel: String, pinLabel: String, animationsEnabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val pop by animateFloatAsState(if (pinned) 1f else 0f,
        if (animationsEnabled) spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium) else snap(), label = "PinStar")
    val check by animateFloatAsState(if (pinned) 1f else 0f,
        if (animationsEnabled) tween(180, delayMillis = if (pinned) 90 else 0) else snap(), label = "PinCheck")
    IconToggleButton(checked = pinned, onCheckedChange = onChange) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            Icon(painterResource(Res.drawable.symbol_star), null, Modifier.graphicsLayer { alpha = 1f - pop.coerceIn(0f, 1f) })
            Icon(painterResource(Res.drawable.symbol_star_filled), if (pinned) unpinLabel else pinLabel,
                Modifier.graphicsLayer { val k = 0.6f + 0.4f * pop; scaleX = k; scaleY = k; alpha = pop.coerceIn(0f, 1f) })
            Icon(painterResource(Res.drawable.symbol_check), null, Modifier.size(12.dp).graphicsLayer {
                val k = 0.4f + 0.6f * check; scaleX = k; scaleY = k; alpha = check.coerceIn(0f, 1f) },
                tint = MaterialTheme.colorScheme.surface)
        }
    }
}

internal fun balanceInput(text: String): Long? {
    val clean = text.trim()
    val magnitude = clean.removePrefix("-")
    val minor = parseAmountMinor(magnitude) ?: 0L.takeIf { Regex("0+(\\.0{1,2})?").matches(magnitude) } ?: return null
    return if (clean.startsWith("-")) -minor else minor
}

/** Drafts survive a fold or resize; an unknown saved name falls back to the default instead of crashing restore. */
internal val AccountTypeSaver = Saver<AccountType, String>(
    save = { it.name },
    restore = { saved -> AccountType.entries.firstOrNull { it.name == saved } ?: AccountType.WALLET },
)
internal val StringSetSaver = Saver<Set<String>, List<String>>(save = { it.toList() }, restore = { it.toSet() })

/**
 * Edits an account, or creates one when [id] is zero; a missing nonzero ID shows an unavailable message.
 * Balances accept signed PHP amounts. Card credit limits must be positive, or blank to remove the limit.
 * Invalid input stays in the form; an invalid credit limit scrolls into view. Valid saves go through [model].
 */
@Composable
fun AccountEditorScreen(model: LedgerSettingsModel, id: Long) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    if (!s.loaded) { CircularProgressIndicator(); return }
    val original = s.accounts.find { it.id == id }
    if (id != 0L && original == null) { Text("Account no longer exists."); return }
    var name by rememberSaveable(id) { mutableStateOf(original?.name.orEmpty()) }
    var type by rememberSaveable(id, stateSaver = AccountTypeSaver) { mutableStateOf(original?.type ?: AccountType.WALLET) }
    var cardType by rememberSaveable(id) { mutableStateOf(original?.cardType.orEmpty()) }
    var creditLimit by rememberSaveable(id) { mutableStateOf(original?.creditLimitMinor?.let(::amountText).orEmpty()) }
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
    var amount by rememberSaveable(id) { mutableStateOf(amountText(original?.balanceMinor ?: 0)) }
    var due by rememberSaveable(id) { mutableStateOf(original?.dueDate?.toString().orEmpty()) }
    var statement by rememberSaveable(id) { mutableStateOf(original?.statementDate?.toString().orEmpty()) }
    var archived by rememberSaveable(id) { mutableStateOf(original?.archived ?: false) }
    var lockFunds by rememberSaveable(id) { mutableStateOf(original?.excludedFromBalance ?: false) }
    var links by rememberSaveable(id, stateSaver = StringSetSaver) { mutableStateOf(original?.linkedApps ?: emptySet()) }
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
    val save: () -> Unit = {
        saveAttempt++
        val balance = balanceInput(amount)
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
            val account = Account(id, name, type, cardType.trim().takeIf { type == AccountType.CARD && it.isNotEmpty() },
                lastFour.trim().takeIf { it.isNotEmpty() }, free, balance,
                if (reconcile) Clock.System.now() else original?.balanceAsOf ?: Clock.System.now(),
                dueDay.takeIf { type == AccountType.CARD }, statementDay.takeIf { type == AccountType.CARD }, archived, links,
                primaryApps = original?.primaryApps.orEmpty().intersect(links), creditLimitMinor = limit,
                excludedFromBalance = lockFunds && type != AccountType.CARD, pinned = pinned)
            try { account.validate(); model.save(account) } catch (e: IllegalArgumentException) { error = e.message }
        }
    }
    LaunchedEffect(saveAttempt) {
        val firstInvalid = when {
            nameError -> 0 to nameFocus
            lastFourError -> 2 to lastFourFocus
            creditLimitError -> 3 to limitFocus
            dueError -> 5 to dueFocus
            statementError -> 6 to statementFocus
            balanceError -> (if (type == AccountType.CARD) 7 else 3) to balanceFocus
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
            item { OutlinedTextField(name, { name = it; nameError = false }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth().focusRequester(nameFocus), singleLine = true,
                isError = nameError, supportingText = if (nameError) ({ Text(if (name.isBlank()) "Enter an account name." else "Choose a unique account name.") }) else null) }
            item { ChoiceField("Type", type.name.lowercase().replaceFirstChar { it.uppercase() }, AccountType.entries,
                label = { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }) { type = it } }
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
            item { MoneyField(amount, { amount = it; reconcile = true },
                label = { Text(if (type == AccountType.CARD) "Debt owed (PHP)" else "Balance (PHP)") },
                isError = balanceError, supportingText = { Text(if (balanceError) "Enter a balance with at most two decimal places." else if (type == AccountType.CARD) "Negative debt represents credit." else "Enter the balance at your last reconciliation.") },
                signed = true, modifier = Modifier.fillMaxWidth().focusRequester(balanceFocus)) }
            item { SettingsGroup {
                SettingsRow("Reconcile balance now", "Only later confirmed transactions will change this balance",
                    checked = reconcile, onCheckedChange = { reconcile = it })
                if (type != AccountType.CARD) SettingsRow("Lock funds",
                    "Keep savings out of your Home balance and hide this account's amount until you tap its lock",
                    checked = lockFunds, onCheckedChange = { lockFunds = it })
                SettingsRow("Free transfers", "Otherwise, a transfer fee is required when recording transfers", checked = free, onCheckedChange = { free = it })
                SettingsRow("Pin to top of account lists", "Show this account first in lists and pickers", checked = pinned, onCheckedChange = { pinned = it })
            } }
            val linkable = s.apps.filter { it.finance || it.packageName in links }
            item { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Linked finance apps", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (linkable.isNotEmpty()) TextButton(onClick = { changeLinks = !changeLinks }) { Text(if (changeLinks) "Done" else "Change") }
            } }
            if (linkable.isNotEmpty() && !changeLinks) item {
                val names = linkable.filter { it.packageName in links }.joinToString { it.label }
                Text(names.ifBlank { "No apps selected" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (s.apps.none { it.finance || it.packageName in links }) item {
                TextButton(onClick = { model.navigate("finance-apps") }) { Text("Choose finance apps") }
            }
            if (linkable.isNotEmpty() && changeLinks) item { SettingsGroup {
                linkable.forEach { app ->
                    SettingsRow(app.label, "Linking does not enable notification access",
                        checked = app.packageName in links, onCheckedChange = { checked -> links = if (checked) links + app.packageName else links - app.packageName })
                }
            } }
            if (original != null) item { SettingsGroup { SettingsRow("Archived", "Keep history; hide from new transactions", checked = archived, onCheckedChange = { archived = it }) } }
            error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (original != null) item { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { deleting = true }, enabled = !busy) { Text("Delete unused account") } }
        }
    }
    if (deleting) AlertDialog(onDismissRequest = { deleting = false }, title = { Text("Delete account?") },
        text = { Text("Accounts with transactions or captured drafts must be archived instead.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { deleting = false; model.deleteAccount(id) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } })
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
    var type by remember { mutableStateOf(TransactionType.EXPENSE) }
    val categories = remember(s.categories, type) { s.categories.filter { it.type == type }.nested() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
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
                    SettingsRow(category.name, if (category.archived) "Archived" else category.budgetMinor?.let { "Monthly budget · ${money(it)}" }
                        ?: if (category.id in parents) "Has sub-categories" else null,
                        onClick = { model.navigate("category/${category.id}/${type.name}") })
                }
            }
        } }
    }
}

@Composable
@OptIn(ExperimentalMaterial3Api::class)
fun CategoryEditorScreen(model: LedgerSettingsModel, id: Long, type: TransactionType) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val deletion by model.categoryDeletion.collectAsState()
    if (!s.loaded) { CircularProgressIndicator(); return }
    val original = s.categories.find { it.id == id }
    if (id != 0L && original == null) { Text("Category no longer exists."); return }
    var name by rememberSaveable(id) { mutableStateOf(original?.name.orEmpty()) }
    var archived by rememberSaveable(id) { mutableStateOf(original?.archived ?: false) }
    var nameError by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var parentId by rememberSaveable(id) { mutableStateOf(original?.parentId) }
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
        if (nameError == null) model.save(Category(id, name.trim(), type, archived, original?.budgetMinor.takeIf { parentId == null }, parentId))
    }
    var showDelete by remember(id) { mutableStateOf(false) }
    var destinationId by remember(id) { mutableStateOf<Long?>(null) }
    StickyActionScaffold(actions = {
        Button(enabled = !busy, onClick = save, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (busy) "Saving…" else "Save category") }
    }, topBarAction = { TextButton(enabled = !busy, onClick = save) { Text(if (busy) "Saving…" else "Save category") }
    }) { contentModifier ->
        LazyColumn(contentModifier, state = formState, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { OutlinedTextField(name, { name = it; nameError = null }, enabled = original?.name != "Other", label = { Text("Name") },
                modifier = Modifier.fillMaxWidth().focusRequester(nameFocus), singleLine = true, isError = nameError != null,
                supportingText = nameError?.let { { Text(it) } }) }
            if (s.categories.none { it.parentId == id && id != 0L } && original?.name != "Other") item {
                val parents = s.categories.filter { it.type == type && it.parentId == null && it.id != id && (!it.archived || it.id == parentId) }
                    .sortedWith(categoryOrder)
                ChoiceField("Parent category", parents.find { it.id == parentId }?.name ?: "None", listOf<Category?>(null) + parents,
                    supporting = "Group this under another category. Its spend and budget roll up into the parent.",
                    label = { it?.name ?: "None" }) { parentId = it?.id }
            }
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
        ModalBottomSheet(onDismissRequest = { if (!busy) showDelete = false }) {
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

@Composable
fun AccountReviewScreen(model: LedgerSettingsModel) {
    val s by model.state.collectAsState()
    var discard by remember { mutableStateOf<CapturedDraft?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        item { Text("Select an account and check the details before confirming. These drafts are not counted in your balance.",
            Modifier.padding(vertical = Space.sm), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (s.loaded && s.drafts.isEmpty()) item { Text("No drafts need account assignment.") }
        items(s.drafts, key = { it.id }) { draft ->
            SettingsGroup {
                SettingsRow(draft.title, "${money(draft.amountMinor)} · ${draft.type.name.lowercase().replaceFirstChar { it.uppercase() }}" + (draft.accountHint?.let { " · Ending $it" } ?: ""),
                    onClick = { model.navigate("draft/${draft.id}") },
                    trailingContent = { IconTooltip("Discard draft") {
                        IconButton(onClick = { discard = draft }, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                            Icon(painterResource(Res.drawable.symbol_delete), "Discard ${draft.title}", tint = MaterialTheme.colorScheme.error)
                        }
                    } })
            }
        }
    }
    discard?.let { draft -> AlertDialog(onDismissRequest = { discard = null }, title = { Text("Discard draft?") }, text = { Text(draft.title) },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { model.discardDraft(draft.id); discard = null }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discard = null }) { Text("Cancel") } }) }
}

/** Pre-checked catalog accounts per app. Skipping, or finishing with nothing missing, creates nothing. */
@Composable
fun AccountSetupScreen(model: AccountSetupModel, onDone: () -> Unit) {
    val s by model.state.collectAsState()
    val busy by model.busy.collectAsState()
    val read by model.readState.collectAsState()
    if (read.failed && !read.loaded) { ReadErrorState(model::retryRead, Modifier.fillMaxSize()); return }
    StickyActionScaffold(actions = {
        Button(onClick = { if (s.selected > 0) model.create(onDone) else onDone() }, enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(if (s.pending) "Create accounts" else "Done") }
        if (s.pending) TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Skip") }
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
                    val enabled = !row.added
                    ListItem(
                        headlineContent = { Text(row.account.name) },
                        supportingContent = { Text(if (row.added) "Added" else row.account.type.name.lowercase().replaceFirstChar { it.uppercase() }) },
                        modifier = Modifier.toggleable(row.checked, enabled, Role.Checkbox) { model.toggle(group.app, row.account) },
                        trailingContent = { Checkbox(row.checked || row.added, onCheckedChange = null, enabled = enabled) },
                    )
                }
            }
        }
    }
}
