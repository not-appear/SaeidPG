package com.v2ray.ang.handler

/**
 * SaeidPG 2.4.9-Spg16: the native side of the Rescue Tools «اعمال» button.
 *
 * Select/fill only — it never connects, disconnects or starts a test. A clean IP goes through the app's existing
 * reversible Cloudflare dialMode 1-click apply when the selected config is eligible; a WARP preset or SNI is parked
 * as a pending choice that the next new Aether editor consumes into its fields. All values are validated before
 * anything is stored.
 */
object RescueApplyStore {

    const val KIND_CLEAN_IP = "clean_ip"
    const val KIND_SNI = "sni"

    const val PREF_PENDING_WARP = "pref_rescue_pending_warp"
    const val PREF_PENDING_SNI = "pref_rescue_pending_sni"
    const val PREF_PENDING_CLEAN_IP = "pref_rescue_pending_clean_ip"

    /** The three WARP recipes of Patt post 294, in the same order as [AetherPresets.WARP_RECIPES]. */
    private val WARP_KINDS = listOf("warp_masque_h3_1", "warp_masque_h3_2", "warp_wireguard")
    private val WARP_NAMES = listOf(
        "WARP MASQUE h3 (ECH, IPv4)",
        "WARP MASQUE h3 #2 (ECH, IPv4)",
        "WARP WireGuard (Ironclad)",
    )

    /** 0/1/2 for the three WARP recipes; -1 for any other kind. */
    fun warpIndexFor(kind: String): Int = WARP_KINDS.indexOf(kind.trim().lowercase())

    /** Kinds the bridge may apply natively. */
    fun isNativeKind(kind: String): Boolean {
        val k = kind.trim().lowercase()
        return k == KIND_CLEAN_IP || k == KIND_SNI || warpIndexFor(k) >= 0
    }

    /**
     * Applies one Rescue Tools item and returns the status string the page shows: `OK:<پیام>` or `ERR:<پیام>`.
     * Never connects or changes the running session — it only validates, stores the pending choice and, for a clean
     * IP on an eligible selected config, applies the reversible dialMode fields.
     */
    fun apply(kind: String, value: String): String {
        val k = kind.trim().lowercase()
        val v = value.trim()
        return when {
            k == KIND_CLEAN_IP -> applyCleanIp(v)
            k == KIND_SNI -> applySni(v)
            warpIndexFor(k) >= 0 -> {
                val index = warpIndexFor(k)
                val stored = try {
                    MmkvManager.encodeSettings(PREF_PENDING_WARP, index.toString())
                } catch (_: Exception) {
                    false
                }
                if (!stored) return "ERR:ذخیرهٔ انتخاب ممکن نشد"
                "OK:پریست «${WARP_NAMES.getOrElse(index) { k }}» انتخاب شد — ویرایشگر Aether را باز کن تا فیلدهایش یک‌لمسی پر شود (اتصال خودکار انجام نمی‌شود)"
            }

            else -> "ERR:این مورد در SaeidPG قابل اعمال نیست؛ از دکمهٔ کپی استفاده کن"
        }
    }

    private fun applyCleanIp(value: String): String {
        val target = CleanIpApply.target(value) ?: return "ERR:آی‌پی معتبر نیست"
        MmkvManager.encodeSettings(PREF_PENDING_CLEAN_IP, target.ip)
        val guid = MmkvManager.getSelectServer()
        val profile = guid?.let { MmkvManager.decodeServerConfig(it) }
        if (guid != null && profile != null && CloudflareDialModePreset.isEligible(profile)) {
            val outcome = CleanIpApplyStore.applyToProfile(guid, target.ip)
            if (outcome.ok) {
                val name = outcome.remarks.ifBlank { "کانفیگ انتخابی" }
                return "OK:آی‌پی ${target.ip} روی «$name» اعمال شد (فقط فیلد؛ خودت دکمهٔ اتصال را بزن)"
            }
        }
        return "OK:آی‌پی ${target.ip} انتخاب و ذخیره شد؛ کانفیگ انتخابی برای dialMode مناسب نبود"
    }

    private fun applySni(value: String): String {
        val domain = CloudflareDialModePreset.normalizeDecoyDomain(value) ?: return "ERR:دامنهٔ SNI معتبر نیست"
        val stored = try {
            MmkvManager.encodeSettings(PREF_PENDING_SNI, domain)
        } catch (_: Exception) {
            false
        }
        if (!stored) return "ERR:ذخیرهٔ انتخاب ممکن نشد"
        return "OK:دامنهٔ SNI «$domain» انتخاب شد — در ادیتور Aether (MASQUE SNI) و dialMode استفاده می‌شود (اتصال خودکار انجام نمی‌شود)"
    }

    /** The pending WARP recipe index for the next new Aether editor, consumed once (null when none). */
    fun consumePendingWarpIndex(): Int? {
        val raw = MmkvManager.decodeSettingsString(PREF_PENDING_WARP)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        MmkvManager.encodeSettings(PREF_PENDING_WARP, "")
        return raw.toIntOrNull()?.takeIf { it in WARP_KINDS.indices }
    }

    /** The pending SNI for the next new Aether editor, consumed once (null when none/invalid). */
    fun consumePendingSni(): String? {
        val raw = MmkvManager.decodeSettingsString(PREF_PENDING_SNI)?.trim().orEmpty()
        if (raw.isEmpty()) return null
        MmkvManager.encodeSettings(PREF_PENDING_SNI, "")
        return CloudflareDialModePreset.normalizeDecoyDomain(raw)
    }

    /** The last clean IP picked in Rescue Tools (kept as a convenience value; applying happens explicitly). */
    fun pendingCleanIp(): String? =
        MmkvManager.decodeSettingsString(PREF_PENDING_CLEAN_IP)?.trim()?.takeIf { it.isNotEmpty() }
}
