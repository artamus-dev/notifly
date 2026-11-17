package ph.notifly.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.model.validate

// No foreign key: like DebtEntity.cardAccountId, deleting a card clears its statements in LedgerDao.deleteAccount.
@Entity(tableName = "card_statements", indices = [Index(value = ["cardAccountId", "closingDay"], unique = true)])
data class CardStatementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardAccountId: Long,
    val closingDay: Long,
    val closingBalanceMinor: Long,
    val minimumDueMinor: Long,
    val dueDay: Long,
)

/**
 * Restores dates from epoch days.
 *
 * @throws IllegalArgumentException if a stored date is invalid.
 */
fun CardStatementEntity.toDomain() = CardStatement(id, cardAccountId, LocalDate.fromEpochDays(closingDay),
    closingBalanceMinor, minimumDueMinor, LocalDate.fromEpochDays(dueDay))

/** Encodes dates as epoch days. */
fun CardStatement.toEntity() = CardStatementEntity(id, cardAccountId, closingOn.toEpochDays(), closingBalanceMinor,
    minimumDueMinor, dueOn.toEpochDays())

@Dao
interface CardStatementDao {
    @Query("SELECT * FROM card_statements ORDER BY cardAccountId, closingDay DESC") fun observe(): Flow<List<CardStatementEntity>>
    @Query("SELECT * FROM card_statements WHERE id = :id") suspend fun byId(id: Long): CardStatementEntity?
    @Query("SELECT type FROM accounts WHERE id = :id") suspend fun accountType(id: Long): String?
    @Query("SELECT COUNT(*) FROM card_statements WHERE cardAccountId = :card AND closingDay = :day AND id != :excluding")
    suspend fun duplicates(card: Long, day: Long, excluding: Long): Int
    @Upsert suspend fun upsert(entity: CardStatementEntity): Long
    @Query("DELETE FROM card_statements WHERE id = :id") suspend fun delete(id: Long)

    /**
     * Upserts the statement after validating it, checking the account is a card, and checking the card has no
     * other statement closing that day. Returns the row ID. Storage failures propagate.
     *
     * @throws IllegalArgumentException when the statement is invalid, the account is not a card, or the closing date is taken.
     */
    @androidx.room.Transaction
    suspend fun save(statement: CardStatement, today: LocalDate): Long {
        statement.validate(today)
        require(accountType(statement.cardAccountId) == "CARD") { "Choose a card." }
        val entity = statement.toEntity()
        require(duplicates(entity.cardAccountId, entity.closingDay, entity.id) == 0) { "This card already has a statement for that closing date." }
        val rowId = upsert(entity)
        return if (rowId == -1L) entity.id else rowId
    }
}
