package com.v2ray.ang.ui.main

import com.v2ray.ang.ui.mobile.main.MainStatus
import com.v2ray.ang.ui.mobile.main.component.ServerCardLayout
import com.v2ray.ang.ui.mobile.main.component.parseTestingProgress
import com.v2ray.ang.ui.mobile.main.component.testingStripState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** SaeidPG 2.4.9-Spg5: the integrated testing strip above the connection bar and the uniform card metrics. */
class TestingBarStateTest {

    @Test
    fun theStripIsHiddenWhenNoTestRuns() {
        assertFalse(testingStripState(false, MainStatus.Disconnected).visible)
        assertFalse(testingStripState(false, MainStatus.Testing).visible)
        assertFalse(testingStripState(false, MainStatus.TestProgress("3 / 16")).visible)
    }

    @Test
    fun theStripShowsDoneOverTotalAndItsFraction() {
        val state = testingStripState(true, MainStatus.TestProgress("3 / 16"))
        assertTrue(state.visible)
        assertEquals("3 / 16", state.progressText)
        assertEquals(3, state.done)
        assertEquals(16, state.total)
        assertEquals(3f / 16f, state.fraction!!, 0.0001f)

        val done = testingStripState(true, MainStatus.TestProgress("16 / 16"))
        assertEquals(1f, done.fraction!!, 0.0001f)
        assertEquals("16 / 16", done.progressText)
    }

    @Test
    fun anUnknownCountGivesAnIndeterminateBar() {
        val testing = testingStripState(true, MainStatus.Testing)
        assertTrue(testing.visible)
        assertNull(testing.progressText)
        assertNull(testing.fraction)

        // A count without a total (or a zero total) is not turned into a fake progress bar.
        val odd = testingStripState(true, MainStatus.TestProgress("3 of 16"))
        assertTrue(odd.visible)
        assertNull(odd.fraction)
        assertNull(odd.progressText)
    }

    @Test
    fun parsingClampsDoneToTheTotalAndRejectsGarbage() {
        assertEquals(3 to 16, parseTestingProgress("3 / 16"))
        assertEquals(3 to 16, parseTestingProgress(" 3/16 "))
        assertEquals(16 to 16, parseTestingProgress("20 / 16"))
        assertNull(parseTestingProgress(null))
        assertNull(parseTestingProgress(""))
        assertNull(parseTestingProgress("3 / 0"))
        assertNull(parseTestingProgress("not a progress"))
        assertNull(parseTestingProgress("12"))
    }

    @Test
    fun serverCardsHaveOneFixedUniformHeightInEachLayout() {
        // Every card uses the same fixed height regardless of title length or badges shown.
        assertEquals(112, ServerCardLayout.GRID_HEIGHT_DP)
        assertEquals(104, ServerCardLayout.SINGLE_HEIGHT_DP)
        assertEquals(ServerCardLayout.GRID_HEIGHT_DP, ServerCardLayout.heightDp(doubleColumnDisplay = true))
        assertEquals(ServerCardLayout.SINGLE_HEIGHT_DP, ServerCardLayout.heightDp(doubleColumnDisplay = false))
        assertTrue(ServerCardLayout.GRID_HEIGHT_DP > 0)
        assertTrue(ServerCardLayout.SINGLE_HEIGHT_DP > 0)
        // A one-line ellipsized title and subtitle keep every card the same height in both layouts.
        assertEquals(1, ServerCardLayout.TITLE_MAX_LINES)
        assertEquals(1, ServerCardLayout.SUBTITLE_MAX_LINES)
        assertNotNull(ServerCardLayout)
    }
}
