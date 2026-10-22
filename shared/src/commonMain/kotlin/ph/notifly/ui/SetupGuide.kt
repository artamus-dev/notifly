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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.painterResource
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

enum class SetupGroup(val title: String) {
    CAPTURE("Capture"), DAILY("Daily loop"), PLAN("Plan"), PROTECT("Protect"), YOURS("Make it yours"), HISTORY("Bring history"),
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
    private val ledgerFacts = combine(ledger.observeAccounts(), apps.observeAll(), ledger.observeFinancialConfiguration(),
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
        mutableEvents.emit(UiEvent.Message("Setup guide hidden. Find it in Settings.", onUndo = { preferences.setSetupGuideDismissed(false) }))
    }
    /** Call after demo mode is on: the flag is what later sends the person back to the guide. */
    fun startTour() = work { preferences.markSetupStepRead(SETUP_TOUR); preferences.setSetupGuideTour(true) }
    fun endTour() = work { preferences.setSetupGuideTour(false) }
    fun setPin(pin: String) = work { preferences.setPin(pin); mutableEvents.emit(UiEvent.Message("App PIN set.")) }
}

private class SetupCopy(val title: String, val reason: String, val explainer: List<String>, val action: String?)

private fun SetupStepId.copy(): SetupCopy = when (this) {
    ACCESS -> SetupCopy("Turn on notification access", "Lets payment alerts from your allowed apps become drafts.", listOf(
        "Android lists this under special app access. Notifly reads alerts only from the apps you allow, and only on this phone.",
        "Notification text never leaves your device. You can turn access off at any time in Android settings."), "Open access settings")
    BACKGROUND -> SetupCopy("Keep capture running", "Stops Android from pausing Notifly, so captures arrive promptly.", listOf(
        "Some phones stop background apps to save battery, which can delay captures.",
        "On Samsung phones, also remove Notifly from Sleeping apps in Battery settings; Android can't do that for you."), "Allow background use")
    APPS -> SetupCopy("Choose your apps", "Only alerts from the bank and wallet apps you pick are read.", listOf(
        "Pick the apps whose payment alerts should become drafts. Alerts from every other app are ignored."), "Choose apps")
    ACCOUNTS -> SetupCopy("Give each app an account", "Drafts land in the right balance without you picking one.", listOf(
        "An account is where money sits: a bank, a wallet, a card or cash. Link each app to the account its alerts are about.",
        "Set a starting balance and Notifly keeps an estimate from the transactions you confirm."), "Set up accounts")
    REVIEW -> SetupCopy("Review and confirm drafts", "Nothing counts toward your balance until you confirm it.", listOf(
        "Every captured alert arrives as a draft marked Needs review. It shows on the pending line, never in your confirmed balance.",
        "Check the amount, account and category, then confirm. Tap the ring on a row to confirm it in place.",
        "Money moving between two of your own accounts, like bank to wallet or paying your card, is a transfer. It isn't counted as spending."), "Open review queue")
    SHARE -> SetupCopy("Capture from a screenshot", "Share a receipt or transfer screenshot to Notifly.", listOf(
        "In your bank app or gallery, tap Share and pick Notifly. The text is read on this phone, offline.",
        "The image isn't kept. What Notifly finds becomes a draft for you to review, like any capture."), null)
    LOG -> SetupCopy("Check the notification log", "See what was captured and what couldn't be read.", listOf(
        "When an alert doesn't become a draft, the log shows why, and you can still turn it into a transaction yourself."), "Open log")
    BUDGET -> SetupCopy("Set a monthly budget", "See how much is left as you spend.", listOf(
        "Set one monthly limit, then split it across categories if you like. Only confirmed spending counts against it."), "Set a budget")
    BILL -> SetupCopy("Add a bill", "Get reminded before it's due, then match the payment.", listOf(
        "Bills are the payments that come back: rent, utilities, subscriptions. Link a payment and the bill is marked paid."), "Add a bill")
    PAY_SCHEDULE -> SetupCopy("Set your pay schedule", "Lets goals plan around your paydays.", listOf(
        "Tell Notifly when you're paid. Savings goals use it to suggest how much to set aside each payday."), "Set pay schedule")
    GOAL -> SetupCopy("Start a savings goal", "Track what you set aside for something.", listOf(
        "Pick a target and either a date or an amount per payday. Progress is what you record setting aside."), "New goal")
    DEBT -> SetupCopy("Track a debt", "Loans, installments and money owed to you.", listOf(
        "A debt goes down only through confirmed transactions you link to it, so its balance always matches your ledger.",
        "Paying a loan from your bank or wallet is an expense linked to the debt. Paying your credit card bill is a transfer.",
        "For a card installment, record the full purchase as an expense on the card, then add a debt billed to that card."), "Add a debt")
    PIN -> SetupCopy("Lock Notifly with a PIN", "Asked every time you open the app.", listOf(
        "A 6-digit PIN keeps your balances private if someone else picks up your phone. You can add biometrics after."), "Set a PIN")
    BACKUP -> SetupCopy("Back up your data", "Keep an encrypted copy you can restore later.", listOf(
        "In Settings, under Your data, choose Back up all data. The file is protected by a password you pick.",
        "Notification text and your PIN are left out. Keep the password safe: the backup can't be opened without it."), "Open Settings")
    LOOK -> SetupCopy("Pick a look", "Choose a palette, and light or dark.", listOf(
        "Ube is the default. Evergreen, Slate, Clay and your wallpaper colours are there too."), "Open Look & feel")
    NOTIFICATIONS -> SetupCopy("Choose your reminders", "Review, bill, goal and budget nudges, at a time you pick.", listOf(
        "Every reminder is off until you turn it on. Pick the ones that help and the time of day they arrive."), "Open notifications")
    IMPORT -> SetupCopy("Import past transactions", "Bring in history from a CSV file.", listOf(
        "Import a spreadsheet of older transactions and choose the account for each file. Imported rows wait for review."), "Import CSV")
}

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

/** Screens worth seeing filled with sample data. Preference screens are left out: their changes would outlive the demo. */
private val SetupStepId.demoRoute get() = when (this) {
    APPS -> "allow-list"; ACCOUNTS -> "accounts"; REVIEW -> "transactions?filter=review"; LOG -> "log"
    BUDGET -> "budgets"; BILL -> "bills"; GOAL -> "goals"; DEBT -> "debts"
    else -> null
}

/** Steps whose idea needs a few sentences before the screen makes sense. */
private val SetupStepId.explains get() = this in setOf(REVIEW, SHARE, DEBT, BACKUP)

private fun SetupStepId.detail(facts: SetupFacts): String? = when (this) {
    APPS -> facts.listeningApps.takeIf { it > 0 }?.let { if (it == 1) "1 app allowed" else "$it apps allowed" }
    ACCOUNTS -> when {
        facts.unlinkedFinanceApps == 1 -> "1 app still needs an account"
        facts.unlinkedFinanceApps > 1 -> "${facts.unlinkedFinanceApps} apps still need an account"
        facts.accounts == 1 -> "1 account"
        facts.accounts > 1 -> "${facts.accounts} accounts"
        else -> null
    }
    BILL -> facts.bills.takeIf { it > 0 }?.let { if (it == 1) "1 bill" else "$it bills" }
    GOAL -> facts.goals.takeIf { it > 0 }?.let { if (it == 1) "1 goal" else "$it goals" }
    DEBT -> facts.debts.takeIf { it > 0 }?.let { if (it == 1) "1 debt" else "$it debts" }
    else -> null
}

internal fun setupSummary(progress: SetupProgress) =
    if (progress.settled) "All set" else "${progress.done} of ${progress.total} set up"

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
    var bounds by remember { mutableStateOf(Rect.Zero) }
    val half = foldRegionOf(bounds)
    val windowWidth = LocalWindowInfo.current.containerSize.width
    LazyColumn(Modifier.fillMaxSize().onGloballyPositioned { bounds = it.boundsInWindow() }.padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.xs),
        contentPadding = PaddingValues(bottom = Space.xxl + LocalBottomNavigationClearance.current)) {
        item { if (demo) TourHeader(endTour) else ProgressHeader(progress) }
        if (!demo) item {
            if (SETUP_TOUR !in state.read && progress.done < 3) TourOffer(startTour)
            else SettingsGroup { SettingsRow("Look around with sample data", "See every feature filled in before you set it up", onClick = startTour) }
        }
        SetupGroup.entries.forEach { group ->
            val steps = progress.steps.filter { it.id.group == group && (demo || !it.skipped) }
            if (steps.isNotEmpty()) {
                item(key = "group:" + group.name) { SettingsSection(group.title) }
                item(key = "steps:" + group.name) {
                    SettingsGroup { steps.forEach { step -> SetupStepRow(step, state.facts, demo, { open(step) }) { model.skip(step.id, it) } } }
                }
            }
        }
        if (skipped.isNotEmpty() && !demo) {
            item(key = "skipped") {
                TextButton(onClick = { showSkipped = !showSkipped }, modifier = Modifier.padding(top = Space.md)
                    .semantics { stateDescription = if (showSkipped) "Expanded" else "Collapsed" }) {
                    Text("Skipped (${skipped.size})")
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
                Text(if (state.dismissed) "Show on Home" else "Hide from Home")
            }
        }
    }
    sheet?.let { id ->
        // Book posture: the sheet would centre across the hinge, so it moves over the guide's half instead.
        val placement = with(LocalDensity.current) {
            half?.let { Modifier.absoluteOffset(x = sheetShift(windowWidth, it).toDp()) to minOf(it.width.toDp(), BottomSheetDefaults.SheetMaxWidth) }
        }
        SetupSheet(id.copy(), if (demo) id.demoRoute?.let { "Show me" } else id.copy().action,
            placement?.first ?: Modifier, placement?.second ?: BottomSheetDefaults.SheetMaxWidth,
            onAction = { sheet = null; if (demo) id.demoRoute?.let(model::navigate) else go(id) }) { sheet = null }
    }
    if (pinSetup) PinSetupScreen(onDismiss = { pinSetup = false }) { pinSetup = false; model.setPin(it) }
}

@Composable
private fun ProgressHeader(progress: SetupProgress) {
    val fraction by animateFloatAsState(if (progress.total == 0) 1f else progress.done.toFloat() / progress.total)
    Column(Modifier.fillMaxWidth().padding(top = Space.sm, bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        if (progress.settled) {
            Text("Every ping, checked.", style = MaterialTheme.typography.voice, modifier = Modifier.semantics { heading() })
            Text("You're all set. Anything you skipped waits below if you change your mind.",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text("${progress.done} of ${progress.total} set up", style = MaterialTheme.typography.headlineSmall.tabular(),
                modifier = Modifier.semantics { heading() })
            Text("Each step ticks itself once Notifly sees it in use. Skip anything that isn't for you.",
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
            Text("Look around first", style = MaterialTheme.typography.titleMedium)
            Text("Open Notifly filled with sample data to see every feature at work. Your own ledger stays as it is.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FilledTonalButton(onClick = startTour, modifier = Modifier.padding(top = Space.xs)) { Text("Try with sample data") }
        }
    }
}

@Composable
private fun TourHeader(endTour: () -> Unit) {
    Surface(Modifier.fillMaxWidth().padding(top = Space.sm, bottom = Space.md), shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text("You're looking at sample data", style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text("Tap a step to see what it does. Sample accounts, bills and transactions you change here aren't kept.",
                style = MaterialTheme.typography.bodyMedium)
            Button(onClick = endTour, modifier = Modifier.padding(top = Space.xs)) { Text("Done exploring, set up mine") }
        }
    }
}

@Composable
private fun SetupStepRow(step: SetupStep, facts: SetupFacts, demo: Boolean, open: () -> Unit, skip: (Boolean) -> Unit) {
    val copy = step.id.copy()
    val words = when {
        demo -> null
        step.done -> "Done"
        step.skipped -> "Skipped"
        else -> "To do"
    }
    // Demo rows sit over sample data, so they never show the person's own counts.
    val detail = if (step.done && !demo) step.id.detail(facts) ?: copy.reason else copy.reason
    SettingsRow(copy.title, listOfNotNull(words, detail).joinToString(" · "), onClick = open,
        leadingContent = if (demo) null else { { Crossfade(step.done, label = "setup-step") { StatusMark(confirmed = it) } } },
        trailingContent = if (demo || step.done) null else { { SkipMenu(copy.title, step.skipped, skip) } })
}

@Composable
private fun SkipMenu(title: String, skipped: Boolean, skip: (Boolean) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconTooltip("More options") {
            IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.symbol_more_vert), "More options for $title") }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(if (skipped) "Bring back" else "Not for me") }, onClick = { open = false; skip(!skipped) })
        }
    }
}

@Composable
private fun SetupSheet(copy: SetupCopy, action: String?, modifier: Modifier, maxWidth: Dp, onAction: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = modifier, sheetMaxWidth = maxWidth) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xxl).padding(bottom = Space.xxl),
            verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(copy.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            copy.explainer.forEach { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            FlowRow(Modifier.fillMaxWidth().padding(top = Space.sm), horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                TextButton(onClick = onDismiss) { Text(if (action == null) "Got it" else "Not now") }
                if (action != null) Button(onClick = onAction) { Text(action) }
            }
        }
    }
}

/** Below the balance and review row; hidden once every step is done or skipped, or when the person skips the guide. The card opens the guide. */
@Composable
internal fun HomeSetupCard(progress: SetupProgress, offerTour: Boolean, open: () -> Unit, skip: () -> Unit, startTour: () -> Unit) {
    val next = progress.next ?: return
    Card(onClick = open, modifier = Modifier.fillMaxWidth().padding(vertical = Space.xs), shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(start = Space.lg, top = Space.lg, end = Space.sm, bottom = Space.sm)) {
            Row(Modifier.semantics(mergeDescendants = true) { stateDescription = "${progress.done} of ${progress.total} done" },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                StatusMark(confirmed = false)
                Column(Modifier.weight(1f)) {
                    Text("Finish setting up", style = MaterialTheme.typography.titleMedium)
                    Text("${progress.done} of ${progress.total} done · Next: ${next.id.copy().title}",
                        style = MaterialTheme.typography.bodySmall.tabular(), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null, mirroredIconModifier().padding(end = Space.sm), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(Modifier.fillMaxWidth().padding(top = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.xs, Alignment.End)) {
                TextButton(onClick = skip) { Text("Skip guide") }
                if (offerTour) TextButton(onClick = startTour) { Text("Look around first") }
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
                    Text("You're looking at sample data", style = MaterialTheme.typography.titleMedium)
                    Text("Look around, then set up your own. Sample changes aren't kept.", style = MaterialTheme.typography.bodySmall)
                }
                Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), "Open setup guide", mirroredIconModifier())
            }
            Button(onClick = endTour, modifier = Modifier.padding(top = Space.xs)) { Text("Done exploring, set up mine") }
        }
    }
}
