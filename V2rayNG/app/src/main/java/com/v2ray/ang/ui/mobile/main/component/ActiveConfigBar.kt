package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.NetworkMemory
import com.v2ray.ang.handler.NetworkMemoryHint

/**
 * SaeidPG: the always-visible active-config bar, the phone counterpart of
 * SaeidN's «کانفیگ فعال: … — اشتراک: …» indicator. The selected config is
 * otherwise only marked (blue name + checkmark) inside its own group, so while
 * another group is on screen there is no way to tell which config from which
 * subscription is active. This thin strip under the group tabs names it at all
 * times; tapping it jumps to the config (its group tab, scrolled into view)
 * through the same locate path as the overflow menu's "Find selected
 * configuration". With nothing selected it stays visible with its
 * no-selection text, so the layout does not jump when a selection appears.
 *
 * SaeidPG 2.4.9-Spg12: under it, a subtle [memoryHint] pill when another config last connected cleanly on this
 * network type (Wi-Fi / Mobile). Tapping the pill selects that config — it is only ever a hint, the selection is
 * never changed on its own.
 */
@Composable
fun ActiveConfigBar(
    selectedServerRemarks: String?,
    selectedSubscriptionRemarks: String?,
    onGoToActiveConfig: () -> Unit,
    modifier: Modifier = Modifier,
    memoryHint: NetworkMemoryHint? = null,
    onPickMemoryHint: (String) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val hasSelection = selectedServerRemarks != null
    val label = when {
        selectedServerRemarks == null -> stringResource(R.string.active_config_none)
        selectedSubscriptionRemarks == null -> stringResource(
            R.string.active_config_label_no_subscription,
            selectedServerRemarks
        )
        else -> stringResource(
            R.string.active_config_label,
            selectedServerRemarks,
            selectedSubscriptionRemarks
        )
    }
    val goToDescription = stringResource(R.string.acc_go_to_active_config)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (hasSelection) {
                        Modifier
                            .clickable { onGoToActiveConfig() }
                            .semantics { contentDescription = goToDescription }
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_fab_check),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (hasSelection) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = if (hasSelection) colors.onSurface else colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (hasSelection) {
                Text(
                    text = "›",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurfaceVariant
                )
            }
        }
        if (memoryHint != null) {
            val hintName = memoryHint.entry.remarks.ifBlank { memoryHint.entry.mode }
            val hintText = stringResource(NetworkMemory.hintMessageRes(memoryHint.kind), hintName)
            val hintDescription = stringResource(R.string.network_memory_hint_cd)
            Row(
                modifier = Modifier
                    .padding(start = 16.dp, end = 16.dp, bottom = 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.secondary.copy(alpha = 0.10f))
                    .clickable { onPickMemoryHint(memoryHint.entry.guid) }
                    .semantics { contentDescription = hintDescription }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_stopwatch_24dp),
                    contentDescription = null,
                    tint = colors.secondary,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(modifier = Modifier.height(0.dp))
            }
        }
    }
}
