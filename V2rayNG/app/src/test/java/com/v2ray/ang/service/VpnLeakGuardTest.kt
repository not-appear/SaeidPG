package com.v2ray.ang.service

import com.v2ray.ang.AppConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG: ZERO IP / IPv6 leak guards on the VPN interface configuration.
 *  - IPv4: every public address (or 0.0.0.0/0) is routed into the TUN.
 *  - IPv6: on by default, every global unicast address (::/0 or 2000::/3) goes
 *    into the TUN; with IPv6 off the VPN network carries no IPv6 at all.
 *  - By default only our own package (com.saeid.saeidpg) is excluded from the VPN,
 *    and the builder never calls allowBypass().
 */
class VpnLeakGuardTest {

    @Test
    fun ipv6On_capturesAllGlobalIpv6InTheTun() {
        val plan = vpnRoutes(ipv6 = true, bypassLan = false)
        assertEquals(listOf("0.0.0.0" to 0), plan.ipv4Routes)
        assertEquals(listOf("::" to 0), plan.ipv6Routes)

        val lanBypass = vpnRoutes(ipv6 = true, bypassLan = true)
        assertEquals(listOf("2000::" to 3), lanBypass.ipv6Routes)
        // The LAN-bypass IPv4 list covers every public range (complement of LAN).
        assertTrue(lanBypass.ipv4Routes.contains("0.0.0.0" to 5))
        assertTrue(lanBypass.ipv4Routes.contains("8.0.0.0" to 7))
        assertTrue(lanBypass.ipv4Routes.contains("208.0.0.0" to 4))
        assertFalse(lanBypass.ipv4Routes.any { it.first == "0.0.0.0" && it.second == 0 })
        // Private LAN ranges stay out of the VPN (they never leave the local network).
        assertFalse(lanBypass.ipv4Routes.any { it.first.startsWith("192.168.") })
        assertFalse(lanBypass.ipv4Routes.any { it.first.startsWith("10.") })
    }

    @Test
    fun ipv6Off_takesNoIpv6RouteAtAll() {
        assertTrue(vpnRoutes(ipv6 = false, bypassLan = false).ipv6Routes.isEmpty())
        assertTrue(vpnRoutes(ipv6 = false, bypassLan = true).ipv6Routes.isEmpty())
        // IPv4 stays fully captured.
        assertEquals(listOf("0.0.0.0" to 0), vpnRoutes(ipv6 = false, bypassLan = false).ipv4Routes)
    }

    @Test
    fun defaultPolicy_excludesOnlyOwnPackage() {
        val self = "com.saeid.saeidpg"
        val policy = vpnAppPolicy(
            selfPackageName = self,
            perAppProxy = false,
            selectedApps = null,
            bypassApps = false
        )
        assertEquals(listOf(self), policy.disallowed)
        assertTrue(policy.allowed.isEmpty())
    }

    @Test
    fun perAppModes_alwaysKeepOwnPackageOutOfTheTunnel() {
        val self = "com.saeid.saeidpg"
        // Per-app proxy on but nothing selected: same as off.
        val emptySelection = vpnAppPolicy(self, perAppProxy = true, selectedApps = emptySet(), bypassApps = false)
        assertEquals(listOf(self), emptySelection.disallowed)
        // Bypass mode: the selected apps plus self are excluded.
        val bypass = vpnAppPolicy(self, perAppProxy = true, selectedApps = setOf("org.example.app"), bypassApps = true)
        assertTrue(self in bypass.disallowed)
        assertTrue("org.example.app" in bypass.disallowed)
        assertTrue(bypass.allowed.isEmpty())
        // Proxy mode: only the selected apps are allowed; self is never allowed.
        val only = vpnAppPolicy(self, perAppProxy = true, selectedApps = setOf("org.example.app", self), bypassApps = false)
        assertEquals(listOf("org.example.app"), only.allowed)
        assertEquals(listOf(self), only.disallowed)
    }

    @Test
    fun vpnBuilderSource_neverAllowsBypass() {
        // The one place that builds the VpnService.Builder must not call allowBypass().
        val candidates = listOf(
            File("src/main/java/com/v2ray/ang/service/CoreVpnService.kt"),
            File("V2rayNG/app/src/main/java/com/v2ray/ang/service/CoreVpnService.kt"),
        )
        val source = candidates.firstOrNull { it.exists() }?.readText()
        assertTrue(source != null, "CoreVpnService.kt not found from ${File("").absolutePath}")
        assertFalse(source!!.contains(".allowBypass("), "the VPN builder must never call allowBypass()")
        assertTrue(source.contains("builder.addRoute("), "routes must be added to the VPN builder")
        // The default branch of the app policy is the self package.
        assertTrue(source.contains("BuildConfig.APPLICATION_ID"))
    }
}
