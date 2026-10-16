package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.savedstate.SavedState
import androidx.savedstate.read
import androidx.savedstate.savedState
import ph.notifly.domain.model.TransactionType

/*
 * Unsaved form fields that must outlive process death. Only what the user typed or picked is kept: never a
 * captured notification body (it reloads from the capture), never PIN digits, and nothing is written to the
 * ledger to make this work. Values are plain strings and longs so any platform can persist them.
 */

/** The editable fields of the transaction editor, as the user left them. */
internal data class EditorDraft(
    val title: String, val amount: String, val category: String, val type: TransactionType, val date: String, val time: String,
    val accountId: Long?, val toAccountId: Long?, val categoryId: Long?, val sourceApp: String?, val fee: String, val debtId: Long?,
    /** Validation messages showing when the process died, so the same fields stay flagged. */
    val errors: Map<String, String> = emptyMap(),
)

private const val TYPE = "type"

internal fun EditorState.toDraft() = EditorDraft(title, amount, category, type, date, time, accountId, toAccountId, categoryId,
    sourceApp, fee, debtId,
    listOfNotNull(error?.let { "error" to it }, titleError?.let { "title" to it }, amountError?.let { "amount" to it },
        dateError?.let { "date" to it }, timeError?.let { "time" to it }, accountError?.let { "account" to it },
        toAccountError?.let { "toAccount" to it }, feeError?.let { "fee" to it }).toMap())

/** Puts the draft's fields over [this]; the loaded baseline stays, so [EditorState.dirty] keeps comparing against the saved row. */
internal fun EditorState.withDraft(d: EditorDraft) = copy(title = d.title, amount = d.amount, category = d.category, type = d.type,
    date = d.date, time = d.time, accountId = d.accountId, toAccountId = d.toAccountId, categoryId = d.categoryId,
    sourceApp = d.sourceApp, fee = d.fee, debtId = d.debtId, viewing = false,
    error = d.errors["error"], titleError = d.errors["title"], amountError = d.errors["amount"], dateError = d.errors["date"],
    timeError = d.errors["time"], accountError = d.errors["account"], toAccountError = d.errors["toAccount"], feeError = d.errors["fee"])

internal fun EditorDraft.toSavedState(): SavedState = savedState {
    putString("title", title); putString("amount", amount); putString("category", category); putString(TYPE, type.name)
    putString("date", date); putString("time", time); putString("fee", fee)
    accountId?.let { putLong("accountId", it) }; toAccountId?.let { putLong("toAccountId", it) }
    categoryId?.let { putLong("categoryId", it) }; debtId?.let { putLong("debtId", it) }
    sourceApp?.let { putString("sourceApp", it) }
    errors.forEach { (key, message) -> putString("e:$key", message) }
}

/** Null when [this] lacks the required fields, e.g. a draft written by a different version. */
internal fun SavedState.toEditorDraft(): EditorDraft? = read {
    val type = getStringOrNull(TYPE)?.let { name -> TransactionType.entries.firstOrNull { it.name == name } } ?: return@read null
    EditorDraft(getStringOrNull("title") ?: return@read null, getStringOrNull("amount") ?: return@read null,
        getStringOrNull("category") ?: return@read null, type, getStringOrNull("date") ?: return@read null,
        getStringOrNull("time") ?: return@read null,
        if (contains("accountId")) getLong("accountId") else null, if (contains("toAccountId")) getLong("toAccountId") else null,
        if (contains("categoryId")) getLong("categoryId") else null, getStringOrNull("sourceApp"), getStringOrNull("fee") ?: "",
        if (contains("debtId")) getLong("debtId") else null,
        listOf("error", "title", "amount", "date", "time", "account", "toAccount", "fee")
            .mapNotNull { key -> getStringOrNull("e:$key")?.let { key to it } }.toMap())
}

internal fun SavedStateHandle.loadEditorDraft(key: String): EditorDraft? = get<SavedState>(key)?.toEditorDraft()

internal fun SavedStateHandle.storeEditorDraft(key: String, draft: EditorDraft?) {
    if (draft == null) remove<SavedState>(key) else set(key, draft.toSavedState())
}

/** Budgets screen edits that have not been saved: the cap, planned income, group rows and per-category amounts. */
internal data class BudgetsDraft(val monthly: String?, val plannedIncome: String?, val groups: List<BudgetGroupDraft>?, val categories: Map<Long, String>) {
    val isEmpty get() = monthly == null && plannedIncome == null && groups == null && categories.isEmpty()
}

internal fun BudgetsDraft.toSavedState(): SavedState = savedState {
    monthly?.let { putString("monthly", it) }
    plannedIncome?.let { putString("plannedIncome", it) }
    groups?.let { rows -> putSavedStateList("groups", rows.map { g ->
        savedState { putLong("id", g.id); putString("name", g.name); putString("amount", g.amount); putBoolean("percent", g.percent); putLongArray("categories", g.categoryIds.toLongArray()) }
    }) }
    putLongArray("categoryIds", categories.keys.toLongArray())
    putStringList("categoryAmounts", categories.values.toList())
}

internal fun SavedState.toBudgetsDraft(): BudgetsDraft = read {
    val ids = if (contains("categoryIds")) getLongArray("categoryIds") else LongArray(0)
    val amounts = if (contains("categoryAmounts")) getStringList("categoryAmounts") else emptyList()
    BudgetsDraft(getStringOrNull("monthly"), getStringOrNull("plannedIncome"),
        if (contains("groups")) getSavedStateList("groups").map { g -> g.read {
            BudgetGroupDraft(getLong("id"), getString("name"), getString("amount"), getBoolean("percent"), getLongArray("categories").toSet())
        } } else null,
        ids.zip(amounts).toMap())
}

internal fun SavedStateHandle.loadBudgetsDraft(key: String): BudgetsDraft? = get<SavedState>(key)?.toBudgetsDraft()

internal fun SavedStateHandle.storeBudgetsDraft(key: String, draft: BudgetsDraft) {
    if (draft.isEmpty) remove<SavedState>(key) else set(key, draft.toSavedState())
}
