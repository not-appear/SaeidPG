package com.v2ray.ang.ui.main

import com.v2ray.ang.ui.mobile.main.component.MainListInset
import org.junit.jupiter.api.Assertions.assertEquals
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
}
