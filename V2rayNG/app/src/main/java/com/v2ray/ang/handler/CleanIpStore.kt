package com.v2ray.ang.handler

/**
 * SaeidPG 2.4.9-Spg6: MMKV-backed shared clean-IP cache. Every entry point reads [load] and writes through
 * [addResults], so a scan started from the drawer, a config editor or the Cloudflare dialMode dialog is the
 * same cache everywhere.
 */
object CleanIpStore {

    private const val PREF_KEY = "pref_clean_ip_scan_cache"

    @Volatile
    private var memory: CleanIpScanSnapshot? = null

    /** The cached scan results (empty when nothing was scanned yet). */
    fun load(): CleanIpScanSnapshot {
        memory?.let { return it }
        val decoded = CleanIpCache.decode(MmkvManager.decodeSettingsString(PREF_KEY))
        memory = decoded
        return decoded
    }

    /** Merges [incoming] results into the cache, stamps [scannedAtMillis] and persists it. */
    fun addResults(incoming: List<CleanIpResult>, scannedAtMillis: Long): CleanIpScanSnapshot {
        val merged = CleanIpCache.merge(load(), incoming, scannedAtMillis)
        memory = merged
        MmkvManager.encodeSettings(PREF_KEY, CleanIpCache.encode(merged))
        return merged
    }

    fun replace(snapshot: CleanIpScanSnapshot): CleanIpScanSnapshot {
        val cleaned = CleanIpScanSnapshot(snapshot.scannedAtMillis, CleanIpCache.sortedClean(snapshot.results).take(CleanIpCache.MAX_RESULTS))
        memory = cleaned
        MmkvManager.encodeSettings(PREF_KEY, CleanIpCache.encode(cleaned))
        return cleaned
    }

    fun clear(): CleanIpScanSnapshot = replace(CleanIpScanSnapshot())
}
