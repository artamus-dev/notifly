package ph.notifly.data.local

import android.content.Context
import androidx.room.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.execSQL
import java.io.File
import net.zetetic.database.NoopTarget
import net.zetetic.database.Logger
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver

/** SQLCipher owns database pages, journals and WAL encryption; no plaintext working database. */
internal object EncryptedDatabase {
    init {
        System.loadLibrary("sqlcipher")
        Logger.setTarget(NoopTarget())
    }

    fun driver(password: ByteArray): SQLiteDriver = SQLCipherDriver(password.joinToString("") { "%02x".format(it) }.toByteArray(), null, { _, _ ->
        // SQLCipher's default corruption handler deletes files. Preserve them for recovery instead.
        throw IllegalStateException("Encrypted database could not be opened")
    })

    fun driver(context: Context): SQLiteDriver = driver(StorageEncryption(context).databasePassword())

    fun isPlaintext(file: File): Boolean = file.inputStream().use {
        val header = ByteArray(16)
        it.read(header) == 16 && header.contentEquals("SQLite format 3\u0000".toByteArray())
    }

    fun open(context: Context): AppDatabase {
        val keyed = driver(context)
        val file = context.getDatabasePath(DATABASE_NAME)
        // Room invokes the driver on its IO query context. Never copy a user's ledger in UI injection.
        val migrating = object : SQLiteDriver by keyed {
            override fun open(fileName: String): SQLiteConnection = synchronized(EncryptedDatabase) {
                migrate(context, file, keyed)
                keyed.open(fileName)
            }
        }
        return getRoomDatabase(Room.databaseBuilder<AppDatabase>(context, file.absolutePath), migrating)
    }

    private fun migrate(context: Context, file: File, keyed: SQLiteDriver) {
        if (!file.exists() || !isPlaintext(file)) return
        val staged = File(file.parentFile, "encryption-migration.db")
        delete(staged)
        try {
            // SQLCipher with an empty password reads SQLite, including its uncheckpointed WAL.
            driver(byteArrayOf()).open(file.path).use { source ->
                source.execSQL("PRAGMA wal_checkpoint(TRUNCATE)") // mobsf-ignore: android_kotlin_sql_raw_query
                source.execSQL("PRAGMA journal_mode = DELETE") // mobsf-ignore: android_kotlin_sql_raw_query
                export(source, staged, StorageEncryption(context).databasePassword())
            }
            keyed.open(staged.path).use { verify(it) }
            // Until this atomic replacement succeeds, the original SQLite file remains intact.
            check(staged.renameTo(file)) { "Could not install encrypted database" }
            listOf("-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
        } finally { delete(staged) }
    }

    fun export(source: SQLiteConnection, target: File, password: ByteArray) {
        val version = source.prepare("PRAGMA user_version").use { it.step(); it.getLong(0) }
        val key = password.joinToString("") { "%02x".format(it) }
        source.execSQL("ATTACH DATABASE '${target.path.replace("'", "''")}' AS encrypted_copy KEY '$key'") // mobsf-ignore: android_kotlin_sql_raw_query
        try {
            source.execSQL("BEGIN") // mobsf-ignore: android_kotlin_sql_raw_query
            source.prepare("SELECT sqlcipher_export('encrypted_copy')").use { it.step() }
            source.execSQL("PRAGMA encrypted_copy.user_version = $version") // mobsf-ignore: android_kotlin_sql_raw_query
            source.execSQL("COMMIT") // mobsf-ignore: android_kotlin_sql_raw_query
        } catch (e: Throwable) {
            runCatching { source.execSQL("ROLLBACK") } // mobsf-ignore: android_kotlin_sql_raw_query
            throw e
        } finally { source.execSQL("DETACH DATABASE encrypted_copy") } // mobsf-ignore: android_kotlin_sql_raw_query
    }

    fun verify(connection: SQLiteConnection) {
        connection.prepare("PRAGMA integrity_check").use {
            check(it.step() && it.getText(0) == "ok") { "Database integrity check failed" }
        }
    }

    fun delete(file: File) = listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
}
