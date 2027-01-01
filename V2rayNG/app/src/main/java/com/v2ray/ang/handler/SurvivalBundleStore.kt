package com.v2ray.ang.handler

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * SaeidPG 2.4.9-Spg16: local storage and network side of the zero-trust survival bundle.
 *
 * - The passphrase is wrapped with an AES-256-GCM key that lives in the Android Keystore and only the wrapped
 *   ciphertext is kept in MMKV. It is never logged, never sent and never written to the repository or backup text.
 * - The cached bundle is kept **encrypted** (base64 of the original `SPGENC01` blob); decryption happens in memory
 *   on demand. A wrong passphrase or tampered bytes never overwrite a valid cached bundle, and a fetched bundle
 *   older than the last accepted `bundleVersion` is refused (anti-rollback).
 * - Fetch order is exactly [SurvivalBundleRunner.tierSources]: GitHub → Altare → optional custom mirror (blank by
 *   default; the app hardcodes no custom URL).
 */
object SurvivalBundleStore {

    const val PREF_CUSTOM_MIRROR_URL = "pref_survival_custom_mirror_url"
    const val PREF_PASSPHRASE_WRAPPED = "pref_survival_passphrase_wrapped"
    const val PREF_BUNDLE_BLOB = "pref_survival_bundle_blob"
    const val PREF_BUNDLE_SOURCE = "pref_survival_bundle_source"
    const val PREF_BUNDLE_FETCHED_AT = "pref_survival_bundle_fetched_at"
    const val PREF_BUNDLE_VERSION = "pref_survival_bundle_version"

    private const val KEY_ALIAS = "spg_survival_bundle_wrap_v1"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val WRAP_IV_BYTES = 12
    private const val FETCH_TIMEOUT_MS = 8000

    @Volatile
    private var memKey: String? = null

    @Volatile
    private var memBundle: SurvivalBundle? = null

    @Volatile
    private var lastMessage: String = ""

    private val cacheLock = Any()

    // ---------------------------------------------------------------- custom mirror (Tier 3, blank by default)

    fun customMirrorUrl(): String =
        MmkvManager.decodeSettingsString(PREF_CUSTOM_MIRROR_URL, "").orEmpty().trim()

    /** Saves a valid https custom mirror URL, or clears it with blank. Returns false for anything invalid. */
    fun saveCustomMirrorUrl(raw: String?): Boolean {
        val text = raw?.trim().orEmpty()
        val normalized = if (text.isEmpty()) {
            ""
        } else {
            SurvivalBundleRunner.validCustomMirrorUrl(text) ?: return false
        }
        return MmkvManager.encodeSettings(PREF_CUSTOM_MIRROR_URL, normalized)
    }

    // ---------------------------------------------------------------- passphrase (Android Keystore wrapped)

    private fun wrapKey(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    /** Wraps [passphrase] with the Keystore key and stores only the wrapped ciphertext in MMKV. */
    fun storePassphrase(passphrase: String): Boolean {
        if (passphrase.isBlank()) return false
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(passphrase.toByteArray(Charsets.UTF_8))
            if (iv.size != WRAP_IV_BYTES) return false
            val packed = Base64.getEncoder().encodeToString(iv + ct)
            val stored = MmkvManager.encodeSettings(PREF_PASSPHRASE_WRAPPED, packed)
            if (stored) {
                invalidateMemory()
                lastMessage = ""
            }
            stored
        } catch (e: Exception) {
            // Never log the passphrase or exception text; only the exception class name.
            LogUtil.w(AppConfig.TAG, "Survival: passphrase wrap failed (${e.javaClass.simpleName})")
            false
        }
    }

    /** Reads and unwraps the stored passphrase, or null when none is stored / the Keystore key changed. */
    fun readPassphrase(): String? {
        val packed = MmkvManager.decodeSettingsString(PREF_PASSPHRASE_WRAPPED).orEmpty()
        if (packed.isBlank()) return null
        return try {
            val bytes = Base64.getDecoder().decode(packed)
            if (bytes.size <= WRAP_IV_BYTES) return null
            val iv = bytes.copyOfRange(0, WRAP_IV_BYTES)
            val ct = bytes.copyOfRange(WRAP_IV_BYTES, bytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Survival: passphrase unwrap failed (${e.javaClass.simpleName})")
            null
        }
    }

    fun hasPassphrase(): Boolean = !readPassphrase().isNullOrBlank()

    fun clearPassphrase(): Boolean {
        invalidateMemory()
        lastMessage = "رمز بسته پاک شد؛ نسخهٔ داخلی آفلاین نمایش داده می‌شود."
        return MmkvManager.encodeSettings(PREF_PASSPHRASE_WRAPPED, "")
    }

    // ---------------------------------------------------------------- cached encrypted bundle

    fun cachedBlobBytes(): ByteArray? {
        val b64 = MmkvManager.decodeSettingsString(PREF_BUNDLE_BLOB).orEmpty()
        if (b64.isBlank()) return null
        return try {
            Base64.getDecoder().decode(b64).takeIf { it.size >= SurvivalBundleCrypto.MIN_BLOB_BYTES }
        } catch (_: Exception) {
            null
        }
    }

    fun storedBundleVersion(): Int = try {
        MmkvManager.decodeSettingsInt(PREF_BUNDLE_VERSION, 0)
    } catch (_: Exception) {
        0
    }

    fun storedSourceId(): String? =
        MmkvManager.decodeSettingsString(PREF_BUNDLE_SOURCE)?.takeIf { it.isNotBlank() }

    fun storedFetchedAt(): Long = try {
        MmkvManager.decodeSettingsLong(PREF_BUNDLE_FETCHED_AT, 0L)
    } catch (_: Exception) {
        0L
    }

    /**
     * The active bundle: the cached encrypted blob decrypted in memory with the stored passphrase. Returns null
     * while no passphrase is stored, when the cache is empty, or when the blob fails authentication — in which case
     * the cache is left exactly as it is.
     */
    fun currentBundle(): SurvivalBundle? {
        val blob = cachedBlobBytes() ?: return null
        val pass = readPassphrase() ?: return null
        val key = cacheKey(blob, pass)
        memBundle?.let { if (memKey == key) return it }
        synchronized(cacheLock) {
            memBundle?.let { if (memKey == key) return it }
            val plain = when (val result = SurvivalBundleCrypto.decrypt(pass, blob)) {
                is SurvivalDecryptResult.Ok -> result.plaintext
                else -> return null
            }
            val bundle = SurvivalBundleCodec.parseBytes(plain) ?: return null
            memKey = key
            memBundle = bundle
            return bundle
        }
    }

    /** The optional full guide HTML from the active bundle, when one was included. */
    fun guideHtml(): String? = currentBundle()?.guideHtml?.takeIf { it.isNotBlank() }

    private fun saveAccepted(blob: ByteArray, version: Int, tier: SurvivalTier) {
        try {
            MmkvManager.encodeSettings(PREF_BUNDLE_BLOB, Base64.getEncoder().encodeToString(blob))
            MmkvManager.encodeSettings(PREF_BUNDLE_SOURCE, tier.id)
            MmkvManager.encodeSettings(PREF_BUNDLE_FETCHED_AT, System.currentTimeMillis())
            MmkvManager.encodeSettings(PREF_BUNDLE_VERSION, version)
            invalidateMemory()
            lastMessage = ""
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Survival: cache write failed (${e.javaClass.simpleName})")
        }
    }

    /** Explicit user-requested reset: forget the cached bundle and version, keep the passphrase and custom URL. */
    fun resetCachedBundle(): Boolean {
        invalidateMemory()
        lastMessage = ""
        var ok = MmkvManager.encodeSettings(PREF_BUNDLE_BLOB, "")
        ok = MmkvManager.encodeSettings(PREF_BUNDLE_SOURCE, "") && ok
        ok = MmkvManager.encodeSettings(PREF_BUNDLE_FETCHED_AT, 0L) && ok
        ok = MmkvManager.encodeSettings(PREF_BUNDLE_VERSION, 0) && ok
        return ok
    }

    private fun invalidateMemory() {
        synchronized(cacheLock) {
            memKey = null
            memBundle = null
        }
    }

    private fun cacheKey(blob: ByteArray, passphrase: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(blob)
        digest.update(0)
        digest.update(passphrase.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(digest.digest())
    }

    // ---------------------------------------------------------------- status

    fun status(nowMs: Long = System.currentTimeMillis()): SurvivalStatus {
        val bundle = currentBundle()
        return SurvivalBundleRunner.statusFor(
            bundle = bundle,
            sourceId = storedSourceId(),
            fetchedAtMs = storedFetchedAt(),
            nowMs = nowMs,
            hasPassphrase = hasPassphrase(),
            message = lastMessage,
        )
    }

    // ---------------------------------------------------------------- refresh (the 3-tier ladder)

    /**
     * Fetches the encrypted bundle through the tiers in order and accepts the first valid one that is not older
     * than the accepted version. A wrong passphrase or tampered bytes leave the cached bundle untouched.
     */
    suspend fun refresh(): SurvivalOutcome = withContext(Dispatchers.IO) {
        val pass = readPassphrase()
        if (pass.isNullOrBlank()) {
            lastMessage = "رمز بسته وارد نشده است"
            return@withContext SurvivalOutcome(ok = false, attempted = 0, message = "رمز بسته وارد نشده است")
        }
        val existing = maxOf(storedBundleVersion(), currentBundle()?.bundleVersion ?: 0)
        val outcome = SurvivalBundleRunner.run(
            passphrase = pass,
            existingVersion = existing,
            customUrl = customMirrorUrl(),
            fetch = { url -> fetchBytes(url) },
        )
        if (outcome.ok && outcome.bundle != null && outcome.acceptedBlob != null) {
            saveAccepted(outcome.acceptedBlob, outcome.bundle.bundleVersion, outcome.source ?: SurvivalTier.GITHUB)
        } else {
            lastMessage = outcome.message
        }
        outcome
    }

    private fun fetchBytes(url: String): ByteArray? {
        HttpUtil.getUrlBytes(url, FETCH_TIMEOUT_MS)?.takeIf { it.isNotEmpty() }?.let { return it }
        val httpPort = try {
            SettingsManager.getHttpPort()
        } catch (_: Exception) {
            0
        }
        if (httpPort <= 0) return null
        return try {
            HttpUtil.getUrlBytes(
                url = url,
                timeout = FETCH_TIMEOUT_MS,
                httpPort = httpPort,
                proxyUsername = SettingsManager.getSocksUsername(),
                proxyPassword = SettingsManager.getSocksPassword(),
            )?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- offline family onboarding QR payload

    /**
     * The QR payload: stored passphrase + tier URLs (Tier 3 only if the user entered one). Generated locally on
     * demand; null before a passphrase is stored (the QR is never shown before unlocking) and never logged.
     */
    fun onboardingQrPayload(): String? = SurvivalOnboarding.qrPayload(
        passphrase = readPassphrase(),
        customUrl = customMirrorUrl(),
        tier1 = SurvivalBundleRunner.TIER1_URL,
        tier2 = SurvivalBundleRunner.TIER2_URL,
    )
}
