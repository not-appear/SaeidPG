package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R

/**
 * SaeidPG 2.4.9-Spg5: the favorite star on a server row — calm amber when starred (AMOLED Emerald
 * stays reserved for LIVE / CONNECTED status), a muted outline when not. Tapping toggles it; the
 * config itself stays in its own group and also appears in Favorites.
 */
@Composable
fun FavoriteStarButton(
    isFavorite: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 36.dp,
    iconSize: Dp = 22.dp,
) {
    IconButton(onClick = onToggle, modifier = modifier.size(buttonSize)) {
        Icon(
            painter = painterResource(
                if (isFavorite) R.drawable.ic_star_24dp else R.drawable.ic_star_border_24dp
            ),
            contentDescription = stringResource(
                if (isFavorite) R.string.acc_remove_favorite else R.string.acc_add_favorite
            ),
            tint = if (isFavorite) {
                SaeidPGStarAmber
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
            },
            modifier = Modifier.size(iconSize)
        )
    }
}

/**
 * SaeidPG: the star beside search in the main top bar. With ~190 subscription tabs the Favorites
 * tab is far from wherever the pager stands, so this jumps straight to it; tapping again returns
 * to the group that was on screen before, see MainViewModel.toggleFavoritesView. While Favorites
 * is on screen the star is filled calm amber on a subtle amber-tinted circle; otherwise it is a
 * muted outline. The badge carries the resolved favorites count (capped at 99+), and is absent
 * while nothing is starred — the empty Favorites view is still one tap away.
 */
@Composable
fun FavoritesViewButton(
    isActive: Boolean,
    favoriteCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    // SaeidPG: the main top bar passes 40.dp so the star, search, add and menu icons all fit beside "SaeidPG".
    buttonSize: Dp = 48.dp,
) {
    val colors = MaterialTheme.colorScheme
    Box(modifier = modifier) {
        IconToggleButton(
            checked = isActive,
            onCheckedChange = { onClick() },
            modifier = Modifier
                .size(buttonSize)
                .then(
                    if (isActive) {
                        Modifier
                            .clip(CircleShape)
                            .background(SaeidPGStarAmber.copy(alpha = 0.14f))
                    } else {
                        Modifier
                    }
                )
        ) {
            Icon(
                painter = painterResource(
                    if (isActive) R.drawable.ic_star_24dp else R.drawable.ic_star_border_24dp
                ),
                contentDescription = stringResource(R.string.favorites_group),
                tint = if (isActive) SaeidPGStarAmber else colors.onSurfaceVariant.copy(alpha = 0.9f),
                modifier = Modifier.size(22.dp)
            )
        }
        if (favoriteCount > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clearAndSetSemantics {}
                    .padding(top = 2.dp, end = 2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.surfaceContainerHighest)
                    .border(1.dp, SaeidPGStarAmber.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                    .widthIn(min = 16.dp)
                    .height(16.dp)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (favoriteCount > 99) "99+" else favoriteCount.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = SaeidPGStarAmber,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
