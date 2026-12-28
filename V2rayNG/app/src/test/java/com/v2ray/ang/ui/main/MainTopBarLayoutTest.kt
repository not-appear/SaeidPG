package com.v2ray.ang.ui.main

import com.v2ray.ang.ui.mobile.main.component.MainTopBarLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** SaeidPG: the main top bar fits the hamburger, "SaeidPG" and the four action icons on one line at 360dp. */
class MainTopBarLayoutTest {

    @Test
    fun compactTopBarFitsAt360dpPhoneWidth() {
        // SaeidPG 2.4.9-Spg5: the Donate heart button was removed, leaving 4 action icons
        // (search, favorites, add, more): 40 + 4 * 40 + 74 + 16 = 290dp.
        assertEquals(290, MainTopBarLayout.requiredWidthDp())
        assertEquals(4, MainTopBarLayout.ACTION_COUNT)
        assertEquals(40, MainTopBarLayout.ACTION_BUTTON_DP)
        assertTrue(MainTopBarLayout.fitsAt(360))
        assertEquals(70, 360 - MainTopBarLayout.requiredWidthDp())
    }

    @Test
    fun evenAWiderTitleEstimateFitsAt360dp() {
        // A 20% wider "SaeidPG" glyph run (89dp) still fits: 40 + 160 + 89 + 16 = 305dp.
        assertTrue(MainTopBarLayout.fitsAt(360, (MainTopBarLayout.TITLE_ESTIMATE_DP * 1.2).toInt()))
    }

    @Test
    fun theRemovedHeartButtonAndTheOldFullWidthButtonsAreGone() {
        // Removing the Donate heart cut one 40dp action (5 -> 4), leaving room to spare (70dp slack).
        assertEquals(4, MainTopBarLayout.ACTION_COUNT)
        assertTrue(360 - MainTopBarLayout.requiredWidthDp() >= 60)
        // Six 48dp buttons + the same title + padding = 378dp > 360dp: why the title wrapped before.
        val oldWidth = 6 * 48 + MainTopBarLayout.TITLE_ESTIMATE_DP + MainTopBarLayout.HORIZONTAL_PADDING_DP
        assertFalse(oldWidth <= 360)
    }
}
