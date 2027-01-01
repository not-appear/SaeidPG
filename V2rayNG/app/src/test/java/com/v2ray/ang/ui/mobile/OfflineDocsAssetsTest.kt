package com.v2ray.ang.ui.mobile

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * SaeidPG 2.4.9-Spg15: the two offline documents of About — the full guide (`assets/docs/guide-saeidpg-android.html`)
 * and the short emergency notes (`assets/docs/quick-tips.html`) — and the offline WebView that shows them.
 *
 * The page may not pull anything from the network (no external scripts, styles, images or frames), the guide's
 * table of contents must link to real anchors, and the quick page must carry the practical rescue-tool cards Saeid
 * asked for.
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
            Regex("""<link[^>]+href\s*=\s*["']?https?:""", RegexOption.IGNORE_CASE),
            Regex("""<img[^>]+src\s*=\s*["']?https?:""", RegexOption.IGNORE_CASE),
            Regex("""<iframe[^>]+src\s*=""", RegexOption.IGNORE_CASE),
            Regex("""@import\s+url\(\s*["']?https?:""", RegexOption.IGNORE_CASE),
            Regex("""url\(\s*["']?https?://""", RegexOption.IGNORE_CASE),
            Regex("""<a[^>]+href\s*=\s*["']https?://""", RegexOption.IGNORE_CASE),
        )
        return patterns.any { it.containsMatchIn(html) }
    }

    @Test
    fun theGuideIsTheSpg15EditionWithSearchTocAndCollapsibleSections() {
        val guide = guide()
        assertTrue(guide.contains("2.4.9-Spg15"))
        assertTrue(guide.contains("4000783"))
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
        // 10 chapters, the 10th being the Spg15 chapter.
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
    fun theGuideExplainsTheSpg15Topics() {
        val guide = guide()
        listOf(
            "CDN Fronting",
            "Decoy222",
            "oob.0",
            "Psiphon Upstream Proxy",
            "Chain through Psiphon",
            "Unbar",
            "sub.dnsly.cc/unbar",
            "sub.btb.onl/unbar",
            "مخصوص اپلیکیشن Unbar (نه SaeidPG / Xray)",
            "WhiteDNS",
            "2441",
            "2444",
            "soar://",
            "cottendns://",
            "Thefeed",
            "MasterDnsVPN",
            "GooseRelayVPN",
            "SlipNet",
            "WARP MASQUE h3 (ECH, IPv4) · 162.159.199.1:443",
            "WARP MASQUE h3 #2 (ECH, IPv4) · 162.159.199.2:443",
            "WARP WireGuard (Ironclad) · IPv4 / IPv6",
            "Ironclad",
            "پریست‌های آمادهٔ WARP",
            "نکات کلیدی و اضطراری",
        ).forEach { needle ->
            assertTrue(guide.contains(needle), "the guide must cover: $needle")
        }
    }

    @Test
    fun theQuickTipsPageIsShortScannableAndCoversTheEmergencyPlaybook() {
        val tips = quickTips()
        assertTrue(tips.length < 120_000, "quick tips must stay a short page")
        // The AMOLED Emerald palette.
        assertTrue(tips.contains("#0B0F14"))
        assertTrue(tips.contains("#2DD4A0"))
        // Radar quick table.
        listOf("TCP 443", "UDP", "STUN", "DNS 53", "IPv6", "UDP سالم", "UDP محدود", "قطعی کامل").forEach {
            assertTrue(tips.contains(it), "quick tips radar table must name: $it")
        }
        // CDN fronting.
        listOf("CDN Fronting", "Decoy222", "oob.0", "chatgpt.com", "فقط از طریق CDN", "دست‌دهی از طریق سایفون").forEach {
            assertTrue(tips.contains(it), "quick tips CDN fronting must cover: $it")
        }
        // The three WARP presets (Patt 294).
        listOf(
            "WARP MASQUE h3 (ECH, IPv4)",
            "162.159.199.1:443",
            "WARP MASQUE h3 #2 (ECH, IPv4)",
            "162.159.199.2:443",
            "WARP WireGuard (Ironclad)",
            "پریست‌های آمادهٔ WARP",
        ).forEach { assertTrue(tips.contains(it), "quick tips WARP presets must cover: $it") }
        // Rescue kit checklist.
        listOf("کیف نجات ۱۵ دقیقه‌ای", "بکاپ تازه", "Spg14").forEach {
            assertTrue(tips.contains(it), "quick tips checklist must include: $it")
        }
    }

    @Test
    fun theQuickTipsPageHasTheStepByStepRescueCardsForEveryTool() {
        val tips = quickTips()
        // 1) WhiteDNS and resolvers.
        listOf("WhiteDNS و ریزالورها", "@whitedns", "2441", "2444", "soar://", "cottendns://", "ریزالور را عوض کنید", "اسکن ریزالور").forEach {
            assertTrue(tips.contains(it), "WhiteDNS card must include: $it")
        }
        // 2) Unbar 1.1.2 Android / 1.1.1 Windows, Unbar-only JSON.
        listOf(
            "Unbar 1.1.2", "1.1.1", "sub.dnsly.cc/unbar", "sub.btb.onl/unbar",
            "مخصوص اپ Unbar هستند، نه SaeidPG / Xray", "zone", "pubkey", "resolverMode",
            "هشدار نسخه", "بررسی به‌روزرسانی", "دستی نصب کنید", "github.com/viahamed/unbar/releases/tag/v1.1.2",
        ).forEach { assertTrue(tips.contains(it), "Unbar card must include: $it") }
        // 3) Thefeed.
        listOf(
            "Thefeed", "github.com/sartoopjj/thefeed", "تنظیمات ← کانفیگ‌ها ← کانفیگ پیش‌فرض",
            "اسکن بانک ریزالور", "Mirror", "کانال‌های تلگرام",
        ).forEach { assertTrue(tips.contains(it), "Thefeed card must include: $it") }
        // 4) MasterDnsVPN and GooseRelayVPN.
        listOf(
            "MasterDnsVPN", "github.com/masterking32/MasterDnsVPN", "GooseRelayVPN v1.1.0",
            "github.com/Hidden-Node/GooseRelayVPN-AndroidClient", "gVisor", "TUN", "ریزالور سالم",
            "قطعی بین‌الملل",
        ).forEach { assertTrue(tips.contains(it), "DNS tunnel card must include: $it") }
        // 5) SlipNet.
        listOf("SlipNet", "v2.5.6", "پشتیبان", "ریزالور سالم").forEach {
            assertTrue(tips.contains(it), "SlipNet card must include: $it")
        }
        // 6) Psiphon main app + Upstream Proxy vs Chain through Psiphon.
        listOf(
            "اپ اصلی Psiphon", "Upstream Proxy", "127.0.0.1", "handshake اولیه", "۱۲–۱۳ ساعت",
            "Chain through Psiphon", "نحوه اتصال",
        ).forEach { assertTrue(tips.contains(it), "Psiphon card must include: $it") }
        // 7) SaeidPG itself: radar, CDN fronting, WARP presets.
        listOf("خودِ SaeidPG", "نمایش سرورهای پیشنهادی", "دکمهٔ اتصال", "بستهٔ بقای آفلاین").forEach {
            assertTrue(tips.contains(it), "SaeidPG card must include: $it")
        }
        // Each tool is a collapsible card (short and scannable).
        assertEquals(7, Regex("""<details class="tool""").findAll(tips).count())
        assertEquals(7, Regex("""</details>""").findAll(tips).count())
    }

    @Test
    fun bothDocumentsAreSelfContainedAndHoldNoPrivateLinkOrUserData() {
        listOf(guide(), quickTips()).forEach { doc ->
            assertFalse(loadsFromNetwork(doc), "the offline documents must not load anything from the network")
        }
        val tips = quickTips()
        val lower = tips.lowercase()
        listOf("password", "vmess://", "vless://", "trojan://", "ss://", "hy2://", "token", "secret").forEach { forbidden ->
            assertFalse(lower.contains(forbidden), "quick tips must not contain '$forbidden'")
        }
        // The only subscription addresses are Unbar's two public ones, and the page says they are Unbar-only.
        val subs = Regex("""https?://[^\s<"'”]+""").findAll(tips).map { it.value.trimEnd('.', '،', ')') }.toList()
        assertTrue(subs.contains("https://sub.dnsly.cc/unbar"))
        assertTrue(subs.contains("https://sub.btb.onl/unbar"))
        subs.forEach { url ->
            assertTrue(
                url.startsWith("https://github.com/") || url.startsWith("https://sub.dnsly.cc/unbar") ||
                    url.startsWith("https://sub.btb.onl/unbar") || url.startsWith("http://"),
                "unexpected link in quick tips: $url"
            )
        }
    }

    @Test
    fun theAboutScreenShowsBothDocumentsInANetworkSealedWebView() {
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
        // No network API is used to fetch or load anything in the offline screen.
        listOf("http://", "https://", "java.net", "HttpURLConnection", "OkHttp", "openConnection").forEach { forbidden ->
            assertFalse(activity.contains(forbidden), "the offline guide screen must not use $forbidden")
        }
    }
}
