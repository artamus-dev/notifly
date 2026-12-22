package ph.notifly.data.repository

import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import ph.notifly.data.local.CardStatementDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.model.StatementDraft
import ph.notifly.domain.repository.CardStatementRepository

class CardStatementRepositoryImpl(private val dao: CardStatementDao) : CardStatementRepository {
    override fun observeStatements() = dao.observe().map { rows -> rows.map { it.toDomain() } }
    override suspend fun save(statement: CardStatement, today: LocalDate) = dao.save(statement, today)
    override suspend fun delete(id: Long) = dao.delete(id)
    override fun observeDrafts() = dao.observeDrafts().map { rows -> rows.map { it.toDomain() } }
    override suspend fun confirmDraft(draftId: Long, statement: CardStatement, today: LocalDate) = dao.confirmDraft(draftId, statement, today)
    override suspend fun restoreDraft(draft: StatementDraft) { dao.upsertDraft(draft.toEntity()) }
    override suspend fun deleteDraft(id: Long) = dao.deleteDraft(id)
}
