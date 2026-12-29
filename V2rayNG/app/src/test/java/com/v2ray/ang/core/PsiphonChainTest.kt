package com.v2ray.ang.core

import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg8: general "Chain through Psiphon" for regular configs using the already bundled
 * stock libpsiphon-tunnel-core.so: config JSON (stock fields only), mode filters, region validation,
 * Xray SOCKS-chain injection, and the factual stock-vs-fork capability notes.
 */
class PsiphonChainTest {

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
    fun modesAndRegionAreNormalizedAndValidated() {
        assertEquals(PsiphonChain.MODE_AUTO, PsiphonChain.normalizedMode(null))
        assertEquals(PsiphonChain.MODE_AUTO, PsiphonChain.normalizedMode("bogus"))
        assertEquals(PsiphonChain.MODE_CDN, PsiphonChain.normalizedMode("CDN"))
        assertEquals(PsiphonChain.MODE_DIRECT, PsiphonChain.normalizedMode(" direct "))
        assertEquals("Automatic", PsiphonChain.modeLabel(null))
        assertEquals("CDN fronting only", PsiphonChain.modeLabel(PsiphonChain.MODE_CDN))
        assertEquals("Direct only", PsiphonChain.modeLabel(PsiphonChain.MODE_DIRECT))
        assertEquals(listOf(PsiphonChain.MODE_AUTO, PsiphonChain.MODE_CDN, PsiphonChain.MODE_DIRECT), PsiphonChain.MODES)

        assertNull(PsiphonChain.normalizeRegion(null))
        assertNull(PsiphonChain.normalizeRegion("  "))
        assertNull(PsiphonChain.normalizeRegion("USA"))
        assertNull(PsiphonChain.normalizeRegion("1A"))
        assertEquals("US", PsiphonChain.normalizeRegion("us"))
        assertEquals("DE", PsiphonChain.normalizeRegion(" De "))
        assertTrue(PsiphonChain.isValidRegion(""))
        assertTrue(PsiphonChain.isValidRegion("ir"))
        assertFalse(PsiphonChain.isValidRegion("Iran"))
    }

    @Test
    fun modeLimitsOnlyExposeStockTunnelProtocolFilters() {
        assertNull(PsiphonChain.protocolLimits(PsiphonChain.MODE_AUTO), "Automatic adds no LimitTunnelProtocols")
        assertEquals(PsiphonChain.CDN_FRONTING_PROTOCOLS, PsiphonChain.protocolLimits(PsiphonChain.MODE_CDN))
        assertEquals(PsiphonChain.DIRECT_ONLY_PROTOCOLS, PsiphonChain.protocolLimits(PsiphonChain.MODE_DIRECT))
        assertTrue(PsiphonChain.CDN_FRONTING_PROTOCOLS.all { it.startsWith("FRONTED-MEEK") })
        assertTrue("DIRECT" in PsiphonChain.DIRECT_ONLY_PROTOCOLS)
        assertTrue(PsiphonChain.DIRECT_ONLY_PROTOCOLS.none { it.startsWith("FRONTED") })
    }

    @Test
    fun standardConsoleClientConfigJsonCarriesOnlySupportedStockFields() {
        val autoJson = PsiphonChain.buildConfigJson(
            socksPort = 10808,
            dataRoot = "/data/user/0/com.saeid.saeidpg/files/psiphon-chain/data",
            mode = PsiphonChain.MODE_AUTO,
            region = "de",
            serverListSignatureKey = "PUBKEY",
        )
        val auto = JsonParser.parseString(autoJson).asJsonObject
        assertEquals(10808, auto.get("LocalSocksProxyPort").asInt)
        assertEquals(0, auto.get("LocalHttpProxyPort").asInt)
        assertTrue(auto.get("DisableLocalHTTPProxy").asBoolean)
        assertFalse(auto.get("DisableLocalSocksProxy").asBoolean)
        assertEquals("/data/user/0/com.saeid.saeidpg/files/psiphon-chain/data", auto.get("DataRootDirectory").asString)
        assertEquals("DE", auto.get("EgressRegion").asString)
        assertEquals("FFFFFFFFFFFFFFFF", auto.get("PropagationChannelId").asString)
        assertEquals("FFFFFFFFFFFFFFFF", auto.get("SponsorId").asString)
        assertTrue(auto.get("UseIndistinguishableTLS").asBoolean)
        assertEquals("PUBKEY", auto.get("RemoteServerListSignaturePublicKey").asString)
        assertTrue(auto.has("RemoteServerListUrl"))
        assertTrue(auto.has("RemoteServerListDownloadFilename"))
        assertFalse(auto.has("LimitTunnelProtocols"), "Automatic mode lets Psiphon choose")

        val cdn = JsonParser.parseString(
            PsiphonChain.buildConfigJson(10808, "/d", PsiphonChain.MODE_CDN, "", "KEY")
        ).asJsonObject
        assertEquals(
            PsiphonChain.CDN_FRONTING_PROTOCOLS,
            cdn.getAsJsonArray("LimitTunnelProtocols").map { it.asString }
        )
        val direct = JsonParser.parseString(
            PsiphonChain.buildConfigJson(10808, "/d", PsiphonChain.MODE_DIRECT, null, "KEY")
        ).asJsonObject
        assertEquals(
            PsiphonChain.DIRECT_ONLY_PROTOCOLS,
            direct.getAsJsonArray("LimitTunnelProtocols").map { it.asString }
        )
        assertEquals("", direct.get("EgressRegion").asString)
    }

    @Test
    fun applyToConfigAddsOneSocksOutboundAndChainsOnlyProxyOutbounds() {
        val config = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = arrayListOf(
                V2rayConfig.OutboundBean(tag = AppConfig.TAG_PROXY, protocol = "vless"),
                V2rayConfig.OutboundBean(tag = "other", protocol = "trojan"),
                V2rayConfig.OutboundBean(tag = "hook", protocol = "socks").apply {
                    ensureSockopt().dialerProxy = "already-chained"
                },
            ),
            routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = ArrayList()),
        )
        val originalDirect = V2rayConfig.OutboundBean(tag = AppConfig.TAG_DIRECT, protocol = "freedom")
        val originalBlocked = V2rayConfig.OutboundBean(tag = AppConfig.TAG_BLOCKED, protocol = "blackhole")
        config.outbounds.add(originalDirect)
        config.outbounds.add(originalBlocked)

        assertTrue(PsiphonChain.applyToConfig(config, 18123))
        val psiphon = config.outbounds.firstOrNull { it.tag == PsiphonChain.TAG_OUTBOUND }
        assertTrue(psiphon != null, "the Psiphon SOCKS outbound is added")
        assertEquals("socks", psiphon!!.protocol)
        val server = (psiphon.settings!!.servers!!.first() as Map<*, *>)
        assertEquals(AppConfig.LOOPBACK, server["address"])
        assertEquals(18123, server["port"])

        assertEquals(PsiphonChain.TAG_OUTBOUND, config.outbounds.first { it.tag == AppConfig.TAG_PROXY }.streamSettings?.sockopt?.dialerProxy)
        assertEquals(PsiphonChain.TAG_OUTBOUND, config.outbounds.first { it.tag == "other" }.streamSettings?.sockopt?.dialerProxy)
        // An already chained outbound keeps its own dialerProxy (only the last hop dials).
        assertEquals("already-chained", config.outbounds.first { it.tag == "hook" }.streamSettings?.sockopt?.dialerProxy)
        // Direct/blocked outbounds are never chained through Psiphon.
        assertNull(config.outbounds.first { it.tag == AppConfig.TAG_DIRECT }.streamSettings?.sockopt?.dialerProxy)
        assertNull(config.outbounds.first { it.tag == AppConfig.TAG_BLOCKED }.streamSettings?.sockopt?.dialerProxy)

        // Only one Psiphon outbound is added, even if called again.
        assertFalse(PsiphonChain.applyToConfig(config, 18123))
        assertEquals(1, config.outbounds.count { it.tag == PsiphonChain.TAG_OUTBOUND })
        // An invalid port does nothing.
        val bare = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = arrayListOf(V2rayConfig.OutboundBean(tag = "proxy", protocol = "vless")),
            routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = ArrayList()),
        )
        assertFalse(PsiphonChain.applyToConfig(bare, 0))
    }

    @Test
    fun chainAppliesOnlyToEligibleRegularConfigsThatEnabledIt() {
        val vless = ProfileItem.create(EConfigType.VLESS)
        assertFalse(PsiphonChain.isActive(vless), "off by default")
        assertTrue(PsiphonChain.isActive(vless.copy(psiphonChainEnabled = true)))
        // Aether / custom configs are not Xray outbound chains.
        assertFalse(PsiphonChain.isActive(ProfileItem.create(EConfigType.AETHER).copy(psiphonChainEnabled = true)))
        assertFalse(PsiphonChain.isActive(ProfileItem.create(EConfigType.CUSTOM).copy(psiphonChainEnabled = true)))
        assertTrue(PsiphonChain.isActive(ProfileItem.create(EConfigType.TROJAN).copy(psiphonChainEnabled = true)))
    }

    @Test
    fun stockClientIsReusedWithoutExtraAssetsAndNoFakeForkControlsAreExposed() {
        val coreService = source("java/com/v2ray/ang/core/CoreServiceManager.kt")
        assertTrue(coreService.contains("PsiphonChain.isActive(config)"))
        assertTrue(coreService.contains("PsiphonChainManager.ensureRunning(service, config)"))
        assertTrue(coreService.contains("CoreConfigManager.getV2rayConfig(service, guid, psiphonSocksPort)"))
        assertTrue(coreService.contains("PsiphonChainManager.stop()"))

        val manager = source("java/com/v2ray/ang/core/PsiphonChain.kt")
        assertTrue(manager.contains("libpsiphon-tunnel-core.so"))
        assertTrue(manager.contains("-serverList"))
        assertTrue(manager.contains("PsiphonServerList.entriesFile"))
        // Factual documentation of what the stock core supports vs the fork.
        assertTrue(manager.contains("ShirOKhorshid"))
        assertTrue(manager.contains("parallel dial"))
        assertTrue(manager.contains("no user-facing custom CDN Edge IP"))

        // UI wires the supported controls and does NOT show fake CDN-IP / SNI / parallel switches.
        val ui = source("java/com/v2ray/ang/ui/mobile/server/PsiphonChainFields.kt")
        assertTrue(ui.contains("psiphonChainMode"))
        assertTrue(ui.contains("psiphonChainRegion"))
        assertTrue(ui.contains("psiphonChainBundledList"))
        assertTrue(ui.contains("PsiphonChainManager.clearData(context)"))
        assertTrue(ui.contains("psiphon_chain_stock_note"))
        assertFalse(ui.contains("psiphonChainCdnIp"))
        assertFalse(ui.contains("psiphonChainCdnSni"))
        assertFalse(ui.contains("parallelDial"))
    }
}
