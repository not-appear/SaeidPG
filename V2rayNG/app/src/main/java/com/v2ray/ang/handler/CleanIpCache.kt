package com.v2ray.ang.handler

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** SaeidPG 2.4.9-Spg6: the shared, cached result of the last clean-IP scan (kept in MMKV as JSON). */
data class CleanIpScanSnapshot(
    val scannedAtMillis: Long = 0L,
    val results: List<CleanIpResult> = emptyList(),
) {
    /** The successful probes only, deduplicated by IP (lowest latency), sorted fastest first. */
    val cleanResults: List<CleanIpResult> get() = CleanIpCache.sortedClean(results)

    val isEmpty: Boolean get() = results.isEmpty()
}

/**
 * SaeidPG 2.4.9-Spg6: the shared clean-IP cache — pure JSON encoding/decoding (Gson), dedup/sort rules and
 * merge of a fresh scan into the cache. Shared by every entry point (drawer/menu scanner, config/subscription
 * editors, Cloudflare dialMode dialog, auto-rotate): scan once from anywhere, reuse everywhere.
 */
object CleanIpCache {

    const val MAX_RESULTS = 200
    private const val KEY_SCANNED_AT = "scanned_at"
    private const val KEY_RESULTS = "results"
    private const val KEY_IP = "ip"
    private const val KEY_LATENCY = "latency_ms"
    private const val KEY_FAMILY = "family"
    private const val KEY_TIMESTAMP = "timestamp"

    private val gson: Gson = GsonBuilder().disableHtmlEscaping().create()

    /** Encodes the snapshot as compact JSON: `{"scanned_at":...,"results":[{"ip","latency_ms","family","timestamp"}]}`. */
    fun encode(snapshot: CleanIpScanSnapshot): String {
        val clean = sortedClean(snapshot.results).take(MAX_RESULTS)
        val root = com.google.gson.JsonObject()
        root.addProperty(KEY_SCANNED_AT, snapshot.scannedAtMillis)
        val array = com.google.gson.JsonArray()
        clean.forEach { r ->
            val obj = com.google.gson.JsonObject()
            obj.addProperty(KEY_IP, r.ip)
            obj.addProperty(KEY_LATENCY, r.latencyMillis)
            obj.addProperty(KEY_FAMILY, r.family.label)
            obj.addProperty(KEY_TIMESTAMP, r.timestampMillis)
            array.add(obj)
        }
        root.add(KEY_RESULTS, array)
        return gson.toJson(root)
    }

    /** Decodes a cached snapshot; malformed text or entries are dropped, an empty snapshot comes back. */
    fun decode(raw: String?): CleanIpScanSnapshot {
        if (raw.isNullOrBlank()) return CleanIpScanSnapshot()
        return try {
            val root = JsonParser.parseString(raw)
            if (!root.isJsonObject) return CleanIpScanSnapshot()
            val obj = root.asJsonObject
            val scannedAt = obj.get(KEY_SCANNED_AT)?.takeIf { it.isJsonPrimitive }?.let {
                runCatching { it.asLong }.getOrNull()
            } ?: 0L
            val array = obj.get(KEY_RESULTS)?.takeIf { it.isJsonArray }?.asJsonArray
                ?: return CleanIpScanSnapshot()
            val parsed = mutableListOf<CleanIpResult>()
            array.forEach { element ->
                if (!element.isJsonObject) return@forEach
                val item = element.asJsonObject
                val ip = item.get(KEY_IP)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim().orEmpty()
                if (ip.isEmpty() || CleanIpApply.target(ip) == null) return@forEach
                val latency = item.get(KEY_LATENCY)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() }
                    ?: return@forEach
                if (latency < 0L) return@forEach
                val family = when (item.get(KEY_FAMILY)?.takeIf { it.isJsonPrimitive }?.asString) {
                    IpFamily.V6.label -> IpFamily.V6
                    IpFamily.V4.label -> IpFamily.V4
                    else -> IpFamily.of(ip)
                }
                val timestamp = item.get(KEY_TIMESTAMP)?.takeIf { it.isJsonPrimitive }?.let {
                    runCatching { it.asLong }.getOrNull()
                } ?: 0L
                parsed.add(CleanIpResult(ip, latency, family, timestamp))
            }
            CleanIpScanSnapshot(scannedAt, sortedClean(parsed).take(MAX_RESULTS))
        } catch (_: Exception) {
            CleanIpScanSnapshot()
        }
    }

    /** Successful results only, deduplicated by IP keeping the lowest latency, sorted by latency then IP. */
    fun sortedClean(results: List<CleanIpResult>): List<CleanIpResult> =
        results.asSequence()
            .filter { it.latencyMillis >= 0L && CleanIpApply.target(it.ip) != null }
            .groupBy { it.ip }
            .map { (_, list) -> list.minBy { it.latencyMillis } }
            .sortedWith(compareBy({ it.latencyMillis }, { it.ip }))
            .toList()

    /**
     * Merges a fresh scan into the cached results: the same IP keeps its better latency (the newer
     * measurement wins a tie), the list is deduplicated, sorted and capped at [MAX_RESULTS]. [scannedAtMillis]
     * becomes the cache's scan time.
     */
    fun merge(
        existing: CleanIpScanSnapshot,
        incoming: List<CleanIpResult>,
        scannedAtMillis: Long,
    ): CleanIpScanSnapshot {
        val byIp = LinkedHashMap<String, CleanIpResult>()
        existing.results.forEach { r -> if (r.latencyMillis >= 0L) byIp[r.ip] = r }
        incoming.forEach { r ->
            if (r.latencyMillis >= 0L) {
                val old = byIp[r.ip]
                if (old == null || r.latencyMillis <= old.latencyMillis) byIp[r.ip] = r
            }
        }
        return CleanIpScanSnapshot(
            scannedAtMillis = scannedAtMillis,
            results = sortedClean(byIp.values.toList()).take(MAX_RESULTS),
        )
    }

    /** Local `HH:mm:ss` of a result timestamp, or "—" when missing. */
    fun formatTime(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return "—"
        return SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMillis))
    }

    /** Local `yyyy-MM-dd HH:mm` of the cache's scan time, or "" when missing. */
    fun formatScannedAt(scannedAtMillis: Long): String {
        if (scannedAtMillis <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(scannedAtMillis))
    }
}
