package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SaeidPG 2.4.9-Spg14: pure logic of the live network radar — status classification, the UDP
 * open/limited/blocked distinction, the dual-branch decision, the ladder order per branch and the
 * profile matching that feeds the "suggested servers" button. No sockets, no Android.
 */
class NetworkRadarTest {

    private fun probe(status: RadarStatus, ms: Int? = null) = RadarProbe(status, ms)

    @Test
    fun classifyLatencyIntoHealthySlowAndBlocked() {
        assertEquals(RadarStatus.BLOCKED, NetworkRadarEvaluator.classify(false, null))
        assertEquals(RadarStatus.BLOCKED, NetworkRadarEvaluator.classify(true, null))
        assertEquals(RadarStatus.OK, NetworkRadarEvaluator.classify(true, 0))
        assertEquals(RadarStatus.OK, NetworkRadarEvaluator.classify(true, NetworkRadarEvaluator.OK_MAX_MS))
        assertEquals(RadarStatus.SLOW, NetworkRadarEvaluator.classify(true, NetworkRadarEvaluator.OK_MAX_MS + 1))
    }

    @Test
    fun udpDistinguishesOpenFromPortTargetedFiltering() {
        val ok = probe(RadarStatus.OK, 80)
        val slow = probe(RadarStatus.SLOW, 1500)
        val blocked = probe(RadarStatus.BLOCKED)

        assertEquals(UdpState.OK, NetworkRadarEvaluator.udpState(ok, ok))
        // DNS over UDP 53 answers while STUN 3478 is blocked: port-targeted UDP filtering.
        assertEquals(UdpState.LIMITED, NetworkRadarEvaluator.udpState(ok, blocked))
        // General UDP works while port 53 is filtered on its own: tunnels can still use UDP.
        assertEquals(UdpState.OK, NetworkRadarEvaluator.udpState(blocked, ok))
        assertEquals(UdpState.SLOW, NetworkRadarEvaluator.udpState(slow, ok))
        assertEquals(UdpState.SLOW, NetworkRadarEvaluator.udpState(ok, slow))
        assertEquals(UdpState.BLOCKED, NetworkRadarEvaluator.udpState(blocked, blocked))
    }

    @Test
    fun branchAndSummaryFollowTheThreeSignals() {
        val ok = probe(RadarStatus.OK, 100)
        val slow = probe(RadarStatus.SLOW, 1800)
        val blocked = probe(RadarStatus.BLOCKED)
        val udpOpen = UdpProbeResult(ok, ok)
        val udpLimited = UdpProbeResult(ok, blocked)
        val udpBlocked = UdpProbeResult(blocked, blocked)

        // UDP healthy branch.
        assertEquals(RadarBranch.UDP_HEALTHY, NetworkRadarEvaluator.branch(ok, udpOpen))
        assertEquals(RadarBranch.UDP_HEALTHY, NetworkRadarEvaluator.branch(slow, udpOpen))
        assertEquals(RadarSummary.UDP_OK, NetworkRadarEvaluator.summary(RadarBranch.UDP_HEALTHY))

        // UDP limited or blocked branch.
        assertEquals(RadarBranch.UDP_BLOCKED, NetworkRadarEvaluator.branch(ok, udpLimited))
        assertEquals(RadarBranch.UDP_BLOCKED, NetworkRadarEvaluator.branch(ok, udpBlocked))
        assertEquals(RadarSummary.UDP_BLOCKED_OR_LIMITED, NetworkRadarEvaluator.summary(RadarBranch.UDP_BLOCKED))

        // TCP 443 blocked: DNS tunnel branch whatever UDP says.
        assertEquals(RadarBranch.TCP_HARD, NetworkRadarEvaluator.branch(blocked, udpOpen))
        assertEquals(RadarBranch.TCP_HARD, NetworkRadarEvaluator.branch(blocked, udpBlocked))
        assertEquals(RadarSummary.TCP_HARD, NetworkRadarEvaluator.summary(RadarBranch.TCP_HARD))
    }

    @Test
    fun laddersMatchTheAgreedOrder() {
        assertEquals(
            listOf(LadderStep.AETHER_H3_STUN, LadderStep.HYSTERIA2, LadderStep.WIREGUARD, LadderStep.REALITY_TCP),
            NetworkRadarEvaluator.ladder(RadarBranch.UDP_HEALTHY)
        )
        assertEquals(
            listOf(
                LadderStep.VLESS_REALITY_TCP_DECOY222,
                LadderStep.WS_GRPC_SNI,
                LadderStep.PSIPHON_CDN,
                LadderStep.AETHER_H2
            ),
            NetworkRadarEvaluator.ladder(RadarBranch.UDP_BLOCKED)
        )
        assertEquals(listOf(LadderStep.DNS_TUNNEL), NetworkRadarEvaluator.ladder(RadarBranch.TCP_HARD))
        assertEquals(
            listOf(RadarBranch.UDP_HEALTHY, RadarBranch.UDP_BLOCKED, RadarBranch.TCP_HARD),
            NetworkRadarEvaluator.allBranches
        )
    }

    @Test
    fun radarResultDerivesBranchSummaryAndLadderFromItsProbes() {
        val ok = RadarProbe(RadarStatus.OK, 120)
        val blocked = RadarProbe(RadarStatus.BLOCKED)
        val result = RadarResult(tcp443 = ok, udp = UdpProbeResult(ok, blocked), ipv6 = blocked)

        assertEquals(UdpState.LIMITED, result.udp.state)
        assertEquals(120, result.udp.latencyMs)
        assertEquals(RadarBranch.UDP_BLOCKED, result.branch)
        assertEquals(RadarSummary.UDP_BLOCKED_OR_LIMITED, result.summary)
        assertEquals(NetworkRadarEvaluator.ladder(RadarBranch.UDP_BLOCKED), result.ladder)
        assertEquals(RadarStatus.BLOCKED, result.ipv6.status)
    }

    @Test
    fun serversAreMatchedToTheRecommendedBranch() {
        val reality = ProfileItem(configType = EConfigType.VLESS, security = "reality", network = "tcp", remarks = "Reality DE")
        val wsTls = ProfileItem(configType = EConfigType.VLESS, security = "tls", network = "ws", remarks = "WS TLS")
        val hy2 = ProfileItem(configType = EConfigType.HYSTERIA2, remarks = "Hy2")
        val wg = ProfileItem(configType = EConfigType.WIREGUARD, remarks = "WG")
        val masque = ProfileItem(configType = EConfigType.MASQUE, remarks = "MASQUE")
        val aetherH3 = ProfileItem(configType = EConfigType.AETHER, remarks = "Aether H3")
        val aetherH2 = ProfileItem(configType = EConfigType.AETHER, aetherTransport = "h2", remarks = "Aether H2")
        val quic = ProfileItem(configType = EConfigType.VLESS, security = "tls", network = "quic", remarks = "QUIC")
        val plain = ProfileItem(configType = EConfigType.SOCKS, remarks = "SOCKS")

        val all = listOf(
            "1" to reality, "2" to wsTls, "3" to hy2, "4" to wg, "5" to masque,
            "6" to aetherH3, "7" to aetherH2, "8" to quic, "9" to plain
        )

        // The UDP-healthy ladder ends with Reality TCP, so a Reality profile fits this branch too.
        assertEquals(
            listOf("1", "3", "4", "5", "6", "8"),
            NetworkRadarEvaluator.matchingProfiles(RadarBranch.UDP_HEALTHY, all).map { it.first }
        )
        assertEquals(
            listOf("1", "2", "7"),
            NetworkRadarEvaluator.matchingProfiles(RadarBranch.UDP_BLOCKED, all).map { it.first }
        )
        // The DNS tunnel branch is not a stored profile family, so it suggests no config.
        assertTrue(NetworkRadarEvaluator.matchingProfiles(RadarBranch.TCP_HARD, all).isEmpty())

        assertTrue(NetworkRadarEvaluator.matchesStep(LadderStep.REALITY_TCP, reality))
        assertTrue(NetworkRadarEvaluator.matchesStep(LadderStep.AETHER_H2, aetherH2))
        assertFalse(NetworkRadarEvaluator.matchesStep(LadderStep.AETHER_H3_STUN, aetherH2))
        assertFalse(NetworkRadarEvaluator.matchesStep(LadderStep.DNS_TUNNEL, reality))
    }

    @Test
    fun probeTargetsStayPublicAndBounded() {
        // The radar only ever touches standard public test endpoints; no user service is named here.
        assertEquals("1.1.1.1", NetworkRadar.TCP_HOST)
        assertEquals("8.8.8.8", NetworkRadar.TCP_HOST_FALLBACK)
        assertEquals(443, NetworkRadar.TCP_PORT)
        assertEquals("1.1.1.1", NetworkRadar.UDP_DNS_HOST)
        assertEquals(53, NetworkRadar.UDP_DNS_PORT)
        assertEquals("stun.cloudflare.com", NetworkRadar.STUN_HOST)
        assertEquals(3478, NetworkRadar.STUN_PORT)
        assertEquals("2606:4700:4700::1111", NetworkRadar.IPV6_TEST_ADDRESS)
        assertTrue(NetworkRadar.TCP_TIMEOUT_MS in 2000..4000)
        assertTrue(NetworkRadar.UDP_TIMEOUT_MS in 2000..4000)
        assertTrue(NetworkRadar.IPV6_TIMEOUT_MS in 2000..4000)
    }
}
