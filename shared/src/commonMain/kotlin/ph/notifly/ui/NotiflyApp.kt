package ph.notifly.ui

import org.jetbrains.compose.resources.painterResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffold
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.*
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.input.nestedscroll.nestedScroll
import kotlinx.coroutines.flow.combine
import ph.notifly.domain.model.TransactionStatus
import ph.notifly.domain.model.billsNeedingAttention
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.*
import androidx.navigation.navArgument
import androidx.savedstate.read
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import org.koin.compose.koinInject
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.*

/** Authentication lives only in this process and survives Activity configuration changes. */
class AppSessionModel : ViewModel() {
    var unlocked by mutableStateOf(false)
}

/** Demo repositories outlive Activity recreation (theme switch, fold, resize), so confirms aren't reseeded away. */
class DemoDataModel : ViewModel() {
    class Data(val seed: Int) {
        val captures = DemoCaptures()
        val transactions = DemoTransactions(demoRows(kotlin.random.Random(seed)))
        val ledger = DemoLedger(transactions)
        val bills = DemoBills(demoRows(kotlin.random.Random(seed)))
        val apps = DemoAllowList()
    }
    private var data: Data? = null
    fun data(seed: Int): Data = data?.takeIf { it.seed == seed } ?: Data(seed).also { data = it }
    fun clear() { data = null }
}

/** The activity's demo data while [demo] is on; the seed is saved so the same rows come back after process death. */
@Composable
internal fun rememberDemoData(demo: Boolean): DemoDataModel.Data? {
    val seed = rememberSaveable { kotlin.random.Random.nextInt() }
    val model = viewModel { DemoDataModel() }
    return if (demo) model.data(seed) else null
}

/**
 * Hosts onboarding, adaptive navigation with attention badges, and the lock and launch overlays.
 * [demo] selects the initial data mode. [permissionAvailable] reports notification-listener access;
 * [notificationsAllowed] reports permission to post reminders. Request callbacks let the host obtain access.
 * A non-null [launchRoute] requests navigation only after onboarding; [launchRouteKey] can repeat the request.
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
    buildLabel: String = "unknown",
    isDebugBuild: Boolean = false,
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
    launchRoute: String? = null,
    launchRouteKey: Int = 0,
    onDarkChanged: (Boolean) -> Unit = {},
    messages: kotlinx.coroutines.flow.Flow<String> = kotlinx.coroutines.flow.emptyFlow(),
) {
    val preferences = koinInject<AppPreferences>()
    val database = koinInject<ph.notifly.data.local.AppDatabase>()
    val realTransactions = koinInject<TransactionRepository>()
    val realApps = koinInject<AllowListRepository>()
    val realLedger = koinInject<LedgerRepository>()
    val realCaptures = koinInject<CaptureRepository>()
    val realBills = koinInject<BillRepository>()
    var demo by rememberSaveable { mutableStateOf(demo) }
    val demoModel = viewModel { DemoDataModel() }
    val demoData = rememberDemoData(demo)
    val captures = demoData?.captures ?: realCaptures
    val transactions = demoData?.transactions ?: realTransactions
    val ledger = demoData?.ledger ?: realLedger
    val bills = demoData?.bills ?: realBills
    val apps = demoData?.apps ?: realApps
    val allowed by apps.observeAll().collectAsState(emptyList())
    val appLabels = remember(allowed) { allowed.associate { it.packageName to it.label } }
    val appearance by preferences.appearance.collectAsState(null)
    val onboarded by preferences.onboardingComplete.collectAsState(null)
    val pinSet by preferences.pinSet.collectAsState(null)
    val biometricUnlock by preferences.biometricUnlock.collectAsState(false)
    val session = viewModel { AppSessionModel() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (shouldLockOnStop()) session.unlocked = false }
    // A new controller per mode, so no screen keeps a ViewModel bound to the other mode's repositories.
    val nav = key(demo) { rememberNavController() }
    val entry by nav.currentBackStackEntryAsState()
    // Query arguments dropped, so "transactions?filter={filter}" still compares as "transactions".
    val route = entry?.destination?.route?.substringBefore('?')
    // Two panes when the window (and any separating hinge) allows; the pane scaffolds below split on the same directive.
    val wide = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    // Transaction shown beside the list on wide windows; 0 is a new one.
    var paneId by rememberSaveable(demo) { mutableStateOf<Long?>(null) }
    var billPane by rememberSaveable(demo) { mutableStateOf<String?>(null) }
    var billSession by rememberSaveable { mutableIntStateOf(0) }
    // Keyed by mode so a demo switch never reuses an editor bound to the other mode's repositories.
    val billEditors = viewModel(key = "bill-editors-$demo") { PaneEditors() }
    val transactionEditors = viewModel(key = "transaction-editors-$demo") { PaneEditors() }
    fun closeBill() { billPane = null }
    fun showTransaction(id: Long?) { if (id != null && id != paneId) transactionEditors.release(); paneId = id }
    // Released only after the pane has left composition, so the editor's closing events (completion message, Undo) still arrive.
    LaunchedEffect(billPane, billEditors) { if (billPane == null) billEditors.release() }
    LaunchedEffect(paneId, transactionEditors) { if (paneId == null) transactionEditors.release() }
    // Leaving the owning tab removes its destination, so a stale editor snapshot must not be reused on return.
    LaunchedEffect(route) { if (route != "transactions") transactionEditors.release(); if (route != "bills") billEditors.release() }
    var settingsPane by rememberSaveable(demo) { mutableStateOf<String?>(null) }
    val closePane = if (route == "bills" && billPane != null) { { closeBill() } }
        else if (route == "settings" && settingsPane != null) { { settingsPane = null } } else null
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = closePane != null, onBackCompleted = { closePane?.invoke() })
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(messages) { messages.collect { snackbar.showSnackbar(it) } }
    val scope = rememberCoroutineScope()
    fun navigate(target: String) {
        if (route == target) return
        if (target in listOf("accounts", "categories") &&
            nav.previousBackStackEntry?.destination?.route?.substringBefore('?') == "settings") {
            nav.popBackStack("settings", inclusive = false)
            return
        }
        if ((target == "accounts" && route == "account/{id}") ||
            (target == "categories" && route == "category/{id}/{type}")) {
            if (nav.popBackStack(target, inclusive = false)) return
            // Opened from a transaction editor's "Create an account": return there so it picks up the new account.
            if (target == "accounts" && nav.previousBackStackEntry?.destination?.route?.substringBefore('?') in
                listOf("edit/{id}", "transactions", "draft/{id}", "from-log/{captureId}", "pay-bill/{id}") && nav.popBackStack()) return
        }
        nav.navigate(target) {
            launchSingleTop = true
            if (target.substringBefore('?') in listOf("home", "transactions", "bills", "insights", "settings")) popUpTo(nav.graph.id) { inclusive = false }
        }
    }
    val handle: (UiEvent) -> Unit = { event -> when (event) {
        is UiEvent.Navigate -> when {
            wide && route == "transactions" && event.route.startsWith("edit/") -> showTransaction(event.route.removePrefix("edit/").toLongOrNull())
            route == "transactions" && event.route == "transactions" -> showTransaction(null)
            wide && route == "bills" && event.route.startsWith("bill/") -> { billEditors.release(); billSession++; billPane = event.route }
            route == "bills" && event.route == "bills" -> closeBill()
            wide && route == "settings" && event.route in settingsPaneRoutes -> settingsPane = event.route
            route == "settings" && event.route == "settings" -> settingsPane = null
            else -> navigate(event.route)
        }
        is UiEvent.Message -> { if (event.undo != null) { showTransaction(null); navigate("transactions") }; scope.launch {
            val undoable = event.undo != null || event.onUndo != null
            if (snackbar.showSnackbar(event.text, actionLabel = if (undoable) "Undo" else null, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
                try { event.undo?.let { transactions.upsert(it) }; event.onUndo?.invoke() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { snackbar.showSnackbar("Couldn't restore the transaction. Please try again.") }
            }
        }; Unit }
    } }
    val topLevel = listOf("home", "transactions", "bills", "insights", "settings")
    val railSecondary = listOf("accounts", "categories", "budgets", "allow-list", "finance-apps", "licenses", "log")
    // No default-palette frame while the persisted theme or security state is still loading.
    val loadedAppearance = appearance ?: return
    if (onboarded == null || pinSet == null) return
    CompositionLocalProvider(LocalAppSnackbar provides snackbar) {
    NotiflyTheme(loadedAppearance.palette, loadedAppearance.themeMode, onDarkChanged) {
        SideEffect { onReady() }
        val adaptiveType = NavigationSuiteScaffoldDefaults.calculateFromAdaptiveInfo(currentWindowAdaptiveInfo())
        val navigationSuiteType = when {
            route in topLevel -> adaptiveType
            route == "auth" || route?.startsWith("onboarding") == true || route == "choose-apps" -> NavigationSuiteType.None
            // A rail stays put on read-only secondary screens so it can't skip an editor's discard prompt.
            adaptiveType != NavigationSuiteType.NavigationBar && route in railSecondary -> adaptiveType
            else -> NavigationSuiteType.None
        }
        val settingsPaneBodies: Map<String, @Composable (() -> Unit) -> Unit> = mapOf(
            "accounts" to { onBack ->
                val m = viewModel(key = "settings-pane-accounts") { LedgerSettingsModel(ledger, apps) }; Events(m, handle)
                AppDestination("Accounts", snackbar, onBack = onBack, maxWidth = FormWidth) { AccountsScreen(m) }
            },
            "categories" to { onBack ->
                val m = viewModel(key = "settings-pane-categories") { LedgerSettingsModel(ledger, apps) }; Events(m, handle)
                AppDestination("Categories", snackbar, onBack = onBack, maxWidth = FormWidth) { CategoriesScreen(m) }
            },
            "budgets" to { onBack ->
                val m = viewModel(key = "settings-pane-budgets") { BudgetsModel(preferences, ledger) }; Events(m, handle)
                AppDestination("Budgets", snackbar, onBack = { m.discardDrafts(); onBack() }, sticky = true, maxWidth = FormWidth) { BudgetsScreen(m) }
            },
            "account-review" to { onBack ->
                val m = viewModel(key = "settings-pane-account-review") { LedgerSettingsModel(ledger, apps) }; Events(m, handle)
                AppDestination("Assign accounts", snackbar, onBack = onBack, maxWidth = FormWidth) { AccountReviewScreen(m) }
            },
            "allow-list" to { onBack ->
                val m = viewModel(key = "settings-pane-allow-list") { AllowListModel(apps) }; Events(m, handle)
                AppDestination("Allowed apps", snackbar, onBack = onBack, maxWidth = FormWidth) { AllowListScreen(m) }
            },
            "finance-apps" to { onBack ->
                val m = viewModel(key = "settings-pane-finance-apps") { AllowListModel(apps, finance = true) }; Events(m, handle)
                AppDestination("Finance apps", snackbar, onBack = onBack, maxWidth = FormWidth) { AllowListScreen(m) }
            },
            "log" to { onBack ->
                val m = viewModel(key = "settings-pane-log") { LogModel(captures, preferences) }; Events(m, handle)
                val logWide = route == "log" && wide
                AppDestination("Notification log", snackbar, onBack = onBack, maxWidth = if (logWide) Dp.Infinity else FormWidth) {
                    LogScreen(m, appLabels, isDebugBuild, twoPane = logWide, onMessage = { handle(UiEvent.Message(it)) })
                }
            },
            "licenses" to { onBack ->
                AppDestination("Open source licenses", snackbar, onBack = onBack, maxWidth = FormWidth) { LicensesScreen() }
            },
        )
        val destinations: @Composable (Modifier) -> Unit = { navModifier ->
            NavHost(
                nav, startDestination = if (onboarded == true || demo) "home" else "onboarding/0",
                modifier = navModifier,
            ) {
                // One route per page, so system and predictive Back step back through the flow.
                composable("onboarding/{page}", arguments = listOf(navArgument("page") { type = NavType.IntType })) {
                    val m = viewModel { OnboardingModel(preferences) }; Events(m, handle)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = FormWidth).fillMaxSize()) {
                        OnboardingScreen(m, it.arguments?.read { getInt("page") } ?: 0, requestPermission, permissionAvailable, batteryExempt, requestBatteryExemption)
                    } }
                }
                composable("auth") { val m = viewModel { AuthModel(preferences, demo) }; Events(m, handle)
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = FormWidth).fillMaxSize()) { AuthScreen(m, demo) } } }
                composable("home") { val m = viewModel { HomeModel(transactions, apps, preferences, ledger, bills) }; Events(m, handle); HomeScreen(m, appLabels, snackbar, demo,
                    allowed.filter { it.listening }.map { it.label }, permissionAvailable, requestPermission) }
                composable("insights") { val m = viewModel { InsightsModel(transactions, preferences, ledger) }; Events(m, handle)
                    AppDestination("Insights", snackbar, flexible = true, subtitle = if (demo) "Demo" else null) { InsightsScreen(m, appLabels) } }
                composable("bills") { val m = viewModel { BillsModel(bills, transactions, ledger, preferences) }; Events(m, handle)
                    val paneEditor: @Composable (String) -> Unit = { args -> key(args) {
                        val id = args.substringBefore('?').removePrefix("bill/").toLongOrNull() ?: 0L
                        val due = args.substringAfter("?due=", "").takeIf { it.isNotEmpty() }
                            ?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
                        val editor = viewModel(viewModelStoreOwner = billEditors.owner, key = "bill-pane-$billSession-$args") { BillEditorModel(bills, ledger, id, due) }; Events(editor, handle)
                        val detected = editor.state.collectAsState().value.reviewing
                        AppDestination(if (detected) "Review bill" else if (id == 0L) "Add bill" else "Edit bill", snackbar,
                            maxWidth = FormWidth, sticky = true, onBack = ::closeBill) { BillEditorScreen(editor, appLabels) }
                    } }
                    when {
                        !wide && billPane != null -> paneEditor(billPane!!)
                        wide -> {
                            val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                            ListDetailPaneScaffold(directive,
                                calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(), null),
                                listPane = { AnimatedPane { BillsScreen(m, appLabels, if (billPane == null) snackbar else null, demo, notificationsAllowed, requestNotifications) } },
                                detailPane = { AnimatedPane {
                                    val selectedBill = billPane
                                    if (selectedBill != null) paneEditor(selectedBill) else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("Select a bill", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                } })
                        }
                        else -> BillsScreen(m, appLabels, snackbar, demo, notificationsAllowed, requestNotifications)
                    } }
                composable("bill/{id}?due={due}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                    navArgument("due") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val due = it.arguments?.read { if (contains("due")) getStringOrNull("due") else null }?.let { d -> runCatching { kotlinx.datetime.LocalDate.parse(d) }.getOrNull() }
                    val m = viewModel { BillEditorModel(bills, ledger, id, due) }; Events(m, handle)
                    val detected = m.state.collectAsState().value.reviewing
                    AppDestination(if (detected) "Review bill" else if (id == 0L) "Add bill" else "Edit bill", snackbar, maxWidth = FormWidth, sticky = true,
                        onBack = { if (!nav.popBackStack()) navigate("bills") }) { BillEditorScreen(m, appLabels) } }
                composable("pay-bill/{id}?due={due}", arguments = listOf(navArgument("id") { type = NavType.LongType },
                    navArgument("due") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val due = it.arguments?.read { if (contains("due")) getStringOrNull("due") else null }?.let { date -> runCatching { kotlinx.datetime.LocalDate.parse(date) }.getOrNull() }
                    val m = viewModel { EditorModel(transactions, 0L, captures, ledger = ledger, apps = apps, bills = bills, billId = id, billDueOn = due) }; Events(m, handle)
                    EditorDestination("Record payment", snackbar, m, appLabels) { if (!nav.popBackStack()) navigate("bills") } }
                composable("transactions?filter={filter}", arguments = listOf(navArgument("filter") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                    val filter = if (it.arguments?.read { if (contains("filter")) getStringOrNull("filter") else null } == "review") TransactionFilter.NEEDS_REVIEW else TransactionFilter.ALL
                    val m = viewModel { TransactionsModel(transactions, ledger, bills, filter) }; Events(m, handle)
                    val paneEditor: @Composable (Long) -> Unit = { id -> key(id) {
                        val em = viewModel(viewModelStoreOwner = transactionEditors.owner, key = "pane-$id") { EditorModel(transactions, id, captures, ledger = ledger, apps = apps) }; Events(em, handle)
                        EditorDestination(if (id == 0L) "Add transaction" else "Edit transaction", snackbar, em, appLabels, paneBack = true) { showTransaction(null) }
                    } }
                    // Folding to one pane keeps an open draft on screen rather than hiding it behind the list.
                    if (!wide) paneId?.let { paneEditor(it) } ?: TransactionsScreen(m, appLabels, snackbar, demo)
                    else {
                        val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                        ListDetailPaneScaffold(directive,
                            calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(), null),
                            listPane = { AnimatedPane { TransactionsScreen(m, appLabels, if (paneId == null) snackbar else null, demo) } },
                            detailPane = { AnimatedPane {
                                paneId?.let { paneEditor(it) } ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("Select a transaction", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } })
                    }
                }
                composable("settings") { val m = viewModel { SettingsModel(preferences, database.transactionDao().observePendingCount()) }; Events(m, handle)
                    // Drafts live in the retained model, so any way of leaving Budgets (system Back included) must discard them.
                    val budgets = viewModel(key = "settings-pane-budgets") { BudgetsModel(preferences, ledger) }
                    LaunchedEffect(settingsPane) { if (settingsPane != "budgets") budgets.discardDrafts() }
                    val title = if (demo) "Settings · Demo" else "Settings"
                    val settingsList: @Composable () -> Unit = {
                        SettingsScreen(m, permissionAvailable, requestPermission, versionName, isDebugBuild, biometricAvailable, authenticateBiometric,
                            buildLabel = buildLabel, ledger = ledger, demo = demo, onDemo = { if (!it) demoModel.clear(); demo = it }, transactions = transactions, allowDataTransfer = !demo, notificationsAllowed = notificationsAllowed, requestNotifications = requestNotifications,
                            onDataMessage = { snackbar.showSnackbar(it) })
                    }
                    if (!wide) settingsPane?.let { settingsPaneBodies[it] }?.invoke { settingsPane = null }
                        ?: AppDestination(title, snackbar, maxWidth = FormWidth, content = settingsList)
                    else {
                        val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
                        ListDetailPaneScaffold(directive,
                            calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, ListDetailPaneScaffoldDefaults.adaptStrategies(), null),
                            listPane = { AnimatedPane { AppDestination(title, if (settingsPane == null) snackbar else null, maxWidth = FormWidth, content = settingsList) } },
                            detailPane = { AnimatedPane {
                                val selectedSetting = settingsPane
                                if (selectedSetting == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text("Choose a setting", color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else settingsPaneBodies[selectedSetting]?.invoke { settingsPane = null }
                            } })
                    } }
                composable("budgets") { settingsPaneBodies.getValue("budgets").invoke { if (!nav.popBackStack()) navigate("home") } }
                composable("allow-list") { settingsPaneBodies.getValue("allow-list").invoke { if (!nav.popBackStack()) navigate("home") } }
                composable("choose-apps") { val m = viewModel { AllowListModel(apps) }; Events(m, handle)
                    val finish = viewModel { OnboardingModel(preferences) }; Events(finish, handle)
                    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = FormWidth).fillMaxSize()) {
                        AllowListScreen(m, onFinish = finish::finish)
                    } } }
                composable("finance-apps") { settingsPaneBodies.getValue("finance-apps").invoke { if (!nav.popBackStack()) navigate("home") } }
                composable("edit/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val id = it.arguments?.read { getLong("id") } ?: 0L
                    val m = viewModel { EditorModel(transactions, id, captures, ledger = ledger, apps = apps) }; Events(m, handle)
                    EditorDestination(if (id == 0L) "Add transaction" else "Edit transaction", snackbar, m, appLabels) { if (!nav.popBackStack()) navigate("home") }
                }
                composable("accounts") { settingsPaneBodies.getValue("accounts").invoke { if (!nav.popBackStack()) navigate("settings") } }
                composable("account/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { LedgerSettingsModel(ledger, apps) }; Events(m, handle)
                    AppDestination("Account details", snackbar, maxWidth = FormWidth, sticky = true, onBack = { nav.popBackStack() }) { AccountEditorScreen(m, it.arguments?.read { getLong("id") } ?: 0L) } }
                composable("categories") { settingsPaneBodies.getValue("categories").invoke { if (!nav.popBackStack()) navigate("settings") } }
                composable("category/{id}/{type}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { LedgerSettingsModel(ledger, apps) }; Events(m, handle)
                    val monthlyBudget by remember(preferences) {
                        preferences.monthlyBudget.map { it to true }
                    }.collectAsState(null to false)
                    AppDestination("Category details", snackbar, maxWidth = FormWidth, sticky = true, onBack = { nav.popBackStack() }) {
                        CategoryEditorScreen(m, it.arguments?.read { getLong("id") } ?: 0L,
                            ph.notifly.domain.model.TransactionType.valueOf(it.arguments?.read { getString("type") } ?: "EXPENSE"),
                            monthlyBudget.first, monthlyBudgetLoaded = monthlyBudget.second) } }
                composable("account-review") { settingsPaneBodies.getValue("account-review").invoke { if (!nav.popBackStack()) navigate("settings") } }
                composable("draft/{id}", arguments = listOf(navArgument("id") { type = NavType.LongType })) {
                    val m = viewModel { EditorModel(transactions, 0L, captures, ledger = ledger, apps = apps, draftId = it.arguments?.read { getLong("id") }) }; Events(m, handle)
                    EditorDestination("Review transaction", snackbar, m, appLabels) { nav.popBackStack() } }
                composable("log") { settingsPaneBodies.getValue("log").invoke { if (!nav.popBackStack()) navigate("home") } }
                composable("licenses") { settingsPaneBodies.getValue("licenses").invoke { if (!nav.popBackStack()) navigate("settings") } }
                composable("from-log/{captureId}", arguments = listOf(navArgument("captureId") { type = NavType.LongType })) {
                    val m = viewModel { EditorModel(transactions, 0L, captures, it.arguments?.read { getLong("captureId") }, ledger, apps) }; Events(m, handle)
                    EditorDestination("Add transaction", snackbar, m, appLabels) { if (!nav.popBackStack()) navigate("home") }
                }
            }
        }
        LaunchedEffect(launchRoute, launchRouteKey) { if (launchRoute != null && onboarded == true) navigate(launchRoute) }
        val locked = pinSet == true && !session.unlocked
        val navItems = listOf(
            Triple("home", "Home", Res.drawable.symbol_home),
            Triple("transactions", "Transactions", Res.drawable.symbol_receipt_long),
            Triple("bills", "Bills", Res.drawable.symbol_event_upcoming),
            Triple("insights", "Insights", Res.drawable.symbol_pie_chart),
            Triple("settings", "Settings", Res.drawable.symbol_settings),
        )
        val compact = navigationSuiteType == NavigationSuiteType.NavigationBar
        val showRail = !compact && navigationSuiteType != NavigationSuiteType.None
        val railState = rememberWideNavigationRailState()
        LaunchedEffect(locked) { if (locked) railState.collapse() }
        val railExpanded = railState.targetValue == WideNavigationRailValue.Expanded
        // The rail carries the add action, so Home and Transactions drop their own FAB beside it.
        val fabInRail = showRail && route in listOf("home", "transactions", "bills")
        val reviewCount by remember(transactions) { transactions.observeByStatus(TransactionStatus.NEEDS_REVIEW).map { it.size } }.collectAsState(0)
        val draftCount by remember(ledger) { ledger.observeDrafts().map { it.size } }.collectAsState(0)
        val billCount by remember(bills) { bills.observeBills().combine(localToday(), ::billsNeedingAttention) }.collectAsState(0)
        // Each tab flags only its own work, so one pending item never badges two tabs.
        /**
         * Returns badge data for [target], or null when no badge is needed.
         * Home shows a missing-access dot only when there are no drafts to assign.
         */
        fun attention(target: String): NavAttention? = when (target) {
            "home" -> if (draftCount > 0) NavAttention(draftCount, "$draftCount to assign an account")
                else if (!permissionAvailable) NavAttention(0, "Notification access is off") else null
            "transactions" -> reviewCount.takeIf { it > 0 }?.let { NavAttention(it, "$it to review") }
            "bills" -> billCount.takeIf { it > 0 }?.let { NavAttention(it, "$it need attention") }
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
                    if (fabInRail) ExtendedFloatingActionButton(onClick = { scope.launch { railState.collapse() }; handle(UiEvent.Navigate("edit/0")) }, expanded = railExpanded,
                        icon = { Icon(painterResource(Res.drawable.symbol_add), if (railExpanded) null else "Add transaction") },
                        text = { Text("Add transaction") }, modifier = Modifier.padding(start = 20.dp),
                        containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary)
                }
            }) {
                navItems.forEach { (target, label, icon) ->
                    WideNavigationRailItem(selected = route == target, onClick = { scope.launch { railState.collapse() }; navigate(target) }, railExpanded = railExpanded,
                        // The visible label names the item, so the icon stays silent.
                        icon = { BadgedBox(badge = { attention(target)?.let { NavBadge(it) } }) { Icon(painterResource(icon), null) } },
                        // One line that shrinks at large font scales, instead of breaking "Transactions" mid-word.
                        label = { Text(label, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = MaterialTheme.typography.labelMedium.fontSize)) })
                }
            }
            Box(Modifier.weight(1f).then(if (showRail) Modifier.consumeWindowInsets(WideNavigationRailDefaults.windowInsets.only(WindowInsetsSides.Start)) else Modifier)) {
              CompositionLocalProvider(LocalFabInRail provides fabInRail, LocalAppLocked provides locked) {
                Scaffold(contentWindowInsets = WindowInsets(0), bottomBar = {
                    if (compact) Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainer) {
                            NavigationBar(windowInsets = WindowInsets(0), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                                navItems.forEach { (target, label, icon) ->
                                    NavigationBarItem(selected = route == target, onClick = { navigate(target) },
                                        icon = { BadgedBox(badge = { attention(target)?.let { NavBadge(it) } }) { Icon(painterResource(icon), label) } },
                                        alwaysShowLabel = false)
                                }
                            }
                        }
                    }
                }) { padding -> destinations(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) }
              }
            }
          } }
            // Overlay rather than replace, so the NavHost and its back stack survive a lock.
            if (locked) LockScreen({ preferences.verifyPin(it) }, { preferences.lockoutSeconds() }, onUnlock = { session.unlocked = true },
                biometric = biometricAvailable && biometricUnlock, authenticateBiometric = authenticateBiometric)
            if (launchAnimation != null && !launchAnimation.complete) {
                LaunchSplash(launchAnimation, startLaunchAnimation, animationsEnabled, onLaunchComplete)
            }
        }
    }
    }
}

/** A [count] of 0 draws a dot; [description] is what TalkBack reads in place of the number. */
private class NavAttention(val count: Int, val description: String)

/**
 * Shows a tertiary attention badge: a dot for zero, a number otherwise, capped visually at 999+.
 * Announces [NavAttention.description] instead of the displayed count.
 */
@Composable
private fun NavBadge(attention: NavAttention) {
    val modifier = Modifier.clearAndSetSemantics { contentDescription = attention.description }
    val container = MaterialTheme.colorScheme.tertiary
    val content = MaterialTheme.colorScheme.onTertiary
    if (attention.count == 0) Badge(modifier, containerColor = container, contentColor = content)
    else Badge(modifier, containerColor = container, contentColor = content) {
        Text(if (attention.count > 999) "999+" else attention.count.toString())
    }
}

private val FormWidth = 600.dp
/** Owns an open pane editor so closing the pane releases it (and its ledger collectors); layout switches keep it. */
private class PaneEditors : ViewModel() {
    val owner = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    fun release() = owner.viewModelStore.clear()
    override fun onCleared() = release()
}
private val settingsPaneRoutes = setOf("accounts", "categories", "budgets", "account-review", "allow-list", "finance-apps", "log", "licenses")
/** True while the navigation rail shows the add-transaction action, so screens hide their own FAB. */
internal val LocalFabInRail = staticCompositionLocalOf { false }
/** Expanded search lives in its own window above the lock overlay, so screens must drop it while locked. */
internal val LocalAppLocked = staticCompositionLocalOf { false }
internal val WideWidth = 840.dp

/**
 * Wraps centered, width-limited content with a top bar and destination actions.
 * [flexible] enables a collapsing bar without a back arrow; [subtitle] is used only in that mode.
 * Otherwise, [onBack] supplies the top-bar back action. [sticky] suppresses this wrapper's snackbar host.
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
    /** A medium flexible bar that collapses as the content scrolls; for top-level screens with no back arrow. */
    flexible: Boolean = false,
    subtitle: String? = null,
    content: @Composable () -> Unit,
) {
    val actionSlot = remember { DestinationActionSlot() }
    val scrollBehavior = if (flexible) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else null
    CompositionLocalProvider(LocalDestinationActionSlot provides actionSlot) {
        Scaffold(
            modifier = if (scrollBehavior != null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
            topBar = {
                if (scrollBehavior != null) MediumFlexibleTopAppBar(title = { Text(title) },
                    subtitle = subtitle?.let { { Text(it) } }, actions = { actions(); actionSlot.action?.invoke(this) }, scrollBehavior = scrollBehavior)
                else TopAppBar(title = { Text(title) }, navigationIcon = {
                    if (onBack != null) IconTooltip("Back") { IconButton(onClick = onBack) {
                        Icon(painterResource(Res.drawable.symbol_arrow_back), "Back", modifier = mirroredIconModifier())
                    } }
                }, actions = { actions(); actionSlot.action?.invoke(this) })
            },
            snackbarHost = { if (!sticky && snackbar != null) SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.widthIn(max = maxWidth).fillMaxSize()) { content() }
            }
        }
    }
}

/** Both the top-bar arrow and system Back ask before throwing away edits. */
@Composable
private fun EditorDestination(title: String, snackbar: SnackbarHostState, model: EditorModel,
                              appLabels: Map<String, String>, paneBack: Boolean = false, exit: () -> Unit) {
    val s by model.state.collectAsState()
    var discard by rememberSaveable { mutableStateOf(false) }
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = s.dirty || paneBack, onBackCompleted = { if (s.dirty) discard = true else exit() })
    AppDestination(title, snackbar, maxWidth = FormWidth, sticky = true, onBack = { if (s.dirty) discard = true else exit() }) { EditorScreen(model, appLabels) }
    if (discard) AlertDialog(onDismissRequest = { discard = false }, title = { Text("Discard changes?") },
        text = { Text("Your edits to this transaction will be lost.") },
        confirmButton = { TextButton(onClick = { discard = false; exit() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } })
}

@Composable
private fun Events(model: ScreenModel, handle: (UiEvent) -> Unit) {
    val current by rememberUpdatedState(handle)
    LaunchedEffect(model) { model.events.collect { current(it) } }
}
