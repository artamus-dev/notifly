@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package ph.notifly.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.SavedStateHandle
import androidx.savedstate.SavedState
import androidx.savedstate.read
import androidx.savedstate.savedState
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import ph.notifly.domain.model.*
import ph.notifly.ui.theme.Space

enum class ReviewFilter(val label: StringResource) {
    ALL(Res.string.review_filter_all), ACCOUNTS(Res.string.review_filter_accounts), DUPLICATES(Res.string.review_filter_duplicates)
}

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

internal data class InlineCorrection(val id: Long, val amount: String, val accountId: Long?, val categoryId: Long?,
    val baselineAmount: String, val baselineAccount: Long?, val baselineCategory: Long?, val error: String? = null,
    // Differs from the stored baseline when the form prefills a category from the row's name.
    val openedCategory: Long? = baselineCategory) {
    val dirty get() = amount != baselineAmount || accountId != baselineAccount || categoryId != openedCategory
}

internal fun SavedStateHandle.loadReviewCorrection(): InlineCorrection? = get<SavedState>("review-correction")?.read {
    InlineCorrection(getLong("id"), getString("amount"),
        if (contains("account")) getLong("account") else null, if (contains("category")) getLong("category") else null,
        getString("baselineAmount"), if (contains("baselineAccount")) getLong("baselineAccount") else null,
        if (contains("baselineCategory")) getLong("baselineCategory") else null, getStringOrNull("error"),
        if (contains("openedCategory")) getLong("openedCategory") else if (contains("baselineCategory")) getLong("baselineCategory") else null)
}

internal fun SavedStateHandle.storeReviewCorrection(edit: InlineCorrection?) {
    if (edit == null) remove<SavedState>("review-correction") else set("review-correction", savedState {
        putLong("id", edit.id); putString("amount", edit.amount); putString("baselineAmount", edit.baselineAmount)
        edit.accountId?.let { putLong("account", it) }; edit.categoryId?.let { putLong("category", it) }
        edit.baselineAccount?.let { putLong("baselineAccount", it) }; edit.baselineCategory?.let { putLong("baselineCategory", it) }
        edit.openedCategory?.let { putLong("openedCategory", it) }
        edit.error?.let { putString("error", it) }
    })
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

@Composable
internal fun ReviewFilterChips(chosen: ReviewFilter, select: (ReviewFilter) -> Unit, assignAccounts: (() -> Unit)? = null, reviewSync: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Space.lg), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        ReviewFilter.entries.forEach { filter -> FilterChip(selected = chosen == filter,
            onClick = { select(filter) }, label = { Text(stringResource(filter.label)) }) }
        val sync = LocalSyncAttention.current
        if (sync.any) reviewSync?.let { TextButton(onClick = it) { Text(stringResource(Res.string.sync_review_title)) } }
        assignAccounts?.let { TextButton(onClick = it) { Text(stringResource(Res.string.review_assign_accounts)) } }
    }
}

@Composable
internal fun InlineCorrectionForm(edit: InlineCorrection, accounts: List<Account>, categories: List<Category>,
    row: Transaction, busy: Boolean, change: (InlineCorrection) -> Unit, save: () -> Unit, close: () -> Unit, fullEditor: () -> Unit) {
    val choices = categories.filter { it.type == row.type && (!it.archived || it.id == row.categoryId) }
    val accountChoices = accounts.filter { (!it.archived || it.id == row.accountId) && it.currency == row.currency }
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            Text(stringResource(Res.string.correction_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(Res.string.correction_note), style = MaterialTheme.typography.bodySmall)
            MoneyField(edit.amount, { if (!busy) change(edit.copy(amount = it, error = null)) },
                label = { Text(stringResource(Res.string.correction_amount)) }, modifier = Modifier.fillMaxWidth(),
                isError = parseAmountMinor(edit.amount) == null,
                supportingText = if (parseAmountMinor(edit.amount) == null) {{ Text(stringResource(Res.string.amount_invalid)) }} else null)
            AccountPicker(stringResource(Res.string.account), edit.accountId, accountChoices) { if (!busy) change(edit.copy(accountId = it, error = null)) }
            ChoiceField(stringResource(Res.string.category), choices.find { it.id == edit.categoryId }?.name ?: stringResource(Res.string.choose_category), choices,
                label = { it.name }) { if (!busy) change(edit.copy(categoryId = it.id, error = null)) }
            edit.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                Button(enabled = !busy, onClick = save) { Text(stringResource(if (busy) Res.string.saving else Res.string.correction_save)) }
                TextButton(enabled = !busy, onClick = close) { Text(stringResource(Res.string.correction_close)) }
                TextButton(enabled = !busy, onClick = fullEditor) { Text(stringResource(Res.string.correction_full_editor)) }
            }
        }
    }
}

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
