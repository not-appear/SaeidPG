package com.v2ray.ang.handler

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.CfDialModeSnapshot
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.enums.NetworkType
import com.v2ray.ang.fmt.CustomConfigImport
import com.v2ray.ang.fmt.CustomImportResult
import java.util.Locale

/**
 * SaeidPG 2.4.9-Spg11: maps one `ProfileItem` row of SaeidP's `guiNDB.db` to the phone's [ProfileItem].
 *
 * Column names and JSON keys are SaeidP's own (verified from `not-appear/SaeidP`'s ServiceLib models):
 * the [ProfileItem] columns, `ProtoExtra`/`TransportExtra`/`MuxExtra` JSON blobs and the legacy
 * obsolete columns as fallbacks. Supported types: VLESS, VMess, Trojan, Shadowsocks, Hysteria2,
 * WireGuard, SOCKS, HTTP, MASQUE, Custom (as an Xray JSON configuration) and Aether. Any other type
 * (TUIC, AnyTLS, Naive, Outbound, PolicyGroup, ProxyChain) or a row missing what the phone needs is
 * skipped and counted, never guessed.
 */
object SaeidPProfileMapper {

    sealed interface Outcome {
        data class Mapped(val kind: String, val profile: ProfileItem, val rawConfig: String?) : Outcome
        data class Skipped(val kind: String, val reason: String) : Outcome
    }

    // SaeidP's ServiceLib/Enums/EConfigType.cs (values differ from the phone's enum!)
    private const val T_VMESS = 1
    private const val T_CUSTOM = 2
    private const val T_SHADOWSOCKS = 3
    private const val T_SOCKS = 4
    private const val T_VLESS = 5
    private const val T_TROJAN = 6
    private const val T_HYSTERIA2 = 7
    private const val T_TUIC = 8
    private const val T_WIREGUARD = 9
    private const val T_HTTP = 10
    private const val T_ANYTLS = 11
    private const val T_NAIVE = 12
    private const val T_OUTBOUND = 13
    private const val T_MASQUE = 14
    private const val T_POLICYGROUP = 101
    private const val T_PROXYCHAIN = 102
    private const val T_AETHER = 500

    private val XRAY_CUSTOM_CORES = setOf(0, 1, 2, 4) // v2fly, Xray, v2fly_v5

    fun kindName(type: Int): String = when (type) {
        T_VMESS -> "VMess"
        T_CUSTOM -> "Custom"
        T_SHADOWSOCKS -> "Shadowsocks"
        T_SOCKS -> "SOCKS"
        T_VLESS -> "VLESS"
        T_TROJAN -> "Trojan"
        T_HYSTERIA2 -> "Hysteria2"
        T_TUIC -> "TUIC"
        T_WIREGUARD -> "WireGuard"
        T_HTTP -> "HTTP"
        T_ANYTLS -> "AnyTLS"
        T_NAIVE -> "Naive"
        T_OUTBOUND -> "Outbound"
        T_MASQUE -> "MASQUE"
        T_POLICYGROUP -> "PolicyGroup"
        T_PROXYCHAIN -> "ProxyChain"
        T_AETHER -> "Aether"
        else -> "Unknown($type)"
    }

    fun map(row: SaeidPRow, customFile: (String) -> String?): Outcome {
        val type = row.int("ConfigType") ?: return Outcome.Skipped("Unknown", "missing config type")
        val kind = kindName(type)
        return when (type) {
            T_VLESS -> mapVless(row, kind)
            T_VMESS -> mapVmess(row, kind)
            T_TROJAN -> mapTrojan(row, kind)
            T_SHADOWSOCKS -> mapShadowsocks(row, kind)
            T_SOCKS, T_HTTP -> mapSocksOrHttp(row, kind, type == T_HTTP)
            T_HYSTERIA2 -> mapHysteria2(row, kind)
            T_WIREGUARD -> mapWireguard(row, kind)
            T_MASQUE -> mapMasque(row, kind)
            T_CUSTOM -> mapCustom(row, kind, customFile)
            T_AETHER -> mapAether(row, kind)
            else -> Outcome.Skipped(kind, "unsupported profile type")
        }
    }

    private fun mapVless(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val password = row.string("Password")?.takeIf { it.isNotEmpty() }
            ?: return Outcome.Skipped(kind, "missing password")
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            this.password = password
            method = proto.str("vlessencryption") ?: "none"
            flow = proto.str("flow") ?: row.trimmed("Flow")
        }
        applyLinkFields(profile, row, proto, transport)
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapVmess(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val password = row.string("Password")?.takeIf { it.isNotEmpty() }
            ?: return Outcome.Skipped(kind, "missing password")
        val profile = ProfileItem.create(EConfigType.VMESS).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            this.password = password
            method = proto.str("vmesssecurity") ?: AppConfig.DEFAULT_SECURITY
            flow = proto.str("flow") ?: row.trimmed("Flow")
        }
        applyLinkFields(profile, row, proto, transport)
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapTrojan(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val password = row.string("Password")?.takeIf { it.isNotEmpty() }
            ?: return Outcome.Skipped(kind, "missing password")
        val profile = ProfileItem.create(EConfigType.TROJAN).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            this.password = password
            flow = proto.str("flow") ?: row.trimmed("Flow")
        }
        applyLinkFields(profile, row, proto, transport)
        if (profile.security.isNullOrBlank()) profile.security = AppConfig.TLS
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapShadowsocks(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val password = row.string("Password")?.takeIf { it.isNotEmpty() }
            ?: return Outcome.Skipped(kind, "missing password")
        val method = proto.str("ssmethod") ?: row.trimmed("Security")
            ?: return Outcome.Skipped(kind, "missing method")
        val profile = ProfileItem.create(EConfigType.SHADOWSOCKS).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            this.password = password
            this.method = method
            network = mappedNetwork(row.trimmed("Network"))
        }
        applyTransportFields(profile, transport)
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapSocksOrHttp(row: SaeidPRow, kind: String, http: Boolean): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val profile = ProfileItem.create(if (http) EConfigType.HTTP else EConfigType.SOCKS).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            username = row.string("Username")?.takeIf { it.isNotEmpty() }
            password = row.string("Password")?.takeIf { it.isNotEmpty() }
            network = NetworkType.TCP.type
        }
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapHysteria2(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        if (!proto.str("hy2realmurl").isNullOrBlank()) return Outcome.Skipped(kind, "realm link is not supported")
        val salamander = proto.str("salamanderpass")
        val geckoMin = proto.str("geckominpacketsize")
        val geckoMax = proto.str("geckomaxpacketsize")
        val profile = ProfileItem.create(EConfigType.HYSTERIA2).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            password = row.string("Password")?.takeIf { it.isNotEmpty() }
            security = AppConfig.TLS
            network = NetworkType.HYSTERIA.type
            sni = row.trimmed("Sni")
            alpn = row.trimmed("Alpn")
            insecure = row.trimmed("AllowInsecure")?.equals("true", ignoreCase = true) == true
            if (!salamander.isNullOrBlank()) {
                val gecko = !geckoMin.isNullOrBlank() || !geckoMax.isNullOrBlank()
                obfs = if (gecko) "gecko" else "salamander"
                obfsPassword = salamander
                if (gecko) {
                    minPacketSize = geckoMin ?: "512"
                    maxPacketSize = geckoMax ?: "1200"
                }
            }
            portHopping = proto.str("ports")
            portHoppingInterval = proto.str("hopinterval")
            bandwidthUp = proto.int("upmbps")?.takeIf { it > 0 }?.let { "${it}mbps" }
            bandwidthDown = proto.int("downmbps")?.takeIf { it > 0 }?.let { "${it}mbps" }
            pinnedCA256 = row.trimmed("CertSha")
            echConfigList = row.trimmed("EchConfigList") ?: proto.str("echconfiglist")
            echOutbound = row.trimmed("EchOutbound")
            verifyPeerCertByName = row.trimmed("VerifyPeerCertByName")
        }
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapWireguard(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val privateKey = row.string("Password")?.takeIf { it.isNotEmpty() }
            ?: return Outcome.Skipped(kind, "missing private key")
        val publicKey = proto.str("wgpublickey") ?: return Outcome.Skipped(kind, "missing public key")
        val profile = ProfileItem.create(EConfigType.WIREGUARD).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            secretKey = privateKey
            this.publicKey = publicKey
            preSharedKey = proto.str("wgpresharedkey")
            localAddress = proto.str("wginterfaceaddress")
            reserved = proto.str("wgreserved") ?: "0,0,0"
            mtu = proto.int("wgmtu")?.takeIf { it > 0 }
            remoteDNS = proto.str("wgdns")
        }
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapMasque(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        if (!hasServerAndPort(row)) return Outcome.Skipped(kind, "missing server or port")
        val alpnValue = row.trimmed("Alpn")?.lowercase(Locale.ROOT)?.takeIf { it == "h2" } ?: "h3"
        val profile = ProfileItem.create(EConfigType.MASQUE).apply {
            remarks = row.string("Remarks").orEmpty()
            server = row.trimmed("Address")
            serverPort = row.int("Port").toString()
            secretKey = proto.str("warpprivatekey") ?: row.string("Password")?.takeIf { it.isNotEmpty() }
            publicKey = proto.str("warppublickey")
            localAddress = proto.str("warpaddress")
            path = proto.str("masquepath") ?: transport.str("path")
            host = transport.str("host")
            headers = headersToJson(proto.str("masqueheaders"))
            sni = row.trimmed("Sni")
            security = AppConfig.TLS
            network = NetworkType.MASQUE.type
            insecure = false
            alpn = alpnValue
        }
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun mapCustom(row: SaeidPRow, kind: String, customFile: (String) -> String?): Outcome {
        val coreType = row.int("CoreType")
        if (coreType != null && coreType !in XRAY_CUSTOM_CORES) {
            return Outcome.Skipped(kind, "custom config runs on another core")
        }
        val address = row.string("Address")?.takeIf { it.isNotBlank() }
            ?: return Outcome.Skipped(kind, "missing config file")
        val raw = customFile(address) ?: return Outcome.Skipped(kind, "config file not found")
        val parsed = when (val result = CustomConfigImport.parseFullConfig(raw)) {
            is CustomImportResult.Success -> result.profiles.firstOrNull()
                ?: return Outcome.Skipped(kind, "empty config")
            is CustomImportResult.Failure -> return Outcome.Skipped(kind, "not an Xray configuration")
        }
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val profile = ProfileItem.create(EConfigType.CUSTOM).apply {
            remarks = row.trimmed("Remarks") ?: parsed.profile.remarks
            server = parsed.profile.server
            serverPort = parsed.profile.serverPort
        }
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, parsed.rawConfig)
    }

    private fun mapAether(row: SaeidPRow, kind: String): Outcome {
        val proto = parseJsonObjectMap(row.string("ProtoExtra"))
        val transport = parseJsonObjectMap(row.string("TransportExtra"))
        val protocol = proto.str("aetherprotocol")
        val twoHops = protocol == "gool" || protocol == "mim" || protocol == "wg-over-masque"
        val profile = ProfileItem.create(EConfigType.AETHER).apply {
            remarks = row.trimmed("Remarks") ?: "Aether"
            if (!twoHops) {
                server = row.trimmed("Address")
                serverPort = row.int("Port")?.takeIf { it > 0 }?.toString()
            }
            aetherProtocol = protocol
            aetherTransport = proto.str("aethertransport")
            aetherMasqueSni = proto.str("aethermasquesni")
            aetherScanMode = proto.str("aetherscanmode")
            aetherObfuscation = proto.str("aetherobfuscation")
            aetherFingerprint = proto.str("aetherfingerprint")
            aetherOpener = proto.str("aetheropener")
            aetherHandshakeVia = proto.str("aetherhandshakevia")
            aetherIpVersion = proto.str("aetheripversion")
            aetherWiwOuter = proto.str("aetherwiwouter")
            aetherWiwInner = proto.str("aetherwiwinner")
            aetherNat64 = proto.str("aethernat64")
            aetherFragment = proto.bool("aetherfragment")
            aetherFragmentSize = proto.str("aetherfragmentsize")
            aetherFragmentDelay = proto.str("aetherfragmentdelay")
            aetherEch = proto.bool("aetherech")
            aetherEchDns = proto.str("aetherechdns")
            aetherEchDomain = proto.str("aetherechdomain")
            aetherDns = proto.str("aetherdns")
            aetherExitLoc = proto.str("aetherexitloc")
            aetherExitNode = proto.str("aetherexitnode")
            aetherPsiphon = proto.str("aetherpsiphon")
            aetherPsiphonMode = proto.str("aetherpsiphonmode")
            aetherPsiphonTactics = proto.str("aetherpsiphontactics")
            aetherPsiphonCdnIps = proto.str("aetherpsiphoncdnips")
            aetherPsiphonCdnSni = proto.str("aetherpsiphoncdnsni")
            aetherPsiphonCdnSets = proto.str("aetherpsiphoncdnsets")
            aetherPsiphonRegion = proto.str("aetherpsiphonregion")
            aetherPsiphonBundledList = proto.bool("aetherpsiphonbundledlist")
            aetherTor = proto.str("aethertor")
            aetherTorBridges = proto.str("aethertorbridges")
            aetherTorBridgeLines = proto.str("aethertorbridgelines")
            aetherTorRelays = proto.str("aethertorrelays")
            aetherCommand = proto.str("aethercommand")
        }
        // MASQUE SNI travels in the transport blob of some backups only; keep what the proto blob has.
        if (profile.aetherMasqueSni == null) profile.aetherMasqueSni = transport.str("masquesni")
        applyCommon(profile, row, proto)
        return Outcome.Mapped(kind, profile, null)
    }

    private fun hasServerAndPort(row: SaeidPRow): Boolean {
        val address = row.trimmed("Address")
        val port = row.int("Port")
        return !address.isNullOrEmpty() && port != null && port in 1..65535
    }

    private fun mappedNetwork(raw: String?): String {
        val value = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return when (value) {
            "", "raw", "tcp" -> NetworkType.TCP.type
            "hysteria", "hysteria2" -> NetworkType.HYSTERIA.type
            else -> NetworkType.fromString(value).type
        }
    }

    /**
     * TLS and transport fields shared by the ordinary link protocols (VLESS/VMess/Trojan): the
     * columns of ProfileItem plus the `TransportExtra` JSON blob, with the obsolete columns as fallback.
     */
    private fun applyLinkFields(
        profile: ProfileItem,
        row: SaeidPRow,
        proto: Map<String, JsonElement>,
        transport: Map<String, JsonElement>,
    ) {
        val network = mappedNetwork(row.trimmed("Network"))
        profile.network = network
        profile.security = row.trimmed("StreamSecurity")?.lowercase(Locale.ROOT)
            ?.takeIf { it == AppConfig.TLS || it == AppConfig.REALITY }
        profile.sni = row.trimmed("Sni")
        profile.alpn = row.trimmed("Alpn")
        profile.cipherSuites = row.trimmed("CipherSuites")
        profile.curvePreferences = row.trimmed("CurvePreferences")
        profile.enableSessionResumption = row.bool("EnableSessionResumption")
        profile.insecure = row.trimmed("AllowInsecure")?.equals("true", ignoreCase = true) == true
        profile.fingerPrint = row.trimmed("Fingerprint")
        profile.publicKey = row.trimmed("PublicKey")
        profile.shortId = row.trimmed("ShortId")
        profile.spiderX = row.trimmed("SpiderX")
        profile.mldsa65Verify = row.trimmed("Mldsa65Verify")
        profile.echConfigList = row.trimmed("EchConfigList")
        profile.echOutbound = row.trimmed("EchOutbound")
        profile.verifyPeerCertByName = row.trimmed("VerifyPeerCertByName")
        profile.pinnedCA256 = row.trimmed("CertSha")
        profile.finalMask = row.trimmed("Finalmask")
        applyTransportFields(profile, transport, row)
    }

    private fun applyTransportFields(profile: ProfileItem, transport: Map<String, JsonElement>, row: SaeidPRow? = null) {
        val network = profile.network ?: NetworkType.TCP.type
        when (network) {
            NetworkType.TCP.type -> {
                profile.headerType = transport.str("rawheadertype") ?: row?.trimmed("HeaderType")
                profile.host = transport.str("host") ?: row?.trimmed("RequestHost")
                profile.path = transport.str("path") ?: row?.trimmed("Path")
            }

            NetworkType.KCP.type -> {
                profile.headerType = transport.str("kcpheadertype") ?: row?.trimmed("HeaderType")
                profile.seed = transport.str("kcpseed")
                profile.kcpMtu = transport.int("kcpMtu")
            }

            NetworkType.WS.type, NetworkType.HTTP_UPGRADE.type -> {
                profile.host = transport.str("host")
                profile.path = transport.str("path")
            }

            NetworkType.XHTTP.type -> {
                profile.host = transport.str("host")
                profile.path = transport.str("path")
                profile.xhttpMode = transport.str("xhttpmode")
                profile.xhttpExtra = transport.str("xhttpextra")
            }

            NetworkType.HTTP.type, NetworkType.H2.type -> {
                profile.host = transport.str("host")
                profile.path = transport.str("path")
            }

            NetworkType.GRPC.type -> {
                profile.mode = transport.str("grpcmode")
                profile.serviceName = transport.str("grpcservicename")
                profile.authority = transport.str("grpcauthority")
            }
        }
    }

    /** Fields every profile type shares: dialMode, final mask, target strategy, mux and the CF preset. */
    private fun applyCommon(profile: ProfileItem, row: SaeidPRow, proto: Map<String, JsonElement>) {
        profile.dialMode = row.trimmed("DialMode")
        profile.finalMask = row.trimmed("Finalmask")
        profile.targetStrategy = row.trimmed("TargetStrategy")
        profile.tcpUserTimeout = row.int("TcpUserTimeout")?.takeIf { it > 0 }

        val mux = parseJsonObjectMap(row.string("MuxExtra"))
        val xray = mux.entryObject("xray")
        if (xray != null) {
            profile.muxEnabled = xray.bool("enabled")
            profile.muxMaxInnerConns = xray.int("maxinnerconns")
            profile.muxXudpMaxInnerConns = xray.int("xudpmaxinnerconns")
            profile.muxXudpProxyUDP443 = xray.str("xudpproxyudp443")
            profile.muxMaxReuseTimes = xray.int("maxreusetimes")
            profile.muxXudpMaxReuseTimes = xray.int("xudpmaxreusetimes")
        } else {
            profile.muxEnabled = row.bool("MuxEnabled")
        }

        if (row.bool("CfDialModeEnabled") == true) {
            profile.cfDialModeEnabled = true
            profile.cfDialModeMode = row.trimmed("CfDialModeMode")
            profile.cfDialModeIpv6 = row.trimmed("CfDialModeIpv6")
            profile.cfDialModeIpv4 = row.trimmed("CfDialModeIpv4")
            profile.cfDialModeDomain = row.trimmed("CfDialModeDomain")
            profile.cfDialModeSource = row.trimmed("CfDialModeSource")
            if (row.bool("CfDialModeHasOriginal") == true) {
                profile.cfDialModeOriginal = CfDialModeSnapshot(
                    server = row.string("CfDialModeOrigAddress"),
                    dialMode = row.string("CfDialModeOrigDialMode"),
                    finalMask = row.string("CfDialModeOrigFinalmask"),
                    echConfigList = row.string("CfDialModeOrigEchConfigList"),
                    fingerPrint = row.string("CfDialModeOrigFingerprint"),
                )
            }
        }
    }

    /**
     * SaeidP stores MASQUE headers as HTTP header lines (`Name: Value`); the phone stores a JSON object
     * string. A backup that already holds JSON keeps it; anything unparsable is left out.
     */
    internal fun headersToJson(text: String?): String? {
        if (text.isNullOrBlank()) return null
        val trimmed = text.trim()
        if (trimmed.startsWith("{")) {
            val element = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
            if (element != null && element.isJsonObject) return element.toString()
        }
        val obj = JsonObject()
        for (line in trimmed.lines()) {
            val index = line.indexOf(':')
            if (index <= 0) continue
            val key = line.substring(0, index).trim()
            val value = line.substring(index + 1).trim()
            if (key.isNotEmpty()) obj.addProperty(key, value)
        }
        return if (obj.size() > 0) obj.toString() else null
    }
}
