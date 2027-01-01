package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg16: the live encrypted survival bundle — schema validation, the exact 3-tier order, the https-only
 * optional custom mirror, anti-rollback by `bundleVersion`, GCM tamper/wrong-passphrase handling (keep the last
 * valid cached bundle), freshness badge logic, the offline onboarding QR payload, Python↔Kotlin interop on the real
 * committed `presets/survival.enc` (when the vault passphrase is present in the environment) and the security
 * invariants of the code and assets (no private mirror URL, no hardcoded secrets, WebView layout fix).
 */
class SurvivalBundleTest {

    private val fast = 1000

    private fun file(vararg candidates: String): File {
        val found = candidates.map(::File).firstOrNull { it.isFile }
        assertNotNull(found, "missing file: ${candidates.toList()}")
        return found!!
    }

    private fun source(relativeUnderSrcMain: String): String {
        val candidates = listOf(
            File("src/main/$relativeUnderSrcMain"),
            File("app/src/main/$relativeUnderSrcMain"),
            File("V2rayNG/app/src/main/$relativeUnderSrcMain"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $relativeUnderSrcMain")
    }

    private fun survivalPreset(): File = file(
        "../../presets/survival.enc",
        "../presets/survival.enc",
        "presets/survival.enc"
    )

    private fun blobFor(
        version: Int,
        passphrase: String,
        schema: Int = 1,
        extra: String = "",
    ): ByteArray {
        val json = """{"schema":$schema,"bundleVersion":$version,"updatedAt":"2027-01-01 18:00 Asia/Tehran",""" +
            """"title":"Test Bundle","guideVersion":"2.4.9-Spg16","rescueData":{"sections":[""" +
            """{"id":"cdn-ips","title":"CDN IPs","note":"note","guideAnchor":"h-cdn-ips","items":[""" +
            """{"label":"Cloudflare","value":"188.114.99.0","kind":"clean_ip","note":"n"}]}]}$extra}"""
        return SurvivalBundleCrypto.encrypt(passphrase, json.toByteArray(Charsets.UTF_8), iterations = fast)
    }

    // ------------------------------------------------------------------ codec

    @Test
    fun codecParsesAValidBundleAndValidatesFields() {
        val json = """{
          "schema": 1, "bundleVersion": 3, "updatedAt": "2027-01-01 17:40", "title": "SaeidPG Survival Bundle",
          "guideVersion": "2.4.9-Spg16",
          "rescueData": {"sections": [
            {"id": "cdn-ips", "title": "CDN IPs", "note": "n", "warn": "w", "guideAnchor": "h-cdn-ips",
             "items": [
               {"label": "CF", "value": "188.114.99.0", "kind": "clean_ip", "note": "x"},
               {"label": "SNI", "value": "chatgpt.com", "kind": "sni"},
               {"label": "Mystery", "value": "abc", "kind": "something-unknown"},
               {"label": "NoValue", "value": "   "}
             ]},
            {"id": "bad id!", "title": "Sanitized"},
            {"id": "", "title": "no id"},
            {"title": "no id"}
          ]},
          "guideHtml": "<!DOCTYPE html><html><body>guide</body></html>"
        }"""
        val bundle = SurvivalBundleCodec.parse(json)
        assertNotNull(bundle)
        bundle!!
        assertEquals(1, bundle.schema)
        assertEquals(3, bundle.bundleVersion)
        assertEquals("2027-01-01 17:40", bundle.updatedAt)
        assertEquals("2.4.9-Spg16", bundle.guideVersion)
        assertEquals("<!DOCTYPE html><html><body>guide</body></html>", bundle.guideHtml)
        assertEquals(listOf("cdn-ips", "badid"), bundle.rescueData.sections.map { it.id })
        val items = bundle.rescueData.sections.first().items
        assertEquals(3, items.size, "blank values are dropped")
        assertEquals("clean_ip", items[0].kind)
        assertEquals("sni", items[1].kind)
        assertEquals("", items[2].kind, "unknown kinds degrade to plain copy items")
        assertEquals("h-cdn-ips", bundle.rescueData.sections.first().guideAnchor)
    }

    @Test
    fun codecRejectsUnsupportedSchemaMissingVersionAndEmptyBodies() {
        assertNull(SurvivalBundleCodec.parse(null))
        assertNull(SurvivalBundleCodec.parse(""))
        assertNull(SurvivalBundleCodec.parse("not json"))
        assertNull(SurvivalBundleCodec.parse("[]"))
        assertNull(SurvivalBundleCodec.parse("""{"schema":2,"bundleVersion":1,"updatedAt":"2027-01-01","rescueData":{"sections":[{"id":"a","title":"b","items":[{"label":"l","value":"v"}]}]}}"""))
        assertNull(SurvivalBundleCodec.parse("""{"schema":1,"bundleVersion":0,"updatedAt":"2027-01-01","rescueData":{"sections":[{"id":"a","title":"b","items":[{"label":"l","value":"v"}]}]}}"""))
        assertNull(SurvivalBundleCodec.parse("""{"schema":1,"updatedAt":"2027-01-01","rescueData":{"sections":[{"id":"a","title":"b","items":[{"label":"l","value":"v"}]}]}}"""))
        assertNull(SurvivalBundleCodec.parse("""{"schema":1,"bundleVersion":1,"updatedAt":"","rescueData":{"sections":[{"id":"a","title":"b","items":[{"label":"l","value":"v"}]}]}}"""))
        // nothing to show at all
        assertNull(SurvivalBundleCodec.parse("""{"schema":1,"bundleVersion":1,"updatedAt":"2027-01-01","rescueData":{"sections":[]}}"""))
        // a guide-only bundle (dynamic guide with no rescue sections) is still valid
        val guideOnly = SurvivalBundleCodec.parse("""{"schema":1,"bundleVersion":1,"updatedAt":"2027-01-01","guideHtml":"<html>x</html>"}""")
        assertNotNull(guideOnly)
        assertNull(guideOnly!!.rescueData.sections.firstOrNull())
        // an oversized guideHtml is ignored, not accepted
        val huge = SurvivalBundleCodec.parse("""{"schema":1,"bundleVersion":1,"updatedAt":"2027-01-01","rescueData":{"sections":[{"id":"a","title":"b","items":[{"label":"l","value":"v"}]}]},"guideHtml":"${"x".repeat(SurvivalBundleCodec.MAX_GUIDE_HTML_CHARS + 5)}"}""")
        assertNotNull(huge)
        assertNull(huge!!.guideHtml)
    }

    @Test
    fun rescueJsonForThePageExcludesGuideHtml() {
        val bundle = SurvivalBundleCodec.parse(
            """{"schema":1,"bundleVersion":7,"updatedAt":"2027-01-01","title":"T","guideVersion":"g",
               "rescueData":{"sections":[{"id":"s","title":"S","items":[{"label":"L","value":"V","kind":"sni"}]}]},
               "guideHtml":"<html>big guide</html>"}"""
        )!!
        val json = SurvivalBundleCodec.toRescueJson(bundle)
        assertTrue(json.contains("\"bundleVersion\":7"))
        assertTrue(json.contains("\"value\":\"V\""))
        assertTrue(json.contains("\"kind\":\"sni\""))
        assertFalse(json.contains("guideHtml"))
        assertFalse(json.contains("big guide"))
    }

    // ------------------------------------------------------------------ custom mirror & tier order

    @Test
    fun customMirrorMustBeHttpsWithADottedHost() {
        assertEquals("https://mirror.example.ir/spg16/survival.enc",
            SurvivalBundleRunner.validCustomMirrorUrl("  https://mirror.example.ir/spg16/survival.enc  "))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl(null))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl(""))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("   "))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("http://mirror.example.ir/survival.enc"))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("https://localhost/survival.enc"))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("https://user:pass@mirror.example.ir/x"))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("https://mirror.example.ir/has space"))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("ftp://mirror.example.ir/x"))
        assertNull(SurvivalBundleRunner.validCustomMirrorUrl("https://" + "a".repeat(600) + ".ir/x"))
    }

    @Test
    fun tierOrderIsGithubThenAltareThenOptionalCustom() {
        val blank = SurvivalBundleRunner.tierSources("")
        assertEquals(listOf(SurvivalTier.GITHUB, SurvivalTier.ALTARE), blank.map { it.tier })
        assertEquals(SurvivalBundleRunner.TIER1_URL, blank[0].url)
        assertEquals(SurvivalBundleRunner.TIER2_URL, blank[1].url)
        assertTrue(blank[0].url.startsWith("https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/survival.enc"))
        assertEquals("https://social-monitor.go.altare.global/spg16-mirror/survival.enc", blank[1].url)

        val withCustom = SurvivalBundleRunner.tierSources("https://mirror.example.ir/spg16/survival.enc")
        assertEquals(listOf(SurvivalTier.GITHUB, SurvivalTier.ALTARE, SurvivalTier.CUSTOM), withCustom.map { it.tier })
        assertEquals("https://mirror.example.ir/spg16/survival.enc", withCustom[2].url)

        // an invalid custom URL is ignored (never fetched over http)
        val invalid = SurvivalBundleRunner.tierSources("http://mirror.example.ir/survival.enc")
        assertEquals(listOf(SurvivalTier.GITHUB, SurvivalTier.ALTARE), invalid.map { it.tier })
    }

    // ------------------------------------------------------------------ anti-rollback & tamper

    @Test
    fun olderBundleVersionIsRefusedSameOrNewerIsAccepted() {
        val older = blobFor(version = 2, passphrase = "p")
        val same = blobFor(version = 5, passphrase = "p")
        val newer = blobFor(version = 6, passphrase = "p")

        val refused = SurvivalBundleRunner.decide(5, older, "p", fast)
        assertTrue(refused is SurvivalFetchDecision.RollbackRefused)
        assertEquals(2, (refused as SurvivalFetchDecision.RollbackRefused).foundVersion)
        assertEquals(5, refused.existingVersion)

        val acceptedSame = SurvivalBundleRunner.decide(5, same, "p", fast)
        assertTrue(acceptedSame is SurvivalFetchDecision.Accepted)
        assertEquals(5, (acceptedSame as SurvivalFetchDecision.Accepted).bundle.bundleVersion)

        val acceptedNewer = SurvivalBundleRunner.decide(5, newer, "p", fast)
        assertTrue(acceptedNewer is SurvivalFetchDecision.Accepted)
        assertEquals(6, (acceptedNewer as SurvivalFetchDecision.Accepted).bundle.bundleVersion)
    }

    @Test
    fun tamperedOrWrongPassphraseNeverBecomesAccepted() {
        val blob = blobFor(version = 4, passphrase = "right")
        val tampered = blob.copyOf()
        tampered[tampered.size - 2] = (tampered[tampered.size - 2].toInt() xor 0x20).toByte()
        assertTrue(SurvivalBundleRunner.decide(0, tampered, "right", fast) is SurvivalFetchDecision.WrongPassphrase)
        assertTrue(SurvivalBundleRunner.decide(0, blob, "wrong", fast) is SurvivalFetchDecision.WrongPassphrase)
        assertTrue(SurvivalBundleRunner.decide(0, null, "right", fast) is SurvivalFetchDecision.InvalidFormat)
        assertTrue(SurvivalBundleRunner.decide(0, "<html>404</html>".toByteArray(), "right", fast) is SurvivalFetchDecision.InvalidFormat)
        // valid crypto but schema/format invalid -> InvalidFormat, not accepted
        val badSchema = SurvivalBundleCrypto.encrypt("right", "{\"schema\":9}".toByteArray(), iterations = fast)
        assertTrue(SurvivalBundleRunner.decide(0, badSchema, "right", fast) is SurvivalFetchDecision.InvalidFormat)
    }

    @Test
    fun ladderFallsThroughFailedTiersToTheNextWorkingOne() {
        val good = blobFor(version = 3, passphrase = "p")
        val fetched = mutableListOf<String>()
        val outcome = SurvivalBundleRunner.run("p", 0, "", { url ->
            fetched += url
            when {
                url == SurvivalBundleRunner.TIER1_URL -> null // GitHub blocked
                url == SurvivalBundleRunner.TIER2_URL -> good
                else -> null
            }
        }, fast)
        assertTrue(outcome.ok)
        assertEquals(SurvivalTier.ALTARE, outcome.source)
        assertEquals(3, outcome.bundle!!.bundleVersion)
        assertEquals(1, outcome.attempted)
        assertEquals(listOf(SurvivalBundleRunner.TIER1_URL, SurvivalBundleRunner.TIER2_URL), fetched)
        assertTrue(outcome.acceptedBlob!!.contentEquals(good))
    }

    @Test
    fun staleMirrorOnTier1DoesNotBlockANewerTier2() {
        val older = blobFor(version = 1, passphrase = "p")
        val newer = blobFor(version = 3, passphrase = "p")
        val outcome = SurvivalBundleRunner.run("p", 2, "", { url ->
            if (url == SurvivalBundleRunner.TIER1_URL) older else newer
        }, fast)
        assertTrue(outcome.ok)
        assertEquals(3, outcome.bundle!!.bundleVersion)
        assertEquals(SurvivalTier.ALTARE, outcome.source)
    }

    @Test
    fun allStaleMirrorsReportRollbackRefusedAndKeepExisting() {
        val older = blobFor(version = 1, passphrase = "p")
        val outcome = SurvivalBundleRunner.run("p", 5, "", { older }, fast)
        assertFalse(outcome.ok)
        assertTrue(outcome.rollbackRefused)
        assertNull(outcome.acceptedBlob)
        assertNull(outcome.bundle)
        assertTrue(outcome.message.contains("قدیمی‌تر"), "message explains the refusal: ${outcome.message}")
        assertEquals(2, outcome.attempted)
    }

    @Test
    fun allTiersWrongPassphraseReportsWrongPassphrase() {
        val blob = blobFor(version = 3, passphrase = "right")
        val outcome = SurvivalBundleRunner.run("wrong", 0, "", { blob }, fast)
        assertFalse(outcome.ok)
        assertTrue(outcome.wrongPassphrase)
        assertNull(outcome.acceptedBlob)
        assertNull(outcome.bundle)
        assertFalse(outcome.rollbackRefused)
        // blank passphrase never fetches anything
        var called = 0
        val blank = SurvivalBundleRunner.run("   ", 0, "", { called++; blob }, fast)
        assertFalse(blank.ok)
        assertEquals(0, called)
        assertEquals(0, blank.attempted)
    }

    @Test
    fun customTierIsTriedLastOnlyWhenEntered() {
        val good = blobFor(version = 2, passphrase = "p")
        val custom = "https://mirror.example.ir/spg16/survival.enc"
        val outcome = SurvivalBundleRunner.run("p", 0, custom, { url ->
            if (url == custom) good else null
        }, fast)
        assertTrue(outcome.ok)
        assertEquals(SurvivalTier.CUSTOM, outcome.source)
        assertEquals(1, outcome.attempted)
        // without the custom URL the same ladder cannot reach it
        val without = SurvivalBundleRunner.run("p", 0, "", { url -> if (url == custom) good else null }, fast)
        assertFalse(without.ok)
        assertEquals(0, without.attempted)
    }

    // ------------------------------------------------------------------ status badge & QR

    @Test
    fun statusBadgeShowsSourceVersionAndWarningTintOnlyWhenNeeded() {
        val bundle = SurvivalBundleCodec.parseBytes(
            SurvivalBundleCrypto.decrypt("p", blobFor(3, "p"), fast).let { (it as SurvivalDecryptResult.Ok).plaintext }
        )!!
        val now = 1_700_000_000_000L
        val fresh = SurvivalBundleRunner.statusFor(bundle, "github", now - 60_000, now, hasPassphrase = true)
        assertEquals("GitHub", fresh.sourceLabel)
        assertEquals(3, fresh.bundleVersion)
        assertFalse(fresh.warn)

        val altare = SurvivalBundleRunner.statusFor(bundle, "altare", now - 60_000, now, true)
        assertEquals("Altare", altare.sourceLabel)

        val custom = SurvivalBundleRunner.statusFor(bundle, "custom", now - 60_000, now, true)
        assertEquals("Custom", custom.sourceLabel)

        val stale = SurvivalBundleRunner.statusFor(bundle, "github", now - SurvivalBundleRunner.FRESH_WINDOW_MS - 1, now, true)
        assertEquals("Cache", stale.sourceLabel)
        assertTrue(stale.warn)
        assertEquals("cache", stale.source)

        val offline = SurvivalBundleRunner.statusFor(null, null, 0, now, hasPassphrase = false)
        assertEquals("offline", offline.source)
        assertTrue(offline.warn)
        assertTrue(offline.message.contains("رمز"))

        val failed = SurvivalBundleRunner.statusFor(bundle, "github", now - 60_000, now, true, message = "رمز نادرست است")
        assertEquals("رمز نادرست است", failed.message)
        assertTrue(failed.warn, "a failed refresh message also tints the badge")
    }

    @Test
    fun onboardingQrPayloadContainsPassphraseAndTiersButOnlyAValidCustomUrl() {
        assertNull(SurvivalOnboarding.qrPayload(null, null, "t1", "t2"))
        assertNull(SurvivalOnboarding.qrPayload("   ", null, "t1", "t2"))
        val base = SurvivalOnboarding.qrPayload("family-pass", null, "https://t1/x", "https://t2/x")!!
        assertTrue(base.contains("\"passphrase\":\"family-pass\""))
        assertTrue(base.contains("\"tier1\":\"https://t1/x\""))
        assertTrue(base.contains("\"tier2\":\"https://t2/x\""))
        assertFalse(base.contains("tier3"))
        val withCustom = SurvivalOnboarding.qrPayload("family-pass", "https://mirror.example.ir/x", "https://t1/x", "https://t2/x")!!
        assertTrue(withCustom.contains("\"tier3\":\"https://mirror.example.ir/x\""))
        val badCustom = SurvivalOnboarding.qrPayload("family-pass", "http://insecure/x", "https://t1/x", "https://t2/x")!!
        assertFalse(badCustom.contains("tier3"), "a non-https custom URL never enters the QR")
    }

    @Test
    fun sectionHistoryIsOptionalDedupedAndCappedAt25() {
        // absent history defaults to an empty list
        val noHistory = SurvivalBundleCodec.parse(
            """{"schema":1,"bundleVersion":1,"updatedAt":"2027-01-01","rescueData":{"sections":[{"id":"s","title":"S","items":[{"label":"L","value":"V"}]}]}}"""
        )!!
        assertTrue(noHistory.rescueData.sections.first().history.isEmpty())

        // current values are skipped, duplicates keep one row, 30 candidates cap at 25
        val hist = (1..30).joinToString(",") { i ->
            """{"label":"L$i","value":"v$i","kind":"sni","lastSeenAt":"2027-01-0${(i % 9) + 1}"}"""
        }
        val json = """{"schema":1,"bundleVersion":1,"updatedAt":"2027-01-01","rescueData":{"sections":[
            {"id":"s","title":"S","items":[{"label":"cur","value":"v1","kind":"sni"}],
             "history":[$hist,{"label":"dup","value":"v2"},{"label":"blank","value":"  "},{"label":"x"}]}]}}"""
        val bundle = SurvivalBundleCodec.parse(json)!!
        val history = bundle.rescueData.sections.first().history
        assertEquals(25, history.size)
        assertFalse(history.any { it.value == "v1" }, "a current value must not repeat in the history drawer")
        assertEquals(1, history.count { it.value == "v2" }, "duplicate values collapse into one row")
        assertEquals("sni", history.first().kind)
        assertTrue(history.first().lastSeenAt.contains("2027-01-0"))

        // the rescue JSON sent to the page carries the history array and its timestamp
        val rescue = SurvivalBundleCodec.toRescueJson(bundle)
        assertTrue(rescue.contains("\"history\""))
        assertTrue(rescue.contains("\"lastSeenAt\":\"2027-01-0"))
    }

    // ------------------------------------------------------------------ real committed blob interop

    @Test
    fun committedSurvivalEncIsASpgencBlobAndDecryptsWithTheVaultKeyWhenAvailable() {
        val file = survivalPreset()
        val blob = file.readBytes()
        assertTrue(blob.size > 1000, "the committed bundle is a real blob, size=${blob.size}")
        assertEquals("SPGENC01", String(blob.copyOfRange(0, 8), Charsets.US_ASCII))
        // a wrong passphrase never authenticates the real blob
        assertTrue(SurvivalBundleCrypto.decrypt("definitely-not-the-key", blob, fast) is SurvivalDecryptResult.WrongPassphrase)
        // GCM-tampered copy of the real blob is rejected
        val tampered = blob.copyOf()
        tampered[blob.size / 2] = (tampered[blob.size / 2].toInt() xor 0x01).toByte()
        assertTrue(SurvivalBundleCrypto.decrypt("definitely-not-the-key", tampered, fast) is SurvivalDecryptResult.WrongPassphrase)

        // The vault passphrase is only present in the shell environment of this run; never hardcoded or printed.
        val key = System.getenv("SURVIVAL_BUNDLE_KEY")
        assumeTrue(!key.isNullOrBlank(), "SURVIVAL_BUNDLE_KEY is not in the test environment")
        val decrypted = SurvivalBundleCrypto.decrypt(key!!, blob)
        assertTrue(decrypted is SurvivalDecryptResult.Ok, "the Kotlin decryptor must authenticate the Python-built blob")
        val bundle = SurvivalBundleCodec.parseBytes((decrypted as SurvivalDecryptResult.Ok).plaintext)
        assertNotNull(bundle)
        bundle!!
        assertEquals(1, bundle.schema)
        assertTrue(bundle.bundleVersion >= 1)
        assertEquals("2.4.9-Spg16", bundle.guideVersion)
        assertTrue(bundle.rescueData.sections.size >= 8, "sections=${bundle.rescueData.sections.size}")
        val values = bundle.rescueData.sections.flatMap { it.items }.map { it.value }
        assertTrue(values.contains("188.114.99.0"))
        assertTrue(values.contains("chatgpt.com"))
        assertTrue(values.contains("https://sub.dnsly.cc/unbar"))
        assertTrue(values.contains("https://sub.btb.onl/unbar"))
        assertNotNull(bundle.guideHtml)
        assertTrue(bundle.guideHtml!!.contains("2.4.9-Spg16"))
        // the initial live bundle carries per-section history arrays within the 25-row cap
        val sectionsWithHistory = bundle.rescueData.sections.filter { it.history.isNotEmpty() }
        assertTrue(sectionsWithHistory.isNotEmpty(), "the live bundle keeps previous entries in history drawers")
        assertTrue(bundle.rescueData.sections.all { it.history.size <= SurvivalBundleCodec.MAX_HISTORY_PER_SECTION })
        assertTrue(bundle.rescueData.sections.all { sec ->
            val current = sec.items.map { it.value }.toSet()
            sec.history.none { it.value in current }
        }, "history never repeats an active entry")
    }

    // ------------------------------------------------------------------ security & wiring invariants (source)

    @Test
    fun noPrivateMirrorUrlOrHardcodedSecretInPublicCodeOrDocs() {
        val files = listOf(
            "java/com/v2ray/ang/handler/SurvivalBundleCrypto.kt",
            "java/com/v2ray/ang/handler/SurvivalBundle.kt",
            "java/com/v2ray/ang/handler/SurvivalBundleRunner.kt",
            "java/com/v2ray/ang/handler/SurvivalBundleStore.kt",
            "java/com/v2ray/ang/handler/RescueApplyStore.kt",
            "java/com/v2ray/ang/ui/mobile/OfflineGuideActivity.kt",
            "java/com/v2ray/ang/ui/mobile/SurvivalBundleActivity.kt",
            "assets/docs/quick-tips.html",
            "assets/docs/guide-saeidpg-android.html",
        )
        files.forEach { path ->
            val text = source(path)
            val privateHost = "wsp" + "mo"
            assertFalse(text.contains(privateHost, ignoreCase = true), "$path must not contain the private host")
            assertFalse(text.contains("SURVIVAL_BUNDLE_KEY"), "$path must not name the vault secret")
            assertFalse(text.contains("WSPMO_BRIDGE_TOKEN"), "$path must not name the bridge token")
        }
        // the store keeps the passphrase wrapped and never logs it
        val store = source("java/com/v2ray/ang/handler/SurvivalBundleStore.kt")
        assertTrue(store.contains("AndroidKeyStore"))
        assertTrue(store.contains("PREF_PASSPHRASE_WRAPPED"))
        assertFalse(store.contains("LogUtil.d"), "no debug logging in the passphrase store")
        assertFalse(store.contains("LogUtil.i"), "no info logging in the passphrase store")
        assertTrue(store.contains("passphrase wrap failed"), "wrap failure logs only the exception class")
        // the store does not add any HTTP base or custom URL constant
        assertTrue(store.contains("PREF_CUSTOM_MIRROR_URL"))
    }

    @Test
    fun webViewAndDocLayoutFixForMobileIsWired() {
        val activity = source("java/com/v2ray/ang/ui/mobile/OfflineGuideActivity.kt")
        assertTrue(activity.contains("setBackgroundColor(Color.BLACK)"))
        assertTrue(activity.contains("useWideViewPort = false"))
        assertTrue(activity.contains("loadWithOverviewMode = false"))
        assertTrue(activity.contains("WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING"))
        assertTrue(activity.contains("isHorizontalScrollBarEnabled = false"))
        assertTrue(activity.contains("addJavascriptInterface(OfflineBridge"))
        assertTrue(activity.contains("window.SpgSetStatus"))
        assertTrue(activity.contains("window.SpgApplyChunks"), "Spg17 hands the bundle over in chunks")
        assertTrue(activity.contains("window.SpgChunk"))
        assertTrue(activity.contains("blockNetworkLoads = true"))
        assertTrue(activity.contains("shouldInterceptRequest"))
        // the bridge only copies / applies a selection / opens screens — no network or file API
        listOf("java.net", "OkHttp", "HttpURLConnection", "openConnection", "https://", "http://").forEach { forbidden ->
            assertFalse(activity.contains(forbidden), "OfflineGuideActivity must not use $forbidden")
        }

        val quick = source("assets/docs/quick-tips.html")
        val guide = source("assets/docs/guide-saeidpg-android.html")
        listOf(quick, guide).forEach { doc ->
            assertTrue(doc.contains("""content="width=device-width, initial-scale=1.0, maximum-scale=5.0""""))
            assertTrue(doc.contains("overflow-x:hidden"))
            assertTrue(doc.contains("overflow-wrap:anywhere"))
            assertTrue(doc.contains("box-sizing:border-box"))
        }
        // the guide's tables are wrapped in a scrollable container
        assertTrue(guide.contains("class=\"table-scroll\""))
        assertFalse(Regex("""<table class="t">""").findAll(guide).any { m ->
            !guide.substring((m.range.first - 200).coerceAtLeast(0), m.range.first).trimEnd().endsWith("table-scroll\">")
        }, "every guide table must sit inside .table-scroll")
    }

    @Test
    fun rescueToolsPageIsDataFirstWithCopyAndApplyAndGuideAnchors() {
        val quick = source("assets/docs/quick-tips.html")
        assertTrue(quick.length < 120_000)
        listOf("#0B0F14", "#2DD4A0", "#000").forEach { assertTrue(quick.contains(it)) }
        // copy + apply bridge and fallbacks
        assertTrue(quick.contains("window.SpgBridge.copy"))
        assertTrue(quick.contains("window.SpgBridge.apply"))
        assertTrue(quick.contains("navigator.clipboard"))
        assertTrue(quick.contains("execCommand('copy')"))
        assertTrue(quick.contains("📋 کپی"))
        assertTrue(quick.contains("اعمال"))
        assertTrue(quick.contains("کپی شد ✓"))
        // the data sections the brief asked for
        listOf(
            "cdn-ips", "188.114.99.0", "104.16.0.1", "162.159.0.1",
            "sni", "chatgpt.com", "tcr9i.chat.openai.com", "npmjs.com",
            "resolvers", "1.1.1.1", "8.8.8.8", "9.9.9.9", "94.140.14.14", "cloudflare-dns.com/dns-query",
            "psiphon", "127.0.0.1:10808", "Upstream Proxy",
            "unbar", "https://sub.dnsly.cc/unbar", "https://sub.btb.onl/unbar",
            "https://github.com/viahamed/unbar/releases/tag/v1.1.2",
            "warp_masque_h3_1", "162.159.199.1:443", "162.159.199.2:443", "warp_wireguard", "Ironclad",
            "thefeed", "https://github.com/sartoopjj/thefeed", "https://t.me/thefeedconfig",
            "dns-tunnels", "https://t.me/whitedns", "https://github.com/masterking32/MasterDnsVPN",
            "https://github.com/Hidden-Node/GooseRelayVPN-AndroidClient",
            "https://github.com/anonvector/SlipNet/releases/tag/v2.5.6",
        ).forEach { needle -> assertTrue(quick.contains(needle), "Rescue Tools must carry: $needle") }
        // long conceptual explanations moved to the guide: no walkthrough steps or radar table here
        listOf("رادار چه می‌گوید", "CDN Fronting چیست", "قدم‌به‌قدم", "gVisor").forEach { moved ->
            assertFalse(quick.contains(moved), "conceptual text must live in the guide, not quick-tips: $moved")
        }
        // every section has a guide anchor link and the anchors exist in the guide
        val anchors = Regex(""""guideAnchor": "([a-z0-9_-]+)"""").findAll(quick).map { it.groupValues[1] }.toList()
        assertTrue(anchors.size >= 8, "anchors=$anchors")
        val guide = source("assets/docs/guide-saeidpg-android.html")
        anchors.forEach { anchor ->
            assertTrue(guide.contains("id=\"$anchor\""), "guide is missing anchor $anchor")
        }
        // freshness badge and bundle render hooks
        assertTrue(quick.contains("id=\"fresh\""))
        assertTrue(quick.contains("window.SpgSetStatus"))
        assertTrue(quick.contains("window.SpgApplyBundle"))
        // collapsed history drawer per section with copy buttons and timestamps
        assertTrue(quick.contains("تاریخچه قبلی‌ها"))
        assertTrue(quick.contains("details.hist"))
        assertTrue(quick.contains("\"history\""))
        assertTrue(quick.contains("lastSeenAt"))
        assertTrue(quick.contains("آخرین مشاهده:"))
        // Unbar warning stays explicit
        assertTrue(quick.contains("فقط اپ Unbar، نه Xray"))
    }

    @Test
    fun guideKeepsTheMovedRescueWalkthroughsWithCleanAnchors() {
        val guide = source("assets/docs/guide-saeidpg-android.html")
        assertTrue(guide.contains("2.4.9-Spg16"), "the Spg16 chapter stays as history")
        assertTrue(guide.contains("2.4.9-Spg17"))
        assertTrue(guide.contains("4000785"))
        listOf(
            "h-cdn-ips", "h-sni", "h-dns-resolvers", "h-psiphon-proxies", "h-radar-table",
            "h-whitedns", "h-thefeed", "h-dns-tunnels", "h-slipnet", "h-psiphon-app",
            "h-rescue-saiedpg", "h-spg16-fixes", "h-cdn-what", "h-psiphon-upstream", "h-unbar", "h-warp294",
        ).forEach { anchor -> assertTrue(guide.contains("id=\"$anchor\""), "guide missing anchor: $anchor") }
        listOf(
            "UDP سالم", "UDP محدود", "قطعی کامل",
            "CDN Fronting چیست", "رادار چه می‌گوید",
            "soar://", "cottendns://", "2441", "2444",
            "اسکن بانک ریزالور", "Mirror", "gVisor", "۱۲–۱۳ ساعت",
            "Chain through Psiphon", "Upstream Proxy",
            "WARP MASQUE h3 (ECH, IPv4)", "WARP WireGuard (Ironclad)",
            "bundleVersion", "AES-256-GCM", "PBKDF2-HMAC-SHA256", "QR",
        ).forEach { needle -> assertTrue(guide.contains(needle), "guide must explain: $needle") }
        // every anchor link inside the guide resolves
        val ids = Regex("""id="([^"]+)"""").findAll(guide).map { it.groupValues[1] }.toSet()
        val missing = Regex("""href="([^"]+)"""").findAll(guide).map { it.groupValues[1] }
            .filter { it.startsWith("#") && it.drop(1) !in ids }
            .toList()
        assertTrue(missing.isEmpty(), "guide anchors without a target: $missing")
    }

    @Test
    fun rescueApplyStoreOnlyAcceptsValidatedNativeKindsAndNeverConnects() {
        // the three WARP recipes of Patt/294 map to indices 0..2, everything else is -1
        assertEquals(0, RescueApplyStore.warpIndexFor("warp_masque_h3_1"))
        assertEquals(1, RescueApplyStore.warpIndexFor("warp_masque_h3_2"))
        assertEquals(2, RescueApplyStore.warpIndexFor("warp_wireguard"))
        assertEquals(-1, RescueApplyStore.warpIndexFor("url"))
        assertEquals(-1, RescueApplyStore.warpIndexFor(""))
        assertTrue(RescueApplyStore.isNativeKind("clean_ip"))
        assertTrue(RescueApplyStore.isNativeKind("sni"))
        assertTrue(RescueApplyStore.isNativeKind("warp_wireguard"))
        assertFalse(RescueApplyStore.isNativeKind("url"))
        // invalid values are rejected before anything is stored
        assertTrue(RescueApplyStore.apply("clean_ip", "not-an-ip").startsWith("ERR:"))
        assertTrue(RescueApplyStore.apply("clean_ip", "").startsWith("ERR:"))
        assertTrue(RescueApplyStore.apply("sni", "bad domain with spaces").startsWith("ERR:"))
        assertTrue(RescueApplyStore.apply("sni", "").startsWith("ERR:"))
        assertTrue(RescueApplyStore.apply("url", "https://example.com").startsWith("ERR:"))

        // no connect/disconnect/test call anywhere in the apply store or the bridge
        val store = source("java/com/v2ray/ang/handler/RescueApplyStore.kt")
        listOf("CoreServiceManager", "VpnService", "sendMessage", "startService", "startActivity").forEach { forbidden ->
            assertFalse(store.contains(forbidden), "RescueApplyStore must never start/connect anything: $forbidden")
        }
        // the pending WARP index is stored as a string (MMKV string decode) and the Aether editor consumes it
        assertTrue(store.contains("PREF_PENDING_WARP, index.toString()"))
        val aether = source("java/com/v2ray/ang/ui/mobile/server/ServerAetherActivity.kt")
        assertTrue(aether.contains("RescueApplyStore.consumePendingWarpIndex()"))
        assertTrue(aether.contains("RescueApplyStore.consumePendingSni()"))
        assertTrue(aether.contains("applyWarpRecipe(this, it)"))
        assertTrue(aether.contains("editGuid.isBlank()"))
    }

    @Test
    fun survivalScreensAreWiredInAboutSettingsAndManifest() {
        val about = source("java/com/v2ray/ang/ui/mobile/AboutActivity.kt")
        assertTrue(about.contains("SurvivalBundleActivity::class.java"))
        assertTrue(about.contains("R.string.title_survival_bundle"))
        val settings = source("java/com/v2ray/ang/ui/mobile/SettingsActivity.kt")
        assertTrue(settings.contains("SurvivalBundleActivity::class.java"))
        assertTrue(settings.contains("R.string.title_survival_bundle"))
        val manifest = source("AndroidManifest.xml")
        assertTrue(manifest.contains(".ui.mobile.SurvivalBundleActivity"))
        val stringsFa = source("res/values-fa/strings.xml")
        assertTrue(stringsFa.contains("نمایش QR تنظیمات"))
        assertTrue(stringsFa.contains("آدرس آینهٔ سفارشی"))
        val activity = source("java/com/v2ray/ang/ui/mobile/SurvivalBundleActivity.kt")
        assertTrue(activity.contains("PasswordVisualTransformation"))
        assertTrue(activity.contains("QRCodeDecoder.createQRCode"))
        assertTrue(activity.contains("onboardingQrPayload"))
        // the QR button is disabled until a passphrase is stored (never shown before unlocking)
        assertTrue(activity.contains("enabled = hasPassphrase"))
    }

    // ------------------------------------------------------------------ Spg17: masking, QR scan, offline export

    @Test
    fun theScannedOnboardingQrIsParsedBackWithItsPassphraseAndOptionalCustomUrl() {
        val plain = SurvivalOnboarding.qrPayload(
            "family-pass", null, SurvivalBundleRunner.TIER1_URL, SurvivalBundleRunner.TIER2_URL
        )!!
        val parsed = SurvivalOnboarding.parseQrPayload(plain)!!
        assertEquals("family-pass", parsed.passphrase)
        assertNull(parsed.customUrl)

        val withMirror = SurvivalOnboarding.qrPayload(
            "family-pass", "https://mirror.example.ir/x", "https://t1/x", "https://t2/x"
        )!!
        val parsedMirror = SurvivalOnboarding.parseQrPayload(withMirror)!!
        assertEquals("family-pass", parsedMirror.passphrase)
        assertEquals("https://mirror.example.ir/x", parsedMirror.customUrl)

        // customUrl is accepted as an alias of tier3 and must still be https.
        val alias = SurvivalOnboarding.parseQrPayload(
            """{"type":"survival-onboarding","passphrase":"p","customUrl":"https://m.example.ir/a.enc"}"""
        )!!
        assertEquals("https://m.example.ir/a.enc", alias.customUrl)
        assertNull(
            SurvivalOnboarding.parseQrPayload(
                """{"type":"survival-onboarding","passphrase":"p","customUrl":"http://insecure/x"}"""
            )!!.customUrl,
            "a non-https mirror never comes out of a scanned QR"
        )

        // Anything that is not our onboarding QR is refused.
        assertNull(SurvivalOnboarding.parseQrPayload(null))
        assertNull(SurvivalOnboarding.parseQrPayload(""))
        assertNull(SurvivalOnboarding.parseQrPayload("vless://uuid@host:443?type=tcp#name"))
        assertNull(SurvivalOnboarding.parseQrPayload("""{"app":"SaeidPG","type":"something-else","passphrase":"p"}"""))
        assertNull(SurvivalOnboarding.parseQrPayload("""{"app":"SaeidPG","type":"survival-onboarding"}"""))
        assertNull(SurvivalOnboarding.parseQrPayload("""{"app":"SaeidPG","type":"survival-onboarding","passphrase":"   "}"""))
        assertNull(SurvivalOnboarding.parseQrPayload("{not json"))
        assertNull(SurvivalOnboarding.parseQrPayload("""{"type":"survival-onboarding","passphrase":123}"""))
        assertNull(SurvivalOnboarding.parseQrPayload("""{"type":"survival-onboarding","passphrase":"p","pad":"${"x".repeat(5000)}"}"""),
            "an oversized payload is refused")
        assertTrue(SurvivalOnboarding.parseQrPayload("""{"type":"survival-onboarding","passphrase":"p"}""" + " ".repeat(5000)) != null,
            "trailing whitespace around a scanned QR is harmless")
        // A passphrase with surrounding spaces is trimmed like the typed field.
        assertEquals(
            "family-pass",
            SurvivalOnboarding.parseQrPayload("""{"type":"survival-onboarding","passphrase":"  family-pass  "}""")!!.passphrase
        )
    }

    @Test
    fun aLargeBundleVersion2PayloadFitsTheCodecAndTravelsToThePageInBoundedChunks() {
        // 12 sections, 110 items, a 3,490-char resolver pack and a 3,675-char config list — the shape of bundleVersion 2.
        val sections = (1..12).joinToString(",") { s ->
            val count = if (s == 1) 22 else 8
            val items = (1..count).joinToString(",") { i ->
                val value = when {
                    s == 1 && i == 1 -> "1.1.1.1 ".repeat(437).take(3490)
                    s == 1 && i == 2 -> "84.200.1.1 ".repeat(400).take(3675)
                    else -> "10.0.${s % 250}.$i"
                }
                """{"label":"item $s-$i","value":"$value","note":"${"n".repeat(260)}"}"""
            }
            """{"id":"sec-$s","title":"بخش $s","items":[$items]}"""
        }
        val json = """{"schema":1,"bundleVersion":2,"updatedAt":"2027-01-01 19:20 Asia/Tehran","title":"v2","guideVersion":"2.4.9-Spg17","rescueData":{"sections":[$sections]}}"""
        val bundle = SurvivalBundleCodec.parse(json)!!
        assertEquals(2, bundle.bundleVersion)
        assertEquals(12, bundle.rescueData.sections.size)
        assertEquals(110, bundle.rescueData.sections.sumOf { it.items.size })
        assertEquals(3490, bundle.rescueData.sections.first().items.first().value.length)
        assertEquals(3675, bundle.rescueData.sections.first().items[1].value.length)
        val rescue = SurvivalBundleCodec.toRescueJson(bundle)
        assertTrue(rescue.length > 40_000, "a v2-sized rescue payload is tens of kilobytes, got ${rescue.length}")
        assertFalse(rescue.contains("guideHtml"))
        // It travels to the WebView in bounded chunks that join back to exactly the same JSON.
        val chunks = SurvivalBundleCodec.chunkForWebView(rescue, maxChars = 12_000)
        assertTrue(chunks.size >= 3, "the payload is split into bounded pieces, got ${chunks.size}")
        assertTrue(chunks.all { it.length <= 12_000 })
        assertEquals(rescue, chunks.joinToString(""))
        // The default piece size is 48,000 and never exceeds it.
        assertTrue(SurvivalBundleCodec.chunkForWebView(rescue).all { it.length <= 48_000 })
        // A small payload is one chunk; an empty one none.
        assertEquals(listOf(rescue), SurvivalBundleCodec.chunkForWebView(rescue, maxChars = rescue.length + 5))
        assertTrue(SurvivalBundleCodec.chunkForWebView("").isEmpty())
        // A cut never lands inside a surrogate pair (an emoji in a note stays whole).
        val emoji = "a😀b😀c"
        assertEquals(emoji, SurvivalBundleCodec.chunkForWebView(emoji, maxChars = 2).joinToString(""))
        SurvivalBundleCodec.chunkForWebView(emoji, maxChars = 3).forEach { piece ->
            assertFalse(piece.length > 1 && Character.isHighSurrogate(piece.last()), "a chunk never ends on the high half of a pair")
        }
        assertEquals(emoji, SurvivalBundleCodec.chunkForWebView(emoji, maxChars = 3).joinToString(""))
        // The page side: chunk API + error surface exist and the old single-call hook still works.
        val tips = source("assets/docs/quick-tips.html")
        listOf(
            "window.SpgChunk", "window.SpgResetChunks", "window.SpgApplyChunks", "window.SpgSetError",
            "window.SpgApplyBundle", "window.SpgSetStatus"
        ).forEach { assertTrue(tips.contains(it), "quick tips must expose $it") }
        // Spg17: the app re-applies the data on every resume (not only once in onPageFinished) and reports a failed apply.
        val activity = source("java/com/v2ray/ang/ui/mobile/OfflineGuideActivity.kt")
        assertTrue(activity.contains("LifecycleEventObserver"))
        assertTrue(activity.contains("Lifecycle.Event.ON_RESUME"))
        assertTrue(activity.contains("applyLiveData"))
        assertTrue(activity.contains("applyRescueBundle"))
        assertTrue(activity.contains("SurvivalBundleCodec.chunkForWebView(rescueJson)"))
        assertTrue(activity.contains("SpgApplyChunks"))
        assertTrue(activity.contains("SpgSetError"))
        assertTrue(activity.contains("LogUtil.w("))
    }

    @Test
    fun theSurvivalScreenMasksTheCustomMirrorBesideThePassphraseAndScansTheQr() {
        val screen = source("java/com/v2ray/ang/ui/mobile/SurvivalBundleActivity.kt")
        // Spg17: the saved custom mirror URL is masked exactly like the passphrase — never shown in plain text.
        assertTrue(screen.contains("survival_passphrase_stored"))
        assertTrue(screen.contains("survival_custom_mirror_stored"), "a saved custom mirror gets the same «Saved ✓» hint")
        val mirrorField = screen.substringAfter("text = stringResource(R.string.survival_custom_mirror_label)")
            .substringBefore("text = stringResource(R.string.survival_custom_mirror_note)")
        assertTrue(mirrorField.contains("OutlinedTextField("))
        assertTrue(mirrorField.contains("placeholder = {"), "the URL only appears as a placeholder hint, never as a value")
        assertTrue(mirrorField.contains("if (hasCustomUrl) stringResource(R.string.survival_custom_mirror_stored)"))
        assertFalse(mirrorField.contains("value = hasCustomUrl"))
        assertTrue(screen.contains("survival_clear_custom_mirror"), "there is a clean way to clear the saved mirror")
        // The saved URL is not overwritten by an empty (masked) field on refresh.
        assertTrue(screen.contains("if (customUrl.isNotBlank())"))
        // Spg17: «Scan settings QR» sits beside «Show settings QR» and stores the parsed payload.
        assertTrue(screen.contains("R.string.survival_show_qr"))
        assertTrue(screen.contains("R.string.survival_scan_qr"))
        assertTrue(screen.contains("onScanQrClick"))
        assertTrue(screen.contains("launchQRCodeScanner"))
        assertTrue(screen.contains("SurvivalOnboarding.parseQrPayload(raw)"))
        assertTrue(screen.contains("SurvivalBundleStore.storePassphrase(payload.passphrase)"))
        assertTrue(screen.contains("SurvivalBundleStore.saveCustomMirrorUrl(it)"))
        assertTrue(screen.contains("HelperBaseComponentActivity()"), "reuses the app's QR scanner helper, no new dependency")
        // Spg17: the screen itself ends above Android's bottom navigation bar.
        assertTrue(screen.contains("navigationBarsPadding()"))
        // Spg17: both fields persist in MMKV (same signing key, so they survive an update).
        val store = source("java/com/v2ray/ang/handler/SurvivalBundleStore.kt")
        assertTrue(store.contains("PREF_CUSTOM_MIRROR_URL = \"pref_survival_custom_mirror_url\""))
        assertTrue(store.contains("PREF_PASSPHRASE_WRAPPED = \"pref_survival_passphrase_wrapped\""))
        assertTrue(store.contains("MmkvManager.encodeSettings(PREF_CUSTOM_MIRROR_URL, normalized)"))
        assertTrue(store.contains("MmkvManager.encodeSettings(PREF_PASSPHRASE_WRAPPED, packed)"))
    }
}
