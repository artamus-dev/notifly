@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space

internal val TransactionType.typeLabel get() = when (this) {
    TransactionType.INCOME -> Res.string.type_income
    TransactionType.EXPENSE -> Res.string.type_expense
    TransactionType.TRANSFER -> Res.string.type_transfer
}

/** Negative IDs are presentation keys for captured drafts, never transaction IDs to persist. */
internal fun CapturedDraft.reviewRow() = Transaction(id = -id, title = title, amountMinor = amountMinor,
    type = type, status = TransactionStatus.NEEDS_REVIEW, category = "Other", occurredAt = occurredAt,
    sourceApp = sourceApp, captureId = captureId, accountId = accountId ?: 0, toAccountId = toAccountId,
    feeMinor = feeMinor, identifiers = identifiers)

internal fun Transaction.inlineEligible(duplicateIds: Set<Long>) = status == TransactionStatus.NEEDS_REVIEW &&
    title.isNotBlank() && type != TransactionType.TRANSFER && toAccountId == null && feeMinor == 0L && currency == "PHP" && id !in duplicateIds

internal fun reviewDuplicateIds(rows: List<Transaction>): Set<Long> {
    val references = rows.flatMap { row -> row.identifiers.duplicateReferences().map { reference ->
        Triple(row.currency, row.amountMinor, reference) to row.id
    } }
    return rows.filter { it.status == TransactionStatus.DUPLICATE }.map { it.id }.toSet() +
        references.groupBy({ it.first }, { it.second }).values.filter { it.distinct().size > 1 }.flatten()
}

internal class ReviewGroups(val answer: List<Transaction>, val ready: List<Transaction>)

/** Splits the queue by what it needs from the person; each side keeps the list's date order. */
internal fun reviewGroups(rows: List<Transaction>, accountIssueIds: Set<Long>, duplicateIds: Set<Long>): ReviewGroups {
    val (answer, ready) = rows.partition { it.id in accountIssueIds || it.id in duplicateIds }
    return ReviewGroups(answer, ready)
}

/** The draft editor's two sources: past use of this description, else accounts linked to the app. Offered, never preselected. */
internal fun draftAccountSuggestions(draft: CapturedDraft, accounts: List<Account>, transactions: List<Transaction>): List<Long> {
    val history = if (draft.accountHint == null) historyLeaders(accounts, transactions, draft.sourceApp, draft.title) else emptyList()
    return history.ifEmpty {
        accounts.filter { !it.archived && it.currency == Currencies.DEFAULT && draft.sourceApp in it.linkedApps }.sortedBy { it.name.lowercase() }
    }.take(2).map { it.id }
}

internal data class ReviewTotal(val currency: String, val type: TransactionType, val minor: Long?)
internal data class ReviewBatch(val eligible: List<Transaction>, val duplicates: Int, val skipped: Int, val totals: List<ReviewTotal>)

/** Never net different directions or currencies; an unrepresentable total stays explicitly unavailable. */
internal fun reviewBatch(rows: List<Transaction>, duplicateIds: Set<Long>): ReviewBatch {
    val selected = rows.distinctBy { it.id }
    val duplicates = selected.count { it.id in duplicateIds }
    val eligible = selected.filter { it.id > 0 && it.status == TransactionStatus.NEEDS_REVIEW && it.id !in duplicateIds }
    val totals = eligible.groupBy { it.currency to it.type }.entries
        .sortedWith(compareBy({ it.key.first }, { it.key.second.ordinal })).map { (key, values) ->
            var total: Long? = 0L
            values.forEach { row -> total = total?.let { sum ->
                if (row.amountMinor <= 0 || sum > Long.MAX_VALUE - row.amountMinor) null else sum + row.amountMinor
            } }
            ReviewTotal(key.first, key.second, total)
        }
    return ReviewBatch(eligible, duplicates, selected.size - eligible.size - duplicates, totals)
}

/** Actions for the queue as a whole. */
@Composable
internal fun ReviewQueueActions(assignAccounts: (() -> Unit)?, reviewSync: () -> Unit) {
    val sync = LocalSyncAttention.current.any
    if (assignAccounts == null && !sync) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        assignAccounts?.let { TextButton(onClick = it) { Text(stringResource(Res.string.review_assign_accounts)) } }
        if (sync) TextButton(onClick = reviewSync) { Text(stringResource(Res.string.sync_review_title)) }
    }
}

/** Account and category of a row in review; a draft without an open account asks for one instead. Neither choice confirms. */
@Composable
internal fun ReviewChoiceChips(row: Transaction, accountName: String?, accounts: List<Account>, categories: List<Category>,
    suggested: List<Long>, busy: Boolean, chooseAccount: (Long) -> Unit, chooseCategory: (Long) -> Unit) {
    val choices = accounts.filter { it.currency == row.currency }
    val ordered = pickerSections(choices, suggested.toSet(), emptyList())
    val sections = ordered.associate { (kind, account) -> account.id to kind.title }
    val accountChip: @Composable (String, String) -> Unit = { text, description ->
        ChoiceChip(text, description, ordered.map { it.second }, label = { it.pickerLabel() }, enabled = !busy, emptyLabel = "accounts",
            leading = { AccountSymbol(it) }, section = { sections[it.id].orEmpty() }) { chooseAccount(it.id) }
    }
    Column(Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.lg, bottom = Space.sm)) {
        val asks = row.asksForAccount(accounts)
        if (asks) Text(stringResource(if (row.type == TransactionType.INCOME) Res.string.review_ask_received else Res.string.review_ask_paid),
            style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (asks) {
                val offered = suggested.mapNotNull { id -> choices.find { it.id == id } }
                offered.forEach { account -> AssistChip(onClick = { chooseAccount(account.id) }, enabled = !busy,
                    label = { Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }) }
                if (offered.isEmpty()) stringResource(Res.string.review_choose_account).let { accountChip(it, it) }
                else accountChip(stringResource(Res.string.review_more), stringResource(Res.string.review_more_accounts))
            } else {
                val account = accountName ?: stringResource(Res.string.review_choose_account)
                accountChip(account, stringResource(Res.string.review_chip_account, account))
                val available = categories.filter { it.type == row.type && (!it.archived || it.id == row.categoryId) }
                    .recommended(LocalCategoryChoices.current)
                val category = row.category.ifBlank { stringResource(Res.string.choose_category) }
                ChoiceChip(category, stringResource(Res.string.review_chip_category, category), available,
                    label = { item -> categories.find { it.id == item.parentId }?.let { "${it.name} › ${item.name}" } ?: item.name },
                    enabled = !busy, emptyLabel = "categories") { chooseCategory(it.id) }
            }
        }
    }
}

/** True for a captured draft that no open account can receive yet. */
internal fun Transaction.asksForAccount(accounts: List<Account>) = id < 0 && accounts.none { it.id == accountId }

@Composable
internal fun ReviewBatchDialog(batch: ReviewBatch, busy: Boolean, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = { if (!busy) dismiss() }, title = { Text(pluralStringResource(Res.plurals.review_batch_title, batch.eligible.size, batch.eligible.size)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            Text(stringResource(Res.string.review_batch_body))
            val overflow = stringResource(Res.string.review_total_overflow)
            batch.totals.forEach { total -> Text("${total.currency} · ${stringResource(total.type.typeLabel)}: " +
                (total.minor?.let { money(it, total.currency) } ?: overflow)) }
            if (batch.duplicates > 0) Text(pluralStringResource(Res.plurals.review_batch_duplicates, batch.duplicates, batch.duplicates))
            if (batch.skipped > 0) Text(pluralStringResource(Res.plurals.review_batch_skipped, batch.skipped, batch.skipped))
        } },
        confirmButton = { TextButton(enabled = !busy && batch.eligible.isNotEmpty(), onClick = confirm) { Text(stringResource(if (busy) Res.string.confirming else Res.string.confirm)) } },
        dismissButton = { TextButton(enabled = !busy, onClick = dismiss) { Text(stringResource(Res.string.cancel)) } })
}
