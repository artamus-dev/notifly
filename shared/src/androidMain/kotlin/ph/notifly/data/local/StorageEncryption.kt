package ph.notifly.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-bound encryption; authentication is intentionally not required for background capture. */
internal class StorageEncryption(private val context: Context) {
    private val alias = "notifly.storage.v1"

    private fun key(create: Boolean): SecretKey = synchronized(StorageEncryption::class.java) {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create && !File(context.noBackupFilesDir, "database-key.v1").exists() &&
            File(context.filesDir, "datastore").listFiles()?.none { it.name.endsWith(".encrypted") } != false) { "Storage encryption key is unavailable" }
        KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
        }.generateKey()
    }

    fun encrypt(bytes: ByteArray, purpose: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        cipher.updateAAD("$alias:$purpose".toByteArray())
        return cipher.iv + cipher.doFinal(bytes)
    }

    fun decrypt(bytes: ByteArray, purpose: String): ByteArray {
        require(bytes.size >= 28) { "Invalid encrypted data" }
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            updateAAD("$alias:$purpose".toByteArray())
            doFinal(bytes, 12, bytes.size - 12)
        }
    }

    /** A random database passphrase is wrapped by Keystore, never derived from the short app PIN. */
    fun databasePassword(): ByteArray = synchronized(StorageEncryption::class.java) {
        val file = AtomicFile(File(context.noBackupFilesDir, "database-key.v1"))
        if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
            return@synchronized decrypt(file.readFully(), "database-key")
        }
        val database = context.getDatabasePath(DATABASE_NAME)
        check(!database.exists() || EncryptedDatabase.isPlaintext(database)) { "Database key is missing" }
        val password = ByteArray(32).also(SecureRandom()::nextBytes)
        val wrapped = encrypt(password, "database-key")
        val output = file.startWrite()
        try { output.write(wrapped); file.finishWrite(output) }
        catch (e: Throwable) { file.failWrite(output); password.fill(0); throw e }
        password
    }
}
