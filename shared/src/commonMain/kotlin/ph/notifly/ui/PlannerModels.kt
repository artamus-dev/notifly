package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.savedstate.SavedState
import androidx.savedstate.read
import androidx.savedstate.savedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.PlannerRepository
import ph.notifly.domain.repository.TransactionRepository
import kotlin.time.Clock

private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

/** Current to-dos with their progress, one-offs whose period has ended, and notes. */
data class PlannerState(
    val todos: List<TodoProgress> = emptyList(),
    val ended: List<TodoProgress> = emptyList(),
    val notes: List<Note> = emptyList(),
    val categories: Map<Long, String> = emptyMap(),
    val accounts: Map<Long, String> = emptyMap(),
    /** True until the saved preference arrives, so the placeholder frame never shows figures. */
    val hideAmounts: Boolean = true,
    val today: LocalDate = today(),
    val loaded: Boolean = false,
    val transactions: List<Transaction> = emptyList(),
) {
    fun of(period: TodoPeriod) = todos.filter { it.todo.period == period }
    fun progress(id: Long) = todos.firstOrNull { it.todo.id == id } ?: ended.firstOrNull { it.todo.id == id }
}

/** Builds [PlannerState] from stored rows; split out so the widget and tests measure progress the same way. */
fun plannerState(todos: List<Todo>, notes: List<Note>, transactions: List<Transaction>, categories: List<Category>,
                 accounts: List<Account>, hideAmounts: Boolean, today: LocalDate, purchases: Map<Long, Long>,
                 zone: TimeZone = TimeZone.currentSystemDefault(), exclusions: List<MissionTransactionExclusion> = emptyList()): PlannerState {
    val (ended, current) = todos.map { todoProgress(it, transactions, categories, today, zone, purchases, exclusions) }.partition { it.todo.endedBy(today) }
    // Open items first, then done; each keeps the order it was added in.
    return PlannerState(current.sortedBy { it.done }, ended.sortedByDescending { it.window.start }, notes,
        categories.associate { it.id to it.name }, accounts.associate { it.id to it.name }, hideAmounts, today, loaded = true,
        transactions = transactions)
}

private data class PlannerRows(val todos: List<Todo>, val notes: List<Note>, val transactions: List<Transaction>,
                               val categories: List<Category>, val accounts: List<Account>)

class PlannerModel(private val planner: PlannerRepository, private val transactions: TransactionRepository, ledger: LedgerRepository,
                   preferences: AppPreferences, private val debts: DebtRepository? = null) : ScreenModel() {
    val state = combine(planner.observeTodos(), planner.observeNotes(), transactions.observePersonalSpending(debts, keepZeroPayments = true), ledger.observeCategories(),
        ledger.observeAccounts(), ::PlannerRows)
        .combine(combine(preferences.hideAmounts, localToday(), combine(transactions.observeMissionExclusions(), transactions.observePurchaseAnchors(), ::Pair), ::Triple)) { rows, (hide, day, links) ->
            plannerState(rows.todos, rows.notes, rows.transactions, rows.categories, rows.accounts, hide, day, links.second, exclusions = links.first)
        }.flowOn(Dispatchers.Default).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlannerState())

    /** Ticks or unticks a hand-checked to-do for its current period; spending to-dos tick themselves. */
    fun toggle(progress: TodoProgress) = work {
        if (progress.todo.kind != TodoKind.CHECK || progress.doneByTag) return@work
        planner.setDone(progress.todo.id, if (progress.done) null else progress.window.start)
    }

    /** Rechecks the row and progress rules inside the repository transaction before tagging. */
    fun attach(todoId: Long, transactionId: Long) = work {
        transactions.atomically {
            val todo = requireNotNull(planner.todo(todoId)) { "This mission no longer exists." }
            val transaction = requireNotNull(transactions.byId(transactionId)) { "This transaction no longer exists." }
            val rows = transactions.observePersonalSpending(debts).first()
            val adjusted = rows.find { it.id == transactionId }
            val exclusions = transactions.observeMissionExclusions().first()
            val progress = todoProgress(todo, emptyList(), emptyList(), today(), TimeZone.currentSystemDefault(),
                transactions.observePurchaseAnchors().first(), exclusions)
            require(adjusted != null && progress.canAttach(adjusted, rows, TimeZone.currentSystemDefault())) {
                "This transaction is no longer eligible. If it's in another mission, remove it there first."
            }
            transactions.upsert(transaction.copy(todoId = todoId))
        }
        mutableEvents.emit(UiEvent.Message("Transaction attached"))
    }

    fun exclude(todoId: Long, transactionId: Long) = work { setExcluded(todoId, transactionId, true) }

    fun restore(todoId: Long, transactionId: Long) = work { setExcluded(todoId, transactionId, false) }

    private suspend fun setExcluded(todoId: Long, transactionId: Long, excluded: Boolean) = transactions.atomically {
        // A count mission counts purchases, so every line goes in or out together and a re-split can't drop the exclusion.
        val ids = if (planner.todo(todoId)?.kind == TodoKind.SPEND_COUNT) transactions.splitGroup(transactionId).map { it.id }
            else listOf(transactionId)
        ids.forEach { transactions.setMissionExcluded(todoId, it, excluded) }
    }

    fun detach(todoId: Long, transactionId: Long) = work {
        transactions.atomically {
            val row = requireNotNull(transactions.byId(transactionId)) { "This transaction no longer exists." }
            require(row.todoId == todoId) { "This transaction is no longer in this mission." }
            transactions.upsert(row.copy(todoId = null))
        }
        mutableEvents.emit(UiEvent.Message("Removed from mission", onUndo = {
            transactions.atomically {
                val row = transactions.byId(transactionId)
                if (row != null && row.todoId == null && planner.todo(todoId) != null) transactions.upsert(row.copy(todoId = todoId))
            }
        }))
    }

    /** Deletes the to-do; Undo restores it as it was. */
    fun delete(todo: Todo) = deleting {
        if (planner.todo(todo.id) == null) return@deleting
        val undo = planner.deleteTodoRecoverably(todo)
        mutableEvents.emit(UiEvent.Message("${todo.title} deleted", onUndo = undo))
    }

    fun setPinned(note: Note, pinned: Boolean) = work { planner.saveNote(note.copy(pinned = pinned)) }

    /** Deletes the note; Undo restores it as it was. */
    fun delete(note: Note) = deleting {
        if (planner.note(note.id) == null) return@deleting
        planner.deleteNote(note.id)
        mutableEvents.emit(UiEvent.Message("Note deleted", onUndo = { planner.saveNote(note) }))
    }
}

/** Words for a period: "Today", "This week", "This month". */
fun TodoPeriod.title(): String = when (this) {
    TodoPeriod.DAILY -> "Today"
    TodoPeriod.WEEKLY -> "This week"
    TodoPeriod.MONTHLY -> "This month"
}

private fun TodoPeriod.every(): String = when (this) {
    TodoPeriod.DAILY -> "Every day"
    TodoPeriod.WEEKLY -> "Every week"
    TodoPeriod.MONTHLY -> "Every month"
}

private fun TodoPeriod.only(): String = when (this) {
    TodoPeriod.DAILY -> "Today only"
    TodoPeriod.WEEKLY -> "This week only"
    TodoPeriod.MONTHLY -> "This month only"
}

/** The automatic expense scope; explicitly linked expenses and transfers can fall outside it. */
fun todoScope(todo: Todo, categories: Map<Long, String>, accounts: Map<Long, String>): String =
    listOfNotNull(todo.categoryId?.let { categories[it] ?: "Removed category" }, todo.accountId?.let { accounts[it] ?: "Removed account" })
        .joinToString(" · ").ifEmpty { "Expenses or linked transfers" }

/** Whole percent of the target reached, capped at 100. */
fun TodoProgress.percent(): Int = when (todo.kind) {
    TodoKind.CHECK -> if (done) 100 else 0
    TodoKind.SPEND_COUNT -> todo.targetCount?.let { countDone.coerceAtMost(it) * 100 / it } ?: 0
    TodoKind.SPEND_TOTAL -> todo.targetMinor?.let { scaledShare(doneMinor, it, 100) } ?: 0
}

/** The short trailing figure: "3/5" or "55%"; null for to-dos ticked by hand. */
fun TodoProgress.figure(): String? = when (todo.kind) {
    TodoKind.CHECK -> null
    TodoKind.SPEND_COUNT -> "${countDone.coerceAtMost(todo.targetCount ?: countDone)}/${todo.targetCount}"
    TodoKind.SPEND_TOTAL -> "${percent()}%"
}

/**
 * One line under a to-do's title. Tracking to-dos say how far along they are and what they count; transactions still in
 * review are named apart because they don't count yet. Amounts stay out while [hidden].
 */
fun todoLine(p: TodoProgress, categories: Map<Long, String>, accounts: Map<Long, String>, hidden: Boolean): String {
    val todo = p.todo
    val cadence = if (todo.repeats) todo.period.every() else todo.period.only()
    val review = when {
        p.countPending == 0 -> null
        hidden || todo.kind != TodoKind.SPEND_TOTAL -> "${p.countPending} in review"
        else -> "${money(p.pendingMinor)} in review"
    }
    // Count and percentage already sit beside the line as figure(), so the line carries only what the figure can't.
    return when (todo.kind) {
        TodoKind.CHECK -> listOfNotNull(when { p.doneByTag -> "Done by a linked transaction"; p.done -> "Done"; else -> "Open" }, cadence, review)
        TodoKind.SPEND_COUNT -> listOfNotNull(
            "Done".takeIf { p.done },
            todoScope(todo, categories, accounts),
            todo.minEachMinor?.let { if (hidden) "minimum each" else "${money(it)}+ each" }, review)
        TodoKind.SPEND_TOTAL -> listOfNotNull(
            when {
                hidden -> "Done".takeIf { p.done }
                p.done -> "Done · ${money(p.doneMinor)} of ${money(todo.targetMinor ?: 0)}"
                else -> "${money(p.doneMinor)} of ${money(todo.targetMinor ?: 0)}"
            },
            todoScope(todo, categories, accounts), review)
    }.joinToString(" · ")
}

data class TodoEditorState(
    val id: Long = 0,
    val title: String = "",
    val period: TodoPeriod = TodoPeriod.DAILY,
    val kind: TodoKind = TodoKind.CHECK,
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val count: String = "",
    val minEach: String = "",
    val target: String = "",
    val repeats: Boolean = true,
    val categories: List<Category> = emptyList(),
    val accounts: Map<Long, String> = emptyMap(),
    val titleError: String? = null,
    val countError: String? = null,
    val minEachError: String? = null,
    val targetError: String? = null,
    val loaded: Boolean = false,
    val saving: Boolean = false,
    val existing: Todo? = null,
    private val baseline: List<Any?>? = null,
) {
    val dirty: Boolean get() = baseline != null && baseline != fields()
    private fun fields() = listOf(title, period, kind, categoryId, accountId, count, minEach, target, repeats)
    /** Takes the current fields as the unedited ones. */
    fun asLoaded() = copy(loaded = true, baseline = fields())
    val tracksSpending: Boolean get() = kind != TodoKind.CHECK
}

/**
 * The tick an edited to-do keeps: only a CHECK staying a CHECK on the same period. Another period can start on the
 * same day (Daily on the 1st is Monthly's start too), so carrying the tick across would mark it done unasked.
 */
internal fun keptTick(existing: Todo?, kind: TodoKind, period: TodoPeriod): LocalDate? =
    existing?.doneFor?.takeIf { kind == TodoKind.CHECK && existing.kind == TodoKind.CHECK && existing.period == period }

class TodoEditorModel(private val planner: PlannerRepository, ledger: LedgerRepository, id: Long, period: TodoPeriod = TodoPeriod.DAILY,
                      private val savedState: SavedStateHandle? = null, private val savedKey: String = "todo-draft:$id") : ScreenModel() {
    private val mutableState = MutableStateFlow(TodoEditorState(id = id, period = period))
    val state = mutableState.asStateFlow()
    private var keepDraft = true

    init {
        viewModelScope.launch {
            combine(ledger.observeCategories(), ledger.observeAccounts(), ::Pair).collect { (categories, accounts) ->
                mutableState.value = mutableState.value.copy(
                    categories = categories.filter { it.type == TransactionType.EXPENSE && !it.archived },
                    accounts = accounts.filter { !it.archived && it.currency == Currencies.DEFAULT }.associate { it.id to it.name })
            }
        }
        work {
            if (id != 0L) {
                val todo = planner.todo(id)
                if (todo == null) { mutableEvents.emit(UiEvent.Message("Mission no longer exists.", unchanged = true)); return@work }
                mutableState.value = mutableState.value.copy(title = todo.title, period = todo.period, kind = todo.kind,
                    categoryId = todo.categoryId, accountId = todo.accountId, count = todo.targetCount?.toString().orEmpty(),
                    minEach = todo.minEachMinor?.let(::amountText).orEmpty(), target = todo.targetMinor?.let(::amountText).orEmpty(),
                    repeats = todo.repeats, existing = todo)
            }
            mutableState.value = mutableState.value.asLoaded()
            savedState?.get<SavedState>(savedKey)?.let { mutableState.value = state.value.withSavedDraft(it) }
            if (savedState != null) viewModelScope.launch {
                state.filter { it.loaded }.collect { if (keepDraft) savedState[savedKey] = it.toSavedDraft() }
            }
        }
    }

    fun edit(transform: TodoEditorState.() -> TodoEditorState) {
        mutableState.value = state.value.transform().copy(titleError = null, countError = null, minEachError = null, targetError = null)
    }

    /** Saves the to-do, or sets an inline error on each invalid field. */
    fun save() {
        val s = state.value
        if (!s.loaded || s.saving) return
        val count = s.count.trim().toIntOrNull()
        val minEach = if (s.minEach.isBlank()) null else parseAmountMinor(s.minEach)
        val target = parseAmountMinor(s.target)
        val errors = s.copy(
            titleError = when {
                s.title.isBlank() -> "Enter a title."
                s.title.trim().length > TODO_TITLE_MAX -> "Keep the title to $TODO_TITLE_MAX characters."
                else -> null
            },
            countError = if (s.kind == TodoKind.SPEND_COUNT && (count == null || count !in 1..TODO_COUNT_MAX)) "Enter how many times, from 1 to $TODO_COUNT_MAX." else null,
            minEachError = if (s.kind == TodoKind.SPEND_COUNT && s.minEach.isNotBlank() && minEach == null) "Enter an amount above zero, or leave it blank." else null,
            targetError = if (s.kind == TodoKind.SPEND_TOTAL && target == null) "Enter a total above zero." else null,
        )
        if (listOf(errors.titleError, errors.countError, errors.minEachError, errors.targetError).any { it != null }) {
            mutableState.value = errors
            return
        }
        val today = today()
        val existing = s.existing
        // A one-off belongs to the period it was made in; switching to one or changing its period moves it to today's.
        val keepsPeriod = existing != null && existing.period == s.period && existing.repeats == s.repeats
        val tracking = s.kind != TodoKind.CHECK
        val todo = Todo(id = s.id, title = s.title.trim(), period = s.period, kind = s.kind,
            categoryId = s.categoryId.takeIf { tracking }, accountId = s.accountId.takeIf { tracking },
            targetCount = count.takeIf { s.kind == TodoKind.SPEND_COUNT }, minEachMinor = minEach.takeIf { s.kind == TodoKind.SPEND_COUNT },
            targetMinor = target.takeIf { s.kind == TodoKind.SPEND_TOTAL }, repeats = s.repeats,
            doneFor = keptTick(existing, s.kind, s.period),
            startedOn = existing?.startedOn?.takeIf { keepsPeriod } ?: today, createdAt = existing?.createdAt ?: Clock.System.now())
        mutableState.value = s.copy(saving = true)
        work {
            try {
                planner.saveTodo(todo)
                keepDraft = false
                savedState?.remove<SavedState>(savedKey)
                mutableEvents.emit(UiEvent.Navigate("planner"))
                mutableEvents.emit(UiEvent.Message("${todo.title} saved"))
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }

    /** Deletes the to-do being edited; Undo restores it. */
    fun delete() {
        val todo = state.value.existing ?: return
        deleting {
            if (planner.todo(todo.id) == null) return@deleting
            val undo = planner.deleteTodoRecoverably(todo)
            keepDraft = false
            savedState?.remove<SavedState>(savedKey)
            mutableEvents.emit(UiEvent.Navigate("todo-deleted"))
            mutableEvents.emit(UiEvent.Message("${todo.title} deleted", onUndo = undo))
        }
    }
}

internal fun TodoEditorState.toSavedDraft(): SavedState = savedState {
    putString("title", title); putString("period", period.name); putString("kind", kind.name)
    categoryId?.let { putLong("categoryId", it) }; accountId?.let { putLong("accountId", it) }
    putString("count", count); putString("minEach", minEach); putString("target", target); putBoolean("repeats", repeats)
    titleError?.let { putString("e:title", it) }; countError?.let { putString("e:count", it) }
    minEachError?.let { putString("e:minEach", it) }; targetError?.let { putString("e:target", it) }
}

/** Puts a saved draft over [this]; a draft missing fields (another version wrote it) is ignored. */
internal fun TodoEditorState.withSavedDraft(draft: SavedState): TodoEditorState = draft.read {
    val title = getStringOrNull("title") ?: return@read this@withSavedDraft
    val period = getStringOrNull("period")?.let { v -> TodoPeriod.entries.firstOrNull { it.name == v } } ?: return@read this@withSavedDraft
    val kind = getStringOrNull("kind")?.let { v -> TodoKind.entries.firstOrNull { it.name == v } } ?: return@read this@withSavedDraft
    if (!contains("repeats")) return@read this@withSavedDraft
    copy(title = title, period = period, kind = kind,
        categoryId = if (contains("categoryId")) getLong("categoryId") else null,
        accountId = if (contains("accountId")) getLong("accountId") else null,
        count = getStringOrNull("count").orEmpty(), minEach = getStringOrNull("minEach").orEmpty(),
        target = getStringOrNull("target").orEmpty(), repeats = getBoolean("repeats"),
        titleError = getStringOrNull("e:title"), countError = getStringOrNull("e:count"),
        minEachError = getStringOrNull("e:minEach"), targetError = getStringOrNull("e:target"))
}

data class NoteEditorState(
    val id: Long = 0,
    val title: String = "",
    val body: String = "",
    val pinned: Boolean = false,
    val error: String? = null,
    val loaded: Boolean = false,
    val saving: Boolean = false,
    val existing: Note? = null,
) {
    val dirty: Boolean get() = existing != null && (title != existing.title || body != existing.body || pinned != existing.pinned)
}

class NoteEditorModel(private val planner: PlannerRepository, id: Long, private val savedState: SavedStateHandle? = null,
                      private val savedKey: String = "note-draft:$id") : ScreenModel() {
    private val mutableState = MutableStateFlow(NoteEditorState(id = id))
    val state = mutableState.asStateFlow()
    private var keepDraft = true

    init {
        work {
            if (id != 0L) {
                val note = planner.note(id)
                if (note == null) { mutableEvents.emit(UiEvent.Message("Note no longer exists.", unchanged = true)); return@work }
                mutableState.value = mutableState.value.copy(title = note.title, body = note.body, pinned = note.pinned, existing = note)
            }
            mutableState.value = mutableState.value.copy(loaded = true)
            savedState?.get<SavedState>(savedKey)?.read {
                val title = getStringOrNull("title")
                val body = getStringOrNull("body")
                if (title != null && body != null && contains("pinned"))
                    mutableState.value = state.value.copy(title = title, body = body, pinned = getBoolean("pinned"), error = getStringOrNull("e"))
            }
            if (savedState != null) viewModelScope.launch {
                state.filter { it.loaded }.collect { s ->
                    if (keepDraft) savedState[savedKey] = savedState {
                        putString("title", s.title); putString("body", s.body); putBoolean("pinned", s.pinned); s.error?.let { putString("e", it) }
                    }
                }
            }
        }
    }

    fun edit(transform: NoteEditorState.() -> NoteEditorState) { mutableState.value = state.value.transform().copy(error = null) }

    /** Saves the note, or shows why it can't be saved. */
    fun save() {
        val s = state.value
        if (!s.loaded || s.saving) return
        val error = when {
            s.title.isBlank() && s.body.isBlank() -> "Write something first."
            s.title.trim().length > NOTE_TITLE_MAX -> "Keep the title to $NOTE_TITLE_MAX characters."
            s.body.length > NOTE_BODY_MAX -> "Keep the note to ${NOTE_BODY_MAX / 1000},000 characters."
            else -> null
        }
        if (error != null) { mutableState.value = s.copy(error = error); return }
        val now = Clock.System.now()
        val note = Note(s.id, s.title.trim(), s.body, s.pinned, s.existing?.createdAt ?: now,
            if (s.existing != null && s.existing.title == s.title.trim() && s.existing.body == s.body) s.existing.updatedAt else now)
        mutableState.value = s.copy(saving = true)
        work {
            try {
                planner.saveNote(note)
                keepDraft = false
                savedState?.remove<SavedState>(savedKey)
                mutableEvents.emit(UiEvent.Navigate("planner?tab=notes"))
                mutableEvents.emit(UiEvent.Message("Note saved"))
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }

    /** Deletes the note being edited; Undo restores it. */
    fun delete() {
        val note = state.value.existing ?: return
        deleting {
            if (planner.note(note.id) == null) return@deleting
            planner.deleteNote(note.id)
            keepDraft = false
            savedState?.remove<SavedState>(savedKey)
            mutableEvents.emit(UiEvent.Navigate("planner?tab=notes"))
            mutableEvents.emit(UiEvent.Message("Note deleted", onUndo = { planner.saveNote(note) }))
        }
    }
}
