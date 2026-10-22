package ph.notifly.domain.repository

import kotlinx.coroutines.flow.StateFlow
import ph.notifly.domain.model.CatalogApp

interface AppCatalogRepository {
    fun observe(): StateFlow<List<CatalogApp>>
    /** Loads the catalog, then fetches a newer one at most daily. Failures are silent and keep the current list. */
    suspend fun refresh()
}
