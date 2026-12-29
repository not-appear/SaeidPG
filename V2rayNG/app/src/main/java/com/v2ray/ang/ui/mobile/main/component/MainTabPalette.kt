package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.v2ray.ang.handler.CategoryColors

/**
 * SaeidPG 2.4.9-Spg9: the subscription-tab palette — one wide, full-height coloured band per
 * category group instead of a thin border around every tab.
 *
 * Saeid's words: "دور هر ساب این خط‌های رنگی نباشه. دور گروه باشه. و این باریک نباشه، یعنی دقیقاً به پهنای
 * همون نواری که ساب‌ها توش قرار گرفتن... نوارهای رنگی بچرخه دور یه گروه" — the colour belongs to the
 * group: every subscription category owns ONE rounded band spanning the full height of the tab
 * strip, stroked with a crisp hairline (1.5dp, halved from 3dp in SaeidPG 2.4.9-Spg10) outline in
 * its curated [CategoryColors] colour and filled with a calm tint of that colour. Tabs inside the
 * band carry no borders of their own:
 *
 *  - inactive tab inside the band: transparent, legible muted title (`#B4C2D2`, WCAG AAA on the
 *    tinted band), small count badge;
 *  - active tab: a soft highlight pill (white at 16% over the active band in the dark theme,
 *    accent tint in the light theme) with a bold pure-white title (WCAG AAA);
 *  - the group that owns the selected tab gets the stronger tint; every band keeps the same crisp
 *    full-strength group outline;
 *  - virtual tabs (Favorites / "All") share one neutral Cool Silver band; uncategorized
 *    subscriptions get the Cool Silver band of their category;
 *  - light theme darkens each accent through [CategoryColors.toneOnLight] and tints its band over
 *    white, so text and outline keep their contrast.
 *
 * Pure Kotlin (Compose graphics colors only, no Android imports), covered by MainTabContrastTest.
 */
internal object MainTabPalette {

    /** The group band is as tall as the strip its tabs sit in (36dp capsule, radius half of that). */
    const val BAND_HEIGHT_DP = 36f
    const val BAND_CORNER_DP = 18f
    /**
     * The group outline: crisp and clean, twice as fine as the 3dp capsule of Spg9 (Saeid asked
     * for half the thickness in SaeidPG 2.4.9-Spg10) while the coloured band itself stays full-width.
     */
    const val BAND_BORDER_WIDTH_DP = 1.5f
    const val BAND_BORDER_ALPHA = 1f
    /** Tint of the group colour laid over the dark base: calm when idle, a step stronger when active. */
    const val BAND_TINT_ALPHA = 0.14f
    const val BAND_ACTIVE_TINT_ALPHA = 0.20f
    val BAND_TINT_ALPHA_RANGE = 0.12f..0.22f
    /** Highlight pill of the selected tab over its active band (dark theme: white overlay). */
    const val ACTIVE_PILL_ALPHA = 0.16f
    val ACTIVE_PILL_ALPHA_RANGE = 0.12f..0.20f
    /** Light-theme tint steps (darkened accent over white) and active pill. */
    const val LIGHT_BAND_TINT_ALPHA = 0.08f
    const val LIGHT_BAND_ACTIVE_TINT_ALPHA = 0.12f
    const val LIGHT_ACTIVE_PILL_ALPHA = 0.20f

    // ---- Dark (AMOLED) ----
    val DarkBarSurface = Color(0xFF18202B)
    /** Base the translucent category band tint is laid over. */
    val DarkActiveBase = Color(0xFF131922)
    val DarkActiveTitle = Color(0xFFFFFFFF)
    val DarkInactiveTitle = Color(0xFFB4C2D2)
    val DarkActiveBadgeBg = Color(0xFF2C425B)
    val DarkActiveBadgeText = Color(0xFFF8FAFC)
    val DarkInactiveBadgeBg = Color(0xFF1F2937)
    val DarkInactiveBadgeText = Color(0xFFC3CFDC)

    // ---- Light ----
    val LightBarSurface = Color(0xFFEEF2F6)
    val LightActiveBase = Color(0xFFFFFFFF)
    val LightActiveTitle = Color(0xFF0B1220)
    val LightInactiveTitle = Color(0xFF334155)
    val LightActiveBadgeBg = Color(0xFF475569)
    val LightActiveBadgeText = Color(0xFFFFFFFF)
    val LightInactiveBadgeBg = Color(0xFFDDE4EC)
    val LightInactiveBadgeText = Color(0xFF334155)

    /** Neutral accent of the virtual Favorites / "All" band and any category without a stored colour. */
    val NeutralAccent = Color(0xFF94A3B8)

    fun barSurface(dark: Boolean): Color = if (dark) DarkBarSurface else LightBarSurface

    /**
     * The category accent as drawn in the dark (AMOLED) theme, and the same hue darkened on the
     * light theme so the wide group outline stays legible on the light bar.
     */
    fun accent(dark: Boolean, hex: String?): Color {
        val normalized = CategoryColors.paletteHex(hex)
            ?: return if (dark) NeutralAccent else Color(0xFF64748B)
        val toneHex = if (dark) normalized else CategoryColors.toneOnLight(normalized)
        val rgb = toneHex.removePrefix("#").toLong(16)
        return Color(0xFF000000L or rgb)
    }

    /** Wide crisp outline of a group band, at full strength in its curated colour. */
    fun bandBorder(dark: Boolean, hex: String?): Color =
        accent(dark, hex).copy(alpha = BAND_BORDER_ALPHA)

    /** Width of the group band outline in dp. */
    fun bandBorderWidthDp(): Float = BAND_BORDER_WIDTH_DP

    /**
     * Fill of a group band: its colour at [BAND_TINT_ALPHA] (idle group) or [BAND_ACTIVE_TINT_ALPHA]
     * (the group holding the selected tab) composited over the calm base of the theme.
     */
    fun bandSurface(dark: Boolean, hex: String?, groupActive: Boolean): Color {
        val base = if (dark) DarkActiveBase else LightActiveBase
        val alpha = if (dark) {
            if (groupActive) BAND_ACTIVE_TINT_ALPHA else BAND_TINT_ALPHA
        } else {
            if (groupActive) LIGHT_BAND_ACTIVE_TINT_ALPHA else LIGHT_BAND_TINT_ALPHA
        }
        return composite(accent(dark, hex), base, alpha)
    }

    /**
     * Fill behind one tab inside its group band: transparent for an inactive tab (the band is the
     * only background it needs, no competing border), and the soft highlight pill for the selected
     * tab of [hex]'s active band.
     */
    fun tabSurface(dark: Boolean, hex: String?, selected: Boolean): Color {
        if (!selected) return Color.Transparent
        val band = bandSurface(dark, hex, groupActive = true)
        return if (dark) {
            composite(Color.White, band, ACTIVE_PILL_ALPHA)
        } else {
            composite(accent(false, hex), band, LIGHT_ACTIVE_PILL_ALPHA)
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
