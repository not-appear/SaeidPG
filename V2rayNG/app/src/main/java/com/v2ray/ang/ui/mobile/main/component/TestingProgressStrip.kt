package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.compose.SaeidPGEmerald
import com.v2ray.ang.ui.mobile.main.MainStatus

/**
 * SaeidPG 2.4.9-Spg5: pure state of the integrated testing progress strip that sits directly above the
 * bottom connection bar (no floating pill over the bar or the test report any more).
 */
internal data class TestingStripState(
    val visible: Boolean,
    /** Done and total configs parsed from the service's progress ("3 / 16"), else null. */
    val done: Int? = null,
    val total: Int? = null,
    /** Raw progress text as the service reported it, e.g. "3 / 16", when it is parseable. */
    val progressText: String? = null,
) {
    /** 0..1 for the determinate thin bar; null while the count is unknown (indeterminate). */
    val fraction: Float?
        get() {
            val done = done ?: return null
            val total = total ?: return null
            if (total <= 0) return null
            return (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
}

private val PROGRESS_PATTERN = Regex("""(\d+)\s*/\s*(\d+)""")

/** SaeidPG: parses "X / Y" progress text into (done, total), capped to the total; null when unreadable. */
internal fun parseTestingProgress(progress: String?): Pair<Int, Int>? {
    val match = PROGRESS_PATTERN.find(progress ?: return null) ?: return null
    val done = match.groupValues[1].toIntOrNull() ?: return null
    val total = match.groupValues[2].toIntOrNull() ?: return null
    if (total <= 0 || done < 0) return null
    return done.coerceAtMost(total) to total
}

/** SaeidPG: the strip is shown while any delay test runs; it carries the service's progress when there is one. */
internal fun testingStripState(isTesting: Boolean, status: MainStatus): TestingStripState {
    if (!isTesting) return TestingStripState(visible = false)
    val progress = (status as? MainStatus.TestProgress)?.progress
    val parsed = parseTestingProgress(progress)
    return TestingStripState(
        visible = true,
        done = parsed?.first,
        total = parsed?.second,
        progressText = progress?.takeIf { parsed != null },
    )
}

/**
 * SaeidPG 2.4.9-Spg5: the integrated testing strip: "Testing X / Y" and a subtle thin linear progress bar
 * on the left, a compact neutral Stop button on the right. It is laid out directly above the connection
 * bar (see MainScreen), with the bar's own top padding as spacing, so it never overlaps anything.
 */
@Composable
internal fun TestingProgressStrip(
    state: TestingStripState,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = shape,
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.85f)),
        shadowElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (state.progressText != null) {
                        stringResource(R.string.testing_strip_label_count, state.progressText)
                    } else {
                        stringResource(R.string.testing_strip_label)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(5.dp))
                val fraction = state.fraction
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                        color = SaeidPGEmerald,
                        trackColor = colors.outlineVariant.copy(alpha = 0.45f),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape),
                        color = SaeidPGEmerald,
                        trackColor = colors.outlineVariant.copy(alpha = 0.45f),
                    )
                }
            }
            Text(
                text = stringResource(R.string.action_stop_short),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.surfaceContainerHighest)
                    .border(1.dp, colors.outlineVariant, CircleShape)
                    .clickable(onClick = onStop)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
