package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ph.notifly.domain.model.NotificationTemplate
import ph.notifly.domain.model.TransactionType

@Entity(
    tableName = "notification_templates",
    indices = [Index(value = ["sourceApp", "pattern"], unique = true)],
)
data class NotificationTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sourceApp: String,
    val pattern: String,
    val type: String,
    val merchant: String?,
    val enabled: Boolean,
)

fun NotificationTemplateEntity.toDomain() = NotificationTemplate(
    id = id,
    sourceApp = sourceApp,
    pattern = pattern,
    type = TransactionType.valueOf(type),
    merchant = merchant,
    enabled = enabled,
)

fun NotificationTemplate.toEntity() = NotificationTemplateEntity(
    id = id,
    sourceApp = sourceApp,
    pattern = pattern,
    type = type.name,
    merchant = merchant,
    enabled = enabled,
)
