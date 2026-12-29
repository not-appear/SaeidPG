package com.v2ray.ang.handler

/**
 * SaeidPG 2.4.9-Spg6: MMKV-backed shared clean-IP cache. Every entry point reads [load] and writes through
 * [addResults], so a scan started from the drawer, a config editor or the Cloudflare dialMode dialog is the
 * same cache everywhere.
 *
 * SaeidPG 2.4.9-Spg7: storage access is guarded — an empty, malformed or unavailable MMKV cache (or a
 * storage write that fails) yields an empty snapshot / a silent false instead of tearing the scanner
 * screen down.
 */
object CleanIpStore {

    private const val PREF_KEY = "pref_clean_ip_scan_cache"

    @Volatile
    private var memory: CleanIpScanSnapshot? = null

    /** Decodes raw stored text safely: any reader failure or invalid JSON yields an empty snapshot. */
    internal fun decodeStored(read: () -> String?): CleanIpScanSnapshot =
        try {
            CleanIpCache.decode(read())
        } catch (_: Throwable) {
            CleanIpScanSnapshot()
        }

    /** Writes encoded text through [write] safely; false when the writer throws or refuses it. */
    internal fun persistEncoded(encoded: String, write: (String) -> Boolean): Boolean =
        try {
            write(encoded)
        } catch (_: Throwable) {
            false
        }

    /** The cached scan results (empty when nothing was scanned yet, or when the cache is unreadable). */
    fun load(): CleanIpScanSnapshot {
        memory?.let { return it }
        val decoded = decodeStored { MmkvManager.decodeSettingsString(PREF_KEY) }
        memory = decoded
        return decoded
    }

    /** Merges [incoming] results into the cache, stamps [scannedAtMillis] and persists it. */
    fun addResults(incoming: List<CleanIpResult>, scannedAtMillis: Long): CleanIpScanSnapshot {
        val merged = CleanIpCache.merge(load(), incoming, scannedAtMillis)
        memory = merged
        persistEncoded(CleanIpCache.encode(merged)) { MmkvManager.encodeSettings(PREF_KEY, it) }
        return merged
    }

    fun replace(snapshot: CleanIpScanSnapshot): CleanIpScanSnapshot {
        val cleaned = CleanIpScanSnapshot(
            snapshot.scannedAtMillis,
            CleanIpCache.sortedClean(snapshot.results).take(CleanIpCache.MAX_RESULTS)
        )
        memory = cleaned
        persistEncoded(CleanIpCache.encode(cleaned)) { MmkvManager.encodeSettings(PREF_KEY, it) }
        return cleaned
    }

    fun clear(): CleanIpScanSnapshot = replace(CleanIpScanSnapshot())
}
