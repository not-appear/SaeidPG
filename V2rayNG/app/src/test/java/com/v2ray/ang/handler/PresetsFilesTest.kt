package com.v2ray.ang.handler

import com.google.gson.JsonParser
import com.v2ray.ang.core.PsiphonChain
import com.v2ray.ang.enums.AetherFingerprint
import com.v2ray.ang.enums.AetherIpVersion
import com.v2ray.ang.enums.AetherObfuscation
import com.v2ray.ang.enums.AetherOpener
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.AetherPsiphon
import com.v2ray.ang.enums.AetherPsiphonMode
import com.v2ray.ang.enums.AetherPsiphonTactics
import com.v2ray.ang.enums.AetherScanMode
import com.v2ray.ang.enums.AetherTransport
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg8: the four extra live preset files under `presets/` (ir-direct-extra,
 * aether-recipes, probe-endpoints, emergency-presets) are valid JSON with version/updated_at,
 * their recipe values match real AetherOption values, and the emergency preset stays honest
 * (public hints only, no credentials/third-party proxies).
 */
class PresetsFilesTest {

    private fun preset(name: String): File {
        val candidates = listOf(
            File("presets/$name"),
            File("../presets/$name"),
            File("../../presets/$name"),
            File("V2rayNG/../presets/$name"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("missing presets/$name: ${candidates.map { it.absolutePath }}")
    }

    private fun obj(name: String) = JsonParser.parseString(preset(name).readText()).asJsonObject

    @Test
    fun allFivePresetFilesAreValidJsonWithVersionAndUpdatedAt() {
        listOf(
            "network-presets.json",
            "ir-direct-extra.json",
            "aether-recipes.json",
            "probe-endpoints.json",
            "emergency-presets.json",
        ).forEach { name ->
            val root = obj(name)
            assertTrue(root.has("version"), "$name needs version")
            assertTrue(root.has("updated_at"), "$name needs updated_at")
            assertTrue(root.get("version").asInt >= 1)
            assertFalse(root.get("updated_at").asString.isBlank())
        }
    }

    @Test
    fun irDirectExtraHasTheEssentialIranianDomains() {
        val root = obj("ir-direct-extra.json")
        val domains = root.getAsJsonArray("domains").map { it.asString }
        assertTrue(domains.size >= 20)
        assertEquals(domains.size, domains.toSet().size, "no duplicate domains")
        listOf(
            "shaparak.ir", "bmi.ir", "mellat.ir", "melli.ir", "saman.ir", "pasargad.ir",
            "my.gov.ir", "tax.gov.ir", "digikala.com", "snapp.ir", "tapsi.ir", "divar.ir", "aparat.com",
        ).forEach { expected ->
            assertTrue(expected in domains, "ir-direct-extra must contain $expected")
        }
        domains.forEach { domain ->
            assertTrue(DirectExceptions.normalize(domain) == domain,
                "$domain must be a clean normalised direct domain")
        }
    }

    @Test
    fun aetherRecipesMatchRealAetherOptionValues() {
        val root = obj("aether-recipes.json")
        val recipes = root.getAsJsonArray("recipes")
        assertTrue(recipes.size() >= 4)
        val operators = recipes.map { it.asJsonObject.get("operator").asString }.toSet()
        assertTrue(operators.any { it.contains("MCI") })
        assertTrue(operators.any { it.contains("Irancell") })
        assertTrue(operators.any { it.contains("Wi-Fi") || it.contains("Zitel") })
        for (element in recipes) {
            val recipe = element.asJsonObject
            assertTrue(recipe.has("operator") && recipe.has("description") && recipe.has("params"))
            val params = recipe.getAsJsonObject("params")
            val protocol = params.get("protocol").asString
            val transport = params.get("transport").asString
            val opener = params.get("opener").asString
            val obfuscation = params.get("obfuscation").asString
            val scanMode = params.get("scan_mode").asString
            val ipVersion = params.get("ip_version").asString
            val fingerprint = params.get("fingerprint").asString
            val psiphon = params.get("psiphon").asString
            val psiphonMode = params.get("psiphon_mode").asString
            val psiphonTactics = params.get("psiphon_tactics").asString
            assertEquals(protocol, AetherProtocol.fromString(protocol).type)
            assertEquals(transport, AetherTransport.fromString(transport).type)
            assertEquals(opener, AetherOpener.fromString(opener).type)
            assertEquals(obfuscation, AetherObfuscation.fromString(obfuscation).type)
            assertEquals(scanMode, AetherScanMode.fromString(scanMode).type)
            assertEquals(ipVersion, AetherIpVersion.fromString(ipVersion).type)
            assertEquals(fingerprint, AetherFingerprint.fromString(fingerprint).type)
            assertEquals(psiphon, AetherPsiphon.fromString(psiphon).type)
            assertEquals(psiphonMode, AetherPsiphonMode.fromString(psiphonMode).type)
            assertEquals(psiphonTactics, AetherPsiphonTactics.fromString(psiphonTactics).type)
            assertTrue(params.get("psiphon_bundled_list").asBoolean)
        }
        // MCI includes the H3 + STUN + Psiphon recipe and an H2 fallback.
        val mci = recipes.map { it.asJsonObject }.filter { it.get("operator").asString == "IR-MCI" }
        assertTrue(mci.any {
            val p = it.getAsJsonObject("params")
            p.get("protocol").asString == "masque" && p.get("transport").asString == "h3" &&
                p.get("opener").asString == "stun" && p.get("psiphon").asString == "chain"
        })
        assertTrue(mci.any { it.getAsJsonObject("params").get("transport").asString == "h2" })
    }

    @Test
    fun probeEndpointsFileParsesWithTheSilentTunnelWiring() {
        val root = obj("probe-endpoints.json")
        val raw = preset("probe-endpoints.json").readText()
        val parsed = ProbeEndpoints.parse(raw)
        assertTrue(parsed != null && parsed.size >= 2)
        assertTrue("https://cp.cloudflare.com/generate_204" in parsed!!)
        assertTrue(parsed.any { it.contains("gstatic.com") })
        val ai = root.getAsJsonArray("ai_checks").map { it.asString }
        assertTrue(ai.any { it.contains("chatgpt.com") })
        assertTrue(ai.any { it.contains("claude.ai") })
        assertTrue(ai.any { it.contains("gemini.google.com") })
    }

    @Test
    fun emergencyPresetIsHonestAndKeepsTheRecommendedLadderOrder() {
        val root = obj("emergency-presets.json")
        val ladder = root.getAsJsonArray("recommended_ladder").map { it.asJsonObject.get("id").asString }
        assertEquals(listOf("aether_h3_stun", "aether_h2", "psiphon_cdn_fronting", "xray_cf_dialmode"), ladder)
        assertTrue(root.get("notes").asString.isNotBlank())
        val hints = root.getAsJsonObject("cdn_fronting_hints").getAsJsonArray("sni").map { it.asString }
        assertTrue(hints.isNotEmpty())
        // Public DoH bootstrap endpoints only, all HTTPS.
        val doh = root.getAsJsonArray("doh_bootstrap").map { it.asString }
        assertTrue(doh.isNotEmpty())
        doh.forEach { assertTrue(it.startsWith("https://"), "DoH bootstrap must be HTTPS: $it") }
        val text = preset("emergency-presets.json").readText().lowercase()
        // No credentials or proxy URLs hidden in the preset.
        listOf("password", "vmess://", "vless://", "trojan://", "ss://", "token").forEach { forbidden ->
            assertFalse(text.contains(forbidden), "emergency preset must not contain '$forbidden'")
        }
        // The CDN fronting hints overlap what PsiphonChain / network-presets already use.
        assertTrue(hints.any { it in PsiphonChain.CDN_FRONTING_PROTOCOLS || it.contains("chatgpt.com") })
    }
}
