package com.v2ray.ang.handler

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat

/**
 * SaeidPG 2.4.9-Spg17: the optional human name of the network a remembered connection was made on.
 *
 * - The **mobile carrier** (e.g. `Irancell`, `MCI`, `Rightel`) comes from `TelephonyManager.networkOperatorName`
 *   with `simOperatorName` as the fallback — it needs **no permission at all**.
 * - The **Wi-Fi SSID** is read **only** when the user opted in on screen: `ACCESS_FINE_LOCATION` granted **and**
 *   device Location ON (Android treats the SSID as location information). Otherwise the name stays blank and the
 *   entry simply reads `Wi-Fi` — no prompt on launch, no nagging, no crash.
 *
 * The pure part ([NetworkName]) is unit-tested in NetworkMemoryTest; the Android reads live in [NetworkNameStore].
 */
object NetworkName {

    /** Longest carrier name / SSID kept (a record stays small and a badge never explodes). */
    const val MAX_CHARS = 48

    /** What Android returns when it will not tell the SSID (no permission, Location off, or not connected). */
    private val PLACEHOLDERS = setOf("<unknown ssid>", "unknown", "unknown ssid", "0x", "00:00:00:00:00:00")

    /**
     * Cleans a carrier name or SSID: trims, strips the surrounding quotes Android puts around an SSID, drops
     * control characters, returns "" for the placeholders (`<unknown ssid>`, `unknown`, …) and caps at
     * [MAX_CHARS]. Never throws for null.
     */
    fun clean(raw: String?): String {
        if (raw == null) return ""
        val stripped = raw.trim().trim('"').filter { !it.isISOControl() }.trim()
        if (stripped.isEmpty()) return ""
        if (PLACEHOLDERS.contains(stripped.lowercase())) return ""
        return stripped.take(MAX_CHARS).trim()
    }

    /**
     * The carrier name: `networkOperatorName` first, `simOperatorName` as the fallback; "" when neither says
     * anything usable.
     */
    fun carrier(networkOperatorName: String?, simOperatorName: String?): String =
        clean(networkOperatorName).ifEmpty { clean(simOperatorName) }

    /**
     * The clean label of a history entry's network: the type's own name plus the name when there is one —
     * `Wi-Fi · HomeNet`, `Mobile · Irancell`, plain `Ethernet` / `Other` when not. [maxNameChars] > 0 shortens a
     * long name for a narrow badge (ellipsis at the end).
     */
    fun label(kindLabel: String, networkName: String?, maxNameChars: Int = 0): String {
        var name = clean(networkName)
        if (name.isEmpty()) return kindLabel
        if (maxNameChars > 0 && name.length > maxNameChars) {
            name = name.take(maxNameChars - 1).trimEnd() + "…"
        }
        return "$kindLabel · $name"
    }

    /**
     * [entries] with [ssid] filled into the Wi-Fi records that have no name yet. A name already stored, and every
     * Mobile / Ethernet / Other record, stays exactly as it is. A blank or placeholder [ssid] changes nothing.
     */
    fun withWifiName(entries: List<NetworkMemoryHistoryEntry>, ssid: String?): List<NetworkMemoryHistoryEntry> {
        val clean = clean(ssid)
        if (clean.isEmpty()) return entries
        return entries.map { entry ->
            if (entry.networkKind == NetworkKind.WIFI && clean(entry.networkName).isEmpty()) {
                entry.copy(networkName = clean)
            } else {
                entry
            }
        }
    }
}

/**
 * SaeidPG 2.4.9-Spg17: the Android side of [NetworkName].
 *
 * The carrier read never needs a permission. The SSID read is guarded by [canReadWifiName] (Location permission
 * granted **and** Location ON) and is only ever called from the optional "Show Wi-Fi name" button in the network
 * history dialog or when a connection succeeds while that permission is already granted — the app never asks on
 * launch and never nags. Every system call is wrapped so a refusal degrades to "" (plain `Wi-Fi`).
 */
object NetworkNameStore {

    /** True when the app holds the Location permission the platform requires to reveal the SSID. */
    fun hasLocationPermission(context: Context): Boolean = try {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    } catch (_: Exception) {
        false
    }

    /** True when device Location is switched on (the SSID stays `<unknown ssid>` while Location is off). */
    fun isLocationEnabled(context: Context): Boolean = try {
        val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        manager?.isLocationEnabled == true
    } catch (_: Exception) {
        false
    }

    /** The SSID can only be read when Location is permitted and switched on. */
    fun canReadWifiName(context: Context): Boolean =
        hasLocationPermission(context) && isLocationEnabled(context)

    /** The mobile carrier name (`networkOperatorName`, fallback `simOperatorName`) — zero permissions needed. */
    fun carrierName(context: Context): String {
        return try {
            val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
                ?: return ""
            val operator = runCatching { telephony.networkOperatorName }.getOrNull()
            val sim = runCatching { telephony.simOperatorName }.getOrNull()
            NetworkName.carrier(operator, sim)
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * The SSID of the Wi-Fi the phone is on right now (quotes stripped, `<unknown ssid>` ignored), or null when
     * Location is not permitted / switched off, the phone is not on Wi-Fi, or the platform will not tell.
     */
    fun wifiSsid(context: Context): String? {
        if (!canReadWifiName(context)) return null
        return try {
            val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            var fromCapabilities: String? = null
            if (connectivity != null) {
                val networks = try {
                    connectivity.allNetworks.toList()
                } catch (_: Exception) {
                    emptyList()
                }
                for (network in networks) {
                    val caps = connectivity.getNetworkCapabilities(network) ?: continue
                    if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val ssid = (caps.transportInfo as? WifiInfo)?.ssid
                        val clean = NetworkName.clean(ssid)
                        if (clean.isNotEmpty()) {
                            fromCapabilities = clean
                            break
                        }
                    }
                }
            }
            if (fromCapabilities != null) return fromCapabilities
            val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val legacy = wifi?.connectionInfo?.ssid
            NetworkName.clean(legacy).takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The name to store with a new history record of [kind]: the carrier for Mobile, the SSID for Wi-Fi (only when
     * allowed), and "" for Ethernet / Other.
     */
    fun currentName(context: Context, kind: NetworkKind): String = when (kind) {
        NetworkKind.MOBILE -> carrierName(context)
        NetworkKind.WIFI -> wifiSsid(context).orEmpty()
        else -> ""
    }
}
