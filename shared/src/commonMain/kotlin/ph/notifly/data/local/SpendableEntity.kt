package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.ExpectedIncome

// No foreign key: stale accountId and choice keys are ignored when the estimate is built.
@Entity(tableName = "expected_incomes")
data class ExpectedIncomeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val amountMinor: Long,
    val onDay: Long,
    val accountId: Long?,
)

/** @throws IllegalArgumentException if the stored date is invalid. */
fun ExpectedIncomeEntity.toDomain() = ExpectedIncome(id, name, amountMinor, LocalDate.fromEpochDays(onDay), accountId)

fun ExpectedIncome.toEntity() = ExpectedIncomeEntity(id, name.trim(), amountMinor, on.toEpochDays(), accountId)

/** One choice the person made about the spendable estimate; see [ph.notifly.domain.model.SpendableKeys]. */
@Entity(tableName = "spendable_choices")
data class SpendableChoiceEntity(@PrimaryKey val key: String)

@Dao
interface SpendableDao {
    @Query("SELECT * FROM expected_incomes ORDER BY onDay, id") fun observeIncome(): Flow<List<ExpectedIncomeEntity>>
    @Query("SELECT `key` FROM spendable_choices") fun observeChoices(): Flow<List<String>>
    @Upsert suspend fun upsertIncome(entity: ExpectedIncomeEntity): Long
    @Query("DELETE FROM expected_incomes WHERE id = :id") suspend fun deleteIncome(id: Long)
    @Upsert suspend fun addChoice(entity: SpendableChoiceEntity)
    @Query("DELETE FROM spendable_choices WHERE `key` = :key") suspend fun removeChoice(key: String)
}
