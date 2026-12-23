package ph.notifly.ui

import androidx.lifecycle.SavedStateHandle
import androidx.savedstate.SavedState
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.filter
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.LedgerRepository
import ph.notifly.domain.repository.TransactionRepository
import kotlin.time.Clock
import kotlin.time.Instant

private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

/**
 * Captures what ties [transactionId] to debts before it is deleted, since deleting drops those links.
 * The returned action puts them back once Undo has restored the row; null when nothing is tied.
 */
internal suspend fun debtLinkRestorer(debts: DebtRepository?, transactionId: Long): (suspend () -> Unit)? {
    debts ?: return null
    val payment = debts.observePayments().first().find { it.transactionId == transactionId }
    val started = debts.observeDebts().first().filter { it.disbursementTransactionId == transactionId }
    if (payment == null && started.isEmpty()) return null
    return {
        payment?.let { debts.link(it.debtId, transactionId, it.creditedMinor) }
        started.forEach { debts.save(it) }
    }
}

data class DebtsState(
    val today: LocalDate = today(),
    val statuses: List<DebtStatus> = emptyList(),
    val links: List<DebtPayment> = emptyList(),
    /** Every status: a payment still in review can be linked, and shows as pending until confirmed. */
    val transactions: List<Transaction> = emptyList(),
    val accountNames: Map<Long, String> = emptyMap(),
    /** True until the saved preference arrives, so the placeholder frame never shows figures. */
    val hideAmounts: Boolean = true,
    val loaded: Boolean = false,
) {
    val active = statuses.filter { !it.paidOff || (it.sharedPurchase && it.overpaidMinor > 0) }
    val owe = active.filter { it.debt.direction == DebtDirection.I_OWE || (it.sharedPurchase && it.overpaidMinor > 0) }
    val owed = active.filter { it.debt.direction == DebtDirection.OWED_TO_ME && !(it.sharedPurchase && it.overpaidMinor > 0) }
    val paidOff = statuses.filter { it.paidOff && !(it.sharedPurchase && it.overpaidMinor > 0) }
    val oweMinor = owe.sumOf { if (it.sharedPurchase && it.overpaidMinor > 0) it.overpaidMinor else it.remainingMinor }
    val owePendingMinor = owe.sumOf { it.pendingMinor }
    val owedMinor = owed.sumOf { it.remainingMinor }
    val owedPendingMinor = owed.sumOf { it.pendingMinor }
    /** The next payment to make; card plans are paid with the card, so they never lead here. */
    val nextDue = active.filter { !it.debt.billedToCard }.mapNotNull { s -> s.nextDue?.let { s to it } }.minByOrNull { it.second.dueOn }
    val linked = linkedToDebts(statuses.map { it.debt }, links)
    val payoff = payoffCandidates(statuses)
    val canComparePayoff = payoff.eligible.isNotEmpty()
}

class DebtsModel(private val debts: DebtRepository, private val transactions: TransactionRepository,
                 ledger: LedgerRepository, preferences: AppPreferences,
                 computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    val adjustments = combine(transactions.observePurchaseShares(), transactions.observePurchaseRefunds()) { shares, refunds -> shares to refunds }
    val state = combine(debts.observeDebts(), debts.observePayments(), transactions.observeAll(), ledger.observeAccounts(), localToday()) { d, p, t, a, day ->
        DebtsState(today = day, statuses = debtStatuses(d, p, t, day), links = p, transactions = t, accountNames = a.associate { it.id to it.name }, loaded = true)
    }.combine(adjustments) { state, (shares, refunds) ->
        state.copy(statuses = debtStatuses(state.statuses.map { it.debt }, state.links, state.transactions, state.today, shares, refunds))
    }.combine(preferences.hideAmounts) { s, hide -> s.copy(hideAmounts = hide) }
        .flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DebtsState())

    /**
     * Links without confirming: a payment still in review stays pending until the user confirms it.
     * [creditedMinor] counts only that part of the transaction toward the debt; null counts all of it.
     */
    fun link(debt: Debt, transaction: Transaction, creditedMinor: Long? = null) = work {
        debts.link(debt.id, transaction.id, creditedMinor)
        val text = if (transaction.status == TransactionStatus.NEEDS_REVIEW) "Linked · counts once confirmed" else "Payment linked to ${debt.name}"
        mutableEvents.emit(UiEvent.Message(text, showText = true, onUndo = { debts.unlink(transaction.id) }))
    }
    /** Changes how much of a linked [transaction] counts toward [debt]; Undo puts the previous amount back. */
    fun linkReturn(debt: Debt, transaction: Transaction, creditedMinor: Long) = work {
        debts.linkSharedReturn(debt.id, transaction.id, creditedMinor.takeIf { it < transaction.amountMinor })
        mutableEvents.emit(UiEvent.Message("Return linked", onUndo = { debts.unlink(transaction.id) }))
    }
    fun setCredit(debt: Debt, transaction: Transaction, creditedMinor: Long) = work {
        val previous = debts.observePayments().first().find { it.transactionId == transaction.id }?.creditedMinor
        debts.setCredit(transaction.id, creditedMinor.takeIf { it < transaction.amountMinor })
        mutableEvents.emit(UiEvent.Message("Amount counted toward ${debt.name} updated",
            onUndo = { debts.setCredit(transaction.id, previous?.coerceAtMost(transaction.amountMinor)) }))
    }
    fun unlink(debt: Debt, transaction: Transaction) = work {
        val credited = debts.observePayments().first().find { it.transactionId == transaction.id }?.creditedMinor
        debts.unlink(transaction.id)
        mutableEvents.emit(UiEvent.Message("Payment unlinked", onUndo = { debts.link(debt.id, transaction.id, credited?.coerceAtMost(transaction.amountMinor)) }))
    }
    /** Closes a debt with money still left, e.g. a waived balance; reopening clears it. */
    fun markPaidOff(debt: Debt, paidOff: Boolean) = work {
        debts.save(debt.copy(paidOffAt = if (paidOff) Clock.System.now() else null))
        mutableEvents.emit(UiEvent.Message(if (paidOff) "${debt.name} marked paid off" else "${debt.name} reopened",
            onUndo = { debts.save(debt) }))
    }
    /** Deletes the debt; Undo restores it with its links. Linked transactions are never touched. */
    fun delete(debt: Debt) = deleting {
        // A second tap would record an Undo without the linked payments.
        if (debts.byId(debt.id) == null) return@deleting
        val links = debts.observePayments().first().filter { it.debtId == debt.id }
        val shared = transactions.observePurchaseShares().first().any { it.debtId == debt.id }
        debts.delete(debt.id)
        mutableEvents.emit(UiEvent.Navigate("debts"))
        if (shared) mutableEvents.emit(UiEvent.Message("${debt.name} deleted"))
        else mutableEvents.emit(UiEvent.Message("${debt.name} deleted", onUndo = {
            val id = debts.save(debt)
            links.forEach { runCatching { debts.link(id, it.transactionId, it.creditedMinor) } }
        }))
    }
}

/** Debt editor fields that can be pre-filled from a shared loan image. */
enum class DebtField { PRINCIPAL, TOTAL, INSTALLMENT, COUNT, PAID_BEFORE, FEE }

data class DebtEditorState(
    val original: Debt? = null,
    val direction: DebtDirection = DebtDirection.I_OWE,
    val kind: DebtKind = DebtKind.INSTALLMENT,
    val name: String = "", val counterparty: String = "",
    val principal: String = "", val total: String = "",
    val installment: String = "", val count: String = "",
    val repeat: BillRepeat = BillRepeat.MONTHLY, val firstDue: LocalDate = today(),
    val paidBefore: String = "", val note: String = "",
    val fee: String = "", val feeUpfront: Boolean = false,
    val disbursementId: Long? = null,
    /** The card an installment plan you owe is billed to; see [Debt.cardAccountId]. */
    val cardAccountId: Long? = null,
    val reviewingLoan: Boolean = false, val firstDueConfirmed: Boolean = true,
    val paidPaymentDrafts: Int = 0,
    /** Pre-filled image amounts still waiting for "Matches image" or a correction; Save is blocked until empty. */
    val unverified: Set<DebtField> = emptySet(),
    /** One message per contradictory total in the shared image, with the values as read. */
    val contradictions: List<String> = emptyList(),
    /** In-memory shared image for this review; blank when none. See [reviewImageBitmap]. */
    val imageHandle: String = "",
    val nameError: String? = null, val principalError: String? = null, val totalError: String? = null,
    val installmentError: String? = null, val countError: String? = null, val paidBeforeError: String? = null, val feeError: String? = null,
    val error: String? = null, val ready: Boolean = false, val saving: Boolean = false,
    val transactions: List<Transaction> = emptyList(), val linked: Set<Long> = emptySet(),
    /** Card accounts a plan can be billed to: live ones, plus the current card even if archived. */
    val cards: List<Account> = emptyList(),
) {
    /** Only installments you owe can be billed to a card. */
    val canBillToCard get() = direction == DebtDirection.I_OWE && kind == DebtKind.INSTALLMENT
    val billedToCard get() = canBillToCard && cardAccountId != null

    /** Exact totals preserve final-payment adjustments; otherwise installments use payment × count. */
    val totalMinor: Long? get() = when (kind) {
        DebtKind.INSTALLMENT -> {
            if (total.isNotBlank()) return parseAmountMinor(total)
            val each = parseAmountMinor(installment)
            val n = count.trim().toIntOrNull()
            if (each == null || n == null || n <= 0 || each > Long.MAX_VALUE / n) null else each * n
        }
        DebtKind.OPEN -> if (total.isBlank()) parseAmountMinor(principal) else parseAmountMinor(total)
    }
    /** The debt as typed so far, for the cost estimate; null until the amounts parse. */
    val preview: Debt? get() {
        val principal = parseAmountMinor(principal) ?: return null
        val total = totalMinor?.takeIf { it >= principal } ?: return null
        val feeMinor = if (fee.isBlank()) 0L else parseFeeMinor(fee) ?: return null
        if (!feeFitsTotal(feeMinor, feeUpfront, principal, total)) return null
        return Debt(name = "", direction = direction, kind = kind, principalMinor = principal, totalPayableMinor = total, feeMinor = feeMinor,
            feeUpfront = feeUpfront, installmentCount = count.trim().toIntOrNull().takeIf { kind == DebtKind.INSTALLMENT },
            createdAt = Instant.fromEpochMilliseconds(0))
    }
    val disbursementCandidates get() = debtLinkCandidates(direction.disbursementType, parseAmountMinor(principal), name,
        transactions, linked - setOfNotNull(original?.disbursementTransactionId), today(), days = 365)
}

class DebtEditorModel(private val debts: DebtRepository, private val transactions: TransactionRepository, id: Long,
                      private val savedState: SavedStateHandle? = null, private val savedKey: String = "debt-draft:$id", initialDraft: SavedState? = null,
                      private val ledger: LedgerRepository? = null) : ScreenModel() {
    private val mutableState = MutableStateFlow(DebtEditorState())
    val state = mutableState.asStateFlow()
    private var keepDraft = true
    private fun discardSavedDraft() { keepDraft = false; savedState?.remove<SavedState>(savedKey) }
    private var initialized = false
    init {
        viewModelScope.launch {
            flow {
                if (!initialized) {
                    val debt = if (id == 0L) null else debts.byId(id)
                    if (id != 0L && debt == null) { mutableState.value = DebtEditorState(error = "Debt no longer exists."); emit(Unit); return@flow }
                    mutableState.value = if (debt == null) DebtEditorState(ready = true) else DebtEditorState(debt, debt.direction, debt.kind,
                        debt.name, debt.counterparty, amountText(debt.principalMinor),
                        if (if (debt.kind == DebtKind.OPEN) debt.totalPayableMinor != debt.principalMinor else
                            debt.installmentMinor?.let { each -> debt.installmentCount?.let { n -> n > 0 && each <= Long.MAX_VALUE / n && each * n != debt.totalPayableMinor } } == true) amountText(debt.totalPayableMinor) else "",
                        debt.installmentMinor?.let(::amountText).orEmpty(), debt.installmentCount?.toString().orEmpty(),
                        debt.repeat ?: BillRepeat.MONTHLY, debt.firstDueOn ?: today(),
                        if (debt.paidBeforeMinor > 0) amountText(debt.paidBeforeMinor) else "", debt.note, fee = if (debt.feeMinor > 0) amountText(debt.feeMinor) else "", feeUpfront = debt.feeUpfront,
                        disbursementId = debt.disbursementTransactionId, cardAccountId = debt.cardAccountId, ready = true)
                    if (debt == null) initialDraft?.let { mutableState.value = state.value.withSavedDraft(it) }
                    savedState?.get<SavedState>(savedKey)?.let { mutableState.value = state.value.withSavedDraft(it) }
                    if (savedState != null) viewModelScope.launch {
                        state.filter { it.ready }.collect { if (keepDraft) savedState[savedKey] = it.toSavedDraft() }
                    }
                    initialized = true
                }
                combine(transactions.observeAll(), debts.observeDebts(), debts.observePayments(), ledger?.observeAccounts() ?: flowOf(emptyList())) { t, d, p, a ->
                    Triple(t, linkedToDebts(d, p), a.filter { it.type == AccountType.CARD && (!it.archived || it.id == state.value.cardAccountId) })
                }
                    .collect { (t, linked, cards) ->
                        mutableState.value = state.value.copy(transactions = t, linked = linked, cards = cards)
                        emit(Unit)
                    }
            }.guarded().collect()
        }
    }
    fun edit(direction: DebtDirection = state.value.direction, kind: DebtKind = state.value.kind, name: String = state.value.name,
             counterparty: String = state.value.counterparty, principal: String = state.value.principal, total: String = state.value.total,
             installment: String = state.value.installment, count: String = state.value.count, repeat: BillRepeat = state.value.repeat,
             firstDue: LocalDate = state.value.firstDue, paidBefore: String = state.value.paidBefore, note: String = state.value.note,
             fee: String = state.value.fee, feeUpfront: Boolean = state.value.feeUpfront,
             disbursementId: Long? = state.value.disbursementId, cardAccountId: Long? = state.value.cardAccountId) {
        // The disbursement must move the opposite way to payments, so switching direction drops it.
        val old = state.value
        val corrected = buildSet {
            if (parseAmountMinor(old.principal) != parseAmountMinor(principal)) add(DebtField.PRINCIPAL)
            if (parseAmountMinor(old.total) != parseAmountMinor(total)) add(DebtField.TOTAL)
            if (parseAmountMinor(old.installment) != parseAmountMinor(installment)) add(DebtField.INSTALLMENT)
            if (old.count.trim().toIntOrNull() != count.trim().toIntOrNull()) add(DebtField.COUNT)
            if (parseFeeMinor(old.paidBefore) != parseFeeMinor(paidBefore)) add(DebtField.PAID_BEFORE)
            if (parseFeeMinor(old.fee) != parseFeeMinor(fee)) add(DebtField.FEE)
        }
        mutableState.value = state.value.copy(unverified = old.unverified - corrected, direction = direction, kind = kind, name = name, counterparty = counterparty,
            principal = principal, total = total, installment = installment, count = count, repeat = repeat, firstDue = firstDue,
            paidBefore = paidBefore, note = note, fee = fee, feeUpfront = feeUpfront, disbursementId = disbursementId.takeIf { direction == state.value.direction }, cardAccountId = cardAccountId,
            nameError = null, principalError = null, totalError = null, installmentError = null, countError = null,
            paidBeforeError = null, feeError = null, firstDueConfirmed = state.value.firstDueConfirmed || firstDue != state.value.firstDue, error = null)
    }

    /** Builds the debt, or sets an inline error on each invalid field and returns null. */
    private fun build(): Debt? {
        val s = state.value
        val principal = parseAmountMinor(s.principal)
        val installment = parseAmountMinor(s.installment)
        val count = s.count.trim().toIntOrNull()
        val total = s.totalMinor
        // A card plan counts what's billed by date and receives no money, so those fields don't apply.
        val paidBefore = if (s.paidBefore.isBlank() || s.billedToCard) 0L else parseFeeMinor(s.paidBefore)
        val fee = if (s.fee.isBlank()) 0L else parseFeeMinor(s.fee)
        val installments = s.kind == DebtKind.INSTALLMENT
        val errors = s.copy(
            nameError = if (s.name.isBlank()) "Add a name." else null,
            principalError = if (principal == null) "Enter an amount above zero, with at most two decimal places." else null,
            installmentError = if (installments && installment == null) "Enter each payment, above zero." else null,
            countError = if (installments && (count == null || count !in 1..600)) "Enter 1 to 600 payments." else null,
            totalError = when {
                s.reviewingLoan && s.total.isBlank() -> "Enter the total to repay from your loan documents."
                s.total.isNotBlank() && total == null -> "Enter an amount, with at most two decimal places."
                principal != null && total != null && total < principal ->
                    if (installments) "Payments add up to less than the amount borrowed." else "Total to repay can't be less than the amount."
                installments && installment != null && count != null && count in 1..600 && total != null &&
                    (installment > Long.MAX_VALUE / count || total <= installment * (count - 1)) -> "The total must cover the scheduled payments, including a positive final payment."
                else -> null
            },
            feeError = when {
                fee == null -> "Enter an amount, or leave it blank."
                principal != null && total != null && !feeFitsTotal(fee, s.feeUpfront, principal, total) -> "Fee is more than the extra in the total. Mark it paid upfront, or raise the payments."
                else -> null
            },
            paidBeforeError = when {
                paidBefore == null -> "Enter an amount, or leave it blank."
                total != null && paidBefore > total -> "Already paid can't be more than the total."
                else -> null
            },
        )
        val pending = s.unverified.filter { when (it) {
            DebtField.INSTALLMENT, DebtField.COUNT -> installments
            DebtField.PAID_BEFORE -> !s.billedToCard
            else -> true
        } }.toSet()
        val confirm = "Confirm this matches the image, or correct it."
        fun DebtField.ack(real: String?) = real ?: if (this in pending) confirm else null
        val checked = errors.copy(
            principalError = DebtField.PRINCIPAL.ack(errors.principalError), totalError = DebtField.TOTAL.ack(errors.totalError),
            installmentError = DebtField.INSTALLMENT.ack(errors.installmentError), countError = DebtField.COUNT.ack(errors.countError),
            paidBeforeError = DebtField.PAID_BEFORE.ack(errors.paidBeforeError), feeError = DebtField.FEE.ack(errors.feeError))
        val fieldErrors = listOf(checked.nameError, checked.principalError, checked.installmentError, checked.countError, checked.totalError, checked.paidBeforeError, checked.feeError)
        if (fieldErrors.any { it != null }) {
            mutableState.value = checked.copy(error = if (fieldErrors.all { it == null || it == confirm }) "Confirm or correct the highlighted amounts." else "Correct the highlighted fields.")
            return null
        }
        if (installments && !s.firstDueConfirmed) {
            mutableState.value = s.copy(error = "Choose the first installment's due date. The image only shows the current due date.")
            return null
        }
        val base = s.original ?: Debt(name = "", direction = s.direction, kind = s.kind, principalMinor = 0, totalPayableMinor = 0,
            createdAt = Clock.System.now())
        val schedule = installments
        val moved = s.original?.let { it.firstDueOn != s.firstDue || it.repeat != s.repeat } ?: false
        return base.copy(name = s.name.trim(), counterparty = s.counterparty.trim(), direction = s.direction, kind = s.kind,
            principalMinor = principal!!, totalPayableMinor = total!!, paidBeforeMinor = paidBefore!!,
            installmentMinor = installment.takeIf { schedule }, installmentCount = count.takeIf { schedule },
            repeat = s.repeat.takeIf { schedule }, firstDueOn = s.firstDue.takeIf { schedule },
            feeMinor = fee!!, feeUpfront = s.feeUpfront && fee > 0, disbursementTransactionId = s.disbursementId.takeIf { !s.billedToCard },
            cardAccountId = s.cardAccountId.takeIf { s.billedToCard }, note = s.note.trim(),
            remindedFor = if (moved) null else base.remindedFor)
    }

    /** The person checked this pre-filled image amount against the image. */
    fun acknowledge(field: DebtField) {
        val s = state.value
        val next = s.copy(unverified = s.unverified - field,
            principalError = s.principalError.takeIf { field != DebtField.PRINCIPAL }, totalError = s.totalError.takeIf { field != DebtField.TOTAL },
            installmentError = s.installmentError.takeIf { field != DebtField.INSTALLMENT }, countError = s.countError.takeIf { field != DebtField.COUNT },
            paidBeforeError = s.paidBeforeError.takeIf { field != DebtField.PAID_BEFORE }, feeError = s.feeError.takeIf { field != DebtField.FEE })
        val fieldErrors = listOf(next.nameError, next.principalError, next.totalError, next.installmentError, next.countError, next.paidBeforeError, next.feeError)
        mutableState.value = next.copy(error = next.error.takeIf { fieldErrors.any { it != null } })
    }

    override fun onCleared() {
        state.value.imageHandle.takeIf { it.isNotBlank() }?.let(::releaseReviewImage)
        super.onCleared()
    }

    fun confirmFirstDue(date: LocalDate) { edit(firstDue = date); mutableState.value = state.value.copy(firstDueConfirmed = true) }

    /** Saves, then files the linked disbursement under [LOAN_CATEGORY] so it reads as a loan in Transactions too. */
    fun save() {
        if (!state.value.ready || state.value.saving) return
        val debt = build() ?: return
        mutableState.value = state.value.copy(saving = true)
        work {
            try {
                val id = debts.save(debt)
                val newDisbursement = debt.disbursementTransactionId?.takeIf { it != state.value.original?.disbursementTransactionId }
                newDisbursement?.let { transactions.byId(it) }?.takeIf { it.category != LOAN_CATEGORY }?.let {
                    transactions.upsert(it.copy(category = LOAN_CATEGORY, categoryId = null))
                }
                discardSavedDraft()
                state.value.imageHandle.takeIf { it.isNotBlank() }?.let(::releaseReviewImage)
                mutableEvents.emit(UiEvent.Navigate("debt/$id"))
                mutableEvents.emit(UiEvent.Message("${debt.name} saved"))
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }
}
