package com.v2ray.ang.ui.mobile

import android.content.Intent
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.extension.toastSuccess
import com.v2ray.ang.handler.AiReachability
import com.v2ray.ang.handler.DiagnosticsManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.NetworkRadar
import com.v2ray.ang.handler.NetworkRadarSuggestions
import com.v2ray.ang.handler.OfflineSurvivalCache
import com.v2ray.ang.handler.ProbeEndpointsStore
import com.v2ray.ang.handler.ProtocolFamily
import com.v2ray.ang.handler.RadarResult
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.handler.SuggestedServer
import com.v2ray.ang.handler.SurvivalSnapshot
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.ui.mobile.compose.NetworkRadarCard
import com.v2ray.ang.ui.mobile.compose.OfflineSurvivalDialog
import com.v2ray.ang.ui.mobile.compose.SuggestedServersDialog
import com.v2ray.ang.ui.mobile.compose.verticalScrollbar
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** SaeidPG: diagnostics screen ported from SaeidN, see [DiagnosticsManager]. */
class DiagnosticsActivity : BaseComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        DiagnosticsScreen(onBackClick = { finish() })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(onBackClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<DiagnosticsManager.Report?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    // SaeidPG 2.4.9-Spg12: the opt-in AI services check — runs only when its own button is tapped, and only through
    // the active tunnel (never direct).
    var aiRunning by remember { mutableStateOf(false) }
    var aiResults by remember { mutableStateOf<List<AiReachability.Result>?>(null) }
    var aiNeedConnection by remember { mutableStateOf(false) }
    var aiJob by remember { mutableStateOf<Job?>(null) }
    // SaeidPG 2.4.9-Spg14: the live network radar (TCP 443 / UDP / IPv6), its dual-branch ladder and suggested servers.
    var radarRunning by remember { mutableStateOf(false) }
    var radarResult by remember { mutableStateOf<RadarResult?>(null) }
    var suggestedServers by remember { mutableStateOf<List<SuggestedServer>>(emptyList()) }
    var showSuggested by remember { mutableStateOf(false) }
    // SaeidPG 2.4.9-Spg14: the offline survival pack dialog (bundled/online-cached presets, never a private link).
    var showSurvival by remember { mutableStateOf(false) }
    var survivalSnapshot by remember { mutableStateOf<SurvivalSnapshot?>(null) }
    var survivalRefreshing by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()

    val reportText = report?.let { buildReportText(it, aiResults) }

    fun runAiCheck() {
        if (aiRunning) {
            aiJob?.cancel()
            aiRunning = false
            return
        }
        val httpPort = SettingsManager.getHttpPort()
        if (!CoreServiceManager.isServiceRunning() || httpPort <= 0) {
            aiNeedConnection = true
            aiResults = null
            return
        }
        aiNeedConnection = false
        aiRunning = true
        aiJob = scope.launch {
            try {
                aiResults = AiReachability.checkAll(
                    proxyPort = httpPort,
                    urls = ProbeEndpointsStore.aiChecks(),
                    username = SettingsManager.getSocksUsername(),
                    password = SettingsManager.getSocksPassword(),
                )
            } finally {
                aiRunning = false
            }
        }
    }

    // SaeidPG 2.4.9-Spg14: one-tap radar scan — three minimal probes in parallel, then the matching servers are read
    // from the local list (selection only; nothing connects or disconnects the VPN).
    fun runNetworkRadar() {
        if (radarRunning) return
        radarRunning = true
        scope.launch {
            try {
                val result = NetworkRadar.probe()
                radarResult = result
                suggestedServers = withContext(Dispatchers.IO) {
                    NetworkRadarSuggestions.forBranch(result.branch)
                }
                // Opportunistic local cache of the public presets; a failure leaves the bundled copy in place.
                launch(Dispatchers.IO) { OfflineSurvivalCache.refresh(context) }
            } finally {
                radarRunning = false
            }
        }
    }

    fun reloadSurvivalSnapshot() {
        survivalSnapshot = OfflineSurvivalCache.snapshot(context)
    }

    fun openSurvival() {
        reloadSurvivalSnapshot()
        showSurvival = true
        // Try to refresh the online copy when the network allows it; the dialog opens at once with the local copy.
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { OfflineSurvivalCache.refresh(context) }.getOrDefault(false)
            }
            if (updated) reloadSurvivalSnapshot()
        }
    }

    fun refreshSurvival() {
        if (survivalRefreshing) return
        survivalRefreshing = true
        scope.launch {
            try {
                val updated = withContext(Dispatchers.IO) {
                    runCatching { OfflineSurvivalCache.refresh(context) }.getOrDefault(false)
                }
                reloadSurvivalSnapshot()
                context.toast(
                    context.getString(
                        if (updated) R.string.survival_refresh_ok else R.string.survival_refresh_failed
                    )
                )
            } finally {
                survivalRefreshing = false
            }
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.diag_title),
                onBackClick = onBackClick,
                isLoading = running
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // SaeidPG 2.4.9-Spg4: the scroll ends clear of the system navigation bar.
                .navigationBarsPadding()
                .padding(16.dp)
                .verticalScrollbar(scrollState)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.diag_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            // SaeidPG 2.4.9-Spg14: the single-tap network radar sits at the top of Diagnostics.
            NetworkRadarCard(
                running = radarRunning,
                result = radarResult,
                suggestedCount = suggestedServers.size,
                onScan = { runNetworkRadar() },
                onShowSuggested = { showSuggested = true },
                onOpenSurvival = { openSurvival() },
            )
            // SaeidPG: the Auto FinalMask Finder is also reachable from here for the selected config (the profile
            // row menu is the other entry point).
            OutlinedButton(
                onClick = {
                    val selectedGuid = MmkvManager.getSelectServer()
                    if (selectedGuid.isNullOrBlank()) {
                        context.toastError(R.string.final_mask_finder_no_selected)
                    } else {
                        context.startActivity(
                            Intent(context, FinalMaskFinderActivity::class.java)
                                .putExtra(FinalMaskFinderActivity.EXTRA_GUID, selectedGuid)
                        )
                    }
                }
            ) {
                Text(stringResource(R.string.menu_final_mask_finder))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        if (running) {
                            job?.cancel()
                            running = false
                        } else {
                            running = true
                            job = scope.launch {
                                try {
                                    report = DiagnosticsManager.run()
                                } finally {
                                    running = false
                                }
                            }
                        }
                    }
                ) {
                    Text(
                        stringResource(
                            if (running) R.string.action_stop_test else R.string.diag_run
                        )
                    )
                }
                OutlinedButton(
                    enabled = reportText != null,
                    onClick = {
                        reportText?.let {
                            Utils.setClipboard(context, it)
                            context.toastSuccess(R.string.diag_copied)
                        }
                    }
                ) {
                    Text(stringResource(R.string.diag_copy_report))
                }
            }
            if (running) {
                Text(
                    text = stringResource(R.string.diag_running),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            report?.let { DiagnosticsSections(it) }
            AiCheckCard(
                running = aiRunning,
                results = aiResults,
                needConnection = aiNeedConnection,
                onRun = { runAiCheck() },
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showSuggested) {
        SuggestedServersDialog(
            servers = suggestedServers,
            onSelect = { server ->
                // Selection only — no connect, no disconnect, no service touch.
                MmkvManager.setSelectServer(server.guid)
                showSuggested = false
                context.toast(context.getString(R.string.radar_suggested_selected, server.remarks))
            },
            onDismiss = { showSuggested = false }
        )
    }
    if (showSurvival) {
        survivalSnapshot?.let { snapshot ->
            OfflineSurvivalDialog(
                snapshot = snapshot,
                refreshing = survivalRefreshing,
                onRefresh = { refreshSurvival() },
                onDismiss = { showSurvival = false }
            )
        }
    }
}

@Composable
private fun verdictText(verdict: DiagnosticsManager.Verdict): String = stringResource(
    when (verdict) {
        DiagnosticsManager.Verdict.OK -> R.string.diag_verdict_ok
        DiagnosticsManager.Verdict.SUSPECT -> R.string.diag_verdict_suspect
        DiagnosticsManager.Verdict.FAIL -> R.string.diag_verdict_fail
        DiagnosticsManager.Verdict.NA -> R.string.diag_verdict_na
    }
)

@Composable
private fun verdictColor(verdict: DiagnosticsManager.Verdict): Color = when (verdict) {
    DiagnosticsManager.Verdict.OK -> Color(0xFF2E7D32)
    DiagnosticsManager.Verdict.SUSPECT -> Color(0xFFEF6C00)
    DiagnosticsManager.Verdict.FAIL -> MaterialTheme.colorScheme.error
    DiagnosticsManager.Verdict.NA -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun SectionCard(
    title: String,
    verdict: DiagnosticsManager.Verdict,
    detail: String,
    explanation: String?
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(
                    verdictText(verdict),
                    style = MaterialTheme.typography.titleMedium,
                    color = verdictColor(verdict)
                )
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium)
            if (explanation != null) {
                Text(
                    explanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun familyLabel(family: ProtocolFamily): String = stringResource(
    when (family) {
        ProtocolFamily.REALITY_TLS -> R.string.diag_family_reality
        ProtocolFamily.TLS -> R.string.diag_family_tls
        ProtocolFamily.PLAIN_TCP -> R.string.diag_family_plain
        ProtocolFamily.UDP -> R.string.diag_family_udp
        ProtocolFamily.OTHER -> R.string.diag_family_other
    }
)

@Composable
private fun reachableText(ok: Boolean): String =
    stringResource(if (ok) R.string.diag_reachable else R.string.diag_unreachable)

@Composable
private fun DiagnosticsSections(report: DiagnosticsManager.Report) {
    SectionCard(
        title = stringResource(R.string.diag_section_dns),
        verdict = report.dns.verdict,
        detail = stringResource(
            R.string.diag_dns_detail,
            reachableText(report.dns.systemOk),
            reachableText(report.dns.dohOk)
        ),
        explanation = stringResource(
            if (report.dns.verdict == DiagnosticsManager.Verdict.SUSPECT) {
                R.string.diag_dns_poisoned
            } else {
                R.string.diag_dns_ok
            }
        )
    )
    SectionCard(
        title = stringResource(R.string.diag_section_sni),
        verdict = report.sni.verdict,
        detail = stringResource(
            R.string.diag_sni_detail,
            reachableText(report.sni.controlOk),
            reachableText(report.sni.filteredOk)
        ),
        explanation = stringResource(
            if (report.sni.verdict == DiagnosticsManager.Verdict.SUSPECT) {
                R.string.diag_sni_blocked
            } else {
                R.string.diag_sni_ok
            }
        )
    )
    val familiesDetail = if (report.families.isEmpty()) {
        stringResource(R.string.diag_protocols_none)
    } else {
        val familyLines = mutableListOf<String>()
        for (result in report.families) {
            familyLines += stringResource(
                R.string.diag_family_result,
                familyLabel(result.family),
                result.reachable,
                result.sampled
            )
        }
        familyLines.joinToString("\n")
    }
    val familiesVerdict = when {
        report.families.isEmpty() -> DiagnosticsManager.Verdict.NA
        report.families.all { it.reachable > 0 } -> DiagnosticsManager.Verdict.OK
        report.families.any { it.reachable > 0 } -> DiagnosticsManager.Verdict.SUSPECT
        else -> DiagnosticsManager.Verdict.FAIL
    }
    SectionCard(
        title = stringResource(R.string.diag_section_protocols),
        verdict = familiesVerdict,
        detail = familiesDetail,
        explanation = null
    )
    SectionCard(
        title = stringResource(R.string.diag_section_early_drop),
        verdict = report.earlyDrop.verdict,
        detail = stringResource(
            R.string.diag_early_detail,
            reachableText(report.earlyDrop.completed)
        ),
        explanation = stringResource(
            if (report.earlyDrop.completed) R.string.diag_early_ok
            else R.string.diag_early_suspect
        )
    )
    SectionCard(
        title = stringResource(R.string.diag_section_vpn),
        verdict = report.vpn.verdict,
        detail = stringResource(
            R.string.diag_vpn_detail,
            reachableText(report.vpn.proxyFetchOk),
            report.vpn.exitIp ?: stringResource(R.string.diag_unknown)
        ),
        explanation = stringResource(
            if (report.vpn.proxyFetchOk) R.string.diag_vpn_ok else R.string.diag_vpn_fail
        )
    )
    // SaeidPG upgrade A: Silent Tunnel — TCP/TLS reachable but no payload through the tunnel.
    val silent = report.silentTunnel
    SectionCard(
        title = stringResource(R.string.diag_section_silent),
        verdict = silent.verdict,
        detail = stringResource(
            R.string.diag_silent_detail,
            reachableText(silent.tcpReachable),
            reachableText(silent.tlsReachable),
            reachableText(silent.proxyFetchOk)
        ),
        explanation = stringResource(
            when (silent.verdict) {
                DiagnosticsManager.Verdict.OK -> R.string.diag_silent_ok
                DiagnosticsManager.Verdict.SUSPECT -> R.string.diag_silent_suspect
                else -> R.string.diag_silent_fail
            }
        )
    )
    // SaeidPG upgrade B: IPv4 / IPv6 / DNS leak check while connected.
    val leak = report.leak
    SectionCard(
        title = stringResource(R.string.diag_section_leak),
        verdict = leak.verdict,
        detail = if (!leak.connected) {
            stringResource(R.string.diag_leak_not_connected)
        } else {
            stringResource(
                R.string.diag_leak_detail,
                leak.tunnelIpv4 ?: stringResource(R.string.diag_unknown),
                leak.tunnelIpv6 ?: stringResource(R.string.diag_unknown),
                reachableText(leak.tunnelDohOk)
            )
        },
        explanation = if (leak.connected) leakExplanation(leak) else null
    )
}

/** One AI check result as a line of the card and of the copied report. */
@Composable
private fun aiResultLine(result: AiReachability.Result): String = when (result.status) {
    AiReachability.Status.REACHABLE -> stringResource(R.string.diag_ai_line_reachable, result.service, result.httpCode ?: 0)
    AiReachability.Status.BLOCKED -> stringResource(R.string.diag_ai_line_blocked, result.service, result.httpCode ?: 0)
    AiReachability.Status.ERROR -> stringResource(R.string.diag_ai_line_error, result.service)
}

/**
 * SaeidPG 2.4.9-Spg12: the opt-in AI services card of Diagnostics — ChatGPT / Claude / Gemini, probed only through the
 * active tunnel when its button is tapped. The card says so plainly, and without a running tunnel it runs nothing.
 */
@Composable
private fun AiCheckCard(
    running: Boolean,
    results: List<AiReachability.Result>?,
    needConnection: Boolean,
    onRun: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(stringResource(R.string.diag_ai_section_title), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.diag_ai_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (needConnection) {
                Text(
                    text = stringResource(R.string.diag_ai_need_connection),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRun) {
                    if (running) ProgressMarkInRow()
                    Text(stringResource(if (running) R.string.diag_ai_checking else R.string.diag_ai_check))
                }
            }
            results?.forEach { result ->
                Text(
                    text = aiResultLine(result),
                    style = MaterialTheme.typography.bodyMedium,
                    color = when (result.status) {
                        AiReachability.Status.REACHABLE -> Color(0xFF2DD4A0)
                        AiReachability.Status.BLOCKED -> Color(0xFFF59E0B)
                        AiReachability.Status.ERROR -> MaterialTheme.colorScheme.error
                    }
                )
            }
            if (!results.isNullOrEmpty()) {
                Text(
                    text = stringResource(
                        if (AiReachability.allReachable(results)) R.string.diag_ai_verdict_ok
                        else R.string.diag_ai_verdict_mixed
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ProgressMarkInRow() {
    androidx.compose.material3.CircularProgressIndicator(
        modifier = Modifier
            .padding(end = 8.dp)
            .size(18.dp),
        strokeWidth = 2.dp
    )
}

@Composable
private fun leakExplanation(leak: DiagnosticsManager.LeakResult): String {
    val lines = mutableListOf<String>()
    lines += when (leak.ipv4Leak) {
        true -> stringResource(R.string.diag_leak_ipv4_leak)
        false -> stringResource(R.string.diag_leak_ipv4_ok)
        null -> stringResource(R.string.diag_leak_unknown)
    }
    lines += when (leak.ipv6Leak) {
        true -> stringResource(R.string.diag_leak_ipv6_leak)
        false -> stringResource(R.string.diag_leak_ipv6_ok)
        null -> stringResource(R.string.diag_leak_unknown)
    }
    lines += when {
        leak.directDnsEscape -> stringResource(R.string.diag_leak_dns_leak)
        leak.tunnelDohOk -> stringResource(R.string.diag_leak_dns_ok)
        else -> stringResource(R.string.diag_leak_dns_unknown)
    }
    return lines.joinToString("\n")
}

/** Plain-text report for the clipboard; verdicts and counts only, no addresses. */
@Composable
private fun buildReportText(report: DiagnosticsManager.Report, ai: List<AiReachability.Result>? = null): String {
    val lines = mutableListOf<String>()
    lines += stringResource(R.string.diag_title)
    lines += "${stringResource(R.string.diag_section_dns)}: ${verdictText(report.dns.verdict)} " +
        "(${stringResource(R.string.diag_dns_detail, reachableText(report.dns.systemOk), reachableText(report.dns.dohOk))})"
    lines += "${stringResource(R.string.diag_section_sni)}: ${verdictText(report.sni.verdict)} " +
        "(${stringResource(R.string.diag_sni_detail, reachableText(report.sni.controlOk), reachableText(report.sni.filteredOk))})"
    lines += "${stringResource(R.string.diag_section_protocols)}:"
    for (result in report.families) {
        lines += "  " + stringResource(
            R.string.diag_family_result,
            familyLabel(result.family),
            result.reachable,
            result.sampled
        )
    }
    lines += "${stringResource(R.string.diag_section_early_drop)}: ${verdictText(report.earlyDrop.verdict)}"
    // SaeidPG: the copied report never carries the exit IP; the placeholder keeps the line readable.
    lines += "${stringResource(R.string.diag_section_vpn)}: ${verdictText(report.vpn.verdict)} " +
        "(${stringResource(R.string.diag_vpn_detail, reachableText(report.vpn.proxyFetchOk), stringResource(R.string.diag_leak_hidden))})"
    val silent = report.silentTunnel
    lines += "${stringResource(R.string.diag_section_silent)}: ${verdictText(silent.verdict)} " +
        "(${stringResource(R.string.diag_silent_detail, reachableText(silent.tcpReachable), reachableText(silent.tlsReachable), reachableText(silent.proxyFetchOk))})"
    val leak = report.leak
    lines += "${stringResource(R.string.diag_section_leak)}: ${verdictText(leak.verdict)} " +
        "(${stringResource(R.string.diag_leak_detail, stringResource(R.string.diag_leak_hidden), stringResource(R.string.diag_leak_hidden), reachableText(leak.tunnelDohOk))})"
    if (leak.connected) {
        lines += "  " + leakExplanation(leak).replace("\n", " | ")
    }
    if (!ai.isNullOrEmpty()) {
        lines += "${stringResource(R.string.diag_ai_section_title)}:"
        ai.forEach { result -> lines += "  " + aiResultLine(result) }
    }
    // SaeidPG: belt and braces — hide any IP address that could have slipped in.
    return DiagnosticsManager.redactIps(lines.joinToString("\n"))
}
