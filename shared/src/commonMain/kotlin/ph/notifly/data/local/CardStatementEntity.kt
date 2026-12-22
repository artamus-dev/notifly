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
import ph.notifly.domain.model.StatementDraft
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

// A separate table, so an unconfirmed draft can never be read as a statement. No foreign key, as above.
@Entity(tableName = "card_statement_drafts", indices = [Index(value = ["cardAccountId"])])
data class StatementDraftEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardAccountId: Long,
    val closingDay: Long?,
    val closingBalanceMinor: Long?,
    val minimumDueMinor: Long?,
    val dueDay: Long?,
    val noticedDay: Long,
    val sourceApp: String,
)

/**
 * Restores dates from epoch days.
 *
 * @throws IllegalArgumentException if a stored date is invalid.
 */
fun StatementDraftEntity.toDomain() = StatementDraft(id, cardAccountId, closingDay?.let(LocalDate::fromEpochDays),
    closingBalanceMinor, minimumDueMinor, dueDay?.let(LocalDate::fromEpochDays), LocalDate.fromEpochDays(noticedDay), sourceApp)

/** Encodes dates as epoch days. */
fun StatementDraft.toEntity() = StatementDraftEntity(id, cardAccountId, closingOn?.toEpochDays(), closingBalanceMinor,
    minimumDueMinor, dueOn?.toEpochDays(), noticedOn.toEpochDays(), sourceApp)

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

    @Query("SELECT * FROM card_statements WHERE cardAccountId = :card") suspend fun forCard(card: Long): List<CardStatementEntity>
    @Query("SELECT * FROM card_statement_drafts ORDER BY noticedDay DESC, id DESC") fun observeDrafts(): Flow<List<StatementDraftEntity>>
    @Query("SELECT * FROM card_statement_drafts WHERE id = :id") suspend fun draft(id: Long): StatementDraftEntity?
    @Query("SELECT * FROM card_statement_drafts WHERE cardAccountId = :card ORDER BY id") suspend fun draftsForCard(card: Long): List<StatementDraftEntity>
    @Upsert suspend fun upsertDraft(entity: StatementDraftEntity): Long
    @Query("DELETE FROM card_statement_drafts WHERE id = :id") suspend fun deleteDraft(id: Long)

    /**
     * Adds a draft for the notice. A repeat of a waiting draft only fills figures that draft is missing, and a notice
     * for a statement already saved adds nothing. Neither does one whose account is no longer a card. Storage failures propagate.
     */
    @androidx.room.Transaction
    suspend fun recordDraft(draft: StatementDraft) {
        if (accountType(draft.cardAccountId) != "CARD") return
        if (forCard(draft.cardAccountId).any { draft.isFor(it.toDomain()) }) return
        val waiting = draftsForCard(draft.cardAccountId).map { it.toDomain() }.firstOrNull { it.repeats(draft) }
        upsertDraft((waiting?.filledFrom(draft) ?: draft.copy(id = 0)).toEntity())
    }

    /**
     * Puts the draft back, or fills in the repeat that took its place meanwhile.
     *
     * @throws IllegalArgumentException when the account is no longer a card; the draft would be counted but never shown.
     */
    @androidx.room.Transaction
    suspend fun restoreDraft(draft: StatementDraft) {
        require(accountType(draft.cardAccountId) == "CARD") { "This draft's card no longer exists." }
        val waiting = draftsForCard(draft.cardAccountId).map { it.toDomain() }.firstOrNull { it.repeats(draft) }
        upsertDraft((waiting?.filledFrom(draft) ?: draft).toEntity())
    }

    /** [save]s the statement and removes the draft together, so a rejected statement leaves the draft waiting. */
    @androidx.room.Transaction
    suspend fun confirmDraft(draftId: Long, statement: CardStatement, today: LocalDate): Long {
        val draft = requireNotNull(draft(draftId)) { "This statement draft no longer exists." }
        require(statement.id == 0L && statement.cardAccountId == draft.cardAccountId) { "Choose the draft's card." }
        val id = save(statement, today)
        deleteDraft(draftId)
        return id
    }
}
