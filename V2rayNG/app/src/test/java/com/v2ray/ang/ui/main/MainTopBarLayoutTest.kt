package com.v2ray.ang.ui.main

import com.v2ray.ang.ui.mobile.main.component.MainTopBarLayout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** SaeidPG: the main top bar fits the hamburger, "SaeidPG" and the five action icons on one line at 360dp. */
class MainTopBarLayoutTest {

    @Test
    fun compactTopBarFitsAt360dpPhoneWidth() {
        // 40dp hamburger + 5 * 40dp icons + 74dp title estimate + 16dp M3 padding = 330dp.
        assertEquals(330, MainTopBarLayout.requiredWidthDp())
        assertEquals(5, MainTopBarLayout.ACTION_COUNT)
        assertEquals(40, MainTopBarLayout.ACTION_BUTTON_DP)
        assertTrue(MainTopBarLayout.fitsAt(360))
        assertEquals(30, 360 - MainTopBarLayout.requiredWidthDp())
    }

    @Test
    fun evenAWiderTitleEstimateFitsAt360dp() {
        // A 20% wider "SaeidPG" glyph run (89dp) still fits: 40 + 200 + 89 + 16 = 345dp.
        assertTrue(MainTopBarLayout.fitsAt(360, (MainTopBarLayout.TITLE_ESTIMATE_DP * 1.2).toInt()))
    }

    @Test
    fun oldFullWidthButtonsWouldNotHaveFit() {
        // Six 48dp buttons + the same title + padding = 378dp > 360dp: why the title wrapped before.
        val oldWidth = 6 * 48 + MainTopBarLayout.TITLE_ESTIMATE_DP + MainTopBarLayout.HORIZONTAL_PADDING_DP
        assertFalse(oldWidth <= 360)
    }
}
