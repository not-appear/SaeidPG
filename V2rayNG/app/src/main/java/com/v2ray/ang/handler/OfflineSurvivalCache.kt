package com.v2ray.ang.handler

import android.content.Context
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * SaeidPG 2.4.9-Spg14: the offline survival pack.
 *
 * The two public preset files (`emergency-presets.json` and `network-presets.json`) are bundled as assets under
 * `assets/presets/`. When an online fetch succeeds, the valid JSON is cached in the app's local MMKV settings and
 * used next time; when GitHub is blocked or the phone is offline, the bundled asset answers instead. Nothing here
 * stores a private subscription link, a credential or any user data — Unbar's two public addresses are constants in
 * the app, and the bundled files are the public repository copies.
 */
data class LadderEntry(val id: String, val label: String, val description: String)

/**
 * SaeidPG 2.4.9-Spg15: one free DNS-tunnel app for a full international blackout — a separate app, not part of
 * SaeidPG. [url] is empty when the preset has no public link to store.
 */
data class DnsTunnelEntry(val id: String, val name: String, val detail: String, val url: String)

/** The parsed public `emergency-presets.json`. */
data class EmergencyPresets(
    val version: Int,
    val updatedAt: String,
    val ladder: List<LadderEntry>,
    val sni: List<String>,
    val dohBootstrap: List<String>,
    val experimentalPorts: List<Int>,
    val dnsTunnels: List<DnsTunnelEntry> = emptyList(),
)

/** Pure parser/validator of the emergency preset document, with a bundled fallback matching the asset. */
object EmergencyPresetsCodec {

    const val SUPPORTED_VERSION = 1
    const val ASSET_PATH = "presets/emergency-presets.json"

    val FALLBACK: EmergencyPresets = EmergencyPresets(
        version = 1,
        updatedAt = "2027-01-01",
        ladder = listOf(
            LadderEntry(
                "aether_h3_stun",
                "Aether H3 + STUN",
                "HTTP/3 MASQUE with the STUN opener first: the fastest path when UDP is allowed."
            ),
            LadderEntry(
                "aether_h2",
                "Aether H2",
                "HTTP/2 MASQUE fallback when HTTP/3 is blocked or throttled."
            ),
            LadderEntry(
                "psiphon_cdn_fronting",
                "Psiphon CDN fronting",
                "Bundled Psiphon client with CDN fronting transports (FRONTED-MEEK)."
            ),
            LadderEntry(
                "xray_cf_dialmode",
                "Xray Cloudflare dialMode",
                "Regular Xray config via the Cloudflare dialMode preset (Decoy222 / oob.0) on a scanned clean IP."
            ),
        ),
        sni = listOf(
            "chatgpt.com",
            "www.chatgpt.com",
            "chat.openai.com",
            "www.chess.com",
            "speedtest.net",
            "github.com",
            "grok.com",
            "speed.cloudflare.com",
            "ws.chatgpt.com",
            "tcr9i.chat.openai.com",
            "npmjs.com",
        ),
        dohBootstrap = listOf(
            "https://cloudflare-dns.com/dns-query",
            "https://dns.google/dns-query",
            "https://1.1.1.1/dns-query",
        ),
        experimentalPorts = AetherPresets.EXPERIMENTAL_PORTS.map { it.port },
        dnsTunnels = listOf(
            DnsTunnelEntry(
                "unbar",
                "Unbar 1.1.2 (اندروید) · 1.1.1 (ویندوز)",
                "هستهٔ Soar v0.2.7 — پایدارتر زیر بار و اتصال سریع‌تر. در نسخهٔ 1.1.1 اندروید دکمهٔ «بررسی به‌روزرسانی» کرش می‌کند؛ 1.1.2 را دستی نصب کن. لینک‌های ساب Unbar فقط داخل خود اپ Unbar کار می‌کنند، نه در SaeidPG / Xray.",
                "https://github.com/viahamed/unbar/releases/tag/v1.1.2",
            ),
            DnsTunnelEntry(
                "whitedns",
                "WhiteDNS",
                "کانال @whitedns؛ پست 2441 لیست ریزالورها است (ربات ریزالور موقتاً خراب است) و پست 2444 دو کانفیگ عمومی soar:// و cottendns:// برای روز قطعی دارد.",
                "https://t.me/whitedns",
            ),
            DnsTunnelEntry(
                "thefeed",
                "Thefeed",
                "تنظیمات ← کانفیگ‌ها ← کانفیگ پیش‌فرض + اسکن بانک ریزالور؛ از مقاوم‌ترین‌ها برای اینترنت ملی.",
                "https://github.com/sartoopjj/thefeed",
            ),
            DnsTunnelEntry(
                "masterdnsvpn",
                "MasterDnsVPN",
                "تونل DNS؛ از روزهای قطعی قبلی جواب داده است.",
                "https://github.com/masterking32/MasterDnsVPN",
            ),
            DnsTunnelEntry(
                "gooserelayvpn",
                "GooseRelayVPN v1.1.0 (اندروید)",
                "کلاینت تونل DNS روی هستهٔ v1.7.1 با موتور gVisor و Fake-IP DNS داخلی؛ پشتیبانی فارسی.",
                "https://github.com/Hidden-Node/GooseRelayVPN-AndroidClient",
            ),
            DnsTunnelEntry(
                "slipnet",
                "SlipNet",
                "کلاینت تونل DNS برای روز قطعی بین‌الملل.",
                "",
            ),
            DnsTunnelEntry(
                "psiphon",
                "اپ اصلی Psiphon",
                "ترفند پروکسی بالادستی (Upstream Proxy): در تنظیمات Psiphon یک IP:پورت پروکسی (حتی کُند) وارد کن تا اتصال اولیه برقرار شود؛ بعد Psiphon خودش تونل را ساعت‌ها زنده نگه می‌دارد.",
                "",
            ),
        ),
    )

    /** Parses the document; null when it is not usable at all (the caller then keeps the bundled copy). */
    fun parse(raw: String?): EmergencyPresets? {
        if (raw.isNullOrBlank()) return null
        val root = try {
            JsonParser.parseString(raw)
        } catch (_: Exception) {
            return null
        }
        if (!root.isJsonObject) return null
        val obj = root.asJsonObject
        val version = obj.get("version")?.takeIf { it.isJsonPrimitive }?.let {
            runCatching { it.asInt }.getOrNull()
        } ?: return null
        if (version < SUPPORTED_VERSION) return null
        val updatedAt = obj.get("updated_at")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
            ?.asString?.trim().orEmpty().ifEmpty { FALLBACK.updatedAt }

        val ladder = ladder(obj.get("recommended_ladder"))
        val sni = domains(obj.getAsJsonObject("cdn_fronting_hints")?.get("sni"))
        if (ladder.isEmpty() && sni.isEmpty()) return null

        val doh = httpsUrls(obj.get("doh_bootstrap")).ifEmpty { FALLBACK.dohBootstrap }
        val ports = experimentalPorts(obj.get("experimental_warp_ports")).ifEmpty { FALLBACK.experimentalPorts }
        val tunnels = dnsTunnels(obj.get("dns_tunnels")).ifEmpty { FALLBACK.dnsTunnels }
        return EmergencyPresets(
            version = version,
            updatedAt = updatedAt,
            ladder = ladder,
            sni = sni,
            dohBootstrap = doh,
            experimentalPorts = ports,
            dnsTunnels = tunnels,
        )
    }

    /** Parsed document, or [FALLBACK] when [raw] is null/malformed (the offline-safe entry point). */
    fun resolve(raw: String?): EmergencyPresets = parse(raw) ?: FALLBACK

    private fun ladder(element: JsonElement?): List<LadderEntry> {
        if (element == null || !element.isJsonArray) return emptyList()
        val out = mutableListOf<LadderEntry>()
        for (item in element.asJsonArray) {
            if (!item.isJsonObject) continue
            val obj = item.asJsonObject
            val id = string(obj.get("id")).trim()
            val label = string(obj.get("label")).trim()
            if (id.isEmpty() || label.isEmpty()) continue
            val description = string(obj.get("description")).trim()
            if (out.none { it.id == id }) out += LadderEntry(id, label, description)
        }
        return out
    }

    private fun domains(element: JsonElement?): List<String> {
        if (element == null || !element.isJsonArray) return emptyList()
        val out = LinkedHashSet<String>()
        for (item in element.asJsonArray) {
            val domain = CloudflareDialModePreset.normalizeDecoyDomain(string(item)) ?: continue
            out += domain
        }
        return out.toList()
    }

    private fun httpsUrls(element: JsonElement?): List<String> {
        if (element == null || !element.isJsonArray) return emptyList()
        val out = LinkedHashSet<String>()
        for (item in element.asJsonArray) {
            val url = string(item).trim()
            if (ProbeEndpoints.isValidProbeUrl(url)) out += url
        }
        return out.toList()
    }

    private fun experimentalPorts(element: JsonElement?): List<Int> {
        val array = when {
            element == null -> return emptyList()
            element.isJsonArray -> element.asJsonArray
            element.isJsonObject -> element.asJsonObject.get("ports")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return emptyList()
            else -> return emptyList()
        }
        val out = LinkedHashSet<Int>()
        for (item in array) {
            if (!item.isJsonPrimitive) continue
            val port = runCatching { item.asInt }.getOrNull() ?: continue
            if (port in 1..65535) out += port
        }
        return out.toList()
    }

    /**
     * SaeidPG 2.4.9-Spg15: the `dns_tunnels` list — either an array or an object with an `items` array. Each item
     * needs a non-blank id and name; the url is kept only when it is an https link (anything else becomes empty),
     * duplicates by id are dropped and malformed rows are skipped individually.
     */
    private fun dnsTunnels(element: JsonElement?): List<DnsTunnelEntry> {
        val array = when {
            element == null -> return emptyList()
            element.isJsonArray -> element.asJsonArray
            element.isJsonObject -> element.asJsonObject.get("items")?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return emptyList()
            else -> return emptyList()
        }
        val out = mutableListOf<DnsTunnelEntry>()
        for (item in array) {
            if (!item.isJsonObject) continue
            val obj = item.asJsonObject
            val id = string(obj.get("id")).trim()
            val name = string(obj.get("name")).trim()
            if (id.isEmpty() || name.isEmpty()) continue
            if (out.any { it.id == id }) continue
            val url = string(obj.get("url")).trim().takeIf { it.startsWith("https://") }.orEmpty()
            out += DnsTunnelEntry(id, name, string(obj.get("detail")).trim(), url)
        }
        return out
    }

    private fun string(element: JsonElement?): String =
        element?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
}

/** What the offline survival dialog shows: the cached/ bundled presets and the public Unbar addresses. */
data class SurvivalSnapshot(
    val emergency: EmergencyPresets,
    val network: NetworkPresets,
    val emergencyOnline: Boolean,
    val networkOnline: Boolean,
) {
    val sni: List<String> get() = network.aetherSni.ifEmpty { emergency.sni }
    val experimentalPorts: List<Int>
        get() = emergency.experimentalPorts.ifEmpty { AetherPresets.EXPERIMENTAL_PORTS.map { it.port } }
    val unbarSubscriptions: List<String> get() = OfflineSurvivalCache.UNBAR_SUBSCRIPTIONS
    val dnsTunnels: List<DnsTunnelEntry> get() = emergency.dnsTunnels
}

/** Result of applying one fetched emergency document: valid JSON replaces, anything else keeps the current copy. */
data class EmergencyRefreshResult(
    val ok: Boolean,
    val presets: EmergencyPresets,
    val usedFallback: Boolean = false,
    val message: String? = null,
)

/**
 * Local store of the survival pack: bundled asset first, the last successful online copy (MMKV settings) on top.
 * A null [Context] (a plain JVM test) skips the asset and falls back to [EmergencyPresetsCodec.FALLBACK].
 */
object OfflineSurvivalCache {

    const val EMERGENCY_RAW_URL =
        "https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/emergency-presets.json"
    const val NETWORK_ASSET_PATH = "presets/network-presets.json"
    const val EMERGENCY_ASSET_PATH = EmergencyPresetsCodec.ASSET_PATH
    const val PREF_EMERGENCY_PRESETS_JSON = "pref_emergency_presets_json"
    private const val FETCH_TIMEOUT_MS = 6000

    /** The two official public Unbar subscription addresses (no private link, no credential). */
    val UNBAR_SUBSCRIPTIONS: List<String> = listOf(
        "https://sub.dnsly.cc/unbar",
        "https://sub.btb.onl/unbar",
    )

    /** Reads a bundled asset text; null when the asset is missing or unreadable. */
    fun readAsset(context: Context?, path: String): String? {
        if (context == null) return null
        return try {
            context.assets.open(path).use { it.bufferedReader().readText() }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "OfflineSurvivalCache: asset $path unreadable: ${e.javaClass.simpleName}")
            null
        }
    }

    /** The emergency presets to show now: the cached online copy, else the bundled asset, else the code fallback. */
    fun cachedEmergency(context: Context?): EmergencyPresets {
        EmergencyPresetsCodec.parse(MmkvManager.decodeSettingsString(PREF_EMERGENCY_PRESETS_JSON))?.let { return it }
        EmergencyPresetsCodec.parse(readAsset(context, EMERGENCY_ASSET_PATH))?.let { return it }
        return EmergencyPresetsCodec.FALLBACK
    }

    /** The network presets to show now: the cached online copy, else the bundled asset, else the code fallback. */
    fun cachedNetwork(context: Context?): NetworkPresets {
        NetworkPresetsCodec.parse(NetworkPresetsStore.storedRaw())?.let { return it }
        NetworkPresetsCodec.parse(readAsset(context, NETWORK_ASSET_PATH))?.let { return it }
        return NetworkPresetsCodec.FALLBACK
    }

    /** Whether an online-fetched copy is cached locally for each file. */
    fun snapshot(context: Context?): SurvivalSnapshot {
        val emergencyRaw = MmkvManager.decodeSettingsString(PREF_EMERGENCY_PRESETS_JSON)
        val emergencyOnline = EmergencyPresetsCodec.parse(emergencyRaw) != null
        val networkRaw = NetworkPresetsStore.storedRaw()
        val networkOnline = NetworkPresetsCodec.parse(networkRaw) != null
        return SurvivalSnapshot(
            emergency = cachedEmergency(context),
            network = cachedNetwork(context),
            emergencyOnline = emergencyOnline,
            networkOnline = networkOnline,
        )
    }

    /** Pure step: valid emergency JSON becomes the new copy, anything else keeps [current]. Unit-tested. */
    internal fun applyEmergencyFetched(raw: String?, current: EmergencyPresets): EmergencyRefreshResult {
        val parsed = EmergencyPresetsCodec.parse(raw)
            ?: return EmergencyRefreshResult(
                ok = false,
                presets = current,
                usedFallback = current == EmergencyPresetsCodec.FALLBACK,
                message = "invalid",
            )
        return EmergencyRefreshResult(ok = true, presets = parsed)
    }

    /** Saves valid emergency JSON in the local cache; invalid JSON is rejected and changes nothing. */
    fun saveEmergency(raw: String?): Boolean {
        if (EmergencyPresetsCodec.parse(raw) == null) return false
        return MmkvManager.encodeSettings(PREF_EMERGENCY_PRESETS_JSON, raw)
    }

    /**
     * Fetches both public preset files and caches whichever is valid. Direct first, then through the app's local
     * tunnel proxy when one is running (the same route [NetworkPresetsStore] uses). Returns true when a valid online
     * copy was saved. Never throws; a failure simply leaves the bundled/ cached copy in place.
     */
    suspend fun refresh(context: Context? = null): Boolean = withContext(Dispatchers.IO) {
        var updated = false
        try {
            val raw = fetchRaw(EMERGENCY_RAW_URL)
            if (raw != null) {
                val current = cachedEmergency(context)
                val applied = applyEmergencyFetched(raw, current)
                if (applied.ok && saveEmergency(raw)) updated = true
            }
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "OfflineSurvivalCache: emergency fetch failed: ${e.message}")
        }
        try {
            val result = NetworkPresetsStore.refresh()
            if (result.ok) updated = true
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "OfflineSurvivalCache: network fetch failed: ${e.message}")
        }
        updated
    }

    private fun fetchRaw(url: String): String? {
        HttpUtil.getUrlContent(UrlContentRequest(url = url, timeout = FETCH_TIMEOUT_MS))
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        val httpPort = SettingsManager.getHttpPort()
        if (httpPort == 0) return null
        return HttpUtil.getUrlContent(
            UrlContentRequest(
                url = url,
                timeout = FETCH_TIMEOUT_MS,
                httpPort = httpPort,
                proxyUsername = SettingsManager.getSocksUsername(),
                proxyPassword = SettingsManager.getSocksPassword(),
            )
        )?.takeIf { it.isNotBlank() }
    }
}
