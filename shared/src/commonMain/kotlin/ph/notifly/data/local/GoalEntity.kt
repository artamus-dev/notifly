package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.Goal
import ph.notifly.domain.model.GoalCadence
import ph.notifly.domain.model.GoalEntry
import ph.notifly.domain.model.GoalEntryKind
import ph.notifly.domain.model.GoalPlan
import kotlin.time.Instant

@Entity(tableName = "goals")
data class GoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val targetMinor: Long,
    val plan: String,
    val deadlineDay: Long?,
    val perCadenceMinor: Long?,
    val cadence: String,
    val accountId: Long?,
    val remind: Boolean,
    val paused: Boolean,
    val remindedForDay: Long?,
    val archivedAtMillis: Long?,
    val createdAtMillis: Long,
    val startedOnDay: Long,
)

@Entity(tableName = "goal_entries", indices = [Index("goalId"), Index(value = ["goalId", "reminderDay"], unique = true)], foreignKeys = [
    ForeignKey(entity = GoalEntity::class, parentColumns = ["id"], childColumns = ["goalId"], onDelete = ForeignKey.CASCADE)])
data class GoalEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goalId: Long,
    val kind: String,
    val amountMinor: Long,
    val onDay: Long,
    val reminderDay: Long?,
    val createdAtMillis: Long,
)

@Entity(tableName = "goal_images", foreignKeys = [
    ForeignKey(entity = GoalEntity::class, parentColumns = ["id"], childColumns = ["goalId"], onDelete = ForeignKey.CASCADE)])
data class GoalImageEntity(
    @PrimaryKey val goalId: Long,
    val bytes: ByteArray,
    val updatedAt: Long,
)

/**
 * Restores dates and timestamps from epoch days and milliseconds.
 *
 * @throws IllegalArgumentException if a stored enum name or date is invalid.
 */
fun GoalEntity.toDomain() = Goal(id, name, targetMinor, GoalPlan.valueOf(plan), deadlineDay?.let(LocalDate::fromEpochDays),
    perCadenceMinor, GoalCadence.valueOf(cadence), accountId, remind, paused, remindedForDay?.let(LocalDate::fromEpochDays),
    archivedAtMillis?.let(Instant::fromEpochMilliseconds), Instant.fromEpochMilliseconds(createdAtMillis),
    LocalDate.fromEpochDays(startedOnDay))

/** Encodes dates as epoch days, timestamps as epoch milliseconds, and enums by name. */
fun Goal.toEntity() = GoalEntity(id, name, targetMinor, plan.name, deadline?.toEpochDays(), perCadenceMinor, cadence.name,
    accountId, remind, paused, remindedFor?.toEpochDays(), archivedAt?.toEpochMilliseconds(), createdAt.toEpochMilliseconds(),
    startedOn.toEpochDays())

fun GoalEntryEntity.toDomain() = GoalEntry(id, goalId, GoalEntryKind.valueOf(kind), amountMinor, LocalDate.fromEpochDays(onDay),
    Instant.fromEpochMilliseconds(createdAtMillis), reminderDay?.let(LocalDate::fromEpochDays))

fun GoalEntry.toEntity() = GoalEntryEntity(id, goalId, kind.name, amountMinor, on.toEpochDays(), reminderOn?.toEpochDays(),
    createdAt.toEpochMilliseconds())
