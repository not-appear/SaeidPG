package com.v2ray.ang.ui.mobile.main.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.core.AetherCore
import com.v2ray.ang.core.PsiphonChain
import com.v2ray.ang.dto.LocateTarget
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.ServersCache
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.extension.moveItem
import com.v2ray.ang.extension.nullIfBlank
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.CloudflareDialModePreset
import com.v2ray.ang.ui.mobile.compose.CloudflareBadge
import com.v2ray.ang.ui.mobile.compose.FavoriteStarButton
import com.v2ray.ang.ui.mobile.compose.ReorderableGridItem
import com.v2ray.ang.ui.mobile.compose.ReorderableListItem
import com.v2ray.ang.ui.mobile.compose.colorConfigType
import com.v2ray.ang.ui.mobile.compose.colorPing
import com.v2ray.ang.ui.mobile.compose.colorPingRed
import com.v2ray.ang.ui.mobile.compose.cloudflareAccent
import com.v2ray.ang.ui.mobile.compose.verticalScrollbar
import com.v2ray.ang.ui.mobile.ActiveBadge
import com.v2ray.ang.ui.mobile.SpeedHistoryBadge
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.vm.MainViewModel
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import sh.calvin.reorderable.rememberReorderableLazyListState
import kotlin.math.abs

internal data class ServerRowUiModel(
    val guid: String,
    val profile: ProfileItem,
    val remarks: String,
    val statistics: String,
    val typeDescription: String,
    val testDelayMillis: Long,
    val subscriptionBadge: String,
    /** SaeidPG: whether the config is starred into the virtual Favorites group. */
    val isFavorite: Boolean = false,
    /** SaeidPG: whether the config already has speed-test history. */
    val hasSpeedTestHistory: Boolean = false,
    /** SaeidPG: the config's best speed-test total score, for its badge. */
    val speedTestScore: Int? = null,
    /** SaeidPG: the active Cloudflare dialMode mode ("IPV4_DECOY" / "IPV6_OOB"), or null when the preset is off. */
    val cfDialMode: String? = null,
)

internal data class ServerGroupUiState(
    val servers: List<ServersCache> = emptyList(),
    val rows: List<ServerRowUiModel> = emptyList(),
    val isFiltered: Boolean = false,
) {
    fun canReorder(groupId: String, searchQuery: String): Boolean =
        // SaeidPG: "All" and Favorites are virtual views; neither reorders by drag.
        groupId.isNotEmpty() && groupId != AppConfig.FAVORITES_GROUP_ID &&
            searchQuery.isEmpty() && !isFiltered

    fun moveServer(fromGuid: String, toGuid: String): ServerGroupUiState? {
        if (isFiltered) return null
        val from = servers.indexOfFirst { it.guid == fromGuid }
        val to = servers.indexOfFirst { it.guid == toGuid }
        if (from == to || from < 0 || to < 0) return null
        return ServerGroupUiState(
            servers = servers.toMutableList().apply { moveItem(from, to) },
            rows = rows.toMutableList().apply { moveItem(from, to) }
        )
    }
}

internal fun buildServerRowUiModel(
    server: ServersCache,
    subscriptionRemarks: String,
    aetherProtocolLabel: (AetherProtocol) -> String = AetherProtocol::name,
    isFavorite: Boolean = false,
    hasSpeedTestHistory: Boolean = false,
    speedTestScore: Int? = null,
): ServerRowUiModel {
    val profile = server.profile
    return ServerRowUiModel(
        guid = server.guid,
        profile = profile,
        remarks = profile.remarks,
        statistics = profile.description.nullIfBlank()
            ?: AngConfigManager.generateDescription(profile),
        typeDescription = serverProtocolDescription(profile, aetherProtocolLabel),
        testDelayMillis = server.testDelayMillis,
        subscriptionBadge = subscriptionRemarks.firstOrNull()?.toString().orEmpty(),
        isFavorite = isFavorite,
        hasSpeedTestHistory = hasSpeedTestHistory,
        speedTestScore = speedTestScore,
        cfDialMode = CloudflareDialModePreset.activeMode(profile),
    )
}

/**
 * The type of [profile] as its row names it; an Aether profile's WARP protocol is named by [aetherProtocolLabel], as
 * the editor names it, see [aetherProtocolLabels].
 */
internal fun serverProtocolDescription(
    profile: ProfileItem,
    aetherProtocolLabel: (AetherProtocol) -> String = AetherProtocol::name,
): String {
    if (profile.configType.isComplexType()) return profile.configType.name
    val parts = mutableListOf(profile.configType.name)
    if (profile.configType == EConfigType.AETHER) {
        // The tunnel from the outside in, so a profile that runs Psiphon or Tor alone is not named after a WARP protocol it never opens.
        // SaeidPG 2.4.9-Spg10: the path names Psiphon's exit country itself — "PSIPHON (US)", or "PSIPHON (Auto)" for Any country.
        // SaeidPG 2.4.9-Spg11: with a Psiphon carrier in the path the row reads "AETHER → PSIPHON (Auto)" — the WARP
        // protocol between the type and the carrier is left out — so the exit country (Auto)/(US) is never cut to
        // "(Au..." on the phone card (it used to read "AETHER / MASQUE → PSIPHON (Auto)", 32 characters).
        val core = AetherCore.of(profile)
        val path = core.path(aetherProtocolLabel)
        val hasPsiphon = path.any { it.startsWith("PSIPHON") }
        if (hasPsiphon) {
            val protocolLabel = aetherProtocolLabel(core.protocol)
            val compactPath = path.filterNot { it == protocolLabel }
            parts.clear()
            parts.add("AETHER → " + compactPath.joinToString(" → "))
        } else {
            parts.add(path.joinToString(" → "))
        }
    }
    profile.network?.let { network ->
        if (network.isNotBlank() && !network.equals("tcp", ignoreCase = true)) {
            parts.add(network)
        }
    }
    profile.security?.let { security ->
        if (security.isNotBlank()) {
            parts.add(
                if (profile.insecure == true && security.equals("tls", ignoreCase = true)) {
                    "$security insecure"
                } else {
                    security
                }
            )
        }
    }
    val base = parts.joinToString(" / ")
    // SaeidPG 2.4.9-Spg9: a regular config with Chain through Psiphon on shows the carrier after
    // its transport, with the exit country when one is chosen: "VLESS / ws / tls → PSIPHON (DE)".
    return if (profile.configType != EConfigType.AETHER && PsiphonChain.isActive(profile)) {
        "$base → ${PsiphonChain.withRegionLabel("PSIPHON", profile.psiphonChainRegion)}"
    } else {
        base
    }
}

/**
 * The names the editor's protocol list gives the WARP protocols, [labels] beside the [values] a profile stores, as a
 * lookup for [serverProtocolDescription]; a protocol the list lacks keeps its own name.
 */
internal fun aetherProtocolLabels(labels: List<String>, values: List<String>): (AetherProtocol) -> String =
    { protocol -> labels.getOrNull(values.indexOf(protocol.type)) ?: protocol.name }

@Composable
fun GroupPagerPage(
    groupId: String,
    mainViewModel: MainViewModel,
    selectedGuid: String?,
    locateTarget: LocateTarget?,
    doubleColumnDisplay: Boolean,
    searchQuery: String,
    onSelectServer: (String) -> Unit,
    onEditServer: (String, ProfileItem) -> Unit,
    onShareServer: (String, ProfileItem) -> Unit,
    onMoreServer: (String, ProfileItem) -> Unit,
    onRemoveServer: (String, String) -> Unit,
    contentPadding: PaddingValues,
    // SaeidPG: how many favorites exist at all, for the Favorites empty state
    // (a search filtering every favorite out is not "no favorites yet").
    favoriteCount: Int = 0
) {
    val groupStateFlow = remember(groupId) {
        mainViewModel.serverGroupState(groupId)
    }
    val groupState by groupStateFlow.collectAsStateWithLifecycle()
    val canReorder = groupState.canReorder(groupId, searchQuery)
    val groupLocateTarget = locateTarget?.takeIf { it.groupId == groupId }
    val actions = remember(
        onSelectServer,
        onEditServer,
        onShareServer,
        onMoreServer,
        onRemoveServer,
        mainViewModel,
    ) {
        ServerRowActions(
            select = onSelectServer,
            edit = onEditServer,
            share = onShareServer,
            more = onMoreServer,
            remove = onRemoveServer,
            toggleFavorite = { guid -> mainViewModel.onAction(MainAction.ToggleFavorite(guid)) },
        )
    }

    // SaeidPG: the Favorites empty state, before anything is starred.
    if (groupId == AppConfig.FAVORITES_GROUP_ID && favoriteCount == 0 && searchQuery.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .padding(horizontal = 32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.favorites_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    ServerListPage(
        rows = groupState.rows,
        selectedGuid = selectedGuid,
        locateTarget = groupLocateTarget,
        canReorder = canReorder,
        doubleColumnDisplay = doubleColumnDisplay,
        actions = actions,
        onLocateHandled = { groupLocateTarget?.let { mainViewModel.onAction(MainAction.LocateHandled(it)) } },
        onMoveServer = { from, to ->
            mainViewModel.onAction(MainAction.MoveServer(groupId, from, to))
        },
        contentPadding = contentPadding
    )
}

private class ServerRowActions(
    val select: (String) -> Unit,
    val edit: (String, ProfileItem) -> Unit,
    val share: (String, ProfileItem) -> Unit,
    val more: (String, ProfileItem) -> Unit,
    val remove: (String, String) -> Unit,
    val toggleFavorite: (String) -> Unit,
)

@Composable
private fun ServerListPage(
    rows: List<ServerRowUiModel>,
    selectedGuid: String?,
    locateTarget: LocateTarget?,
    canReorder: Boolean,
    doubleColumnDisplay: Boolean,
    actions: ServerRowActions,
    onLocateHandled: () -> Unit,
    onMoveServer: (String, String) -> Unit,
    contentPadding: PaddingValues
) {
    fun move(from: Any?, to: Any?) {
        if (from is String && to is String) onMoveServer(from, to)
    }

    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    if (doubleColumnDisplay) {
        val reorderableGridState = if (canReorder) {
            rememberReorderableLazyGridState(gridState) { from, to ->
                move(from.key, to.key)
            }
        } else null

        LocateTargetEffect(locateTarget, rows, gridState, onLocateHandled)

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            state = gridState,
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollbar(gridState),
            contentPadding = contentPadding
        ) {
            itemsIndexed(items = rows, key = { _, item -> item.guid }) { _, row ->
                val content: @Composable () -> Unit = {
                    ServerItemColumn(
                        row = row,
                        isSelected = row.guid == selectedGuid,
                        doubleColumnDisplay = true,
                        actions = actions
                    )
                }
                if (canReorder && reorderableGridState != null) {
                    ReorderableItem(
                        reorderableGridState,
                        key = row.guid
                    ) { isDragging ->
                        ReorderableGridItem(
                            scope = this,
                            isDragging = isDragging
                        ) { content() }
                    }
                } else {
                    content()
                }
            }
        }
    } else {
        val reorderableState = if (canReorder) {
            rememberReorderableLazyListState(listState) { from, to ->
                move(from.key, to.key)
            }
        } else null

        LocateTargetEffect(locateTarget, rows, listState, onLocateHandled)

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollbar(listState),
            contentPadding = contentPadding
        ) {
            itemsIndexed(items = rows, key = { _, item -> item.guid }) { _, row ->
                if (canReorder && reorderableState != null) {
                    ReorderableItem(
                        reorderableState,
                        key = row.guid
                    ) { isDragging ->
                        val itemScope = this
                        // ReorderableItem is a Box, so a bare divider would be drawn over the top of the
                        // row (including the first one); the Column puts it below the row instead.
                        Column {
                            ReorderableListItem(
                                scope = itemScope,
                                isDragging = isDragging
                            ) {
                                ServerItemRow(
                                    row = row,
                                    isSelected = row.guid == selectedGuid,
                                    actions = actions
                                )
                            }
                        }
                    }
                } else {
                    ServerItemRow(
                        row = row,
                        isSelected = row.guid == selectedGuid,
                        actions = actions
                    )
                }
            }
        }
    }
}

@Composable
private fun LocateTargetEffect(
    target: LocateTarget?,
    rows: List<ServerRowUiModel>,
    state: LazyListState,
    onHandled: () -> Unit,
) {
    if (target == null) return
    LaunchedEffect(target, rows) {
        val index = rows.indexOfFirst { it.guid == target.serverGuid }
        if (index < 0) return@LaunchedEffect
        val offset = if (index == 0) 0 else -state.layoutInfo.viewportSize.height / 3
        state.scrollToItem(index, offset)
        onHandled()
    }
}

@Composable
private fun LocateTargetEffect(
    target: LocateTarget?,
    rows: List<ServerRowUiModel>,
    state: LazyGridState,
    onHandled: () -> Unit,
) {
    if (target == null) return
    LaunchedEffect(target, rows) {
        val index = rows.indexOfFirst { it.guid == target.serverGuid }
        if (index < 0) return@LaunchedEffect
        val offset = if (index == 0) 0 else -state.layoutInfo.viewportSize.height / 3
        state.scrollToItem(index, offset)
        onHandled()
    }
}

@Composable
private fun ServerItemRow(
    row: ServerRowUiModel,
    isSelected: Boolean,
    actions: ServerRowActions
) {
    ServerListItem(
        row = row,
        isSelected = isSelected,
        doubleColumnDisplay = false,
        actions = actions
    )
}

@Composable
private fun ServerItemColumn(
    row: ServerRowUiModel,
    isSelected: Boolean,
    doubleColumnDisplay: Boolean,
    actions: ServerRowActions
) {
    Column {
        ServerListItem(
            row = row,
            isSelected = isSelected,
            doubleColumnDisplay = doubleColumnDisplay,
            actions = actions
        )
    }
}

/**
 * SaeidPG 2.4.9-Spg5: fixed card metrics so every card has exactly the same height in both layouts and
 * rows line up identically — a 1-line title or a 2-line one, with or without a CF/Score/ping badge.
 */
internal object ServerCardLayout {
    const val GRID_HEIGHT_DP = 112
    const val SINGLE_HEIGHT_DP = 104
    const val TITLE_MAX_LINES = 1
    const val SUBTITLE_MAX_LINES = 1

    fun heightDp(doubleColumnDisplay: Boolean): Int =
        if (doubleColumnDisplay) GRID_HEIGHT_DP else SINGLE_HEIGHT_DP
}

@Composable
private fun ServerListItem(
    row: ServerRowUiModel,
    isSelected: Boolean,
    doubleColumnDisplay: Boolean,
    actions: ServerRowActions
) {
    val testResult = if (row.testDelayMillis == 0L) {
        ""
    } else {
        stringResource(R.string.server_test_delay_value, row.testDelayMillis)
    }
    val selectedStateDescription = if (isSelected) {
        stringResource(R.string.acc_selected_server)
    } else {
        null
    }
    // SaeidPG 2.4.9-Spg5: every card has a fixed uniform height in its layout (1-column and 2-column):
    // the title is one ellipsized line, rows are distributed with Arrangement.SpaceBetween, Active lives
    // in the bottom row (never crushing the title), and the full latency ("308 ms") keeps its room on
    // the right. AMOLED Emerald is reserved for LIVE / CONNECTED: the active card keeps only its subtle
    // emerald border/stripe, the Active pill is a calm dark chip with a small dot, and latency is a
    // neutral chip with a small semantic dot. A Cloudflare preset card keeps its amber/cyan accent.
    val colors = MaterialTheme.colorScheme
    val cfMode = row.cfDialMode
    val cfAccent = cfMode?.let { cloudflareAccent(it) }
    val cardShape = RoundedCornerShape(14.dp)
    val cardHeight = ServerCardLayout.heightDp(doubleColumnDisplay).dp
    val horizontalMargin = if (doubleColumnDisplay) 4.dp else 12.dp
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalMargin, vertical = 4.dp)
            .height(cardHeight)
            .clip(cardShape)
            .background(if (isSelected) colors.primary.copy(alpha = 0.08f) else colors.surfaceContainer)
            .then(if (cfAccent != null) Modifier.background(cfAccent.copy(alpha = 0.08f)) else Modifier)
            .border(
                width = 1.dp,
                color = when {
                    isSelected -> colors.primary.copy(alpha = 0.5f)
                    cfAccent != null -> cfAccent.copy(alpha = 0.55f)
                    else -> colors.outlineVariant.copy(alpha = 0.75f)
                },
                shape = cardShape
            )
            .semantics {
                if (selectedStateDescription != null) {
                    stateDescription = selectedStateDescription
                }
            }
            .clickable { actions.select(row.guid) }
    ) {
        Box(
            Modifier
                .width(4.dp)
                .fillMaxHeight()
                .padding(vertical = 12.dp)
        ) {
            if (isSelected || cfAccent != null) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(cfAccent ?: colors.primary)
                )
            }
        }
        if (doubleColumnDisplay) {
            ServerCardGridBody(row, isSelected, testResult, cfMode, actions)
        } else {
            ServerCardRowBody(row, isSelected, testResult, cfMode, actions)
        }
    }
}

/** 1-column card body: spacious 3 rows (title + actions, source + address, CF + protocol + badges). */
@Composable
private fun RowScope.ServerCardRowBody(
    row: ServerRowUiModel,
    isSelected: Boolean,
    testResult: String,
    cfMode: String?,
    actions: ServerRowActions,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.remarks,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge.copy(
                    lineBreak = LineBreak.Paragraph,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                ),
                maxLines = ServerCardLayout.TITLE_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
            if (isSelected) {
                ActiveBadge()
                Spacer(Modifier.width(4.dp))
            }
            FavoriteStarButton(
                isFavorite = row.isFavorite,
                onToggle = { actions.toggleFavorite(row.guid) }
            )
            IconButton(onClick = { actions.share(row.guid, row.profile) }, Modifier.size(36.dp)) {
                Icon(
                    painterResource(R.drawable.ic_share_24dp),
                    stringResource(R.string.title_configuration_share),
                    Modifier.size(24.dp),
                    tint = colors.onSurfaceVariant
                )
            }
            IconButton(onClick = { actions.edit(row.guid, row.profile) }, Modifier.size(36.dp)) {
                Icon(
                    painterResource(R.drawable.ic_edit_24dp),
                    stringResource(R.string.acc_edit),
                    Modifier.size(24.dp),
                    tint = colors.onSurfaceVariant
                )
            }
            IconButton(onClick = { actions.remove(row.guid, row.remarks) }, Modifier.size(36.dp)) {
                Icon(
                    painterResource(R.drawable.ic_delete_24dp),
                    stringResource(R.string.acc_delete),
                    Modifier.size(24.dp),
                    tint = colors.onSurfaceVariant
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (row.subscriptionBadge.isNotBlank()) {
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceContainerHighest), Alignment.Center
                ) {
                    Text(
                        row.subscriptionBadge.uppercase(),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(6.dp))
            }
            Text(
                row.statistics,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
                maxLines = ServerCardLayout.SUBTITLE_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (cfMode != null) {
                CloudflareBadge(cfMode)
                Spacer(Modifier.width(6.dp))
            }
            Text(
                row.typeDescription,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = colorConfigType,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (row.hasSpeedTestHistory) {
                Spacer(Modifier.width(6.dp))
                SpeedHistoryBadge(row.speedTestScore)
            }
            if (testResult.isNotBlank()) {
                Spacer(Modifier.width(6.dp))
                LatencyChip(testResult, row.testDelayMillis, compact = false)
            }
        }
    }
}

/** 2-column card body: fixed 3 rows — title + star/⋮, protocol + CF/source, Active + Score + full latency. */
@Composable
private fun RowScope.ServerCardGridBody(
    row: ServerRowUiModel,
    isSelected: Boolean,
    testResult: String,
    cfMode: String?,
    actions: ServerRowActions,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 7.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Top row: the config title takes the full width; only the compact star and ⋮ sit beside it
        // (no Active pill here, so the title is never crushed to "ra / ...").
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.remarks,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium.copy(
                    lineBreak = LineBreak.Paragraph,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                ),
                maxLines = ServerCardLayout.TITLE_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
            FavoriteStarButton(
                isFavorite = row.isFavorite,
                onToggle = { actions.toggleFavorite(row.guid) },
                buttonSize = 30.dp,
                iconSize = 19.dp,
            )
            IconButton(onClick = { actions.more(row.guid, row.profile) }, Modifier.size(30.dp)) {
                Icon(
                    painterResource(R.drawable.ic_more_vert_24dp),
                    stringResource(R.string.acc_more),
                    Modifier.size(20.dp),
                    tint = colors.onSurfaceVariant
                )
            }
        }
        // Middle row: protocol in muted cool gray + optional compact CF pill / source badge.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (row.subscriptionBadge.isNotBlank()) {
                Box(
                    Modifier
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceContainerHighest), Alignment.Center
                ) {
                    Text(
                        row.subscriptionBadge.uppercase(),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
            Text(
                row.typeDescription,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = colorConfigType,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (cfMode != null) {
                Spacer(Modifier.width(4.dp))
                CloudflareBadge(cfMode, compact = true)
            }
        }
        // Bottom row: Active badge on the left only when active, compact Score and the full latency on
        // the right (never truncated: no weighted sibling can squeeze it).
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (isSelected) {
                ActiveBadge(compact = true)
            }
            Spacer(Modifier.weight(1f))
            if (row.hasSpeedTestHistory) {
                SpeedHistoryBadge(row.speedTestScore, compact = true)
                if (testResult.isNotBlank()) Spacer(Modifier.width(4.dp))
            }
            if (testResult.isNotBlank()) {
                LatencyChip(testResult, row.testDelayMillis, compact = true)
            }
        }
    }
}

/** SaeidPG 2.4.9-Spg5: subtle dark chip with a small semantic dot + crisp neutral latency text. */
@Composable
private fun LatencyChip(testResult: String, delayMillis: Long, compact: Boolean) {
    val colors = MaterialTheme.colorScheme
    val dotColor = if (delayMillis < 0L) colorPingRed else colorPing
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .padding(horizontal = if (compact) 5.dp else 7.dp, vertical = if (compact) 1.dp else 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(if (compact) 5.dp else 6.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(if (compact) 3.dp else 4.dp))
        Text(
            testResult,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
            maxLines = 1,
            softWrap = false
        )
    }
}

internal suspend fun PagerState.navigateToPageOptimized(
    targetPage: Int,
    animateAdjacentPage: Boolean = true
) {
    if (pageCount <= 0) return
    val target = targetPage.coerceIn(0, pageCount - 1)
    val current = settledPage.coerceIn(0, pageCount - 1)
    if (target == current) return

    if (abs(target - current) == 1 && animateAdjacentPage) {
        animateScrollToPage(target)
    } else {
        scrollToPage(target)
    }
}
