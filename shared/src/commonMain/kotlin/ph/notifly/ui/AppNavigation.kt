package ph.notifly.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.read

internal val topLevelRoutes = setOf("home", "transactions", "bills", "insights", "debts")
internal val settingsPaneRoutes = setOf("appearance", "notifications", "accounts", "categories", "tags", "merchant-rules", "notification-templates", "budgets", "pay-schedule", "account-review", "allow-list", "finance-apps", "log", "capture-health", "licenses", "bug-report")
/** Secondary screens with nothing unsaved. A route missing from here and [topLevelRoutes] counts as a form. */
internal val readOnlyRoutes = setOf("setup-guide", "appearance", "notifications", "settings", "debt/{id}", "debt-payoff", "goals", "goal/{id}", "planner", "accounts", "categories", "tags", "merchant-rules", "notification-templates", "budgets", "pay-schedule", "spendable", "allow-list", "finance-apps", "licenses", "log", "capture-health")

/** The bill pane, budgets, pay schedule or bug report editor on screen. */
internal class EditorGuard(val dirty: () -> Boolean, val discard: () -> Unit)

/** A move waiting for the person to discard a dirty side pane ([pane]), covered form ([form]) or visible [editor]. */
internal class HeldLeave(val pane: Boolean, val form: Boolean, val editor: EditorGuard? = null, val move: () -> Unit)

/** Reports and queues that [readOnlyRoutes] leaves out: they hold no typed input, so a tab tap over one has nothing to ask about. */
private val noInputRoutes = setOf("insights/category/{id}", "insights/fees", "year/{year}", "weekly-summary", "report", "bill-review", "account-review", "sync-review", "todo/{id}")

/** The Settings panes with typed fields; the rest only list things. */
private val draftSettingsPanes = setOf("budgets", "pay-schedule", "bug-report")

/** Owns route-return rules and adaptive pane selection; destination construction stays with the app. */
internal class AppNavigation(
    val controller: NavHostController,
    private val wide: Boolean,
    val transactionPane: MutableState<Long?>,
    val billPane: MutableState<String?>,
    val settingsPane: MutableState<String?>,
    val debtPane: MutableState<Long?>,
    /** Kept here, not read from the pane editor, because a screen over the list stops composing it. */
    val paneDirty: MutableState<Boolean> = mutableStateOf(false),
    /** A set, because a screen transition composes the old and new editor together. */
    val editorGuards: MutableSet<EditorGuard> = mutableSetOf(),
) {
    var held by mutableStateOf<HeldLeave?>(null)
        private set
    /** A visible inline form can protect its unsaved fields before any destination change. */
    var beforeNavigate: ((() -> Unit) -> Boolean)? = null
    private val route get() = controller.currentDestination?.route?.substringBefore('?')

    val canClosePane get() = hasPane(route)

    private fun hasPane(route: String?) = when (route) {
        "bills" -> billPane.value != null
        "debts" -> debtPane.value != null
        "settings" -> settingsPane.value != null
        else -> false
    }

    fun closePane() {
        when (route) {
            "bills" -> billPane.value = null
            "debts" -> debtPane.value = null
            "settings" -> settingsPane.value = null
        }
    }

    fun open(target: String) {
        if (beforeNavigate?.invoke { open(target) } == true) return
        if (target == "bills" && route == "bill/{id}" &&
            controller.previousBackStackEntry?.destination?.route?.substringBefore('?') == "bill-review") {
            controller.popBackStack()
            return
        }
        when {
            route == "transactions" && target == "transaction-added" -> transactionPane.value = null
            wide && route == "transactions" && target.startsWith("edit/") -> transactionPane.value = target.removePrefix("edit/").toLongOrNull()
            route == "transactions" && target == "transactions" -> transactionPane.value = null
            wide && route == "bills" && target.startsWith("bill/") -> billPane.value = target
            route == "bills" && target == "bills" -> billPane.value = null
            wide && route == "debts" && target.startsWith("debt/") -> debtPane.value = target.removePrefix("debt/").toLongOrNull()
            route == "debts" && target == "debts" -> debtPane.value = null
            wide && route == "settings" && target in settingsPaneRoutes -> settingsPane.value = target
            route == "settings" && target == "settings" -> settingsPane.value = null
            else -> navigate(target)
        }
    }

    private fun isForm(entry: NavBackStackEntry?) = entry?.destination?.route?.substringBefore('?')
        // Budgets and Pay schedule keep the rail but hold unsaved drafts.
        .let { hasPane(it) || it != null && it !in topLevelRoutes && (it !in readOnlyRoutes || it == "budgets" || it == "pay-schedule") }

    /** Narrower than [isForm], which also protects a pane's selection: only what may hold typed input. */
    private fun mayHoldInput(entry: NavBackStackEntry) = when (val route = entry.destination.route?.substringBefore('?')) {
        "debts" -> false
        "settings" -> settingsPane.value in draftSettingsPanes
        else -> route !in noInputRoutes && isForm(entry)
    }

    /** The entries a move to a top-level [target] would pop, the current one last. */
    private fun popped(target: String): List<NavBackStackEntry> {
        if (target == route || target.substringBefore('?') !in topLevelRoutes) return emptyList()
        val stack = controller.navigatorProvider.getNavigator<ComposeNavigator>("composable").backStack.value
        // A child returning to a plain top-level target reuses that entry, so nothing under it is popped.
        val kept = if (route !in topLevelRoutes && target in topLevelRoutes)
            stack.indexOfLast { it.destination.route?.substringBefore('?') == target } + 1 else 0
        return stack.drop(kept)
    }

    private fun dropsDirtyPane(popped: List<NavBackStackEntry>) = transactionPane.value != null && paneDirty.value &&
        popped.any { it.destination.route?.substringBefore('?') == "transactions" }

    private fun holdPane(target: String, move: () -> Unit) =
        dropsDirtyPane(popped(target)).also { if (it) held = HeldLeave(pane = true, form = false, move = move) }

    private fun dirtyEditor() = editorGuards.firstOrNull { it.dirty() }

    /** A bottom bar or rail tap. */
    fun tab(target: String) {
        val popped = popped(target)
        val pane = dropsDirtyPane(popped)
        // Only screens under the current one: tabs on a form itself (Budgets) are left as they were.
        val form = popped.dropLast(1).any(::mayHoldInput)
        val editor = if (popped.isEmpty()) null else dirtyEditor()
        if (pane || form || editor != null) held = HeldLeave(pane, form, editor) { navigate(target) } else navigate(target)
    }

    /** Like [open], for taps outside an editor: its own saves and splits call [open] and never ask. */
    fun openFromList(target: String) {
        val selected = transactionPane.value
        if (wide && route == "transactions" && target.startsWith("edit/") && selected != null && paneDirty.value &&
            target != "edit/$selected") held = HeldLeave(pane = true, form = false) { open(target) }
        else {
            val replaces = wide && when (route) {
                "bills" -> target.startsWith("bill/") && target != billPane.value
                "settings" -> target in settingsPaneRoutes && target != settingsPane.value
                else -> false
            }
            val editor = if (replaces) dirtyEditor() else null
            if (editor != null) held = HeldLeave(pane = false, form = false, editor) { open(target) } else open(target)
        }
    }

    /** Shows the list behind an Undo message for row [id]; unsaved edits to another row stay open beside it. */
    fun showUndo(id: Long) {
        if (!paneDirty.value || transactionPane.value == id) transactionPane.value = null
        navigate("transactions")
    }

    fun keepEditing() { held = null }

    fun discardAndLeave() {
        val leave = held ?: return
        held = null
        if (leave.pane) { transactionPane.value = null; paneDirty.value = false }
        leave.editor?.discard?.invoke()
        leave.move()
    }

    /**
     * Opens a shortcut, widget, reminder or share [target]. Over a form or side pane it stacks, so Back returns to the unsaved
     * fields instead of dropping them, and a form already open for [target] stays as it is.
     */
    fun launch(target: String) {
        val id = controller.currentBackStackEntry?.arguments?.read { getLongOrNull("id") }
        if (route?.replace("{id}", "$id") == target) return
        if (route == "transactions" && target == "edit/0" && transactionPane.value == 0L) return
        when {
            isForm(controller.currentBackStackEntry) -> controller.navigate(target)
            // Back to the form first: it may be what [target] asks for, and single-top would keep the old list's filter.
            // A transaction open in this list's side pane would be lost with the list, so Add stacks over it instead.
            isForm(controller.previousBackStackEntry) && route == "transactions" && transactionPane.value != null &&
                !target.startsWith("transactions") -> controller.navigate(target)
            isForm(controller.previousBackStackEntry) -> {
                if (holdPane(target) { launch(target) }) return
                if (beforeNavigate?.invoke { launch(target) } == true) return
                controller.popBackStack()
                launch(target)
            }
            else -> if (!holdPane(target) { launch(target) }) navigate(target)
        }
    }

    /** Swaps a fresh Add form for another kind of record, so Back returns to where Add was opened. */
    fun replaceAdd(target: String) {
        if (beforeNavigate?.invoke { replaceAdd(target) } == true) return
        if (route == "edit/{id}") controller.popBackStack()
        else {
            transactionPane.value = null
            paneDirty.value = false
        }
        // Not single-top: a form underneath of the same kind must keep its fields.
        controller.navigate(target)
    }

    fun navigate(target: String) {
        if (beforeNavigate?.invoke { navigate(target) } == true) return
        // A finished new entry goes back to the screen Add was opened from.
        if (target == "transaction-added") {
            if (route == "edit/{id}" && controller.popBackStack()) return
            navigate("transactions")
            return
        }
        if (target == "todo-deleted") {
            if (route == "todo-edit/{id}") controller.popBackStack()
            if (route == "todo/{id}") {
                if (controller.popBackStack()) return
            } else if (route != null) return
            navigate("planner")
            return
        }
        // A finished template editor returns to the list it was opened from instead of stacking another list.
        if (target == "notification-templates" && route == "notification-template/{id}") {
            if (controller.popBackStack("notification-templates", inclusive = false)) return
            controller.navigate(target) { launchSingleTop = true; popUpTo("notification-template/{id}?sourceApp={sourceApp}") { inclusive = true } }
            return
        }
        if (route == target) return
        if (target == "goals" && route == "goal/{id}") {
            if (!controller.popBackStack("goals", inclusive = false)) {
                controller.navigate(target) { popUpTo("goal/{id}") { inclusive = true }; launchSingleTop = true }
            }
            return
        }
        if (target == "account/0" && route?.startsWith("onboarding/") == true) {
            controller.navigate("home") { popUpTo(controller.graph.id) { inclusive = false } }
        }
        // The setup guide opens these lists as a step; only editors over Settings return to it.
        if (target in listOf("accounts", "categories") && route != "setup-guide" &&
            controller.previousBackStackEntry?.destination?.route?.substringBefore('?') == "settings") {
            controller.popBackStack("settings", inclusive = false)
            return
        }
        if (target.startsWith("debt/") && route in listOf("debt-edit/{id}", "pay-debt/{id}", "debt-review/{token}")) {
            controller.popBackStack()
            controller.navigate(target) { launchSingleTop = true; popUpTo("debt/{id}") { inclusive = true } }
            return
        }
        // To-do and note editors return to wherever they were opened: Home, the carousel or the planner.
        if (target.startsWith("planner") && route in listOf("todo-edit/{id}", "note-edit/{id}")) {
            if (controller.popBackStack()) return
        }
        // Single-top would reuse this entry and its loaded editor; a split's child needs a fresh one.
        if (target.startsWith("edit/") && route == "edit/{id}") {
            controller.popBackStack()
            controller.navigate(target)
            return
        }
        if (target.startsWith("goal/") && route == "goal-edit/{id}") {
            controller.popBackStack()
            controller.navigate(target) { launchSingleTop = true; popUpTo("goal/{id}") { inclusive = true } }
            return
        }
        if ((target == "accounts" && route == "account/{id}") ||
            (target == "categories" && route == "category/{id}/{type}")) {
            if (controller.popBackStack(target, inclusive = false)) return
            if (target == "accounts" && controller.popBackStack()) return
        }
        // The archive checklist opens an account's review list over its editor, so Back returns to the unsaved form.
        if (route == "account/{id}" && target.startsWith("transactions?filter=review:")) {
            controller.navigate(target)
            return
        }
        // Saving an existing transaction returns to wherever it was opened (a filtered list, an account sheet on Home),
        // and a new one opened over a form returns to that form.
        if (target == "transactions" && route == "edit/{id}" &&
            ((controller.currentBackStackEntry?.arguments?.read { getLong("id") } ?: 0L) != 0L ||
                isForm(controller.previousBackStackEntry)) && controller.popBackStack()) return
        // Returning from a child (editor) to a plain top-level target reuses its back stack entry, keeping filters and scroll.
        if (target in topLevelRoutes && route !in topLevelRoutes) {
            val pattern = if (target == "transactions") "transactions?filter={filter}" else target
            if (controller.popBackStack(pattern, inclusive = false)) return
        }
        controller.navigate(target) {
            launchSingleTop = true
            if (target.substringBefore('?') in topLevelRoutes) popUpTo(controller.graph.id) { inclusive = false }
        }
    }
}

/** The same saveable slots remain selected across window changes, with a fresh controller for each data mode. */
@Composable
internal fun rememberAppNavigation(demo: Boolean, wide: Boolean): AppNavigation {
    val controller = key(demo) { rememberNavController() }
    val transactionPane = rememberSaveable(demo) { mutableStateOf<Long?>(null) }
    val billPane = rememberSaveable(demo) { mutableStateOf<String?>(null) }
    val settingsPane = rememberSaveable(demo) { mutableStateOf<String?>(null) }
    val debtPane = rememberSaveable(demo) { mutableStateOf<Long?>(null) }
    val paneDirty = rememberSaveable(demo) { mutableStateOf(false) }
    val editorGuards = remember(demo) { mutableSetOf<EditorGuard>() }
    return remember(controller, wide) { AppNavigation(controller, wide, transactionPane, billPane, settingsPane, debtPane, paneDirty, editorGuards) }
}
