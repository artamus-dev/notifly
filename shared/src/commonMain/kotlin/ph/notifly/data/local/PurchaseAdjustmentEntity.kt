package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.ForeignKey
import ph.notifly.domain.model.PurchaseRefund
import ph.notifly.domain.model.PurchaseShare
import ph.notifly.domain.model.MissionTransactionExclusion

@Entity(tableName = "purchase_refunds", primaryKeys = ["refundTransactionId"], indices = [Index("purchaseId")], foreignKeys = [
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["purchaseId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["refundTransactionId"], onDelete = ForeignKey.RESTRICT)])
data class PurchaseRefundEntity(val purchaseId: Long, val refundTransactionId: Long, val personalMinor: Long, val friendMinor: Long) {
    fun toDomain() = PurchaseRefund(purchaseId, refundTransactionId, personalMinor, friendMinor)
}
@Entity(tableName = "purchase_shares", primaryKeys = ["purchaseId"], indices = [Index(value = ["debtId"], unique = true)], foreignKeys = [
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["purchaseId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = DebtEntity::class, parentColumns = ["id"], childColumns = ["debtId"], onDelete = ForeignKey.RESTRICT)])
data class PurchaseShareEntity(val purchaseId: Long, val debtId: Long, val shareMinor: Long) {
    fun toDomain() = PurchaseShare(purchaseId, debtId, shareMinor)
}
@Entity(tableName = "mission_transaction_exclusions", primaryKeys = ["todoId", "transactionId"], indices = [Index("transactionId")], foreignKeys = [
    ForeignKey(entity = TodoEntity::class, parentColumns = ["id"], childColumns = ["todoId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.CASCADE)])
data class MissionTransactionExclusionEntity(val todoId: Long, val transactionId: Long) {
    fun toDomain() = MissionTransactionExclusion(todoId, transactionId)
}
