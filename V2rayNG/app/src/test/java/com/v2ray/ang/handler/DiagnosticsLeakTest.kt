package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** SaeidPG: diagnostics helpers — IP parsing and redaction of copied reports. */
class DiagnosticsLeakTest {

    @Test
    fun parseIp_readsJsonAndBareAddresses() {
        assertEquals("185.12.34.56", DiagnosticsManager.parseIp("""{"ip":"185.12.34.56","country":"DE"}"""))
        assertEquals("185.12.34.56", DiagnosticsManager.parseIp(" 185.12.34.56\n"))
        assertEquals("2a02:6b8::feed:0ff", DiagnosticsManager.parseIp("2a02:6b8::feed:0ff"))
        assertEquals(null, DiagnosticsManager.parseIp(""))
        assertEquals(null, DiagnosticsManager.parseIp(null))
        assertEquals(null, DiagnosticsManager.parseIp("<html>error</html>"))
    }

    @Test
    fun redactIps_hidesIpv4AndIpv6InCopiedReports() {
        val report = "Tunnel / exit IP: OK (Fetch through proxy: reachable · Exit IP: 185.12.34.56)\n" +
            "IPv4 exit: 185.12.34.56 · IPv6 exit: 2a02:6b8::feed:0ff · Tunnel DNS: reachable"
        val redacted = DiagnosticsManager.redactIps(report)
        assertFalse(redacted.contains("185.12.34.56"))
        assertFalse(redacted.contains("2a02:6b8::feed:0ff"))
        assertTrue(redacted.contains("[IP hidden]"))
        // Verdict words and counts stay readable.
        assertTrue(redacted.contains("Tunnel DNS: reachable"))
    }
}
