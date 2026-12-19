package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Membership of one ordinary row in a split purchase. The anchor row keeps the capture identity and lists itself. Local only; never synced. */
@Entity(tableName = "purchase_lines", indices = [Index("anchorId")], foreignKeys = [
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["anchorId"], onDelete = ForeignKey.CASCADE)])
data class PurchaseLineEntity(@PrimaryKey val transactionId: Long, val anchorId: Long)
