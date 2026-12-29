package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** SaeidPG 2.4.9-Spg6: result of a live refresh of the shared network presets. */
data class NetworkPresetsRefreshResult(
    val ok: Boolean,
    val presets: NetworkPresets,
    val usedFallback: Boolean,
    val message: String? = null,
)

/**
 * SaeidPG 2.4.9-Spg6: fetcher/cache of the shared GitHub network presets.
 *
 * The JSON lives at [RAW_URL] (`presets/network-presets.json` on the `saeidpg` branch). A safe 6-second
 * timeout guards the fetch; a fetched document is validated with [NetworkPresetsCodec.parse] and cached in
 * MMKV before it replaces anything; on any failure (offline, blocked, invalid JSON) the cached presets or the
 * built-in [NetworkPresetsCodec.FALLBACK] are returned untouched, so the picker and scanner work offline.
 */
object NetworkPresetsStore {

    const val RAW_URL =
        "https://raw.githubusercontent.com/not-appear/SaeidPG/saeidpg/presets/network-presets.json"
    private const val PREF_KEY = "pref_network_presets_json"
    private const val FETCH_TIMEOUT_MS = 6000

    @Volatile
    private var memory: NetworkPresets? = null

    /** The presets to show right now: the last fetched ones, else the offline fallback defaults. */
    fun cached(): NetworkPresets {
        memory?.let { return it }
        val resolved = NetworkPresetsCodec.resolve(storedRaw())
        memory = resolved
        return resolved
    }

    /** The cached JSON text, or null when nothing valid was ever fetched. */
    fun storedRaw(): String? = MmkvManager.decodeSettingsString(PREF_KEY)

    /** Whether a valid fetched document is cached (false when only the offline defaults are available). */
    fun hasLivePresets(): Boolean = NetworkPresetsCodec.parse(storedRaw()) != null

    fun save(raw: String): Boolean {
        val parsed = NetworkPresetsCodec.parse(raw) ?: return false
        val saved = MmkvManager.encodeSettings(PREF_KEY, raw)
        if (saved) memory = parsed
        return saved
    }

    /**
     * Pure step applied to a fetch result: valid JSON becomes the new presets, anything else leaves [current]
     * in place and reports failure. Unit-tested.
     */
    internal fun applyFetched(raw: String?, current: NetworkPresets): NetworkPresetsRefreshResult {
        val parsed = NetworkPresetsCodec.parse(raw)
            ?: return NetworkPresetsRefreshResult(
                ok = false,
                presets = current,
                usedFallback = current.isFallback,
                message = "invalid",
            )
        return NetworkPresetsRefreshResult(ok = true, presets = parsed, usedFallback = false)
    }

    /** Fetches the live JSON (direct, then through the app's local proxy when direct fails), validates and caches it. */
    suspend fun refresh(): NetworkPresetsRefreshResult = withContext(Dispatchers.IO) {
        val current = cached()
        val raw = try {
            fetchRaw()
        } catch (e: Exception) {
            LogUtil.w(AppConfig.TAG, "NetworkPresetsStore: fetch failed: ${e.message}")
            null
        }
        val result = applyFetched(raw, current)
        if (result.ok && raw != null) save(raw)
        result
    }

    private fun fetchRaw(): String? {
        HttpUtil.getUrlContent(UrlContentRequest(url = RAW_URL, timeout = FETCH_TIMEOUT_MS))
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        val httpPort = SettingsManager.getHttpPort()
        if (httpPort == 0) return null
        return HttpUtil.getUrlContent(
            UrlContentRequest(
                url = RAW_URL,
                timeout = FETCH_TIMEOUT_MS,
                httpPort = httpPort,
                proxyUsername = SettingsManager.getSocksUsername(),
                proxyPassword = SettingsManager.getSocksPassword(),
            )
        )?.takeIf { it.isNotBlank() }
    }
}
