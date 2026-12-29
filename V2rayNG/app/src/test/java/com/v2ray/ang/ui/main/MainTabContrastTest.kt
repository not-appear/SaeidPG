package com.v2ray.ang.ui.main

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.v2ray.ang.ui.mobile.main.component.MainTabPalette
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** SaeidPG 2.4.9-Spg6: the subscription tab contrast polish (active slate pill vs recessed inactive tabs). */
class MainTabContrastTest {

    @Test
    fun theDarkActiveTabIsALighterSlateSurfaceDistinctFromTheBar() {
        assertEquals(Color(0xFF263447), MainTabPalette.DarkActiveSurface)
        assertEquals(Color(0xFF18202B), MainTabPalette.DarkBarSurface)
        assertNotEquals(MainTabPalette.DarkActiveSurface, MainTabPalette.DarkBarSurface)
        assertTrue(MainTabPalette.DarkActiveSurface.luminance() > MainTabPalette.DarkBarSurface.luminance())
        assertTrue(
            MainTabPalette.contrastRatio(MainTabPalette.DarkActiveSurface, MainTabPalette.DarkBarSurface) > 1.2f
        )
        assertEquals(MainTabPalette.DarkActiveSurface, MainTabPalette.activeSurface(dark = true))
        assertEquals(MainTabPalette.LightActiveSurface, MainTabPalette.activeSurface(dark = false))
    }

    @Test
    fun theActiveTitleIsBrighterWhiteAndReachesWcagAaa() {
        assertEquals(Color(0xFFFFFFFF), MainTabPalette.DarkActiveTitle)
        val ratio = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, MainTabPalette.DarkActiveSurface)
        assertTrue(ratio >= 7f, "active title contrast on active surface should be >= 7:1, was $ratio")
        assertTrue(MainTabPalette.DarkActiveTitle.luminance() > MainTabPalette.DarkInactiveTitle.luminance())
        assertTrue(
            MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, MainTabPalette.DarkActiveSurface) >
                MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveTitle, MainTabPalette.DarkBarSurface)
        )
    }

    @Test
    fun inactiveTabsStayReadableButClearlyMuted() {
        val inactiveRatio = MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveTitle, MainTabPalette.DarkBarSurface)
        assertTrue(inactiveRatio >= 4.5f, "inactive title should stay readable, was $inactiveRatio")
        assertTrue(inactiveRatio <= 5.5f, "inactive title should stay muted, was $inactiveRatio")
        assertEquals(Color(0xFF7C8A9C), MainTabPalette.DarkInactiveTitle)
    }

    @Test
    fun theActiveBorderIsACrispSlateHairlineNotAGlow() {
        assertEquals(0.72f, MainTabPalette.ACTIVE_BORDER_ALPHA)
        val border = MainTabPalette.activeBorder(dark = true)
        assertEquals(Color(0xFF94A3B8).copy(alpha = 0.72f), border)
        assertEquals(0.72f, border.alpha, 0.005f)
        // Crisp against both the bar and the active surface.
        val solid = Color(0xFF94A3B8)
        assertTrue(MainTabPalette.contrastRatio(solid, MainTabPalette.DarkActiveSurface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(solid, MainTabPalette.DarkBarSurface) >= 4.5f)
        assertEquals(Color(0xFF475569).copy(alpha = 0.72f), MainTabPalette.activeBorder(dark = false))
    }

    @Test
    fun theActivePillBadgeIsClearerThanTheInactiveOne() {
        val activeBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveBadgeText, MainTabPalette.DarkActiveBadgeBg)
        val inactiveBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveBadgeText, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(activeBadge >= 7f, "active badge contrast $activeBadge")
        assertTrue(inactiveBadge >= 4.5f, "inactive badge contrast $inactiveBadge")
        assertNotEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(MainTabPalette.DarkActiveBadgeBg.luminance() > MainTabPalette.DarkInactiveBadgeBg.luminance())
    }

    @Test
    fun theLightThemeKeepsTheSameHierarchy() {
        val activeSurface = MainTabPalette.LightActiveSurface
        val bar = MainTabPalette.LightBarSurface
        assertTrue(activeSurface.luminance() < bar.luminance())
        assertTrue(MainTabPalette.contrastRatio(activeSurface, bar) > 1.2f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveTitle, activeSurface) >= 7f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightInactiveTitle, bar) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveBadgeText, MainTabPalette.LightActiveBadgeBg) >= 7f)
        assertTrue(MainTabPalette.LightActiveTitle.luminance() < MainTabPalette.LightInactiveTitle.luminance())
    }

    @Test
    fun theStyleHelpersPickTheirTheme() {
        assertEquals(MainTabPalette.DarkActiveTitle, MainTabPalette.activeTitle(true))
        assertEquals(MainTabPalette.LightActiveTitle, MainTabPalette.activeTitle(false))
        assertEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.activeBadgeBg(true))
        assertEquals(MainTabPalette.LightInactiveTitle, MainTabPalette.inactiveTitle(false))
        assertTrue(MainTabPalette.contrastRatio(Color.White, Color.Black) > 20f)
        assertEquals(1f, MainTabPalette.contrastRatio(Color(0xFF263447), Color(0xFF263447)), 0.0001f)
    }
}
