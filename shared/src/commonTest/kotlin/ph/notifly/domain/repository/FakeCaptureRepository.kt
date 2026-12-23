package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import ph.notifly.domain.model.CaptureResult
import ph.notifly.domain.model.RawCapture
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class FakeCaptureRepository(
    private val clock: Clock = Clock.System,
) : CaptureRepository {
    val transactions = FakeTransactionRepository()
    override suspend fun recordDraft(capture: RawCapture, draft: ph.notifly.domain.model.CapturedDraft): Long = record(capture)
    override suspend fun recordBill(capture: RawCapture, bill: ph.notifly.domain.model.Bill): Long = record(capture)
    override suspend fun recordStatement(capture: RawCapture, draft: ph.notifly.domain.model.StatementDraft): Long = record(capture)
    override suspend fun recordParsed(capture: RawCapture, transaction: ph.notifly.domain.model.Transaction): Long {
        val id = record(capture)
        if (id == -1L) return id
        transactions.upsert(transaction.copy(captureId = id))
        return id
    }

    private val store = MutableStateFlow<List<RawCapture>>(emptyList())
    private val receipts = mutableSetOf<String>()
    private var nextId = 1L

    override fun observeLog(filter: CaptureResult?): Flow<List<RawCapture>> =
        store.map { list ->
            val filtered = list.filter { filter == null || it.result == filter }
            filtered.sortedByDescending { it.capturedAt }
        }

    override suspend fun hasReceipt(fingerprint: String): Boolean = fingerprint in receipts

    override suspend fun record(capture: RawCapture): Long {
        capture.fingerprint?.let { if (!receipts.add(it)) return -1L }
        val id = if (capture.id == 0L) nextId++ else capture.id
        val saved = capture.copy(id = id)
        store.update { it + saved }
        return id
    }

    override suspend fun clearLog() {
        store.value = emptyList()
    }

    override suspend fun redactBodies() {
        store.update { list -> list.map { it.copy(body = null) } }
    }

    override suspend fun purgeExpired() {
        val cutoff = clock.now().minus(RawCapture.DEFAULT_RETENTION_DAYS.days)
        store.update { list -> list.filter { it.capturedAt >= cutoff } }
    }
}
