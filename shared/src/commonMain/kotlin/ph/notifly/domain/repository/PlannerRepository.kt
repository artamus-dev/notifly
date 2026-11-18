package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Note
import ph.notifly.domain.model.Todo

/** Daily, weekly and monthly to-dos and free-text notes. Spending progress is derived from transactions, never stored. */
interface PlannerRepository {
    fun observeTodos(): Flow<List<Todo>>
    fun observeNotes(): Flow<List<Note>>
    /** Returns the to-do, or null if it no longer exists. */
    suspend fun todo(id: Long): Todo?
    /** Returns the note, or null if it no longer exists. */
    suspend fun note(id: Long): Note?
    /**
     * Saves a to-do and returns its ID; zero requests a new ID, and a deleted to-do's ID restores it. Storage failures propagate.
     *
     * @throws IllegalArgumentException with a message for the user when a field is invalid.
     */
    suspend fun saveTodo(todo: Todo): Long
    /** Deletes the to-do; missing IDs are ignored. */
    suspend fun deleteTodo(id: Long)
    suspend fun deleteTodoRecoverably(todo: Todo): suspend () -> Unit {
        deleteTodo(todo.id)
        return { saveTodo(todo) }
    }
    /** Ticks a hand-checked to-do for the period starting [periodStart], or unticks it when null; missing IDs are ignored. */
    suspend fun setDone(id: Long, periodStart: LocalDate?)
    /**
     * Saves a note and returns its ID; zero requests a new ID, and a deleted note's ID restores it. Storage failures propagate.
     *
     * @throws IllegalArgumentException with a message for the user when a field is invalid.
     */
    suspend fun saveNote(note: Note): Long
    /** Deletes the note; missing IDs are ignored. */
    suspend fun deleteNote(id: Long)
}
