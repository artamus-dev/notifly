package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.ExpectedIncome

/** The person's choices and expected income for the spendable estimate. Local only: never synced. */
interface SpendableRepository {
    fun observeIncome(): Flow<List<ExpectedIncome>>
    /** Keys from [ph.notifly.domain.model.SpendableKeys] the person turned on; account and due keys mean "left out". */
    fun observeChoices(): Flow<Set<String>>
    /**
     * Saves expected income and returns its ID; zero requests a new ID. Storage failures propagate.
     *
     * @throws IllegalArgumentException with a message for the user when a field is invalid.
     */
    suspend fun saveIncome(income: ExpectedIncome): Long
    /** Deletes the income; missing IDs are ignored. */
    suspend fun deleteIncome(id: Long)
    suspend fun setChoice(key: String, on: Boolean)
}
