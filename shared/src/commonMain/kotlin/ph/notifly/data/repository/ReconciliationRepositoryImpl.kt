package ph.notifly.data.repository

import kotlinx.coroutines.flow.map
import ph.notifly.data.local.ReconciliationDao
import ph.notifly.data.local.toDomain
import ph.notifly.domain.model.ReconciliationRecord
import ph.notifly.domain.repository.ReconciliationRepository

class ReconciliationRepositoryImpl(private val dao: ReconciliationDao) : ReconciliationRepository {
    override fun observeAll() = dao.observeReconciliations().map { records -> records.map { it.toDomain() } }
    override suspend fun save(expected: ReconciliationRecord) = dao.saveReconciliation(expected)
}
