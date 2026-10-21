package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalEntry

interface GoalRepository {
    fun observeGoals(): Flow<List<Goal>>
    fun observeEntries(): Flow<List<GoalEntry>>
    /** Returns the goal, or null if it no longer exists. */
    suspend fun byId(id: Long): Goal?
    /**
     * Saves a goal and returns its ID; zero requests a new ID. Storage failures propagate.
     *
     * @throws IllegalArgumentException with a message for the user when a field is invalid.
     */
    suspend fun save(goal: Goal): Long
    /**
     * Saves a goal with its [entries] and optional [cover] photo in one transaction, so a failure leaves nothing behind.
     * Entries are stored as given (a restored history may be valid only as a whole); the total must not be below zero.
     * Returns the goal's ID; zero requests a new ID.
     *
     * @throws IllegalArgumentException when a field is invalid or the entries total below zero.
     */
    suspend fun create(goal: Goal, entries: List<GoalEntry> = emptyList(), cover: ByteArray? = null): Long
    /** Deletes the goal and its set-asides and withdrawals; missing IDs are ignored. */
    suspend fun delete(id: Long)
    /**
     * Records a set-aside or withdrawal and returns its ID.
     *
     * @throws IllegalArgumentException if a withdrawal would exceed what is set aside for the goal.
     */
    suspend fun addEntry(entry: GoalEntry): Long
    /** Changes an entry's kind, amount, or day. */
    suspend fun updateEntry(entry: GoalEntry)
    /** Removes an entry. */
    suspend fun deleteEntry(entry: GoalEntry)
    /** Records a reminder's set-aside for [on] once; null when that payday's reminder already recorded one. */
    suspend fun setAsideFromReminder(goalId: Long, on: LocalDate, amountMinor: Long): Long?
    /** Records the payday already reminded, so reminders can suppress that day; missing IDs are ignored. */
    suspend fun markReminded(id: Long, on: LocalDate)
    /** Emits the goal's cover photo bytes, or null when it has none. */
    fun observeImage(goalId: Long): Flow<ByteArray?>
    /** Stores the goal's cover photo, replacing any previous one. Storage failures propagate. */
    suspend fun setImage(goalId: Long, jpeg: ByteArray)
    /** Removes the goal's cover photo; a missing photo is ignored. */
    suspend fun clearImage(goalId: Long)
}
