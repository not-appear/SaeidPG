package com.v2ray.ang.ui.main

import androidx.compose.ui.graphics.Color
import com.v2ray.ang.ui.mobile.main.component.MainBottomDockPalette
import com.v2ray.ang.ui.mobile.main.component.MainListInset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** SaeidPG 2.4.9-Spg6: the bottom list padding = bottom column + navigation-bar inset + 16dp breathing room. */
class MainListPaddingTest {

    @Test
    fun theBottomPaddingAddsColumnNavigationBarAndBreathingRoom() {
        assertEquals(16, MainListInset.BREATHING_ROOM_DP)
        // Bottom bar alone (84dp) above a 3-button navigation bar (48dp) plus 16dp of air.
        assertEquals(84f + 48f + 16f, MainListInset.bottomPaddingDp(84f, 48f))
        // With the testing strip visible (44dp) above the bar, its height is included too.
        assertEquals(44f + 84f + 48f + 16f, MainListInset.bottomPaddingDp(44f + 84f, 48f))
        // Gesture navigation (24dp) is handled the same way.
        assertEquals(128f + 24f + 16f, MainListInset.bottomPaddingDp(128f, 24f))
    }

    @Test
    fun thePaddingAlwaysLeavesTheLastCardClearAboveBarAndNavigationButtons() {
        val bottomColumn = 96f
        val navigation = 48f
        val inset = MainListInset.bottomPaddingDp(bottomColumn, navigation)
        assertTrue(inset > bottomColumn + navigation, "inset $inset must clear the bar and the nav bar")
        assertEquals(16f, inset - bottomColumn - navigation)
    }

    @Test
    fun missingMeasurementsStillKeepTheBreathingRoomAndNegativesAreIgnored() {
        assertEquals(16f, MainListInset.bottomPaddingDp(0f, 0f))
        assertEquals(16f, MainListInset.bottomPaddingDp(-20f, -5f))
        assertEquals(84f + 16f, MainListInset.bottomPaddingDp(84f, -1f))
        assertEquals(48f + 16f, MainListInset.bottomPaddingDp(0f, 48f))
    }

    // ---- SaeidPG 2.4.9-Spg7: the bottom dock behind the connection bar and the navigation bar is opaque ----

    @Test
    fun theBottomDockBackingIsFullyOpaqueInBothThemesSoNoCardBleedsThrough() {
        assertEquals(Color(0xFF0B0F14), MainBottomDockPalette.DarkSurface)
        assertEquals(Color(0xFFF6F8FA), MainBottomDockPalette.LightSurface)
        assertEquals(1f, MainBottomDockPalette.DarkSurface.alpha, 0.0001f)
        assertEquals(1f, MainBottomDockPalette.LightSurface.alpha, 0.0001f)
        assertTrue(MainBottomDockPalette.isOpaque(dark = true))
        assertTrue(MainBottomDockPalette.isOpaque(dark = false))
        assertEquals(MainBottomDockPalette.DarkSurface, MainBottomDockPalette.surface(dark = true))
        assertEquals(MainBottomDockPalette.LightSurface, MainBottomDockPalette.surface(dark = false))
    }

    @Test
    fun theBottomDockHasASubtleOneDpHairlineDividerOnTop() {
        assertEquals(1, MainBottomDockPalette.DIVIDER_HEIGHT_DP)
        assertEquals(Color(0xFF1E293B), MainBottomDockPalette.DarkDivider)
        assertEquals(Color(0xFFD5DDE6), MainBottomDockPalette.LightDivider)
        assertNotEquals(MainBottomDockPalette.DarkDivider, MainBottomDockPalette.DarkSurface)
        assertTrue(MainBottomDockPalette.contrastRatio(MainBottomDockPalette.DarkDivider, MainBottomDockPalette.DarkSurface) >= 1.2f)
        assertEquals(MainBottomDockPalette.DarkDivider, MainBottomDockPalette.divider(dark = true))
        assertEquals(MainBottomDockPalette.LightDivider, MainBottomDockPalette.divider(dark = false))
    }

    @Test
    fun theListInsetClearsTheMeasuredDockIncludingTheDividerAndNavigationBar() {
        // Measured inner column now includes the 1dp top hairline (e.g. 1 + 84 = 85dp) + 48dp nav bar.
        val listed = MainListInset.bottomPaddingDp(85f, 48f)
        val dockHeight = 1f + 84f + 48f
        assertTrue(listed >= dockHeight + 16f, "the last card must scroll clear above the opaque dock")
    }
}
