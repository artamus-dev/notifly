package ph.notifly.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** One CSV import. Local only: it never enters a sync payload and travels in encrypted database backups. */
@Entity(tableName = "import_batches")
data class ImportBatchEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val importedAtMillis: Long, val insertedCount: Int)

/** Links an imported transaction to its batch; deleting either side drops the link. */
@Entity(tableName = "import_batch_rows", indices = [Index("batchId")], foreignKeys = [
    ForeignKey(entity = TransactionEntity::class, parentColumns = ["id"], childColumns = ["transactionId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = ImportBatchEntity::class, parentColumns = ["id"], childColumns = ["batchId"], onDelete = ForeignKey.CASCADE)])
data class ImportBatchRowEntity(@PrimaryKey val transactionId: Long, val batchId: Long)

/** A saved CSV column mapping: column names only, never amounts. */
@Entity(tableName = "csv_column_mappings")
data class CsvColumnMappingEntity(@PrimaryKey val name: String, val dateColumn: String, val descriptionColumn: String,
    val amountColumn: String?, val debitColumn: String?, val creditColumn: String?, val referenceColumn: String?, val dateFormat: String)
