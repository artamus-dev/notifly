package ph.notifly.data.repository

import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import ph.notifly.data.local.CardStatementDao
import ph.notifly.data.local.toDomain
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.repository.CardStatementRepository

class CardStatementRepositoryImpl(private val dao: CardStatementDao) : CardStatementRepository {
    override fun observeStatements() = dao.observe().map { rows -> rows.map { it.toDomain() } }
    override suspend fun save(statement: CardStatement, today: LocalDate) = dao.save(statement, today)
    override suspend fun delete(id: Long) = dao.delete(id)
}
