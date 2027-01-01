package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SaeidPG 2.4.9-Spg16: the zero-trust crypto of the survival bundle — `SPGENC01` format, PBKDF2-HMAC-SHA256,
 * AES-256-GCM round trip, wrong-passphrase and tamper rejection, and the exact defaults the Python builder uses.
 */
class SurvivalBundleCryptoTest {

    private val fastIterations = 1000

    @Test
    fun formatDefaultsMatchThePythonBuilder() {
        assertEquals("SPGENC01", SurvivalBundleCrypto.MAGIC_TEXT)
        assertEquals(8, SurvivalBundleCrypto.MAGIC_TEXT.toByteArray(Charsets.US_ASCII).size)
        assertEquals(200_000, SurvivalBundleCrypto.ITERATIONS)
        assertEquals(16, SurvivalBundleCrypto.SALT_BYTES)
        assertEquals(12, SurvivalBundleCrypto.IV_BYTES)
        // header 8 + salt 16 + iv 12 + tag 16
        assertEquals(52, SurvivalBundleCrypto.MIN_BLOB_BYTES)
    }

    @Test
    fun encryptDecryptRoundTripByteForByte() {
        val plaintext = "{\"schema\":1,\"bundleVersion\":1,\"title\":\"سلام\"}".toByteArray(Charsets.UTF_8)
        val blob = SurvivalBundleCrypto.encrypt("correct horse battery", plaintext, iterations = fastIterations)
        // MAGIC(8) + salt(16) + iv(12) + plaintext + tag(16)
        assertEquals(8 + 16 + 12 + plaintext.size + 16, blob.size)
        assertArrayEquals("SPGENC01".toByteArray(Charsets.US_ASCII), blob.copyOfRange(0, 8))

        val result = SurvivalBundleCrypto.decrypt("correct horse battery", blob, iterations = fastIterations)
        assertTrue(result is SurvivalDecryptResult.Ok)
        assertArrayEquals(plaintext, (result as SurvivalDecryptResult.Ok).plaintext)
    }

    @Test
    fun defaultIterationsRoundTrip() {
        val plaintext = "{\"ok\":true}".toByteArray(Charsets.UTF_8)
        val blob = SurvivalBundleCrypto.encrypt("family-pass", plaintext)
        val result = SurvivalBundleCrypto.decrypt("family-pass", blob)
        assertTrue(result is SurvivalDecryptResult.Ok)
        assertArrayEquals(plaintext, (result as SurvivalDecryptResult.Ok).plaintext)
    }

    @Test
    fun randomSaltAndIvMakeEveryBlobDifferent() {
        val plaintext = "same".toByteArray(Charsets.UTF_8)
        val a = SurvivalBundleCrypto.encrypt("p", plaintext, iterations = fastIterations)
        val b = SurvivalBundleCrypto.encrypt("p", plaintext, iterations = fastIterations)
        assertFalse(a.contentEquals(b))
        assertFalse(a.copyOfRange(8, 24).contentEquals(b.copyOfRange(8, 24)), "salt must be random")
        assertFalse(a.copyOfRange(24, 36).contentEquals(b.copyOfRange(24, 36)), "iv must be random")
        assertTrue(SurvivalBundleCrypto.decrypt("p", a, fastIterations) is SurvivalDecryptResult.Ok)
        assertTrue(SurvivalBundleCrypto.decrypt("p", b, fastIterations) is SurvivalDecryptResult.Ok)
    }

    @Test
    fun wrongPassphraseIsRejected() {
        val blob = SurvivalBundleCrypto.encrypt("right-pass", "payload".toByteArray(), iterations = fastIterations)
        assertTrue(SurvivalBundleCrypto.decrypt("wrong-pass", blob, fastIterations) is SurvivalDecryptResult.WrongPassphrase)
        assertTrue(SurvivalBundleCrypto.decrypt("", blob, fastIterations) is SurvivalDecryptResult.WrongPassphrase)
        // one extra character
        assertTrue(SurvivalBundleCrypto.decrypt("right-pass ", blob, fastIterations) is SurvivalDecryptResult.WrongPassphrase)
    }

    @Test
    fun tamperedBytesAreRejectedWithoutThrowing() {
        val blob = SurvivalBundleCrypto.encrypt("right-pass", "payload-1234567890".toByteArray(), iterations = fastIterations)
        // flip a bit in the ciphertext/tag area
        val tamperedCt = blob.copyOf()
        val pos = 8 + 16 + 12 + 3
        tamperedCt[pos] = (tamperedCt[pos].toInt() xor 0x01).toByte()
        assertTrue(SurvivalBundleCrypto.decrypt("right-pass", tamperedCt, fastIterations) is SurvivalDecryptResult.WrongPassphrase)

        // flip a bit in the salt or iv: authentication fails too (a different key/nonce)
        val tamperedSalt = blob.copyOf()
        tamperedSalt[10] = (tamperedSalt[10].toInt() xor 0x40).toByte()
        assertTrue(SurvivalBundleCrypto.decrypt("right-pass", tamperedSalt, fastIterations) is SurvivalDecryptResult.WrongPassphrase)

        val tamperedIv = blob.copyOf()
        tamperedIv[30] = (tamperedIv[30].toInt() xor 0x40).toByte()
        assertTrue(SurvivalBundleCrypto.decrypt("right-pass", tamperedIv, fastIterations) is SurvivalDecryptResult.WrongPassphrase)

        // truncated tag
        val truncated = blob.copyOf(blob.size - 1)
        assertTrue(SurvivalBundleCrypto.decrypt("right-pass", truncated, fastIterations) is SurvivalDecryptResult.WrongPassphrase)
    }

    @Test
    fun nonSpgencBlobsAndShortBlobsAreInvalidFormat() {
        assertTrue(SurvivalBundleCrypto.decrypt("p", null) is SurvivalDecryptResult.InvalidFormat)
        assertTrue(SurvivalBundleCrypto.decrypt("p", ByteArray(0)) is SurvivalDecryptResult.InvalidFormat)
        assertTrue(SurvivalBundleCrypto.decrypt("p", ByteArray(51)) is SurvivalDecryptResult.InvalidFormat)
        // an HTML error page from a mirror is not a bundle
        val html = "<!DOCTYPE html><html><body>404 Not Found</body></html>".toByteArray()
        assertTrue(SurvivalBundleCrypto.decrypt("p", html) is SurvivalDecryptResult.InvalidFormat)
        // a blob with a wrong magic (even long enough) is invalid format
        val blob = SurvivalBundleCrypto.encrypt("p", "x".toByteArray(), iterations = fastIterations)
        val wrongMagic = blob.copyOf()
        wrongMagic[0] = 'X'.code.toByte()
        assertTrue(SurvivalBundleCrypto.decrypt("p", wrongMagic, fastIterations) is SurvivalDecryptResult.InvalidFormat)
    }

    @Test
    fun deriveKeyIsDeterministicAnd32Bytes() {
        val salt = ByteArray(16) { it.toByte() }
        val a = SurvivalBundleCrypto.deriveKey("pass", salt, iterations = fastIterations)
        val b = SurvivalBundleCrypto.deriveKey("pass", salt, iterations = fastIterations)
        val c = SurvivalBundleCrypto.deriveKey("pass2", salt, iterations = fastIterations)
        assertEquals(32, a.size)
        assertArrayEquals(a, b)
        assertFalse(a.contentEquals(c))
    }
}
