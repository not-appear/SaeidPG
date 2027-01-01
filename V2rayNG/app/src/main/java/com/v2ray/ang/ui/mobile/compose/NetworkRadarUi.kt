package com.v2ray.ang.ui.mobile.compose

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.extension.toast
import com.v2ray.ang.handler.AetherPresets
import com.v2ray.ang.handler.LadderStep
import com.v2ray.ang.handler.NetworkRadarEvaluator
import com.v2ray.ang.handler.RadarBranch
import com.v2ray.ang.handler.RadarProbe
import com.v2ray.ang.handler.RadarResult
import com.v2ray.ang.handler.RadarStatus
import com.v2ray.ang.handler.RadarSummary
import com.v2ray.ang.handler.SuggestedServer
import com.v2ray.ang.handler.SurvivalSnapshot
import com.v2ray.ang.handler.UdpState
import com.v2ray.ang.util.Utils

private val RadarOkColor = Color(0xFF2DD4A0)
private val RadarWarnColor = Color(0xFFF59E0B)

@StringRes
fun ladderStepLabelRes(step: LadderStep): Int = when (step) {
    LadderStep.AETHER_H3_STUN -> R.string.radar_step_aether_h3_stun
    LadderStep.HYSTERIA2 -> R.string.radar_step_hysteria2
    LadderStep.WIREGUARD -> R.string.radar_step_wireguard
    LadderStep.REALITY_TCP -> R.string.radar_step_reality_tcp
    LadderStep.VLESS_REALITY_TCP_DECOY222 -> R.string.radar_step_vless_reality_tcp_decoy222
    LadderStep.WS_GRPC_SNI -> R.string.radar_step_ws_grpc_sni
    LadderStep.PSIPHON_CDN -> R.string.radar_step_psiphon_cdn
    LadderStep.AETHER_H2 -> R.string.radar_step_aether_h2
    LadderStep.DNS_TUNNEL -> R.string.radar_step_dns_tunnel
}

@StringRes
private fun branchLabelRes(branch: RadarBranch): Int = when (branch) {
    RadarBranch.UDP_HEALTHY -> R.string.radar_branch_udp_ok
    RadarBranch.UDP_BLOCKED -> R.string.radar_branch_udp_blocked
    RadarBranch.TCP_HARD -> R.string.radar_branch_tcp_hard
}

@StringRes
private fun probeStatusRes(status: RadarStatus): Int = when (status) {
    RadarStatus.OK -> R.string.radar_status_ok
    RadarStatus.SLOW -> R.string.radar_status_slow
    RadarStatus.BLOCKED -> R.string.radar_status_blocked
}

@StringRes
private fun udpStateRes(state: UdpState): Int = when (state) {
    UdpState.OK -> R.string.radar_status_ok
    UdpState.SLOW -> R.string.radar_status_slow
    UdpState.LIMITED -> R.string.radar_status_limited
    UdpState.BLOCKED -> R.string.radar_status_blocked
}

private fun probeStatusColor(status: RadarStatus): Color = when (status) {
    RadarStatus.OK -> RadarOkColor
    RadarStatus.SLOW -> RadarWarnColor
    RadarStatus.BLOCKED -> Color(0xFFF87171)
}

private fun udpStateColor(state: UdpState): Color = when (state) {
    UdpState.OK -> RadarOkColor
    UdpState.SLOW, UdpState.LIMITED -> RadarWarnColor
    UdpState.BLOCKED -> Color(0xFFF87171)
}

@Composable
private fun probeBrief(probe: RadarProbe): String {
    val status = stringResource(probeStatusRes(probe.status))
    val latency = probe.latencyMs ?: return status
    return "$status · ${stringResource(R.string.radar_latency_ms, latency)}"
}

/**
 * SaeidPG 2.4.9-Spg14: the live network radar card of Diagnostics. One tap runs the three probes in parallel and
 * shows the status, latency, practical summary and the dual-branch protocol ladder; the offline survival pack sits
 * right beside the scan button.
 */
@Composable
fun NetworkRadarCard(
    running: Boolean,
    result: RadarResult?,
    suggestedCount: Int,
    onScan: () -> Unit,
    onShowSuggested: () -> Unit,
    onOpenSurvival: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.radar_title), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.radar_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(onClick = onScan, enabled = !running) {
                    if (running) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                    Text(stringResource(if (running) R.string.radar_scanning else R.string.radar_scan))
                }
                OutlinedButton(onClick = onOpenSurvival) {
                    Text(stringResource(R.string.survival_open))
                }
            }
            if (result != null) {
                val udpStatus = result.udp.state
                RadarSignalRow(
                    label = stringResource(R.string.radar_signal_tcp),
                    statusLabel = stringResource(probeStatusRes(result.tcp443.status)),
                    statusColor = probeStatusColor(result.tcp443.status),
                    latencyMs = result.tcp443.latencyMs
                )
                RadarSignalRow(
                    label = stringResource(R.string.radar_signal_udp),
                    statusLabel = stringResource(udpStateRes(udpStatus)),
                    statusColor = udpStateColor(udpStatus),
                    latencyMs = result.udp.latencyMs,
                    detail = stringResource(
                        R.string.radar_udp_detail,
                        probeBrief(result.udp.dns),
                        probeBrief(result.udp.stun)
                    )
                )
                RadarSignalRow(
                    label = stringResource(R.string.radar_signal_ipv6),
                    statusLabel = stringResource(probeStatusRes(result.ipv6.status)),
                    statusColor = probeStatusColor(result.ipv6.status),
                    latencyMs = result.ipv6.latencyMs
                )
                val (summaryRes, summaryColor) = when (result.summary) {
                    RadarSummary.UDP_OK -> R.string.radar_summary_udp_ok to RadarOkColor
                    RadarSummary.UDP_BLOCKED_OR_LIMITED -> R.string.radar_summary_udp_blocked to RadarWarnColor
                    RadarSummary.TCP_HARD -> R.string.radar_summary_tcp_hard to Color(0xFFF87171)
                }
                Surface(
                    color = summaryColor.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(summaryRes),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = summaryColor,
                        modifier = Modifier.padding(10.dp)
                    )
                }
                Text(
                    text = stringResource(branchLabelRes(result.branch)),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    result.ladder.forEachIndexed { index, step ->
                        Text(
                            text = stringResource(
                                R.string.radar_ladder_step,
                                index + 1,
                                stringResource(ladderStepLabelRes(step))
                            ),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
                if (suggestedCount > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.radar_matching_servers, suggestedCount),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = onShowSuggested) {
                            Text(stringResource(R.string.radar_show_suggested))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarSignalRow(
    label: String,
    statusLabel: String,
    statusColor: Color,
    latencyMs: Int?,
    detail: String? = null,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        // SaeidPG 2.4.9-Spg15: the title and the status share the first line; the DNS/STUN detail gets its own
        // full-width line below instead of being squeezed into the narrow column beside the status (it wrapped
        // into a thin five-line stack on the phone).
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (latencyMs != null) {
                    Text(
                        text = stringResource(R.string.radar_latency_ms, latencyMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor
                )
            }
        }
        if (detail != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/**
 * Lists the current-list configs that fit the recommended branch. Tapping a row only selects that config (the caller
 * writes the selection); nothing connects or disconnects the VPN.
 */
@Composable
fun SuggestedServersDialog(
    servers: List<SuggestedServer>,
    onSelect: (SuggestedServer) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.radar_suggested_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.radar_suggested_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (servers.isEmpty()) {
                    Text(
                        text = stringResource(R.string.radar_suggested_empty),
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    servers.forEach { server ->
                        Text(
                            text = stringResource(R.string.radar_suggested_row, server.remarks, server.protocol),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(server) }
                                .padding(vertical = 10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}

/**
 * SaeidPG 2.4.9-Spg14: the offline survival pack dialog — all three ladder branches, the SNI list, the experimental
 * ports and the two official public Unbar subscription addresses with a copy button. Built from the bundled asset or
 * the last successful online cache, so it opens even when foreign internet and GitHub are down.
 */
@Composable
fun OfflineSurvivalDialog(
    snapshot: SurvivalSnapshot,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    fun copy(text: String) {
        Utils.setClipboard(context, text)
        context.toast(R.string.survival_copied)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.survival_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.survival_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(
                        if (snapshot.emergencyOnline) R.string.survival_source_online
                        else R.string.survival_source_bundled,
                        snapshot.emergency.updatedAt
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = stringResource(
                        if (snapshot.networkOnline) R.string.survival_source_online
                        else R.string.survival_source_bundled,
                        snapshot.network.updatedAt
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Text(
                    text = stringResource(R.string.survival_ladder_all_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                NetworkRadarEvaluator.allBranches.forEach { branch ->
                    Text(
                        text = stringResource(branchLabelRes(branch)),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    NetworkRadarEvaluator.ladder(branch).forEachIndexed { index, step ->
                        Text(
                            text = stringResource(
                                R.string.radar_ladder_step,
                                index + 1,
                                stringResource(ladderStepLabelRes(step))
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.survival_sni_title, snapshot.sni.size),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(onClick = { copy(snapshot.sni.joinToString("\n")) }) {
                        Text(stringResource(R.string.survival_copy))
                    }
                }
                Text(
                    text = snapshot.sni.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall
                )

                Text(
                    text = stringResource(R.string.survival_ports_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = stringResource(R.string.survival_ports_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                snapshot.experimentalPorts.forEach { port ->
                    val note = AetherPresets.EXPERIMENTAL_PORTS.firstOrNull { it.port == port }?.noteRes
                    Text(
                        text = if (note != null) {
                            stringResource(R.string.survival_ports_line, port, stringResource(note))
                        } else {
                            port.toString()
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text(
                    text = stringResource(R.string.survival_unbar_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                // SaeidPG 2.4.9-Spg15: say plainly that these links are Unbar's own JSON, not an Xray subscription —
                // Saeid caught that they do not run in SaeidPG / Xray at all.
                Text(
                    text = stringResource(R.string.survival_unbar_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = RadarWarnColor
                )
                snapshot.unbarSubscriptions.forEach { url ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = url,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { copy(url) }) {
                            Text(stringResource(R.string.survival_copy))
                        }
                    }
                }

                // SaeidPG 2.4.9-Spg15: the short DNS-tunnel section for a full international blackout.
                if (snapshot.dnsTunnels.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.survival_dns_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.survival_dns_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    snapshot.dnsTunnels.forEach { tunnel ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = tunnel.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (tunnel.detail.isNotBlank()) {
                                Text(
                                    text = tunnel.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (tunnel.url.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = tunnel.url,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { copy(tunnel.url) }) {
                                        Text(stringResource(R.string.survival_copy))
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = onRefresh, enabled = !refreshing) {
                    if (refreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp
                        )
                    }
                    Text(
                        stringResource(
                            if (refreshing) R.string.survival_refreshing else R.string.survival_refresh
                        )
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}
