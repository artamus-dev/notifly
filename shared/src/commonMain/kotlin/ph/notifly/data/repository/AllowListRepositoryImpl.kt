package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import ph.notifly.data.local.AllowedAppDao
import ph.notifly.data.local.toDomain
import ph.notifly.domain.model.AllowedApp
import ph.notifly.domain.repository.AllowListRepository

class AllowListRepositoryImpl(
    private val dao: AllowedAppDao,
    private val installedPackages: Flow<Set<String>>? = null,
) : AllowListRepository {

    override fun observeAll(): Flow<List<AllowedApp>> =
        dao.observeAll().map { entities -> entities.map { it.toDomain() } }

    override fun observeInstalled(): Flow<List<AllowedApp>> = installedPackages?.let { packages ->
        combine(observeAll(), packages) { apps, installed -> apps.filter { it.packageName in installed } }
    } ?: observeAll()

    override suspend fun isAllowed(packageName: String): Boolean =
        dao.isAllowed(packageName)

    override suspend fun setListening(packageName: String, listening: Boolean) =
        dao.setListening(packageName, listening)

    override suspend fun setFinance(packageName: String, finance: Boolean) =
        dao.setFinance(packageName, finance)

    override suspend fun setCategory(packageName: String, categoryId: Long?) = dao.setCategory(packageName, categoryId)

    override suspend fun incrementCapturedCount(packageName: String) =
        dao.incrementCapturedCount(packageName)
}
