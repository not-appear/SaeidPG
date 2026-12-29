package com.v2ray.ang.handler

import android.content.Context
import com.v2ray.ang.AppConfig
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watcherJob: Job? = null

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
            val state = state()
            val snapshot = CleanIpStore.load()
            val decision = CleanIpAutoRotate.decide(state, snapshot.results, nowMillis, trigger)
            if (decision !is CleanIpRotateDecision.Rotate) {
                LogUtil.i(AppConfig.TAG, "CleanIpAutoRotate: hold (${(decision as CleanIpRotateDecision.Hold).reason})")
                return null
            }
            val guid = MmkvManager.getSelectServer() ?: return null
            val outcome = CleanIpApplyStore.applyToProfile(guid, decision.next.ip)
            if (!outcome.ok) return null
            save(decision.newState)
            val time = SimpleDateFormat("HH:mm", Locale.US).format(Date(nowMillis))
            MmkvManager.encodeSettings(
                PREF_STATUS,
                "$time → ${decision.next.ip} (${decision.next.latencyMillis} ms)"
            )
            LogUtil.i(
                AppConfig.TAG,
                "CleanIpAutoRotate: rotated ${if (trigger == CleanIpRotateTrigger.TUNNEL_FAILED) "on fail" else "periodically"} to ${decision.next.ip}"
            )
            return CleanIpRotationOutcome(trigger, decision.next, guid, outcome.selectedChanged)
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: rotation failed", e)
            return null
        } finally {
            rotating = false
        }
    }

    /** Called when the tunnel started: baselines the interval and starts the periodic watcher. */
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
                val latest = state()
                if (!latest.enabled || latest.mode != CleanIpRotateMode.PERIODIC) continue
                val rotated = rotateIfDue(CleanIpRotateTrigger.PERIODIC_TICK) ?: continue
                if (rotated.selectedChanged) {
                    try {
                        LauncherManager.restartService(context.applicationContext)
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: restart after periodic rotation failed", e)
                    }
                }
            }
        }
    }

    fun onTunnelStopped() {
        watcherJob?.cancel()
        watcherJob = null
    }

    /** Called when a tunnel start/reload failed: rotates in `On fail` mode and tries to start again. */
    fun onTunnelFailed(context: Context) {
        scope.launch {
            val rotated = rotateIfDue(CleanIpRotateTrigger.TUNNEL_FAILED) ?: return@launch
            try {
                delay(FAIL_RESTART_DELAY_MILLIS)
                LauncherManager.startService(context.applicationContext)
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "CleanIpAutoRotate: restart after fail rotation failed", e)
            }
        }
    }
}
