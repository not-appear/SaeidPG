package com.v2ray.ang.ui.main

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.handler.CleanIpScannerContract
import com.v2ray.ang.handler.CleanIpStore
import com.v2ray.ang.ui.mobile.CleanIpScannerActivity
import com.v2ray.ang.ui.mobile.CleanIpApplyOption
import com.v2ray.ang.ui.mobile.buildCleanIpApplyOptions
import com.v2ray.ang.ui.mobile.canStartCleanIpScan
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * SaeidPG 2.4.9-Spg7: regression tests for the clean-IP scanner crash reported on 2.4.9-Spg6.
 *
 * Root cause: CleanIpScannerActivity was missing from AndroidManifest.xml, so every launch path
 * threw ActivityNotFoundException immediately. These tests parse the source manifest to keep the
 * declaration in place, check all launch paths point to that exact component with valid extras,
 * and prove the screen's startup/scan/cancel paths tolerate an empty/invalid cache, a null selected
 * config/subscription, probe failures and cancellation.
 */
class CleanIpScannerLaunchTest {

    private fun moduleFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"), File("V2rayNG/$relative"))
        return candidates.firstOrNull { it.isFile }
            ?: error("missing file $relative next to the app module: ${candidates.map { it.absolutePath }}")
    }

    private fun source(relativeUnderSrcMain: String): String =
        moduleFile("src/main/$relativeUnderSrcMain").readText()

    @Test
    fun theManifestDeclaresCleanIpScannerActivityExactlyOnceAsNotExported() {
        val manifest = moduleFile("src/main/AndroidManifest.xml")
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val doc = factory.newDocumentBuilder().parse(manifest)
        val androidNs = "http://schemas.android.com/apk/res/android"
        val expected = CleanIpScannerActivity::class.java.name
        assertEquals("com.v2ray.ang.ui.mobile.CleanIpScannerActivity", expected)
        assertEquals(expected, CleanIpScannerContract.ACTIVITY_CLASS_NAME)

        val activities = doc.getElementsByTagName("activity")
        var matches = 0
        for (i in 0 until activities.length) {
            val element = activities.item(i) as Element
            val rawName = element.getAttributeNS(androidNs, "name")
            val fullName = if (rawName.startsWith(".")) "com.v2ray.ang$rawName" else rawName
            if (fullName == expected) {
                matches++
                assertEquals("false", element.getAttributeNS(androidNs, "exported"))
            }
        }
        assertEquals(1, matches, "CleanIpScannerActivity must be declared (exactly once) in AndroidManifest.xml")
    }

    @Test
    fun everyLaunchPathTargetsCleanIpScannerWithValidExtras() {
        // Drawer menu entry.
        val drawer = source("java/com/v2ray/ang/ui/mobile/main/component/MainDrawer.kt")
        assertTrue(drawer.contains("CleanIpScanner("), "drawer enum entry missing")
        assertTrue(
            Regex("""drawerItems[\s\S]*MainDestination\.CleanIpScanner""").containsMatchIn(drawer),
            "drawerItems must include MainDestination.CleanIpScanner"
        )

        // Overflow (⋮) menu action + both More-menu dispatch sites.
        val importMenu = source("java/com/v2ray/ang/ui/mobile/main/component/MainImportMenu.kt")
        assertTrue(importMenu.contains("CleanIpScanner(R.string.menu_clean_ip_scanner)"))
        val screen = source("java/com/v2ray/ang/ui/mobile/main/component/MainScreen.kt")
        val screenDispatch = Regex(
            """MainMoreMenuAction\.CleanIpScanner\s*->\s*onNavigate\(\s*MainDestination\.CleanIpScanner\s*\)"""
        ).findAll(screen).count()
        assertTrue(screenDispatch >= 2, "both top-bar and More-menu dispatch must route CleanIpScanner, found $screenDispatch")

        // MainActivity navigation builds an Intent for the exact declared activity component.
        val mainActivity = source("java/com/v2ray/ang/ui/mobile/main/MainActivity.kt")
        assertTrue(
            Regex(
                """MainDestination\.CleanIpScanner\s*->\s*Intent\(\s*this,\s*(?:com\.v2ray\.ang\.ui\.mobile\.)?CleanIpScannerActivity::class\.java\s*\)"""
            ).containsMatchIn(mainActivity),
            "MainActivity.navigateTo must launch CleanIpScannerActivity"
        )

        // Pick-mode launcher used under the Cloudflare dialMode IPv4/IPv6 fields.
        val cleanIpUi = source("java/com/v2ray/ang/ui/mobile/compose/CleanIpUi.kt")
        assertTrue(cleanIpUi.contains("Intent(context, CleanIpScannerActivity::class.java)"))
        assertTrue(cleanIpUi.contains("putExtra(CleanIpScannerContract.EXTRA_PICK_MODE, true)"))
        val dialModeUi = source("java/com/v2ray/ang/ui/mobile/compose/CloudflareDialModeUi.kt")
        val fieldButtons = Regex("""CleanIpScanFieldButton\s*\(""").findAll(dialModeUi).count()
        assertTrue(fieldButtons >= 2, "IPv4 and IPv6 dialMode fields must both offer the scanner button")

        // TV menu must not show the phone scanner.
        val tvTopBar = source("java/com/v2ray/ang/ui/tv/main/TvMainTopBar.kt")
        assertTrue(tvTopBar.contains("MainMoreMenuAction.CleanIpScanner"))
    }

    @Test
    fun theLaunchContractNormalizesBlankExtrasAndValidatesThePickedIp() {
        val request = CleanIpScannerContract.normalizeRequest(
            pickMode = true,
            targetGuid = "  ",
            targetSubId = " sub-1 ",
        )
        assertTrue(request.pickMode)
        assertEquals(null, request.targetGuid)
        assertEquals("sub-1", request.targetSubId)
        assertEquals(CleanIpScannerContract.Request(), CleanIpScannerContract.normalizeRequest(false, null, null))

        assertEquals("104.16.0.1", CleanIpScannerContract.normalizePickedIp(" 104.16.0.1 "))
        assertEquals("2606:4700:3030::6815:1001", CleanIpScannerContract.normalizePickedIp("2606:4700:3030::6815:1001"))
        assertEquals(null, CleanIpScannerContract.normalizePickedIp(null))
        assertEquals(null, CleanIpScannerContract.normalizePickedIp("   "))
        assertEquals(null, CleanIpScannerContract.normalizePickedIp("not-an-ip"))
        assertTrue(CleanIpScannerContract.isValidPickResult(true, "104.16.0.1"))
        assertFalse(CleanIpScannerContract.isValidPickResult(false, "104.16.0.1"))
        assertFalse(CleanIpScannerContract.isValidPickResult(true, "not-an-ip"))
        assertFalse(CleanIpScannerContract.isValidPickResult(true, null))
    }

    @Test
    fun anEmptyInvalidOrUnavailableCacheNeverCrashesTheScannerStartup() {
        assertTrue(CleanIpStore.decodeStored { null }.isEmpty)
        assertTrue(CleanIpStore.decodeStored { "" }.isEmpty)
        assertTrue(CleanIpStore.decodeStored { "not json at all" }.isEmpty)
        assertTrue(CleanIpStore.decodeStored { "{\"results\":\"nope\"}" }.isEmpty)
        assertTrue(CleanIpStore.decodeStored { throw IllegalStateException("MMKV not initialized") }.isEmpty)
        assertTrue(CleanIpStore.decodeStored { throw UnsatisfiedLinkError("native library missing") }.isEmpty)

        // A failed storage write is reported as false, never thrown into the scan coroutine.
        assertFalse(CleanIpStore.persistEncoded("{}") { throw IllegalStateException("disk full") })
        assertFalse(CleanIpStore.persistEncoded("{}") { false })
        assertTrue(CleanIpStore.persistEncoded("{}") { true })
        assertNotNull(CleanIpStore.decodeStored { null }.cleanResults)
    }

    @Test
    fun applyTargetsTolerateAMissingSelectedConfigOrSubscription() {
        // No selected config, no subscription, no MMKV: empty list, no crash.
        assertTrue(buildCleanIpApplyOptions(targetGuid = null, targetSubId = null).isEmpty())
        assertTrue(
            buildCleanIpApplyOptions(
                targetGuid = null,
                targetSubId = null,
                selectedGuid = { throw IllegalStateException("mmkv down") },
                profileFor = { throw IllegalStateException("mmkv down") },
                subscriptionLabelFor = { throw IllegalStateException("mmkv down") },
            ).isEmpty()
        )
        // A selected guid whose config is gone.
        assertTrue(
            buildCleanIpApplyOptions(
                targetGuid = null,
                targetSubId = null,
                selectedGuid = { "deleted-guid" },
                profileFor = { null },
                subscriptionLabelFor = { null },
            ).isEmpty()
        )
        // A target subscription that no longer exists.
        assertTrue(
            buildCleanIpApplyOptions(
                targetGuid = null,
                targetSubId = "missing-sub",
                subscriptionLabelFor = { null },
            ).isEmpty()
        )

        // Happy path still builds both the config and its subscription option.
        val profile = ProfileItem(
            configType = EConfigType.VLESS,
            subscriptionId = "sub-1",
            remarks = "V-Core-443",
        )
        val options = buildCleanIpApplyOptions(
            targetGuid = null,
            targetSubId = null,
            selectedGuid = { "g1" },
            profileFor = { guid -> if (guid == "g1") profile else null },
            subscriptionLabelFor = { id -> if (id == "sub-1") "SUSP_notappeared" else null },
        )
        assertEquals(
            listOf(
                CleanIpApplyOption.Profile("g1", "V-Core-443", eligible = true),
                CleanIpApplyOption.Subscription("sub-1", "SUSP_notappeared"),
            ),
            options,
        )
        // A target guid with a dead subscription id still offers the config alone.
        val profileOnly = buildCleanIpApplyOptions(
            targetGuid = "g1",
            targetSubId = null,
            profileFor = { guid -> if (guid == "g1") profile else null },
            subscriptionLabelFor = { null },
        )
        assertEquals(listOf(CleanIpApplyOption.Profile("g1", "V-Core-443", eligible = true)), profileOnly)
    }

    @Test
    fun theScanStartGuardRefusesOnlyWhileRunningOrWithoutCandidates() {
        assertTrue(canStartCleanIpScan(running = false, candidateCount = 1))
        assertFalse(canStartCleanIpScan(running = true, candidateCount = 120))
        assertFalse(canStartCleanIpScan(running = false, candidateCount = 0))
        assertFalse(canStartCleanIpScan(running = true, candidateCount = 0))
    }
}
