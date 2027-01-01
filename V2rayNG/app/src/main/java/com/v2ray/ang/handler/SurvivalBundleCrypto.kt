package com.v2ray.ang.handler

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * SaeidPG 2.4.9-Spg16: result of decrypting one `survival.enc` blob.
 *
 * - [Ok] carries the plaintext JSON bytes; the caller parses and validates them with [SurvivalBundleCodec].
 * - [WrongPassphrase] means the GCM tag did not authenticate: either the passphrase is wrong or the bytes were
 *   tampered with. The caller must never overwrite a valid cached bundle because of this.
 * - [InvalidFormat] means the bytes are not an `SPGENC01` blob at all (for example an HTML error page from a mirror).
 */
sealed class SurvivalDecryptResult {
    class Ok(val plaintext: ByteArray) : SurvivalDecryptResult()
    object WrongPassphrase : SurvivalDecryptResult()
    object InvalidFormat : SurvivalDecryptResult()
}

/**
 * SaeidPG 2.4.9-Spg16: zero-trust crypto for the dynamic survival bundle (`presets/survival.enc`).
 *
 * The binary format matches the Python builder byte-for-byte:
 *
 * ```
 * MAGIC("SPGENC01", 8 bytes) || salt(16) || iv(12) || AES-256-GCM ciphertext+tag(16)
 * key = PBKDF2-HMAC-SHA256(passphrase UTF-8, salt, 200_000 iterations, 256 bits)
 * AAD = MAGIC
 * ```
 *
 * Pure JVM (javax.crypto only), so [SurvivalBundleCryptoTest] runs on the JVM and the interop test can decrypt the
 * real committed `presets/survival.enc` when the vault passphrase is present in the environment.
 */
object SurvivalBundleCrypto {

    const val MAGIC_TEXT = "SPGENC01"
    private val MAGIC = MAGIC_TEXT.toByteArray(Charsets.US_ASCII)
    const val ITERATIONS = 200_000
    const val SALT_BYTES = 16
    const val IV_BYTES = 12
    const val TAG_BITS = 128
    private const val KEY_BITS = 256
    private const val HEADER_BYTES = 8
    private const val TAG_BYTES = 16
    const val MIN_BLOB_BYTES = HEADER_BYTES + SALT_BYTES + IV_BYTES + TAG_BYTES
    private const val MAX_BLOB_BYTES = 8 * 1024 * 1024

    private val random = SecureRandom()

    /** Derives the 32-byte AES key with PBKDF2-HMAC-SHA256, exactly as Python's `hashlib.pbkdf2_hmac`. */
    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        require(iterations > 0) { "iterations must be positive" }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** Fresh 16-byte salt and 12-byte IV from [SecureRandom]. */
    fun freshSalt(): ByteArray = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
    fun freshIv(): ByteArray = ByteArray(IV_BYTES).also { random.nextBytes(it) }

    /** Encrypts [plaintext] into the `SPGENC01` blob format. Used by tests and by pure round-trip checks. */
    fun encrypt(
        passphrase: String,
        plaintext: ByteArray,
        salt: ByteArray = freshSalt(),
        iv: ByteArray = freshIv(),
        iterations: Int = ITERATIONS,
    ): ByteArray {
        require(salt.size == SALT_BYTES) { "salt must be $SALT_BYTES bytes" }
        require(iv.size == IV_BYTES) { "iv must be $IV_BYTES bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(deriveKey(passphrase, salt, iterations), "AES"),
            GCMParameterSpec(TAG_BITS, iv)
        )
        cipher.updateAAD(MAGIC)
        val ct = cipher.doFinal(plaintext)
        return MAGIC + salt + iv + ct
    }

    /** Decrypts one `SPGENC01` blob; never throws on bad input, returns the sealed result instead. */
    fun decrypt(passphrase: String, blob: ByteArray?, iterations: Int = ITERATIONS): SurvivalDecryptResult {
        if (blob == null || blob.size < MIN_BLOB_BYTES || blob.size > MAX_BLOB_BYTES) {
            return SurvivalDecryptResult.InvalidFormat
        }
        if (!blob.copyOfRange(0, HEADER_BYTES).contentEquals(MAGIC)) {
            return SurvivalDecryptResult.InvalidFormat
        }
        val salt = blob.copyOfRange(HEADER_BYTES, HEADER_BYTES + SALT_BYTES)
        val ivStart = HEADER_BYTES + SALT_BYTES
        val iv = blob.copyOfRange(ivStart, ivStart + IV_BYTES)
        val ct = blob.copyOfRange(ivStart + IV_BYTES, blob.size)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(deriveKey(passphrase, salt, iterations), "AES"),
                GCMParameterSpec(TAG_BITS, iv)
            )
            cipher.updateAAD(MAGIC)
            SurvivalDecryptResult.Ok(cipher.doFinal(ct))
        } catch (_: AEADBadTagException) {
            SurvivalDecryptResult.WrongPassphrase
        } catch (_: GeneralSecurityException) {
            SurvivalDecryptResult.WrongPassphrase
        } catch (_: IllegalArgumentException) {
            SurvivalDecryptResult.WrongPassphrase
        }
    }
}
