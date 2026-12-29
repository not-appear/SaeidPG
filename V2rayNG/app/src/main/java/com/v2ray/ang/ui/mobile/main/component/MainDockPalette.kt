package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

/**
 * SaeidPG 2.4.9-Spg7: the bottom dock behind the connection bar (and the Android 3-button nav bar).
 *
 * Saeid's screenshot showed the list's cards bleeding through under the translucent `Not connected`
 * pill and under the navigation buttons. The dock is now a fully opaque surface spanning from the
 * top of the dock to the bottom edge of the screen (the navigation-bar inset is inside it), with a
 * subtle 1dp top hairline, so the list cleanly scrolls behind a solid dock and no ghost text shows
 * behind the bar or the nav buttons. Pure Kotlin, covered by MainListPaddingTest.
 */
internal object MainBottomDockPalette {

    const val DIVIDER_HEIGHT_DP = 1

    // ---- Dark (AMOLED) ----
    val DarkSurface = Color(0xFF0B0F14)
    val DarkDivider = Color(0xFF1E293B)

    // ---- Light ----
    val LightSurface = Color(0xFFF6F8FA)
    val LightDivider = Color(0xFFD5DDE6)

    fun surface(dark: Boolean): Color = if (dark) DarkSurface else LightSurface
    fun divider(dark: Boolean): Color = if (dark) DarkDivider else LightDivider

    /** The dock backing is always fully opaque so nothing scrolls visibly behind the bar or nav area. */
    fun isOpaque(dark: Boolean): Boolean = surface(dark).alpha == 1f

    /** WCAG 2.x contrast ratio of two opaque colours (1..21). */
    fun contrastRatio(a: Color, b: Color): Float {
        val la = a.luminance()
        val lb = b.luminance()
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05f) / (lo + 0.05f)
    }
}
