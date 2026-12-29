package com.v2ray.ang.handler

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.provider.Settings

/**
 * SaeidPG 2.4.9-Spg8: Android's Always-on VPN / Lockdown state, as far as Android lets an app read it.
 *
 * Android has no public API for an app to query its Always-on VPN / Lockdown setting: the system keys
 * `always_on_vpn_app` and `always_on_vpn_lockdown` in [Settings.Secure] are readable on many builds
 * without a permission, but on some builds or managed profiles reading them fails. The status is
 * therefore reported honestly as one of four states, and [UNCONFIRMED] is shown explicitly when Android
 * cannot tell us — the app never pretends Lockdown is on when it could not be read.
 */
enum class LockdownState {
    /** Always-on VPN for this app WITH Lockdown: kernel drops all packets if the VPN is down (true 0 ms). */
    ON,

    /** Always-on VPN for this app, but Lockdown is off: a VPN gap could let packets out. */
    ALWAYS_ON_WITHOUT_LOCKDOWN,

    /** Always-on VPN is not set for this app (or set for another app). */
    OFF,

    /** Android did not let us read the setting; the user should check VPN settings by hand. */
    UNCONFIRMED;

    val isLockdownOn: Boolean get() = this == ON
}

object VpnLockdownStatus {

    const val KEY_ALWAYS_ON_APP = "always_on_vpn_app"
    const val KEY_LOCKDOWN = "always_on_vpn_lockdown"

    /**
     * Pure evaluation of what Android exposes: [alwaysOnApp] is the package Android reports for
     * Always-on VPN (null = unreadable/not set), [lockdown] the Lockdown flag (null = unreadable),
     * [selfPackage] our applicationId.
     */
    fun evaluate(alwaysOnApp: String?, lockdown: Boolean?, selfPackage: String): LockdownState {
        if (alwaysOnApp == null && lockdown == null) return LockdownState.UNCONFIRMED
        if (alwaysOnApp.isNullOrBlank()) {
            return if (lockdown == true) LockdownState.UNCONFIRMED else LockdownState.OFF
        }
        if (alwaysOnApp != selfPackage) return LockdownState.OFF
        return if (lockdown == true) LockdownState.ON else LockdownState.ALWAYS_ON_WITHOUT_LOCKDOWN
    }

    /** Reads the state from [Settings.Secure]; any refusal or missing value becomes [LockdownState.UNCONFIRMED]. */
    fun read(context: Context, selfPackage: String = context.packageName): LockdownState {
        return try {
            val resolver = context.contentResolver
            val alwaysOnApp = Settings.Secure.getString(resolver, KEY_ALWAYS_ON_APP)
            val lockdownRaw = Settings.Secure.getInt(resolver, KEY_LOCKDOWN, -1)
            val lockdown = when (lockdownRaw) {
                1 -> true
                0 -> false
                else -> null
            }
            evaluate(alwaysOnApp, lockdown, selfPackage)
        } catch (e: Exception) {
            LockdownState.UNCONFIRMED
        }
    }

    /** The intent that opens Android's VPN settings (Always-on VPN / Lockdown switches). */
    fun vpnSettingsIntent(): Intent = Intent(Settings.ACTION_VPN_SETTINGS)

    /** The one-tap intent the Zero-Leak card's button opens; the system VPN settings screen. */
    fun settingsIntentOrNull(): Intent? = runCatching { vpnSettingsIntent() }.getOrNull()

    /** Whether a per-app TUN rebuild while connected deserves the gentle zero-leak warning. */
    fun needsPerAppRebuildWarning(connected: Boolean, state: LockdownState): Boolean =
        connected && !state.isLockdownOn

    /** A stable, testable status token for logs/tests. */
    fun token(state: LockdownState): String = when (state) {
        LockdownState.ON -> "LOCKDOWN_ON"
        LockdownState.ALWAYS_ON_WITHOUT_LOCKDOWN -> "ALWAYS_ON_NO_LOCKDOWN"
        LockdownState.OFF -> "LOCKDOWN_OFF"
        LockdownState.UNCONFIRMED -> "LOCKDOWN_UNCONFIRMED"
    }
}

/**
 * SaeidPG 2.4.9-Spg8: what the fail-closed routing reload does, as pure, testable decisions.
 *
 *  - Own List / routing / config changes while the VPN is up: IN_PLACE_TUN_KEPT — the existing
 *    VpnService tun fd stays open and only the Xray core is stopped and restarted on that same fd.
 *    While the core restarts, the open tun still holds the default route: packets have nowhere else
 *    to go and are dropped, so nothing can bypass (fail-closed). No 0 ms guarantee is claimed while
 *    the core is absent — packets are held, not forwarded.
 *  - Per-App Proxy changes while the VPN is up: ATOMIC_ESTABLISH_SWAP — the new VpnService interface
 *    is established() while the old interface is still open, the core restarts on the new fd, and
 *    only then is the old fd closed. The smallest possible window is between establish() and the
 *    new core reading; enabling Android Always-on VPN + Lockdown closes that window in the kernel.
 */
enum class ReloadChangeKind { OWN_LIST_ROUTING, CONFIG_RELOAD, AUTO_ROTATE, PER_APP_PROXY }

enum class ReloadStrategy { IN_PLACE_TUN_KEPT, ATOMIC_ESTABLISH_SWAP }

object ZeroLeakReload {

    fun strategyFor(kind: ReloadChangeKind): ReloadStrategy = when (kind) {
        ReloadChangeKind.PER_APP_PROXY -> ReloadStrategy.ATOMIC_ESTABLISH_SWAP
        ReloadChangeKind.OWN_LIST_ROUTING,
        ReloadChangeKind.CONFIG_RELOAD,
        ReloadChangeKind.AUTO_ROTATE -> ReloadStrategy.IN_PLACE_TUN_KEPT
    }

    /** Whether the change needs a live reload at all while the service is running. */
    fun requiresLiveReload(kind: ReloadChangeKind, vpnConnected: Boolean): Boolean = vpnConnected || kind == ReloadChangeKind.PER_APP_PROXY

    /**
     * Fail-closed invariant for the reload sequence: the old interface is closed only after the new
     * interface is established AND the core has been restarted on it. Always true; call sites assert it.
     */
    fun mayCloseOldInterface(newInterfaceReady: Boolean, coreRestartedOnNewInterface: Boolean): Boolean =
        newInterfaceReady && coreRestartedOnNewInterface

    /**
     * Result of one in-place reload step for the caller's bookkeeping: the tun fd is never closed by
     * the in-place path (it is owned by VpnService and reused), so a route reload cannot open a leak.
     */
    fun closesTunFd(strategy: ReloadStrategy): Boolean = strategy == ReloadStrategy.ATOMIC_ESTABLISH_SWAP
}
