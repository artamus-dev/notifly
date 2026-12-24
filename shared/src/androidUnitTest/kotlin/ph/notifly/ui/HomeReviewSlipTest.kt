package ph.notifly.ui

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.datetime.LocalDate
import org.junit.Test
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.*
import kotlin.test.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

@OptIn(ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)
class HomeReviewSlipTest {
    private fun row(id: Long, status: TransactionStatus = TransactionStatus.NEEDS_REVIEW, account: Long = 1) = Transaction(id = id,
        title = "[TEST] row $id", amountMinor = 100L, type = TransactionType.EXPENSE, status = status, category = "Other",
        occurredAt = Clock.System.now(), sourceApp = null, captureId = null, accountId = account)

    @Test fun readyRowsLeadInQueueOrderThenRowsNeedingAnAnswer() {
        val state = TransactionsState(rows = listOf(row(-1), row(4), row(3), row(2)), accountIssueIds = setOf(-1L, 3L),
            duplicateIds = setOf(2L))
        assertEquals(listOf(4L, -1L, 3L, 2L), slipOrder(state).map { it.id })
        assertTrue(slipOrder(TransactionsState()).isEmpty())
    }

    @Test fun laterMovesOnWrapsAfterTheLastAndIgnoresRowsThatAreGone() {
        val slip = ReviewSlip()
        val order = listOf(row(1), row(2), row(3))
        assertNull(slip.current(emptyList()))
        val seen = List(5) { slip.current(order)!!.id.also { slip.later(order) } }
        assertEquals(listOf(1L, 2L, 3L, 1L, 2L), seen)
        assertEquals(3L, slip.current(order)!!.id)
        assertEquals(1L, slip.current(order.dropLast(1))!!.id)
        val one = listOf(row(9))
        slip.later(one)
        assertEquals(9L, slip.current(one)!!.id)
    }

    @Test fun onlyAStoredRowThatIsNoDuplicateAndHasAnAccountCanBeConfirmed() {
        val accounts = listOf(Account(1, "[TEST] wallet", AccountType.WALLET))
        assertEquals(SlipAction.CONFIRM, slipAction(row(1), emptySet(), accounts))
        assertEquals(SlipAction.REVIEW_DUPLICATE, slipAction(row(1), setOf(1L), accounts))
        assertEquals(SlipAction.REVIEW_DUPLICATE, slipAction(row(-1, account = 0), setOf(-1L), accounts))
        // A draft with no open account is answered first; one that has an account is finished in its editor.
        assertEquals(SlipAction.NEEDS_ACCOUNT, slipAction(row(-1, account = 0), emptySet(), accounts))
        assertEquals(SlipAction.OPEN_DRAFT, slipAction(row(-1), emptySet(), accounts))
        assertEquals(SlipAction.OPEN_DRAFT, slipAction(row(-1, account = 0).copy(type = TransactionType.TRANSFER), emptySet(), accounts))
    }

    private class Harness(scope: TestScope) {
        val time = TestTimeSource()
        val transactions = DemoTransactions()
        private val store = object : DataStore<Preferences> {
            val state = MutableStateFlow(emptyPreferences())
            override val data = state
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                transform(state.value).also { state.value = it }
        }
        val model = HomeModel(transactions, DemoAllowList(), AppPreferences(store), DemoLedger(transactions),
            computeDispatcher = StandardTestDispatcher(scope.testScheduler), slipTime = time)
        val messages = mutableListOf<UiEvent.Message>()
        init {
            scope.backgroundScope.launch(UnconfinedTestDispatcher(scope.testScheduler)) {
                model.events.collect { if (it is UiEvent.Message) messages += it }
            }
        }
        suspend fun pending() = transactions.observeAll().first().filter { it.status == TransactionStatus.NEEDS_REVIEW }
    }

    private fun slipTest(block: suspend TestScope.(Harness) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val h = Harness(this)
        try {
            h.transactions.observeAll().first().forEach { h.transactions.delete(it.id) }
            repeat(3) { h.transactions.upsert(row(0)) }
            runCurrent()
            block(h)
        } finally { h.model.viewModelScope.cancel(); runCurrent(); Dispatchers.resetMain() }
    }

    @Test fun aSecondTapWhileSavingOrWhileTheSlipChangesConfirmsNothingElse() = slipTest { h ->
        val slip = h.model.slip
        val order = h.pending()
        val first = slip.current(order)!!
        slip.show(first)
        h.model.confirmSlip(first)
        assertEquals(3, h.pending().size, "A slip that has just appeared ignores the tap")
        h.time += 1.seconds
        h.model.confirmSlip(first)
        h.model.confirmSlip(first)
        val next = order[1]
        slip.show(next)
        h.time += 1.seconds
        h.model.confirmSlip(next)
        runCurrent()
        assertEquals(order.drop(1).map { it.id }.toSet(), h.pending().map { it.id }.toSet())
        assertEquals(1, h.messages.size)
        // Saved, but the slip under the finger has only just changed.
        h.time += 100.milliseconds
        h.model.confirmSlip(next)
        runCurrent()
        assertEquals(2, h.pending().size)
        h.time += 1.seconds
        h.model.confirmSlip(next)
        runCurrent()
        assertEquals(listOf(order[2].id), h.pending().map { it.id })
    }

    @Test fun undoBringsTheConfirmedSlipBackIntoViewEvenAfterLater() = slipTest { h ->
        val slip = h.model.slip
        val order = h.pending()
        slip.later(order)
        val second = slip.current(order)!!
        assertEquals(order[1].id, second.id)
        assertEquals(order, h.pending(), "Later changes no data")
        slip.show(second)
        h.time += 1.seconds
        h.model.confirmSlip(second)
        runCurrent()
        assertNotEquals(second.id, slip.current(h.pending())!!.id)
        h.messages.single().onUndo!!()
        runCurrent()
        assertEquals(second.id, slip.current(h.pending())!!.id)
        assertEquals(3, h.pending().size)
    }

    @Test fun confirmingAnOutdatedSlipKeepsTheChoiceJustSaved() = slipTest { h ->
        val shown = h.model.slip.current(h.pending())!!
        h.model.slip.show(shown)
        h.time += 1.seconds
        val chosen = shown.copy(category = "[TEST] picked", accountId = 2)
        h.transactions.upsert(chosen)
        h.model.confirmSlip(shown)
        runCurrent()
        assertEquals(chosen.copy(status = TransactionStatus.CONFIRMED), h.transactions.byId(shown.id))
        h.messages.single().onUndo!!()
        runCurrent()
        assertEquals(chosen, h.transactions.byId(shown.id))
    }

    @Test fun payOpensTheSheetForABillAndTheFormForADebtOrCard() {
        val today = LocalDate(2026, 12, 24)
        val due = LocalDate(2026, 12, 21)
        val bill = Bill(id = 7, name = "[TEST] loan", amountMinor = 260_000, startsOn = due, repeat = BillRepeat.MONTHLY,
            status = TransactionStatus.CONFIRMED, createdAt = Clock.System.now())
        val line = BillDuePayment(bill, due, chargedToCard = false).toNextBill(today)
        assertEquals(NextBill("[TEST] loan", 260_000, -3, 7, due), line)
        val card = CardDuePayment(Account(2, "[TEST] card", AccountType.CARD), due, 500, null).toNextBill(today)
        assertNull(card.billId)
        assertEquals("pay-card/2?amount=500", card.payRoute)
        val debt = Debt(id = 9, name = "[TEST] debt", direction = DebtDirection.entries.first(), kind = DebtKind.INSTALLMENT,
            principalMinor = 520_000, totalPayableMinor = 520_000, installmentMinor = 260_000,
            installmentCount = 2, repeat = BillRepeat.MONTHLY, firstDueOn = due, createdAt = Clock.System.now())
        val installment = debtPaymentsDue(debtStatuses(listOf(debt), emptyList(), emptyList(), today)).single()
            .let { (status, next) -> InstallmentDuePayment(status, next) }.toNextBill(today)
        assertNull(installment.billId)
        assertEquals("pay-debt/9", installment.payRoute)
    }

    @Test fun homeShowsTheFirstAccountsUntilAllAreAskedFor() {
        val accounts = (1L..9L).map { AccountBalance(Account(it, "[TEST] $it", AccountType.WALLET), it) }
        assertEquals((1L..HOME_ACCOUNT_LIMIT).toList(), homeVisibleAccounts(accounts, showAll = false, reordering = false).map { it.account.id })
        assertEquals(accounts, homeVisibleAccounts(accounts, showAll = true, reordering = false))
        assertEquals(accounts, homeVisibleAccounts(accounts, showAll = false, reordering = true))
        assertEquals(accounts.take(2), homeVisibleAccounts(accounts.take(2), showAll = false, reordering = false))
        assertTrue(homeVisibleAccounts(emptyList(), showAll = false, reordering = false).isEmpty())
    }
}
