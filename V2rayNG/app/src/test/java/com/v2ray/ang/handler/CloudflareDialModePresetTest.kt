package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.CfDialModeSnapshot
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.CloudflareDialModePreset.MODE_IPV4_DECOY
import com.v2ray.ang.handler.CloudflareDialModePreset.MODE_IPV6_OOB
import com.v2ray.ang.handler.CloudflareDialModePreset.ProfileOutcome
import com.v2ray.ang.handler.CloudflareDialModePreset.SOURCE_PROFILE
import com.v2ray.ang.handler.CloudflareDialModePreset.SOURCE_SUBSCRIPTION
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CloudflareDialModePresetTest {

    private fun profile(
        type: EConfigType = EConfigType.VLESS,
        server: String? = "cdn.example.com",
        remarks: String = "cfg",
    ) = ProfileItem.create(type).apply {
        this.remarks = remarks
        this.server = server
        this.serverPort = "443"
        this.password = "11111111-2222-3333-4444-555555555555"
        this.security = "tls"
        this.sni = "cdn.example.com"
        this.network = "ws"
        this.dialMode = "original.dial"
        this.finalMask = """{"tcp":[{"type":"fragment"}]}"""
        this.echConfigList = "ORIGINAL_ECH"
        this.fingerPrint = "firefox"
    }

    private fun on(
        profile: ProfileItem,
        mode: String?,
        ipv6: String? = null,
        source: String = SOURCE_PROFILE,
        ipv4: String? = null,
        domain: String? = null,
    ): ProfileItem =
        (CloudflareDialModePreset.setProfile(profile, true, mode, ipv6, source, ipv4, domain) as ProfileOutcome.Updated).profile

    private fun off(profile: ProfileItem): ProfileItem =
        (CloudflareDialModePreset.setProfile(profile, false) as ProfileOutcome.Updated).profile

    private fun fiveFields(p: ProfileItem) = CfDialModeSnapshot(
        server = p.server,
        dialMode = p.dialMode,
        finalMask = p.finalMask,
        echConfigList = p.echConfigList,
        fingerPrint = p.fingerPrint,
    )

    // ---- Mode 1 (default) ----

    @Test
    fun offToMode1AppliesTheExactRecipe() {
        val original = profile()
        val applied = on(original, MODE_IPV4_DECOY)

        assertEquals("188.114.99.0", applied.server)
        assertEquals("Decoy222.auto.chatgpt.com", applied.dialMode)
        assertEquals("Decoy222.auto.chatgpt.com".lowercase(), applied.dialMode!!.lowercase())
        // exact case preserved (the core reads dialMode as written)
        assertTrue(applied.dialMode!!.startsWith("Decoy222.auto"))
        assertEquals("", applied.finalMask)
        assertEquals("", applied.echConfigList)
        assertEquals("chrome", applied.fingerPrint)

        assertTrue(applied.cfDialModeEnabled == true)
        assertEquals(MODE_IPV4_DECOY, applied.cfDialModeMode)
        assertEquals(SOURCE_PROFILE, applied.cfDialModeSource)
        assertNotNull(applied.cfDialModeOriginal)

        // Everything else is untouched.
        assertEquals(original.password, applied.password)
        assertEquals(original.serverPort, applied.serverPort)
        assertEquals(original.sni, applied.sni)
        assertEquals(original.network, applied.network)
        assertEquals(original.remarks, applied.remarks)
    }

    @Test
    fun mode1IsTheDefaultWhenTheModeIsBlankOrUnknown() {
        val original = profile()
        assertEquals(MODE_IPV4_DECOY, CloudflareDialModePreset.normalizedMode(null))
        assertEquals(MODE_IPV4_DECOY, CloudflareDialModePreset.normalizedMode(""))
        assertEquals(MODE_IPV4_DECOY, CloudflareDialModePreset.normalizedMode("something"))
        assertEquals(MODE_IPV4_DECOY, CloudflareDialModePreset.normalizedMode("IPV4_DECOY"))
        assertEquals(MODE_IPV6_OOB, CloudflareDialModePreset.normalizedMode("IPV6_OOB"))
        assertEquals("Decoy222", CloudflareDialModePreset.modeLabel(null))
        assertEquals("Decoy222", CloudflareDialModePreset.modeLabel(MODE_IPV4_DECOY))
        assertEquals("oob.0", CloudflareDialModePreset.modeLabel(MODE_IPV6_OOB))

        val applied = on(original, null)
        assertEquals("188.114.99.0", applied.server)
        assertEquals("Decoy222.auto.chatgpt.com", applied.dialMode)
        assertEquals(MODE_IPV4_DECOY, applied.cfDialModeMode)

        // A fresh subscription item defaults to Mode 1.
        val sub = SubscriptionItem(remarks = "sub", cfDialModeEnabled = true)
        assertEquals(MODE_IPV4_DECOY, CloudflareDialModePreset.activeMode(sub.cfDialModeEnabled, sub.cfDialModeMode))
    }

    @Test
    fun mode1ToOffRestoresAllFiveOriginalFieldsByteForByte() {
        val original = profile()
        val applied = on(original, MODE_IPV4_DECOY)
        val restored = off(applied)
        assertEquals(original, restored)
        assertEquals(original.server, restored.server)
        assertEquals(original.dialMode, restored.dialMode)
        assertEquals(original.finalMask, restored.finalMask)
        assertEquals(original.echConfigList, restored.echConfigList)
        assertEquals(original.fingerPrint, restored.fingerPrint)
        assertNull(restored.cfDialModeEnabled)
        assertNull(restored.cfDialModeMode)
        assertNull(restored.cfDialModeIpv6)
        assertNull(restored.cfDialModeSource)
        assertNull(restored.cfDialModeOriginal)
    }

    @Test
    fun nullAndEmptyOriginalValuesStayNullAndEmptyOnRestore() {
        val original = profile().copy(
            server = null,
            dialMode = null,
            finalMask = "",
            echConfigList = null,
            fingerPrint = "",
        )
        val applied = on(original, MODE_IPV4_DECOY)
        assertEquals("188.114.99.0", applied.server)
        assertEquals("chrome", applied.fingerPrint)
        val restored = off(applied)
        assertNull(restored.server)
        assertNull(restored.dialMode)
        assertEquals("", restored.finalMask)
        assertNull(restored.echConfigList)
        assertEquals("", restored.fingerPrint)
        assertEquals(fiveFields(original), fiveFields(restored))
    }

    // ---- Mode 2 ----

    @Test
    fun offToMode2AppliesCloudflareIpv6AndOobWhileKeepingTheOtherThreeFields() {
        val original = profile()
        val applied = on(original, MODE_IPV6_OOB)

        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, applied.server)
        assertTrue(CloudflareDialModePreset.isValidIpv6(applied.server))
        assertEquals("oob.0", applied.dialMode)
        // Mode 2 leaves finalMask, echConfigList and fingerPrint as they were.
        assertEquals(original.finalMask, applied.finalMask)
        assertEquals(original.echConfigList, applied.echConfigList)
        assertEquals(original.fingerPrint, applied.fingerPrint)
        assertEquals(MODE_IPV6_OOB, applied.cfDialModeMode)
        assertNull(applied.cfDialModeIpv6)
    }

    @Test
    fun theDefaultIpv6IsAValidCloudflareProxyLiteral() {
        val default = CloudflareDialModePreset.DEFAULT_IPV6
        assertTrue(CloudflareDialModePreset.isValidIpv6(default))
        assertTrue(
            default.startsWith("2606:4700:") || default.startsWith("2a06:98c1:"),
            "default IPv6 must be in a Cloudflare range, was $default",
        )
    }

    @Test
    fun mode2UsesACustomIpv6WithOrWithoutBrackets() {
        val original = profile()
        val plain = on(original, MODE_IPV6_OOB, ipv6 = "2a06:98c1:3120::")
        assertEquals("2a06:98c1:3120::", plain.server)
        assertEquals("2a06:98c1:3120::", plain.cfDialModeIpv6)
        assertEquals("oob.0", plain.dialMode)

        val bracketed = on(original, MODE_IPV6_OOB, ipv6 = " [2a06:98c1:3120::3] ")
        assertEquals("2a06:98c1:3120::3", bracketed.server)
        assertEquals("2a06:98c1:3120::3", bracketed.cfDialModeIpv6)

        // Blank means the default; an invalid value falls back to the default rather than writing garbage.
        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, on(original, MODE_IPV6_OOB, ipv6 = "").server)
        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, on(original, MODE_IPV6_OOB, ipv6 = "not-an-ip").server)
    }

    @Test
    fun mode1ToMode2ToOffRestoresTheTrueOriginalSnapshot() {
        val original = profile()
        val mode1 = on(original, MODE_IPV4_DECOY)
        assertEquals("", mode1.finalMask)
        assertEquals("", mode1.echConfigList)
        assertEquals("chrome", mode1.fingerPrint)

        val mode2 = on(mode1, MODE_IPV6_OOB)
        // No leftover Mode 1 mutations: the original three fields come back before Mode 2 is applied.
        assertEquals(original.finalMask, mode2.finalMask)
        assertEquals(original.echConfigList, mode2.echConfigList)
        assertEquals(original.fingerPrint, mode2.fingerPrint)
        assertEquals("oob.0", mode2.dialMode)
        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, mode2.server)
        // The snapshot captured on OFF -> ON was not overwritten by the switch.
        assertEquals(fiveFields(original), mode2.cfDialModeOriginal)
        assertEquals(original.dialMode, mode2.cfDialModeOriginal!!.dialMode)

        val restored = off(mode2)
        assertEquals(original, restored)
    }

    @Test
    fun switchingBackToMode1FromMode2AppliesTheExactMode1ValuesAgain() {
        val original = profile()
        val mode2 = on(original, MODE_IPV6_OOB)
        val mode1 = on(mode2, MODE_IPV4_DECOY)
        assertEquals("188.114.99.0", mode1.server)
        assertEquals("Decoy222.auto.chatgpt.com", mode1.dialMode)
        assertEquals("", mode1.finalMask)
        assertEquals("", mode1.echConfigList)
        assertEquals("chrome", mode1.fingerPrint)
        assertEquals(fiveFields(original), mode1.cfDialModeOriginal)
        assertEquals(original, off(mode1))
    }

    // ---- IPv6 validation ----

    @Test
    fun customIpv6ValidationRejectsInvalidStrings() {
        val invalid = listOf(
            null,
            "",
            "   ",
            "not-an-ip",
            "1.2.3.4",
            "2606:4700:::1",
            "2606:4700:3030::6815:1001::1",
            "gggg::1",
            "2606:4700:3030:6815:1001",
            "2606:4700:3030:6815:1001:1:1:1:1",
            "[2606:4700:3030::6815:1001",
            "2606:4700:3030::6815:1001]",
            "fe80::1%eth0",
            ":1",
            "1:",
            "::ffff:999.1.1.1",
        )
        invalid.forEach { raw ->
            assertFalse(CloudflareDialModePreset.isValidIpv6(raw), "should reject [$raw]")
            assertNull(CloudflareDialModePreset.normalizeIpv6(raw), "normalize should be null for [$raw]")
        }
    }

    @Test
    fun customIpv6ValidationAcceptsValidLiteralsWithOrWithoutBrackets() {
        val valid = listOf(
            "2606:4700:3030::6815:1001" to "2606:4700:3030::6815:1001",
            "[2606:4700:3030::6815:1001]" to "2606:4700:3030::6815:1001",
            " 2a06:98c1:3120:: " to "2a06:98c1:3120::",
            "::1" to "::1",
            "2606:4700:4700:0:0:0:0:1111" to "2606:4700:4700:0:0:0:0:1111",
            "::ffff:104.16.1.1" to "::ffff:104.16.1.1",
            "2606:4700:3030::6815:1001" to "2606:4700:3030::6815:1001",
        )
        valid.forEach { (raw, expected) ->
            assertTrue(CloudflareDialModePreset.isValidIpv6(raw), "should accept [$raw]")
            assertEquals(expected, CloudflareDialModePreset.normalizeIpv6(raw))
        }
        assertEquals("2a06:98c1:3120::", CloudflareDialModePreset.resolvedIpv6("[2a06:98c1:3120::]"))
        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, CloudflareDialModePreset.resolvedIpv6(null))
        assertEquals(CloudflareDialModePreset.DEFAULT_IPV6, CloudflareDialModePreset.resolvedIpv6("nope"))
    }

    // ---- Ineligible profiles ----

    @Test
    fun ineligibleProfileTypesAreSafelySkipped() {
        val ineligible = listOf(
            EConfigType.CUSTOM,
            EConfigType.CUSTOM_OUTBOUND,
            EConfigType.POLICYGROUP,
            EConfigType.PROXYCHAIN,
            EConfigType.WIREGUARD,
            EConfigType.HYSTERIA2,
            EConfigType.HYSTERIA,
            EConfigType.MASQUE,
            EConfigType.AETHER,
        )
        ineligible.forEach { type ->
            val p = profile(type = type)
            assertFalse(CloudflareDialModePreset.isEligible(p), type.name)
            val outcome = CloudflareDialModePreset.setProfile(p, true, MODE_IPV4_DECOY)
            assertTrue(outcome is ProfileOutcome.Skipped, type.name)
            assertEquals(p, (outcome as ProfileOutcome.Skipped).profile)
            assertEquals(CloudflareDialModePreset.SKIP_NOT_ELIGIBLE, outcome.reason)
        }
        // Every eligible Xray outbound type applies cleanly.
        listOf(
            EConfigType.VLESS, EConfigType.VMESS, EConfigType.TROJAN,
            EConfigType.SHADOWSOCKS, EConfigType.SOCKS, EConfigType.HTTP,
        ).forEach { type ->
            val p = profile(type = type)
            assertTrue(CloudflareDialModePreset.isEligible(p), type.name)
            assertTrue(CloudflareDialModePreset.setProfile(p, true, MODE_IPV4_DECOY) is ProfileOutcome.Updated, type.name)
        }
    }

    // ---- Subscription level ----

    @Test
    fun subscriptionOnAppliesToEligibleProfilesAndSkipsIneligibleOnes() {
        val a = profile(EConfigType.VLESS, remarks = "a")
        val b = profile(EConfigType.VMESS, remarks = "b")
        val custom = profile(EConfigType.CUSTOM, remarks = "custom")
        val group = profile(EConfigType.POLICYGROUP, remarks = "group")
        val wg = profile(EConfigType.WIREGUARD, remarks = "wg")
        val trojan = profile(EConfigType.TROJAN, remarks = "trojan")
        val before = linkedMapOf("a" to a, "b" to b, "custom" to custom, "group" to group, "wg" to wg, "trojan" to trojan)

        val outcome = CloudflareDialModePreset.applyToSubscriptionProfiles(before, true, MODE_IPV4_DECOY)
        assertEquals(3, outcome.applied)
        assertEquals(3, outcome.skipped)
        assertEquals(0, outcome.restored)
        assertEquals(setOf("a", "b", "trojan"), outcome.changedGuids)

        listOf("a", "b", "trojan").forEach { guid ->
            val p = outcome.profiles.getValue(guid)
            assertEquals("188.114.99.0", p.server)
            assertEquals("Decoy222.auto.chatgpt.com", p.dialMode)
            assertEquals("", p.finalMask)
            assertEquals("", p.echConfigList)
            assertEquals("chrome", p.fingerPrint)
            assertEquals(SOURCE_SUBSCRIPTION, p.cfDialModeSource)
            assertEquals(fiveFields(before.getValue(guid)), p.cfDialModeOriginal)
        }
        listOf("custom", "group", "wg").forEach { guid ->
            assertEquals(before.getValue(guid), outcome.profiles.getValue(guid))
        }
    }

    @Test
    fun subscriptionOnDoesNotClobberAProfileWhoseOwnSnapshotIsAlreadySaved() {
        val original = profile()
        val ownMode2 = on(original, MODE_IPV6_OOB, source = SOURCE_PROFILE)
        val outcome = CloudflareDialModePreset.applyToSubscriptionProfiles(
            mapOf("g" to ownMode2), enabled = true, mode = MODE_IPV4_DECOY,
        )
        // Explicit per-config (PROFILE) override stays exactly as it was, counted as skipped.
        assertEquals(0, outcome.applied)
        assertEquals(1, outcome.skipped)
        assertEquals(ownMode2, outcome.profiles.getValue("g"))
        assertEquals(fiveFields(original), outcome.profiles.getValue("g").cfDialModeOriginal)
    }

    @Test
    fun aProfileTurnedOnPerConfigOverASubscriptionPresetKeepsTheTrueOriginalSnapshot() {
        val original = profile()
        val viaSub = on(original, MODE_IPV4_DECOY, source = SOURCE_SUBSCRIPTION)
        val switched = on(viaSub, MODE_IPV6_OOB, ipv6 = "2a06:98c1:3120::", source = SOURCE_PROFILE)
        assertEquals(SOURCE_PROFILE, switched.cfDialModeSource)
        assertEquals(MODE_IPV6_OOB, switched.cfDialModeMode)
        assertEquals("2a06:98c1:3120::", switched.server)
        assertEquals(fiveFields(original), switched.cfDialModeOriginal)
        // Turning the per-config switch off restores the true original, not the subscription's mode.
        assertEquals(original, off(switched))
    }

    @Test
    fun subscriptionModeChangeUpdatesSubscriptionSourcedProfilesWithoutClobberingProfileOverrides() {
        val original1 = profile(remarks = "sub-sourced")
        val original2 = profile(remarks = "profile-sourced")
        val viaSub = on(original1, MODE_IPV4_DECOY, source = SOURCE_SUBSCRIPTION)
        val viaProfile = on(original2, MODE_IPV4_DECOY, source = SOURCE_PROFILE)

        val outcome = CloudflareDialModePreset.applyToSubscriptionProfiles(
            linkedMapOf("p1" to viaSub, "p2" to viaProfile),
            enabled = true,
            mode = MODE_IPV6_OOB,
            ipv6 = "2a06:98c1:3120::",
        )
        assertEquals(1, outcome.applied)
        assertEquals(1, outcome.skipped)
        assertEquals(setOf("p1"), outcome.changedGuids)

        val p1 = outcome.profiles.getValue("p1")
        assertEquals("2a06:98c1:3120::", p1.server)
        assertEquals("oob.0", p1.dialMode)
        // Restored from its true original before Mode 2 was applied: no leftover Mode 1 clearing.
        assertEquals(original1.finalMask, p1.finalMask)
        assertEquals(original1.echConfigList, p1.echConfigList)
        assertEquals(original1.fingerPrint, p1.fingerPrint)
        assertEquals(SOURCE_SUBSCRIPTION, p1.cfDialModeSource)
        assertEquals(fiveFields(original1), p1.cfDialModeOriginal)

        // The per-config override is untouched.
        assertEquals(viaProfile, outcome.profiles.getValue("p2"))
        assertEquals(MODE_IPV4_DECOY, outcome.profiles.getValue("p2").cfDialModeMode)
        assertEquals(SOURCE_PROFILE, outcome.profiles.getValue("p2").cfDialModeSource)
    }

    @Test
    fun subscriptionOffRestoresAllSubscriptionSourcedProfilesToTheExactOriginalSnapshot() {
        val original1 = profile(server = "one.example.com", remarks = "one")
        val original2 = profile(server = "two.example.com", remarks = "two")
        val original3 = profile(server = "three.example.com", remarks = "three")
        val p1 = on(original1, MODE_IPV4_DECOY, source = SOURCE_SUBSCRIPTION)
        val p2 = on(original2, MODE_IPV6_OOB, ipv6 = "2a06:98c1:3120::", source = SOURCE_SUBSCRIPTION)
        val own = on(original3, MODE_IPV4_DECOY, source = SOURCE_PROFILE)

        val outcome = CloudflareDialModePreset.applyToSubscriptionProfiles(
            linkedMapOf("p1" to p1, "p2" to p2, "own" to own),
            enabled = false,
        )
        assertEquals(0, outcome.applied)
        assertEquals(2, outcome.restored)
        assertEquals(1, outcome.skipped)
        assertEquals(setOf("p1", "p2"), outcome.changedGuids)
        assertEquals(original1, outcome.profiles.getValue("p1"))
        assertEquals(original2, outcome.profiles.getValue("p2"))
        assertEquals(own, outcome.profiles.getValue("own"))
        assertNull(outcome.profiles.getValue("p1").cfDialModeOriginal)
        assertNull(outcome.profiles.getValue("p2").cfDialModeOriginal)
    }

    // ---- Subscription refresh (ProfileReplacement keeps GUIDs) ----

    @Test
    fun refreshWithSubscriptionPresetOnSavesFreshValuesAsTheNewSnapshotAndReappliesTheOverride() {
        val oldFetch = profile(server = "old.example.com", remarks = "node").copy(
            dialMode = "old.dial",
            finalMask = "OLD_MASK",
            echConfigList = "OLD_ECH",
            fingerPrint = "firefox",
        )
        val freshFetch = profile(server = "new.example.com", remarks = "node").copy(
            dialMode = "new.dial",
            finalMask = "NEW_MASK",
            echConfigList = "NEW_ECH",
            fingerPrint = "safari",
        )
        val current = on(oldFetch, MODE_IPV4_DECOY, source = SOURCE_SUBSCRIPTION)
        val sub = SubscriptionItem(remarks = "sub", cfDialModeEnabled = true, cfDialModeMode = MODE_IPV4_DECOY)

        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to current),
            fresh = mapOf("g" to freshFetch),
            subscription = sub,
        ).getValue("g")

        // The override is still applied in Mode 1...
        assertEquals("188.114.99.0", refreshed.server)
        assertEquals("Decoy222.auto.chatgpt.com", refreshed.dialMode)
        assertEquals("", refreshed.finalMask)
        assertEquals("", refreshed.echConfigList)
        assertEquals("chrome", refreshed.fingerPrint)
        assertEquals(SOURCE_SUBSCRIPTION, refreshed.cfDialModeSource)
        // ...and the freshly fetched values are the new true original snapshot.
        assertEquals(fiveFields(freshFetch), refreshed.cfDialModeOriginal)
        assertEquals("new.example.com", refreshed.cfDialModeOriginal!!.server)
        assertEquals("new.dial", refreshed.cfDialModeOriginal!!.dialMode)
        assertEquals("NEW_MASK", refreshed.cfDialModeOriginal!!.finalMask)
        assertEquals("NEW_ECH", refreshed.cfDialModeOriginal!!.echConfigList)
        assertEquals("safari", refreshed.cfDialModeOriginal!!.fingerPrint)

        // Turning the subscription preset off later restores the latest fetched values.
        val restored = CloudflareDialModePreset.applyToSubscriptionProfiles(
            mapOf("g" to refreshed), enabled = false,
        ).profiles.getValue("g")
        assertEquals(fiveFields(freshFetch), fiveFields(restored))
        assertNull(restored.cfDialModeEnabled)
        assertNull(restored.cfDialModeOriginal)
        // Non-five fields that were part of the fetched profile stay as they were.
        assertEquals(freshFetch.remarks, restored.remarks)
        assertEquals(freshFetch.password, restored.password)
    }

    @Test
    fun refreshWithSubscriptionPresetInMode2KeepsTheFreshFinalMaskEchAndFingerprint() {
        val oldFetch = profile(server = "old.example.com")
        val freshFetch = profile(server = "new.example.com").copy(
            dialMode = "new.dial",
            finalMask = "NEW_MASK",
            echConfigList = "NEW_ECH",
            fingerPrint = "safari",
        )
        val current = on(oldFetch, MODE_IPV6_OOB, ipv6 = "2a06:98c1:3120::", source = SOURCE_SUBSCRIPTION)
        val sub = SubscriptionItem(
            remarks = "sub",
            cfDialModeEnabled = true,
            cfDialModeMode = MODE_IPV6_OOB,
            cfDialModeIpv6 = "2a06:98c1:3120::",
        )
        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to current),
            fresh = mapOf("g" to freshFetch),
            subscription = sub,
        ).getValue("g")

        assertEquals("2a06:98c1:3120::", refreshed.server)
        assertEquals("oob.0", refreshed.dialMode)
        assertEquals("NEW_MASK", refreshed.finalMask)
        assertEquals("NEW_ECH", refreshed.echConfigList)
        assertEquals("safari", refreshed.fingerPrint)
        assertEquals(fiveFields(freshFetch), refreshed.cfDialModeOriginal)

        val restored = CloudflareDialModePreset.applyToSubscriptionProfiles(
            mapOf("g" to refreshed), enabled = false,
        ).profiles.getValue("g")
        assertEquals(fiveFields(freshFetch), fiveFields(restored))
    }

    @Test
    fun refreshPreservesAnExplicitPerConfigOverrideWithTheFreshSnapshot() {
        val oldFetch = profile(server = "old.example.com").copy(finalMask = "OLD_MASK", fingerPrint = "firefox")
        val freshFetch = profile(server = "new.example.com").copy(
            dialMode = "new.dial",
            finalMask = "NEW_MASK",
            echConfigList = "NEW_ECH",
            fingerPrint = "safari",
        )
        val current = on(oldFetch, MODE_IPV6_OOB, ipv6 = "2a06:98c1:3120::", source = SOURCE_PROFILE)
        // The subscription may even be on with a different mode: the per-config override stays.
        val sub = SubscriptionItem(remarks = "sub", cfDialModeEnabled = true, cfDialModeMode = MODE_IPV4_DECOY)

        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to current),
            fresh = mapOf("g" to freshFetch),
            subscription = sub,
        ).getValue("g")

        assertEquals(SOURCE_PROFILE, refreshed.cfDialModeSource)
        assertEquals(MODE_IPV6_OOB, refreshed.cfDialModeMode)
        assertEquals("2a06:98c1:3120::", refreshed.server)
        assertEquals("oob.0", refreshed.dialMode)
        assertEquals("NEW_MASK", refreshed.finalMask)
        assertEquals("NEW_ECH", refreshed.echConfigList)
        assertEquals("safari", refreshed.fingerPrint)
        assertEquals(fiveFields(freshFetch), refreshed.cfDialModeOriginal)

        // Turning it off restores the freshly fetched values, not the old ones.
        val restored = off(refreshed)
        assertEquals(fiveFields(freshFetch), fiveFields(restored))
        assertNull(restored.cfDialModeEnabled)
        assertNull(restored.cfDialModeSource)
    }

    @Test
    fun refreshLeavesProfilesUntouchedWhenThePresetIsOff() {
        val oldFetch = profile(server = "old.example.com")
        val freshFetch = profile(server = "new.example.com").copy(dialMode = "new.dial", finalMask = "NEW_MASK")
        val sub = SubscriptionItem(remarks = "sub", cfDialModeEnabled = false)
        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to freshFetch),
            fresh = mapOf("g" to freshFetch),
            subscription = sub,
        ).getValue("g")
        assertEquals(freshFetch, refreshed)
        assertEquals("new.example.com", refreshed.server)
        assertNull(refreshed.cfDialModeEnabled)

        // A profile still marked subscription-sourced while the subscription is off is cleaned up to the fresh values.
        val stale = on(oldFetch, MODE_IPV4_DECOY, source = SOURCE_SUBSCRIPTION)
        val cleaned = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to stale),
            fresh = mapOf("g" to freshFetch),
            subscription = sub,
        ).getValue("g")
        assertEquals(fiveFields(freshFetch), fiveFields(cleaned))
        assertNull(cleaned.cfDialModeEnabled)
        assertNull(cleaned.cfDialModeOriginal)
    }

    @Test
    fun aNewProfileInAnEnabledSubscriptionGetsThePresetOnRefresh() {
        val fresh = profile(server = "new.example.com").copy(dialMode = "new.dial", finalMask = "NEW_MASK")
        val sub = SubscriptionItem(remarks = "sub", cfDialModeEnabled = true)
        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("new" to fresh),
            fresh = mapOf("new" to fresh),
            subscription = sub,
        ).getValue("new")
        assertEquals("188.114.99.0", refreshed.server)
        assertEquals("Decoy222.auto.chatgpt.com", refreshed.dialMode)
        assertEquals(SOURCE_SUBSCRIPTION, refreshed.cfDialModeSource)
        assertEquals(fiveFields(fresh), refreshed.cfDialModeOriginal)
    }

    @Test
    fun aNullSubscriptionLeavesTheProfilesAsTheyAre() {
        val p = profile()
        val out = CloudflareDialModePreset.refreshProfiles(mapOf("g" to p), mapOf("g" to p), null)
        assertEquals(p, out.getValue("g"))
    }

    // ---- Mode 1 editable IPv4 & decoy domain (2.4.9-Spg5) ----

    @Test
    fun customIpv4ValidationAcceptsCleanAddressesAndRejectsInvalidOnes() {
        val valid = listOf(
            "188.114.99.0" to "188.114.99.0",
            " 162.159.198.1 " to "162.159.198.1",
            "0.0.0.0" to "0.0.0.0",
            "255.255.255.255" to "255.255.255.255",
            "104.16.1.1" to "104.16.1.1",
        )
        valid.forEach { (raw, expected) ->
            assertTrue(CloudflareDialModePreset.isValidIpv4(raw), "should accept [$raw]")
            assertEquals(expected, CloudflareDialModePreset.normalizeIpv4(raw))
        }
        val invalid = listOf(
            null, "", "   ", "not-an-ip", "188.114.99", "188.114.99.0.1",
            "256.0.0.1", "188.114.99.256", "188.114.099.0", "01.2.3.4",
            "188.114.99.-1", "188.114.99.0:443", "[188.114.99.0]",
            "188.114. 99.0", "188.114.99.", "a.b.c.d", "188.114.99.0/24",
        )
        invalid.forEach { raw ->
            assertFalse(CloudflareDialModePreset.isValidIpv4(raw), "should reject [$raw]")
            assertNull(CloudflareDialModePreset.normalizeIpv4(raw), "normalize should be null for [$raw]")
        }
        assertEquals("188.114.99.0", CloudflareDialModePreset.resolvedIpv4(null))
        assertEquals("188.114.99.0", CloudflareDialModePreset.resolvedIpv4("nope"))
        assertEquals("162.159.198.1", CloudflareDialModePreset.resolvedIpv4(" 162.159.198.1 "))
    }

    @Test
    fun decoyDomainValidationAcceptsDomainsAndRejectsInvalidOnes() {
        val valid = listOf(
            "chatgpt.com" to "chatgpt.com",
            "  www.chess.com  " to "www.chess.com",
            "speedtest.net" to "speedtest.net",
            "ChatGPT.COM" to "ChatGPT.COM", // case kept as written
            "a-b.c1.example.co.uk" to "a-b.c1.example.co.uk",
            "xn--bcher-kva.example" to "xn--bcher-kva.example",
        )
        valid.forEach { (raw, expected) ->
            assertTrue(CloudflareDialModePreset.isValidDecoyDomain(raw), "should accept [$raw]")
            assertEquals(expected, CloudflareDialModePreset.normalizeDecoyDomain(raw))
        }
        val invalid = listOf(
            null, "", "   ", "localhost", "chatgpt", "https://chatgpt.com",
            "chatgpt.com/path", "chatgpt.com:443", "user@chatgpt.com",
            ".chatgpt.com", "chatgpt.com.", "chat..gpt.com", "chat gpt.com",
            "-chatgpt.com", "chatgpt-.com", "chat_gpt.com", "1.2.3.4", "chatgpt.123",
        )
        invalid.forEach { raw ->
            assertFalse(CloudflareDialModePreset.isValidDecoyDomain(raw), "should reject [$raw]")
            assertNull(CloudflareDialModePreset.normalizeDecoyDomain(raw), "normalize should be null for [$raw]")
        }
        assertEquals("chatgpt.com", CloudflareDialModePreset.resolvedDecoyDomain(null))
        assertEquals("chatgpt.com", CloudflareDialModePreset.resolvedDecoyDomain("nope"))
        assertEquals("www.chess.com", CloudflareDialModePreset.resolvedDecoyDomain("  www.chess.com "))
        assertEquals("Decoy222.auto.chatgpt.com", CloudflareDialModePreset.decoyDialMode(null))
        assertEquals("Decoy222.auto.www.chess.com", CloudflareDialModePreset.decoyDialMode("www.chess.com"))
        // The Decoy222.auto. prefix keeps its exact case whatever the domain's case.
        assertEquals("Decoy222.auto.ChatGPT.COM", CloudflareDialModePreset.decoyDialMode("ChatGPT.COM"))
    }

    @Test
    fun mode1UsesCustomIpv4AndDomainWhileKeepingTheOriginalSnapshot() {
        val original = profile()
        val applied = on(original, MODE_IPV4_DECOY, ipv4 = " 162.159.198.7 ", domain = " www.chess.com ")
        assertEquals("162.159.198.7", applied.server)
        assertEquals("Decoy222.auto.www.chess.com", applied.dialMode)
        assertEquals("", applied.finalMask)
        assertEquals("", applied.echConfigList)
        assertEquals("chrome", applied.fingerPrint)
        assertEquals("162.159.198.7", applied.cfDialModeIpv4)
        assertEquals("www.chess.com", applied.cfDialModeDomain)
        assertEquals(MODE_IPV4_DECOY, applied.cfDialModeMode)
        assertEquals(fiveFields(original), applied.cfDialModeOriginal)

        // Turning it off restores all five original fields byte-for-byte.
        val restored = off(applied)
        assertEquals(original, restored)
        assertNull(restored.cfDialModeIpv4)
        assertNull(restored.cfDialModeDomain)
    }

    @Test
    fun changingMode1Ipv4AndDomainUpdatesTheAppliedProfileAndKeepsTheOriginalSnapshot() {
        val original = profile()
        val mode1 = on(original, MODE_IPV4_DECOY)
        val changed = on(mode1, MODE_IPV4_DECOY, ipv4 = "104.16.1.1", domain = "chat.openai.com")
        assertEquals("104.16.1.1", changed.server)
        assertEquals("Decoy222.auto.chat.openai.com", changed.dialMode)
        assertEquals("104.16.1.1", changed.cfDialModeIpv4)
        assertEquals("chat.openai.com", changed.cfDialModeDomain)
        // The snapshot captured OFF -> ON is never overwritten by an override change.
        assertEquals(fiveFields(original), changed.cfDialModeOriginal)
        assertEquals(original.dialMode, changed.cfDialModeOriginal!!.dialMode)
        // Every change restarts from the original, so finalMask/ech/fingerprint stay the Mode 1 values.
        assertEquals("", changed.finalMask)
        assertEquals("", changed.echConfigList)
        assertEquals("chrome", changed.fingerPrint)
        assertEquals(original, off(changed))
    }

    @Test
    fun invalidMode1Ipv4OrDomainFallsBackToTheDefaultsSafely() {
        val original = profile()
        val applied = on(original, MODE_IPV4_DECOY, ipv4 = "999.1.1.1", domain = "bad domain")
        assertEquals("188.114.99.0", applied.server)
        assertEquals("Decoy222.auto.chatgpt.com", applied.dialMode)
        assertNull(applied.cfDialModeIpv4)
        assertNull(applied.cfDialModeDomain)
        assertEquals(fiveFields(original), applied.cfDialModeOriginal)
        assertEquals(original, off(applied))

        // A custom IPv4 with a custom domain, switched to Mode 2 and back with the same overrides,
        // always starts from the original snapshot and ends with the same custom Mode 1 values.
        val custom = on(original, MODE_IPV4_DECOY, ipv4 = "162.159.198.7", domain = "speedtest.net")
        val mode2 = on(custom, MODE_IPV6_OOB, ipv6 = "2a06:98c1:3120::", ipv4 = "162.159.198.7", domain = "speedtest.net")
        assertEquals("oob.0", mode2.dialMode)
        assertEquals("2a06:98c1:3120::", mode2.server)
        assertEquals(original.finalMask, mode2.finalMask)
        assertEquals(fiveFields(original), mode2.cfDialModeOriginal)
        val back = on(mode2, MODE_IPV4_DECOY, ipv4 = "162.159.198.7", domain = "speedtest.net")
        assertEquals("162.159.198.7", back.server)
        assertEquals("Decoy222.auto.speedtest.net", back.dialMode)
        assertEquals(fiveFields(original), back.cfDialModeOriginal)
        assertEquals(original, off(back))
    }

    @Test
    fun subscriptionPresetAppliesItsCustomMode1Ipv4AndDomainAndRefreshUsesThemLater() {
        val original = profile(EConfigType.VLESS, remarks = "sub-node")
        val outcome = CloudflareDialModePreset.applyToSubscriptionProfiles(
            mapOf("g" to original),
            enabled = true,
            mode = MODE_IPV4_DECOY,
            ipv4 = "162.159.198.7",
            domain = "www.chess.com",
        )
        val applied = outcome.profiles.getValue("g")
        assertEquals("162.159.198.7", applied.server)
        assertEquals("Decoy222.auto.www.chess.com", applied.dialMode)
        assertEquals("162.159.198.7", applied.cfDialModeIpv4)
        assertEquals("www.chess.com", applied.cfDialModeDomain)
        assertEquals(SOURCE_SUBSCRIPTION, applied.cfDialModeSource)
        assertEquals(fiveFields(original), applied.cfDialModeOriginal)

        // A subscription refresh saves the fresh values as the new snapshot and re-applies the
        // subscription's own custom IPv4/domain on top of them.
        val fresh = profile(EConfigType.VLESS, server = "fresh.example.com", remarks = "sub-node")
        val sub = SubscriptionItem(
            remarks = "sub",
            cfDialModeEnabled = true,
            cfDialModeMode = MODE_IPV4_DECOY,
            cfDialModeIpv4 = "162.159.198.7",
            cfDialModeDomain = "www.chess.com",
        )
        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to applied),
            fresh = mapOf("g" to fresh),
            subscription = sub,
        ).getValue("g")
        assertEquals("162.159.198.7", refreshed.server)
        assertEquals("Decoy222.auto.www.chess.com", refreshed.dialMode)
        assertEquals(fiveFields(fresh), refreshed.cfDialModeOriginal)

        // Turning it off restores the fresh originals and clears the stored overrides.
        val restored = CloudflareDialModePreset.applyToSubscriptionProfiles(
            mapOf("g" to refreshed), enabled = false,
        ).profiles.getValue("g")
        assertEquals(fiveFields(fresh), fiveFields(restored))
        assertNull(restored.cfDialModeIpv4)
        assertNull(restored.cfDialModeDomain)
    }

    @Test
    fun refreshKeepsAPerConfigCustomMode1Ipv4AndDomainWithTheFreshSnapshot() {
        val oldFetch = profile(server = "old.example.com")
        val freshFetch = profile(server = "new.example.com").copy(finalMask = "NEW_MASK", fingerPrint = "safari")
        val current = on(
            oldFetch,
            MODE_IPV4_DECOY,
            source = SOURCE_PROFILE,
            ipv4 = "104.16.1.1",
            domain = "chat.openai.com",
        )
        val sub = SubscriptionItem(
            remarks = "sub",
            cfDialModeEnabled = true,
            cfDialModeMode = MODE_IPV4_DECOY,
            cfDialModeIpv4 = "162.159.198.7",
            cfDialModeDomain = "www.chess.com",
        )
        val refreshed = CloudflareDialModePreset.refreshProfiles(
            profiles = mapOf("g" to current),
            fresh = mapOf("g" to freshFetch),
            subscription = sub,
        ).getValue("g")
        assertEquals(SOURCE_PROFILE, refreshed.cfDialModeSource)
        assertEquals("104.16.1.1", refreshed.server)
        assertEquals("Decoy222.auto.chat.openai.com", refreshed.dialMode)
        assertEquals("104.16.1.1", refreshed.cfDialModeIpv4)
        assertEquals("chat.openai.com", refreshed.cfDialModeDomain)
        assertEquals(fiveFields(freshFetch), refreshed.cfDialModeOriginal)
        assertEquals(fiveFields(freshFetch), fiveFields(off(refreshed)))
    }
}
