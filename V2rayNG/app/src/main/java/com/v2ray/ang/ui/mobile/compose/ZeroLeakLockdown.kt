package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.LockdownState
import com.v2ray.ang.handler.VpnLockdownStatus

/** The status message for a [LockdownState], in the app's language. */
@Composable
fun lockdownStateMessage(state: LockdownState): String = stringResource(
    when (state) {
        LockdownState.ON -> R.string.zero_leak_lockdown_on
        LockdownState.ALWAYS_ON_WITHOUT_LOCKDOWN -> R.string.zero_leak_lockdown_always_on_only
        LockdownState.OFF -> R.string.zero_leak_lockdown_off
        LockdownState.UNCONFIRMED -> R.string.zero_leak_lockdown_unconfirmed
    }
)

/**
 * SaeidPG 2.4.9-Spg8: the crisp Zero-Leak Lockdown status card with its one-tap button that opens
 * Android's VPN settings (`Settings.ACTION_VPN_SETTINGS`) to enable Always-on VPN + Lockdown.
 * When Android cannot expose the setting, the card says so honestly instead of pretending.
 */
@Composable
fun ZeroLeakLockdownCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state = remember { VpnLockdownStatus.read(context) }
    val accent = when (state) {
        LockdownState.ON -> Color(0xFF2DD4A0)
        LockdownState.ALWAYS_ON_WITHOUT_LOCKDOWN -> Color(0xFFF59E0B)
        LockdownState.OFF -> Color(0xFFFB7185)
        LockdownState.UNCONFIRMED -> Color(0xFF94A3B8)
    }
    val shape = RoundedCornerShape(12.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(shape)
            .background(accent.copy(alpha = 0.08f))
            .border(1.dp, accent.copy(alpha = 0.45f), shape)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.zero_leak_lockdown_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = VpnLockdownStatus.token(state),
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
        }
        Text(
            text = lockdownStateMessage(state),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = {
                runCatching { context.startActivity(VpnLockdownStatus.vpnSettingsIntent()) }
            }) {
                Text(stringResource(R.string.zero_leak_lockdown_open))
            }
        }
    }
}
