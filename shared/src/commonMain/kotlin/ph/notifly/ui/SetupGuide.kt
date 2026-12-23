@file:OptIn(ExperimentalMaterial3Api::class)

package ph.notifly.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.repository.AllowListRepository
import ph.notifly.domain.repository.BillRepository
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.GoalRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.ui.SetupStepId.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.voice

enum class SetupGroup(val title: StringResource) {
    CAPTURE(Res.string.setup_group_capture), DAILY(Res.string.setup_group_daily), PLAN(Res.string.setup_group_plan),
    PROTECT(Res.string.setup_group_protect), YOURS(Res.string.setup_group_yours), HISTORY(Res.string.setup_group_history),
}

/** Setup steps in guide order. A [checkable] step ticks from the app's real state; the others tick once read. */
enum class SetupStepId(val group: SetupGroup, val checkable: Boolean) {
    ACCESS(SetupGroup.CAPTURE, true), BACKGROUND(SetupGroup.CAPTURE, true), APPS(SetupGroup.CAPTURE, true), ACCOUNTS(SetupGroup.CAPTURE, true),
    REVIEW(SetupGroup.DAILY, false), SHARE(SetupGroup.DAILY, false), LOG(SetupGroup.DAILY, false),
    BUDGET(SetupGroup.PLAN, true), BILL(SetupGroup.PLAN, true), PAY_SCHEDULE(SetupGroup.PLAN, true), GOAL(SetupGroup.PLAN, true), DEBT(SetupGroup.PLAN, true),
    PIN(SetupGroup.PROTECT, true), BACKUP(SetupGroup.PROTECT, false),
    LOOK(SetupGroup.YOURS, false), NOTIFICATIONS(SetupGroup.YOURS, false),
    IMPORT(SetupGroup.HISTORY, false),
}

/** Stored in the read set once the person has looked around with sample data. */
internal const val SETUP_TOUR = "TOUR"

/** What the app can see of the person's own setup. Never built from demo data. */
data class SetupFacts(
    val accessOn: Boolean = false,
    val backgroundOn: Boolean = false,
    val listeningApps: Int = 0,
    /** Listening finance apps that no open account is linked to. */
    val unlinkedFinanceApps: Int = 0,
    val accounts: Int = 0,
    val budgetSet: Boolean = false,
    val bills: Int = 0,
    val payScheduleSet: Boolean = false,
    val goals: Int = 0,
    val debts: Int = 0,
    val pinSet: Boolean = false,
)

data class SetupStep(val id: SetupStepId, val done: Boolean, val skipped: Boolean)

/** Skipped steps leave the count. */
data class SetupProgress(val steps: List<SetupStep>) {
    val counted get() = steps.filterNot { it.skipped }
    val done get() = counted.count { it.done }
    val total get() = counted.size
    val next get() = counted.firstOrNull { !it.done }
    val settled get() = next == null
}

/** A step in use is done even if it was skipped earlier, so starting a feature later still ticks it. */
fun setupProgress(facts: SetupFacts, read: Set<String>, skipped: Set<String>) = SetupProgress(SetupStepId.entries.map { id ->
    val done = when (id) {
        ACCESS -> facts.accessOn
        BACKGROUND -> facts.backgroundOn
        APPS -> facts.listeningApps > 0
        ACCOUNTS -> facts.accounts > 0 && facts.unlinkedFinanceApps == 0
        BUDGET -> facts.budgetSet
        BILL -> facts.bills > 0
        PAY_SCHEDULE -> facts.payScheduleSet
        GOAL -> facts.goals > 0
        DEBT -> facts.debts > 0
        PIN -> facts.pinSet
        REVIEW, SHARE, LOG, BACKUP, LOOK, NOTIFICATIONS, IMPORT -> id.name in read
    }
    SetupStep(id, done, !done && id.name in skipped)
})

data class SetupGuideState(
    val facts: SetupFacts = SetupFacts(),
    val read: Set<String> = emptySet(),
    val skipped: Set<String> = emptySet(),
    val dismissed: Boolean = false,
    val tour: Boolean = false,
    val loaded: Boolean = false,
) {
    /** Notification access and battery exemption are platform state the activity supplies. */
    fun progress(accessOn: Boolean, backgroundOn: Boolean) = setupProgress(facts.copy(accessOn = accessOn, backgroundOn = backgroundOn), read, skipped)
}

/** Reads the person's real ledger even during a demo, so ticks, counts and skips always describe their own data. */
class SetupGuideModel(
    private val preferences: AppPreferences, ledger: LedgerRepository, apps: AllowListRepository,
    bills: BillRepository, debts: DebtRepository, goals: GoalRepository,
) : ScreenModel() {
    private val ledgerFacts = combine(ledger.observeAccounts(), apps.observeInstalled(), ledger.observeFinancialConfiguration(),
        ledger.observeCategories(), ledger.observeBudgetGroups()) { accounts, allowed, config, categories, groups ->
        val open = accounts.filterNot { it.archived }
        val listening = allowed.filter { it.listening }
        SetupFacts(
            listeningApps = listening.size,
            unlinkedFinanceApps = listening.count { app -> app.finance && open.none { app.packageName in it.linkedApps } },
            accounts = open.size,
            budgetSet = config.monthlyCapMinor != null || groups.isNotEmpty() || categories.any { !it.archived && it.budgetMinor != null },
        )
    }
    private val planFacts = combine(bills.observeBills(), debts.observeDebts(), goals.observeGoals(), preferences.paySchedule, preferences.pinSet) { b, d, g, pay, pin ->
        { facts: SetupFacts -> facts.copy(bills = b.size, debts = d.size, goals = g.size, payScheduleSet = pay != null, pinSet = pin) }
    }
    val state = combine(ledgerFacts, planFacts, preferences.setupGuideRead, preferences.setupGuideSkipped,
        combine(preferences.setupGuideDismissed, preferences.setupGuideTour, ::Pair)) { facts, plan, read, skipped, (dismissed, tour) ->
        SetupGuideState(plan(facts), read, skipped, dismissed, tour, loaded = true)
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SetupGuideState())

    fun markRead(id: SetupStepId) = work { if (id.name !in state.value.read) preferences.markSetupStepRead(id.name) }
    fun skip(id: SetupStepId, skipped: Boolean) = work { preferences.setSetupStepSkipped(id.name, skipped) }
    fun showOnHome(show: Boolean) = work { preferences.setSetupGuideDismissed(!show) }
    fun dismiss() = work {
        preferences.setSetupGuideDismissed(true)
        mutableEvents.emit(UiEvent.Message(getString(Res.string.setup_hidden_message), showText = true, onUndo = { preferences.setSetupGuideDismissed(false) }))
    }
    /** Call after demo mode is on: the flag is what later sends the person back to the guide. */
    fun startTour() = work { preferences.markSetupStepRead(SETUP_TOUR); preferences.setSetupGuideTour(true) }
    fun endTour() = work { preferences.setSetupGuideTour(false) }
    fun setPin(pin: String) = work { preferences.setPin(pin); mutableEvents.emit(UiEvent.Message(getString(Res.string.setup_pin_set))) }
}

private class SetupCopy(val title: StringResource, val reason: StringResource, val explainer: List<StringResource>, val action: StringResource?)

private fun SetupStepId.copy(): SetupCopy = with(Res.string) { when (this@copy) {
    ACCESS -> SetupCopy(setup_access_title, setup_access_reason, listOf(setup_access_explain_1, setup_access_explain_2), setup_access_action)
    BACKGROUND -> SetupCopy(setup_background_title, setup_background_reason, listOf(setup_background_explain_1, setup_background_explain_2), setup_background_action)
    APPS -> SetupCopy(setup_apps_title, setup_apps_reason, listOf(setup_apps_explain_1), setup_apps_action)
    ACCOUNTS -> SetupCopy(setup_accounts_title, setup_accounts_reason, listOf(setup_accounts_explain_1, setup_accounts_explain_2), setup_accounts_action)
    REVIEW -> SetupCopy(setup_review_title, setup_review_reason, listOf(setup_review_explain_1, setup_review_explain_2, setup_review_explain_3), setup_review_action)
    SHARE -> SetupCopy(setup_share_title, setup_share_reason, listOf(setup_share_explain_1, setup_share_explain_2), null)
    LOG -> SetupCopy(setup_log_title, setup_log_reason, listOf(setup_log_explain_1), setup_log_action)
    BUDGET -> SetupCopy(setup_budget_title, setup_budget_reason, listOf(setup_budget_explain_1), setup_budget_action)
    BILL -> SetupCopy(setup_bill_title, setup_bill_reason, listOf(setup_bill_explain_1), setup_bill_action)
    PAY_SCHEDULE -> SetupCopy(setup_pay_title, setup_pay_reason, listOf(setup_pay_explain_1), setup_pay_action)
    GOAL -> SetupCopy(setup_goal_title, setup_goal_reason, listOf(setup_goal_explain_1), setup_goal_action)
    DEBT -> SetupCopy(setup_debt_title, setup_debt_reason, listOf(setup_debt_explain_1, setup_debt_explain_2, setup_debt_explain_3), setup_debt_action)
    PIN -> SetupCopy(setup_pin_title, setup_pin_reason, listOf(setup_pin_explain_1), setup_pin_action)
    BACKUP -> SetupCopy(setup_backup_title, setup_backup_reason, listOf(setup_backup_explain_1, setup_backup_explain_2), setup_backup_action)
    LOOK -> SetupCopy(setup_look_title, setup_look_reason, listOf(setup_look_explain_1), setup_look_action)
    NOTIFICATIONS -> SetupCopy(setup_notifications_title, setup_notifications_reason, listOf(setup_notifications_explain_1), setup_notifications_action)
    IMPORT -> SetupCopy(setup_import_title, setup_import_reason, listOf(setup_import_explain_1), setup_import_action)
} }

/** Where a step's action leads in the person's own ledger; null steps act through a platform callback or a sheet. */
private fun SetupStepId.route(facts: SetupFacts): String? = when (this) {
    APPS -> "allow-list"
    ACCOUNTS -> if (facts.unlinkedFinanceApps > 0) "setup-accounts" else "accounts"
    REVIEW -> "transactions?filter=review"
    LOG -> "log"
    BUDGET -> "budgets"
    BILL -> "bill/0"
    PAY_SCHEDULE -> "pay-schedule"
    GOAL -> "goal-edit/0"
    DEBT -> "debt-edit/0"
    BACKUP -> "settings"
    LOOK -> "appearance"
    NOTIFICATIONS -> "notifications"
    IMPORT -> "import"
    ACCESS, BACKGROUND, SHARE, PIN -> null
}

/** Screens worth seeing filled with sample data. */
private val SetupStepId.demoRoute get() = when (this) {
    APPS -> "allow-list"; ACCOUNTS -> "accounts"; REVIEW -> "transactions?filter=review"; LOG -> "log"
    BUDGET -> "budgets"; BILL -> "bills"; GOAL -> "goals"; DEBT -> "debts"
    else -> null
}

/** Steps whose idea needs a few sentences before the screen makes sense. */
private val SetupStepId.explains get() = this in setOf(REVIEW, SHARE, DEBT, BACKUP)

@Composable
private fun SetupStepId.detail(facts: SetupFacts): String? {
    val (plural, count) = when (this) {
        APPS -> Res.plurals.setup_apps_allowed to facts.listeningApps
        ACCOUNTS -> if (facts.unlinkedFinanceApps > 0) Res.plurals.setup_apps_need_account to facts.unlinkedFinanceApps
            else Res.plurals.setup_accounts to facts.accounts
        BILL -> Res.plurals.setup_bills to facts.bills
        GOAL -> Res.plurals.setup_goals to facts.goals
        DEBT -> Res.plurals.setup_debts to facts.debts
        else -> return null
    }
    return if (count > 0) pluralStringResource(plural, count, count) else null
}

@Composable
internal fun setupSummary(progress: SetupProgress) =
    if (progress.settled) stringResource(Res.string.setup_all_set) else stringResource(Res.string.setup_progress, progress.done, progress.total)

/**
 * The checklist after onboarding. Outside [demo], each step shows a ring or tick from real state and opens the screen that
 * sets it up; inside a demo it only explains and shows the sample-data screen, and nothing can be skipped.
 */
@Composable
internal fun SetupGuideScreen(
    model: SetupGuideModel, state: SetupGuideState, progress: SetupProgress, demo: Boolean,
    requestPermission: () -> Unit, requestBatteryExemption: () -> Unit, startTour: () -> Unit, endTour: () -> Unit,
) {
    var sheet by rememberSaveable { mutableStateOf<SetupStepId?>(null) }
    var pinSetup by rememberSaveable { mutableStateOf(false) }
    var showSkipped by rememberSaveable { mutableStateOf(false) }
    fun go(id: SetupStepId) {
        if (!id.checkable) model.markRead(id)
        when (id) {
            ACCESS -> requestPermission()
            BACKGROUND -> requestBatteryExemption()
            PIN -> if (state.facts.pinSet) model.navigate("settings") else pinSetup = true
            else -> id.route(state.facts)?.let(model::navigate)
        }
    }
    fun open(step: SetupStep) {
        if (demo || step.id.explains) {
            if (!step.id.checkable && !demo) model.markRead(step.id)
            sheet = step.id
        } else go(step.id)
    }
    val skipped = progress.steps.filter { it.skipped }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs),
        contentPadding = PaddingValues(bottom = Space.xxl + LocalBottomNavigationClearance.current)) {
        item { if (demo) TourHeader(endTour) else ProgressHeader(progress) }
        if (!demo) item {
            if (SETUP_TOUR !in state.read && progress.done < 3) TourOffer(startTour)
            else SettingsGroup { SettingsRow(stringResource(Res.string.setup_sample_row_title), stringResource(Res.string.setup_sample_row_detail), onClick = startTour) }
        }
        SetupGroup.entries.forEach { group ->
            val steps = progress.steps.filter { it.id.group == group && (demo || !it.skipped) }
            if (steps.isNotEmpty()) {
                item(key = "group:" + group.name) { SettingsSection(stringResource(group.title)) }
                item(key = "steps:" + group.name) {
                    SettingsGroup { steps.forEach { step -> SetupStepRow(step, state.facts, demo, { open(step) }) { model.skip(step.id, it) } } }
                }
            }
        }
        if (skipped.isNotEmpty() && !demo) {
            item(key = "skipped") {
                val expanded = stringResource(if (showSkipped) Res.string.state_expanded else Res.string.state_collapsed)
                TextButton(onClick = { showSkipped = !showSkipped }, modifier = Modifier.padding(top = Space.md)
                    .semantics { stateDescription = expanded }) {
                    Text(stringResource(Res.string.setup_skipped_count, skipped.size))
                    Icon(painterResource(Res.drawable.symbol_expand_more), contentDescription = null,
                        modifier = Modifier.padding(start = Space.xs).size(18.dp).rotate(if (showSkipped) 180f else 0f))
                }
            }
            if (showSkipped) item(key = "skipped-steps") {
                SettingsGroup { skipped.forEach { step -> SetupStepRow(step, state.facts, false, { open(step) }) { model.skip(step.id, it) } } }
            }
        }
        if (!demo && state.loaded) item(key = "home") {
            TextButton(onClick = { model.showOnHome(state.dismissed) }, modifier = Modifier.padding(top = Space.md)) {
                Text(stringResource(if (state.dismissed) Res.string.setup_show_on_home else Res.string.setup_hide_from_home))
            }
        }
    }
    sheet?.let { id ->
        SetupSheet(id.copy(), if (demo) id.demoRoute?.let { Res.string.setup_show_me } else id.copy().action, onAction = { sheet = null; if (demo) id.demoRoute?.let(model::navigate) else go(id) }) { sheet = null }
    }
    if (pinSetup) PinSetupScreen(onDismiss = { pinSetup = false }) { pinSetup = false; model.setPin(it) }
}

@Composable
private fun ProgressHeader(progress: SetupProgress) {
    val fraction by animateFloatAsState(if (progress.total == 0) 1f else progress.done.toFloat() / progress.total)
    Column(Modifier.fillMaxWidth().padding(top = Space.sm, bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        if (progress.settled) {
            Text(stringResource(Res.string.setup_settled_title), style = MaterialTheme.typography.voice, modifier = Modifier.semantics { heading() })
            Text(stringResource(Res.string.setup_settled_body),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(stringResource(Res.string.setup_progress, progress.done, progress.total), style = MaterialTheme.typography.headlineSmall.tabular(),
                modifier = Modifier.semantics { heading() })
            Text(stringResource(Res.string.setup_progress_body),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(4.dp),
            color = MaterialTheme.accents.confirmed, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest, drawStopIndicator = {})
    }
}

@Composable
private fun TourOffer(startTour: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(Res.string.setup_tour_offer_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(Res.string.setup_tour_offer_body),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = startTour, modifier = Modifier.padding(top = Space.xs)) { Text(stringResource(Res.string.setup_tour_try)) }
        }
    }
}

@Composable
private fun TourHeader(endTour: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(top = Space.sm, bottom = Space.md), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(Res.string.setup_tour_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(Res.string.setup_tour_body),
                style = MaterialTheme.typography.bodyMedium)
            Button(onClick = endTour, modifier = Modifier.padding(top = Space.xs)) { Text(stringResource(Res.string.setup_tour_end)) }
        }
    }
}

@Composable
private fun SetupStepRow(step: SetupStep, facts: SetupFacts, demo: Boolean, open: () -> Unit, skip: (Boolean) -> Unit) {
    val copy = step.id.copy()
    val words = when {
        demo -> null
        step.done -> stringResource(Res.string.setup_step_done)
        step.skipped -> stringResource(Res.string.setup_step_skipped)
        else -> stringResource(Res.string.setup_step_todo)
    }
    val title = stringResource(copy.title)
    // Demo rows sit over sample data, so they never show the person's own counts.
    val reason = stringResource(copy.reason)
    val detail = if (step.done && !demo) step.id.detail(facts) ?: reason else reason
    SettingsRow(title, listOfNotNull(words, detail).joinToString(" · "), onClick = open,
        leadingContent = if (demo) null else { { Crossfade(step.done, label = "setup-step") { StatusMark(confirmed = it) } } },
        trailingContent = if (demo || step.done) null else { { SkipMenu(title, step.skipped, skip) } })
}

@Composable
private fun SkipMenu(title: String, skipped: Boolean, skip: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconTooltip(stringResource(Res.string.more_options)) {
            IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.symbol_more_vert), stringResource(Res.string.setup_more_options_for, title)) }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(if (skipped) Res.string.setup_bring_back else Res.string.setup_not_for_me)) }, onClick = { open = false; skip(!skipped) })
        }
    }
}

@Composable
private fun SetupSheet(copy: SetupCopy, action: StringResource?, onAction: () -> Unit, onDismiss: () -> Unit) {
    FoldAwareBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xxl).padding(bottom = Space.xxl),
            verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(stringResource(copy.title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            copy.explainer.forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            FlowRow(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                TextButton(onClick = onDismiss) { Text(stringResource(if (action == null) Res.string.setup_got_it else Res.string.not_now)) }
                if (action != null) Button(onClick = onAction) { Text(stringResource(action)) }
            }
        }
    }
}

/** Below the balance and review slip; hidden once every step is done or skipped, or when the person skips the guide. The card opens the guide. */
@Composable
internal fun HomeSetupCard(progress: SetupProgress, offerTour: Boolean, open: () -> Unit, skip: () -> Unit, startTour: () -> Unit) {
    val next = progress.next ?: return
    val cardState = stringResource(Res.string.setup_card_state, progress.done, progress.total)
    Card(onClick = open, modifier = Modifier.fillMaxWidth().padding(vertical = Space.xs), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(start = Space.lg, top = Space.lg, end = Space.sm, bottom = Space.sm)) {
            Row(Modifier.semantics(mergeDescendants = true) { stateDescription = cardState },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                StatusMark(confirmed = false)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.setup_finish_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.setup_card_progress, progress.done, progress.total, stringResource(next.id.copy().title)),
                        style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null, mirroredIconModifier().padding(end = Space.sm), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.End)) {
                TextButton(onClick = skip) { Text(stringResource(Res.string.setup_skip_guide)) }
                if (offerTour) TextButton(onClick = startTour) { Text(stringResource(Res.string.setup_tour_offer_title)) }
            }
        }
    }
}

/** Home's card during a demo the setup guide started: the one way back to the person's own data. The card opens the guide. */
@Composable
internal fun HomeTourCard(openGuide: () -> Unit, endTour: () -> Unit) {
    Card(onClick = openGuide, modifier = Modifier.fillMaxWidth().padding(vertical = Space.xs), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(stringResource(Res.string.setup_tour_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(Res.string.setup_tour_card_body), style = MaterialTheme.typography.bodySmall)
                }
                Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), stringResource(Res.string.setup_open_guide), mirroredIconModifier())
            }
            Button(onClick = endTour, modifier = Modifier.padding(top = Space.xs)) { Text(stringResource(Res.string.setup_tour_end)) }
        }
    }
}
