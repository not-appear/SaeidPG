package com.v2ray.ang.handler

import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * SaeidPG 2.4.9-Spg8: probe endpoints for the Silent-Tunnel (connected but no data) health check.
 *
 * The live list lives in `presets/probe-endpoints.json` on the `saeidpg` branch; the parsed list is
 * cached in MMKV and there is always an offline fallback (Cloudflare and Google 204 endpoints), so
 * the health check keeps working offline or when GitHub is blocked.
 */
object ProbeEndpoints {

    const val RAW_URL =
        "https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/probe-endpoints.json"

    /** Built-in fallback used whenever the preset has not been fetched or is unreadable. */
    val FALLBACK: List<String> = listOf(
        "https://cp.cloudflare.com/generate_204",
        "https://www.gstatic.com/generate_204",
    )

    /** All plausible fields a probe-endpoints document may use for the Silent-Tunnel probes. */
    private val SILENT_KEYS = listOf("silent_tunnel", "silent_tunnel_probes", "probes", "health_probes")

    /**
     * SaeidPG 2.4.9-Spg12: built-in fallback of the opt-in AI service checks (ChatGPT, Claude, Gemini), used when
     * `presets/probe-endpoints.json` has not been fetched yet or is unreadable. The list lives in the app so the
     * check works offline; the live document's `ai_checks` replaces it once fetched.
     */
    val AI_FALLBACK: List<String> = listOf(
        "https://chatgpt.com/",
        "https://claude.ai/",
        "https://gemini.google.com/",
    )

    private const val AI_KEY = "ai_checks"

    /** Parses `ai_checks` of the document, keeping only valid HTTPS probe URLs; null when the document names none. */
    fun parseAiChecks(raw: String?): List<String>? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val array = root.get(AI_KEY)?.takeIf { it.isJsonArray }?.asJsonArray ?: return null
        val list = mutableListOf<String>()
        for (element in array) {
            val value = element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString?.trim().orEmpty()
            if (isValidProbeUrl(value) && value !in list) list += value
        }
        return list.takeIf { it.isNotEmpty() }
    }

    /** Parses the document, keeping only valid HTTPS probe URLs; null when it is not a usable document. */
    fun parse(raw: String?): List<String>? {
        if (raw.isNullOrBlank()) return null
        val root = runCatching { JsonParser.parseString(raw) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val list = mutableListOf<String>()
        for (key in SILENT_KEYS) {
            val array = root.get(key)?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
            for (element in array) {
                val value = element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                    ?.asString?.trim().orEmpty()
                if (isValidProbeUrl(value) && value !in list) list += value
            }
            if (list.isNotEmpty()) break
        }
        return list.takeIf { it.isNotEmpty() }
    }

    fun isValidProbeUrl(url: String): Boolean =
        url.startsWith("https://") && url.length in 12..300 && ' ' !in url && '\n' !in url

    /** The endpoint to probe next: round-robin over [urls], falling back to [FALLBACK] when empty. */
    fun pick(urls: List<String>, sequence: Int): String {
        val list = urls.filter { isValidProbeUrl(it) }.ifEmpty { FALLBACK }
        return list[sequence % list.size]
    }
}

/** SaeidPG 2.4.9-Spg8: cache + safe refresh of [ProbeEndpoints] (offline fallback always available). */
object ProbeEndpointsStore {

    private const val PREF_KEY = "pref_probe_endpoints_json"
    private const val FETCH_TIMEOUT_MS = 6000

    fun cached(): List<String> =
        ProbeEndpoints.parse(MmkvManager.decodeSettingsString(PREF_KEY)) ?: ProbeEndpoints.FALLBACK

    /** SaeidPG 2.4.9-Spg12: the AI checks the live document names, or the bundled fallback (ChatGPT, Claude, Gemini). */
    fun aiChecks(): List<String> =
        ProbeEndpoints.parseAiChecks(MmkvManager.decodeSettingsString(PREF_KEY)) ?: ProbeEndpoints.AI_FALLBACK

    fun hasLivePresets(): Boolean = ProbeEndpoints.parse(MmkvManager.decodeSettingsString(PREF_KEY)) != null

    fun save(raw: String): Boolean {
        if (ProbeEndpoints.parse(raw) == null) return false
        return MmkvManager.encodeSettings(PREF_KEY, raw)
    }

    /**
     * Refreshes the live probe list through the local tunnel when available (never a bare direct
     * request while connected); any failure keeps the cached or fallback list.
     */
    suspend fun refresh(): List<String> = withContext(Dispatchers.IO) {
        val raw = try {
            val httpPort = SettingsManager.getHttpPort()
            HttpUtil.getUrlContent(
                UrlContentRequest(
                    url = ProbeEndpoints.RAW_URL,
                    timeout = FETCH_TIMEOUT_MS,
                    httpPort = httpPort.takeIf { it > 0 } ?: 0,
                    proxyUsername = SettingsManager.getSocksUsername(),
                    proxyPassword = SettingsManager.getSocksPassword(),
                )
            )
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "ProbeEndpointsStore: fetch failed: ${e.message}")
            null
        }
        if (raw != null && save(raw)) cached() else cached()
    }
}

/**
 * SaeidPG 2.4.9-Spg8: real-data health probe routed through the active local tunnel (the app's
 * local SOCKS port on loopback — NOT a direct connection). A 2xx response (a 204) means data is
 * really flowing; a timeout or a non-2xx answer is a failure.
 */
object SilentTunnelProbe {

    private const val TIMEOUT_SECONDS = 5L

    @Volatile
    private var clientPort: Int = -1
    @Volatile
    private var client: OkHttpClient? = null

    private fun clientFor(port: Int): OkHttpClient {
        client?.let { if (clientPort == port) return it }
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress(AppConfig.LOOPBACK, port))
        val created = OkHttpClient.Builder()
            .proxy(proxy)
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS + 3, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .build()
        clientPort = port
        client = created
        return created
    }

    /** Probes [url] through the local SOCKS tunnel on [socksPort]; true when it answers 2xx. */
    suspend fun probe(socksPort: Int, url: String): Boolean = withContext(Dispatchers.IO) {
        if (socksPort <= 0 || !ProbeEndpoints.isValidProbeUrl(url)) return@withContext false
        try {
            val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
            clientFor(socksPort).newCall(request).execute().use { response ->
                response.code in 200..299
            }
        } catch (e: Exception) {
            LogUtil.d(AppConfig.TAG, "SilentTunnelProbe: ${e.javaClass.simpleName} on $url")
            false
        }
    }
}
