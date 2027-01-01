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

    // ---------- Spg15: the three named WARP recipes of Patt post 294 ----------

    @Test
    fun theThreeNamedWarpRecipesMatchPattPost294AndKeepTheEditorDefaults() {
        val recipes = AetherPresets.WARP_RECIPES
        assertEquals(3, recipes.size)
        assertEquals(3, recipes.map { it.nameRes }.toSet().size, "each recipe has its own name")
        assertEquals(2, recipes.map { it.noteRes }.toSet().size, "the two MASQUE recipes share a note; WireGuard has its own")
        // The recipes never pre-fill anything: an empty Aether editor still has blank endpoint fields.
        val defaults = com.v2ray.ang.ui.mobile.server.ServerUiState.from(
            com.v2ray.ang.dto.entities.ProfileItem(configType = com.v2ray.ang.enums.EConfigType.AETHER)
        )
        assertEquals("", defaults.address)
        assertEquals("", defaults.port)
        assertEquals(com.v2ray.ang.enums.AetherProtocol.WIREGUARD.type, defaults.aetherProtocol)
        assertEquals(com.v2ray.ang.enums.AetherScanMode.BALANCED.type, defaults.aetherScanMode)

        val h3 = recipes[0]
        assertEquals(com.v2ray.ang.enums.AetherProtocol.MASQUE, h3.protocol)
        assertEquals(com.v2ray.ang.enums.AetherTransport.HTTP3, h3.transport)
        assertTrue(h3.ech, "h3 recipe turns ECH on")
        assertEquals("chatgpt.com", h3.masqueSni)
        assertEquals("162.159.199.1", h3.address)
        assertEquals(443, h3.port)
        assertEquals(com.v2ray.ang.enums.AetherIpVersion.V4, h3.ipVersion)
        assertEquals(com.v2ray.ang.enums.AetherScanMode.BALANCED, h3.scanMode)
        assertEquals(com.v2ray.ang.enums.AetherObfuscation.AUTO, h3.obfuscation)
        assertNotNull(AetherEndpoint.parse("${h3.address}:${h3.port}"))

        val h3b = recipes[1]
        assertEquals(h3.protocol, h3b.protocol)
        assertEquals(h3.transport, h3b.transport)
        assertEquals("162.159.199.2", h3b.address)
        assertEquals(443, h3b.port)
        assertTrue(h3b.ech)
        assertNotNull(AetherEndpoint.parse("${h3b.address}:${h3b.port}"))
        assertFalse(h3.address == h3b.address, "the two MASQUE recipes use the two gateways")

        val wg = recipes[2]
        assertEquals(com.v2ray.ang.enums.AetherProtocol.WIREGUARD, wg.protocol)
        assertEquals(com.v2ray.ang.enums.AetherScanMode.IRONCLAD, wg.scanMode)
        assertEquals(com.v2ray.ang.enums.AetherObfuscation.AUTO, wg.obfuscation)
        assertTrue(wg.transport == null, "WireGuard has no MASQUE transport")
        assertTrue(wg.address == null && wg.port == null, "WireGuard finds its endpoint by scanning")
        assertFalse(wg.ech)
        assertTrue(wg.ipVersion == null, "the WireGuard recipe reminds the user to pick IPv4 or IPv6")
        // The name texts and reminder notes exist (non-zero resource ids).
        recipes.forEach { recipe ->
            assertTrue(recipe.nameRes != 0)
            assertTrue(recipe.noteRes != 0)
        }
    }

    @Test
    fun theWarpRecipesAreOfferedInTheAetherEditorWithoutChangingDefaults() {
        val candidates = listOf(
            java.io.File("src/main/java/com/v2ray/ang/ui/mobile/server/ServerAetherActivity.kt"),
            java.io.File("app/src/main/java/com/v2ray/ang/ui/mobile/server/ServerAetherActivity.kt"),
            java.io.File("V2rayNG/app/src/main/java/com/v2ray/ang/ui/mobile/server/ServerAetherActivity.kt"),
        )
        val src = candidates.first { it.isFile }.readText()
        assertTrue(src.contains("AetherPresets.WARP_RECIPES"))
        assertTrue(src.contains("R.string.aether_presets_button"))
        assertTrue(src.contains("applyWarpRecipe(uiState, recipe)"))
        assertTrue(src.contains("private fun applyWarpRecipe("))
        // Applying a recipe only fills the editor fields; it never starts a scan, a connection or a save.
        val apply = src.substringAfter("private fun applyWarpRecipe(").substringBefore("\n@Composable")
        assertFalse(apply.contains("scan("))
        assertFalse(apply.contains("startService"))
        assertFalse(apply.contains("save"))
        assertTrue(apply.contains("state.aetherProtocol = recipe.protocol.type"))
        assertTrue(apply.contains("state.aetherScanMode = recipe.scanMode.type"))
        assertTrue(apply.contains("recipe.ipVersion?.let { state.aetherIpVersion = it.type }"))
        assertTrue(apply.contains("state.address = it"))
    }
}
