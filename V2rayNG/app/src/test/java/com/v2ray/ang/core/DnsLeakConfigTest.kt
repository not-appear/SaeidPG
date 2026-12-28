package com.v2ray.ang.core

import android.content.Context
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.CoreConfigContext
import com.v2ray.ang.dto.V2rayConfig
import com.v2ray.ang.handler.IranPreset
import com.v2ray.ang.handler.MmkvManager
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.mockito.MockMakers
import org.mockito.Mockito
import org.mockito.Mockito.mockStatic
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * SaeidPG: ZERO DNS leak guards on the generated Xray configuration.
 *  - "Everything via tunnel" (MODE_GLOBAL) emits NO direct (domestic/localhost) DNS
 *    server and NO direct DNS route rule: every lookup resolves through the remote
 *    DoH over the proxy.
 *  - Iran direct / My own routing: the domestic resolver is used only for domains the
 *    routing sends direct; remote/foreign DNS goes through the proxy (inbound tag
 *    "dns-module" -> proxy / policy-group balancer).
 *  - Every port-53 DNS packet entering the TUN (and the local proxy) is hijacked to
 *    the DNS module via "dns-out".
 */
class DnsLeakConfigTest {

    private val remoteDoh = listOf(AppConfig.DNS_PROXY) // https://8.8.8.8/dns-query
    private val domestic = listOf(AppConfig.DNS_DIRECT) // localhost

    private fun emptyConfig() = V2rayConfig(
        log = V2rayConfig.LogBean(),
        inbounds = arrayListOf(),
        outbounds = arrayListOf(),
        routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = arrayListOf()),
    )

    private fun context(vararg rules: CoreConfigContext.RoutingDomainRule) = CoreConfigContext(
        context = mock<Context>(),
        guid = "guid",
        routingRegion = null,
        routingDomainRules = rules.toList(),
    )

    private fun servers(v2rayConfig: V2rayConfig) =
        v2rayConfig.dns?.servers.orEmpty().filterIsInstance<V2rayConfig.DnsBean.ServersBean>()

    /** Every DNS server entry as its address: ServersBean.address or the bare string of the catch-all remote DoH. */
    private fun addresses(v2rayConfig: V2rayConfig): List<String> =
        v2rayConfig.dns?.servers.orEmpty().map {
            if (it is V2rayConfig.DnsBean.ServersBean) it.address.orEmpty() else it.toString()
        }

    @Test
    fun everythingViaTunnel_emitsZeroDirectDnsServersAndZeroDirectDnsRules() {
        // The domain rules of the global preset: the LAN exception is the only direct domain rule.
        val configContext = context(
            CoreConfigContext.RoutingDomainRule(listOf(AppConfig.GEOSITE_PRIVATE), AppConfig.TAG_DIRECT),
        )
        val v2rayConfig = emptyConfig()

        CoreConfigManager.configureDns(
            configContext, v2rayConfig, emptyMap(),
            presetMode = IranPreset.MODE_GLOBAL,
            remoteDnsServers = remoteDoh,
            domesticDnsServers = domestic,
        )
        CoreConfigManager.configureLocalDns(configContext, v2rayConfig, presetMode = IranPreset.MODE_GLOBAL)

        val servers = servers(v2rayConfig)
        val list = addresses(v2rayConfig)
        // No localhost / domestic resolver at all.
        assertFalse(AppConfig.DNS_DIRECT in list, "global mode emitted the domestic resolver: $list")
        assertTrue(servers.none { it.tag == AppConfig.TAG_DOMESTIC_DNS }, "global mode tagged a domestic DNS server")
        // Every DNS server is the remote DoH; fakedns is skipped so every lookup resolves via it.
        assertTrue(list.all { it == AppConfig.DNS_PROXY }, "unexpected DNS servers: $list")
        assertFalse(list.contains("fakedns"))
        assertTrue(list.contains(AppConfig.DNS_PROXY))

        val rules = v2rayConfig.routing.rules
        // No rule routes a DNS server tag direct.
        assertTrue(rules.none { rule -> rule.inboundTag?.contains(AppConfig.TAG_DOMESTIC_DNS) == true })
        // The remote DoH (untagged -> "dns-module") goes through the proxy.
        val dnsModuleRule = rules.firstOrNull { it.inboundTag?.contains(AppConfig.TAG_DNS) == true }
        assertTrue(dnsModuleRule != null, "no rule routes the DNS module")
        assertEquals(AppConfig.TAG_PROXY, dnsModuleRule!!.outboundTag)
        // All port-53 DNS from the TUN and the local proxy is hijacked into the DNS module.
        assertTrue(rules.any { it.outboundTag == "dns-out" && it.port == "53" && it.inboundTag?.contains("tun") == true })
        assertTrue(rules.any { it.outboundTag == "dns-out" && it.port == "53" && it.inboundTag?.contains("socks") == true })
        assertTrue(v2rayConfig.outbounds.any { it.protocol == "dns" && it.tag == "dns-out" })
        // The DNS hijack rules sit above every routing rule.
        assertTrue(rules.first().outboundTag == "dns-out" || rules.first().inboundTag?.contains(AppConfig.TAG_DNS) == true)
    }

    @Test
    fun iranDirect_domesticResolverOnlyForDirectDomains_remoteThroughProxy() {
        val configContext = context(
            CoreConfigContext.RoutingDomainRule(listOf(AppConfig.GEOSITE_PRIVATE), AppConfig.TAG_DIRECT),
            CoreConfigContext.RoutingDomainRule(listOf("domain:ir", "geosite:category-ir"), AppConfig.TAG_DIRECT),
        )
        val v2rayConfig = emptyConfig()

        CoreConfigManager.configureDns(
            configContext, v2rayConfig, emptyMap(),
            presetMode = IranPreset.MODE_IRAN,
            remoteDnsServers = remoteDoh,
            domesticDnsServers = domestic,
        )
        CoreConfigManager.configureLocalDns(configContext, v2rayConfig)

        val servers = servers(v2rayConfig)
        val domesticServers = servers.filter { it.tag == AppConfig.TAG_DOMESTIC_DNS }
        assertTrue(domesticServers.isNotEmpty())
        assertTrue(domesticServers.all { it.address == AppConfig.DNS_DIRECT })
        // Only the direct-listed domains use the domestic resolver.
        val domesticDomains = domesticServers.flatMap { it.domains.orEmpty() }.toSet()
        assertEquals(setOf(AppConfig.GEOSITE_PRIVATE, "domain:ir", "geosite:category-ir"), domesticDomains)
        // The remote DoH is the untagged catch-all (the DNS module, "dns-module").
        assertTrue(addresses(v2rayConfig).contains(AppConfig.DNS_PROXY))
        assertTrue(servers.none { it.address == AppConfig.DNS_PROXY && it.tag != null })

        val rules = v2rayConfig.routing.rules
        val domesticRule = rules.firstOrNull { it.inboundTag?.contains(AppConfig.TAG_DOMESTIC_DNS) == true }
        assertTrue(domesticRule != null)
        assertEquals(AppConfig.TAG_DIRECT, domesticRule!!.outboundTag)
        val dnsModuleRule = rules.firstOrNull { it.inboundTag?.contains(AppConfig.TAG_DNS) == true }
        assertTrue(dnsModuleRule != null)
        assertEquals(AppConfig.TAG_PROXY, dnsModuleRule!!.outboundTag)
        assertTrue(rules.any { it.outboundTag == "dns-out" && it.port == "53" && it.inboundTag?.contains("tun") == true })
    }

    @Test
    fun myOwnRouting_directDomainsDomestic_proxyDomainsRemoteViaProxy() {
        // User's own routing: some domains direct, others through the proxy.
        val configContext = context(
            CoreConfigContext.RoutingDomainRule(listOf("domain:example.com"), AppConfig.TAG_DIRECT),
            CoreConfigContext.RoutingDomainRule(listOf("geosite:google"), AppConfig.TAG_PROXY),
        )
        val v2rayConfig = emptyConfig()

        CoreConfigManager.configureDns(
            configContext, v2rayConfig, emptyMap(),
            presetMode = IranPreset.MODE_OWN,
            remoteDnsServers = remoteDoh,
            domesticDnsServers = domestic,
        )

        val servers = servers(v2rayConfig)
        val domesticServers = servers.filter { it.tag == AppConfig.TAG_DOMESTIC_DNS }
        assertEquals(listOf("domain:example.com"), domesticServers.flatMap { it.domains.orEmpty() })
        // The proxy-listed domain resolves through the remote DoH (no domestic tag).
        val remoteTagged = servers.filter { it.domains.orEmpty().contains("geosite:google") }
        assertTrue(remoteTagged.isNotEmpty())
        assertTrue(remoteTagged.all { it.address == AppConfig.DNS_PROXY && it.tag == null })
        // Remote DoH goes through the proxy; domestic only for the direct domain.
        val rules = v2rayConfig.routing.rules
        assertEquals(
            AppConfig.TAG_PROXY,
            rules.first { it.inboundTag?.contains(AppConfig.TAG_DNS) == true }.outboundTag
        )
        assertEquals(
            AppConfig.TAG_DIRECT,
            rules.first { it.inboundTag?.contains(AppConfig.TAG_DOMESTIC_DNS) == true }.outboundTag
        )
    }

    @Test
    fun port53DnsIsHijackedToTheDnsModuleEvenWithLocalDnsSwitchedOff() {
        val configContext = context(
            CoreConfigContext.RoutingDomainRule(listOf("domain:example.com"), AppConfig.TAG_DIRECT),
        )
        val v2rayConfig = emptyConfig()

        CoreConfigManager.configureDns(
            configContext, v2rayConfig, emptyMap(),
            presetMode = IranPreset.MODE_OWN,
            remoteDnsServers = remoteDoh,
            domesticDnsServers = domestic,
        )
        CoreConfigManager.configureLocalDns(
            configContext, v2rayConfig,
            localDnsEnabled = false,
            fakeDnsEnabled = false,
        )

        val rules = v2rayConfig.routing.rules
        assertTrue(rules.any { it.outboundTag == "dns-out" && it.port == "53" && it.inboundTag?.contains("tun") == true })
        assertTrue(rules.any { it.outboundTag == "dns-out" && it.port == "53" && it.inboundTag?.contains("socks") == true })
        assertTrue(v2rayConfig.outbounds.any { it.protocol == "dns" && it.tag == "dns-out" })
        assertTrue(servers(v2rayConfig).none { it.address == "fakedns" })
    }

    @Test
    fun policyGroupBalancer_takesTheDnsModuleTrafficThroughTheBalancer() {
        val configContext = context(
            CoreConfigContext.RoutingDomainRule(listOf("geosite:google"), AppConfig.TAG_PROXY),
        )
        val v2rayConfig = emptyConfig()

        CoreConfigManager.configureDns(
            configContext, v2rayConfig, mapOf(AppConfig.TAG_PROXY to "balancer-x"),
            presetMode = IranPreset.MODE_OWN,
            remoteDnsServers = remoteDoh,
            domesticDnsServers = domestic,
        )

        val dnsModuleRule = v2rayConfig.routing.rules.first { it.inboundTag?.contains(AppConfig.TAG_DNS) == true }
        assertEquals("balancer-x", dnsModuleRule.balancerTag)
        assertEquals(null, dnsModuleRule.outboundTag)
    }

    companion object {
        /** The settings storage as a subclass-mocked handle answering every read with its default, as CoreConfigManagerTest does. */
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
