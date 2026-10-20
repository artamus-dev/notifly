package ph.notifly.data.local

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Versioned chunk-authenticated envelope; bounded memory, ordered chunks and a required final tag. */
internal object BackupEncryption {
    private val magic = "NOTIFLY-BACKUP-1\n".toByteArray()
    private const val CHUNK = 64 * 1024
    private const val MAX_CHUNKS = 8256 // Bounds encrypted input to a little over the 512 MiB database cap.
    private const val ITERATIONS = 600_000

    private fun key(password: CharArray, salt: ByteArray): ByteArray {
        require(password.size in 12..128) { "Use a backup password of 12 to 128 characters" }
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    fun databasePassword(password: CharArray): ByteArray = MessageDigest.getInstance("SHA-256")
        .digest(String(password).toByteArray(Charsets.UTF_8))

    private fun crypt(mode: Int, key: ByteArray, header: ByteArray, index: Int, bytes: ByteArray): ByteArray {
        require(index < MAX_CHUNKS) { "Backup is too large" }
        val sequence = java.nio.ByteBuffer.allocate(4).putInt(index).array()
        val nonce = header.copyOfRange(header.size - 8, header.size) + sequence
        return Cipher.getInstance("AES/GCM/NoPadding").run {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(header + sequence)
            doFinal(bytes)
        }
    }

    fun encrypt(output: OutputStream, password: CharArray): OutputStream {
        val salt = ByteArray(16).also(SecureRandom()::nextBytes)
        val header = magic + salt + ByteArray(8).also(SecureRandom()::nextBytes)
        val key = key(password, salt)
        val target = DataOutputStream(output)
        target.write(header)
        return object : OutputStream() {
            val buffer = ByteArray(CHUNK)
            var count = 0
            var index = 0
            var closed = false
            private fun chunk() {
                val encrypted = crypt(Cipher.ENCRYPT_MODE, key, header, index++, buffer.copyOf(count))
                target.writeInt(encrypted.size)
                target.write(encrypted)
                count = 0
            }
            override fun write(value: Int) { buffer[count++] = value.toByte(); if (count == CHUNK) chunk() }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                var start = offset
                var left = length
                while (left > 0) {
                    val size = minOf(left, CHUNK - count)
                    bytes.copyInto(buffer, count, start, start + size)
                    count += size; start += size; left -= size
                    if (count == CHUNK) chunk()
                }
            }
            override fun close() {
                if (closed) return
                closed = true
                try { if (count > 0) chunk(); chunk() }
                finally { key.fill(0); buffer.fill(0); target.close() }
            }
        }
    }

    fun decrypt(input: InputStream, password: CharArray): InputStream {
        val source = DataInputStream(input)
        val header = ByteArray(magic.size + 24).also(source::readFully)
        require(header.copyOfRange(0, magic.size).contentEquals(magic)) { "Not an encrypted Notifly backup" }
        val key = key(password, header.copyOfRange(magic.size, magic.size + 16))
        return object : InputStream() {
            var buffer = byteArrayOf()
            var position = 0
            var index = 0
            var ended = false
            private fun availableChunk(): Boolean {
                if (position < buffer.size) return true
                if (ended) return false
                val size = source.readInt()
                require(size in 16..CHUNK + 16) { "Invalid backup chunk" }
                val encrypted = ByteArray(size).also(source::readFully)
                buffer.fill(0)
                buffer = crypt(Cipher.DECRYPT_MODE, key, header, index++, encrypted)
                position = 0
                if (buffer.isEmpty()) {
                    ended = true
                    require(source.read() == -1) { "Unexpected data after backup" }
                    key.fill(0)
                    return false
                }
                return true
            }
            override fun read(): Int = if (availableChunk()) buffer[position++].toInt() and 255 else -1
            override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
                if (length == 0) return 0
                if (!availableChunk()) return -1
                val size = minOf(length, buffer.size - position)
                buffer.copyInto(bytes, offset, position, position + size)
                position += size
                return size
            }
            override fun close() { key.fill(0); buffer.fill(0); source.close() }
        }
    }
}
