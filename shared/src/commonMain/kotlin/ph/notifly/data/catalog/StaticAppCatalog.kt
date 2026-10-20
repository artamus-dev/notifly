package ph.notifly.data.catalog

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import ph.notifly.domain.model.CatalogApp
import ph.notifly.domain.repository.AppCatalogRepository

/** A fixed catalog: the default on platforms with no fetch (iOS) and the stand-in for tests. */
class StaticAppCatalog(apps: List<CatalogApp> = emptyList()) : AppCatalogRepository {
    private val apps = MutableStateFlow(apps)
    override fun observe(): StateFlow<List<CatalogApp>> = apps
    override suspend fun refresh() = Unit
}
