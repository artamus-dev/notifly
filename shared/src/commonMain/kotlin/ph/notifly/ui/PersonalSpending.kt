package ph.notifly.ui

import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.Transaction
import ph.notifly.domain.model.personalSpendingRows
import ph.notifly.domain.repository.DebtRepository
import ph.notifly.domain.repository.TransactionRepository

/** Reporting and mission views use adjusted copies; the ledger retains gross cash flows. */
fun TransactionRepository.observePersonalSpending(debts: DebtRepository? = null, rows: Flow<List<Transaction>> = observeAll(),
                                                  keepZeroPayments: Boolean = false) =
    combine(rows, observePurchaseShares(), observePurchaseRefunds(), debts?.observePayments() ?: flowOf(emptyList())) {
        transactions, shares, refunds, payments -> personalSpendingRows(transactions, shares, refunds, payments, keepZeroPayments)
    }
