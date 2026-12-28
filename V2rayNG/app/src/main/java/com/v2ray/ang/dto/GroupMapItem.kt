package com.v2ray.ang.dto

data class GroupMapItem(
    var id: String,
    var remarks: String,
    // SaeidPG: stable count known before any group page loads, so tab widths
    // do not change (and the bar does not jitter) as neighbouring groups preload.
    var serverCount: Int = 0,
    // SaeidPG: which of the two alternating category shades this tab carries
    // in the top bar (0 or 1), so subscriptions of one category read as one
    // block and the next category is a shade apart; -1 for the virtual
    // Favorites and "All" tabs, which belong to no category. See
    // SubscriptionCategories.tabCategoryShades.
    var categoryShade: Int = -1,
)
