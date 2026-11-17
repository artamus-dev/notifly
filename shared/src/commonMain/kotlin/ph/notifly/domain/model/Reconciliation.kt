package ph.notifly.domain.model

import kotlinx.datetime.*
import kotlin.time.Instant

/** Money into (+) or out of (−) an account, including transfer fees. */
fun accountMovement(row: Transaction, account: Account): Long = when {
    row.type == TransactionType.TRANSFER && row.toAccountId == account.id -> row.amountMinor
    row.accountId != account.id -> 0L
    row.type == TransactionType.INCOME -> row.amountMinor
    row.type == TransactionType.TRANSFER -> exactSubtract(-row.amountMinor, row.feeMinor)
    else -> -row.amountMinor
}

internal fun exactAdd(a: Long, b: Long): Long {
    val result = a + b
    require(((a xor result) and (b xor result)) >= 0) { "The balance is too large to compare." }
    return result
}

internal fun exactSubtract(a: Long, b: Long): Long {
    val result = a - b
    require(((a xor b) and (a xor result)) >= 0) { "The difference is too large to compare." }
    return result
}

data class ReconciliationEvidence(val id: Long, val amountMinor: Long, val feeMinor: Long,
    val currency: String, val type: String, val status: String, val atMillis: Long,
    val accountId: Long, val toAccountId: Long?)

data class ReconciliationRecord(val id: Long = 0, val accountId: Long, val accountType: String,
    val anchorMinor: Long, val anchorMillis: Long, val startMillis: Long, val endMillis: Long,
    val day: String, val zone: String, val externalMinor: Long, val ledgerMinor: Long,
    val evidence: List<ReconciliationEvidence>, val matchedIds: Set<Long>, val reconciled: Boolean,
    val changed: Boolean = false) {
    val differenceMinor: Long get() = exactSubtract(externalMinor, ledgerMinor)
}

data class ReconciliationComparison(val record: ReconciliationRecord, val confirmed: List<Transaction>,
    val review: List<Transaction>, val excluded: Int, val unmatchedMinor: Long, val transferFeesMinor: Long)

/** The cutoff is exclusive midnight on the following local day, so DST and submillisecond rows agree. */
fun compareAccount(account: Account, rows: List<Transaction>, history: List<ReconciliationRecord>,
    day: LocalDate, zone: TimeZone, externalMinor: Long, matchedIds: Set<Long>): ReconciliationComparison {
    val end = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
    require(end > account.balanceAsOf) { "Choose a date on or after the starting balance." }
    val validHistory = history.filter { it.accountId == account.id && !it.changed && it.reconciled }
    require(validHistory.none { it.endMillis > end.toEpochMilliseconds() }) { "Choose a date on or after the latest reconciled comparison." }
    val previous = validHistory.filter { it.endMillis < end.toEpochMilliseconds() }
        .maxByOrNull { it.endMillis }
    val startMillis = previous?.endMillis ?: account.balanceAsOf.toEpochMilliseconds()
    val relevant = rows.distinctBy { it.id }.filter {
        (it.accountId == account.id || it.type == TransactionType.TRANSFER && it.toAccountId == account.id) &&
            it.occurredAt > account.balanceAsOf && it.occurredAt < end
    }.sortedBy { it.id }
    val confirmed = relevant.filter { it.status == TransactionStatus.CONFIRMED && it.currency == "PHP" }
    var total = account.balanceMinor
    confirmed.forEach {
        val movement = accountMovement(it, account)
        total = if (account.type == AccountType.CARD) exactSubtract(total, movement) else exactAdd(total, movement)
    }
    val period = relevant.filter { if (previous == null) true else it.occurredAt >= Instant.fromEpochMilliseconds(startMillis) }
    val eligible = period.filter { it.status == TransactionStatus.CONFIRMED && it.currency == "PHP" }
    val review = period.filter { it.status == TransactionStatus.NEEDS_REVIEW && it.currency == "PHP" }
    require(matchedIds.all { id -> eligible.any { it.id == id } }) { "Transactions changed. Check your statement matches again." }
    val difference = exactSubtract(externalMinor, total)
    val unmatchedMovement = eligible.filter { it.id !in matchedIds }.fold(0L) { sum, row -> exactAdd(sum, accountMovement(row, account)) }
    val unmatched = if (account.type == AccountType.CARD) exactSubtract(0L, unmatchedMovement) else unmatchedMovement
    val fees = confirmed.filter { it.type == TransactionType.TRANSFER && it.accountId == account.id }
        .fold(0L) { sum, row -> exactAdd(sum, row.feeMinor) }
    val evidence = relevant.map { ReconciliationEvidence(it.id, it.amountMinor, it.feeMinor, it.currency,
        it.type.name, it.status.name, it.occurredAt.toEpochMilliseconds(), it.accountId, it.toAccountId) }
    return ReconciliationComparison(ReconciliationRecord(accountId = account.id, accountType = account.type.name,
        anchorMinor = account.balanceMinor, anchorMillis = account.balanceAsOf.toEpochMilliseconds(),
        startMillis = startMillis, endMillis = end.toEpochMilliseconds(), day = day.toString(), zone = zone.id,
        externalMinor = externalMinor, ledgerMinor = total, evidence = evidence, matchedIds = matchedIds,
        reconciled = difference == 0L && eligible.all { it.id in matchedIds }), eligible, review,
        period.size - eligible.size - review.size, unmatched, fees)
}
