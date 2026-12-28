package com.v2ray.ang.ui.mobile.main.component

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.ui.mobile.compose.FavoritesViewButton
import com.v2ray.ang.ui.mobile.compose.verticalScrollbar
import com.v2ray.ang.ui.mobile.main.MainAction

/**
 * SaeidPG: the widths the main top bar lays out with. At a 360dp phone width the hamburger, the title and the five
 * action icons (donate, search, favorites, add, more) must fit on one line; with the compact 40dp buttons the bar
 * needs [requiredWidthDp] = 40 + 5×40 + 74 (the estimated width of "SaeidPG" in 19sp bold) + 16 (M3 padding) = 330dp,
 * leaving 30dp of slack at 360dp. Covered by MainTopBarLayoutTest.
 */
internal object MainTopBarLayout {
    const val ACTION_BUTTON_DP = 40
    const val NAVIGATION_BUTTON_DP = 40
    const val ACTION_COUNT = 5
    const val TITLE_ESTIMATE_DP = 74
    const val HORIZONTAL_PADDING_DP = 16

    fun requiredWidthDp(titleWidthDp: Int = TITLE_ESTIMATE_DP): Int =
        NAVIGATION_BUTTON_DP + ACTION_COUNT * ACTION_BUTTON_DP + titleWidthDp + HORIZONTAL_PADDING_DP

    fun fitsAt(widthDp: Int, titleWidthDp: Int = TITLE_ESTIMATE_DP): Boolean =
        requiredWidthDp(titleWidthDp) <= widthDp
}

@Composable
private fun MainTopBarIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(MainTopBarLayout.ACTION_BUTTON_DP.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
fun MainTopBar(
    isLoading: Boolean,
    showSearch: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onSearchClose: () -> Unit,
    onSearchToggle: (Boolean) -> Unit,
    onMenuClick: () -> Unit,
    onDonateClick: () -> Unit,
    // SaeidPG: the star beside search, see FavoritesViewButton.
    isFavoritesActive: Boolean,
    favoriteCount: Int,
    onFavoritesClick: () -> Unit,
    onAction: (MainAction) -> Unit,
    onMoreMenuAction: (MainMoreMenuAction) -> Unit
) {
    var showImportMenu by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val importMenuScrollState = rememberScrollState()
    val moreMenuScrollState = rememberScrollState()
    val statusBarHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarHeight = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val maxMenuHeight = LocalConfiguration.current.screenHeightDp.dp - statusBarHeight - navBarHeight - 20.dp

    AppTopBar(
        title = stringResource(R.string.app_name),
        onBackClick = {},
        isLoading = isLoading,
        isSearchActive = showSearch,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        onSearchClose = onSearchClose,
        searchPlaceholder = stringResource(R.string.menu_item_search),
        navigationIcon = {
            if (showSearch) {
                MainTopBarIconButton(
                    iconRes = R.drawable.ic_arrow_back_24dp,
                    contentDescription = stringResource(R.string.acc_back),
                    onClick = onSearchClose,
                    modifier = Modifier.size(MainTopBarLayout.NAVIGATION_BUTTON_DP.dp),
                )
            } else {
                MainTopBarIconButton(
                    iconRes = R.drawable.ic_menu_24dp,
                    contentDescription = stringResource(R.string.acc_open_menu),
                    onClick = onMenuClick,
                    modifier = Modifier.size(MainTopBarLayout.NAVIGATION_BUTTON_DP.dp),
                )
            }
        },
        actions = {
            if (!showSearch) {
                // PattNG: Donate stands between the title and the search button.
                MainTopBarIconButton(
                    iconRes = R.drawable.ic_donate_24dp,
                    contentDescription = stringResource(R.string.title_donate),
                    onClick = onDonateClick,
                )
                MainTopBarIconButton(
                    iconRes = R.drawable.ic_search_24dp,
                    contentDescription = stringResource(R.string.acc_search),
                    onClick = { onSearchToggle(true) },
                )
            }
            // SaeidPG: the star stands beside search (beside the search field
            // while searching, so Favorites stays one tap away either way).
            FavoritesViewButton(
                isActive = isFavoritesActive,
                favoriteCount = favoriteCount,
                onClick = onFavoritesClick,
                buttonSize = MainTopBarLayout.ACTION_BUTTON_DP.dp,
            )
            Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                MainTopBarIconButton(
                    iconRes = R.drawable.ic_add_24dp,
                    contentDescription = stringResource(R.string.acc_add),
                    onClick = { showImportMenu = true },
                )
                DropdownMenu(
                    expanded = showImportMenu,
                    onDismissRequest = { showImportMenu = false },
                    scrollState = importMenuScrollState,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .heightIn(max = maxMenuHeight)
                        .verticalScrollbar(importMenuScrollState)
                ) {
                    ImportMenuContent(
                        onAction = { action ->
                            showImportMenu = false
                            onAction(action)
                        }
                    )
                }
            }
            Box(modifier = Modifier.wrapContentSize(Alignment.TopEnd)) {
                MainTopBarIconButton(
                    iconRes = R.drawable.ic_more_vert_24dp,
                    contentDescription = stringResource(R.string.acc_more),
                    onClick = { showMenu = true },
                )
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    scrollState = moreMenuScrollState,
                    containerColor = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .heightIn(max = maxMenuHeight)
                        .verticalScrollbar(moreMenuScrollState)
                ) {
                    MoreMenuContent { action ->
                        showMenu = false
                        onMoreMenuAction(action)
                    }
                }
            }
        }
    )
}
