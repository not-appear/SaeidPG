package com.v2ray.ang.handler

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser

/** SaeidPG 2.4.9-Spg6: which list of the shared network presets a picker shows. */
enum class NetworkPresetKind(val key: String) {
    /** Aether MASQUE SNI names. */
    SNI("sni"),

    /** Decoy domains of Cloudflare dialMode Mode 1 (`Decoy222.auto.<domain>`). */
    DECOY("decoy"),
}

/**
 * SaeidPG 2.4.9-Spg6: the shared live network presets (`presets/network-presets.json` on the saeidpg branch):
 * SNI names for Aether, decoy domains for Cloudflare dialMode Mode 1, the curated Cloudflare IPv4/IPv6 CIDR
 * ranges the clean-IP scanner samples, and the default IPv4/IPv6 addresses.
 */
data class NetworkPresets(
    val version: Int,
    val updatedAt: String,
    val aetherSni: List<String>,
    val decoyDomains: List<String>,
    val cloudflareIpv4Cidrs: List<String>,
    val cloudflareIpv6Cidrs: List<String>,
    val defaultIpv4: String,
    val defaultIpv6: String,
) {
    fun domains(kind: NetworkPresetKind): List<String> = when (kind) {
        NetworkPresetKind.SNI -> aetherSni
        NetworkPresetKind.DECOY -> decoyDomains
    }

    val isFallback: Boolean get() = this === NetworkPresetsCodec.FALLBACK ||
        (updatedAt == NetworkPresetsCodec.FALLBACK.updatedAt && version == NetworkPresetsCodec.FALLBACK.version &&
            aetherSni == NetworkPresetsCodec.FALLBACK.aetherSni && decoyDomains == NetworkPresetsCodec.FALLBACK.decoyDomains)
}

/**
 * SaeidPG 2.4.9-Spg6: parsing, validation and offline defaults of the shared network presets.
 *
 * - [parse] accepts only a JSON object with an integer `version >= 1` and at least one valid SNI or decoy
 *   domain; invalid list entries (bad domains, bad CIDRs) are dropped individually; a missing or invalid
 *   address list / default address falls back to [FALLBACK]'s value.
 * - [resolve] returns the parsed presets, or [FALLBACK] when the text is null/malformed — so the picker and the
 *   scanner work offline with the same curated values.
 *
 * Pure JVM, unit-tested in NetworkPresetsStoreTest (which also checks the repository's JSON file equals FALLBACK).
 */
object NetworkPresetsCodec {

    const val SUPPORTED_VERSION = 1
    const val DEFAULT_IPV4 = CloudflareDialModePreset.IPV4_DECOY_SERVER
    const val DEFAULT_IPV6 = CloudflareDialModePreset.DEFAULT_IPV6

    val FALLBACK: NetworkPresets = NetworkPresets(
        version = 1,
        updatedAt = "2026-12-31",
        aetherSni = listOf(
            "chatgpt.com",
            "www.chatgpt.com",
            "chat.openai.com",
            "www.chess.com",
            "speedtest.net",
            "github.com",
            "grok.com",
            // SaeidPG 2.4.9-Spg12: the four names the 01:00 watch suggested, kept here so they work offline too.
            "speed.cloudflare.com",
            "ws.chatgpt.com",
            "tcr9i.chat.openai.com",
            "npmjs.com",
        ),
        decoyDomains = listOf(
            "chatgpt.com",
            "www.chatgpt.com",
            "chat.openai.com",
            "www.chess.com",
            "speedtest.net",
            "github.com",
            "grok.com",
            "speed.cloudflare.com",
            "ws.chatgpt.com",
            "tcr9i.chat.openai.com",
            "npmjs.com",
        ),
        cloudflareIpv4Cidrs = listOf(
            "173.245.48.0/20",
            "103.21.244.0/22",
            "103.22.200.0/22",
            "103.31.4.0/22",
            "141.101.64.0/18",
            "108.162.192.0/18",
            "190.93.240.0/20",
            "188.114.96.0/20",
            "197.234.240.0/22",
            "198.41.128.0/17",
            "162.158.0.0/15",
            "104.16.0.0/13",
            "104.24.0.0/14",
            "172.64.0.0/13",
            "131.0.72.0/22",
        ),
        cloudflareIpv6Cidrs = listOf(
            "2400:cb00::/32",
            "2606:4700::/32",
            "2803:f800::/32",
            "2405:b500::/32",
            "2405:8100::/32",
            "2a06:98c0::/29",
            "2c0f:f248::/32",
        ),
        defaultIpv4 = DEFAULT_IPV4,
        defaultIpv6 = DEFAULT_IPV6,
    )

    /** Parses and validates the presets JSON; null when it is not usable at all (then the caller keeps FALLBACK). */
    fun parse(raw: String?): NetworkPresets? {
        if (raw.isNullOrBlank()) return null
        val root = try {
            JsonParser.parseString(raw)
        } catch (_: Exception) {
            return null
        }
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject
        val version = obj.get("version")?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asInt }.getOrNull()
        } ?: return null
        if (version < SUPPORTED_VERSION) return null
        val updatedAt = obj.get("updated_at")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.trim().orEmpty()

        val sni = domains(obj.get("aether_sni"))
        val decoy = domains(obj.get("decoy_domains"))
        if (sni.isEmpty() && decoy.isEmpty()) return null

        val v4 = cidrs(obj.get("cloudflare_ipv4_cidrs"), IpFamily.V4).ifEmpty { FALLBACK.cloudflareIpv4Cidrs }
        val v6 = cidrs(obj.get("cloudflare_ipv6_cidrs"), IpFamily.V6).ifEmpty { FALLBACK.cloudflareIpv6Cidrs }
        val defaultIpv4 = obj.get("default_ipv4")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.let { CloudflareDialModePreset.normalizeIpv4(it) } ?: DEFAULT_IPV4
        val defaultIpv6 = obj.get("default_ipv6")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.let { CloudflareDialModePreset.normalizeIpv6(it) } ?: DEFAULT_IPV6

        return NetworkPresets(
            version = version,
            updatedAt = updatedAt.ifEmpty { FALLBACK.updatedAt },
            aetherSni = sni,
            decoyDomains = decoy,
            cloudflareIpv4Cidrs = v4,
            cloudflareIpv6Cidrs = v6,
            defaultIpv4 = defaultIpv4,
            defaultIpv6 = defaultIpv6,
        )
    }

    /** Parsed presets, or [FALLBACK] when [raw] is null/malformed (the offline-safe entry point). */
    fun resolve(raw: String?): NetworkPresets = parse(raw) ?: FALLBACK

    private fun domains(element: JsonElement?): List<String> {
        if (element == null || !element.isJsonArray) return emptyList()
        val out = LinkedHashSet<String>()
        element.asJsonArray.forEach { item ->
            if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString) return@forEach
            val domain = CloudflareDialModePreset.normalizeDecoyDomain(item.asString) ?: return@forEach
            out.add(domain)
        }
        return out.toList()
    }

    private fun cidrs(element: JsonElement?, family: IpFamily): List<String> {
        val array: JsonArray = element?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val out = LinkedHashSet<String>()
        array.forEach { item ->
            if (!item.isJsonPrimitive || !item.asJsonPrimitive.isString) return@forEach
            val raw = item.asString.trim()
            val cidr = IpCidr.parse(raw) ?: return@forEach
            if (cidr.family == family) out.add(raw)
        }
        return out.toList()
    }
}
