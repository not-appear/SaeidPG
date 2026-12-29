package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.ProfileItem

/** SaeidPG 2.4.9-Spg6: a validated clean IP with its address family. */
data class CleanIpTarget(val ip: String, val family: IpFamily)

/**
 * SaeidPG 2.4.9-Spg6: applies a scanned clean IP to a profile through the reversible Cloudflare dialMode preset.
 *
 * An IPv4 clean IP goes into Mode 1 (`IPV4_DECOY`, keeping the profile's decoy domain); an IPv6 clean IP goes
 * into Mode 2 (`IPV6_OOB`). The preset captures the profile's original five fields on OFF → ON only and always
 * re-applies from that snapshot, so rotating to another clean IP later never overwrites the original address,
 * and turning the preset off restores the original server, dialMode, finalMask, echConfigList and fingerprint
 * byte-for-byte.
 *
 * Pure JVM, unit-tested in CleanIpAutoRotateTest.
 */
object CleanIpApply {

    /** Validates a candidate IP literal (IPv4 or IPv6, with or without brackets); null when invalid. */
    fun target(rawIp: String?): CleanIpTarget? {
        val text = rawIp?.trim() ?: return null
        if (text.isEmpty()) return null
        if (text.contains(':')) {
            val v6 = CloudflareDialModePreset.normalizeIpv6(text) ?: return null
            return CleanIpTarget(v6, IpFamily.V6)
        }
        val v4 = CloudflareDialModePreset.normalizeIpv4(text) ?: return null
        return CleanIpTarget(v4, IpFamily.V4)
    }

    /** The Cloudflare dialMode mode a clean IP of [family] is applied with. */
    fun modeFor(family: IpFamily): String =
        if (family == IpFamily.V6) CloudflareDialModePreset.MODE_IPV6_OOB else CloudflareDialModePreset.MODE_IPV4_DECOY

    /**
     * Applies [rawIp] to an eligible profile, preserving its active preset source and decoy domain and never
     * replacing the saved original snapshot. Returns null for an invalid IP or an ineligible profile.
     */
    fun applyToProfile(profile: ProfileItem, rawIp: String): ProfileItem? {
        val target = target(rawIp) ?: return null
        if (!CloudflareDialModePreset.isEligible(profile)) return null
        val source = profile.cfDialModeSource ?: CloudflareDialModePreset.SOURCE_PROFILE
        val ipv4 = if (target.family == IpFamily.V4) target.ip else profile.cfDialModeIpv4
        val ipv6 = if (target.family == IpFamily.V6) target.ip else profile.cfDialModeIpv6
        val outcome = CloudflareDialModePreset.setProfile(
            profile = profile,
            enabled = true,
            mode = modeFor(target.family),
            ipv6 = ipv6,
            source = source,
            ipv4 = ipv4,
            domain = profile.cfDialModeDomain,
        )
        return (outcome as? CloudflareDialModePreset.ProfileOutcome.Updated)?.profile ?: run {
            // An ineligible profile: the only Skipped outcome. Never reached after the isEligible check.
            null
        }
    }

    /** The clean IP currently written into [profile]'s server field, or null when the preset is off. */
    fun activeCleanIp(profile: ProfileItem): String? {
        if (profile.cfDialModeEnabled != true) return null
        val mode = CloudflareDialModePreset.normalizedMode(profile.cfDialModeMode)
        return if (mode == CloudflareDialModePreset.MODE_IPV6_OOB) {
            CloudflareDialModePreset.normalizeIpv6(profile.cfDialModeIpv6)
                ?: CloudflareDialModePreset.normalizeIpv6(profile.server)
        } else {
            CloudflareDialModePreset.normalizeIpv4(profile.cfDialModeIpv4)
                ?: CloudflareDialModePreset.normalizeIpv4(profile.server)
        }
    }
}
