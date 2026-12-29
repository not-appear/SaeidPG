package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * SaeidPG 2.4.9-Spg7: the subscription-tab palette.
 *
 * Saeid's screenshot after Spg6 still showed every subscription tab as the same dark pill: the
 * alternating category fill was only a 6% alpha step and could not be told apart at a glance. Now:
 *
 *  - each subscription category block gets one of two clearly different slate fills
 *    (dark: #1E2A3A vs #334760, contrast >= 1.5:1; light: #D8E2EE vs #9DBBD9, >= 1.5:1), shared by
 *    every tab of that category, and a divider + small gap marks the boundary between blocks;
 *  - the active tab stays unmistakably on top: an elevated lighter slate (#3E5776, contrast >= 1.25
 *    over the lightest category fill), a crisp bright #CBD5E1 border (solid) and a bold pure white
 *    title (WCAG AAA >= 7:1; 7.42:1 on the active surface), so both which category a tab belongs
 *    to and which single tab is selected are visible at once;
 *  - the calm AMOLED Emerald look is kept: emerald stays reserved for LIVE / CONNECTED, and the
 *    inactive titles stay readable (>= 4.5:1 on both category fills) but muted next to the white
 *    active title.
 *
 * Pure Kotlin (Compose graphics colors only, no Android imports), covered by MainTabContrastTest.
 */
internal object MainTabPalette {

    /** A crisp, solid active border (no glow); 1.5dp wide at the call site. */
    const val ACTIVE_BORDER_ALPHA = 1f
    const val ACTIVE_BORDER_WIDTH_DP = 1.5f

    // ---- Dark (AMOLED) ----
    val DarkBarSurface = Color(0xFF18202B)
    val DarkCategory0Surface = Color(0xFF1E2A3A)
    val DarkCategory1Surface = Color(0xFF334760)
    val DarkCategoryDivider = Color(0xFF64748B)
    val DarkActiveSurface = Color(0xFF3E5776)
    val DarkActiveBorder = Color(0xFFCBD5E1)
    val DarkActiveTitle = Color(0xFFFFFFFF)
    val DarkActiveBadgeBg = Color(0xFF2C425B)
    val DarkActiveBadgeText = Color(0xFFF8FAFC)
    val DarkInactiveTitle = Color(0xFFB4C2D2)
    val DarkInactiveBadgeBg = Color(0xFF1F2937)
    val DarkInactiveBadgeText = Color(0xFFC3CFDC)

    // ---- Light ----
    val LightBarSurface = Color(0xFFEEF2F6)
    val LightCategory0Surface = Color(0xFFD8E2EE)
    val LightCategory1Surface = Color(0xFF9DBBD9)
    val LightCategoryDivider = Color(0xFF64748B)
    val LightActiveSurface = Color(0xFFFFFFFF)
    val LightActiveBorder = Color(0xFF1E293B)
    val LightActiveTitle = Color(0xFF0B1220)
    val LightActiveBadgeBg = Color(0xFF475569)
    val LightActiveBadgeText = Color(0xFFFFFFFF)
    val LightInactiveTitle = Color(0xFF334155)
    val LightInactiveBadgeBg = Color(0xFFDDE4EC)
    val LightInactiveBadgeText = Color(0xFF334155)

    fun activeSurface(dark: Boolean): Color = if (dark) DarkActiveSurface else LightActiveSurface
    fun activeBorder(dark: Boolean): Color =
        (if (dark) DarkActiveBorder else LightActiveBorder).copy(alpha = ACTIVE_BORDER_ALPHA)
    fun activeTitle(dark: Boolean): Color = if (dark) DarkActiveTitle else LightActiveTitle
    fun activeBadgeBg(dark: Boolean): Color = if (dark) DarkActiveBadgeBg else LightActiveBadgeBg
    fun activeBadgeText(dark: Boolean): Color = if (dark) DarkActiveBadgeText else LightActiveBadgeText
    fun inactiveTitle(dark: Boolean): Color = if (dark) DarkInactiveTitle else LightInactiveTitle
    fun inactiveBadgeBg(dark: Boolean): Color = if (dark) DarkInactiveBadgeBg else LightInactiveBadgeBg
    fun inactiveBadgeText(dark: Boolean): Color = if (dark) DarkInactiveBadgeText else LightInactiveBadgeText
    fun barSurface(dark: Boolean): Color = if (dark) DarkBarSurface else LightBarSurface
    fun categoryDivider(dark: Boolean): Color = if (dark) DarkCategoryDivider else LightCategoryDivider

    /** Inactive fill for a category block: [shade] 0 or 1; any other value (virtual tabs) has no fill. */
    fun categorySurface(dark: Boolean, shade: Int): Color? = when (shade) {
        0 -> if (dark) DarkCategory0Surface else LightCategory0Surface
        1 -> if (dark) DarkCategory1Surface else LightCategory1Surface
        else -> null
    }

    /** WCAG 2.x contrast ratio of two opaque colours (1..21). */
    fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }
}
