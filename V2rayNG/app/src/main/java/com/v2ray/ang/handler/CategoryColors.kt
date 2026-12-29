package com.v2ray.ang.handler

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale
import kotlin.math.pow

/**
 * SaeidPG 2.4.9-Spg8: curated AMOLED palette for subscription-category pills.
 *
 * Saeid liked the warm amber accent over `CF · Decoy222` cards and asked for each subscription
 * category to carry its own thin, rounded pill border in a harmonious colour instead of the boxy
 * white double border. Every category gets one of these eight curated accents, stored per category
 * (keyed by [SubscriptionCategories.key]) in settings storage, so it rides in backup/restore with
 * the rest of the settings and survives renames, reorders and app restarts. New categories get a
 * colour automatically: a palette colour no other category uses if possible, and never the same
 * colour as the neighbouring category (even when there are more than eight categories).
 *
 * Pure Kotlin (no Android imports), unit-tested in CategoryColorsTest.
 */
object CategoryColors {

    /** One curated palette entry: stable [key] for storage/tests, [hex] as `#RRGGBB`, [name] for the picker. */
    data class Swatch(val key: String, val hex: String, val name: String)

    val PALETTE: List<Swatch> = listOf(
        Swatch("emerald", "#2DD4A0", "Emerald"),
        Swatch("amber", "#F59E0B", "Warm Amber"),
        Swatch("ice_blue", "#38BDF8", "Ice Blue"),
        Swatch("violet", "#A78BFA", "Soft Violet"),
        Swatch("rose", "#FB7185", "Coral Rose"),
        Swatch("teal", "#2DD4BF", "Teal"),
        Swatch("indigo", "#818CF8", "Soft Indigo"),
        Swatch("silver", "#94A3B8", "Cool Silver"),
    )

    /** The colour of the uncategorized section when no colour is stored for it. */
    const val UNCATEGORIZED_HEX = "#94A3B8"

    /** Every palette hex, in palette order. */
    val PALETTE_HEXES: List<String> get() = PALETTE.map { it.hex }

    /** `#RRGGBB` (upper-cased) when [raw] is a valid 6-digit hex colour, else null. */
    fun normalizeHex(raw: String?): String? {
        val text = raw?.trim() ?: return null
        val body = if (text.startsWith("#")) text.substring(1) else text
        if (body.length != 6) return null
        if (!body.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return "#" + body.uppercase(Locale.ROOT)
    }

    /** A stored colour as one of the curated palette hexes when valid and in the palette, else null. */
    fun paletteHex(raw: String?): String? {
        val hex = normalizeHex(raw) ?: return null
        return PALETTE_HEXES.firstOrNull { it == hex }
    }

    /** The palette swatch of [hex], or null when [hex] is not one of the curated colours. */
    fun swatchOf(hex: String?): Swatch? {
        val normalized = paletteHex(hex) ?: return null
        return PALETTE.firstOrNull { it.hex == normalized }
    }

    /** Decodes the stored JSON map: category key (lowercase, see [SubscriptionCategories.key]) -> `#RRGGBB`. */
    fun parse(stored: String?): Map<String, String> {
        if (stored.isNullOrBlank()) return emptyMap()
        val obj = runCatching { JsonParser.parseString(stored) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        val result = LinkedHashMap<String, String>()
        for ((key, value) in obj.entrySet()) {
            val category = SubscriptionCategories.key(key) ?: continue
            if (value == null || !value.isJsonPrimitive || !value.asJsonPrimitive.isString) continue
            val hex = paletteHex(value.asString) ?: continue
            result[category] = hex
        }
        return result
    }

    /** Serializes the colour map as a compact JSON object; keys are normalized category keys. */
    fun serialize(colors: Map<String, String>): String = JsonObject().apply {
        for ((key, hex) in colors) {
            val category = SubscriptionCategories.key(key) ?: continue
            val normalized = paletteHex(hex) ?: continue
            addProperty(category, normalized)
        }
    }.toString()

    /**
     * The colour of every category in [categories] (in the user's order): stored colours are kept,
     * and every category without one gets the first palette colour that is neither used by another
     * category nor equal to the previous category's colour. If every colour is taken (more than
     * eight categories), it falls back to the first palette colour that differs from the previous
     * category's, so adjacent categories never share a colour. Stored entries for categories not
     * in [categories] are preserved at the end.
     */
    fun assign(categories: List<String>, existing: Map<String, String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val orderedKeys = categories.mapNotNull { SubscriptionCategories.key(it) }.distinct()
        // Existing colours first, normalized through the palette; unknown keys kept for later.
        val stored = LinkedHashMap<String, String>()
        for ((key, hex) in existing) {
            val category = SubscriptionCategories.key(key) ?: continue
            val normalized = paletteHex(hex) ?: continue
            stored[category] = normalized
        }
        var previous: String? = null
        for (category in orderedKeys) {
            val kept = stored[category]
            val chosen = if (kept != null) {
                kept
            } else {
                val used = result.values.toSet() + stored.values.toSet()
                PALETTE_HEXES.firstOrNull { it !in used && it != previous }
                    ?: PALETTE_HEXES.firstOrNull { it != previous }
                    ?: PALETTE_HEXES.first()
            }
            result[category] = chosen
            previous = chosen
        }
        for ((category, hex) in stored) {
            if (category !in result) result[category] = hex
        }
        return result
    }

    /** The colour for [category], or the uncategorized colour when none is stored. */
    fun colorFor(category: String?, colors: Map<String, String>): String {
        val key = SubscriptionCategories.key(category) ?: return UNCATEGORIZED_HEX
        return paletteHex(colors[key]) ?: paletteHex(colors[category])
            ?: PALETTE_HEXES[visibleIndex(key) % PALETTE_HEXES.size]
    }

    /** Deterministic palette fallback for a category that has no stored colour yet. */
    fun defaultHexFor(category: String?): String {
        val key = SubscriptionCategories.key(category) ?: return UNCATEGORIZED_HEX
        return PALETTE_HEXES[visibleIndex(key) % PALETTE_HEXES.size]
    }

    private fun visibleIndex(category: String?): Int {
        val key = category.orEmpty()
        var hash = 7
        for (ch in key) hash = hash * 31 + ch.code
        return (hash and 0x7fffffff)
    }

    /** [colors] with [category] given [hex] (must be a curated palette colour); unchanged when invalid. */
    fun withColor(colors: Map<String, String>, category: String?, hex: String?): Map<String, String> {
        val key = SubscriptionCategories.key(category) ?: return colors
        val normalized = paletteHex(hex) ?: return colors
        val updated = LinkedHashMap(colors)
        updated[key] = normalized
        return updated
    }

    /** [colors] with the colour of [old] moved to [new] (a rename); old and new forms both cleaned. */
    fun rename(colors: Map<String, String>, old: String, new: String): Map<String, String> {
        val oldKey = SubscriptionCategories.key(old) ?: return colors
        val newKey = SubscriptionCategories.key(new) ?: return colors
        if (oldKey == newKey) return colors
        val updated = LinkedHashMap(colors)
        val hex = updated.remove(oldKey) ?: return colors
        updated[newKey] = hex
        return updated
    }

    /** [colors] without [category]. */
    fun remove(colors: Map<String, String>, category: String): Map<String, String> {
        val key = SubscriptionCategories.key(category) ?: return colors
        if (key !in colors) return colors
        return LinkedHashMap(colors).apply { remove(key) }
    }

    // ---- Colour math (pure, no Compose/Android types) ----

    /** The ARGB int of a `#RRGGBB` hex (opaque), or null when invalid. */
    fun argb(hex: String?): Int? {
        val normalized = normalizeHex(hex) ?: return null
        val rgb = normalized.substring(1).toInt(16)
        return (0xFF shl 24) or rgb
    }

    /** WCAG 2.x relative luminance of an opaque ARGB colour (0..1). */
    fun relativeLuminance(argb: Int): Double {
        fun channel(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    /** WCAG contrast ratio between two opaque ARGB colours (1..21). */
    fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        val hi = maxOf(la, lb)
        val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }

    /** [fg] composited with [alpha] (0..1) over opaque [bg]; the result is opaque. */
    fun blend(fg: Int, bg: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        val r = (((fg shr 16) and 0xFF) * a + ((bg shr 16) and 0xFF) * inv).toInt().coerceIn(0, 255)
        val g = (((fg shr 8) and 0xFF) * a + ((bg shr 8) and 0xFF) * inv).toInt().coerceIn(0, 255)
        val b = ((fg and 0xFF) * a + (bg and 0xFF) * inv).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** Darkens [hex] toward black by [amount] (0..1) for the light theme, keeping the accent recognisable. */
    fun toneOnLight(hex: String, amount: Float = 0.32f): String {
        val c = argb(hex) ?: return hex
        val mixed = blend(0xFF0B1220.toInt(), c, amount)
        return "#%06X".format(Locale.ROOT, mixed and 0xFFFFFF)
    }
}
