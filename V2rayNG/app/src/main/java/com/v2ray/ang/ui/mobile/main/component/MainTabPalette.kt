package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * SaeidPG 2.4.9-Spg6: the subscription-tab palette.
 *
 * The user's screenshot showed the active and inactive tabs too close in contrast. The active tab is now a
 * crisp, lighter slate surface with a clear border, a pure white title and a clearer pill badge, while the
 * inactive tabs stay recessed and muted on the bar — the calm AMOLED Emerald palette is kept (no loud neon
 * slab; emerald stays reserved for LIVE / CONNECTED).
 *
 * Pure Kotlin (Compose graphics colors only, no Android imports), covered by MainTabContrastTest: the active
 * title reaches WCAG AAA (>= 7:1, actually ~12.6:1 dark / ~13:1 light) on its surface, the active border is
 * crisp (>= 70% of #94A3B8 / #64748B style), and the inactive titles stay readable (>= 4.5:1) but clearly duller.
 */
internal object MainTabPalette {

    /** Alpha of the active border colour, so the border reads as a crisp hairline without glowing. */
    const val ACTIVE_BORDER_ALPHA = 0.72f

    // ---- Dark (AMOLED) ----
    val DarkBarSurface = Color(0xFF18202B)
    val DarkActiveSurface = Color(0xFF263447)
    val DarkActiveBorder = Color(0xFF94A3B8)
    val DarkActiveTitle = Color(0xFFFFFFFF)
    val DarkActiveBadgeBg = Color(0xFF3B5673)
    val DarkActiveBadgeText = Color(0xFFF8FAFC)
    val DarkInactiveTitle = Color(0xFF7C8A9C)
    val DarkInactiveBadgeBg = Color(0xFF1F2937)
    val DarkInactiveBadgeText = Color(0xFF8B98A9)

    // ---- Light ----
    val LightBarSurface = Color(0xFFEEF2F6)
    val LightActiveSurface = Color(0xFFCBD9E8)
    val LightActiveBorder = Color(0xFF475569)
    val LightActiveTitle = Color(0xFF0B1220)
    val LightActiveBadgeBg = Color(0xFF475569)
    val LightActiveBadgeText = Color(0xFFFFFFFF)
    val LightInactiveTitle = Color(0xFF5B6B7E)
    val LightInactiveBadgeBg = Color(0xFFDDE4EC)
    val LightInactiveBadgeText = Color(0xFF5B6B7E)

    fun activeSurface(dark: Boolean): Color = if (dark) DarkActiveSurface else LightActiveSurface
    fun activeBorder(dark: Boolean): Color = (if (dark) DarkActiveBorder else LightActiveBorder).copy(alpha = ACTIVE_BORDER_ALPHA)
    fun activeTitle(dark: Boolean): Color = if (dark) DarkActiveTitle else LightActiveTitle
    fun activeBadgeBg(dark: Boolean): Color = if (dark) DarkActiveBadgeBg else LightActiveBadgeBg
    fun activeBadgeText(dark: Boolean): Color = if (dark) DarkActiveBadgeText else LightActiveBadgeText
    fun inactiveTitle(dark: Boolean): Color = if (dark) DarkInactiveTitle else LightInactiveTitle
    fun inactiveBadgeBg(dark: Boolean): Color = if (dark) DarkInactiveBadgeBg else LightInactiveBadgeBg
    fun inactiveBadgeText(dark: Boolean): Color = if (dark) DarkInactiveBadgeText else LightInactiveBadgeText
    fun barSurface(dark: Boolean): Color = if (dark) DarkBarSurface else LightBarSurface

    /** WCAG 2.x contrast ratio of two opaque colours (1..21). */
    fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }
}
