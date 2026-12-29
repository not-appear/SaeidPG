package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg8: per-config Auto-Rotate (inside the config's Cloudflare dialMode dialog/editor)
 * and the real-data 204 health probe that detects a Silent Tunnel (connected, no data) after two
 * consecutive failed probes and triggers the On-fail rotation.
 */
class SilentTunnelProbeTest {

    private fun source(relativeUnderSrcMain: String): String {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    private fun clean(ip: String, latency: Long) = CleanIpResult(ip, latency, IpFamily.V4, 1000L)

    @Test
    fun probeEndpointsParseLiveJsonAndFallBackOffline() {
        val json = """
            {
              "version": 1,
              "updated_at": "2026-12-29",
              "silent_tunnel": [
                "https://cp.cloudflare.com/generate_204",
                "https://www.gstatic.com/generate_204",
                "not-a-url",
                "http://insecure.example/generate_204"
              ],
              "ai_checks": ["https://chatgpt.com/"]
            }
        """.trimIndent()
        val parsed = ProbeEndpoints.parse(json)
        assertNotNull(parsed)
        assertEquals(
            listOf("https://cp.cloudflare.com/generate_204", "https://www.gstatic.com/generate_204"),
            parsed
        )
        assertNull(ProbeEndpoints.parse("{}"))
        assertNull(ProbeEndpoints.parse("not json"))
        assertTrue(ProbeEndpoints.FALLBACK.isNotEmpty())
        assertTrue(ProbeEndpoints.FALLBACK.all { ProbeEndpoints.isValidProbeUrl(it) })
        assertFalse(ProbeEndpoints.isValidProbeUrl("http://example.com/generate_204"))
        assertFalse(ProbeEndpoints.isValidProbeUrl(""))
        // Round-robin over a list, falling back when empty.
        assertEquals(ProbeEndpoints.FALLBACK[0], ProbeEndpoints.pick(emptyList(), 0))
        assertEquals("https://a.example/204", ProbeEndpoints.pick(listOf("https://a.example/204"), 3))
    }

    @Test
    fun twoConsecutiveFailedProbesDetectSilentTunnelAndOneSuccessResetsTheStreak() {
        val detector = SilentTunnelDetector()
        assertEquals(2, SilentTunnelDetector.DEFAULT_THRESHOLD)
        assertFalse(detector.recordFailure(), "one failure is not enough")
        assertTrue(detector.recordFailure(), "two consecutive failures mean connected-but-no-data")
        // The streak resets after a detected failure.
        assertEquals(0, detector.failures)
        assertFalse(detector.recordFailure())
        detector.recordSuccess()
        assertEquals(0, detector.failures)
        assertFalse(detector.recordFailure(), "a success resets the streak")
        detector.reset()
        assertEquals(0, detector.failures)
    }

    @Test
    fun dataProbeFailureRotatesOnlyInOnFailModeWithCooldownAndTwoCleanIps() {
        val results = listOf(clean("104.16.1.1", 40), clean("104.16.1.2", 70))
        val enabled = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.ON_FAIL, lastRotatedAtMillis = 0L)
        val decision = CleanIpAutoRotate.decide(enabled, results, 100_000L, CleanIpRotateTrigger.DATA_PROBE_FAILED)
        assertTrue(decision is CleanIpRotateDecision.Rotate)
        assertEquals("104.16.1.2", (decision as CleanIpRotateDecision.Rotate).next.ip)

        // Default OFF: never rotates.
        val off = CleanIpAutoRotate.decide(CleanIpAutoRotateState(), results, 100_000L, CleanIpRotateTrigger.DATA_PROBE_FAILED)
        assertEquals(CleanIpAutoRotate.REASON_DISABLED, (off as CleanIpRotateDecision.Hold).reason)
        // Fewer than 2 clean IPs: hold.
        val one = CleanIpAutoRotate.decide(enabled, listOf(clean("104.16.1.1", 40)), 100_000L, CleanIpRotateTrigger.DATA_PROBE_FAILED)
        assertEquals(CleanIpAutoRotate.REASON_NOT_ENOUGH_CLEAN_IPS, (one as CleanIpRotateDecision.Hold).reason)
        // Periodic mode: a probe failure does not rotate.
        val periodic = CleanIpAutoRotate.decide(enabled.copy(mode = CleanIpRotateMode.PERIODIC), results, 100_000L, CleanIpRotateTrigger.DATA_PROBE_FAILED)
        assertEquals(CleanIpAutoRotate.REASON_MODE_MISMATCH, (periodic as CleanIpRotateDecision.Hold).reason)
        // Cooldown after a recent rotation.
        val cooling = CleanIpAutoRotate.decide(enabled.copy(lastRotatedAtMillis = 95_000L), results, 100_000L, CleanIpRotateTrigger.DATA_PROBE_FAILED)
        assertEquals(CleanIpAutoRotate.REASON_COOLDOWN, (cooling as CleanIpRotateDecision.Hold).reason)
    }

    @Test
    fun perConfigAutoRotateOverridesTheGlobalScannerSettingAndDefaultsOff() {
        val globalOff = CleanIpAutoRotateState()
        val globalOn = CleanIpAutoRotateState(enabled = true, mode = CleanIpRotateMode.PERIODIC, intervalMinutes = 60)

        val fresh = ProfileItem.create(EConfigType.VLESS)
        assertNull(fresh.cfAutoRotateEnabled)
        assertFalse(fresh.effectiveAutoRotate(globalOff).enabled, "auto-rotate is OFF by default")
        val inherited = fresh.effectiveAutoRotate(globalOn)
        assertTrue(inherited.enabled)
        assertEquals(CleanIpRotateMode.PERIODIC, inherited.mode)
        assertEquals(60, inherited.intervalMinutes)

        val configured = fresh.copy(
            cfAutoRotateEnabled = true,
            cfAutoRotateMode = CleanIpRotateMode.ON_FAIL.key,
            cfAutoRotateIntervalMin = 15,
        )
        val effective = configured.effectiveAutoRotate(globalOff)
        assertTrue(effective.enabled, "per-config ON works with the global scanner toggle off")
        assertEquals(CleanIpRotateMode.ON_FAIL, effective.mode)
        assertEquals(15, effective.intervalMinutes)

        val disabledForConfig = fresh.copy(cfAutoRotateEnabled = false)
        assertFalse(disabledForConfig.effectiveAutoRotate(globalOn).enabled,
            "per-config OFF overrides the global scanner toggle")
    }

    @Test
    fun probeIsRoutedThroughTheLocalTunnelAndControlsSitInsideTheDialModeEditor() {
        val runtime = source("java/com/v2ray/ang/handler/CleanIpAutoRotateRuntime.kt")
        assertTrue(runtime.contains("SilentTunnelProbe.probe(port, url)"))
        assertTrue(runtime.contains("SettingsManager.getSocksPort()"), "probe goes through the app's local SOCKS tunnel")
        assertTrue(runtime.contains("CleanIpRotateTrigger.DATA_PROBE_FAILED"))
        assertTrue(runtime.contains("PROBE_INTERVAL_MILLIS = 15_000L"))
        assertTrue(runtime.contains("ProbeEndpointsStore.refresh()"), "live probe-endpoints.json is wired with offline fallback")
        assertTrue(runtime.contains("ProbeEndpointsStore.cached()"))
        assertTrue(runtime.contains("fun setProfileAutoRotate("))
        assertTrue(runtime.contains("effectiveAutoRotate(global)"))

        val probe = source("java/com/v2ray/ang/handler/SilentTunnelProbe.kt")
        assertTrue(probe.contains("Proxy.Type.SOCKS"))
        assertTrue(probe.contains("AppConfig.LOOPBACK"))
        assertFalse(probe.contains("Proxy.NO_PROXY"))

        val ui = source("java/com/v2ray/ang/ui/mobile/compose/CloudflareDialModeUi.kt")
        assertTrue(ui.contains("onAutoRotateEnabledChange"))
        assertTrue(ui.contains("clean_ip_auto_rotate_title"))
        assertTrue(ui.contains("CleanIpRotateMode.ON_FAIL"))
        assertTrue(ui.contains("CleanIpRotateMode.PERIODIC"))
        val base = source("java/com/v2ray/ang/ui/mobile/server/BaseServerActivity.kt")
        assertTrue(base.contains("onAutoRotateEnabledChange = { state.cfAutoRotateEnabled = it }"))
        val mainScreen = source("java/com/v2ray/ang/ui/mobile/main/component/MainScreen.kt")
        assertTrue(mainScreen.contains("onApplyAutoRotate"))
        assertTrue(mainScreen.contains("MainAction.SetCloudflareAutoRotate"))
        val serverState = source("java/com/v2ray/ang/ui/mobile/server/ServerUiState.kt")
        assertTrue(serverState.contains("cfAutoRotateEnabled = cfAutoRotateEnabled"))
    }
}
