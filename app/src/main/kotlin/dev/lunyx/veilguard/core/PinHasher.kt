package dev.lunyx.veilguard.core

import java.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PinHasher {
    private const val ITERATIONS = 160_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun newSalt(): ByteArray = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)

    fun create(pin: String, salt: ByteArray = newSalt()): Pair<String, String> {
        require(pin.length in 4..12 && pin.all(Char::isDigit)) { "PIN must contain 4–12 digits" }
        val hash = derive(pin, salt)
        return Base64.getEncoder().encodeToString(salt) to
            Base64.getEncoder().encodeToString(hash)
    }

    fun verify(pin: String, encodedSalt: String, encodedHash: String): Boolean {
        if (pin.length !in 4..12 || !pin.all(Char::isDigit)) return false
        return runCatching {
            val salt = Base64.getDecoder().decode(encodedSalt)
            val expected = Base64.getDecoder().decode(encodedHash)
            MessageDigest.isEqual(expected, derive(pin, salt))
        }.getOrDefault(false)
    }

    private fun derive(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec)
                .encoded
        } finally {
            spec.clearPassword()
        }
    }
}
