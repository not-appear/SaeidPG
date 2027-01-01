package com.v2ray.ang.ui.mobile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg16: the two offline documents of About — the full guide (`assets/docs/guide-saeidpg-android.html`)
 * and the data-first Rescue Tools page (`assets/docs/quick-tips.html`) — and the offline WebView that shows them.
 *
 * The page may not pull anything from the network (no external scripts, styles, images or frames), the guide's
 * table of contents must link to real anchors, every table must be wrapped in a scrollable container, and the quick
 * page must carry the copy-ready rescue data with copy/apply buttons and a guide anchor per section.
 */
class OfflineDocsAssetsTest {

    private fun file(vararg candidates: String): File {
        val found = candidates.map(::File).firstOrNull { it.isFile }
            ?: error("missing file: ${candidates.toList()}")
        return found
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

    private fun guide(): String = file(
        "src/main/assets/docs/guide-saeidpg-android.html",
        "app/src/main/assets/docs/guide-saeidpg-android.html",
        "V2rayNG/app/src/main/assets/docs/guide-saeidpg-android.html"
    ).readText()

    private fun quickTips(): String = file(
        "src/main/assets/docs/quick-tips.html",
        "app/src/main/assets/docs/quick-tips.html",
        "V2rayNG/app/src/main/assets/docs/quick-tips.html"
    ).readText()

    /** True when the HTML references something it would have to fetch (external script/style/image/frame). */
    private fun loadsFromNetwork(html: String): Boolean {
        val patterns = listOf(
            Regex("""<script[^>]+src\s*=""", RegexOption.IGNORE_CASE),
            Regex("""<link[^>]+href\s*=\s*["']?https?""", RegexOption.IGNORE_CASE),
            Regex("""<img[^>]+src\s*=\s*["']?https?""", RegexOption.IGNORE_CASE),
            Regex("""<iframe[^>]+src\s*=""", RegexOption.IGNORE_CASE),
            Regex("""@import\s+url\(\s*["']?https?""", RegexOption.IGNORE_CASE),
            Regex("""url\(\s*["']?https?://""", RegexOption.IGNORE_CASE),
            Regex("""<a[^>]+href\s*=\s*["']https?://""", RegexOption.IGNORE_CASE),
        )
        return patterns.any { it.containsMatchIn(html) }
    }

    @Test
    fun theGuideIsTheSpg16EditionWithSearchTocAndCollapsibleSections() {
        val guide = guide()
        // SaeidPG 2.4.9-Spg17: the current edition badge/table are Spg17 / 4000785; the Spg16 chapter stays as history.
        assertTrue(guide.contains("2.4.9-Spg17"))
        assertTrue(guide.contains("4000785"))
        assertTrue(guide.contains("2.4.9-Spg16"), "the Spg16 chapter stays in the guide as history")
        assertTrue(guide.contains("id=\"h-spg17\""), "Spg17 has its own section with a real anchor")
        assertTrue(guide.contains("href=\"#h-spg17\""), "and a TOC link to it")
        // Linked TOC, instant search box, collapsible sections.
        assertTrue(guide.contains("id=\"toolbar\""))
        assertTrue(guide.contains("id=\"q\""))
        assertTrue(guide.contains("type=\"search\""))
        assertTrue(guide.contains("class=\"toc-item\""))
        assertTrue(guide.contains("data-sub-of="))
        assertTrue(guide.contains("toc-apps"))
        assertTrue(guide.contains("class=\"app-chip\""))
        assertTrue(guide.contains("addEventListener('input', render)"))
        assertTrue(guide.contains("collapsed[h2.id]"))
        // Still 10 chapters, the 10th being the Spg16 chapter.
        val sections = Regex("""<h2 class="sec" id="(sec-\d+)"""").findAll(guide).map { it.groupValues[1] }.toList()
        assertEquals((1..10).map { "sec-$it" }, sections)
        // Every inner link of the guide points at an anchor that exists in the page.
        val ids = Regex("""id="([^"]+)"""").findAll(guide).map { it.groupValues[1] }.toSet()
        val targets = Regex("""href="([^"]+)"""").findAll(guide).map { it.groupValues[1] }.toList()
        assertTrue(targets.isNotEmpty())
        val missing = targets.filter { it.startsWith("#") && it.drop(1) !in ids }
        assertTrue(missing.isEmpty(), "TOC anchors without a target: $missing")
    }

    @Test
    fun theGuideExplainsTheSpg16Topics() {
        val guide = guide()
        listOf(
            "CDN Fronting", "Decoy222", "oob.0", "Psiphon Upstream Proxy", "Chain through Psiphon",
            "Unbar", "sub.dnsly.cc/unbar", "sub.btb.onl/unbar", "مخصوص اپلیکیشن Unbar (نه SaeidPG / Xray)",
            "WhiteDNS", "2441", "2444", "soar://", "cottendns://", "Thefeed", "MasterDnsVPN", "GooseRelayVPN",
            "SlipNet", "WARP MASQUE h3 (ECH, IPv4) · 162.159.199.1:443",
            "WARP MASQUE h3 #2 (ECH, IPv4) · 162.159.199.2:443",
            "WARP WireGuard (Ironclad) · IPv4 / IPv6", "Ironclad", "پریست‌های آمادهٔ WARP",
            "ابزارهای نجات", "survival.enc", "AES-256-GCM", "PBKDF2-HMAC-SHA256", "bundleVersion",
            "Altare", "QR", "table-scroll",
        ).forEach { needle ->
            assertTrue(guide.contains(needle), "the guide must cover: $needle")
        }
    }

    @Test
    fun theQuickTipsPageIsDataFirstCopyReadyAndCoversTheRescueData() {
        val tips = quickTips()
        assertTrue(tips.length < 120_000, "Rescue Tools must stay a compact page")
        // The AMOLED Emerald palette on a black body.
        assertTrue(tips.contains("#0B0F14"))
        assertTrue(tips.contains("#2DD4A0"))
        assertTrue(tips.contains("#000"))
        // Copy + apply buttons and guide links.
        listOf("📋 کپی", "اعمال", "آموزش کامل ←", "کپی شد ✓", "window.SpgBridge.copy", "window.SpgBridge.apply", "navigator.clipboard")
            .forEach { assertTrue(tips.contains(it), "quick tips must include: $it") }
        // Freshness badge, dynamic bundle hooks and the collapsed history drawer.
        listOf("id=\"fresh\"", "منبع:", "آخرین بروزرسانی:", "نسخهٔ", "window.SpgSetStatus", "window.SpgApplyBundle",
            "تاریخچه قبلی‌ها", "details.hist", "lastSeenAt", "آخرین مشاهده:")
            .forEach { assertTrue(tips.contains(it), "quick tips badge/history must include: $it") }
        // The data sections.
        listOf(
            "cdn-ips", "188.114.99.0", "104.16.0.1", "162.159.0.1",
            "sni", "chatgpt.com", "www.chatgpt.com", "chat.openai.com", "www.chess.com", "speedtest.net",
            "github.com", "grok.com", "speed.cloudflare.com", "ws.chatgpt.com", "tcr9i.chat.openai.com", "npmjs.com",
            "resolvers", "1.1.1.1", "1.0.0.1", "8.8.8.8", "8.8.4.4", "9.9.9.9", "149.112.112.112",
            "94.140.14.14", "94.140.15.15", "208.67.222.222", "208.67.220.220",
            "https://cloudflare-dns.com/dns-query", "https://dns.google/dns-query",
            "psiphon", "127.0.0.1:10808", "127.0.0.1", "Upstream Proxy",
            "unbar", "https://sub.dnsly.cc/unbar", "https://sub.btb.onl/unbar",
            "https://github.com/viahamed/unbar/releases/tag/v1.1.2", "فقط اپ Unbar، نه Xray",
            "warp_masque_h3_1", "162.159.199.1:443", "warp_masque_h3_2", "162.159.199.2:443",
            "warp_wireguard", "Ironclad", "پریست‌های آمادهٔ WARP",
            "thefeed", "https://github.com/sartoopjj/thefeed", "https://t.me/thefeedconfig",
            "dns-tunnels", "https://t.me/whitedns", "https://github.com/WhiteDNS/WhiteDNS-Android",
            "https://github.com/masterking32/MasterDnsVPN",
            "https://github.com/Hidden-Node/GooseRelayVPN-AndroidClient",
            "https://github.com/anonvector/SlipNet/releases/tag/v2.5.6",
        ).forEach { needle -> assertTrue(tips.contains(needle), "Rescue Tools must include: $needle") }
        // Long conceptual explanations live in the guide now, not in the data-first page.
        listOf("CDN Fronting چیست", "رادار چه می‌گوید", "قدم‌به‌قدم", "gVisor TUN").forEach {
            assertFalse(tips.contains(it), "quick tips must not carry the long explanation: $it")
        }
    }

    @Test
    fun bothDocumentsAreSelfContainedAndHoldNoPrivateLinkOrUserData() {
        listOf(guide(), quickTips()).forEach { doc ->
            assertFalse(loadsFromNetwork(doc), "the offline documents must not load anything from the network")
        }
        val tips = quickTips()
        val lower = tips.lowercase()
        listOf("password", "vmess://", "vless://", "trojan://", "ss://", "hy2://", "token", "wsp" + "mo").forEach { forbidden ->
            assertFalse(lower.contains(forbidden), "quick tips must not contain '$forbidden'")
        }
        // The only URLs in quick tips are the approved public links (Unbar, GitHub, WhiteDNS channel, Thefeed channel, resolvers).
        val urls = Regex("""https?://[^\s<"'”\\]+""").findAll(tips).map { it.value.trimEnd('.', '،', ')') }.toList()
        assertTrue(urls.contains("https://sub.dnsly.cc/unbar"))
        assertTrue(urls.contains("https://sub.btb.onl/unbar"))
        urls.forEach { url ->
            assertTrue(
                url.startsWith("https://github.com/") ||
                    url.startsWith("https://sub.dnsly.cc/unbar") ||
                    url.startsWith("https://sub.btb.onl/unbar") ||
                    url.startsWith("https://t.me/") ||
                    url.startsWith("https://cloudflare-dns.com/") ||
                    url.startsWith("https://dns.google/") ||
                    url.startsWith("https://1.1.1.1/"),
                "unexpected link in quick tips: $url"
            )
        }
    }

    @Test
    fun theAboutScreenShowsBothDocumentsInANetworkSealedBlackWebView() {
        val about = source("java/com/v2ray/ang/ui/mobile/AboutActivity.kt")
        assertTrue(about.contains("R.string.title_offline_guide"))
        assertTrue(about.contains("R.string.title_quick_tips"))
        assertTrue(about.contains("OfflineGuideActivity.DOC_GUIDE"))
        assertTrue(about.contains("OfflineGuideActivity.DOC_QUICK_TIPS"))
        assertTrue(about.contains("OfflineGuideActivity.intent("))

        val activity = source("java/com/v2ray/ang/ui/mobile/OfflineGuideActivity.kt")
        assertTrue(activity.contains("blockNetworkLoads = true"))
        assertTrue(activity.contains("blockNetworkImage = true"))
        assertTrue(activity.contains("allowFileAccess = false"))
        assertTrue(activity.contains("allowContentAccess = false"))
        assertTrue(activity.contains("loadDataWithBaseURL(null, html"))
        assertTrue(activity.contains("shouldInterceptRequest"))
        assertTrue(activity.contains("shouldOverrideUrlLoading"))
        assertTrue(activity.contains("DOCS_DIR = \"docs\""))
        assertTrue(activity.contains("DOC_GUIDE = \"guide-saeidpg-android.html\""))
        assertTrue(activity.contains("DOC_QUICK_TIPS = \"quick-tips.html\""))
        // Spg16 mobile layout fix: black background, no wide viewport, no overview zoom, text autosizing.
        assertTrue(activity.contains("setBackgroundColor(Color.BLACK)"))
        assertTrue(activity.contains("useWideViewPort = false"))
        assertTrue(activity.contains("loadWithOverviewMode = false"))
        assertTrue(activity.contains("WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING"))
        // No network API is used to fetch or load anything in the offline screen.
        listOf("http://", "https://", "java.net", "HttpURLConnection", "OkHttp", "openConnection").forEach { forbidden ->
            assertFalse(activity.contains(forbidden), "the offline guide screen must not use $forbidden")
        }
    }

    @Test
    fun bothDocumentsCarryTheBottomSafeAreaPaddingForSpg17() {
        listOf("quick-tips", "guide").forEach { name ->
            val doc = if (name == "guide") guide() else quickTips()
            assertTrue(doc.contains("env(safe-area-inset-bottom)"), "$name must carry the bottom safe-area padding")
            assertTrue(doc.contains("2.4.9-Spg17"), "$name shows the Spg17 edition")
            assertFalse(doc.contains("2.4.9-Spg16</title>"), "$name title is not the old edition")
        }
        val tips = quickTips()
        // Spg17 export support: the page reads exportInfo from its baseline and adjusts its buttons for a browser.
        assertTrue(tips.contains("exportInfo"))
        assertTrue(tips.contains("exportMode"))
        assertTrue(tips.contains("خروجی آفلاین SaeidPG"))
        // Belt-and-suspenders: the native side insets the WebView as well (checked in RescueExportTest).
        val activity = source("java/com/v2ray/ang/ui/mobile/OfflineGuideActivity.kt")
        assertTrue(activity.contains("navigationBarsPadding()"))
        assertTrue(activity.contains("R.string.rescue_share_offline_html"))
    }
}
