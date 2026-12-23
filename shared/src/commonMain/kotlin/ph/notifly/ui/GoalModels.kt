package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.savedstate.SavedState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.domain.repository.LedgerRepository
import kotlin.time.Clock
import kotlin.time.Instant

private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

data class GoalsState(
    val statuses: List<GoalStatus> = emptyList(),
    val entries: List<GoalEntry> = emptyList(),
    val schedule: PaySchedule? = null,
    val accounts: Map<Long, String> = emptyMap(),
    /** True until the saved preference arrives, so the placeholder frame never shows figures. */
    val hideAmounts: Boolean = true,
    val today: LocalDate = today(),
    val loaded: Boolean = false,
) {
    fun status(id: Long) = statuses.firstOrNull { it.goal.id == id }
    fun history(id: Long) = entries.filter { it.goalId == id }.sortedWith(compareByDescending<GoalEntry> { it.on }.thenByDescending { it.id })
    val active = statuses.filter { it.state != GoalState.REACHED && it.goal.archivedAt == null }
        .sortedWith(compareBy<GoalStatus>({ it.goal.plan != GoalPlan.BY_DATE }, { it.goal.deadline }, { it.goal.name }))
    val reached = statuses.filter { it.state == GoalState.REACHED && it.goal.archivedAt == null }
    val archived = statuses.filter { it.goal.archivedAt != null }
    val byAccount = setAsideByAccount(statuses, accounts.keys)
}

class GoalsModel(private val goals: GoalRepository, ledger: LedgerRepository, preferences: AppPreferences) : ScreenModel() {
    val state = combine(goals.observeGoals(), goals.observeEntries(), preferences.paySchedule, ledger.observeAccounts(), localToday()) { g, e, s, a, day ->
        GoalsState(statuses = g.map { GoalStatus(it, e, s, day) }, entries = e, schedule = s, accounts = a.filter { it.currency == Currencies.DEFAULT }.associate { it.id to it.name }, today = day, loaded = true)
    }.combine(preferences.hideAmounts) { st, hide -> st.copy(hideAmounts = hide) }
        .guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GoalsState())

    fun setAside(goalId: Long, amountMinor: Long) = work {
        goals.addEntry(GoalEntry(goalId = goalId, kind = GoalEntryKind.SET_ASIDE, amountMinor = amountMinor, on = today(), createdAt = Clock.System.now()))
        mutableEvents.emit(UiEvent.Message(if (state.value.hideAmounts) "Set aside" else "Set aside ${money(amountMinor)}"))
    }
    fun withdraw(goalId: Long, amountMinor: Long) = work {
        goals.addEntry(GoalEntry(goalId = goalId, kind = GoalEntryKind.WITHDRAWAL, amountMinor = amountMinor, on = today(), createdAt = Clock.System.now()))
        mutableEvents.emit(UiEvent.Message(if (state.value.hideAmounts) "Took out" else "Took out ${money(amountMinor)}"))
    }
    fun updateEntry(entry: GoalEntry) = work { goals.updateEntry(entry) }
    fun deleteEntry(entry: GoalEntry) = work {
        goals.deleteEntry(entry)
        mutableEvents.emit(UiEvent.Message("Removed"))
    }
    fun setPaused(goal: Goal, paused: Boolean) = work { goals.save(goal.copy(paused = paused)) }
    fun archive(goal: Goal) = work { goals.save(goal.copy(archivedAt = Clock.System.now())) }
    fun unarchive(goal: Goal) = work { goals.save(goal.copy(archivedAt = null)) }
    fun photo(goalId: Long) = goals.observeImage(goalId)
    /** Deletes the goal; Undo restores it with its set-asides, withdrawals and cover photo. */
    fun delete(goal: Goal) = deleting {
        // A second tap would record an Undo without the set-asides.
        if (goals.byId(goal.id) == null) return@deleting
        val removed = goals.observeEntries().first().filter { it.goalId == goal.id }
        val cover = goals.observeImage(goal.id).first()
        goals.delete(goal.id)
        mutableEvents.emit(UiEvent.Navigate("goals"))
        mutableEvents.emit(UiEvent.Message("${goal.name} deleted", onUndo = {
            goals.create(goal, removed, cover)
        }))
    }
}

data class GoalEditorState(
    val id: Long = 0, val name: String = "", val target: String = "", val plan: GoalPlan = GoalPlan.BY_DATE,
    val deadline: LocalDate? = null, val perCadence: String = "", val cadence: GoalCadence = GoalCadence.EVERY_PAYDAY,
    val accountId: Long? = null, val remind: Boolean = true, val alreadySaved: String = "",
    val schedule: PaySchedule? = null, val accounts: Map<Long, String> = emptyMap(),
    val nameError: String? = null, val targetError: String? = null, val deadlineError: String? = null,
    val perCadenceError: String? = null, val savedError: String? = null,
    val loaded: Boolean = false, val saving: Boolean = false, val existing: Goal? = null, val existingEntries: List<GoalEntry> = emptyList(),
    /** The cover photo as shown: the stored one, or a newly picked JPEG. */
    val photo: ByteArray? = null,
    /** True once the person picks or removes a photo, so save knows to store or clear it. */
    val photoEdited: Boolean = false,
) {
    val cadenceMatters: Boolean get() = schedule?.cadenceMatters(today()) == true

    /** The goal as typed so far, for the live estimate; null until the target and plan fields parse. */
    fun preview(today: LocalDate): GoalStatus? {
        val now = Instant.fromEpochMilliseconds(0)
        return try {
            val targetMinor = parseAmountMinor(target) ?: return null
            if (plan == GoalPlan.BY_DATE && deadline == null) return null
            val per = if (plan == GoalPlan.BY_CONTRIBUTION) (parseAmountMinor(perCadence) ?: return null) else null
            val savedMinor = if (alreadySaved.isBlank()) 0L else (parseFeeMinor(alreadySaved) ?: return null)
            val entries = when {
                existing != null -> existingEntries
                savedMinor > 0 -> listOf(GoalEntry(goalId = 0, kind = GoalEntryKind.SET_ASIDE, amountMinor = savedMinor, on = today, createdAt = now))
                else -> emptyList()
            }
            GoalStatus(draft(targetMinor, per, today, now), entries, schedule, today)
        } catch (e: IllegalArgumentException) { null }
    }
}

private fun GoalEditorState.draft(target: Long, perCadenceMinor: Long?, day: LocalDate, now: Instant): Goal =
    (existing ?: Goal(name = "", targetMinor = target, plan = plan, createdAt = now, startedOn = day)).copy(
        name = name.trim(), targetMinor = target, plan = plan, deadline = deadline.takeIf { plan == GoalPlan.BY_DATE },
        perCadenceMinor = perCadenceMinor, cadence = cadence, accountId = accountId, remind = remind)

class GoalEditorModel(private val goals: GoalRepository, ledger: LedgerRepository, preferences: AppPreferences, id: Long,
                      private val savedState: SavedStateHandle? = null, private val savedKey: String = "goal-draft:$id") : ScreenModel() {
    private val mutableState = MutableStateFlow(GoalEditorState(id = id))
    val state = mutableState.asStateFlow()
    private var keepDraft = true
    /** Emits after a reminder-enabled goal saves, so the screen can ask for notification permission. */
    val requestNotifications = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    init {
        viewModelScope.launch {
            combine(preferences.paySchedule, ledger.observeAccounts()) { schedule, accounts -> schedule to accounts }
                .collect { (schedule, accounts) -> mutableState.value = mutableState.value.copy(schedule = schedule, accounts = accounts.filter { it.currency == Currencies.DEFAULT }.associate { it.id to it.name }) }
        }
        work {
            if (id == 0L) { mutableState.value = mutableState.value.copy(loaded = true) } else {
                val goal = goals.byId(id)
                if (goal == null) { mutableEvents.emit(UiEvent.Message("Goal no longer exists.", unchanged = true)); return@work }
                val entries = goals.observeEntries().first().filter { it.goalId == id }
                val cover = goals.observeImage(id).first()
                mutableState.value = mutableState.value.copy(name = goal.name, target = amountText(goal.targetMinor), plan = goal.plan,
                    deadline = goal.deadline, perCadence = goal.perCadenceMinor?.let(::amountText).orEmpty(), cadence = goal.cadence,
                    accountId = goal.accountId, remind = goal.remind, existing = goal, existingEntries = entries, photo = cover, loaded = true)
            }
            savedState?.get<SavedState>(savedKey)?.let { mutableState.value = state.value.withSavedDraft(it) }
            if (savedState != null) viewModelScope.launch {
                state.filter { it.loaded }.collect { if (keepDraft) savedState[savedKey] = it.toSavedDraft() }
            }
        }
    }

    fun edit(transform: GoalEditorState.() -> GoalEditorState) {
        mutableState.value = state.value.transform().copy(nameError = null, targetError = null, deadlineError = null, perCadenceError = null, savedError = null)
    }

    /** [jpeg] is null when the chosen file couldn't be read as an image; the current photo stays. */
    fun photoPicked(jpeg: ByteArray?) {
        if (jpeg == null) {
            work { mutableEvents.emit(UiEvent.Message("Couldn't use that photo. Try a different image.", unchanged = true)) }
            return
        }
        mutableState.value = mutableState.value.copy(photo = jpeg, photoEdited = true)
    }

    fun removePhoto() {
        mutableState.value = mutableState.value.copy(photo = null, photoEdited = true)
    }

    /** Saves the goal, or sets an inline error on each invalid field. */
    fun save() {
        val s = state.value
        if (!s.loaded || s.saving) return
        val today = today()
        val target = parseAmountMinor(s.target)
        val per = if (s.plan == GoalPlan.BY_CONTRIBUTION) parseAmountMinor(s.perCadence) else null
        val saved = if (s.alreadySaved.isBlank()) 0L else parseFeeMinor(s.alreadySaved)
        val deadline = s.deadline
        val errors = s.copy(
            nameError = when {
                s.name.isBlank() -> "Enter a name."
                s.name.trim().length > 40 -> "Keep the name to 40 characters."
                else -> null
            },
            targetError = if (target == null) "Enter a target above zero." else null,
            deadlineError = when {
                s.plan != GoalPlan.BY_DATE -> null
                deadline == null -> "Choose a deadline."
                s.schedule != null && s.schedule.goalDays(s.cadence, today, deadline).isEmpty() -> "No paydays before this date."
                else -> null
            },
            perCadenceError = if (s.plan == GoalPlan.BY_CONTRIBUTION && per == null) "Enter an amount above zero." else null,
            savedError = if (saved == null) "Enter an amount, or leave it blank." else null,
        )
        if (listOf(errors.nameError, errors.targetError, errors.deadlineError, errors.perCadenceError, errors.savedError).any { it != null }) {
            mutableState.value = errors
            return
        }
        if (s.schedule == null) {
            work { mutableEvents.emit(UiEvent.Message("Set your pay schedule first.", unchanged = true)) }
            return
        }
        val targetMinor = target ?: return
        val savedMinor = saved ?: return
        val now = Clock.System.now()
        val goal = s.draft(targetMinor, per, today, now)
        mutableState.value = s.copy(saving = true)
        work {
            try {
                val id = if (s.existing == null) {
                    val opening = if (savedMinor > 0) listOf(GoalEntry(goalId = 0, kind = GoalEntryKind.SET_ASIDE, amountMinor = savedMinor, on = today, createdAt = now)) else emptyList()
                    goals.create(goal, opening)
                } else goals.save(goal)
                var photoSaved = true
                if (s.photoEdited) try {
                    val photo = s.photo
                    if (photo != null) goals.setImage(id, photo) else goals.clearImage(id)
                } catch (e: CancellationException) { throw e } catch (_: Exception) { photoSaved = false }
                keepDraft = false
                savedState?.remove<SavedState>(savedKey)
                if (goal.remind) requestNotifications.tryEmit(Unit)
                mutableEvents.emit(UiEvent.Navigate("goal/$id"))
                mutableEvents.emit(UiEvent.Message(if (photoSaved) "${goal.name} saved" else "${goal.name} saved, but the photo couldn't be stored"))
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }
}
