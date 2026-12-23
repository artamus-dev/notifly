package ph.notifly.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.savedstate.SavedState
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import ph.notifly.data.share.AccurateOcrModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ph.notifly.data.local.AppPreferences
import ph.notifly.data.local.SavedLedgerView
import ph.notifly.data.local.withRenamedView
import ph.notifly.data.local.withSavedView
import ph.notifly.data.local.ManualEntryFavorite
import ph.notifly.data.local.RecentManualEntry
import ph.notifly.data.local.PinResult
import ph.notifly.domain.diagnostics.ErrorReporter
import ph.notifly.domain.diagnostics.ErrorSite
import ph.notifly.domain.diagnostics.TransactionMetricEvent
import ph.notifly.domain.diagnostics.TransactionMetricReason
import ph.notifly.domain.diagnostics.TransactionMetrics
import ph.notifly.domain.model.*
import ph.notifly.domain.repository.*
import ph.notifly.ui.theme.NotiflyPalette
import ph.notifly.ui.theme.ThemeMode
import kotlin.time.Clock
import kotlin.time.TimeSource
import kotlin.time.Instant
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import notifly.shared.generated.resources.*
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.koin.mp.KoinPlatformTools

sealed interface UiEvent {
    data class Navigate(val route: String) : UiEvent
    /** [undo] restores a deleted or confirmed transaction; [onUndo] reverses anything else, such as a bill payment. */
    data class Message(val text: String, val undo: Transaction? = null, val onUndo: (suspend () -> Unit)? = null,
                       /** Only atomic actions that roll back on failure can safely offer Retry. */
                       val retryUndo: Boolean = false,
                       /** Also shows [text] for an undoable action whose result the screen does not make obvious. */
                       val showText: Boolean = false,
                       /** Offers Undo even on a form, whose top bar otherwise has none. */
                       val showOnForms: Boolean = false,
                       /** Nothing changed, so earlier actions stay undoable. */
                       val unchanged: Boolean = false) : UiEvent {
        val undoable get() = undo != null || onUndo != null
    }
    /** A change saved without a message, so an earlier Undo on the same screen must not overwrite it. */
    data object Changed : UiEvent
    /** The person's confirm was saved: one vibration, however many rows it covered. Nothing else is announced by it. */
    data object Confirmed : UiEvent
}

/** Whether a model's observation broke ([failed]) and whether it ever delivered data ([loaded]); an empty ledger is loaded, not failed. */
data class ReadState(val failed: Boolean = false, val loaded: Boolean = false)

/** Shared by every screen: list, detail and Home each have their own model, and any of them can delete the same row. */
private val deleteLock = Mutex()

/**
 * Captures what ties [transactionId] to tags, missions, bills and debts before it is deleted, since deleting drops those
 * links. The returned action puts them back once Undo has restored the row; null when nothing is tied.
 */
private suspend fun transactionLinkRestorer(repository: TransactionRepository, bills: BillRepository?, debts: DebtRepository?,
                                            transactionId: Long): (suspend () -> Unit)? {
    val tagIds = repository.observeTransactionTags().first()[transactionId].orEmpty()
    val exclusions = repository.observeMissionExclusions().first().filter { it.transactionId == transactionId }
    val payments = bills?.observePayments()?.first().orEmpty().filter { it.transactionId == transactionId }
    val restoreDebt = debtLinkRestorer(debts, transactionId)
    if (tagIds.isEmpty() && exclusions.isEmpty() && payments.isEmpty() && restoreDebt == null) return null
    return {
        // A tag deleted since stays deleted; the transaction keeps the others.
        if (tagIds.isNotEmpty()) repository.observeTags().first().map { it.id }.filter { it in tagIds }.toSet()
            .takeIf { it.isNotEmpty() }?.let { repository.setTransactionTags(transactionId, it) }
        exclusions.forEach {
            // A mission deleted since stays deleted and needs no exclusion.
            try { repository.setMissionExcluded(it.todoId, transactionId, true) } catch (_: IllegalArgumentException) {}
        }
        payments.forEach { payment ->
            check((bills?.settle(payment.billId, payment.dueOn, transactionId) ?: -1L) > 0L) { "The bill payment could not be restored." }
        }
        restoreDebt?.invoke()
    }
}

private const val SAVE_FAILED = "Couldn't save or load data. Try again."
private const val BILL_CHANGED = "This bill changed. No payment was recorded; try again."

open class ScreenModel : ViewModel() {
    protected val mutableEvents = MutableSharedFlow<UiEvent>()
    val events = mutableEvents.asSharedFlow()
    private val reporter by lazy { KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<ErrorReporter>() ?: ErrorReporter.None }
    private val readTrigger = MutableStateFlow(0)
    private val mutableReadState = MutableStateFlow(ReadState())
    /** Drives the loading, error-with-retry and stale-data states of every observation wrapped in [guarded]. */
    val readState = mutableReadState.asStateFlow()
    /** Restarts the observations wrapped in [guarded], e.g. after a storage error. */
    fun retryRead() {
        mutableReadState.update { it.copy(failed = false) }
        readTrigger.update { it + 1 }
    }
    /**
     * Keeps a storage or conversion failure in the upstream from escaping to the model's scope: it is reported and
     * shown through [readState], the last good value stays, and [retryRead] collects the upstream again. Cancellation passes through.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    protected fun <T> Flow<T>.guarded(): Flow<T> {
        val upstream = this
        return readTrigger.flatMapLatest {
            upstream.onEach { mutableReadState.value = ReadState(failed = false, loaded = true) }.catch { e ->
                if (e !is Exception || e is CancellationException) throw e
                reporter.report(e, ErrorSite.SCREEN_MODEL)
                mutableReadState.update { it.copy(failed = true) }
            }
        }
    }
    protected val metrics by lazy { KoinPlatformTools.defaultContext().getOrNull()?.getOrNull<TransactionMetrics>() ?: TransactionMetrics.None }
    protected suspend fun recordConfirmation(sourceApp: String?, type: TransactionType) = recordConfirmations(listOf(sourceApp to type))
    /** Call once per saved confirm by the person, with every row it covered. */
    protected suspend fun recordConfirmations(rows: List<Pair<String?, TransactionType>>) {
        rows.forEach { (sourceApp, type) ->
            metrics.record(TransactionMetricEvent.KEPT, sourceApp, type, TransactionMetricReason.USER_CONFIRMED)
            metrics.record(TransactionMetricEvent.CONFIRMED, sourceApp, type, TransactionMetricReason.USER_CONFIRMED)
        }
        if (rows.isNotEmpty()) mutableEvents.emit(UiEvent.Confirmed)
    }
    protected fun recordDiscard(sourceApp: String?, type: TransactionType) =
        metrics.record(TransactionMetricEvent.DISCARDED, sourceApp, type, TransactionMetricReason.USER_DISCARDED)
    /** Shares atomic deletion, telemetry and failure handling across transaction selection surfaces. */
    protected fun deleteBatch(repository: TransactionRepository, busy: MutableStateFlow<Boolean>,
                              onDone: () -> Unit, selected: suspend () -> List<Transaction>): Job {
        if (!busy.compareAndSet(false, true)) return work {}
        return work {
            val (rows, undo) = repository.atomically {
                val rows = selected().distinctBy { it.id }
                rows to if (rows.isEmpty()) suspend {} else repository.deleteRecoverably(rows)
            }
            rows.filter { it.status == TransactionStatus.NEEDS_REVIEW }.forEach { recordDiscard(it.sourceApp, it.type) }
            onDone()
            if (rows.isNotEmpty()) mutableEvents.emit(UiEvent.Message("${rows.size} transactions deleted", onUndo = undo, retryUndo = true))
        }.apply { invokeOnCompletion { busy.value = false } }
    }
    /** Runs UI work in this model's scope, preserving cancellation and reporting other failures to the user. */
    protected fun work(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e }
        catch (e: IllegalArgumentException) { mutableEvents.emit(UiEvent.Message(e.message ?: "Check the entered values.", unchanged = true)) }
        catch (e: Exception) {
            reporter.report(e, ErrorSite.SCREEN_MODEL)
            mutableEvents.emit(UiEvent.Message(SAVE_FAILED, unchanged = true))
        }
    }
    /** [work] that runs one delete at a time, so a repeated delete finds its row gone instead of offering a second, wrong Undo. */
    protected fun deleting(block: suspend () -> Unit) = work { deleteLock.withLock { block() } }
    fun navigate(route: String) = work { mutableEvents.emit(UiEvent.Navigate(route)) }
}

data class LedgerState(val rows: List<Transaction> = emptyList(), val net: Long = 0L, val accounts: List<AccountBalance> = emptyList(),
    /** True until the first real emission so the placeholder frame never shows figures. */
    val hideAmounts: Boolean = true,
    /** False until the saved hide preference arrives; the toggle stays disabled meanwhile. */
    val loaded: Boolean = false,
    val nextBill: NextBill? = null,
    /** Detected bills and statement drafts awaiting review. */
    val detectedBills: Int = 0,
    /** Net of locked accounts; not part of [net]. */
    val locked: Long = 0L,
    val lockedAccounts: Int = 0,
    /** Net balance per non-peso currency (sorted by code), shown beside the headline and never added to [net]. */
    val otherCurrencies: List<Pair<String, Long>> = emptyList(),
    /** Per card account ID: installments billed to it that no statement has asked for yet. */
    val unbilled: Map<Long, Long> = emptyMap(),
    val statements: List<CardStatement> = emptyList(),
    /** Plans billed to a card. */
    val cardPlans: List<Debt> = emptyList(),
    /** Replaced by the local date on first emission. */
    val today: LocalDate = LocalDate(1970, 1, 1),
)
/** [days] is negative once the payment is overdue. A bill has [billId] for the pay sheet; a debt or card has [payRoute], its payment form. */
data class NextBill(val name: String, val amountMinor: Long, val days: Int, val billId: Long?, val dueOn: LocalDate, val payRoute: String? = null)
internal fun DuePayment.toNextBill(today: LocalDate) = NextBill(name, amountMinor, (dueOn.toEpochDays() - today.toEpochDays()).toInt(),
    (this as? BillDuePayment)?.bill?.id, dueOn, when (this) {
        is BillDuePayment -> null
        is InstallmentDuePayment -> "pay-debt/${status.debt.id}"
        is CardDuePayment -> payRoute
    })
/** The card payment form, filled with what is still due. */
internal val CardDuePayment.payRoute get() = "pay-card/${account.id}?amount=$amountMinor"
/** The calendar month to date, last [Rolling.days] days, current pay period, or a picked start..end. */
sealed interface InsightRange {
    data object CalendarMonth : InsightRange
    data class Rolling(val days: Int) : InsightRange
    data object PayCycle : InsightRange
    data class Custom(val start: LocalDate, val end: LocalDate) : InsightRange
}

data class InsightsState(
    val range: InsightRange = InsightRange.CalendarMonth,
    /** [range] against its comparison span; null when a pay period is requested but no schedule resolves it. */
    val selected: WindowInsights? = null,
    val windows: List<WindowInsights> = emptyList(),
    val payPeriod: PayPeriod? = null,
    val hasPaySchedule: Boolean = false,
    val years: List<Int> = emptyList(),
    /** Confirmed rows in the newest of [years]. */
    val yearConfirmed: Int = 0,
    val month: MonthInsights? = null,
    /** Effective cap (limit plus carry-over) for [budgetPeriod]; the budget fields ignore [range]. */
    val budget: Long? = null,
    val pending: Int = 0,
    val categoryBudgets: Map<String, Long> = emptyMap(),
    val groupBudgets: List<GroupBudgetInsight> = emptyList(),
    val budgetCadence: BudgetCadence = BudgetCadence.MONTHLY,
    val budgetPeriod: PayPeriod? = null,
    val capCarry: Long = 0,
    /** Non-zero carry-over by category name. */
    val categoryCarry: Map<String, Long> = emptyMap(),
    /** Parent category name to id, for the parents that have sub-categories; their rows open a breakdown. */
    val parentIds: Map<String, Long> = emptyMap(),
    val incomeParentIds: Map<String, Long> = emptyMap(),
    val accounts: List<AccountBalance> = emptyList(),
    /** The one currency every figure here is in; budgets, pay period and year review are peso-only. */
    val currency: String = Currencies.DEFAULT,
    /** Non-peso currencies with confirmed rows; the currency selector shows only when this is not empty. */
    val otherCurrencies: List<String> = emptyList(),
    /** Spending by tag over [selected]'s dates. */
    val tagSpending: List<TagSpend> = emptyList(),
    /** Month-end net positions with their coverage; null until computed. */
    val netPosition: NetPositionTrend? = null,
    /** True until the first real emission so the placeholder frame never shows figures. */
    val hideAmounts: Boolean = true,
    val loaded: Boolean = false,
)
class HomeModel(
    private val repository: TransactionRepository,
    apps: AllowListRepository,
    private val preferences: AppPreferences,
    private val ledger: LedgerRepository,
    bills: BillRepository? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    debts: DebtRepository? = null,
    private val statements: CardStatementRepository? = null,
    slipTime: TimeSource = TimeSource.Monotonic,
) : ScreenModel() {
    internal val slip = ReviewSlip(slipTime)
    private val cardData = combine(statements?.observeStatements() ?: flowOf(emptyList()),
        debts?.observeDebts()?.map { all -> all.filter { it.billedToCard } } ?: flowOf(emptyList()), localToday(), ::Triple)
    private val unbilled = debts?.let { repo ->
        combine(repo.observeDebts(), localToday()) { all, today ->
            // Card plans take no payment links, so their status needs no links or transactions.
            unbilledByCard(debtStatuses(all.filter { it.billedToCard }, emptyList(), emptyList(), today))
        }
    } ?: flowOf(emptyMap())
    private val billLine = combine(
        combine(bills?.observeBills() ?: flowOf(emptyList()), debts?.observeDebts() ?: flowOf(emptyList()),
            debts?.observePayments() ?: flowOf(emptyList()), statements?.observeStatements() ?: flowOf(emptyList()),
            statements?.observeDrafts() ?: flowOf(emptyList())) { b, d, p, s, drafts ->
            Pair(Pair(b, d), Triple(p, s, drafts.size))
        },
        combine(repository.observeAll(), ledger.observeAccounts(), localToday(), ::Triple),
    ) { (billsAndDebts, linksAndStatements), (rows, accounts, today) ->
        val (all, debtList) = billsAndDebts
        val (links, statementList, statementDrafts) = linksAndStatements
        val cards = accountBalances(accounts, rows).filter { it.account.type == AccountType.CARD }.map { CardOwed(it.account, it.estimate) }
        val current = currentStatements(accounts, statementList, rows, today, TimeZone.currentSystemDefault()).values
        val next = duePayments(all, debtStatuses(debtList, links, rows, today), cards, current, today).grouped(today).all.firstOrNull()
            ?.toNextBill(today)
        next to all.count { it.status == TransactionStatus.NEEDS_REVIEW } + statementDrafts
    }
    private val pendingOrder = MutableStateFlow<List<Long>?>(null)
    val savingOrder = pendingOrder.map { it != null }
    private val savedState = combine(repository.observeAll(), ledger.observeAccounts(),
        preferences.hideAmounts, preferences.homeAccountOrder) { rows, accounts, hide, order ->
        val balances = homeAccountOrder(accountBalances(accounts, rows), order)
        LedgerState(rows, balances.countedNet(), balances, hide, loaded = true,
            locked = balances.lockedNet(), lockedAccounts = balances.pesoOnly().count { it.account.excludedFromBalance },
            otherCurrencies = balances.otherCurrencyNet())
    }.flowOn(computeDispatcher)
    val state = combine(savedState, pendingOrder) { saved, pending ->
        if (pending == null) saved else saved.copy(accounts = homeAccountOrder(saved.accounts, pending))
    }.combine(billLine) { s, (next, detected) -> s.copy(nextBill = next, detectedBills = detected)
    }.combine(unbilled) { s, cards -> s.copy(unbilled = cards)
    }.combine(cardData) { s, (list, plans, today) -> s.copy(statements = list, cardPlans = plans, today = today)
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LedgerState())

    fun reorderAccounts(ids: List<Long>) {
        if (pendingOrder.value != null || ids == state.value.accounts.map { it.account.id }) return
        pendingOrder.value = ids
        work {
            try {
                preferences.setHomeAccountOrder(ids)
                // Wait for the saved flow before removing the optimistic order.
                savedState.first { it.accounts == homeAccountOrder(it.accounts, ids) }
            } finally {
                pendingOrder.value = null
            }
        }
    }
    /** Drops the saved Home order so accounts follow [autoAccountOrder] again. */
    fun autoSortAccounts() = work { preferences.setHomeAccountOrder(emptyList()) }
    fun hideAmounts(value: Boolean) = work { preferences.setHideAmounts(value) }
    fun setBalance(id: Long, minor: Long?) = work {
        val account = ledger.observeAccounts().first().first { it.id == id }
        ledger.saveAccount(account.copy(balanceMinor = minor ?: 0L,
            balanceAsOf = if (minor == null) kotlin.time.Instant.fromEpochMilliseconds(Long.MIN_VALUE) else Clock.System.now()))
        mutableEvents.emit(UiEvent.Changed)
    }
    /**
     * Brings an account's estimate to [targetMinor] centavos, offering Undo.
     * With [record], a confirmed [BALANCE_ADJUSTMENT] for the difference is saved, so it shows in the account's
     * history and counts toward income or spending. Without it, the balance is set as of now: earlier rows stop
     * moving it and income and spending totals are untouched.
     */
    fun adjustBalance(id: Long, targetMinor: Long, record: Boolean) = work {
        val account = ledger.observeAccounts().first().first { it.id == id }
        if (!record) {
            ledger.saveAccount(account.copy(balanceMinor = targetMinor, balanceAsOf = Clock.System.now()))
            mutableEvents.emit(UiEvent.Message("${account.name} balance set", onUndo = { ledger.saveAccount(account) }))
            return@work
        }
        val current = accountBalances(listOf(account), repository.observeAll().first()).single()
        val adjustment = balanceAdjustment(current, targetMinor, Clock.System.now())
        if (adjustment == null) { mutableEvents.emit(UiEvent.Message("${account.name} already has that balance", unchanged = true)); return@work }
        val saved = repository.upsert(adjustment)
        mutableEvents.emit(UiEvent.Message("Balance adjustment recorded", onUndo = { repository.delete(saved) }))
    }
    private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
    /** [done] reports whether the statement was stored, so the form stays open with its figures when it wasn't. */
    fun saveStatement(statement: CardStatement, done: (saved: Boolean) -> Unit = {}) {
        val repo = statements ?: return done(false)
        work {
            var saved = false
            try {
                repo.save(statement, today())
                saved = true
                mutableEvents.emit(UiEvent.Message("Statement saved"))
            } finally { done(saved) }
        }
    }
    fun deleteStatement(statement: CardStatement) {
        val repo = statements ?: return
        deleting {
            if (repo.observeStatements().first().none { it.id == statement.id }) return@deleting
            repo.delete(statement.id)
            mutableEvents.emit(UiEvent.Message("Statement deleted", onUndo = { repo.save(statement, today()) }))
        }
    }
    fun confirm(t: Transaction) = work {
        val previous = confirmStored(t.id) ?: return@work
        mutableEvents.emit(UiEvent.Message("Transaction confirmed", undo = previous))
    }
    /** Confirms the row as stored, not as last shown, so a choice saved a moment ago is kept. Returns it as it was; null opens a duplicate instead. */
    private suspend fun confirmStored(id: Long): Transaction? {
        val previous = repository.atomically {
            val current = requireNotNull(repository.byId(id)) { "This transaction no longer exists." }
            if (duplicateGroup(current, repository.observeAll().first()).requiresDuplicateResolution() || repository.duplicateGroupOf(id).requiresDuplicateResolution()) null
            else current.also { repository.upsert(it.copy(status = TransactionStatus.CONFIRMED)) }
        }
        if (previous == null) mutableEvents.emit(UiEvent.Navigate("edit/$id"))
        else if (previous.status == TransactionStatus.NEEDS_REVIEW) recordConfirmation(previous.sourceApp, previous.type)
        return previous
    }
    /** Confirms the row on the review slip once per tap; Undo brings that slip back. */
    internal fun confirmSlip(row: Transaction): Job {
        if (!slip.startConfirm(row)) return work {}
        return confirmInPlace(row) { slip.pin(row.id) }.apply { invokeOnCompletion { slip.finishConfirm() } }
    }
    /** Like [confirm], but Undo restores the row without leaving Home, so an open account sheet stays put. */
    fun confirmInPlace(t: Transaction, restored: () -> Unit = {}) = work {
        val previous = confirmStored(t.id) ?: return@work
        mutableEvents.emit(UiEvent.Message("Transaction confirmed", onUndo = { repository.upsert(previous); restored() }))
    }
    private val mutableBatchBusy = MutableStateFlow(false)
    val batchBusy = mutableBatchBusy.asStateFlow()
    /** Recheck ownership and status inside the write transaction: selection may have become stale. */
    fun deleteAccountReview(accountId: Long, ids: Set<Long>, onDone: () -> Unit = {}): Job =
        deleteBatch(repository, mutableBatchBusy, onDone) {
            ids.mapNotNull { repository.byId(it) }.filter {
                it.status == TransactionStatus.NEEDS_REVIEW && (it.accountId == accountId || it.toAccountId == accountId)
            }
        }
}
/** Today's local date, re-emitted when the day changes. */
internal fun localToday(zoneOf: () -> TimeZone = TimeZone::currentSystemDefault) = flow {
    while (true) {
        val zone = zoneOf()
        val now = Clock.System.now()
        val today = now.toLocalDateTime(zone).date
        emit(today)
        // Capped: Android's delay clock pauses in deep sleep, so a single sleep until midnight can overshoot.
        delay(minOf(today.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone) - now, 1.minutes))
    }
}.distinctUntilChanged()

data class GroupBudgetInsight(val id: Long, val name: String, val limit: Long, val categories: Set<String>, val carry: Long = 0)

internal fun groupBudgetInsights(groups: List<BudgetGroup>, categories: List<Category>, income: Long?): List<GroupBudgetInsight> {
    val names = categories.associateBy { it.id }
    return groups.mapNotNull { group -> group.limit(income)?.let {
        GroupBudgetInsight(group.id, group.name, it, group.categoryIds.mapNotNull(names::get).map { category -> category.name }.toSet())
    } }
}

class InsightsModel(repository: TransactionRepository, private val preferences: AppPreferences, ledger: LedgerRepository,
                    debts: DebtRepository? = null,
                    computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val disbursements = disbursementIds(debts)
    private val requested = MutableStateFlow<InsightRange>(InsightRange.CalendarMonth)
    private val debtData = if (debts == null) flowOf(emptyList<Debt>() to emptyList<DebtPayment>())
        else combine(debts.observeDebts(), debts.observePayments(), ::Pair)
    private val netPosition = combine(repository.observeAll(), ledger.observeAccounts(), debtData,
        combine(repository.observePurchaseShares(), repository.observePurchaseRefunds(), ::Pair), localToday()) { rows, accounts, (list, links), (shares, refunds), today ->
        // Net position adds balances across accounts, so it counts peso accounts and rows only.
        netPositionTrend(accounts.filter { it.currency == Currencies.DEFAULT }, rows.inCurrency(), list, links, today, TimeZone.currentSystemDefault(), shares, refunds)
    }
    private val requestedCurrency = MutableStateFlow(Currencies.DEFAULT)
    val state = combine(combine(combine(repository.observePersonalSpending(debts), repository.observeAll(), ::Pair), ledger.observeAccounts(), disbursements, ::Triple), requested.combine(requestedCurrency, ::Pair),
        ledger.observeFinancialConfiguration().combine(preferences.hideAmounts, ::Pair),
        combine(ledger.observeCategories(), ledger.observeBudgetGroups(), repository.observeTags().combine(repository.observeTransactionTags(), ::Pair), ::Triple),
        localToday().combine(preferences.paySchedule, ::Pair)) { (rowPair, accounts, excluded), (request, wantedCurrency), (config, hide), (categories, groups, tagging), (today, schedule) ->
        val (allRows, grossRows) = rowPair
        val otherCurrencies = grossRows.filter { it.status == TransactionStatus.CONFIRMED && it.currency != Currencies.DEFAULT }
            .map { it.currency }.distinct().sorted()
        val currency = wantedCurrency.takeIf { it in otherCurrencies } ?: Currencies.DEFAULT
        val rows = allRows.inCurrency(currency)
        val tree = categoryTree(categories)
        val parentOf = tree.parentOf
        val zone = TimeZone.currentSystemDefault()
        val counted = rows.filter { it.id !in excluded }
        val progress = budgetProgress(counted, categories, groups, config, schedule, today, zone)
        val pesoView = currency == Currencies.DEFAULT
        val namesById = categories.associate { it.id to it.name }
        val categoryStandings = progress.categories.mapNotNull { (id, standing) -> namesById[id]?.let { it to standing } }
        val groupBudgets = groups.mapNotNull { g ->
            progress.groups[g.id]?.let { GroupBudgetInsight(g.id, g.name, it.effectiveMinor, g.categoryIds.mapNotNull(namesById::get).toSet(), it.carryMinor) }
        }
        val payPeriod = schedule?.periodOn(today)
        val range = when {
            request == InsightRange.PayCycle && payPeriod == null -> InsightRange.CalendarMonth
            else -> request
        }
        val selected = when (range) {
            InsightRange.CalendarMonth -> monthWindowInsights(counted, today, zone, parentOf, tree.incomeParentOf)
            is InsightRange.Rolling -> rangeInsights(counted, today.minus(range.days - 1, DateTimeUnit.DAY), today, zone, parentOf = parentOf, incomeParentOf = tree.incomeParentOf)
            InsightRange.PayCycle -> payPeriod?.let { rangeInsights(counted, it.start, today, zone, it.previousStart, parentOf, tree.incomeParentOf) }
            is InsightRange.Custom -> rangeInsights(counted, range.start, range.end, zone, parentOf = parentOf, incomeParentOf = tree.incomeParentOf)
        }
        val years = insightYears(counted, zone)
        InsightsState(
            range = range, selected = selected, windows = INSIGHT_WINDOWS.map { windowInsights(counted, today, it, zone, parentOf, tree.incomeParentOf) },
            payPeriod = payPeriod, hasPaySchedule = schedule != null, years = years,
            yearConfirmed = years.firstOrNull()?.let { yearInsights(counted, it, today, zone, parentOf).confirmed } ?: 0,
            month = progress.spend.takeIf { pesoView }, budget = progress.cap?.effectiveMinor?.takeIf { pesoView },
            pending = rows.count { it.status == TransactionStatus.NEEDS_REVIEW },
            categoryBudgets = if (pesoView) categoryStandings.associate { (name, s) -> name to s.effectiveMinor } else emptyMap(),
            groupBudgets = if (pesoView) groupBudgets else emptyList(),
            budgetCadence = progress.cadence, budgetPeriod = progress.period, capCarry = progress.cap?.carryMinor?.takeIf { pesoView } ?: 0L,
            categoryCarry = if (pesoView) categoryStandings.filter { (_, s) -> s.carryMinor != 0L }.associate { (name, s) -> name to s.carryMinor } else emptyMap(),
            parentIds = tree.parentIds, incomeParentIds = tree.incomeParentIds,
            accounts = accountBalances(accounts, grossRows).filter { it.account.currency == currency },
            currency = currency, otherCurrencies = otherCurrencies, hideAmounts = hide, loaded = true,
            tagSpending = selected?.let { tagSpending(counted, tagging.first, tagging.second, it.start, it.end, zone) }.orEmpty(),
        )
    }.combine(netPosition) { s, net -> s.copy(netPosition = net) }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), InsightsState())
    fun select(range: InsightRange) { requested.value = range }
    fun selectCurrency(code: String) { requestedCurrency.value = code }
    fun days(value: Int) = select(InsightRange.Rolling(value))
}

/** Money that started a debt is borrowed or lent, not earned or spent, so Insights and the year review leave it out. */
internal fun disbursementIds(debts: DebtRepository?): Flow<Set<Long>> =
    debts?.observeDebts()?.map { list -> list.mapNotNull { it.disbursementTransactionId }.toSet() } ?: flowOf(emptySet())

data class YearState(val insights: YearInsights? = null, val hideAmounts: Boolean = true, val loaded: Boolean = false,
    val progress: YearProgress = YearProgress(emptyList(), emptyList()))

/** The year review deck uses confirmed rows and the same disbursement exclusions as Insights. */
class YearModel(repository: TransactionRepository, preferences: AppPreferences, debts: DebtRepository?, year: Int,
    ledger: LedgerRepository, goals: GoalRepository? = null,
    computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val debtData = if (debts == null) flowOf(emptyList<Debt>() to emptyList<DebtPayment>())
        else combine(debts.observeDebts(), debts.observePayments()) { records, links -> records to links }
    private val goalData = if (goals == null) flowOf(emptyList<Goal>() to emptyList<GoalEntry>())
        else combine(goals.observeGoals(), goals.observeEntries(), ::Pair)
    val state = combine(combine(repository.observePersonalSpending(debts), repository.observeAll(), ::Pair),
        combine(debtData, repository.observePurchaseShares(), repository.observePurchaseRefunds(), ::Triple), preferences.hideAmounts,
        localToday().combine(preferences.paySchedule, ::Pair),
        ledger.observeFinancialConfiguration().combine(ledger.observeCategories(), ::Pair).combine(goalData, ::Pair)) { (rows, grossRows), (debt, shares, refunds), hide, (today, paySchedule), (ledgerPair, goalPair) ->
        val (config, categories) = ledgerPair
        val (goalList, goalEntries) = goalPair
        val zone = TimeZone.currentSystemDefault()
        val excluded = debt.first.mapNotNull { it.disbursementTransactionId }.toSet()
        val cashRows = rows.inCurrency().filter { it.id !in excluded }
        val monthlyCap = config.monthlyCapMinor?.let { cap ->
            if (config.period.cadence == BudgetCadence.MONTHLY) cap
            else runCatching { convertLimit(cap, config.period.schedule(paySchedule).periodsInFourYears(), 48) }.getOrNull()
        }
        val insights = yearInsights(cashRows, year, today, zone, categoryTree(categories).parentOf)
        YearState(insights, hide, loaded = true, progress = yearProgress(cashRows, insights, today, zone,
            monthlyCap, debtStatuses(debt.first, debt.second, grossRows, today, shares, refunds), goalList, goalEntries,
            shares, refunds, grossRows.inCurrency()))
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), YearState())
}

data class CategoryBreakdownState(
    val parent: String = "",
    val income: Boolean = false,
    val start: LocalDate? = null,
    val end: LocalDate? = null,
    val today: LocalDate? = null,
    val previousStart: LocalDate? = null,
    /** The parent's own share first, then each sub, as [CategorySpend] named for display. */
    val shares: List<CategorySpend> = emptyList(),
    val total: Long = 0L,
    val currency: String = Currencies.DEFAULT,
    val hideAmounts: Boolean = true,
    val loaded: Boolean = false,
)

/** Splits one parent category's total across itself and its sub-categories over a window that starts as the one Insights showed. */
class CategoryBreakdownModel(repository: TransactionRepository, preferences: AppPreferences, ledger: LedgerRepository,
                             debts: DebtRepository?, private val categoryId: Long, start: LocalDate?, end: LocalDate?,
                             previousStart: LocalDate? = null, private val currency: String = Currencies.DEFAULT,
                             computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val disbursements = disbursementIds(debts)
    private val window = MutableStateFlow(if (start != null && end != null) Triple(start, end, previousStart) else null)
    val state = combine(combine(repository.observePersonalSpending(debts), disbursements, ::Pair), ledger.observeCategories(), window,
        preferences.hideAmounts, localToday()) { (rows, excluded), categories, requested, hide, today ->
        val parent = categories.find { it.id == categoryId } ?: return@combine CategoryBreakdownState(hideAmounts = hide, loaded = true)
        val (from, to, prev) = requested ?: Triple(today.minus(INSIGHT_WINDOWS.first() - 1, DateTimeUnit.DAY), today, null)
        val subs = categoryTree(categories).subsOf[parent.id].orEmpty()
        val zone = TimeZone.currentSystemDefault()
        val income = parent.type == TransactionType.INCOME
        val shares = subcategoryBreakdown(rows.filter { it.id !in excluded && it.currency == currency }, parent.name, subs, from, to, zone, income,
            prev ?: from.minus(from.daysUntil(to) + 1, DateTimeUnit.DAY))
        CategoryBreakdownState(parent.name, income, from, to, today, prev,
            shares.map { if (it.category == parent.name) it.copy(category = "${parent.name} (unassigned)") else it },
            shares.sumOf { it.spent }, currency, hide, loaded = true)
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CategoryBreakdownState())
    fun days(value: Int) {
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        window.value = Triple(today.minus(value - 1, DateTimeUnit.DAY), today, null)
    }
}

enum class PayCadence { WEEKLY, BIWEEKLY, MONTHLY }

/** The editor's inputs. [secondDay] is null for a single payday; 31 means the last day of the month. */
data class PayScheduleDraft(
    val cadence: PayCadence = PayCadence.BIWEEKLY,
    val anchor: LocalDate? = null,
    val firstDay: Int = 15,
    val secondDay: Int? = 31,
    val weekend: WeekendRule = WeekendRule.FRIDAY_BEFORE,
    val exceptions: Map<LocalDate, LocalDate> = emptyMap(),
) {
    /** The schedule to save; payday exceptions that no longer fit the chosen days are left out. */
    fun toSchedule(): PaySchedule? = when (cadence) {
        PayCadence.WEEKLY -> anchor?.let { PaySchedule.EveryWeeks(it, 1, weekend, exceptions) }
        PayCadence.BIWEEKLY -> anchor?.let { PaySchedule.EveryWeeks(it, 2, weekend, exceptions) }
        PayCadence.MONTHLY -> PaySchedule.MonthDays(listOfNotNull(firstDay, secondDay).distinct(), weekend, exceptions)
    }?.withValidExceptions()
}

private fun PaySchedule.toDraft() = when (this) {
    is PaySchedule.EveryWeeks -> PayScheduleDraft(if (weeks == 1) PayCadence.WEEKLY else PayCadence.BIWEEKLY, anchor,
        weekend = weekend, exceptions = exceptions)
    is PaySchedule.MonthDays -> PayScheduleDraft(PayCadence.MONTHLY, firstDay = days.first(), secondDay = days.getOrNull(1),
        weekend = weekend, exceptions = exceptions)
}

class PayScheduleModel(private val preferences: AppPreferences, private val ledger: LedgerRepository? = null,
                       private val transactions: TransactionRepository? = null, private val debts: DebtRepository? = null) : ScreenModel() {
    val saved = preferences.paySchedule.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    var draft by mutableStateOf(PayScheduleDraft())
        private set
    private var seeded = false
    private var baseline by mutableStateOf(PayScheduleDraft())
    val dirty: Boolean get() = draft != baseline
    fun discardDraft() { draft = baseline }

    init {
        work { preferences.paySchedule.first()?.let { baseline = it.toDraft(); if (!seeded) { seeded = true; draft = baseline } } }
    }

    fun update(change: PayScheduleDraft.() -> PayScheduleDraft) { seeded = true; draft = draft.change() }
    /** Budgets that follow the pay schedule treat an edit as a period change: carry-over freezes, limits stay as set. */
    private suspend fun followSchedule(newSchedule: PaySchedule?, fallBackToMonthly: Boolean): Boolean {
        val ledger = ledger ?: return false
        val config = ledger.observeFinancialConfiguration().first()
        if (config.period.cadence != BudgetCadence.PAY_SCHEDULE) return false
        val oldSchedule = preferences.paySchedule.first()
        val today = localToday().first()
        // Re-saving the same calendar must not move rollover starts, or corrections to past periods stop counting.
        val window = today.minus(93, DateTimeUnit.DAY) to today.plus(93, DateTimeUnit.DAY)
        if (!fallBackToMonthly && newSchedule != null &&
            oldSchedule?.paydays(window.first, window.second) == newSchedule.paydays(window.first, window.second)) return true
        val excluded = disbursementIds(debts).first()
        val rows = transactions?.observePersonalSpending(debts)?.first().orEmpty().filter { it.id !in excluded }
        val categories = ledger.observeCategories().first()
        val groups = ledger.observeBudgetGroups().first()
        val target = if (fallBackToMonthly) BudgetPeriod() else config.period
        val newStart = target.schedule(newSchedule).periodOn(today).start
        // A save that stopped before the schedule write already froze here; freezing again from the old cutoff would zero it.
        if (target == config.period && budgetsFrozenAt(newStart, config, categories, groups)) return true
        val plan = planPeriodChange(config, categories, groups,
            { cut -> budgetProgress(rows, categories, groups, config, oldSchedule, today, TimeZone.currentSystemDefault(), cut) }, config.period.schedule(oldSchedule),
            target, newSchedule, today, convert = false, startFresh = false)
        ledger.saveBudgetPlan(plan.config, plan.budgets, plan.groups, plan.rollovers)
        return true
    }
    fun save() = work {
        val shown = draft
        val schedule = requireNotNull(shown.toSchedule()) { "Choose a payday first." }
        val followed = followSchedule(schedule, fallBackToMonthly = false)
        preferences.setPaySchedule(schedule)
        baseline = shown
        mutableEvents.emit(UiEvent.Message(if (followed) "Pay schedule saved. Budgets follow it; limits stay as set." else "Pay schedule saved"))
    }
    fun remove() = work {
        val followed = followSchedule(null, fallBackToMonthly = true)
        preferences.setPaySchedule(null)
        baseline = PayScheduleDraft()
        draft = baseline
        mutableEvents.emit(UiEvent.Message(if (followed) "Pay schedule removed. Budgets now run monthly from the 1st." else "Pay schedule removed"))
    }
}
/** The monthly cap and expense categories; null until both have loaded. */
data class BudgetGroupDraft(val id: Long, val name: String, val amount: String, val percent: Boolean, val categoryIds: Set<Long>,
                            val rollover: RolloverPolicy = RolloverPolicy.RESET)
data class BudgetsState(val monthly: Long?, val plannedIncome: Long?, val categories: List<Category>, val groups: List<BudgetGroup>,
                        val period: BudgetPeriod = BudgetPeriod(), val capRollover: Rollover = Rollover(), val paySchedule: PaySchedule? = null)
/** Confirmed spending in the previous budget period ([start]..[end], inclusive): [total] and per top-level expense category name, in centavos. */
data class LastMonthSpend(val total: Long, val categories: Map<String, Long>, val start: LocalDate? = null, val end: LocalDate? = null)
data class PeriodRequest(val period: BudgetPeriod, val convert: Boolean = true, val startFresh: Boolean = false)
private class PlanInputs(val rows: List<Transaction>, val categories: List<Category>, val groups: List<BudgetGroup>,
                         val config: FinancialConfiguration, val paySchedule: PaySchedule?, val today: LocalDate)
private fun PlanInputs.progress(cut: LocalDate? = null) = budgetProgress(rows, categories, groups, config, paySchedule, today, TimeZone.currentSystemDefault(), cut)
private fun PlanInputs.periodPlan(r: PeriodRequest) = planPeriodChange(config, categories, groups, { progress(it) }, config.period.schedule(paySchedule),
    r.period, paySchedule, today, r.convert, r.startFresh)
class BudgetsModel(private val ledger: LedgerRepository, savedState: SavedStateHandle? = null,
                   private val transactions: TransactionRepository? = null, private val debts: DebtRepository? = null,
                   private val preferences: AppPreferences? = null,
                   computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val inputs: Flow<PlanInputs>? = transactions?.let { tx ->
        combine(combine(tx.observePersonalSpending(debts), disbursementIds(debts), ::Pair), ledger.observeCategories(), ledger.observeBudgetGroups(),
            ledger.observeFinancialConfiguration(), combine(preferences?.paySchedule ?: flowOf(null), localToday(), ::Pair)) {
            (rows, excluded), categories, groups, config, (schedule, today) ->
            PlanInputs(rows.filter { it.id !in excluded }, categories, groups, config, schedule, today)
        }
    }
    /** A reference while setting limits, counted like Stats; null without transactions or while amounts are hidden. */
    val lastMonth: StateFlow<LastMonthSpend?> = if (inputs == null) MutableStateFlow(null) else
        combine(inputs, preferences?.hideAmounts ?: flowOf(false)) { i, hidden ->
            if (hidden) null else {
                val p = i.config.period.schedule(i.paySchedule).periodOn(i.today)
                val zone = TimeZone.currentSystemDefault()
                val spend = periodInsights(i.rows.inCurrency(), p.previousStart, p.start, p.start.minus(1, DateTimeUnit.DAY), zone, categoryTree(i.categories).parentOf)
                LastMonthSpend(spend.flow.spent, spend.categories, p.previousStart, p.start.minus(1, DateTimeUnit.DAY))
            }
        }.flowOn(computeDispatcher).catch { emit(null) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** The current period's standing for the cap, categories and groups; null without transactions. */
    val progress: StateFlow<BudgetProgress?> = if (inputs == null) MutableStateFlow(null) else
        inputs.map<PlanInputs, BudgetProgress?> { it.progress() }.flowOn(computeDispatcher).catch { emit(null) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    /** Carry-over comes from spending, so it hides with other spending figures. */
    val hideAmounts: StateFlow<Boolean> = (preferences?.hideAmounts ?: flowOf(false)).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    private val periodRequest = MutableStateFlow<PeriodRequest?>(null)
    fun requestPeriod(request: PeriodRequest?) { periodRequest.value = request }
    /** What changing the period would store, for review before [changePeriod]; null without a request or transactions. */
    val periodPreview: StateFlow<PeriodPlan?> = if (inputs == null) MutableStateFlow(null) else
        combine(inputs, periodRequest) { i, r ->
            // Caught per request so an unconvertible selection doesn't end the preview for later ones.
            r?.let { try { i.periodPlan(it).copy(request = it) } catch (_: IllegalArgumentException) { null } }
        }
            .flowOn(computeDispatcher).catch { emit(null) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    private val mutableBusy = MutableStateFlow(false)
    val busy = mutableBusy.asStateFlow()
    /** Edits live here rather than in the screen so folding between one and two panes keeps them; saved values stay until the pane closes. */
    var monthlyDraft by mutableStateOf<String?>(null)
    var plannedIncomeDraft by mutableStateOf<String?>(null)
    var groupDrafts by mutableStateOf<List<BudgetGroupDraft>?>(null)
    val categoryDrafts = mutableStateMapOf<Long, String>()
    var capPolicyDraft by mutableStateOf<RolloverPolicy?>(null)
    val categoryPolicyDrafts = mutableStateMapOf<Long, RolloverPolicy>()
    val hasDrafts: Boolean get() = monthlyDraft != null || plannedIncomeDraft != null || categoryDrafts.isNotEmpty() ||
        capPolicyDraft != null || categoryPolicyDrafts.isNotEmpty() ||
        groupDrafts.let { drafts -> drafts != null && drafts != state.value?.groups?.map { it.toDraft() } }
    fun discardDrafts() {
        monthlyDraft = null; plannedIncomeDraft = null; groupDrafts = null; categoryDrafts.clear()
        capPolicyDraft = null; categoryPolicyDrafts.clear()
    }
    private var nextDraftId = -1L
    init {
        // Unsaved allocations survive process death; saved budgets are never touched to make that work.
        savedState?.loadBudgetsDraft("budgets-draft")?.let { d ->
            monthlyDraft = d.monthly; plannedIncomeDraft = d.plannedIncome; groupDrafts = d.groups; categoryDrafts.putAll(d.categories)
            capPolicyDraft = RolloverPolicy.entries.firstOrNull { it.name == d.capPolicy }
            d.categoryPolicies.forEach { (id, name) -> RolloverPolicy.entries.firstOrNull { it.name == name }?.let { categoryPolicyDrafts[id] = it } }
            nextDraftId = (d.groups?.minOfOrNull { it.id } ?: 0L).coerceAtMost(0L) - 1
        }
        if (savedState != null) viewModelScope.launch {
            snapshotFlow { BudgetsDraft(monthlyDraft, plannedIncomeDraft, groupDrafts, categoryDrafts.toMap(), capPolicyDraft?.name,
                categoryPolicyDrafts.mapValues { it.value.name }) }
                .collect { savedState.storeBudgetsDraft("budgets-draft", it) }
        }
    }
    fun updateGroup(draft: BudgetGroupDraft) { groupDrafts = groupDrafts.orEmpty().map { if (it.id == draft.id) draft else it } }
    fun addGroup() { groupDrafts = groupDrafts.orEmpty() + BudgetGroupDraft(nextDraftId--, "", "", false, emptySet()) }
    fun removeGroup(id: Long) { groupDrafts = groupDrafts.orEmpty().filterNot { it.id == id } }
    fun loadGroups(groups: List<BudgetGroup>) { if (groupDrafts == null) groupDrafts = groups.map { it.toDraft() } }
    val state = combine(ledger.observeFinancialConfiguration(), ledger.observeCategories(), ledger.observeBudgetGroups(),
        preferences?.paySchedule ?: flowOf(null)) { config, categories, groups, schedule ->
        BudgetsState(config.monthlyCapMinor, config.plannedIncomeMinor, categories.filter { it.type == TransactionType.EXPENSE }, groups,
            config.period, config.capRollover, schedule)
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    private suspend fun loadPlanInputs(): PlanInputs = PlanInputs(
        transactions?.observePersonalSpending(debts)?.first().orEmpty().let { rows -> disbursementIds(debts).first().let { ex -> rows.filter { it.id !in ex } } },
        ledger.observeCategories().first(), ledger.observeBudgetGroups().first(), ledger.observeFinancialConfiguration().first(),
        preferences?.paySchedule?.first(), localToday().first())
    /** Writes the cap and every category whose budget changed; the caller has already checked the cap. */
    fun save(monthly: Long?, plannedIncome: Long?, budgets: Map<Long, Long?>, groups: List<BudgetGroup>): kotlinx.coroutines.Job {
        if (mutableBusy.value) return work {}
        mutableBusy.value = true
        return work {
        try {
        val i = loadPlanInputs()
        val categories = i.categories.filter { it.type == TransactionType.EXPENSE }.associateBy { it.id }
        require(budgets.keys.all { it in categories }) { "A category no longer exists. Reload budgets and try again." }
        val plan = planBudgetSave(i.config, i.categories, i.groups, i.progress(), monthly, plannedIncome, budgets, groups,
            capPolicyDraft, categoryPolicyDrafts.toMap())
        ledger.saveBudgetPlan(plan.config, budgets, plan.groups, plan.rollovers)
        val savedGroups = ledger.observeBudgetGroups().first()
        discardDrafts()
        loadGroups(savedGroups)
        mutableEvents.emit(UiEvent.Message("Budgets saved"))
        } finally { mutableBusy.value = false }
        }
    }
    /** Rewrites every budget for the new period in one transaction; unsaved edits must be saved or discarded first. */
    /** Saves [shown], the plan the sheet rendered, so what was reviewed is what is stored. */
    fun changePeriod(request: PeriodRequest, shown: PeriodPlan? = null): Job {
        if (mutableBusy.value) return work {}
        mutableBusy.value = true
        return work {
        try {
        require(!hasDrafts) { "Save or discard budget changes first." }
        val plan = shown?.takeIf { it.request == request } ?: loadPlanInputs().periodPlan(request)
        ledger.saveBudgetPlan(plan.config, plan.budgets, plan.groups, plan.rollovers)
        val savedGroups = ledger.observeBudgetGroups().first()
        discardDrafts()
        loadGroups(savedGroups)
        periodRequest.value = null
        mutableEvents.emit(UiEvent.Message("Budget period changed"))
        } finally { mutableBusy.value = false }
        }
    }
}

private fun BudgetGroup.toDraft() = BudgetGroupDraft(id, name,
    fixedLimitMinor?.let(::amountText) ?: incomeBasisPoints?.let { b -> "${b / 100}.${(b % 100).toString().padStart(2, '0')}" }.orEmpty(),
    incomeBasisPoints != null, categoryIds, rollover.policy)

/** True when no budget would change by freezing at [start]: each one resets or is already frozen there. */
internal fun budgetsFrozenAt(start: LocalDate, config: FinancialConfiguration, categories: List<Category>, groups: List<BudgetGroup>) =
    (listOf(config.capRollover) + categories.map { it.rollover } + groups.map { it.rollover })
        .all { it.policy == RolloverPolicy.RESET || it.start == start }

internal data class BudgetSavePlan(val config: FinancialConfiguration, val groups: List<BudgetGroup>, val rollovers: Map<Long, Rollover>)

/** Decides what carry-over to freeze for each budget whose limit or policy changed (docs/adr/0012-budget-carry-over-is-derived-and-frozen-on-change.md). */
internal fun planBudgetSave(
    oldConfig: FinancialConfiguration, oldCategories: List<Category>, oldGroups: List<BudgetGroup>, oldProgress: BudgetProgress,
    monthly: Long?, plannedIncome: Long?, budgets: Map<Long, Long?>, groups: List<BudgetGroup>,
    capPolicy: RolloverPolicy?, categoryPolicies: Map<Long, RolloverPolicy>,
): BudgetSavePlan {
    val currentStart = oldProgress.period.start
    val config = FinancialConfiguration(monthly, plannedIncome, oldConfig.period,
        oldConfig.capRollover.afterSave(capPolicy ?: oldConfig.capRollover.policy, monthly != oldConfig.monthlyCapMinor,
            oldProgress.cap?.carryMinor ?: 0L, currentStart))
    val rollovers = buildMap {
        oldCategories.filter { it.type == TransactionType.EXPENSE && it.parentId == null }.forEach { c ->
            val newLimit = if (c.id in budgets) budgets[c.id] else c.budgetMinor
            if (newLimit == null) return@forEach
            val r = c.rollover.afterSave(categoryPolicies[c.id] ?: c.rollover.policy, newLimit != c.budgetMinor,
                oldProgress.categories[c.id]?.carryMinor ?: 0L, currentStart)
            if (r != c.rollover) put(c.id, r)
        }
    }
    val newGroups = groups.map { g ->
        val old = oldGroups.firstOrNull { it.id == g.id && g.id > 0 }
        val changed = old == null || old.categoryIds != g.categoryIds || old.limit(oldConfig.plannedIncomeMinor) != g.limit(plannedIncome)
        g.copy(rollover = (old?.rollover ?: Rollover()).afterSave(g.rollover.policy, changed, oldProgress.groups[g.id]?.carryMinor ?: 0L, currentStart))
    }
    return BudgetSavePlan(config, newGroups, rollovers)
}

data class PeriodPlanRow(val name: String, val oldLimitMinor: Long, val newLimitMinor: Long, val carryMinor: Long)
/** [request] is the sheet selection this plan answers, so a stale preview can't be confirmed. */
data class PeriodPlan(val config: FinancialConfiguration, val budgets: Map<Long, Long?>, val groups: List<BudgetGroup>,
                      val rollovers: Map<Long, Rollover>, val current: PayPeriod, val rows: List<PeriodPlanRow>,
                      val request: PeriodRequest? = null)

/** Moves every budget to [newPeriod], optionally converting limits so the yearly amount stays the same; carry-over restarts from the new period. */
internal fun planPeriodChange(
    config: FinancialConfiguration, categories: List<Category>, groups: List<BudgetGroup>, progressAt: (carryCutoff: LocalDate) -> BudgetProgress,
    oldSchedule: PaySchedule, newPeriod: BudgetPeriod, newPaySchedule: PaySchedule?, today: LocalDate,
    convert: Boolean, startFresh: Boolean,
): PeriodPlan {
    val newSchedule = newPeriod.schedule(newPaySchedule)
    val current = newSchedule.periodOn(today)
    val start = current.start
    val oldProgress = progressAt(start)
    val from = oldSchedule.periodsInFourYears()
    val to = newSchedule.periodsInFourYears()
    fun conv(x: Long) = if (convert) convertLimit(x, from, to) else x

    val budgeted = categories.filter { it.type == TransactionType.EXPENSE && it.parentId == null && it.budgetMinor != null }
    val budgets = budgeted.associate { it.id to conv(it.budgetMinor!!) }
    val rollovers = budgeted.associate { c ->
        c.id to c.rollover.afterSave(c.rollover.policy, true, oldProgress.categories[c.id]?.carryMinor ?: 0L, start, startFresh)
    }
    val plannedIncome = config.plannedIncomeMinor?.let(::conv)
    val newGroups = groups.map { g ->
        g.copy(fixedLimitMinor = g.fixedLimitMinor?.let(::conv),
            rollover = g.rollover.afterSave(g.rollover.policy, true, oldProgress.groups[g.id]?.carryMinor ?: 0L, start, startFresh))
    }
    val groupLimits = newGroups.map { it.limit(plannedIncome) ?: 0L }
    val grouped = newGroups.flatMap { it.categoryIds }.toSet()
    val allocated = budgets.filterKeys { it !in grouped }.values.sum() + groupLimits.sum()
    // Rounding each limit separately can push the sum a few centavos past the converted cap.
    val cap = config.monthlyCapMinor?.let { maxOf(conv(it), allocated) }
    val newConfig = FinancialConfiguration(cap, plannedIncome, newPeriod,
        config.capRollover.afterSave(config.capRollover.policy, true, oldProgress.cap?.carryMinor ?: 0L, start, startFresh))

    val rows = buildList {
        if (cap != null) add(PeriodPlanRow("Overall cap", config.monthlyCapMinor ?: 0L, cap, newConfig.capRollover.startCarryMinor))
        if (plannedIncome != null) add(PeriodPlanRow("Planned income", config.plannedIncomeMinor ?: 0L, plannedIncome, 0L))
        budgeted.forEach { c -> add(PeriodPlanRow(c.name, c.budgetMinor!!, budgets.getValue(c.id), rollovers.getValue(c.id).startCarryMinor)) }
        groups.zip(newGroups).forEachIndexed { n, (old, g) ->
            add(PeriodPlanRow(g.name, old.limit(config.plannedIncomeMinor) ?: 0L, groupLimits[n], g.rollover.startCarryMinor))
        }
    }
    return PeriodPlan(newConfig, budgets, newGroups, rollovers, current, rows)
}

internal fun String.toBasisPoints(): Int {
    val parts = trim().replace(',', '.').split('.')
    require(parts.size <= 2 && parts[0].isNotEmpty() && parts[0].all(Char::isDigit) && (parts.getOrNull(1)?.length ?: 0) <= 2 && parts.getOrNull(1).orEmpty().all(Char::isDigit)) { "Enter a percentage with up to two decimal places." }
    val whole = parts[0].toIntOrNull()
    require(whole != null && whole in 0..100) { "Enter a percentage from 0.01% to 100%." }
    val fraction = parts.getOrNull(1).orEmpty().padEnd(2, '0').ifEmpty { "00" }.toInt()
    val points = whole * 100 + fraction
    require(points in 1..10_000) { "Enter a percentage from 0.01% to 100%." }
    return points
}
/**
 * Transactions list filters. Choices within one dimension match any; dimensions combine with AND; empty means unfiltered.
 * [sourceApps] uses null for entries without a source app. [dates] are inclusive calendar days in the device time zone.
 */
data class TransactionFilters(
    val needsReview: Boolean = false, val types: Set<TransactionType> = emptySet(),
    val accountIds: Set<Long> = emptySet(), val categories: Set<String> = emptySet(),
    val sourceApps: Set<String?> = emptySet(), val dates: ClosedRange<LocalDate>? = null,
    /** Hides income categorized as interest or cashback; pending rows stay visible while [needsReview] is on. */
    val hideRewards: Boolean = false,
    /** Key of the date preset the user picked, so a saved view keeps that choice; null for custom ranges and links. */
    val datePreset: String? = null,
    val tagIds: Set<Long> = emptySet(),
) {
    /** Counts the date, account, category, tag and source-app filter dimensions. */
    val searchCount get() = listOf(accountIds.isNotEmpty(), categories.isNotEmpty(), sourceApps.isNotEmpty(), dates != null, tagIds.isNotEmpty()).count { it }
    fun clearSearch() = copy(accountIds = emptySet(), categories = emptySet(), sourceApps = emptySet(), dates = null, datePreset = null, tagIds = emptySet())
    /** [tags] are the tag IDs on [t]. */
    fun matches(t: Transaction, zone: TimeZone, tags: Set<Long> = emptySet()) =
        (tagIds.isEmpty() || tags.any { it in tagIds }) &&
        (!needsReview || t.status != TransactionStatus.CONFIRMED) && (types.isEmpty() || t.type in types) &&
            (!hideRewards || needsReview || !t.isReward()) &&
            (accountIds.isEmpty() || t.accountId in accountIds || t.toAccountId in accountIds) &&
            (categories.isEmpty() || t.category in categories) && (sourceApps.isEmpty() || t.sourceApp in sourceApps) &&
            (dates == null || t.occurredAt.toLocalDateTime(zone).date in dates)
}
private val REWARD_CATEGORIES = listOf(INTEREST_CATEGORY, CASHBACK_CATEGORY)
private fun Transaction.isReward() = type == TransactionType.INCOME && category.trim().let { c -> REWARD_CATEGORIES.any { it.equals(c, ignoreCase = true) } }
/** Shares ledger search semantics with bill and debt payment pickers. */
internal fun transactionSearch(query: String, names: Map<Long, String>, labels: Map<String, String> = emptyMap()): (Transaction) -> Boolean {
    val needle = query.trim()
    if (needle.isEmpty()) return { true }
    // Accept displayed money and plain amounts; parse once per row currency, keeping minor units exact.
    val amountNeedle = needle.filterNot { it in "₱,+-−" || it.isWhitespace() }
    val exactCents = '.' in amountNeedle
    val amounts = HashMap<String, Pair<Long, Long>?>()
    fun amountFor(currency: String) = amounts.getOrPut(currency) {
        val text = if (amountNeedle.startsWith(currency, ignoreCase = true)) amountNeedle.drop(currency.length) else amountNeedle
        val minor = parseAmountMinor(text, currency) ?: 0L.takeIf { text.isNotEmpty() && text.all { it == '0' } }
        minor?.let { it to Currencies.factor(currency) }
    }
    return { t ->
        amountFor(t.currency)?.let { (amount, factor) -> if (exactCents) t.amountMinor == amount else t.amountMinor / factor == amount / factor } == true ||
            listOfNotNull(t.title, t.category, names[t.accountId], t.toAccountId?.let(names::get),
                t.sourceApp, t.sourceApp?.let(labels::get)).plus(t.identifiers.orEmpty().map { it.value })
                .any { it.contains(needle, ignoreCase = true) }
    }
}

/** Filter options come from every row, so narrowing one dimension never hides another's choices. */
data class TransactionsState(val rows: List<Transaction> = emptyList(), val filters: TransactionFilters = TransactionFilters(),
    val accountNames: Map<Long, String> = emptyMap(), val query: String = "", val accountIcons: Map<Long, String> = emptyMap(),
    val accountOptions: List<Long> = emptyList(), val categoryOptions: List<String> = emptyList(), val appOptions: List<String?> = emptyList(),
    val duplicateIds: Set<Long> = emptySet(), val accountIssueIds: Set<Long> = emptySet(),
    /** Accounts offered to each draft that has none, keyed by its row ID. */
    val accountSuggestions: Map<Long, List<Long>> = emptyMap(),
    /** Every tag by ID, so a tag with no transactions can still be chosen. */
    val tagNames: Map<Long, String> = emptyMap(), val rowTags: Map<Long, Set<Long>> = emptyMap(),
    /** No stored row or draft waits for review, whatever the filters hide. False until the ledger has loaded. */
    val nothingToReview: Boolean = false) {
    /** Tag IDs ordered by name. */
    val tagOptions get() = tagNames.keys.toList()
}
/** Whether the review queue can say every ping is checked: nothing waits, and no other filter or search explains the empty list. */
internal fun TransactionsState.everyPingChecked(failed: Boolean) = !failed && nothingToReview && rows.isEmpty() && query.isBlank() &&
    filters.copy(hideRewards = false) == TransactionFilters(needsReview = true)

/** How long a confirmed row stays in the queue and on Home's slip, so its tick is seen. */
internal val STAMP_HOLD = 450.milliseconds

class TransactionsModel(private val repository: TransactionRepository, private val ledger: LedgerRepository,
                        private val bills: BillRepository? = null, initialFilters: TransactionFilters = TransactionFilters(),
                        private val debts: DebtRepository? = null, private val zone: TimeZone = TimeZone.currentSystemDefault(),
                        private val preferences: AppPreferences? = null,
                        computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
                        private val planner: PlannerRepository? = null,
                        savedState: SavedStateHandle? = null) : ScreenModel() {
    init {
        // Left by the old exception filters and inline form; it can hold a typed amount that nothing reads now.
        savedState?.remove<Any>("review-filter")
        savedState?.remove<Any>("review-correction")
    }
    val bulkCategories = ledger.observeCategories().guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val bulkAccounts = ledger.observeAccounts().map { it.filterNot { account -> account.archived } }.guarded()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val bulkBills = (bills?.observeBills() ?: flowOf(emptyList())).guarded()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val storedRows = repository.observeAll()
    val missionRows = repository.observePersonalSpending(debts, storedRows).flowOn(computeDispatcher).guarded()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val bulkMissions: StateFlow<List<TodoProgress>> = (planner?.let { repo ->
        val links = combine(repository.observeMissionExclusions(), repository.observePurchaseAnchors(), ::Pair)
        combine(repo.observeTodos(), missionRows, ledger.observeCategories(), localToday { zone }.distinctUntilChanged(), links) { todos, rows, categories, today, (exclusions, purchases) ->
            todos.filterNot { it.endedBy(today) }.map { todoProgress(it, rows, categories, today, zone, purchases, exclusions) }
                .sortedWith(compareBy<TodoProgress> { it.todo.period }.thenBy { it.todo.title.lowercase() })
        }
    } ?: flowOf(emptyList())).flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val bulkPayments = (bills?.observePayments() ?: flowOf(emptyList())).guarded()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val sessionSearches = MutableStateFlow<List<String>>(emptyList())
    val recentSearches = preferences?.recentSearches?.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()) ?: sessionSearches
    fun rememberSearch(value: String) = work {
        val term = value.trim()
        if (term.isNotEmpty()) {
            if (preferences != null) preferences.rememberSearch(term)
            else sessionSearches.value = (listOf(term) + sessionSearches.value.filterNot { it.equals(term, ignoreCase = true) }).take(10)
        }
    }
    fun clearRecentSearch(value: String? = null) = work {
        if (preferences != null) preferences.clearRecentSearch(value)
        else sessionSearches.value = if (value == null) emptyList() else sessionSearches.value - value
    }
    private val sessionViews = MutableStateFlow<List<SavedLedgerView>>(emptyList())
    val savedViews = preferences?.savedLedgerViews?.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList()) ?: sessionViews
    private fun today() = Clock.System.now().toLocalDateTime(zone).date
    fun saveView(name: String) = work {
        val s = state.value
        require(s.filters.copy(hideRewards = false) != TransactionFilters() || s.query.isNotBlank()) { "Set a filter or search before saving a view." }
        val view = s.filters.toSavedView("${Clock.System.now().toEpochMilliseconds()}-${kotlin.random.Random.nextLong().toULong()}",
            name.trim(), s.query, today())
        if (preferences != null) preferences.saveLedgerView(view) else sessionViews.value = sessionViews.value.withSavedView(view)
        mutableEvents.emit(UiEvent.Message("View saved"))
    }
    fun renameView(id: String, name: String) = work {
        if (preferences != null) preferences.renameLedgerView(id, name) else sessionViews.value = sessionViews.value.withRenamedView(id, name)
    }
    fun deleteView(id: String) = work {
        if (preferences != null) preferences.deleteLedgerView(id) else sessionViews.value = sessionViews.value.filterNot { it.id == id }
    }
    /** Restores the view's filters and search exactly as saved; choices that no longer match anything are reported, never dropped. */
    fun openView(view: SavedLedgerView): Boolean {
        val restored = try { view.toFilters(today(), state.value.filters.hideRewards) } catch (e: IllegalArgumentException) {
            work { mutableEvents.emit(UiEvent.Message(e.message ?: "This view can't be opened.", unchanged = true)) }
            return false
        }
        val unmatched = view.unmatchedChoices(state.value)
        filter(restored)
        search(view.query)
        if (unmatched > 0) work {
            mutableEvents.emit(UiEvent.Message("“${view.name}” opened. ${if (unmatched == 1) "1 saved choice matches" else "$unmatched saved choices match"} no transactions.", unchanged = true))
        }
        return true
    }
    private val filters = MutableStateFlow(initialFilters)
    // Hide interest & cashback outlives the screen; the other filters reset with it.
    private val sessionHideRewards = MutableStateFlow(initialFilters.hideRewards)
    private val hideRewards = preferences?.hideRewards ?: sessionHideRewards
    private val query = MutableStateFlow("")
    private val appLabels = MutableStateFlow(emptyMap<String, String>())
    // These choices depend on the ledger and app names, not the query or active filters.
    // Starts empty so the catalog never waits on tags; failures surface through the guarded state below.
    private val tagging = combine(repository.observeTags(), repository.observeTransactionTags(), ::Pair)
        .onStart { emit(emptyList<Tag>() to emptyMap()) }.distinctUntilChanged()
    private val catalog = combine(storedRows, ledger.observeAccounts(), appLabels, ledger.observeDrafts(), tagging) { stored, accounts, labels, drafts, (tags, rowTags) ->
        val rows = (stored + drafts.map { it.reviewRow() }).sortedWith(compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.id })
        val names = accounts.associate { it.id to it.name }
        val waiting = drafts.filter { draft -> accounts.none { it.id == draft.accountId && !it.archived } }
        // Grouped once, so each waiting draft looks up its own history instead of reading the whole ledger.
        val past = if (waiting.isEmpty()) emptyMap() else stored.filter { it.status == TransactionStatus.CONFIRMED }
            .groupBy { it.sourceApp to it.title.trim().lowercase() }
        TransactionsState(rows = rows, accountNames = names, accountIcons = accountIcons(accounts),
            nothingToReview = rows.all { it.status == TransactionStatus.CONFIRMED },
            duplicateIds = reviewDuplicateIds(rows),
            accountSuggestions = waiting.associate {
                -it.id to draftAccountSuggestions(it, accounts, past[it.sourceApp to it.title.trim().lowercase()].orEmpty())
            },
            accountIssueIds = rows.filter { row -> row.id < 0 || row.status != TransactionStatus.CONFIRMED &&
                accounts.none { it.id == row.accountId && !it.archived } }.map { it.id }.toSet(),
            accountOptions = rows.flatMap { listOfNotNull(it.accountId, it.toAccountId) }.distinct().sortedBy { names[it]?.lowercase() },
            categoryOptions = rows.map { it.category }.distinct().sortedBy { it.lowercase() },
            appOptions = rows.map { it.sourceApp }.distinct().sortedWith(compareBy(nullsLast()) { app -> app?.let { labels[it] ?: it }?.lowercase() }),
            tagNames = tags.associate { it.id to it.name }, rowTags = rowTags) to labels
    }
    private val stamping = MutableStateFlow(emptySet<Long>())
    val state = combine(catalog, filters, query, hideRewards, stamping) { (all, labels), chosen, q, hide, held ->
        val f = chosen.copy(hideRewards = hide)
        val matches = transactionSearch(q, all.accountNames, labels)
        all.copy(rows = all.rows.filter { (it.id > 0 || f.needsReview) && matches(it) &&
            (if (it.id in held) f.copy(needsReview = false) else f).matches(it, zone, all.rowTags[it.id].orEmpty()) },
            filters = f, query = q)
    }.flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TransactionsState())
    fun search(value: String) { query.value = value }
    /** Lets search match a source app by the name the user sees. */
    fun appLabels(value: Map<String, String>) { appLabels.value = value }
    fun filter(value: TransactionFilters) {
        filters.value = value
        if (preferences != null) work { preferences.setHideRewards(value.hideRewards) } else sessionHideRewards.value = value.hideRewards
    }
    /**
     * Saves one choice made on a row in review at once and offers Undo. It never confirms: a stored row stays in
     * review and a captured draft becomes a review row. Ignored while another change is saving.
     * [moved] gets the ID the row has now, then the one it had: a draft changes ID when saved, and Undo changes it back.
     * [showText] false leaves only Undo in the top bar, for a caller whose Confirm button the message would cover.
     */
    internal fun correct(row: Transaction, accountId: Long? = null, categoryId: Long? = null, showText: Boolean = true,
                         moved: (now: Long, before: Long) -> Unit = { _, _ -> }): Job {
        if (!mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val gone = getString(Res.string.review_row_gone)
            val changedElsewhere = getString(Res.string.review_row_changed)
            val openInstead = getString(Res.string.review_row_open)
            val chooseAccount = getString(Res.string.review_choose_active_account)
            val chooseCategory = getString(Res.string.review_choose_category_for_type)
            val duplicate = getString(Res.string.review_matches_capture)
            val undoGone = getString(Res.string.undo_gone)
            var savedId = row.id
            val undo = repository.atomically<(suspend () -> Unit)?> {
                val drafts = ledger.observeDrafts().first()
                val all = repository.observeAll().first() + drafts.map { it.reviewRow() }
                val original = requireNotNull(all.find { it.id == row.id }) { gone }
                require(original == row) { changedElsewhere }
                require(original.inlineEligible(reviewDuplicateIds(all))) { openInstead }
                val account = requireNotNull(ledger.observeAccounts().first().find {
                    it.id == (accountId ?: original.accountId) && (!it.archived || it.id == original.accountId)
                }) { chooseAccount }
                val wanted = categoryId ?: original.categoryId
                val category = requireNotNull(ledger.observeCategories().first().find {
                    it.type == original.type && (!it.archived || it.id == original.categoryId) &&
                        if (wanted != null) it.id == wanted else it.name == original.category
                }) { chooseCategory }
                val changed = original.copy(id = original.id.takeIf { it > 0 } ?: 0, accountId = account.id,
                    categoryId = category.id, category = category.name)
                if (changed == original) return@atomically null
                require(all.none { it.id != original.id && changed.hasDuplicateReference(it) }) { duplicate }
                val draft = drafts.find { -it.id == original.id }
                val inserted = repository.upsert(changed)
                val id = if (draft == null) original.id else inserted
                savedId = id
                draft?.let { ledger.deleteDraft(it.id) }
                val saved = repository.byId(id)
                suspend {
                    repository.atomically {
                        // Every save bumps the revision, so undoing a later action must not strand this one.
                        require(repository.byId(id)?.copy(revision = 0) == saved?.copy(revision = 0)) { undoGone }
                        if (draft == null) repository.restoreReview(original)
                        else { repository.delete(id); ledger.restoreDraft(draft) }
                    }
                }
            } ?: return@work
            moved(savedId, row.id)
            preferences.rememberCategory(categoryId)
            val fromDraft = row.id < 0
            mutableEvents.emit(UiEvent.Message(getString(if (fromDraft) Res.string.review_saved_ready else Res.string.review_saved),
                onUndo = { undo(); moved(row.id, savedId) }, retryUndo = true, showText = fromDraft && showText))
        }.releasingBatch()
    }
    /**
     * Keeps the rows [confirm] acts on listed long enough to show their tick. Their status still comes from storage, so a
     * refused confirm shows none, and neither the save nor its Undo waits.
     */
    internal fun stamp(ids: Set<Long>, confirm: () -> Job): Job {
        // A row in "Needs an answer" would jump to the other group on its way out.
        val held = ids - state.value.accountIssueIds - state.value.duplicateIds
        stamping.update { it + held }
        val save = confirm()
        work { try { save.join(); delay(STAMP_HOLD) } finally { stamping.update { it - held } } }
        return save
    }
    fun confirm(t: Transaction) = stamp(setOf(t.id)) { confirmNow(t) }
    private fun confirmNow(t: Transaction) = work {
        val previous = repository.atomically {
            val current = requireNotNull(repository.byId(t.id)) { "This transaction no longer exists." }
            val all = repository.observeAll().first() + ledger.observeDrafts().first().map { it.reviewRow() }
            if (current.id in reviewDuplicateIds(all)) null
            else current.also { repository.upsert(it.copy(status = TransactionStatus.CONFIRMED)) }
        }
        if (previous == null) mutableEvents.emit(UiEvent.Navigate("edit/${t.id}")) else {
            if (previous.status == TransactionStatus.NEEDS_REVIEW) recordConfirmation(previous.sourceApp, previous.type)
            mutableEvents.emit(UiEvent.Message("Transaction confirmed", undo = previous))
        }
    }
    fun delete(t: Transaction) = deleting {
        if (t.id < 0) {
            // Without a dialog in between, a second tap can arrive after the row is gone.
            val draft = ledger.observeDrafts().first().find { it.id == -t.id } ?: return@deleting
            ledger.deleteDraft(draft.id)
            recordDiscard(draft.sourceApp, draft.type)
            mutableEvents.emit(UiEvent.Message(getPluralString(Res.plurals.review_drafts_discarded, 1, 1), onUndo = { ledger.restoreDraft(draft) }, retryUndo = true))
            return@deleting
        }
        if (repository.byId(t.id) == null) return@deleting
        if (repository.splitGroup(t.id).size > 1) {
            // Deleting one line deletes the whole purchase, so Undo must bring the whole purchase back.
            val undo = repository.atomically { repository.deleteRecoverably(listOf(t)) }
            if (t.status == TransactionStatus.NEEDS_REVIEW) recordDiscard(t.sourceApp, t.type)
            mutableEvents.emit(UiEvent.Message("Split purchase deleted", onUndo = undo, retryUndo = true))
            return@deleting
        }
        val restoreLinks = transactionLinkRestorer(repository, bills, debts, t.id)
        repository.delete(t.id)
        if (t.status == TransactionStatus.NEEDS_REVIEW) recordDiscard(t.sourceApp, t.type)
        mutableEvents.emit(UiEvent.Message("Transaction deleted", undo = t, onUndo = restoreLinks))
    }
    private val mutableBatchBusy = MutableStateFlow(false)
    /** True while a bulk confirm or delete runs, so the screen can disable its actions and a second tap can't start a duplicate. */
    val batchBusy = mutableBatchBusy.asStateFlow()
    /**
     * Confirms the review rows among [rows] in one unit, leaving other statuses unchanged: either every row is
     * confirmed or none is. [onDone] runs only after the commit, so the caller keeps its selection when this fails.
     * A failure emits an error message and nothing else; cancellation is rethrown. Ignored while a batch is running.
     */
    fun confirmAll(rows: List<Transaction>, onDone: () -> Unit = {}): kotlinx.coroutines.Job {
        val pending = rows.filter { it.status == TransactionStatus.NEEDS_REVIEW }
        if (pending.isEmpty() || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return stamp(pending.map { it.id }.toSet()) { confirmBatch(rows, onDone) }
    }
    private fun confirmBatch(rows: List<Transaction>, onDone: () -> Unit) = work {
        val confirmed = repository.atomically {
            val current = rows.distinctBy { it.id }.map { requireNotNull(repository.byId(it.id)) { "A selected transaction no longer exists. Select again." } }
            val review = current.filter { it.status == TransactionStatus.NEEDS_REVIEW }
            require(review.all { it == rows.find { selected -> selected.id == it.id } }) { "The selection changed. Review the summary and try again." }
            val all = repository.observeAll().first() + ledger.observeDrafts().first().map { it.reviewRow() }
            require(review.all { duplicateGroup(it, all).size == 1 && repository.duplicateGroupOf(it.id).size == 1 }) { "Review duplicates one by one before confirming." }
            review.forEach { repository.upsert(it.copy(status = TransactionStatus.CONFIRMED)) }
            review
        }
        recordConfirmations(confirmed.map { it.sourceApp to it.type })
        onDone()
        mutableEvents.emit(UiEvent.Message("${confirmed.size} transactions confirmed"))
        }.releasingBatch()
    /**
     * Deletes [rows] in one unit and offers temporary undo. [onDone] runs only after the commit.
     */
    fun deleteAll(rows: List<Transaction>, onDone: () -> Unit = {}): kotlinx.coroutines.Job {
        if (rows.isEmpty()) return work {}
        return deleteBatch(repository, mutableBatchBusy, onDone) { rows }
    }
    /** Changes only matching rows; reload inside the transaction to preserve edits made since selection. */
    fun changeCategory(rows: List<Transaction>, categoryId: Long, onDone: () -> Unit = {}): kotlinx.coroutines.Job {
        if (rows.isEmpty() || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val changed = repository.atomically {
                val category = ledger.observeCategories().first().find { it.id == categoryId && !it.archived && it.type != TransactionType.TRANSFER }
                requireNotNull(category) { "This category is no longer available. Choose another category." }
                val current = rows.distinctBy { it.id }.map { requireNotNull(repository.byId(it.id)) { "A selected transaction no longer exists. Select again." } }
                val matching = current.filter { it.type == category.type }
                require(matching.isNotEmpty()) { "Select transactions matching this category's type." }
                // Rows already in the category are skipped so they don't queue needless sync writes.
                matching.filter { it.categoryId != category.id || it.category != category.name }
                    .onEach { repository.upsert(it.copy(category = category.name, categoryId = category.id)) }.size
            }
            preferences.rememberCategory(categoryId)
            onDone()
            mutableEvents.emit(UiEvent.Message(if (changed == 0) "Selected transactions already use this category"
                else "Category updated for $changed transaction${if (changed == 1) "" else "s"}", unchanged = changed == 0))
        }.releasingBatch()
    }
    fun addToMission(rows: List<Transaction>, todoId: Long, onDone: () -> Unit = {}): Job {
        if (rows.isEmpty() || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val (todo, added, skipped) = repository.atomically {
                val todo = requireNotNull(planner?.todo(todoId)) { "This mission no longer exists." }
                val today = Clock.System.now().toLocalDateTime(zone).date
                require(!todo.endedBy(today)) { "This mission has ended. Choose another mission." }
                val current = rows.distinctBy { it.id }.map { requireNotNull(repository.byId(it.id)) { "A selected transaction no longer exists. Select again." } }
                val adjusted = repository.observePersonalSpending(debts).first()
                val progress = todoProgress(todo, adjusted, ledger.observeCategories().first(), today, zone,
                    repository.observePurchaseAnchors().first(), repository.observeMissionExclusions().first())
                val eligible = progress.attachable(current, adjusted, zone)
                require(eligible.isNotEmpty()) { "None of the selected transactions can be added to this mission." }
                eligible.forEach { repository.upsert(it.copy(todoId = todo.id)) }
                Triple(todo, eligible, current.size - eligible.size)
            }
            onDone()
            val text = "Added ${added.size} transaction${if (added.size == 1) "" else "s"} to ${todo.title}" +
                if (skipped > 0) " · $skipped unchanged" else ""
            mutableEvents.emit(UiEvent.Message(text, showText = true, onUndo = {
                repository.atomically {
                    added.forEach { previous -> repository.byId(previous.id)?.takeIf { it.todoId == todo.id }?.let {
                        repository.upsert(it.copy(todoId = null))
                    } }
                }
            }))
        }.releasingBatch()
    }

    fun removeFromMission(rows: List<Transaction>, onDone: () -> Unit = {}): Job {
        if (rows.isEmpty() || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val tagged = repository.atomically {
                val current = rows.distinctBy { it.id }.map { requireNotNull(repository.byId(it.id)) { "A selected transaction no longer exists. Select again." } }
                val tagged = current.filter { it.todoId != null }
                require(tagged.isNotEmpty()) { "None of the selected transactions are in a mission." }
                tagged.forEach { repository.upsert(it.copy(todoId = null)) }
                tagged
            }
            onDone()
            mutableEvents.emit(UiEvent.Message(if (tagged.size == 1) "Transaction removed from its mission"
                else "${tagged.size} transactions removed from their missions", onUndo = {
                repository.atomically {
                    tagged.forEach { previous -> repository.byId(previous.id)?.takeIf { it.todoId == null }?.let {
                        repository.upsert(it.copy(todoId = previous.todoId))
                    } }
                }
            }))
        }.releasingBatch()
    }

    /**
     * Adds ([attach]) or removes the tag named [name] on every selected transaction in one commit. Adding an unknown name creates
     * the tag. Only tag links change: amounts, categories, review status and mission links stay as they are. Undo reverts the links.
     */
    fun changeTag(rows: List<Transaction>, name: String, attach: Boolean, onDone: () -> Unit = {}): Job {
        if (rows.isEmpty() || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val ids = rows.map { it.id }.filter { it > 0 }.distinct()
            val (tag, changed) = repository.atomically {
                val clean = validTagName(name)
                val existing = repository.observeTags().first().find { tagKey(it.name) == tagKey(clean) }
                val tagId = existing?.id ?: if (attach) repository.createTag(clean) else throw IllegalArgumentException("This tag no longer exists.")
                val before = repository.observeTransactionTags().first()
                Tag(tagId, existing?.name ?: clean) to ids.filter { (tagId in before[it].orEmpty()) != attach }
                    .also { repository.changeTag(ids, tagId, attach) }
            }
            onDone()
            val count = "${changed.size} transaction${if (changed.size == 1) "" else "s"}"
            val text = when {
                changed.isEmpty() -> if (attach) "Selected transactions already have “${tag.name}”" else "Selected transactions don't have “${tag.name}”"
                attach -> "Tagged $count “${tag.name}”"
                else -> "Removed “${tag.name}” from $count"
            }
            mutableEvents.emit(UiEvent.Message(text, showText = true, unchanged = changed.isEmpty(), onUndo = if (changed.isEmpty()) null else ({
                // Rows or the tag deleted since stay deleted; Undo reverts the rest.
                repository.atomically {
                    if (repository.observeTags().first().any { it.id == tag.id })
                        repository.changeTag(changed.filter { repository.byId(it) != null }, tag.id, !attach)
                }
            })))
        }.releasingBatch()
    }

    fun changeAccount(rows: List<Transaction>, accountId: Long, onDone: () -> Unit = {}): kotlinx.coroutines.Job {
        if (rows.isEmpty() || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val changed = repository.atomically {
                require(ledger.observeAccounts().first().any { it.id == accountId && !it.archived }) { "Choose an active account." }
                val current = rows.distinctBy { it.id }.map { requireNotNull(repository.byId(it.id)) { "A selected transaction no longer exists. Select again." } }
                val compatible = current.filter { it.status == TransactionStatus.NEEDS_REVIEW && it.type != TransactionType.TRANSFER }
                require(compatible.isNotEmpty()) { "Select income or expense transactions still in review. Transfers must be assigned individually." }
                compatible.forEach { repository.upsert(it.copy(accountId = accountId)) }
                compatible.size
            }
            onDone()
            mutableEvents.emit(UiEvent.Message("Account assigned to $changed transactions; review status unchanged"))
        }.releasingBatch()
    }

    fun assignBill(rows: List<Transaction>, billId: Long, due: LocalDate, onDone: () -> Unit = {}): kotlinx.coroutines.Job {
        if (rows.size != 1 || !mutableBatchBusy.compareAndSet(false, true)) return work {}
        return work {
            val current = repository.atomically {
                val transaction = requireNotNull(repository.byId(rows.single().id)) { "Transaction no longer exists." }
                require(transaction.status == TransactionStatus.NEEDS_REVIEW && transaction.type == TransactionType.EXPENSE) { "Select one expense that is still in review." }
                require(duplicateGroup(transaction, repository.observeAll().first()).size == 1 && repository.duplicateGroupOf(transaction.id).size == 1) { "Review duplicates one by one before assigning a bill." }
                val repo = requireNotNull(bills) { "Bill assignment is unavailable." }
                val bill = requireNotNull(repo.observeBills().first().find { it.id == billId && it.status == TransactionStatus.CONFIRMED }) { "Bill is no longer available." }
                require(bill.nextDue == due) { "This bill's due date changed. Choose the bill again." }
                require(paymentCandidates(bill, due, listOf(transaction), repo.observePayments().first(), zone).isNotEmpty()) { "This transaction no longer matches that bill." }
                check(repo.settle(bill.id, due, transaction.id) > 0) { "This bill is no longer due on that date." }
                repository.upsert(transaction.copy(status = TransactionStatus.CONFIRMED))
                transaction
            }
            recordConfirmation(current.sourceApp, current.type)
            onDone()
            mutableEvents.emit(UiEvent.Message("Bill assigned and transaction confirmed"))
        }.releasingBatch()
    }

    /** Clears [batchBusy] only once the job completes, so [work]'s failure message is emitted before the batch reads as idle. */
    private fun kotlinx.coroutines.Job.releasingBatch() = apply { invokeOnCompletion { mutableBatchBusy.value = false } }
}

/** The fee-field hint for [currency]; peso and other two-decimal currencies keep the familiar wording. */
internal fun decimalLimit(currency: String) = when (val d = Currencies.digits(currency)) {
    0 -> "Use a whole number."
    2 -> "Use at most two decimal places."
    else -> "Use at most $d decimal places."
}
internal fun amountProblem(currency: String) = when (val d = Currencies.digits(currency)) {
    0 -> "Enter an amount above zero, as a whole number."
    2 -> "Enter an amount above zero, with at most two decimal places."
    else -> "Enter an amount above zero, with at most $d decimal places."
}

data class EditorState(
    val original: Transaction? = null, val title: String = "", val amount: String = "",
    val category: String = "Other", val type: TransactionType = TransactionType.EXPENSE,
    val error: String? = null, val ready: Boolean = false, val saving: Boolean = false,
    val titleError: String? = null, val amountError: String? = null,
    val dateError: String? = null, val timeError: String? = null,
    val sourceText: String? = null, val sourceApp: String? = null, val captureId: Long? = null,
    val identifiers: List<NotificationIdentifier>? = null,
    val date: String = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString(),
    val time: String = "00:00",
    /** When a new entry's editor opened; null when editing or reviewing an existing one. */
    val opened: Instant? = null,
    val accountId: Long? = null, val toAccountId: Long? = null, val categoryId: Long? = null,
    val accounts: List<Account> = emptyList(), val categories: List<Category> = emptyList(), val apps: List<AllowedApp> = emptyList(),
    val fromDraft: Boolean = false, val accountError: String? = null, val toAccountError: String? = null,
    val fee: String = "", val feeError: String? = null,
    /** Keeps a copied fee editable even while its field is cleared or contains a partial amount. */
    val duplicateFeeAccountId: Long? = null,
    /** The debt this transaction pays, if any; only debts whose payment type matches [type] qualify. */
    val debtId: Long? = null, val debts: List<Debt> = emptyList(),
    /** The to-do an expense is tagged to, if any, and the to-dos it can be tagged to. */
    val todoId: Long? = null, val todos: List<Todo> = emptyList(),
    /** A confirmed transaction opens read-only until the user chooses Edit. */
    val viewing: Boolean = false,
    val frequentAccountIds: List<Long> = emptyList(), val suggestedAccountIds: Set<Long> = emptySet(),
    val accountGuess: AccountGuess? = null, val guessedAccountId: Long? = null,
    /** Accounts used equally often for this app and title; listed as suggestions, never preselected. */
    val tiedAccountIds: List<Long> = emptyList(), val tiedInbound: Boolean = false,
    /** The merchant rule that prefilled the loaded category, if any. */
    val rule: MerchantRule? = null,
    /** Field values as loaded; null until loading finishes. */
    private val baseline: List<Any?>? = null,
    val sourceReason: String? = null,
    val duplicateCandidates: List<Transaction> = emptyList(),
    /** A confirmed member's group review, opened from its details; Back returns to those details. */
    val reviewingDuplicates: Boolean = false,
    val purchaseTransactions: List<Transaction> = emptyList(),
    val purchaseRefunds: List<PurchaseRefund> = emptyList(),
    val purchaseShares: List<PurchaseShare> = emptyList(),
    val refundForPurchase: Transaction? = null,
    val manualEntryFavorites: List<ManualEntryFavorite> = emptyList(),
    val recentManualEntries: List<RecentManualEntry> = emptyList(),
    /** Lines in this purchase; above one, it is a split purchase. */
    val splitSize: Int = 1,
    /** The purchase as stored while the split editor is open; empty otherwise. */
    val splitRows: List<Transaction> = emptyList(), val splitError: String? = null,
    /** A hand-started new transaction: the quick form, filled from history. */
    val newManual: Boolean = false,
    /** The description whose history filled the account or category still showing. */
    val filledFrom: String? = null,
    /** The only open account, chosen for a new entry without counting as a change. */
    val preselectedAccountId: Long? = null,
) {
    /** Whether a field folded under "More details" holds something other than what a new entry starts with. */
    val hasMoreDetails: Boolean get() = debtId != null || todoId != null || sourceApp != null || opened?.let {
        val local = it.toLocalDateTime(TimeZone.currentSystemDefault())
        date != local.date.toString() || time != local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0')
    } == true
    private fun fields() = listOf(title, amount, category, type, date, time, accountId.takeIf { it != preselectedAccountId },
        toAccountId, sourceApp, fee, debtId, todoId)
    private val confirmedMember get() = original?.status == TransactionStatus.CONFIRMED
    /** An unconfirmed member can only be resolved, so its group review replaces the editor. */
    val showsDuplicateReview get() = duplicateCandidates.isNotEmpty() && (reviewingDuplicates || !confirmedMember)
    val duplicateReviewBack get() = showsDuplicateReview && confirmedMember
    /** The chosen account's currency (the stored row's before one is chosen); amount and fee text are read at its scale. */
    val currency: String get() = accounts.find { it.id == accountId }?.currency ?: original?.currency ?: Currencies.DEFAULT
    val loaded get() = baseline != null
    val dirty get() = loaded && baseline != fields()
    internal fun withBaseline() = copy(baseline = fields())
    /**
     * The fields' instant, or null while they don't parse. A new entry still at its opening minute means "now", so it
     * lands after a reconcile or an account created moments ago (both stamp `balanceAsOf` with the save time).
     */
    fun occurredAt(now: Instant = Clock.System.now()): Instant? {
        val d = runCatching { LocalDate.parse(date) }.getOrNull() ?: return null
        val t = runCatching { LocalTime.parse(time) }.getOrNull() ?: return null
        val at = d.atTime(t).toInstant(TimeZone.currentSystemDefault())
        return if (opened != null && opened.epochSeconds / 60 == at.epochSeconds / 60) maxOf(now, opened) else at
    }
    /** The chosen account's balance was set at or after this entry, so saving won't move it. */
    val beforeBalanceDate: Boolean get() {
        val asOf = accounts.find { it.id == accountId }?.balanceAsOf ?: return false
        val at = occurredAt() ?: return false
        return asOf.toEpochMilliseconds() != Long.MIN_VALUE && at <= asOf
    }
    /** Income falls back to its category and a transfer to its accounts, so only an expense needs a description. */
    val titleRequired: Boolean get() = type == TransactionType.EXPENSE
    val feeRequired: Boolean get() = type == TransactionType.TRANSFER && accounts.find { it.id == accountId }?.let {
        !it.freeTransfer || (original?.accountId == it.id && original.feeMinor > 0) ||
            duplicateFeeAccountId == it.id
    } == true

}
class EditorModel(private val repository: TransactionRepository, id: Long,
                  captures: CaptureRepository? = null, captureId: Long? = null,
                  private val ledger: LedgerRepository, apps: AllowListRepository, private val draftId: Long? = null,
                  private val bills: BillRepository? = null, private val billId: Long? = null,
                  private val billDueOn: LocalDate? = null,
                  private val debts: DebtRepository? = null, private val payingDebtId: Long? = null,
                  private val planner: PlannerRepository? = null,
                  /** Where unsaved fields survive process death; [savedKey] names this editor's slot when several share one handle. */
                  private val savedState: SavedStateHandle? = null, private val savedKey: String = "editor-draft",
                  private val duplicateId: Long? = null, private val categoryPreferences: AppPreferences? = null,
                  private val rules: MerchantRuleRepository? = null,
                  private val payingCardId: Long? = null, private val payingCardAmountMinor: Long? = null,
                  startInEditMode: Boolean = false,
                  private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default) : ScreenModel() {
    private val newManual = id == 0L && duplicateId == null && draftId == null && captureId == null && billId == null &&
        payingDebtId == null && payingCardId == null
    private var history: HistoryIndex = emptyMap()
    private var merchantRules: List<MerchantRule> = emptyList()
    /** Set once a field's value is the person's own (picked, restored or from a favorite), so filling leaves it alone. */
    private var accountByPerson = false
    private var categoryByPerson = false
    val supportsManualFavorites get() = categoryPreferences != null
    /** Every tag, and the tag IDs on each saved transaction. */
    val tagging: Flow<Pair<List<Tag>, Map<Long, Set<Long>>>> = combine(repository.observeTags(), repository.observeTransactionTags(), ::Pair).guarded()
    private fun savedId() = requireNotNull(state.value.original?.id?.takeIf { it > 0 }) { "Save the transaction before tagging it." }
    /** Tag edits apply at once and leave the transaction, its review status and any unsaved fields alone. */
    fun toggleTag(tagId: Long, attach: Boolean) = work {
        repository.changeTag(listOf(savedId()), tagId, attach)
        mutableEvents.emit(UiEvent.Changed)
    }
    fun createTag(name: String) = work {
        val id = savedId()
        repository.atomically {
            repository.changeTag(listOf(id), repository.createTag(name), attach = true)
        }
        mutableEvents.emit(UiEvent.Changed)
    }
    private suspend fun ruleFor(title: String, type: TransactionType, categories: List<Category>): MerchantRule? {
        val active = categories.filter { !it.archived && it.type == type }.map { it.id }.toSet()
        return (rules?.observe()?.first().orEmpty().matchFor(title, type, active) as? RuleMatch.Found)?.rule
    }
    // Existing rows start read-only so the form doesn't flash, or grab focus, before a confirmed row loads.
    private val mutableState = MutableStateFlow(EditorState(viewing = id != 0L, newManual = newManual))
    val state = mutableState.asStateFlow()
    /** Set when this editor records a bill payment: the occurrence being paid and the bill's name. */
    private var billDue: LocalDate? = null
    private var billName: String = ""
    /** The debt the transaction was linked to when loaded, so saving knows what to unlink. */
    private var linkedDebtId: Long? = null
    /** That link's partial credit, so a failed save can restore it as it was. */
    private var linkedCreditMinor: Long? = null
    /** Off once the editor's work is committed or deleted, so a leftover draft can't come back. */
    private var keepDraft = true
    private fun discardSavedDraft() { keepDraft = false; savedState?.storeEditorDraft(savedKey, null) }
    private var explicitCategory: String? = null
    /** Unsaved work, or a pending explicit category choice, which keeps a draft without making the form dirty. */
    private fun draftOf(s: EditorState, found: Boolean) = s.toDraft(explicitCategory)
        .takeIf { found && (s.dirty || it.errors.isNotEmpty() || it.explicitCategory == s.category) }
    fun chooseCategory(name: String) {
        chooseCategory(state.value.categories.firstOrNull { it.name == name && it.type == state.value.type })
    }
    fun chooseCategoryId(id: Long) {
        chooseCategory(state.value.categories.firstOrNull { it.id == id && it.type == state.value.type })
    }
    private fun chooseCategory(category: Category?) {
        if (category == null) return
        // Marked before the edit so the draft written for that state change carries the choice.
        explicitCategory = category.name
        categoryByPerson = true
        edit(category = category.name)
        mutableState.value = state.value.copy(categoryId = category.id)
        // Re-picking the current category changes no state, so the collector below would not record the choice.
        val s = state.value
        if (keepDraft && s.loaded && s.ready) savedState?.storeEditorDraft(savedKey, draftOf(s, true))
    }
    fun chooseAccount(id: Long) {
        accountByPerson = true
        edit(accountId = id)
    }
    /**
     * Sets the account and category of a new manual entry from the person's history with this description and their
     * merchant rules, replacing only values they haven't set themselves. Never fills the amount.
     */
    private fun refill() {
        val s = state.value
        if (!newManual || !s.loaded || !s.ready || s.saving || !keepDraft) return
        val transfer = s.type == TransactionType.TRANSFER
        val found = if (transfer) HistoryFill() else history.fillFor(s.title, s.type, s.accounts, s.categories)
        val only = s.preselectedAccountId
        var next = s
        if (!accountByPerson) {
            next = next.copy(accountId = found.accountId ?: only)
            if (next.accountId != null) next = next.copy(accountError = null)
            if (next.currency != s.currency) next = next.copy(amountError =
                amountProblem(next.currency).takeIf { next.amount.substringAfter('.', "").length > Currencies.digits(next.currency) })
        }
        var rule: MerchantRule? = null
        if (!categoryByPerson && !transfer) {
            val active = s.categories.filter { !it.archived && it.type == s.type }
            rule = (merchantRules.matchFor(s.title, s.type, active.map { it.id }.toSet()) as? RuleMatch.Found)?.rule
            val category = rule?.let { r -> active.first { it.id == r.categoryId } } ?: found.category
                ?: active.firstOrNull { it.name == "Other" }
            next = next.copy(category = category?.name ?: "Other", categoryId = category?.id)
        }
        val accountFilled = !accountByPerson && only == null && found.accountId != null
        val categoryFilled = !categoryByPerson && rule == null && found.category != null && found.category.name != "Other"
        mutableState.value = next.copy(rule = rule, filledFrom = s.title.trim().takeIf { accountFilled || categoryFilled })
    }
    private var initialized = false
    init {
        if (newManual) viewModelScope.launch {
            // Not guarded: filling is optional, and its success would hide a failed lookup the form needs.
            combine(repository.observeAll().map(::historyIndex).flowOn(computeDispatcher), rules?.observe() ?: flowOf(emptyList()), ::Pair)
                .catch { if (it !is Exception) throw it }.collect { (index, list) ->
                    history = index
                    merchantRules = list
                    refill()
                }
        }
        categoryPreferences?.let { preferences ->
            viewModelScope.launch {
                combine(preferences.manualEntryFavorites, preferences.recentManualEntries, ::Pair).collect { (favorites, recent) ->
                    mutableState.value = state.value.copy(manualEntryFavorites = favorites, recentManualEntries = recent)
                }
            }
        }
        if (id > 0 && duplicateId == null) viewModelScope.launch {
            state.first { it.loaded }
            combine(repository.observeAll(), repository.observePurchaseRefunds(), repository.observePurchaseShares(),
                debts?.observePayments() ?: flowOf(emptyList()), debts?.observeDebts() ?: flowOf(emptyList())
            ) { rows, refunds, shares, payments, debtRows ->
                val purchase = rows.firstOrNull { it.id == id && it.type == TransactionType.EXPENSE && it.status == TransactionStatus.CONFIRMED }
                val unavailable = refunds.filter { it.purchaseId != id }.mapTo(mutableSetOf()) { it.refundTransactionId }
                payments.mapTo(unavailable) { it.transactionId }
                debtRows.mapNotNullTo(unavailable) { it.disbursementTransactionId }
                val receipts = if (purchase == null) emptyList() else rows.filter {
                    it.type == TransactionType.INCOME && it.status == TransactionStatus.CONFIRMED &&
                        it.currency == purchase.currency && it.id !in unavailable
                }
                val sourceId = refunds.firstOrNull { it.refundTransactionId == id }?.purchaseId
                mutableState.value = state.value.copy(purchaseTransactions = receipts,
                    purchaseRefunds = refunds.filter { it.purchaseId == id }, purchaseShares = shares.filter { it.purchaseId == id },
                    refundForPurchase = sourceId?.let { source -> rows.firstOrNull { it.id == source } })
            }.guarded().collect()
        }
        var known: Set<Long>? = null
        var found = false
        viewModelScope.launch {
            flow {
                if (!initialized) {
                    ledger.initialize()
                    val transactions = repository.observeAll().first()
                    val t = (duplicateId ?: id).takeIf { it != 0L }?.let { repository.byId(it) }
                    val initialState = if ((id != 0L || duplicateId != null) && t == null) EditorState(error = "Transaction no longer exists.")
                    else {
                        val now = Clock.System.now()
                        val local = (t?.occurredAt ?: now).toLocalDateTime(TimeZone.currentSystemDefault())
                        EditorState(t, t?.title.orEmpty(), t?.let { amountText(it.amountMinor, it.currency) }.orEmpty(),
                            t?.category ?: "Other", t?.type ?: TransactionType.EXPENSE,
                            accountId = t?.accountId, toAccountId = t?.toAccountId, categoryId = t?.categoryId, sourceApp = t?.sourceApp,
                            todoId = t?.todoId,
                            fee = t?.takeIf { it.type == TransactionType.TRANSFER }?.let { amountText(it.feeMinor, it.currency) }.orEmpty(),
                            date = local.date.toString(),
                            opened = now.takeIf { t == null }, viewing = t?.status == TransactionStatus.CONFIRMED && !startInEditMode,
                            frequentAccountIds = frequentAccountIds(transactions, now),
                            time = local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0'))
                    }
                    mutableState.value = initialState.copy(
                        newManual = newManual,
                        manualEntryFavorites = state.value.manualEntryFavorites,
                        recentManualEntries = state.value.recentManualEntries,
                    )
                    if (t?.status == TransactionStatus.NEEDS_REVIEW && t.categoryId != null) {
                        val rule = ruleFor(t.title, t.type, ledger.observeCategories().first())
                        if (rule?.categoryId == t.categoryId) mutableState.value = state.value.copy(rule = rule)
                    }
                    val draft = draftId?.let { value -> ledger.observeDrafts().first().find { it.id == value } }
                    if (draftId != null && draft == null) { mutableState.value = state.value.copy(ready = false, error = "Draft no longer exists."); emit(Unit); return@flow }
                    if (draft != null) {
                        val local = draft.occurredAt.toLocalDateTime(TimeZone.currentSystemDefault())
                        val categories = ledger.observeCategories().first()
                        val rule = ruleFor(draft.title, draft.type, categories)
                        val mapped = rule?.let { found -> categories.find { it.id == found.categoryId } }
                            ?: apps.observeAll().first().mappedCategory(draft.sourceApp, draft.type,
                                categories, ledger.observeAccounts().first().flatMap { it.linkedApps }.toSet())
                        mutableState.value = state.value.copy(fromDraft = true, opened = null, title = draft.title, amount = amountText(draft.amountMinor),
                            type = draft.type, category = if (draft.type == TransactionType.TRANSFER) "Transfer" else mapped?.name ?: "Other",
                            categoryId = mapped?.id, rule = rule,
                            accountId = if (draft.type == TransactionType.TRANSFER && draft.inbound == true) null else draft.accountId,
                            toAccountId = if (draft.type == TransactionType.TRANSFER && draft.inbound == true) draft.accountId else draft.toAccountId,
                            sourceApp = draft.sourceApp, captureId = draft.captureId, date = local.date.toString(),
                            fee = if (draft.type == TransactionType.TRANSFER && draft.feeMinor > 0) amountText(draft.feeMinor) else state.value.fee,
                            time = local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0'))
                        val accounts = ledger.observeAccounts().first()
                        val inbound = draft.type == TransactionType.TRANSFER && draft.inbound == true
                        val assignedId = if (inbound) state.value.toAccountId else state.value.accountId
                        val assigned = accounts.find { it.id == assignedId }
                        val leaders = if (assignedId == null && draft.accountHint == null) historyLeaders(accounts, transactions, draft.sourceApp, draft.title, inbound) else emptyList()
                        val history = leaders.singleOrNull()
                        val tied = if (leaders.size > 1) leaders.map { it.id } else emptyList()
                        val guessedId = assigned?.id ?: history?.id
                        mutableState.value = state.value.copy(
                            accountId = if (!inbound && history != null) history.id else state.value.accountId,
                            toAccountId = if (inbound && history != null) history.id else state.value.toAccountId,
                            accountGuess = assigned?.let { explainGuess(it, accounts, draft.sourceApp, draft.accountHint) } ?: history?.let { AccountGuess.HISTORY },
                            guessedAccountId = guessedId,
                            suggestedAccountIds = if (tied.isNotEmpty()) tied.toSet()
                                else if (guessedId == null) accounts.filter { !it.archived && draft.sourceApp in it.linkedApps }.map { it.id }.toSet() else emptySet(),
                            tiedAccountIds = tied, tiedInbound = inbound,
                        )
                    }
                    if (billId != null) {
                        val bill = bills?.byId(billId)
                        val due = billDueOn ?: bill?.nextDue
                        if (bill == null || due == null) { mutableState.value = state.value.copy(ready = false, error = "Bill no longer exists."); emit(Unit); return@flow }
                        billDue = due
                        billName = bill.name
                        val categoryId = ledger.observeCategories().first().find { it.type == TransactionType.EXPENSE && it.name == bill.category }?.id
                        mutableState.value = state.value.copy(type = TransactionType.EXPENSE, title = bill.name, amount = amountText(bill.amountMinor),
                            category = bill.category, categoryId = categoryId, accountId = bill.accountId)
                    }
                    if (debts != null) {
                        val links = debts.observePayments().first()
                        val link = t?.let { tx -> links.find { it.transactionId == tx.id } }
                        linkedDebtId = link?.debtId
                        linkedCreditMinor = link?.creditedMinor
                        mutableState.value = state.value.copy(debtId = linkedDebtId)
                    }
                    if (payingDebtId != null) {
                        val debt = debts?.byId(payingDebtId)
                        if (debt == null) { mutableState.value = state.value.copy(ready = false, error = "Debt no longer exists."); emit(Unit); return@flow }
                        val status = debtStatuses(listOf(debt), debts.observePayments().first(), transactions, localToday().first()).single()
                        val amount = status.nextDue?.amountMinor ?: debt.installmentMinor?.coerceAtMost(status.remainingMinor) ?: status.remainingMinor
                        val type = debt.direction.paymentType
                        val categoryId = ledger.observeCategories().first().find { it.type == type && it.name == DEBT_PAYMENTS_CATEGORY }?.id
                        mutableState.value = state.value.copy(type = type, title = debt.name, amount = amount?.takeIf { it > 0 }?.let(::amountText).orEmpty(),
                            category = DEBT_PAYMENTS_CATEGORY, categoryId = categoryId, debtId = debt.id)
                    }
                    if (payingCardId != null) {
                        val card = ledger.observeAccounts().first().find { it.id == payingCardId }
                        if (card == null || card.type != AccountType.CARD) { mutableState.value = state.value.copy(ready = false, error = "Card no longer exists."); emit(Unit); return@flow }
                        mutableState.value = state.value.copy(type = TransactionType.TRANSFER, title = "Card payment", category = "Transfer",
                            toAccountId = card.id, amount = payingCardAmountMinor?.takeIf { it > 0 }?.let(::amountText).orEmpty())
                    }
                    mutableState.value = state.value.copy(identifiers = t?.identifiers ?: draft?.identifiers)
                    val linkedCaptureId = captureId ?: draft?.captureId ?: t?.captureId
                    if (linkedCaptureId != null && duplicateId == null) {
                        val capture = captures?.observeLog()?.first()?.find { it.id == linkedCaptureId }
                        mutableState.value = state.value.copy(sourceReason = capture?.reason, sourceText = capture?.body, identifiers = state.value.identifiers ?: capture?.identifiers, sourceApp = state.value.sourceApp ?: apps.observeAll().first().find { it.packageName == capture?.sourceApp || it.label == capture?.sourceApp }?.packageName, captureId = capture?.id ?: state.value.captureId)
                        // explainGuess would call a defaulted draft account a name match.
                        if (capture?.reason?.hasDefaultAccountNote() == true && state.value.accountGuess != null)
                            mutableState.value = state.value.copy(accountGuess = AccountGuess.DEFAULT)
                    }
                    if (duplicateId != null && t != null) {
                        val now = Clock.System.now()
                        val local = now.toLocalDateTime(TimeZone.currentSystemDefault())
                        // A duplicate is a manual entry, never another capture or bill settlement for the original occurrence.
                        // A still-open debt stays preselected (visible and clearable) as a new payment toward it.
                        val openDebt = debts?.let { repo -> linkedDebtId?.let { repo.byId(it) }?.takeIf { debt -> !debt.billedToCard &&
                            !debtStatuses(listOf(debt), repo.observePayments().first(), transactions, localToday().first()).single().paidOff } }?.id
                        linkedDebtId = null
                        linkedCreditMinor = null
                        mutableState.value = state.value.copy(original = null, viewing = false, sourceApp = null,
                            duplicateFeeAccountId = t.accountId.takeIf { t.type == TransactionType.TRANSFER && t.feeMinor > 0 },
                            sourceText = null, sourceReason = null, captureId = null, identifiers = null, debtId = openDebt, todoId = null,
                            date = local.date.toString(), time = local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0'), opened = now)
                    }
                    mutableState.value = state.value.withBaseline()
                    found = if (duplicateId != null) t != null else id == 0L || t != null
                    if (found && id != 0L && duplicateId == null) mutableState.value = state.value.copy(splitSize = repository.splitGroup(id).size)
                    // Fields typed before the process died go back over the freshly loaded row; the loaded values stay the dirty baseline.
                    if (found && state.value.error == null) savedState?.loadEditorDraft(savedKey)?.let {
                        mutableState.value = state.value.withDraft(it)
                        explicitCategory = it.explicitCategory
                        accountByPerson = it.accountId != null
                        categoryByPerson = it.category != "Other" || it.explicitCategory != null
                    }
                    if (savedState != null) viewModelScope.launch {
                        state.filter { it.loaded }.map { draftOf(it, found) }.distinctUntilChanged()
                            .collect { if (keepDraft) savedState.storeEditorDraft(savedKey, it) }
                    }
                    initialized = true
                }
                combine(ledger.observeAccounts(), ledger.observeCategories(), apps.observeAll()) { accounts, categories, allowed ->
                    Triple(accounts, categories, allowed)
                }.combine(debts?.observeDebts() ?: flowOf(emptyList())) { lookups, debtRows -> lookups to debtRows }
                    .combine(planner?.observeTodos() ?: flowOf(emptyList())) { lookups, todoRows -> lookups to todoRows }
                    .combine(repository.observeAll()) { lookups, rows -> lookups to rows }
                    .collect { (lookupsWithTodos, rows) ->
                        val (lookups, todoRows) = lookupsWithTodos
                        val (accounts, categories, allowed) = lookups.first
                        // Saving waits for accounts, since validation and the transfer fee depend on them.
                        val current = rows.find { it.id == id }
                        val group = current?.let { (duplicateGroup(it, rows) + repository.duplicateGroupOf(it.id)).distinctBy { row -> row.id }.sortedBy { row -> row.id } }.orEmpty()
                            .takeIf { it.requiresDuplicateResolution() }.orEmpty()
                        var next = state.value.copy(accounts = accounts, categories = categories, apps = allowed, debts = lookups.second,
                            duplicateCandidates = group,
                            todos = todoRows, ready = found && (id == 0L || current != null),
                            preselectedAccountId = if (newManual) accounts.singleOrNull { !it.archived }?.id else null,
                            error = if (id != 0L && current == null) "Transaction no longer exists." else state.value.error)
                        // An account created from this editor's "Create an account" link is picked for it.
                        val added = known?.let { ids -> accounts.filter { it.id !in ids && !it.archived } }.orEmpty()
                        known = accounts.map { it.id }.toSet()
                        if (next.accountId == null && added.size == 1) {
                            accountByPerson = true
                            next = next.copy(accountId = added.single().id, accountError = null)
                        }
                        mutableState.value = next
                        refill()
                        emit(Unit)
                    }
            }.guarded().collect()
        }
    }
    fun edit(title: String = state.value.title, amount: String = state.value.amount,
             category: String = state.value.category, type: TransactionType = state.value.type,
             date: String = state.value.date, time: String = state.value.time,
             accountId: Long? = state.value.accountId, toAccountId: Long? = state.value.toAccountId,
             sourceApp: String? = state.value.sourceApp, fee: String = state.value.fee, debtId: Long? = state.value.debtId,
             todoId: Long? = state.value.todoId) {
        // Loading overwrites fields, and the baseline taken after it would hide earlier edits.
        if (!state.value.loaded) return
        // Unrelated edits keep the link even before the debt list loads; a type change drops a debt it can't pay.
        val keptDebt = if (debtId == state.value.debtId && type == state.value.type) debtId
            else debtId.takeIf { id -> state.value.debts.find { it.id == id }?.direction?.paymentType == type }
        val chosen = state.value.categories.find { it.name == category && it.type == type }
        val suggestion = if (sourceApp != state.value.sourceApp && accountId == null)
            sourceApp?.let { state.value.accounts.defaultFor(it) }?.id else accountId
        val sourceCurrency = state.value.accounts.find { it.id == suggestion }?.currency
        val destinationCurrency = state.value.accounts.find { it.id == toAccountId }?.currency
        val mismatch = sourceCurrency != null && destinationCurrency != null && sourceCurrency != destinationCurrency
        if (suggestion != state.value.accountId) accountByPerson = true
        // A category belongs to one type, so an earlier pick goes with it.
        if (type != state.value.type) explicitCategory = null
        categoryByPerson = category != state.value.category || (type == state.value.type && categoryByPerson)
        mutableState.value = state.value.copy(title = title, amount = amount,
            category = if (type == TransactionType.TRANSFER) "Transfer" else if (type != state.value.type && chosen == null) "Other" else category,
            categoryId = if (type == TransactionType.TRANSFER) null else chosen?.id, type = type, date = date,
            time = if (date != state.value.date) "00:00" else time,
            accountId = suggestion, toAccountId = toAccountId.takeIf { type == TransactionType.TRANSFER && !mismatch }, sourceApp = sourceApp,
            fee = if (type != TransactionType.TRANSFER) "" else if (suggestion != state.value.accountId) "" else fee,
            feeError = null, debtId = keptDebt, todoId = todoId.takeIf { type != TransactionType.INCOME },
            accountError = null, toAccountError = null, error = null, titleError = null, dateError = null, timeError = null,
            amountError = sourceCurrency?.takeIf { amount.substringAfter('.', "").length > Currencies.digits(it) }?.let(::amountProblem))
        refill()
    }

    fun applyFavorite(favorite: ManualEntryFavorite) {
        val s = state.value
        if (s.viewing || s.saving || s.original != null) return
        val origin = s.accounts.firstOrNull { it.id == favorite.accountId && !it.archived }?.id
        val destination = s.accounts.firstOrNull { it.id == favorite.toAccountId && !it.archived && it.id != origin }?.id
        val category = s.categories.firstOrNull { it.type == favorite.type && it.id == favorite.categoryId && !it.archived }
            ?: s.categories.firstOrNull { it.type == favorite.type && it.name == favorite.category && !it.archived }
        val today = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()
        edit(title = favorite.title, amount = amountText(favorite.amountMinor, s.accounts.find { it.id == origin }?.currency ?: Currencies.DEFAULT), type = favorite.type,
            date = today, category = category?.name ?: "Other", accountId = origin, toAccountId = destination,
            sourceApp = null, fee = "", debtId = null, todoId = null)
        mutableState.value = state.value.copy(accountId = origin,
            category = if (favorite.type == TransactionType.TRANSFER) "Transfer" else category?.name ?: "Other",
            categoryId = category?.id, time = s.time, accountError = null, toAccountError = null)
        accountByPerson = origin != null
        categoryByPerson = category != null
        refill()
    }

    fun saveManualFavorite(name: String) {
        val s = state.value
        val amount = parseAmountMinor(s.amount, s.currency)
        val account = s.accounts.firstOrNull { it.id == s.accountId && !it.archived }
        val destination = s.accounts.firstOrNull { it.id == s.toAccountId && !it.archived && it.id != account?.id }
        if (categoryPreferences == null || s.original != null || s.captureId != null || s.fromDraft ||
            name.isBlank() || amount == null || amount <= 0 || account == null ||
            (s.type == TransactionType.TRANSFER && destination == null)) {
            mutableState.value = s.copy(error = "Add a name, valid amount, and active account before saving a favorite.")
            return
        }
        val category = if (s.type == TransactionType.TRANSFER) "Transfer" else s.category
        work {
            try {
                categoryPreferences.saveManualEntryFavorite(ManualEntryFavorite(
                    id = "${Clock.System.now().toEpochMilliseconds()}-${kotlin.random.Random.nextLong().toULong()}",
                    name = name.trim(), title = s.title.trim(), amountMinor = amount, type = s.type,
                    category = category, categoryId = s.categoryId, accountId = account.id, toAccountId = destination?.id,
                ))
                mutableEvents.emit(UiEvent.Message("Favorite saved"))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.value = state.value.copy(error = e.message ?: "Couldn't save this favorite. Try again.") }
        }
    }

    fun renameManualFavorite(id: String, name: String) = updateManualFavorite { renameManualEntryFavorite(id, name) }
    fun deleteManualFavorite(id: String) = updateManualFavorite { deleteManualEntryFavorite(id) }
    private fun updateManualFavorite(action: suspend AppPreferences.() -> Unit) {
        val preferences = categoryPreferences ?: return
        work {
            try { preferences.action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.value = state.value.copy(error = e.message ?: "Couldn't update this favorite. Try again.") }
        }
    }
    fun linkPurchaseRefund(refundId: Long, personalMinor: Long, friendMinor: Long) = updatePurchase { purchase ->
        repository.linkPurchaseRefund(purchase.id, refundId, personalMinor, friendMinor)
    }

    fun recordPurchaseRefund(accountId: Long, occurredAt: Instant, personalMinor: Long, friendMinor: Long) = updatePurchase { purchase ->
        require(personalMinor >= 0 && friendMinor >= 0 && personalMinor <= Long.MAX_VALUE - friendMinor &&
            personalMinor + friendMinor > 0) { "Enter a valid refund amount." }
        require(state.value.accounts.any { it.id == accountId && !it.archived }) { "Choose an active receiving account." }
        repository.atomically {
            val refund = Transaction(title = "Refund · ${purchase.title}", amountMinor = personalMinor + friendMinor,
                currency = purchase.currency, type = TransactionType.INCOME, status = TransactionStatus.CONFIRMED,
                category = "Other", occurredAt = occurredAt, createdAt = Clock.System.now(), sourceApp = null,
                captureId = null, accountId = accountId)
            val id = repository.upsert(refund)
            repository.linkPurchaseRefund(purchase.id, id, personalMinor, friendMinor)
        }
    }

    fun unlinkPurchaseRefund(refundId: Long) = updatePurchase {
        require(state.value.purchaseRefunds.any { it.refundTransactionId == refundId }) { "This refund link has changed." }
        repository.unlinkPurchaseRefund(refundId)
    }

    fun sharePurchase(name: String, amountMinor: Long) = updatePurchase { purchase ->
        require(name.isNotBlank()) { "Enter the name of the person who owes you." }
        repository.sharePurchase(purchase.id, Debt(name = purchase.title, counterparty = name.trim(),
            direction = DebtDirection.OWED_TO_ME, kind = DebtKind.OPEN, principalMinor = amountMinor,
            totalPayableMinor = amountMinor, createdAt = Clock.System.now()))
    }

    private fun updatePurchase(action: suspend (Transaction) -> Unit) {
        val s = state.value
        val purchase = s.original ?: return
        if (!s.ready || !s.viewing || s.saving || purchase.status != TransactionStatus.CONFIRMED || purchase.type != TransactionType.EXPENSE) return
        mutableState.value = s.copy(saving = true, error = null)
        work {
            try {
                action(purchase)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                mutableState.value = state.value.copy(error = e.message ?: "Couldn’t update this purchase.")
            } finally {
                mutableState.value = state.value.copy(saving = false)
            }
        }
    }

    /** Opens the split editor on the purchase as currently stored. */
    fun openSplit() {
        val s = state.value
        val original = s.original ?: return
        if (!s.ready || s.saving || s.dirty) return
        work { mutableState.value = state.value.copy(splitRows = repository.splitGroup(original.id), splitError = null) }
    }

    fun closeSplit() { mutableState.value = state.value.copy(splitRows = emptyList(), splitError = null) }

    /** Saves the allocation atomically; on failure the editor stays open with the reason and nothing is written. */
    fun allocatePurchase(lines: List<SplitLine>) {
        val s = state.value
        val original = s.original ?: return
        if (!s.ready || s.saving || s.dirty || s.splitRows.isEmpty()) return
        mutableState.value = s.copy(saving = true, splitError = null)
        work {
            try {
                require(s.debtId == null) { "Linked debt transactions cannot be split." }
                val ids = repository.allocate(s.splitRows, lines)
                val fresh = repository.byId(original.id)
                if (fresh == null) {
                    // The line this editor was opened on was merged away: reopen the purchase on its retained anchor.
                    mutableState.value = state.value.copy(splitRows = emptyList(), splitError = null)
                    mutableEvents.emit(UiEvent.Message(if (ids.size > 1) "Split into ${ids.size} lines" else "Split removed"))
                    mutableEvents.emit(UiEvent.Navigate("edit/${ids.first()}"))
                    return@work
                }
                mutableState.value = state.value.copy(original = fresh, amount = amountText(fresh.amountMinor, fresh.currency), category = fresh.category,
                    categoryId = fresh.categoryId, splitSize = ids.size, splitRows = emptyList(), splitError = null).withBaseline()
                mutableEvents.emit(UiEvent.Message(if (ids.size > 1) "Split into ${ids.size} lines" else "Split removed"))
            } catch (e: IllegalArgumentException) {
                mutableState.value = state.value.copy(splitError = e.message ?: "Couldn’t split this purchase.")
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }

    /**
     * Validates the editor fields and asynchronously saves a confirmed transaction, then navigates
     * to Transactions, or to Bills after linking a bill payment. A new manual entry instead returns to where it was
     * opened, with Undo that deletes it. Bill payments offer Undo that removes
     * the settlement and saved transaction. The row, its consumed draft, debt link changes and bill
     * settlement commit as one unit: any failure, including a rejected settlement, leaves storage
     * as it was and shows an error. Metrics and navigation follow only a committed save.
     * Calls before loading or during a save are ignored. Invalid fields and save failures are exposed
     * in [state]; coroutine cancellation is rethrown.
     */
    fun save() {
        val s = state.value
        if (!s.ready || s.saving) return
        // A confirmed member keeps counting and stays editable; only an unconfirmed one needs the group resolved first.
        if (s.duplicateCandidates.isNotEmpty() && s.original?.status != TransactionStatus.CONFIRMED) {
            mutableState.value = s.copy(error = "Choose which duplicate transaction to keep before confirming.")
            return
        }
        val amount = parseAmountMinor(s.amount, s.currency)
        val date = runCatching { LocalDate.parse(s.date) }.getOrNull()
        val time = runCatching { LocalTime.parse(s.time) }.getOrNull()
        val titleMissing = s.title.isBlank() && s.titleRequired
        if (date == null || time == null || titleMissing || amount == null) {
            mutableState.value = s.copy(
                error = "Correct the highlighted fields.",
                titleError = if (titleMissing) "Add a description." else null,
                amountError = if (amount == null) amountProblem(s.currency) else null,
                dateError = if (date == null) "Enter a valid date as YYYY-MM-DD." else null,
                timeError = if (time == null) "Enter a valid time as HH:MM." else null,
            )
            return
        }
        val account = s.accounts.find { it.id == s.accountId && (!it.archived || it.id == s.original?.accountId) &&
            ((s.captureId == null && !s.fromDraft) || it.currency == Currencies.DEFAULT) }
        val destination = s.accounts.find { it.id == s.toAccountId && (!it.archived || it.id == s.original?.toAccountId) }
        if (account == null || (s.type == TransactionType.TRANSFER && (destination == null || destination.id == account.id))) {
            mutableState.value = s.copy(accountError = if (account == null) "Choose an account." else null,
                toAccountError = if (s.type == TransactionType.TRANSFER) "Choose a different destination account." else null)
            return
        }
        val fee = if (!s.feeRequired) 0L else parseFeeMinor(s.fee, s.currency)
        if (fee == null || amount > Long.MAX_VALUE - fee) {
            mutableState.value = s.copy(feeError = if (fee == null)
                "Enter the fee, or 0 if this transfer was free. ${decimalLimit(s.currency)}"
                else "The transfer amount and fee are too large.")
            return
        }
        mutableState.value = s.copy(saving = true)
        val occurredAt = s.occurredAt()!!
        val title = s.title.trim().ifBlank {
            when (s.type) {
                TransactionType.INCOME -> s.category.trim().ifBlank { s.type.filterLabel() }
                TransactionType.TRANSFER -> "${account.name} → ${destination?.name}"
                TransactionType.EXPENSE -> s.title.trim() // unreachable: titleMissing rejected it
            }
        }
        work {
            try {
                val previousDebt = linkedDebtId
                val nextDebt = s.debtId.takeIf { s.type != TransactionType.TRANSFER }
                val transaction = s.original?.copy(title = title, amountMinor = amount,
                    category = s.category, categoryId = s.categoryId, type = s.type, status = TransactionStatus.CONFIRMED,
                    occurredAt = occurredAt, accountId = account.id, toAccountId = s.toAccountId,
                    sourceApp = s.sourceApp, feeMinor = fee, todoId = s.todoId)
                    ?: Transaction(title = title, amountMinor = amount, type = s.type,
                        status = TransactionStatus.CONFIRMED, category = s.category, categoryId = s.categoryId,
                        occurredAt = occurredAt, createdAt = Clock.System.now(), sourceApp = s.sourceApp,
                        captureId = s.captureId, accountId = account.id, toAccountId = s.toAccountId, feeMinor = fee, identifiers = s.identifiers,
                        todoId = s.todoId, currency = account.currency)
                val due = billDue
                // One commit: the row, its consumed draft, the debt link and the bill settlement stand or fall together.
                val (savedId, paymentId) = repository.atomically {
                    // Unlink first: a linked row can't change type, and a type change is what usually drops the link.
                    if (debts != null && s.original != null && previousDebt != null && previousDebt != nextDebt) debts.unlink(s.original.id)
                    val savedId = if (draftId != null) ledger.confirmDraft(draftId, transaction) else repository.upsert(transaction)
                    if (debts != null && nextDebt != null && nextDebt != previousDebt) debts.link(nextDebt, savedId)
                    val paymentId = if (billId != null && due != null && bills != null) bills.settle(billId, due, savedId) else -1L
                    require(billId == null || paymentId >= 0) { BILL_CHANGED }
                    savedId to paymentId
                }
                if (explicitCategory == s.category && s.type != TransactionType.TRANSFER) {
                    categoryPreferences.rememberCategory(s.categoryId)
                    explicitCategory = null
                }
                if (s.original == null && draftId == null && s.captureId == null && billId == null &&
                    payingDebtId == null && payingCardId == null) {
                    categoryPreferences?.rememberManualEntry(RecentManualEntry(
                        title = s.title.trim(), amountMinor = amount, type = s.type,
                        category = if (s.type == TransactionType.TRANSFER) "Transfer" else s.category,
                        categoryId = s.categoryId, accountId = account.id, toAccountId = destination?.id,
                    ))
                }
                discardSavedDraft()
                if (s.original?.status == TransactionStatus.NEEDS_REVIEW || draftId != null) {
                    recordConfirmation(transaction.sourceApp, transaction.type)
                }
                if (s.original == null && (draftId != null || s.captureId != null)) {
                    metrics.record(TransactionMetricEvent.MANUAL_CONVERSION, transaction.sourceApp, transaction.type, TransactionMetricReason.CAPTURE_TO_MANUAL)
                }
                if (paymentId > 0) {
                    mutableEvents.emit(UiEvent.Navigate("bills"))
                    mutableEvents.emit(UiEvent.Message("$billName marked paid", onUndo = { bills?.unsettle(paymentId); repository.delete(savedId) }))
                } else if (payingDebtId != null && s.original == null && draftId == null) {
                    mutableEvents.emit(UiEvent.Navigate("debt/$payingDebtId"))
                    // Deleting the transaction also removes its link, so Undo needs nothing else.
                    mutableEvents.emit(UiEvent.Message("Payment recorded", onUndo = { repository.delete(savedId) }))
                } else if (payingCardId != null && s.original == null && draftId == null) {
                    mutableEvents.emit(UiEvent.Navigate("bills"))
                } else if (newManual) {
                    // Resolved before leaving: closing a side pane cancels this model.
                    val saved = getString(Res.string.transaction_saved)
                    mutableEvents.emit(UiEvent.Navigate("transaction-added"))
                    mutableEvents.emit(UiEvent.Message(saved, showText = true, showOnForms = true, onUndo = { repository.delete(savedId) }))
                } else {
                    mutableEvents.emit(UiEvent.Changed)
                    mutableEvents.emit(UiEvent.Navigate("transactions"))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val reason = (e as? IllegalArgumentException)?.message?.takeIf { it != "Failed requirement." }
                mutableState.value = state.value.copy(error = reason ?: "Couldn't save the transaction. Try again.")
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }
    fun startEditing() { mutableState.value = state.value.copy(viewing = false) }
    fun reviewDuplicates(open: Boolean) { mutableState.value = state.value.copy(reviewingDuplicates = open) }
    fun resolveDuplicates(keepId: Long, candidateIds: Set<Long>) {
        if (state.value.saving) return
        mutableState.value = state.value.copy(saving = true, error = null)
        work {
            try {
                repository.resolveDuplicates(keepId, candidateIds)
                discardSavedDraft()
                mutableEvents.emit(UiEvent.Navigate("transactions"))
                mutableEvents.emit(UiEvent.Message("Duplicate group resolved"))
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                mutableState.value = state.value.copy(error = (e as? IllegalArgumentException)?.message
                    ?: "Couldn't resolve this group. Try again.")
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }
    fun delete() = deleting {
        val t = state.value.original?.takeIf { repository.byId(it.id) != null } ?: return@deleting
        if (repository.splitGroup(t.id).size > 1) {
            val undo = repository.atomically { repository.deleteRecoverably(listOf(t)) }
            discardSavedDraft()
            if (t.status == TransactionStatus.NEEDS_REVIEW) recordDiscard(t.sourceApp, t.type)
            // The Message only navigates for single-row Undo, so leave this deleted editor explicitly.
            mutableEvents.emit(UiEvent.Navigate("transactions"))
            mutableEvents.emit(UiEvent.Message("Split purchase deleted", onUndo = undo, retryUndo = true))
            return@deleting
        }
        val restoreLinks = transactionLinkRestorer(repository, bills, debts, t.id)
        repository.delete(t.id)
        discardSavedDraft()
        if (t.status == TransactionStatus.NEEDS_REVIEW) recordDiscard(t.sourceApp, t.type)
        mutableEvents.emit(UiEvent.Message("Transaction deleted", t, onUndo = restoreLinks))
    }
}

data class SettingsState(val palette: NotiflyPalette = NotiflyPalette.Ube, val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val crashReporting: Boolean = false, val usageStatistics: Boolean = false,
    /** Download percent while the accurate model is being fetched, else null. */
    val ocrProgress: Int? = null, val ocrFailed: Boolean = false, val accurateOcr: Boolean = false,
    val pinSet: Boolean = false, val biometric: Boolean = false, val billReminderDays: Int? = null, val paySchedule: PaySchedule? = null,
    val notifications: ph.notifly.domain.model.NotificationSettings = ph.notifly.domain.model.NotificationSettings())
class SettingsModel(
    private val preferences: AppPreferences,
    private val accurateModel: AccurateOcrModel? = null,
    private val demo: Boolean = false,
) : ScreenModel() {
    val accurateOcrAvailable = accurateModel != null
    private val ocrProgress = MutableStateFlow<Int?>(null)
    private val ocrFailed = MutableStateFlow(false)
    private val ocrOperations = Mutex()
    private var ocrJob: Job? = null
    private var ocrRequestId = 0L
    val state = combine(preferences.palette, preferences.themeMode, preferences.crashReporting) { palette, mode, crash ->
        SettingsState(palette, mode, crashReporting = crash)
    }
        .combine(preferences.usageStatistics) { s, usage -> s.copy(usageStatistics = usage) }
        .combine(preferences.pinSet) { s, pin -> s.copy(pinSet = pin) }
        .combine(preferences.biometricUnlock) { s, bio -> s.copy(biometric = bio) }
        .combine(preferences.billReminderDays) { s, days -> s.copy(billReminderDays = days) }
        .combine(preferences.notificationSettings) { s, settings -> s.copy(notifications = settings) }
        .combine(preferences.paySchedule) { s, schedule -> s.copy(paySchedule = schedule) }
        .combine(preferences.accurateOcr) { s, on -> s.copy(accurateOcr = on) }
        .combine(ocrProgress) { s, progress -> s.copy(ocrProgress = progress) }
        .combine(ocrFailed) { s, failed -> s.copy(ocrFailed = failed) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsState())
    /** Asynchronously stores the reminder lead time in days, or disables reminders for null; non-cancellation failures become UI messages. */
    fun billReminders(days: Int?) = work { preferences.setBillReminderDays(days) }
    fun reviewReminders(value: Boolean) = work { preferences.setReviewReminders(value) }
    fun logExpiryReminders(value: Boolean) = work { preferences.setLogExpiryReminders(value) }
    fun goalReminders(value: Boolean) = work { preferences.setGoalReminders(value) }
    fun captureActions(value: Boolean) = work { preferences.setCaptureActions(value) }
    fun captureAlerts(value: Boolean) = work { preferences.setCaptureAlerts(value) }
    fun budgetAlerts(value: Boolean) = work { preferences.setBudgetAlerts(value) }
    fun weeklySummary(value: Boolean) = work { preferences.setWeeklySummary(value) }
    fun backupReminders(value: Boolean) = work { preferences.setBackupReminders(value) }
    fun notificationTime(value: Int) = work { preferences.setNotificationTime(value) }
    fun budgetAlertPercent(value: Int) = work { preferences.setBudgetAlertPercent(value) }
    fun summaryDay(value: Int) = work { preferences.setSummaryDay(value) }
    fun palette(value: NotiflyPalette) = work { preferences.setPalette(value) }
    fun themeMode(value: ThemeMode) = work { preferences.setThemeMode(value) }
    fun crashReporting(value: Boolean) {
        if (demo) return
        work { preferences.setCrashReporting(value) }
    }
    fun usageStatistics(value: Boolean) {
        if (demo) return
        work { preferences.setUsageStatistics(value) }
    }
    /** Turning on downloads the model and stores the choice only once it is verified; off removes it. Never retries by itself. */
    fun accurateOcr(value: Boolean) {
        if (demo) return
        val model = accurateModel ?: return
        val requestId = ++ocrRequestId
        ocrJob?.cancel()
        ocrProgress.value = null
        ocrFailed.value = false
        ocrJob = work {
            ocrOperations.withLock {
                if (requestId != ocrRequestId) return@withLock
                if (value) {
                    ocrProgress.value = 0
                    try {
                        val downloaded = model.download { progress ->
                            if (requestId == ocrRequestId) ocrProgress.value = progress
                        }
                        if (requestId == ocrRequestId) {
                            if (downloaded) preferences.setAccurateOcr(true) else ocrFailed.value = true
                        }
                    } finally {
                        if (requestId == ocrRequestId) ocrProgress.value = null
                    }
                } else {
                    model.delete()
                    if (requestId == ocrRequestId) preferences.setAccurateOcr(false)
                }
            }
        }
    }
    fun setPin(pin: String) {
        if (demo) return
        work { preferences.setPin(pin); mutableEvents.emit(UiEvent.Message("App PIN set.")) }
    }
    /** Verifies [current] before removing the PIN; wrong attempts and lockout are reported as UI messages. */
    fun clearPin(current: String) {
        if (demo) return
        work {
        when (val result = preferences.verifyPin(current)) {
            PinResult.Ok -> { preferences.clearPin(); mutableEvents.emit(UiEvent.Message("App PIN removed.")) }
            PinResult.Wrong -> mutableEvents.emit(UiEvent.Message("Wrong PIN."))
            is PinResult.LockedFor -> mutableEvents.emit(UiEvent.Message(tooManyAttempts(result.seconds)))
            PinResult.Unavailable -> mutableEvents.emit(UiEvent.Message("Couldn't check your PIN. Try again."))
        }
        }
    }
    fun biometric(value: Boolean) {
        if (demo) return
        work { preferences.setBiometricUnlock(value) }
    }
    fun restartOnboarding() {
        if (demo) return
        work {
            preferences.resetOnboarding()
            navigate("onboarding/0")
        }
    }
}
private fun today() = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date

data class BillsState(
    val today: LocalDate = today(),
    val bills: List<Bill> = emptyList(),
    val payments: List<BillPayment> = emptyList(),
    /** A NEEDS_REVIEW expense can be linked and confirmed; duplicate groups must be resolved first. */
    val transactions: List<Transaction> = emptyList(),
    val accountNames: Map<Long, String> = emptyMap(),
    val accounts: List<Account> = emptyList(),
    /** True until the saved preference arrives, so the placeholder frame never shows figures. */
    val hideAmounts: Boolean = true,
    val reminderDays: Int? = null,
    /** True until the saved preference arrives, so the prompt never flashes. */
    val promptDismissed: Boolean = true,
    val loaded: Boolean = false,
    /** Every debt's status, including loans you gave and plans billed to a card. */
    val debtStatuses: List<DebtStatus> = emptyList(),
    /** Every card account, archived included, with what it owes by the ledger's estimate. */
    val cards: List<CardOwed> = emptyList(),
    val statements: List<StatementStatus> = emptyList(),
    val statementDrafts: List<StatementDraft> = emptyList(),
    val goalStatuses: List<GoalStatus> = emptyList(),
    val suggestions: List<RecurringSuggestion> = emptyList(),
    val priceChanges: List<PriceChange> = emptyList(),
    /** Log entries behind detected bills, by capture ID; only the review screen loads them. */
    val captures: Map<Long, RawCapture> = emptyMap(),
    val logRetentionDays: Int = RawCapture.DEFAULT_RETENTION_DAYS,
) {
    val detected = bills.filter { it.status == TransactionStatus.NEEDS_REVIEW }
    val duePayments = duePayments(bills, debtStatuses, cards, statements, today)
    val groups = duePayments.grouped(today)
    val dueSummary = duePayments.summary(today)
    val attention = dueNeedingAttention(duePayments, bills, today, statementDrafts.size)
    val setAsides = plannedSetAsides(goalStatuses, today, today, today.plus(31, DateTimeUnit.DAY)).distinctBy { it.goal.id }
    fun calendar(from: LocalDate, to: LocalDate) = dueCalendar(bills, payments, debtStatuses, cards, statements, today, from, to)
}

/** What replacing [bill] with [debt] would move: its paid occurrences' expenses. [blockedBy] names another debt an expense is already tied to. */
data class DebtReplacement(val moving: List<Transaction>, val alreadyLinked: List<Transaction>, val blockedBy: String?, val remainingAfterMinor: Long)

internal fun debtReplacement(bill: Bill, payments: List<BillPayment>, transactions: List<Transaction>, target: DebtStatus,
    links: List<DebtPayment>, debts: List<Debt>): DebtReplacement {
    val byId = transactions.inCurrency().associateBy { it.id }
    val candidates = payments.filter { it.billId == bill.id }.mapNotNull { it.transactionId }.distinct().mapNotNull { byId[it] }
    val linkedTo = links.associate { it.transactionId to it.debtId }
    val debtById = debts.associateBy { it.id }
    val moving = mutableListOf<Transaction>()
    val already = mutableListOf<Transaction>()
    var blockedBy: String? = null
    for (t in candidates) {
        val owner = linkedTo[t.id] ?: debts.firstOrNull { it.disbursementTransactionId == t.id }?.id
        when {
            owner == null -> moving += t
            owner == target.debt.id -> already += t
            else -> if (blockedBy == null) blockedBy = debtById[owner]?.name
        }
    }
    val movedMinor = moving.filter { it.status == TransactionStatus.CONFIRMED }.sumOf { it.amountMinor }
    return DebtReplacement(moving, already, blockedBy, target.remainingMinor - movedMinor)
}

/** The accounts a bill can be paid from without opening the editor. */
internal fun List<Account>.payable() = filter { !it.archived && it.currency == Currencies.DEFAULT }

enum class BillReviewAction { DELETE, CONFIRM, ACCOUNT }

class BillsModel(private val bills: BillRepository, private val transactions: TransactionRepository,
                 private val ledger: LedgerRepository, private val preferences: AppPreferences, private val debts: DebtRepository? = null,
                 computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
                 private val statements: CardStatementRepository? = null, goals: GoalRepository? = null,
                 captures: CaptureRepository? = null) : ScreenModel() {
    private val debtStatusFlow = debts?.let { repo ->
        combine(repo.observeDebts(), repo.observePayments(), transactions.observeAll(), localToday()) { d, p, t, today ->
            debtStatuses(d, p, t, today)
        }
    } ?: flowOf(emptyList())
    private val cardData = combine(ledger.observeAccounts(), transactions.observeAll(),
        statements?.observeStatements() ?: flowOf(emptyList()), localToday()) { accounts, rows, list, today ->
        val cards = accountBalances(accounts, rows).filter { it.account.type == AccountType.CARD }.map { CardOwed(it.account, it.estimate) }
        cards to allStatementStatuses(accounts, list, rows, today, TimeZone.currentSystemDefault())
    }
    private val goalStatusFlow = goals?.let { repo ->
        combine(repo.observeGoals(), repo.observeEntries(), preferences.paySchedule, localToday()) { g, e, schedule, today ->
            g.map { GoalStatus(it, e, schedule, today) }
        }
    } ?: flowOf(emptyList())
    private val recurring = combine(transactions.observeAll(), transactions.observePurchaseRefunds(), transactions.observePurchaseShares(),
        bills.observeBills(), bills.observeDismissedSuggestions(), bills.observePayments(), debts?.observePayments() ?: flowOf(emptyList<DebtPayment>()), localToday(),
    ) { values ->
        @Suppress("UNCHECKED_CAST") val rows = values[0] as List<Transaction>
        @Suppress("UNCHECKED_CAST") val refunds = values[1] as List<PurchaseRefund>
        @Suppress("UNCHECKED_CAST") val shares = values[2] as List<PurchaseShare>
        @Suppress("UNCHECKED_CAST") val all = values[3] as List<Bill>
        @Suppress("UNCHECKED_CAST") val dismissed = values[4] as Set<String>
        @Suppress("UNCHECKED_CAST") val billPayments = values[5] as List<BillPayment>
        @Suppress("UNCHECKED_CAST") val debtPayments = values[6] as List<DebtPayment>
        val today = values[7] as LocalDate
        val zone = TimeZone.currentSystemDefault()
        val paid = billPayments.mapNotNull { it.transactionId }.toSet() + debtPayments.map { it.transactionId }
        recurringSuggestions(rows, refunds, shares, all, dismissed, today, zone, paid) to priceChanges(rows, refunds, shares, all, dismissed, zone)
    }
    val state = combine(bills.observeBills(), bills.observePayments(), transactions.observeAll(), ledger.observeAccounts()) { b, p, t, a ->
        val unresolved = t.filter { it.status == TransactionStatus.DUPLICATE }.flatMap { duplicateGroup(it, t) }.map { it.id }.toSet()
        BillsState(bills = b, payments = p, transactions = t.filter { it.id !in unresolved }, accountNames = a.associate { it.id to it.name }, accounts = a, loaded = true)
    }.combine(debtStatusFlow) { s, d -> s.copy(debtStatuses = d) }
        .combine(cardData) { s, (cards, list) -> s.copy(cards = cards, statements = list) }
        .combine(statements?.observeDrafts() ?: flowOf(emptyList())) { s, drafts -> s.copy(statementDrafts = drafts) }
        .combine(goalStatusFlow) { s, g -> s.copy(goalStatuses = g) }
        .combine(recurring) { s, (found, changes) -> s.copy(suggestions = found, priceChanges = changes) }
        .combine(preferences.hideAmounts) { s, hide -> s.copy(hideAmounts = hide) }
        .combine(preferences.billReminderDays) { s, days -> s.copy(reminderDays = days) }
        .combine(preferences.billPromptDismissed) { s, dismissed -> s.copy(promptDismissed = dismissed) }
        .combine(localToday()) { s, day -> s.copy(today = day) }
        .combine(captures.linkedTo(bills.observeBills().map { all -> all.filter { it.status == TransactionStatus.NEEDS_REVIEW }.mapNotNull { it.captureId }.toSet() })) { s, linked -> s.copy(captures = linked) }
        .combine(preferences.logRetentionDays) { s, days -> s.copy(logRetentionDays = days) }
        .flowOn(computeDispatcher).guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), BillsState())

    val reviewAccounts = ledger.observeAccounts().map { it.filterNot { account -> account.archived } }.guarded()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private val mutableReviewBusy = MutableStateFlow(false)
    val reviewBusy = mutableReviewBusy.asStateFlow()
    fun reviewBills(ids: Set<Long>, action: BillReviewAction, accountId: Long? = null, onDone: () -> Unit = {}): kotlinx.coroutines.Job {
        if (ids.isEmpty() || !mutableReviewBusy.compareAndSet(false, true)) return work {}
        return work {
            val selected = transactions.atomically {
                val current = bills.observeBills().first().associateBy { it.id }
                val selected = ids.map { requireNotNull(current[it]?.takeIf { b -> b.status == TransactionStatus.NEEDS_REVIEW }) { "A selected bill changed. Select again." } }
                if (action == BillReviewAction.ACCOUNT) require(ledger.observeAccounts().first().any { it.id == accountId && !it.archived }) { "Choose an active account." }
                selected.forEach { bill -> when (action) {
                    BillReviewAction.DELETE -> bills.delete(bill.id)
                    BillReviewAction.CONFIRM -> bills.confirm(bill.id)
                    BillReviewAction.ACCOUNT -> bills.save(bill.copy(accountId = accountId))
                } }
                selected
            }
            onDone()
            val text = getPluralString(when (action) {
                BillReviewAction.DELETE -> Res.plurals.bills_dismissed
                BillReviewAction.CONFIRM -> Res.plurals.bills_confirmed
                BillReviewAction.ACCOUNT -> Res.plurals.bills_account_assigned
            }, selected.size, selected.size)
            mutableEvents.emit(if (action == BillReviewAction.DELETE) UiEvent.Message(text, retryUndo = true,
                onUndo = { transactions.atomically { selected.forEach { bills.save(it) } } }) else UiEvent.Message(text))
        }.apply { invokeOnCompletion { mutableReviewBusy.value = false } }
    }

    /** [done] reports whether the statement was stored, so the form stays open with its figures when it wasn't. */
    fun confirmStatementDraft(draft: StatementDraft, statement: CardStatement, done: (saved: Boolean) -> Unit) {
        val repo = statements ?: return done(false)
        work {
            var saved = false
            try {
                repo.confirmDraft(draft.id, statement, Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date)
                saved = true
                mutableEvents.emit(UiEvent.Message("Statement saved"))
            } finally { done(saved) }
        }
    }
    fun dismissStatementDraft(draft: StatementDraft) {
        val repo = statements ?: return
        deleting {
            if (repo.observeDrafts().first().none { it.id == draft.id }) return@deleting
            repo.deleteDraft(draft.id)
            mutableEvents.emit(UiEvent.Message(getString(Res.string.statement_draft_dismissed), onUndo = { repo.restoreDraft(draft) }))
        }
    }

    /** Asynchronously confirms or merges the bill and emits a success message; non-cancellation failures become UI messages. */
    fun confirm(bill: Bill) = work {
        bills.confirm(bill.id)
        mutableEvents.emit(UiEvent.Message(getString(Res.string.bill_confirmed, bill.name)))
    }
    /** Deletes the bill and emits Undo to restore the supplied bill, without its payment history; non-cancellation failures become UI messages. */
    fun dismiss(bill: Bill) = deleting {
        if (bills.observeBills().first().none { it.id == bill.id }) return@deleting
        bills.delete(bill.id)
        mutableEvents.emit(UiEvent.Message(getString(Res.string.bill_dismissed, bill.name), onUndo = { bills.save(bill) }))
    }
    private val mutableRecording = MutableStateFlow(false)
    val recording = mutableRecording.asStateFlow()
    /**
     * Records a new confirmed expense that pays [billId]'s occurrence on [due], with the same Undo as the editor.
     * Both commit together or neither does. Calls made while one is running are ignored.
     * [done] gets null once saved, else why nothing was written.
     */
    fun record(billId: Long, due: LocalDate, accountId: Long?, date: LocalDate, done: (error: String?) -> Unit): Job {
        if (!mutableRecording.compareAndSet(false, true)) return work {}
        return work {
            var error: String? = SAVE_FAILED
            try {
                val now = Clock.System.now()
                val zone = TimeZone.currentSystemDefault()
                val (name, savedId, paymentId) = transactions.atomically {
                    val bill = requireNotNull(bills.byId(billId)?.takeIf {
                        it.status == TransactionStatus.CONFIRMED && it.replacedByDebtId == null }) { BILL_CHANGED }
                    val account = requireNotNull(ledger.observeAccounts().first().payable().find { it.id == accountId }) { "Choose an account." }
                    val categoryId = ledger.observeCategories().first().find { it.type == TransactionType.EXPENSE && it.name == bill.category }?.id
                    val savedId = transactions.upsert(Transaction(title = bill.name.trim(), amountMinor = bill.amountMinor,
                        type = TransactionType.EXPENSE, status = TransactionStatus.CONFIRMED, category = bill.category, categoryId = categoryId,
                        // The editor's convention: a picked day has no time of its own.
                        occurredAt = if (date == now.toLocalDateTime(zone).date) now else date.atStartOfDayIn(zone),
                        createdAt = now, sourceApp = null, captureId = null, accountId = account.id, currency = account.currency))
                    val paymentId = bills.settle(billId, due, savedId)
                    require(paymentId >= 0) { BILL_CHANGED }
                    Triple(bill.name, savedId, paymentId)
                }
                error = null
                mutableEvents.emit(UiEvent.Message("$name marked paid", onUndo = { bills.unsettle(paymentId); transactions.delete(savedId) }))
            } catch (e: IllegalArgumentException) {
                error = e.message
                throw e
            } finally { done(error) }
        }.apply { invokeOnCompletion { mutableRecording.value = false } }
    }
    /** The user's tap is the confirmation, so a NEEDS_REVIEW expense is confirmed as it is linked. */
    fun link(bill: Bill, due: LocalDate, transaction: Transaction) = work {
        val current = requireNotNull(transactions.byId(transaction.id)) { "This transaction no longer exists." }
        require(!duplicateGroup(current, transactions.observeAll().first()).requiresDuplicateResolution() &&
            !transactions.duplicateGroupOf(current.id).requiresDuplicateResolution()) {
            "Resolve this duplicate group before linking a bill payment."
        }
        val review = transaction.status == TransactionStatus.NEEDS_REVIEW
        val paymentId = bills.settle(bill.id, due, transaction.id)
        if (paymentId < 0) return@work
        try {
            if (review) transactions.upsert(transaction.copy(status = TransactionStatus.CONFIRMED))
        } catch (e: Exception) {
            withContext(NonCancellable) { bills.unsettle(paymentId) }
            throw e
        }
        if (review) recordConfirmation(transaction.sourceApp, transaction.type)
        mutableEvents.emit(UiEvent.Message("${bill.name} marked paid", onUndo = {
            bills.unsettle(paymentId)
            if (review) transactions.upsert(transaction)
        }))
    }
    /** Asynchronously records the occurrence as skipped and offers Undo; non-cancellation failures become UI messages. */
    fun skip(bill: Bill, due: LocalDate) = work { settle(bill, due, null, "${bill.name} skipped") {} }
    /**
     * Records a payment or skip and emits [text] with Undo that reverses it before calling [undoExtra].
     * A rejected occurrence emits nothing. Repository failures propagate to the caller.
     */
    private suspend fun settle(bill: Bill, due: LocalDate, transactionId: Long?, text: String, undoExtra: suspend () -> Unit) {
        val paymentId = bills.settle(bill.id, due, transactionId)
        if (paymentId < 0) return
        mutableEvents.emit(UiEvent.Message(text, onUndo = { bills.unsettle(paymentId); undoExtra() }))
    }
    /** Creates a confirmed bill from the suggestion on the person's approval; Undo deletes it. */
    fun approve(suggestion: RecurringSuggestion): kotlinx.coroutines.Job {
        // Tapping twice before the list refreshes must not add two bills.
        if (!approving.add(suggestion.key)) return work {}
        return work {
            val name = normalizeMerchant(suggestion.name)
            if (bills.observeBills().first().any { normalizeMerchant(it.name) == name }) return@work
            val id = bills.save(suggestion.toBill(Clock.System.now()))
            mutableEvents.emit(UiEvent.Message("${suggestion.name} bill added", onUndo = { bills.delete(id) }))
        }.apply { invokeOnCompletion { approving.remove(suggestion.key) } }
    }
    private val approving = mutableSetOf<String>()
    /** Hides the suggestion or price-change hint with Undo; the bill and ledger are untouched. */
    fun dismissSuggestion(key: String) = work {
        bills.dismissSuggestion(key)
        mutableEvents.emit(UiEvent.Message("Suggestion dismissed", onUndo = { bills.restoreSuggestion(key) }))
    }
    /** Sets the bill's amount to its latest charge on approval, keeping its schedule; Undo restores the old amount. */
    fun updateAmount(change: PriceChange) = work {
        val current = requireNotNull(bills.byId(change.bill.id)) { "This bill no longer exists." }
        bills.save(current.copy(amountMinor = change.chargedMinor))
        // Undo restores only the amount, so a payment or skip recorded meanwhile keeps its settled count.
        mutableEvents.emit(UiEvent.Message("${current.name} amount updated", onUndo = {
            bills.byId(current.id)?.let { bills.save(it.copy(amountMinor = current.amountMinor)) }
        }))
    }
    /** One day before is the default; the lead time can be changed in Settings. */
    fun turnOnReminders() = work { preferences.setBillReminderDays(1) }
    /** Persists dismissal of the reminder prompt asynchronously; non-cancellation failures become UI messages. */
    fun dismissPrompt() = work { preferences.setBillPromptDismissed(true) }
}

data class BillEditorState(
    val original: Bill? = null, val name: String = "", val amount: String = "",
    val due: LocalDate = today(), val repeat: BillRepeat = BillRepeat.MONTHLY,
    val category: String = "Bills", val accountId: Long? = null,
    /** Schedule text exactly as typed; [scheduled] parses and checks it. */
    val statementDay: String = "", val daysAfter: String = "", val windowDays: String = "",
    /** The latest paid or skipped due date of [original]; a changed schedule must start after it. */
    val lastRecorded: LocalDate? = null,
    val nameError: String? = null, val amountError: String? = null, val error: String? = null, val scheduleError: String? = null,
    val ready: Boolean = false, val saving: Boolean = false,
    val categories: List<String> = emptyList(), val accounts: List<Account> = emptyList(),
    val categoryIds: Map<String, Long> = emptyMap(),
    val categoryParents: Map<String, String> = emptyMap(),
    /** The linked capture's body; null when it was not retained or the bill has no capture. Never saved with drafts. */
    val sourceText: String? = null,
    private val baseline: List<Any?>? = null,
) {
    val reviewing get() = original?.status == TransactionStatus.NEEDS_REVIEW
    val dirty get() = baseline != null && baseline != fields()
    private fun fields() = listOf(name, amount, due, repeat, category, accountId, statementDay, daysAfter, windowDays)
    /** Takes the current fields as the unedited ones. */
    fun asLoaded() = copy(baseline = fields())

    /**
     * The schedule fields as a bill whose start is its first due date on or after [due]; name and amount are
     * placeholders. Fails with a person-readable message when a schedule field is out of range.
     */
    fun scheduled(): Result<Bill> = runCatching {
        val statement = repeat == BillRepeat.STATEMENT
        val bill = Bill(name = "-", amountMinor = 1, startsOn = due, repeat = repeat, status = TransactionStatus.CONFIRMED,
            createdAt = Instant.fromEpochMilliseconds(0),
            statementDay = if (statement) statementDay.trim().toIntOrNull() else null,
            daysAfterStatement = if (statement) daysAfter.trim().toIntOrNull() ?: 0 else 0,
            windowDays = windowDays.trim().ifEmpty { "0" }.toIntOrNull() ?: -1)
        bill.validate()
        bill.copy(startsOn = bill.occurrence(0))
    }

    /** True when [plan] leaves [original]'s due dates alone, so saving keeps its anchor and month-end days. */
    fun keepsOriginalSchedule(plan: Bill): Boolean = original?.let { o ->
        plan.startsOn == (o.nextDue ?: o.startsOn) && !o.copy(startsOn = plan.startsOn).scheduleDiffers(plan)
    } ?: false

    /** The due dates saving would produce next: the original series when its schedule is untouched. */
    fun previewDates(): List<Pair<LocalDate, LocalDate>>? = scheduled().getOrNull()?.let { plan ->
        val o = original
        val (series, from) = if (o != null && keepsOriginalSchedule(plan)) o.copy(windowDays = plan.windowDays) to o.settled else plan to 0
        series.preview(from = from).map { series.windowStart(it) to it }
    }
}

class BillEditorModel(private val bills: BillRepository, ledger: LedgerRepository, id: Long, prefillDue: LocalDate? = null,
                      private val savedState: SavedStateHandle? = null, private val savedKey: String = "bill-draft:$id",
                      private val captures: CaptureRepository? = null, private val categoryPreferences: AppPreferences? = null,
                      private val transactions: TransactionRepository? = null, private val debts: DebtRepository? = null) : ScreenModel() {
    private val mutableState = MutableStateFlow(BillEditorState())
    val state = mutableState.asStateFlow()
    val replaceableDebts: StateFlow<List<DebtStatus>> = run {
        val txs = transactions
        val repo = debts
        if (txs == null || repo == null) flowOf(emptyList<DebtStatus>())
        else combine(repo.observeDebts(), repo.observePayments(), txs.observeAll(), localToday()) { d, p, t, day ->
            debtStatuses(d, p, t, day).filter { it.debt.direction == DebtDirection.I_OWE && !it.debt.billedToCard }
                .sortedBy { it.debt.name.lowercase() }
        }
    }.guarded().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    private suspend fun replacementFor(bill: Bill, target: DebtStatus): DebtReplacement {
        val repo = requireNotNull(debts) { "Loans aren't available." }
        return debtReplacement(bill, bills.observePayments().first(), requireNotNull(transactions) { "Loans aren't available." }.observeAll().first(), target,
            repo.observePayments().first(), repo.observeDebts().first())
    }
    private suspend fun targetStatus(debtId: Long): DebtStatus? {
        val repo = debts ?: return null
        val debt = repo.byId(debtId) ?: return null
        return debtStatuses(listOf(debt), repo.observePayments().first(), requireNotNull(transactions) { "Loans aren't available." }.observeAll().first(), today()).single()
    }
    /** What replacing [bill] with the debt would move, from current data; null when the debt no longer exists. */
    suspend fun previewReplacement(bill: Bill, debtId: Long): DebtReplacement? = targetStatus(debtId)?.let { replacementFor(bill, it) }
    /** Links the bill's paid expenses to the debt and hides the bill, atomically. No Undo. */
    fun replaceWithDebt(bill: Bill, debtId: Long, onDone: () -> Unit = {}) = work {
        val repo = requireNotNull(debts) { "Loans aren't available." }
        val txs = requireNotNull(transactions) { "Loans aren't available." }
        var name = ""
        txs.atomically {
            val status = targetStatus(debtId)
            require(status != null && status.debt.direction == DebtDirection.I_OWE && !status.debt.billedToCard) { "Choose a loan you owe that isn't billed to a card." }
            val replacement = replacementFor(bill, status)
            require(replacement.blockedBy == null) { "An expense on this bill is already linked to ${replacement.blockedBy}. Unlink it there first." }
            replacement.moving.forEach { repo.link(debtId, it.id) }
            bills.markReplaced(bill.id, debtId)
            name = status.debt.name
        }
        onDone()
        mutableEvents.emit(UiEvent.Message("${bill.name} replaced by $name"))
    }
    private var keepDraft = true
    private fun discardSavedDraft() { keepDraft = false; savedState?.remove<SavedState>(savedKey) }
    private var explicitCategory: String? = null
    private var categoryRecords: List<Category> = emptyList()
    fun chooseCategory(name: String) {
        // Marked before the edit so the draft written for that state change carries the choice.
        explicitCategory = name
        edit(category = name)
        // Re-picking the current category changes no state, so the collector below would not record the choice.
        if (keepDraft && state.value.ready) savedState?.set(savedKey, state.value.toSavedDraft(explicitCategory))
    }
    private var initialized = false
    init {
        viewModelScope.launch {
            flow {
                if (!initialized) {
                    ledger.initialize()
                    val bill = if (id == 0L) null else bills.byId(id)
                    if (id != 0L && bill == null) { mutableState.value = BillEditorState(error = "Bill no longer exists."); emit(Unit); return@flow }
                    mutableState.value = BillEditorState(bill, bill?.name.orEmpty(), bill?.let { amountText(it.amountMinor) }.orEmpty(),
                        due = bill?.let { it.nextDue ?: it.startsOn } ?: prefillDue ?: today(), repeat = bill?.repeat ?: BillRepeat.MONTHLY,
                        category = bill?.category ?: "Bills", accountId = bill?.accountId,
                        statementDay = bill?.statementDay?.toString().orEmpty(),
                        daysAfter = bill?.takeIf { it.repeat == BillRepeat.STATEMENT }?.daysAfterStatement?.toString().orEmpty(),
                        windowDays = bill?.windowDays?.takeIf { it > 0 }?.toString().orEmpty(),
                        lastRecorded = bill?.let { b -> bills.observePayments().first().filter { it.billId == b.id }.maxOfOrNull { it.dueOn } },
                        ready = true).asLoaded()
                    savedState?.get<SavedState>(savedKey)?.let { draft ->
                        val loaded = state.value
                        mutableState.value = loaded.withSavedDraft(draft)
                        // withSavedDraft hands back the same instance when it rejects the draft; its choice is dropped with it.
                        if (state.value !== loaded) explicitCategory = draft.explicitBillCategory()
                    }
                    // Follows the log so a purged capture or turning raw-text retention off hides the body immediately.
                    val linked = bill?.captureId
                    if (linked != null && captures != null) viewModelScope.launch {
                        captures.observeLog().map { log -> log.find { it.id == linked }?.body }.catch { emit(null) }.distinctUntilChanged()
                            .collect { body -> mutableState.update { it.copy(sourceText = body) } }
                    }
                    if (savedState != null) viewModelScope.launch {
                        state.filter { it.ready }.collect { if (keepDraft) savedState[savedKey] = it.toSavedDraft(explicitCategory) }
                    }
                    initialized = true
                }
                combine(ledger.observeCategories(), ledger.observeAccounts()) { categories, accounts ->
                    categoryRecords = categories.filter { it.type == TransactionType.EXPENSE && !it.archived }
                    categoryRecords.map { it.name } to accounts
                }.collect { (categories, accounts) ->
                    mutableState.value = state.value.copy(categories = categories, categoryIds = categoryRecords.associate { it.name to it.id },
                        categoryParents = categoryRecords.mapNotNull { c -> categoryRecords.find { it.id == c.parentId }?.let { c.name to it.name } }.toMap(), accounts = accounts.filter { it.currency == Currencies.DEFAULT && (!it.archived || it.id == state.value.accountId) })
                    emit(Unit)
                }
            }.guarded().collect()
        }
    }
    /** Updates bill editor fields and clears inline errors without saving. */
    fun edit(name: String = state.value.name, amount: String = state.value.amount, due: LocalDate = state.value.due,
             repeat: BillRepeat = state.value.repeat, category: String = state.value.category, accountId: Long? = state.value.accountId,
             statementDay: String = state.value.statementDay, daysAfter: String = state.value.daysAfter, windowDays: String = state.value.windowDays) {
        mutableState.value = state.value.copy(name = name, amount = amount, due = due, repeat = repeat, category = category,
            accountId = accountId, statementDay = statementDay, daysAfter = daysAfter, windowDays = windowDays,
            nameError = null, amountError = null, error = null, scheduleError = null)
    }
    /**
     * Builds a bill from the editor, setting inline errors and returning null for a blank name or an
     * invalid amount (including nonpositive, overflowing, or more than two decimal places).
     * Changing the due date or schedule re-anchors the series at its first due date on or after the chosen date,
     * which must come after [BillEditorState.lastRecorded]; that and changing the window reset the reminder marker.
     */
    private fun build(): Bill? {
        val s = state.value
        val amount = parseAmountMinor(s.amount)
        val plan = s.scheduled()
        if (s.name.isBlank() || amount == null || plan.isFailure) {
            mutableState.value = s.copy(nameError = if (s.name.isBlank()) "Add a bill name." else null,
                amountError = if (amount == null) "Enter an amount above zero, with at most two decimal places." else null,
                scheduleError = plan.exceptionOrNull()?.message)
            return null
        }
        val schedule = plan.getOrThrow()
        val original = s.original ?: return schedule.copy(name = s.name.trim(), amountMinor = amount, category = s.category,
            accountId = s.accountId, createdAt = Clock.System.now())
        val moved = !s.keepsOriginalSchedule(schedule)
        val next = original.copy(name = s.name.trim(), amountMinor = amount, category = s.category, accountId = s.accountId,
            repeat = schedule.repeat, statementDay = schedule.statementDay, daysAfterStatement = schedule.daysAfterStatement,
            windowDays = schedule.windowDays, startsOn = if (moved) schedule.startsOn else original.startsOn,
            remindedFor = if (moved || schedule.windowDays != original.windowDays) null else original.remindedFor)
        runCatching { requireScheduleAfterHistory(original, next, s.lastRecorded) }.onFailure {
            mutableState.value = s.copy(scheduleError = it.message)
            return null
        }
        return next
    }
    /**
     * Validates fields, then runs [action] asynchronously if loaded and idle. On success, navigates to
     * Bills and shows the returned message. Non-cancellation failures become UI messages; the saving
     * flag is cleared when the action finishes or throws.
     */
    private fun finish(action: suspend (Bill) -> String) {
        val bill = build() ?: return
        if (!state.value.ready || state.value.saving) return
        mutableState.value = state.value.copy(saving = true)
        work {
            try {
                val text = action(bill)
                if (explicitCategory == bill.category) {
                    categoryPreferences.rememberCategory(categoryRecords.find { it.name == bill.category }?.id)
                    explicitCategory = null
                }
                discardSavedDraft()
                mutableEvents.emit(UiEvent.Navigate("bills"))
                mutableEvents.emit(UiEvent.Message(text))
            } finally { mutableState.value = state.value.copy(saving = false) }
        }
    }
    /** Validates and saves the bill asynchronously, then returns to Bills; non-cancellation failures become UI messages. */
    fun save() = finish { bills.save(it); "${it.name} saved" }
    /** Saves the edits, then confirms; confirming may update an existing bill from the same app instead. */
    fun confirm() = finish { bills.confirm(bills.save(it)); "${it.name} bill confirmed" }
    fun dismiss() = deleting {
        val bill = state.value.original?.takeIf { b -> bills.observeBills().first().any { it.id == b.id } } ?: return@deleting
        bills.delete(bill.id)
        discardSavedDraft()
        mutableEvents.emit(UiEvent.Navigate("bills"))
        mutableEvents.emit(UiEvent.Message(getString(Res.string.bill_dismissed, bill.name), onUndo = { bills.save(bill) }))
    }
    fun delete() = work {
        val bill = state.value.original ?: return@work
        bills.delete(bill.id)
        discardSavedDraft()
        mutableEvents.emit(UiEvent.Navigate("bills"))
        mutableEvents.emit(UiEvent.Message("${bill.name} deleted"))
    }
}

/** [checked] counts every enabled app, not just those matching [query]. */
data class AllowListState(
    val apps: List<AllowedApp> = emptyList(), val query: String = "", val finance: Boolean = false,
    val checked: Int = 0, val suggestions: List<AllowedApp> = emptyList(), val selectedPackage: String? = null,
    /** Installed apps the catalog knows, with their catalog entry. */
    val suggested: Map<String, CatalogApp> = emptyMap(),
    val categories: List<Category> = emptyList(), val accountApps: Set<String> = emptySet(),
)
private data class AppSearch(val query: String = "", val selectedPackage: String? = null)
/** In finance mode, only allowed apps are eligible, including search suggestions. */
@OptIn(kotlinx.coroutines.FlowPreview::class)
class AllowListModel(private val repository: AllowListRepository, private val catalog: AppCatalogRepository,
    private val finance: Boolean = false, private val ledger: LedgerRepository? = null, private val categoryPreferences: AppPreferences? = null) : ScreenModel() {
    private val search = MutableStateFlow(AppSearch())
    // Keep initial enabled packages pinned until this model is recreated.
    private var pinned: Set<String>? = null
    val state = combine(repository.observeInstalled(), search,
        search.debounce { if (it.query.isBlank() || it.selectedPackage != null) 0L else 150L }, catalog.observe()) { all, current, settled, known ->
        val apps = if (finance) all.filter { it.listening } else all
        val p = pinned ?: apps.filter { it.isChecked() }.map { it.packageName }.toSet().also { if (apps.isNotEmpty()) pinned = it }
        val q = settled.query.trim()
        val matching = apps.filter { q.isBlank() || it.label.contains(q, true) || it.packageName.contains(q, true) }
        val visible = if (current.selectedPackage != null) apps.filter { it.packageName == current.selectedPackage } else matching
        val suggestions = if (current == settled && q.isNotBlank() && settled.selectedPackage == null)
            matching.sortedWith(compareBy<AllowedApp> { !it.label.startsWith(q, true) }
                .thenBy { it.label.lowercase() }.thenBy { it.packageName }).take(5) else emptyList()
        val byPackage = known.associateBy { it.packageName }
        val suggested = apps.mapNotNull { a -> byPackage[a.packageName]?.let { a.packageName to it } }.toMap()
        AllowListState(visible.sortedWith(compareBy({ it.packageName !in p }, { it.packageName !in suggested })), settled.query, finance,
            apps.count { it.isChecked() }, suggestions, current.selectedPackage, suggested)
    }.combine(ledger?.observeCategories() ?: flowOf(emptyList())) { state, categories ->
        state.copy(categories = categories.filter { !it.archived && it.type == TransactionType.EXPENSE })
    }.combine(ledger?.observeAccounts() ?: flowOf(emptyList())) { state, accounts ->
        state.copy(accountApps = accounts.flatMap { it.linkedApps }.toSet())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AllowListState(finance = finance))
    fun setCategory(packageName: String, name: String?, onResult: (String?) -> Unit = {}) = work {
        try {
            val app = requireNotNull(repository.observeAll().first().find { it.packageName == packageName }) { "App no longer exists." }
            require(app.listening && !app.finance && packageName !in state.value.accountApps) { "Choose an allowed non-finance app." }
            val category = name?.let { value ->
                val categories = ledger?.observeCategories()?.first().orEmpty()
                categories.find { it.name.equals(value, true) && it.type == TransactionType.EXPENSE }?.let {
                    require(!it.archived) { "${it.name} is archived. Restore it in Categories or choose another category." }
                    it.id
                }
                    ?: run {
                        require(value == app.suggestedCategory()) { "Choose an active expense category." }
                        checkNotNull(ledger).saveCategory(Category(name = value, type = TransactionType.EXPENSE))
                    }
            }
            repository.setCategory(packageName, category)
            if (category != app.categoryId) categoryPreferences.rememberCategory(category)
            onResult(null)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            onResult(if (e is IllegalArgumentException) e.message ?: "Choose an active expense category."
                else "Couldn't save category. Try again.")
            throw e
        }
    }
    fun AllowedApp.isChecked() = if (this@AllowListModel.finance) finance else listening
    fun setMessagingSettings(packageName: String, unverifiedSource: Boolean, blockedSenderLabels: List<String>, onResult: (String?) -> Unit = {}) = work {
        try {
            val app = requireNotNull(repository.observeAll().first().find { it.packageName == packageName }) { "App is no longer available." }
            require(app.listening) { "Enable capture for this app before changing its messaging safeguards." }
            val labels = blockedSenderLabels.map(String::trim).filter(String::isNotBlank)
            require(labels.all { it.length <= MAX_BLOCKED_SENDER_LABEL_LENGTH }) { "Sender labels must be 128 characters or fewer." }
            repository.setMessagingSettings(packageName, unverifiedSource, labels)
            onResult(null)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            onResult(if (e is IllegalArgumentException) e.message ?: "Check the sender labels."
                else "Couldn't save messaging safeguards. Try again.")
            throw e
        }
    }
    fun toggle(app: AllowedApp) = work {
        val known = catalog.observe().value.find { it.packageName == app.packageName }?.takeIf { it.finance }
        if (finance) {
            repository.setFinance(app.packageName, !app.finance)
            // This model has no ledger, so the setup screen decides what is already present.
            if (!app.finance && known != null) mutableEvents.emit(UiEvent.Navigate("setup-accounts?apps=${app.packageName}"))
        } else {
            repository.setListening(app.packageName, !app.listening)
            if (!app.listening && known != null) {
                repository.setFinance(app.packageName, true)
                mutableEvents.emit(UiEvent.Navigate("setup-accounts?apps=${app.packageName}"))
            }
        }
    }
    fun search(value: String) { search.value = AppSearch(value) }
    fun selectSuggestion(packageName: String) {
        if (state.value.suggestions.any { it.packageName == packageName } && search.value.query == state.value.query)
            search.value = search.value.copy(selectedPackage = packageName)
    }
}
/** First run finishes in the ledger, or account creation for manual entry. */
class OnboardingModel(private val preferences: AppPreferences) : ScreenModel() {
    /**
     * Persists onboarding completion, then opens Home or manual account setup.
     * Save failures become UI messages through [work]; cancellation is preserved.
     */
    fun finish(manual: Boolean = false) = work {
        preferences.completeOnboarding()
        mutableEvents.emit(UiEvent.Navigate(if (manual) "account/0" else "home"))
    }
}

/** Recommendation storage must never turn a committed ledger operation into a failed save. */
private suspend fun AppPreferences?.rememberCategory(id: Long?) {
    if (this == null || id == null) return
    try { rememberCategoryChoice(id) }
    catch (e: CancellationException) { throw e }
    catch (_: Exception) { /* The ledger save has already committed; leave history unchanged. */ }
}
