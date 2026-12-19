package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "blocked_senders",
    primaryKeys = ["packageName", "normalizedLabel"],
    foreignKeys = [
        ForeignKey(
            entity = AllowedAppEntity::class,
            parentColumns = ["packageName"],
            childColumns = ["packageName"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["packageName"])],
)
data class BlockedSenderEntity(
    val packageName: String,
    val normalizedLabel: String,
    val senderLabel: String,
)
