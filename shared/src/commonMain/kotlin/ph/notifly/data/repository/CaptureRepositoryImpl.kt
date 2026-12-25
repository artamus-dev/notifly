package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.room.Transactor.SQLiteTransactionType
import androidx.room.useWriterConnection
import ph.notifly.data.local.AppDatabase
import ph.notifly.data.local.AppPreferences
import ph.notifly.domain.model.Bill
import ph.notifly.domain.model.Transaction
import ph.notifly.data.local.RawCaptureDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.data.parser.NotificationIdentifiers
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import ph.notifly.domain.model.StatementDraft
import ph.notifly.domain.repository.CaptureRepository
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class CaptureRepositoryImpl(
    private val dao: RawCaptureDao,
    private val clock: Clock = Clock.System,
    private val preferences: AppPreferences? = null,
    private val database: AppDatabase? = null,
) : CaptureRepository {
    private val writeLock = Mutex()

    /**
     * Observes captures matching [filter] (all results when null), including legacy IGNORED entries.
     * Bodies are hidden unless raw-text retention is currently enabled.
     */
    override fun observeLog(filter: CaptureResult?): Flow<List<RawCapture>> =
        kotlinx.coroutines.flow.combine(dao.observeLog(filter?.name), preferences?.keepRawText ?: kotlinx.coroutines.flow.flowOf(false)) { entities, keep ->
            entities.map { entity -> entity.toDomain().let { if (keep) it else it.copy(body = null, extras = emptyMap()) } }
        }

    override suspend fun hasReceipt(fingerprint: String): Boolean = dao.hasReceipt(fingerprint)

    override suspend fun releaseUnusedReceipt(fingerprint: String, amountMinor: Long?, sourceApp: String?) =
        writeLock.withLock { dao.releaseUnusedReceipt(fingerprint, amountMinor, sourceApp) }

    override suspend fun record(capture: RawCapture): Long = writeLock.withLock {
        dao.recordOnce(retained(capture).toEntity())
    }

    override suspend fun recordDraft(capture: RawCapture, draft: ph.notifly.domain.model.CapturedDraft): Long = writeLock.withLock {
        dao.recordDraft(retained(capture).toEntity(), draft.toEntity())
    }

    override suspend fun recordBill(capture: RawCapture, bill: Bill): Long = writeLock.withLock {
        bill.validate()
        val db = checkNotNull(database) { "Recording a detected bill needs the database." }
        val entity = retained(capture).toEntity()
        val billEntity = bill.copy(id = 0).toEntity()
        db.useWriterConnection { connection ->
            connection.withTransaction(SQLiteTransactionType.IMMEDIATE) {
                // The bill keeps the capture's id so its review screen can show the original notification.
                dao.recordOnce(entity).also { if (it != -1L) db.billDao().recordDetected(billEntity.copy(captureId = it)) }
            }
        }
    }

    override suspend fun recordStatement(capture: RawCapture, draft: StatementDraft): Long = writeLock.withLock {
        val db = checkNotNull(database) { "Recording a statement draft needs the database." }
        val entity = retained(capture).toEntity()
        db.useWriterConnection { connection ->
            connection.withTransaction(SQLiteTransactionType.IMMEDIATE) {
                dao.recordOnce(entity).also { if (it != -1L) db.cardStatementDao().recordDraft(draft) }
            }
        }
    }

    override suspend fun recordParsed(capture: RawCapture, transaction: Transaction): Long = writeLock.withLock {
        dao.recordParsed(retained(capture).toEntity(), transaction.toEntity())
    }

    private suspend fun retained(capture: RawCapture) =
        if (preferences?.keepRawText?.first() == true && !NotificationIdentifiers.mentionsSecret(capture.body.orEmpty())) capture
        else capture.copy(body = null, extras = emptyMap())

    override suspend fun clearLog() =
        dao.clearLog()

    override suspend fun redactBodies() = writeLock.withLock { dao.redactBodies() }

    override suspend fun purgeExpired() {
        val days = if (preferences == null) RawCapture.DEFAULT_RETENTION_DAYS
            else preferences.logRetentionDaysOrNull() ?: return // The next cleanup retries.
        val cutoff = clock.now().minus(days.days)
        dao.purgeExpired(cutoff.toEpochMilliseconds())
    }
}
