package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.GoalEntryKind

private fun GoalEntryEntity.signedMinor(): Long = if (kind == GoalEntryKind.WITHDRAWAL.name) -amountMinor else amountMinor

private fun List<GoalEntryEntity>.netMinor(): Long = sumOf { it.signedMinor() }

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals ORDER BY createdAtMillis") fun observeGoals(): Flow<List<GoalEntity>>
    @Query("SELECT * FROM goal_entries ORDER BY onDay, id") fun observeEntries(): Flow<List<GoalEntryEntity>>
    @Query("SELECT * FROM goals WHERE id = :id") suspend fun byId(id: Long): GoalEntity?
    @Query("SELECT * FROM goal_entries WHERE goalId = :goalId") suspend fun entriesFor(goalId: Long): List<GoalEntryEntity>
    @Upsert suspend fun upsert(goal: GoalEntity): Long
    @Query("DELETE FROM goals WHERE id = :id") suspend fun delete(id: Long)
    @Insert suspend fun insertEntry(entry: GoalEntryEntity): Long
    @Update suspend fun updateEntryRow(entry: GoalEntryEntity)
    @Query("DELETE FROM goal_entries WHERE id = :id") suspend fun deleteEntry(id: Long)
    @Query("SELECT id FROM goal_entries WHERE goalId = :goalId AND reminderDay = :day") suspend fun reminderEntry(goalId: Long, day: Long): Long?
    @Query("UPDATE goals SET remindedForDay = :day WHERE id = :id") suspend fun markReminded(id: Long, day: Long)
    @Query("SELECT bytes FROM goal_images WHERE goalId = :goalId") fun observeImage(goalId: Long): Flow<ByteArray?>
    @Query("SELECT goalId FROM goal_images") fun observeImageGoalIds(): Flow<List<Long>>
    @Upsert suspend fun upsertImage(image: GoalImageEntity)
    @Query("DELETE FROM goal_images WHERE goalId = :goalId") suspend fun deleteImage(goalId: Long)

    @androidx.room.Transaction
    suspend fun createWithEntries(goal: GoalEntity, entries: List<GoalEntryEntity>, cover: GoalImageEntity?): Long {
        require(entries.netMinor() >= 0) { "Removing this would leave the goal below zero." }
        val rowId = upsert(goal)
        val id = if (goal.id == 0L) rowId else goal.id
        entries.forEach { insertEntry(it.copy(id = 0, goalId = id)) }
        cover?.let { upsertImage(it.copy(goalId = id)) }
        return id
    }

    @androidx.room.Transaction
    suspend fun addEntry(entry: GoalEntryEntity): Long {
        val net = entriesFor(entry.goalId).netMinor()
        if (entry.kind == GoalEntryKind.WITHDRAWAL.name) require(entry.amountMinor <= net) { "You can't take out more than is set aside." }
        return insertEntry(entry)
    }

    @androidx.room.Transaction
    suspend fun updateEntry(entry: GoalEntryEntity) {
        val others = entriesFor(entry.goalId).filter { it.id != entry.id }.netMinor()
        require(others + entry.signedMinor() >= 0) { "You can't take out more than is set aside." }
        updateEntryRow(entry)
    }

    @androidx.room.Transaction
    suspend fun deleteEntryChecked(id: Long, goalId: Long) {
        val remaining = entriesFor(goalId).filter { it.id != id }.netMinor()
        require(remaining >= 0) { "Removing this would leave the goal below zero." }
        deleteEntry(id)
    }

    @androidx.room.Transaction
    suspend fun setAsideOnce(entry: GoalEntryEntity): Long? {
        val day = requireNotNull(entry.reminderDay)
        if (reminderEntry(entry.goalId, day) != null) return null
        return insertEntry(entry)
    }
}
