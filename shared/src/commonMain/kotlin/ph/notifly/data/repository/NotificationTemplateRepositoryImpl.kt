package ph.notifly.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ph.notifly.data.local.NotificationTemplateDao
import ph.notifly.data.local.toDomain
import ph.notifly.data.local.toEntity
import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.repository.NotificationTemplateRepository

class NotificationTemplateRepositoryImpl(private val dao: NotificationTemplateDao) : NotificationTemplateRepository {
    override fun observe(): Flow<List<NotificationTemplate>> = dao.observe().map { rows -> rows.map { it.toDomain() } }

    override suspend fun enabledFor(sourceApp: String): List<NotificationTemplate> =
        dao.enabledFor(sourceApp).map { it.toDomain() }

    override suspend fun save(template: NotificationTemplate): Long {
        template.validate()
        val normalized = template.copy(pattern = template.pattern.trim().replace(Regex("\\s+"), " "))
        if (normalized.id == 0L && dao.countFor(normalized.sourceApp) >= NotificationTemplate.MAX_PER_SOURCE &&
            !dao.exists(normalized.sourceApp, normalized.pattern)) {
            throw IllegalArgumentException("An app can have up to ${NotificationTemplate.MAX_PER_SOURCE} templates.")
        }
        return dao.put(normalized.toEntity())
    }

    override suspend fun delete(id: Long) = dao.delete(id)
}
