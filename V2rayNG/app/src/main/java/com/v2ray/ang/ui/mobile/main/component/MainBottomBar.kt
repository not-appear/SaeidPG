package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.compose.SaeidPGConnectAmber
import com.v2ray.ang.ui.mobile.compose.SaeidPGConnectAmberText
import com.v2ray.ang.ui.mobile.compose.SaeidPGEmerald
import com.v2ray.ang.ui.mobile.compose.SaeidPGEmeraldDeep
import com.v2ray.ang.ui.mobile.compose.SaeidPGOnEmerald
import com.v2ray.ang.ui.mobile.compose.colorFabActive
import com.v2ray.ang.ui.mobile.compose.colorFabInactiveDark
import com.v2ray.ang.ui.mobile.compose.colorFabInactiveLight
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.ui.mobile.main.MainStatus
import kotlinx.coroutines.launch

private val KNOB_SIZE = 56.dp
private val BAR_MAX_WIDTH = 480.dp
private const val TEXT_MAX_SP = 14f
private const val TEXT_MIN_SP = 10f
private const val TEXT_LINE_HEIGHT_FACTOR = 1.3f

/**
 * SaeidPG: the three looks of the floating connection bar — neutral when stopped, warm amber while connecting
 * (not connected yet), AMOLED Emerald once connected.
 */
enum class ConnectionBarState { Disconnected, Connecting, Connected }

/**
 * Maps the service state to the bar's look: only a running tunnel that is still in [MainStatus.Connecting] shows the
 * amber "connecting" state; once it reports running/connected (including while testing over it) it is green.
 */
internal fun connectionBarState(isRunning: Boolean, status: MainStatus): ConnectionBarState = when {
    !isRunning -> ConnectionBarState.Disconnected
    status is MainStatus.Connecting -> ConnectionBarState.Connecting
    else -> ConnectionBarState.Connected
}

/**
 * Connection status bar: a rounded track with the status message and the round connect button.
 *
 * The button always sits on the physical right edge, in left-to-right and right-to-left languages
 * alike, and never moves, so the bar can be used with one hand. The message is start-aligned (left
 * in LTR, right in RTL, next to the button). Tapping the track tests the current server. On wide
 * screens the bar is capped at [BAR_MAX_WIDTH] and centered.
 */
@Composable
fun MainBottomBar(
    displayText: String,
    isRunning: Boolean,
    isDarkTheme: Boolean,
    onAction: (MainAction) -> Unit,
    modifier: Modifier = Modifier,
    connectionState: ConnectionBarState = if (isRunning) ConnectionBarState.Connected else ConnectionBarState.Disconnected,
) {
    val scope = rememberCoroutineScope()
    val rotationAnim = remember { Animatable(0f) }
    val textLayoutDirection = LocalLayoutDirection.current
    val isConnecting = connectionState == ConnectionBarState.Connecting
    val isActiveVisual = connectionState != ConnectionBarState.Disconnected
    val barAccent = when (connectionState) {
        ConnectionBarState.Connecting -> SaeidPGConnectAmber
        ConnectionBarState.Connected -> MaterialTheme.colorScheme.primary
        ConnectionBarState.Disconnected -> null
    }
    val statusTextColor = when (connectionState) {
        ConnectionBarState.Connecting -> SaeidPGConnectAmberText
        ConnectionBarState.Connected -> MaterialTheme.colorScheme.primary
        ConnectionBarState.Disconnected -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val knobColor = when (connectionState) {
        ConnectionBarState.Connecting -> SaeidPGConnectAmber
        ConnectionBarState.Connected -> colorFabActive
        ConnectionBarState.Disconnected -> if (isDarkTheme) colorFabInactiveDark else colorFabInactiveLight
    }
    val knobContentColor = when (connectionState) {
        ConnectionBarState.Connecting -> Color(0xFF231A02)
        ConnectionBarState.Connected -> SaeidPGOnEmerald
        ConnectionBarState.Disconnected -> if (isDarkTheme) SaeidPGEmerald else SaeidPGEmeraldDeep
    }

    LaunchedEffect(isRunning) {
        if (!isRunning) {
            rotationAnim.snapTo(0f)
        }
    }

    // The track is tall enough for two lines of text at the largest size (at the current font scale), so
    // its height is the same whether the message takes one line or two, in every language.
    val twoLinesHeight = with(LocalDensity.current) {
        (TEXT_MAX_SP * TEXT_LINE_HEIGHT_FACTOR * 2).sp.toDp()
    }
    val trackHeight = maxOf(KNOB_SIZE + 4.dp, twoLinesHeight + 20.dp)
    val knobInset = (trackHeight - KNOB_SIZE) / 2

    Box(
        modifier = modifier
            // On wide screens (tablets, landscape) the bar keeps a phone-like width and stays centered
            // instead of stretching across the whole screen.
            .widthIn(max = BAR_MAX_WIDTH)
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 14.dp)
    ) {
        // Forced left-to-right so that the button stays on the physical right edge in every language;
        // the message below gets the real layout direction back.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
            ) {
                // The clipped layer is separate from the button so its shadow is never cut off.
                // SaeidPG: flat charcoal card with a hairline border and subtle tint: amber while connecting,
                // AMOLED Emerald once connected, neutral when stopped.
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .shadow(elevation = 2.dp, shape = CircleShape)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .then(
                            if (barAccent != null) {
                                Modifier.background(barAccent.copy(alpha = if (isConnecting) 0.10f else 0.08f))
                            } else {
                                Modifier
                            }
                        )
                        .border(
                            width = 1.dp,
                            color = barAccent?.copy(alpha = 0.5f) ?: MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape
                        )
                        .clickable(onClick = { onAction(MainAction.TestCurrentServer) })
                )
                CompositionLocalProvider(LocalLayoutDirection provides textLayoutDirection) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .fillMaxWidth()
                            // Room for the button on the right; absolute so it does not flip with the language.
                            .absolutePadding(left = 20.dp, right = KNOB_SIZE + knobInset + 8.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        // At most two lines of a fixed line height, shrinking the font if needed, so a longer
                        // message (for example a ping result in Persian) never makes the bar taller.
                        var fontSizeSp by remember(displayText) { mutableFloatStateOf(TEXT_MAX_SP) }
                        val statusAccent = barAccent ?: MaterialTheme.colorScheme.primary
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isActiveVisual) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(statusAccent)
                                )
                                Spacer(Modifier.width(8.dp))
                            }
                            Text(
                                text = displayText,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = fontSizeSp.sp,
                                    lineHeight = (fontSizeSp * TEXT_LINE_HEIGHT_FACTOR).sp,
                                    lineHeightStyle = LineHeightStyle(
                                        alignment = LineHeightStyle.Alignment.Center,
                                        trim = LineHeightStyle.Trim.None
                                    ),
                                    fontWeight = if (isActiveVisual) FontWeight.SemiBold else FontWeight.Normal,
                                    color = statusTextColor
                                ),
                                textAlign = TextAlign.Start,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                onTextLayout = { layout ->
                                    if (layout.hasVisualOverflow && fontSizeSp > TEXT_MIN_SP) {
                                        fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(TEXT_MIN_SP)
                                    }
                                },
                                modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = displayText }
                            )
                        }
                    }
                }
                FloatingActionButton(
                    onClick = {
                        if (!isRunning) {
                            scope.launch {
                                rotationAnim.animateTo(
                                    targetValue = 720f,
                                    animationSpec = tween(durationMillis = 3000)
                                )
                            }
                        }
                        onAction(MainAction.ToggleService)
                    },
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = knobInset)
                        .size(KNOB_SIZE),
                    shape = CircleShape,
                    containerColor = knobColor,
                    contentColor = knobContentColor
                ) {
                    Icon(
                        painter = if (isRunning) painterResource(R.drawable.ic_stop_24dp)
                        else painterResource(R.drawable.ic_play_24dp),
                        contentDescription = stringResource(
                            if (isRunning) R.string.acc_stop else R.string.acc_start
                        ),
                        tint = knobContentColor,
                        modifier = Modifier
                            .size(24.dp)
                            .graphicsLayer { rotationZ = rotationAnim.value }
                    )
                }
            }
        }
    }
}
