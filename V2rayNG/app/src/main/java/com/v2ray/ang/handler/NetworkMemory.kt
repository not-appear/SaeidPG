package com.v2ray.ang.handler

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType

/**
 * SaeidPG 2.4.9-Spg12: the network type a memory belongs to, from the transport [ConnectivityManager] reports
 * (TRANSPORT_WIFI / TRANSPORT_CELLULAR / TRANSPORT_ETHERNET) — never the Wi-Fi SSID, so no location permission
 * is ever asked for.
 */
enum class NetworkKind(val key: String) {
    WIFI("wifi"),
    MOBILE("mobile"),
    ETHERNET("ethernet"),
    OTHER("other");

    companion object {
        fun fromKey(key: String?): NetworkKind? = entries.firstOrNull { it.key == key }
    }
}

/** The config (and its mode, e.g. `VLESS · REALITY` or `AETHER`) that last connected cleanly on one network type. */
data class NetworkMemoryEntry(
    val guid: String,
    val remarks: String,
    val mode: String,
    val atMillis: Long,
)

/** What the main screen may show as a subtle hint: this network type last worked with [entry], which is not selected now. */
data class NetworkMemoryHint(
    val kind: NetworkKind,
    val entry: NetworkMemoryEntry,
)

/**
 * SaeidPG 2.4.9-Spg13: one successful connection kept in the Network Memory history — the config ([guid], its name
 * [remarks] at the moment it connected), its protocol ([configType], e.g. `VLESS` / `AETHER`), the network type it
 * connected on ([networkKind]) and when ([timestampMs]). Never any SSID, BSSID or location.
 */
data class NetworkMemoryHistoryEntry(
    val guid: String,
    val remarks: String,
    val configType: String,
    val networkKind: NetworkKind,
    val timestampMs: Long,
)

/** SaeidPG 2.4.9-Spg13: how long ago a history record connected, for its short relative label. */
sealed interface NetworkMemoryAge {
    data object JustNow : NetworkMemoryAge
    data class Minutes(val minutes: Int) : NetworkMemoryAge
    data class Hours(val hours: Int) : NetworkMemoryAge
    data class Days(val days: Int) : NetworkMemoryAge
    /** Seven days or more (or an unknown time): shown as a short date and clock time. */
    data class Older(val timestampMs: Long) : NetworkMemoryAge
}

/**
 * SaeidPG 2.4.9-Spg12: pure part of Network Memory — the format it is kept in, how the transport maps to
 * [NetworkKind], and when a hint is offered. Unit-tested in NetworkMemoryTest.
 *
 * The memory is only ever a hint. Nothing here switches the selected config: [hint] returns an entry for the
 * screen to show, and the user taps it if they want that config.
 *
 * SaeidPG 2.4.9-Spg13: the same memory also keeps a short [HISTORY_LIMIT]-entry history of successful
 * connections (newest first) for the clock button beside the hint chip. Every function here is pure — the
 * MMKV side lives in [NetworkMemoryStore] — so the history rules are unit-tested on the JVM.
 */
object NetworkMemory {

    /** How many successful connections the history keeps; the oldest falls off past this. */
    const val HISTORY_LIMIT = 50

    /** The settings key one network type's memory is kept under; each type has its own, so they never overwrite one another. */
    fun storeKey(kind: NetworkKind): String = AppConfig.PREF_NETWORK_MEMORY_PREFIX + kind.key

    /** The network type from the transports ConnectivityManager reports: Wi-Fi wins over a carrier's VPN-over-Wi-Fi. */
    fun kindOf(wifi: Boolean, cellular: Boolean, ethernet: Boolean): NetworkKind = when {
        wifi -> NetworkKind.WIFI
        cellular -> NetworkKind.MOBILE
        ethernet -> NetworkKind.ETHERNET
        else -> NetworkKind.OTHER
    }

    /** How the connected config is named in the memory: its type, and for the TLS protocols the security it ran. */
    fun modeOf(profile: ProfileItem): String {
        val type = profile.configType.name
        val security = profile.security?.trim()?.uppercase()
        val tls = profile.configType == EConfigType.VLESS || profile.configType == EConfigType.VMESS || profile.configType == EConfigType.TROJAN
        return if (tls && !security.isNullOrEmpty() && security != "NONE") "$type · $security" else type
    }

    fun encode(entry: NetworkMemoryEntry): String = JsonObject().apply {
        addProperty("guid", entry.guid)
        addProperty("remarks", entry.remarks)
        addProperty("mode", entry.mode)
        addProperty("at", entry.atMillis)
    }.toString()

    /** Reads [encode] back; null for anything malformed or without a guid. */
    fun parse(raw: String?): NetworkMemoryEntry? {
        if (raw.isNullOrBlank()) return null
        val obj = runCatching { JsonParser.parseString(raw) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val guid = obj.stringOrNull("guid")?.takeIf { it.isNotBlank() } ?: return null
        return NetworkMemoryEntry(
            guid = guid,
            remarks = obj.stringOrNull("remarks").orEmpty(),
            mode = obj.stringOrNull("mode").orEmpty(),
            atMillis = obj.get("at")?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() } ?: 0L,
        )
    }

    /**
     * The hint for [kind]: [entry] when the hint is [enabled] and that memory names a config other than the one
     * selected now ([selectedGuid]); null when there is nothing to suggest or the remembered config is the selected one.
     */
    fun hint(kind: NetworkKind, entry: NetworkMemoryEntry?, selectedGuid: String?, enabled: Boolean = true): NetworkMemoryHint? {
        if (!enabled || entry == null) return null
        if (selectedGuid != null && entry.guid == selectedGuid) return null
        return NetworkMemoryHint(kind, entry)
    }

    /** The hint line: "Last worked on Wi-Fi: <remarks>", the network type named in the app's language. */
    fun hintMessageRes(kind: NetworkKind): Int = when (kind) {
        NetworkKind.WIFI -> R.string.network_memory_hint_wifi
        NetworkKind.MOBILE -> R.string.network_memory_hint_mobile
        NetworkKind.ETHERNET -> R.string.network_memory_hint_ethernet
        NetworkKind.OTHER -> R.string.network_memory_hint_other
    }

    // ---------- History (SaeidPG 2.4.9-Spg13) ----------

    /** One history record as a JSON object: guid, remarks, configType, networkKind (its key) and timestampMs. */
    fun encodeHistoryEntry(entry: NetworkMemoryHistoryEntry): String = JsonObject().apply {
        addProperty("guid", entry.guid)
        addProperty("remarks", entry.remarks)
        addProperty("configType", entry.configType)
        addProperty("networkKind", entry.networkKind.key)
        addProperty("timestampMs", entry.timestampMs)
    }.toString()

    /** Reads [encodeHistoryEntry] back; null for anything malformed, without a guid, or with an unknown network type key. */
    fun parseHistoryEntry(raw: String?): NetworkMemoryHistoryEntry? {
        if (raw.isNullOrBlank()) return null
        val obj = runCatching { JsonParser.parseString(raw) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val guid = obj.stringOrNull("guid")?.takeIf { it.isNotBlank() } ?: return null
        val kind = NetworkKind.fromKey(obj.stringOrNull("networkKind")) ?: return null
        return NetworkMemoryHistoryEntry(
            guid = guid,
            remarks = obj.stringOrNull("remarks").orEmpty(),
            configType = obj.stringOrNull("configType").orEmpty(),
            networkKind = kind,
            timestampMs = obj.get("timestampMs")?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() } ?: 0L,
        )
    }

    /** The whole history list as a JSON array string (newest first). */
    fun encodeHistory(entries: List<NetworkMemoryHistoryEntry>): String =
        JsonArray().apply {
            entries.forEach { entry -> add(JsonParser.parseString(encodeHistoryEntry(entry))) }
        }.toString()

    /** Reads [encodeHistory] back: malformed rows are skipped, order is kept, and at most [HISTORY_LIMIT] rows are returned. */
    fun parseHistory(raw: String?): List<NetworkMemoryHistoryEntry> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { JsonParser.parseString(raw) }.getOrNull()?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            if (!element.isJsonObject) null else parseHistoryEntry(element.asJsonObject.toString())
        }.take(HISTORY_LIMIT)
    }

    /**
     * [existing] (newest first) with [entry] recorded now: a previous record of the same config on the same network
     * type is lifted to the top and updated (one record per guid + network type, never a duplicate), any other kind
     * of the same config stays its own record, and the list never grows past [limit] — the oldest falls off.
     */
    fun recordHistory(
        existing: List<NetworkMemoryHistoryEntry>,
        entry: NetworkMemoryHistoryEntry,
        limit: Int = HISTORY_LIMIT,
    ): List<NetworkMemoryHistoryEntry> {
        if (limit <= 0) return emptyList()
        val rest = existing.filterNot { it.guid == entry.guid && it.networkKind == entry.networkKind }
        return (listOf(entry) + rest).take(limit)
    }

    /** [entries] kept to one network type, or all of them for a null [filter]. Order is unchanged. */
    fun filterHistory(entries: List<NetworkMemoryHistoryEntry>, filter: NetworkKind?): List<NetworkMemoryHistoryEntry> =
        if (filter == null) entries else entries.filter { it.networkKind == filter }

    /** How long ago [timestampMs] was at [nowMillis]: the short relative label's buckets. A future time counts as just now. */
    fun ageOf(timestampMs: Long, nowMillis: Long): NetworkMemoryAge {
        if (timestampMs <= 0) return NetworkMemoryAge.Older(0L)
        val diff = nowMillis - timestampMs
        return when {
            diff < 60_000L -> NetworkMemoryAge.JustNow
            diff < 3_600_000L -> NetworkMemoryAge.Minutes((diff / 60_000L).toInt())
            diff < 86_400_000L -> NetworkMemoryAge.Hours((diff / 3_600_000L).toInt())
            diff < 7 * 86_400_000L -> NetworkMemoryAge.Days((diff / 86_400_000L).toInt())
            else -> NetworkMemoryAge.Older(timestampMs)
        }
    }

    /** The network type's name in the app's language, for the history filter chips, the record badges and the dialog. */
    fun kindLabelRes(kind: NetworkKind): Int = when (kind) {
        NetworkKind.WIFI -> R.string.network_kind_wifi
        NetworkKind.MOBILE -> R.string.network_kind_mobile
        NetworkKind.ETHERNET -> R.string.network_kind_ethernet
        NetworkKind.OTHER -> R.string.network_kind_other
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}

/**
 * SaeidPG 2.4.9-Spg12: the Android side of Network Memory — reads the current network type with ConnectivityManager
 * alone (no permission beyond the app's existing network state access, no SSID lookup) and keeps one memory per
 * type in MMKV settings.
 *
 * SaeidPG 2.4.9-Spg13: every remembered successful connection is also appended to the history kept under
 * [AppConfig.PREF_NETWORK_MEMORY_HISTORY] (newest first, at most [NetworkMemory.HISTORY_LIMIT] records), which the
 * clock button beside the hint chip shows and filters by network type.
 */
object NetworkMemoryStore {

    /** The transport type of the active network right now, read from the app's own ConnectivityManager. */
    fun currentKind(context: Context): NetworkKind {
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val capabilities = connectivity?.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }
        return NetworkMemory.kindOf(
            wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            cellular = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true,
            ethernet = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true,
        )
    }

    fun last(kind: NetworkKind): NetworkMemoryEntry? =
        NetworkMemory.parse(MmkvManager.decodeSettingsString(NetworkMemory.storeKey(kind)))

    /**
     * Records that [guid] connected cleanly just now on [kind]'s network; the other types' memories stay as they are.
     * [configType] is the protocol's name (e.g. `VLESS`, `AETHER`) stored with the history record.
     */
    fun remember(
        kind: NetworkKind,
        guid: String,
        remarks: String,
        mode: String,
        configType: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val recorded = MmkvManager.encodeSettings(
            NetworkMemory.storeKey(kind),
            NetworkMemory.encode(NetworkMemoryEntry(guid, remarks, mode, nowMillis)),
        )
        val entry = NetworkMemoryHistoryEntry(guid, remarks, configType, kind, nowMillis)
        val history = NetworkMemory.recordHistory(history(), entry)
        val historySaved = MmkvManager.encodeSettings(
            AppConfig.PREF_NETWORK_MEMORY_HISTORY,
            NetworkMemory.encodeHistory(history),
        )
        return recorded && historySaved
    }

    /** The whole history, newest first — at most [NetworkMemory.HISTORY_LIMIT] records. */
    fun history(): List<NetworkMemoryHistoryEntry> =
        NetworkMemory.parseHistory(MmkvManager.decodeSettingsString(AppConfig.PREF_NETWORK_MEMORY_HISTORY))

    /** The history kept to [filter]'s network type, or all of it for null; newest first. */
    fun getHistory(filter: NetworkKind? = null): List<NetworkMemoryHistoryEntry> =
        NetworkMemory.filterHistory(history(), filter)

    /** Empties the history; the per-network hints ([last]) are not touched. */
    fun clearHistory(): Boolean =
        MmkvManager.encodeSettings(AppConfig.PREF_NETWORK_MEMORY_HISTORY, "[]")

    /** Whether the subtle hint is on (default on); the switch is in Settings → Advanced. */
    fun hintEnabled(): Boolean = MmkvManager.decodeSettingsBool(AppConfig.PREF_NETWORK_MEMORY_HINT, true)

    /**
     * The hint to show for the current network type against [selectedGuid] — a memory of another config only, and
     * only while the hint is on. Never changes the selection.
     */
    fun hintFor(kind: NetworkKind, selectedGuid: String?, enabled: Boolean = hintEnabled()): NetworkMemoryHint? =
        NetworkMemory.hint(kind, last(kind), selectedGuid, enabled)
}
