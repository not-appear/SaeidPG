package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.NetworkPresetKind
import com.v2ray.ang.handler.NetworkPresetsStore
import kotlinx.coroutines.launch

/**
 * SaeidPG 2.4.9-Spg6: the sleek `↻` Refresh / Pick button shown beside the Aether editor's SNI field and the
 * Cloudflare dialMode Mode 1 decoy-domain field.
 *
 * Tapping it opens a crisp picker sheet of the shared live domains (`presets/network-presets.json`) with a
 * 1-click apply, and fetches the live list in the background (keeping the cached or offline default list on
 * screen meanwhile; a failed fetch leaves the current list untouched and says so).
 */
@Composable
fun NetworkPresetPickButton(
    kind: NetworkPresetKind,
    currentValue: String,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    var presets by remember { mutableStateOf(NetworkPresetsStore.cached()) }
    var refreshing by remember { mutableStateOf(false) }
    var live by remember { mutableStateOf(NetworkPresetsStore.hasLivePresets()) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun refresh() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            val result = NetworkPresetsStore.refresh()
            presets = result.presets
            live = result.ok || NetworkPresetsStore.hasLivePresets()
            failed = !result.ok
            refreshing = false
        }
    }

    IconButton(
        onClick = {
            presets = NetworkPresetsStore.cached()
            live = NetworkPresetsStore.hasLivePresets()
            failed = false
            open = true
            refresh()
        },
        modifier = modifier,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh_24dp),
            contentDescription = stringResource(R.string.network_preset_pick_cd),
            modifier = Modifier.size(20.dp),
        )
    }

    if (open) {
        val domains = presets.domains(kind)
        AlertDialog(
            onDismissRequest = { open = false },
            title = {
                Text(
                    stringResource(
                        if (kind == NetworkPresetKind.SNI) R.string.network_presets_title_sni
                        else R.string.network_presets_title_decoy
                    )
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when {
                                refreshing -> stringResource(R.string.network_presets_refreshing)
                                failed -> stringResource(R.string.network_presets_refresh_failed)
                                live -> stringResource(R.string.network_presets_live, presets.updatedAt)
                                else -> stringResource(R.string.network_presets_offline, presets.updatedAt)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { refresh() }, enabled = !refreshing) {
                            Icon(
                                painter = painterResource(R.drawable.ic_refresh_24dp),
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.network_presets_refresh))
                        }
                    }
                    if (refreshing) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        domains.forEach { domain ->
                            val current = domain.equals(currentValue.trim(), ignoreCase = true)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (current) MaterialTheme.colorScheme.surfaceContainerHigh
                                        else Color.Transparent
                                    )
                                    .clickable {
                                        onPick(domain)
                                        open = false
                                    }
                                    .padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = domain,
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                if (current) {
                                    Text(
                                        text = stringResource(R.string.network_presets_current),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            containerColor = MaterialTheme.colorScheme.surface,
        )
    }
}
