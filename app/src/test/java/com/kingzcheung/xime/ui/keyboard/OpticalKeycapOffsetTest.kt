package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpticalKeycapOffsetTest {
    @Test
    fun centersSingleCjkPunctuationAndQuotes() {
        for (char in "！？，。、：；（）“”‘’《》【】「」～—…‹›") {
            assertTrue(char.toString(), shouldOpticalCenterKeycap(char.toString()))
        }
        for (char in "〔〕〖〗〘〙〚〛〝〞〟｟｠︐︑︒︓︔︕︖︗︘︙") {
            assertTrue(char.toString(), shouldOpticalCenterKeycap(char.toString()))
        }
    }

    @Test
    fun skipsIdeographicSymbolsAndHalfwidthJapanesePunctuation() {
        for (char in "々〆〇〒〓〄〃｡｢｣､･") {
            assertFalse(char.toString(), shouldOpticalCenterKeycap(char.toString()))
        }
    }

    @Test
    fun skipsAsciiLettersDigitsWhitespaceAndMultiCharacterLabels() {
        for (char in '\u0000'..'\u007F') {
            assertFalse(char.toString(), shouldOpticalCenterKeycap(char.toString()))
        }
        for (text in listOf("中", "返", "返回", "空格", "123", "?123", "？!", "", "１", "Ａ", "ａ", "\u3000")) {
            assertFalse(text, shouldOpticalCenterKeycap(text))
        }
    }

    @Test
    fun movesLeftInkRightAndRightInkLeft() {
        assertEquals(16f, computeOpticalCenterOffsetPx(60f, 8f, 20f), 0f)
        assertEquals(-15f, computeOpticalCenterOffsetPx(60f, 38f, 52f), 0f)
    }

    @Test
    fun suppressesOnlyOffsetsBelowDeadzone() {
        assertEquals(0f, computeOpticalCenterOffsetPx(60f, 20f, 40f), 0f)
        assertEquals(0f, computeOpticalCenterOffsetPx(60f, 20f, 40.5f), 0f)
        assertEquals(0.5f, computeOpticalCenterOffsetPx(60f, 19f, 40f), 0f)
        assertEquals(0f, computeOpticalCenterOffsetPx(60f, 19f, 40f, deadzonePx = 1f), 0f)
    }

    @Test
    fun ignoresInvalidMetrics() {
        assertEquals(0f, computeOpticalCenterOffsetPx(0f, 8f, 20f), 0f)
        assertEquals(0f, computeOpticalCenterOffsetPx(-1f, 8f, 20f), 0f)
        assertEquals(0f, computeOpticalCenterOffsetPx(60f, 0f, 0f), 0f)
        assertEquals(0f, computeOpticalCenterOffsetPx(60f, 20f, 8f), 0f)
        for (invalid in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(0f, computeOpticalCenterOffsetPx(invalid, 8f, 20f), 0f)
            assertEquals(0f, computeOpticalCenterOffsetPx(60f, invalid, 20f), 0f)
            assertEquals(0f, computeOpticalCenterOffsetPx(60f, 8f, invalid), 0f)
        }
    }

    @Test
    fun limitsBothDirectionsToFortyFivePercentOfAdvance() {
        assertEquals(27f, computeOpticalCenterOffsetPx(60f, -80f, -60f), 0f)
        assertEquals(-27f, computeOpticalCenterOffsetPx(60f, 100f, 120f), 0f)
    }
}
