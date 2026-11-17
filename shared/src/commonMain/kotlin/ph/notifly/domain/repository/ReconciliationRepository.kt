package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.ReconciliationRecord

interface ReconciliationRepository {
    fun observeAll(): Flow<List<ReconciliationRecord>>
    suspend fun save(expected: ReconciliationRecord): Long
}
