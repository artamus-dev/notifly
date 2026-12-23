@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ph.notifly.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.Res
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space
import ph.notifly.ui.theme.accents
import ph.notifly.ui.theme.tabular
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/** A tap this soon after the slip changes was aimed at what it showed before. */
private val SLIP_SETTLE = 400.milliseconds

/** Which row Home's review slip shows, and when its Confirm may act. Session-only; it never touches the ledger. */
internal class ReviewSlip(private val time: TimeSource = TimeSource.Monotonic) {
    private var passed by mutableStateOf(emptyList<Long>())
    /** Rows to bring into view ahead of the queue order, first present wins. */
    private var pinned by mutableStateOf(emptyList<Long>())
    private var shown: Transaction? = null
    private var changedAt = time.markNow()
    var saving by mutableStateOf(false)
        private set

    fun current(order: List<Transaction>): Transaction? = pinned.firstNotNullOfOrNull { id -> order.find { it.id == id } }
        ?: order.firstOrNull { it.id !in passed }
        ?: passed.firstNotNullOfOrNull { id -> order.find { it.id == id } }

    fun later(order: List<Transaction>) {
        val id = current(order)?.id ?: return
        pinned = emptyList()
        passed = passed - id + id
    }

    fun pin(vararg ids: Long) { pinned = ids.toList() }

    fun show(row: Transaction) {
        if (row == shown) return
        shown = row
        changedAt = time.markNow()
    }

    /** False for a tap that lands while a confirm is saving or right after the slip changed. */
    fun startConfirm(row: Transaction): Boolean {
        if (saving || row != shown || changedAt.elapsedNow() < SLIP_SETTLE) return false
        saving = true
        pinned = emptyList()
        return true
    }

    fun finishConfirm() {
        saving = false
        changedAt = time.markNow()
    }
}

/** Ready rows first, then rows that need an answer; each side in the review queue's order. */
internal fun slipOrder(state: TransactionsState): List<Transaction> =
    reviewGroups(state.rows, state.accountIssueIds, state.duplicateIds).let { it.ready + it.answer }

internal enum class SlipAction { CONFIRM, NEEDS_ACCOUNT, REVIEW_DUPLICATE, OPEN_DRAFT }

/** The slip's main button, by the queue's rules: only a stored row that is no duplicate confirms. */
internal fun slipAction(row: Transaction, duplicateIds: Set<Long>, accounts: List<Account>) = when {
    row.id in duplicateIds -> SlipAction.REVIEW_DUPLICATE
    row.id > 0 -> SlipAction.CONFIRM
    row.asksForAccount(accounts) && row.inlineEligible(duplicateIds) -> SlipAction.NEEDS_ACCOUNT
    else -> SlipAction.OPEN_DRAFT
}

/** Home's review section: one pending row with its actions, then the queues that have their own screens. */
@Composable
internal fun HomeReviewSection(home: HomeModel, model: TransactionsModel?, state: TransactionsState?, bills: Int, drafts: Int,
    hidden: Boolean, appLabels: Map<String, String>, animated: Boolean) {
    val order = state?.let(::slipOrder).orEmpty()
    val row = home.slip.current(order)
    SideEffect { row?.let(home.slip::show) }
    Column {
        SectionHeader("Review") {
            if (row != null) TextButton(onClick = { home.navigate("transactions?filter=review") }) {
                Text(if (order.size > 1) "See all ${order.size}" else "See all")
            }
        }
        if (row != null && model != null && state != null) Surface(Modifier.fillMaxWidth().padding(bottom = Space.sm),
            shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            val accounts by model.bulkAccounts.collectAsState()
            val categories by model.bulkCategories.collectAsState()
            val busy by model.batchBusy.collectAsState()
            AnimatedContent(row, contentKey = { it.id }, label = "review-slip", transitionSpec = {
                if (animated) fadeIn() togetherWith fadeOut()
                else (EnterTransition.None togetherWith ExitTransition.None).using(null)
            }) { t ->
                ReviewSlipCard(t, state, accounts, categories, appLabels, hidden, busy || home.slip.saving,
                    open = { home.navigate(if (t.id < 0) "draft/${-t.id}" else "edit/${t.id}") },
                    later = if (order.size > 1) { { home.slip.later(order) } } else null,
                    confirm = { home.confirmSlip(t) },
                    chooseAccount = { model.correct(t, accountId = it) { saved, old -> home.slip.pin(saved, old) } },
                    chooseCategory = { model.correct(t, categoryId = it) { saved, old -> home.slip.pin(saved, old) } })
            }
        }
        val lines = listOfNotNull(
            if (bills > 0) Triple(if (bills == 1) "1 bill to review" else "$bills bills to review", Res.drawable.symbol_event_upcoming, "bill-review") else null,
            if (drafts > 0) Triple(if (drafts == 1) "1 draft to assign" else "$drafts drafts to assign", Res.drawable.symbol_account_balance_wallet, "account-review") else null,
        )
        Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            lines.forEachIndexed { index, (text, icon, route) -> ReviewLine(text, icon, index, lines.size) { home.navigate(route) } }
        }
    }
}

@Composable
private fun ReviewLine(text: String, icon: DrawableResource, index: Int, count: Int, open: () -> Unit) {
    SegmentedListItem(onClick = open, shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        leadingContent = { Icon(painterResource(icon), null) },
        trailingContent = { Icon(painterResource(Res.drawable.symbol_keyboard_arrow_right), null, modifier = mirroredIconModifier()) },
        content = { Text(text, style = MaterialTheme.typography.bodyMedium) })
}

@Composable
private fun ReviewSlipCard(t: Transaction, state: TransactionsState, accounts: List<Account>, categories: List<Category>,
    appLabels: Map<String, String>, hidden: Boolean, busy: Boolean, open: () -> Unit, later: (() -> Unit)?, confirm: () -> Unit,
    chooseAccount: (Long) -> Unit, chooseCategory: (Long) -> Unit) {
    val action = slipAction(t, state.duplicateIds, accounts)
    val chips = t.inlineEligible(state.duplicateIds)
    val asks = chips && t.asksForAccount(accounts)
    val source = listOfNotNull(t.sourceApp?.let { "via ${appLabels[it] ?: it}" },
        shortDate(t.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault()).date)).joinToString(" · ")
    val accountName = state.accountNames[t.accountId]
    // Rows without chips still say where the money moved.
    val details = if (chips) null else t.toAccountId?.let { "${accountName.orEmpty()} → ${state.accountNames[it].orEmpty()}" }
        ?: listOfNotNull(accountName, t.category.takeIf { it.isNotBlank() }).joinToString(" · ").ifEmpty { null }
    val issue = listOfNotNull(
        stringResource(Res.string.sync_needs_reconciliation).takeIf { t.id in LocalSyncAttention.current.reconcileIds },
        "Check account".takeIf { t.id in state.accountIssueIds && !asks },
        "Possible duplicate".takeIf { t.id in state.duplicateIds },
    ).joinToString(" · ").ifEmpty { null }
    val unverified = t.sourceApp?.let { it in LocalUnverifiedMessagingPackages.current } == true
    val sign = when (t.type) { TransactionType.INCOME -> "+"; TransactionType.EXPENSE -> "−"; TransactionType.TRANSFER -> "" }
    val amount = sign + money(t.amountMinor, t.currency)
    val description = listOfNotNull(t.title, if (hidden) "Amount hidden" else "$amount ${t.type.name.lowercase()}", source, details,
        "Needs review", "Unverified source".takeIf { unverified }, issue).joinToString(", ")
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "Open transaction", onClick = open)
            .semantics(mergeDescendants = true) { contentDescription = description }.padding(Space.lg),
            horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Box(Modifier.clearAndSetSemantics {}) { StatusMark(confirmed = false) }
            // The amount drops under the title when both don't fit on one line.
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Column(Modifier.padding(end = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(t.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clearAndSetSemantics {})
                    listOfNotNull(source, details, issue).forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.clearAndSetSemantics {})
                    }
                    if (unverified) UnverifiedSourceBadge(Modifier.clearAndSetSemantics {})
                }
                Text(amount, style = MaterialTheme.typography.titleLarge.tabular(), color = when (t.type) {
                    TransactionType.INCOME -> MaterialTheme.accents.income
                    TransactionType.EXPENSE -> MaterialTheme.accents.expense
                    TransactionType.TRANSFER -> MaterialTheme.colorScheme.onSurfaceVariant
                }, modifier = Modifier.clearAndSetSemantics {}.then(hiddenMoneyModifier(hidden)))
            }
        }
        if (chips) ReviewChoiceChips(t, accountName, accounts, categories, state.accountSuggestions[t.id].orEmpty(), busy,
            chooseAccount, chooseCategory)
        FlowRow(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, bottom = Space.md),
            horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.End)) {
            if (later != null) TextButton(onClick = later, modifier = Modifier.heightIn(min = 48.dp)
                .semantics { contentDescription = "Later, ${t.title}" }) { Text("Later") }
            val (label, spoken) = when (action) {
                SlipAction.REVIEW_DUPLICATE -> "Review duplicate" to "Review duplicate, ${t.title}"
                SlipAction.OPEN_DRAFT -> "Open draft" to "Open draft, ${t.title}"
                else -> "Confirm" to "Confirm ${t.title}"
            }
            Button(onClick = if (action == SlipAction.CONFIRM) confirm else open,
                enabled = action != SlipAction.NEEDS_ACCOUNT && !(action == SlipAction.CONFIRM && busy),
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = spoken }) { Text(label) }
        }
    }
}
