package com.v2ray.ang.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/**
 * SaeidPG 2.4.9-Spg9: the Psiphon exit-region dropdown list — unique valid ISO 3166-1 alpha-2
 * codes, Any-country blank default, and label <-> code mapping ("United States (US)").
 */
class PsiphonRegionsTest {

    @Test
    fun fallbackRegionsAreUniqueSortedTwoLetterIsoCodes() {
        val fallback = PsiphonRegions.FALLBACK
        assertTrue(fallback.isNotEmpty())
        assertEquals(fallback.size, fallback.toSet().size, "regions must be unique")
        assertEquals(fallback.sorted(), fallback, "regions are sorted")
        val iso = Locale.getISOCountries().toSet()
        fallback.forEach { code ->
            assertTrue(Regex("[A-Z]{2}").matches(code), "$code must be two upper-case letters")
            assertTrue(code in iso, "$code must be an ISO 3166-1 alpha-2 country code")
        }
        // The 24 regions the bundled psiphon_servers.dat of this build offers are all present.
        assertTrue(listOf("US", "CA", "GB", "DE", "NL", "SE", "IN", "FR", "PL", "JP", "SG").all { it in fallback })
    }

    @Test
    fun codesMergesListedAndRememberedThenFallsBackAndKeepsTheSavedCode() {
        assertEquals(
            listOf("CA", "DE", "US"),
            PsiphonRegions.codes(listed = setOf("US", "CA"), remembered = listOf("de", "US")),
        )
        // Invalid entries are dropped.
        assertEquals(
            listOf("FR"),
            PsiphonRegions.codes(listed = listOf("FR", "USA", "1A", " "), remembered = emptyList()),
        )
        // Nothing listed/remembered: the fallback list keeps the dropdown usable.
        assertEquals(PsiphonRegions.FALLBACK, PsiphonRegions.codes(listed = emptyList(), remembered = emptyList()))
        // A saved profile's region the list does not offer stays selectable.
        assertEquals(
            listOf("FR", "TR"),
            PsiphonRegions.codes(listed = listOf("FR"), remembered = emptyList(), current = " tr "),
        )
        // Fallback plus the saved code when nothing was listed.
        val withCurrent = PsiphonRegions.codes(emptyList(), emptyList(), current = "TR")
        assertTrue("TR" in withCurrent)
        assertTrue(PsiphonRegions.FALLBACK.all { it in withCurrent })
    }

    @Test
    fun labelShowsTheCountryNameAndCodeInTheLocaleAndMapsBackToTheCode() {
        assertEquals("United States (US)", PsiphonRegions.label("US", Locale.US))
        assertEquals("Germany (DE)", PsiphonRegions.label("de", Locale.US))
        PsiphonRegions.FALLBACK.forEach { code ->
            val label = PsiphonRegions.label(code, Locale.US)
            assertTrue(label.endsWith(" ($code)"), "$code label was $label")
            assertTrue(label.length > code.length + 3, "$code needs a readable country name, was $label")
            assertEquals(code, PsiphonRegions.codeOf(label), "label <-> code round trip for $code")
        }
        // Code mapping ignores case/whitespace and rejects everything else (the Any country entry).
        assertEquals("US", PsiphonRegions.codeOf("United States (us)"))
        assertEquals("DE", PsiphonRegions.codeOf("Germany ( DE )"))
        assertNull(PsiphonRegions.codeOf("Any country"))
        assertNull(PsiphonRegions.codeOf("No code here"))
        assertNull(PsiphonRegions.codeOf("Country (USA)"))
        assertNull(PsiphonRegions.codeOf(""))
        assertNull(PsiphonRegions.codeOf(null))
        assertFalse(PsiphonRegions.codeOf("Any country") != null)
    }

    @Test
    fun sortedCodesAreOrderedByDisplayNameAndDeduplicated() {
        val sorted = PsiphonRegions.sortedCodes(listOf("us", "DE", "us", "FR"), Locale.US)
        assertEquals(listOf("FR", "DE", "US"), sorted) // France, Germany, United States
        assertEquals(sorted.size, sorted.toSet().size)
        assertTrue(PsiphonRegions.sortedCodes(listOf("USA", "1A"), Locale.US).isEmpty())
    }

    @Test
    fun anyCountryIsTheBlankDefault() {
        // The picker's "Any country" option stores a blank region, which normalizes to null.
        assertNull(PsiphonChain.normalizeRegion(""))
        assertNull(PsiphonChain.normalizeRegion(null))
        assertTrue(PsiphonChain.isValidRegion(""))
        assertEquals("", PsiphonChain.buildConfigJson(1080, "/d", PsiphonChain.MODE_AUTO, "", "K")
            .let { com.google.gson.JsonParser.parseString(it).asJsonObject.get("EgressRegion").asString })
    }
}
