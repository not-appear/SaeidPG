package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.v2ray.ang.handler.CategoryColors

/**
 * SaeidPG 2.4.9-Spg8: the subscription-tab palette — sleek rounded coloured category pills.
 *
 * Saeid's feedback on Spg7's screenshots: the thick white/boxy border on the active tab was ugly,
 * while he loved the warm amber accent of the `CF · Decoy222` badge. Now each subscription category
 * carries its own curated AMOLED colour ([CategoryColors.PALETTE]) as a thin, sleek, rounded pill
 * border, so categories are told apart by colour at a glance without heavy fills or a white box:
 *
 *  - inactive tab: calm dark surface + a thin `1dp` border of its category colour at 60% alpha +
 *    legible muted title (`#B4C2D2`, WCAG AA on the surface);
 *  - active tab: the same category colour, now a `1.5dp` crisp border at full strength, a subtle
 *    translucent fill tint of the category colour (~20% alpha over `#131922`) and a bold pure
 *    white title (WCAG AAA over every tinted surface);
 *  - virtual tabs (Favorites / "All") belong to no category: neutral Cool Silver accent, no fill;
 *  - the calm AMOLED Emerald look is kept: emerald stays reserved for LIVE / CONNECTED status, the
 *    bar stays `#18202B` and the light theme gets a darkened tone of each accent so borders stay
 *    legible on light surfaces too.
 *
 * Pure Kotlin (Compose graphics colors only, no Android imports), covered by MainTabContrastTest.
 */
internal object MainTabPalette {

    /** Border widths and alpha steps, in one place so the call site and the tests agree. */
    const val ACTIVE_BORDER_WIDTH_DP = 1.5f
    const val INACTIVE_BORDER_WIDTH_DP = 1f
    const val ACTIVE_BORDER_ALPHA = 1f
    const val INACTIVE_BORDER_ALPHA = 0.60f
    /** Fill tint of the selected tab: category colour at this alpha over [DarkActiveBase]. */
    const val ACTIVE_TINT_ALPHA = 0.20f
    val ACTIVE_TINT_ALPHA_RANGE = 0.16f..0.22f

    // ---- Dark (AMOLED) ----
    val DarkBarSurface = Color(0xFF18202B)
    /** Base the active tab's translucent category tint is laid over. */
    val DarkActiveBase = Color(0xFF131922)
    /** Calm dark surface of an inactive category pill. */
    val DarkInactiveSurface = Color(0xFF131922)
    val DarkActiveTitle = Color(0xFFFFFFFF)
    val DarkInactiveTitle = Color(0xFFB4C2D2)
    val DarkActiveBadgeBg = Color(0xFF2C425B)
    val DarkActiveBadgeText = Color(0xFFF8FAFC)
    val DarkInactiveBadgeBg = Color(0xFF1F2937)
    val DarkInactiveBadgeText = Color(0xFFC3CFDC)

    // ---- Light ----
    val LightBarSurface = Color(0xFFEEF2F6)
    val LightActiveBase = Color(0xFFFFFFFF)
    val LightInactiveSurface = Color(0xFFF6F8FB)
    val LightActiveTitle = Color(0xFF0B1220)
    val LightInactiveTitle = Color(0xFF334155)
    val LightActiveBadgeBg = Color(0xFF475569)
    val LightActiveBadgeText = Color(0xFFFFFFFF)
    val LightInactiveBadgeBg = Color(0xFFDDE4EC)
    val LightInactiveBadgeText = Color(0xFF334155)

    /** Neutral accent of virtual tabs (Favorites / "All") and any category without a stored colour. */
    val NeutralAccent = Color(0xFF94A3B8)

    fun barSurface(dark: Boolean): Color = if (dark) DarkBarSurface else LightBarSurface

    /**
     * The category accent as drawn on tabs: the curated hex colour in the dark (AMOLED) theme, and the
     * same hue darkened on the light theme so a thin border stays legible on the light bar.
     */
    fun accent(dark: Boolean, hex: String?): Color {
        val normalized = CategoryColors.paletteHex(hex)
            ?: return if (dark) NeutralAccent else Color(0xFF64748B)
        val toneHex = if (dark) normalized else CategoryColors.toneOnLight(normalized)
        val rgb = toneHex.removePrefix("#").toLong(16)
        return Color(0xFF000000L or rgb)
    }

    /** Border stroke colour of a tab: full-strength accent when [selected], 60% alpha otherwise. */
    fun tabBorder(dark: Boolean, hex: String?, selected: Boolean): Color =
        accent(dark, hex).copy(alpha = if (selected) ACTIVE_BORDER_ALPHA else INACTIVE_BORDER_ALPHA)

    /** Border width in dp: crisp 1.5dp for the active tab, thin 1dp for an inactive one. */
    fun tabBorderWidthDp(selected: Boolean): Float =
        if (selected) ACTIVE_BORDER_WIDTH_DP else INACTIVE_BORDER_WIDTH_DP

    /**
     * Fill behind a tab:
     *  - selected: the category colour at [ACTIVE_TINT_ALPHA] (0.20) composited over [DarkActiveBase]
     *    (or a light tint over white in the light theme);
     *  - inactive: the calm dark/light surface when the tab has a category accent, transparent for
     *    virtual tabs that belong to no category.
     */
    fun tabSurface(dark: Boolean, hex: String?, selected: Boolean): Color {
        if (selected) {
            val base = if (dark) DarkActiveBase else LightActiveBase
            return composite(accent(dark, hex), base, ACTIVE_TINT_ALPHA)
        }
        return if (hex != null) {
            if (dark) DarkInactiveSurface else LightInactiveSurface
        } else {
            Color.Transparent
        }
    }

    fun titleColor(dark: Boolean, selected: Boolean): Color = when {
        selected -> if (dark) DarkActiveTitle else LightActiveTitle
        else -> if (dark) DarkInactiveTitle else LightInactiveTitle
    }

    fun activeBadgeBg(dark: Boolean): Color = if (dark) DarkActiveBadgeBg else LightActiveBadgeBg
    fun activeBadgeText(dark: Boolean): Color = if (dark) DarkActiveBadgeText else LightActiveBadgeText
    fun inactiveBadgeBg(dark: Boolean): Color = if (dark) DarkInactiveBadgeBg else LightInactiveBadgeBg
    fun inactiveBadgeText(dark: Boolean): Color = if (dark) DarkInactiveBadgeText else LightInactiveBadgeText

    /** Opaque composite of [fg] at [alpha] over opaque [bg] (Compose's own srcOver for an opaque background). */
    fun composite(fg: Color, bg: Color, alpha: Float): Color {
        val a = alpha.coerceIn(0f, 1f)
        return Color(
            red = fg.red * a + bg.red * (1f - a),
            green = fg.green * a + bg.green * (1f - a),
            blue = fg.blue * a + bg.blue * (1f - a),
            alpha = 1f,
        )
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
