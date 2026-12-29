package com.v2ray.ang.ui.mobile.server

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.core.CoreServiceManager
import com.v2ray.ang.core.PsiphonChain
import com.v2ray.ang.core.PsiphonChainManager
import com.v2ray.ang.core.PsiphonRegions
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.ui.mobile.compose.FormDropdownField
import com.v2ray.ang.ui.mobile.compose.SettingsSwitchItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SaeidPG 2.4.9-Spg8: the general "Chain through Psiphon" controls for regular configs, shown in
 * the config editor right below the Cloudflare dialMode section. Only controls the bundled stock
 * `libpsiphon-tunnel-core.so` actually honours are exposed — no fake custom CDN-IP/SNI or parallel
 * dial switches (see PsiphonChain's documentation).
 */
@Composable
fun PsiphonChainFields(state: ServerUiState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var supported by remember { mutableStateOf(PsiphonChainManager.isSupported(context)) }
    val modeLabels = listOf(
        stringResource(R.string.psiphon_chain_mode_auto),
        stringResource(R.string.psiphon_chain_mode_cdn),
        stringResource(R.string.psiphon_chain_mode_direct),
    )
    val modeKeys = PsiphonChain.MODES
    val currentMode = PsiphonChain.normalizedMode(state.psiphonChainMode)
    // SaeidPG 2.4.9-Spg9: the exit country is picked from a dropdown of every supported Psiphon exit
    // region (same bundled-list + remembered source as the Aether picker), not typed as two letters.
    val locale = LocalConfiguration.current.locales[0]
    val loadedRegions by produceState(initialValue = emptyList<String>()) {
        value = withContext(Dispatchers.IO) { PsiphonChainManager.availableRegions(context) }
    }
    val currentRegion = PsiphonChain.normalizeRegion(state.psiphonChainRegion).orEmpty()
    val anyCountry = stringResource(R.string.psiphon_chain_region_any)
    val regionCodes = remember(loadedRegions, currentRegion, locale) {
        PsiphonRegions.sortedCodes(
            PsiphonRegions.codes(loadedRegions, current = currentRegion),
            locale,
        )
    }
    val regionLabels = remember(regionCodes, locale) {
        regionCodes.map { PsiphonRegions.label(it, locale) }
    }
    val selectedRegionLabel = if (currentRegion.isNotEmpty()) {
        PsiphonRegions.label(currentRegion, locale)
    } else {
        anyCountry
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsSwitchItem(
            title = stringResource(R.string.psiphon_chain_title),
            summary = stringResource(R.string.psiphon_chain_summary),
            checked = state.psiphonChainEnabled,
            onCheckedChange = { state.psiphonChainEnabled = it },
        )
        if (state.psiphonChainEnabled) {
            if (!supported) {
                Text(
                    text = stringResource(R.string.psiphon_chain_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            FormDropdownField(
                label = stringResource(R.string.psiphon_chain_mode_label),
                value = modeLabels[modeKeys.indexOf(currentMode).coerceAtLeast(0)],
                options = modeLabels,
                onValueChange = { chosen ->
                    val index = modeLabels.indexOf(chosen)
                    if (index in modeKeys.indices) state.psiphonChainMode = modeKeys[index]
                }
            )
            FormDropdownField(
                label = stringResource(R.string.psiphon_chain_region_label),
                value = selectedRegionLabel,
                options = listOf(anyCountry) + regionLabels,
                onValueChange = { picked ->
                    state.psiphonChainRegion = if (picked == anyCountry) "" else PsiphonRegions.codeOf(picked).orEmpty()
                },
            )
            SettingsSwitchItem(
                title = stringResource(R.string.psiphon_chain_bundled_title),
                summary = stringResource(R.string.psiphon_chain_bundled_summary),
                checked = state.psiphonChainBundledList,
                onCheckedChange = { state.psiphonChainBundledList = it },
            )
            Text(
                text = stringResource(R.string.psiphon_chain_stock_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    scope.launch {
                        val running = runCatching { CoreServiceManager.isServiceRunning() }.getOrDefault(false)
                        if (running) {
                            context.toastError(R.string.psiphon_chain_clear_blocked)
                        } else {
                            val cleared = withContext(Dispatchers.IO) { PsiphonChainManager.clearData(context) }
                            if (cleared) context.toast(R.string.psiphon_chain_cleared)
                            else context.toastError(R.string.psiphon_chain_clear_failed)
                        }
                    }
                }) {
                    Text(stringResource(R.string.psiphon_chain_clear))
                }
            }
        }
    }
}
