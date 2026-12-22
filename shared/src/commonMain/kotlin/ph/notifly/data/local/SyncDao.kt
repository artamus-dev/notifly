package ph.notifly.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.SyncContent
import ph.notifly.domain.model.TransactionType

/**
 * Links a transaction to its permanent sync ID and holds a server version awaiting a decision. Deliberately not a
 * foreign key: a deletion still needs the sync ID and base revision after its row is gone, and Undo reuses both.
 */
@Entity(tableName = "sync_records", indices = [Index(value = ["syncId"], unique = true), Index(value = ["transactionId"], unique = true)])
data class SyncRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val syncId: String,
    val transactionId: Long? = null,
    /** The server revision both sides last agreed on; 0 before the first agreement. */
    @ColumnInfo(defaultValue = "0") val baseRevision: Long = 0,
    /** [SETTLED], [WAITING], [DECLINED] or [INVALID]. */
    @ColumnInfo(defaultValue = "'SETTLED'") val state: String = SETTLED,
    val remoteRevision: Long? = null,
    @ColumnInfo(defaultValue = "0") val remoteDeleted: Boolean = false,
    val title: String? = null,
    val amountMinor: Long? = null,
    val currency: String? = null,
    val type: String? = null,
    val category: String? = null,
    val occurredAtMillis: Long? = null,
    val feeMinor: Long? = null,
    val reason: String? = null,
) {
    val blocksUpload get() = state == WAITING || state == INVALID

    fun content(): SyncContent? = if (title == null) null else SyncContent(title, amountMinor!!, currency!!,
        TransactionType.valueOf(type!!), category!!, occurredAtMillis!!, feeMinor!!)

    /** Both sides agree at [revision]; no server version is waiting. */
    fun settled(revision: Long, state: String = SETTLED) =
        SyncRecordEntity(id = id, syncId = syncId, transactionId = transactionId, baseRevision = revision, state = state)

    fun waiting(revision: Long, content: SyncContent?) = settled(baseRevision, WAITING).copy(remoteRevision = revision,
        remoteDeleted = content == null, title = content?.title, amountMinor = content?.amountMinor, currency = content?.currency,
        type = content?.type?.name, category = content?.category, occurredAtMillis = content?.occurredAtMillis, feeMinor = content?.feeMinor)

    companion object {
        const val SETTLED = "SETTLED"
        const val WAITING = "WAITING"
        const val DECLINED = "DECLINED"
        const val INVALID = "INVALID"
    }
}

/** One row. The cursor commits together with the rows it covers. */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,
    val serverId: String? = null,
    @ColumnInfo(defaultValue = "0") val cursor: Long = 0,
    /** Uploads wait until the person approves the merge. Set by a new pairing, a restore and the first two-way sync. */
    @ColumnInfo(defaultValue = "1") val comparing: Boolean = true,
    /** The whole ledger has been read since [comparing] was set, so a preview would be complete. */
    @ColumnInfo(defaultValue = "0") val compared: Boolean = false,
    /** Change IDs up to this one predate a restore: this ledger may not contain what they uploaded. */
    @ColumnInfo(defaultValue = "0") val ownChangeFloor: Long = 0,
)

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_state WHERE id = 1") suspend fun savedState(): SyncStateEntity?
    @Query("SELECT * FROM sync_state WHERE id = 1") fun observeState(): Flow<SyncStateEntity?>
    @Upsert suspend fun saveState(state: SyncStateEntity)
    @Query("SELECT * FROM sync_records WHERE syncId = :syncId") suspend fun bySyncId(syncId: String): SyncRecordEntity?
    @Query("SELECT * FROM sync_records WHERE transactionId = :id") suspend fun byTransaction(id: Long): SyncRecordEntity?
    @Query("SELECT * FROM sync_records WHERE id = :id") suspend fun record(id: Long): SyncRecordEntity?
    @Query("SELECT * FROM sync_records") suspend fun records(): List<SyncRecordEntity>
    @Query("SELECT * FROM sync_records WHERE state IN ('WAITING', 'INVALID') ORDER BY occurredAtMillis DESC, id") suspend fun waiting(): List<SyncRecordEntity>
    @Query("SELECT * FROM sync_records WHERE state IN ('WAITING', 'INVALID') ORDER BY occurredAtMillis DESC, id") fun observeWaiting(): Flow<List<SyncRecordEntity>>
    @Insert suspend fun insert(record: SyncRecordEntity): Long
    @Update suspend fun update(record: SyncRecordEntity)
    @Query("DELETE FROM sync_records WHERE id = :id") suspend fun remove(id: Long)
    @Query("DELETE FROM sync_records WHERE transactionId IS NULL AND (state != 'DECLINED' OR :declined)") suspend fun removeUnlinked(declined: Boolean)
    @Query("UPDATE sync_records SET baseRevision = 0, state = CASE state WHEN 'DECLINED' THEN 'DECLINED' ELSE 'SETTLED' END, remoteRevision = NULL, remoteDeleted = 0, title = NULL, amountMinor = NULL, currency = NULL, type = NULL, category = NULL, occurredAtMillis = NULL, feeMinor = NULL, reason = NULL")
    suspend fun forgetAgreements()
    @Query("SELECT * FROM pending_changes WHERE transactionId = :id") suspend fun pendingFor(id: Long): PendingChangeEntity?
}

suspend fun SyncDao.state() = savedState() ?: SyncStateEntity()
