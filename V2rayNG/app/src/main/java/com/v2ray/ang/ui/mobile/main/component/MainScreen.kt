package com.v2ray.ang.ui.mobile.main.component

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.handler.CloudflareDialModePreset
import com.v2ray.ang.handler.NetworkNameStore
import com.v2ray.ang.ui.mobile.compose.CloudflareDialModeDialog
import com.v2ray.ang.ui.mobile.compose.LocalDarkTheme
import com.v2ray.ang.ui.mobile.compose.NetworkHistoryDialog
import com.v2ray.ang.ui.mobile.compose.QRCodeDialog
import com.v2ray.ang.ui.mobile.compose.SubscriptionUpdateDialog
import com.v2ray.ang.ui.mobile.compose.ThemeManager
import com.v2ray.ang.ui.mobile.main.MainAction
import com.v2ray.ang.vm.MainViewModel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
    mainViewModel: MainViewModel,
    onAction: (MainAction) -> Unit,
    onNavigate: (MainDestination) -> Unit,
) {
    val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
    val groups = uiState.groups
    val isLoading by mainViewModel.isLoading.collectAsStateWithLifecycle()
    val isRunning = uiState.isRunning
    val displayText = mainViewModel.formatStatus(uiState.status)
    val selectedGuid = uiState.selectedGuid
    val doubleColumnDisplay = uiState.doubleColumnDisplay
    // SaeidPG: the selected server's measured delay. The
    // selected server may live in a group other than the one on screen, so read its
    // own group's rows — reading the displayed group's rows shows "—" and hides a
    // measured delay whenever the groups differ.
    val selectedServerGroupId = remember(selectedGuid, groups) {
        mainViewModel.selectedServerGroupId()
    }
    val selectedServerGroupState by remember(selectedServerGroupId) {
        mainViewModel.serverGroupState(selectedServerGroupId ?: uiState.selectedGroupId)
    }.collectAsStateWithLifecycle()
    val selectedServerDelayMillis = selectedServerGroupState.rows
        .firstOrNull { it.guid == selectedGuid }?.testDelayMillis ?: 0L
    val confirmRemove = uiState.confirmRemove
    val shareQRCodeBitmap = uiState.shareQRCodeBitmap

    // PattNG: a move of a profile the storage refused is told once, each refusal by its number, so that one set again
    // right after the last was told is told too; the groups are shown anew, as stored.
    val context = LocalContext.current
    val failureText = stringResource(R.string.toast_failure)
    val moveRefusal = uiState.moveRefusal
    LaunchedEffect(moveRefusal) {
        if (moveRefusal != null) {
            context.toastError(failureText)
            onAction(MainAction.MoveRefusalShown(moveRefusal))
        }
    }

    // SaeidPG: smart select / auto-fallback / Iran preset ask to (re)connect
    // through this counter; RestartService is permission-aware when stopped.
    val connectRequests by mainViewModel.connectRequests.collectAsStateWithLifecycle()
    LaunchedEffect(connectRequests) {
        if (connectRequests > 0) onAction(MainAction.RestartService)
    }


    val isDarkTheme = LocalDarkTheme.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSearch by rememberSaveable { mutableStateOf(false) }
    val searchQuery = uiState.searchQuery
    var showDelAllConfirm by remember { mutableStateOf(false) }
    var showDelDuplicateConfirm by remember { mutableStateOf(false) }
    var showDelInvalidConfirm by remember { mutableStateOf(false) }
    var showSubscriptionUpdateDialog by remember { mutableStateOf(false) }
    // SaeidPG 2.4.9-Spg13: the Network history dialog behind the clock button beside the memory hint chip.
    var showNetworkHistory by rememberSaveable { mutableStateOf(false) }
    // SaeidPG 2.4.9-Spg17: the optional "Show Wi-Fi name" button. The app never asks for Location on its own: only
    // this tap requests the permission (Android needs Location granted and ON to reveal the SSID). Denied or
    // Location off simply leaves the record as plain "Wi-Fi" — no crash, no nagging.
    val wifiNameLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val ssid = if (granted) NetworkNameStore.wifiSsid(context) else null
        if (!ssid.isNullOrBlank()) {
            onAction(MainAction.SaveWifiName(ssid))
        } else {
            Toast.makeText(
                context,
                if (granted) R.string.network_history_wifi_name_unavailable
                else R.string.network_history_wifi_name_denied,
                Toast.LENGTH_SHORT
            ).show()
        }
    }
    val onRequestWifiName: () -> Unit = {
        if (NetworkNameStore.canReadWifiName(context)) {
            val ssid = NetworkNameStore.wifiSsid(context)
            if (!ssid.isNullOrBlank()) {
                onAction(MainAction.SaveWifiName(ssid))
            } else {
                Toast.makeText(context, R.string.network_history_wifi_name_unavailable, Toast.LENGTH_SHORT).show()
            }
        } else {
            wifiNameLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    var showRemoveConfirm by rememberSaveable(stateSaver = ServerDeleteTarget.Saver) {
        mutableStateOf<ServerDeleteTarget?>(null)
    }

    var shareTarget by remember { mutableStateOf<Triple<String, ProfileItem, Boolean>?>(null) }
    val removeServer: (String, String) -> Unit = { guid, profileName ->
        if (confirmRemove) {
            showRemoveConfirm = ServerDeleteTarget(guid, profileName)
        } else {
            onAction(MainAction.RemoveServer(guid))
        }
    }

    val pagerState = rememberPagerState(
        initialPage = 0,
        pageCount = { groups.size.coerceAtLeast(1) }
    )

    LaunchedEffect(groups, uiState.selectedGroupId) {
        if (groups.isEmpty()) return@LaunchedEffect
        val selectedIndex = groups.indexOfFirst { it.id == uiState.selectedGroupId }
            .takeIf { it >= 0 } ?: 0
        if (!pagerState.isScrollInProgress && pagerState.settledPage != selectedIndex) {
            pagerState.scrollToPage(selectedIndex)
        }
    }

    val latestGroups by rememberUpdatedState(groups)
    // SaeidPG 2.4.9-Spg6: height of the bottom column's inner part (connection bar + testing strip when
    // visible, WITHOUT the navigation-bar inset, which the outer column adds). The profile lists pad their
    // bottom by this height + the navigation-bar inset + 16dp breathing room, so the very last card can
    // always be scrolled completely clear above the connection bar and the phone's navigation buttons.
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                val currentGroups = latestGroups
                if (page in currentGroups.indices) {
                    onAction(MainAction.SelectGroup(currentGroups[page].id))
                }
            }
    }

    MainDialogs(
        showDelAllConfirm = showDelAllConfirm,
        onDismissDelAll = { showDelAllConfirm = false },
        onConfirmDelAll = { showDelAllConfirm = false; onAction(MainAction.RemoveAllServers) },
        showDelDuplicateConfirm = showDelDuplicateConfirm,
        onDismissDelDuplicate = { showDelDuplicateConfirm = false },
        onConfirmDelDuplicate = { showDelDuplicateConfirm = false; onAction(MainAction.RemoveDuplicateServers) },
        showDelInvalidConfirm = showDelInvalidConfirm,
        onDismissDelInvalid = { showDelInvalidConfirm = false },
        onConfirmDelInvalid = { showDelInvalidConfirm = false; onAction(MainAction.RemoveInvalidServers) },
        showRemoveConfirm = showRemoveConfirm,
        onDismissRemove = { showRemoveConfirm = null },
        onConfirmRemove = { guid -> showRemoveConfirm = null; onAction(MainAction.RemoveServer(guid)) }
    )

    if (shareTarget != null) {
        val (guid, profile, more) = shareTarget!!
        ShareMethodDialog(
            guid = guid,
            profile = profile,
            more = more,
            onDismiss = { shareTarget = null },
            onAction = onAction,
            onRemove = removeServer,
        )
    }
    if (shareQRCodeBitmap != null) {
        QRCodeDialog(bitmap = shareQRCodeBitmap, onDismiss = { onAction(MainAction.DismissQRCodeDialog) })
    }
    // SaeidPG: the reversible Cloudflare dialMode preset dialog for one config.
    uiState.cloudflareTarget?.let { target ->
        CloudflareDialModeDialog(
            itemName = target.profile.remarks,
            initialEnabled = target.profile.cfDialModeEnabled == true,
            initialMode = target.profile.cfDialModeMode,
            initialIpv6 = target.profile.cfDialModeIpv6,
            initialIpv4 = target.profile.cfDialModeIpv4,
            initialDomain = target.profile.cfDialModeDomain,
            eligible = CloudflareDialModePreset.isEligible(target.profile),
            switchTitle = stringResource(R.string.cloudflare_profile_switch_title),
            switchSummary = stringResource(R.string.cloudflare_profile_switch_summary),
            initialAutoRotateEnabled = target.profile.cfAutoRotateEnabled == true,
            initialAutoRotateMode = target.profile.cfAutoRotateMode,
            initialAutoRotateIntervalMin = target.profile.cfAutoRotateIntervalMin,
            onApplyAutoRotate = { rotEnabled, rotMode, rotInterval ->
                onAction(MainAction.SetCloudflareAutoRotate(target.guid, rotEnabled, rotMode, rotInterval))
            },
            onApply = { enabled, mode, ipv6, ipv4, domain ->
                onAction(MainAction.SetCloudflareDialMode(target.guid, enabled, mode, ipv6, ipv4, domain))
            },
            onDismiss = { onAction(MainAction.DismissCloudflareDialog) },
        )
    }
    if (showSubscriptionUpdateDialog) {
        SubscriptionUpdateDialog(
            onLoadingStateChanged = { loading -> mainViewModel.setLoading(loading) },
            onUpdated = {
                onAction(MainAction.RefreshGroups)
                mainViewModel.refreshSelectedGuid()
            },
            onDismiss = { showSubscriptionUpdateDialog = false }
        )
    }
    // SaeidPG 2.4.9-Spg13: the Network Memory history — filter by network type, tap a record to select its config
    // (no automatic connect/disconnect), or clear it after a simple confirmation.
    if (showNetworkHistory) {
        NetworkHistoryDialog(
            items = uiState.networkHistory,
            onSelect = { guid ->
                showNetworkHistory = false
                onAction(MainAction.SelectServer(guid))
            },
            onClear = { onAction(MainAction.ClearNetworkMemoryHistory) },
            onRequestWifiName = onRequestWifiName,
            onDismiss = { showNetworkHistory = false },
        )
    }

    // SaeidPG: the overflow menu's actions for the top bar and the More menu.
    val onMoreMenuAction: (MainMoreMenuAction) -> Unit = { action ->
        when (action) {
            MainMoreMenuAction.RestartService -> onAction(MainAction.RestartService)
            MainMoreMenuAction.DeleteAll -> showDelAllConfirm = true
            MainMoreMenuAction.DeleteDuplicate -> showDelDuplicateConfirm = true
            MainMoreMenuAction.DeleteInvalid -> showDelInvalidConfirm = true
            MainMoreMenuAction.ExportAll -> onAction(MainAction.ExportAll)
            MainMoreMenuAction.LocateSelected -> onAction(MainAction.LocateSelectedServer)
            MainMoreMenuAction.SortByTestResults -> onAction(MainAction.SortByTestResults)
            MainMoreMenuAction.SortBySpeedScore -> onAction(MainAction.SortBySpeedScore)
            MainMoreMenuAction.TestAll -> onAction(MainAction.TestAllServers)
            MainMoreMenuAction.TestAllRealPing -> onAction(MainAction.TestRealAllServers)
            MainMoreMenuAction.SmartSelect -> onAction(MainAction.SmartSelect)
            MainMoreMenuAction.Diagnostics -> onNavigate(MainDestination.Diagnostics)
            MainMoreMenuAction.SpeedTest -> onNavigate(MainDestination.SpeedTest)
            MainMoreMenuAction.CleanIpScanner -> onNavigate(MainDestination.CleanIpScanner)
            MainMoreMenuAction.IranPresetToggle -> onAction(MainAction.ToggleIranPreset)
            // SaeidPG 2.4.9-Spg8: update the active subscription (or all when "All" is selected)
            // immediately — no confirmation popup; the result toast and progress line report it.
            MainMoreMenuAction.UpdateSubscriptions -> onAction(MainAction.UpdateSubscriptions)
            MainMoreMenuAction.UpdateSubscriptionsMore -> showSubscriptionUpdateDialog = true
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            MainDrawerContent(
                drawerState = drawerState,
                onNavigate = { route ->
                    scope.launch { drawerState.close() }
                    onNavigate(route)
                }
            )
        }
    ) {
        Box(Modifier.fillMaxSize()) {
        Scaffold(
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets,
            topBar = {
                MainTopBar(
                    isLoading = isLoading,
                    showSearch = showSearch,
                    searchQuery = searchQuery,
                    onSearchQueryChange = { onAction(MainAction.Search(it)) },
                    onSearchClose = {
                        onAction(MainAction.Search(""))
                        showSearch = false
                    },
                    onSearchToggle = { show: Boolean -> showSearch = show },
                    onMenuClick = { scope.launch { drawerState.open() } },
                    isFavoritesActive = uiState.selectedGroupId == AppConfig.FAVORITES_GROUP_ID,
                    favoriteCount = uiState.favoriteGuids.size,
                    onFavoritesClick = { onAction(MainAction.ToggleFavoritesView) },
                    onAction = onAction,
                    onMoreMenuAction = { action ->
                        when (action) {
                            MainMoreMenuAction.RestartService -> onAction(MainAction.RestartService)
                            MainMoreMenuAction.DeleteAll -> showDelAllConfirm = true
                            MainMoreMenuAction.DeleteDuplicate -> showDelDuplicateConfirm = true
                            MainMoreMenuAction.DeleteInvalid -> showDelInvalidConfirm = true
                            MainMoreMenuAction.ExportAll -> onAction(MainAction.ExportAll)
                            MainMoreMenuAction.LocateSelected -> onAction(MainAction.LocateSelectedServer)
                            MainMoreMenuAction.SortByTestResults -> onAction(MainAction.SortByTestResults)
                            MainMoreMenuAction.SortBySpeedScore -> onAction(MainAction.SortBySpeedScore)
                            MainMoreMenuAction.TestAll -> onAction(MainAction.TestAllServers)
                            MainMoreMenuAction.TestAllRealPing -> onAction(MainAction.TestRealAllServers)
                            MainMoreMenuAction.SmartSelect -> onAction(MainAction.SmartSelect)
                            MainMoreMenuAction.Diagnostics -> onNavigate(MainDestination.Diagnostics)
                            MainMoreMenuAction.SpeedTest -> onNavigate(MainDestination.SpeedTest)
                            MainMoreMenuAction.CleanIpScanner -> onNavigate(MainDestination.CleanIpScanner)
                            MainMoreMenuAction.IranPresetToggle -> onAction(MainAction.ToggleIranPreset)
                            // SaeidPG 2.4.9-Spg8: immediate update, no confirmation popup.
                            MainMoreMenuAction.UpdateSubscriptions -> onAction(MainAction.UpdateSubscriptions)
                            MainMoreMenuAction.UpdateSubscriptionsMore -> showSubscriptionUpdateDialog = true
                        }
                    }
                )
            },
            floatingActionButton = {},
        ) { innerPadding ->
            val layoutDirection = LocalLayoutDirection.current
            val bottomColumnHeight = with(LocalDensity.current) { bottomBarHeightPx.toDp() }
            val navigationBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val listBottomInset = MainListInset
                .bottomPaddingDp(bottomColumnHeight.value, navigationBarBottom.value)
                .dp

            Box(Modifier.fillMaxSize()) {
                if (groups.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            // No bottom padding: the lists run behind the floating connection bar.
                            .padding(
                                start = innerPadding.calculateStartPadding(layoutDirection),
                                top = innerPadding.calculateTopPadding(),
                                end = innerPadding.calculateEndPadding(layoutDirection)
                            )
                    ) {
                        if (groups.size > 1) {
                            GroupTabBar(
                                groups = groups,
                                selectedTabIndex = pagerState.currentPage.coerceIn(0, groups.lastIndex),
                                mainViewModel = mainViewModel,
                                onTabClick = { targetIndex ->
                                    scope.launch {
                                        pagerState.navigateToPageOptimized(
                                            targetPage = targetIndex,
                                            animateAdjacentPage = true
                                        )
                                    }
                                }
                            )
                        }

                        // SaeidPG: always-visible active-config bar under the group
                        // tabs; tapping it jumps to the selected config's group and
                        // row, see ActiveConfigBar.
                        ActiveConfigBar(
                            selectedServerRemarks = uiState.selectedServerRemarks,
                            selectedSubscriptionRemarks = uiState.selectedSubscriptionRemarks,
                            onGoToActiveConfig = { onAction(MainAction.LocateSelectedServer) },
                            // SaeidPG 2.4.9-Spg12: the subtle Network Memory hint; a tap selects that config by hand.
                            memoryHint = uiState.networkMemoryHint,
                            onPickMemoryHint = { guid -> onAction(MainAction.SelectServer(guid)) },
                            // SaeidPG 2.4.9-Spg13: the clock button beside the hint chip opens the Network history.
                            historyCount = uiState.networkHistory.size,
                            onOpenHistory = { showNetworkHistory = true }
                        )

                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.weight(1f),
                            userScrollEnabled = true,
                            beyondViewportPageCount = 1,
                            key = { page -> groups.getOrNull(page)?.id ?: "group-page-$page" }
                        ) { page ->
                            val group = groups.getOrNull(page) ?: return@HorizontalPager

                            GroupPagerPage(
                                groupId = group.id,
                                mainViewModel = mainViewModel,
                                selectedGuid = selectedGuid,
                                locateTarget = uiState.locateTarget,
                                doubleColumnDisplay = doubleColumnDisplay,
                                searchQuery = searchQuery,
                                onSelectServer = { guid -> onAction(MainAction.SelectServer(guid)) },
                                onEditServer = { guid, profile -> onAction(MainAction.EditServer(guid, profile)) },
                                onShareServer = { guid, profile ->
                                    shareTarget = Triple(guid, profile, false)
                                },
                                onMoreServer = { guid, profile ->
                                    shareTarget = Triple(guid, profile, true)
                                },
                                onRemoveServer = removeServer,
                                favoriteCount = uiState.favoriteGuids.size,
                                contentPadding = PaddingValues(
                                    start = 0.dp,
                                    top = 0.dp,
                                    end = 0.dp,
                                    bottom = listBottomInset
                                )
                            )
                        }
                    }
                }
            }
        }
        // SaeidPG 2.4.9-Spg5: while a delay test runs, the testing progress strip sits directly above the
        // connection bar in the same bottom column (the old floating pill overlapped the bar's top edge and
        // the test report). Partial results are kept, see MainViewModel.cancelAllPing.
        val testingState = remember(uiState.isTesting, uiState.status) {
            testingStripState(uiState.isTesting, uiState.status)
        }
        // SaeidPG 2.4.9-Spg7: the dock behind the connection bar and the navigation buttons is a fully
        // opaque surface spanning to the bottom edge of the screen (nav-bar inset included), with a
        // subtle 1dp top hairline, so the list cleanly scrolls behind a solid dock and no ghost card
        // text ever shows behind "Not connected" or behind the Android 3-button navigation bar.
        // SaeidPG 2.4.9-Spg6: the navigation-bar inset sits on the outer column; the inner column (top
        // hairline + bar + testing strip) is what gets measured, and MainListInset adds the nav inset and
        // 16dp breathing room on top of that measurement, so nothing is counted twice and the last card
        // always clears the dock.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MainBottomDockPalette.surface(isDarkTheme))
                .windowInsetsPadding(WindowInsets.navigationBars),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { bottomBarHeightPx = it.height },
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(MainBottomDockPalette.DIVIDER_HEIGHT_DP.dp)
                        .background(MainBottomDockPalette.divider(isDarkTheme))
                )
                if (testingState.visible) {
                    TestingProgressStrip(
                        state = testingState,
                        onStop = { onAction(MainAction.StopTest) },
                    )
                }
                MainBottomBar(
                    displayText = displayText,
                    isRunning = isRunning,
                    isDarkTheme = isDarkTheme,
                    onAction = onAction,
                    connectionState = connectionBarState(isRunning, uiState.status),
                )
            }
        }
        }
    }
}

/**
 * SaeidPG 2.4.9-Spg6: the bottom padding of the profile lists on the main screen — the measured height of the
 * bottom column (connection bar + testing strip when visible), plus the navigation-bar inset, plus
 * [BREATHING_ROOM_DP] so the very last card scrolls completely clear above the bar and the phone's navigation
 * buttons. Pure, unit-tested in MainListPaddingTest.
 */
internal object MainListInset {
    const val BREATHING_ROOM_DP = 16

    fun bottomPaddingDp(bottomColumnHeightDp: Float, navigationBarDp: Float): Float {
        val column = if (bottomColumnHeightDp > 0f) bottomColumnHeightDp else 0f
        val nav = if (navigationBarDp > 0f) navigationBarDp else 0f
        return column + nav + BREATHING_ROOM_DP
    }
}
