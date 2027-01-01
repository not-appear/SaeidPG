package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg14: the offline survival cache — the bundled assets match the repository presets, the emergency
 * SNI list matches the 11 domains of network-presets.json, the experimental ports are the six agreed values, and the
 * official Unbar addresses are the two public ones (no private link or credential anywhere in the bundled files).
 */
class OfflineSurvivalCacheTest {

    private fun file(vararg candidates: String): File {
        val found = candidates.map(::File).firstOrNull { it.isFile }
        assertNotNull(found, "missing file: ${candidates.toList()}")
        return found!!
    }

    private fun repoNames() = listOf("network-presets.json", "emergency-presets.json")

    private fun repoPreset(name: String): File = file(
        "../../presets/$name",
        "../presets/$name",
        "presets/$name"
    )

    private fun bundledAsset(name: String): File = file(
        "src/main/assets/presets/$name",
        "app/src/main/assets/presets/$name"
    )

    @Test
    fun emergencyFallbackMatchesTheRepositoryFile() {
        val parsed = EmergencyPresetsCodec.parse(repoPreset("emergency-presets.json").readText())
        assertNotNull(parsed)
        parsed!!
        val fallback = EmergencyPresetsCodec.FALLBACK
        assertEquals(fallback.version, parsed.version)
        assertEquals(fallback.updatedAt, parsed.updatedAt)
        assertEquals(fallback.ladder, parsed.ladder)
        assertEquals(fallback.sni, parsed.sni)
        assertEquals(fallback.dohBootstrap, parsed.dohBootstrap)
        assertEquals(fallback.experimentalPorts, parsed.experimentalPorts)
        assertEquals(fallback.dnsTunnels, parsed.dnsTunnels, "the DNS-tunnel list stays in sync with the code fallback")
        assertEquals(11, parsed.sni.size)
        assertEquals(
            listOf(27015, 27000, 8443, 2096, 53, 123),
            parsed.experimentalPorts
        )

        // SaeidPG 2.4.9-Spg15: the DNS-tunnel section for a full blackout, with the corrected Unbar wording.
        val tunnels = parsed.dnsTunnels
        assertEquals(
            listOf("unbar", "whitedns", "thefeed", "masterdnsvpn", "gooserelayvpn", "slipnet", "psiphon"),
            tunnels.map { it.id }
        )
        val unbar = tunnels.first { it.id == "unbar" }
        assertEquals("https://github.com/viahamed/unbar/releases/tag/v1.1.2", unbar.url)
        assertTrue(unbar.name.contains("1.1.2"), "the Android 1.1.2 release is named")
        assertTrue(unbar.detail.contains("Soar"), "the Soar core is named")
        assertTrue(unbar.detail.contains("1.1.1"), "the 1.1.1 update-button crash is warned about")
        assertTrue(unbar.detail.contains("not in SaeidPG / Xray") || unbar.detail.contains("نه در SaeidPG / Xray"))
        val whitedns = tunnels.first { it.id == "whitedns" }
        assertTrue(whitedns.detail.contains("2441"))
        assertTrue(whitedns.detail.contains("2444"))
        assertTrue(whitedns.detail.contains("soar://"))
        assertTrue(whitedns.detail.contains("cottendns://"))
        val thefeed = tunnels.first { it.id == "thefeed" }
        assertTrue(thefeed.url == "https://github.com/sartoopjj/thefeed")
        assertTrue(thefeed.detail.contains("کانفیگ پیش‌فرض"))
        assertTrue(thefeed.detail.contains("ریزالور"))
        assertEquals("https://github.com/masterking32/MasterDnsVPN", tunnels.first { it.id == "masterdnsvpn" }.url)
        assertEquals(
            "https://github.com/Hidden-Node/GooseRelayVPN-AndroidClient",
            tunnels.first { it.id == "gooserelayvpn" }.url
        )
        assertTrue(tunnels.first { it.id == "psiphon" }.detail.contains("Upstream Proxy"))
    }

    @Test
    fun emergencySniListMatchesTheElevenDomainsOfNetworkPresets() {
        val emergency = EmergencyPresetsCodec.parse(repoPreset("emergency-presets.json").readText())!!
        val network = NetworkPresetsCodec.parse(repoPreset("network-presets.json").readText())!!
        assertEquals(11, network.aetherSni.size)
        assertEquals(network.aetherSni, emergency.sni)
        assertEquals(emergency.sni, emergency.sni.toSet().toList(), "no duplicate SNI")
    }

    @Test
    fun bundledAssetsAreByteIdenticalToTheRepositoryPresets() {
        repoNames().forEach { name ->
            assertEquals(
                repoPreset(name).readText(),
                bundledAsset(name).readText(),
                "assets/presets/$name must stay in sync with presets/$name"
            )
        }
        // Parsing the bundled copies gives usable content with no network at all.
        assertNotNull(EmergencyPresetsCodec.parse(bundledAsset("emergency-presets.json").readText()))
        assertNotNull(NetworkPresetsCodec.parse(bundledAsset("network-presets.json").readText()))
    }

    @Test
    fun bundledAssetsHoldNoCredentialOrPrivateSubscription() {
        val emergencyText = bundledAsset("emergency-presets.json").readText()
        val networkText = bundledAsset("network-presets.json").readText()
        listOf(emergencyText, networkText).forEach { text ->
            val lower = text.lowercase()
            listOf("password", "vmess://", "vless://", "trojan://", "ss://", "hy2://", "token", "secret").forEach { forbidden ->
                assertFalse(lower.contains(forbidden), "bundled presets must not contain '$forbidden'")
            }
        }
        // The Unbar addresses are the two official public ones and live in code, not in the presets.
        assertEquals(
            listOf("https://sub.dnsly.cc/unbar", "https://sub.btb.onl/unbar"),
            OfflineSurvivalCache.UNBAR_SUBSCRIPTIONS
        )
        OfflineSurvivalCache.UNBAR_SUBSCRIPTIONS.forEach { url ->
            assertTrue(url.startsWith("https://"))
            assertFalse(emergencyText.contains(url))
        }
    }

    @Test
    fun malformedEmergencyDocumentsFallBackToTheBundledCopy() {
        assertNull(EmergencyPresetsCodec.parse(null))
        assertNull(EmergencyPresetsCodec.parse(""))
        assertNull(EmergencyPresetsCodec.parse("not json"))
        assertNull(EmergencyPresetsCodec.parse("[1,2,3]"))
        assertNull(EmergencyPresetsCodec.parse("{}"))
        assertNull(EmergencyPresetsCodec.parse("""{"version":0,"cdn_fronting_hints":{"sni":["chatgpt.com"]}}"""))
        assertNull(EmergencyPresetsCodec.parse("""{"version":"x","cdn_fronting_hints":{"sni":["chatgpt.com"]}}"""))
        assertNull(EmergencyPresetsCodec.parse("""{"version":1,"cdn_fronting_hints":{"sni":["https://bad"]}}"""))
        assertEquals(EmergencyPresetsCodec.FALLBACK, EmergencyPresetsCodec.resolve("garbage"))
    }

    @Test
    fun invalidEntriesAreDroppedIndividuallyAndMissingListsFallBack() {
        val raw = """
            {
              "version": 2,
              "updated_at": "2027-02-01",
              "recommended_ladder": [
                {"id": "aether_h3_stun", "label": "Aether H3 + STUN", "description": "ok"},
                {"id": "", "label": "bad"},
                {"id": "aether_h3_stun", "label": "duplicate"}
              ],
              "cdn_fronting_hints": {"sni": ["chatgpt.com", "https://bad", "github.com", "chatgpt.com"]},
              "doh_bootstrap": ["https://cloudflare-dns.com/dns-query", "http://not-https.example"],
              "experimental_warp_ports": {"ports": [27015, 0, 70000, "x", 8443, 27015]}
            }
        """.trimIndent()
        val parsed = EmergencyPresetsCodec.parse(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals(2, parsed.version)
        assertEquals("2027-02-01", parsed.updatedAt)
        assertEquals(listOf("aether_h3_stun"), parsed.ladder.map { it.id })
        assertEquals(listOf("chatgpt.com", "github.com"), parsed.sni)
        assertEquals(listOf("https://cloudflare-dns.com/dns-query"), parsed.dohBootstrap)
        assertEquals(listOf(27015, 8443), parsed.experimentalPorts)

        val noLists = EmergencyPresetsCodec.parse(
            """{"version":1,"updated_at":"2027-02-02","cdn_fronting_hints":{"sni":["chatgpt.com"]}}"""
        )!!
        assertEquals(EmergencyPresetsCodec.FALLBACK.dohBootstrap, noLists.dohBootstrap)
        assertEquals(EmergencyPresetsCodec.FALLBACK.experimentalPorts, noLists.experimentalPorts)
        assertEquals(EmergencyPresetsCodec.FALLBACK.dnsTunnels, noLists.dnsTunnels)
        assertTrue(noLists.ladder.isEmpty())
    }

    @Test
    fun dnsTunnelEntriesAreParsedSafelyAndMalformedRowsAreDropped() {
        val raw = """
            {
              "version": 1,
              "updated_at": "2027-01-02",
              "cdn_fronting_hints": {"sni": ["chatgpt.com"]},
              "dns_tunnels": {
                "items": [
                  {"id": "a", "name": "App A", "detail": "ok", "url": "https://example.org/a"},
                  {"id": "a", "name": "dup", "url": "https://example.org/dup"},
                  {"id": "", "name": "no id"},
                  {"id": "b"},
                  {"id": "c", "name": "App C", "url": "http://insecure.example/c"},
                  {"id": "d", "name": "App D", "url": "javascript:alert(1)"},
                  42
                ]
              }
            }
        """.trimIndent()
        val parsed = EmergencyPresetsCodec.parse(raw)!!
        assertEquals(listOf("a", "c", "d"), parsed.dnsTunnels.map { it.id })
        assertEquals("https://example.org/a", parsed.dnsTunnels.first().url)
        assertEquals("", parsed.dnsTunnels.first { it.id == "c" }.url, "non-https links are dropped")
        assertEquals("", parsed.dnsTunnels.first { it.id == "d" }.url)
        // A direct array is accepted as well.
        val arrayForm = EmergencyPresetsCodec.parse(
            """{"version":1,"cdn_fronting_hints":{"sni":["chatgpt.com"]},"dns_tunnels":[{"id":"x","name":"X"}]}"""
        )!!
        assertEquals(listOf("x"), arrayForm.dnsTunnels.map { it.id })
        val snapshot = OfflineSurvivalCache.snapshot(context = null)
        assertEquals(EmergencyPresetsCodec.FALLBACK.dnsTunnels, snapshot.dnsTunnels)
    }

    @Test
    fun aRefreshEitherReplacesTheEmergencyPresetsOrKeepsTheCurrent() {
        val current = EmergencyPresetsCodec.parse(
            """{"version":1,"updated_at":"2026-12-29","cdn_fronting_hints":{"sni":["chatgpt.com"]}}"""
        )!!
        val fetched = """{"version":1,"updated_at":"2027-03-01","cdn_fronting_hints":{"sni":["github.com"]}}"""
        val ok = OfflineSurvivalCache.applyEmergencyFetched(fetched, current)
        assertTrue(ok.ok)
        assertEquals(listOf("github.com"), ok.presets.sni)
        assertEquals("2027-03-01", ok.presets.updatedAt)

        val invalid = OfflineSurvivalCache.applyEmergencyFetched("<html>502</html>", current)
        assertFalse(invalid.ok)
        assertEquals(current, invalid.presets)
        assertEquals("invalid", invalid.message)
        assertEquals(
            "https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/emergency-presets.json",
            OfflineSurvivalCache.EMERGENCY_RAW_URL
        )
    }

    @Test
    fun snapshotWithoutAndroidStorageFallsBackToTheBundledCodeDefaults() {
        // A null context and an uninitialised MMKV (plain JVM) still produce a usable snapshot offline.
        val snapshot = OfflineSurvivalCache.snapshot(context = null)
        assertEquals(EmergencyPresetsCodec.FALLBACK, snapshot.emergency)
        assertEquals(NetworkPresetsCodec.FALLBACK.aetherSni, snapshot.sni)
        assertEquals(listOf(27015, 27000, 8443, 2096, 53, 123), snapshot.experimentalPorts)
        assertEquals(OfflineSurvivalCache.UNBAR_SUBSCRIPTIONS, snapshot.unbarSubscriptions)
        assertFalse(snapshot.emergencyOnline)
        assertFalse(snapshot.networkOnline)

        // SaeidPG 2.4.9-Spg15: the Unbar links are labelled Unbar-app-only (not SaeidPG / Xray) in both languages.
        val root = File(".").absoluteFile
        val stringsCandidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml"),
            File("V2rayNG/app/src/main/res/values/strings.xml")
        )
        val stringsDir = stringsCandidates.first { it.isFile }.parentFile!!.parentFile!!
        val en = File(stringsDir, "values/strings.xml").readText()
        val fa = File(stringsDir, "values-fa/strings.xml").readText()
        assertTrue(en.contains("for the Unbar app only (not SaeidPG / Xray)"))
        assertTrue(fa.contains("مخصوص اپلیکیشن Unbar (نه SaeidPG / Xray)"))
        assertTrue(en.contains("Unbar\\'s own JSON (zone / pubkey / resolverMode)"))
        assertTrue(fa.contains("zone / pubkey / resolverMode"))
        assertTrue(en.contains("DNS tunnels for a full international blackout"))
        assertTrue(fa.contains("تونل‌های DNS برای روز قطعی بین‌الملل"))
        assertNotNull(root)
    }

    @Test
    fun experimentalPortPresetsAreLabelledAndFollowTheStandardEndpoints() {
        val values = AetherPresets.values(AetherPresetKind.ENDPOINT)
        assertEquals(listOf(27015, 27000, 8443, 2096, 53, 123), AetherPresets.EXPERIMENTAL_PORTS.map { it.port })
        assertEquals(6, AetherPresets.EXPERIMENTAL_PORTS.size)
        assertEquals("162.159.198.1", AetherPresets.EXPERIMENTAL_ENDPOINT_HOST)
        AetherPresets.EXPERIMENTAL_PORTS.forEach { port ->
            val value = AetherPresets.experimentalEndpointValue(port.port)
            assertTrue(value in values, "$value must be offered")
            assertEquals("162.159.198.1:${port.port}", value)
            assertTrue(values.indexOf(value) > 6, "experimental picks come after the 7 standard ones")
            assertNotNull(com.v2ray.ang.dto.AetherEndpoint.parse(value))
            assertTrue(port.presetNameRes != 0)
        }
        // Distinct preset names for all six.
        assertEquals(6, AetherPresets.EXPERIMENTAL_PORTS.map { it.presetNameRes }.toSet().size)
    }
}
