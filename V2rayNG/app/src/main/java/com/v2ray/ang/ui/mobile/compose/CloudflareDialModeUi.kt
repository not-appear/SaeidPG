package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.CleanIpAutoRotate
import com.v2ray.ang.handler.CloudflareDialModePreset
import com.v2ray.ang.handler.CleanIpRotateMode
import com.v2ray.ang.handler.NetworkPresetKind

/** SaeidPG: Mode 1 (IPv4 Decoy222) accent — warm amber. */
val CloudflareDecoyAmber = Color(0xFFF59E0B)

/** SaeidPG: Mode 2 (IPv6 oob.0) accent — sky cyan. */
val CloudflareOobCyan = Color(0xFF38BDF8)

/** The accent colour for an active Cloudflare dialMode mode (never null-prohibited: null falls back to Mode 1). */
fun cloudflareAccent(mode: String?): Color =
    if (CloudflareDialModePreset.normalizedMode(mode) == CloudflareDialModePreset.MODE_IPV6_OOB) {
        CloudflareOobCyan
    } else {
        CloudflareDecoyAmber
    }

/** Compact `CF · Decoy222` / `CF · oob.0` pill, tinted with the mode's accent colour. */
@Composable
fun CloudflareBadge(mode: String?, modifier: Modifier = Modifier, compact: Boolean = false) {
    val accent = cloudflareAccent(mode)
    val label = stringResource(
        if (CloudflareDialModePreset.normalizedMode(mode) == CloudflareDialModePreset.MODE_IPV6_OOB) {
            R.string.cloudflare_badge_oob
        } else {
            R.string.cloudflare_badge_decoy
        }
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = 0.16f))
            .border(1.dp, accent.copy(alpha = 0.35f), shape)
            .padding(horizontal = if (compact) 5.dp else 7.dp, vertical = if (compact) 1.dp else 2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Tiny matching dot for subscription tabs/rows that have the Cloudflare dialMode preset on. */
@Composable
fun CloudflareDot(mode: String?, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(cloudflareAccent(mode))
            .width(7.dp)
            .height(7.dp)
    )
}

/**
 * The reusable controls of the preset: the on/off switch, the two mode choices (Mode 1 is the default), the
 * editable IPv4 address and decoy domain of Mode 1, and the optional custom IPv6 field for Mode 2. Used by the
 * subscription editor and both quick dialogs; the labels come from string resources so the screen stays consistent.
 */
@Composable
fun CloudflareDialModeFields(
    enabled: Boolean,
    mode: String?,
    ipv6: String,
    onEnabledChange: (Boolean) -> Unit,
    onModeChange: (String) -> Unit,
    onIpv6Change: (String) -> Unit,
    switchTitle: String,
    switchSummary: String,
    ipv4: String = CloudflareDialModePreset.IPV4_DECOY_SERVER,
    domain: String = CloudflareDialModePreset.IPV4_DECOY_DOMAIN,
    onIpv4Change: (String) -> Unit = {},
    onDomainChange: (String) -> Unit = {},
    isIpv6Error: Boolean = false,
    ipv6SupportingText: String? = null,
    isIpv4Error: Boolean = false,
    ipv4SupportingText: String? = null,
    isDomainError: Boolean = false,
    domainSupportingText: String? = null,
    // SaeidPG 2.4.9-Spg8: per-config clean-IP auto-rotate controls, right inside the dialMode editor/dialog.
    // Null callbacks keep the field hidden (subscription preset has no per-config auto-rotate).
    autoRotateEnabled: Boolean? = null,
    autoRotateMode: String? = null,
    autoRotateIntervalMin: Int? = null,
    onAutoRotateEnabledChange: ((Boolean) -> Unit)? = null,
    onAutoRotateModeChange: ((String) -> Unit)? = null,
    onAutoRotateIntervalChange: ((Int) -> Unit)? = null,
) {
    val normalized = CloudflareDialModePreset.normalizedMode(mode)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SettingsSwitchItem(
            title = switchTitle,
            summary = switchSummary,
            checked = enabled,
            onCheckedChange = onEnabledChange,
        )
        CloudflareModeOption(
            title = stringResource(R.string.cloudflare_mode_ipv4_title),
            summary = stringResource(R.string.cloudflare_mode_ipv4_summary),
            accent = CloudflareDecoyAmber,
            selected = normalized == CloudflareDialModePreset.MODE_IPV4_DECOY,
            enabled = enabled,
            onClick = { onModeChange(CloudflareDialModePreset.MODE_IPV4_DECOY) },
        )
        if (enabled && normalized == CloudflareDialModePreset.MODE_IPV4_DECOY) {
            FormTextField(
                label = stringResource(R.string.cloudflare_ipv4_label),
                value = ipv4,
                onValueChange = onIpv4Change,
                keyboardType = KeyboardType.Uri,
                maxLines = 1,
                isError = isIpv4Error,
                supportingText = ipv4SupportingText,
                placeholder = CloudflareDialModePreset.IPV4_DECOY_SERVER,
            )
            // SaeidPG 2.4.9-Spg6: one tap into the shared clean-IP scanner; the picked IP fills this field.
            CleanIpScanFieldButton(
                label = stringResource(R.string.clean_ip_scan_for_ipv4),
                onPicked = onIpv4Change,
            )
            FormTextField(
                label = stringResource(R.string.cloudflare_decoy_domain_label),
                value = domain,
                onValueChange = onDomainChange,
                keyboardType = KeyboardType.Uri,
                maxLines = 1,
                isError = isDomainError,
                supportingText = domainSupportingText,
                placeholder = CloudflareDialModePreset.IPV4_DECOY_DOMAIN,
                // SaeidPG 2.4.9-Spg6: the ↻ Refresh / Pick button beside the decoy domain — opens the
                // shared live presets picker (presets/network-presets.json) with 1-click apply.
                trailingIcon = {
                    NetworkPresetPickButton(
                        kind = NetworkPresetKind.DECOY,
                        currentValue = domain,
                        onPick = onDomainChange,
                    )
                },
            )
        }
        CloudflareModeOption(
            title = stringResource(R.string.cloudflare_mode_ipv6_title),
            summary = stringResource(R.string.cloudflare_mode_ipv6_summary),
            accent = CloudflareOobCyan,
            selected = normalized == CloudflareDialModePreset.MODE_IPV6_OOB,
            enabled = enabled,
            onClick = { onModeChange(CloudflareDialModePreset.MODE_IPV6_OOB) },
        )
        if (enabled && normalized == CloudflareDialModePreset.MODE_IPV6_OOB) {
            FormTextField(
                label = stringResource(R.string.cloudflare_ipv6_label),
                value = ipv6,
                onValueChange = onIpv6Change,
                keyboardType = KeyboardType.Uri,
                maxLines = 1,
                isError = isIpv6Error,
                supportingText = ipv6SupportingText,
                placeholder = CloudflareDialModePreset.DEFAULT_IPV6,
            )
            // SaeidPG 2.4.9-Spg6: one tap into the shared clean-IP scanner; the picked IPv6 fills this field.
            CleanIpScanFieldButton(
                label = stringResource(R.string.clean_ip_scan_for_ipv6),
                onPicked = onIpv6Change,
            )
        }
        // SaeidPG 2.4.9-Spg8: per-config Auto-Rotate (toggle + On fail / Periodic + interval), visible right
        // here in the config's Cloudflare dialMode section while the preset is on; default OFF.
        if (onAutoRotateEnabledChange != null && enabled) {
            SettingsSwitchItem(
                title = stringResource(R.string.clean_ip_auto_rotate_title),
                summary = stringResource(R.string.clean_ip_auto_rotate_profile_summary),
                checked = autoRotateEnabled == true,
                onCheckedChange = onAutoRotateEnabledChange,
            )
            if (autoRotateEnabled == true) {
                val modeKey = CleanIpRotateMode.parse(autoRotateMode)
                CloudflareModeOption(
                    title = stringResource(R.string.clean_ip_rotate_mode_on_fail),
                    summary = stringResource(R.string.clean_ip_rotate_mode_on_fail_summary),
                    accent = Color(0xFF2DD4A0),
                    selected = modeKey == CleanIpRotateMode.ON_FAIL,
                    enabled = true,
                    onClick = { onAutoRotateModeChange?.invoke(CleanIpRotateMode.ON_FAIL.key) },
                )
                CloudflareModeOption(
                    title = stringResource(R.string.clean_ip_rotate_mode_periodic),
                    summary = stringResource(R.string.clean_ip_rotate_mode_periodic_summary),
                    accent = CloudflareOobCyan,
                    selected = modeKey == CleanIpRotateMode.PERIODIC,
                    enabled = true,
                    onClick = { onAutoRotateModeChange?.invoke(CleanIpRotateMode.PERIODIC.key) },
                )
                if (modeKey == CleanIpRotateMode.PERIODIC && onAutoRotateIntervalChange != null) {
                    val allowed = CleanIpAutoRotate.ALLOWED_INTERVALS_MINUTES
                    val currentInterval = CleanIpAutoRotate.normalizeInterval(
                        autoRotateIntervalMin ?: CleanIpAutoRotate.DEFAULT_INTERVAL_MINUTES
                    )
                    val labels = allowed.map { stringResource(R.string.clean_ip_rotate_interval, it) }
                    FormDropdownField(
                        label = stringResource(R.string.clean_ip_auto_rotate_interval_label),
                        value = stringResource(R.string.clean_ip_rotate_interval, currentInterval),
                        options = labels,
                        onValueChange = { chosen ->
                            val index = labels.indexOf(chosen)
                            if (index in allowed.indices) onAutoRotateIntervalChange(allowed[index])
                        }
                    )
                }
                Text(
                    text = stringResource(R.string.clean_ip_rotate_silent_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CloudflareModeOption(
    title: String,
    summary: String,
    accent: Color,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (selected && enabled) accent.copy(alpha = 0.10f) else Color.Transparent)
            .border(
                width = 1.dp,
                color = when {
                    !enabled -> colors.outlineVariant.copy(alpha = 0.4f)
                    selected -> accent.copy(alpha = 0.55f)
                    else -> colors.outlineVariant.copy(alpha = 0.75f)
                },
                shape = shape
            )
            .clickable(enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (enabled) colors.onSurface else colors.onSurfaceVariant,
            )
            Text(
                text = summary,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

/**
 * Quick dialog of the per-config preset (from the config menu) and of the per-subscription preset (from the
 * subscription row menu). Validate the IPv4, decoy domain and IPv6 fields before calling [onApply]; a blank IPv6
 * means the default Cloudflare IPv6 address.
 */
@Composable
fun CloudflareDialModeDialog(
    itemName: String?,
    initialEnabled: Boolean,
    initialMode: String?,
    initialIpv6: String?,
    eligible: Boolean,
    switchTitle: String,
    switchSummary: String,
    note: String? = null,
    initialIpv4: String? = null,
    initialDomain: String? = null,
    // SaeidPG 2.4.9-Spg8: per-config auto-rotate shown in the config dialog (null callback = hidden).
    initialAutoRotateEnabled: Boolean = false,
    initialAutoRotateMode: String? = null,
    initialAutoRotateIntervalMin: Int? = null,
    onApplyAutoRotate: ((enabled: Boolean, mode: String, intervalMinutes: Int) -> Unit)? = null,
    onApply: (enabled: Boolean, mode: String, ipv6: String?, ipv4: String?, domain: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var enabled by remember(initialEnabled) { mutableStateOf(initialEnabled) }
    var autoRotateEnabled by remember(initialAutoRotateEnabled) { mutableStateOf(initialAutoRotateEnabled) }
    var autoRotateMode by remember(initialAutoRotateMode) {
        mutableStateOf(CleanIpRotateMode.parse(initialAutoRotateMode).key)
    }
    var autoRotateIntervalMin by remember(initialAutoRotateIntervalMin) {
        mutableStateOf(CleanIpAutoRotate.normalizeInterval(initialAutoRotateIntervalMin ?: CleanIpAutoRotate.DEFAULT_INTERVAL_MINUTES))
    }
    var mode by remember(initialMode) { mutableStateOf(CloudflareDialModePreset.normalizedMode(initialMode)) }
    var ipv6 by remember(initialIpv6) { mutableStateOf(initialIpv6.orEmpty()) }
    var ipv4 by remember(initialIpv4) {
        mutableStateOf(initialIpv4?.takeIf { it.isNotBlank() } ?: CloudflareDialModePreset.IPV4_DECOY_SERVER)
    }
    var domain by remember(initialDomain) {
        mutableStateOf(initialDomain?.takeIf { it.isNotBlank() } ?: CloudflareDialModePreset.IPV4_DECOY_DOMAIN)
    }
    val normalized = CloudflareDialModePreset.normalizedMode(mode)
    val ipv6Invalid = enabled && normalized == CloudflareDialModePreset.MODE_IPV6_OOB &&
        ipv6.trim().isNotEmpty() && !CloudflareDialModePreset.isValidIpv6(ipv6)
    val ipv4Invalid = enabled && normalized == CloudflareDialModePreset.MODE_IPV4_DECOY &&
        !CloudflareDialModePreset.isValidIpv4(ipv4)
    val domainInvalid = enabled && normalized == CloudflareDialModePreset.MODE_IPV4_DECOY &&
        !CloudflareDialModePreset.isValidDecoyDomain(domain)
    val scrollState = rememberScrollState()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(stringResource(R.string.cloudflare_dial_mode_title))
                if (!itemName.isNullOrBlank()) {
                    Text(
                        text = itemName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!eligible) {
                    Text(
                        text = stringResource(R.string.cloudflare_not_eligible),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                CloudflareDialModeFields(
                    enabled = enabled,
                    mode = mode,
                    ipv6 = ipv6,
                    onEnabledChange = { enabled = it },
                    onModeChange = { mode = it },
                    onIpv6Change = { ipv6 = it },
                    switchTitle = switchTitle,
                    switchSummary = switchSummary,
                    ipv4 = ipv4,
                    domain = domain,
                    onIpv4Change = { ipv4 = it },
                    onDomainChange = { domain = it },
                    isIpv6Error = ipv6Invalid,
                    ipv6SupportingText = if (ipv6Invalid) stringResource(R.string.cloudflare_ipv6_invalid) else null,
                    isIpv4Error = ipv4Invalid,
                    ipv4SupportingText = if (ipv4Invalid) stringResource(R.string.cloudflare_ipv4_invalid) else null,
                    isDomainError = domainInvalid,
                    domainSupportingText = if (domainInvalid) stringResource(R.string.cloudflare_decoy_domain_invalid) else null,
                    autoRotateEnabled = autoRotateEnabled,
                    autoRotateMode = autoRotateMode,
                    autoRotateIntervalMin = autoRotateIntervalMin,
                    onAutoRotateEnabledChange = if (onApplyAutoRotate != null) { { autoRotateEnabled = it } } else null,
                    onAutoRotateModeChange = if (onApplyAutoRotate != null) { { autoRotateMode = it } } else null,
                    onAutoRotateIntervalChange = if (onApplyAutoRotate != null) { { autoRotateIntervalMin = it } } else null,
                )
                if (!note.isNullOrBlank()) {
                    Text(
                        text = note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = eligible && !ipv6Invalid && !ipv4Invalid && !domainInvalid,
                onClick = {
                    onApplyAutoRotate?.invoke(
                        enabled && autoRotateEnabled,
                        autoRotateMode,
                        autoRotateIntervalMin,
                    )
                    onApply(
                        enabled,
                        CloudflareDialModePreset.normalizedMode(mode),
                        CloudflareDialModePreset.normalizeIpv6(ipv6),
                        CloudflareDialModePreset.normalizeIpv4(ipv4),
                        CloudflareDialModePreset.normalizeDecoyDomain(domain),
                    )
                },
            ) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
        containerColor = MaterialTheme.colorScheme.surface,
    )
}
