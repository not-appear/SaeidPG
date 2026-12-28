package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.CfDialModeSnapshot
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType

/**
 * SaeidPG: the reversible Cloudflare dialMode preset (the patterniha recipe), per config AND per subscription.
 *
 * The preset replaces five profile fields in one of two modes:
 *
 *  - Mode 1 — IPv4 Decoy222 (the default): server = [IPV4_DECOY_SERVER], dialMode = [IPV4_DECOY_DIAL_MODE]
 *    (exact case preserved), finalMask and echConfigList cleared, fingerPrint = [IPV4_DECOY_FINGERPRINT].
 *  - Mode 2 — IPv6 oob.0: server = a Cloudflare IPv6 address (default [DEFAULT_IPV6], editable per config or
 *    subscription), dialMode = [IPV6_OOB_DIAL_MODE]; finalMask, echConfigList and fingerPrint are kept as they are.
 *
 * Turning the preset off restores all five fields byte-for-byte from [CfDialModeSnapshot], which is captured
 * ONLY on the transition OFF → ON (and never overwritten while the preset is on), so switching
 * Mode 1 → Mode 2 → OFF never leaves a Mode 1 mutation behind.
 *
 * Precedence rule (deterministic, also documented in the UI copy):
 *  - Every active preset has a source: [SOURCE_PROFILE] for a per-config switch, [SOURCE_SUBSCRIPTION] for the
 *    preset of the profile's subscription.
 *  - A subscription preset applies to the eligible profiles of that subscription whose source is NONE (off) or
 *    [SOURCE_SUBSCRIPTION], and leaves explicit per-config [SOURCE_PROFILE] overrides intact.
 *  - Turning a subscription preset OFF restores every profile it covered ([SOURCE_SUBSCRIPTION]) to its exact
 *    original snapshot and leaves per-config overrides alone.
 *  - Turning a per-config switch OFF restores the profile and clears its source to NONE.
 *  - On a subscription refresh, freshly fetched values become the new original snapshot for profiles that carry
 *    an active preset (or are covered by the subscription's active preset), and the preset is re-applied cleanly;
 *    a later OFF therefore restores the latest fetched values.
 *
 * Everything here is pure (no Android imports) and unit-tested in CloudflareDialModePresetTest.
 */
object CloudflareDialModePreset {

    const val MODE_IPV4_DECOY = "IPV4_DECOY"
    const val MODE_IPV6_OOB = "IPV6_OOB"

    const val SOURCE_PROFILE = "PROFILE"
    const val SOURCE_SUBSCRIPTION = "SUBSCRIPTION"

    /** Mode 1 defaults — exact case as requested; the IPv4 and the decoy domain are editable per config/subscription. */
    const val IPV4_DECOY_SERVER = "188.114.99.0"
    const val IPV4_DECOY_DOMAIN = "chatgpt.com"
    const val IPV4_DECOY_DIAL_MODE_PREFIX = "Decoy222.auto."
    const val IPV4_DECOY_DIAL_MODE = IPV4_DECOY_DIAL_MODE_PREFIX + IPV4_DECOY_DOMAIN
    const val IPV4_DECOY_FINGERPRINT = "chrome"

    /** Mode 2 values. */
    const val IPV6_OOB_DIAL_MODE = "oob.0"

    /**
     * A Cloudflare proxy IPv6 literal from Cloudflare's own 2606:4700::/32 range, used when the user leaves the
     * IPv6 field blank. Any valid IPv6 literal can be entered instead.
     */
    const val DEFAULT_IPV6 = "2606:4700:3030::6815:1001"

    /**
     * Config types the preset applies to cleanly: Xray outbound profiles that carry a standard server address and
     * stream settings. Complex types (CUSTOM, CUSTOM_OUTBOUND, POLICYGROUP, PROXYCHAIN) and the core-own types
     * (WIREGUARD, HYSTERIA2, HYSTERIA, MASQUE, AETHER) are skipped.
     */
    val ELIGIBLE_TYPES: Set<EConfigType> = setOf(
        EConfigType.VLESS,
        EConfigType.VMESS,
        EConfigType.TROJAN,
        EConfigType.SHADOWSOCKS,
        EConfigType.SOCKS,
        EConfigType.HTTP,
    )

    /** Mode 1 is the default: an unknown or blank mode resolves to [MODE_IPV4_DECOY]. */
    fun normalizedMode(mode: String?): String =
        if (mode == MODE_IPV6_OOB) MODE_IPV6_OOB else MODE_IPV4_DECOY

    fun isEligible(profile: ProfileItem): Boolean = profile.configType in ELIGIBLE_TYPES

    /** The short label used on the config badge: "Decoy222" or "oob.0". */
    fun modeLabel(mode: String?): String =
        if (normalizedMode(mode) == MODE_IPV6_OOB) "oob.0" else "Decoy222"

    /** The active mode of [profile], or null when the preset is off. */
    fun activeMode(profile: ProfileItem): String? =
        if (profile.cfDialModeEnabled == true) normalizedMode(profile.cfDialModeMode) else null

    /** The active mode of a subscription preset, or null when it is off. */
    fun activeMode(enabled: Boolean, mode: String?): String? =
        if (enabled) normalizedMode(mode) else null

    /**
     * Validates an IPv6 literal, with or without surrounding brackets. Returns the address trimmed and without
     * brackets, or null when it is not a valid IPv6 literal (an embedded IPv4 tail is accepted).
     */
    fun normalizeIpv6(raw: String?): String? {
        if (raw == null) return null
        var text = raw.trim()
        if (text.length >= 2 && text.startsWith("[") && text.endsWith("]")) {
            text = text.substring(1, text.length - 1).trim()
        }
        if (text.isEmpty()) return null
        if (text.contains('[') || text.contains(']')) return null
        // A zone index (fe80::1%eth0) is not something a proxy address should carry.
        if (text.contains('%')) return null

        val firstDouble = text.indexOf("::")
        if (firstDouble >= 0 && text.indexOf("::", firstDouble + 2) >= 0) return null
        val compressed = firstDouble >= 0
        val headText = if (compressed) text.substring(0, firstDouble) else text
        val tailText = if (compressed) text.substring(firstDouble + 2) else ""
        if (headText.startsWith(":") || headText.endsWith(":")) return null
        if (tailText.startsWith(":") || tailText.endsWith(":")) return null
        // A single colon at either end without "::" is invalid.
        if (!compressed && (text.startsWith(":") || text.endsWith(":"))) return null

        val head = if (headText.isEmpty()) emptyList() else headText.split(":")
        val tail = if (tailText.isEmpty()) emptyList() else tailText.split(":")
        val tokens = head + tail
        var groups = 0
        for ((index, token) in tokens.withIndex()) {
            if (token.isEmpty()) return null
            if (token.contains('.')) {
                // An embedded IPv4 tail counts as two groups and may only be the last token.
                if (index != tokens.lastIndex || !isIpv4Tail(token)) return null
                groups += 2
            } else {
                if (token.length !in 1..4) return null
                if (token.any { it.digitToIntOrNull(16) == null }) return null
                groups += 1
            }
        }
        return when {
            compressed -> if (groups <= 7) text else null
            else -> if (groups == 8) text else null
        }
    }

    private fun isIpv4Tail(token: String): Boolean {
        val parts = token.split(".")
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it.isDigit() } && part.toInt() in 0..255
        }
    }

    fun isValidIpv6(raw: String?): Boolean = normalizeIpv6(raw) != null

    /** The IPv6 address actually written to the profile: the valid custom one, else [DEFAULT_IPV6]. */
    fun resolvedIpv6(custom: String?): String = normalizeIpv6(custom) ?: DEFAULT_IPV6

    /**
     * Validates a clean IPv4 address ("188.114.99.0"): four dotted decimal octets 0..255, no leading zeros,
     * no brackets or port, and no whitespace inside. Surrounding whitespace is trimmed; null when invalid.
     */
    fun normalizeIpv4(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty()) return null
        val parts = text.split('.')
        if (parts.size != 4) return null
        parts.forEach { part ->
            if (part.isEmpty() || part.length > 3) return null
            if (part.length > 1 && part.startsWith("0")) return null
            if (!part.all { it in '0'..'9' }) return null
            if (part.toInt() !in 0..255) return null
        }
        return text
    }

    fun isValidIpv4(raw: String?): Boolean = normalizeIpv4(raw) != null

    /** The IPv4 address actually written to the profile: the valid custom one, else [IPV4_DECOY_SERVER]. */
    fun resolvedIpv4(custom: String?): String = normalizeIpv4(custom) ?: IPV4_DECOY_SERVER

    /**
     * Validates the decoy domain ("chatgpt.com"): a dotted host name of letters, digits and hyphens with at
     * least two labels (no scheme, path, port or whitespace inside), each label 1..63 chars not starting or
     * ending with '-', the last label not all digits. Surrounding whitespace is trimmed and the case is kept
     * as written; null when invalid.
     */
    fun normalizeDecoyDomain(raw: String?): String? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty() || text.length > 253) return null
        if (text.any { it.isWhitespace() }) return null
        if (text.contains("://") || text.contains('/') || text.contains(':') || text.contains('?') ||
            text.contains('#') || text.contains('@') || text.contains('[') || text.contains(']')
        ) return null
        val labels = text.split('.')
        if (labels.size < 2) return null
        labels.forEach { label ->
            if (label.isEmpty() || label.length > 63) return null
            if (label.startsWith("-") || label.endsWith("-")) return null
            if (!label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }) return null
        }
        if (labels.last().all { it in '0'..'9' }) return null
        return text
    }

    fun isValidDecoyDomain(raw: String?): Boolean = normalizeDecoyDomain(raw) != null

    /** The decoy domain actually written to the profile: the valid custom one, else [IPV4_DECOY_DOMAIN]. */
    fun resolvedDecoyDomain(custom: String?): String = normalizeDecoyDomain(custom) ?: IPV4_DECOY_DOMAIN

    /** The Mode 1 dialMode string: "Decoy222.auto.<domain>", with the exact prefix case. */
    fun decoyDialMode(domain: String?): String = IPV4_DECOY_DIAL_MODE_PREFIX + resolvedDecoyDomain(domain)

    /** A snapshot of the five fields as they are now. */
    fun snapshotOf(profile: ProfileItem): CfDialModeSnapshot =
        CfDialModeSnapshot(
            server = profile.server,
            dialMode = profile.dialMode,
            finalMask = profile.finalMask,
            echConfigList = profile.echConfigList,
            fingerPrint = profile.fingerPrint,
        )

    /** Puts the five fields back exactly as [snapshot] holds them (null stays null, "" stays ""). */
    fun restore(profile: ProfileItem, snapshot: CfDialModeSnapshot): ProfileItem =
        profile.copy(
            server = snapshot.server,
            dialMode = snapshot.dialMode,
            finalMask = snapshot.finalMask,
            echConfigList = snapshot.echConfigList,
            fingerPrint = snapshot.fingerPrint,
        )

    /**
     * Applies [mode] to a profile that is in its original (non-preset) state. Mode 1 sets the exact recipe values
     * and clears finalMask and echConfigList; Mode 2 sets the IPv6 address and `oob.0` and leaves the other three
     * fields as they are.
     */
    fun applyMode(
        profile: ProfileItem,
        mode: String?,
        customIpv6: String? = null,
        customIpv4: String? = null,
        customDomain: String? = null,
    ): ProfileItem =
        when (normalizedMode(mode)) {
            MODE_IPV6_OOB -> profile.copy(
                server = resolvedIpv6(customIpv6),
                dialMode = IPV6_OOB_DIAL_MODE,
            )

            else -> profile.copy(
                server = resolvedIpv4(customIpv4),
                dialMode = decoyDialMode(customDomain),
                finalMask = "",
                echConfigList = "",
                fingerPrint = IPV4_DECOY_FINGERPRINT,
            )
        }

    /** Outcome of turning the preset on or off on one profile. */
    sealed interface ProfileOutcome {
        /** The preset is on with [activeMode], or was turned off with null. */
        data class Updated(val profile: ProfileItem, val activeMode: String?) : ProfileOutcome

        /** Ineligible profile: nothing was changed. [reason] is a stable token ("NOT_ELIGIBLE"). */
        data class Skipped(val profile: ProfileItem, val reason: String) : ProfileOutcome
    }

    const val SKIP_NOT_ELIGIBLE = "NOT_ELIGIBLE"

    /**
     * Turns the preset on or off on one profile. When turning it on, the true original snapshot is captured only if
     * none is saved yet, and every mode change starts from that snapshot, so switching Mode 1 ↔ Mode 2 never keeps
     * the previous mode's mutations. When turning it off, all five fields are restored from the snapshot and the
     * snapshot is cleared.
     */
    fun setProfile(
        profile: ProfileItem,
        enabled: Boolean,
        mode: String? = null,
        ipv6: String? = null,
        source: String = SOURCE_PROFILE,
        ipv4: String? = null,
        domain: String? = null,
    ): ProfileOutcome {
        if (!enabled) {
            val original = profile.cfDialModeOriginal
            val base = if (original != null) restore(profile, original) else profile
            return ProfileOutcome.Updated(
                profile = base.copy(
                    cfDialModeEnabled = null,
                    cfDialModeMode = null,
                    cfDialModeIpv6 = null,
                    cfDialModeIpv4 = null,
                    cfDialModeDomain = null,
                    cfDialModeSource = null,
                    cfDialModeOriginal = null,
                ),
                activeMode = null,
            )
        }
        if (!isEligible(profile)) return ProfileOutcome.Skipped(profile, SKIP_NOT_ELIGIBLE)
        val original = profile.cfDialModeOriginal ?: snapshotOf(profile)
        val base = restore(profile, original)
        val normalized = normalizedMode(mode)
        val updated = applyMode(base, normalized, ipv6, ipv4, domain).copy(
            cfDialModeEnabled = true,
            cfDialModeMode = normalized,
            cfDialModeIpv6 = normalizeIpv6(ipv6),
            cfDialModeIpv4 = normalizeIpv4(ipv4),
            cfDialModeDomain = normalizeDecoyDomain(domain),
            cfDialModeSource = source,
            cfDialModeOriginal = original,
        )
        return ProfileOutcome.Updated(updated, normalized)
    }

    /** Outcome of applying the preset to every profile of a subscription. */
    data class SubscriptionOutcome(
        val profiles: Map<String, ProfileItem>,
        val applied: Int,
        val restored: Int,
        val skipped: Int,
        val changedGuids: Set<String>,
    )

    /**
     * Applies the subscription's preset setting to its profiles. With [enabled] on, every eligible profile whose
     * source is NONE or [SOURCE_SUBSCRIPTION] is (re)applied from its saved snapshot; ineligible profiles and
     * explicit per-config [SOURCE_PROFILE] overrides are left untouched and counted as skipped. With [enabled] off,
     * every [SOURCE_SUBSCRIPTION] profile is restored to its exact original snapshot; [SOURCE_PROFILE] overrides stay.
     */
    fun applyToSubscriptionProfiles(
        profiles: Map<String, ProfileItem>,
        enabled: Boolean,
        mode: String? = null,
        ipv6: String? = null,
        ipv4: String? = null,
        domain: String? = null,
    ): SubscriptionOutcome {
        val result = linkedMapOf<String, ProfileItem>()
        val changed = linkedSetOf<String>()
        var applied = 0
        var restored = 0
        var skipped = 0
        profiles.forEach { (guid, profile) ->
            val source = profile.cfDialModeSource
            if (enabled) {
                if (!isEligible(profile) || source == SOURCE_PROFILE) {
                    result[guid] = profile
                    skipped++
                    return@forEach
                }
                val outcome = setProfile(profile, true, mode, ipv6, SOURCE_SUBSCRIPTION, ipv4, domain) as ProfileOutcome.Updated
                result[guid] = outcome.profile
                applied++
                if (outcome.profile != profile) changed += guid
            } else {
                if (source == SOURCE_SUBSCRIPTION) {
                    val outcome = setProfile(profile, false) as ProfileOutcome.Updated
                    result[guid] = outcome.profile
                    restored++
                    if (outcome.profile != profile) changed += guid
                } else {
                    result[guid] = profile
                    if (source == SOURCE_PROFILE) skipped++
                }
            }
        }
        return SubscriptionOutcome(
            profiles = result,
            applied = applied,
            restored = restored,
            skipped = skipped,
            changedGuids = changed,
        )
    }

    /**
     * Subscription refresh / ProfileReplacement: [fresh] holds the freshly fetched profile for each profile of
     * [profiles] that came from this update (matched through ProfileReplacement to its reused GUID). For a profile
     * that carries an active preset — its own [SOURCE_PROFILE] override, a [SOURCE_SUBSCRIPTION] override, or the
     * subscription's preset being on — the five freshly fetched fields become the new [CfDialModeSnapshot] and the
     * active preset is re-applied on top of them. A later OFF therefore restores the latest fetched values, and an
     * explicit per-config override keeps its own mode. Profiles without any active preset stay as they are.
     */
    fun refreshProfiles(
        profiles: Map<String, ProfileItem>,
        fresh: Map<String, ProfileItem>,
        subscription: SubscriptionItem?,
    ): Map<String, ProfileItem> {
        if (subscription == null) return profiles
        val subEnabled = subscription.cfDialModeEnabled
        val subMode = subscription.cfDialModeMode
        val subIpv6 = subscription.cfDialModeIpv6
        val subIpv4 = subscription.cfDialModeIpv4
        val subDomain = subscription.cfDialModeDomain
        return profiles.mapValues { (guid, current) ->
            val incoming = fresh[guid] ?: return@mapValues current
            val source = current.cfDialModeSource
            when {
                source == SOURCE_PROFILE -> {
                    val original = snapshotOf(incoming)
                    val base = restore(current, original).copy(
                        cfDialModeEnabled = true,
                        cfDialModeOriginal = original,
                        cfDialModeSource = SOURCE_PROFILE,
                    )
                    (setProfile(
                        base,
                        enabled = true,
                        mode = current.cfDialModeMode,
                        ipv6 = current.cfDialModeIpv6,
                        source = SOURCE_PROFILE,
                        ipv4 = current.cfDialModeIpv4,
                        domain = current.cfDialModeDomain,
                    ) as ProfileOutcome.Updated).profile
                }

                source == SOURCE_SUBSCRIPTION && subEnabled -> {
                    val original = snapshotOf(incoming)
                    val base = restore(current, original).copy(
                        cfDialModeEnabled = true,
                        cfDialModeOriginal = original,
                        cfDialModeSource = SOURCE_SUBSCRIPTION,
                    )
                    (setProfile(
                        base,
                        enabled = true,
                        mode = subMode,
                        ipv6 = subIpv6,
                        source = SOURCE_SUBSCRIPTION,
                        ipv4 = subIpv4,
                        domain = subDomain,
                    ) as ProfileOutcome.Updated).profile
                }

                source == SOURCE_SUBSCRIPTION && !subEnabled -> {
                    // The subscription's preset is off: put the freshly fetched values in place and clear the preset.
                    restore(current, snapshotOf(incoming)).copy(
                        cfDialModeEnabled = null,
                        cfDialModeMode = null,
                        cfDialModeIpv6 = null,
                        cfDialModeIpv4 = null,
                        cfDialModeDomain = null,
                        cfDialModeSource = null,
                        cfDialModeOriginal = null,
                    )
                }

                subEnabled && isEligible(current) -> {
                    val original = snapshotOf(incoming)
                    val base = restore(current, original).copy(cfDialModeOriginal = original)
                    (setProfile(
                        base,
                        enabled = true,
                        mode = subMode,
                        ipv6 = subIpv6,
                        source = SOURCE_SUBSCRIPTION,
                        ipv4 = subIpv4,
                        domain = subDomain,
                    ) as ProfileOutcome.Updated).profile
                }

                else -> current
            }
        }
    }
}
