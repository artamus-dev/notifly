package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.CardStatement

interface CardStatementRepository {
    fun observeStatements(): Flow<List<CardStatement>>
    /**
     * Saves a statement and returns its ID; zero requests a new ID. Storage failures propagate.
     *
     * @throws IllegalArgumentException with a message for the user when the statement is invalid, its
     * account is not a card, or the card already has a statement for that closing date.
     */
    suspend fun save(statement: CardStatement, today: LocalDate): Long
    /** Deletes the statement; missing IDs are ignored. */
    suspend fun delete(id: Long)
}
