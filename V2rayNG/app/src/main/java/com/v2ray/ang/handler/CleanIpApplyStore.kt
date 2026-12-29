package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.util.LogUtil

/** SaeidPG 2.4.9-Spg6: outcome of applying a clean IP to one stored config. */
data class CleanIpProfileApplyOutcome(
    val guid: String,
    val ok: Boolean,
    val skippedIneligible: Boolean = false,
    val notFound: Boolean = false,
    val invalidIp: Boolean = false,
    val mode: String? = null,
    val ip: String? = null,
    val remarks: String = "",
    val changed: Boolean = false,
    val selectedChanged: Boolean = false,
)

/** SaeidPG 2.4.9-Spg6: outcome of applying a clean IP to every eligible config of a subscription. */
data class CleanIpSubscriptionApplyOutcome(
    val subscriptionId: String,
    val ok: Boolean,
    val applied: Int = 0,
    val skipped: Int = 0,
    val changed: Boolean = false,
    val selectedChanged: Boolean = false,
    val invalidIp: Boolean = false,
    val notFound: Boolean = false,
    val ip: String? = null,
    val remarks: String = "",
)

/**
 * SaeidPG 2.4.9-Spg6: storage side of the clean-IP 1-click Apply.
 *
 * - [applyToProfile] writes the IP into the profile through [CleanIpApply] (the reversible Cloudflare dialMode
 *   preset): the original five fields are snapshotted once on OFF → ON and never overwritten, so turning the
 *   preset off restores the original address.
 * - [applyToSubscription] goes through [CloudflareDialModeStore.setSubscription], which applies to every
 *   eligible config without a per-config (`PROFILE`) override and keeps the subscription's own preset in sync
 *   (so a subscription refresh re-applies the chosen IP instead of dropping it).
 */
object CleanIpApplyStore {

    fun subscriptionIdOf(profile: ProfileItem): String =
        profile.subscriptionId.ifEmpty { AppConfig.DEFAULT_SUBSCRIPTION_ID }

    fun subscriptionLabel(subscriptionId: String): String? =
        MmkvManager.decodeSubscription(subscriptionId)?.remarks?.takeIf { it.isNotBlank() }

    /** How many of the subscription's configs the preset can apply to. */
    fun eligibleCount(subscriptionId: String): Int =
        MmkvManager.decodeServerList(subscriptionId).count { guid ->
            MmkvManager.decodeServerConfig(guid)?.let { CloudflareDialModePreset.isEligible(it) } == true
        }

    fun applyToProfile(guid: String, rawIp: String): CleanIpProfileApplyOutcome {
        val target = CleanIpApply.target(rawIp)
            ?: return CleanIpProfileApplyOutcome(guid, ok = false, invalidIp = true)
        val profile = MmkvManager.decodeServerConfig(guid)
            ?: return CleanIpProfileApplyOutcome(guid, ok = false, notFound = true)
        if (!CloudflareDialModePreset.isEligible(profile)) {
            return CleanIpProfileApplyOutcome(
                guid = guid, ok = false, skippedIneligible = true, remarks = profile.remarks, ip = target.ip
            )
        }
        val updated = CleanIpApply.applyToProfile(profile, target.ip)
            ?: return CleanIpProfileApplyOutcome(
                guid = guid, ok = false, skippedIneligible = true, remarks = profile.remarks, ip = target.ip
            )
        val changed = updated != profile
        if (changed) {
            try {
                MmkvManager.encodeServerConfig(guid, updated)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Clean IP: failed to save profile $guid", e)
                return CleanIpProfileApplyOutcome(guid, ok = false, remarks = profile.remarks, ip = target.ip)
            }
        }
        return CleanIpProfileApplyOutcome(
            guid = guid,
            ok = true,
            mode = CloudflareDialModePreset.normalizedMode(updated.cfDialModeMode),
            ip = target.ip,
            remarks = updated.remarks,
            changed = changed,
            selectedChanged = changed && MmkvManager.getSelectServer() == guid,
        )
    }

    /** Applies to the currently selected config; null when no config is selected. */
    fun applyToSelected(rawIp: String): CleanIpProfileApplyOutcome? {
        val guid = MmkvManager.getSelectServer() ?: return null
        return applyToProfile(guid, rawIp)
    }

    fun applyToSubscription(subscriptionId: String, rawIp: String): CleanIpSubscriptionApplyOutcome {
        val target = CleanIpApply.target(rawIp)
            ?: return CleanIpSubscriptionApplyOutcome(subscriptionId, ok = false, invalidIp = true)
        val subscription = MmkvManager.decodeSubscription(subscriptionId)
            ?: return CleanIpSubscriptionApplyOutcome(subscriptionId, ok = false, notFound = true, ip = target.ip)
        val mode = CleanIpApply.modeFor(target.family)
        val ipv4 = if (target.family == IpFamily.V4) target.ip else subscription.cfDialModeIpv4
        val ipv6 = if (target.family == IpFamily.V6) target.ip else subscription.cfDialModeIpv6
        val summary = CloudflareDialModeStore.setSubscription(
            subId = subscriptionId,
            enabled = true,
            mode = mode,
            ipv6 = ipv6,
            ipv4 = ipv4,
            domain = subscription.cfDialModeDomain,
        )
        return CleanIpSubscriptionApplyOutcome(
            subscriptionId = subscriptionId,
            ok = summary.ok,
            applied = summary.applied,
            skipped = summary.skipped,
            changed = summary.changed,
            selectedChanged = summary.selectedChanged,
            ip = target.ip,
            remarks = subscription.remarks,
        )
    }
}
