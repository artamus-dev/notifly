package ph.notifly.domain.model

import kotlin.time.Instant

enum class TransactionType { INCOME, EXPENSE, TRANSFER }

/**
 * CONFIRMED    — the user has seen and accepted it. Counts toward the headline balance.
 * NEEDS_REVIEW — parsed but unconfirmed. Shown separately; excluded from the headline balance.
 *                Own-account transfers are CONFIRMED unless detected as DUPLICATE.
 * DUPLICATE    — reference/amount/currency match; excluded until explicit grouped resolution.
 * UNRECOGNIZED — never becomes a Transaction. See [RawCapture] instead.
 */
enum class TransactionStatus { CONFIRMED, NEEDS_REVIEW, DUPLICATE }

data class Transaction(
    val id: Long = 0,
    val title: String,
    val amountMinor: Long,          // centavos. Never Double for money.
    val currency: String = "PHP",
    val type: TransactionType,
    val status: TransactionStatus,
    val category: String,
    val occurredAt: Instant,
    val createdAt: Instant = occurredAt,
    val sourceApp: String?,         // optional package; manual entries can also be attributed to an app
    val captureId: Long?,           // links back to the RawCapture that produced it
    val accountId: Long,
    val toAccountId: Long? = null,
    val categoryId: Long? = null,
    val note: String = "",
    // Notification provenance only. accountId and toAccountId determine money movements.
    val fromApp: String? = null,
    val toApp: String? = null,
    // Charged to accountId on top of amountMinor; only transfers carry one.
    val feeMinor: Long = 0,
    val identifiers: List<NotificationIdentifier>? = null,
    /** The to-do the person tagged this expense or transfer to; local planning only. A deleted to-do's ID is never reused. */
    val todoId: Long? = null,
    /** Local mutation generation used to invalidate stale actions; never sent to the sync server. */
    val revision: Long = 0,
)

/** A confirmed merchant credit allocated to a purchase. */
data class PurchaseRefund(val purchaseId: Long, val refundTransactionId: Long, val personalMinor: Long, val friendMinor: Long)
data class PurchaseShare(val purchaseId: Long, val debtId: Long, val shareMinor: Long)
data class MissionTransactionExclusion(val todoId: Long, val transactionId: Long)
