package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.AllowedApp

interface AllowListRepository {
    fun observeAll(): Flow<List<AllowedApp>>
    /** Currently installed choices; saved rows remain available through [observeAll] for history. */
    fun observeInstalled(): Flow<List<AllowedApp>> = observeAll()
    suspend fun isAllowed(packageName: String): Boolean
    suspend fun setListening(packageName: String, listening: Boolean)
    /** Marks an existing package as eligible for account linking without changing listening. */
    suspend fun setFinance(packageName: String, finance: Boolean)
    suspend fun setCategory(packageName: String, categoryId: Long?)
    suspend fun incrementCapturedCount(packageName: String)
    suspend fun blockedSenderLabels(packageName: String): List<String>
    suspend fun setMessagingSettings(packageName: String, unverifiedSource: Boolean, blockedSenderLabels: List<String>)
}
