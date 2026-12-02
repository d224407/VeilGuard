package dev.lunyx.veilguard.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthenticationHasherTest {
    @Test
    fun pinHashVerifiesOnlyMatchingPin() {
        val (salt, hash) = PinHasher.create("482691")
        assertTrue(PinHasher.verify("482691", salt, hash))
        assertFalse(PinHasher.verify("482690", salt, hash))
        assertFalse(PinHasher.verify("12", salt, hash))
    }

    @Test(expected = IllegalArgumentException::class)
    fun pinCreationRejectsNonNumericCredentials() {
        PinHasher.create("12ab")
    }

    @Test
    fun patternHashVerifiesOrderedPattern() {
        val pattern = listOf(0, 1, 4, 7, 8)
        val (salt, hash) = PatternHasher.create(pattern)
        assertTrue(PatternHasher.verify(pattern, salt, hash))
        assertFalse(PatternHasher.verify(listOf(0, 1, 3, 7, 8), salt, hash))
    }

    @Test(expected = IllegalArgumentException::class)
    fun patternRequiresFourDistinctGridPoints() {
        PatternHasher.normalize(listOf(0, 1, 1))
    }
}
