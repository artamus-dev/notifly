package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.datetime.LocalDate
import ph.notifly.domain.model.CardStatement
import ph.notifly.domain.model.StatementDraft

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
    /** Observes statement drafts awaiting review, newest notice first. They never appear in [observeStatements]. */
    fun observeDrafts(): Flow<List<StatementDraft>>
    /**
     * Saves [statement] through the same checks as [save] and removes the draft with it; on any failure the draft stays.
     *
     * @throws IllegalArgumentException as [save] does, or when the draft is gone or belongs to another card.
     */
    suspend fun confirmDraft(draftId: Long, statement: CardStatement, today: LocalDate): Long
    /**
     * Puts back a dismissed draft.
     *
     * @throws IllegalArgumentException when its account is no longer a card.
     */
    suspend fun restoreDraft(draft: StatementDraft)
    /** Dismisses the draft; missing IDs are ignored. */
    suspend fun deleteDraft(id: Long)
}
