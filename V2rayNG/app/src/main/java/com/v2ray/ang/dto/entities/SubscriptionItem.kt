package com.v2ray.ang.dto.entities

data class SubscriptionItem(
    var remarks: String = "",
    var url: String = "",
    var enabled: Boolean = true,
    val addedTime: Long = System.currentTimeMillis(),
    var lastUpdated: Long = -1,
    var autoUpdate: Boolean = true, // SaeidPG: subscriptions refresh themselves by default
    var updateInterval: Long = 1440, // in minutes, default to 24 hours
    var prevProfile: String? = null,
    var nextProfile: String? = null,
    var filter: String? = null,
    var allowInsecureUrl: Boolean = false,
    var userAgent: String? = null,
    var requestHeaders: String? = null,
    var overrideAddress: String? = null,
    var overridePort: Int? = null,
    var usageInfo: SubscriptionUsageInfo? = null,
    /** SaeidPG: the user-named category this subscription is grouped under; null = uncategorized. See SubscriptionCategories. */
    var category: String? = null,
    /**
     * SaeidPG: whether the reversible Cloudflare dialMode preset is on for the eligible profiles of this
     * subscription. It covers profiles without a per-config (PROFILE) override; turning it off restores those it
     * covered to their exact original snapshot. See CloudflareDialModePreset.
     */
    var cfDialModeEnabled: Boolean = false,
    /** SaeidPG: "IPV4_DECOY" (Mode 1, the default) or "IPV6_OOB" (Mode 2) for this subscription's preset. */
    var cfDialModeMode: String? = null,
    /** SaeidPG: the custom IPv6 address for Mode 2; null or blank means the default Cloudflare IPv6 address. */
    var cfDialModeIpv6: String? = null,
    /** SaeidPG: the custom IPv4 address for Mode 1; null or blank means the default 188.114.99.0. */
    var cfDialModeIpv4: String? = null,
    /** SaeidPG: the custom decoy domain for Mode 1 (forming Decoy222.auto.<domain>); null means the default chatgpt.com. */
    var cfDialModeDomain: String? = null,
)

