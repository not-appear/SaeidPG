package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.util.LogUtil

/** Result of toggling the Cloudflare dialMode preset on one config. */
data class CloudflareProfileSummary(
    val guid: String,
    val ok: Boolean,
    val notFound: Boolean = false,
    val skippedIneligible: Boolean = false,
    val activeMode: String? = null,
    val changed: Boolean = false,
    val selectedChanged: Boolean = false,
)

/** Result of applying the Cloudflare dialMode preset to a subscription. */
data class CloudflareSubscriptionSummary(
    val subscriptionId: String,
    val ok: Boolean,
    val enabled: Boolean = false,
    val mode: String = CloudflareDialModePreset.MODE_IPV4_DECOY,
    val applied: Int = 0,
    val restored: Int = 0,
    val skipped: Int = 0,
    val changed: Boolean = false,
    val selectedChanged: Boolean = false,
)

/**
 * SaeidPG: storage side of the reversible Cloudflare dialMode preset, on top of [MmkvManager]. All functions are
 * synchronous and meant to be called off the main thread; the profile JSON (including the saved snapshot) lives in
 * the profile store and the subscription settings in the subscription store, so both travel with the backup.
 */
object CloudflareDialModeStore {

    fun setProfile(
        guid: String,
        enabled: Boolean,
        mode: String?,
        ipv6: String?,
        ipv4: String? = null,
        domain: String? = null,
    ): CloudflareProfileSummary {
        val profile = MmkvManager.decodeServerConfig(guid)
            ?: return CloudflareProfileSummary(guid, ok = false, notFound = true)
        return when (val outcome = CloudflareDialModePreset.setProfile(profile, enabled, mode, ipv6, CloudflareDialModePreset.SOURCE_PROFILE, ipv4, domain)) {
            is CloudflareDialModePreset.ProfileOutcome.Skipped -> CloudflareProfileSummary(
                guid = guid,
                ok = false,
                skippedIneligible = true,
            )

            is CloudflareDialModePreset.ProfileOutcome.Updated -> {
                val updated = outcome.profile
                val changed = updated != profile
                if (changed) {
                    try {
                        MmkvManager.encodeServerConfig(guid, updated)
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "Cloudflare dialMode: failed to save profile $guid", e)
                        return CloudflareProfileSummary(guid, ok = false)
                    }
                }
                CloudflareProfileSummary(
                    guid = guid,
                    ok = true,
                    activeMode = outcome.activeMode,
                    changed = changed,
                    selectedChanged = changed && MmkvManager.getSelectServer() == guid,
                )
            }
        }
    }

    /** Turns the subscription's preset on/off (or changes its mode) and re-applies it to its profiles. */
    fun setSubscription(
        subId: String,
        enabled: Boolean,
        mode: String?,
        ipv6: String?,
        ipv4: String? = null,
        domain: String? = null,
    ): CloudflareSubscriptionSummary {
        val subscription = MmkvManager.decodeSubscription(subId)
            ?: return CloudflareSubscriptionSummary(subId, ok = false)
        val summary = applyToStoredProfiles(subId, subscription, enabled, mode, ipv6, ipv4, domain)
        if (!summary.ok) return summary
        // Persist the subscription's own setting after the profiles were written.
        subscription.cfDialModeEnabled = enabled
        subscription.cfDialModeMode = CloudflareDialModePreset.normalizedMode(mode)
        subscription.cfDialModeIpv6 = CloudflareDialModePreset.normalizeIpv6(ipv6)
        subscription.cfDialModeIpv4 = CloudflareDialModePreset.normalizeIpv4(ipv4)
        subscription.cfDialModeDomain = CloudflareDialModePreset.normalizeDecoyDomain(domain)
        val stored = try {
            MmkvManager.tryEncodeSubscription(subId, subscription) != null
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Cloudflare dialMode: failed to save subscription $subId", e)
            false
        }
        return summary.copy(ok = stored)
    }

    /**
     * Re-applies the subscription's already stored preset setting to its profiles — called after the subscription
     * editor saved the subscription (the fields are stored there already).
     */
    fun applySavedSubscription(subId: String): CloudflareSubscriptionSummary {
        val subscription = MmkvManager.decodeSubscription(subId)
            ?: return CloudflareSubscriptionSummary(subId, ok = false)
        return applyToStoredProfiles(
            subId = subId,
            subscription = subscription,
            enabled = subscription.cfDialModeEnabled,
            mode = subscription.cfDialModeMode,
            ipv6 = subscription.cfDialModeIpv6,
            ipv4 = subscription.cfDialModeIpv4,
            domain = subscription.cfDialModeDomain,
        )
    }

    private fun applyToStoredProfiles(
        subId: String,
        subscription: SubscriptionItem,
        enabled: Boolean,
        mode: String?,
        ipv6: String?,
        ipv4: String? = null,
        domain: String? = null,
    ): CloudflareSubscriptionSummary {
        val profiles = linkedMapOf<String, ProfileItem>()
        MmkvManager.decodeServerList(subId).forEach { guid ->
            MmkvManager.decodeServerConfig(guid)?.let { profiles[guid] = it }
        }
        val outcome = CloudflareDialModePreset.applyToSubscriptionProfiles(profiles, enabled, mode, ipv6, ipv4, domain)
        outcome.changedGuids.forEach { guid ->
            val updated = outcome.profiles[guid] ?: return@forEach
            try {
                MmkvManager.encodeServerConfig(guid, updated)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Cloudflare dialMode: failed to save profile $guid", e)
                return CloudflareSubscriptionSummary(subId, ok = false)
            }
        }
        val selectedGuid = MmkvManager.getSelectServer()
        return CloudflareSubscriptionSummary(
            subscriptionId = subId,
            ok = true,
            enabled = enabled,
            mode = CloudflareDialModePreset.normalizedMode(mode),
            applied = outcome.applied,
            restored = outcome.restored,
            skipped = outcome.skipped,
            changed = outcome.changedGuids.isNotEmpty(),
            selectedChanged = selectedGuid != null && selectedGuid in outcome.changedGuids,
        )
    }
}
