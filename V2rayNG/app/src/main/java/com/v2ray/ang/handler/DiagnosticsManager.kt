package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * SaeidPG: network diagnostics ported from SaeidN (Windows). Each probe is
 * bounded by socket timeouts and reports a plain verdict; server addresses
 * and credentials never enter the report or the log. The verdicts also feed
 * smart auto-select: a network where UDP or plain traffic looks interfered
 * with deprioritizes those protocol families, see [SmartSelect].
 *
 * SaeidPG upgrades over SaeidNG:
 *  - Silent Tunnel check: TCP/TLS reachable while the HTTP/proxy probe is dead
 *    (the #1 Iran 2026 failure mode), and the selected config is recorded as a
 *    Silent Tunnel failure for smart auto-select, see [SilentTunnelRecords].
 *  - IPv4 / IPv6 / DNS leak check while connected: the tunnel exit (through the
 *    local proxy) is compared with the direct path (the app itself is excluded
 *    from the VPN interface), and the tunnel's DNS path is verified. Copied
 *    reports redact every IP address, see [redactIps].
 */
object DiagnosticsManager {

    enum class Verdict { OK, SUSPECT, FAIL, NA }

    data class DnsResult(val verdict: Verdict, val systemOk: Boolean, val dohOk: Boolean)
    data class SniResult(val verdict: Verdict, val controlOk: Boolean, val filteredOk: Boolean)
    data class FamilyResult(
        val family: ProtocolFamily,
        val reachable: Int,
        val sampled: Int
    )

    data class EarlyDropResult(val verdict: Verdict, val completed: Boolean)
    data class VpnResult(val verdict: Verdict, val proxyFetchOk: Boolean, val exitIp: String?)

    /** SaeidPG Upgrade A: TCP/TLS answered but the HTTP/proxy probe is dead. */
    data class SilentTunnelResult(
        val verdict: Verdict,
        val tcpReachable: Boolean,
        val tlsReachable: Boolean,
        val proxyFetchOk: Boolean
    )

    /**
     * SaeidPG Upgrade B: IPv4 / IPv6 / DNS leak status while connected.
     * The raw IPs are for the on-screen display only; never copy them into the
     * report (see [redactIps]).
     */
    data class LeakResult(
        val connected: Boolean,
        val verdict: Verdict,
        /** Exit IP seen through the tunnel (local proxy). */
        val tunnelIpv4: String? = null,
        /** Exit IP seen on the direct path (outside the VPN interface). */
        val directIpv4: String? = null,
        /** true = the tunnel and the direct path show the same IPv4: a leak. */
        val ipv4Leak: Boolean? = null,
        val tunnelIpv6: String? = null,
        val directIpv6: String? = null,
        /** true = IPv6 escapes the tunnel (same exit, or direct IPv6 with no tunnel IPv6 path). */
        val ipv6Leak: Boolean? = null,
        /** Whether the VPN interface captures IPv6 (PREF_IPV6_ENABLED). */
        val ipv6TunnelRouted: Boolean = true,
        /** Whether the tunnel's remote DoH answered through the proxy. */
        val tunnelDohOk: Boolean = false,
        /** true = a direct (non-tunnel) DNS path is configured in tunnel-only mode. */
        val directDnsEscape: Boolean = false,
        /** true = DNS leaks out of the tunnel. */
        val dnsLeak: Boolean? = null
    )

    data class Report(
        val dns: DnsResult,
        val sni: SniResult,
        val families: List<FamilyResult>,
        val earlyDrop: EarlyDropResult,
        val vpn: VpnResult,
        val silentTunnel: SilentTunnelResult,
        val leak: LeakResult
    )

    private const val TIMEOUT_MS = 5000
    private const val DNS_HOST = "www.google.com"
    private const val CONTROL_HOST = "www.google.com"
    private const val FILTERED_HOST = "www.youtube.com"
    private const val IPV4_ECHO_URL = "https://api4.ipify.org"
    private const val IPV6_ECHO_URL = "https://api6.ipify.org"
    private const val TUNNEL_DOH_URL = "https://8.8.8.8/dns-query?name=www.google.com&type=A"

    /** Runs every probe in order; [onSection] names the section starting. */
    suspend fun run(onSection: (String) -> Unit = {}): Report = withContext(Dispatchers.IO) {
        onSection("dns")
        val dns = probeDns()
        currentCoroutineContext().ensureActive()
        onSection("sni")
        val sni = probeSni()
        currentCoroutineContext().ensureActive()
        onSection("protocols")
        val (families, samples) = probeFamilies()
        currentCoroutineContext().ensureActive()
        onSection("early")
        val early = probeEarlyDrop()
        currentCoroutineContext().ensureActive()
        onSection("vpn")
        val vpn = probeVpn()
        currentCoroutineContext().ensureActive()
        onSection("silent")
        val silent = probeSilentTunnel(families, samples, vpn)
        currentCoroutineContext().ensureActive()
        onSection("leak")
        val leak = probeLeak(vpn)
        persistVerdicts(sni, families)
        persistSilentTunnel(silent, samples)
        Report(dns, sni, families, early, vpn, silent, leak)
    }

    // ---- DNS poisoning: system resolver vs DNS-over-HTTPS ----

    private fun probeDns(): DnsResult {
        val systemIps = try {
            InetAddress.getAllByName(DNS_HOST).map { it.hostAddress.orEmpty() }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Diagnostics DNS system lookup failed: ${e.javaClass.simpleName}")
            emptyList()
        }
        val dohIps = dohResolve(DNS_HOST)
        val bogus = systemIps.any { ip ->
            try {
                val addr = InetAddress.getByName(ip)
                addr.isSiteLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress
            } catch (e: Exception) {
                false
            }
        }
        val verdict = when {
            systemIps.isEmpty() && dohIps.isEmpty() -> Verdict.FAIL
            bogus -> Verdict.SUSPECT
            systemIps.isEmpty() && dohIps.isNotEmpty() -> Verdict.SUSPECT
            else -> Verdict.OK
        }
        return DnsResult(verdict, systemIps.isNotEmpty(), dohIps.isNotEmpty())
    }

    private fun dohResolve(host: String): List<String> {
        var connection: HttpsURLConnection? = null
        return try {
            val url = URL("https://dns.google/resolve?name=$host&type=A")
            connection = url.openConnection() as HttpsURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/dns-json")
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            Regex("""data"\s*:\s*"(\d+\.\d+\.\d+\.\d+)"""")
                .findAll(body).map { it.groupValues[1] }.toList()
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Diagnostics DoH lookup failed: ${e.javaClass.simpleName}")
            emptyList()
        } finally {
            connection?.disconnect()
        }
    }

    // ---- TLS/SNI blocking: control handshake vs filtered-site handshake ----

    private fun probeSni(): SniResult {
        val control = tlsHandshake(CONTROL_HOST)
        val filtered = tlsHandshake(FILTERED_HOST)
        val verdict = when {
            control && filtered -> Verdict.OK
            control && !filtered -> Verdict.SUSPECT
            else -> Verdict.FAIL
        }
        return SniResult(verdict, control, filtered)
    }

    private fun tlsSocket(host: String, port: Int = 443, sniHost: String = host): SSLSocket {
        val plain = Socket()
        plain.connect(InetSocketAddress(host, port), TIMEOUT_MS)
        plain.soTimeout = TIMEOUT_MS
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val ssl = factory.createSocket(plain, sniHost, port, true) as SSLSocket
        ssl.soTimeout = TIMEOUT_MS
        ssl.sslParameters = ssl.sslParameters.apply {
            serverNames = listOf(SNIHostName(sniHost))
        }
        return ssl
    }

    private fun tlsHandshake(host: String): Boolean = try {
        tlsSocket(host).use { it.startHandshake() }
        true
    } catch (e: Exception) {
        LogUtil.w(AppConfig.TAG, "Diagnostics TLS handshake failed for $host: ${e.javaClass.simpleName}")
        false
    }

    private fun tlsHandshakeAt(host: String, port: Int, sniHost: String): Boolean = try {
        tlsSocket(host, port, sniHost).use { it.startHandshake() }
        true
    } catch (e: Exception) {
        LogUtil.w(AppConfig.TAG, "Diagnostics TLS handshake failed at server sample: ${e.javaClass.simpleName}")
        false
    }

    // ---- Protocol reachability: sample the current group by family ----

    /** One sampled server: its guid and whether TCP/TLS answered (never its address). */
    private data class SampledProfile(val guid: String, val tcpOk: Boolean, val tlsOk: Boolean)

    private fun probeFamilies(): Pair<List<FamilyResult>, List<SampledProfile>> {
        val groupId = MmkvManager.decodeSettingsString(AppConfig.CACHE_SUBSCRIPTION_ID, "").orEmpty()
        val guids = if (groupId.isEmpty()) {
            MmkvManager.decodeAllServerList()
        } else {
            MmkvManager.decodeServerList(groupId)
        }
        val profiles = guids.mapNotNull { guid -> MmkvManager.decodeServerConfig(guid)?.let { guid to it } }
            .filter { (_, profile) -> !profile.server.isNullOrBlank() && profile.serverPort?.toIntOrNull() != null }
        val byFamily = profiles.groupBy { (_, profile) -> SmartSelect.familyOf(profile) }
        val results = mutableListOf<FamilyResult>()
        val samples = mutableListOf<SampledProfile>()
        for ((family, members) in byFamily) {
            if (family == ProtocolFamily.UDP) {
                // UDP servers cannot be TCP-probed; a DNS query over UDP to a
                // public resolver shows whether UDP egress works at all.
                val ok = udpDnsProbe()
                results += FamilyResult(family, if (ok) 1 else 0, 1)
            } else {
                val sample = members.take(2)
                var reachable = 0
                for ((guid, profile) in sample) {
                    val server = profile.server.orEmpty()
                    val port = profile.serverPort!!.toInt()
                    val tcpOk = tcpConnect(server, port)
                    if (tcpOk) reachable++
                    val security = profile.security?.lowercase().orEmpty()
                    val sni = sniOf(profile)
                    val tlsOk = tcpOk && security in setOf("tls", "reality") && sni != null &&
                        tlsHandshakeAt(server, port, sni)
                    samples += SampledProfile(guid, tcpOk, tlsOk)
                }
                results += FamilyResult(family, reachable, sample.size)
            }
        }
        return results.sortedBy { it.family.ordinal } to samples
    }

    /** The SNI host a profile's TLS/REALITY handshake would present, or null when it has none. */
    private fun sniOf(profile: com.v2ray.ang.dto.entities.ProfileItem): String? =
        profile.sni?.trim()?.takeIf { it.isNotEmpty() }
            ?: profile.host?.split(',')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: profile.server?.trim()?.takeIf { it.isNotEmpty() && !isIpLiteral(it) }

    private fun isIpLiteral(text: String): Boolean =
        Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(text) ||
            (':' in text && text.all { it.isLetterOrDigit() || it == ':' || it == '.' || it == '[' || it == ']' })

    private fun tcpConnect(host: String, port: Int): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(host, port), 3000) }
        true
    } catch (e: Exception) {
        false
    }

    private fun udpDnsProbe(): Boolean {
        // Minimal DNS A query for www.google.com, id 0x1234, RD set.
        val query = byteArrayOf(
            0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00,
            3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
            6, 'g'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(),
            'g'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
            3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
            0, 0, 1, 0, 1
        )
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = 3000
                val target = InetAddress.getByName("8.8.8.8")
                socket.send(DatagramPacket(query, query.size, target, 53))
                val buffer = ByteArray(512)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                response.length > 12
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Diagnostics UDP probe failed: ${e.javaClass.simpleName}")
            false
        }
    }

    // ---- Early packet drop: TLS, then the request in small pieces ----

    private fun probeEarlyDrop(): EarlyDropResult {
        val host = "www.gstatic.com"
        return try {
            tlsSocket(host).use { ssl ->
                ssl.startHandshake()
                val request = "GET /generate_204 HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII)
                val out = ssl.outputStream
                var offset = 0
                while (offset < request.size) {
                    val end = minOf(offset + 8, request.size)
                    out.write(request, offset, end - offset)
                    out.flush()
                    offset = end
                    Thread.sleep(60)
                }
                val firstLine = BufferedReader(InputStreamReader(ssl.inputStream)).readLine()
                val completed = firstLine?.startsWith("HTTP/") == true
                EarlyDropResult(if (completed) Verdict.OK else Verdict.SUSPECT, completed)
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "Diagnostics early-drop probe failed: ${e.javaClass.simpleName}")
            EarlyDropResult(Verdict.SUSPECT, false)
        }
    }

    // ---- Tunnel state: real fetch through the local proxy + exit IP ----

    private fun probeVpn(): VpnResult {
        val httpPort = SettingsManager.getHttpPort()
        val username = SettingsManager.getSocksUsername()
        val password = SettingsManager.getSocksPassword()
        val fetch = HttpUtil.getUrlContent(
            UrlContentRequest(
                url = SettingsManager.getDelayTestUrl(),
                timeout = 8000,
                httpPort = httpPort,
                proxyUsername = username,
                proxyPassword = password
            )
        )
        val ipBody = HttpUtil.getUrlContent(
            UrlContentRequest(
                url = MmkvManager.decodeSettingsString(AppConfig.PREF_IP_API_URL)
                    ?: AppConfig.IP_API_URL,
                timeout = 8000,
                httpPort = httpPort,
                proxyUsername = username,
                proxyPassword = password
            )
        )
        val exitIp = ipBody?.let(::parseIp)
        val ok = fetch != null
        return VpnResult(if (ok) Verdict.OK else Verdict.FAIL, ok, exitIp)
    }

    /** The IP in an echo response: JSON `"ip": "..."` or a bare address. */
    internal fun parseIp(body: String?): String? {
        if (body.isNullOrBlank()) return null
        val json = Regex(""""ip"\s*:\s*"([^"]+)"""").find(body)?.groupValues?.get(1)
        if (json != null) return json.trim()
        val bare = body.trim()
        if (bare.length <= 45 && (Regex("""^\d{1,3}(\.\d{1,3}){3}$""").matches(bare) || (':' in bare && bare.all { it.isLetterOrDigit() || it == ':' || it == '.' }))) {
            return bare
        }
        return null
    }

    // ---- Upgrade A: Silent Tunnel — TCP/TLS reachable but the proxy probe is dead ----

    private fun probeSilentTunnel(
        families: List<FamilyResult>,
        samples: List<SampledProfile>,
        vpn: VpnResult
    ): SilentTunnelResult {
        val tcpReachable = families.any { it.family != ProtocolFamily.UDP && it.reachable > 0 }
        val tlsReachable = samples.any { it.tlsOk }
        val proxyFetchOk = vpn.proxyFetchOk
        val verdict = when {
            proxyFetchOk -> Verdict.OK
            tcpReachable || tlsReachable -> Verdict.SUSPECT
            else -> Verdict.FAIL
        }
        return SilentTunnelResult(verdict, tcpReachable, tlsReachable, proxyFetchOk)
    }

    /**
     * SaeidPG: the selected config gets a Silent Tunnel record when the network
     * answered its TCP/TLS but the proxy probe carried no payload; smart
     * auto-select then ranks it with known failures for the record's TTL.
     */
    private fun persistSilentTunnel(silent: SilentTunnelResult, samples: List<SampledProfile>) {
        if (silent.verdict != Verdict.SUSPECT) return
        val selected = MmkvManager.getSelectServer() ?: return
        val profile = MmkvManager.decodeServerConfig(selected) ?: return
        val server = profile.server?.takeIf { it.isNotBlank() } ?: return
        val port = profile.serverPort?.toIntOrNull() ?: return
        // Only record when the selected server itself (or a sampled one) answered TCP.
        val selectedAnswered = samples.firstOrNull { it.guid == selected }?.tcpOk
            ?: tcpConnect(server, port)
        if (selectedAnswered) {
            SettingsManager.recordSilentTunnelFailure(selected)
        }
    }

    // ---- Upgrade B: IPv4 / IPv6 / DNS leak check while connected ----

    private fun probeLeak(vpn: VpnResult): LeakResult {
        val ipv6Routed = MmkvManager.decodeSettingsBool(
            AppConfig.PREF_IPV6_ENABLED,
            AppConfig.DEFAULT_IPV6_ENABLED
        )
        if (!vpn.proxyFetchOk) {
            // Not connected (or the tunnel is dead): there is no tunnel path to compare.
            return LeakResult(connected = false, verdict = Verdict.NA, ipv6TunnelRouted = ipv6Routed)
        }
        val httpPort = SettingsManager.getHttpPort()
        val username = SettingsManager.getSocksUsername()
        val password = SettingsManager.getSocksPassword()
        fun fetch(url: String, throughTunnel: Boolean): String? = HttpUtil.getUrlContent(
            UrlContentRequest(
                url = url,
                timeout = 6000,
                httpPort = if (throughTunnel) httpPort else 0,
                proxyUsername = username,
                proxyPassword = password
            )
        )

        // IPv4: tunnel exit vs direct (the app runs outside the VPN interface).
        val tunnelIpv4 = parseIp(fetch(ipEchoV4Url(), throughTunnel = true))?.takeIf { ':' !in it }
        val directIpv4 = parseIp(fetch(ipEchoV4Url(), throughTunnel = false))?.takeIf { ':' !in it }
        val ipv4Leak = if (tunnelIpv4 != null && directIpv4 != null) tunnelIpv4 == directIpv4 else null

        // IPv6: an IPv6-only echo endpoint. Direct IPv6 answers mean the carrier path offers IPv6.
        val directIpv6 = parseIp(fetch(IPV6_ECHO_URL, throughTunnel = false))?.takeIf { ':' in it }
        val tunnelIpv6 = parseIp(fetch(IPV6_ECHO_URL, throughTunnel = true))?.takeIf { ':' in it }
        val ipv6Leak = when {
            directIpv6 == null -> false // the network has no direct IPv6 to leak
            tunnelIpv6 != null -> tunnelIpv6 == directIpv6
            // Direct IPv6 exists but the tunnel carries none: safe only while the VPN
            // interface captures IPv6 (::/0 into the TUN), which is the default.
            else -> !ipv6Routed
        }

        // DNS: the tunnel's remote DoH must answer through the proxy, and tunnel-only
        // mode must never configure a direct (domestic/localhost) DNS server.
        val dohBody = fetch(TUNNEL_DOH_URL, throughTunnel = true)
        val tunnelDohOk = dohBody != null && (dohBody.contains("\"data\"") || dohBody.contains("Status"))
        val mode = SettingsManager.getIranPresetMode()
        val tunnelOnly = !DnsLeakGuard.allowsDirectDns(mode)
        val directDnsEscape = DnsLeakGuard.hasDirectDnsPath(mode, SettingsManager.getDomesticDnsServers()) &&
            tunnelOnly
        val dnsLeak: Boolean? = when {
            directDnsEscape -> true
            !tunnelDohOk -> null // could not verify the tunnel DNS path
            else -> false
        }

        val verdict = when {
            ipv4Leak == true || ipv6Leak == true || dnsLeak == true -> Verdict.FAIL
            ipv4Leak == null || dnsLeak == null || (directIpv6 != null && tunnelIpv6 == null && ipv6Routed) -> Verdict.SUSPECT
            else -> Verdict.OK
        }
        return LeakResult(
            connected = true,
            verdict = verdict,
            tunnelIpv4 = tunnelIpv4,
            directIpv4 = directIpv4,
            ipv4Leak = ipv4Leak,
            tunnelIpv6 = tunnelIpv6,
            directIpv6 = directIpv6,
            ipv6Leak = ipv6Leak,
            ipv6TunnelRouted = ipv6Routed,
            tunnelDohOk = tunnelDohOk,
            directDnsEscape = directDnsEscape,
            dnsLeak = dnsLeak
        )
    }

    private fun ipEchoV4Url(): String =
        MmkvManager.decodeSettingsString(AppConfig.PREF_IP_API_URL)?.takeIf { it.isNotBlank() }
            ?: IPV4_ECHO_URL

    /**
     * SaeidPG: hides every IP address in a report before it is copied or shared,
     * so a copied report never carries the tunnel or the direct IP (server
     * hosts are never part of the report in the first place).
     */
    internal fun redactIps(text: String): String =
        text.replace(IPV4_ADDRESS, "[IP hidden]").replace(IPV6_ADDRESS, "[IP hidden]")

    private val IPV4_ADDRESS = Regex("""(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])""")
    private val IPV6_ADDRESS = Regex(
        """(?i)(?<![0-9a-f:])[0-9a-f]{0,4}(?::[0-9a-f]{0,4}){2,7}(?![0-9a-f:])"""
    )

    /** SaeidPG: feed the verdicts into smart auto-select scoring. */
    private fun persistVerdicts(sni: SniResult, families: List<FamilyResult>) {
        val udp = families.firstOrNull { it.family == ProtocolFamily.UDP }
        if (udp != null) {
            MmkvManager.encodeSettings(
                AppConfig.PREF_DIAG_UDP_SUSPECTED,
                udp.sampled > 0 && udp.reachable == 0
            )
        }
        val plain = families.firstOrNull { it.family == ProtocolFamily.PLAIN_TCP }
        val tls = families.firstOrNull {
            it.family == ProtocolFamily.TLS || it.family == ProtocolFamily.REALITY_TLS
        }
        val plainSuspected = sni.verdict == Verdict.SUSPECT ||
            (plain != null && plain.sampled >= 2 && plain.reachable == 0 &&
                tls != null && tls.reachable > 0)
        MmkvManager.encodeSettings(AppConfig.PREF_DIAG_PLAIN_SUSPECTED, plainSuspected)
    }
}
