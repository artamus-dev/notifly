package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.AllowedApp

interface AllowListRepository {
    fun observeAll(): Flow<List<AllowedApp>>
    suspend fun isAllowed(packageName: String): Boolean
    suspend fun setListening(packageName: String, listening: Boolean)
    /** Marks an existing package as eligible for account linking without changing listening. */
    suspend fun setFinance(packageName: String, finance: Boolean)
    suspend fun setCategory(packageName: String, categoryId: Long?)
    suspend fun incrementCapturedCount(packageName: String)
}
