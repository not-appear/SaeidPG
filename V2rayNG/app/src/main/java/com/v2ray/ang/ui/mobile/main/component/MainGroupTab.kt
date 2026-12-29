package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.v2ray.ang.dto.GroupMapItem
import com.v2ray.ang.dto.entities.ServersCache
import com.v2ray.ang.ui.mobile.compose.CloudflareDot
import com.v2ray.ang.vm.MainViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

private val TAB_BAR_PADDING = 3.dp
private val BAND_INNER_HORIZONTAL = 4.dp
private val BAND_INNER_VERTICAL = 3.dp
private val TAB_SPACING = 2.dp
private val BAND_SPACING = 8.dp
private val TAB_HEIGHT = 30.dp
private val TAB_MAX_TEXT_WIDTH = 140.dp
private val SELECTED_TAB_MARGIN = 12.dp
private val BAND_HEIGHT = MainTabPalette.BAND_HEIGHT_DP.dp

/**
 * Subscription group tabs, SaeidPG 2.4.9-Spg9: the strip is a horizontal row of category bands.
 * Tabs of the same category/group sit inside ONE shared rounded band spanning the full height of
 * the strip, outlined in that group's [CategoryColors] colour with a crisp 1.5dp stroke (halved
 * from 3dp in SaeidPG 2.4.9-Spg10) and a calm tint of the same colour (see [MainTabPalette]); the
 * active tab inside it gets a soft highlight pill, inactive tabs carry no borders of their own. Consecutive bands have clear 8dp
 * spacing, so the colour visibly rotates from one group to the next.
 *
 * While all bands fit, the row is centred in the bar width; once they no longer fit, the strip
 * scrolls horizontally, keeping the selected tab in view.
 */
@Composable
fun GroupTabBar(
    groups: List<GroupMapItem>,
    selectedTabIndex: Int,
    mainViewModel: MainViewModel,
    onTabClick: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (groups.isEmpty()) return
    val selectedIndex = selectedTabIndex.coerceIn(0, groups.lastIndex)
    val colors = MaterialTheme.colorScheme
    // The plain surface color equals the screen background in dark mode, so the bar needs its own tone there.
    val dark = colors.surface.luminance() < 0.5f
    val bands = remember(groups) { MainTabGroups.bands(groups) }
    val scrollState = rememberScrollState()

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = CircleShape,
        color = MainTabPalette.barSurface(dark),
        border = BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = if (dark) 0.6f else 0.35f)),
        shadowElevation = 3.dp
    ) {
        BoxWithConstraints {
            val viewportWidth = maxWidth
            Row(
                modifier = Modifier
                    .horizontalScroll(scrollState)
                    .widthIn(min = viewportWidth)
                    .padding(TAB_BAR_PADDING),
                horizontalArrangement = Arrangement.spacedBy(BAND_SPACING, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                bands.forEach { band ->
                    key(band.key ?: "__virtual__", band.startIndex) {
                        GroupBand(
                            band = band,
                            groups = groups,
                            selectedIndex = selectedIndex,
                            dark = dark,
                            mainViewModel = mainViewModel,
                            onTabClick = onTabClick
                        )
                    }
                }
            }
        }
    }
}

/** One category/group: a rounded band at the full height of the strip wrapping all its tabs. */
@Composable
private fun GroupBand(
    band: TabBand,
    groups: List<GroupMapItem>,
    selectedIndex: Int,
    dark: Boolean,
    mainViewModel: MainViewModel,
    onTabClick: (Int) -> Unit
) {
    val shape = RoundedCornerShape(MainTabPalette.BAND_CORNER_DP.dp)
    val groupActive = band.contains(selectedIndex)
    val accentHex = band.colorHex
    Row(
        modifier = Modifier
            .height(BAND_HEIGHT)
            .clip(shape)
            .background(MainTabPalette.bandSurface(dark, accentHex, groupActive))
            .border(
                width = MainTabPalette.bandBorderWidthDp().dp,
                color = MainTabPalette.bandBorder(dark, accentHex),
                shape = shape
            )
            .padding(horizontal = BAND_INNER_HORIZONTAL, vertical = BAND_INNER_VERTICAL),
        horizontalArrangement = Arrangement.spacedBy(TAB_SPACING),
        verticalAlignment = Alignment.CenterVertically
    ) {
        for (index in band.startIndex until band.endIndex) {
            val group = groups[index]
            key(group.id) {
                val serverFlow = remember(group.id, mainViewModel) {
                    mainViewModel.serversForGroup(group.id)
                }
                GroupTabItem(
                    group = group,
                    accentHex = accentHex,
                    selected = index == selectedIndex,
                    dark = dark,
                    serverFlow = serverFlow,
                    onClick = { onTabClick(index) }
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupTabItem(
    group: GroupMapItem,
    accentHex: String?,
    selected: Boolean,
    dark: Boolean,
    serverFlow: StateFlow<List<ServersCache>>,
    onClick: () -> Unit
) {
    // SaeidPG: stable count from setup; see GroupMapItem.serverCount.
    val count = group.serverCount
    val bringIntoView = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val marginPx = with(LocalDensity.current) { SELECTED_TAB_MARGIN.toPx() }

    // Bring the tab in with some room around it so the highlight pill never ends up flush against
    // the band's rounded edge; at the first and last tab the scroll stops at the bar's padding.
    LaunchedEffect(selected) {
        if (selected) {
            val laidOutSize = snapshotFlow { size }.first { it != IntSize.Zero }
            bringIntoView.bringIntoView(
                Rect(-marginPx, 0f, laidOutSize.width + marginPx, laidOutSize.height.toFloat())
            )
        }
    }

    // SaeidPG 2.4.9-Spg9: no per-tab border any more — only the selected tab gets a soft
    // highlight pill over its group's band; inactive tabs stay calm and transparent.
    val tabBackground = MainTabPalette.tabSurface(dark, accentHex, selected)

    // One selectable node: name, count and selected state are announced together.
    Row(
        modifier = Modifier
            .bringIntoViewRequester(bringIntoView)
            .onSizeChanged { size = it },
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier
                .height(TAB_HEIGHT)
                .clip(CircleShape)
                .background(tabBackground)
                .selectable(selected = selected, role = Role.Tab, onClick = onClick)
                .padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // SaeidPG: a tiny accent dot when this subscription's Cloudflare dialMode preset is on.
            if (group.cfDialMode != null) {
                CloudflareDot(group.cfDialMode)
                Spacer(Modifier.width(4.dp))
            }
            Text(
                modifier = Modifier.widthIn(max = TAB_MAX_TEXT_WIDTH),
                text = group.remarks,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = MainTabPalette.titleColor(dark, selected),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            if (count > 0) {
                Spacer(Modifier.width(3.dp))
                Box(
                    modifier = Modifier
                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                        .clip(CircleShape)
                        .background(
                            if (selected) MainTabPalette.activeBadgeBg(dark)
                            else MainTabPalette.inactiveBadgeBg(dark)
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = count.toString(),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                        color = if (selected) MainTabPalette.activeBadgeText(dark) else MainTabPalette.inactiveBadgeText(dark),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
