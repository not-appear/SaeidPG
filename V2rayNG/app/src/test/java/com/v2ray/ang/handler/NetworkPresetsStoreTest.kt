package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** SaeidPG 2.4.9-Spg6: parsing, validation and offline fallback of the shared network presets. */
class NetworkPresetsStoreTest {

    @Test
    fun theFallbackDefaultsMatchTheCuratedLists() {
        val fallback = NetworkPresetsCodec.FALLBACK
        assertEquals(1, fallback.version)
        assertTrue(fallback.aetherSni.containsAll(listOf("chatgpt.com", "www.chatgpt.com", "chat.openai.com", "www.chess.com", "speedtest.net", "github.com", "grok.com")))
        // SaeidPG 2.4.9-Spg12: the four names the 01:00 watch suggested are in the bundled fallback as well.
        assertTrue(fallback.aetherSni.containsAll(listOf("speed.cloudflare.com", "ws.chatgpt.com", "tcr9i.chat.openai.com", "npmjs.com")))
        assertEquals(11, fallback.aetherSni.size)
        assertTrue(fallback.decoyDomains.containsAll(fallback.aetherSni))
        assertEquals(15, fallback.cloudflareIpv4Cidrs.size)
        assertEquals(7, fallback.cloudflareIpv6Cidrs.size)
        // Every fallback domain is valid for both uses, and every CIDR parses in its own family.
        (fallback.aetherSni + fallback.decoyDomains).forEach {
            assertNotNull(CloudflareDialModePreset.normalizeDecoyDomain(it), "$it must be a valid domain")
        }
        fallback.cloudflareIpv4Cidrs.forEach { assertEquals(IpFamily.V4, IpCidr.parse(it)?.family) }
        fallback.cloudflareIpv6Cidrs.forEach { assertEquals(IpFamily.V6, IpCidr.parse(it)?.family) }
        assertEquals(CloudflareDialModePreset.IPV4_DECOY_SERVER, fallback.defaultIpv4)
        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, fallback.defaultIpv6)
        assertTrue(fallback.isFallback)
        assertFalse(NetworkPresetsCodec.FALLBACK.domains(NetworkPresetKind.SNI).isEmpty())
        assertFalse(NetworkPresetsCodec.FALLBACK.domains(NetworkPresetKind.DECOY).isEmpty())
    }

    @Test
    fun theRepositoryJsonFileParsesAndMatchesTheFallback() {
        val candidates = listOf(File("../../presets/network-presets.json"), File("../presets/network-presets.json"))
        val file = candidates.firstOrNull { it.isFile }
        assertNotNull(file, "missing presets/network-presets.json next to the app module: ${candidates.map { it.absolutePath }}")
        val parsed = NetworkPresetsCodec.parse(file!!.readText())
        assertNotNull(parsed)
        parsed!!
        assertEquals(NetworkPresetsCodec.FALLBACK.version, parsed.version)
        assertEquals(NetworkPresetsCodec.FALLBACK.updatedAt, parsed.updatedAt)
        assertEquals(NetworkPresetsCodec.FALLBACK.aetherSni, parsed.aetherSni)
        assertEquals(NetworkPresetsCodec.FALLBACK.decoyDomains, parsed.decoyDomains)
        assertEquals(NetworkPresetsCodec.FALLBACK.cloudflareIpv4Cidrs, parsed.cloudflareIpv4Cidrs)
        assertEquals(NetworkPresetsCodec.FALLBACK.cloudflareIpv6Cidrs, parsed.cloudflareIpv6Cidrs)
        assertEquals(NetworkPresetsCodec.FALLBACK.defaultIpv4, parsed.defaultIpv4)
        assertEquals(NetworkPresetsCodec.FALLBACK.defaultIpv6, parsed.defaultIpv6)
    }

    @Test
    fun aValidDocumentIsParsedWithItsLists() {
        val raw = """
            {
              "version": 2,
              "updated_at": "2027-01-15",
              "aether_sni": ["chatgpt.com", "github.com"],
              "decoy_domains": ["speedtest.net"],
              "cloudflare_ipv4_cidrs": ["104.16.0.0/13", "172.64.0.0/13"],
              "cloudflare_ipv6_cidrs": ["2606:4700::/32"],
              "default_ipv4": "104.16.0.1",
              "default_ipv6": "2606:4700:3030::6815:1001"
            }
        """.trimIndent()
        val parsed = NetworkPresetsCodec.parse(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals(2, parsed.version)
        assertEquals("2027-01-15", parsed.updatedAt)
        assertEquals(listOf("chatgpt.com", "github.com"), parsed.aetherSni)
        assertEquals(listOf("speedtest.net"), parsed.decoyDomains)
        assertEquals(listOf("104.16.0.0/13", "172.64.0.0/13"), parsed.cloudflareIpv4Cidrs)
        assertEquals(listOf("2606:4700::/32"), parsed.cloudflareIpv6Cidrs)
        assertEquals("104.16.0.1", parsed.defaultIpv4)
        assertEquals("2606:4700:3030::6815:1001", parsed.defaultIpv6)
        assertEquals(listOf("chatgpt.com", "github.com"), parsed.domains(NetworkPresetKind.SNI))
        assertEquals(listOf("speedtest.net"), parsed.domains(NetworkPresetKind.DECOY))
        assertFalse(parsed.isFallback)
    }

    @Test
    fun malformedDocumentsAreRejectedAndResolveFallsBackOffline() {
        assertNull(NetworkPresetsCodec.parse(null))
        assertNull(NetworkPresetsCodec.parse(""))
        assertNull(NetworkPresetsCodec.parse("not json"))
        assertNull(NetworkPresetsCodec.parse("[1,2,3]"))
        assertNull(NetworkPresetsCodec.parse("{}"))
        assertNull(NetworkPresetsCodec.parse("""{"version":0,"aether_sni":["chatgpt.com"]}"""))
        assertNull(NetworkPresetsCodec.parse("""{"version":"x","aether_sni":["chatgpt.com"]}"""))
        // No valid domain at all: not usable.
        assertNull(NetworkPresetsCodec.parse("""{"version":1,"aether_sni":["https://bad"],"decoy_domains":[]}"""))
        assertNull(NetworkPresetsCodec.parse("""{"version":1}"""))
        // resolve() returns the offline defaults for anything unusable.
        assertEquals(NetworkPresetsCodec.FALLBACK, NetworkPresetsCodec.resolve(null))
        assertEquals(NetworkPresetsCodec.FALLBACK, NetworkPresetsCodec.resolve("garbage"))
        assertTrue(NetworkPresetsCodec.resolve("garbage").isFallback)
    }

    @Test
    fun invalidEntriesAreDroppedIndividuallyAndDefaultsFallBack() {
        val raw = """
            {
              "version": 1,
              "aether_sni": ["chatgpt.com", "https://bad.example", "nodot", "chatgpt.com", 42],
              "decoy_domains": ["-bad.com", "github.com", "a b.com"],
              "cloudflare_ipv4_cidrs": ["104.16.0.0/13", "999.1.1.0/24", "2606:4700::/32", "not-a-cidr"],
              "cloudflare_ipv6_cidrs": ["104.16.0.0/13", "2606:4700::/32", "2606:4700::/200"],
              "default_ipv4": "999.9.9.9",
              "default_ipv6": "not-ipv6"
            }
        """.trimIndent()
        val parsed = NetworkPresetsCodec.parse(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals(listOf("chatgpt.com"), parsed.aetherSni)
        assertEquals(listOf("github.com"), parsed.decoyDomains)
        // Wrong-family and malformed CIDRs are dropped.
        assertEquals(listOf("104.16.0.0/13"), parsed.cloudflareIpv4Cidrs)
        assertEquals(listOf("2606:4700::/32"), parsed.cloudflareIpv6Cidrs)
        // Invalid defaults fall back to the curated values.
        assertEquals(NetworkPresetsCodec.FALLBACK.defaultIpv4, parsed.defaultIpv4)
        assertEquals(NetworkPresetsCodec.FALLBACK.defaultIpv6, parsed.defaultIpv6)
        // A missing updated_at takes the fallback date.
        assertEquals(NetworkPresetsCodec.FALLBACK.updatedAt, parsed.updatedAt)

        // Missing address lists fall back whole.
        val noLists = NetworkPresetsCodec.parse("""{"version":1,"updated_at":"2027-02-01","aether_sni":["chatgpt.com"]}""")!!
        assertEquals(NetworkPresetsCodec.FALLBACK.cloudflareIpv4Cidrs, noLists.cloudflareIpv4Cidrs)
        assertEquals(NetworkPresetsCodec.FALLBACK.cloudflareIpv6Cidrs, noLists.cloudflareIpv6Cidrs)
        assertTrue(noLists.decoyDomains.isEmpty())
    }

    @Test
    fun aRefreshEitherReplacesThePresetsOrKeepsTheCurrentOnes() {
        val current = NetworkPresetsCodec.parse(
            """{"version":1,"updated_at":"2026-12-29","aether_sni":["chatgpt.com"],"decoy_domains":["chatgpt.com"]}"""
        )!!
        val fetched = """{"version":1,"updated_at":"2027-03-01","aether_sni":["github.com"],"decoy_domains":["github.com"]}"""
        val ok = NetworkPresetsStore.applyFetched(fetched, current)
        assertTrue(ok.ok)
        assertFalse(ok.usedFallback)
        assertEquals(listOf("github.com"), ok.presets.aetherSni)
        assertEquals("2027-03-01", ok.presets.updatedAt)

        val invalid = NetworkPresetsStore.applyFetched("<html>502</html>", current)
        assertFalse(invalid.ok)
        assertEquals(current, invalid.presets)
        assertEquals("invalid", invalid.message)

        val offline = NetworkPresetsStore.applyFetched(null, NetworkPresetsCodec.FALLBACK)
        assertFalse(offline.ok)
        assertTrue(offline.usedFallback)
        assertEquals(NetworkPresetsCodec.FALLBACK, offline.presets)

        assertEquals(
            "https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/network-presets.json",
            NetworkPresetsStore.RAW_URL,
        )
    }
}
