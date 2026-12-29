package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SaeidPG 2.4.9-Spg8: the curated category-colour palette — automatic adjacent-safe assignment,
 * persistence (parse/serialize), rename/delete bookkeeping and WCAG contrast of the pill colours.
 */
class CategoryColorsTest {

    @Test
    fun paletteHasEightUniqueCuratedAmoledColours() {
        assertEquals(8, CategoryColors.PALETTE.size)
        assertEquals(8, CategoryColors.PALETTE_HEXES.toSet().size)
        assertTrue("#2DD4A0" in CategoryColors.PALETTE_HEXES)
        assertTrue("#F59E0B" in CategoryColors.PALETTE_HEXES)
        assertTrue("#38BDF8" in CategoryColors.PALETTE_HEXES)
        assertTrue("#A78BFA" in CategoryColors.PALETTE_HEXES)
        assertTrue("#FB7185" in CategoryColors.PALETTE_HEXES)
        assertTrue("#2DD4BF" in CategoryColors.PALETTE_HEXES)
        assertTrue("#818CF8" in CategoryColors.PALETTE_HEXES)
        assertTrue("#94A3B8" in CategoryColors.PALETTE_HEXES)
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            assertNotNull(CategoryColors.paletteHex(hex), "palette hex $hex must validate")
            assertNotNull(CategoryColors.swatchOf(hex))
        }
    }

    @Test
    fun normalizeHexAcceptsOnlySixDigitHexColours() {
        assertEquals("#2DD4A0", CategoryColors.normalizeHex("#2dd4a0"))
        assertEquals("#2DD4A0", CategoryColors.normalizeHex(" 2dd4a0 "))
        assertNull(CategoryColors.normalizeHex("#2DD4A"))
        assertNull(CategoryColors.normalizeHex("#GGGGGG"))
        assertNull(CategoryColors.normalizeHex(""))
        assertNull(CategoryColors.normalizeHex(null))
        // Only curated palette colours are accepted as stored category colours.
        assertNull(CategoryColors.paletteHex("#123456"))
        assertEquals("#F59E0B", CategoryColors.paletteHex("#f59e0b"))
    }

    @Test
    fun parseAndSerializeRoundTripAndDropGarbage() {
        val colors = mapOf("Cloudflare Subs" to "#2DD4A0", "my host" to "#F59E0B")
        val stored = CategoryColors.serialize(colors)
        val parsed = CategoryColors.parse(stored)
        assertEquals(mapOf("cloudflare subs" to "#2DD4A0", "my host" to "#F59E0B"), parsed)

        val dirty = """{"cloudflare subs":"#2dd4a0","bad":"#123456","broken":12,"":"#38BDF8"}"""
        assertEquals(mapOf("cloudflare subs" to "#2DD4A0"), CategoryColors.parse(dirty))
        assertTrue(CategoryColors.parse("not json").isEmpty())
        assertTrue(CategoryColors.parse(null).isEmpty())
        assertTrue(CategoryColors.parse("[]").isEmpty())
    }

    @Test
    fun newCategoriesGetUniqueColoursAndAdjacentCategoriesNeverMatch() {
        val categories = listOf("Cloudflare Subs", "My Host", "Free Subs", "Suspended CF Subs")
        val assigned = CategoryColors.assign(categories, emptyMap())
        assertEquals(4, assigned.size)
        assertEquals(4, assigned.values.toSet().size, "first categories should each get a distinct colour")
        // The first category gets the first curated palette colour.
        assertEquals(CategoryColors.PALETTE_HEXES[0], assigned["cloudflare subs"])
        assertEquals(CategoryColors.PALETTE_HEXES[1], assigned["my host"])

        // Existing choices stay untouched when a new category is added.
        val existing = mapOf("cloudflare subs" to "#A78BFA", "my host" to "#F59E0B")
        val next = CategoryColors.assign(categories, existing)
        assertEquals("#A78BFA", next["cloudflare subs"])
        assertEquals("#F59E0B", next["my host"])
        assertNotEquals("#F59E0B", next["free subs"])
        assertNotEquals(next["free subs"], next["suspended cf subs"])

        // More than eight categories: the palette wraps, but neighbours still never share a colour.
        val many = (1..12).map { "Category $it" }
        val manyColors = CategoryColors.assign(many, emptyMap())
        assertEquals(12, manyColors.size)
        val ordered = many.map { manyColors[SubscriptionCategories.key(it)] }
        for (i in 1 until ordered.size) {
            assertNotEquals(ordered[i - 1], ordered[i], "adjacent categories $i and ${i + 1} must differ")
        }
    }

    @Test
    fun storedColoursForCategoriesNotListedArePreserved() {
        val existing = mapOf("ghost" to "#38BDF8", "cloudflare subs" to "#FB7185")
        val assigned = CategoryColors.assign(listOf("Cloudflare Subs", "My Host"), existing)
        assertEquals("#38BDF8", assigned["ghost"])
        assertEquals("#FB7185", assigned["cloudflare subs"])
        assertNotNull(assigned["my host"])
    }

    @Test
    fun withColorRenameAndRemoveKeepKeysNormalised() {
        val colors = mapOf("cloudflare subs" to "#2DD4A0")
        val updated = CategoryColors.withColor(colors, "Cloudflare Subs", "#FB7185")
        assertEquals(mapOf("cloudflare subs" to "#FB7185"), updated)
        // Not a palette colour: ignored.
        assertEquals(colors, CategoryColors.withColor(colors, "Cloudflare Subs", "#123456"))
        assertEquals(colors, CategoryColors.withColor(colors, null, "#FB7185"))

        val renamed = CategoryColors.rename(updated, "cloudflare subs", "CF Subs")
        assertEquals(mapOf("cf subs" to "#FB7185"), renamed)
        val unchanged = mapOf("other" to "#38BDF8")
        assertEquals(unchanged, CategoryColors.rename(unchanged, "cloudflare subs", "CF Subs"))

        assertEquals(emptyMap<String, String>(), CategoryColors.remove(updated, "Cloudflare Subs"))
        assertEquals(updated, CategoryColors.remove(updated, "Missing"))
    }

    @Test
    fun colorForFallsBackDeterministicallyAndUncategorizedIsNeutral() {
        val colors = mapOf("my host" to "#38BDF8")
        assertEquals("#38BDF8", CategoryColors.colorFor("My Host", colors))
        assertEquals(CategoryColors.UNCATEGORIZED_HEX, CategoryColors.colorFor(null, colors))
        val fallback = CategoryColors.colorFor("Some New Category", colors)
        assertEquals(fallback, CategoryColors.colorFor("some new category", colors))
        assertTrue(fallback in CategoryColors.PALETTE_HEXES)
    }

    @Test
    fun everyPaletteColourIsLegibleAsThinBorderAndTintedActiveSurface() {
        val darkBase = CategoryColors.argb("#131922")!!
        val darkBar = CategoryColors.argb("#18202B")!!
        val white = 0xFFFFFFFF.toInt()
        val inactiveTitle = CategoryColors.argb("#B4C2D2")!!
        CategoryColors.PALETTE_HEXES.forEach { hex ->
            val accent = CategoryColors.argb(hex)!!
            // Full-strength 1.5dp active border is clearly visible over the active base and bar.
            assertTrue(CategoryColors.contrastRatio(accent, darkBase) >= 4.5,
                "$hex border vs #131922 was ${CategoryColors.contrastRatio(accent, darkBase)}")
            assertTrue(CategoryColors.contrastRatio(accent, darkBar) >= 4.5,
                "$hex border vs #18202B was ${CategoryColors.contrastRatio(accent, darkBar)}")
            // 60% alpha inactive border composite still reads as a border (>= 2.5:1 over the surface).
            val inactiveBorder = CategoryColors.blend(accent, darkBase, 0.60f)
            assertTrue(CategoryColors.contrastRatio(inactiveBorder, darkBase) >= 2.5,
                "$hex inactive border was ${CategoryColors.contrastRatio(inactiveBorder, darkBase)}")
            // Active tinted fill (20% accent over #131922) keeps the bold white title at WCAG AAA.
            val tinted = CategoryColors.blend(accent, darkBase, 0.20f)
            assertTrue(CategoryColors.contrastRatio(white, tinted) >= 7.0,
                "$hex active title contrast was ${CategoryColors.contrastRatio(white, tinted)}")
            // Light theme darkened tone stays legible against the light bar (>= 3:1).
            val lightTone = CategoryColors.argb(CategoryColors.toneOnLight(hex))!!
            val lightBar = CategoryColors.argb("#EEF2F6")!!
            assertTrue(CategoryColors.contrastRatio(lightTone, lightBar) >= 3.0,
                "$hex light tone contrast was ${CategoryColors.contrastRatio(lightTone, lightBar)}")
        }
        // Muted inactive title stays WCAG AA on the calm dark inactive surface, clearly dimmer than white.
        val inactiveRatio = CategoryColors.contrastRatio(inactiveTitle, darkBase)
        val whiteRatio = CategoryColors.contrastRatio(0xFFFFFFFF.toInt(), darkBase)
        assertTrue(inactiveRatio >= 4.5)
        assertTrue(inactiveRatio < whiteRatio - 3.0)
    }
}
