package com.v2ray.ang.ui.main

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.v2ray.ang.handler.CategoryColors
import com.v2ray.ang.ui.mobile.main.component.MainTabPalette
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * SaeidPG 2.4.9-Spg8: the subscription-tab palette — each category carries its own curated AMOLED
 * accent as a sleek 1dp/1.5dp rounded pill border; the active tab adds a subtle translucent tint
 * (~20% of the category colour over #131922) and a bold pure-white title; no boxy white border.
 */
class MainTabContrastTest {

    @Test
    fun everyCategoryAccentIsTheCuratedPaletteColourInDarkAndUniquePerSwatch() {
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val accent = MainTabPalette.accent(dark = true, hex = hex)
            val argb = CategoryColors.argb(hex)!!
            assertEquals(Color(argb), accent, "dark accent must equal the curated $hex colour")
        }
        assertEquals(8, CategoryColors.PALETTE_HEXES.map { MainTabPalette.accent(true, it) }.toSet().size)
        // Unknown / null falls back to the neutral Cool Silver accent, never a crash.
        assertEquals(MainTabPalette.NeutralAccent, MainTabPalette.accent(dark = true, hex = null))
        assertEquals(MainTabPalette.NeutralAccent, MainTabPalette.accent(dark = true, hex = "#123456"))
    }

    @Test
    fun inactivePillHasCalmDarkSurfaceAndThinTranslucentCategoryBorder() {
        assertEquals(1f, MainTabPalette.tabBorderWidthDp(selected = false))
        assertEquals(1f, MainTabPalette.INACTIVE_BORDER_WIDTH_DP)
        assertTrue(MainTabPalette.INACTIVE_BORDER_ALPHA in 0.55f..0.65f)
        val hex = "#F59E0B"
        val border = MainTabPalette.tabBorder(dark = true, hex = hex, selected = false)
        assertEquals(MainTabPalette.INACTIVE_BORDER_ALPHA, border.alpha, 0.001f)
        assertEquals(Color(0xFFF59E0B).copy(alpha = MainTabPalette.INACTIVE_BORDER_ALPHA), border)
        // Inactive tabs keep the calm dark surface, not a bright fill.
        assertEquals(Color(0xFF131922), MainTabPalette.tabSurface(dark = true, hex = hex, selected = false))
        assertEquals(MainTabPalette.DarkInactiveSurface, MainTabPalette.tabSurface(true, hex, false))
        // Virtual tabs (Favorites / "All") belong to no category: transparent, neutral accent.
        assertEquals(Color.Transparent, MainTabPalette.tabSurface(true, null, false))
        assertEquals(MainTabPalette.NeutralAccent, MainTabPalette.accent(true, null))
    }

    @Test
    fun activePillUsesSameCategoryColourWithCrisperBorderAndTranslucentTint() {
        assertEquals(1.5f, MainTabPalette.tabBorderWidthDp(selected = true))
        assertEquals(1.5f, MainTabPalette.ACTIVE_BORDER_WIDTH_DP)
        assertEquals(1f, MainTabPalette.ACTIVE_BORDER_ALPHA)
        assertTrue(MainTabPalette.ACTIVE_TINT_ALPHA in MainTabPalette.ACTIVE_TINT_ALPHA_RANGE)
        assertTrue(MainTabPalette.ACTIVE_TINT_ALPHA in 0.16f..0.22f)

        val hex = "#F59E0B"
        val border = MainTabPalette.tabBorder(dark = true, hex = hex, selected = true)
        assertEquals(1f, border.alpha, 0.001f)
        assertEquals(Color(0xFFF59E0B), border)
        // No boxy white border any more.
        assertNotEquals(MainTabPalette.DarkActiveTitle, border)

        val activeSurface = MainTabPalette.tabSurface(dark = true, hex = hex, selected = true)
        val expected = MainTabPalette.composite(Color(0xFFF59E0B), Color(0xFF131922), MainTabPalette.ACTIVE_TINT_ALPHA)
        assertEquals(expected, activeSurface)
        // The tint is subtle: clearly closer to the dark base than to the bright accent.
        assertTrue(abs(activeSurface.luminance() - Color(0xFF131922).luminance()) <
            abs(activeSurface.luminance() - Color(0xFFF59E0B).luminance()))
    }

    @Test
    fun activeTitleIsPureWhiteBoldAndReachesWcagAaaOnEveryCategoryTint() {
        assertEquals(Color(0xFFFFFFFF), MainTabPalette.DarkActiveTitle)
        assertEquals(MainTabPalette.DarkActiveTitle, MainTabPalette.titleColor(dark = true, selected = true))
        assertEquals(MainTabPalette.DarkInactiveTitle, MainTabPalette.titleColor(dark = true, selected = false))
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val surface = MainTabPalette.tabSurface(dark = true, hex = hex, selected = true)
            val ratio = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, surface)
            assertTrue(ratio >= 7f, "$hex white active title was $ratio:1")
        }
        assertTrue(MainTabPalette.DarkActiveTitle.luminance() > MainTabPalette.DarkInactiveTitle.luminance())
        assertTrue(MainTabPalette.DarkInactiveTitle.luminance() < 0.6f)
    }

    @Test
    fun inactiveTitlesStayReadableOnTheCalmDarkSurfaceButClearlyMuted() {
        val title = MainTabPalette.DarkInactiveTitle
        assertEquals(Color(0xFFB4C2D2), title)
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val surface = MainTabPalette.tabSurface(dark = true, hex = hex, selected = false)
            assertTrue(MainTabPalette.contrastRatio(title, surface) >= 4.5f, "inactive title on $hex surface")
        }
        assertTrue(MainTabPalette.contrastRatio(title, MainTabPalette.DarkBarSurface) >= 4.5f)
        assertTrue(title.luminance() < MainTabPalette.DarkActiveTitle.luminance() * 0.6f)
    }

    @Test
    fun bordersAndTintedSurfacesAreDistinguishableForEveryPaletteColour() {
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val activeBorder = MainTabPalette.tabBorder(dark = true, hex = hex, selected = true)
            val activeSurface = MainTabPalette.tabSurface(dark = true, hex = hex, selected = true)
            val inactiveSurface = MainTabPalette.tabSurface(dark = true, hex = hex, selected = false)
            // Full-strength active border stands out (>= 3.5:1, WCAG non-text UI) on the tinted surface and >= 4.5:1 on the calm surface.
            assertTrue(MainTabPalette.contrastRatio(activeBorder, activeSurface) >= 3.5f, "$hex active border")
            assertTrue(MainTabPalette.contrastRatio(activeBorder, inactiveSurface) >= 4.5f, "$hex on inactive surface")
            assertTrue(MainTabPalette.contrastRatio(activeBorder, MainTabPalette.DarkBarSurface) >= 4.5f)
            // 60% inactive border composite still reads as a border over the calm surface (>= 2.5:1).
            val inactiveComposite = MainTabPalette.composite(activeBorder, inactiveSurface, MainTabPalette.INACTIVE_BORDER_ALPHA)
            assertTrue(MainTabPalette.contrastRatio(inactiveComposite, inactiveSurface) >= 2.5f, "$hex inactive border")
        }
    }

    @Test
    fun theActivePillBadgeIsClearerThanTheInactiveOne() {
        val activeBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveBadgeText, MainTabPalette.DarkActiveBadgeBg)
        val inactiveBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveBadgeText, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(activeBadge >= 7f, "active badge contrast $activeBadge")
        assertTrue(inactiveBadge >= 4.5f, "inactive badge contrast $inactiveBadge")
        assertNotEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(MainTabPalette.DarkActiveBadgeBg.luminance() > MainTabPalette.DarkInactiveBadgeBg.luminance())
        // Inactive count pill text stays readable on the calm category surface.
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveBadgeText, MainTabPalette.DarkInactiveSurface) >= 4.5f)
    }

    @Test
    fun theLightThemeKeepsTheSameHierarchyWithDarkenedCategoryTones() {
        assertEquals(Color(0xFFEEF2F6), MainTabPalette.LightBarSurface)
        assertEquals(MainTabPalette.LightBarSurface, MainTabPalette.barSurface(false))
        assertEquals(Color(0xFF18202B), MainTabPalette.barSurface(true))
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val accent = MainTabPalette.accent(dark = false, hex = hex)
            // Light-theme tone is darkened but keeps the palette hue family.
            assertTrue(accent.luminance() < Color(CategoryColors.argb(hex)!!).luminance())
            assertTrue(MainTabPalette.contrastRatio(accent, MainTabPalette.LightBarSurface) >= 3f, "$hex light border")
            val activeSurface = MainTabPalette.tabSurface(dark = false, hex = hex, selected = true)
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveTitle, activeSurface) >= 7f, "$hex light title")
            val inactiveSurface = MainTabPalette.tabSurface(dark = false, hex = hex, selected = false)
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightInactiveTitle, inactiveSurface) >= 4.5f)
            assertTrue(MainTabPalette.contrastRatio(accent, inactiveSurface) >= 3f)
        }
        assertEquals(MainTabPalette.LightActiveTitle, MainTabPalette.titleColor(dark = false, selected = true))
        assertEquals(MainTabPalette.LightInactiveTitle, MainTabPalette.titleColor(dark = false, selected = false))
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveBadgeText, MainTabPalette.LightActiveBadgeBg) >= 7f)
    }

    @Test
    fun theStyleHelpersPickTheirTheme() {
        assertEquals(MainTabPalette.DarkActiveTitle, MainTabPalette.titleColor(true, true))
        assertEquals(MainTabPalette.LightActiveTitle, MainTabPalette.titleColor(false, true))
        assertEquals(MainTabPalette.DarkInactiveTitle, MainTabPalette.titleColor(true, false))
        assertEquals(MainTabPalette.LightInactiveTitle, MainTabPalette.titleColor(false, false))
        assertEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.activeBadgeBg(true))
        assertEquals(MainTabPalette.LightActiveBadgeBg, MainTabPalette.activeBadgeBg(false))
        assertEquals(MainTabPalette.DarkInactiveBadgeBg, MainTabPalette.inactiveBadgeBg(true))
        assertEquals(MainTabPalette.LightInactiveBadgeBg, MainTabPalette.inactiveBadgeBg(false))
        assertTrue(MainTabPalette.contrastRatio(Color.White, Color.Black) > 20f)
        assertEquals(1f, MainTabPalette.contrastRatio(Color(0xFF3E5776), Color(0xFF3E5776)), 0.0001f)
        // composite with alpha 0 gives the background, alpha 1 the foreground.
        assertEquals(Color(0xFF131922), MainTabPalette.composite(Color.White, Color(0xFF131922), 0f))
        assertEquals(Color.White, MainTabPalette.composite(Color.White, Color(0xFF131922), 1f))
    }
}
