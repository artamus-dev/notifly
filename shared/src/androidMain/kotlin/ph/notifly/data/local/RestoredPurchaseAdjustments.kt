package ph.notifly.data.local

import androidx.room.useReaderConnection

/** Check the monetary relationships that Room's schema validation cannot check. */
internal suspend fun AppDatabase.validatePurchaseAdjustments() = useReaderConnection { connection ->
    connection.usePrepared("PRAGMA foreign_key_check") {
        require(!it.step()) { "Backup contains an invalid record link." }
    }
    val invalid = """
        SELECT 1 FROM purchase_shares s
        JOIN transactions p ON p.id = s.purchaseId JOIN debts d ON d.id = s.debtId
        WHERE p.status != 'CONFIRMED' OR p.type != 'EXPENSE' OR s.shareMinor <= 0
           OR s.shareMinor > p.amountMinor OR d.direction != 'OWED_TO_ME' OR d.kind != 'OPEN'
           OR d.principalMinor != s.shareMinor OR d.totalPayableMinor != s.shareMinor
        UNION ALL
        SELECT 1 FROM purchase_refunds r
        JOIN transactions p ON p.id = r.purchaseId JOIN transactions c ON c.id = r.refundTransactionId
        WHERE p.status != 'CONFIRMED' OR p.type != 'EXPENSE' OR c.status != 'CONFIRMED'
           OR c.type != 'INCOME' OR p.currency != c.currency OR r.personalMinor < 0 OR r.friendMinor < 0
           OR c.amountMinor <= 0 OR r.personalMinor > c.amountMinor OR c.amountMinor - r.personalMinor != r.friendMinor
           OR EXISTS (SELECT 1 FROM debt_payments dp WHERE dp.transactionId = c.id)
           OR EXISTS (SELECT 1 FROM debts d WHERE d.disbursementTransactionId = c.id)
        UNION ALL
        SELECT 1 FROM purchase_refunds r JOIN transactions p ON p.id = r.purchaseId
        LEFT JOIN purchase_shares s ON s.purchaseId = p.id GROUP BY p.id
        HAVING SUM(r.personalMinor) > p.amountMinor - COALESCE(s.shareMinor, 0)
            OR SUM(r.friendMinor) > COALESCE(s.shareMinor, 0)
        LIMIT 1
    """.trimIndent()
    connection.usePrepared(invalid) {
        require(!it.step()) { "Backup contains an invalid purchase adjustment." }
    }
}
