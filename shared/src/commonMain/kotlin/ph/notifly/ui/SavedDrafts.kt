package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.savedstate.SavedState
import androidx.savedstate.read
import androidx.savedstate.savedState
import ph.notifly.domain.model.TransactionType
import ph.notifly.domain.model.BillRepeat
import ph.notifly.domain.model.DebtDirection
import ph.notifly.domain.model.DebtKind
import ph.notifly.domain.model.GoalPlan
import ph.notifly.domain.model.RolloverPolicy
import ph.notifly.domain.model.GoalCadence
import kotlinx.datetime.LocalDate

/*
 * Unsaved form fields that must outlive process death. Only what the user typed or picked is kept: never a
 * captured notification body (it reloads from the capture), never PIN digits, and nothing is written to the
 * ledger to make this work. Values are plain strings and longs so any platform can persist them.
 */

/** The editable fields of the transaction editor, as the user left them. */
internal data class EditorDraft(
    val title: String, val amount: String, val category: String, val type: TransactionType, val date: String, val time: String,
    val accountId: Long?, val toAccountId: Long?, val categoryId: Long?, val sourceApp: String?, val fee: String, val debtId: Long?,
    val todoId: Long? = null,
    /** Validation messages showing when the process died, so the same fields stay flagged. */
    val errors: Map<String, String> = emptyMap(),
    /** The category the user explicitly picked, so a restored save still counts that choice; absent in older drafts. */
    val explicitCategory: String? = null,
)

private const val TYPE = "type"
private const val EXPLICIT_CATEGORY = "explicitCategory"

internal fun EditorState.toDraft(explicitCategory: String? = null) = EditorDraft(title, amount, category, type, date, time, accountId, toAccountId, categoryId,
    sourceApp, fee, debtId, todoId,
    listOfNotNull(error?.let { "error" to it }, titleError?.let { "title" to it }, amountError?.let { "amount" to it },
        dateError?.let { "date" to it }, timeError?.let { "time" to it }, accountError?.let { "account" to it },
        toAccountError?.let { "toAccount" to it }, feeError?.let { "fee" to it }).toMap(), explicitCategory)

/** Puts the draft's fields over [this]; the loaded baseline stays, so [EditorState.dirty] keeps comparing against the saved row. */
internal fun EditorState.withDraft(d: EditorDraft) = copy(title = d.title, amount = d.amount, category = d.category, type = d.type,
    date = d.date, time = d.time, accountId = d.accountId, toAccountId = d.toAccountId, categoryId = d.categoryId,
    sourceApp = d.sourceApp, fee = d.fee, debtId = d.debtId, todoId = d.todoId, viewing = false,
    error = d.errors["error"], titleError = d.errors["title"], amountError = d.errors["amount"], dateError = d.errors["date"],
    timeError = d.errors["time"], accountError = d.errors["account"], toAccountError = d.errors["toAccount"], feeError = d.errors["fee"])

internal fun EditorDraft.toSavedState(): SavedState = savedState {
    putString("title", title); putString("amount", amount); putString("category", category); putString(TYPE, type.name)
    putString("date", date); putString("time", time); putString("fee", fee)
    accountId?.let { putLong("accountId", it) }; toAccountId?.let { putLong("toAccountId", it) }
    categoryId?.let { putLong("categoryId", it) }; debtId?.let { putLong("debtId", it) }; todoId?.let { putLong("todoId", it) }
    sourceApp?.let { putString("sourceApp", it) }
    explicitCategory?.let { putString(EXPLICIT_CATEGORY, it) }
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
        if (contains("todoId")) getLong("todoId") else null,
        listOf("error", "title", "amount", "date", "time", "account", "toAccount", "fee")
            .mapNotNull { key -> getStringOrNull("e:$key")?.let { key to it } }.toMap(),
        getStringOrNull(EXPLICIT_CATEGORY))
}

internal fun SavedStateHandle.loadEditorDraft(key: String): EditorDraft? = get<SavedState>(key)?.toEditorDraft()

internal fun SavedStateHandle.storeEditorDraft(key: String, draft: EditorDraft?) {
    if (draft == null) remove<SavedState>(key) else set(key, draft.toSavedState())
}

/** Budgets screen edits that have not been saved: the cap, planned income, group rows and per-category amounts. */
internal data class BudgetsDraft(val monthly: String?, val plannedIncome: String?, val groups: List<BudgetGroupDraft>?, val categories: Map<Long, String>,
                                 /** [RolloverPolicy] names; older drafts lack them. */
                                 val capPolicy: String? = null, val categoryPolicies: Map<Long, String> = emptyMap()) {
    val isEmpty get() = monthly == null && plannedIncome == null && groups == null && categories.isEmpty() && capPolicy == null && categoryPolicies.isEmpty()
}

internal fun BudgetsDraft.toSavedState(): SavedState = savedState {
    monthly?.let { putString("monthly", it) }
    plannedIncome?.let { putString("plannedIncome", it) }
    groups?.let { rows -> putSavedStateList("groups", rows.map { g ->
        savedState { putLong("id", g.id); putString("name", g.name); putString("amount", g.amount); putBoolean("percent", g.percent); putLongArray("categories", g.categoryIds.toLongArray()); putString("rollover", g.rollover.name) }
    }) }
    putLongArray("categoryIds", categories.keys.toLongArray())
    putStringList("categoryAmounts", categories.values.toList())
    capPolicy?.let { putString("capPolicy", it) }
    putLongArray("policyIds", categoryPolicies.keys.toLongArray())
    putStringList("policyNames", categoryPolicies.values.toList())
}

internal fun SavedState.toBudgetsDraft(): BudgetsDraft = read {
    val ids = if (contains("categoryIds")) getLongArray("categoryIds") else LongArray(0)
    val amounts = if (contains("categoryAmounts")) getStringList("categoryAmounts") else emptyList()
    BudgetsDraft(getStringOrNull("monthly"), getStringOrNull("plannedIncome"),
        if (contains("groups")) getSavedStateList("groups").map { g -> g.read {
            BudgetGroupDraft(getLong("id"), getString("name"), getString("amount"), getBoolean("percent"), getLongArray("categories").toSet(),
                getStringOrNull("rollover")?.let { n -> RolloverPolicy.entries.firstOrNull { it.name == n } } ?: RolloverPolicy.RESET)
        } } else null,
        ids.zip(amounts).toMap(), getStringOrNull("capPolicy"),
        (if (contains("policyIds")) getLongArray("policyIds").toList() else emptyList())
            .zip(if (contains("policyNames")) getStringList("policyNames") else emptyList()).toMap())
}

internal fun SavedStateHandle.loadBudgetsDraft(key: String): BudgetsDraft? = get<SavedState>(key)?.toBudgetsDraft()

internal fun SavedStateHandle.storeBudgetsDraft(key: String, draft: BudgetsDraft) {
    if (draft.isEmpty) remove<SavedState>(key) else set(key, draft.toSavedState())
}

/** Only editable draft fields and validation messages; original records and lookup data reload. */
internal fun BillEditorState.toSavedDraft(explicitCategory: String? = null): SavedState = savedState {
    putString("name", name)
    putString("amount", amount)
    putString("due", due.toString())
    putString("repeat", repeat.name)
    putString("statementDay", statementDay)
    putString("daysAfter", daysAfter)
    putString("windowDays", windowDays)
    putString("category", category)
    explicitCategory?.let { putString(EXPLICIT_CATEGORY, it) }
    accountId?.let { putLong("accountId", it) }
    nameError?.let { putString("e:name", it) }
    amountError?.let { putString("e:amount", it) }
    error?.let { putString("e:error", it) }
    scheduleError?.let { putString("e:schedule", it) }
}

/** The explicit category choice saved by [toSavedDraft]; null for older drafts. */
internal fun SavedState.explicitBillCategory(): String? = read { getStringOrNull(EXPLICIT_CATEGORY) }

internal fun BillEditorState.withSavedDraft(draft: SavedState): BillEditorState = draft.read {
    val name = getStringOrNull("name") ?: return@read this@withSavedDraft
    val amount = getStringOrNull("amount") ?: return@read this@withSavedDraft
    val due = getStringOrNull("due")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@read this@withSavedDraft
    val repeat = getStringOrNull("repeat")?.let { name -> BillRepeat.entries.firstOrNull { it.name == name } } ?: return@read this@withSavedDraft
    val category = getStringOrNull("category") ?: return@read this@withSavedDraft
    val accountId = if (contains("accountId")) getLong("accountId") else null
    copy(name = name, amount = amount, due = due, repeat = repeat, category = category, accountId = accountId,
        statementDay = getStringOrNull("statementDay").orEmpty(), daysAfter = getStringOrNull("daysAfter").orEmpty(),
        windowDays = getStringOrNull("windowDays").orEmpty(),
        nameError = getStringOrNull("e:name"), amountError = getStringOrNull("e:amount"), error = getStringOrNull("e:error"),
        scheduleError = getStringOrNull("e:schedule"))
}

/** Only editable draft fields and validation messages; original records and lookup data reload. */
internal fun DebtEditorState.toSavedDraft(): SavedState = savedState {
    putString("name", name)
    putInt("paidPaymentDrafts", paidPaymentDrafts)
    putBoolean("reviewingLoan", reviewingLoan)
    putBoolean("firstDueConfirmed", firstDueConfirmed)
    putString("counterparty", counterparty)
    putString("principal", principal)
    putString("total", total)
    putString("installment", installment)
    putString("count", count)
    putString("paidBefore", paidBefore)
    putString("note", note)
    putString("fee", fee)
    putString("direction", direction.name)
    putString("kind", kind.name)
    putString("repeat", repeat.name)
    putString("firstDue", firstDue.toString())
    putBoolean("feeUpfront", feeUpfront)
    disbursementId?.let { putLong("disbursementId", it) }
    cardAccountId?.let { putLong("cardAccountId", it) }
    putStringList("unverified", unverified.map { it.name })
    putStringList("contradictions", contradictions)
    putString("imageHandle", imageHandle)
    nameError?.let { putString("e:name", it) }
    principalError?.let { putString("e:principal", it) }
    totalError?.let { putString("e:total", it) }
    installmentError?.let { putString("e:installment", it) }
    countError?.let { putString("e:count", it) }
    paidBeforeError?.let { putString("e:paidBefore", it) }
    feeError?.let { putString("e:fee", it) }
    error?.let { putString("e:error", it) }
}

internal fun DebtEditorState.withSavedDraft(draft: SavedState): DebtEditorState = draft.read {
    val name = getStringOrNull("name") ?: return@read this@withSavedDraft
    val counterparty = getStringOrNull("counterparty") ?: return@read this@withSavedDraft
    val principal = getStringOrNull("principal") ?: return@read this@withSavedDraft
    val total = getStringOrNull("total") ?: return@read this@withSavedDraft
    val installment = getStringOrNull("installment") ?: return@read this@withSavedDraft
    val count = getStringOrNull("count") ?: return@read this@withSavedDraft
    val paidBefore = getStringOrNull("paidBefore") ?: return@read this@withSavedDraft
    val note = getStringOrNull("note") ?: return@read this@withSavedDraft
    val fee = getStringOrNull("fee") ?: return@read this@withSavedDraft
    val direction = getStringOrNull("direction")?.let { name -> DebtDirection.entries.firstOrNull { it.name == name } } ?: return@read this@withSavedDraft
    val kind = getStringOrNull("kind")?.let { name -> DebtKind.entries.firstOrNull { it.name == name } } ?: return@read this@withSavedDraft
    val repeat = getStringOrNull("repeat")?.let { name -> BillRepeat.entries.firstOrNull { it.name == name } } ?: return@read this@withSavedDraft
    val firstDue = getStringOrNull("firstDue")?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@read this@withSavedDraft
    val feeUpfront = if (contains("feeUpfront")) getBoolean("feeUpfront") else return@read this@withSavedDraft
    val disbursementId = if (contains("disbursementId")) getLong("disbursementId") else null
    val cardAccountId = if (contains("cardAccountId")) getLong("cardAccountId") else null
    copy(cardAccountId = cardAccountId, paidPaymentDrafts = if (contains("paidPaymentDrafts")) getInt("paidPaymentDrafts") else 0,
        reviewingLoan = if (contains("reviewingLoan")) getBoolean("reviewingLoan") else false,
        firstDueConfirmed = if (contains("firstDueConfirmed")) getBoolean("firstDueConfirmed") else true,
        unverified = if (contains("unverified")) getStringList("unverified").mapNotNull { n -> DebtField.entries.firstOrNull { it.name == n } }.toSet() else emptySet(),
        contradictions = if (contains("contradictions")) getStringList("contradictions") else emptyList(),
        imageHandle = getStringOrNull("imageHandle").orEmpty(),
        name = name, counterparty = counterparty, principal = principal, total = total, installment = installment, count = count, paidBefore = paidBefore, note = note, fee = fee, direction = direction, kind = kind, repeat = repeat, firstDue = firstDue, feeUpfront = feeUpfront, disbursementId = disbursementId,
        nameError = getStringOrNull("e:name"), principalError = getStringOrNull("e:principal"), totalError = getStringOrNull("e:total"), installmentError = getStringOrNull("e:installment"), countError = getStringOrNull("e:count"), paidBeforeError = getStringOrNull("e:paidBefore"), feeError = getStringOrNull("e:fee"), error = getStringOrNull("e:error"))
}

/** Goal form fields only; repository records and cover images reload instead of filling the saved-state bundle. */
internal fun GoalEditorState.toSavedDraft(): SavedState = savedState {
    putString("name", name); putString("target", target); putString("plan", plan.name)
    deadline?.let { putString("deadline", it.toString()) }
    putString("perCadence", perCadence); putString("cadence", cadence.name)
    accountId?.let { putLong("accountId", it) }
    putBoolean("remind", remind); putString("alreadySaved", alreadySaved)
    nameError?.let { putString("e:name", it) }; targetError?.let { putString("e:target", it) }
    deadlineError?.let { putString("e:deadline", it) }; perCadenceError?.let { putString("e:perCadence", it) }
    savedError?.let { putString("e:saved", it) }
}

internal fun GoalEditorState.withSavedDraft(draft: SavedState): GoalEditorState = draft.read {
    val name = getStringOrNull("name") ?: return@read this@withSavedDraft
    val target = getStringOrNull("target") ?: return@read this@withSavedDraft
    val plan = getStringOrNull("plan")?.let { value -> GoalPlan.entries.firstOrNull { it.name == value } } ?: return@read this@withSavedDraft
    val deadlineText = getStringOrNull("deadline")
    val deadline = deadlineText?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    if (deadlineText != null && deadline == null) return@read this@withSavedDraft
    val perCadence = getStringOrNull("perCadence") ?: return@read this@withSavedDraft
    val cadence = getStringOrNull("cadence")?.let { value -> GoalCadence.entries.firstOrNull { it.name == value } } ?: return@read this@withSavedDraft
    if (!contains("remind")) return@read this@withSavedDraft
    val alreadySaved = getStringOrNull("alreadySaved") ?: return@read this@withSavedDraft
    copy(name = name, target = target, plan = plan, deadline = deadline, perCadence = perCadence, cadence = cadence,
        accountId = if (contains("accountId")) getLong("accountId") else null, remind = getBoolean("remind"), alreadySaved = alreadySaved,
        nameError = getStringOrNull("e:name"), targetError = getStringOrNull("e:target"), deadlineError = getStringOrNull("e:deadline"),
        perCadenceError = getStringOrNull("e:perCadence"), savedError = getStringOrNull("e:saved"))
}
