package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 编码气泡定位：气泡贴在候选栏上沿之外，见 [preeditBubbleOffset]。 */
class PreeditBubbleOffsetTest {

    @Test
    fun `普通位置贴在候选栏左上方`() {
        assertEquals(
            IntOffset(32, -50),
            preeditBubbleOffset(
                anchorBounds = IntRect(0, 0, 1080, 40),
                windowSize = IntSize(1080, 2412),
                popupContentSize = IntSize(100, 30),
                leftInsetPx = 32,
                gapPx = 20,
                screenMarginPx = 16,
            ),
        )
    }

    @Test
    fun `右缘超界时整体左移并保留屏幕边距`() {
        assertEquals(
            IntOffset(964, -50),
            preeditBubbleOffset(
                anchorBounds = IntRect(1000, 0, 1080, 40),
                windowSize = IntSize(1080, 2412),
                popupContentSize = IntSize(100, 30),
                leftInsetPx = 32,
                gapPx = 20,
                screenMarginPx = 16,
            ),
        )
    }

    @Test
    fun `左缘不越过屏幕边距`() {
        assertEquals(
            IntOffset(16, -50),
            preeditBubbleOffset(
                anchorBounds = IntRect(0, 0, 1080, 40),
                windowSize = IntSize(1080, 2412),
                popupContentSize = IntSize(100, 30),
                leftInsetPx = 0,
                gapPx = 20,
                screenMarginPx = 16,
            ),
        )
    }

    @Test
    fun `气泡比窗口还宽时只保留左边距`() {
        assertEquals(
            IntOffset(16, -50),
            preeditBubbleOffset(
                anchorBounds = IntRect(0, 0, 100, 40),
                windowSize = IntSize(100, 500),
                popupContentSize = IntSize(200, 30),
                leftInsetPx = 32,
                gapPx = 20,
                screenMarginPx = 16,
            ),
        )
    }
}

/** 气泡内编码光标只在文本中间才画。 */
class PreeditCaretDisplayOffsetTest {

    @Test
    fun `末尾与未编辑态不画光标`() {
        assertNull(preeditCaretDisplayOffset(-1, 5))
        assertNull(preeditCaretDisplayOffset(5, 5))
        assertNull(preeditCaretDisplayOffset(0, 0))
    }

    @Test
    fun `中间位置原样返回`() {
        assertEquals(0, preeditCaretDisplayOffset(0, 5))
        assertEquals(2, preeditCaretDisplayOffset(2, 5))
        assertEquals(4, preeditCaretDisplayOffset(4, 5))
    }
}
