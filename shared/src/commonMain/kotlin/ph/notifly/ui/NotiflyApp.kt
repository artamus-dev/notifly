package ph.notifly.ui

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.DrawableResource
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.scaleOut
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.foundation.layout.*
import kotlinx.datetime.LocalDate
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldPaneScope
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.ThreePaneScaffoldDestinationItem
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.*
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapConcat
import kotlinx.coroutines.flow.runningFold
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.AccountType
import ph.notifly.domain.model.Currencies
import ph.notifly.domain.model.CardOwed
import ph.notifly.domain.model.currentStatements
import ph.notifly.domain.model.dueNeedingAttention
import ph.notifly.domain.model.duePayments
import kotlinx.datetime.TimeZone
import ph.notifly.domain.model.debtStatuses
import ph.notifly.domain.model.debtsNeedingAttention
import ph.notifly.domain.model.GoalPlan
import ph.notifly.domain.model.GoalState
import ph.notifly.domain.model.GoalStatus
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import androidx.savedstate.read
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.Appearance
import ph.notifly.data.local.PinState
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.*

internal fun <T> Flow<T>.retryOnReadFailure(): Flow<T> = retryWhen { cause, _ ->
    if (cause !is Exception || cause is CancellationException) false else { delay(1_000); true }
}

/** Authentication lives only in this process and survives Activity configuration changes. */
class AppSessionModel : ViewModel() {
    var unlocked by mutableStateOf(false)
    // Last preference values seen. They seed the first frame after recreation: NavController.saveState() drops a restored back stack
    // that a second recreation catches before NavHost sets its graph, and that happens while these are still loading.
    var appearance: Appearance? = null
    var onboarded: Boolean? = null
    var pinState: PinState? = null
}

/** Demo repositories outlive Activity recreation (theme switch, fold, resize), so confirms aren't reseeded away. */
class DemoDataModel : ViewModel() {
    class Data(val seed: Int, initialAppearance: Appearance? = null) {
        val preferences = AppPreferences.inMemory(initialAppearance)
        val captures = DemoCaptures()
        val bills = DemoBills(demoRows(kotlin.random.Random(seed)))
        val debts = DemoDebts(demoRows(kotlin.random.Random(seed)))
        val transactions = DemoTransactions(demoRows(kotlin.random.Random(seed)), bills, debts)
        val cardStatements = DemoCardStatements()
        val ledger = DemoLedger(transactions, bills, statements = cardStatements)
        val goals = DemoGoals()
        val spendable = DemoSpendable()
        val planner = DemoPlanner()
        init { transactions.planner = planner }
        val apps = DemoAllowList()
    }
    private var data: Data? = null
    fun data(seed: Int, initialAppearance: Appearance? = null): Data =
        data?.takeIf { it.seed == seed } ?: Data(seed, initialAppearance).also { data = it }
    fun clear() { data = null }
}

/** The activity's demo data while [demo] is on; the seed is saved so the same rows come back after process death. */
@Composable
internal fun rememberDemoData(demo: Boolean, initialAppearance: Appearance? = null): DemoDataModel.Data? {
    val seed = rememberSaveable { kotlin.random.Random.nextInt() }
    val model = viewModel { DemoDataModel() }
    return if (demo) model.data(seed, initialAppearance) else null
}

/**
 * Hosts themed navigation, onboarding, adaptive detail panes, and the lock and launch overlays.
 * [demo] selects the initial data mode; demo repositories and an isolated in-memory [AppPreferences] replace real data
 * while lock, onboarding, and setup-guide state stay backed by real preferences.
 * [permissionAvailable] reports notification-listener access; [notificationsAllowed] reports permission to post reminders.
 * A non-null [launchRoute] opens once the app is unlocked, or is dropped before onboarding ends; either way
 * [onLaunchRouteHandled] then reports it so the host can clear it.
 * [messages] are held while the app is locked; [onDemoChanged] reports the current data mode.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3AdaptiveNavigationSuiteApi::class, ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun NotiflyApp(
    demo: Boolean = false,
    permissionAvailable: Boolean = false,
    requestPermission: () -> Unit = {},
    batteryExempt: Boolean = false,
    requestBatteryExemption: () -> Unit = {},
    versionName: String = "",
    isDebugBuild: Boolean = false,
    crashReportingAvailable: Boolean = false,
    accurateOcr: ph.notifly.data.share.AccurateOcrModel? = null,
    biometricAvailable: Boolean = false,
    authenticateBiometric: (onSuccess: () -> Unit) -> Unit = {},
    launchAnimation: LaunchAnimationState? = null,
    startLaunchAnimation: Boolean = true,
    animationsEnabled: Boolean = true,
    onReady: () -> Unit = {},
    onLaunchComplete: () -> Unit = {},
    shouldLockOnStop: () -> Boolean = { true },
    notificationsAllowed: Boolean = true,
    requestNotifications: () -> Unit = {},
    sendTestReminder: () -> Unit = {},
    sharedLoanDraft: androidx.savedstate.SavedState? = null,
    onSharedLoanConsumed: (String) -> Unit = {},
    launchRoute: String? = null,
    onLaunchRouteHandled: (String) -> Unit = {},
    onDarkChanged: (Boolean) -> Unit = {},
    messages: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.emptyFlow(),
    onDemoChanged: (Boolean) -> Unit = {},
    onUnlockedChanged: (Boolean) -> Unit = {},
    contentOverlay: @Composable () -> Unit = {},
) {
    val realPreferences = koinInject<AppPreferences>()
    val realTransactions = koinInject<TransactionRepository>()
    val realApps = koinInject<AllowListRepository>()
    val realLedger = koinInject<LedgerRepository>()
    val realCaptures = koinInject<CaptureRepository>()
    val realBills = koinInject<BillRepository>()
    val realDebts = koinInject<DebtRepository>()
    val realGoals = koinInject<GoalRepository>()
    val realCardStatements = koinInject<CardStatementRepository>()
    val realSpendable = koinInject<SpendableRepository>()
    val realPlanner = koinInject<ph.notifly.domain.repository.PlannerRepository>()
    val catalog = koinInject<AppCatalogRepository>()
    val realRules = koinInject<ph.notifly.domain.repository.MerchantRuleRepository>()
    val realTemplates = koinInject<ph.notifly.domain.repository.NotificationTemplateRepository>()
    var demo by rememberSaveable { mutableStateOf(demo) }
    var barsDarkOverride by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(demo) { onDemoChanged(demo) }
    val demoModel = viewModel { DemoDataModel() }
    val session = viewModel { AppSessionModel() }
    val realAppearance by realPreferences.appearance.collectAsState(session.appearance)
    val demoData = rememberDemoData(demo && realAppearance != null, realAppearance)
    val preferences = demoData?.preferences ?: realPreferences
    val captures = demoData?.captures ?: realCaptures
    val transactions = demoData?.transactions ?: realTransactions
    val ledger = demoData?.ledger ?: realLedger
    val bills = demoData?.bills ?: realBills
    val debts = demoData?.debts ?: realDebts
    val goals = demoData?.goals ?: realGoals
    val cardStatements = demoData?.cardStatements ?: realCardStatements
    val spendableRepository = demoData?.spendable ?: realSpendable
    val planner = demoData?.planner ?: realPlanner
    val apps = demoData?.apps ?: realApps
    val demoRules = remember(demo) { DemoMerchantRules() }
    val rules = if (demo) demoRules else realRules
    val demoTemplates = remember(demo) { DemoNotificationTemplates() }
    val templates = if (demo) demoTemplates else realTemplates
    val koin = org.koin.compose.getKoin()
    val syncReviews = remember(koin, demo) { if (demo) null else koin.getOrNull<ph.notifly.domain.repository.SyncReviewRepository>() }
    val syncAttention by remember(syncReviews) { syncReviews?.observeAttention() ?: kotlinx.coroutines.flow.flowOf(SyncAttention()) }.collectAsState(SyncAttention())
    val allowed by apps.observeAll().collectAsState(emptyList())
    val appLabels = remember(allowed) { allowed.associate { it.packageName to it.label } }
    val unverifiedMessagingPackages = remember(allowed) { allowed.filter { it.unverifiedMessagingSource }.map { it.packageName }.toSet() }
    val categoryChoices by preferences.categoryChoices.collectAsState(emptyMap())
    val appearance by preferences.appearance.collectAsState(if (demo) realAppearance else session.appearance)
    val onboarded by realPreferences.onboardingComplete.collectAsState(session.onboarded)
    var lockRetry by remember { mutableIntStateOf(0) }
    // A fresh Flow per retry: collectAsState only restarts for a different instance, and a failed read completes the old one.
    val pinState by remember(realPreferences, lockRetry) { realPreferences.pinState.map { it } }.collectAsState(session.pinState)
    val biometricUnlock by realPreferences.biometricUnlock.collectAsState(false)
    SideEffect { if (!demo) appearance?.let { session.appearance = it }; onboarded?.let { session.onboarded = it }; pinState?.let { session.pinState = it } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (shouldLockOnStop()) session.unlocked = false }
    val wide = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    val navigation = rememberAppNavigation(demo, wide)
    val nav = navigation.controller
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route?.substringBefore('?')
    var paneId by navigation.transactionPane
    var billPane by navigation.billPane
    var settingsPane by navigation.settingsPane
    var debtPane by navigation.debtPane
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = navigation.canClosePane, onBackCompleted = navigation::closePane)
    val snackbar = remember { SnackbarHostState() }
    // Nothing shows before unlock; a PIN setting that has not loaded yet counts as locked.
    val holdMessages = pinState != PinState.None && !session.unlocked
    val scope = rememberCoroutineScope()
    val textJob = remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun showText(text: String) {
        textJob.value?.cancel()
        snackbar.currentSnackbarData?.dismiss()
        textJob.value = scope.launch { snackbar.showSnackbar(text, duration = SnackbarDuration.Short) }
    }
    // Each message replaces the one showing, so the "Reading image…" progress never delays its result.
    LaunchedEffect(messages, holdMessages) { if (!holdMessages) messages.collect(::showText) }
    val undo = viewModel { UndoStack() }
    fun undoScreen() = nav.currentBackStackEntry?.id?.let { "$demo:$it:$settingsPane" }
    LaunchedEffect(entry?.id, demo, settingsPane) { undoScreen()?.let(undo::show) }
    LaunchedEffect(holdMessages) { if (holdMessages) undo.clear() }
    val haptics = LocalHapticFeedback.current
    val buzz = remember { ConfirmBuzz() }
    fun vibrate(celebration: Boolean) = buzz.play(celebration) { haptics.performHapticFeedback(HapticFeedbackType.Confirm) }
    val handle: (UiEvent) -> Unit = { event -> when (event) {
        is UiEvent.Confirmed -> vibrate(celebration = false)
        is UiEvent.Navigate -> navigation.openFromList(event.route)
        is UiEvent.Changed -> undo.clear()
        is UiEvent.Message -> { event.undo?.let { navigation.showUndo(it.id) }
            // A save can finish after the app locks; its Undo must not wait behind the lock.
            if (event.undoable) undoScreen()?.takeUnless { holdMessages }?.let { undo.push(event, it) } else if (!event.unchanged) undo.clear()
            if (!event.undoable || event.showText) showText(event.text)
        }
    } }
    val celebrationFlow = remember(goals, debts, transactions, preferences) {
        combine(
            combine(goals.observeGoals(), goals.observeEntries(), preferences.paySchedule, localToday()) { goalList, entries, schedule, today ->
                goalList.map { GoalStatus(it, entries, schedule, today) }
            },
            combine(debts.observeDebts(), debts.observePayments(), transactions.observeAll(), localToday()) { debtList, payments, rows, today ->
                debtStatuses(debtList, payments, rows, today)
            },
        ) { goalStatuses, debtStatusList -> celebrationSnapshot(goalStatuses, debtStatusList) }
            .distinctUntilChanged()
            .retryOnReadFailure()
            .runningFold<CelebrationSnapshot, Pair<CelebrationSnapshot?, List<Celebration>>>(null to emptyList()) { (before, _), after ->
                nextCelebrationState(before, after)
            }
            .flatMapConcat { it.second.asFlow() }
    }
    val queue = remember(goals, debts) { mutableStateListOf<Celebration>() }
    LaunchedEffect(celebrationFlow) { celebrationFlow.collect { queue.add(it) } }
    val hideAmounts by preferences.hideAmounts.collectAsState(true)
    val goalStatuses by remember(goals, preferences) {
        combine(goals.observeGoals(), goals.observeEntries(), preferences.paySchedule, localToday()) { g, e, s, day ->
            g.filter { it.archivedAt == null }.map { GoalStatus(it, e, s, day) }.filter { it.state != GoalState.REACHED }
                .sortedWith(compareBy({ it.goal.plan != GoalPlan.BY_DATE }, { it.goal.deadline }, { it.goal.name }))
        }
    }.retryOnReadFailure().collectAsState(emptyList())
    val setupGuide = viewModel { SetupGuideModel(realPreferences, realLedger, realApps, realBills, realDebts, realGoals) }
    Events(setupGuide, handle)
    val guide by setupGuide.state.collectAsState()
    // Optional so hosts that never show Settings need not bind a capture source; without one, permission alone counts.
    val captureSource = remember(koin) { koin.getOrNull<ph.notifly.domain.source.TransactionSource>() }
    val captureConnection = captureSource?.connection?.collectAsState()?.value ?: "Connected"
    val setupProgress = remember(guide, permissionAvailable, captureConnection, batteryExempt) {
        guide.progress(permissionAvailable && captureConnection == "Connected", batteryExempt)
    }
    val endTour = { demoModel.clear(); demo = false }
    // No default-palette frame while the persisted theme or security state is still loading.
    val loadedAppearance = appearance ?: return
    if (onboarded == null || pinState == null) return
    CompositionLocalProvider(LocalCategoryChoices provides (if (demo) emptyMap() else categoryChoices),
        LocalUnverifiedMessagingPackages provides unverifiedMessagingPackages, LocalSyncAttention provides syncAttention,
        LocalAppSnackbar provides snackbar,
        LocalUndo provides remember(undo, transactions) { UndoControl(undo) {
            undo.viewModelScope.launch { undo.undo { transactions.upsert(it) }?.let(::showText) }
        } }, LocalSystemBarsDark provides { barsDarkOverride = it }) {
    NotiflyTheme(loadedAppearance.palette, loadedAppearance.themeMode, { dark -> onDarkChanged(barsDarkOverride ?: dark) }) {
        SideEffect { onReady() }
        val adaptiveType = NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
        val navigationSuiteType = when {
            route in topLevelRoutes -> adaptiveType
            route?.startsWith("onboarding") == true || route == "choose-apps" -> NavigationSuiteType.None
            // A rail stays put on read-only secondary screens so it can't skip an editor's discard prompt.
            adaptiveType != NavigationSuiteType.NavigationBar && route in readOnlyRoutes -> adaptiveType
            else -> NavigationSuiteType.None
        }
        val settingsPaneBodies: Map<String, @Composable (() -> Unit) -> Unit> = mapOf(
            "bug-report" to { onBack ->
                val reporter = koinInject<ph.notifly.domain.diagnostics.ErrorReporter>()
                val m = viewModel(key = "settings-pane-bug-report") { BugReportModel(reporter, createSavedStateHandle()) }
                val enabled by realPreferences.crashReporting.collectAsState(false)
                val leave = { m.finish(); onBack() }
                GuardEditor(navigation, m, { m.dirty }) { m.edit("") }
                AppDestination(stringResource(Res.string.bug_title), snackbar, onBack = leave, sticky = true, maxWidth = FormWidth) {
                    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None),
                        isBackEnabled = true, onBackCompleted = leave)
                    BugReportScreen(m, crashReportingAvailable, enabled, leave)
                }
            },
            "appearance" to { onBack ->
                val m = viewModel(key = "settings-pane-appearance-$demo") { SettingsModel(preferences, demo = demo) }; Events(m, handle)
                AppDestination("Look & feel", snackbar, onBack = onBack, maxWidth = FormWidth) {
                    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None),
                        isBackEnabled = true, onBackCompleted = onBack)
                    AppearanceScreen(m)
                }
            },
            "notifications" to { onBack ->
                val m = viewModel(key = "settings-pane-notifications-$demo") { SettingsModel(preferences, demo = demo) }; Events(m, handle)
                AppDestination("Notifications", snackbar, onBack = onBack, maxWidth = FormWidth) {
                    NotificationSettingsScreen(m, notificationsAllowed, if (demo) ({}) else requestNotifications, sendTestReminder, demo = demo)
                }
            },
            "accounts" to { onBack ->
                val m = viewModel(key = "settings-pane-accounts-$demo") { LedgerSettingsModel(ledger, apps, preferences = preferences, statements = cardStatements) }; Events(m, handle)
                AppDestination("Accounts", snackbar, onBack = onBack, maxWidth = FormWidth) { AccountsScreen(m) }
            },
            "categories" to { onBack ->
                val m = viewModel(key = "settings-pane-categories-$demo") { LedgerSettingsModel(ledger, apps, preferences = preferences, statements = cardStatements) }; Events(m, handle)
                AppDestination("Categories", snackbar, onBack = onBack, maxWidth = FormWidth) { CategoriesScreen(m) }
            },
            "tags" to { onBack ->
                val m = viewModel(key = "settings-pane-tags-$demo") { TagsModel(transactions) }; Events(m, handle)
                AppDestination("Tags", snackbar, onBack = onBack, maxWidth = FormWidth) { TagsScreen(m) }
            },
            "merchant-rules" to { onBack ->
                val m = viewModel(key = "settings-pane-merchant-rules-$demo") { MerchantRulesModel(rules, ledger, transactions) }; Events(m, handle)
                AppDestination("Merchant rules", snackbar, onBack = onBack, maxWidth = FormWidth) { MerchantRulesScreen(m, appLabels) }
            },
            "notification-templates" to { onBack ->
                val m = viewModel(key = "settings-pane-notification-templates-$demo") { NotificationTemplatesModel(templates) }; Events(m, handle)
                AppDestination("Notification templates", snackbar, onBack = onBack, maxWidth = FormWidth) { NotificationTemplatesScreen(m, allowed) }
            },
            "budgets" to { onBack ->
                val m = viewModel(key = "settings-pane-budgets-$demo") { BudgetsModel(ledger, createSavedStateHandle(), transactions, debts, preferences) }; Events(m, handle)
                GuardEditor(navigation, m, { m.hasDrafts }, m::discardDrafts)
                AppDestination("Budgets", snackbar, onBack = { m.discardDrafts(); onBack() }, sticky = true, maxWidth = FormWidth) { BudgetsScreen(m) }
            },
            "pay-schedule" to { onBack ->
                val m = viewModel(key = "settings-pane-pay-schedule-$demo") { PayScheduleModel(preferences, ledger, transactions, debts) }; Events(m, handle)
                GuardEditor(navigation, m, { m.dirty }, m::discardDraft)
                AppDestination("Pay schedule", snackbar, onBack = onBack, sticky = true, maxWidth = FormWidth) { PayScheduleScreen(m) }
            },
            "account-review" to { onBack ->
                val m = viewModel(key = "settings-pane-account-review-$demo") { LedgerSettingsModel(ledger, apps, transactions, preferences, captures = captures) }; Events(m, handle)
                AppDestination(stringResource(Res.string.review_assign_accounts), snackbar, onBack = onBack, maxWidth = FormWidth) { AccountReviewScreen(m, appLabels) }
            },
            "allow-list" to { onBack ->
                val m = viewModel(key = "settings-pane-allow-list-$demo") { AllowListModel(apps, catalog, ledger = ledger, categoryPreferences = if (demo) null else preferences) }; Events(m, handle)
                AppDestination("Allowed apps", snackbar, onBack = onBack, maxWidth = FormWidth) { AllowListScreen(m) }
            },
            "finance-apps" to { onBack ->
                val m = viewModel(key = "settings-pane-finance-apps-$demo") { AllowListModel(apps, catalog, finance = true, ledger = ledger, categoryPreferences = if (demo) null else preferences) }; Events(m, handle)
                AppDestination("Finance apps", snackbar, onBack = onBack, maxWidth = FormWidth) { AllowListScreen(m) }
            },
            "log" to { onBack ->
                val m = viewModel(key = "settings-pane-log-$demo") { LogModel(captures, preferences) }; Events(m, handle)
                val logWide = route == "log" && wide
                AppDestination("Notification log", snackbar, onBack = onBack, maxWidth = if (logWide) Dp.Infinity else FormWidth) {
                    LogScreen(m, appLabels, isDebugBuild, twoPane = logWide, demo = demo, onMessage = { handle(UiEvent.Message(it)) })
                }
            },
            "capture-health" to { onBack ->
                val log by captures.observeLog().collectAsState(emptyList())
                val source = koinInject<ph.notifly.domain.source.TransactionSource>()
                val connection by source.connection.collectAsState()
                var now by remember { mutableStateOf(kotlin.time.Clock.System.now()) }
                LaunchedEffect(log) { now = kotlin.time.Clock.System.now() }
                val checks = remember(permissionAvailable, connection, batteryExempt, notificationsAllowed, allowed, log, now) {
                    ph.notifly.domain.model.captureHealthChecks(permissionAvailable, connection, batteryExempt, notificationsAllowed,
                        allowed.count { it.listening }, log.maxOfOrNull { it.capturedAt }, now)
                }
                AppDestination("Capture health", snackbar, onBack = onBack, maxWidth = FormWidth) {
                    CaptureHealthScreen(checks, requestPermission, requestBatteryExemption, openAllowedApps = { navigation.navigate("allow-list") })
                }
            },
            "licenses" to { onBack ->
                AppDestination("Open source licenses", snackbar, onBack = onBack, maxWidth = FormWidth) { LicensesScreen() }
            },
        )
        var navBounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
        val destinations: @Composable (Modifier) -> Unit = { navModifier ->
            NavHost(
                nav, startDestination = if (onboarded == true || demo) "home" else "onboarding/0",
                modifier = navModifier.onGloballyPositioned { navBounds = it.boundsInWindow() },
                // Back peels the current screen away over the previous one; predictive Back scrubs the same spec.
                popEnterTransition = { EnterTransition.None },
                popExitTransition = {
                    if (!animationsEnabled) ExitTransition.None
                    else scaleOut(tween(300, easing = FastOutSlowInEasing), targetScale = 0.9f) + fadeOut(tween(120, delayMillis = 180))
                },
            ) {
                // One route per page, so system and predictive Back step back through the flow.
                composable("onboarding/{page}", arguments = listOf(navArgument("page") { type = NavType.IntType })) {
                    val m = viewModel { OnboardingModel(realPreferences) }; Events(m, handle)
                    FoldableRegion(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = FormWidth).fillMaxSize()) {
                            OnboardingScreen(m, it.arguments?.read { getInt("page") } ?: 0, requestPermission, permissionAvailable, batteryExempt, requestBatteryExemption)
                        }
                    }
                }
                composable("home") { val m = viewModel { HomeModel(transactions, apps, preferences, ledger, bills, debts = debts, statements = cardStatements) }; Events(m, handle)
                    val goalActions = viewModel { GoalsModel(goals, ledger, preferences) }; Events(goalActions, handle)
                    val plannerActions = viewModel { PlannerModel(planner, transactions, ledger, preferences, debts) }; Events(plannerActions, handle)
                    val spendableModel = spendableModelFor(bills, transactions, ledger, preferences, debts, cardStatements, goals, spendableRepository)
                    val homeBills = spendableBillsModel(bills, transactions, ledger, preferences, debts, cardStatements, goals); Events(homeBills, handle)
                    val reviewModel = viewModel { TransactionsModel(transactions, ledger, bills, TransactionFilters(needsReview = true), debts,
                        preferences = if (demo) null else preferences) }; Events(reviewModel, handle)
                    HomeScreen(m, appLabels, snackbar, demo,
                    allowed.filter { it.listening }.map { it.label }, permissionAvailable, requestPermission,
                    settled = transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible, goals = goalStatuses, animated = animationsEnabled,
                    setupCard = when {
                        demo && guide.tour -> { { HomeTourCard({ navigation.navigate("setup-guide") }, endTour) } }
                        !demo && guide.loaded && !guide.dismissed && !setupProgress.settled -> { {
                            HomeSetupCard(setupProgress, SETUP_TOUR !in guide.read && setupProgress.done < 3, open = { navigation.navigate("setup-guide") },
                                skip = setupGuide::dismiss, startTour = { demo = true; setupGuide.startTour() })
                        } }
                        else -> null
                    }, goalsModel = goalActions, planner = plannerActions,
                    spendableCard = { val s by spendableModel.state.collectAsState(); val read by spendableModel.readState.collectAsState(); Events(spendableModel, handle)
                        SpendableCard(s, stale = read.failed, retry = spendableModel::retryRead) { navigation.navigate("spendable") } },
                    reviewModel = reviewModel, billsModel = homeBills) }
                composable("spendable") {
                    val sm = spendableModelFor(bills, transactions, ledger, preferences, debts, cardStatements, goals, spendableRepository)
                    Events(sm, handle)
                    AppDestination("Spendable estimate", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("home") }, maxWidth = FormWidth) {
                        SpendableScreen(sm) { navigation.navigate("pay-schedule") }
                    }
                }
                composable("setup-guide") {
                    AppDestination(stringResource(Res.string.setup_guide_title), snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("home") }, maxWidth = FormWidth) {
                        SetupGuideScreen(setupGuide, guide, setupProgress, demo, requestPermission, requestBatteryExemption,
                            startTour = { demo = true; setupGuide.startTour() }, endTour = endTour)
                    }
                }
                composable("insights?start={start}&end={end}", arguments = listOf(
                    navArgument("start") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("end") { type = NavType.StringType; nullable = true; defaultValue = null })) { entry ->
                    val start = entry.arguments?.read { getStringOrNull("start") }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val end = entry.arguments?.read { getStringOrNull("end") }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val m = viewModel { InsightsModel(transactions, preferences, ledger, debts) }; Events(m, handle)
                    LaunchedEffect(start, end) { if (start != null && end != null && start <= end) m.select(InsightRange.Custom(start, end)) }
                    AppDestination("Stats", snackbar, actions = { SettingsAction() }, topLevel = true, subtitle = if (demo) "Demo" else null) { InsightsScreen(m, appLabels) } }
                composable("weekly-summary?week={week}", arguments = listOf(
                    navArgument("week") { type = NavType.StringType; nullable = true; defaultValue = null })) { entry ->
                    val week = entry.arguments?.read { getStringOrNull("week") }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    val records = if (demo) null else koinInject<ph.notifly.domain.repository.ReconciliationRepository>()
                    val m = viewModel(key = "weekly-summary-$week") { WeeklySummaryModel(transactions, preferences, ledger, debts, records, week) }; Events(m, handle)
                    AppDestination("Weekly summary", snackbar, maxWidth = FormWidth, onBack = { if (!nav.popBackStack()) navigation.navigate("insights") }) {
                        WeeklySummaryScreen(m)
                    }
                }
                composable("insights/category/{id}?start={start}&end={end}&prev={prev}&cur={cur}", arguments = listOf(
                    navArgument("cur") { type = NavType.StringType; defaultValue = Currencies.DEFAULT },
                    navArgument("id") { type = NavType.LongType },
                    navArgument("start") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("end") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("prev") { type = NavType.IntType; defaultValue = -1 })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val from = it.arguments?.read { getInt("start") } ?: -1
                    val to = it.arguments?.read { getInt("end") } ?: -1
                    val prev = it.arguments?.read { getInt("prev") } ?: -1
                    val cur = it.arguments?.read { getString("cur") }?.takeIf(Currencies::isSupported) ?: Currencies.DEFAULT
                    val m = viewModel(key = "insights-category-$id-$cur") {
                        CategoryBreakdownModel(transactions, preferences, ledger, debts, id,
                            from.takeIf { d -> d >= 0 }?.let(LocalDate::fromEpochDays), to.takeIf { d -> d >= 0 }?.let(LocalDate::fromEpochDays),
                            prev.takeIf { d -> d >= 0 }?.let(LocalDate::fromEpochDays), cur)
                    }; Events(m, handle)
                    AppDestination("Breakdown", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("insights") }, maxWidth = FormWidth) { CategoryBreakdownScreen(m) }
                }
                composable("insights/fees?start={start}&end={end}&cur={cur}", arguments = listOf(
                    navArgument("cur") { type = NavType.StringType; defaultValue = Currencies.DEFAULT },
                    navArgument("start") { type = NavType.IntType; defaultValue = -1 },
                    navArgument("end") { type = NavType.IntType; defaultValue = -1 })) {
                    val from = it.arguments?.read { getInt("start") } ?: -1
                    val to = it.arguments?.read { getInt("end") } ?: -1
                    val cur = it.arguments?.read { getString("cur") }?.takeIf(Currencies::isSupported) ?: Currencies.DEFAULT
                    val m = viewModel(key = "insights-fees-$cur") {
                        FeeInsightsModel(transactions, preferences, ledger, debts, from.takeIf { d -> d >= 0 }?.let(LocalDate::fromEpochDays),
                            to.takeIf { d -> d >= 0 }?.let(LocalDate::fromEpochDays), cur)
                    }; Events(m, handle)
                    AppDestination("Fees and borrowing costs", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("insights") }, maxWidth = FormWidth) {
                        FeeInsightsScreen(m, appLabels)
                    }
                }
                composable("year/{year}", arguments = listOf(navArgument("year") { type = NavType.IntType })) {
                    val year = it.arguments?.read { getInt("year") } ?: 0
                    val m = viewModel(key = "year-$year") { YearModel(transactions, preferences, debts, year, ledger, goals) }; Events(m, handle)
                    YearReviewScreen(m, animationsEnabled, onBudgets = { navigation.navigate("budgets") }) { if (!nav.popBackStack()) navigation.navigate("insights") }
                }
                composable("debts") { val m = viewModel { DebtsModel(debts, transactions, ledger, preferences) }; Events(m, handle)
                    val listHolder = rememberSaveableStateHolder()
                    val s by m.state.collectAsState()
                    // Keep pane composition stable across widths; compact windows show the selected pane.
                    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                    ListDetailPaneScaffold(directive,
                        calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
                            ThreePaneScaffoldDestinationItem(if (debtPane == null) ListDetailPaneScaffoldRole.List else ListDetailPaneScaffoldRole.Detail, debtPane)),
                        listPane = { TouchSafePane { listHolder.SaveableStateProvider("list") { DebtsScreen(m, if (debtPane == null) snackbar else null, demo, animationsEnabled) } } },
                        detailPane = { TouchSafePane {
                            val selectedDebt = debtPane
                            if (selectedDebt != null) key(selectedDebt) {
                                val status = s.statuses.find { it.debt.id == selectedDebt }
                                AppDestination(status?.debt?.name ?: "Debt", snackbar, onBack = { debtPane = null }, maxWidth = FormWidth,
                                    actions = { status?.let { DebtDetailActions(m, it) } }) { DebtDetailScreen(m, s, selectedDebt, animationsEnabled) }
                            }
                            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Select a debt", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } }) }
                composable("debt/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { DebtsModel(debts, transactions, ledger, preferences) }; Events(m, handle)
                    val s by m.state.collectAsState()
                    val status = s.statuses.find { row -> row.debt.id == id }
                    AppDestination(status?.debt?.name ?: "Debt", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("debts") }, maxWidth = FormWidth,
                        actions = { status?.let { DebtDetailActions(m, it) } }) { DebtDetailScreen(m, s, id, animationsEnabled) } }
                composable("debt-payoff") {
                    val m = viewModel { DebtsModel(debts, transactions, ledger, preferences) }; Events(m, handle)
                    AppDestination("Compare payoff", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("debts") }, maxWidth = FormWidth) { DebtPayoffScreen(m) } }
                composable("debt-review/{token}", arguments = listOf(navArgument("token") { type = NavType.StringType })) {
                    val token = it.arguments?.read { getString("token") }.orEmpty()
                    val draft = sharedLoanDraft?.takeIf { value -> value.read { getStringOrNull("loanToken") } == token }
                    val m = viewModel(key = "loan-review-$token") { DebtEditorModel(debts, transactions, 0, savedState = createSavedStateHandle(), initialDraft = draft, ledger = ledger) }; Events(m, handle)
                    val state by m.state.collectAsState()
                    LaunchedEffect(state.ready) { if (state.ready) onSharedLoanConsumed(token) }
                    AppDestination("Review loan", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("debts") }) { DebtEditorScreen(m) }
                }
                composable("debt-edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { DebtEditorModel(debts, transactions, id, savedState = createSavedStateHandle(), ledger = ledger) }; Events(m, handle)
                    AppDestination(if (id == 0L) "New debt" else "Edit debt", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("debts") }) { DebtEditorScreen(m) } }
                composable("goals") { val m = viewModel { GoalsModel(goals, ledger, preferences) }; Events(m, handle)
                    GoalsScreen(m, animationsEnabled) }
                composable("goal/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { GoalsModel(goals, ledger, preferences) }; Events(m, handle)
                    val s by m.state.collectAsState()
                    val status = s.status(id)
                    AppDestination(status?.goal?.name ?: "Goal", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("goals") }, maxWidth = FormWidth,
                        actions = { status?.let { GoalDetailActions(m, it) } }) { GoalDetailScreen(m, s, id, animationsEnabled) } }
                composable("goal-edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { GoalEditorModel(goals, ledger, preferences, id, savedState = createSavedStateHandle()) }; Events(m, handle)
                    LaunchedEffect(m) { m.requestNotifications.collect {
                        scope.launch { preferences.setGoalReminders(true) }
                        if (!demo && !notificationsAllowed) requestNotifications()
                    } }
                    AppDestination(if (id == 0L) "New goal" else "Edit goal", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("goals") }) { GoalEditorScreen(m) } }
                composable("planner?tab={tab}", arguments = listOf(navArgument("tab") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val tab = if (it.arguments?.read { getStringOrNull("tab") } == "notes") PlannerTab.NOTES else PlannerTab.TODOS
                    val m = viewModel { PlannerModel(planner, transactions, ledger, preferences, debts) }; Events(m, handle)
                    AppDestination("Missions & notes", snackbar, onBack = { if (!nav.popBackStack()) navigation.navigate("home") }, maxWidth = FormWidth) {
                        PlannerScreen(m, tab, animationsEnabled)
                    } }
                composable("todo/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { PlannerModel(planner, transactions, ledger, preferences, debts) }; Events(m, handle)
                    AppDestination("Mission", snackbar, maxWidth = FormWidth,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("planner") }) { TodoDetailScreen(m, id, appLabels) } }
                composable("todo-edit/{id}?period={period}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                    navArgument("period") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val period = it.arguments?.read { getStringOrNull("period") }?.let { name -> ph.notifly.domain.model.TodoPeriod.entries.firstOrNull { p -> p.name == name } }
                        ?: ph.notifly.domain.model.TodoPeriod.DAILY
                    val m = viewModel { TodoEditorModel(planner, ledger, id, period, savedState = createSavedStateHandle()) }; Events(m, handle)
                    AppDestination(if (id == 0L) "New mission" else "Edit mission", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("planner") }) { TodoEditorScreen(m) } }
                composable("note-edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { NoteEditorModel(planner, id, savedState = createSavedStateHandle()) }; Events(m, handle)
                    AppDestination(if (id == 0L) "New note" else "Edit note", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("planner?tab=notes") }) { NoteEditorScreen(m) } }
                composable("pay-debt/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { EditorModel(transactions, 0L, captures, ledger = ledger, apps = apps, debts = debts, planner = planner, payingDebtId = id, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules) }; Events(m, handle)
                    EditorDestination("Record payment", snackbar, m, appLabels) { if (!nav.popBackStack()) navigation.navigate("debts") } }
                composable("pay-card/{id}?amount={amount}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                    navArgument("amount") { type = NavType.LongType; defaultValue = -1L })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val amount = it.arguments?.read { getLong("amount") } ?: -1L
                    val m = viewModel { EditorModel(transactions, 0L, captures, ledger = ledger, apps = apps, debts = debts, planner = planner, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules, payingCardId = id, payingCardAmountMinor = amount.takeIf { it > 0 }) }; Events(m, handle)
                    EditorDestination("Pay card", snackbar, m, appLabels) { if (!nav.popBackStack()) navigation.navigate("bills") } }
                composable("sync-review") {
                    if (syncReviews == null) LaunchedEffect(Unit) { if (!nav.popBackStack()) navigation.navigate("home") }
                    else { val m = viewModel { SyncReviewModel(syncReviews, ledger, preferences, koin.getOrNull()) }; Events(m, handle)
                        AppDestination(stringResource(Res.string.sync_review_title), snackbar, maxWidth = FormWidth,
                            onBack = { if (!nav.popBackStack()) navigation.navigate("home") }) { SyncReviewScreen(m) } } }
                composable("bill-review") {
                    val m = viewModel { BillsModel(bills, transactions, ledger, preferences, debts, statements = cardStatements, goals = goals, captures = captures) }; Events(m, handle)
                    AppDestination(stringResource(Res.string.bills_review_title), snackbar, maxWidth = FormWidth,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("home") }) { BillReviewScreen(m, appLabels) } }
                composable("bills") { val m = viewModel { BillsModel(bills, transactions, ledger, preferences, debts, statements = cardStatements, goals = goals) }; Events(m, handle)
                    val editors = viewModel(key = "bill-editors") { PaneEditors(createSavedStateHandle()) }
                    val listHolder = rememberSaveableStateHolder()
                    val paneEditor: @Composable (String) -> Unit = { args -> key(args) {
                        val id = args.substringBefore('?').removePrefix("bill/").toLongOrNull() ?: 0L
                        val due = args.substringAfter("?due=", "").takeIf { it.isNotEmpty() }
                            ?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
                        val editor = viewModel(viewModelStoreOwner = editors.owner(args)) { BillEditorModel(bills, ledger, id, due, savedState = editors.saved, savedKey = args, captures = captures, categoryPreferences = if (demo) null else preferences, transactions = transactions, debts = debts) }
                        Events(editor) { if (it is UiEvent.Navigate) navigation.open(it.route) else handle(it) }
                        // Closing the pane releases the editor and its saved draft.
                        GuardEditor(navigation, editor, { editor.state.value.dirty }) { billPane = null }
                        // Released once this pane is gone and no longer selected; a one/two-pane switch disposes it too but keeps it.
                        DisposableEffect(args) { onDispose { if (billPane != args) editors.release(args) } }
                        val detected = editor.state.collectAsState().value.reviewing
                        AppDestination(if (detected) "Review bill" else if (id == 0L) "Add bill" else "Edit bill", snackbar,
                            maxWidth = FormWidth, sticky = true, onBack = { billPane = null }) { BillEditorScreen(editor, appLabels) }
                    } }
                    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                    ListDetailPaneScaffold(directive,
                        calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
                            ThreePaneScaffoldDestinationItem(if (billPane == null) ListDetailPaneScaffoldRole.List else ListDetailPaneScaffoldRole.Detail, billPane)),
                        listPane = { TouchSafePane { listHolder.SaveableStateProvider("list") { BillsScreen(m, appLabels, if (billPane == null) snackbar else null, demo, notificationsAllowed, if (demo) ({}) else requestNotifications) } } },
                        detailPane = { TouchSafePane {
                            val selectedBill = billPane
                            if (selectedBill != null) paneEditor(selectedBill) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Select a bill", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } }) }
                composable("bill/{id}?due={due}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                    navArgument("due") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val due = it.arguments?.read { if (contains("due")) getStringOrNull("due") else null }?.let { d -> runCatching { kotlinx.datetime.LocalDate.parse(d) }.getOrNull() }
                    val m = viewModel { BillEditorModel(bills, ledger, id, due, savedState = createSavedStateHandle(), captures = captures, categoryPreferences = if (demo) null else preferences, transactions = transactions, debts = debts) }; Events(m, handle)
                    val detected = m.state.collectAsState().value.reviewing
                    AppDestination(if (detected) "Review bill" else if (id == 0L) "Add bill" else "Edit bill", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigation.navigate("bills") }) { BillEditorScreen(m, appLabels) } }
                composable("pay-bill/{id}?due={due}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                    navArgument("due") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val due = it.arguments?.read { if (contains("due")) getStringOrNull("due") else null }?.let { date -> runCatching { kotlinx.datetime.LocalDate.parse(date) }.getOrNull() }
                    val m = viewModel { EditorModel(transactions, 0L, captures, ledger = ledger, apps = apps, bills = bills, billId = id, billDueOn = due, debts = debts, planner = planner, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules) }; Events(m, handle)
                    EditorDestination("Record payment", snackbar, m, appLabels) { if (!nav.popBackStack()) navigation.navigate("bills") } }
                composable("transactions?filter={filter}", arguments = listOf(navArgument("filter") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val filter = ledgerLinkFilters(it.arguments?.read { if (contains("filter")) getStringOrNull("filter") else null })
                    val m = viewModel { TransactionsModel(transactions, ledger, bills, filter, debts, preferences = if (demo) null else preferences, planner = planner, savedState = createSavedStateHandle()) }; Events(m, handle)
                    val editors = viewModel(key = "transaction-editors") { PaneEditors(createSavedStateHandle()) }
                    // Discarding while another screen covered this list could not release the pane's editor.
                    LaunchedEffect(editors) { if (paneId == null) editors.releaseAll("pane-") }
                    // One composition and provider key across widths preserve scroll, selection and search.
                    val listHolder = rememberSaveableStateHolder()
                    val paneEditor: @Composable (Long) -> Unit = { id -> key(id) {
                        val em = viewModel(viewModelStoreOwner = editors.owner("pane-$id")) { EditorModel(transactions, id, captures, ledger = ledger, apps = apps, bills = bills, debts = debts, planner = planner, savedState = editors.saved, savedKey = "pane-$id", categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules) }
                        Events(em) { if (it is UiEvent.Navigate) navigation.open(it.route) else handle(it) }
                        val form = em.state.collectAsState().value
                        SideEffect { if (form.loaded) navigation.paneDirty.value = form.dirty }
                        DisposableEffect(id) { onDispose { if (paneId != id) { navigation.paneDirty.value = false; editors.release("pane-$id") } } }
                        EditorDestination(if (id == 0L) "Add transaction" else "Edit transaction", snackbar, em, appLabels, paneBack = true,
                            addOther = if (id == 0L) navigation::replaceAdd else null) { paneId = null }
                    } }
                    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                    ListDetailPaneScaffold(directive,
                        calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
                            ThreePaneScaffoldDestinationItem(if (paneId == null) ListDetailPaneScaffoldRole.List else ListDetailPaneScaffoldRole.Detail, paneId)),
                        listPane = { TouchSafePane { listHolder.SaveableStateProvider("list") { TransactionsScreen(m, appLabels, if (paneId == null) snackbar else null, demo,
                            registerNavigationGuard = { navigation.beforeNavigate = it }) } } },
                        detailPane = { TouchSafePane {
                            paneId?.let { paneEditor(it) } ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Select a transaction", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        } })
                }
                composable("settings") { val m = viewModel(key = "settings-$demo") { SettingsModel(preferences, accurateOcr, demo = demo) }; Events(m, handle)
                    // Drafts live in the retained model, so any way of leaving Budgets (system Back included) must discard them.
                    val budgets = viewModel(key = "settings-pane-budgets-$demo") { BudgetsModel(ledger, createSavedStateHandle(), transactions, debts, preferences) }
                    LaunchedEffect(settingsPane) { if (settingsPane != "budgets") budgets.discardDrafts() }
                    val leave = { if (!nav.popBackStack()) navigation.navigate("home") }
                    val listHolder = rememberSaveableStateHolder()
                    val settingsList: @Composable () -> Unit = {
                        SettingsScreen(m, permissionAvailable, requestPermission, versionName, isDebugBuild, biometricAvailable, authenticateBiometric,
                            crashReportingAvailable = crashReportingAvailable, ledger = ledger, demo = demo, onDemo = { if (!it) demoModel.clear(); demo = it }, transactions = transactions, allowDataTransfer = !demo, notificationsAllowed = notificationsAllowed, requestNotifications = if (demo) ({}) else requestNotifications,
                            onDataMessage = { snackbar.showSnackbar(it) }, setupSummary = if (guide.loaded) setupSummary(setupProgress) else null,
                            onEditSyncTransaction = { id -> navigation.navigate("edit/$id?editing=true") })
                    }
                    val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                    ListDetailPaneScaffold(directive,
                        calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(),
                            ThreePaneScaffoldDestinationItem(if (settingsPane == null) ListDetailPaneScaffoldRole.List else ListDetailPaneScaffoldRole.Detail, settingsPane)),
                        listPane = { TouchSafePane { listHolder.SaveableStateProvider("list") { AppDestination("Settings", if (settingsPane == null) snackbar else null, onBack = leave, maxWidth = FormWidth, content = settingsList) } } },
                        detailPane = { TouchSafePane {
                            val selectedSetting = settingsPane
                            if (selectedSetting == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("Choose a setting", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else settingsPaneBodies[selectedSetting]?.invoke { settingsPane = null }
                        } }) }
                composable("appearance") { settingsPaneBodies.getValue("appearance").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("notifications") { settingsPaneBodies.getValue("notifications").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("bug-report") { settingsPaneBodies.getValue("bug-report").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("budgets") { settingsPaneBodies.getValue("budgets").invoke { if (!nav.popBackStack()) navigation.navigate("home") } }
                composable("pay-schedule") { settingsPaneBodies.getValue("pay-schedule").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("allow-list") { settingsPaneBodies.getValue("allow-list").invoke { if (!nav.popBackStack()) navigation.navigate("home") } }
                composable("choose-apps") { val m = viewModel { AllowListModel(apps, catalog, ledger = ledger, categoryPreferences = if (demo) null else preferences) }; Events(m, handle)
                    val finish = viewModel { OnboardingModel(realPreferences) }; Events(finish, handle)
                    val setup = viewModel(key = "choose-apps-setup") { AccountSetupModel(catalog, ledger, apps, null) }
                    val setupState by setup.state.collectAsState()
                    FoldableRegion(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = FormWidth).fillMaxSize()) {
                            AllowListScreen(m, onFinish = { if (setupState.pending) navigation.navigate("setup-accounts?onboarding=true") else finish.finish() })
                        }
                    } }
                composable("setup-accounts?apps={apps}&onboarding={onboarding}", arguments = listOf(
                    navArgument("apps") { type = NavType.StringType; nullable = true; defaultValue = null },
                    navArgument("onboarding") { type = NavType.BoolType; defaultValue = false })) { entry ->
                    val targets = entry.arguments?.read { if (contains("apps")) getStringOrNull("apps") else null }?.split(',')?.toSet()
                    val onboarding = entry.arguments?.read { getBoolean("onboarding") } ?: false
                    val m = viewModel { AccountSetupModel(catalog, ledger, apps, targets, createSavedStateHandle()) }; Events(m, handle)
                    val finish = viewModel { OnboardingModel(realPreferences) }; Events(finish, handle)
                    val done: () -> Unit = { if (onboarding) finish.finish() else if (!nav.popBackStack()) navigation.navigate("home") }
                    if (onboarding) FoldableRegion(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.widthIn(max = FormWidth).fillMaxSize()) { AccountSetupScreen(m, done) }
                    } else AppDestination("Set up accounts", snackbar, onBack = done, maxWidth = FormWidth, sticky = true) { AccountSetupScreen(m, done) } }
                composable("finance-apps") { settingsPaneBodies.getValue("finance-apps").invoke { if (!nav.popBackStack()) navigation.navigate("home") } }
                composable("duplicate/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { EditorModel(transactions, 0, ledger = ledger, apps = apps, debts = debts, planner = planner,
                        duplicateId = id, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules) }; Events(m, handle)
                    EditorDestination("Duplicate transaction", snackbar, m, appLabels) { if (!nav.popBackStack()) navigation.navigate("transactions") }
                }
                composable("edit/{id}?editing={editing}", arguments = listOf(
                    navArgument("id") { type = NavType.LongType },
                    navArgument("editing") { type = NavType.BoolType; defaultValue = false },
                )) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val editing = it.arguments?.read { getBoolean("editing") } ?: false
                    val m = viewModel { EditorModel(transactions, id, captures, ledger = ledger, apps = apps, bills = bills, debts = debts, planner = planner, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules, startInEditMode = editing) }; Events(m, handle)
                    EditorDestination(if (id == 0L) "Add transaction" else "Edit transaction", snackbar, m, appLabels,
                        addOther = if (id == 0L) navigation::replaceAdd else null) { if (!nav.popBackStack()) navigation.navigate("home") }
                }
                composable("import") {
                    val m = viewModel { TransactionImportModel(transactions, ledger) }
                    ImportDestination(m, snackbar, demo, onReview = { navigation.navigate("transactions") }) {
                        if (!nav.popBackStack()) navigation.navigate("settings")
                    }
                }
                composable("report") {
                    val m = viewModel { MonthlyReportModel(transactions, ledger, preferences, debts) }; Events(m, handle)
                    AppDestination("Monthly report", snackbar, maxWidth = FormWidth, onBack = { if (!nav.popBackStack()) navigation.navigate("settings") }) {
                        MonthlyReportScreen(m, demo)
                    }
                }
                composable("accounts") { settingsPaneBodies.getValue("accounts").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("account/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { LedgerSettingsModel(ledger, apps, transactions, preferences, cardStatements, debts, goals, rules) }; Events(m, handle)
                    AppDestination("Account details", snackbar, maxWidth = FormWidth, sticky = true, onBack = { nav.popBackStack() }) { AccountEditorScreen(m, it.arguments?.read { getLong("id") } ?: 0L) } }
                composable("reconcile/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val records = if (demo) null else koinInject<ph.notifly.domain.repository.ReconciliationRepository>()
                    val m = viewModel { ReconciliationModel(id, records, transactions, ledger, preferences) }; Events(m, handle)
                    AppDestination("Compare with statement", snackbar, maxWidth = FormWidth, onBack = { nav.popBackStack() }) {
                        ReconciliationScreen(m) { row -> navigation.navigate("edit/${row.id}") }
                    }
                }
                composable("categories") { settingsPaneBodies.getValue("categories").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("category/{id}/{type}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { LedgerSettingsModel(ledger, apps, preferences = preferences, statements = cardStatements) }; Events(m, handle)
                    AppDestination("Category details", snackbar, maxWidth = FormWidth, sticky = true, onBack = { nav.popBackStack() }) {
                        CategoryEditorScreen(m, it.arguments?.read { getLong("id") } ?: 0L,
                            ph.notifly.domain.model.TransactionType.valueOf(it.arguments?.read { getString("type") } ?: "EXPENSE")) } }
                composable("tags") { settingsPaneBodies.getValue("tags").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("merchant-rules") { settingsPaneBodies.getValue("merchant-rules").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("merchant-rule/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { MerchantRulesModel(rules, ledger, transactions) }; Events(m, handle)
                    AppDestination("Merchant rule", snackbar, maxWidth = FormWidth, sticky = true, onBack = { nav.popBackStack() }) {
                        MerchantRuleEditorScreen(m, it.arguments?.read { getLong("id") } ?: 0L, appLabels) } }
                composable("notification-templates") { settingsPaneBodies.getValue("notification-templates").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("notification-template/{id}?sourceApp={sourceApp}", arguments = listOf(
                    navArgument("id") { type = NavType.LongType }, navArgument("sourceApp") { type = NavType.StringType; nullable = true; defaultValue = null },
                )) {
                    val m = viewModel(key = "notification-templates-editor-$demo-${it.arguments?.read { getLong("id") }}") { NotificationTemplatesModel(templates) }; Events(m, handle)
                    AppDestination("Notification template", snackbar, maxWidth = FormWidth, sticky = true, onBack = { nav.popBackStack() }) {
                        NotificationTemplateEditorScreen(m, it.arguments?.read { getLong("id") } ?: 0L, allowed, appLabels,
                            it.arguments?.read { getStringOrNull("sourceApp") }, onMessage = { handle(UiEvent.Message(it)) })
                    }
                }
                composable("account-review") { settingsPaneBodies.getValue("account-review").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("draft/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { EditorModel(transactions, 0L, captures, ledger = ledger, apps = apps, draftId = it.arguments?.read { getLong("id") }, debts = debts, planner = planner, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules) }; Events(m, handle)
                    EditorDestination("Review transaction", snackbar, m, appLabels) { nav.popBackStack() } }
                composable("log") { settingsPaneBodies.getValue("log").invoke { if (!nav.popBackStack()) navigation.navigate("home") } }
                composable("capture-health") { settingsPaneBodies.getValue("capture-health").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("licenses") { settingsPaneBodies.getValue("licenses").invoke { if (!nav.popBackStack()) navigation.navigate("settings") } }
                composable("from-log/{captureId}", arguments = listOf(navArgument("captureId") { type = NavType.LongType })) {
                    val m = viewModel { EditorModel(transactions, 0L, captures, it.arguments?.read { getLong("captureId") }, ledger, apps, debts = debts, planner = planner, savedState = createSavedStateHandle(), categoryPreferences = if (demo) null else preferences, rules = if (demo) null else rules) }; Events(m, handle)
                    EditorDestination("Add transaction", snackbar, m, appLabels) { if (!nav.popBackStack()) navigation.navigate("home") }
                }
            }
        }
        val locked = pinState.let { it != null && it != PinState.None } && !session.unlocked
        // Behind the lock, a route could raise an unsaved-changes dialog over the lock screen.
        LaunchedEffect(launchRoute, locked) {
            if (launchRoute != null && !locked) {
                if (onboarded == true) navigation.launch(launchRoute)
                onLaunchRouteHandled(launchRoute)
            }
        }
        // Any way out of a demo the guide started (its button, the Settings switch, or the process ending) lands back on the guide.
        LaunchedEffect(navigation, demo, guide.tour) {
            if (!demo && guide.tour && onboarded == true) { setupGuide.endTour(); navigation.navigate("setup-guide") }
        }
        SideEffect { onUnlockedChanged(!locked && pinState != null) }
        val navItems = listOf(
            Triple("home", "Home", Res.drawable.symbol_home to Res.drawable.symbol_home_filled),
            Triple("insights", "Stats", Res.drawable.symbol_insert_chart to Res.drawable.symbol_insert_chart_filled),
            Triple("transactions", "Transactions", Res.drawable.symbol_receipt_long to Res.drawable.symbol_receipt_long_filled),
            Triple("bills", "Bills", Res.drawable.symbol_event_upcoming to Res.drawable.symbol_event_upcoming_filled),
            Triple("debts", "Debts", Res.drawable.symbol_handshake to Res.drawable.symbol_handshake_filled),
        )
        val compact = navigationSuiteType == NavigationSuiteType.NavigationBar
        val showRail = !compact && navigationSuiteType != NavigationSuiteType.None
        val railState = rememberWideNavigationRailState()
        LaunchedEffect(locked) { if (locked) railState.collapse() }
        val railExpanded = railState.targetValue == WideNavigationRailValue.Expanded
        // The rail carries the add action, so Transactions and Bills drop their own FAB beside it.
        val fabInRail = showRail && route in listOf("transactions", "bills")
        val reviewCount by remember(transactions) { transactions.observeAll().map { rows -> rows.count { it.status != TransactionStatus.CONFIRMED } } }.collectAsState(0)
        val draftCount by remember(ledger) { ledger.observeDrafts().map { it.size } }.collectAsState(0)
        val billCount by remember(bills, debts, transactions, ledger, cardStatements) {
            combine(
                bills.observeBills(),
                combine(debts.observeDebts(), debts.observePayments(), ::Pair),
                transactions.observeAll(),
                combine(ledger.observeAccounts(), cardStatements.observeStatements(), cardStatements.observeDrafts(), ::Triple),
                localToday(),
            ) { billList, debtData, rows, cardData, today ->
                val (debtList, payments) = debtData
                val (accounts, statements, statementDrafts) = cardData
                val cards = accountBalances(accounts, rows).filter { it.account.type == AccountType.CARD }.map { CardOwed(it.account, it.estimate) }
                val current = currentStatements(accounts, statements, rows, today, TimeZone.currentSystemDefault()).values
                dueNeedingAttention(duePayments(billList, debtStatuses(debtList, payments, rows, today), cards, current, today), billList, today, statementDrafts.size)
            }.flowOn(Dispatchers.Default)
        }.collectAsState(0)
        val debtCount by remember(debts, transactions) {
            combine(debts.observeDebts(), debts.observePayments(), transactions.observeAll(), localToday()) { d, p, t, today ->
                debtsNeedingAttention(debtStatuses(d, p, t, today), today)
            }.flowOn(Dispatchers.Default)
        }.collectAsState(0)
        // Each tab flags only its own work, so one pending item never badges two tabs.
        /**
         * Returns badge data for [target], or null when no badge is needed.
         * Home shows a missing-access dot only when there are no drafts to assign.
         */
        fun attention(target: String): NavAttention? = when (target) {
            "home" -> if (draftCount > 0) NavAttention("$draftCount to assign an account")
                else if (syncAttention.any) NavAttention("Synced changes to review")
                else if (!permissionAvailable) NavAttention("Notification access is off") else null
            "transactions" -> reviewCount.takeIf { it > 0 }?.let { NavAttention("$it to review") }
            "bills" -> billCount.takeIf { it > 0 }?.let { NavAttention("$it need attention") }
            "debts" -> debtCount.takeIf { it > 0 }?.let { NavAttention("$it ${if (it == 1) "payment" else "payments"} due") }
            else -> null
        }
        Box(Modifier.fillMaxSize()) {
          Surface(
            modifier = if (locked || launchAnimation?.complete == false) Modifier.clearAndSetSemantics {} else Modifier,
            color = NavigationSuiteScaffoldDefaults.containerColor, contentColor = NavigationSuiteScaffoldDefaults.contentColor,
          ) { Row(Modifier.fillMaxSize()) {
            // Modal when expanded, so the panes keep the width they were laid out for instead of being squeezed.
            // The expanded rail is its own window above the lock overlay, so it is dropped while locked.
            if (showRail && !locked) ModalWideNavigationRail(state = railState, header = {
                Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    val toggleLabel = if (railExpanded) "Collapse navigation" else "Expand navigation"
                    // 24dp and 20dp starts line the 48dp button and 56dp FAB up with the item icons in both rail widths.
                    Box(Modifier.padding(start = 24.dp)) { IconTooltip(toggleLabel) {
                        IconButton(onClick = { scope.launch { railState.toggle() } }) {
                            Icon(painterResource(if (railExpanded) Res.drawable.symbol_menu_open else Res.drawable.symbol_menu), toggleLabel)
                        }
                    } }
                    if (fabInRail) Box(Modifier.padding(start = 20.dp)) {
                        AddTransactionFab(label = if (route == "bills") "Add bill" else "Add transaction", expanded = railExpanded) {
                            scope.launch { railState.collapse() }
                            handle(UiEvent.Navigate(if (route == "bills") "bill/0" else "edit/0"))
                        }
                    }
                }
            }) {
                navItems.forEach { (target, label, icon) ->
                    WideNavigationRailItem(selected = route == target, onClick = { scope.launch { railState.collapse() }; navigation.tab(target) }, railExpanded = railExpanded,
                        // The visible label names the item, so the icon stays silent.
                        icon = { BadgedBox(badge = { attention(target)?.let { NavBadge(it) } }) { Icon(painterResource(if (route == target) icon.second else icon.first), null) } },
                        // One line that shrinks at large font scales, instead of breaking "Transactions" mid-word.
                        label = { Text(label, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelMedium.fontSize)) })
                }
            }
            Box(Modifier.weight(1f).then(if (showRail) Modifier.consumeWindowInsets(WideNavigationRailDefaults.windowInsets.only(WindowInsetsSides.Start)) else Modifier)) {
              CompositionLocalProvider(LocalFabInRail provides fabInRail, LocalAppLocked provides locked,
                  LocalEntranceHeld provides (locked || launchAnimation?.complete == false),
                  LocalBottomNavigationClearance provides if (compact) 88.dp else 0.dp,
                  LocalOpenSettings provides { navigation.navigate("settings") }) {
                Box(Modifier.fillMaxSize()) {
                    destinations(Modifier.fillMaxSize())
                    if (compact) Box(Modifier.align(Alignment.BottomCenter).zIndex(1f)) {
                        FloatingNavigationBar(navItems, route, animationsEnabled, { target -> navigation.tab(target) }) { target ->
                            attention(target)?.let { NavBadge(it, selected = route == target) }
                        }
                    }
                }
              }
            }
          } }
            // Overlay rather than replace, so the NavHost and its back stack survive a lock.
            if (locked && pinState == PinState.Unreadable) LockUnavailableScreen { lockRetry++ }
            else if (locked) LockScreen({ realPreferences.verifyPin(it) }, { realPreferences.lockoutSeconds() }, onUnlock = {
                session.unlocked = true
                scope.launch { try { realPreferences.resetPinFailures() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) {} }
            },
                biometric = biometricAvailable && biometricUnlock, authenticateBiometric = authenticateBiometric)
            // Not while locked: a dialog is its own window above the lock overlay.
            if (!locked) navigation.held?.let { leave ->
                DiscardDialog(stringResource(if (leave.form) Res.string.discard_covered
                    else if (leave.editor != null) Res.string.discard_editor else Res.string.discard_transaction), onDiscard = navigation::discardAndLeave, onDismiss = navigation::keepEditing)
            }
            if (!locked && launchAnimation?.complete != false) contentOverlay()
            if (launchAnimation != null && !launchAnimation.complete) {
                LaunchSplash(launchAnimation, startLaunchAnimation, animationsEnabled, onLaunchComplete)
            }
            // Celebrations sit above every screen, so on a split foldable they take the destinations' half, not the rail's.
            if (!locked && launchAnimation?.complete != false) CompositionLocalProvider(LocalFoldAnchor provides navBounds) {
                CelebrationHost(queue.firstOrNull(), animationsEnabled, hideAmounts,
                    onDismiss = { if (queue.isNotEmpty()) queue.removeAt(0) }, onOpen = { navigation.open(it) },
                    showSnackbar = { snackbar.showSnackbar(it, duration = SnackbarDuration.Short) }, vibrate = { vibrate(celebration = true) })
            }
        }
    }
    }
}

/** One moving pill connects the destinations; Material items retain tab semantics and ripple. */
@Composable
internal fun FloatingNavigationBar(
    items: List<Triple<String, String, Pair<DrawableResource, DrawableResource>>>,
    route: String?,
    animationsEnabled: Boolean,
    onNavigate: (String) -> Unit,
    badge: @Composable (String) -> Unit = {},
) {
    val duration = if (animationsEnabled) 280 else 0
    val motion = tween<Dp>(duration, easing = FastOutSlowInEasing)
    Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = Space.lg, end = Space.lg, top = Space.sm, bottom = Space.lg),
        contentAlignment = Alignment.Center) {
        BoxWithConstraints(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
            val selectedWidth = maxWidth - 48.dp * (items.size - 1) - Space.lg
            val selectedIndex = items.indexOfFirst { it.first == route }
            val indicatorOffset by animateDpAsState(48.dp * selectedIndex.coerceAtLeast(0), motion)
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                Box(Modifier.padding(Space.sm)) {
                    if (selectedIndex >= 0) Surface(
                        Modifier.offset(x = indicatorOffset).width(selectedWidth).height(48.dp),
                        shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary,
                    ) {}
                    Row(Modifier.selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
                        items.forEach { (target, label, icon) ->
                            val selected = target == route
                            val width by animateDpAsState(if (selected) selectedWidth else 48.dp, motion)
                            val interactions = remember { MutableInteractionSource() }
                            val rippleColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onPrimaryContainer
                            // The item clips its own ripple to its icon-sized indicator; draw it across the whole pill instead.
                            Box(Modifier.width(width).height(48.dp).clip(RoundedCornerShape(50)).indication(interactions, ripple(color = rippleColor))) {
                                CompositionLocalProvider(LocalRippleConfiguration provides null) {
                                    ShortNavigationBarItem(
                                        selected = selected, onClick = { onNavigate(target) },
                                        interactionSource = interactions,
                                        modifier = Modifier.fillMaxSize().semantics { contentDescription = label },
                                        iconPosition = NavigationItemIconPosition.Start,
                                        icon = { BadgedBox(badge = { badge(target) }) { Icon(painterResource(if (selected) icon.second else icon.first), null) } },
                                        label = {
                                            this@Row.AnimatedVisibility(selected,
                                                enter = expandHorizontally(tween(duration), expandFrom = Alignment.Start) + fadeIn(tween(duration)),
                                                exit = shrinkHorizontally(tween(duration), shrinkTowards = Alignment.Start) + fadeOut(tween(duration)),
                                            ) { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                        },
                                        colors = ShortNavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.onPrimary,
                                            selectedTextColorStartIconPosition = MaterialTheme.colorScheme.onPrimary,
                                            selectedIndicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0f),
                                            unselectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            unselectedTextColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The badge is a dot; [description] carries the count for TalkBack. */
private class NavAttention(val description: String)

/** Tertiary, like the pending ring: attention is a review to do, not an error. */
@Composable
private fun NavBadge(attention: NavAttention, selected: Boolean = false) {
    Badge(Modifier.clearAndSetSemantics { contentDescription = attention.description },
        containerColor = if (selected) MaterialTheme.colorScheme.onTertiary else MaterialTheme.colorScheme.tertiary,
        contentColor = if (selected) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onTertiary)
}

private val FormWidth = 600.dp
/** Per-pane editor stores owned by their destination: released on close, retained across layout switches and child screens. */
private class PaneEditors(val saved: SavedStateHandle? = null) : ViewModel() {
    private val owners = mutableMapOf<String, ViewModelStoreOwner>()
    fun owner(key: String): ViewModelStoreOwner = owners.getOrPut(key) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    fun release(key: String) { owners.remove(key)?.viewModelStore?.clear(); saved?.remove<androidx.savedstate.SavedState>(key) }
    /** Only keys under [prefix]: the saved state also holds the destination's navigation arguments. */
    fun releaseAll(prefix: String) = (owners.keys + saved?.keys().orEmpty()).filter { it.startsWith(prefix) }.forEach(::release)
    override fun onCleared() { owners.values.forEach { it.viewModelStore.clear() }; owners.clear() }
}
/** True while the navigation rail shows the add-transaction action, so screens hide their own FAB. */
internal val LocalFabInRail = staticCompositionLocalOf { false }
/** Scroll endings, FABs and snackbars clear the overlaid compact capsule; system insets stay with each screen. */
internal val LocalBottomNavigationClearance = staticCompositionLocalOf { 0.dp }
/** Expanded search lives in its own window above the lock overlay, so screens must drop it while locked. */
internal val LocalAppLocked = staticCompositionLocalOf { false }
/** True while the launch splash or lock screen covers the screens, so entrance animations wait until they can be seen. */
internal val LocalEntranceHeld = compositionLocalOf { false }
/** Settings left the navigation bar; every tab's top bar opens it through this. */
internal val LocalOpenSettings = staticCompositionLocalOf<(() -> Unit)?> { null }

@Composable
internal fun SettingsAction() {
    val open = LocalOpenSettings.current ?: return
    IconTooltip("Settings") { IconButton(onClick = open) { Icon(painterResource(Res.drawable.symbol_settings), "Settings") } }
}
internal val WideWidth = 840.dp

/**
 * [AnimatedPane] whose content ignores the scaffold's automatic pane focus in touch mode.
 * ThreePaneScaffold focuses the destination pane on every value change; focus then enters the
 * pane's first focusable, which expanded Transactions search and opened the keyboard on each visit.
 * Keyboard and D-pad users keep the pane focus.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun ThreePaneScaffoldPaneScope.TouchSafePane(content: @Composable () -> Unit) = AnimatedPane {
    val input = LocalInputModeManager.current
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    Box(Modifier.focusProperties { onEnter = { if (input.inputMode == InputMode.Touch) cancelFocusChange() } }.focusGroup()
        .onGloballyPositioned { bounds = it.boundsInWindow() }) {
        CompositionLocalProvider(LocalFoldAnchor provides bounds) { content() }
    }
}

/**
 * Wraps centered, width-limited content with a top bar and destination actions.
 * [topLevel] gives a heading bar without a back arrow; [subtitle] is used only in that mode.
 * Otherwise, [onBack] supplies the top-bar back action. [sticky] suppresses this wrapper's snackbar host and Undo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppDestination(
    title: String,
    snackbar: SnackbarHostState?,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    sticky: Boolean = false,
    maxWidth: Dp = WideWidth,
    /** A single-row bar with a heading title; for top-level screens with no back arrow. */
    topLevel: Boolean = false,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    val actionSlot = remember { DestinationActionSlot() }
    val scrollBehavior = if (topLevel) TopAppBarDefaults.pinnedScrollBehavior() else null
    val destination: @Composable () -> Unit = { CompositionLocalProvider(LocalDestinationActionSlot provides actionSlot) {
        Scaffold(
            modifier = if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
            topBar = {
                val barActions: @Composable RowScope.() -> Unit = {
                    if (snackbar != null && (!sticky || LocalUndo.current?.stack?.latest?.showOnForms == true)) UndoAction()
                    actions(); actionSlot.action?.invoke(this)
                }
                val selectionBar = actionSlot.selectionBar
                if (selectionBar != null) selectionBar()
                else if (scrollBehavior != null) TopAppBar(title = { Text(title, Modifier.semantics { heading() }) },
                    subtitle = { subtitle?.let { Text(it) } }, actions = barActions, scrollBehavior = scrollBehavior)
                else TopAppBar(title = { Text(title) }, navigationIcon = {
                    if (onBack != null) IconTooltip("Back") { IconButton(onClick = onBack) {
                        Icon(painterResource(Res.drawable.symbol_arrow_back), "Back", modifier = mirroredIconModifier())
                    } }
                }, actions = barActions)
            },
            snackbarHost = { if (!sticky && snackbar != null) AppSnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = maxWidth).fillMaxSize()) { content() }
            }
        }
    } }
    // Full-bleed destinations handle their own panes; other destinations keep their bar and body together.
    if (maxWidth == Dp.Infinity) destination()
    else FoldableRegion(Modifier.fillMaxSize()) { destination() }
}

/** Both the top-bar arrow and system Back ask before throwing away edits. */
@Composable
internal fun EditorDestination(title: String, snackbar: SnackbarHostState, model: EditorModel,
                              appLabels: Map<String, String>, paneBack: Boolean = false,
                              /** Set on a fresh Add form: swaps it for another kind of record. */
                              addOther: ((String) -> Unit)? = null, exit: () -> Unit) {
    val s by model.state.collectAsState()
    var discard by rememberSaveable { mutableStateOf(false) }
    // The route chosen from the add menu while the discard question is open; null means plain Back.
    var other by rememberSaveable { mutableStateOf<String?>(null) }
    fun back() { if (s.duplicateReviewBack) model.reviewDuplicates(false) else if (s.dirty) discard = true else exit() }
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = s.dirty || paneBack || s.duplicateReviewBack, onBackCompleted = ::back)
    AppDestination(if (s.showsDuplicateReview) stringResource(Res.string.duplicate_review_open) else if (s.viewing) "Transaction" else title,
        snackbar, maxWidth = FormWidth, sticky = true, onBack = ::back,
        actions = { if (addOther != null) AddOtherMenu { if (s.dirty) { other = it; discard = true } else addOther(it) } }) {
        EditorScreen(model, appLabels)
    }
    if (discard) DiscardDialog(stringResource(Res.string.discard_transaction),
        onDiscard = { discard = false; other?.let { addOther?.invoke(it) } ?: exit() }, onDismiss = { discard = false; other = null })
}

/** The other kinds of record Add can start, behind the Add transaction form. */
@Composable
private fun AddOtherMenu(choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.add_something_else)
    Box {
        IconTooltip(label) { IconButton(onClick = { open = true }) { Icon(painterResource(Res.drawable.symbol_more_vert), label) } }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            listOf(
                Triple(Res.string.add_bill, "bill/0", Res.drawable.symbol_event_upcoming),
                Triple(Res.string.add_debt, "debt-edit/0", Res.drawable.symbol_handshake),
                Triple(Res.string.add_goal, "goal-edit/0", Res.drawable.symbol_savings),
                Triple(Res.string.add_mission, "todo-edit/0", Res.drawable.symbol_checklist),
                Triple(Res.string.add_note, "note-edit/0", Res.drawable.symbol_sticky_note_2),
            ).forEach { (name, route, icon) ->
                DropdownMenuItem(text = { Text(stringResource(name)) }, leadingIcon = { Icon(painterResource(icon), null) },
                    onClick = { open = false; choose(route) })
            }
        }
    }
}

/** Lets a tab tap or list row ask before dropping this editor's unsaved fields, only while it is on screen. */
@Composable
private fun GuardEditor(navigation: AppNavigation, model: ViewModel, dirty: () -> Boolean, discard: () -> Unit) =
    DisposableEffect(navigation.editorGuards, model) {
        val guard = EditorGuard(dirty, discard)
        navigation.editorGuards += guard
        onDispose { navigation.editorGuards -= guard }
    }

@Composable
private fun DiscardDialog(text: String, onDiscard: () -> Unit, onDismiss: () -> Unit) =
    AlertDialog(onDismissRequest = onDismiss, title = { Text(stringResource(Res.string.discard_title)) }, text = { Text(text) },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = onDiscard) { Text(stringResource(Res.string.discard_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.discard_keep)) } })

@Composable
internal fun ImportDestination(model: TransactionImportModel, snackbar: SnackbarHostState, demo: Boolean,
    onReview: () -> Unit, exit: () -> Unit) {
    var discard by rememberSaveable { mutableStateOf(false) }
    var cancel by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(model.saving) { if (!model.saving) cancel = false }
    fun back() {
        if (model.saving) cancel = true
        else if (model.entries.isNotEmpty() && model.importedCount == null) discard = true
        else exit()
    }
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = model.saving || (model.entries.isNotEmpty() && model.importedCount == null), onBackCompleted = ::back)
    AppDestination("Import transactions", snackbar, maxWidth = WideWidth, sticky = true, onBack = ::back) {
        TransactionImportScreen(model, demo, onReview)
    }
    if (cancel && model.saving) AlertDialog(onDismissRequest = { cancel = false }, title = { Text("Cancel import?") },
        text = { Text("Stop importing and go back? Unfinished changes will be rolled back.") },
        confirmButton = { TextButton(onClick = { cancel = false; scope.launch { model.cancelImport(); exit() } }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Cancel import") } },
        dismissButton = { TextButton(onClick = { cancel = false }) { Text("Keep importing") } })
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Discard import?") },
        text = { Text("Your selected file and account choices will be discarded. No transactions have been added.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { discard = false; exit() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep assigning") } })
}

@Composable
private fun Events(model: ScreenModel, handle: (UiEvent) -> Unit) {
    val current by rememberUpdatedState(handle)
    LaunchedEffect(model) { model.events.collect { current(it) } }
}

/** One bills model per destination, shared by the Spendable estimate and Home's Pay button. */
@Composable
private fun spendableBillsModel(bills: ph.notifly.domain.repository.BillRepository, transactions: ph.notifly.domain.repository.TransactionRepository,
    ledger: ph.notifly.domain.repository.LedgerRepository, preferences: ph.notifly.data.local.AppPreferences, debts: ph.notifly.domain.repository.DebtRepository,
    statements: ph.notifly.domain.repository.CardStatementRepository, goals: ph.notifly.domain.repository.GoalRepository) =
    viewModel(key = "spendable-bills") { BillsModel(bills, transactions, ledger, preferences, debts, statements = statements, goals = goals) }

@Composable
private fun spendableModelFor(bills: ph.notifly.domain.repository.BillRepository, transactions: ph.notifly.domain.repository.TransactionRepository,
    ledger: ph.notifly.domain.repository.LedgerRepository, preferences: ph.notifly.data.local.AppPreferences, debts: ph.notifly.domain.repository.DebtRepository,
    statements: ph.notifly.domain.repository.CardStatementRepository, goals: ph.notifly.domain.repository.GoalRepository,
    spendable: ph.notifly.domain.repository.SpendableRepository): SpendableModel {
    val source = spendableBillsModel(bills, transactions, ledger, preferences, debts, statements, goals)
    return viewModel(key = "spendable") { SpendableModel(source, ledger, transactions, spendable, preferences) }
}
