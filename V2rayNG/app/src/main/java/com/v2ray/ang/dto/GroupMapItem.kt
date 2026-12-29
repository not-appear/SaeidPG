package com.v2ray.ang.dto

data class GroupMapItem(
    var id: String,
    var remarks: String,
    // SaeidPG: stable count known before any group page loads, so tab widths
    // do not change (and the bar does not jitter) as neighbouring groups preload.
    var serverCount: Int = 0,
    // SaeidPG 2.4.9-Spg8: the curated accent colour (`#RRGGBB`) of this tab's subscription category,
    // drawn as the shared rounded band around every tab of that category (see CategoryColors /
    // MainTabPalette). Null for the virtual Favorites / "All" tabs, which belong to no category.
    var categoryColor: String? = null,
    // SaeidPG 2.4.9-Spg9: the normalized category key this tab belongs to (SubscriptionCategories.key,
    // "" for uncategorized), or null for the virtual Favorites / "All" tabs. Consecutive tabs with
    // the same key are grouped into one coloured band by MainTabGroups.
    var categoryKey: String? = null,
    // SaeidPG: which of the two alternating category shades this tab carries
    // in the top bar (0 or 1), so subscriptions of one category read as one
    // block and the next category is a shade apart; -1 for the virtual
    // Favorites and "All" tabs, which belong to no category. See
    // SubscriptionCategories.tabCategoryShades.
    var categoryShade: Int = -1,
    // SaeidPG 2.4.9-Spg7: true when this tab starts a new subscription-category block
    // along the top bar (its category differs from the previous tab's), so the bar
    // draws a divider + gap before it and the category blocks read at a glance.
    // False for the first tab, the virtual Favorites / "All" tabs and same-category tabs.
    var categoryStart: Boolean = false,
    // SaeidPG: the active Cloudflare dialMode mode of this subscription ("IPV4_DECOY" / "IPV6_OOB"),
    // or null when the subscription's preset is off. Shown as a tiny accent dot on the tab.
    var cfDialMode: String? = null,
)
