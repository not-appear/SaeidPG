package com.v2ray.ang.handler

import java.net.URI

/** SaeidPG 2.4.9-Spg16: the three fetch tiers of the encrypted survival bundle, in order. */
enum class SurvivalTier(val id: String, val label: String) {
    GITHUB("github", "GitHub"),
    ALTARE("altare", "Altare"),
    CUSTOM("custom", "Custom"),
}

/** One tier entry to try: which tier and the exact URL to fetch. */
data class SurvivalTierSource(val tier: SurvivalTier, val url: String)

/** Result of deciding what one fetched blob means for the currently accepted bundle version. */
sealed class SurvivalFetchDecision {
    class Accepted(val bundle: SurvivalBundle) : SurvivalFetchDecision()
    object WrongPassphrase : SurvivalFetchDecision()
    object InvalidFormat : SurvivalFetchDecision()
    class RollbackRefused(val foundVersion: Int, val existingVersion: Int) : SurvivalFetchDecision()
}

/** Outcome of running the tier ladder once. */
data class SurvivalOutcome(
    val ok: Boolean,
    val bundle: SurvivalBundle? = null,
    val source: SurvivalTier? = null,
    val acceptedBlob: ByteArray? = null,
    val wrongPassphrase: Boolean = false,
    val rollbackRefused: Boolean = false,
    val attempted: Int = 0,
    val message: String = "",
)

/** What the Rescue Tools badge and the Survival settings screen show. */
data class SurvivalStatus(
    val source: String,
    val sourceLabel: String,
    val updatedAt: String,
    val bundleVersion: Int,
    val guideVersion: String,
    val warn: Boolean,
    val message: String,
)

/**
 * SaeidPG 2.4.9-Spg16: pure fetch-ladder logic of the encrypted survival bundle — tier order, https-only custom
 * mirror, anti-rollback by `bundleVersion`, GCM tamper / wrong-passphrase handling and freshness. No Android or
 * network code here, so every rule is unit-tested in [SurvivalBundleTest].
 */
object SurvivalBundleRunner {

    /** Tier 1 (primary): the encrypted blob committed in the public repository. */
    const val TIER1_URL = "https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/survival.enc"

    /** Tier 2 (mirror #1): public HTTPS mirror on Altare. Encrypted blob only — zero secrets in the URL. */
    const val TIER2_URL = "https://social-monitor.go.altare.global/spg16-mirror/survival.enc"

    /** A cached bundle fetched longer ago than this is marked stale (warning tint). */
    const val FRESH_WINDOW_MS = 24L * 60L * 60L * 1000L

    private const val MAX_CUSTOM_URL_CHARS = 500

    /**
     * Normalizes the optional Tier-3 custom mirror URL. Blank stays blank; anything that is not a plain https URL
     * with a dotted host, no credentials and no whitespace is rejected (null). The app never hardcodes a custom URL.
     */
    fun validCustomMirrorUrl(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.length > MAX_CUSTOM_URL_CHARS) return null
        if (text.any { it.isWhitespace() || it.isISOControl() }) return null
        if (text.contains("@")) return null
        val uri = try {
            URI(text)
        } catch (_: Exception) {
            return null
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) return null
        if (!uri.userInfo.isNullOrEmpty()) return null
        val host = uri.host?.lowercase().orEmpty()
        if (host.isEmpty() || !host.contains('.') || host == "localhost") return null
        return text
    }

    /** The exact fetch order: GitHub, then Altare, then the user's custom mirror only when one is entered. */
    fun tierSources(customUrl: String?): List<SurvivalTierSource> {
        val out = mutableListOf(
            SurvivalTierSource(SurvivalTier.GITHUB, TIER1_URL),
            SurvivalTierSource(SurvivalTier.ALTARE, TIER2_URL),
        )
        validCustomMirrorUrl(customUrl)?.let { out += SurvivalTierSource(SurvivalTier.CUSTOM, it) }
        return out
    }

    /**
     * Decides what one fetched blob means. Tampered bytes / a wrong passphrase fail GCM authentication and are
     * reported as [SurvivalFetchDecision.WrongPassphrase]; an older `bundleVersion` than the accepted one is refused
     * as [SurvivalFetchDecision.RollbackRefused].
     */
    fun decide(
        existingVersion: Int,
        blob: ByteArray?,
        passphrase: String,
        iterations: Int = SurvivalBundleCrypto.ITERATIONS,
    ): SurvivalFetchDecision {
        if (blob == null || blob.isEmpty()) return SurvivalFetchDecision.InvalidFormat
        val plain = when (val result = SurvivalBundleCrypto.decrypt(passphrase, blob, iterations)) {
            is SurvivalDecryptResult.InvalidFormat -> return SurvivalFetchDecision.InvalidFormat
            SurvivalDecryptResult.WrongPassphrase -> return SurvivalFetchDecision.WrongPassphrase
            is SurvivalDecryptResult.Ok -> result.plaintext
        }
        val bundle = SurvivalBundleCodec.parseBytes(plain) ?: return SurvivalFetchDecision.InvalidFormat
        if (bundle.bundleVersion < existingVersion) {
            return SurvivalFetchDecision.RollbackRefused(bundle.bundleVersion, existingVersion)
        }
        return SurvivalFetchDecision.Accepted(bundle)
    }

    /**
     * Runs the whole ladder: tries each tier in order with [fetch] (null = unavailable), accepts the first valid
     * bundle that is not older than [existingVersion], continues past invalid/old responses, and reports a wrong
     * passphrase when a fetched blob failed GCM authentication on every tier that answered. Nothing is written here.
     */
    fun run(
        passphrase: String,
        existingVersion: Int,
        customUrl: String?,
        fetch: (String) -> ByteArray?,
        iterations: Int = SurvivalBundleCrypto.ITERATIONS,
    ): SurvivalOutcome {
        if (passphrase.isBlank()) {
            return SurvivalOutcome(ok = false, attempted = 0, message = "رمز بسته وارد نشده است")
        }
        var attempted = 0
        var wrongPassphrase = false
        var rollback: SurvivalFetchDecision.RollbackRefused? = null
        for (source in tierSources(customUrl)) {
            val bytes = try {
                fetch(source.url)
            } catch (_: Exception) {
                null
            } ?: continue
            if (bytes.isEmpty()) continue
            attempted++
            when (val decision = decide(existingVersion, bytes, passphrase, iterations)) {
                is SurvivalFetchDecision.Accepted -> return SurvivalOutcome(
                    ok = true,
                    bundle = decision.bundle,
                    source = source.tier,
                    acceptedBlob = bytes,
                    attempted = attempted,
                    message = "از ${source.tier.label} خوانده شد",
                )

                SurvivalFetchDecision.WrongPassphrase -> wrongPassphrase = true
                is SurvivalFetchDecision.RollbackRefused -> rollback = decision
                SurvivalFetchDecision.InvalidFormat -> Unit
            }
        }
        return when {
            wrongPassphrase -> SurvivalOutcome(
                ok = false,
                wrongPassphrase = true,
                attempted = attempted,
                message = "رمز نادرست است یا بایت‌های بسته دستکاری شده‌اند؛ بستهٔ سالم قبلی دست‌نخورده ماند",
            )

            rollback != null -> SurvivalOutcome(
                ok = false,
                rollbackRefused = true,
                attempted = attempted,
                message = "نسخهٔ ${rollback.foundVersion} قدیمی‌تر از نسخهٔ پذیرفته‌شدهٔ ${rollback.existingVersion} است؛ رد شد",
            )

            attempted == 0 -> SurvivalOutcome(
                ok = false,
                attempted = 0,
                message = "هیچ منبعی در دسترس نبود",
            )

            else -> SurvivalOutcome(
                ok = false,
                attempted = attempted,
                message = "پاسخ منابع بستهٔ معتبر نبود",
            )
        }
    }

    /** True when the cached bundle was never fetched or is older than [FRESH_WINDOW_MS]. */
    fun isStale(fetchedAtMs: Long, nowMs: Long): Boolean =
        fetchedAtMs <= 0L || nowMs - fetchedAtMs > FRESH_WINDOW_MS

    /** Builds the status badge from the active bundle and the stored source metadata. */
    fun statusFor(
        bundle: SurvivalBundle?,
        sourceId: String?,
        fetchedAtMs: Long,
        nowMs: Long,
        hasPassphrase: Boolean,
        message: String = "",
    ): SurvivalStatus {
        if (bundle == null) {
            val text = when {
                !hasPassphrase -> "رمز بسته وارد نشده — از «تنظیمات بستهٔ رمزدار» رمز را وارد کن."
                message.isNotEmpty() -> message
                else -> "بستهٔ کش سالم نیست یا رمز درست نیست — نسخهٔ داخلی آفلاین نمایش داده می‌شود."
            }
            return SurvivalStatus(
                source = "offline",
                sourceLabel = "آفلاین داخلی",
                updatedAt = "",
                bundleVersion = 1,
                guideVersion = "",
                warn = true,
                message = text,
            )
        }
        val namedLabel = when (sourceId?.lowercase()) {
            "github" -> "GitHub"
            "altare" -> "Altare"
            "custom" -> "Custom"
            else -> "Cache"
        }
        val stale = isStale(fetchedAtMs, nowMs)
        val label = if (stale) "Cache" else namedLabel
        val text = when {
            message.isNotEmpty() -> message
            stale -> "نسخهٔ کش ذخیره‌شده قدیمی است (بیش از ۲۴ ساعت)؛ اگر اینترنت داری به‌روزرسانی را بزن."
            else -> ""
        }
        return SurvivalStatus(
            source = if (stale) "cache" else (sourceId?.lowercase() ?: "cache"),
            sourceLabel = label,
            updatedAt = bundle.updatedAt,
            bundleVersion = bundle.bundleVersion,
            guideVersion = bundle.guideVersion,
            warn = stale || message.isNotEmpty(),
            message = text,
        )
    }
}
