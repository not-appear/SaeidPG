package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * SaeidPG 2.4.9-Spg6: the clean-IP auto-rotate state machine (default OFF, On fail & Periodic guards,
 * >= 2 IP guard) and applying a clean IP through the reversible Cloudflare snapshot.
 */
class CleanIpAutoRotateTest {

    private fun result(ip: String, latency: Long, family: IpFamily = IpFamily.of(ip)) =
        CleanIpResult(ip, latency, family, 1_000L)

    private val cleanResults = listOf(
        result("104.16.0.3", 90L),
        result("104.16.0.1", 30L),
        result("104.16.0.2", 60L),
        result("2606:4700::1", 80L),
    )

    private val now = 2_000_000L

    private fun rotate(decision: CleanIpRotateDecision): CleanIpRotateDecision.Rotate {
        assertTrue(decision is CleanIpRotateDecision.Rotate, "expected Rotate, got $decision")
        return decision as CleanIpRotateDecision.Rotate
    }

    private fun hold(decision: CleanIpRotateDecision): String {
        assertTrue(decision is CleanIpRotateDecision.Hold, "expected Hold, got $decision")
        return (decision as CleanIpRotateDecision.Hold).reason
    }

    // ---- default OFF ----

    @Test
    fun autoRotateIsStrictlyOffByDefault() {
        val state = CleanIpAutoRotateState()
        assertFalse(state.enabled)
        assertEquals(CleanIpRotateMode.ON_FAIL, state.mode)
        assertEquals(30, state.intervalMinutes)
        assertNull(state.lastRotatedIp)
        assertEquals(0L, state.lastRotatedAtMillis)
        assertEquals(
            CleanIpAutoRotate.REASON_DISABLED,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now, CleanIpRotateTrigger.TUNNEL_FAILED)),
        )
        assertEquals(
            CleanIpAutoRotate.REASON_DISABLED,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
    }

    // ---- >= 2 clean IP guard ----

    @Test
    fun fewerThanTwoCleanIpsNeverRotates() {
        val enabled = CleanIpAutoRotateState(enabled = true)
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_ENOUGH_CLEAN_IPS,
            hold(CleanIpAutoRotate.decide(enabled, emptyList(), now, CleanIpRotateTrigger.TUNNEL_FAILED)),
        )
        val oneClean = listOf(result("104.16.0.1", 40L), result("104.16.0.2", -1L))
        assertEquals(1, CleanIpAutoRotate.eligibleCleanIps(oneClean).size)
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_ENOUGH_CLEAN_IPS,
            hold(CleanIpAutoRotate.decide(enabled, oneClean, now, CleanIpRotateTrigger.TUNNEL_FAILED)),
        )
        val periodic = enabled.copy(mode = CleanIpRotateMode.PERIODIC, lastRotatedAtMillis = 1L)
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_ENOUGH_CLEAN_IPS,
            hold(CleanIpAutoRotate.decide(periodic, oneClean, now, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
        // Failed probes never count as clean IPs.
        val failuresOnly = (1..5).map { result("104.16.1.$it", -1L) }
        assertTrue(CleanIpAutoRotate.eligibleCleanIps(failuresOnly).isEmpty())
    }

    @Test
    fun theEligibleListIsSortedFastestFirstAndDeduplicated() {
        val messy = listOf(
            result("104.16.0.1", 90L),
            result("104.16.0.1", 25L),
            result("104.16.0.2", 40L),
            result("104.16.0.3", -1L),
        )
        val eligible = CleanIpAutoRotate.eligibleCleanIps(messy)
        assertEquals(listOf("104.16.0.1", "104.16.0.2"), eligible.map { it.ip })
        assertEquals(25L, eligible.first().latencyMillis)
    }

    // ---- On fail ----

    @Test
    fun onFailRotatesToTheNextCleanIpOnTunnelFailure() {
        val state = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.ON_FAIL, index = 0)
        val decision = rotate(CleanIpAutoRotate.decide(state, cleanResults, now, CleanIpRotateTrigger.TUNNEL_FAILED))
        // Sorted: 0=104.16.0.1 (30ms), 1=104.16.0.2 (60ms), 2=2606:4700::1 (80ms), 3=104.16.0.3 (90ms).
        assertEquals("104.16.0.2", decision.next.ip)
        assertEquals(1, decision.nextIndex)
        assertEquals(1, decision.newState.index)
        assertEquals(now, decision.newState.lastRotatedAtMillis)
        assertEquals("104.16.0.2", decision.newState.lastRotatedIp)
        assertTrue(decision.newState.enabled)
    }

    @Test
    fun onFailHasACooldownBetweenRotations() {
        val state = CleanIpAutoRotateState(enabled = true, index = 1, lastRotatedAtMillis = now)
        assertEquals(
            CleanIpAutoRotate.REASON_COOLDOWN,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now + 5_000L, CleanIpRotateTrigger.TUNNEL_FAILED)),
        )
        assertEquals(
            CleanIpAutoRotate.REASON_COOLDOWN,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now + 14_999L, CleanIpRotateTrigger.TUNNEL_FAILED)),
        )
        val due = rotate(
            CleanIpAutoRotate.decide(state, cleanResults, now + CleanIpAutoRotate.FAIL_COOLDOWN_MILLIS, CleanIpRotateTrigger.TUNNEL_FAILED)
        )
        assertEquals(2, due.nextIndex)
        assertEquals("2606:4700::1", due.next.ip)
    }

    @Test
    fun onFailIgnoresPeriodicTicks() {
        val state = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.ON_FAIL, lastRotatedAtMillis = now - 10_000_000L)
        assertEquals(
            CleanIpAutoRotate.REASON_MODE_MISMATCH,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
    }

    @Test
    fun onFailCyclesThroughEveryCleanIpAndWrapsAround() {
        var state = CleanIpAutoRotateState(enabled = true, index = 0)
        state = rotate(CleanIpAutoRotate.decide(state, cleanResults, now, CleanIpRotateTrigger.TUNNEL_FAILED)).newState
        state = rotate(CleanIpAutoRotate.decide(state, cleanResults, now + 20_000L, CleanIpRotateTrigger.TUNNEL_FAILED)).newState
        state = rotate(CleanIpAutoRotate.decide(state, cleanResults, now + 40_000L, CleanIpRotateTrigger.TUNNEL_FAILED)).newState
        assertEquals(3, state.index)
        val wrapped = rotate(CleanIpAutoRotate.decide(state, cleanResults, now + 60_000L, CleanIpRotateTrigger.TUNNEL_FAILED))
        assertEquals(0, wrapped.nextIndex)
        assertEquals("104.16.0.1", wrapped.next.ip)
    }

    // ---- Periodic ----

    @Test
    fun periodicWaitsForAFullIntervalSinceTheBaseline() {
        val base = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.PERIODIC, intervalMinutes = 15)
        // No rotation yet: never due before one full interval from the baseline.
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_DUE,
            hold(CleanIpAutoRotate.decide(base, cleanResults, now, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
        val startedAt = now
        val baseline = base.copy(lastRotatedAtMillis = startedAt)
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_DUE,
            hold(CleanIpAutoRotate.decide(baseline, cleanResults, startedAt + 14 * 60_000L, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
        val due = rotate(
            CleanIpAutoRotate.decide(baseline, cleanResults, startedAt + 15 * 60_000L, CleanIpRotateTrigger.PERIODIC_TICK)
        )
        assertEquals(1, due.nextIndex)
        assertEquals(startedAt + 15 * 60_000L, due.newState.lastRotatedAtMillis)
        // The next rotation needs another full interval since the last rotation.
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_DUE,
            hold(CleanIpAutoRotate.decide(due.newState, cleanResults, startedAt + 29 * 60_000L, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
        val second = rotate(
            CleanIpAutoRotate.decide(due.newState, cleanResults, startedAt + 30 * 60_000L, CleanIpRotateTrigger.PERIODIC_TICK)
        )
        assertEquals(2, second.nextIndex)
    }

    @Test
    fun periodicIntervalsAreOnly15_30_60AndFallBackTo30() {
        assertEquals(listOf(15, 30, 60), CleanIpAutoRotate.ALLOWED_INTERVALS_MINUTES)
        assertEquals(15, CleanIpAutoRotate.normalizeInterval(15))
        assertEquals(30, CleanIpAutoRotate.normalizeInterval(30))
        assertEquals(60, CleanIpAutoRotate.normalizeInterval(60))
        assertEquals(30, CleanIpAutoRotate.normalizeInterval(0))
        assertEquals(30, CleanIpAutoRotate.normalizeInterval(7))
        assertEquals(30, CleanIpAutoRotate.normalizeInterval(61))

        // An invalid stored interval behaves as the 30-minute default.
        val state = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.PERIODIC, intervalMinutes = 7, lastRotatedAtMillis = now)
        assertEquals(
            CleanIpAutoRotate.REASON_NOT_DUE,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now + 20 * 60_000L, CleanIpRotateTrigger.PERIODIC_TICK)),
        )
        rotate(CleanIpAutoRotate.decide(state, cleanResults, now + 30 * 60_000L, CleanIpRotateTrigger.PERIODIC_TICK))
    }

    @Test
    fun periodicIgnoresTunnelFailureTriggers() {
        val state = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.PERIODIC, lastRotatedAtMillis = now - 10_000_000L)
        assertEquals(
            CleanIpAutoRotate.REASON_MODE_MISMATCH,
            hold(CleanIpAutoRotate.decide(state, cleanResults, now, CleanIpRotateTrigger.TUNNEL_FAILED)),
        )
    }

    @Test
    fun modeParsingFallsBackToOnFail() {
        assertEquals(CleanIpRotateMode.PERIODIC, CleanIpRotateMode.parse("periodic"))
        assertEquals(CleanIpRotateMode.ON_FAIL, CleanIpRotateMode.parse("on_fail"))
        assertEquals(CleanIpRotateMode.ON_FAIL, CleanIpRotateMode.parse("nonsense"))
        assertEquals(CleanIpRotateMode.ON_FAIL, CleanIpRotateMode.parse(null))
    }

    // ---- applying a clean IP through the reversible snapshot ----

    private fun originalProfile() = ProfileItem.create(EConfigType.VLESS).apply {
        remarks = "cfg"
        server = "cdn.example.com"
        serverPort = "443"
        password = "11111111-2222-3333-4444-555555555555"
        security = "tls"
        sni = "cdn.example.com"
        network = "ws"
        dialMode = "original.dial"
        finalMask = """{"tcp":[{"type":"fragment"}]}"""
        echConfigList = "ORIGINAL_ECH"
        fingerPrint = "firefox"
    }

    @Test
    fun applyingAnIpv4CleanIpUsesMode1AndKeepsTheOriginalSnapshot() {
        val original = originalProfile()
        val applied = CleanIpApply.applyToProfile(original, "104.16.1.5")
        assertNotNull(applied)
        applied!!
        assertEquals("104.16.1.5", applied.server)
        assertEquals("Decoy222.auto.chatgpt.com", applied.dialMode)
        assertEquals(CloudflareDialModePreset.MODE_IPV4_DECOY, applied.cfDialModeMode)
        assertEquals(true, applied.cfDialModeEnabled)
        assertEquals("104.16.1.5", applied.cfDialModeIpv4)
        assertEquals(CloudflareDialModePreset.SOURCE_PROFILE, applied.cfDialModeSource)
        // The snapshot holds the untouched original address and friends.
        assertEquals("cdn.example.com", applied.cfDialModeOriginal?.server)
        assertEquals("original.dial", applied.cfDialModeOriginal?.dialMode)
        assertEquals("104.16.1.5", CleanIpApply.activeCleanIp(applied))
    }

    @Test
    fun rotatingToOtherCleanIpsNeverOverwritesTheOriginalSnapshotAndOffRestoresIt() {
        val original = originalProfile()
        val first = CleanIpApply.applyToProfile(original, "104.16.1.5")!!
        val second = CleanIpApply.applyToProfile(first, "104.16.2.6")!!
        assertEquals("104.16.2.6", second.server)
        assertEquals("cdn.example.com", second.cfDialModeOriginal?.server)
        assertEquals("original.dial", second.cfDialModeOriginal?.dialMode)

        val third = CleanIpApply.applyToProfile(second, "2606:4700::1")!!
        assertEquals(CloudflareDialModePreset.MODE_IPV6_OOB, third.cfDialModeMode)
        assertEquals("2606:4700::1", third.server)
        assertEquals("oob.0", third.dialMode)
        assertEquals("104.16.2.6", third.cfDialModeIpv4)
        assertEquals("2606:4700::1", third.cfDialModeIpv6)
        assertEquals("cdn.example.com", third.cfDialModeOriginal?.server)
        assertEquals("original.dial", third.cfDialModeOriginal?.dialMode)
        assertEquals("firefox", third.cfDialModeOriginal?.fingerPrint)
        assertEquals("2606:4700::1", CleanIpApply.activeCleanIp(third))

        // Turning the Cloudflare preset off restores the original address byte-for-byte.
        val restored = (CloudflareDialModePreset.setProfile(third, enabled = false) as CloudflareDialModePreset.ProfileOutcome.Updated).profile
        assertEquals(original.server, restored.server)
        assertEquals(original.dialMode, restored.dialMode)
        assertEquals(original.finalMask, restored.finalMask)
        assertEquals(original.echConfigList, restored.echConfigList)
        assertEquals(original.fingerPrint, restored.fingerPrint)
        assertNull(restored.cfDialModeEnabled)
        assertNull(restored.cfDialModeOriginal)
    }

    @Test
    fun applyingKeepsTheDecoyDomainAndThePresetSource() {
        val original = originalProfile()
        val withDomain = (CloudflareDialModePreset.setProfile(
            original, enabled = true, mode = CloudflareDialModePreset.MODE_IPV4_DECOY,
            source = CloudflareDialModePreset.SOURCE_SUBSCRIPTION, domain = "github.com",
        ) as CloudflareDialModePreset.ProfileOutcome.Updated).profile
        assertEquals("Decoy222.auto.github.com", withDomain.dialMode)

        val applied = CleanIpApply.applyToProfile(withDomain, "104.16.9.9")!!
        assertEquals("104.16.9.9", applied.server)
        assertEquals("Decoy222.auto.github.com", applied.dialMode)
        assertEquals(CloudflareDialModePreset.SOURCE_SUBSCRIPTION, applied.cfDialModeSource)
        assertEquals("cdn.example.com", applied.cfDialModeOriginal?.server)
    }

    @Test
    fun invalidIpsAndIneligibleConfigsAreRejected() {
        val original = originalProfile()
        assertNull(CleanIpApply.applyToProfile(original, "not-an-ip"))
        assertNull(CleanIpApply.applyToProfile(original, "999.1.1.1"))
        assertNull(CleanIpApply.target(null))
        assertNull(CleanIpApply.target(""))
        val aether = ProfileItem.create(EConfigType.AETHER)
        assertNull(CleanIpApply.applyToProfile(aether, "104.16.1.5"))
        assertNull(CleanIpApply.activeCleanIp(original))
        assertEquals("v4", CleanIpApply.target("104.16.1.5")!!.family.label)
        assertEquals("v6", CleanIpApply.target("[2606:4700::1]")!!.family.label)
        assertEquals(CloudflareDialModePreset.MODE_IPV6_OOB, CleanIpApply.modeFor(IpFamily.V6))
        assertEquals(CloudflareDialModePreset.MODE_IPV4_DECOY, CleanIpApply.modeFor(IpFamily.V4))
    }
}
