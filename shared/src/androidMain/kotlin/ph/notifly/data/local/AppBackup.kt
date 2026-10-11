package ph.notifly.data.local

import android.content.ComponentName
import android.content.Context
import android.content.Intent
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

/**
 * Whole-app backup: a zip of a database snapshot and the backup preferences.
 * Notification text is scrubbed from the snapshot; it must never leave the device.
 */
object AppBackup {
    private const val DATABASE = "notifly.db"
    private const val DATABASE_ENTRY = "notifly.db"
    private const val PREFERENCES_ENTRY = "preferences.txt"
    private const val MAX_DATABASE_BYTES = 512L * 1024 * 1024
    private const val MAX_PREFERENCES_BYTES = 256L * 1024

    fun export(context: Context, preferences: String, output: OutputStream) {
        val snapshot = File(context.cacheDir, "backup-${System.nanoTime()}.db")
        try {
            // VACUUM INTO cannot run inside a transaction, so use a dedicated connection rather than Room's.
            BundledSQLiteDriver().open(context.getDatabasePath(DATABASE).path).use {
                it.execSQL("VACUUM INTO '${snapshot.path.replace("'", "''")}'")
            }
            BundledSQLiteDriver().open(snapshot.path).use {
                it.execSQL("PRAGMA journal_mode = DELETE")
                it.execSQL("UPDATE raw_captures SET body = NULL, extras = NULL")
                // Rewrite the file so the scrubbed text does not survive in free pages.
                it.execSQL("VACUUM")
            }
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry(PREFERENCES_ENTRY))
                zip.write(preferences.encodeToByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(DATABASE_ENTRY))
                snapshot.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        } finally {
            snapshot.delete()
            File("${snapshot.path}-journal").delete()
        }
    }

    class Staged internal constructor(internal val database: File, val preferences: String)

    /** Unpacks [input] and opens it through Room so migrations and schema checks run before anything is replaced. */
    suspend fun stage(context: Context, input: InputStream): Staged {
        val staged = context.getDatabasePath("restore.db")
        delete(staged)
        try {
            var preferences: String? = null
            var database = false
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    when (entry.name) {
                        PREFERENCES_ENTRY -> preferences = zip.readCapped(MAX_PREFERENCES_BYTES).decodeToString(throwOnInvalidSequence = true)
                        DATABASE_ENTRY -> { staged.outputStream().use { zip.copyCapped(it, MAX_DATABASE_BYTES) }; database = true }
                    }
                }
            }
            require(database && preferences != null) { "Not a Notifly backup" }
            val version = BundledSQLiteDriver().open(staged.path).use { connection ->
                connection.prepare("PRAGMA user_version").use { it.step(); it.getLong(0) }
            }
            // Room would wipe a newer schema as a downgrade.
            require(version in 1..DATABASE_VERSION) { "Unsupported backup version" }
            val room = getRoomDatabase(Room.databaseBuilder<AppDatabase>(context.applicationContext, staged.path))
            try {
                room.useReaderConnection { it.usePrepared("SELECT COUNT(*) FROM transactions") { statement -> statement.step() } }
            } finally { room.close() }
            BundledSQLiteDriver().open(staged.path).use {
                it.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
                it.execSQL("PRAGMA journal_mode = DELETE")
            }
            return Staged(staged, preferences)
        } catch (e: Throwable) {
            delete(staged)
            throw e
        }
    }

    /** Swaps in a staged database and restarts the app process. Does not return. */
    fun replaceAndRestart(context: Context, staged: Staged, live: AppDatabase, activity: ComponentName) {
        // Closing checkpoints the live WAL; a leftover WAL replayed onto the new file would corrupt it.
        live.close()
        try {
            val target = context.getDatabasePath(DATABASE)
            listOf("-wal", "-shm", "-journal").forEach { File(target.path + it).delete() }
            staged.database.renameTo(target)
        } finally {
            // Room cannot reopen a closed database, so restart even if the rename failed.
            // Relaunch the running activity directly: the launcher-alias trampoline does not survive the process exit.
            context.startActivity(Intent.makeRestartActivityTask(activity))
            Runtime.getRuntime().exit(0)
        }
    }

    fun discard(staged: Staged) = delete(staged.database)

    private fun delete(file: File) = listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }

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
