package com.v2ray.ang.handler

/** SaeidPG 2.4.9-Spg6: how the optional clean-IP auto-rotation decides to move to the next clean IP. */
enum class CleanIpRotateMode(val key: String) {
    /** Rotate to the next clean IP only when the tunnel disconnects or fails to start — the recommended mode. */
    ON_FAIL("on_fail"),

    /** Rotate to the next clean IP every N minutes while connected. */
    PERIODIC("periodic");

    companion object {
        fun parse(raw: String?): CleanIpRotateMode =
            if (raw?.trim() == PERIODIC.key) PERIODIC else ON_FAIL
    }
}

/** SaeidPG 2.4.9-Spg6: what woke the auto-rotation up. */
enum class CleanIpRotateTrigger {
    TUNNEL_FAILED,
    PERIODIC_TICK,

    /**
     * SaeidPG 2.4.9-Spg8: two consecutive real-data health probes failed while the tunnel still reported
     * Connected — the "Silent Tunnel" (connected, no data) case. Handled like a tunnel failure (only in
     * On fail mode, same cooldown), so a dead-but-connected IP rotates to the next clean IP from cache.
     */
    DATA_PROBE_FAILED,
}

/**
 * SaeidPG 2.4.9-Spg6: persisted auto-rotate settings and cursor. [enabled] is strictly **false** by default —
 * nothing rotates unless the user turns it on.
 */
data class CleanIpAutoRotateState(
    val enabled: Boolean = false,
    val mode: CleanIpRotateMode = CleanIpRotateMode.ON_FAIL,
    val intervalMinutes: Int = CleanIpAutoRotate.DEFAULT_INTERVAL_MINUTES,
    val index: Int = 0,
    val lastRotatedAtMillis: Long = 0L,
    val lastRotatedIp: String? = null,
)

/** SaeidPG 2.4.9-Spg6: the outcome of one auto-rotate decision. */
sealed interface CleanIpRotateDecision {
    /** Move to [next] (list index [nextIndex]) and store [newState]. */
    data class Rotate(
        val next: CleanIpResult,
        val nextIndex: Int,
        val newState: CleanIpAutoRotateState,
    ) : CleanIpRotateDecision

    /** Stay on the current IP; [reason] is a stable token. */
    data class Hold(val reason: String) : CleanIpRotateDecision
}

/**
 * SaeidPG 2.4.9-Spg6: the pure auto-rotate state machine.
 *
 * Rules (all unit-tested in CleanIpAutoRotateTest):
 *  - default OFF: a disabled state always holds ([REASON_DISABLED]);
 *  - safety: at least 2 scanned clean IPs are required ([REASON_NOT_ENOUGH_CLEAN_IPS]), and only successful
 *    probes count;
 *  - `On fail` reacts only to [CleanIpRotateTrigger.TUNNEL_FAILED] and has a short cooldown between rotations so
 *    a failing tunnel cannot spin through the list;
 *  - `Periodic` reacts only to [CleanIpRotateTrigger.PERIODIC_TICK] and only once the configured interval
 *    (15 / 30 / 60 minutes) has passed since the last rotation;
 *  - rotation cycles through the sorted clean list (`index + 1` modulo size), so the next IP is always a
 *    different one from the last rotated-to.
 */
object CleanIpAutoRotate {

    const val MIN_CLEAN_IPS = 2
    val ALLOWED_INTERVALS_MINUTES = listOf(15, 30, 60)
    const val DEFAULT_INTERVAL_MINUTES = 30
    const val FAIL_COOLDOWN_MILLIS = 15_000L

    const val REASON_DISABLED = "DISABLED"
    const val REASON_NOT_ENOUGH_CLEAN_IPS = "NOT_ENOUGH_CLEAN_IPS"
    const val REASON_MODE_MISMATCH = "MODE_MISMATCH"
    const val REASON_NOT_DUE = "NOT_DUE"
    const val REASON_COOLDOWN = "COOLDOWN"

    /** 15 / 30 / 60 minutes are the allowed intervals; anything else falls back to the 30-minute default. */
    fun normalizeInterval(minutes: Int): Int =
        if (minutes in ALLOWED_INTERVALS_MINUTES) minutes else DEFAULT_INTERVAL_MINUTES

    /** The clean results eligible for rotation: successful probes only, deduped and sorted fastest first. */
    fun eligibleCleanIps(results: List<CleanIpResult>): List<CleanIpResult> =
        CleanIpCache.sortedClean(results).filter { it.latencyMillis >= 0L }

    fun intervalMillis(minutes: Int): Long = normalizeInterval(minutes) * 60_000L

    /**
     * Decides whether to rotate now. [nowMillis] is the caller's clock (injected so tests are deterministic).
     */
    fun decide(
        state: CleanIpAutoRotateState,
        results: List<CleanIpResult>,
        nowMillis: Long,
        trigger: CleanIpRotateTrigger,
    ): CleanIpRotateDecision {
        if (!state.enabled) return CleanIpRotateDecision.Hold(REASON_DISABLED)
        val clean = eligibleCleanIps(results)
        if (clean.size < MIN_CLEAN_IPS) return CleanIpRotateDecision.Hold(REASON_NOT_ENOUGH_CLEAN_IPS)

        when (trigger) {
            CleanIpRotateTrigger.TUNNEL_FAILED, CleanIpRotateTrigger.DATA_PROBE_FAILED -> {
                if (state.mode != CleanIpRotateMode.ON_FAIL) {
                    return CleanIpRotateDecision.Hold(REASON_MODE_MISMATCH)
                }
                if (state.lastRotatedAtMillis > 0L &&
                    nowMillis - state.lastRotatedAtMillis < FAIL_COOLDOWN_MILLIS
                ) {
                    return CleanIpRotateDecision.Hold(REASON_COOLDOWN)
                }
            }

            CleanIpRotateTrigger.PERIODIC_TICK -> {
                if (state.mode != CleanIpRotateMode.PERIODIC) {
                    return CleanIpRotateDecision.Hold(REASON_MODE_MISMATCH)
                }
                // A zero last-rotation time means the baseline was not set yet: never rotate before one full interval.
                if (state.lastRotatedAtMillis <= 0L) {
                    return CleanIpRotateDecision.Hold(REASON_NOT_DUE)
                }
                if (nowMillis - state.lastRotatedAtMillis < intervalMillis(state.intervalMinutes)) {
                    return CleanIpRotateDecision.Hold(REASON_NOT_DUE)
                }
            }
        }

        val current = state.index.coerceIn(0, clean.lastIndex)
        val nextIndex = (current + 1) % clean.size
        val next = clean[nextIndex]
        return CleanIpRotateDecision.Rotate(
            next = next,
            nextIndex = nextIndex,
            newState = state.copy(
                index = nextIndex,
                lastRotatedAtMillis = nowMillis,
                lastRotatedIp = next.ip,
            ),
        )
    }
}

/**
 * SaeidPG 2.4.9-Spg8: the Silent-Tunnel detector fed by the real-data health probe: two consecutive
 * failed probes while the tunnel still reports Connected mean "connected, no data" and trigger the
 * auto-rotation. One successful probe resets the streak. Pure, unit-tested.
 */
class SilentTunnelDetector(private val threshold: Int = DEFAULT_THRESHOLD) {

    companion object {
        const val DEFAULT_THRESHOLD = 2
    }

    private var consecutiveFailures = 0

    val failures: Int get() = consecutiveFailures

    /** Records one successful probe; clears the failure streak. */
    fun recordSuccess() {
        consecutiveFailures = 0
    }

    /**
     * Records one failed probe. Returns true once [threshold] consecutive probes failed (the moment
     * to rotate); a rotation or a success resets the streak.
     */
    fun recordFailure(): Boolean {
        consecutiveFailures++
        if (consecutiveFailures >= threshold) {
            consecutiveFailures = 0
            return true
        }
        return false
    }

    fun reset() {
        consecutiveFailures = 0
    }
}
