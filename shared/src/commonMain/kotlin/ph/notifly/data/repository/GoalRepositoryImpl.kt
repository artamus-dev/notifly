package ph.notifly.data.repository

import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import ph.notifly.data.local.GoalDao
import ph.notifly.data.local.GoalImageEntity
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalEntry
import ph.notifly.domain.model.GoalEntryKind
import ph.notifly.domain.model.validate
import ph.notifly.domain.repository.GoalRepository
import kotlin.time.Clock

class GoalRepositoryImpl(private val dao: GoalDao) : GoalRepository {
    override fun observeGoals() = dao.observeGoals().map { rows -> rows.map { it.toDomain() } }
    override fun observeEntries() = dao.observeEntries().map { rows -> rows.map { it.toDomain() } }
    override suspend fun byId(id: Long) = dao.byId(id)?.toDomain()
    override suspend fun save(goal: Goal): Long {
        goal.validate()
        val rowId = dao.upsert(goal.toEntity())
        return if (goal.id == 0L) rowId else goal.id
    }
    override suspend fun create(goal: Goal, entries: List<GoalEntry>, cover: ByteArray?): Long {
        goal.validate()
        return dao.createWithEntries(goal.toEntity(), entries.map { it.toEntity() },
            cover?.let { GoalImageEntity(0, it, Clock.System.now().toEpochMilliseconds()) })
    }
    override suspend fun delete(id: Long) = dao.delete(id)
    override suspend fun addEntry(entry: GoalEntry) = dao.addEntry(entry.toEntity())
    override suspend fun updateEntry(entry: GoalEntry) = dao.updateEntry(entry.toEntity())
    override suspend fun deleteEntry(entry: GoalEntry) = dao.deleteEntryChecked(entry.id, entry.goalId)
    override suspend fun setAsideFromReminder(goalId: Long, on: LocalDate, amountMinor: Long): Long? {
        val entry = GoalEntry(
            goalId = goalId,
            kind = GoalEntryKind.SET_ASIDE,
            amountMinor = amountMinor,
            on = on,
            createdAt = Clock.System.now(),
            reminderOn = on,
        )
        return dao.setAsideOnce(entry.toEntity())
    }
    override suspend fun markReminded(id: Long, on: LocalDate) = dao.markReminded(id, on.toEpochDays())
    override fun observeImage(goalId: Long) = dao.observeImage(goalId)
    override suspend fun setImage(goalId: Long, jpeg: ByteArray) =
        dao.upsertImage(GoalImageEntity(goalId, jpeg, Clock.System.now().toEpochMilliseconds()))
    override suspend fun clearImage(goalId: Long) = dao.deleteImage(goalId)
}
