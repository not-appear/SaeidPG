package com.v2ray.ang.handler

import com.v2ray.ang.dto.AetherEndpoint
import com.v2ray.ang.dto.AetherRange
import com.v2ray.ang.ui.mobile.server.FieldPresets
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SaeidPG 2.4.9-Spg12: the ready-to-pick Aether field presets (CDN fronting IPs, DNS, exit location, endpoint,
 * fragment size/delay). Every value must be one the Aether core's own options accept, the lists are bundled so they
 * work offline, and — most importantly — the default stays blank so nothing changes unless a preset is tapped.
 */
class AetherPresetsTest {

    @Test
    fun everyKindOffersAtLeastTwoChoicesWithUniqueNamesAndValues() {
        AetherPresetKind.entries.forEach { kind ->
            val choices = AetherPresets.choices(kind)
            assertTrue(choices.size >= 2, "$kind must offer ready-made values")
            assertEquals(choices.size, choices.map { it.value }.toSet().size, "$kind values must be unique")
            assertEquals(choices.size, choices.map { it.nameRes }.toSet().size, "$kind names must be unique")
            assertTrue(choices.none { it.value.isBlank() }, "$kind must not offer a blank value (default is blank already)")
            assertEquals(choices.map { it.value }, AetherPresets.values(kind))
        }
    }

    @Test
    fun cdnFrontingIpsAreValidIpv4ListsInsideCloudflareRanges() {
        val values = AetherPresets.values(AetherPresetKind.CDN_IPS)
        assertTrue(values.all { AetherPresets.isValidIpv4List(it) })
        assertTrue("188.114.99.0" in values, "the curated Cloudflare default edge must be offered")
        // Each address is inside one of the Cloudflare ranges the presets file lists, so it really is a Cloudflare edge.
        val ranges = NetworkPresetsCodec.FALLBACK.cloudflareIpv4Cidrs.mapNotNull { IpCidr.parse(it) }
        values.flatMap { it.split(',') }.map { it.trim() }.forEach { ip ->
            assertTrue(ranges.any { it.contains(ip) }, "$ip must be inside a Cloudflare IPv4 range")
        }
        assertFalse(AetherPresets.isValidIpv4List("999.1.1.1"))
        assertFalse(AetherPresets.isValidIpv4List("not-an-ip"))
    }

    @Test
    fun dnsChoicesAreValidResolverLists() {
        val values = AetherPresets.values(AetherPresetKind.DNS)
        assertTrue(values.all { AetherPresets.isValidResolverList(it) })
        assertTrue("1.1.1.1,1.0.0.1" in values, "the core's own default pair must be offered")
        assertFalse(AetherPresets.isValidResolverList("dns.google"))
        assertFalse(AetherPresets.isValidResolverList("1.1.1.1:99999"))
    }

    @Test
    fun exitLocationChoicesAreValidSpecsWithOptionalRefusalPrefix() {
        val values = AetherPresets.values(AetherPresetKind.EXIT_LOC)
        assertTrue(values.all { AetherPresets.isValidExitLocSpec(it) })
        assertTrue(values.any { it.startsWith("!") }, "a refusal spec (!IR,RU) must be offered")
        assertFalse(AetherPresets.isValidExitLocSpec("Iran"))
        assertFalse(AetherPresets.isValidExitLocSpec("D1"))
    }

    @Test
    fun endpointChoicesParseAsIpAndPort() {
        val values = AetherPresets.values(AetherPresetKind.ENDPOINT)
        values.forEach { value ->
            val endpoint = AetherEndpoint.parse(value)
            assertNotNull(endpoint, "$value must parse as an ip:port endpoint")
            assertEquals(value, endpoint.toString())
            assertTrue(endpoint!!.port in 1..65535)
        }
        assertTrue(values.any { it == "162.159.198.2:443" }, "the documented WARP MASQUE gateway must be offered")
        assertTrue(values.any { it == "162.159.192.1:2408" }, "a classic WARP WireGuard peer must be offered")
    }

    @Test
    fun fragmentChoicesParseWithinTheCoresBounds() {
        AetherPresets.values(AetherPresetKind.FRAGMENT_SIZE).forEach {
            assertNotNull(AetherRange.parse(it, AetherRange.FRAGMENT_SIZE), "$it must be a valid fragment size")
        }
        AetherPresets.values(AetherPresetKind.FRAGMENT_DELAY).forEach {
            assertNotNull(AetherRange.parse(it, AetherRange.FRAGMENT_DELAY), "$it must be a valid fragment delay")
        }
        assertTrue("8-16" in AetherPresets.values(AetherPresetKind.FRAGMENT_SIZE), "the core's default size is offered")
        assertTrue("2-10" in AetherPresets.values(AetherPresetKind.FRAGMENT_DELAY), "the core's default delay is offered")
    }

    @Test
    fun theDefaultPickIsBlankAndAPickedValueIsHeldUntilEdited() {
        val presets = FieldPresets(AetherPresets.values(AetherPresetKind.DNS), FieldPresets.Match.EXACT)
        // Blank field = default pick; nothing is pre-filled.
        assertEquals(FieldPresets.DEFAULT, presets.heldOf(""))
        assertEquals("", presets.textOf(FieldPresets.DEFAULT))
        // A picked preset is held and shows its name.
        assertEquals(0, presets.heldOf("1.1.1.1,1.0.0.1"))
        assertEquals("1.1.1.1,1.0.0.1", presets.textOf(0))
        // A value of the user's own is none of the presets and is asked about before being replaced.
        assertEquals(FieldPresets.NONE, presets.heldOf("10.0.0.1"))
        assertTrue(FieldPresets.asksBeforeReplacing("10.0.0.1", FieldPresets.NONE))
        assertFalse(FieldPresets.asksBeforeReplacing("", FieldPresets.DEFAULT))
        assertFalse(FieldPresets.asksBeforeReplacing("1.1.1.1,1.0.0.1", 0))
    }
}
