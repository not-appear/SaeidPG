package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.security.SecureRandom

/**
 * SaeidPG 2.4.9-Spg14: the live network radar of Diagnostics.
 *
 * One tap measures three signals in parallel with a short timeout: TCP 443, UDP (DNS-over-UDP 53 and a STUN binding
 * request to port 3478) and IPv6 reachability. Every probe is a minimal packet to a standard public test endpoint
 * (1.1.1.1, 8.8.8.8, stun.cloudflare.com, Cloudflare's public IPv6 DNS address) — never an account, a private server
 * or any of the user's services. Nothing here sends data beyond the probe itself.
 */
enum class RadarStatus { OK, SLOW, BLOCKED }

/** UDP is either fully open, port-filtered (DNS 53 open, STUN/other ports blocked), slow or blocked. */
enum class UdpState { OK, SLOW, LIMITED, BLOCKED }

/** Which side of the dual-branch ladder the radar recommends for this network. */
enum class RadarBranch { UDP_HEALTHY, UDP_BLOCKED, TCP_HARD }

/** The one-line practical verdict shown under the radar signals. */
enum class RadarSummary { UDP_OK, UDP_BLOCKED_OR_LIMITED, TCP_HARD }

/** One step of the recommended protocol ladder; its localized label lives in the string resources. */
enum class LadderStep(val id: String) {
    AETHER_H3_STUN("aether_h3_stun"),
    HYSTERIA2("hysteria2"),
    WIREGUARD("wireguard"),
    REALITY_TCP("reality_tcp"),
    VLESS_REALITY_TCP_DECOY222("vless_reality_tcp_decoy222"),
    WS_GRPC_SNI("ws_grpc_sni"),
    PSIPHON_CDN("psiphon_cdn"),
    AETHER_H2("aether_h2"),
    DNS_TUNNEL("dns_tunnel"),
}

/** One measured signal: its status and latency in milliseconds when it answered. */
data class RadarProbe(val status: RadarStatus, val latencyMs: Int? = null) {
    val reachable: Boolean get() = status != RadarStatus.BLOCKED
}

/** UDP detail: DNS-over-UDP to 1.1.1.1:53 and a STUN Binding Request to stun.cloudflare.com:3478. */
data class UdpProbeResult(val dns: RadarProbe, val stun: RadarProbe) {
    val state: UdpState get() = NetworkRadarEvaluator.udpState(dns, stun)
    val latencyMs: Int? get() = listOfNotNull(dns.latencyMs, stun.latencyMs).minOrNull()
}

/** The full radar reading; branch, summary and ladder are derived from the three signals. */
data class RadarResult(
    val tcp443: RadarProbe,
    val udp: UdpProbeResult,
    val ipv6: RadarProbe,
) {
    val branch: RadarBranch get() = NetworkRadarEvaluator.branch(tcp443, udp)
    val summary: RadarSummary get() = NetworkRadarEvaluator.summary(branch)
    val ladder: List<LadderStep> get() = NetworkRadarEvaluator.ladder(branch)
}

/**
 * Pure decision logic of the radar — no sockets, no Android, fully unit-tested on the JVM (NetworkRadarTest).
 */
object NetworkRadarEvaluator {

    /** At or under this latency a completed probe is healthy; above it, slow. */
    const val OK_MAX_MS = 1000

    /** Classifies a completed probe: unreachable is blocked, at most [OK_MAX_MS] is OK, otherwise slow. */
    fun classify(reachable: Boolean, latencyMs: Int?): RadarStatus = when {
        !reachable || latencyMs == null -> RadarStatus.BLOCKED
        latencyMs <= OK_MAX_MS -> RadarStatus.OK
        else -> RadarStatus.SLOW
    }

    /**
     * UDP verdict:
     * - DNS-over-UDP 53 and STUN 3478 both answer -> OK (or SLOW when either was slow).
     * - DNS 53 answers while STUN/non-53 is blocked -> LIMITED: port-targeted UDP filtering, the exact shape of the
     *   December 2026 Iran UDP disruption.
     * - DNS 53 blocked while STUN answers -> OPEN for tunnels (general UDP works; port 53 is filtered separately).
     * - neither answers -> BLOCKED.
     */
    fun udpState(dns: RadarProbe, stun: RadarProbe): UdpState {
        val dnsOk = dns.reachable
        val stunOk = stun.reachable
        return when {
            dnsOk && stunOk -> if (dns.status == RadarStatus.SLOW || stun.status == RadarStatus.SLOW) {
                UdpState.SLOW
            } else {
                UdpState.OK
            }
            dnsOk && !stunOk -> UdpState.LIMITED
            !dnsOk && stunOk -> if (stun.status == RadarStatus.SLOW) UdpState.SLOW else UdpState.OK
            else -> UdpState.BLOCKED
        }
    }

    /** If even TCP 443 is blocked the direct path is very limited and the DNS tunnel branch wins. */
    fun branch(tcp: RadarProbe, udp: UdpProbeResult): RadarBranch = when {
        tcp.status == RadarStatus.BLOCKED -> RadarBranch.TCP_HARD
        udp.state == UdpState.OK || udp.state == UdpState.SLOW -> RadarBranch.UDP_HEALTHY
        else -> RadarBranch.UDP_BLOCKED
    }

    fun summary(branch: RadarBranch): RadarSummary = when (branch) {
        RadarBranch.UDP_HEALTHY -> RadarSummary.UDP_OK
        RadarBranch.UDP_BLOCKED -> RadarSummary.UDP_BLOCKED_OR_LIMITED
        RadarBranch.TCP_HARD -> RadarSummary.TCP_HARD
    }

    fun ladder(branch: RadarBranch): List<LadderStep> = when (branch) {
        RadarBranch.UDP_HEALTHY -> listOf(
            LadderStep.AETHER_H3_STUN,
            LadderStep.HYSTERIA2,
            LadderStep.WIREGUARD,
            LadderStep.REALITY_TCP,
        )
        RadarBranch.UDP_BLOCKED -> listOf(
            LadderStep.VLESS_REALITY_TCP_DECOY222,
            LadderStep.WS_GRPC_SNI,
            LadderStep.PSIPHON_CDN,
            LadderStep.AETHER_H2,
        )
        RadarBranch.TCP_HARD -> listOf(
            LadderStep.DNS_TUNNEL,
        )
    }

    /** Every branch in display order, for the offline survival guide. */
    val allBranches: List<RadarBranch> = listOf(
        RadarBranch.UDP_HEALTHY,
        RadarBranch.UDP_BLOCKED,
        RadarBranch.TCP_HARD,
    )

    /** Whether [step] is one of the protocol families [profile] actually is. */
    fun matchesStep(step: LadderStep, profile: ProfileItem): Boolean {
        val network = profile.network?.lowercase().orEmpty()
        val security = profile.security?.lowercase().orEmpty()
        val udpTransport = network in setOf("quic", "kcp", "mkcp")
        val aetherH2 = profile.configType == EConfigType.AETHER &&
            profile.aetherTransport?.lowercase() == "h2"
        return when (step) {
            LadderStep.AETHER_H3_STUN ->
                (profile.configType == EConfigType.AETHER && !aetherH2) || udpTransport
            LadderStep.HYSTERIA2 ->
                profile.configType == EConfigType.HYSTERIA2 || profile.configType == EConfigType.HYSTERIA || udpTransport
            LadderStep.WIREGUARD ->
                profile.configType == EConfigType.WIREGUARD || profile.configType == EConfigType.MASQUE || udpTransport
            LadderStep.REALITY_TCP, LadderStep.VLESS_REALITY_TCP_DECOY222 ->
                security == "reality" && !udpTransport
            LadderStep.WS_GRPC_SNI ->
                !udpTransport && (security == "tls" || network in setOf("ws", "grpc", "xhttp", "httpupgrade"))
            LadderStep.PSIPHON_CDN -> false // Psiphon is a transport option, not a stored profile type
            LadderStep.AETHER_H2 -> aetherH2
            LadderStep.DNS_TUNNEL -> false // DNS tunnel lives outside the profile list (WhiteDNS / Unbar)
        }
    }

    /** Whether [profile] matches any step of [branch]'s recommended ladder. */
    fun matchesBranch(branch: RadarBranch, profile: ProfileItem): Boolean =
        ladder(branch).any { matchesStep(it, profile) }

    /**
     * The servers of the current profile list that fit the recommended branch, in list order. Pure: the caller reads
     * the list; the evaluator only decides which entries match.
     */
    fun matchingProfiles(
        branch: RadarBranch,
        profiles: List<Pair<String, ProfileItem>>,
    ): List<Pair<String, ProfileItem>> = profiles.filter { (_, profile) -> matchesBranch(branch, profile) }
}

/**
 * The live radar. All three probes run in parallel in [probe] with a short timeout (~2.5 s each), so a scan finishes
 * in about 3–4 seconds even when the network drops every packet.
 */
object NetworkRadar {

    const val TCP_TIMEOUT_MS = 2500
    const val UDP_TIMEOUT_MS = 2500
    const val IPV6_TIMEOUT_MS = 2500
    private const val SECOND_TCP_TIMEOUT_MS = 1500

    const val TCP_HOST = "1.1.1.1"
    const val TCP_PORT = 443
    const val TCP_HOST_FALLBACK = "8.8.8.8"
    const val UDP_DNS_HOST = "1.1.1.1"
    const val UDP_DNS_PORT = 53
    const val STUN_HOST = "stun.cloudflare.com"
    const val STUN_PORT = 3478
    const val IPV6_TEST_ADDRESS = "2606:4700:4700::1111"
    const val IPV6_TEST_PORT = 443

    /** SaeidPG 2.4.9-Spg14: measures TCP 443, UDP (DNS 53 + STUN 3478) and IPv6 in parallel. */
    suspend fun probe(): RadarResult = withContext(Dispatchers.IO) {
        coroutineScope {
            val tcp = async { measureTcp443() }
            val udp = async { measureUdp() }
            val ipv6 = async { measureIpv6() }
            RadarResult(tcp.await(), udp.await(), ipv6.await())
        }
    }

    /** Minimal DNS A query for www.google.com, id 0x1234, RD set. */
    private val DNS_QUERY = byteArrayOf(
        0x12, 0x34, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00,
        0x00, 0x00, 0x00, 0x00,
        3, 'w'.code.toByte(), 'w'.code.toByte(), 'w'.code.toByte(),
        6, 'g'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(),
        'g'.code.toByte(), 'l'.code.toByte(), 'e'.code.toByte(),
        3, 'c'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(),
        0, 0, 1, 0, 1
    )

    private fun tcpAttempt(host: String, port: Int, timeoutMs: Int): RadarProbe {
        val start = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                val latency = ((System.nanoTime() - start) / 1_000_000L).toInt()
                RadarProbe(NetworkRadarEvaluator.classify(true, latency), latency)
            }
        } catch (e: Exception) {
            RadarProbe(RadarStatus.BLOCKED)
        }
    }

    private fun measureTcp443(): RadarProbe {
        val first = tcpAttempt(TCP_HOST, TCP_PORT, TCP_TIMEOUT_MS)
        if (first.reachable) return first
        // One standard fallback endpoint, only when the first was blocked.
        return tcpAttempt(TCP_HOST_FALLBACK, TCP_PORT, SECOND_TCP_TIMEOUT_MS)
    }

    private fun measureUdp(): UdpProbeResult = UdpProbeResult(dnsProbe(), stunProbe())

    private fun dnsProbe(): RadarProbe {
        val start = System.nanoTime()
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = UDP_TIMEOUT_MS
                val target = InetAddress.getByName(UDP_DNS_HOST)
                socket.connect(InetSocketAddress(target, UDP_DNS_PORT))
                socket.send(DatagramPacket(DNS_QUERY, DNS_QUERY.size, target, UDP_DNS_PORT))
                val buffer = ByteArray(512)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                val valid = response.length >= 12 &&
                    buffer[0] == DNS_QUERY[0] && buffer[1] == DNS_QUERY[1] &&
                    (buffer[2].toInt() and 0x80) != 0
                val latency = ((System.nanoTime() - start) / 1_000_000L).toInt()
                if (valid) RadarProbe(NetworkRadarEvaluator.classify(true, latency), latency)
                else RadarProbe(RadarStatus.BLOCKED)
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NetworkRadar DNS-over-UDP probe failed: ${e.javaClass.simpleName}")
            RadarProbe(RadarStatus.BLOCKED)
        }
    }

    private fun stunProbe(): RadarProbe {
        val transaction = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val request = ByteArray(20)
        request[0] = 0x00.toByte()
        request[1] = 0x01.toByte() // Binding Request
        request[4] = 0x21.toByte()
        request[5] = 0x12.toByte()
        request[6] = 0xA4.toByte()
        request[7] = 0x42.toByte()
        System.arraycopy(transaction, 0, request, 8, 12)
        val start = System.nanoTime()
        return try {
            DatagramSocket().use { socket ->
                socket.soTimeout = UDP_TIMEOUT_MS
                val target = InetAddress.getByName(STUN_HOST)
                socket.connect(InetSocketAddress(target, STUN_PORT))
                socket.send(DatagramPacket(request, request.size, target, STUN_PORT))
                val buffer = ByteArray(512)
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                val valid = response.length >= 20 &&
                    buffer[4] == 0x21.toByte() && buffer[5] == 0x12.toByte() &&
                    buffer[6] == 0xA4.toByte() && buffer[7] == 0x42.toByte() &&
                    (8 until 20).all { buffer[it] == transaction[it - 8] }
                val latency = ((System.nanoTime() - start) / 1_000_000L).toInt()
                if (valid) RadarProbe(NetworkRadarEvaluator.classify(true, latency), latency)
                else RadarProbe(RadarStatus.BLOCKED)
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NetworkRadar STUN probe failed: ${e.javaClass.simpleName}")
            RadarProbe(RadarStatus.BLOCKED)
        }
    }

    private fun hasGlobalIpv6(): Boolean = try {
        NetworkInterface.getNetworkInterfaces()?.asSequence()?.any { iface ->
            iface.isUp && !iface.isLoopback && iface.inetAddresses?.asSequence()?.any { address ->
                address is Inet6Address && !address.isLoopbackAddress && !address.isLinkLocalAddress &&
                    !address.isAnyLocalAddress && !address.isSiteLocalAddress
            } == true
        } == true
    } catch (e: Exception) {
        false
    }

    private fun measureIpv6(): RadarProbe {
        if (!hasGlobalIpv6()) return RadarProbe(RadarStatus.BLOCKED)
        val start = System.nanoTime()
        return try {
            val address = InetAddress.getByName(IPV6_TEST_ADDRESS)
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(address, IPV6_TEST_PORT), IPV6_TIMEOUT_MS)
                val latency = ((System.nanoTime() - start) / 1_000_000L).toInt()
                RadarProbe(NetworkRadarEvaluator.classify(true, latency), latency)
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NetworkRadar IPv6 probe failed: ${e.javaClass.simpleName}")
            RadarProbe(RadarStatus.BLOCKED)
        }
    }
}

/** One server row of the "suggested servers" dialog; tap only selects it, nothing connects. */
data class SuggestedServer(val guid: String, val remarks: String, val protocol: String)

/** Reads the current profiles and picks the ones that fit [branch] — no VPN action, pure selection candidates. */
object NetworkRadarSuggestions {

    fun forBranch(branch: RadarBranch): List<SuggestedServer> {
        if (branch == RadarBranch.TCP_HARD) return emptyList()
        val profiles = MmkvManager.decodeAllServerList().mapNotNull { guid ->
            MmkvManager.decodeServerConfig(guid)?.let { guid to it }
        }
        return NetworkRadarEvaluator.matchingProfiles(branch, profiles).map { (guid, profile) ->
            SuggestedServer(
                guid = guid,
                remarks = profile.remarks.ifBlank { profile.configType.name },
                protocol = profile.configType.name
            )
        }
    }
}
