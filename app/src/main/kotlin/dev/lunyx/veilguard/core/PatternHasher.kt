package dev.lunyx.veilguard.core

import java.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

object PatternHasher {
    private const val ITERATIONS = 160_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun normalize(points: List<Int>): String {
        require(points.size >= 4) { "Pattern must connect at least four points" }
        require(points.all { it in 0..8 } && points.distinct().size == points.size) { "Invalid pattern" }
        return points.joinToString(separator = "-")
    }

    fun create(points: List<Int>): Pair<String, String> {
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        return Base64.getEncoder().encodeToString(salt) to
            Base64.getEncoder().encodeToString(derive(normalize(points), salt))
    }

    fun verify(points: List<Int>, encodedSalt: String, encodedHash: String): Boolean = runCatching {
        val salt = Base64.getDecoder().decode(encodedSalt)
        val expected = Base64.getDecoder().decode(encodedHash)
        MessageDigest.isEqual(expected, derive(normalize(points), salt))
    }.getOrDefault(false)

    private fun derive(pattern: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pattern.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
