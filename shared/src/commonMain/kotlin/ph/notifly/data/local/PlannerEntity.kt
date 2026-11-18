package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Note
import ph.notifly.domain.model.Todo
import ph.notifly.domain.model.TodoKind
import ph.notifly.domain.model.TodoPeriod
import kotlin.time.Instant

@Entity(tableName = "todos")
data class TodoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val period: String,
    val kind: String,
    val categoryId: Long?,
    val accountId: Long?,
    val targetCount: Int?,
    val minEachMinor: Long?,
    val targetMinor: Long?,
    val repeats: Boolean,
    val doneForDay: Long?,
    val startedOnDay: Long,
    val createdAtMillis: Long,
)

@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val body: String,
    val pinned: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
)

@Dao
interface PlannerDao {
    @Query("SELECT * FROM todos ORDER BY createdAtMillis, id") fun observeTodos(): Flow<List<TodoEntity>>
    @Query("SELECT * FROM notes ORDER BY pinned DESC, updatedAtMillis DESC, id DESC") fun observeNotes(): Flow<List<NoteEntity>>
    @Query("SELECT * FROM todos WHERE id = :id") suspend fun todo(id: Long): TodoEntity?
    @Query("SELECT * FROM notes WHERE id = :id") suspend fun note(id: Long): NoteEntity?
    @Upsert suspend fun upsertTodo(todo: TodoEntity): Long
    @Query("DELETE FROM todos WHERE id = :id") suspend fun deleteTodo(id: Long)
    @Query("SELECT * FROM mission_transaction_exclusions WHERE todoId = :id")
    suspend fun exclusions(id: Long): List<MissionTransactionExclusionEntity>
    @androidx.room.Insert suspend fun insertExclusions(rows: List<MissionTransactionExclusionEntity>)

    @androidx.room.Transaction
    suspend fun deleteWithExclusions(expected: TodoEntity): List<MissionTransactionExclusionEntity> {
        require(todo(expected.id) == expected) { "This mission has changed. Reopen it before deleting." }
        val saved = exclusions(expected.id)
        deleteTodo(expected.id)
        return saved
    }

    @androidx.room.Transaction
    suspend fun restoreWithExclusions(saved: TodoEntity, exclusions: List<MissionTransactionExclusionEntity>) {
        require(todo(saved.id) == null) { "This mission has already been restored." }
        upsertTodo(saved)
        if (exclusions.isNotEmpty()) insertExclusions(exclusions)
    }
    @Query("UPDATE todos SET doneForDay = :day WHERE id = :id") suspend fun setDone(id: Long, day: Long?)
    @Upsert suspend fun upsertNote(note: NoteEntity): Long
    @Query("DELETE FROM notes WHERE id = :id") suspend fun deleteNote(id: Long)
}

/**
 * Restores dates and timestamps from epoch days and milliseconds.
 *
 * @throws IllegalArgumentException if a stored enum name or date is invalid.
 */
fun TodoEntity.toDomain() = Todo(id, title, TodoPeriod.valueOf(period), TodoKind.valueOf(kind), categoryId, accountId, targetCount,
    minEachMinor, targetMinor, repeats, doneForDay?.let(LocalDate::fromEpochDays), LocalDate.fromEpochDays(startedOnDay),
    Instant.fromEpochMilliseconds(createdAtMillis))

/** Encodes dates as epoch days, timestamps as epoch milliseconds, and enums by name. */
fun Todo.toEntity() = TodoEntity(id, title.trim(), period.name, kind.name, categoryId, accountId, targetCount, minEachMinor, targetMinor,
    repeats, doneFor?.toEpochDays(), startedOn.toEpochDays(), createdAt.toEpochMilliseconds())

fun NoteEntity.toDomain() = Note(id, title, body, pinned, Instant.fromEpochMilliseconds(createdAtMillis), Instant.fromEpochMilliseconds(updatedAtMillis))

fun Note.toEntity() = NoteEntity(id, title.trim(), body, pinned, createdAt.toEpochMilliseconds(), updatedAt.toEpochMilliseconds())
