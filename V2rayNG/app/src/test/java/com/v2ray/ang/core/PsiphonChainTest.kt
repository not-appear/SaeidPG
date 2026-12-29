package com.v2ray.ang.core

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.CloudflareDialModePreset
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.util.JsonUtil
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.MockMakers
import org.mockito.Mockito
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.whenever
import java.io.File

/**
 * SaeidPG 2.4.9-Spg8/Spg9: general "Chain through Psiphon" for regular configs using the already
 * bundled stock libpsiphon-tunnel-core.so: config JSON (stock fields only), mode filters against
 * the bundled binary's real protocol names, region validation, Xray 26.12 flat SOCKS chain
 * injection (root-cause fix for "Failed to start service"), CF Decoy222 combined, and the
 * factual stock-vs-fork capability notes.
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
    fun modeLimitsOnlyExposeProtocolNamesTheBundledStockBinaryKnows() {
        assertNull(PsiphonChain.protocolLimits(PsiphonChain.MODE_AUTO), "Automatic adds no LimitTunnelProtocols")
        assertEquals(PsiphonChain.CDN_FRONTING_PROTOCOLS, PsiphonChain.protocolLimits(PsiphonChain.MODE_CDN))
        assertEquals(PsiphonChain.DIRECT_ONLY_PROTOCOLS, PsiphonChain.protocolLimits(PsiphonChain.MODE_DIRECT))
        // Real protocol.TunnelProtocol constant names of the bundled stock client (Spg9 fixed the old
        // made-up "UNFRONTED-MEEK-HTTP-OSSH" / "DIRECT" which the client's Validate() refused).
        assertTrue(PsiphonChain.CDN_FRONTING_PROTOCOLS.isNotEmpty())
        assertTrue(PsiphonChain.CDN_FRONTING_PROTOCOLS.all { it.startsWith("FRONTED-MEEK") })
        assertTrue("FRONTED-MEEK-CDN-OSSH" in PsiphonChain.CDN_FRONTING_PROTOCOLS)
        assertTrue("FRONTED-MEEK-OSSH" in PsiphonChain.CDN_FRONTING_PROTOCOLS)
        assertTrue(PsiphonChain.DIRECT_ONLY_PROTOCOLS.none { it.startsWith("FRONTED") })
        assertTrue("UNFRONTED-MEEK-HTTPS-OSSH" in PsiphonChain.DIRECT_ONLY_PROTOCOLS)
        assertTrue("SSH" in PsiphonChain.DIRECT_ONLY_PROTOCOLS)
        assertTrue("OSSH" in PsiphonChain.DIRECT_ONLY_PROTOCOLS)
        assertFalse("UNFRONTED-MEEK-HTTP-OSSH" in PsiphonChain.DIRECT_ONLY_PROTOCOLS, "not a stock protocol name")
        assertFalse("DIRECT" in PsiphonChain.DIRECT_ONLY_PROTOCOLS, "not a stock protocol name")
        // The fronted QUIC protocol is default-disabled by the stock client, so no filter names it.
        assertTrue((PsiphonChain.CDN_FRONTING_PROTOCOLS + PsiphonChain.DIRECT_ONLY_PROTOCOLS).none { "QUIC" in it })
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
        assertEquals("Android", auto.get("ClientPlatform").asString)
        assertEquals("1", auto.get("ClientVersion").asString)
        assertEquals(0, auto.get("InproxyTunnelProtocolPreferProbability").asInt)
        assertEquals(0, auto.get("InproxyTunnelProtocolSelectionProbability").asInt)
        assertTrue(auto.get("UseIndistinguishableTLS").asBoolean)
        assertEquals("PUBKEY", auto.get("RemoteServerListSignaturePublicKey").asString)
        assertTrue(auto.has("RemoteServerListUrl"))
        assertTrue(auto.has("RemoteServerListDownloadFilename"))
        assertFalse(auto.has("LimitTunnelProtocols"), "Automatic mode lets Psiphon choose")
        assertFalse(auto.has("DisableTactics"), "Automatic mode keeps tactics")

        val cdn = JsonParser.parseString(
            PsiphonChain.buildConfigJson(10808, "/d", PsiphonChain.MODE_CDN, "", "KEY")
        ).asJsonObject
        assertEquals(
            PsiphonChain.CDN_FRONTING_PROTOCOLS,
            cdn.getAsJsonArray("LimitTunnelProtocols").map { it.asString }
        )
        assertTrue(cdn.get("DisableTactics").asBoolean, "CDN mode keeps its deliberate protocol filter")
        val direct = JsonParser.parseString(
            PsiphonChain.buildConfigJson(10808, "/d", PsiphonChain.MODE_DIRECT, null, "KEY")
        ).asJsonObject
        assertEquals(
            PsiphonChain.DIRECT_ONLY_PROTOCOLS,
            direct.getAsJsonArray("LimitTunnelProtocols").map { it.asString }
        )
        assertTrue(direct.get("DisableTactics").asBoolean)
        assertEquals("", direct.get("EgressRegion").asString)
    }

    @Test
    fun applyToConfigUsesXray2612FlatSocksSettingsAndChainsOnlyProxyOutbounds() {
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
        assertNotNull(psiphon, "the Psiphon SOCKS outbound is added")
        assertEquals("socks", psiphon!!.protocol)
        // ROOT-CAUSE FIX (Spg9): Xray 26.12 rejects nested settings.servers for SOCKS outbounds
        // ("The feature SOCKS outbound settings.servers has been removed...") and wants flat
        // address + port directly in settings; verify both the bean and its serialized JSON.
        assertEquals(AppConfig.LOOPBACK, psiphon.settings?.address)
        assertEquals(18123, psiphon.settings?.port)
        assertNull(psiphon.settings?.servers)
        val settingsJson = JsonParser.parseString(JsonUtil.toJson(psiphon)).asJsonObject
            .getAsJsonObject("settings")
        assertEquals(AppConfig.LOOPBACK, settingsJson.get("address").asString)
        assertEquals(18123, settingsJson.get("port").asInt)
        assertFalse(settingsJson.has("servers"), "Xray 26.12 refuses settings.servers for a SOCKS outbound")

        assertEquals(PsiphonChain.TAG_OUTBOUND, config.outbounds.first { it.tag == AppConfig.TAG_PROXY }.streamSettings?.sockopt?.dialerProxy)
        assertEquals(PsiphonChain.TAG_OUTBOUND, config.outbounds.first { it.tag == "other" }.streamSettings?.sockopt?.dialerProxy)
        // An already chained outbound keeps its own dialerProxy (only the last hop dials).
        assertEquals("already-chained", config.outbounds.first { it.tag == "hook" }.streamSettings?.sockopt?.dialerProxy)
        // Direct/blocked outbounds are never chained through Psiphon.
        assertNull(config.outbounds.first { it.tag == AppConfig.TAG_DIRECT }.streamSettings?.sockopt?.dialerProxy)
        assertNull(config.outbounds.first { it.tag == AppConfig.TAG_BLOCKED }.streamSettings?.sockopt?.dialerProxy)
        // The added outbound goes last, so Xray's default (first) outbound is still the profile.
        assertEquals(AppConfig.TAG_PROXY, config.outbounds.first().tag)
        assertEquals(PsiphonChain.TAG_OUTBOUND, config.outbounds.last().tag)

        // A streamSettings-less outbound (WireGuard) gets only sockopt, no default "tcp" network.
        val wgConfig = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = ArrayList(),
            outbounds = arrayListOf(V2rayConfig.OutboundBean(tag = "wg", protocol = "wireguard")),
            routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = ArrayList()),
        )
        assertTrue(PsiphonChain.applyToConfig(wgConfig, 18124))
        val wg = wgConfig.outbounds.first { it.tag == "wg" }
        assertNull(wg.streamSettings?.network)
        assertEquals(PsiphonChain.TAG_OUTBOUND, wg.streamSettings?.sockopt?.dialerProxy)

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
    fun cfDecoy222VlessProfilePlusPsiphonChainKeepsDialModeAndSerializesFlatSchema() {
        val profile = ProfileItem.create(EConfigType.VLESS).apply {
            remarks = "5 - VLESS - IPv6 : 443"
            server = "188.114.99.0"
            serverPort = "443"
            password = "11111111-1111-1111-1111-111111111111"
            method = "none"
            network = "ws"
            security = AppConfig.TLS
            sni = "chatgpt.com"
            host = "chatgpt.com"
            path = "/"
            psiphonChainEnabled = true
            psiphonChainMode = PsiphonChain.MODE_AUTO
        }
        val tuned = CloudflareDialModePreset.applyMode(profile, CloudflareDialModePreset.MODE_IPV4_DECOY)
        assertEquals("188.114.99.0", tuned.server)
        assertEquals("Decoy222.auto.chatgpt.com", tuned.dialMode)
        assertEquals("chrome", tuned.fingerPrint)

        // The CF preset stores finalMask = "" (cleared); CoreOutboundBuilder parses that field and
        // logs the invalid blank JSON through android.util.Log, which unit tests mock away.
        val outbound = Mockito.mockStatic(android.util.Log::class.java).use {
            CoreOutboundBuilder.convert(tuned)!!
        }
        outbound.tag = AppConfig.TAG_PROXY
        val config = V2rayConfig(
            log = V2rayConfig.LogBean(),
            inbounds = arrayListOf(V2rayConfig.InboundBean(tag = "socks", port = 10808, protocol = "socks")),
            outbounds = arrayListOf(
                outbound,
                V2rayConfig.OutboundBean(tag = AppConfig.TAG_DIRECT, protocol = "freedom"),
                V2rayConfig.OutboundBean(tag = AppConfig.TAG_BLOCKED, protocol = "blackhole"),
            ),
            routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = ArrayList()),
        )
        assertTrue(PsiphonChain.applyToConfig(config, 18888))

        val proxy = config.outbounds.first { it.tag == AppConfig.TAG_PROXY }
        assertEquals("Decoy222.auto.chatgpt.com", proxy.streamSettings?.sockopt?.dialMode)
        assertEquals(PsiphonChain.TAG_OUTBOUND, proxy.streamSettings?.sockopt?.dialerProxy)
        // The CF Decoy222 server and transport survived the chain unchanged.
        assertEquals("188.114.99.0", JsonUtil.toJson(proxy).let { JsonParser.parseString(it).asJsonObject }
            .getAsJsonObject("settings").get("address").asString)

        val full = JsonParser.parseString(JsonUtil.toJson(config)).asJsonObject
        val outbounds = full.getAsJsonArray("outbounds")
        var socksOutbounds = 0
        outbounds.forEach { element ->
            val o = element.asJsonObject
            if (o.get("protocol")?.asString == "socks") {
                socksOutbounds++
                val settings = o.getAsJsonObject("settings")
                assertFalse(settings.has("servers"), "no nested settings.servers in the serialized config")
                assertTrue(settings.has("address") && settings.has("port"))
            }
        }
        assertEquals(1, socksOutbounds)
        val proxyJson = outbounds.first { it.asJsonObject.get("tag").asString == AppConfig.TAG_PROXY }.asJsonObject
        val sockopt = proxyJson.getAsJsonObject("streamSettings").getAsJsonObject("sockopt")
        assertEquals("Decoy222.auto.chatgpt.com", sockopt.get("dialMode").asString)
        assertEquals(PsiphonChain.TAG_OUTBOUND, sockopt.get("dialerProxy").asString)
    }

    @Test
    fun chainAppliesOnlyToEligibleRegularConfigsThatEnabledIt() {
        val vless = ProfileItem.create(EConfigType.VLESS)
        assertFalse(PsiphonChain.isActive(vless), "off by default")
        assertTrue(PsiphonChain.isActive(vless.copy(psiphonChainEnabled = true)))
        // Aether / custom configs are not Xray outbound chains; an Aether profile with no
        // aetherPsiphon set never starts the general chain client.
        assertFalse(PsiphonChain.isActive(ProfileItem.create(EConfigType.AETHER).copy(psiphonChainEnabled = true)))
        assertFalse(PsiphonChain.isActive(ProfileItem.create(EConfigType.CUSTOM).copy(psiphonChainEnabled = true)))
        assertTrue(PsiphonChain.isActive(ProfileItem.create(EConfigType.TROJAN).copy(psiphonChainEnabled = true)))
    }

    @Test
    fun noticeLineRegionsAreParsedFromTheStockFormatNoticesOutput() {
        val line = "2026-12-29T18:00:00.000000000Z AvailableEgressRegions {\"regions\":[\"CA\",\"DE\",\"US\"]}"
        assertEquals(listOf("CA", "DE", "US"), PsiphonServerList.regionsOfNotice(line))
        assertNull(PsiphonServerList.regionsOfNotice("2026-12-29T18:00:00Z Info {\"message\":\"hello\"}"))
        assertNull(PsiphonServerList.regionsOfNotice("AvailableEgressRegions {\"other\":1}"))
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
        // Flat SOCKS settings (root-cause fix): no `servers = arrayListOf` nested form remains.
        assertFalse(manager.contains("servers = arrayListOf"))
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
        // SaeidPG 2.4.9-Spg9: the region is a dropdown, no free-text 2-letter typing field.
        assertTrue(ui.contains("FormDropdownField"))
        assertFalse(ui.contains("FormTextField"))
        assertTrue(ui.contains("PsiphonRegions.label"))
        assertTrue(ui.contains("PsiphonRegions.codeOf"))
    }

    companion object {
        private val settings: MMKV = Mockito.mock(MMKV::class.java, Mockito.withSettings().mockMaker(MockMakers.SUBCLASS))

        @BeforeAll
        @JvmStatic
        fun initializeSettingsStorage() {
            mockStatic(MMKV::class.java).use {
                it.`when`<MMKV> { MMKV.mmkvWithID("SETTING", MMKV.MULTI_PROCESS_MODE) }.thenReturn(settings)
                MmkvManager.decodeSettingsBool("test-initialize", false)
            }
            whenever(settings.decodeBool(any(), any())).thenAnswer { it.getArgument<Boolean>(1) }
            whenever(settings.decodeString(any(), any<String>())).thenAnswer { it.getArgument<String?>(1) }
        }
    }
}
