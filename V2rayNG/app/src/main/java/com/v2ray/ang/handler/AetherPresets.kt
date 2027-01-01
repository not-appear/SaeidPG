package com.v2ray.ang.handler

import androidx.annotation.StringRes
import com.v2ray.ang.R
import com.v2ray.ang.enums.AetherIpVersion
import com.v2ray.ang.enums.AetherObfuscation
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.AetherScanMode
import com.v2ray.ang.enums.AetherTransport

/**
 * SaeidPG 2.4.9-Spg12: which ready-made list an Aether editor field offers under its ▾ arrow.
 *
 * Every list is a set of ready-made values for a field Saeid otherwise had to look up and type
 * by hand (the Aether CLI accepts them, see aether's `cli.rs` help). The first pick of every
 * field is always **default** — a blank field — so nothing changes unless a value is picked.
 */
enum class AetherPresetKind {
    /** `--psiphon-cdn-ips`: addresses to try as CDN fronting edges (blank = Psiphon's own list). */
    CDN_IPS,

    /** `--dns`: resolvers used inside the tunnel (blank = 1.1.1.1 and 1.0.0.1). */
    DNS,

    /** `--exit-loc`: DE,SE allows only those; !IR,RU refuses those (blank = any country). */
    EXIT_LOC,

    /** `--peer` / `--wiw-outer` / `--wiw-inner` / `--gool-peer`: an `ip:port` endpoint. */
    ENDPOINT,

    /** `--fragment-size`: fragment chunk size in bytes, `n` or `a-b`. */
    FRAGMENT_SIZE,

    /** `--fragment-delay`: delay between fragments in ms, `n` or `a-b`. */
    FRAGMENT_DELAY,
}

/** One ready-made value: the localized short name shown in the list and the text a pick puts in the field. */
data class AetherPresetChoice(@StringRes val nameRes: Int, val value: String)

/**
 * SaeidPG 2.4.9-Spg14: one experimental "open port" for Aether/WARP. [presetNameRes] is the list label (always marked
 * experimental), [noteRes] the short reason shown in the offline survival pack when there is one.
 */
data class ExperimentalPort(@StringRes val presetNameRes: Int, val port: Int, @StringRes val noteRes: Int? = null)

/**
 * SaeidPG 2.4.9-Spg15: one named ready-made WARP setup, from Patt channel post 294 (as post 300 points to). A pick
 * puts the recipe's fields into the Aether editor in one tap: protocol, transport, endpoint, ECH and SNI, scan
 * mode, obfuscation and IP version. [ipVersion] is null when the recipe leaves the IP version to the user (the
 * WireGuard recipe asks for IPv4 or IPv6). Nothing is applied until the user taps a recipe, and the editor's
 * default stays as it was.
 */
data class WarpRecipe(
    @StringRes val nameRes: Int,
    @StringRes val noteRes: Int,
    val protocol: AetherProtocol,
    val transport: AetherTransport?,
    val address: String?,
    val port: Int?,
    val ech: Boolean,
    val masqueSni: String?,
    val scanMode: AetherScanMode,
    val obfuscation: AetherObfuscation,
    val ipVersion: AetherIpVersion?,
)

/**
 * The curated values behind [AetherPresetKind], bundled in the app so they work offline and when GitHub is
 * blocked. Pure JVM (only string-resource ids), unit-tested in AetherPresetsTest: every value must parse as
 * the format its Aether option takes.
 *
 * - CDN edges are Cloudflare anycast addresses inside the Cloudflare ranges of
 *   `presets/network-presets.json`; the first three answered chatgpt.com over TLS on 443 when curated.
 * - Endpoints are the WARP names aether's own help names as the MASQUE HTTP/3 gateways
 *   (162.159.198.2, 162.159.199.1, 162.159.198.1, 162.159.199.2) and the classic WireGuard peers.
 */
object AetherPresets {

    /**
     * The WARP anycast address the experimental port presets point at (the same gateway as `162.159.198.1:443`).
     * SaeidPG 2.4.9-Spg14: unusual ports that stayed open on some Iranian carriers during the December 2026 UDP
     * disruption — experimental test values only; the default stays blank (Auto / Off).
     */
    const val EXPERIMENTAL_ENDPOINT_HOST = "162.159.198.1"

    val EXPERIMENTAL_PORTS: List<ExperimentalPort> = listOf(
        ExperimentalPort(R.string.aether_preset_endpoint_exp_27015, 27015, R.string.aether_preset_port_27015_note),
        ExperimentalPort(R.string.aether_preset_endpoint_exp_27000, 27000, R.string.aether_preset_port_27000_note),
        ExperimentalPort(R.string.aether_preset_endpoint_exp_8443, 8443),
        ExperimentalPort(R.string.aether_preset_endpoint_exp_2096, 2096),
        ExperimentalPort(R.string.aether_preset_endpoint_exp_53, 53),
        ExperimentalPort(R.string.aether_preset_endpoint_exp_123, 123),
    )

    /** The `ip:port` value of an experimental port preset. */
    fun experimentalEndpointValue(port: Int): String = "$EXPERIMENTAL_ENDPOINT_HOST:$port"

    /**
     * SaeidPG 2.4.9-Spg15: the three named WARP presets of Patt channel post 294, next to the six experimental ports
     * of Spg14. The default of every editor field stays blank / Auto / Off — these are only offered picks.
     *  - `WARP MASQUE h3 (ECH, IPv4) · 162.159.199.1:443`: MASQUE over HTTP/3, ECH on, SNI chatgpt.com, Balanced,
     *    obfuscation Automatic, IPv4.
     *  - `WARP MASQUE h3 #2 (ECH, IPv4) · 162.159.199.2:443`: the same on the second MASQUE gateway.
     *  - `WARP WireGuard (Ironclad) · IPv4 / IPv6`: WireGuard, scan mode Ironclad, obfuscation Automatic, and the user
     *    picks IPv4 or IPv6 as the IP version.
     */
    val WARP_RECIPES: List<WarpRecipe> = listOf(
        WarpRecipe(
            nameRes = R.string.aether_preset_warp_masque_h3_1,
            noteRes = R.string.aether_preset_warp_masque_note,
            protocol = AetherProtocol.MASQUE,
            transport = AetherTransport.HTTP3,
            address = "162.159.199.1",
            port = 443,
            ech = true,
            masqueSni = "chatgpt.com",
            scanMode = AetherScanMode.BALANCED,
            obfuscation = AetherObfuscation.AUTO,
            ipVersion = AetherIpVersion.V4,
        ),
        WarpRecipe(
            nameRes = R.string.aether_preset_warp_masque_h3_2,
            noteRes = R.string.aether_preset_warp_masque_note,
            protocol = AetherProtocol.MASQUE,
            transport = AetherTransport.HTTP3,
            address = "162.159.199.2",
            port = 443,
            ech = true,
            masqueSni = "chatgpt.com",
            scanMode = AetherScanMode.BALANCED,
            obfuscation = AetherObfuscation.AUTO,
            ipVersion = AetherIpVersion.V4,
        ),
        WarpRecipe(
            nameRes = R.string.aether_preset_warp_wireguard_ironclad,
            noteRes = R.string.aether_preset_warp_wireguard_note,
            protocol = AetherProtocol.WIREGUARD,
            transport = null,
            address = null,
            port = null,
            ech = false,
            masqueSni = null,
            scanMode = AetherScanMode.IRONCLAD,
            obfuscation = AetherObfuscation.AUTO,
            ipVersion = null,
        ),
    )

    fun choices(kind: AetherPresetKind): List<AetherPresetChoice> = when (kind) {
        AetherPresetKind.CDN_IPS -> listOf(
            AetherPresetChoice(R.string.aether_preset_cdn_cloudflare_188, "188.114.99.0"),
            AetherPresetChoice(R.string.aether_preset_cdn_cloudflare_104, "104.16.0.1"),
            AetherPresetChoice(R.string.aether_preset_cdn_cloudflare_162, "162.159.0.1"),
            AetherPresetChoice(R.string.aether_preset_cdn_cloudflare_mix, "188.114.99.0,104.16.0.1,162.159.0.1"),
        )

        AetherPresetKind.DNS -> listOf(
            AetherPresetChoice(R.string.aether_preset_dns_cloudflare, "1.1.1.1,1.0.0.1"),
            AetherPresetChoice(R.string.aether_preset_dns_google, "8.8.8.8,8.8.4.4"),
            AetherPresetChoice(R.string.aether_preset_dns_quad9, "9.9.9.9,149.112.112.112"),
            AetherPresetChoice(R.string.aether_preset_dns_adguard, "94.140.14.14,94.140.15.15"),
            AetherPresetChoice(R.string.aether_preset_dns_opendns, "208.67.222.222,208.67.220.220"),
        )

        AetherPresetKind.EXIT_LOC -> listOf(
            AetherPresetChoice(R.string.aether_preset_exit_de_se, "DE,SE"),
            AetherPresetChoice(R.string.aether_preset_exit_nl_de, "NL,DE"),
            AetherPresetChoice(R.string.aether_preset_exit_us, "US"),
            AetherPresetChoice(R.string.aether_preset_exit_not_ir_ru, "!IR,RU"),
            AetherPresetChoice(R.string.aether_preset_exit_not_ir, "!IR"),
        )

        AetherPresetKind.ENDPOINT -> listOf(
            AetherPresetChoice(R.string.aether_preset_endpoint_masque_198_2_443, "162.159.198.2:443"),
            AetherPresetChoice(R.string.aether_preset_endpoint_masque_199_1_443, "162.159.199.1:443"),
            AetherPresetChoice(R.string.aether_preset_endpoint_masque_198_1_443, "162.159.198.1:443"),
            AetherPresetChoice(R.string.aether_preset_endpoint_masque_199_2_443, "162.159.199.2:443"),
            AetherPresetChoice(R.string.aether_preset_endpoint_masque_198_2_8443, "162.159.198.2:8443"),
            AetherPresetChoice(R.string.aether_preset_endpoint_wg_192_1_2408, "162.159.192.1:2408"),
            AetherPresetChoice(R.string.aether_preset_endpoint_wg_193_10_2408, "162.159.193.10:2408"),
            // SaeidPG 2.4.9-Spg14: experimental open-port WARP endpoints, appended after the standard ones so the
            // first pick stays default (blank / Auto / Off) and no existing config changes by itself.
        ) + EXPERIMENTAL_PORTS.map { port ->
            AetherPresetChoice(port.presetNameRes, experimentalEndpointValue(port.port))
        }

        AetherPresetKind.FRAGMENT_SIZE -> listOf(
            AetherPresetChoice(R.string.aether_preset_frag_size_default, "8-16"),
            AetherPresetChoice(R.string.aether_preset_frag_size_tiny, "1-3"),
            AetherPresetChoice(R.string.aether_preset_frag_size_medium, "20-40"),
            AetherPresetChoice(R.string.aether_preset_frag_size_large, "64-100"),
        )

        AetherPresetKind.FRAGMENT_DELAY -> listOf(
            AetherPresetChoice(R.string.aether_preset_frag_delay_default, "2-10"),
            AetherPresetChoice(R.string.aether_preset_frag_delay_fast, "1-3"),
            AetherPresetChoice(R.string.aether_preset_frag_delay_slow, "10-30"),
        )
    }

    /** The texts the picks put in the field, in list order (the same order [choices] names them). */
    fun values(kind: AetherPresetKind): List<String> = choices(kind).map { it.value }

    /** Whether [value] is a valid comma/space separated list of IPv4 addresses (CDN fronting IPs). */
    fun isValidIpv4List(value: String): Boolean {
        val tokens = value.split(',', ' ', ';', '\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all(::isIpv4)
    }

    /** Whether [value] is a valid comma/space separated list of resolver IPs or `ip:port` (DNS inside the tunnel). */
    fun isValidResolverList(value: String): Boolean {
        val tokens = value.split(',', ' ', ';', '\t', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        return tokens.isNotEmpty() && tokens.all { token ->
            val host = token.substringBeforeLast(':', token)
            val port = if (':' in token) token.substringAfterLast(':').toIntOrNull() else 53
            port != null && port in 1..65535 && (isIpv4(host) || isIpv6Literal(host))
        }
    }

    /** Whether [value] is a valid `--exit-loc` spec: comma-separated two-letter codes, an optional leading `!`. */
    fun isValidExitLocSpec(value: String): Boolean {
        val text = value.trim()
        if (text.isEmpty()) return false
        val body = text.removePrefix("!")
        val codes = body.split(',').map { it.trim() }
        return codes.isNotEmpty() && codes.all { it.length == 2 && it.all { ch -> ch in 'A'..'Z' || ch in 'a'..'z' } }
    }

    private fun isIpv4(text: String): Boolean {
        val parts = text.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.length in 1..3 && part.all { it.isDigit() } && part.toInt() in 0..255 &&
                (part.length == 1 || part.first() != '0')
        }
    }

    private fun isIpv6Literal(text: String): Boolean = ':' in text &&
        text.all { it.isLetterOrDigit() || it == ':' || it == '.' } && text.count { it == ':' } >= 2
}
