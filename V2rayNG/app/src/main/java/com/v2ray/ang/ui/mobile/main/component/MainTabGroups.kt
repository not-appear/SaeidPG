package com.v2ray.ang.ui.mobile.main.component

import com.v2ray.ang.dto.GroupMapItem

/**
 * SaeidPG 2.4.9-Spg9: one coloured band of the subscription tab strip: the consecutive tabs
 * `startIndex until endIndex` that belong to the same group. [key] is the normalized category key
 * (`""` for the uncategorized section) or null for the virtual group (Favorites and "All", which
 * share one neutral band). [colorHex] is the group's [CategoryColors] colour, null for that
 * virtual group (neutral Cool Silver accent).
 *
 * Pure Kotlin, unit-tested in MainTabContrastTest.
 */
data class TabBand(
    val key: String?,
    val startIndex: Int,
    val endIndex: Int,
    val colorHex: String?,
) {
    val isVirtual: Boolean get() = key == null
    val count: Int get() = endIndex - startIndex
    fun contains(index: Int): Boolean = index in startIndex until endIndex
}

/**
 * Splits the tab list [groups] into its coloured group bands: every run of consecutive tabs that
 * share the same [GroupMapItem.categoryKey]. Tabs of one category therefore sit in ONE shared band
 * (the category list already orders them together), the virtual Favorites / "All" tabs form one
 * neutral band, and the uncategorized section is a band of its own.
 */
object MainTabGroups {

    fun bands(groups: List<GroupMapItem>): List<TabBand> {
        if (groups.isEmpty()) return emptyList()
        val result = ArrayList<TabBand>()
        var start = 0
        for (index in 1..groups.size) {
            if (index == groups.size || groups[index].categoryKey != groups[start].categoryKey) {
                val first = groups[start]
                result += TabBand(
                    key = first.categoryKey,
                    startIndex = start,
                    endIndex = index,
                    colorHex = first.categoryColor,
                )
                start = index
            }
        }
        return result
    }
}
