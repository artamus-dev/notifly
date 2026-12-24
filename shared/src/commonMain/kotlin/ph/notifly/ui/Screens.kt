@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi::class)

package ph.notifly.ui

import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import com.mikepenz.aboutlibraries.ui.compose.m3.LibrariesContainer
import com.mikepenz.aboutlibraries.ui.compose.produceLibraries
import com.mikepenz.aboutlibraries.ui.compose.LibraryDefaults
import com.mikepenz.aboutlibraries.ui.compose.m3.style.m3VariantColors
import com.mikepenz.aboutlibraries.ui.compose.style.LicenseHueResolver

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffold
import androidx.compose.material3.adaptive.layout.SupportingPaneScaffoldDefaults
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.calculateThreePaneScaffoldValue
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.foundation.text.input.clearText
import androidx.window.core.layout.WindowSizeClass
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.zIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlin.math.abs
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.ThemeMode
import ph.notifly.ui.theme.hint
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.balance
import ph.notifly.ui.theme.tray

private val FAB_HEIGHT = 56.dp
private val FAB_MARGIN = 16.dp
internal val FAB_CLEARANCE: androidx.compose.ui.unit.Dp
    @Composable get() = FAB_HEIGHT + FAB_MARGIN * 2 + LocalBottomNavigationClearance.current
/** Account tiles Home shows before "Show all". */
private const val HOME_ACCOUNT_LIMIT = 6
internal const val SWIPE_THRESHOLD = 0.6f

/** Shared by swipeable rows: confirm from the start, a delete that deepens toward [SWIPE_THRESHOLD] from the end. */
@Composable
internal fun SwipeActionBackground(state: SwipeToDismissBoxState) {
    val toConfirm = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
    var width by remember { mutableFloatStateOf(0f) }
    val offset = try { state.requireOffset() } catch (_: IllegalStateException) { 0f }
    val fraction = if (width == 0f) 0f else (abs(offset) / (width * SWIPE_THRESHOLD)).coerceIn(0f, 1f)
    val scheme = MaterialTheme.colorScheme
    val accents = MaterialTheme.accents
    Box(
        Modifier.fillMaxSize().onSizeChanged { width = it.width.toFloat() }.clip(MaterialTheme.shapes.large)
            .background(if (state.currentValue == SwipeToDismissBoxValue.Settled && state.targetValue == SwipeToDismissBoxValue.Settled) scheme.surface
                else if (toConfirm) accents.confirmed else lerp(scheme.errorContainer, scheme.error, fraction))
            .padding(horizontal = Space.xxl),
        contentAlignment = if (toConfirm) Alignment.CenterStart else Alignment.CenterEnd,
    ) { Icon(if (toConfirm) painterResource(Res.drawable.symbol_check) else painterResource(Res.drawable.symbol_delete),
        contentDescription = null, tint = if (toConfirm) accents.onConfirmed
        else lerp(scheme.onErrorContainer, scheme.onError, fraction)) }
}
// The brand's full-width call to action.
private val WideButton = Modifier.fillMaxWidth().heightIn(min = 56.dp)

/** Rows narrower than this stack the amount under the title so the title keeps its width. */
internal val TransactionRowStackWidth = 420.dp
internal val LocalUnverifiedMessagingPackages = staticCompositionLocalOf<Set<String>> { emptySet() }

@Composable
internal fun UnverifiedSourceBadge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        shape = MaterialTheme.shapes.small,
    ) {
        Text("Unverified source", style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = Space.sm, vertical = Space.xs))
    }
}

/**
 * Displays a transaction; [selectionMode] routes taps to [onToggleSelection] and hides confirmation.
 * Otherwise taps open the row, long presses call [onLongClick], and review rows can expose [confirm].
 * [appLabels] maps package names to display labels.
 * [trailingAction] adds a secondary action outside selection mode.
 * [stackAmount] places the amount below the supporting text to leave more room in narrow rows.
 * [chipsBelow] drops the category, account and status from view when chips and a group heading already show them;
 * the spoken description keeps all three.
 */
@Composable
fun TransactionRow(
    transaction: Transaction,
    appLabels: Map<String, String>,
    open: () -> Unit,
    confirm: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelection: () -> Unit = {},
    onLongClick: (() -> Unit)? = null,
    accountNames: Map<Long, String> = emptyMap(),
    hideAmount: Boolean = false,
    accountIcons: Map<Long, String> = emptyMap(),
    stackAmount: Boolean = false,
    trailingAction: (@Composable () -> Unit)? = null,
    reviewIssue: String? = null,
    chipsBelow: Boolean = false,
) {
    val needsReconciliation = stringResource(Res.string.sync_needs_reconciliation).takeIf { transaction.id in LocalSyncAttention.current.reconcileIds }
    val issue = listOfNotNull(needsReconciliation, reviewIssue).joinToString(" · ").ifEmpty { null }
    val color = when (transaction.type) {
        TransactionType.INCOME -> MaterialTheme.accents.income
        TransactionType.EXPENSE -> MaterialTheme.accents.expense
        TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val accountName = accountNames[transaction.accountId].orEmpty()
    val needsReview = transaction.status != TransactionStatus.CONFIRMED
    val statusLabel = when (transaction.status) {
        TransactionStatus.DUPLICATE -> stringResource(Res.string.transaction_duplicate)
        TransactionStatus.NEEDS_REVIEW -> "Needs review"
        TransactionStatus.CONFIRMED -> "Confirmed"
    }
    val sourceApp = transaction.sourceApp?.let { appLabels[it] ?: it }
    val unverifiedSource = needsReview && transaction.sourceApp?.let { it in LocalUnverifiedMessagingPackages.current } == true
    val occurredOn = transaction.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date
    // Manual rows show the app's mark; others show the account, so only a transfer's destination needs naming in text.
    val manual = transaction.sourceApp == null
    val supportingText = listOfNotNull(
        transaction.toAccountId?.let { "$accountName → ${accountNames[it].orEmpty()}" } ?: transaction.category.takeIf { !chipsBelow && it.isNotBlank() },
        accountName.takeIf { !chipsBelow && manual && transaction.toAccountId == null && it.isNotBlank() },
        sourceApp?.let { "via $it" }).joinToString(" · ")
    // One readout in a fixed order; the slots below are cleared so TalkBack doesn't read them a second time.
    val description = listOfNotNull(
        transaction.title,
        if (hideAmount) "Amount hidden" else money(transaction.amountMinor, transaction.currency) + " " + transaction.type.name.lowercase(),
        transaction.toAccountId?.let { "$accountName to ${accountNames[it].orEmpty()}" } ?: accountName.takeIf { it.isNotBlank() },
        transaction.category.takeIf { it.isNotBlank() && transaction.toAccountId == null },
        shortDate(occurredOn),
        statusLabel,
        "Unverified source".takeIf { unverifiedSource },
        issue,
    ).joinToString(", ")
    val leading: @Composable () -> Unit = {
        Crossfade(selected, Modifier.clearAndSetSemantics {}, label = "avatar") { checked ->
            if (checked) Icon(painterResource(Res.drawable.symbol_check_circle), contentDescription = null,
                Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            else if (manual) NotiflyAvatar()
            else AppIcon(accountIcons[transaction.accountId] ?: transaction.sourceApp, accountName.ifBlank { sourceApp ?: transaction.title })
        }
    }
    val container by animateColorAsState(
        if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f) else ListItemDefaults.colors().containerColor,
        label = "selection",
    )
    val colors = ListItemDefaults.colors(containerColor = container, selectedContainerColor = container)
    val amount: @Composable () -> Unit = {
        Text((if (transaction.type == TransactionType.INCOME) "+" else if (transaction.type == TransactionType.EXPENSE) "−" else "") + money(transaction.amountMinor, transaction.currency),
            style = MaterialTheme.typography.titleMedium.tabular(), color = color, modifier = Modifier.clearAndSetSemantics {}.then(hiddenMoneyModifier(hideAmount)))
    }
    val supporting: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            val tertiary = MaterialTheme.colorScheme.tertiary
            if (unverifiedSource) UnverifiedSourceBadge(Modifier.clearAndSetSemantics {})
            val showStatus = needsReview && !chipsBelow
            if (supportingText.isNotEmpty() || showStatus) Text(buildAnnotatedString {
                append(supportingText)
                if (showStatus) {
                    if (supportingText.isNotEmpty()) append(" · ")
                    withStyle(SpanStyle(color = tertiary)) { append(statusLabel) }
                }
            }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clearAndSetSemantics {}, maxLines = 2, overflow = TextOverflow.Ellipsis)
            issue?.let { Text(it, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clearAndSetSemantics {}) }
            if (stackAmount) amount()
        }
    }
    val trailing: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!stackAmount) amount()
                Column(Modifier.width(56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(shortDate(occurredOn), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics {})
                    if (!selectionMode && needsReview && confirm != null) {
                        IconTooltip("Confirm ${transaction.title}") {
                            IconButton(onClick = confirm, modifier = Modifier.size(48.dp).semantics { contentDescription = "Confirm ${transaction.title}" }) {
                                StatusMark(confirmed = false)
                            }
                        }
                    } else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { StatusMark(confirmed = !needsReview) }
                }
                if (!selectionMode) trailingAction?.invoke()
            }
    }
    val rowModifier = modifier.fillMaxWidth()
        .semantics { contentDescription = description }
    if (selectionMode) {
        ListItem(checked = selected, onCheckedChange = { onToggleSelection() }, modifier = rowModifier, colors = colors,
            leadingContent = leading, supportingContent = supporting, trailingContent = trailing,
            content = { Text(transaction.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {}) })
    } else {
        ListItem(onClick = open, onLongClick = onLongClick, onLongClickLabel = "Select transaction",
            modifier = rowModifier, colors = colors, leadingContent = leading, supportingContent = supporting,
            trailingContent = trailing, content = { Text(transaction.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {}) })
    }
}

/**
 * Shows confirmed balances, separate pending amounts, review actions, and editable, reorderable accounts.
 * Recent activity gets its own scrollable pane when the adaptive layout allows two horizontal panes.
 * [listeningApps] contains display labels used in the empty state; [requestAccess] opens notification access setup.
 * [settled] is false while Home is entering or leaving, such as under a predictive-back preview.
 * [setupCard] sits below the review row and the next bill; callers pass it only while the setup guide has something to show.
 * [planner] adds the to-do and note cards that swipe alongside Goals.
 */
@Composable
fun HomeScreen(model: HomeModel, appLabels: Map<String, String> = emptyMap(),
               snackbar: SnackbarHostState? = null, demo: Boolean = false,
               listeningApps: List<String> = emptyList(), accessOn: Boolean = true, requestAccess: () -> Unit = {},
               settled: Boolean = true, goals: List<GoalStatus> = emptyList(), animated: Boolean = true,
               setupCard: (@Composable () -> Unit)? = null, goalsModel: GoalsModel? = null, planner: PlannerModel? = null,
               spendableCard: (@Composable () -> Unit)? = null) {
    val s by model.state.collectAsState()
    val plannerState = planner?.state?.collectAsState()?.value
    val read by model.readState.collectAsState()
    val saving by model.savingOrder.collectAsState(false)
    // Archived accounts keep naming their rows but get no tile; both totals still count them.
    val homeAccounts = remember(s.accounts) { s.accounts.filterNot { it.account.archived } }
    val currentAccounts by rememberUpdatedState(homeAccounts)
    val pendingRows = s.rows.filter { it.status != TransactionStatus.CONFIRMED }
    val pendingTotal = pendingNet(pendingRows, s.accounts)
    val gridState = rememberLazyGridState()
    val drag = remember(gridState) { HomeAccountDrag(gridState) }
    var reordering by remember { mutableStateOf(false) }
    var showAllAccounts by rememberSaveable { mutableStateOf(false) }
    // Locked balances stay masked until their lock is tapped; not saved, so they mask again next launch.
    var revealedIds by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var openAccountId by rememberSaveable { mutableStateOf<Long?>(null) }
    val openAccount = openAccountId?.let { id -> s.accounts.find { it.account.id == id } }
    val accounts = drag.order?.let { preview ->
        homeAccountOrder(homeAccounts, preview.map { it.account.id })
    } ?: homeAccounts
    val balances = remember(accounts) { accounts.map { money(it.estimate, it.account.currency) } }
    val density = LocalDensity.current
    val edge = with(density) { 64.dp.toPx() }
    val scrollStep = with(density) { 12.dp.toPx() }
    LaunchedEffect(drag.draggedId) {
        while (drag.draggedId != null) {
            withFrameNanos { }
            drag.scrollAtEdge(edge, scrollStep)
        }
    }
    LaunchedEffect(homeAccounts.map { it.account.id }.toSet()) {
        if (drag.draggedId != null && drag.order?.map { it.account.id }?.toSet() != homeAccounts.map { it.account.id }.toSet()) drag.cancel()
        if (homeAccounts.size < 2) reordering = false
    }
    fun finishReordering() { drag.cancel(); reordering = false }
    ReorderBackHandler(reordering, ::finishReordering)
    // Stays open across opening a row, so Back from the editor returns to this account's history.
    // Hidden until Home settles: the sheet is its own window, and composing it under a predictive-back
    // preview puts it over the editor and cancels the gesture.
    if (settled) openAccount?.let { account ->
        val id = account.account.id
        val batchBusy by model.batchBusy.collectAsState()
        AccountSheet(account, s.rows, s.accounts.associate { it.account.id to it.account.name }, s.hideAmounts, s.loaded,
            split = account.debtSplit(s.unbilled[id]),
            statements = remember(account, s.statements, s.rows, s.today) {
                if (account.account.type == AccountType.CARD)
                    statementStatuses(account.account, s.statements, s.rows, s.today, TimeZone.currentSystemDefault())
                else emptyList()
            },
            unbilledMinor = s.unbilled[id] ?: 0L, today = s.today,
            estimateOn = { day -> statementEstimate(account.account, s.rows, s.cardPlans, day, TimeZone.currentSystemDefault()) },
            saveStatement = model::saveStatement, deleteStatement = model::deleteStatement,
            payCard = { amount -> openAccountId = null; model.navigate("pay-card/$id" + (amount?.let { "?amount=$it" } ?: "")) },
            dismiss = { openAccountId = null }, open = { model.navigate("edit/${it.id}") }, confirm = model::confirmInPlace,
            details = { openAccountId = null; model.navigate("account/$id") },
            batchBusy = batchBusy, deleteReview = { ids, done -> model.deleteAccountReview(id, ids, done) },
            adjust = { target, record -> model.adjustBalance(id, target, record) }, reset = { model.setBalance(id, null) },
            reconcile = if (account.account.currency == "PHP") ({ model.navigate("reconcile/$id"); Unit }) else null)
    }
    Scaffold(
        floatingActionButton = { AddTransactionFab(expanded = LocalBottomNavigationClearance.current == 0.dp && !gridState.canScrollBackward) { model.navigate("edit/0") } },
        topBar = {
            Column {
                TopAppBar(title = { Wordmark(if (demo) "DEMO" else null) }, actions = { UndoAction(); SettingsAction() })
                ReadErrorBanner(read.failed && read.loaded, model::retryRead, Modifier.padding(horizontal = Space.lg))
            }
        },
        snackbarHost = { if (snackbar != null) AppSnackbarHost(snackbar) },
    ) { padding ->
      // On two panes, recent activity moves beside the balance and accounts instead of below them.
      val directive = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo())
      val twoPane = directive.maxHorizontalPartitions > 1
      val syncAttention = LocalSyncAttention.current
      val main: @Composable () -> Unit = {
        LazyVerticalGrid(columns = GridCells.Adaptive(180.dp * maxOf(1f, LocalDensity.current.fontScale)),
            modifier = Modifier.fillMaxSize().padding(horizontal = Space.lg)
                .onGloballyPositioned { drag.coordinates = it }
                .accountDragGestures(drag, reordering && !saving, { currentAccounts }, model::reorderAccounts),
            state = gridState, horizontalArrangement = Arrangement.spacedBy(Space.md),
            contentPadding = PaddingValues(bottom = FAB_CLEARANCE)) {
            item(key = "balance", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.padding(bottom = Space.sm)) { BalanceHero(s.net, pendingRows.size, pendingTotal, s.locked, s.lockedAccounts, s.otherCurrencies, s.hideAmounts, s.loaded, model::hideAmounts) }
            }
            if (syncAttention.any) item(key = "sync-review", span = { GridItemSpan(maxLineSpan) }) {
                SyncAttentionLine { model.navigate("sync-review") }
            }
            // Nothing to review means no section; the hero's pending line already says so.
            if (pendingRows.size + s.detectedBills + s.drafts > 0) item(key = "reviews", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.animateItem()) { HomeReviews(pendingRows.size, s.detectedBills, s.drafts, model::navigate) }
            }
            item(key = "next-bill", span = { GridItemSpan(maxLineSpan) }) {
                NextBillLine(s.nextBill, 0, s.hideAmounts) { model.navigate("bills") }
            }
            if (setupCard != null) item(key = "setup-guide", span = { GridItemSpan(maxLineSpan) }) { setupCard() }
            if (spendableCard != null) item(key = "spendable", span = { GridItemSpan(maxLineSpan) }) { spendableCard() }
            // To-do periods lead, then Goals and Notes; see homeCards.
            val goalsCard: (@Composable () -> Unit)? = if (goals.isEmpty()) null else { {
                HomeGoalsCard(goals.take(3), s.hideAmounts, animated, goalsModel?.takeIf { settled }) { model.navigate(it) }
            } }
            val cards = homeCards(goalsCard, plannerState?.copy(hideAmounts = s.hideAmounts), planner?.takeIf { settled }, animated, model::navigate)
            if (cards.isNotEmpty()) item(key = "goals", span = { GridItemSpan(maxLineSpan) }) { HomeCarousel(cards) }
            if (accounts.isNotEmpty()) {
                item(key = "accounts-heading", span = { GridItemSpan(maxLineSpan) }) {
                    AccountsHeader(s.net, s.hideAmounts, s.loaded, accounts.size >= 2, reordering,
                        autoSort = { drag.cancel(); model.autoSortAccounts() }) {
                        if (reordering) finishReordering() else { openAccountId = null; reordering = true }
                    }
                }
                items(if (showAllAccounts || reordering) accounts else accounts.take(HOME_ACCOUNT_LIMIT), key = { "account:" + it.account.id }) { account ->
                    val id = account.account.id
                    val index = accounts.indexOfFirst { it.account.id == id }
                    val dragging = drag.draggedId == id
                    val tileModifier = Modifier.padding(top = 12.dp).zIndex(if (dragging) 1f else 0f)
                        .animateItem(placementSpec = if (dragging) null else androidx.compose.animation.core.spring())
                        .graphicsLayer {
                            val offset = drag.translation(id)
                            translationX = offset.x
                            translationY = offset.y
                        }
                        .semantics {
                            if (reordering) {
                                stateDescription = "Position ${index + 1} of ${accounts.size}"
                                liveRegion = LiveRegionMode.Polite
                                customActions = if (saving || drag.draggedId != null) emptyList() else buildList {
                                    fun move(to: Int): Boolean {
                                        model.reorderAccounts(accounts.toMutableList().apply { add(to, removeAt(index)) }.map { it.account.id })
                                        return true
                                    }
                                    if (index > 0) add(CustomAccessibilityAction("Move earlier") { move(index - 1) })
                                    if (index < accounts.lastIndex) add(CustomAccessibilityAction("Move later") { move(index + 1) })
                                }
                            }
                        }
                    AccountTile(account, balances, s.hideAmounts, s.loaded, reordering, id in revealedIds,
                        toggleReveal = { revealedIds = if (id in revealedIds) revealedIds - id else revealedIds + id }, tileModifier,
                        handleModifier = Modifier.onGloballyPositioned { drag.handles[id] = it },
                        edit = { openAccountId = account.account.id })
                    DisposableEffect(id) { onDispose { drag.handles.remove(id) } }
                }
                if (accounts.size > HOME_ACCOUNT_LIMIT && !reordering) item(key = "accounts-more", span = { GridItemSpan(maxLineSpan) }) {
                    TextButton(onClick = { showAllAccounts = !showAllAccounts }, modifier = Modifier.padding(top = Space.sm)) {
                        Text(if (showAllAccounts) "Show fewer" else "Show all ${accounts.size} accounts")
                        Icon(painterResource(Res.drawable.symbol_expand_more), contentDescription = null,
                            modifier = Modifier.padding(start = Space.xs).size(18.dp).rotate(if (showAllAccounts) 180f else 0f))
                    }
                }
            }
            if (!twoPane) item(key = "recent", span = { GridItemSpan(maxLineSpan) }) {
                HomeRecent(s, appLabels, accessOn, listeningApps, requestAccess, model)
            }
        }
      }
      BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
        val paneWidth = (maxWidth - directive.horizontalPartitionSpacerSize) / 2
        if (read.failed && !read.loaded) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else if (!twoPane) main()
        else SupportingPaneScaffold(directive,
            calculateThreePaneScaffoldValue(directive.maxHorizontalPartitions, SupportingPaneScaffoldDefaults.adaptStrategies(), null),
            mainPane = { AnimatedPane(Modifier.preferredWidth(paneWidth)) { main() } },
            supportingPane = { AnimatedPane(Modifier.preferredWidth(paneWidth)) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(horizontal = Space.lg).padding(bottom = FAB_CLEARANCE)) {
                    HomeRecent(s, appLabels, accessOn, listeningApps, requestAccess, model)
                }
            } })
      }
    }
}

@Composable
private fun HomeGoalsCard(goals: List<GoalStatus>, hidden: Boolean, animated: Boolean, goalsModel: GoalsModel?, navigate: (String) -> Unit) {
    HomeCardFrame("Goals", action = {
        TextButton(onClick = { navigate("goals") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("See all") }
    }, footer = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { navigate("goal-edit/0") }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Add goal") }
        }
    }) {
        goals.forEach { status -> key(status.goal.id) {
            // Without a goals model (previews, tests, or while Home is entering or leaving) a tap opens the goal directly;
            // dropping the model also closes an open menu so its popup window never outlives Home.
            var menu by remember(goalsModel) { mutableStateOf(false) }
            Box {
                HomeGoalRow(status, hidden, animated, if (goalsModel != null) "Show actions" else "Open goal") {
                    if (goalsModel != null) menu = true else navigate("goal/${status.goal.id}")
                }
                if (goalsModel != null) GoalQuickMenu(goalsModel, status, hidden, menu) { menu = false }
            }
        } }
    }
}

@Composable
private fun HomeGoalRow(status: GoalStatus, hidden: Boolean, animated: Boolean, clickLabel: String, open: () -> Unit) {
    val percent = (status.savedMinor.coerceAtMost(status.goal.targetMinor) * 100 / status.goal.targetMinor).toInt()
    val fraction by animateFloatAsState(status.fraction, if (animated) spring(stiffness = Spring.StiffnessLow) else snap())
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = clickLabel, onClick = open).heightIn(min = 48.dp).padding(vertical = Space.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Column(Modifier.weight(1f)) {
                Text(status.goal.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(planLine(status, hidden), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("$percent%", style = MaterialTheme.typography.titleSmall.tabular())
        }
        LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = Space.xs).height(4.dp),
            color = MaterialTheme.colorScheme.primary, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)
    }
}

/** Shows the first five supplied rows, or capture setup guidance when empty; amounts stack below text under 420 dp. */
@Composable
private fun HomeRecent(s: LedgerState, appLabels: Map<String, String>, accessOn: Boolean,
                       listeningApps: List<String>, requestAccess: () -> Unit, model: HomeModel) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val stackAmount = maxWidth < TransactionRowStackWidth
    Column {
        SectionHeader("Recent") {
            if (s.rows.isNotEmpty()) TextButton(onClick = { model.navigate("transactions") }) { Text("See all") }
        }
        s.rows.take(5).forEach { t ->
            key(t.id) {
                TransactionRow(t, appLabels, { model.navigate("edit/${t.id}") },
                    accountNames = s.accounts.associate { it.account.id to it.account.name },
                    accountIcons = accountIcons(s.accounts.map { it.account }), hideAmount = s.hideAmounts,
                    stackAmount = stackAmount,
                    confirm = if (t.status == TransactionStatus.NEEDS_REVIEW) { { model.confirm(t) } } else null)
            }
        }
        if (s.rows.isEmpty()) when {
            !accessOn -> EmptyState("Nothing counts until you do.",
                "Notification access is off, so payment alerts can't become drafts yet. You can still add transactions manually.") {
                FilledTonalButton(onClick = requestAccess) { Text("Turn on access") }
            }
            listeningApps.isEmpty() -> EmptyState("Nothing counts until you do.",
                "No apps chosen yet. Pick the bank and wallet apps whose payment alerts should become drafts.") {
                FilledTonalButton(onClick = { model.navigate("allow-list") }) { Text("Choose apps") }
            }
            else -> EmptyState("Listening for your first ping.",
                "Your next payment alert from ${spokenList(listeningApps)} lands here as a draft. Confirm it and it counts.")
        }
    }
}
}

/** Shown only while something awaits review; every shortcut stays navigable, including zero counts. [accounts] counts drafts awaiting account assignment. Shortcuts stack as full-width rows when three side-by-side labels cannot fit at the current font scale. */
@Composable
private fun HomeReviews(transactions: Int, bills: Int, accounts: Int, navigate: (String) -> Unit) {
    val shortcuts = listOf(Triple("Transactions", transactions, "transactions?filter=review") to Res.drawable.symbol_receipt_long,
        Triple("Bills", bills, "bill-review") to Res.drawable.symbol_event_upcoming,
        Triple("Accounts", accounts, "account-review") to Res.drawable.symbol_account_balance_wallet)
    Column {
        SectionHeader("Review")
        BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = Space.sm)) {
            // Three cells, two gaps and padding around a "Transactions" label at its 10sp autosize floor.
            val stacked = maxWidth < (64 + 200 * LocalDensity.current.fontScale).dp
            if (stacked) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                shortcuts.forEach { (action, icon) -> ReviewShortcut(action, icon, true, Modifier.fillMaxWidth(), navigate) }
            } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                shortcuts.forEach { (action, icon) -> ReviewShortcut(action, icon, false, Modifier.weight(1f), navigate) }
            }
        }
    }
}

@Composable
private fun ReviewShortcut(action: Triple<String, Int, String>, icon: DrawableResource, stacked: Boolean, modifier: Modifier,
                           navigate: (String) -> Unit) {
    val (label, count, route) = action
    val active = count > 0
    Surface(onClick = { navigate(route) }, modifier = modifier.semantics {
        contentDescription = "$label, $count to review"
        stateDescription = if (active) "Needs review" else "All clear"
    }, shape = MaterialTheme.shapes.tray,
        color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) {
        val iconAndCount: @Composable () -> Unit = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Icon(painterResource(icon), null, Modifier.size(20.dp))
                Text(count.toString(), style = MaterialTheme.typography.titleMedium.tabular())
            }
        }
        val labelText: @Composable () -> Unit = {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 12.sp))
        }
        if (stacked) Row(Modifier.clearAndSetSemantics {}.padding(horizontal = Space.sm, vertical = Space.md),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            iconAndCount()
            labelText()
        } else Column(Modifier.clearAndSetSemantics {}.padding(horizontal = Space.sm, vertical = Space.md), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            iconAndCount()
            labelText()
        }
    }
}

/** Shows an add button whose [label] is also its accessible name when collapsed. */
@Composable
internal fun AddTransactionFab(label: String = "Add transaction", expanded: Boolean, onClick: () -> Unit) {
    ExtendedFloatingActionButton(
        onClick = onClick,
        expanded = expanded,
        // M3 1.5 clears the text slot's semantics, so the name must sit on the button itself.
        modifier = Modifier.offset(y = -LocalBottomNavigationClearance.current).semantics { contentDescription = label },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        icon = { Icon(painterResource(Res.drawable.symbol_add), contentDescription = null) },
        text = { Text(label) },
    )
}

/** Only confirmed money moves the headline; review items and locked accounts sit in their own lines below it. */
@Composable
private fun BalanceHero(net: Long, pending: Int, pendingTotal: Long, locked: Long, lockedAccounts: Int, other: List<Pair<String, Long>>, hidden: Boolean, loaded: Boolean,
                        setHidden: (Boolean) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().animateContentSize(), shape = MaterialTheme.shapes.extraLarge,
        color = scheme.primaryContainer, contentColor = scheme.onPrimaryContainer) {
        Column(Modifier.padding(start = Space.xl, end = Space.md, top = Space.md, bottom = Space.xl)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Current balance", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                IconTooltip("Hide amounts") {
                    IconToggleButton(checked = hidden, onCheckedChange = setHidden, enabled = loaded,
                        colors = IconButtonDefaults.iconToggleButtonColors(contentColor = scheme.onPrimaryContainer,
                            checkedContentColor = scheme.onPrimaryContainer)) {
                        Icon(painterResource(if (hidden) Res.drawable.symbol_visibility_off else Res.drawable.symbol_visibility),
                            contentDescription = "Hide amounts")
                    }
                }
            }
            AnimatedMoney(net, hidden, "home-net", loaded, style = MaterialTheme.typography.balance,
                autoSize = TextAutoSize.StepBased(minFontSize = 24.sp, maxFontSize = 44.sp),
                modifier = Modifier.fillMaxWidth().padding(top = Space.md, bottom = Space.xs))
            if (pending > 0) Row(Modifier.padding(top = Space.sm), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                AnimatedMoney(pendingTotal, hidden, "home-pending", loaded, style = MaterialTheme.typography.bodySmall.tabular())
                Text("pending · not counted", style = MaterialTheme.typography.bodySmall)
            }
            if (lockedAccounts > 0) Row(Modifier.padding(top = if (pending > 0) Space.xs else Space.sm), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                Icon(painterResource(Res.drawable.symbol_lock), contentDescription = null, modifier = Modifier.size(16.dp))
                AnimatedMoney(locked, hidden, "home-locked", loaded, style = MaterialTheme.typography.bodySmall.tabular())
                Text("locked in $lockedAccounts ${if (lockedAccounts == 1) "account" else "accounts"}", style = MaterialTheme.typography.bodySmall)
            }
            if (other.isNotEmpty()) {
                val text = "Also " + other.joinToString(" · ") { (code, minor) -> money(minor, code) }
                Text(text, style = MaterialTheme.typography.bodySmall.tabular(), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = if (pending > 0 || lockedAccounts > 0) Space.xs else Space.sm).then(hiddenMoneyModifier(hidden)))
            }
        }
    }
}

/** Displays the net account [total] in centavos, which leaves out locked accounts like the headline, and offers [reorder] when reordering is available or already active. */
@Composable
private fun AccountsHeader(total: Long, hidden: Boolean, loaded: Boolean, canReorder: Boolean, reordering: Boolean,
                           autoSort: () -> Unit, reorder: () -> Unit) {
    Column {
        SectionHeader("Accounts") {
            if (reordering) TextButton(onClick = autoSort) { Text("Sort automatically") }
            if (canReorder || reordering) TextButton(onClick = reorder) { Text(if (reordering) "Done" else "Reorder") }
        }
        AnimatedMoney(total, hidden, "home-accounts", loaded, style = MaterialTheme.typography.titleMedium.tabular(),
            modifier = Modifier.padding(horizontal = Space.xs), maxLines = Int.MAX_VALUE)
        Text(if (reordering) "Drag a handle to move an account. Moves are saved on this device. Automatic order puts cards first and locked accounts last."
            else "Estimated from confirmed transactions. Tap an account for its history or to adjust its balance.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Space.xs))
    }
}

/**
 * Shows an account estimate and card utilization, obscuring both when [hidden].
 * A locked account also stays obscured until [revealed]; its lock button calls [toggleReveal].
 * [balances] contains all displayed estimates in centavos so tiles reserve the same number of balance lines.
 * Reordering replaces the [edit] tap action, and the lock or card mark, with a drag handle using [handleModifier].
 */
@Composable
private fun AccountTile(account: AccountBalance, balances: List<String>, hidden: Boolean, loaded: Boolean, reordering: Boolean,
                        revealed: Boolean, toggleReveal: () -> Unit, modifier: Modifier, handleModifier: Modifier, edit: () -> Unit) {
    val card = account.account.type == AccountType.CARD
    val locked = account.account.excludedFromBalance
    val masked = hidden || (locked && !revealed)
    val percent = account.creditUtilizationPercent
    val name = account.account.name
    Surface(modifier = modifier.fillMaxWidth().clip(MaterialTheme.shapes.large)
        .then(if (reordering) Modifier else Modifier.clickable(onClickLabel = "Show $name transactions", onClick = edit))
        .semantics(mergeDescendants = true) {},
        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(start = Space.md, end = Space.xs, top = Space.xs, bottom = Space.md)) {
        val balanceStyle = MaterialTheme.typography.titleMedium.tabular()
        val measurer = rememberTextMeasurer()
        val textWidth = constraints.maxWidth - with(LocalDensity.current) { Space.sm.roundToPx() }
        val balanceLines = remember(balances, textWidth, balanceStyle) {
            balances.maxOfOrNull { value ->
                measurer.measure(value, style = balanceStyle,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = textWidth.coerceAtLeast(0))).lineCount
            } ?: 1
        }
        Column {
            // Reserve two name lines on every tile; controls retain a 48dp minimum at large font scales.
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                AccountIcon(account.account)
                Text(name, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f))
                if (reordering || locked || card) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    when {
                        reordering -> Box(handleModifier.size(48.dp), contentAlignment = Alignment.Center) {
                            Icon(painterResource(Res.drawable.symbol_drag_indicator), contentDescription = "Drag to reorder",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        locked -> IconToggleButton(checked = revealed, onCheckedChange = { toggleReveal() }, enabled = !hidden) {
                            Icon(painterResource(if (revealed && !hidden) Res.drawable.symbol_lock_open else Res.drawable.symbol_lock),
                                contentDescription = if (revealed && !hidden) "Hide $name balance" else "Show $name balance",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        card -> CardNetworkMark(account.account.cardType, describe = true)
                    }
                }
            }
            Column(Modifier.padding(end = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                AnimatedMoney(account.estimate, masked, "account-${account.account.id}", loaded, style = balanceStyle,
                    modifier = Modifier.fillMaxWidth(), minLines = balanceLines, maxLines = Int.MAX_VALUE, currency = account.account.currency)
                val status = listOfNotNull("Archived".takeIf { account.account.archived }, "Locked".takeIf { locked })
                    .joinToString(" · ").ifEmpty { if (card) "" else "Balance" }
                if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                val barTarget = if (card && percent != null && !masked) percent.coerceAtMost(100) / 100f else 0f
                val barId = account.account.id
                val firstShow = remember(barId) { barRevealed.add(barId) }
                var barStarted by remember(barId) { mutableStateOf(!firstShow) }
                val entranceHeld = LocalEntranceHeld.current
                LaunchedEffect(barId, entranceHeld) { if (!entranceHeld) barStarted = true }
                val barProgress by animateFloatAsState(if (barStarted) barTarget else 0f, tween(700, easing = EmphasizedDecelerate), label = "Utilization")
                val barColor by animateColorAsState(utilizationColor(percent ?: 0), tween(300), label = "Utilization color")
                if (card && percent != null) Text(if (masked) "Utilization hidden" else "${if (percent >= 1000) "999+" else percent}%",
                    style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (masked) MaterialTheme.colorScheme.onSurfaceVariant else barColor,
                    modifier = Modifier.semantics { if (!masked) contentDescription = "${if (percent >= 1000) "999+" else percent}% of credit limit used" })
                // Every tile reserves the bar slot, spaced like the bottom padding, so rows line up.
                Box(Modifier.padding(top = Space.sm).fillMaxWidth().height(4.dp)) {
                    if (card && percent != null && !masked) LinearProgressIndicator(
                        progress = { barProgress }, modifier = Modifier.fillMaxSize(),
                        color = barColor, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        drawStopIndicator = {})
                }
            }
        }
        }
    }
}

/** Account ids whose utilization bar has already filled this launch. */
private val barRevealed = mutableSetOf<Long>()

@Composable
private fun utilizationColor(percent: Int) = when (utilizationLevel(percent)) {
    UtilizationLevel.NORMAL -> MaterialTheme.colorScheme.primary
    UtilizationLevel.ATTENTION -> MaterialTheme.accents.utilizationAttention
    UtilizationLevel.WARNING -> MaterialTheme.accents.utilizationWarning
    UtilizationLevel.ALERT -> MaterialTheme.accents.utilizationAlert
}

/**
 * Shows searchable transactions with combinable status/type chips, editing, confirmation, and deletion actions.
 * Type, reward, date, account, category and app filters share one sheet; All clears filters while search stays separate.
 * Expanded search fills compact windows and docks on medium or wider windows; collapsing keeps the query.
 * Outside selection mode, Back clears a query when search is collapsed. [appLabels] also supplies search names.
 */
@Composable
fun TransactionsScreen(model: TransactionsModel, appLabels: Map<String, String> = emptyMap(),
                       snackbar: SnackbarHostState? = null, demo: Boolean = false,
                       registerNavigationGuard: (((() -> Unit) -> Boolean)?) -> Unit = {}) {
    val s by model.state.collectAsState()
    val recentSearches by model.recentSearches.collectAsState()
    val savedViews by model.savedViews.collectAsState()
    val batchBusy by model.batchBusy.collectAsState()
    val bulkCategories by model.bulkCategories.collectAsState()
    var categoryDialog by rememberSaveable { mutableStateOf(false) }
    val bulkAccounts by model.bulkAccounts.collectAsState()
    val bulkBills by model.bulkBills.collectAsState()
    val bulkPayments by model.bulkPayments.collectAsState()
    val zone = TimeZone.currentSystemDefault()
    var missionDialog by rememberSaveable { mutableStateOf(false) }
    // True adds a tag, false removes one.
    var tagDialog by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var assignmentMenu by remember { mutableStateOf(false) }
    var accountDialog by rememberSaveable { mutableStateOf(false) }
    var billDialog by rememberSaveable { mutableStateOf(false) }
    val assignmentLocked = LocalAppLocked.current
    LaunchedEffect(assignmentLocked) { if (assignmentLocked) { assignmentMenu = false; accountDialog = false; billDialog = false; missionDialog = false; tagDialog = null } }
    val read by model.readState.collectAsState()
    val ordinaryListState = rememberLazyListState()
    val reviewListState = rememberLazyListState()
    val reviewing = s.filters.needsReview
    val listState = if (reviewing) reviewListState else ordinaryListState
    fun guarded(action: () -> Unit) { if (!batchBusy) action() }
    val navigationGuard = remember(model) { { _: () -> Unit -> model.batchBusy.value } }
    DisposableEffect(model, registerNavigationGuard) {
        registerNavigationGuard(navigationGuard)
        onDispose { registerNavigationGuard(null) }
    }
    var confirmReviewBatch by rememberSaveable { mutableStateOf(false) }
    var readyBatchIds by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var selectedIds by rememberSaveable(stateSaver = IdSetSaver) { mutableStateOf<Set<Long>>(emptySet()) }
    var confirmBulkDelete by rememberSaveable { mutableStateOf(false) }
    val selectionMode = selectedIds.isNotEmpty()
    val selectedRows = s.rows.filter { it.id > 0 && it.id in selectedIds }
    val selectableRows = s.rows.filter { it.id > 0 }
    // The lazy provider must receive the same snapshot as its scroll state when the review filter changes.
    val visibleRows = if (selectionMode) selectableRows else s.rows
    LaunchedEffect(selectedIds) { if (selectedIds.isEmpty()) { assignmentMenu = false; accountDialog = false; billDialog = false; missionDialog = false; tagDialog = null } }
    LaunchedEffect(s.rows) { selectedIds = selectedIds.intersect(s.rows.map { it.id }.toSet()) }
    LaunchedEffect(appLabels) { model.appLabels(appLabels) }
    // Seeded from the model, which outlives a fold that recreates this screen in the other pane layout.
    val searchField = rememberTextFieldState(s.query)
    val searchBar = rememberSearchBarState()
    val scope = rememberCoroutineScope()
    // A restored field can differ from the fresh model's query (process death), so only skip text the model already has.
    LaunchedEffect(searchField) {
        var sent = s.query
        snapshotFlow { searchField.text.toString() }.collect { if (it != sent) { sent = it; model.search(it) } }
    }
    // The expanded view handles its own Back; collapsed, Back first drops a query still filtering the list.
    NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = s.query.isNotEmpty() && !selectionMode && searchBar.currentValue == SearchBarValue.Collapsed,
        onBackCompleted = { searchField.clearText() })
    val viewActions = SavedViewActions(savedViews,
        open = { view -> guarded { if (model.openView(view)) searchField.edit { replace(0, length, view.query) } } },
        save = model::saveView, rename = model::renameView, delete = model::deleteView)
    val searchInput = @Composable {
        SearchBarDefaults.InputField(searchField, searchBar,
            onSearch = { model.rememberSearch(searchField.text.toString()); scope.launch { searchBar.animateToCollapsed() } },
            placeholder = { Text(if (demo) "Search demo transactions" else "Search transactions", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                if (searchBar.currentValue == SearchBarValue.Expanded) IconTooltip("Close search") {
                    IconButton(onClick = { scope.launch { searchBar.animateToCollapsed() } }) {
                        Icon(painterResource(Res.drawable.symbol_arrow_back), "Close search", modifier = mirroredIconModifier())
                    }
                } else Icon(painterResource(Res.drawable.symbol_search), null)
            },
            trailingIcon = { if (searchField.text.isNotEmpty()) IconTooltip("Clear search") { IconButton(onClick = { searchField.clearText() }) {
                Icon(painterResource(Res.drawable.symbol_clear), "Clear search")
            } } },
        )
    }
    val rowCorner by animateDpAsState(if (selectionMode) 16.dp else 0.dp, label = "selectionCorner")
    Scaffold(
        topBar = { AnimatedContent(selectionMode, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "topBar") { selecting ->
            if (selecting) TopAppBar(
                title = { Text(selectedIds.size.toString(), Modifier.semantics { contentDescription = "${selectedIds.size} transactions selected" }, maxLines = 1) },
                navigationIcon = { IconTooltip("Cancel selection") { IconButton(onClick = { selectedIds = emptySet() }) {
                    Icon(painterResource(Res.drawable.symbol_clear), contentDescription = "Cancel selection")
                } } },
                actions = {
                    val allSelected = selectableRows.all { it.id in selectedIds }
                    val selectLabel = if (allSelected) "Clear all" else "Select all"
                    IconTooltip(selectLabel) { IconButton(onClick = {
                        selectedIds = if (allSelected) emptySet() else selectableRows.map { it.id }.toSet()
                    }) { Icon(painterResource(if (allSelected) Res.drawable.symbol_deselect else Res.drawable.symbol_select_all), selectLabel) } }
                    IconTooltip("Confirm selected transactions") { IconButton(onClick = { guarded { confirmReviewBatch = true } },
                        enabled = !batchBusy && selectedRows.any { it.status == TransactionStatus.NEEDS_REVIEW && it.id !in s.duplicateIds }) {
                        Icon(painterResource(Res.drawable.symbol_check), contentDescription = "Confirm selected transactions")
                    } }
                    Box {
                        IconTooltip("More transaction actions") { IconButton(enabled = !batchBusy, onClick = { assignmentMenu = true }) {
                            Icon(painterResource(Res.drawable.symbol_more_vert), "More transaction actions")
                        } }
                        DropdownMenu(expanded = assignmentMenu, onDismissRequest = { assignmentMenu = false }) {
                            DropdownMenuItem(text = { Text("Change category") }, enabled = selectedRows.any { it.type != TransactionType.TRANSFER },
                                onClick = { assignmentMenu = false; categoryDialog = true })
                            DropdownMenuItem(text = { Text("Assign account") }, onClick = { assignmentMenu = false; accountDialog = true })
                            DropdownMenuItem(text = { Text("Assign bill") }, onClick = { assignmentMenu = false; billDialog = true })
                            DropdownMenuItem(text = { Text("Add to mission") }, enabled = selectedRows.any { it.type != TransactionType.INCOME },
                                onClick = { assignmentMenu = false; missionDialog = true })
                            DropdownMenuItem(text = { Text("Remove from mission") }, enabled = selectedRows.any { it.todoId != null },
                                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error),
                                onClick = { assignmentMenu = false; model.removeFromMission(selectedRows) { selectedIds = emptySet() } })
                            DropdownMenuItem(text = { Text("Add tag") }, onClick = { assignmentMenu = false; tagDialog = true })
                            DropdownMenuItem(text = { Text("Remove tag") }, enabled = selectedRows.any { s.rowTags[it.id].orEmpty().isNotEmpty() },
                                colors = MenuDefaults.itemColors(textColor = MaterialTheme.colorScheme.error),
                                onClick = { assignmentMenu = false; tagDialog = false })
                        }
                    }
                    IconTooltip("Delete selected transactions") { IconButton(onClick = { confirmBulkDelete = true }, enabled = !batchBusy) {
                        Icon(painterResource(Res.drawable.symbol_delete), contentDescription = "Delete selected transactions", tint = MaterialTheme.colorScheme.error)
                    } }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) else AppBarWithSearch(searchBar, searchInput, actions = { UndoAction(); SettingsAction() })
        }
            val locked = LocalAppLocked.current
            LaunchedEffect(locked) { if (locked) searchBar.animateToCollapsed() }
            if (!selectionMode && !locked) {
                val results: @Composable ColumnScope.() -> Unit = {
                    TransactionFiltersBar(s, appLabels, { filters -> guarded { model.filter(filters) } }, views = viewActions)
                    if (searchField.text.isBlank() && s.filters.copy(hideRewards = false) == TransactionFilters()) {
                        LazyColumn(Modifier.fillMaxWidth()) {
                            item {
                                Row(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("Recent searches", Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
                                    TextButton(onClick = { model.clearRecentSearch() }, enabled = recentSearches.isNotEmpty()) { Text("Clear all") }
                                }
                            }
                            if (recentSearches.isEmpty()) item {
                                Text("No recent searches", Modifier.padding(Space.lg), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            items(recentSearches, key = { it }) { term ->
                                ListItem(
                                    leadingContent = { Icon(painterResource(Res.drawable.symbol_history), null) },
                                    trailingContent = { IconTooltip("Remove recent search") { IconButton(onClick = { model.clearRecentSearch(term) }) {
                                        Icon(painterResource(Res.drawable.symbol_clear), "Remove recent search: $term")
                                    } } },
                                    onClick = {
                                        searchField.edit { replace(0, length, term) }
                                        model.search(term)
                                        model.rememberSearch(term)
                                        scope.launch { searchBar.animateToCollapsed() }
                                    },
                                    colors = ListItemDefaults.colors(containerColor = SearchBarDefaults.colors().containerColor),
                                    content = { Text(term, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    } else TransactionSearchResults(s, appLabels) { t ->
                        model.rememberSearch(searchField.text.toString())
                        scope.launch { searchBar.animateToCollapsed() }
                        guarded { model.navigate(if (t.id < 0) "draft/${-t.id}" else "edit/${t.id}") }
                    }
                }
                // Full screen on phones, a dropdown under the bar once the window is medium or wider.
                if (currentWindowAdaptiveInfo().windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND))
                    ExpandedDockedSearchBar(searchBar, searchInput, content = results)
                else ExpandedFullScreenSearchBar(searchBar, searchInput, content = results)
            }
        },
        snackbarHost = { if (snackbar != null) AppSnackbarHost(snackbar) },
        // The add button would cover the confirm rings.
        floatingActionButton = { if (!selectionMode && !reviewing && !LocalFabInRail.current) AddTransactionFab(expanded = LocalBottomNavigationClearance.current == 0.dp && !listState.canScrollBackward) { model.navigate("edit/0") } }
    ) { padding ->
    val searching = searchBar.currentValue == SearchBarValue.Expanded
    // One draft is answered on its row; assigning in bulk helps from two.
    val assignMany = s.accountIssueIds.count { it < 0 } > 1
    val hasQueueActions = assignMany || LocalSyncAttention.current.any
    val queueActions = @Composable {
        ReviewQueueActions(if (assignMany) {{ guarded { model.navigate("account-review") } }} else null) {
            guarded { model.navigate("sync-review") }
        }
    }
    Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
        if (!searching) {
            TransactionFiltersBar(s, appLabels, { filters -> guarded { model.filter(filters) } }, Modifier.fillMaxWidth(), viewActions)
        }
        ReadErrorBanner(read.failed && read.loaded, model::retryRead, Modifier.padding(horizontal = Space.lg))
        val filtering = s.filters != TransactionFilters()
        // With rows, these sit inside the list; an empty queue must still reach them.
        if (reviewing && s.rows.isEmpty()) Box(Modifier.padding(horizontal = Space.lg)) { queueActions() }
        if (read.failed && !read.loaded) {
            ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        } else if (s.rows.isEmpty() && (s.query.isNotBlank() || filtering)) {
            val query = s.query.trim()
            EmptyState(if (query.isEmpty()) "Nothing matches these filters" else "No matches for “$query”",
                if (filtering) "Clear filters to see every transaction." else "Try a description, amount, category, account or app name.",
                Modifier.fillMaxSize()) {
                FilledTonalButton(onClick = { searchField.clearText(); model.filter(TransactionFilters()) }) {
                    Text(when { query.isEmpty() -> "Clear filters"; filtering -> "Clear search and filters"; else -> "Clear search" })
                }
            }
        } else if (s.rows.isEmpty()) {
            EmptyState("Nothing here yet", "Transactions parsed from your allowed apps will show up here.", Modifier.fillMaxSize())
        } else {
            BoxWithConstraints(Modifier.weight(1f)) {
            val stackAmount = maxWidth < TransactionRowStackWidth
            val actionsInHeader = LocalDensity.current.fontScale <= 1.2f
            val entry: @Composable LazyItemScope.(Transaction) -> Unit = { t ->
                Column(Modifier.animateItem()) {
                    val toggle = { if (t.id > 0) selectedIds = if (t.id in selectedIds) selectedIds - t.id else selectedIds + t.id }
                    val open = { guarded { model.navigate(if (t.id < 0) "draft/${-t.id}" else "edit/${t.id}") } }
                    val chips = reviewing && !selectionMode && t.inlineEligible(s.duplicateIds)
                    val row: @Composable (Modifier) -> Unit = { rowModifier ->
                        TransactionRow(
                            t, appLabels, open,
                            confirm = if (t.id > 0 && t.status == TransactionStatus.NEEDS_REVIEW && t.id !in s.duplicateIds) { { guarded { model.confirm(t) } } } else null,
                            modifier = rowModifier.clip(RoundedCornerShape(rowCorner)), stackAmount = stackAmount,
                            accountNames = s.accountNames, accountIcons = s.accountIcons, selectionMode = selectionMode,
                            selected = t.id in selectedIds,
                            onToggleSelection = toggle,
                            onLongClick = if (t.id > 0) { { guarded { selectedIds = selectedIds + t.id } } } else null,
                            trailingAction = if (t.id < 0) {{ IconTooltip("Discard draft") {
                                IconButton(enabled = !batchBusy, onClick = { guarded { model.delete(t) } }) {
                                    Icon(painterResource(Res.drawable.symbol_delete), "Discard ${t.title}", tint = MaterialTheme.colorScheme.error)
                                }
                            } }} else null,
                            // The question under the row already says the account is missing.
                            reviewIssue = if (reviewing) listOfNotNull("Check account".takeIf { t.id in s.accountIssueIds && !(chips && t.asksForAccount(bulkAccounts)) },
                                "Possible duplicate · Review group".takeIf { t.id in s.duplicateIds }).joinToString(" · ").ifEmpty { null } else null,
                            chipsBelow = chips,
                        )
                    }
                    if (selectionMode || t.id < 0) {
                        row(Modifier)
                    } else {
                        val dismissState = rememberSwipeToDismissBoxState(positionalThreshold = { it * SWIPE_THRESHOLD })
                        // Swipe state is saveable and LazyColumn restores it by key, so an undone delete
                        // (same id) would come back already dismissed.
                        LaunchedEffect(t) {
                            if (dismissState.currentValue != SwipeToDismissBoxValue.Settled) dismissState.reset()
                        }
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = t.status == TransactionStatus.NEEDS_REVIEW && t.id !in s.duplicateIds,
                            onDismiss = { direction ->
                                scope.launch {
                                    // Reset before confirmation removes the swipe anchor from this row.
                                    dismissState.reset()
                                    when (direction) {
                                        SwipeToDismissBoxValue.StartToEnd -> guarded { model.confirm(t) }
                                        SwipeToDismissBoxValue.EndToStart -> guarded { model.delete(t) }
                                        SwipeToDismissBoxValue.Settled -> Unit
                                    }
                                }
                            },
                            modifier = Modifier.semantics {
                                customActions = buildList {
                                    if (t.id in s.duplicateIds)
                                        add(CustomAccessibilityAction("Review duplicate group") { open(); true })
                                    else if (t.status == TransactionStatus.NEEDS_REVIEW)
                                        add(CustomAccessibilityAction("Confirm transaction") { guarded { model.confirm(t) }; true })
                                    add(CustomAccessibilityAction("Delete transaction") { guarded { model.delete(t) }; true })
                                }
                            },
                            backgroundContent = { SwipeActionBackground(dismissState) },
                            content = { row(Modifier) },
                        )
                    }
                    if (chips) ReviewChoiceChips(t, s.accountNames[t.accountId], bulkAccounts, bulkCategories,
                        s.accountSuggestions[t.id].orEmpty(), batchBusy,
                        { account -> guarded { model.correct(t, accountId = account) } },
                        { category -> guarded { model.correct(t, categoryId = category) } })
                }
            }
            // At the top, a draft brought back by Undo shows instead of landing above the first visible row.
            if (reviewing) Snapshot.withoutReadObservation { if (!listState.canScrollBackward) listState.requestScrollToItem(0) }
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = Space.lg), state = listState,
                contentPadding = PaddingValues(bottom = FAB_CLEARANCE)) {
                if (!reviewing) items(visibleRows, key = { it.id }) { entry(it) }
                else {
                    val groups = reviewGroups(visibleRows, s.accountIssueIds, s.duplicateIds)
                    if (groups.answer.isNotEmpty()) item(key = "answer") {
                        SectionHeader(stringResource(Res.string.review_group_answer, groups.answer.size), topPadding = Space.sm,
                            action = if (actionsInHeader) queueActions else null)
                    }
                    // An empty item would sit above the first row and keep the list from counting as at the top.
                    if (hasQueueActions && (groups.answer.isEmpty() || !actionsInHeader)) item(key = "queue-actions") { queueActions() }
                    items(groups.answer, key = { it.id }) { entry(it) }
                    if (groups.ready.isNotEmpty()) item(key = "ready") {
                        SectionHeader(stringResource(Res.string.review_group_ready, groups.ready.size), topPadding = Space.lg)
                    }
                    items(groups.ready, key = { it.id }) { entry(it) }
                    val ready = reviewBatch(groups.ready, s.duplicateIds).eligible
                    if (!selectionMode && ready.size >= 2) item(key = "confirm-all") {
                        FilledTonalButton(onClick = { guarded { readyBatchIds = ready.map { it.id }.toSet() } }, enabled = !batchBusy,
                            modifier = Modifier.fillMaxWidth().padding(top = Space.sm)) {
                            Text(stringResource(Res.string.review_confirm_all, ready.size))
                        }
                    }
                }
            }
            }
        }
    }
    }
    if (confirmReviewBatch) {
        val batch = reviewBatch(selectedRows, s.duplicateIds)
        ReviewBatchDialog(batch, batchBusy, { confirmReviewBatch = false }) {
            model.confirmAll(batch.eligible) { confirmReviewBatch = false; selectedIds = emptySet() }
        }
    }
    if (readyBatchIds.isNotEmpty()) {
        val ready = reviewGroups(s.rows, s.accountIssueIds, s.duplicateIds).ready
        val batch = reviewBatch(ready.filter { it.id in readyBatchIds }, s.duplicateIds)
        if (batch.eligible.isNotEmpty()) ReviewBatchDialog(batch, batchBusy, { readyBatchIds = emptySet() }) {
            model.confirmAll(batch.eligible) { readyBatchIds = emptySet() }
        }
    }
    if (accountDialog) ReviewAccountDialog(bulkAccounts, batchBusy,
        "Assigns an account to ${transactionCount(selectedRows.count { it.status == TransactionStatus.NEEDS_REVIEW && it.type != TransactionType.TRANSFER })} still in review. They stay in review. Transfers and confirmed transactions are skipped.",
        "Assign", { accountDialog = false }, canApply = selectedRows.any { it.status == TransactionStatus.NEEDS_REVIEW && it.type != TransactionType.TRANSFER }) {
            account -> model.changeAccount(selectedRows, account) { accountDialog = false; selectedIds = emptySet() } }
    if (billDialog) {
        val transaction = selectedRows.singleOrNull()?.takeIf { it.status == TransactionStatus.NEEDS_REVIEW && it.type == TransactionType.EXPENSE }
        val choices = bulkBills.filter { bill -> bill.status == TransactionStatus.CONFIRMED && bill.nextDue?.let { due ->
            transaction != null && paymentCandidates(bill, due, listOf(transaction), bulkPayments).isNotEmpty()
        } == true }
        var chosenId by rememberSaveable { mutableStateOf<Long?>(null) }
        var chosenDue by rememberSaveable { mutableStateOf<String?>(null) }
        val bill = choices.find { it.id == chosenId && it.nextDue?.toString() == chosenDue }
        AlertDialog(onDismissRequest = { if (!batchBusy) billDialog = false }, title = { Text("Assign bill") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text("Pick the bill this expense paid. Assigning confirms the expense and marks the bill paid for that due date. Works on one expense in review at a time; review duplicates first.")
                if (choices.isEmpty()) Text("No unpaid bill matches this selection.")
                else ChoiceField("Bill", bill?.name ?: "Choose a bill", choices, label = { bill -> "${bill.name} · ${bill.nextDue?.let { dateWithYear(it) }.orEmpty()}" }) {
                    chosenId = it.id; chosenDue = it.nextDue?.toString()
                }
            } }, confirmButton = { TextButton(enabled = bill != null && transaction != null && !batchBusy, onClick = {
                bill?.let { chosen -> chosen.nextDue?.let { due -> model.assignBill(selectedRows, chosen.id, due) { billDialog = false; selectedIds = emptySet() } } }
            }) { Text("Assign bill and confirm") } }, dismissButton = { TextButton(enabled = !batchBusy, onClick = { billDialog = false }) { Text("Cancel") } })
    }
    if (missionDialog) {
        val missions by model.bulkMissions.collectAsState()
        val missionRows by model.missionRows.collectAsState()
        var chosenId by rememberSaveable { mutableStateOf<Long?>(null) }
        val chosen = missions.find { it.todo.id == chosenId }
        val eligible = chosen?.attachable(selectedRows, missionRows, zone).orEmpty()
        AlertDialog(onDismissRequest = { if (!batchBusy) missionDialog = false }, title = { Text("Add to mission") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                if (missions.isEmpty()) Text("No current missions. Add one from Missions & notes.")
                else ChoiceField("Mission", chosen?.todo?.title ?: "Choose a mission", missions,
                    label = { "${it.todo.title} · ${it.todo.period.title()}" }) { chosenId = it.todo.id }
                if (chosen != null) {
                    Text("Adds ${transactionCount(eligible.size)}.", style = MaterialTheme.typography.titleMedium)
                    if (eligible.size < selectedRows.size) Text(
                        "${selectedRows.size - eligible.size} stay unchanged: income, transactions already in a mission or already counted by it, amounts below its minimum, and dates outside its period.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (chosen.hasSplitLine(eligible)) Text(SPLIT_JOINS_WHOLE, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (eligible.any { it.status == TransactionStatus.NEEDS_REVIEW }) Text(
                        "Transactions in review count once you confirm them.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } },
            confirmButton = { TextButton(enabled = chosen != null && eligible.isNotEmpty() && !batchBusy, onClick = {
                chosen?.let { model.addToMission(selectedRows, it.todo.id) { missionDialog = false; selectedIds = emptySet() } }
            }) { Text(if (batchBusy) "Adding…" else "Add to mission") } },
            dismissButton = { TextButton(enabled = !batchBusy, onClick = { missionDialog = false }) { Text("Cancel") } })
    }
    tagDialog?.let { attach ->
        val onSelection = selectedRows.flatMap { s.rowTags[it.id].orEmpty() }.toSet()
        val tags = s.tagNames.filterKeys { attach || it in onSelection }.map { (id, name) -> Tag(id, name) }
        BulkTagDialog(attach, tags, selectedRows.size, batchBusy, { tagDialog = null }) { name ->
            model.changeTag(selectedRows, name, attach) { tagDialog = null; selectedIds = emptySet() }
        }
    }
    if (categoryDialog) {
        val types = selectedRows.map { it.type }.distinct().filter { it != TransactionType.TRANSFER }
        var chosenType by rememberSaveable { mutableStateOf(types.firstOrNull()?.name ?: TransactionType.EXPENSE.name) }
        val type = types.find { it.name == chosenType } ?: types.firstOrNull()
        val counts = LocalCategoryChoices.current
        val choices = bulkCategories.filter { !it.archived && it.type == type }.recommended(counts)
        var chosenId by rememberSaveable { mutableStateOf<Long?>(null) }
        val category = choices.find { it.id == chosenId }
        val count = selectedRows.count { it.type == type }
        AlertDialog(onDismissRequest = { if (!batchBusy) categoryDialog = false },
            title = { Text("Change category") },
            text = { Column(verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                if (types.size > 1) ChoiceField("Transaction type", type?.filterLabel().orEmpty(), types,
                    label = { it.filterLabel() }) { chosenType = it.name; chosenId = null }
                Text("Applies to $count ${type?.filterLabel()?.lowercase().orEmpty()} transaction${if (count == 1) "" else "s"}. Review status stays unchanged." +
                    if (count < selectedRows.size) " Other selected transactions stay unchanged." else "")
                if (choices.isEmpty()) Text("No categories available for this transaction type.")
                else {
                    val names = choices.associate { it.id to it.name }
                    CategoryField(category?.name ?: "Choose a category", choices.map { it.name },
                        choices.mapNotNull { c -> names[c.parentId]?.let { c.name to it } }.toMap(),
                        choices.associate { it.name to it.id }, includeCurrent = false) { name -> chosenId = choices.find { it.name == name }?.id }
                }
            } },
            confirmButton = { TextButton(enabled = category != null && !batchBusy, onClick = {
                category?.let { model.changeCategory(selectedRows, it.id) { categoryDialog = false; selectedIds = emptySet() } }
            }) { Text(if (batchBusy) "Applying…" else "Apply category") } },
            dismissButton = { TextButton(enabled = !batchBusy, onClick = { categoryDialog = false }) { Text("Cancel") } })
    }
    if (confirmBulkDelete) AlertDialog(
        onDismissRequest = { confirmBulkDelete = false },
        title = { Text("Delete ${transactionCount(selectedRows.size)}?") },
        text = { Text("You can undo this until you leave the screen.") },
        confirmButton = { TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), enabled = !batchBusy, onClick = {
            model.deleteAll(selectedRows) { selectedIds = emptySet() }
            confirmBulkDelete = false
        }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { confirmBulkDelete = false }) { Text("Cancel") } },
    )
}

/** Live matches inside the expanded search view; the list behind stays filtered once it collapses. */
@Composable
private fun TransactionSearchResults(s: TransactionsState, appLabels: Map<String, String>, open: (Transaction) -> Unit) {
    when {
        s.query.isBlank() && s.filters.searchCount == 0 -> Text("Search by description, amount, identifier, category, account or app.",
            Modifier.padding(Space.lg), color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.rows.isEmpty() -> Text(if (s.query.isBlank()) "Nothing matches these filters." else "No matches for “${s.query.trim()}”.",
            Modifier.padding(Space.lg), color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Rows paint `surface`; mapping it to the search view's container keeps them from reading as slabs on the tint.
        else -> MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(surface = SearchBarDefaults.colors().containerColor)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val stackAmount = maxWidth < TransactionRowStackWidth
                LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = Space.lg, vertical = Space.sm)) {
                    items(s.rows, key = { it.id }) { t ->
                        TransactionRow(t, appLabels, { open(t) }, accountNames = s.accountNames, accountIcons = s.accountIcons,
                            stackAmount = stackAmount)
                    }
                }
            }
        }
    }
}

/**
 * Offers the supplied categories plus the current value if absent; selecting one calls [onValueChange].
 * A name in [parentOf] (sub name to parent name) is listed as "Parent › Sub"; the value stays the plain name.
 */
@Composable
internal fun CategoryField(value: String, categories: List<String>, parentOf: Map<String, String> = emptyMap(),
                           categoryIds: Map<String, Long> = emptyMap(),
                           suggestionIds: Set<Long> = categoryIds.values.toSet(), includeCurrent: Boolean = true, onValueChange: (String) -> Unit) {
    val counts = LocalCategoryChoices.current
    val records = categories.distinct().map { name -> Category(id = categoryIds[name] ?: 0L, name = name,
        type = TransactionType.EXPENSE, parentId = parentOf[name]?.let { categoryIds[it] }) }
    val ordered = records.recommended(counts).map { it.name }
    val options = if (!includeCurrent || value in ordered || value.isBlank()) ordered else ordered + value
    fun label(name: String) = parentOf[name]?.let { "$it › $name" } ?: name
    Column {
        ChoiceField("Category", value, options, searchable = true, emptyLabel = "categories",
            label = ::label, choose = onValueChange)
        val suggestion = records.filter { it.id in suggestionIds }.topSuggestion(counts)?.takeIf { it.name != value }
        suggestion?.let { CategorySuggestion(label(it.name)) { onValueChange(it.name) } }
    }
}

@Composable
internal fun CategorySuggestion(name: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(painterResource(Res.drawable.symbol_auto_awesome), null, Modifier.padding(end = Space.sm).size(18.dp))
        Text("Suggested: $name")
    }
}

/**
 * Picks an ISO date and an `HH:mm` time, displaying time in the device's clock format.
 * Callbacks run only on confirmation; canceling preserves the supplied values.
 */
@Composable
internal fun PickerTypography(content: @Composable () -> Unit) {
    val geist = androidx.compose.ui.text.font.FontFamily(
        org.jetbrains.compose.resources.Font(Res.font.geist_regular),
        org.jetbrains.compose.resources.Font(Res.font.geist_medium, androidx.compose.ui.text.font.FontWeight.Medium),
        org.jetbrains.compose.resources.Font(Res.font.geist_semibold, androidx.compose.ui.text.font.FontWeight.SemiBold),
    )
    fun androidx.compose.ui.text.TextStyle.geist() = copy(fontFamily = geist)
    val current = MaterialTheme.typography
    MaterialTheme(typography = current.copy(
        displayLarge = current.displayLarge.geist(), displayMedium = current.displayMedium.geist(), displaySmall = current.displaySmall.geist(),
        headlineLarge = current.headlineLarge.geist(), headlineMedium = current.headlineMedium.geist(), headlineSmall = current.headlineSmall.geist(),
        titleLarge = current.titleLarge.geist(), titleMedium = current.titleMedium.geist(), titleSmall = current.titleSmall.geist(),
        bodyLarge = current.bodyLarge.geist(), bodyMedium = current.bodyMedium.geist(), bodySmall = current.bodySmall.geist(),
        labelLarge = current.labelLarge.geist(), labelMedium = current.labelMedium.geist(), labelSmall = current.labelSmall.geist(),
    ), content = content)
}

/** A null [time] shows the date alone. */
@Composable
internal fun DateTimeFields(date: String, time: String?, onDate: (String) -> Unit, onTime: (String) -> Unit,
                           dateError: String? = null, timeError: String? = null,
                           focusDateError: Boolean = false, focusTimeError: Boolean = false, note: String? = null) {
    var showDate by rememberSaveable { mutableStateOf(false) }
    var showTime by rememberSaveable { mutableStateOf(false) }
    val is24Hour = is24HourClock()
    val dateFocus = remember { FocusRequester() }
    val timeFocus = remember { FocusRequester() }
    LaunchedEffect(focusDateError, focusTimeError) {
        if (focusDateError) dateFocus.requestFocus()
        else if (focusTimeError) timeFocus.requestFocus()
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val dateField: @Composable (Modifier) -> Unit = { modifier -> OutlinedTextField(
            value = runCatching { LocalDate.parse(date) }.getOrNull()?.let { dateWithYear(it) } ?: date, onValueChange = {}, readOnly = true, label = { Text("Date") },
            isError = dateError != null, supportingText = (dateError ?: note)?.let { { Text(it) } },
            trailingIcon = { IconTooltip("Choose date") { IconButton(onClick = { showDate = true }) {
                Icon(painterResource(Res.drawable.symbol_calendar_today), contentDescription = "Choose date")
            } } },
            singleLine = true, modifier = modifier.focusRequester(dateFocus),
        ) }
        val timeField: @Composable (Modifier) -> Unit = { modifier -> OutlinedTextField(
            value = formatTime(time.orEmpty(), is24Hour), onValueChange = {}, readOnly = true, label = { Text("Time") },
            isError = timeError != null, supportingText = timeError?.let { { Text(it) } },
            trailingIcon = { IconTooltip("Choose time") { IconButton(onClick = { showTime = true }) {
                Icon(painterResource(Res.drawable.symbol_schedule), contentDescription = "Choose time")
            } } },
            singleLine = true, modifier = modifier.focusRequester(timeFocus),
        ) }
        if (time == null) dateField(Modifier.fillMaxWidth())
        else if (maxWidth < (360 * LocalDensity.current.fontScale).dp) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                dateField(Modifier.fillMaxWidth())
                timeField(Modifier.fillMaxWidth())
            }
        } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            dateField(Modifier.weight(1.2f))
            timeField(Modifier.weight(1f))
        }
    }
    if (showDate) {
        val parsed = runCatching { LocalDate.parse(date) }.getOrNull()
        val initialMillis = parsed?.atStartOfDayIn(TimeZone.UTC)?.toEpochMilliseconds()
        val pickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    pickerState.selectedDateMillis?.let { ms ->
                        onDate(Instant.fromEpochMilliseconds(ms).toLocalDateTime(TimeZone.UTC).date.toString())
                    }
                    showDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("Cancel") } },
        ) { PickerTypography { DatePicker(state = pickerState) } }
    }
    if (showTime) {
        var displayMode by remember { mutableStateOf(TimePickerDisplayMode.Picker) }
        val parts = time.orEmpty().split(":")
        val timeState = rememberTimePickerState(
            initialHour = parts.getOrNull(0)?.toIntOrNull() ?: 0,
            initialMinute = parts.getOrNull(1)?.toIntOrNull() ?: 0,
            is24Hour = is24Hour,
        )
        TimePickerDialog(
            onDismissRequest = { showTime = false },
            title = { TimePickerDialogDefaults.Title(displayMode) },
            confirmButton = {
                TextButton(onClick = {
                    onTime(timeState.hour.toString().padStart(2, '0') + ":" + timeState.minute.toString().padStart(2, '0'))
                    showTime = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("Cancel") } },
            modeToggleButton = { TimePickerDialogDefaults.DisplayModeToggle(
                onDisplayModeChange = { displayMode = if (displayMode == TimePickerDisplayMode.Picker)
                    TimePickerDisplayMode.Input else TimePickerDisplayMode.Picker },
                displayMode = displayMode,
            ) },
        ) {
            PickerTypography {
                BoxWithConstraints {
                    if (displayMode == TimePickerDisplayMode.Picker && maxHeight >= TimePickerDialogDefaults.MinHeightForTimePicker)
                        TimePicker(state = timeState)
                    else TimeInput(state = timeState)
                }
            }
        }
    }
}

/** Read-only facts of a confirmed transaction; nothing renders until it loads. */
@Composable
private fun TransactionDetails(s: EditorState, model: EditorModel, appLabels: Map<String, String>, modifier: Modifier, duplicate: () -> Unit,
                               split: () -> Unit, reviewDuplicates: () -> Unit, delete: () -> Unit) {
    val t = s.original ?: return
    val local = t.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault())
    fun accountName(id: Long?) = s.accounts.find { it.id == id }?.name.orEmpty()
    var unlinkRefund by rememberSaveable(t.id) { mutableStateOf<Long?>(null) }
    unlinkRefund?.let { refundId -> AlertDialog(onDismissRequest = { unlinkRefund = null },
        title = { Text("Unlink refund?") },
        text = { Text("The receipt stays in your transactions and will count as income again.") },
        confirmButton = { TextButton(onClick = { model.unlinkPurchaseRefund(refundId); unlinkRefund = null }) { Text("Unlink") } },
        dismissButton = { TextButton(onClick = { unlinkRefund = null }) { Text("Cancel") } }) }
    LazyColumn(modifier.padding(horizontal = Space.lg), contentPadding = PaddingValues(vertical = Space.lg)) {
        item {
            Fact("Type", t.type.name.lowercase().replaceFirstChar { it.uppercase() }, false, false)
            if (t.title.isNotBlank()) Fact("Description", t.title, false, false)
            Fact("Amount", money(t.amountMinor, t.currency), true, false)
            if (t.type == TransactionType.TRANSFER) {
                Fact("From account", accountName(t.accountId), false, false)
                Fact("To account", accountName(t.toAccountId), false, false)
                Fact("Transfer fee", money(t.feeMinor, t.currency), true, false)
            } else {
                Fact("Account", accountName(t.accountId), false, false)
                Fact("Category", t.category, false, false)
                s.debts.find { it.id == s.debtId }?.let { Fact("Debt", it.name, false, false) }
            }
            s.todos.find { it.id == s.todoId }?.takeIf { t.type != TransactionType.INCOME }?.let { Fact("Mission", it.title, false, false) }
            val (tags, links) = model.tagging.collectAsState(emptyList<Tag>() to emptyMap()).value
            TransactionTags(tags, links[t.id].orEmpty(), model::toggleTag, model::createTag)
            Fact("Date", "${shortDate(local.date)}, ${local.date.year}", false, false)
            Fact("Time", formatTime(s.time, is24HourClock()), false, false)
            Fact("Source", t.sourceApp?.let { appLabels[it] ?: it } ?: "Manual", false, false)
            if (t.type == TransactionType.EXPENSE && t.currency == Currencies.DEFAULT) {
                val shared = s.purchaseShares.firstOrNull()
                val friendRemaining = s.purchaseRefunds.fold(shared?.shareMinor ?: 0L) { n, r -> n - r.friendMinor }
                val personalRemaining = s.purchaseRefunds.fold(t.amountMinor - (shared?.shareMinor ?: 0L)) { n, r -> n - r.personalMinor }
                if (shared != null || s.purchaseRefunds.isNotEmpty()) Fact("Net personal spending", money(personalRemaining), true, false)
                shared?.let { share ->
                    val person = s.debts.find { it.id == share.debtId }?.counterparty.orEmpty()
                    Fact("Shared expense", listOf(person, money(share.shareMinor)).filter { it.isNotBlank() }.joinToString(" · "), true, false)
                }
                s.purchaseRefunds.filter { it.purchaseId == t.id }.forEach { refund ->
                    val receipt = s.purchaseTransactions.firstOrNull { it.id == refund.refundTransactionId }
                    Fact("Refund", "${money(refund.personalMinor + refund.friendMinor)} · Your share ${money(refund.personalMinor)} · Friend's share ${money(refund.friendMinor)}", true, false)
                    receipt?.let { Fact("Received", "${accountName(it.accountId)} · ${it.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date}", false, false) }
                    TextButton(onClick = { unlinkRefund = refund.refundTransactionId }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Unlink refund") }
                }
                s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
                PurchaseActions(t, s.purchaseTransactions, s.accounts,
                    s.purchaseRefunds.map { it.refundTransactionId }.toSet(), shared != null, personalRemaining, friendRemaining,
                    model::linkPurchaseRefund, model::sharePurchase, model::recordPurchaseRefund)
            }
            s.refundForPurchase?.let { Fact("Refund for", it.title, false, false) }
            t.identifiers.orEmpty().forEach { Fact("${it.type.label} ID", it.value, false, false) }
            s.sourceText?.let {
                Text("Source notification (device only): $it", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp, vertical = Space.sm))
            }
            if (s.duplicateCandidates.isNotEmpty())
                TextButton(onClick = reviewDuplicates, modifier = Modifier.padding(top = Space.lg)) { Text(stringResource(Res.string.duplicate_review_open)) }
            TextButton(onClick = duplicate, modifier = Modifier.padding(top = Space.lg)) { Text("Duplicate transaction") }
            TextButton(onClick = split, enabled = s.ready && !s.saving, modifier = Modifier.heightIn(min = 48.dp)) { Text(if (s.splitSize > 1) "Edit split" else "Split transaction") }
            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = delete, modifier = Modifier.padding(top = Space.lg)) {
                Text("Delete transaction")
            }
        }
    }
}

@Composable
internal fun DuplicateReview(s: EditorState, appLabels: Map<String, String>, resolve: (Long, Set<Long>) -> Unit) {
    val candidates = s.duplicateCandidates
    var selectedId by rememberSaveable(s.original?.id) { mutableStateOf(s.original?.id) }
    var inspectedIds by rememberSaveable { mutableStateOf<List<Long>?>(null) }
    val selected = candidates.find { it.id == selectedId }
    val names = s.accounts.associate { it.id to it.name }
    val is24Hour = is24HourClock()
    StickyActionScaffold(actions = {
        // Beside the action that caused it, since the person has usually scrolled to the candidate facts.
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(bottom = Space.sm).semantics { liveRegion = LiveRegionMode.Polite }) }
        Button(onClick = { inspectedIds = candidates.map { it.id } }, enabled = selected != null && !s.saving, modifier = WideButton) {
            Text(stringResource(Res.string.duplicate_keep))
        }
    }) { contentModifier ->
        BoxWithConstraints(contentModifier) {
            val stackAmount = maxWidth < TransactionRowStackWidth
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = Space.lg).selectableGroup(), contentPadding = PaddingValues(vertical = Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                item {
                    Text(stringResource(Res.string.duplicate_review_title), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(Res.string.duplicate_review_explanation), style = MaterialTheme.typography.bodyMedium)
                }
                items(candidates, key = { it.id }) { candidate ->
                    TransactionRow(candidate, appLabels, open = { selectedId = candidate.id }, selected = candidate.id == selectedId,
                        accountNames = names, accountIcons = accountIcons(s.accounts), stackAmount = stackAmount,
                        modifier = Modifier.semantics {
                            role = androidx.compose.ui.semantics.Role.RadioButton
                            this.selected = candidate.id == selectedId
                        })
                }
                selected?.let { candidate -> item {
                    Text(stringResource(Res.string.duplicate_candidate_details), style = MaterialTheme.typography.titleMedium)
                    Fact("Description", candidate.title, false, false)
                    Fact("Account", names[candidate.accountId].orEmpty(), false, false)
                    candidate.toAccountId?.let { Fact("To account", names[it].orEmpty(), false, false) }
                    Fact("Category", candidate.category, false, false)
                    Fact("Source", candidate.sourceApp?.let { appLabels[it] ?: it } ?: "Manual", false, false)
                    Fact("Captured", localDateTimeLabel(candidate.createdAt, is24Hour), false, false)
                    Fact("Occurred", localDateTimeLabel(candidate.occurredAt, is24Hour), false, false)
                    candidate.identifiers.orEmpty().forEach { Fact("${it.type.label} ID", it.value, false, false) }
                    if (candidate.note.isNotBlank()) Fact("Note", candidate.note, false, false)
                    if (candidate.type == TransactionType.TRANSFER) Fact("Transfer fee", money(candidate.feeMinor, candidate.currency), true, false)
                } }
            }
        }
    }
    inspectedIds?.let { ids ->
        AlertDialog(onDismissRequest = { if (!s.saving) inspectedIds = null },
            title = { Text(stringResource(Res.string.duplicate_confirm_title)) },
            text = { Text(stringResource(Res.string.duplicate_confirm_body)) },
            confirmButton = { TextButton(enabled = selected != null && !s.saving, onClick = {
                selected?.let { resolve(it.id, ids.toSet()) }; inspectedIds = null
            }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(stringResource(Res.string.duplicate_resolve))
            } },
            dismissButton = { TextButton(enabled = !s.saving, onClick = { inspectedIds = null }) { Text(stringResource(Res.string.duplicate_cancel)) } })
    }
}

private fun guessNote(state: EditorState, selected: Long?, inbound: Boolean = false): String? {
    if (selected == null) return if (inbound != state.tiedInbound) null else tieNote(state.tiedAccountIds.mapNotNull { id -> state.accounts.find { it.id == id } })
    if (selected != state.guessedAccountId) return null
    return when (state.accountGuess) {
        AccountGuess.LAST_FOUR -> state.accounts.find { it.id == selected }?.lastFour?.let { "Guessed · ending $it matched" } ?: "Guessed"
        AccountGuess.NAME -> "Guessed · account name in notification"
        AccountGuess.ONLY_LINKED -> "Guessed · only account linked to this app"
        AccountGuess.HISTORY -> "Guessed · you used it for this before"
        AccountGuess.DEFAULT -> "Guessed · no account in the alert"
        null -> null
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(model: EditorModel, appLabels: Map<String, String> = emptyMap()) {
    ReadContent(model, Modifier.fillMaxSize()) { EditorScreenContent(model, appLabels) }
}

@Composable
private fun EditorScreenContent(model: EditorModel, appLabels: Map<String, String> = emptyMap()) {
    val s by model.state.collectAsState()
    // A confirmed member stays editable; its group review is one action away instead of replacing the editor.
    if (s.showsDuplicateReview) {
        DuplicateReview(s, appLabels, model::resolveDuplicates)
        return
    }
    var delete by rememberSaveable { mutableStateOf(false) }
    var sourceExpanded by rememberSaveable { mutableStateOf(false) }
    var favoriteDialog by rememberSaveable { mutableStateOf(false) }
    var favoriteName by rememberSaveable { mutableStateOf("") }
    var favoriteManager by rememberSaveable { mutableStateOf(false) }
    var renameFavoriteId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameFavoriteName by rememberSaveable { mutableStateOf("") }
    var deleteFavoriteId by rememberSaveable { mutableStateOf<String?>(null) }
    val quick = s.newManual
    val titleFocus = remember { FocusRequester() }
    val amountFocus = remember { FocusRequester() }
    val feeFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    // Null until the person or a folded value decides, so a choice to collapse also survives recreation.
    var moreDetails by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val reviewing = s.original?.status == TransactionStatus.NEEDS_REVIEW || s.fromDraft
    LaunchedEffect(Unit) { if (s.original == null && !s.viewing) (if (quick) amountFocus else titleFocus).requestFocus() }
    LaunchedEffect(s.loaded, s.hasMoreDetails) { if (quick && s.loaded && s.hasMoreDetails && moreDetails == null) moreDetails = true }
    LaunchedEffect(s.titleError, s.amountError, s.dateError, s.timeError, s.feeError, s.accountError, s.toAccountError) {
        if (quick && (s.dateError != null || s.timeError != null)) moreDetails = true
        when {
            // The topmost field with an error; the quick form puts the amount above the description.
            s.titleError != null && !(quick && s.amountError != null) -> { listState.animateScrollToItem(2); titleFocus.requestFocus() }
            s.amountError != null -> { listState.animateScrollToItem(if (quick) 1 else 3); amountFocus.requestFocus() }
            s.accountError != null || s.toAccountError != null -> listState.animateScrollToItem(if (quick) 3 else 4)
            s.feeError != null -> { listState.animateScrollToItem(if (quick) 4 else 5); feeFocus.requestFocus() }
            s.dateError != null || s.timeError != null -> listState.animateScrollToItem(if (quick) 5 else 6)
        }
    }
    val confirming = s.original?.status == TransactionStatus.NEEDS_REVIEW || s.fromDraft
    // An existing captured row keeps its captureId, but editing it is a save, not a confirmation.
    val capturing = confirming || (s.original == null && s.captureId != null)
    val saveLabel = if (s.type == TransactionType.TRANSFER) {
        if (capturing) "Confirm transfer" else "Save transfer"
    } else if (capturing) "Confirm transaction" else "Save transaction"
    val saveEnabled = s.ready && !s.saving
    if (s.viewing) {
        StickyActionScaffold(actions = {
            Button(onClick = model::startEditing, enabled = s.original != null, modifier = WideButton) {
                Text(if (s.type == TransactionType.TRANSFER) "Edit transfer" else "Edit transaction")
            }
        }) { contentModifier -> TransactionDetails(s, model, appLabels, contentModifier, { s.original?.let { model.navigate("duplicate/${it.id}") } },
            split = model::openSplit, reviewDuplicates = { model.reviewDuplicates(true) }) { if (s.dirty) delete = true else model.delete() } }
    } else StickyActionScaffold(actions = {
            // Confirming is the one moment money starts to count, so it takes the confirmed tick's color.
            Button(onClick = model::save, enabled = saveEnabled, modifier = WideButton,
                colors = if (confirming) ButtonDefaults.buttonColors(containerColor = MaterialTheme.accents.confirmed,
                    contentColor = MaterialTheme.accents.onConfirmed) else ButtonDefaults.buttonColors()) {
                if (confirming) Icon(painterResource(Res.drawable.symbol_check), null, Modifier.padding(end = 8.dp).size(18.dp))
                Text(saveLabel)
            }
    }, topBarAction = { TextButton(onClick = model::save, enabled = saveEnabled) { Text(saveLabel) } }) { contentModifier ->
        val typeSelector: @Composable () -> Unit = {
            Segments(TransactionType.entries.map { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } },
                TransactionType.entries.indexOf(s.type)) { model.edit(type = TransactionType.entries[it]) }
            // The segments already offer every type, and history fills the rest of a new expense or income.
            if (!quick) {
                val recentTypes = s.recentManualEntries.map { it.type }.distinct().filter { it != s.type }
                RecentValueChips("Recent types", recentTypes.map { it.filterLabel() }) { model.edit(type = recentTypes[it]) }
            }
        }
        val historyFills = quick && s.type != TransactionType.TRANSFER
        val favorites: @Composable () -> Unit = {
            if (model.supportsManualFavorites && s.original == null && s.captureId == null && !s.fromDraft) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (s.manualEntryFavorites.isNotEmpty()) OutlinedButton(onClick = { favoriteManager = true }) { Text("Favorites (${s.manualEntryFavorites.size})") }
                    TextButton(enabled = s.ready && !s.saving, onClick = { favoriteName = ""; favoriteDialog = true }) { Text("Save favorite") }
                }
            }
        }
        val titleField: @Composable () -> Unit = {
            val label = if (quick) stringResource(if (s.titleRequired) Res.string.editor_what_for else Res.string.editor_what_for_optional)
                else if (s.titleRequired) "Description" else "Description (optional)"
            OutlinedTextField(s.title, { model.edit(title = it) }, label = { Text(label) },
                isError = s.titleError != null, supportingText = s.titleError?.let { { Text(it) } },
                modifier = Modifier.fillMaxWidth().focusRequester(titleFocus), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = if (quick) ImeAction.Done else ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { amountFocus.requestFocus() }, onDone = { if (s.ready && !s.saving) model.save() }))
            val recentTitles = s.recentManualEntries.map { it.title }.filter(String::isNotBlank).distinct().take(4)
            RecentValueChips("Recent descriptions", recentTitles) { model.edit(title = recentTitles[it]) }
        }
        val amountField: @Composable () -> Unit = {
            MoneyField(s.amount, { model.edit(amount = it) }, currency = s.currency,
                label = { Text(if (s.type == TransactionType.TRANSFER) "Amount to transfer (${s.currency})" else "Amount (${s.currency})") },
                isError = s.amountError != null, supportingText = s.amountError?.let { { Text(it) } },
                placeholder = { Text("0.00") },
                modifier = Modifier.fillMaxWidth().focusRequester(amountFocus),
                textStyle = if (quick) MaterialTheme.typography.balance else LocalTextStyle.current,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (quick) ImeAction.Next else ImeAction.Done),
                keyboardActions = KeyboardActions(onNext = { titleFocus.requestFocus() }, onDone = { if (s.ready && !s.saving) model.save() }))
            if (!historyFills) {
                val recentAmounts = s.recentManualEntries.filter { e -> s.accounts.find { it.id == e.accountId }?.currency == s.currency }
                    .map { it.amountMinor }.distinct().take(4)
                RecentValueChips("Recent amounts", recentAmounts.map { money(it, s.currency) }) { model.edit(amount = amountText(recentAmounts[it], s.currency)) }
            }
        }
        val accountFields: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.type == TransactionType.TRANSFER) {
                    if (!quick) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(painterResource(Res.drawable.symbol_swap_horiz), null, tint = MaterialTheme.colorScheme.primary)
                        Text("Move money between your accounts", style = MaterialTheme.typography.titleMedium)
                    }
                    Text("The amount leaves From and arrives in To. Only the fee counts as spending.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                AccountPicker(if (s.type == TransactionType.TRANSFER) "From account" else "Account",
                    s.accountId, s.accounts.filter { (!it.archived || it.id == s.original?.accountId) && (s.original == null || it.currency == s.original?.currency) &&
                        ((s.captureId == null && !s.fromDraft) || it.currency == Currencies.DEFAULT) }, s.accountError,
                    suggested = s.suggestedAccountIds, frequent = s.frequentAccountIds, note = guessNote(s, s.accountId), choose = model::chooseAccount)
                if (!historyFills) {
                    val recentAccountIds = s.recentManualEntries.mapNotNull { it.accountId }.distinct().filter { id -> s.accounts.any { it.id == id && !it.archived && it.id != s.accountId } }.take(4)
                    RecentValueChips("Recent accounts", recentAccountIds.mapNotNull { id -> s.accounts.find { it.id == id }?.name }) {
                        model.chooseAccount(recentAccountIds[it])
                    }
                }
                if (s.type == TransactionType.TRANSFER) {
                    Icon(painterResource(Res.drawable.symbol_arrow_downward), null,
                        Modifier.align(Alignment.CenterHorizontally), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    AccountPicker("To account", s.toAccountId,
                        s.accounts.filter { (!it.archived || it.id == s.original?.toAccountId) && it.id != s.accountId && it.currency == s.currency }, s.toAccountError,
                        suggested = s.suggestedAccountIds, frequent = s.frequentAccountIds, note = guessNote(s, s.toAccountId, inbound = true)) { model.edit(toAccountId = it) }
                    val recentDestinationIds = s.recentManualEntries.mapNotNull { it.toAccountId }.distinct().filter { id -> s.accounts.any { it.id == id && !it.archived && it.id != s.toAccountId && it.id != s.accountId && it.currency == s.currency } }.take(4)
                    RecentValueChips("Recent destinations", recentDestinationIds.mapNotNull { id -> s.accounts.find { it.id == id }?.name }) {
                        model.edit(toAccountId = recentDestinationIds[it])
                    }
                }
                if (s.accounts.none { !it.archived }) {
                    TextButton(onClick = { model.navigate("account/0") }) { Text("Create an account") }
                }
            }
        }
        val transferFee: @Composable () -> Unit = {
            val origin = s.accounts.find { it.id == s.accountId }
            if (s.feeRequired) {
                MoneyField(s.fee, { model.edit(fee = it) }, currency = s.currency, label = { Text("Transfer fee (${s.currency}) · Required") },
                    supportingText = { Text(s.feeError ?: "Charged to ${origin?.name}. Enter 0 if this transfer was free.") },
                    isError = s.feeError != null, placeholder = { Text("0.00") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth().focusRequester(feeFocus))
            } else Text(if (origin?.freeTransfer == true) "Free transfer · No fee" else "Choose a From account to set the fee.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val amount = parseAmountMinor(s.amount, s.currency)
            val fee = if (!s.feeRequired) 0L else parseFeeMinor(s.fee, s.currency)
            if (origin != null && amount != null && fee != null && amount <= Long.MAX_VALUE - fee) {
                Text("Total from ${origin.name}: ${money(amount + fee, s.currency)}\nTo account receives: ${money(amount, s.currency)}",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
            }
        }
        val debtField: @Composable () -> Unit = {
            val payable = s.debts.filter { it.direction.paymentType == s.type && !it.billedToCard && (it.paidOffAt == null || it.id == s.debtId) }
            if (s.type != TransactionType.TRANSFER && (payable.isNotEmpty() || s.debtId != null)) {
                val options = listOf<Debt?>(null) + payable
                ChoiceField("Debt", s.debts.find { it.id == s.debtId }?.name ?: "None", options,
                    supporting = if (s.type == TransactionType.EXPENSE) "Pays down a debt you owe" else "Repays money owed to you",
                    label = { it?.name ?: "None" }) { model.edit(debtId = it?.id) }
            }
        }
        val categoryFields: @Composable () -> Unit = {
            val choices = s.categories.filter { it.type == s.type && (!it.archived || it.id == s.original?.categoryId) }.nested()
            val names = choices.associate { it.id to it.name }
            CategoryField(s.category, choices.map { it.name },
                choices.mapNotNull { c -> c.parentId?.let { names[it] }?.let { c.name to it } }.toMap(),
                choices.associate { it.name to it.id },
                suggestionIds = choices.filterNot { it.archived }.map { it.id }.toSet()) { model.chooseCategory(it) }
            if (!historyFills) {
                val recentCategoryIds = s.recentManualEntries.filter { it.type == s.type }
                    .mapNotNull { it.categoryId }.distinct().filter { id -> choices.any { it.id == id } }.take(4)
                val recentCategories = recentCategoryIds.mapNotNull { id -> choices.find { it.id == id }?.name }
                RecentValueChips("Recent categories", recentCategories) { model.chooseCategoryId(recentCategoryIds[it]) }
            }
            s.rule?.takeIf { names[it.categoryId] == s.category }?.let { rule ->
                TextButton(onClick = { model.navigate("merchant-rule/${rule.id}") },
                    modifier = Modifier.semantics { if (quick) liveRegion = LiveRegionMode.Polite }) {
                    Icon(painterResource(Res.drawable.symbol_label), null, Modifier.padding(end = Space.sm).size(18.dp))
                    Text("From your rule for ${rule.pattern}")
                }
            }
        }
        val missionField: @Composable () -> Unit = {
            if (s.type != TransactionType.INCOME) {
                val today = remember { kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
                val taggable = s.todos.filter { !it.endedBy(today) || it.id == s.todoId }
                    .sortedWith(compareBy<Todo> { it.period }.thenBy { it.title.lowercase() })
                if (taggable.isNotEmpty() || s.todoId != null) {
                    ChoiceField("Mission", s.todos.find { it.id == s.todoId }?.title ?: if (s.todoId != null) "Deleted mission" else "None",
                        listOf<Todo?>(null) + taggable,
                        supporting = "Counts when confirmed in the mission's period, regardless of category or account. Minimums still apply.",
                        label = { it?.let { todo -> "${todo.title} · ${todo.period.title()}" } ?: "None" }) { model.edit(todoId = it?.id) }
                }
            }
        }
        val dateFields: @Composable () -> Unit = { DateTimeFields(s.date, s.time, onDate = { model.edit(date = it) }, onTime = { model.edit(time = it) },
            dateError = s.dateError, timeError = s.timeError,
            focusDateError = s.titleError == null && s.amountError == null && s.feeError == null && s.dateError != null,
            focusTimeError = s.titleError == null && s.amountError == null && s.feeError == null && s.dateError == null && s.timeError != null,
            note = "Before this account's balance date — won't change its balance.".takeIf { s.beforeBalanceDate }) }
        val sourceDetails: @Composable () -> Unit = {
            val sourceLabel = s.sourceApp?.let { appLabels[it] ?: it } ?: "Manual"
            Column {
                ListItem(headlineContent = { Text("Source details") }, supportingContent = { Text("Selected source: $sourceLabel") },
                    trailingContent = { Icon(painterResource(Res.drawable.symbol_expand_more), null,
                        Modifier.rotate(if (sourceExpanded) 180f else 0f)) },
                    modifier = Modifier.clip(MaterialTheme.shapes.large).clickable { sourceExpanded = !sourceExpanded }
                        .semantics { stateDescription = if (sourceExpanded) "Expanded" else "Collapsed" })
                AnimatedVisibility(sourceExpanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (s.original?.captureId != null || s.captureId != null) {
                            Text("Source: $sourceLabel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            ChoiceField("Source app", sourceLabel,
                                (listOf<String?>(null) + s.apps.filter { it.listening }.map { it.packageName } + s.sourceApp).distinct(),
                                searchable = true, emptyLabel = "sources", searchText = { it.orEmpty() },
                                label = { pkg -> pkg?.let { appLabels[it] ?: it } ?: "Manual" }) { model.edit(sourceApp = it) }
                        }
                        s.identifiers.orEmpty().forEach {
                            Text("${it.type.label} ID: ${it.value}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (s.sourceText != null || s.original?.captureId != null || s.captureId != null)
                            Text("Source notification (device only): ${s.sourceText ?: "Raw text not retained. Turn on \"Keep raw text on device\" in the notification log to keep it for future notifications."}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        LazyColumn(contentModifier.padding(horizontal = Space.lg), state = listState, contentPadding = PaddingValues(bottom = Space.lg), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (quick) {
            // The error scroll above counts on this order.
            item { typeSelector() }
            item { amountField() }
            item { titleField() }
            item { accountFields() }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.type == TransactionType.TRANSFER) transferFee() else categoryFields()
                    // Always composed, so TalkBack announces the note when it appears.
                    Box(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
                        s.filledFrom?.let { Text(stringResource(Res.string.editor_filled_from_history, it),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            item {
                val expanded = moreDetails == true
                Column {
                    ListItem(headlineContent = { Text(stringResource(Res.string.editor_more_details)) },
                        supportingContent = { MoreDetailsSummary(s) },
                        trailingContent = { Icon(painterResource(Res.drawable.symbol_expand_more), null,
                            Modifier.rotate(if (expanded) 180f else 0f)) },
                        modifier = Modifier.clip(MaterialTheme.shapes.large).clickable { moreDetails = !expanded }
                            .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" })
                    AnimatedVisibility(expanded) {
                        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            dateFields()
                            debtField()
                            missionField()
                            favorites()
                            sourceDetails()
                        }
                    }
                }
            }
        } else {
            item {
                AnimatedVisibility(reviewing) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatusMark(confirmed = false, size = 16.dp)
                            Text(s.sourceReason ?: "Parsed on your device. Check the details before confirming.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        }
                    }
                }
            }
            item { typeSelector(); favorites() }
            item { titleField() }
            item { amountField() }
            item { accountFields() }
            item {
                // One item, so the field indices the error scroll targets stay put.
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (s.type == TransactionType.TRANSFER) transferFee() else {
                        categoryFields()
                        debtField()
                    }
                    missionField()
                }
            }
            item { dateFields() }
            item { sourceDetails() }
        }
        // Only a saved transaction carries tags; they save immediately, apart from the form's Save.
        s.original?.id?.takeIf { it > 0 }?.let { id -> item {
            val (tags, links) = model.tagging.collectAsState(emptyList<Tag>() to emptyMap()).value
            TransactionTags(tags, links[id].orEmpty(), model::toggleTag, model::createTag)
        } }
        item {
            AnimatedVisibility(s.error != null && listOf(s.titleError, s.amountError, s.feeError, s.dateError, s.timeError).all { it == null }) {
                s.error?.let { error -> Text(error, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        }
        if (s.original != null) item {
            TextButton(enabled = !s.saving && !s.dirty, onClick = { model.navigate("duplicate/${s.original!!.id}") }) { Text("Duplicate transaction") }
            TextButton(enabled = s.ready && !s.saving && !s.dirty, onClick = model::openSplit) { Text(if (s.splitSize > 1) "Edit split" else "Split transaction") }
        }
        if (s.original != null) item {
            TextButton(colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error), onClick = { if (s.dirty) delete = true else model.delete() }) {
                Text("Delete transaction")
            }
        }
    }
    if (favoriteDialog) AlertDialog(onDismissRequest = { favoriteDialog = false }, title = { Text("Save favorite") },
        text = { OutlinedTextField(favoriteName, { favoriteName = it }, label = { Text("Favorite name") }, singleLine = true) },
        confirmButton = { TextButton(enabled = favoriteName.isNotBlank() && !s.saving, onClick = {
            favoriteDialog = false; model.saveManualFavorite(favoriteName)
        }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { favoriteDialog = false }) { Text("Cancel") } })
    if (favoriteManager) AlertDialog(onDismissRequest = { favoriteManager = false }, title = { Text("Favorites") },
        text = { Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            s.manualEntryFavorites.forEach { favorite ->
                Column(Modifier.fillMaxWidth()) {
                    TextButton(onClick = { favoriteManager = false; model.applyFavorite(favorite) }, modifier = Modifier.fillMaxWidth()) {
                        Text("${favorite.name} · ${money(favorite.amountMinor, s.accounts.find { it.id == favorite.accountId }?.currency ?: Currencies.DEFAULT)}", modifier = Modifier.fillMaxWidth())
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { renameFavoriteId = favorite.id; renameFavoriteName = favorite.name; favoriteManager = false },
                            modifier = Modifier.semantics { contentDescription = "Rename ${favorite.name}" }) { Text("Rename") }
                        TextButton(onClick = { deleteFavoriteId = favorite.id; favoriteManager = false },
                            modifier = Modifier.semantics { contentDescription = "Delete ${favorite.name}" }) { Text("Delete") }
                    }
                }
            }
        } }, confirmButton = { TextButton(onClick = { favoriteManager = false }) { Text("Done") } })
    renameFavoriteId?.let { id -> AlertDialog(onDismissRequest = { renameFavoriteId = null }, title = { Text("Rename favorite") },
        text = { OutlinedTextField(renameFavoriteName, { renameFavoriteName = it }, label = { Text("Favorite name") }, singleLine = true) },
        confirmButton = { TextButton(enabled = renameFavoriteName.isNotBlank(), onClick = { renameFavoriteId = null; model.renameManualFavorite(id, renameFavoriteName) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = { renameFavoriteId = null }) { Text("Cancel") } }) }
    deleteFavoriteId?.let { id -> AlertDialog(onDismissRequest = { deleteFavoriteId = null }, title = { Text("Delete favorite?") },
        text = { Text("This removes the saved favorite. No transactions are changed.") },
        confirmButton = { TextButton(onClick = { deleteFavoriteId = null; model.deleteManualFavorite(id) }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { deleteFavoriteId = null }) { Text("Cancel") } }) }
    }
    if (s.splitRows.isNotEmpty()) SplitEditorSheet(s.splitRows, s.categories, s.saving, s.splitError,
        onSave = model::allocatePurchase, onDismiss = model::closeSplit)
    if (delete) DeleteUnsavedDialog("Delete transaction?", onDelete = { delete = false; model.delete() }, onDismiss = { delete = false })
}

/** The collapsed row names the date, since a wrong one is easy to miss once folded away. */
@Composable
private fun MoreDetailsSummary(s: EditorState) {
    val date = runCatching { LocalDate.parse(s.date) }.getOrNull()
    val today = remember { kotlin.time.Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date }
    val shortDate = rememberLocalShortDate()
    val time = formatTime(s.time, is24HourClock())
    Column {
        Text(when {
            date == null -> "${s.date}, $time"
            date == today -> stringResource(Res.string.editor_today_at, time)
            date.year == today.year -> "${shortDate(date)}, $time"
            else -> "${shortDate(date)} ${date.year}, $time"
        })
        if (s.beforeBalanceDate) Text("Before this account's balance date — won't change its balance.")
    }
}

@Composable
private fun RecentValueChips(label: String, values: List<String>, onSelect: (Int) -> Unit) {
    if (values.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            values.forEachIndexed { index, value ->
                SuggestionChip(onClick = { onSelect(index) }, label = { Text(value, maxLines = 1) })
            }
        }
    }
}

private const val RELEASE_NOTES_URL = "https://github.com/kryoware/notifly/releases"
internal const val PRIVACY_POLICY_URL = "https://notifly.bsumatra.dev/privacy"
private const val HELP_URL = "https://www.google.com/search?q=notifly+help"

@Composable
internal fun SettingsSection(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 20.dp, bottom = 12.dp).semantics { heading() },
    )
}

internal fun localDateTimeLabel(instant: Instant, is24Hour: Boolean, zone: TimeZone = TimeZone.currentSystemDefault()): String {
    val local = instant.toLocalDateTime(zone)
    return "${shortDate(local.date)}, ${local.date.year}, ${formatTime("${local.hour}:${local.minute}", is24Hour)}"
}

internal fun transactionCount(count: Int) = "$count ${if (count == 1) "transaction" else "transactions"}"

internal fun formatTime(value: String, is24Hour: Boolean): String {
    val parts = value.split(":")
    val hour = parts.getOrNull(0)?.toIntOrNull() ?: return value
    val minute = parts.getOrNull(1)?.toIntOrNull() ?: return value
    if (is24Hour) return "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
    val suffix = if (hour < 12) "AM" else "PM"
    val displayHour = when (val twelveHour = hour % 12) { 0 -> 12; else -> twelveHour }
    return "$displayHour:${minute.toString().padStart(2, '0')} $suffix"
}

/** One rounded card per group; rows inside stay square and touch, so only the card's outer corners round. */
@Composable
internal fun SettingsGroup(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.large), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(content = content)
    }
}

/**
 * Displays a square setting row; [SettingsGroup] supplies the rounded outline.
 * A non-null [checked] with [onCheckedChange] makes the whole row toggle; otherwise [onClick] handles taps.
 */
@Composable
internal fun SettingsRow(
    title: String,
    subtitle: String? = null,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: (() -> Unit)? = null,
    checked: Boolean? = null,
    onCheckedChange: ((Boolean) -> Unit)? = null,
    external: Boolean = false,
    trailingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    titleMaxLines: Int = Int.MAX_VALUE,
) {
    val shapes = ListItemShapes(RectangleShape, RectangleShape, RectangleShape, RectangleShape, RectangleShape, RectangleShape)
    // Default segmented container is `surface`, which vanishes against the screen; only checked rows got a fill.
    val colors = ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        selectedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        selectedContentColor = MaterialTheme.colorScheme.onSurface,
    )
    val supporting: (@Composable () -> Unit)? = subtitle?.let { { Text(it, color = subtitleColor) } }
    val headline: @Composable () -> Unit = { Text(title, maxLines = titleMaxLines, overflow = TextOverflow.Ellipsis) }
    val trailing: (@Composable () -> Unit)? = trailingContent ?: when {
        checked != null -> { { Switch(checked = checked, onCheckedChange = null) } }
        onClick != null && external -> { { Icon(painterResource(Res.drawable.symbol_open_in_new), "Opens in browser") } }
        onClick != null -> { { Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null,
            modifier = mirroredIconModifier()) } }
        else -> null
    }
    when {
        checked != null && onCheckedChange != null -> SegmentedListItem(
            checked = checked, onCheckedChange = onCheckedChange, shapes = shapes, colors = colors,
            modifier = Modifier.fillMaxWidth(), leadingContent = leadingContent, supportingContent = supporting, trailingContent = trailing,
            content = headline)
        onClick != null -> SegmentedListItem(
            onClick = onClick, shapes = shapes, colors = colors, modifier = Modifier.fillMaxWidth(),
            leadingContent = leadingContent, supportingContent = supporting, trailingContent = trailing, content = headline)
        else -> SegmentedListItem(shapes = shapes, colors = colors, modifier = Modifier.fillMaxWidth(),
            leadingContent = leadingContent, supportingContent = supporting, trailingContent = trailing, content = headline)
    }
}

/**
 * Shows local preferences, capture permissions, security, and ledger management actions.
 * Data controls appear only with [transactions] and are disabled in [demo] or when [allowDataTransfer] is false.
 * [isDebugBuild] exposes the action to replay onboarding.
 */
@Composable
fun SettingsScreen(
    model: SettingsModel,
    permissionAvailable: Boolean,
    requestPermission: () -> Unit,
    versionName: String,
    isDebugBuild: Boolean,
    biometricAvailable: Boolean = false,
    authenticateBiometric: (onSuccess: () -> Unit) -> Unit = {},
    crashReportingAvailable: Boolean = false,
    demo: Boolean = false,
    onDemo: (Boolean) -> Unit = {},
    transactions: ph.notifly.domain.repository.TransactionRepository? = null,
    onDataMessage: suspend (String) -> Unit = {},
    allowDataTransfer: Boolean = true,
    ledger: ph.notifly.domain.repository.LedgerRepository? = null,
    notificationsAllowed: Boolean = true,
    requestNotifications: () -> Unit = {},
    /** Real setup progress in words; null hides the Setup guide row. */
    setupSummary: String? = null,
    onEditSyncTransaction: ((Long) -> Unit)? = null,
) {
    val s by model.state.collectAsState()
    val source = org.koin.compose.koinInject<ph.notifly.domain.source.TransactionSource>()
    val connection by source.connection.collectAsState()
    val uriHandler = LocalUriHandler.current
    val serverSync = org.koin.compose.getKoin().getOrNull<ph.notifly.domain.repository.ServerSync>()
    var showServerSync by rememberSaveable { mutableStateOf(false) }
    if (showServerSync && serverSync != null) ServerSyncSettings(serverSync, onEdit = onEditSyncTransaction, onReview = { showServerSync = false; model.navigate("sync-review") }) { showServerSync = false }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
        contentPadding = PaddingValues(bottom = Space.xxl + LocalBottomNavigationClearance.current),
    ) {
        item {
            SettingsGroup {
                if (!demo && serverSync != null) SettingsRow("Self-hosted server", "Sync confirmed transactions", onClick = { showServerSync = true })
                val listening = permissionAvailable && connection == "Connected"
                SettingsRow(
                    "Permissions",
                    when {
                        demo -> "Switch off demo mode to change notification access"
                        permissionAvailable -> "On · Listener ${connection.lowercase()}"
                        else -> "Off · Manual entry still works"
                    },
                    subtitleColor = if (!demo && listening) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    onClick = if (demo) null else requestPermission,
                )
                if (!notificationsAllowed) SettingsRow(
                    "Notifications blocked",
                    if (demo) "Switch off demo mode to change notification settings" else "Allow notifications in Android settings",
                    onClick = if (demo) null else requestNotifications,
                )
            }
        }

        item { SettingsSection("Money") }
        item {
            SettingsGroup {
                SettingsRow("Accounts", "Bank, card and wallet balances and app links", onClick = { model.navigate("accounts") })
                SettingsRow("Categories", "Customize income and expense categories", onClick = { model.navigate("categories") })
                SettingsRow("Tags", "Group transactions across categories, such as a trip or a project", onClick = { model.navigate("tags") })
            SettingsRow("Merchant rules", "Categories Notifly fills in for merchants you choose or confirm", onClick = { model.navigate("merchant-rules") })
                SettingsRow("Budgets", "Set a spending limit and split it across categories", onClick = { model.navigate("budgets") })
                SettingsRow("Pay schedule", paySummary(s.paySchedule), onClick = { model.navigate("pay-schedule") })
                SettingsRow("Assign accounts", "Review captured transactions without an account", onClick = { model.navigate("account-review") })
            }
        }

        item { SettingsSection("Capture") }
        item {
            SettingsGroup {
                SettingsRow("Allowed notification apps", "Only these apps can provide payment alerts to Notifly", onClick = { model.navigate("allow-list") })
                SettingsRow("Notification templates", "Local amount and direction rules for allowed apps", onClick = { model.navigate("notification-templates") })
                SettingsRow("Capture health", "Check access and get recovery help if alerts stop", onClick = { model.navigate("capture-health") })
                SettingsRow("Notification log", "See what was captured and what couldn't be read", onClick = { model.navigate("log") })
                SettingsRow("Finance apps", "Link apps to accounts for transfer detection; this does not allow notifications", onClick = { model.navigate("finance-apps") })
                if (model.accurateOcrAvailable) SettingsRow(
                    "Accurate text recognition",
                    when {
                        demo -> "Switch off demo mode to download or remove the model"
                        s.ocrProgress != null -> "Downloading… ${s.ocrProgress}%"
                        s.ocrFailed -> "Download failed · try again"
                        s.accurateOcr -> "On · uses the accurate model"
                        else -> "Downloads a 15 MB model from GitHub for shared images"
                    },
                    subtitleColor = if (!demo && s.accurateOcr && s.ocrProgress == null && !s.ocrFailed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    checked = s.accurateOcr || s.ocrProgress != null,
                    onCheckedChange = if (demo) null else model::accurateOcr,
                )
            }
        }

        item { SettingsSection("Preferences") }
        item {
            SettingsGroup {
                SettingsRow("Notifications", notificationSummary(s.billReminderDays, s.notifications, notificationsAllowed, is24HourClock()),
                    onClick = { model.navigate("notifications") })
                SettingsRow("Look & feel", "${s.palette.name} · ${s.themeMode.name.lowercase().replaceFirstChar(Char::uppercase)}",
                    onClick = { model.navigate("appearance") })
            }
        }

        item { SettingsSection("Privacy & security") }
        item {
            var pinDialog by remember { mutableStateOf(false) }
            SettingsGroup {
                SettingsRow("App PIN",
                    when {
                        demo -> "Switch off demo mode to change your PIN"
                        s.pinSet -> "Asked every time you open Notifly"
                        else -> "Lock Notifly with a 6-digit PIN"
                    },
                    checked = s.pinSet, onCheckedChange = if (demo) null else { _ -> pinDialog = true })
                if (biometricAvailable) SettingsRow("Unlock with biometrics",
                    when {
                        demo -> "Switch off demo mode to change biometric lock"
                        s.pinSet -> "Use your fingerprint or face instead of the PIN"
                        else -> "Set a PIN first"
                    },
                    checked = s.biometric, onCheckedChange = if (!demo && s.pinSet) { value -> if (value) authenticateBiometric { model.biometric(true) } else model.biometric(false) } else null)
                if (crashReportingAvailable) {
                    TelemetryRow(
                        "Send crash reports",
                        "Sends error types, stack traces, device model and OS/app versions to Sentry. No error messages, notification text, images or transaction details. Disabling may not cancel reports already queued for delivery.",
                        checked = s.crashReporting,
                        enabled = !demo,
                        onCheckedChange = model::crashReporting,
                    )
                    TelemetryRow(
                        "Send usage statistics",
                        "Sends capture and review counts, reason categories, income/expense/transfer direction, source app identifiers and fixed diagnostic logs to Sentry. No amounts, merchants, accounts, notification text or images. Disabling may not cancel data already queued for delivery.",
                        checked = s.usageStatistics,
                        enabled = !demo,
                        onCheckedChange = model::usageStatistics,
                    )
                } else {
                    SettingsRow("Send crash reports", "Not available in this build")
                    SettingsRow("Send usage statistics", "Not available in this build")
                }
                SettingsRow("Privacy policy", "What Notifly collects and how it is used",
                    onClick = { uriHandler.openUri(PRIVACY_POLICY_URL) }, external = true)
            }
            if (pinDialog && s.pinSet) PinDialog(onDismiss = { pinDialog = false }) { pinDialog = false; model.clearPin(it) }
            if (pinDialog && !s.pinSet) PinSetupScreen(onDismiss = { pinDialog = false }) { pinDialog = false; model.setPin(it) }
        }

        item { SettingsSection("Your data") }
        item {
            SettingsGroup {
                if (transactions != null) {
                    TransactionDataControls(transactions, demo || !allowDataTransfer, ledger, onImport = { model.navigate("import") },
                        onReport = { model.navigate("report") }, onMessage = onDataMessage)
                    AppBackupControls(demo || !allowDataTransfer, onDataMessage)
                }
                SettingsRow("Demo mode", "Explore with random sample transactions. Your own data is left untouched.",
                    checked = demo, onCheckedChange = onDemo)
            }
        }

        item { SettingsSection("Help & about") }
        item {
            SettingsGroup {
                if (setupSummary != null) SettingsRow("Setup guide", setupSummary, onClick = { model.navigate("setup-guide") })
                SettingsRow("Help", "Guides for setting up capture", onClick = { uriHandler.openUri(HELP_URL) }, external = true)
                SettingsRow("Report a bug", "Tell us what went wrong", onClick = { model.navigate("bug-report") })
                SettingsRow("Release notes", "What changed in this version", onClick = { uriHandler.openUri("$RELEASE_NOTES_URL/tag/v${versionName.removePrefix("v")}") }, external = true)
                SettingsRow("Open source licenses", "Libraries Notifly is built with", onClick = { model.navigate("licenses") })
                SettingsRow("Version", versionName)
            }
        }

        if (isDebugBuild && !demo) {
            item { SettingsSection("Developer") }
            item {
                SettingsGroup {
                    SettingsRow("Replay onboarding", "Restart the first-run flow", onClick = model::restartOnboarding)
                }
            }
        }
        item { BrandFooter() }
    }
}

private const val AMOUNT_ERROR = "Enter an amount above zero, with at most two decimal places."

/**
 * Split row: the text side opens [details] in a dialog; only the switch toggles.
 */
@Composable
private fun TelemetryRow(title: String, details: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    SettingsRow(title, if (enabled) "Tap to learn more" else "Switch off demo mode to change diagnostic settings",
        onClick = { open = true }, trailingContent = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Icon(painterResource(Res.drawable.symbol_info), contentDescription = null)
            VerticalDivider(Modifier.height(32.dp))
            Switch(checked = checked, enabled = enabled, onCheckedChange = if (enabled) onCheckedChange else null,
                modifier = Modifier.semantics { contentDescription = title })
        }
    })
    if (open) AlertDialog(onDismissRequest = { open = false },
        icon = { Icon(painterResource(Res.drawable.symbol_info), contentDescription = null) },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Text(details)
                Text(stringResource(Res.string.privacy_responsible))
            }
        },
        dismissButton = {
            TextButton(onClick = { uriHandler.openUri(PRIVACY_POLICY_URL) }) { Text(stringResource(Res.string.privacy_policy)) }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } })
}

/**
 * Offers reminders off, on the due day, or one or three days before.
 * Enabling reminders requests notification permission when needed, then calls [choose] without waiting for permission.
 */
@Composable
internal fun BillReminderRow(days: Int?, notificationsAllowed: Boolean, requestNotifications: () -> Unit, choose: (Int?) -> Unit) {
    val options = listOf<Int?>(null, 0, 1, 3)
    fun label(d: Int?) = when (d) { null -> "Off"; 0 -> "On the day"; 1 -> "1 day before"; else -> "$d days before" }
    var open by remember { mutableStateOf(false) }
    SettingsRow("Bill, debt and card reminders", label(days) + if (!notificationsAllowed && days != null) " · Notifications blocked" else "",
        onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Bill, debt and card reminders") },
        text = { Column(Modifier.selectableGroup()) {
            options.forEach { option ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                    selected = days == option, role = androidx.compose.ui.semantics.Role.RadioButton,
                    onClick = {
                        open = false
                        if (option != null && !notificationsAllowed) requestNotifications()
                        choose(option)
                    }), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = days == option, onClick = null)
                    Text(label(option), Modifier.padding(start = 16.dp))
                }
            }
        } }, confirmButton = {}, dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } })
}

@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
fun BudgetsScreen(model: BudgetsModel) {
    val read by model.readState.collectAsState()
    val s = model.state.collectAsState().value ?: run {
        if (read.failed) ReadErrorState(model::retryRead, Modifier.fillMaxSize())
        else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator(Modifier.semantics { contentDescription = "Loading budgets" })
        }
        return
    }
    // Archived categories stay listed while they hold a budget, since it still counts toward the cap.
    val categories = s.categories.filter { it.parentId == null && (!it.archived || it.budgetMinor != null) }
    val progress by model.progress.collectAsState()
    var periodSheet by rememberSaveable { mutableStateOf(false) }
    val adj = budgetPeriodAdjective(s.period.cadence)
    val lc = adj.lowercase()
    val incomeNoun = if (s.period.cadence == BudgetCadence.PAY_SCHEDULE) "income per pay period" else "$lc income"
    val monthly = model.monthlyDraft ?: s.monthly?.let(::amountText).orEmpty()
    val plannedIncome = model.plannedIncomeDraft ?: s.plannedIncome?.let(::amountText).orEmpty()
    LaunchedEffect(s.groups) { model.loadGroups(s.groups) }
    val groups = model.groupDrafts.orEmpty()
    val edits = model.categoryDrafts
    fun text(category: Category) = edits[category.id] ?: category.budgetMinor?.let(::amountText).orEmpty()
    fun invalid(text: String) = text.isNotBlank() && parseAmountMinor(text) == null
    var attempted by remember { mutableStateOf(false) }
    var optionalExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(groups.isNotEmpty(), plannedIncome.isNotBlank()) {
        if (groups.isNotEmpty() || plannedIncome.isNotBlank()) optionalExpanded = true
    }
    var saveAttempt by remember { mutableIntStateOf(0) }
    // Centavo padding on blur must not cancel validation when focus moves to an error.
    fun clearErrorForEdit(before: String, after: String) {
        if (after != before && after != padCents(before)) attempted = false
    }
    val formState = rememberLazyListState()
    val incomeFocus = remember { FocusRequester() }
    val capFocus = remember { FocusRequester() }
    val groupFocus = remember(groups.map { it.id }) { groups.associate { it.id to List(3) { FocusRequester() } } }
    val membershipBring = remember(groups.map { it.id }) { groups.associate { it.id to BringIntoViewRequester() } }
    val categoryFocus = remember(categories.map { it.id }) { categories.associate { it.id to FocusRequester() } }
    val busy by model.busy.collectAsState()
    val cap = parseAmountMinor(monthly)
    val income = parseAmountMinor(plannedIncome)
    val memberships = groups.flatMap { it.categoryIds }
    val groupedIds = memberships.toSet()
    val duplicateIds = memberships.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    val incomeError = invalid(plannedIncome) || groups.any { it.percent } && income == null
    val parsedGroups = groups.mapNotNull { draft ->
        val fixed = if (draft.percent) null else parseAmountMinor(draft.amount)
        val points = if (draft.percent) runCatching { draft.amount.toBasisPoints() }.getOrNull() else null
        if (draft.name.isBlank() || (draft.percent && points == null) || (!draft.percent && fixed == null)) null
        else BudgetGroup(draft.id.takeIf { it > 0 } ?: 0, draft.name, fixed, points, draft.categoryIds, Rollover(draft.rollover))
    }
    val validGroups = parsedGroups.size == groups.size && memberships.size == groupedIds.size
    val amounts = categories.filter { it.id !in groupedIds }.mapNotNull { parseAmountMinor(text(it)) } + groups.mapNotNull { draft ->
        if (draft.percent) {
            val points = runCatching { draft.amount.toBasisPoints() }.getOrNull()
            if (income == null || points == null) null else BudgetGroup(name = draft.name, incomeBasisPoints = points).limit(income)
        } else parseAmountMinor(draft.amount)
    }
    val allocated = amounts.fold(0L) { sum, minor -> if (sum > Long.MAX_VALUE - minor) Long.MAX_VALUE else sum + minor }
    val over = cap != null && allocated > cap
    val lastMonth by model.lastMonth.collectAsState()
    // Item keys in display order, so scroll-to-error indices follow the layout instead of hard-coded positions.
    val order = buildList {
        add("intro"); add("period"); add("cap"); add("optional")
        if (optionalExpanded) add("income")
        groups.forEach { add("group-${it.id}") }
        add("categories")
        if (categories.isEmpty()) add("categories-empty")
        categories.forEach { add("category-${it.id}") }
    }
    val firstInvalid = if (!attempted) null else when {
        invalid(monthly) || over -> Triple(order.indexOf("cap"), capFocus, null)
        incomeError -> Triple(order.indexOf("income"), incomeFocus, null)
        else -> groups.firstNotNullOfOrNull { group ->
            val field = when {
                group.name.isBlank() -> 0
                if (group.percent) runCatching { group.amount.toBasisPoints() }.isFailure else parseAmountMinor(group.amount) == null -> 1
                group.categoryIds.any { it in duplicateIds } -> 2
                else -> null
            }
            field?.let { Triple(order.indexOf("group-${group.id}"), groupFocus.getValue(group.id)[it], if (it == 2) membershipBring.getValue(group.id) else null) }
        } ?: categories.firstNotNullOfOrNull { category ->
            if (category.id !in groupedIds && invalid(text(category))) Triple(order.indexOf("category-${category.id}"), categoryFocus.getValue(category.id), null) else null
        }
    }
    LaunchedEffect(saveAttempt, firstInvalid) {
        firstInvalid?.let { (index, focus, bring) ->
            formState.animateScrollToItem(index.coerceAtLeast(0))
            focus.requestFocus()
            bring?.bringIntoView()
        }
    }
    val save: () -> Unit = {
        saveAttempt++
        attempted = true
        if (!invalid(monthly) && !incomeError && !over && validGroups && categories.none { it.id !in groupedIds && invalid(text(it)) })
            model.save(cap, income, categories.associate { it.id to if (it.id in groupedIds) null else parseAmountMinor(text(it)) }, parsedGroups)
    }
    val saveLabel = if (busy) "Saving…" else "Save budgets"
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val anchor = s.period.anchor
    val intro = when (s.period.cadence) {
        BudgetCadence.MONTHLY -> "Monthly allocations reset on the ${dayLabel(anchor.day)}."
        BudgetCadence.WEEKLY -> "Weekly allocations reset every ${weekdayName(anchor)}."
        BudgetCadence.FORTNIGHTLY -> "Biweekly allocations reset every other ${weekdayName(anchor)}."
        BudgetCadence.PAY_SCHEDULE -> "Pay period allocations reset on each payday."
    } + " Only confirmed expenses count toward them."
    val lastPeriod = when (s.period.cadence) {
        BudgetCadence.MONTHLY -> "last month"
        BudgetCadence.WEEKLY -> "last week"
        BudgetCadence.FORTNIGHTLY -> "in the last two weeks"
        BudgetCadence.PAY_SCHEDULE -> "last pay period"
    }
    fun spentHint(minor: Long) = if (minor == 0L) "Nothing spent $lastPeriod" else "${money(minor)} spent $lastPeriod"
    val hideAmounts by model.hideAmounts.collectAsState()
    if (periodSheet) BudgetPeriodSheet(model, s.period, s.paySchedule, hidden = hideAmounts) { periodSheet = false }
    StickyActionScaffold(actions = {
        Button(onClick = save, enabled = !busy, modifier = WideButton) { Text(saveLabel) }
    }, topBarAction = { TextButton(onClick = save, enabled = !busy) { Text(saveLabel) }
    }) { contentModifier ->
        Column(contentModifier.fillMaxSize()) {
            ReadErrorBanner(read.failed, model::retryRead, Modifier.padding(horizontal = Space.lg))
            LazyColumn(
                Modifier.weight(1f).padding(horizontal = Space.lg),
                state = formState,
                contentPadding = PaddingValues(bottom = Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.lg),
            ) {
                item(key = "intro") {
                    Text(intro, Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodyMedium, color = muted)
                }
                item(key = "period") {
                    val locked = model.hasDrafts
                    ListItem(
                        headlineContent = { Text("Budget period") },
                        supportingContent = { Text(if (locked) "Save or discard your changes first."
                            else progress?.let { "$adj · ${periodRange(it.period)}" } ?: adj) },
                        trailingContent = { TextButton(onClick = { periodSheet = true }, enabled = !locked) { Text("Change") } },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.clip(MaterialTheme.shapes.small))
                }
                item(key = "cap") { Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    MoneyField(monthly, { clearErrorForEdit(monthly, it); model.monthlyDraft = it }, label = { Text("$adj budget") }, Modifier.fillMaxWidth().focusRequester(capFocus),
                        isError = attempted && (invalid(monthly) || over),
                        supportingText = when {
                            attempted && invalid(monthly) -> { { Text(AMOUNT_ERROR) } }
                            attempted && over -> { { Text("Group and category allocations exceed this cap. Raise it or lower an allocation.") } }
                            else -> ({ Text(lastMonth?.total?.let { spentHint(it) + " · blank for no cap" } ?: "Overall spending limit. Leave blank for no cap.") })
                        })
                    if (cap != null) CarryOver(model.capPolicyDraft ?: s.capRollover.policy, progress?.cap.takeUnless { hideAmounts }) {
                        model.capPolicyDraft = it.takeIf { p -> p != s.capRollover.policy }
                    }
                    Allocation(allocated, cap)
                } }
                item(key = "optional") { BudgetSectionHeader("Planned income & shared groups",
                    if (optionalExpanded) "Optional: give several categories one shared limit."
                    else "Optional · set planned income for percentage groups or share a limit across categories.") {
                    if (optionalExpanded) TextButton(onClick = { model.addGroup(); attempted = false }) { Text("Add group") }
                    else TextButton(onClick = { optionalExpanded = true }) { Text("Set up") }
                } }
                if (optionalExpanded) item(key = "income") { MoneyField(plannedIncome, { clearErrorForEdit(plannedIncome, it); model.plannedIncomeDraft = it },
                    label = { Text("Planned $incomeNoun") }, Modifier.fillMaxWidth().focusRequester(incomeFocus),
                    isError = attempted && incomeError, supportingText = when {
                        attempted && invalid(plannedIncome) -> ({ Text(AMOUNT_ERROR) })
                        attempted && incomeError -> ({ Text("Set positive planned $incomeNoun to use a percentage.") })
                        else -> ({ Text("Only needed for groups that use a percentage of income.") })
                    }) }
                items(groups, key = { "group-${it.id}" }) { group ->
                    val focus = groupFocus.getValue(group.id)
                    val duplicateCategory = categories.firstOrNull { it.id in group.categoryIds && it.id in duplicateIds }?.id
                    val groupSpent = lastMonth?.let { spend -> categories.filter { it.id in group.categoryIds }.sumOf { spend.categories[it.name] ?: 0L } }
                    SettingsGroup {
                        Column(Modifier.padding(start = Space.lg, end = Space.lg, top = Space.lg, bottom = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                            OutlinedTextField(group.name, { model.updateGroup(group.copy(name = it)); attempted = false },
                                label = { Text("Group name") }, modifier = Modifier.fillMaxWidth().focusRequester(focus[0]), singleLine = true,
                                isError = attempted && group.name.isBlank(), supportingText = if (attempted && group.name.isBlank()) ({ Text("Enter a group name.") }) else null)
                            SettingsRow("Use percent of planned income", checked = group.percent,
                                onCheckedChange = { model.updateGroup(group.copy(percent = it, amount = "")); attempted = false })
                            if (group.percent) OutlinedTextField(group.amount, { model.updateGroup(group.copy(amount = it)); attempted = false },
                                label = { Text("Percent of planned income") }, suffix = { Text("%") }, modifier = Modifier.fillMaxWidth().focusRequester(focus[1]),
                                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                isError = attempted && (runCatching { group.amount.toBasisPoints() }.isFailure || income == null),
                                supportingText = if (attempted && income == null) ({ Text("Set planned $incomeNoun to use a percentage.") })
                                    else if (attempted && runCatching { group.amount.toBasisPoints() }.isFailure) ({ Text("Enter a percentage from 0.01% to 100% with up to two decimals.") })
                                    else income?.let { planned -> runCatching { group.amount.toBasisPoints() }.getOrNull()?.let { points ->
                                        { Text("$adj limit · ${money(BudgetGroup(name = group.name, incomeBasisPoints = points).limit(planned)!!)}") }
                                    } })
                            else MoneyField(group.amount, { clearErrorForEdit(group.amount, it); model.updateGroup(group.copy(amount = it)) },
                                label = { Text("Fixed $lc limit") }, modifier = Modifier.fillMaxWidth().focusRequester(focus[1]),
                                isError = attempted && parseAmountMinor(group.amount) == null,
                                supportingText = if (attempted && parseAmountMinor(group.amount) == null) ({ Text(AMOUNT_ERROR) })
                                    else groupSpent?.takeIf { group.categoryIds.isNotEmpty() }?.let { { Text(spentHint(it)) } })
                            CarryOver(group.rollover, progress?.groups?.get(group.id).takeUnless { hideAmounts }) { model.updateGroup(group.copy(rollover = it)) }
                            Text("Choose categories. Their individual limits will be cleared when you save.", style = MaterialTheme.typography.bodySmall, color = muted)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                                categories.forEach { category -> FilterChip(category.id in group.categoryIds, {
                                    model.updateGroup(group.copy(categoryIds = if (category.id in group.categoryIds) group.categoryIds - category.id else group.categoryIds + category.id))
                                    attempted = false
                                }, leadingIcon = if (category.id in group.categoryIds) { { Icon(painterResource(Res.drawable.symbol_check), null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
                                    label = { Column {
                                    Text(category.name + if (category.budgetMinor != null) " · individual limit clears" else "")
                                    if (attempted && category.id in group.categoryIds && category.id in duplicateIds)
                                        Text("Each category can belong to one group.", style = MaterialTheme.typography.bodySmall)
                                } }, modifier = Modifier.heightIn(min = 48.dp).then(if (category.id == duplicateCategory) Modifier.focusRequester(focus[2]).focusProperties { canFocus = true }.bringIntoViewRequester(membershipBring.getValue(group.id)) else Modifier),
                                    colors = if (attempted && category.id in group.categoryIds && category.id in duplicateIds)
                                        FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.errorContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onErrorContainer) else FilterChipDefaults.filterChipColors()) }
                            }
                            TextButton(onClick = { model.removeGroup(group.id); attempted = false }, modifier = Modifier.align(Alignment.End),
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove group") }
                        }
                    }
                }
                item(key = "categories") { BudgetSectionHeader("Categories", "Set individual $lc limits, or leave blank for no limit.") }
                if (categories.isEmpty()) item(key = "categories-empty") { Text("Add a spending category to give it a budget.", color = muted) }
                items(categories, key = { "category-${it.id}" }) { category ->
                    val value = text(category)
                    val name = category.name + if (category.archived) " · Archived" else ""
                    val hint = lastMonth?.let { spentHint(it.categories[category.name] ?: 0L) }
                    if (category.id in groupedIds) ListItem(
                        headlineContent = { Text(name) },
                        supportingContent = { Text(listOfNotNull("Shares ${groups.filter { category.id in it.categoryIds }.joinToString { it.name.ifBlank { "Unnamed group" } }} limit", hint).joinToString(" · ")) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.clip(MaterialTheme.shapes.small))
                    else Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        MoneyField(value, { clearErrorForEdit(value, it); edits[category.id] = it },
                            label = { Text(name) }, Modifier.fillMaxWidth().focusRequester(categoryFocus.getValue(category.id)),
                            isError = attempted && invalid(value),
                            supportingText = if (attempted && invalid(value)) { { Text(AMOUNT_ERROR) } } else hint?.let { { Text(it) } })
                        if (parseAmountMinor(value) != null) CarryOver(model.categoryPolicyDrafts[category.id] ?: category.rollover.policy, progress?.categories?.get(category.id).takeUnless { hideAmounts }) {
                            if (it == category.rollover.policy) model.categoryPolicyDrafts.remove(category.id) else model.categoryPolicyDrafts[category.id] = it
                        }
                    }
                }
            }
        }
        }
}

/** A budgets form section title with its one-line explanation and an optional trailing [action]. */
@Composable
private fun BudgetSectionHeader(title: String, description: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).semantics { heading() })
            action?.invoke()
        }
        Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A budget's carry-over policy choice, with what the saved standing carries into this period. */
@Composable
private fun CarryOver(policy: RolloverPolicy, standing: BudgetStanding?, onPick: (RolloverPolicy) -> Unit) {
    val options = listOf(
        RolloverPolicy.RESET to ("Reset each period" to "Starts every period at its limit"),
        RolloverPolicy.SURPLUS to ("Carry unspent" to "Unspent money adds to the next period"),
        RolloverPolicy.BOTH to ("Carry both ways" to "Overspending also lowers the next period"),
    )
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text("Carry-over", style = MaterialTheme.typography.titleSmall)
        Segments(options.map { it.second.first }, options.indexOfFirst { it.first == policy }) { onPick(options[it].first) }
        Text(options.first { it.first == policy }.second.second, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        standing?.takeIf { it.carryMinor != 0L }?.let {
            val carried = if (it.carryMinor > 0) "${money(it.carryMinor)} carried over" else "${money(-it.carryMinor)} overspending carried"
            Text("$carried · Effective limit ${money(it.effectiveMinor)}", style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Live share of the monthly [cap] taken by category budgets; without a cap only a non-zero total shows. */
@Composable
private fun Allocation(allocated: Long, cap: Long?) {
    val over = cap != null && allocated > cap
    if (cap == null && allocated == 0L) return
    Column(Modifier.padding(horizontal = Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        if (cap != null) Meter(ratio(allocated, cap), if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Text(
            when {
                cap == null -> "${money(allocated)} allocated · no overall cap"
                over -> "${money(allocated)} of ${money(cap)} allocated · ${money(allocated - cap)} over"
                else -> "${money(allocated)} of ${money(cap)} allocated · ${money(cap - allocated)} left"
            },
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun LicensesScreen() {
    val libraries by produceLibraries { Res.readBytes("files/aboutlibraries.json").decodeToString() }
    val merged = remember(libraries) {
        libraries?.let { libs ->
            libs.copy(libraries = libs.libraries.mergeSameProject({ it.uniqueId }, { it.name to it.licenses.map { l -> l.hash }.toSet() }))
        }
    }
    // Per-license hues ignore the theme; one secondary pair keeps badges legible in every palette.
    LibrariesContainer(merged, Modifier.fillMaxSize(),
        variantColors = LibraryDefaults.m3VariantColors(
            licenseHueResolver = LicenseHueResolver.None,
            licenseBadgeContainer = MaterialTheme.colorScheme.secondaryContainer,
            licenseBadgeContent = MaterialTheme.colorScheme.onSecondaryContainer,
        ))
}

/**
 * Collapses artifacts that share a display name and license set into one row.
 * The export lists every Maven artifact: one project ships several modules (sentry, sentry-android-core, …)
 * and Compose appears under both androidx and its JetBrains re-publish. The plugin's duplicate merge only
 * folds platform variants of one module, so it cannot do this. The shortest coordinate is kept as the root.
 * Generic so JVM tests avoid AboutLibraries' entity classes, which ship Java 21 bytecode.
 */
internal fun <T> List<T>.mergeSameProject(uniqueId: (T) -> String, nameAndLicenses: (T) -> Any): List<T> =
    groupBy(nameAndLicenses).values.map { group -> group.minBy { uniqueId(it).length } }

/**
 * Shows app search and toggles for capture access or finance classification, as selected by [model].
 * Choosing a suggestion narrows the list without toggling the app; editing the query resets that selection.
 * A non-null [onFinish] adds the final onboarding step and a finish button, enabled even with no apps selected.
 */
@Composable
fun AllowListScreen(model: AllowListModel, onFinish: (() -> Unit)? = null) {
    val s by model.state.collectAsState()
    var categoryApp by rememberSaveable { mutableStateOf<String?>(null) }
    var messagingAppPackage by rememberSaveable { mutableStateOf<String?>(null) }
    val messagingApp = s.apps.find { it.packageName == messagingAppPackage && it.listening }
    val selectedApp = s.apps.find { it.packageName == categoryApp && it.listening && !it.finance && it.packageName !in s.accountApps }
    if (selectedApp != null) {
        val mapped = s.categories.find { it.id == selectedApp.categoryId }
        val suggestion = selectedApp.suggestedCategory()
        var category by rememberSaveable(selectedApp.packageName) { mutableStateOf(mapped?.name) }
        var categoryError by rememberSaveable(selectedApp.packageName) { mutableStateOf<String?>(null) }
        var saving by remember(selectedApp.packageName) { mutableStateOf(false) }
        AlertDialog(onDismissRequest = { if (!saving) categoryApp = null }, title = { Text("Category for ${selectedApp.label}") },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text("Used for new expense captures. You can change each transaction during review.")
                val counts = LocalCategoryChoices.current
                ChoiceField("Category", category ?: "No app category", s.categories.recommended(counts).map { it.name } + listOfNotNull(suggestion).filter { name -> s.categories.none { it.name == name } },
                    error = categoryError, searchable = true, emptyLabel = "categories", label = { it }) { if (!saving) { category = it; categoryError = null } }
                val suggested = (suggestion ?: s.categories.topSuggestion(counts)?.name)?.takeIf { it != category }
                if (suggested != null) CategorySuggestion(suggested, enabled = !saving) { category = suggested; categoryError = null }
                TextButton(onClick = { category = null; categoryError = null }, enabled = !saving,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Remove app category") }
            } },
            confirmButton = { TextButton(onClick = {
                saving = true
                model.setCategory(selectedApp.packageName, category) { error ->
                    saving = false
                    categoryError = error
                    if (error == null) categoryApp = null
                }
            }, enabled = !saving) { Text("Save") } },
            dismissButton = { TextButton(onClick = { categoryApp = null }, enabled = !saving) { Text("Cancel") } })
    }
    messagingApp?.let { app -> MessagingSafetyDialog(app, model) { messagingAppPackage = null } }
    val searchField = rememberTextFieldState(s.query)
    val searchBar = rememberSearchBarState()
    val scope = rememberCoroutineScope()
    // The model outlives the screen (pane recreation), so the seeded text must not clear its selected suggestion.
    // A restored field can differ from a fresh model's query (process death), so only skip text the model already has.
    LaunchedEffect(searchField) {
        var sent = s.query
        snapshotFlow { searchField.text.toString() }.collect { if (it != sent) { sent = it; model.search(it) } }
    }
    val locked = LocalAppLocked.current
    LaunchedEffect(locked) { if (locked) searchBar.animateToCollapsed() }
    val searchInput = @Composable {
        SearchBarDefaults.InputField(searchField, searchBar,
            modifier = Modifier.fillMaxWidth(),
            onSearch = { scope.launch { searchBar.animateToCollapsed() } },
            placeholder = { Text("Search apps") },
            leadingIcon = {
                if (searchBar.currentValue == SearchBarValue.Expanded) IconTooltip("Close search") {
                    IconButton(onClick = { scope.launch { searchBar.animateToCollapsed() } }) {
                        Icon(painterResource(Res.drawable.symbol_arrow_back), "Close search", modifier = mirroredIconModifier())
                    }
                } else Icon(painterResource(Res.drawable.symbol_search), null)
            },
            trailingIcon = { if (searchField.text.isNotEmpty()) IconTooltip("Clear search") { IconButton(onClick = { searchField.clearText() }) {
                Icon(painterResource(Res.drawable.symbol_clear), "Clear search")
            } } },
        )
    }
    val picker: @Composable (Modifier) -> Unit = { contentModifier ->
    // As a first-run step it keeps the other steps' 24dp gutter and has no top bar.
    Column(contentModifier.padding(horizontal = if (onFinish != null) 24.dp else 16.dp)) {
        if (onFinish != null) Box(Modifier.padding(top = 16.dp, bottom = 4.dp)) { StepTrail(3) }
        Text(if (onFinish != null) "Only apps you select are read. Pick the bank and e-wallet apps that send you payment alerts. Avoid SMS and chat apps: anyone who can message you could add fake entries."
            else if (s.finance) "Pick the bank and wallet apps you move money between. Matching in and out alerts become one transfer."
            else "Only apps you explicitly enable can create captures. Enable bank and e-wallet apps; anyone who can message you through SMS or chat could add fake entries.", Modifier.padding(vertical = Space.sm))
        // The docked popup defaults to 360dp; match it to the bar so the bar doesn't show through.
        var barWidth by remember { mutableIntStateOf(0) }
        SearchBar(searchBar, searchInput, Modifier.fillMaxWidth().padding(bottom = 16.dp).onSizeChanged { barWidth = it.width })
        // Suggestions narrow the page to one app; submitting keeps every match on the page.
        if (!locked) ExpandedDockedSearchBar(searchBar, searchInput, Modifier.width(with(LocalDensity.current) { barWidth.toDp() })) { Column(Modifier.verticalScroll(rememberScrollState())) {
            val settled = searchField.text.toString().let { it.isNotBlank() && it == s.query }
            s.suggestions.takeIf { settled }.orEmpty().forEach { app ->
                ListItem(onClick = { model.selectSuggestion(app.packageName); scope.launch { searchBar.animateToCollapsed() } },
                    content = { Text(app.label) }, supportingContent = { Text(app.packageName) },
                    leadingContent = { AppIcon(app.packageName, app.label) },
                    colors = ListItemDefaults.colors(containerColor = SearchBarDefaults.colors().containerColor))
            }
            if (settled && s.suggestions.isEmpty()) Text("No apps match \"${s.query}\".", Modifier.padding(Space.lg),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } }
    val plain = ListItemDefaults.colors().let {
        ListItemDefaults.colors(selectedContainerColor = it.containerColor, selectedContentColor = it.contentColor)
    }
    LazyColumn(Modifier.weight(1f)) {
        items(s.apps, key = { it.packageName }, contentType = { "app" }) { app ->
            val checked = with(model) { app.isChecked() }
            val canMap = !s.finance && app.listening && !app.finance && app.packageName !in s.accountApps
            // A Switch is drawn, so TalkBack must announce a switch rather than the checked ListItem's checkbox.
            ListItem(
                headlineContent = { Text(app.label, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                modifier = if (canMap) Modifier else Modifier.toggleable(checked, role = androidx.compose.ui.semantics.Role.Switch) { model.toggle(app) },
                colors = plain,
                leadingContent = { AppIcon(app.packageName, app.label) },
                supportingContent = { Text(s.suggested[app.packageName]?.suggestion() ?: "${app.kind} · ${app.capturedCount} captures") },
                trailingContent = { Column(horizontalAlignment = Alignment.End) {
                    if (canMap) IconTooltip("Category for ${app.label}") {
                        TextButton(onClick = { categoryApp = app.packageName }, modifier = Modifier.widthIn(max = 112.dp)
                            .semantics { contentDescription = "Category for ${app.label}" }) {
                            Text(s.categories.find { it.id == app.categoryId }?.name ?: "Category", maxLines = 1)
                        }
                    }
                    if (app.listening) IconTooltip("Messaging safeguards for ${app.label}") {
                        IconButton(onClick = { messagingAppPackage = app.packageName },
                            modifier = Modifier.semantics { contentDescription = "Messaging safeguards for ${app.label}" }) {
                            Icon(painterResource(Res.drawable.symbol_settings), contentDescription = null)
                        }
                    }
                    Switch(checked, onCheckedChange = if (canMap) { { model.toggle(app); Unit } } else null,
                        modifier = if (canMap) Modifier.semantics { contentDescription = "Capture ${app.label}" } else Modifier)
                } },
            )
        }
        if (s.apps.isEmpty()) item {
            Text(
                if (s.query.isNotBlank()) "No apps match \"${s.query}\"." else if (s.finance) "Allow apps first." else "No installed apps available.",
                Modifier.padding(vertical = Space.xxl),
            )
        }
    }
    }

    }
    if (onFinish != null) StickyActionScaffold(actions = {
        Text(when (s.checked) { 0 -> "No apps selected yet"; 1 -> "1 app selected"; else -> "${s.checked} apps selected" },
            style = MaterialTheme.typography.labelLarge, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        Button(onClick = onFinish, modifier = WideButton) { Text("Finish setup") }
    }, content = picker)
    else picker(Modifier.fillMaxSize().imePadding())

}

@Composable
private fun MessagingSafetyDialog(app: AllowedApp, model: AllowListModel, onDismiss: () -> Unit) {
    var markUnverified by rememberSaveable(app.packageName) { mutableStateOf(app.unverifiedMessagingSource) }
    var blockedLabels by rememberSaveable(app.packageName) { mutableStateOf(app.blockedSenderLabels) }
    var senderInput by rememberSaveable(app.packageName) { mutableStateOf("") }
    var error by rememberSaveable(app.packageName) { mutableStateOf<String?>(null) }
    var saving by remember(app.packageName) { mutableStateOf(false) }
    val label = senderInput.trim()
    val tooLong = label.length > MAX_BLOCKED_SENDER_LABEL_LENGTH
    val duplicate = label.isNotEmpty() && blockedLabels.any { normalizeSenderLabel(it) == normalizeSenderLabel(label) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("Messaging safeguards for ${app.label}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.md)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Mark review items as unverified", style = MaterialTheme.typography.titleSmall)
                        Text("A displayed sender name does not prove who sent the message.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(markUnverified, onCheckedChange = { markUnverified = it }, enabled = !saving,
                        modifier = Modifier.semantics { contentDescription = "Mark ${app.label} review items as unverified" })
                }
                Text("Block sender labels", style = MaterialTheme.typography.titleSmall)
                Text("Labels come from Android message metadata. Matching ignores case and outer spaces. A notification is ignored if any included message matches; notifications without sender metadata are not filtered.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (blockedLabels.isEmpty()) Text("No senders blocked", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                blockedLabels.forEach { blocked ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(blocked, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { blockedLabels = blockedLabels - blocked }, enabled = !saving,
                            modifier = Modifier.semantics { contentDescription = "Remove blocked sender $blocked" }) {
                            Icon(painterResource(Res.drawable.symbol_clear), contentDescription = null)
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedTextField(senderInput, { value ->
                        senderInput = value
                        error = null
                    }, label = { Text("Sender label") }, singleLine = true, enabled = !saving, isError = tooLong,
                        supportingText = if (tooLong) { { Text("Use $MAX_BLOCKED_SENDER_LABEL_LENGTH characters or fewer.") } } else null,
                        modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        blockedLabels = blockedLabels + label
                        senderInput = ""
                        error = null
                    }, enabled = !saving && label.isNotEmpty() && !duplicate && !tooLong) { Text("Block") }
                }
                error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = {
            saving = true
            val pending = if (label.isNotEmpty() && !duplicate && !tooLong) blockedLabels + label else blockedLabels
            model.setMessagingSettings(app.packageName, markUnverified, pending) { message ->
                saving = false
                error = message
                if (message == null) onDismiss()
            }
        }, enabled = !saving && !tooLong) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("Cancel") } },
    )
}

/** Steps 1–3 of first run; step 4 is the app picker on `choose-apps`. Actions stay pinned below the scrolling copy. */
@Composable
fun OnboardingScreen(
    model: OnboardingModel,
    page: Int,
    requestPermission: () -> Unit,
    permissionAvailable: Boolean,
    batteryExempt: Boolean,
    requestBatteryExemption: () -> Unit,
) {
    val next: () -> Unit = { model.navigate(if (page < 2) "onboarding/${page + 1}" else "choose-apps") }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxSize().safeDrawingPadding()) {
    StickyActionScaffold(actions = {
            when {
                page == 0 -> {
                    Button(onClick = next, modifier = WideButton) { Text(stringResource(Res.string.onboarding_get_started)) }
                    Text(stringResource(Res.string.onboarding_no_account), style = MaterialTheme.typography.bodySmall, color = muted)
                }
                page == 1 && !permissionAvailable -> {
                    Button(onClick = requestPermission, modifier = WideButton) { Text(stringResource(Res.string.onboarding_grant_access)) }
                    TextButton(onClick = { model.finish(manual = true) }, modifier = WideButton) { Text(stringResource(Res.string.onboarding_skip_manual)) }
                }
                page == 2 && !batteryExempt -> {
                    Button(onClick = requestBatteryExemption, modifier = WideButton) { Text(stringResource(Res.string.setup_background_action)) }
                    TextButton(onClick = next, modifier = WideButton) { Text(stringResource(Res.string.onboarding_skip_for_now)) }
                }
                else -> Button(onClick = next, modifier = WideButton) { Text(stringResource(Res.string.onboarding_continue)) }
            }
    }) { contentModifier ->
            Column(contentModifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp)) {
                StepTrail(page)
                Text(stringResource(listOf(Res.string.onboarding_title_hello, Res.string.onboarding_title_access, Res.string.onboarding_title_background)[page]),
                    style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(top = 12.dp).semantics { heading() })
                Text(stringResource(listOf(Res.string.onboarding_body_hello, Res.string.onboarding_body_access, Res.string.onboarding_body_background)[page]), style = MaterialTheme.typography.bodyLarge, color = muted)
                when (page) {
                    0 -> {
                        SampleSlip()
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(painterResource(Res.drawable.symbol_lock), null, Modifier.size(20.dp), tint = muted)
                            Text(stringResource(Res.string.onboarding_private), style = MaterialTheme.typography.bodyMedium, color = muted)
                        }
                    }
                    1 -> SetupStatus(Res.drawable.symbol_notifications, stringResource(Res.string.onboarding_access_title), permissionAvailable,
                        stringResource(if (permissionAvailable) Res.string.onboarding_access_on else Res.string.onboarding_access_off))
                    else -> {
                        SetupStatus(Res.drawable.symbol_battery_android_full, stringResource(Res.string.onboarding_background_title), batteryExempt,
                            stringResource(if (batteryExempt) Res.string.onboarding_background_on else Res.string.onboarding_background_off))
                        if (!batteryExempt) Text(stringResource(Res.string.onboarding_battery_hint),
                            style = MaterialTheme.typography.bodyMedium, color = muted)
                        Text(stringResource(Res.string.setup_background_explain_2),
                            style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                }
            }

        }
    }
}

private val ONBOARDING_STEPS = listOf(Res.string.onboarding_step_hello, Res.string.onboarding_step_access,
    Res.string.onboarding_step_background, Res.string.onboarding_step_apps)

/** The mark, "Step n of 4 · name", and four flat segments filled through [step]. */
@Composable
private fun StepTrail(step: Int) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            NotiflyMark(size = 28.dp)
            Text(stringResource(Res.string.onboarding_step_trail, step + 1, ONBOARDING_STEPS.size, stringResource(ONBOARDING_STEPS[step])), style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurfaceVariant)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(ONBOARDING_STEPS.size) { i ->
                Box(Modifier.weight(1f).height(6.dp).clip(CircleShape)
                    .background(if (i <= step) scheme.primary else scheme.surfaceContainerHighest))
            }
        }
    }
}

/**
 * Shows the capture loop instead of describing it: an alert, the draft it becomes, then the one
 * ring-to-tick moment. Synthetic sample text, never real notification content.
 */
@Composable
private fun SampleSlip() {
    var confirmed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(1600); confirmed = true }
    val amount = money(125_000)
    val scheme = MaterialTheme.colorScheme
    val description = stringResource(Res.string.onboarding_sample_description, amount)
    Surface(shape = MaterialTheme.shapes.medium, color = scheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = description
        }) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(Res.drawable.symbol_notifications), null, Modifier.size(20.dp), tint = scheme.onSurfaceVariant)
                Column {
                    Text(stringResource(Res.string.onboarding_sample_label), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    Text("You paid $amount to Puregold.", style = MaterialTheme.typography.bodyMedium)
                }
            }
            HorizontalDivider(color = scheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                Column(Modifier.weight(1f)) {
                    Text("Puregold", style = MaterialTheme.typography.titleMedium)
                    Text(if (confirmed) "Groceries · Confirmed" else "Groceries · Needs review", style = MaterialTheme.typography.bodySmall,
                        color = if (confirmed) scheme.onSurfaceVariant else scheme.tertiary)
                }
                Text("−$amount", style = MaterialTheme.typography.titleMedium.tabular(), color = MaterialTheme.accents.expense)
                Crossfade(confirmed, label = "sample-confirm") { StatusMark(confirmed = it) }
            }
        }
    }
}

/** A setup check stated in words and icon; announced politely when the user returns from system settings. */
@Composable
private fun SetupStatus(icon: DrawableResource, title: String, done: Boolean, detail: String) {
    val scheme = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.medium, color = if (done) scheme.primaryContainer else scheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(painterResource(if (done) Res.drawable.symbol_check_circle else icon), null, Modifier.size(24.dp),
                tint = if (done) scheme.primary else scheme.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(detail, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** "A", "A and B", "A, B and 3 more". Expects at least one name. */
internal fun spokenList(names: List<String>): String = when (names.size) {
    1 -> names[0]
    2 -> "${names[0]} and ${names[1]}"
    else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
}

@Composable
internal fun ThemeModeChoices(selected: ThemeMode, choose: (ThemeMode) -> Unit) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    val labels = ThemeMode.entries.map { it.name.lowercase().replaceFirstChar(Char::uppercase) }
    // Material's 18dp icon, 8dp gap and 12dp padding on each side.
    val required = labels.maxOf { with(density) { measurer.measure(AnnotatedString(it), style).size.width.toDp() } } + 50.dp
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        if (maxWidth / labels.size < required) Column(Modifier.selectableGroup()) {
            ThemeMode.entries.forEachIndexed { index, mode ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected == mode,
                    role = androidx.compose.ui.semantics.Role.RadioButton, onClick = { choose(mode) }),
                    verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected == mode, onClick = null)
                    Text(labels[index], Modifier.padding(start = 16.dp))
                }
            }
        } else Segments(labels, ThemeMode.entries.indexOf(selected)) { choose(ThemeMode.entries[it]) }
    }
}
internal val IdSetSaver = Saver<Set<Long>, Any>(save = { it.toLongArray() }, restore = { (it as LongArray).toSet() })

private fun CatalogApp.suggestion() = if (!finance) "Suggested"
    else "Suggested · " + accounts.joinToString(", ") { it.type.name.lowercase() }.replaceFirstChar { it.uppercase() }
