package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.NetworkKind
import com.v2ray.ang.handler.NetworkMemory
import com.v2ray.ang.handler.NetworkMemoryAge
import com.v2ray.ang.handler.NetworkName
import com.v2ray.ang.ui.mobile.main.NetworkHistoryItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** SaeidPG 2.4.9-Spg13: the filter chips after «همه» — موبایل / وای‌فای / اترنت / سایر. */
private val HISTORY_FILTERS: List<NetworkKind> = listOf(
    NetworkKind.MOBILE,
    NetworkKind.WIFI,
    NetworkKind.ETHERNET,
    NetworkKind.OTHER,
)

/**
 * SaeidPG 2.4.9-Spg13: the Network Memory history dialog, opened by the clock button beside the "Last worked on …"
 * chip. AMOLED Emerald: title with the history icon and the clear button (with a simple confirmation), a row of
 * filter chips by network type (All / Mobile / Wi-Fi / Ethernet / Other), and the records newest first — config
 * name, protocol, network type badge and a short relative time. Tapping a record whose config still exists selects
 * it ([onSelect]); nothing connects or disconnects on its own. A record whose config is gone from the server list
 * is shown dimmed with a "no longer in the list" label and is not clickable.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NetworkHistoryDialog(
    items: List<NetworkHistoryItem>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
    onRequestWifiName: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var filterKey by rememberSaveable { mutableStateOf<String?>(null) }
    val filter = filterKey?.let { NetworkKind.fromKey(it) }
    var confirmClear by remember { mutableStateOf(false) }
    val nowMillis = remember(items) { System.currentTimeMillis() }
    val shown = remember(items, filter) {
        if (filter == null) items else items.filter { it.entry.networkKind == filter }
    }
    // SaeidPG 2.4.9-Spg17: the optional "Show Wi-Fi name" button appears while a Wi-Fi record has no name yet; the
    // dialog itself never reads Location or the SSID — the screen asks (opt-in) and reports the revealed name back.
    val wifiWithoutName = items.any {
        it.entry.networkKind == NetworkKind.WIFI && NetworkName.clean(it.entry.networkName).isEmpty()
    }
    val carriers = remember(shown, filter) {
        if (filter != NetworkKind.MOBILE) emptyList() else shown
            .map { NetworkName.clean(it.entry.networkName) }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_history_24dp),
                    contentDescription = null,
                    tint = colors.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.network_history_title),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (items.isNotEmpty()) {
                    TextButton(
                        onClick = { confirmClear = true },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_delete_24dp),
                            contentDescription = null,
                            tint = colors.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.network_history_clear),
                            color = colors.error,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                }
            }
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Filter chips (SaeidPG 2.4.9-Spg15): FlowRow wraps onto a second line on narrow screens, so all
                // five chips stay whole — the old scrolling row clipped the last chip ("Etherne") at the edge.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    FilterChip(
                        selected = filter == null,
                        onClick = { filterKey = null },
                        label = {
                            Text(
                                stringResource(R.string.network_history_filter_all),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                    HISTORY_FILTERS.forEach { kind ->
                        FilterChip(
                            selected = filter == kind,
                            onClick = { filterKey = kind.key },
                            label = {
                                Text(
                                    stringResource(NetworkMemory.kindLabelRes(kind)),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                if (wifiWithoutName) {
                    TextButton(
                        onClick = onRequestWifiName,
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_wifi_24dp),
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.network_history_show_wifi_name),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = stringResource(R.string.network_history_show_wifi_name_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
                if (carriers.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.network_history_carriers, carriers.joinToString("، ")),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                }
                when {
                    items.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.network_history_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }

                    shown.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.network_history_empty_filter),
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(
                                shown,
                                key = { item ->
                                    "${item.entry.guid}|${item.entry.networkKind.key}|${item.entry.timestampMs}"
                                }
                            ) { item ->
                                NetworkHistoryRow(
                                    item = item,
                                    nowMillis = nowMillis,
                                    onSelect = onSelect
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        },
        containerColor = colors.surface
    )

    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.network_history_clear_confirm_title),
            message = stringResource(R.string.network_history_clear_confirm_message),
            confirmText = stringResource(R.string.network_history_clear),
            onConfirm = {
                filterKey = null
                onClear()
            },
            onDismiss = { confirmClear = false }
        )
    }
}

/** One history record: config name, protocol · time (· removed), and the network type badge at the end. */
@Composable
private fun NetworkHistoryRow(
    item: NetworkHistoryItem,
    nowMillis: Long,
    onSelect: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val entry = item.entry
    val enabled = item.available
    val name = entry.remarks.ifBlank { entry.configType.ifBlank { entry.guid.take(8) } }
    val timeText = historyTimeLabel(entry.timestampMs, nowMillis)
    // SaeidPG 2.4.9-Spg17: "Wi-Fi · HomeNet" / "Mobile · Irancell" / plain "Ethernet" · "Other".
    val kindLabel = NetworkName.label(stringResource(NetworkMemory.kindLabelRes(entry.networkKind)), entry.networkName, maxNameChars = 18)
    val subParts = buildList {
        entry.configType.takeIf { it.isNotBlank() }?.let { add(it) }
        add(timeText)
        if (!enabled) add(stringResource(R.string.network_history_removed))
    }
    val contentAlpha = if (enabled) 1f else 0.55f
    val badgeColor = if (enabled) colors.primary else colors.onSurfaceVariant

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceContainerHigh)
            .then(
                if (enabled) {
                    Modifier.clickable(role = Role.Button) { onSelect(entry.guid) }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface.copy(alpha = contentAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subParts.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant.copy(alpha = contentAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = kindLabel,
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(badgeColor.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

/** The record's short relative time: just now / N min ago / N h ago / N d ago, or a short date past a week. */
@Composable
private fun historyTimeLabel(timestampMs: Long, nowMillis: Long): String =
    when (val age = NetworkMemory.ageOf(timestampMs, nowMillis)) {
        NetworkMemoryAge.JustNow -> stringResource(R.string.network_history_now)
        is NetworkMemoryAge.Minutes -> stringResource(R.string.network_history_minutes_ago, age.minutes)
        is NetworkMemoryAge.Hours -> stringResource(R.string.network_history_hours_ago, age.hours)
        is NetworkMemoryAge.Days -> stringResource(R.string.network_history_days_ago, age.days)
        is NetworkMemoryAge.Older ->
            if (age.timestampMs <= 0L) "—"
            else SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.getDefault()).format(Date(age.timestampMs))
    }
