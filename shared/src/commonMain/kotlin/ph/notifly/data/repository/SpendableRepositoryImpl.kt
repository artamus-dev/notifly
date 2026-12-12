package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ph.notifly.data.local.ExpectedIncomeEntity
import ph.notifly.data.local.SpendableChoiceEntity
import ph.notifly.data.local.SpendableDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.ExpectedIncome
import ph.notifly.domain.repository.SpendableRepository

class SpendableRepositoryImpl(private val dao: SpendableDao) : SpendableRepository {
    override fun observeIncome(): Flow<List<ExpectedIncome>> = dao.observeIncome().map { rows -> rows.map(ExpectedIncomeEntity::toDomain) }
    override fun observeChoices(): Flow<Set<String>> = dao.observeChoices().map { it.toSet() }
    override suspend fun saveIncome(income: ExpectedIncome): Long {
        income.validate()
        return dao.upsertIncome(income.toEntity()).let { if (income.id != 0L) income.id else it }
    }
    override suspend fun deleteIncome(id: Long) = dao.deleteIncome(id)
    override suspend fun setChoice(key: String, on: Boolean) =
        if (on) dao.addChoice(SpendableChoiceEntity(key)) else dao.removeChoice(key)
}
