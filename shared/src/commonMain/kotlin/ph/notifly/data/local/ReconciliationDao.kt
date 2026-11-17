package ph.notifly.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import ph.notifly.domain.model.*

@Entity(tableName = "reconciliations")
data class ReconciliationEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long, val accountType: String, val anchorMinor: Long, val anchorMillis: Long,
    val startMillis: Long, val endMillis: Long, val day: String, val zone: String,
    val externalMinor: Long, val ledgerMinor: Long, val reconciled: Boolean, val changed: Boolean)

@Entity(tableName = "reconciliation_evidence", primaryKeys = ["recordId", "transactionId"], foreignKeys = [
    ForeignKey(entity = ReconciliationEntity::class, parentColumns = ["id"], childColumns = ["recordId"], onDelete = ForeignKey.CASCADE)])
data class ReconciliationEvidenceEntity(val recordId: Long, val transactionId: Long,
    val amountMinor: Long, val feeMinor: Long, val currency: String, val type: String, val status: String,
    val atMillis: Long, val accountId: Long, val toAccountId: Long?, val matched: Boolean)

data class ReconciliationWithEvidence(@Embedded val record: ReconciliationEntity,
    @Relation(parentColumn = "id", entityColumn = "recordId") val evidence: List<ReconciliationEvidenceEntity>)

fun ReconciliationWithEvidence.toDomain() = record.let { r -> ReconciliationRecord(r.id, r.accountId, r.accountType,
    r.anchorMinor, r.anchorMillis, r.startMillis, r.endMillis, r.day, r.zone, r.externalMinor, r.ledgerMinor,
    evidence.sortedBy { it.transactionId }.map { ReconciliationEvidence(it.transactionId, it.amountMinor, it.feeMinor,
        it.currency, it.type, it.status, it.atMillis, it.accountId, it.toAccountId) },
    evidence.filter { it.matched }.map { it.transactionId }.toSet(), r.reconciled, r.changed) }

internal fun TransactionEntity.financialEvidence() = ReconciliationEvidence(id, amountMinor, feeMinor,
    currency, type, status, occurredAtMillis, accountId, toAccountId)

interface ReconciliationQueries {
    @androidx.room.Transaction
    @Query("SELECT * FROM reconciliations ORDER BY endMillis DESC, id DESC")
    fun observeReconciliations(): Flow<List<ReconciliationWithEvidence>>
    @androidx.room.Transaction
    @Query("SELECT * FROM reconciliations WHERE accountId = :accountId ORDER BY endMillis DESC, id DESC")
    suspend fun reconciliations(accountId: Long): List<ReconciliationWithEvidence>
    @Insert suspend fun insertReconciliation(record: ReconciliationEntity): Long
    @Insert suspend fun insertReconciliationEvidence(evidence: List<ReconciliationEvidenceEntity>)
    @Query("UPDATE reconciliations SET changed = 1 WHERE accountId = :accountId AND :atMillis > anchorMillis AND :atMillis < endMillis")
    suspend fun invalidateReconciliations(accountId: Long, atMillis: Long)
    @Query("UPDATE reconciliations SET changed = 1 WHERE accountId = :accountId")
    suspend fun invalidateAccountReconciliations(accountId: Long)
}

@Dao
interface ReconciliationDao : LedgerDao {
    @androidx.room.Transaction
    @Query("SELECT * FROM reconciliations")
    suspend fun allReconciliations(): List<ReconciliationWithEvidence>
    @Query("UPDATE reconciliations SET changed = 1 WHERE id = :id")
    suspend fun markReconciliationChanged(id: Long)

    /** Restored evidence is checked against the staged ledger before it can anchor a later period. */
    @androidx.room.Transaction
    suspend fun validateRestoredReconciliations() {
        val rows = all().map { it.toDomain() }
        for (entity in allReconciliations()) {
            val saved = entity.toDomain()
            val eligible = saved.evidence.filter { it.atMillis >= saved.startMillis && it.status == "CONFIRMED" && it.currency == "PHP" }
                .map { it.id }.toSet()
            require(saved.startMillis >= saved.anchorMillis && saved.startMillis < saved.endMillis &&
                saved.matchedIds.all { it in eligible } &&
                saved.reconciled == (saved.differenceMinor == 0L && eligible.all { it in saved.matchedIds })) {
                "Invalid reconciliation evidence in backup."
            }
            val day = LocalDate.parse(saved.day)
            val zone = TimeZone.of(saved.zone)
            val expectedEndMillis = day.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone).toEpochMilliseconds()
            require(saved.endMillis == expectedEndMillis) { "Invalid reconciliation date in backup." }
            if (saved.changed) continue
            val account = accountById(saved.accountId)?.toDomain(emptyList())
            if (account == null || account.type.name != saved.accountType || account.balanceMinor != saved.anchorMinor ||
                account.balanceAsOf.toEpochMilliseconds() != saved.anchorMillis) {
                markReconciliationChanged(saved.id)
                continue
            }
            val actual = compareAccount(account, rows, emptyList(), day, zone, saved.externalMinor, emptySet()).record
            if (actual.accountType != saved.accountType || actual.anchorMinor != saved.anchorMinor ||
                actual.anchorMillis != saved.anchorMillis || actual.endMillis != saved.endMillis ||
                actual.evidence != saved.evidence || actual.ledgerMinor != saved.ledgerMinor)
                markReconciliationChanged(saved.id)
        }
    }

    /** Re-read inside one writer transaction; a stale screen cannot certify a newer ledger. */
    @androidx.room.Transaction
    suspend fun saveReconciliation(expected: ReconciliationRecord): Long {
        val account = requireNotNull(accountById(expected.accountId)) { "This account no longer exists." }.toDomain(emptyList())
        val actual = compareAccount(account, all().map { it.toDomain() }, reconciliations(account.id).map { it.toDomain() },
            LocalDate.parse(expected.day), TimeZone.of(expected.zone), expected.externalMinor, expected.matchedIds).record
        require(actual == expected.copy(id = 0, changed = false)) { "The ledger changed. Compare it again before saving." }
        val id = insertReconciliation(ReconciliationEntity(accountId = account.id, accountType = actual.accountType,
            anchorMinor = actual.anchorMinor, anchorMillis = actual.anchorMillis, startMillis = actual.startMillis,
            endMillis = actual.endMillis, day = actual.day, zone = actual.zone, externalMinor = actual.externalMinor,
            ledgerMinor = actual.ledgerMinor, reconciled = actual.reconciled, changed = false))
        insertReconciliationEvidence(actual.evidence.map { ReconciliationEvidenceEntity(id, it.id, it.amountMinor,
            it.feeMinor, it.currency, it.type, it.status, it.atMillis, it.accountId, it.toAccountId, it.id in actual.matchedIds) })
        return id
    }
}
