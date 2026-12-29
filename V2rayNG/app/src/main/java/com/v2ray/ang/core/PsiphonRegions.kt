package com.v2ray.ang.core

import java.util.Locale

/**
 * SaeidPG 2.4.9-Spg9: the exit-country list shared by the Chain through Psiphon and Aether Psiphon
 * pickers. The offered regions are those the bundled psiphon_servers.dat lists plus Psiphon's last
 * AvailableEgressRegions report; when neither could be read (missing/unusable list) the common
 * regions in [FALLBACK] keep the picker usable. [FALLBACK] is the same 24 ISO 3166-1 alpha-2 codes
 * the bundled list of this build offers, sorted.
 *
 * Pure Kotlin (java.util.Locale only), unit-tested in PsiphonRegionsTest.
 */
object PsiphonRegions {

    /** Regions offered when the bundled server list cannot be read. */
    val FALLBACK: List<String> = listOf(
        "AT", "AU", "BE", "CA", "CH", "CZ", "DE", "DK", "ES", "FR", "GB", "IE",
        "IN", "IT", "JP", "LT", "NL", "NO", "PL", "RO", "RS", "SE", "SG", "US",
    )

    /** A two-letter upper-case code, or null when [raw] is not one. */
    fun normalize(raw: String?): String? = PsiphonChain.normalizeRegion(raw)

    /**
     * The selectable exit-country codes: [listed] (from psiphon_servers.dat) and [remembered]
     * (Psiphon's last report), or [FALLBACK] when both are empty, plus [current] when a saved
     * profile names a country the list does not offer (so a shared profile keeps its choice).
     * Unique and sorted by code.
     */
    fun codes(
        listed: Collection<String>,
        remembered: Collection<String> = emptyList(),
        current: String? = null,
        fallback: List<String> = FALLBACK,
    ): List<String> {
        val result = sortedSetOf<String>()
        listed.mapNotNullTo(result, ::normalize)
        remembered.mapNotNullTo(result, ::normalize)
        if (result.isEmpty()) result.addAll(fallback.mapNotNull(::normalize))
        normalize(current)?.let { result.add(it) }
        return result.toList()
    }

    /** "United States (US)" in [locale], falling back to the code when the locale has no name. */
    fun label(code: String, locale: Locale): String {
        val normalized = normalize(code) ?: return code
        val name = runCatching { Locale.Builder().setRegion(normalized).build().getDisplayCountry(locale) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: normalized
        return "$name ($normalized)"
    }

    /** [codes] in dropdown order: by display name in [locale]. */
    fun sortedCodes(codes: Collection<String>, locale: Locale): List<String> =
        codes.mapNotNull(::normalize)
            .distinct()
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { label(it, locale) })

    /**
     * The country code a dropdown label stands for, i.e. the `(XX)` tail of [label]; null for the
     * "Any country" entry and any text that is not a labelled two-letter code.
     */
    fun codeOf(label: String?): String? {
        val text = label?.trim().orEmpty()
        val open = text.lastIndexOf('(')
        if (open < 0 || !text.endsWith(")")) return null
        val code = text.substring(open + 1, text.length - 1).trim()
        return normalize(code)
    }
}
