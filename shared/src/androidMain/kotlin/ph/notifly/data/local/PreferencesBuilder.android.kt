package ph.notifly.data.local

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.emptyPreferences
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import okio.Buffer
import okio.buffer
import okio.source

private var encryptedStore: DataStore<Preferences>? = null

fun appPreferences(context: Context): AppPreferences = synchronized(StorageEncryption::class.java) {
    val app = context.applicationContext
    AppPreferences(encryptedStore ?: encryptedPreferencesStore(app,
        File(app.filesDir, "datastore/notifly.encrypted"),
        File(app.filesDir, "datastore/notifly.preferences_pb"),
    ).also { encryptedStore = it })
}

/** Shared by the app and Glance. The caller must keep one active store per file. */
fun encryptedPreferencesStore(
    context: Context,
    file: File,
    legacy: File? = null,
    scope: kotlinx.coroutines.CoroutineScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob()),
): DataStore<Preferences> {
    val migrateLegacy = !file.exists()
    return DataStoreFactory.create(
        serializer = EncryptedPreferencesSerializer(StorageEncryption(context), file.name),
        migrations = listOf(object : DataMigration<Preferences> {
            override suspend fun shouldMigrate(currentData: Preferences) = legacy?.exists() == true
            override suspend fun migrate(currentData: Preferences): Preferences = if (migrateLegacy)
                checkNotNull(legacy).source().buffer().use { PreferencesSerializer.readFrom(it) } else currentData
            // Also cleans up after a crash between the encrypted commit and legacy deletion.
            override suspend fun cleanUp() { legacy?.let { check(it.delete() || !it.exists()) } }
        }),
        scope = scope,
        produceFile = { file },
    )
}

internal class EncryptedPreferencesSerializer(private val encryption: StorageEncryption, private val purpose: String = "preferences") : Serializer<Preferences> {
    override val defaultValue: Preferences = emptyPreferences()

    override suspend fun readFrom(input: InputStream): Preferences = try {
        val source = input.source().buffer()
        require(!source.request(8L * 1024 * 1024 + 1)) { "Preferences are too large" }
        val plain = encryption.decrypt(source.readByteArray(), purpose)
        try { PreferencesSerializer.readFrom(Buffer().write(plain)) } finally { plain.fill(0) }
    } catch (e: Exception) {
        // Do not install a corruption handler: a missing key must never silently clear the PIN.
        throw IOException("Encrypted preferences are unavailable", e)
    }

    override suspend fun writeTo(t: Preferences, output: OutputStream) {
        val buffer = Buffer()
        PreferencesSerializer.writeTo(t, buffer)
        val plain = buffer.readByteArray()
        try { output.write(encryption.encrypt(plain, purpose)) } finally { plain.fill(0) }
    }
}
