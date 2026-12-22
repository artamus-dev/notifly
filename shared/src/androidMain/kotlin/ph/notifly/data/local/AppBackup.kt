package ph.notifly.data.local

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.room.Room
import androidx.room.useReaderConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.time.Instant
import ph.notifly.domain.model.LedgerSummary

/** Count archive bytes as well as decompressed entry sizes, including skips in legacy ZIP parsing. */
internal fun boundedBackupInput(input: InputStream, maximum: Long): InputStream = object : InputStream() {
    private var count = 0L
    override fun read(): Int = input.read().also { if (it >= 0) { count++; require(count <= maximum) { "Backup is too large" } } }
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val size = minOf(length.toLong(), maximum - count + 1).toInt()
        val result = input.read(bytes, offset, size)
        if (result > 0) { count += result; require(count <= maximum) { "Backup is too large" } }
        return result
    }
}

/** Portable, password-encrypted backup; raw notification text, local templates, and device lock keys are excluded. */
object AppBackup {
    const val EXTRA_RESTORE_FAILED = "ph.notifly.extra.RESTORE_FAILED"
    private const val DATABASE_ENTRY = "notifly.db"
    private const val PREFERENCES_ENTRY = "preferences.txt"
    private const val PAIRING_PROOF_ENTRY = "pairing-proof"
    private const val MAX_DATABASE_BYTES = 512L * 1024 * 1024
    private const val MAX_PREFERENCES_BYTES = 256L * 1024
    private const val MAX_ARCHIVE_BYTES = MAX_DATABASE_BYTES + MAX_PREFERENCES_BYTES + 2 * 1024 * 1024
    private const val STAGED_PREFIX = "restore-"
    private val stagedName = Regex("restore-\\d+\\.db(-wal|-shm|-journal)?")
    private val snapshotName = Regex("backup-\\d+\\.db(-wal|-shm|-journal)?")
    private val discard = object : OutputStream() {
        override fun write(value: Int) {}
        override fun write(bytes: ByteArray, offset: Int, length: Int) {}
    }

    fun export(context: Context, preferences: String, output: OutputStream, password: CharArray) = output.use {
        val snapshot = File(context.cacheDir, "backup-${System.nanoTime()}.db")
        val portableKey = BackupEncryption.databasePassword(password)
        try {
            require(preferences.toByteArray().size <= MAX_PREFERENCES_BYTES)
            EncryptedDatabase.driver(context).open(context.getDatabasePath(DATABASE_NAME).path).use { source ->
                EncryptedDatabase.export(source, snapshot, portableKey)
            }
            EncryptedDatabase.driver(portableKey).open(snapshot.path).use {
                it.execSQL("UPDATE raw_captures SET body = NULL, extras = NULL") // mobsf-ignore: android_kotlin_sql_raw_query
                it.execSQL("DELETE FROM notification_templates") // mobsf-ignore: android_kotlin_sql_raw_query
                it.execSQL("VACUUM") // mobsf-ignore: android_kotlin_sql_raw_query
            }
            require(snapshot.length() <= MAX_DATABASE_BYTES) { "Backup database is too large" }
            ZipOutputStream(BackupEncryption.encrypt(output, password)).use { zip ->
                zip.putNextEntry(ZipEntry(PREFERENCES_ENTRY))
                zip.write(preferences.encodeToByteArray())
                zip.closeEntry()
                AndroidServerSync.backupProof(context, snapshot)?.let { proof ->
                    zip.putNextEntry(ZipEntry(PAIRING_PROOF_ENTRY))
                    zip.write(proof)
                    zip.closeEntry()
                }
                zip.putNextEntry(ZipEntry(DATABASE_ENTRY))
                snapshot.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        } finally { portableKey.fill(0); EncryptedDatabase.delete(snapshot) }
    }

    /**
     * Reads a saved backup through its required final chunk. Throws unless every chunk authenticates under
     * [password] and nothing follows, so a truncated or altered file is never reported as a backup.
     */
    fun verify(input: InputStream, password: CharArray) = input.use { raw ->
        BackupEncryption.decrypt(boundedBackupInput(raw, MAX_ARCHIVE_BYTES), password).use { it.copyCapped(discard, MAX_ARCHIVE_BYTES) }
    }

    /** Writes [file] and reads it back: a provider can fail or truncate silently, so only a file that verifies counts. */
    fun save(context: Context, preferences: String, file: Uri, password: CharArray) {
        export(context, preferences, checkNotNull(context.contentResolver.openOutputStream(file, "wt")), password)
        verify(checkNotNull(context.contentResolver.openInputStream(file)), password)
    }

    suspend fun summary(database: AppDatabase): LedgerSummary = database.useReaderConnection { connection ->
        connection.usePrepared("SELECT (SELECT COUNT(*) FROM transactions), (SELECT COUNT(*) FROM accounts), " +
            "(SELECT MIN(createdAtMillis) FROM transactions), (SELECT MAX(createdAtMillis) FROM transactions)") { row ->
            row.step()
            fun instant(column: Int) = if (row.isNull(column)) null else Instant.fromEpochMilliseconds(row.getLong(column))
            LedgerSummary(row.getLong(0), row.getLong(1), instant(2), instant(3))
        }
    }

    /**
     * Deletes staged restore copies and export snapshots a killed process left behind. Call once at process
     * start, before any restore can stage: a later call could delete a copy another open preview still owns.
     */
    fun clearAbandoned(context: Context) {
        context.getDatabasePath(DATABASE_NAME).parentFile?.listFiles { file -> stagedName.matches(file.name) }?.forEach { it.delete() }
        context.cacheDir.listFiles { file -> snapshotName.matches(file.name) }?.forEach { it.delete() }
    }

    class Staged internal constructor(internal val database: File, val preferences: String, val summary: LedgerSummary,
        internal val pairingId: String? = null)

    /** Legacy plaintext ZIPs are accepted only when the user explicitly selects that mode. */
    suspend fun stage(context: Context, input: InputStream, password: CharArray, legacy: Boolean = false): Staged {
        val portable = File.createTempFile("restore-input-", ".db", context.cacheDir)
        val staged = context.getDatabasePath("$STAGED_PREFIX${System.nanoTime()}.db")
        val portableKey = if (legacy) byteArrayOf() else BackupEncryption.databasePassword(password)
        try {
            var preferences: String? = null
            var proof: ByteArray? = null
            val names = mutableSetOf<String>()
            input.use { raw ->
                val bounded = boundedBackupInput(raw, MAX_ARCHIVE_BYTES)
                val decoded = if (legacy) bounded else BackupEncryption.decrypt(bounded, password)
                decoded.use { authenticated ->
                    val zip = ZipInputStream(authenticated)
                    try {
                        while (true) {
                            val entry = zip.nextEntry ?: break
                            require(!entry.isDirectory && names.add(entry.name)) { "Duplicate backup entry" }
                            when (entry.name) {
                                PREFERENCES_ENTRY -> preferences = zip.readCapped(MAX_PREFERENCES_BYTES).decodeToString(throwOnInvalidSequence = true)
                                DATABASE_ENTRY -> portable.outputStream().use { zip.copyCapped(it, MAX_DATABASE_BYTES) }
                                PAIRING_PROOF_ENTRY -> proof = zip.readCapped(60)
                                else -> error("Unexpected backup entry")
                            }
                        }
                        require(DATABASE_ENTRY in names && PREFERENCES_ENTRY in names) { "Not a Notifly backup" }
                        // Verify the required final authentication chunk before opening any supplied SQLite file.
                        authenticated.copyCapped(discard, 1024L * 1024)
                    } finally { zip.close() }
                }
            }
            val pairingId = if (legacy) null else proof?.let { AndroidServerSync.verifyBackupProof(context, portable, it) }
            val sourceDriver = if (legacy) BundledSQLiteDriver() else EncryptedDatabase.driver(portableKey)
            sourceDriver.open(portable.path).use { connection ->
                val version = connection.prepare("PRAGMA user_version").use { it.step(); it.getLong(0) }
                // Room's downgrade fallback must never erase a newer, untrusted backup.
                require(version in 1..DATABASE_VERSION) { "Unsupported backup version" }
                // Room schema identity hashes do not validate triggers or views.
                val extras = connection.prepare("SELECT COUNT(*) FROM sqlite_master WHERE type IN ('trigger', 'view')").use { it.step(); it.getLong(0) }
                require(extras == 0L) { "Unexpected schema objects" }
                // Force full Room schema validation rather than trusting a supplied identity hash.
                connection.execSQL("DROP TABLE IF EXISTS room_master_table") // mobsf-ignore: android_kotlin_sql_raw_query
            }
            val room = getRoomDatabase(Room.databaseBuilder<AppDatabase>(context.applicationContext, portable.path), sourceDriver)
            val summary = try {
                room.reconciliationDao().validateRestoredReconciliations()
                room.validatePurchaseAdjustments()
                summary(room)
            } finally { room.close() }
            // Rewrap the portable database with this installation's random key. No plaintext intermediate.
            EncryptedDatabase.driver(portableKey).open(portable.path).use { source ->
                EncryptedDatabase.export(source, staged, StorageEncryption(context).databasePassword())
            }
            EncryptedDatabase.driver(context).open(staged.path).use { EncryptedDatabase.verify(it) }
            return Staged(staged, checkNotNull(preferences), summary, pairingId)
        } catch (e: Throwable) {
            EncryptedDatabase.delete(staged)
            throw e
        } finally { portableKey.fill(0); EncryptedDatabase.delete(portable) }
    }

    const val CAPTURE_ACTION_GENERATIONS = "capture_notification_nonces"

    internal fun replace(context: Context, staged: Staged, live: AppDatabase, resume: Boolean): Boolean {
        if (!staged.database.isFile) return false
        // A restored ledger may reuse a capture ID and revision from the current ledger.
        if (!context.getSharedPreferences(CAPTURE_ACTION_GENERATIONS, Context.MODE_PRIVATE).edit().clear().commit()) return false
        live.close()
        val target = context.getDatabasePath(DATABASE_NAME)
        val driver = EncryptedDatabase.driver(context)
        val sequences = if (target.exists()) driver.open(target.path).use { connection ->
            // Eliminate old WAL sidecars before the atomic file swap.
            connection.execSQL("PRAGMA journal_mode = DELETE") // mobsf-ignore: android_kotlin_sql_raw_query
            syncSequences.associateWith { sequence(connection, it) }
        } else emptyMap()
        driver.open(staged.database.path).use { connection ->
            connection.execSQL("PRAGMA journal_mode = DELETE") // mobsf-ignore: android_kotlin_sql_raw_query
            connection.execSQL("BEGIN IMMEDIATE") // mobsf-ignore: android_kotlin_sql_raw_query
            try {
                sequences.forEach { (table, floor) ->
                    val sequence = maxOf(sequence(connection, table), floor)
                    connection.prepare("DELETE FROM sqlite_sequence WHERE name = ?").use {
                        it.bindText(1, table)
                        it.step()
                    }
                    connection.prepare("INSERT INTO sqlite_sequence(name, seq) VALUES (?, ?)").use {
                        it.bindText(1, table)
                        it.bindLong(2, sequence)
                        it.step()
                    }
                }
                // Preserve deleted rows' intent only for a verified pairing, using fresh IDs.
                val pendingDeletes = if (resume) connection.prepare(
                    "SELECT transactionId FROM pending_changes WHERE operation = 'DELETE' ORDER BY id",
                ).use { query ->
                    buildList {
                        while (query.step()) add(query.getLong(0))
                    }
                } else emptyList()
                val pendingEdits = if (resume) connection.prepare(
                    "SELECT transactionId FROM pending_changes WHERE operation = 'UPSERT' ORDER BY id",
                ).use { query -> buildList { while (query.step()) add(query.getLong(0)) } } else emptyList()
                connection.execSQL("DELETE FROM pending_changes") // mobsf-ignore: android_kotlin_sql_raw_query
                // The restored ledger may lack anything this device uploaded since the backup, so read the server's
                // ledger again from the start and wait for approval before uploading.
                connection.execSQL("INSERT OR IGNORE INTO sync_state(id) VALUES (1)") // mobsf-ignore: android_kotlin_sql_raw_query
                connection.prepare("UPDATE sync_state SET cursor = 0, comparing = 1, compared = 0, ownChangeFloor = ?").use {
                    it.bindLong(1, sequence(connection, "pending_changes"))
                    it.step()
                }
                if (resume) {
                    pendingDeletes.forEach { transactionId ->
                        connection.prepare("INSERT INTO pending_changes(transactionId, operation) VALUES (?, 'DELETE')").use {
                            it.bindLong(1, transactionId)
                            it.step()
                        }
                    }
                    pendingEdits.forEach { transactionId ->
                        connection.prepare("INSERT INTO pending_changes(transactionId, operation) VALUES (?, 'UPSERT')").use {
                            it.bindLong(1, transactionId)
                            it.step()
                        }
                    }
                    // A row with an agreed revision was unchanged at the backup; queueing it would look like an edit.
                    connection.execSQL("INSERT INTO pending_changes(transactionId, operation) " +
                        "SELECT id, 'UPSERT' FROM transactions WHERE status = 'CONFIRMED' AND currency = 'PHP' " +
                        "AND id NOT IN (SELECT transactionId FROM pending_changes) " +
                        "AND id NOT IN (SELECT transactionId FROM sync_records WHERE transactionId IS NOT NULL AND baseRevision > 0)") // mobsf-ignore: android_kotlin_sql_raw_query
                }
                connection.execSQL("COMMIT") // mobsf-ignore: android_kotlin_sql_raw_query
            } catch (error: Throwable) {
                connection.execSQL("ROLLBACK") // mobsf-ignore: android_kotlin_sql_raw_query
                throw error
            }
        }
        // Keep the atomic replacement as the last operation. A failure before it leaves the live ledger intact.
        return staged.database.renameTo(target)
    }

    private val syncSequences = listOf("pending_changes", "transactions")

    private fun sequence(connection: SQLiteConnection, table: String): Long =
        connection.prepare("SELECT COALESCE(MAX(seq), 0) FROM sqlite_sequence WHERE name = ?").use {
            it.bindText(1, table)
            it.step()
            it.getLong(0)
        }

    fun restart(context: Context, activity: ComponentName, failed: Boolean): Nothing {
        context.startActivity(Intent.makeRestartActivityTask(activity).putExtra(EXTRA_RESTORE_FAILED, failed))
        Runtime.getRuntime().exit(0)
        error("unreachable")
    }

    fun discard(staged: Staged) = EncryptedDatabase.delete(staged.database)

    private inline fun <T> SQLiteConnection.use(block: (SQLiteConnection) -> T): T = try { block(this) } finally { close() }

    private fun InputStream.readCapped(max: Long): ByteArray =
        java.io.ByteArrayOutputStream().also { copyCapped(it, max) }.toByteArray()

    private fun InputStream.copyCapped(output: OutputStream, max: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) break
            total += count
            require(total <= max) { "Backup entry is too large" }
            output.write(buffer, 0, count)
        }
    }
}
