package com.v2ray.ang.ui.main

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import com.v2ray.ang.dto.GroupMapItem
import com.v2ray.ang.handler.CategoryColors
import com.v2ray.ang.ui.mobile.main.component.MainTabGroups
import com.v2ray.ang.ui.mobile.main.component.MainTabPalette
import com.v2ray.ang.ui.mobile.main.component.TabBand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs

/**
 * SaeidPG 2.4.9-Spg9: the subscription-tab strip palette and grouping — ONE wide, full-height
 * coloured band per subscription category (crisp hairline outline + subtle tint in its curated
 * [CategoryColors] colour) wrapping all its tabs; no per-tab borders; the active tab gets a soft
 * highlight pill with a bold pure-white title (WCAG AAA); inactive titles stay legible (#B4C2D2).
 * SaeidPG 2.4.9-Spg10: the outline is halved to 1.5dp, the band shape and tint stay as they were.
 */
class MainTabContrastTest {

    private fun item(
        id: String,
        remarks: String,
        key: String?,
        color: String?,
        count: Int = 1,
    ) = GroupMapItem(
        id = id,
        remarks = remarks,
        serverCount = count,
        categoryColor = color,
        categoryKey = key,
    )

    private fun source(relativeUnderSrcMain: String): String {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    @Test
    fun tabsOfOneCategoryFormOneSingleBandAndBandBoundariesCoverEveryTab() {
        val groups = listOf(
            item("fav", "Favorites", null, null, count = 4),
            item("all", "All", null, null, count = 40),
            item("cf1", "CF · Decoy222", "cf subs", "#F59E0B"),
            item("cf2", "CF · oob.0", "cf subs", "#F59E0B"),
            item("cf3", "CF Backup", "cf subs", "#F59E0B"),
            item("my1", "My Host", "my host", "#2DD4A0"),
            item("free1", "Free 1", "free subs", "#38BDF8"),
            item("free2", "Free 2", "free subs", "#38BDF8"),
            item("un1", "Uncategorized 1", "", CategoryColors.UNCATEGORIZED_HEX),
            item("un2", "Uncategorized 2", "", CategoryColors.UNCATEGORIZED_HEX),
        )

        val bands = MainTabGroups.bands(groups)

        assertEquals(5, bands.size)
        assertEquals(
            listOf(TabBand(null, 0, 2, null), TabBand("cf subs", 2, 5, "#F59E0B"), TabBand("my host", 5, 6, "#2DD4A0"),
                TabBand("free subs", 6, 8, "#38BDF8"), TabBand("", 8, 10, CategoryColors.UNCATEGORIZED_HEX)),
            bands,
        )
        // Every tab lies in exactly one band, in order, with no gap or overlap.
        var cursor = 0
        bands.forEach { band ->
            assertEquals(cursor, band.startIndex)
            assertTrue(band.endIndex > band.startIndex)
            cursor = band.endIndex
        }
        assertEquals(groups.size, cursor)
        // One single band per category: no category key appears in two bands.
        val realKeys = bands.filterNot { it.isVirtual }.map { it.key }
        assertEquals(realKeys.size, realKeys.toSet().size, "each category must get exactly one band")
        // All tabs inside a band carry that band's group key and colour.
        bands.forEach { band ->
            for (i in band.startIndex until band.endIndex) {
                assertEquals(band.key, groups[i].categoryKey)
                assertEquals(band.colorHex, groups[i].categoryColor)
            }
            assertTrue(band.contains(band.startIndex) && band.contains(band.endIndex - 1))
            assertFalse(band.contains(band.endIndex))
        }
        // Virtual Favorites + All share one neutral band; uncategorized is a real band of its own.
        assertTrue(bands.first().isVirtual)
        assertNull(bands.first().colorHex)
        assertFalse(bands.last().isVirtual)
        assertEquals("", bands.last().key)
        // Empty / single inputs are handled.
        assertEquals(emptyList<TabBand>(), MainTabGroups.bands(emptyList()))
        assertEquals(listOf(TabBand("only", 0, 1, "#F59E0B")), MainTabGroups.bands(listOf(item("a", "A", "only", "#F59E0B"))))
    }

    @Test
    fun theTabStripWiresGroupKeysAndDrawsBandsInsteadOfPerTabBorders() {
        val viewModel = source("java/com/v2ray/ang/vm/MainViewModel.kt")
        assertTrue(viewModel.contains("categoryKey = if (subscription.guid.isEmpty())"))
        assertTrue(viewModel.contains("SubscriptionCategories.key(subscription.subscription.category) ?: \"\""))

        val tab = source("java/com/v2ray/ang/ui/mobile/main/component/MainGroupTab.kt")
        assertTrue(tab.contains("MainTabGroups.bands(groups)"))
        assertTrue(tab.contains("GroupBand("))
        assertTrue(tab.contains("MainTabPalette.bandBorder("))
        assertTrue(tab.contains("MainTabPalette.bandSurface("))
        assertTrue(tab.contains("MainTabPalette.tabSurface("))
        // Only the group band has a border now: exactly one `.border(` in the file (inside GroupBand).
        assertEquals(1, Regex("""\.border\(""").findAll(tab).count())
        assertFalse(tab.contains("tabBorder"))
        assertFalse(tab.contains("tabBorderWidthDp"))
        // The band is as tall as the tab strip (36dp capsule) with clear spacing between groups.
        assertEquals(MainTabPalette.BAND_HEIGHT_DP.dp, 36.dp)
        assertTrue(tab.contains("private val BAND_SPACING = 8.dp"))
        assertTrue(tab.contains("private val BAND_HEIGHT = MainTabPalette.BAND_HEIGHT_DP.dp"))
    }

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
    fun groupBandHasACrispHalfWidthOutlineAndAFullHeightCapsuleShape() {
        // SaeidPG 2.4.9-Spg10: the outline is halved from the 3dp capsule of Spg9 to 1.5dp, still at full strength.
        assertEquals(1.5f, MainTabPalette.BAND_BORDER_WIDTH_DP)
        assertEquals(1.5f, MainTabPalette.bandBorderWidthDp())
        assertTrue(MainTabPalette.BAND_BORDER_WIDTH_DP in 1f..2f, "Saeid asked for half the 3dp band outline: 1.5dp")
        assertEquals(1f, MainTabPalette.BAND_BORDER_ALPHA)
        assertEquals(MainTabPalette.BAND_HEIGHT_DP / 2f, MainTabPalette.BAND_CORNER_DP, "full-height capsule")
        assertEquals(36f, MainTabPalette.BAND_HEIGHT_DP)

        val hex = "#F59E0B"
        val border = MainTabPalette.bandBorder(dark = true, hex = hex)
        assertEquals(1f, border.alpha, 0.001f)
        assertEquals(Color(0xFFF59E0B), border)
        assertEquals(MainTabPalette.bandBorder(true, null), MainTabPalette.NeutralAccent)
        // The band fill is a subtle tint of the group colour over the dark base, stronger when active.
        assertTrue(MainTabPalette.BAND_TINT_ALPHA in MainTabPalette.BAND_TINT_ALPHA_RANGE)
        assertTrue(MainTabPalette.BAND_ACTIVE_TINT_ALPHA > MainTabPalette.BAND_TINT_ALPHA)
        val idle = MainTabPalette.bandSurface(true, hex, groupActive = false)
        val active = MainTabPalette.bandSurface(true, hex, groupActive = true)
        assertEquals(MainTabPalette.composite(Color(0xFFF59E0B), Color(0xFF131922), MainTabPalette.BAND_TINT_ALPHA), idle)
        assertEquals(MainTabPalette.composite(Color(0xFFF59E0B), Color(0xFF131922), MainTabPalette.BAND_ACTIVE_TINT_ALPHA), active)
        assertTrue(active.luminance() > idle.luminance(), "the active group's band tint is a visible step stronger")
        assertTrue(active.luminance() < Color(0xFFF59E0B).luminance(), "band tint stays calm, not a bright fill")
    }

    @Test
    fun inactiveTabsCarryNoFillOrBorderAndStayReadableOnEveryBand() {
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            assertEquals(Color.Transparent, MainTabPalette.tabSurface(true, hex, selected = false), "$hex inactive tab")
            val band = MainTabPalette.bandSurface(true, hex, groupActive = false)
            assertTrue(
                MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveTitle, band) >= 4.5f,
                "$hex inactive title on its band"
            )
        }
        assertEquals(Color.Transparent, MainTabPalette.tabSurface(true, null, selected = false), "virtual inactive tab")
        assertEquals(Color(0xFFB4C2D2), MainTabPalette.DarkInactiveTitle)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveTitle, MainTabPalette.bandSurface(true, null, false)) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveTitle, MainTabPalette.DarkBarSurface) >= 4.5f)
    }

    @Test
    fun activeTabGetsASoftPillAndPureWhiteBoldTitleAtWcagAaaOnEveryBand() {
        assertEquals(Color(0xFFFFFFFF), MainTabPalette.DarkActiveTitle)
        assertEquals(MainTabPalette.DarkActiveTitle, MainTabPalette.titleColor(dark = true, selected = true))
        assertEquals(MainTabPalette.DarkInactiveTitle, MainTabPalette.titleColor(dark = true, selected = false))
        assertTrue(MainTabPalette.ACTIVE_PILL_ALPHA in MainTabPalette.ACTIVE_PILL_ALPHA_RANGE)
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val band = MainTabPalette.bandSurface(true, hex, groupActive = true)
            val pill = MainTabPalette.tabSurface(true, hex, selected = true)
            assertEquals(
                MainTabPalette.composite(Color.White, band, MainTabPalette.ACTIVE_PILL_ALPHA),
                pill,
                "$hex active pill"
            )
            // The pill is visibly a step lighter than its band (a soft highlight, still dark).
            assertTrue(pill.luminance() > band.luminance(), "$hex pill highlight")
            assertTrue(pill.luminance() < Color(0xFFF59E0B).luminance() * 0.4f || pill.luminance() < 0.35f)
            // Bold pure-white title: AAA (>= 7:1) on the pill and on the band.
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, pill) >= 7f, "$hex white on pill")
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, band) >= 7f, "$hex white on band")
        }
        // The neutral virtual band behaves the same.
        val neutralPill = MainTabPalette.tabSurface(true, null, selected = true)
        assertTrue(MainTabPalette.contrastRatio(MainTabPalette.DarkActiveTitle, neutralPill) >= 7f)
    }

    @Test
    fun everyGroupOutlineStandsOutAgainstItsBandAndTheBar() {
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val border = MainTabPalette.bandBorder(dark = true, hex = hex)
            val idleBand = MainTabPalette.bandSurface(true, hex, groupActive = false)
            val activeBand = MainTabPalette.bandSurface(true, hex, groupActive = true)
            assertTrue(MainTabPalette.contrastRatio(border, idleBand) >= 4.5f, "$hex border on idle band")
            assertTrue(MainTabPalette.contrastRatio(border, activeBand) >= 3f, "$hex border on active band (non-text UI)")
            assertTrue(MainTabPalette.contrastRatio(border, MainTabPalette.DarkBarSurface) >= 4.5f, "$hex border on bar")
        }
        // The virtual group's neutral outline reads too.
        val neutralBorder = MainTabPalette.bandBorder(true, null)
        assertTrue(MainTabPalette.contrastRatio(neutralBorder, MainTabPalette.bandSurface(true, null, false)) >= 4.5f)
        assertTrue(MainTabPalette.contrastRatio(neutralBorder, MainTabPalette.DarkBarSurface) >= 4.5f)
    }

    @Test
    fun badgesStayReadableInsideTheirBand() {
        val activeBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkActiveBadgeText, MainTabPalette.DarkActiveBadgeBg)
        val inactiveBadge = MainTabPalette.contrastRatio(MainTabPalette.DarkInactiveBadgeText, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(activeBadge >= 7f, "active badge contrast $activeBadge")
        assertTrue(inactiveBadge >= 4.5f, "inactive badge contrast $inactiveBadge")
        assertNotEquals(MainTabPalette.DarkActiveBadgeBg, MainTabPalette.DarkInactiveBadgeBg)
        assertTrue(MainTabPalette.DarkActiveBadgeBg.luminance() > MainTabPalette.DarkInactiveBadgeBg.luminance())
        // The inactive badge's own opaque background stands out from the tinted band it sits on.
        assertTrue(
            abs(MainTabPalette.DarkInactiveBadgeBg.luminance() - MainTabPalette.bandSurface(true, "#2DD4A0", false).luminance()) > 0.002f
        )
    }

    @Test
    fun theLightThemeKeepsTheSameHierarchyWithDarkenedCategoryBands() {
        assertEquals(Color(0xFFEEF2F6), MainTabPalette.LightBarSurface)
        assertEquals(MainTabPalette.LightBarSurface, MainTabPalette.barSurface(false))
        assertEquals(Color(0xFF18202B), MainTabPalette.barSurface(true))
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val accent = MainTabPalette.accent(dark = false, hex = hex)
            // Light-theme tone is darkened but keeps the palette hue family.
            assertTrue(accent.luminance() < Color(CategoryColors.argb(hex)!!).luminance())
            assertTrue(MainTabPalette.contrastRatio(accent, MainTabPalette.LightBarSurface) >= 3f, "$hex light outline")
            val idleBand = MainTabPalette.bandSurface(false, hex, groupActive = false)
            val activeBand = MainTabPalette.bandSurface(false, hex, groupActive = true)
            val pill = MainTabPalette.tabSurface(false, hex, selected = true)
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveTitle, activeBand) >= 7f, "$hex light active title on band")
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightActiveTitle, pill) >= 7f, "$hex light active title on pill")
            assertTrue(MainTabPalette.contrastRatio(MainTabPalette.LightInactiveTitle, idleBand) >= 4.5f, "$hex light inactive title")
            assertTrue(MainTabPalette.contrastRatio(accent, activeBand) >= 3f, "$hex light outline on band")
            // Light-theme pill is a stronger tint than its band (one visible step).
            assertTrue(pill.luminance() < activeBand.luminance(), "$hex light pill")
            assertTrue(pill.luminance() < idleBand.luminance(), "$hex light pill on idle band")
            assertEquals(Color.Transparent, MainTabPalette.tabSurface(false, hex, selected = false))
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
        // No leftover per-tab border helper on the palette.
        val palette = source("java/com/v2ray/ang/ui/mobile/main/component/MainTabPalette.kt")
        assertFalse(palette.contains("fun tabBorder("))
        assertFalse(palette.contains("fun tabBorderWidthDp("))
    }
}
