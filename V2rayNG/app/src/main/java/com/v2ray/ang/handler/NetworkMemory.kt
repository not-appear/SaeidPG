package com.v2ray.ang.handler

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
 * SaeidPG 2.4.9-Spg12: pure part of Network Memory — the format it is kept in, how the transport maps to
 * [NetworkKind], and when a hint is offered. Unit-tested in NetworkMemoryTest.
 *
 * The memory is only ever a hint. Nothing here switches the selected config: [hint] returns an entry for the
 * screen to show, and the user taps it if they want that config.
 */
object NetworkMemory {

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

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}

/**
 * SaeidPG 2.4.9-Spg12: the Android side of Network Memory — reads the current network type with ConnectivityManager
 * alone (no permission beyond the app's existing network state access, no SSID lookup) and keeps one memory per
 * type in MMKV settings.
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

    /** Records that [guid] connected cleanly just now on [kind]'s network; the other types' memories stay as they are. */
    fun remember(kind: NetworkKind, guid: String, remarks: String, mode: String, nowMillis: Long = System.currentTimeMillis()): Boolean =
        MmkvManager.encodeSettings(
            NetworkMemory.storeKey(kind),
            NetworkMemory.encode(NetworkMemoryEntry(guid, remarks, mode, nowMillis)),
        )

    /** Whether the subtle hint is on (default on); the switch is in Settings → Advanced. */
    fun hintEnabled(): Boolean = MmkvManager.decodeSettingsBool(AppConfig.PREF_NETWORK_MEMORY_HINT, true)

    /**
     * The hint to show for the current network type against [selectedGuid] — a memory of another config only, and
     * only while the hint is on. Never changes the selection.
     */
    fun hintFor(kind: NetworkKind, selectedGuid: String?, enabled: Boolean = hintEnabled()): NetworkMemoryHint? =
        NetworkMemory.hint(kind, last(kind), selectedGuid, enabled)
}
