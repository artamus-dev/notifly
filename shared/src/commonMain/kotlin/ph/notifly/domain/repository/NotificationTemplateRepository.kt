package ph.notifly.domain.repository

import kotlinx.coroutines.flow.Flow
import ph.notifly.domain.model.NotificationTemplate

/** Templates are private to this installation and are never queued for sync. */
interface NotificationTemplateRepository {
    fun observe(): Flow<List<NotificationTemplate>>
    suspend fun enabledFor(sourceApp: String): List<NotificationTemplate>
    suspend fun save(template: NotificationTemplate): Long
    suspend fun delete(id: Long)
}
