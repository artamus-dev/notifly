package ph.notifly.data.local

import android.content.Context
import android.content.ContextWrapper
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.room.useWriterConnection
import androidx.room.useReaderConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.edit
import okio.Buffer
import org.junit.Test
import kotlin.test.*

/** Real Keystore + native SQLCipher checks, isolated in the instrumentation APK's own storage. */
class StorageSecurityTest {
    private fun fixture(): Context {
        val test = InstrumentationRegistry.getInstrumentation().context
        val root = File(test.cacheDir, "security-${System.nanoTime()}").apply { mkdirs() }
        return object : ContextWrapper(test) {
            override fun getApplicationContext(): Context = this
            override fun getDatabasePath(name: String) = if (File(name).isAbsolute) File(name) else File(File(root, "databases").apply { mkdirs() }, name)
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(root, "no_backup").apply { mkdirs() }
        }
    }
    private suspend fun seed(db: AppDatabase) {
        db.useWriterConnection { connection ->
            connection.usePrepared("INSERT INTO allowed_apps(packageName,label,kind,listening,capturedCount,finance) VALUES ('com.example.test','[TEST] Wallet','WALLET',1,0,0)") { it.step() }
            connection.usePrepared("INSERT INTO raw_captures(sourceApp,capturedAtMillis,body,result,reason,extras) VALUES ('[TEST] Wallet',1700000000000,'[TEST] secret body','UNRECOGNIZED','[TEST] no amount','[TEST] secret extras')") { it.step() }
        }
    }
    private fun count(context: Context, path: String = context.getDatabasePath(DATABASE_NAME).path): Long =
        EncryptedDatabase.driver(context).open(path).use { connection ->
            connection.prepare("SELECT COUNT(*) FROM allowed_apps WHERE packageName = 'com.example.test'").use { it.step(); it.getLong(0) }
        }

    @Test fun migratesExistingSQLitePreservesRowsAndRejectsWrongKeysWithoutDeletingData() = runBlocking {
        val context = fixture()
        val plain = getRoomDatabase(getDatabaseBuilder(context))
        seed(plain)
        plain.close()
        val file = context.getDatabasePath(DATABASE_NAME)
        assertTrue(EncryptedDatabase.isPlaintext(file))
        val encrypted = EncryptedDatabase.open(context)
        assertTrue(EncryptedDatabase.isPlaintext(file)) // Builder creation must not copy the ledger on the UI thread.
        encrypted.useReaderConnection { it.usePrepared("SELECT COUNT(*) FROM allowed_apps") { it.step(); assertEquals(1L, it.getLong(0)) } }
        assertEquals(1L, count(context))
        encrypted.close()
        assertFalse(EncryptedDatabase.isPlaintext(file))
        assertFails { BundledSQLiteDriver().open(file.path).use { it.prepare("SELECT * FROM allowed_apps").use { it.step() } } }
        EncryptedDatabase.driver(context).open(file.path).use {
            it.execSQL("PRAGMA wal_checkpoint(TRUNCATE)")
            it.execSQL("PRAGMA journal_mode = DELETE")
        }
        val bytes = file.readBytes()
        assertFails { EncryptedDatabase.driver(ByteArray(32) { 7 }).open(file.path).use { it.prepare("SELECT * FROM allowed_apps").use { it.step() } } }
        assertTrue(bytes.contentEquals(file.readBytes()), "Wrong-key access must not change the database")
        assertEquals(1L, count(context))
        // A legitimate SQLCipher reopen may checkpoint or change journal metadata; compare around the failure only.
        val beforeMissingKey = file.readBytes()
        File(context.noBackupFilesDir, "database-key.v1").delete()
        assertFailsWith<IllegalStateException> { EncryptedDatabase.open(context) }
        assertTrue(beforeMissingKey.contentEquals(file.readBytes()), "Missing-key access must not change the database")
    }

    @Test fun portableBackupAuthenticatesScrubsAndReencryptsForDestination() = runBlocking {
        val source = fixture()
        val live = EncryptedDatabase.open(source)
        seed(live)
        val password = "[TEST] portable backup password".toCharArray()
        val output = ByteArrayOutputStream()
        AppBackup.export(source, "[TEST] preferences", output, password)
        val encoded = output.toByteArray()
        assertFalse(encoded.toString(Charsets.ISO_8859_1).contains("[TEST]"))
        AppBackup.verify(encoded.inputStream(), password)
        val destination = fixture()
        val staged = AppBackup.stage(destination, encoded.inputStream(), password)
        assertEquals("[TEST] preferences", staged.preferences)
        assertEquals(0L, staged.summary.transactions)
        assertEquals(staged.summary, AppBackup.summary(live))
        assertFalse(EncryptedDatabase.isPlaintext(staged.database))
        assertEquals(1L, count(destination, staged.database.path))
        assertFails { EncryptedDatabase.driver(source).open(staged.database.path).use { it.prepare("SELECT * FROM allowed_apps").use { it.step() } } }
        EncryptedDatabase.driver(destination).open(staged.database.path).use { connection ->
            connection.prepare("SELECT body, extras FROM raw_captures").use {
                assertTrue(it.step()); assertTrue(it.isNull(0)); assertTrue(it.isNull(1))
            }
        }
        assertFails { AppBackup.stage(destination, encoded.inputStream(), "[TEST] wrong password".toCharArray()) }
        val damaged = encoded.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
        assertFails { AppBackup.stage(destination, damaged.inputStream(), password) }
        assertEquals(1L, count(source))
        AppBackup.discard(staged)
        live.close()
    }

    @Test fun legacyBackupRequiresExplicitSelectionAndRestoresIntoEncryptedStorage(): Unit = runBlocking {
        val source = fixture()
        val plain = getRoomDatabase(getDatabaseBuilder(source))
        seed(plain)
        plain.close()
        val bytes = legacyArchive(source)
        val destination = fixture()
        assertFails { AppBackup.stage(destination, bytes.inputStream(), charArrayOf()) }
        val staged = AppBackup.stage(destination, bytes.inputStream(), charArrayOf(), legacy = true)
        assertEquals("[TEST] legacy", staged.preferences)
        assertEquals(1L, count(destination, staged.database.path))
        assertFalse(EncryptedDatabase.isPlaintext(staged.database))
        AppBackup.discard(staged)
    }

    private fun legacyArchive(source: Context) = ByteArrayOutputStream().also { target ->
        ZipOutputStream(target).use { zip ->
            zip.putNextEntry(ZipEntry("preferences.txt")); zip.write("[TEST] legacy".toByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("notifly.db")); zip.write(source.getDatabasePath(DATABASE_NAME).readBytes()); zip.closeEntry()
        }
    }.toByteArray()

    @Test fun rejectsNewerSchemasAndHiddenTriggersOrViews() = runBlocking {
        for ((sql, message) in listOf(
            "PRAGMA user_version = ${DATABASE_VERSION + 1}" to "Unsupported backup version",
            "CREATE TRIGGER planted AFTER INSERT ON transactions BEGIN DELETE FROM accounts; END" to "Unexpected schema objects",
            "CREATE VIEW planted AS SELECT * FROM transactions" to "Unexpected schema objects",
        )) {
            val source = fixture()
            val plain = getRoomDatabase(getDatabaseBuilder(source))
            seed(plain)
            plain.close()
            BundledSQLiteDriver().open(source.getDatabasePath(DATABASE_NAME).path).use { it.execSQL(sql) }
            val destination = fixture()
            val failure = assertFailsWith<IllegalArgumentException>(sql) {
                AppBackup.stage(destination, legacyArchive(source).inputStream(), charArrayOf(), legacy = true)
            }
            assertEquals(message, failure.message)
            assertTrue(destination.getDatabasePath(DATABASE_NAME).parentFile!!.list().orEmpty().isEmpty(), "nothing staged is left behind")
            assertTrue(destination.cacheDir.list().orEmpty().isEmpty(), "the unpacked copy is deleted")
        }
    }

    @Test fun rejectsUnknownAndDuplicateArchiveEntriesBeforeOpeningSQLite() = runBlocking {
        val unexpected = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { it.putNextEntry(ZipEntry("unexpected")); it.write(1); it.closeEntry() }
        }.toByteArray()
        assertFailsWith<IllegalStateException> { AppBackup.stage(fixture(), unexpected.inputStream(), charArrayOf(), legacy = true) }
        val duplicate = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { zip ->
                for (name in listOf("preferences.txt", "preferencez.txt")) {
                    zip.putNextEntry(ZipEntry(name)); zip.write("[TEST]".toByteArray()); zip.closeEntry()
                }
            }
        }.toByteArray()
        val from = "preferencez.txt".toByteArray()
        val to = "preferences.txt".toByteArray()
        for (index in 0..duplicate.size - from.size) {
            if (duplicate.copyOfRange(index, index + from.size).contentEquals(from)) to.copyInto(duplicate, index)
        }
        val failure = assertFailsWith<IllegalArgumentException> {
            AppBackup.stage(fixture(), duplicate.inputStream(), charArrayOf(), legacy = true)
        }
        assertEquals("Duplicate backup entry", failure.message)
    }

    @Test fun migratesPreferencesAndDoesNotReplayStalePlaintextAfterAnInterruptedCleanup(): Unit = runBlocking {
        val context = fixture()
        val legacy = File(context.filesDir, "datastore/old.preferences_pb").apply { parentFile!!.mkdirs() }
        val encrypted = File(context.filesDir, "datastore/test.encrypted")
        val field = stringPreferencesKey("[TEST] value")
        val old = mutablePreferencesOf(field to "[TEST] old")
        val buffer = Buffer()
        PreferencesSerializer.writeTo(old, buffer)
        val oldBytes = buffer.readByteArray()
        legacy.writeBytes(oldBytes)
        val job = SupervisorJob()
        val store = encryptedPreferencesStore(context, encrypted, legacy, CoroutineScope(Dispatchers.IO + job))
        assertEquals(old, store.data.first())
        assertFalse(legacy.exists())
        store.edit { it[field] = "[TEST] new" }
        job.cancel(); job.join()
        // Simulate a crash leaving an obsolete plaintext copy after the encrypted commit.
        legacy.writeBytes(oldBytes)
        val nextJob = SupervisorJob()
        val reopened = encryptedPreferencesStore(context, encrypted, legacy, CoroutineScope(Dispatchers.IO + nextJob))
        assertEquals("[TEST] new", reopened.data.first()[field])
        assertFalse(legacy.exists())
        nextJob.cancel(); nextJob.join()
        assertFalse(encrypted.readBytes().toString(Charsets.ISO_8859_1).contains("[TEST] new"))
    }

    @Test fun preferencesAreAuthenticatedAndDoNotExposeThePinOrSearches(): Unit = runBlocking {
        val encryption = StorageEncryption(fixture())
        val serializer = EncryptedPreferencesSerializer(encryption)
        val key = stringPreferencesKey("[TEST] secret")
        val prefs = mutablePreferencesOf(key to "[TEST] private search")
        val output = ByteArrayOutputStream()
        serializer.writeTo(prefs, output)
        val encoded = output.toByteArray()
        assertFalse(encoded.toString(Charsets.ISO_8859_1).contains("private search"))
        assertEquals(prefs, serializer.readFrom(encoded.inputStream()))
        encoded[encoded.lastIndex] = (encoded.last().toInt() xor 1).toByte()
        assertFails { serializer.readFrom(encoded.inputStream()) }
    }
}
