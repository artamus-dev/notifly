package ph.notifly.data.repository

import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import ph.notifly.data.local.DebtDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.Debt
import ph.notifly.domain.repository.DebtRepository
import kotlin.time.Clock

class DebtRepositoryImpl(private val dao: DebtDao) : DebtRepository {
    override fun observeDebts() = dao.observeDebts().map { rows -> rows.map { it.toDomain() } }
    override fun observePayments() = dao.observePayments().map { rows -> rows.map { it.toDomain() } }
    override suspend fun byId(id: Long) = dao.byId(id)?.toDomain()
    override suspend fun save(debt: Debt): Long {
        debt.validate()
        val rowId = dao.save(debt.toEntity())
        return if (debt.id == 0L) rowId else debt.id
    }
    override suspend fun delete(id: Long) = dao.delete(id)
    override suspend fun link(debtId: Long, transactionId: Long, creditedMinor: Long?) =
        dao.link(debtId, transactionId, Clock.System.now().toEpochMilliseconds(), creditedMinor)
    override suspend fun linkSharedReturn(debtId: Long, transactionId: Long, creditedMinor: Long?) =
        dao.linkSharedReturn(debtId, transactionId, Clock.System.now().toEpochMilliseconds(), creditedMinor)
    override suspend fun setCredit(transactionId: Long, creditedMinor: Long?) = dao.setCredit(transactionId, creditedMinor)
    override suspend fun unlink(transactionId: Long) = dao.unlink(transactionId)
    override suspend fun markReminded(id: Long, due: LocalDate) = dao.markReminded(id, due.toEpochDays())
}
