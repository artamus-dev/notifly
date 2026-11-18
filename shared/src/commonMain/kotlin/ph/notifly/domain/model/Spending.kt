package ph.notifly.domain.model

/** Reporting values retain the purchase date; the original rows remain available for account balances. */
fun personalSpendingRows(
    rows: List<Transaction>, shares: List<PurchaseShare>, refunds: List<PurchaseRefund>,
    payments: List<DebtPayment> = emptyList(), keepZeroPayments: Boolean = false,
): List<Transaction> {
    val confirmed = rows.filter { it.status == TransactionStatus.CONFIRMED }.map { it.id }.toSet()
    val validRefunds = refunds.filter { it.purchaseId in confirmed && it.refundTransactionId in confirmed }
    val shareByPurchase = shares.groupBy { it.purchaseId }
    val refundByPurchase = validRefunds.groupBy { it.purchaseId }
    val refundIds = validRefunds.map { it.refundTransactionId }.toSet()
    val shareDebtIds = shares.map { it.debtId }.toSet()
    val repayments = payments.filter { it.debtId in shareDebtIds }.groupBy { it.transactionId }
    return rows.filterNot { it.id in refundIds }.mapNotNull { original ->
        var row = original
        repayments[row.id]?.let { links ->
            var remainder = row.amountMinor
            links.forEach { remainder -= (it.creditedMinor ?: row.amountMinor).coerceIn(0, remainder) }
            if (remainder == 0L && !keepZeroPayments) return@mapNotNull null
            row = row.copy(amountMinor = remainder)
        }
        if (row.type != TransactionType.EXPENSE || row.status != TransactionStatus.CONFIRMED) row else {
            var net = row.amountMinor
            shareByPurchase[row.id].orEmpty().forEach { net = (net - it.shareMinor.coerceAtMost(net)).coerceAtLeast(0) }
            refundByPurchase[row.id].orEmpty().forEach { net = (net - it.personalMinor.coerceAtMost(net)).coerceAtLeast(0) }
            row.copy(amountMinor = net)
        }
    }
}
