package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class T9LandscapeSplitTest {
    @Test
    fun phoneLandscapeUsesSplitLayout() {
        assertTrue(t9UsesLandscapeSplit(isLandscape = true, isTablet = false))
    }

    @Test
    fun portraitAndTabletKeepOriginalLayout() {
        assertFalse(t9UsesLandscapeSplit(isLandscape = false, isTablet = false))
        assertFalse(t9UsesLandscapeSplit(isLandscape = true, isTablet = true))
    }

    @Test
    fun digitPadCoversOneToNineInThreeRows() {
        assertEquals(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9"),
            t9SplitDigitOrder(),
        )
    }

    @Test
    fun digitPadIsThreeByFourWithCenteredZero() {
        assertEquals(4, T9_SPLIT_PAD_ROWS)
        assertEquals("0", PAD_ZERO_KEY)
    }

    @Test
    fun digitPadOccupiesThreeQuartersOfItsHalf() {
        assertEquals(0.75f, T9_SPLIT_PAD_WIDTH_RATIO)
    }

    @Test
    fun letterPanelCoversTwoToNinePlusSymbol() {
        assertEquals(
            listOf("2", "3", "4", "5", "6", "7", "8", "9", "symbol"),
            t9SplitLetterOrder(),
        )
    }
}
