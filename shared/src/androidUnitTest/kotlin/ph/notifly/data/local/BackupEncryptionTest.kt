package ph.notifly.data.local

import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertContentEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class BackupEncryptionTest {
    @Test fun archiveInputLimitCountsSkippedAndCompressedBytes() {
        val limited = boundedBackupInput(ByteArray(101).inputStream(), 100)
        assertEquals(50L, limited.skip(50))
        assertFailsWith<IllegalArgumentException> { limited.readBytes() }
        assertEquals(100, boundedBackupInput(ByteArray(100).inputStream(), 100).readBytes().size)
    }

    private val password get() = "[TEST] separate backup password".toCharArray()
    private fun encrypt(data: ByteArray): ByteArray = ByteArrayOutputStream().also { target ->
        BackupEncryption.encrypt(target, password).use { it.write(data) }
    }.toByteArray()
    private fun decrypt(data: ByteArray, secret: CharArray = password): ByteArray =
        BackupEncryption.decrypt(data.inputStream(), secret).use { it.readBytes() }

    @Test fun authenticatesMultipleChunksAndDoesNotExposePlaintext() {
        val data = ("[TEST] private financial record\n".repeat(6000)).toByteArray()
        val encrypted = encrypt(data)
        assertContentEquals(data, decrypt(encrypted))
        assertFalse(encrypted.toString(Charsets.ISO_8859_1).contains("private financial record"))
        assertFalse(encrypted.contentEquals(encrypt(data)))
    }
    @Test fun rejectsWrongPasswordTamperingTruncationAndTrailingData() {
        val encrypted = encrypt(ByteArray(150_000) { (it % 251).toByte() })
        assertFails { decrypt(encrypted, "[TEST] different password".toCharArray()) }
        for (position in listOf(20, 50, encrypted.lastIndex)) {
            val damaged = encrypted.copyOf().apply { this[position] = (this[position].toInt() xor 1).toByte() }
            assertFails { decrypt(damaged) }
        }
        assertFails { decrypt(encrypted.copyOf(encrypted.size - 1)) }
        assertFails { decrypt(encrypted.copyOf(encrypted.size - 20)) } // Missing authenticated end marker.
        assertFails { decrypt(encrypted + byteArrayOf(1)) }
    }
    @Test fun readBackAcceptsOnlyACompleteFileUnderTheSamePassword() {
        val encrypted = encrypt(ByteArray(150_000) { (it % 251).toByte() })
        AppBackup.verify(encrypted.inputStream(), password)
        assertFails { AppBackup.verify(encrypted.copyOf(encrypted.size - 20).inputStream(), password) }
        assertFails { AppBackup.verify(ByteArray(0).inputStream(), password) }
        assertFails { AppBackup.verify(encrypted.inputStream(), "[TEST] different password".toCharArray()) }
    }
    @Test fun rejectsUnboundedChunkLengthAndShortPasswords() {
        val encrypted = encrypt(byteArrayOf(1))
        // Header is 17 bytes of magic, 16 bytes of salt, and 8 bytes of nonce prefix.
        encrypted[41] = 127
        assertFailsWith<IllegalArgumentException> { decrypt(encrypted) }
        assertFailsWith<IllegalArgumentException> { BackupEncryption.encrypt(ByteArrayOutputStream(), "123456".toCharArray()) }
    }
}
