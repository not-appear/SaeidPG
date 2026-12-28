package com.v2ray.ang.ui.mobile.compose

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.v2ray.ang.AppConfig
import com.v2ray.ang.handler.AppNotificationManager
import com.v2ray.ang.handler.MmkvManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// SaeidPG brand palette — AMOLED Emerald.
// Calm, flat, zero glow: pure dark background, charcoal card surfaces and an emerald mint accent.
val SaeidPGBackground = Color(0xFF0B0F14)
val SaeidPGCard = Color(0xFF131922)
val SaeidPGCardBorder = Color(0xFF1E2A38)
val SaeidPGEmerald = Color(0xFF2DD4A0)
val SaeidPGEmeraldDeep = Color(0xFF0E9F77)
val SaeidPGOnEmerald = Color(0xFF04231A)

// SaeidPG 2.4.9-Spg4: the connection bar's "connecting" state — warm amber border/accent with gold text.
// Connected keeps the AMOLED Emerald; disconnected stays neutral.
val SaeidPGConnectAmber = Color(0xFFF59E0B)
val SaeidPGConnectAmberText = Color(0xFFFBBF24)

// SaeidPG 2.4.9-Spg5: calm amber for favorite stars, so AMOLED Emerald stays reserved for LIVE / CONNECTED.
val SaeidPGStarAmber = Color(0xFFFBBF24)

private val LightColor = lightColorScheme(
    primary = SaeidPGEmeraldDeep,
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC9F5E6),
    onPrimaryContainer = Color(0xFF00382C),
    secondary = Color(0xFF0F766E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCCFBF1),
    onSecondaryContainer = Color(0xFF042F2E),
    tertiary = Color(0xFF0284C7),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDBEAFE),
    onTertiaryContainer = Color(0xFF0C4A6E),
    error = Color(0xFFDC2626),
    errorContainer = Color(0xFFFEE2E2),
    onError = Color(0xFFFFFFFF),
    onErrorContainer = Color(0xFF7F1D1D),
    background = Color(0xFFF6F8FA),
    onBackground = Color(0xFF0B1220),
    surface = Color(0xFFF6F8FA),
    onSurface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFFE4EAF0),
    onSurfaceVariant = Color(0xFF4B5B6E),
    outline = Color(0xFF8A98A8),
    outlineVariant = Color(0xFFD5DDE6),
    inverseSurface = SaeidPGCard,
    inverseOnSurface = Color(0xFFE6EDF3),
    inversePrimary = SaeidPGEmerald,
    scrim = Color(0xFF000000),
    surfaceTint = SaeidPGEmeraldDeep,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEEF2F6),
    surfaceContainerHighest = Color(0xFFE6ECF2),
)

private val DarkColor = darkColorScheme(
    primary = SaeidPGEmerald,
    onPrimary = SaeidPGOnEmerald,
    primaryContainer = Color(0xFF123B30),
    onPrimaryContainer = Color(0xFF9FF2D8),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF032520),
    secondaryContainer = Color(0xFF143A3A),
    onSecondaryContainer = Color(0xFFB8F5EA),
    tertiary = Color(0xFF67E8F9),
    onTertiary = Color(0xFF002B36),
    tertiaryContainer = Color(0xFF0E3440),
    onTertiaryContainer = Color(0xFFA5EDF8),
    error = Color(0xFFFF7A7A),
    errorContainer = Color(0xFF4A1515),
    onError = Color(0xFF3B0909),
    onErrorContainer = Color(0xFFFFDAD6),
    background = SaeidPGBackground,
    onBackground = Color(0xFFE6EDF3),
    surface = SaeidPGBackground,
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF16202B),
    onSurfaceVariant = Color(0xFF8B98A9),
    outline = Color(0xFF3B4B5E),
    outlineVariant = SaeidPGCardBorder,
    inverseSurface = Color(0xFFE6EDF3),
    inverseOnSurface = SaeidPGBackground,
    inversePrimary = SaeidPGEmeraldDeep,
    scrim = Color(0xFF000000),
    surfaceTint = SaeidPGEmerald,
    surfaceContainerLowest = Color(0xFF070A0E),
    surfaceContainerLow = Color(0xFF0E141B),
    surfaceContainer = SaeidPGCard,
    surfaceContainerHigh = Color(0xFF18202B),
    surfaceContainerHighest = Color(0xFF1F2937),
)

// Semantic Colors
val colorPing = Color(0xFF0FA57B) // Emerald (small semantic dot only)
val colorPingRed = Color(0xFFF87171) // Soft red
val colorConfigType = Color(0xFF94A3B8) // SaeidPG 2.4.9-Spg5: muted cool gray for protocol labels
val colorFabActive = SaeidPGEmerald // Emerald
val colorFabInactiveLight = Color(0xFFDCE3EA) // Light gray-blue
val colorFabInactiveDark = Color(0xFF1A2430) // Charcoal
val dividerColorLight = Color(0xFFE1E8EF) // Light hairline
val dividerColorDark = Color(0xFF1A2430) // Charcoal hairline

object ThemeManager {
    // SaeidPG defaults to the AMOLED dark theme; the settings still offer system, light and dark.
    private val _themeMode = MutableStateFlow(
        MmkvManager.decodeSettingsString(AppConfig.PREF_UI_MODE_NIGHT, "2") ?: "2"
    )
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    // Off by default so the AMOLED Emerald palette is what a fresh install shows.
    private val _dynamicColorEnabled = MutableStateFlow(
        MmkvManager.decodeSettingsBool(AppConfig.PREF_DYNAMIC_COLOR, false)
    )
    val dynamicColorEnabled: StateFlow<Boolean> = _dynamicColorEnabled.asStateFlow()

    fun setThemeMode(mode: String) {
        MmkvManager.encodeSettings(AppConfig.PREF_UI_MODE_NIGHT, mode)
        _themeMode.value = mode
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        MmkvManager.encodeSettings(AppConfig.PREF_DYNAMIC_COLOR, enabled)
        _dynamicColorEnabled.value = enabled
    }

    fun refresh() {
        _themeMode.value =
            MmkvManager.decodeSettingsString(AppConfig.PREF_UI_MODE_NIGHT, "2") ?: "2"
        _dynamicColorEnabled.value =
            MmkvManager.decodeSettingsBool(AppConfig.PREF_DYNAMIC_COLOR, false)
    }
}

@Composable
fun resolveDarkTheme(): Boolean {
    val mode by ThemeManager.themeMode.collectAsState()
    return when (mode) {
        "1" -> false
        "2" -> true
        else -> isSystemInDarkTheme()
    }
}

val LocalDarkTheme = compositionLocalOf { false }

@Composable
fun AppTheme(
    darkTheme: Boolean = resolveDarkTheme(),
    content: @Composable () -> Unit
) {
    val dynamicColor by ThemeManager.dynamicColorEnabled.collectAsState()
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColor
        else -> LightColor
    }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    CompositionLocalProvider(
        LocalDarkTheme provides darkTheme,
        LocalAppNotification provides AppNotificationManager
    ) {
        MaterialTheme(
            colorScheme = colorScheme
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AppNotificationBridge()
                content()
            }
        }
    }
}
