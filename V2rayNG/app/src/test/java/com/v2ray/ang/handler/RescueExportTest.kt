package com.v2ray.ang.handler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg17: «Save / Share offline HTML» — the active Rescue Tools page exported as ONE self-contained
 * `.html` file that is sent over Bluetooth / USB / SHAREit with zero internet and opens in any browser.
 *
 * Tested here: the export carries the latest decrypted rescue data (or the built-in baseline), keeps every byte
 * inside a `<script>` block harmless, holds no passphrase / custom mirror URL / key, and the share path uses only
 * the existing FileProvider + `ACTION_SEND` with no new permission and no network call.
 */
class RescueExportTest {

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

    private fun quickTips(): String = file(
        "src/main/assets/docs/quick-tips.html",
        "app/src/main/assets/docs/quick-tips.html",
        "V2rayNG/app/src/main/assets/docs/quick-tips.html"
    ).readText()

    private fun liveBundleJson(passphrase: String = "family-secret-pass"): String {
        val json = """{"schema":1,"bundleVersion":7,"updatedAt":"2027-01-01 19:00 Asia/Tehran","title":"Live Bundle",""" +
            """"guideVersion":"2.4.9-Spg17","rescueData":{"sections":[{"id":"dns-pack","title":"بانک ریزالور تازه",""" +
            """"items":[{"label":"Resolver","value":"10.20.30.40","note":"از بستهٔ زنده"},{"label":"DNS","value":"soar://fresh-dns-config"}]""" +
            """}]},"guideHtml":"<html>SECRET GUIDE HTML</html>"}"""
        val bundle = SurvivalBundleCodec.parse(json)!!
        return SurvivalBundleCodec.toRescueJson(bundle)
    }

    private fun loadsFromNetwork(html: String): Boolean {
        val patterns = listOf(
            Regex("""<script[^>]+src\s*=""", RegexOption.IGNORE_CASE),
            Regex("""<link[^>]+href\s*=\s*["']?https?""", RegexOption.IGNORE_CASE),
            Regex("""<img[^>]+src\s*=\s*["']?https?""", RegexOption.IGNORE_CASE),
            Regex("""<iframe[^>]+src\s*=""", RegexOption.IGNORE_CASE),
            Regex("""@import\s+url\(\s*["']?https?""", RegexOption.IGNORE_CASE),
            Regex("""url\(\s*["']?https?://""", RegexOption.IGNORE_CASE),
        )
        return patterns.any { it.containsMatchIn(html) }
    }

    @Test
    fun theExportedHtmlIsTheActivePageWithTheLiveRescueDataInside() {
        val template = quickTips()
        val live = liveBundleJson()
        val html = RescueExport.buildHtml(template, live, "2027-01-01 19:05")

        // The runtime data is the live bundle's rescue data, not the bundled baseline.
        assertTrue(html.contains("10.20.30.40"), "the live resolver from the decrypted bundle is in the export")
        assertTrue(html.contains("soar://fresh-dns-config"))
        assertTrue(html.contains("بانک ریزالور تازه"))
        assertTrue(html.contains("Live Bundle"))
        // exportInfo marks it as an offline export for the page script.
        assertTrue(html.contains("\"exportInfo\""))
        assertTrue(html.contains(RescueExport.EXPORT_LABEL))
        assertTrue(html.contains("2027-01-01 19:05"))
        // The guide HTML is stripped (only the rescue data page is exported).
        assertFalse(html.contains("SECRET GUIDE HTML"))
        assertFalse(html.contains("guideHtml"))
        // The export is still one self-contained page: nothing is fetched when a browser opens it.
        assertFalse(loadsFromNetwork(html), "the exported HTML must not load anything from the network")
        assertTrue(html.contains("window.SpgApplyBundle"))
        assertTrue(html.contains("navigator.clipboard"))
        assertTrue(html.contains("document.execCommand('copy')"), "copy works in a plain browser with no app bridge")
        // The bundled baseline JSON was replaced, so the old built-in section list no longer duplicates the live one.
        val baseline = RescueExport.baselineJson(html)!!
        assertTrue(baseline.contains("10.20.30.40"))
        assertFalse(baseline.contains("188.114.99.0"), "the old built-in baseline is replaced by the live bundle")
        // The rest of the page (hero, CSS, scripts) is untouched.
        assertTrue(html.contains("ابزارهای نجات"))
        assertTrue(html.contains("<script id=\"baseline\" type=\"application/json\">"))
    }

    @Test
    fun withoutALiveBundleTheBundledBaselineIsExportedAsIs() {
        val template = quickTips()
        val html = RescueExport.buildHtml(template, null, "2027-01-01 19:05")
        // The built-in baseline (clean CDN IPs) is still there, with exportInfo added.
        assertTrue(html.contains("188.114.99.0"))
        assertTrue(html.contains("\"exportInfo\""))
        assertTrue(html.contains(RescueExport.EXPORT_LABEL))
        // A blank live JSON behaves the same.
        assertEquals(html, RescueExport.buildHtml(template, "  ", "2027-01-01 19:05"))
        // A broken live JSON never produces a broken page: the template is returned unchanged.
        assertEquals(template, RescueExport.buildHtml(template, "{not json", "2027-01-01 19:05"))
        // A non-page template is returned unchanged (no baseline, no crash).
        assertEquals("<html></html>", RescueExport.buildHtml("<html></html>", null, "x"))
        // exportedOn is the yyyy-MM-dd HH:mm stamp.
        assertTrue(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}""").matches(RescueExport.exportedOn(1_797_000_000_000L)))
    }

    @Test
    fun theExportCarriesNoSecretAndNoScriptCanBreakOutOfTheJsonBlock() {
        val html = RescueExport.buildHtml(quickTips(), liveBundleJson("family-secret-pass"), "2027-01-01 19:05")
        // Never the passphrase, the custom mirror URL, a key or any private host.
        assertFalse(RescueExport.containsAnySecret(html, listOf("family-secret-pass", "https://mirror.example.ir/x")))
        assertTrue(
            RescueExport.containsAnySecret(html + " family-secret-pass ", listOf("family-secret-pass")),
            "the guard really detects a leaked secret"
        )
        // A bundle value trying to close the script tag is escaped: still one JSON block, no extra <script>.
        val hostile = """{"schema":1,"bundleVersion":2,"updatedAt":"2027-01-01","title":"x","guideVersion":"v",""" +
            """"rescueData":{"sections":[{"id":"s","title":"t","items":[{"label":"l","value":"</script><script>alert(1)</script>"}]}]}}"""
        val hostileJson = SurvivalBundleCodec.toRescueJson(SurvivalBundleCodec.parse(hostile)!!)
        val hostileHtml = RescueExport.buildHtml(quickTips(), hostileJson, "2027-01-01 19:05")
        val baseline = RescueExport.baselineJson(hostileHtml)!!
        assertFalse(baseline.contains("</script>"), "a value cannot close the baseline script block")
        assertTrue(baseline.contains("<\\/script>"))
        assertEquals(1, Regex("<script id=[\"]baseline").findAll(hostileHtml).count())
        // scriptSafe escapes the closing tag and the JavaScript line separators (same value in JSON).
        assertEquals("a<\\/script>b", RescueExport.scriptSafe("a</script>b"))
        assertEquals("x\\u2028y", RescueExport.scriptSafe("x\u2028y"))
        assertTrue(RescueExport.scriptSafe("</").contains("<\\/"))
    }

    @Test
    fun theExportIsWrittenToTheExistingFileProviderAndSharedWithActionSend() {
        val handler = source("java/com/v2ray/ang/handler/RescueExport.kt")
        assertEquals("SaeidPG-Rescue-Offline.html", RescueExport.FILE_NAME)
        assertTrue(handler.contains("FileProvider.getUriForFile(context, \"\${context.packageName}.cache\", file)"))
        assertTrue(handler.contains("Intent.ACTION_SEND"))
        assertTrue(handler.contains("MIME_TYPE = \"text/html\""))
        assertTrue(handler.contains("FLAG_GRANT_READ_URI_PERMISSION"))
        assertTrue(handler.contains("ClipData.newUri("), "the read grant is carried to Bluetooth / SHAREit targets")
        assertTrue(handler.contains("Intent.createChooser("))
        assertTrue(handler.contains("File(context.cacheDir, CACHE_SUBDIR)"), "written to cacheDir, the FileProvider root")
        // Zero network and zero extra permissions in the export path.
        listOf("http://", "https://", "HttpURLConnection", "OkHttp", "okhttp", "openConnection", "Socket", "INTERNET").forEach { forbidden ->
            assertFalse(handler.contains(forbidden), "RescueExport must never touch the network: $forbidden")
        }
        assertFalse(handler.contains("requestPermissions"), "no permission is requested to export or share")
        // The FileProvider the export relies on is already declared, covering the cache directory.
        val manifest = source("AndroidManifest.xml")
        assertTrue(manifest.contains("androidx.core.content.FileProvider"))
        assertTrue(manifest.contains("android:authorities=\"\${applicationId}.cache\""))
        val paths = source("res/xml/cache_paths.xml")
        assertTrue(paths.contains("<cache-path"))
        assertTrue(paths.contains("path=\"/\""))
        // The offline Rescue Tools screen gains the share toolbar action and uses the handler.
        val activity = source("java/com/v2ray/ang/ui/mobile/OfflineGuideActivity.kt")
        assertTrue(activity.contains("R.string.rescue_share_offline_html"))
        assertTrue(activity.contains("ic_share_24dp"))
        assertTrue(activity.contains("RescueExport.buildHtml("))
        assertTrue(activity.contains("RescueExport.shareIntent("))
        assertTrue(activity.contains("RescueExport.writeToCache("))
        assertTrue(activity.contains("RescueExport.containsAnySecret("))
        assertTrue(activity.contains("if (doc == OfflineGuideActivity.DOC_QUICK_TIPS)"), "the share action belongs to Rescue Tools")
        // Spg17: the WebView itself ends above Android's bottom navigation bar.
        assertTrue(activity.contains(".navigationBarsPadding()"))
        // The exported page understands exportInfo (renders as an offline export, hides the settings shortcut).
        val tips = quickTips()
        assertTrue(tips.contains("exportInfo"))
        assertTrue(tips.contains("exportMode"))
        assertTrue(tips.contains("خروجی آفلاین SaeidPG"))
        // Both documents carry the bottom safe-area padding as belt-and-suspenders.
        assertTrue(tips.contains("env(safe-area-inset-bottom)"))
    }
}
