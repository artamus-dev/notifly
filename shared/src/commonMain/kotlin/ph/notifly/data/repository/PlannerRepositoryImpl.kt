package ph.notifly.data.repository

import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import ph.notifly.data.local.PlannerDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.Note
import ph.notifly.domain.model.Todo
import ph.notifly.domain.model.validate
import ph.notifly.domain.repository.PlannerRepository

class PlannerRepositoryImpl(private val dao: PlannerDao) : PlannerRepository {
    override fun observeTodos() = dao.observeTodos().map { rows -> rows.map { it.toDomain() } }
    override fun observeNotes() = dao.observeNotes().map { rows -> rows.map { it.toDomain() } }
    override suspend fun todo(id: Long) = dao.todo(id)?.toDomain()
    override suspend fun note(id: Long) = dao.note(id)?.toDomain()
    override suspend fun saveTodo(todo: Todo): Long {
        todo.validate()
        val rowId = dao.upsertTodo(todo.toEntity())
        return if (todo.id == 0L) rowId else todo.id
    }
    override suspend fun deleteTodo(id: Long) = dao.deleteTodo(id)
    override suspend fun deleteTodoRecoverably(todo: Todo): suspend () -> Unit {
        val row = todo.toEntity()
        val exclusions = dao.deleteWithExclusions(row)
        return { dao.restoreWithExclusions(row, exclusions) }
    }
    override suspend fun setDone(id: Long, periodStart: LocalDate?) = dao.setDone(id, periodStart?.toEpochDays())
    override suspend fun saveNote(note: Note): Long {
        note.validate()
        val rowId = dao.upsertNote(note.toEntity())
        return if (note.id == 0L) rowId else note.id
    }
    override suspend fun deleteNote(id: Long) = dao.deleteNote(id)
}
