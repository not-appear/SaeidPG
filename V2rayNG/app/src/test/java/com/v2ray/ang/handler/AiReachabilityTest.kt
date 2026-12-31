package com.v2ray.ang.handler

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg12: the opt-in AI services reachability check of Diagnostics. Tested here: how ChatGPT, Claude and
 * Gemini answers are classified, that a probe without a running tunnel sends nothing, and — by reading the source —
 * that every probe is dialled through the loopback tunnel proxy and never direct.
 */
class AiReachabilityTest {

    private fun source(relativeUnderSrcMain: String): String {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $relativeUnderSrcMain: ${candidates.map { it.absolutePath }}")
    }

    @Test
    fun answersAreClassifiedAsReachableBlockedOrError() {
        assertEquals(AiReachability.Status.REACHABLE, AiReachability.classify(200))
        assertEquals(AiReachability.Status.REACHABLE, AiReachability.classify(204))
        assertEquals(AiReachability.Status.REACHABLE, AiReachability.classify(302))
        // 403/451/429: the service answered and refused — e.g. an exit IP or region flagged, not a dead network.
        assertEquals(AiReachability.Status.BLOCKED, AiReachability.classify(403))
        assertEquals(AiReachability.Status.BLOCKED, AiReachability.classify(451))
        assertEquals(AiReachability.Status.BLOCKED, AiReachability.classify(429))
        // No answer at all, or the service failing, is an error.
        assertEquals(AiReachability.Status.ERROR, AiReachability.classify(null))
        assertEquals(AiReachability.Status.ERROR, AiReachability.classify(500))
        assertEquals(AiReachability.Status.ERROR, AiReachability.classify(503))
    }

    @Test
    fun theServicesAreNamedFromTheirUrls() {
        assertEquals("ChatGPT", AiReachability.serviceName("https://chatgpt.com/"))
        assertEquals("ChatGPT", AiReachability.serviceName("https://ws.chatgpt.com/"))
        assertEquals("Claude", AiReachability.serviceName("https://claude.ai/"))
        assertEquals("Gemini", AiReachability.serviceName("https://gemini.google.com/"))
        assertEquals("example.org", AiReachability.serviceName("https://www.example.org/"))
    }

    @Test
    fun aProbeNeedsTheRunningTunnelPortAndOtherwiseSendsNothing() = runBlocking {
        assertFalse(AiReachability.canProbe(0))
        assertFalse(AiReachability.canProbe(-1))
        assertTrue(AiReachability.canProbe(10809))
        // No proxy port: no request is sent and the result is an error, never a direct attempt.
        val result = AiReachability.probe(0, "https://chatgpt.com/")
        assertEquals(AiReachability.Status.ERROR, result.status)
        assertNull(result.httpCode)
        assertEquals("ChatGPT", result.service)
        // A non-HTTPS URL is refused the same way.
        val insecure = AiReachability.probe(10809, "http://chatgpt.com/")
        assertEquals(AiReachability.Status.ERROR, insecure.status)
        assertTrue(AiReachability.checkAll(0, ProbeEndpoints.AI_FALLBACK).all { it.status == AiReachability.Status.ERROR })
        // Nothing to check is not "all reachable".
        assertFalse(AiReachability.allReachable(emptyList()))
        assertTrue(AiReachability.allReachable(listOf(AiReachability.Result("ChatGPT", "https://chatgpt.com/", AiReachability.Status.REACHABLE, 200))))
    }

    @Test
    fun theAiChecksComeFromTheLiveProbeEndpointsWithABundledFallback() {
        assertEquals(
            listOf("https://chatgpt.com/", "https://claude.ai/", "https://gemini.google.com/"),
            ProbeEndpoints.AI_FALLBACK,
        )
        assertTrue(ProbeEndpoints.AI_FALLBACK.all { ProbeEndpoints.isValidProbeUrl(it) })
        val doc = """
            {
              "version": 1,
              "updated_at": "2026-12-31",
              "silent_tunnel": ["https://cp.cloudflare.com/generate_204"],
              "ai_checks": ["https://chatgpt.com/", "https://claude.ai/", "http://bad.example/", "https://chatgpt.com/", "not a url"]
            }
        """.trimIndent()
        assertEquals(listOf("https://chatgpt.com/", "https://claude.ai/"), ProbeEndpoints.parseAiChecks(doc))
        assertNull(ProbeEndpoints.parseAiChecks(null))
        assertNull(ProbeEndpoints.parseAiChecks("not json"))
        assertNull(ProbeEndpoints.parseAiChecks("""{"version":1}"""))
        // The repository's probe-endpoints.json names all three AI services.
        val preset = listOf(
            File("../../presets/probe-endpoints.json"),
            File("../../../presets/probe-endpoints.json"),
            File("presets/probe-endpoints.json"),
        ).firstOrNull { it.isFile }?.readText()
        val ai = ProbeEndpoints.parseAiChecks(preset)
        assertTrue(ai != null && ai.size >= 3)
        assertTrue(ai!!.any { it.contains("chatgpt.com") } && ai.any { it.contains("claude.ai") } && ai.any { it.contains("gemini.google.com") })
    }

    @Test
    fun theProbeSourceOnlyEverBuildsALoopbackTunnelProxyClient() {
        val src = source("java/com/v2ray/ang/handler/AiReachability.kt")
        // The one client is a proxy on the loopback tunnel port…
        assertTrue(src.contains("Proxy.Type.HTTP"))
        assertTrue(src.contains("AppConfig.LOOPBACK"))
        assertTrue(src.contains(".proxy(proxy)"))
        // …and there is no direct path anywhere in it.
        assertFalse(src.contains("NO_PROXY"), "the AI probe must never bypass the tunnel")
        assertFalse(src.contains("ProxySelector"), "no system proxy selector may reroute the probe")
        assertFalse(src.contains("InetAddress.getByName"))
        assertFalse(src.contains("Socket("))
        // Only the one tunnel client is built (no second, direct client).
        assertEquals(1, Regex("""OkHttpClient\.Builder\(\)""").findAll(src).count())
        // The screen refuses to run the check without a running service and a local proxy port.
        val screen = source("java/com/v2ray/ang/ui/mobile/DiagnosticsActivity.kt")
        assertTrue(screen.contains("CoreServiceManager.isServiceRunning()"))
        assertTrue(screen.contains("SettingsManager.getHttpPort()"))
        assertTrue(screen.contains("aiNeedConnection = true"))
        assertTrue(screen.contains("AiReachability.checkAll("))
    }
}
