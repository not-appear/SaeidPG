package com.v2ray.ang.ui.main

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.v2ray.ang.ui.mobile.main.component.MainTabPalette
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * SaeidPG 2.4.9-Spg7: the subscription-tab palette — neighbouring category blocks are now clearly
 * distinguishable (alternating fills with >= 1.5:1 contrast + a divider) while the active tab stays
 * unmistakably on top (lighter elevated surface, solid #CBD5E1 border, bold pure white title).
 */
class MainTabContrastTest {

    @Test
    fun adjacentCategoryGroupsHaveAClearLuminanceAndColourDelta() {
        // Dark: #1E2A3A vs #334760.
        assertEquals(Color(0xFF1E2A3A), MainTabPalette.DarkCategory0Surface)
        assertEquals(Color(0xFF334760), MainTabPalette.DarkCategory1Surface)
        val darkDelta = MainTabPalette.contrastRatio(
            MainTabPalette.DarkCategory0Surface, MainTabPalette.DarkCategory1Surface
        )
        assertTrue(darkDelta >= 1.5f, "dark category surfaces must differ clearly, was $darkDelta:1")
        assertTrue(
            abs(MainTabPalette.DarkCategory1Surface.luminance() - MainTabPalette.DarkCategory0Surface.luminance()) >= 0.03f,
            "dark category luminance delta must be meaningful, was $darkDelta:1"
        )
        assertNotEquals(MainTabPalette.DarkCategory0Surface, MainTabPalette.DarkCategory1Surface)

        // Light: #D8E2EE vs #9DBBD9.
        assertEquals(Color(0xFFD8E2EE), MainTabPalette.LightCategory0Surface)
        assertEquals(Color(0xFF9DBBD9), MainTabPalette.LightCategory1Surface)
        val lightDelta = MainTabPalette.contrastRatio(
            MainTabPalette.LightCategory0Surface, MainTabPalette.LightCategory1Surface
        )
        assertTrue(lightDelta >= 1.5f, "light category surfaces must differ clearly, was $lightDelta:1")
        assertTrue(
            abs(MainTabPalette.LightCategory0Surface.luminance() - MainTabPalette.LightCategory1Surface.luminance()) >= 0.03f
        )

        // A divider marks the boundary between category blocks and stays visible on the bar.
        assertEquals(Color(0xFF64748B), MainTabPalette.DarkCategoryDivider)
        assertEquals(Color(0xFF64748B), MainTabPalette.LightCategoryDivider)
        assertTrue(
            MainTabPalette.contrastRatio(MainTabPalette.DarkCategoryDivider, MainTabPalette.DarkBarSurface) >= 3f
        )
        assertTrue(
            MainTabPalette.contrastRatio(MainTabPalette.LightCategoryDivider, MainTabPalette.LightBarSurface) >= 3f
        )
    }

    @Test
    fun categorySurfaceHelperMapsShadesAndLeavesVirtualTabsUnfilled() {
        assertEquals(MainTabPalette.DarkCategory0Surface, MainTabPalette.categorySurface(dark = true, shade = 0))
        assertEquals(MainTabPalette.DarkCategory1Surface, MainTabPalette.categorySurface(dark = true, shade = 1))
        assertEquals(MainTabPalette.LightCategory0Surface, MainTabPalette.categorySurface(dark = false, shade = 0))
        assertEquals(MainTabPalette.LightCategory1Surface, MainTabPalette.categorySurface(dark = false, shade = 1))
        assertNull(MainTabPalette.categorySurface(dark = true, shade = -1))
        assertNull(MainTabPalette.categorySurface(dark = false, shade = 2))
    }

    @Test
    fun theDarkActiveTabPopsClearlyAboveBothCategoryFills() {
        val active = MainTabPalette.DarkActiveSurface
        val bar = MainTabPalette.DarkBarSurface
        assertEquals(Color(0xFF3E5776), active)
        assertEquals(Color(0xFF18202B), bar)
        assertNotEquals(active, bar)
        assertTrue(active.luminance() > MainTabPalette.DarkCategory1Surface.luminance())
        assertTrue(active.luminance() > MainTabPalette.DarkCategory0Surface.luminance())
        assertTrue(MainTabPalette.contrastRatio(active, MainTabPalette.DarkCategory1Surface) >= 1.25f)
        assertTrue(MainTabPalette.contrastRatio(active, MainTabPalette.DarkCategory0Surface) >= 1.25f)
        assertTrue(MainTabPalette.contrastRatio(active, bar) > 1.2f)
        assertEquals(active, MainTabPalette.activeSurface(dark = true))
        assertEquals(MainTabPalette.LightActiveSurface, MainTabPalette.activeSurface(dark = false))
    }

    @Test
    fun theActiveTitleIsPureWhiteAndReachesWcagAaa() {
        assertEquals(Color(0xFFFFFFFF), MainTabPalette.DarkActiveTitle)
        val ratio = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, MainTabPalette.DarkActiveSurface)
        assertTrue(ratio >= 7f, "active title contrast on active surface should be >= 7:1, was $ratio")
        assertTrue(MainTabPalette.DarkActiveTitle.luminance() > MainTabPalette.DarkInactiveTitle.luminance())
        assertTrue(MainTabPalette.DarkInactiveTitle.luminance() < 0.6f)
    }

    @Test
    fun inactiveTabsStayReadableOnBothCategoryFillsButClearlyMuted() {
        val title = MainTabPalette.DarkInactiveTitle
        assertEquals(Color(0xFFB4C2D2), title)
        assertTrue(MainTabPalette.contrastRatio(title, MainTabPalette.DarkBarSurface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(title, MainTabPalette.DarkCategory0Surface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(title, MainTabPalette.DarkCategory1Surface) >= 4.5f)
        // Muted next to the pure-white active title: visibly dimmer.
        assertTrue(title.luminance() < MainTabPalette.DarkActiveTitle.luminance() * 0.6f)
    }

    @Test
    fun theActiveBorderIsACrispSolidSlateHairlineThatStandsOutOnEveryFill() {
        assertEquals(1f, MainTabPalette.ACTIVE_BORDER_ALPHA)
        assertEquals(1.5f, MainTabPalette.ACTIVE_BORDER_WIDTH_DP)
        val border = MainTabPalette.activeBorder(dark = true)
        assertEquals(Color(0xFFCBD5E1), MainTabPalette.DarkActiveBorder)
        assertEquals(Color(0xFFCBD5E1).copy(alpha = 1f), border)
        assertEquals(1f, border.alpha, 0.005f)
        assertTrue(MainTabPalette.contrastRatio(border, MainTabPalette.DarkActiveSurface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(border, MainTabPalette.DarkCategory0Surface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(border, MainTabPalette.DarkCategory1Surface) >= 4.5f)
        assertEquals(Color(0xFF1E293B).copy(alpha = 1f), MainTabPalette.activeBorder(dark = false))
    }

    @Test
    fun theActivePillBadgeIsClearerThanTheInactiveOne() {
        val activeBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveBadgeText, MainTabPalette.DarkActiveBadgeBg)
        val inactiveBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveBadgeText, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(activeBadge >= 7f, "active badge contrast $activeBadge")
        assertTrue(inactiveBadge >= 4.5f, "inactive badge contrast $inactiveBadge")
        assertNotEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(MainTabPalette.DarkActiveBadgeBg.luminance() > MainTabPalette.DarkInactiveBadgeBg.luminance())
        // Inactive count pill text stays readable on both category fills.
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveBadgeText, MainTabPalette.DarkCategory1Surface) >= 4.5f)
    }

    @Test
    fun theLightThemeKeepsTheSameHierarchy() {
        val activeSurface = MainTabPalette.LightActiveSurface
        val bar = MainTabPalette.LightBarSurface
        assertEquals(Color(0xFFFFFFFF), activeSurface)
        assertEquals(Color(0xFFEEF2F6), bar)
        assertTrue(activeSurface.luminance() > bar.luminance())
        assertTrue(MainTabPalette.contrastRatio(activeSurface, MainTabPalette.LightCategory1Surface) >= 1.25f)
        assertTrue(MainTabPalette.contrastRatio(activeSurface, MainTabPalette.LightCategory0Surface) >= 1.25f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveTitle, activeSurface) >= 7f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightInactiveTitle, bar) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightInactiveTitle, MainTabPalette.LightCategory0Surface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightInactiveTitle, MainTabPalette.LightCategory1Surface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveBadgeText, MainTabPalette.LightActiveBadgeBg) >= 7f)
        assertTrue(MainTabPalette.LightActiveTitle.luminance() < MainTabPalette.LightInactiveTitle.luminance())
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveBorder, activeSurface) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveBorder, MainTabPalette.LightCategory1Surface) >= 4.5f)
    }

    @Test
    fun theStyleHelpersPickTheirTheme() {
        assertEquals(MainTabPalette.DarkActiveTitle, MainTabPalette.activeTitle(true))
        assertEquals(MainTabPalette.LightActiveTitle, MainTabPalette.activeTitle(false))
        assertEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.activeBadgeBg(true))
        assertEquals(MainTabPalette.LightInactiveTitle, MainTabPalette.inactiveTitle(false))
        assertEquals(MainTabPalette.DarkBarSurface, MainTabPalette.barSurface(true))
        assertEquals(MainTabPalette.LightBarSurface, MainTabPalette.barSurface(false))
        assertEquals(MainTabPalette.DarkCategoryDivider, MainTabPalette.categoryDivider(true))
        assertEquals(MainTabPalette.LightCategoryDivider, MainTabPalette.categoryDivider(false))
        assertTrue(MainTabPalette.contrastRatio(Color.White, Color.Black) > 20f)
        assertEquals(1f, MainTabPalette.contrastRatio(Color(0xFF3E5776), Color(0xFF3E5776)), 0.0001f)
    }
}
