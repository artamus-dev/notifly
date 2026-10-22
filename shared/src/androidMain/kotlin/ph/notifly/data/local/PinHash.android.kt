package ph.notifly.data.local

import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal actual fun pbkdf2(pin: String, salt: ByteArray): ByteArray =
    SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        .generateSecret(PBEKeySpec(pin.toCharArray(), salt, PIN_ITERATIONS, PIN_HASH_BYTES * 8)).encoded

internal actual fun pinSalt(): ByteArray = ByteArray(PIN_SALT_BYTES).also(SecureRandom()::nextBytes)
