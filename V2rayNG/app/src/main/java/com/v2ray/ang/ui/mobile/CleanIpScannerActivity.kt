package com.v2ray.ang.ui.mobile

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastSuccess
import com.v2ray.ang.handler.CleanIpApplyStore
import com.v2ray.ang.handler.CleanIpAutoRotate
import com.v2ray.ang.handler.CleanIpAutoRotateRuntime
import com.v2ray.ang.handler.CleanIpAutoRotateState
import com.v2ray.ang.handler.CleanIpCache
import com.v2ray.ang.handler.CleanIpCandidates
import com.v2ray.ang.handler.CleanIpResult
import com.v2ray.ang.handler.CleanIpRotateMode
import com.v2ray.ang.handler.CleanIpScanOptions
import com.v2ray.ang.handler.CleanIpScanSnapshot
import com.v2ray.ang.handler.CleanIpScannerContract
import com.v2ray.ang.handler.CleanIpScannerEngine
import com.v2ray.ang.handler.CleanIpStore
import com.v2ray.ang.handler.CloudflareDialModePreset
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NetworkPresetsCodec
import com.v2ray.ang.handler.NetworkPresetsStore
import com.v2ray.ang.handler.TlsHandshakeProbe
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.ui.mobile.compose.SettingsSwitchItem
import com.v2ray.ang.ui.mobile.compose.verticalScrollbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * SaeidPG 2.4.9-Spg6: the shared clean-IP scanner screen.
 *
 * Launched from the main drawer / overflow menu (apply to the selected config or its whole subscription),
 * or from the Cloudflare dialMode IPv4 / IPv6 fields in the editors and dialogs in pick mode (the tapped IP
 * comes back to fill the field). Results live in the shared [CleanIpStore] cache; the optional auto-rotate
 * (default OFF) is configured at the bottom of the screen.
 */
class CleanIpScannerActivity : BaseComponentActivity() {

    companion object {
        // SaeidPG 2.4.9-Spg7: single source of truth for the launch extras (see CleanIpScannerContract).
        const val EXTRA_PICK_MODE = CleanIpScannerContract.EXTRA_PICK_MODE
        const val EXTRA_TARGET_GUID = CleanIpScannerContract.EXTRA_TARGET_GUID
        const val EXTRA_SUBSCRIPTION_ID = CleanIpScannerContract.EXTRA_SUBSCRIPTION_ID
        const val EXTRA_PICKED_IP = CleanIpScannerContract.EXTRA_PICKED_IP
    }

    // SaeidPG 2.4.9-Spg7: extras are normalized so blank or missing values never reach the screen raw.
    private val launchRequest by lazy {
        CleanIpScannerContract.normalizeRequest(
            pickMode = intent?.getBooleanExtra(EXTRA_PICK_MODE, false) ?: false,
            targetGuid = intent?.getStringExtra(EXTRA_TARGET_GUID),
            targetSubId = intent?.getStringExtra(EXTRA_SUBSCRIPTION_ID),
        )
    }
    private val pickMode: Boolean get() = launchRequest.pickMode
    private val targetGuid: String? get() = launchRequest.targetGuid
    private val targetSubId: String? get() = launchRequest.targetSubId

    @Composable
    override fun ScreenContent() {
        CleanIpScannerScreen(
            pickMode = pickMode,
            targetGuid = targetGuid,
            targetSubId = targetSubId,
            onPicked = { ip ->
                val normalized = CleanIpScannerContract.normalizePickedIp(ip) ?: return@CleanIpScannerScreen
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_PICKED_IP, normalized))
                finish()
            },
            onBackClick = { finish() },
        )
    }
}

private const val PER_CIDR_CANDIDATES = 4
private const val MAX_CANDIDATES = 120

internal sealed interface CleanIpApplyOption {
    data class Profile(val guid: String, val label: String, val eligible: Boolean) : CleanIpApplyOption
    data class Subscription(val subscriptionId: String, val label: String) : CleanIpApplyOption
}

/**
 * SaeidPG 2.4.9-Spg7: pure apply-target builder with injected lookups, so a missing selected config,
 * a deleted target config or a null subscription never throws (and is unit-tested directly).
 */
internal fun buildCleanIpApplyOptions(
    targetGuid: String?,
    targetSubId: String?,
    selectedGuid: () -> String? = { null },
    profileFor: (String) -> ProfileItem? = { null },
    subscriptionLabelFor: (String) -> String? = { null },
): List<CleanIpApplyOption> {
    val out = mutableListOf<CleanIpApplyOption>()
    fun addProfile(guid: String?) {
        val profile = guid?.let { runCatching { profileFor(it) }.getOrNull() } ?: return
        out.add(CleanIpApplyOption.Profile(guid, profile.remarks, CloudflareDialModePreset.isEligible(profile)))
    }
    fun addSubscription(subscriptionId: String?) {
        val id = subscriptionId?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val label = runCatching { subscriptionLabelFor(id) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        if (out.none { it is CleanIpApplyOption.Subscription && it.subscriptionId == id }) {
            out.add(CleanIpApplyOption.Subscription(id, label))
        }
    }
    when {
        targetGuid != null -> {
            addProfile(targetGuid)
            runCatching { profileFor(targetGuid) }.getOrNull()?.let { addSubscription(CleanIpApplyStore.subscriptionIdOf(it)) }
        }

        targetSubId != null -> addSubscription(targetSubId)

        else -> {
            val selected = runCatching { selectedGuid() }.getOrNull()
            addProfile(selected)
            selected?.let { runCatching { profileFor(it) }.getOrNull() }?.let { profile ->
                addSubscription(CleanIpApplyStore.subscriptionIdOf(profile))
            }
        }
    }
    return out
}

/** Whether the scanner may start a scan now (not already running and at least one candidate). */
internal fun canStartCleanIpScan(running: Boolean, candidateCount: Int): Boolean =
    !running && candidateCount > 0

@Composable
fun CleanIpScannerScreen(
    pickMode: Boolean,
    targetGuid: String?,
    targetSubId: String?,
    onPicked: (String) -> Unit,
    onBackClick: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    // SaeidPG 2.4.9-Spg7: an unreadable presets cache or storage falls back offline instead of crashing.
    val presets = remember {
        runCatching { NetworkPresetsStore.cached() }.getOrElse { NetworkPresetsCodec.FALLBACK }
    }

    var snapshot by remember {
        mutableStateOf(runCatching { CleanIpStore.load() }.getOrElse { CleanIpScanSnapshot() })
    }
    var running by remember { mutableStateOf(false) }
    var done by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var job by remember { mutableStateOf<Job?>(null) }
    var applyTarget by remember { mutableStateOf<CleanIpResult?>(null) }
    var rotateState by remember {
        mutableStateOf(
            runCatching { CleanIpAutoRotateRuntime.state() }.getOrElse { CleanIpAutoRotateState() }
        )
    }
    var statusText by remember {
        mutableStateOf(runCatching { CleanIpAutoRotateRuntime.statusText() }.getOrNull())
    }
    val scrollState = rememberScrollState()

    val results = snapshot.cleanResults
    val statusLabel = statusText

    fun startScan() {
        if (running) return
        val candidates = CleanIpCandidates.build(
            ipv4Cidrs = presets.cloudflareIpv4Cidrs,
            ipv6Cidrs = presets.cloudflareIpv6Cidrs,
            perCidr = PER_CIDR_CANDIDATES,
            maxTotal = MAX_CANDIDATES,
            seed = System.currentTimeMillis(),
        )
        if (!canStartCleanIpScan(running, candidates.size)) return
        val collected = Collections.synchronizedList(mutableListOf<CleanIpResult>())
        done = 0
        total = candidates.size
        running = true
        val engine = CleanIpScannerEngine(TlsHandshakeProbe())
        val options = CleanIpScanOptions(sni = presets.aetherSni.firstOrNull() ?: CleanIpScanOptions.DEFAULT_SNI)
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    engine.scan(
                        candidates = candidates,
                        options = options,
                        onProgress = { d, t ->
                            mainHandler.post {
                                done = d
                                total = t
                            }
                        },
                        onResult = { result -> collected.add(result) },
                    )
                }
            } catch (e: Exception) {
                if (e !is kotlinx.coroutines.CancellationException) {
                    LogUtil.w(AppConfig.TAG, "CleanIpScanner: scan stopped with error: ${e.message}")
                }
            } finally {
                val now = System.currentTimeMillis()
                val merged = withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { CleanIpStore.addResults(collected.toList(), now) }
                        .getOrElse { snapshot }
                }
                snapshot = merged
                running = false
            }
        }
    }

    fun stopScan() {
        job?.cancel()
        job = null
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.clean_ip_scanner_title),
                onBackClick = onBackClick,
                isLoading = running,
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // SaeidPG 2.4.9-Spg17: the scroll viewport itself ends above the system navigation bar, so no row
                // ever slides under the 3-button or gesture bar while scrolling.
                .navigationBarsPadding()
                .verticalScroll(scrollState)
                .verticalScrollbar(scrollState)
                .padding(bottom = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(
                        if (pickMode) R.string.clean_ip_pick_hint else R.string.clean_ip_scan_idle
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { if (running) stopScan() else startScan() }) {
                    Icon(
                        painter = painterResource(
                            if (running) R.drawable.ic_stop_24dp else R.drawable.ic_clean_ip_24dp
                        ),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(
                            if (running) R.string.clean_ip_scan_stop else R.string.clean_ip_scan_start
                        )
                    )
                }
                if (running) {
                    LinearProgressIndicator(
                        progress = { if (total > 0) done.toFloat() / total.toFloat() else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.clean_ip_scanning, done, total),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- Results table: IP, latency ms, family v4/v6, timestamp, fastest first ----
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = if (snapshot.scannedAtMillis > 0L) {
                        stringResource(R.string.clean_ip_results_cached, CleanIpCache.formatScannedAt(snapshot.scannedAtMillis))
                    } else {
                        stringResource(R.string.clean_ip_results_title)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.clean_ip_col_ip),
                        Modifier.weight(1.5f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.clean_ip_col_latency),
                        Modifier.weight(0.9f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.clean_ip_col_family),
                        Modifier.weight(0.55f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        stringResource(R.string.clean_ip_col_time),
                        Modifier.weight(0.85f),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    )
                }
                if (results.isEmpty()) {
                    Text(
                        text = stringResource(R.string.clean_ip_results_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                } else {
                    results.forEach { result ->
                        CleanIpResultRow(
                            result = result,
                            onClick = {
                                if (pickMode) onPicked(result.ip) else applyTarget = result
                            },
                        )
                    }
                }
            }

            // ---- Optional reversible Auto-Rotate Clean IP (strictly default OFF) ----
            if (!pickMode) {
                val cleanCount = results.size
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SettingsSwitchItem(
                        title = stringResource(R.string.clean_ip_auto_rotate_title),
                        summary = stringResource(R.string.clean_ip_auto_rotate_summary),
                        checked = rotateState.enabled,
                        onCheckedChange = { checked ->
                            rotateState = CleanIpAutoRotateRuntime.updateSettings(
                                enabled = checked,
                                mode = rotateState.mode,
                                intervalMinutes = rotateState.intervalMinutes,
                            )
                        },
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    if (rotateState.enabled) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CleanIpRotateModeRow(
                                title = stringResource(R.string.clean_ip_rotate_mode_on_fail),
                                summary = stringResource(R.string.clean_ip_rotate_mode_on_fail_summary),
                                selected = rotateState.mode == CleanIpRotateMode.ON_FAIL,
                                onClick = {
                                    rotateState = CleanIpAutoRotateRuntime.updateSettings(
                                        enabled = true,
                                        mode = CleanIpRotateMode.ON_FAIL,
                                        intervalMinutes = rotateState.intervalMinutes,
                                    )
                                },
                            )
                            CleanIpRotateModeRow(
                                title = stringResource(R.string.clean_ip_rotate_mode_periodic),
                                summary = stringResource(R.string.clean_ip_rotate_mode_periodic_summary),
                                selected = rotateState.mode == CleanIpRotateMode.PERIODIC,
                                onClick = {
                                    rotateState = CleanIpAutoRotateRuntime.updateSettings(
                                        enabled = true,
                                        mode = CleanIpRotateMode.PERIODIC,
                                        intervalMinutes = rotateState.intervalMinutes,
                                    )
                                },
                            )
                            if (rotateState.mode == CleanIpRotateMode.PERIODIC) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(start = 44.dp),
                                ) {
                                    CleanIpAutoRotate.ALLOWED_INTERVALS_MINUTES.forEach { minutes ->
                                        CleanIpIntervalChip(
                                            label = stringResource(R.string.clean_ip_rotate_interval, minutes),
                                            selected = rotateState.intervalMinutes == minutes,
                                            onClick = {
                                                rotateState = CleanIpAutoRotateRuntime.updateSettings(
                                                    enabled = true,
                                                    mode = rotateState.mode,
                                                    intervalMinutes = minutes,
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                            if (cleanCount < CleanIpAutoRotate.MIN_CLEAN_IPS) {
                                Text(
                                    text = stringResource(R.string.clean_ip_rotate_needs_two),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                    if (statusLabel != null) {
                        Text(
                            text = stringResource(R.string.clean_ip_rotate_status, statusLabel),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }
    }

    // ---- 1-click Apply dialog (not in pick mode) ----
    val target = applyTarget
    if (target != null) {
        val options = remember(target, targetGuid, targetSubId) {
            buildCleanIpApplyOptions(
                targetGuid = targetGuid,
                targetSubId = targetSubId,
                selectedGuid = { runCatching { MmkvManager.getSelectServer() }.getOrNull() },
                profileFor = { guid -> runCatching { MmkvManager.decodeServerConfig(guid) }.getOrNull() },
                subscriptionLabelFor = { id ->
                    runCatching { CleanIpApplyStore.subscriptionLabel(id) }.getOrNull()
                },
            )
        }
        AlertDialog(
            onDismissRequest = { applyTarget = null },
            title = { Text(stringResource(R.string.clean_ip_apply_title, target.ip)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${target.latencyMillis} ms · ${target.family.label} · ${CleanIpCache.formatTime(target.timestampMillis)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (options.isEmpty()) {
                        Text(
                            text = stringResource(R.string.clean_ip_apply_no_target),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        options.forEach { option ->
                            val enabled = option !is CleanIpApplyOption.Profile || option.eligible
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .clickable(enabled = enabled) {
                                        applyTarget = null
                                        scope.launch {
                                            val (message, success) = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    when (option) {
                                                        is CleanIpApplyOption.Profile -> {
                                                            val outcome = CleanIpApplyStore.applyToProfile(option.guid, target.ip)
                                                            val text = when {
                                                                outcome.ok -> context.getString(
                                                                    R.string.clean_ip_applied_profile,
                                                                    target.ip,
                                                                    outcome.remarks.ifBlank { option.label },
                                                                )

                                                                outcome.skippedIneligible ->
                                                                    context.getString(R.string.clean_ip_apply_ineligible)

                                                                else -> context.getString(R.string.clean_ip_apply_failed)
                                                            }
                                                            text to outcome.ok
                                                        }

                                                        is CleanIpApplyOption.Subscription -> {
                                                            val outcome = CleanIpApplyStore.applyToSubscription(option.subscriptionId, target.ip)
                                                            val text = if (outcome.ok) {
                                                                context.getString(R.string.clean_ip_applied_subscription, outcome.applied, outcome.skipped)
                                                            } else {
                                                                context.getString(R.string.clean_ip_apply_failed)
                                                            }
                                                            text to outcome.ok
                                                        }
                                                    }
                                                }.getOrElse {
                                                    context.getString(R.string.clean_ip_apply_failed) to false
                                                }
                                            }
                                            if (success) context.toastSuccess(message) else context.toast(message)
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = when (option) {
                                        is CleanIpApplyOption.Profile ->
                                            stringResource(
                                                if (targetGuid != null) R.string.clean_ip_apply_to_config
                                                else R.string.clean_ip_apply_to_selected,
                                                option.label,
                                            )

                                        is CleanIpApplyOption.Subscription ->
                                            stringResource(R.string.clean_ip_apply_to_subscription, option.label)
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (enabled) MaterialTheme.colorScheme.onSurface
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { applyTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }
}

@Composable
private fun CleanIpResultRow(result: CleanIpResult, onClick: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = result.ip,
            modifier = Modifier.weight(1.5f),
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
        Text(
            text = "${result.latencyMillis} ms",
            modifier = Modifier.weight(0.9f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .weight(0.55f),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                text = result.family.label,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = CleanIpCache.formatTime(result.timestampMillis),
            modifier = Modifier.weight(0.85f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
        )
    }
}

@Composable
private fun CleanIpRotateModeRow(
    title: String,
    summary: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected) colors.secondary.copy(alpha = 0.10f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) colors.secondary.copy(alpha = 0.55f) else colors.outlineVariant.copy(alpha = 0.75f),
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = colors.onSurface,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CleanIpIntervalChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(999.dp)
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) colors.secondary.copy(alpha = 0.16f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = if (selected) colors.secondary.copy(alpha = 0.6f) else colors.outlineVariant.copy(alpha = 0.75f),
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onSurface else colors.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
