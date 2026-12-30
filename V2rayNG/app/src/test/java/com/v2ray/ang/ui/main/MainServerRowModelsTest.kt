package com.v2ray.ang.ui.main

import com.v2ray.ang.AppResources
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import com.v2ray.ang.ui.mobile.main.component.aetherProtocolLabels
import com.v2ray.ang.ui.mobile.main.component.serverProtocolDescription

class MainServerRowModelsTest {

    private fun aether(block: ProfileItem.() -> Unit = {}) = ProfileItem.create(EConfigType.AETHER).apply(block)

    /** The names the editor's protocol list gives, as the main screen reads them. */
    private val labels = aetherProtocolLabels(AppResources.stringArray("aether_protocol_entries"), AppResources.stringArray("aether_protocol_values"))

    private fun description(profile: ProfileItem) = serverProtocolDescription(profile, labels)

    @Test
    fun anAetherRowNamesTheTunnelFromTheOutsideIn() {
        assertEquals("AETHER / WireGuard", description(aether()))
        // SaeidPG 2.4.9-Spg10: a Psiphon carrier names its exit country — (Auto) when Any country.
        // SaeidPG 2.4.9-Spg11: compact card label, the WARP protocol left out so "(Auto)" is never truncated.
        assertEquals("AETHER → PSIPHON (Auto)", description(aether { aetherProtocol = "wg"; aetherPsiphon = "chain" }))
        assertEquals("AETHER / TOR → MASQUE", description(aether { aetherProtocol = "masque"; aetherTor = "reverse" }))
        assertEquals("AETHER / MASQUE-in-MASQUE → TOR", description(aether { aetherProtocol = "mim"; aetherTor = "chain" }))
        // A carrier alone is the whole tunnel; no WARP protocol is named for it.
        assertEquals("AETHER → PSIPHON (Auto)", description(aether { aetherProtocol = "wg"; aetherPsiphon = "only" }))
        assertEquals("AETHER / TOR", description(aether { aetherTor = "only" }))
        // A command written by hand is read the same way.
        assertEquals("AETHER / WireGuard over MASQUE → TOR", description(aether { aetherCommand = "aether --gool --tor" }))
        assertEquals("AETHER / WARP-in-WARP → TOR", description(aether { aetherCommand = "aether --gool-classic --tor" }))
        assertEquals("AETHER / WARP-in-WARP", description(aether { aetherProtocol = "gool" }))
        assertEquals("AETHER / WireGuard over MASQUE", description(aether { aetherProtocol = "wg-over-masque" }))
    }

    @Test
    fun aPsiphonCarrierAlwaysNamesItsExitCountry() {
        // SaeidPG 2.4.9-Spg10: the upper-case two-letter exit country in parentheses after PSIPHON.
        assertEquals(
            "AETHER → PSIPHON (US)",
            description(aether { aetherProtocol = "masque"; aetherPsiphon = "chain"; aetherPsiphonRegion = "us" })
        )
        assertEquals(
            "AETHER → PSIPHON (DE)",
            description(aether { aetherProtocol = "wg"; aetherPsiphon = "only"; aetherPsiphonRegion = "de" })
        )
        assertEquals(
            "AETHER → PSIPHON (IR)",
            description(aether { aetherProtocol = "wg"; aetherPsiphon = "chain"; aetherPsiphonRegion = " ir " })
        )
        // Any country / blank: the carrier says (Auto), never an empty "()".
        for (blank in listOf(null, "", "  ")) {
            val text = description(aether { aetherProtocol = "masque"; aetherPsiphon = "chain"; aetherPsiphonRegion = blank })
            assertEquals("AETHER → PSIPHON (Auto)", text)
            assertFalse(text.contains("()"), text)
        }
        // A command written by hand names its country the way the core reads it.
        assertEquals(
            "AETHER → PSIPHON (NL)",
            description(aether { aetherCommand = "aether --protocol masque --psiphon --psiphon-region nl" })
        )
        // A regular config with Chain through Psiphon ON shows the carrier after its transport.
        val chained = ProfileItem.create(EConfigType.VLESS).apply {
            network = "ws"; security = "tls"; psiphonChainEnabled = true; psiphonChainRegion = "de"
        }
        assertEquals("VLESS / ws / tls → PSIPHON (DE)", description(chained))
        val chainedBlank = ProfileItem.create(EConfigType.VLESS).apply {
            network = "ws"; security = "tls"; psiphonChainEnabled = true; psiphonChainRegion = ""
        }
        assertEquals("VLESS / ws / tls → PSIPHON", description(chainedBlank))
        assertFalse(description(chainedBlank).contains("("))
        // Chain through Psiphon OFF: unchanged description.
        val off = ProfileItem.create(EConfigType.VLESS).apply { network = "ws"; security = "tls" }
        assertEquals("VLESS / ws / tls", description(off))
        // A complex type keeps its plain name.
        assertEquals("CUSTOM", description(ProfileItem.create(EConfigType.CUSTOM).apply { psiphonChainEnabled = true; psiphonChainRegion = "de" }))
    }

    @Test
    fun everyWarpProtocolHasTheNameTheEditorGivesIt() {
        val entries = AppResources.stringArray("aether_protocol_entries")
        val values = AppResources.stringArray("aether_protocol_values")
        assertEquals(entries.size, values.size)
        for (protocol in AetherProtocol.entries) {
            assertEquals(entries[values.indexOf(protocol.type)], labels(protocol), protocol.name)
        }
        // A protocol the list lacks keeps its own name, as when the names cannot be read.
        assertEquals("WG_OVER_MASQUE", aetherProtocolLabels(emptyList(), emptyList())(AetherProtocol.WG_OVER_MASQUE))
    }
}
