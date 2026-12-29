package com.v2ray.ang.handler

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** SaeidPG 2.4.9-Spg6: the result of one executed auto-rotation (or null when nothing rotated). */
data class CleanIpRotationOutcome(
    val trigger: CleanIpRotateTrigger,
    val result: CleanIpResult,
    val guid: String,
    val selectedChanged: Boolean,
)

/**
 * SaeidPG 2.4.9-Spg6: runtime of the optional clean-IP auto-rotation, OFF by default.
 *
 * Settings and cursor live in MMKV (see [state]); decisions come from the pure [CleanIpAutoRotate] state
 * machine over the shared [CleanIpStore] cache; applying goes through [CleanIpApplyStore] so the original
 * Cloudflare snapshot is never overwritten permanently.
 *
 * Hooks (called from CoreServiceManager):
 *  - [onTunnelStarted] starts the periodic watcher (only acts when enabled and mode is PERIODIC);
 *  - [onTunnelStopped] stops it;
 *  - [onTunnelFailed] rotates when enabled and mode is ON_FAIL, then tries to start the tunnel again.
 */
object CleanIpAutoRotateRuntime {

    private const val PREF_ENABLED = "pref_clean_ip_auto_rotate_enabled"
    private const val PREF_MODE = "pref_clean_ip_auto_rotate_mode"
    private const val PREF_INTERVAL = "pref_clean_ip_auto_rotate_interval_min"
    private const val PREF_INDEX = "pref_clean_ip_auto_rotate_index"
    private const val PREF_LAST_AT = "pref_clean_ip_auto_rotate_last_at"
    private const val PREF_LAST_IP = "pref_clean_ip_auto_rotate_last_ip"
    private const val PREF_STATUS = "pref_clean_ip_auto_rotate_status"

    private const val PERIODIC_TICK_MILLIS = 60_000L
    private const val FAIL_RESTART_DELAY_MILLIS = 800L
    /** SaeidPG 2.4.9-Spg8: real-data health probe cadence while connected (lightweight 204 check). */
    internal const val PROBE_INTERVAL_MILLIS = 15_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watcherJob: Job? = null
    private var probeJob: Job? = null
    private val silentTunnelDetector = SilentTunnelDetector()
    @Volatile
    private var probeSequence = 0

    @Volatile
    private var rotating = false

    fun state(): CleanIpAutoRotateState = CleanIpAutoRotateState(
        enabled = MmkvManager.decodeSettingsBool(PREF_ENABLED, false),
        mode = CleanIpRotateMode.parse(MmkvManager.decodeSettingsString(PREF_MODE)),
        intervalMinutes = CleanIpAutoRotate.normalizeInterval(
            MmkvManager.decodeSettingsInt(PREF_INTERVAL, CleanIpAutoRotate.DEFAULT_INTERVAL_MINUTES)
        ),
        index = MmkvManager.decodeSettingsInt(PREF_INDEX, 0),
        lastRotatedAtMillis = MmkvManager.decodeSettingsLong(PREF_LAST_AT, 0L),
        lastRotatedIp = MmkvManager.decodeSettingsString(PREF_LAST_IP),
    )

    fun save(state: CleanIpAutoRotateState) {
        MmkvManager.encodeSettings(PREF_ENABLED, state.enabled)
        MmkvManager.encodeSettings(PREF_MODE, state.mode.key)
        MmkvManager.encodeSettings(PREF_INTERVAL, CleanIpAutoRotate.normalizeInterval(state.intervalMinutes))
        MmkvManager.encodeSettings(PREF_INDEX, state.index)
        MmkvManager.encodeSettings(PREF_LAST_AT, state.lastRotatedAtMillis)
        MmkvManager.encodeSettings(PREF_LAST_IP, state.lastRotatedIp ?: "")
    }

    /** Updates only the user's settings (enabled, mode, interval), keeping the cursor and last rotation. */
    fun updateSettings(enabled: Boolean, mode: CleanIpRotateMode, intervalMinutes: Int): CleanIpAutoRotateState {
        val updated = state().copy(
            enabled = enabled,
            mode = mode,
            intervalMinutes = CleanIpAutoRotate.normalizeInterval(intervalMinutes),
        )
        save(updated)
        return updated
    }

    /**
     * SaeidPG 2.4.9-Spg8: the auto-rotate setting of config [guid]: its own per-config switch/mode when set,
     * else the global scanner setting. Default OFF.
     */
    fun effectiveStateFor(guid: String?): CleanIpAutoRotateState {
        val global = state()
        val profile = guid?.let { MmkvManager.decodeServerConfig(it) } ?: return global
        return profile.effectiveAutoRotate(global)
    }

    /**
     * SaeidPG 2.4.9-Spg8: stores the per-config auto-rotate switch/mode/interval on config [guid] (right inside
     * its Cloudflare dialMode editor/dialog). Returns true when the profile was stored.
     */
    fun setProfileAutoRotate(
        guid: String,
        enabled: Boolean,
        mode: CleanIpRotateMode,
        intervalMinutes: Int = CleanIpAutoRotate.DEFAULT_INTERVAL_MINUTES,
    ): Boolean {
        val profile = MmkvManager.decodeServerConfig(guid) ?: return false
        val updated = profile.copy(
            cfAutoRotateEnabled = enabled,
            cfAutoRotateMode = mode.key,
            cfAutoRotateIntervalMin = CleanIpAutoRotate.normalizeInterval(intervalMinutes),
        )
        return runCatching { MmkvManager.encodeServerConfig(guid, updated) }.getOrNull()?.isNotEmpty() == true
    }

    /** The subtle status line shown in the scanner screen after a rotation ("08:12 → 1.2.3.4 (52 ms)"), or null. */
    fun statusText(): String? = MmkvManager.decodeSettingsString(PREF_STATUS)?.takeIf { it.isNotBlank() }

    /**
     * Executes one decision of the state machine against the selected config. Returns null when the state
     * machine holds (disabled, fewer than 2 clean IPs, wrong trigger for the mode, cooldown/interval not due)
     * or when applying fails.
     */
    @Synchronized
    fun rotateIfDue(
        trigger: CleanIpRotateTrigger,
        nowMillis: Long = System.currentTimeMillis(),
    ): CleanIpRotationOutcome? {
        if (rotating) return null
        rotating = true
        try {
            val global = state()
            val guid = MmkvManager.getSelectServer() ?: return null
            // SaeidPG 2.4.9-Spg8: the config's own auto-rotate control (inside its Cloudflare dialMode
            // dialog/editor) wins over the global scanner toggle; both default OFF.
            val profile = MmkvManager.decodeServerConfig(guid)
            val state = profile?.effectiveAutoRotate(global) ?: global
            val snapshot = CleanIpStore.load()
            val decision = CleanIpAutoRotate.decide(state, snapshot.results, nowMillis, trigger)
            if (decision !is CleanIpRotateDecision.Rotate) {
                LogUtil.i(AppConfig.TAG, "CleanIpAutoRotate: hold (${(decision as CleanIpRotateDecision.Hold).reason})")
                return null
            }
            val outcome = CleanIpApplyStore.applyToProfile(guid, decision.next.ip)
            if (!outcome.ok) return null
            // Keep the global switch/mode untouched when the per-config setting enabled this rotation;
            // only the shared cursor/last-rotation move.
            save(
                global.copy(
                    index = decision.newState.index,
                    lastRotatedAtMillis = decision.newState.lastRotatedAtMillis,
                    lastRotatedIp = decision.newState.lastRotatedIp,
                )
            )
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(nowMillis))
            MmkvManager.encodeSettings(
                PREF_STATUS,
                "$time → ${decision.next.ip} (${decision.next.latencyMillis} ms)"
            )
            LogUtil.i(
                AppConfig.TAG,
                "CleanIpAutoRotate: rotated ${if (trigger == CleanIpRotateTrigger.PERIODIC_TICK) "periodically" else "on fail"} to ${decision.next.ip}"
            )
            return CleanIpRotationOutcome(trigger, decision.next, guid, outcome.selectedChanged)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: rotation failed", e)
            return null
        } finally {
            rotating = false
        }
    }

    /** Called when the tunnel started: baselines the interval, starts the periodic watcher and the silent-tunnel probe. */
    fun onTunnelStarted(context: Context) {
        val current = state()
        if (current.enabled && current.mode == CleanIpRotateMode.PERIODIC && current.lastRotatedAtMillis <= 0L) {
            // First rotation happens one full interval after the tunnel started, not at once.
            save(current.copy(lastRotatedAtMillis = System.currentTimeMillis()))
        }
        watcherJob?.cancel()
        watcherJob = scope.launch {
            while (isActive) {
                delay(PERIODIC_TICK_MILLIS)
                val latest = effectiveStateFor(MmkvManager.getSelectServer())
                if (!latest.enabled || latest.mode != CleanIpRotateMode.PERIODIC) continue
                val rotated = rotateIfDue(CleanIpRotateTrigger.PERIODIC_TICK) ?: continue
                if (rotated.selectedChanged) {
                    try {
                        // Fail-closed live reload keeps the VPN tun open (no teardown leak).
                        LauncherManager.reloadInPlace(context.applicationContext)
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: reload after periodic rotation failed", e)
                    }
                }
            }
        }
        startSilentTunnelProbe(context)
        // SaeidPG 2.4.9-Spg8: pick up the live probe-endpoints.json when reachable (through the
        // tunnel); any failure keeps the cached list or the built-in 204 fallback.
        scope.launch { runCatching { ProbeEndpointsStore.refresh() } }
    }

    /**
     * SaeidPG 2.4.9-Spg8: the real-data health probe for Silent Tunnel ("Connected, no data").
     *
     * Every [PROBE_INTERVAL_MILLIS] it sends one lightweight 204 request THROUGH the active local
     * tunnel (the app's loopback SOCKS port — never direct). Two consecutive failures while the tunnel
     * still reports connected trigger the `On fail` rotation to the next clean IP from the cache
     * (respecting the cooldown, the >= 2 clean-IP guard and the reversible Cloudflare snapshot), then
     * reload the core in place. Nothing runs while the effective auto-rotate setting is OFF.
     */
    private fun startSilentTunnelProbe(context: Context) {
        probeJob?.cancel()
        silentTunnelDetector.reset()
        probeJob = scope.launch {
            while (isActive) {
                delay(PROBE_INTERVAL_MILLIS)
                val latest = effectiveStateFor(MmkvManager.getSelectServer())
                if (!latest.enabled) {
                    silentTunnelDetector.reset()
                    continue
                }
                val port = runCatching { SettingsManager.getSocksPort() }.getOrDefault(0)
                if (port <= 0) continue
                val urls = ProbeEndpointsStore.cached()
                val url = ProbeEndpoints.pick(urls, probeSequence++)
                val ok = SilentTunnelProbe.probe(port, url)
                if (ok) {
                    silentTunnelDetector.recordSuccess()
                    continue
                }
                if (!silentTunnelDetector.recordFailure()) continue
                LogUtil.i(AppConfig.TAG, "CleanIpAutoRotate: silent tunnel detected (2 failed 204 probes), rotating")
                val rotated = rotateIfDue(CleanIpRotateTrigger.DATA_PROBE_FAILED) ?: continue
                if (rotated.selectedChanged) {
                    try {
                        LauncherManager.reloadInPlace(context.applicationContext)
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: reload after silent-tunnel rotation failed", e)
                    }
                }
            }
        }
    }

    fun onTunnelStopped() {
        watcherJob?.cancel()
        watcherJob = null
        probeJob?.cancel()
        probeJob = null
        silentTunnelDetector.reset()
    }

    /** Called when a tunnel start/reload failed: rotates in `On fail` mode and tries to start again. */
    fun onTunnelFailed(context: Context) {
        scope.launch {
            val rotated = rotateIfDue(CleanIpRotateTrigger.TUNNEL_FAILED) ?: return@launch
            try {
                delay(FAIL_RESTART_DELAY_MILLIS)
                // Fail-closed live reload keeps the VPN tun open instead of tearing it down.
                LauncherManager.reloadInPlace(context.applicationContext)
                if (!CoreServiceManager.isServiceRunning()) {
                    LauncherManager.startService(context.applicationContext)
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: restart after fail rotation failed", e)
            }
        }
    }
}
