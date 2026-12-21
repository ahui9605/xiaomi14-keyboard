package com.kingzcheung.xime.handwriting

import com.kingzcheung.xime.handwriting.HandwritingDeleteGesture.DELETE_TEXT
import com.kingzcheung.xime.handwriting.HandwritingDeleteGesture.UNDO_STROKE
import org.junit.Assert.assertEquals
import org.junit.Test

/** 手写页删除键语义：短按删已上屏文本，只有「长按 + 还有笔画可撤」才撤笔。 */
class HandwritingDeleteGestureTest {

    @Test
    fun `短按有笔画时也删文本`() {
        assertEquals(DELETE_TEXT, HandwritingStrokeFx.deleteGesture(longPress = false, hasStrokes = true))
    }

    @Test
    fun `短按无笔画时删文本`() {
        assertEquals(DELETE_TEXT, HandwritingStrokeFx.deleteGesture(longPress = false, hasStrokes = false))
    }

    @Test
    fun `长按有笔画时撤笔`() {
        assertEquals(UNDO_STROKE, HandwritingStrokeFx.deleteGesture(longPress = true, hasStrokes = true))
    }

    @Test
    fun `长按但窗口已空时删文本`() {
        assertEquals(DELETE_TEXT, HandwritingStrokeFx.deleteGesture(longPress = true, hasStrokes = false))
    }
}

/** 叠写退格只删最后一个字，不整段撤销活动区。 */
class HandwritingDeleteCharCountTest {

    @Test
    fun `叠写活动区多个字时只删最后一个字`() {
        assertEquals(1, HandwritingStrokeFx.deleteCharCount(activeLen = 3, lastSegLen = 1))
        assertEquals(1, HandwritingStrokeFx.deleteCharCount(activeLen = 2, lastSegLen = 1))
    }

    @Test
    fun `活动区只有一个字时删一个`() {
        assertEquals(1, HandwritingStrokeFx.deleteCharCount(activeLen = 1, lastSegLen = 1))
    }

    @Test
    fun `没有活动字时不删字符`() {
        assertEquals(0, HandwritingStrokeFx.deleteCharCount(activeLen = 0, lastSegLen = 1))
    }

    @Test
    fun `末段长度缺失或越界时按一个字处理`() {
        assertEquals(1, HandwritingStrokeFx.deleteCharCount(activeLen = 2, lastSegLen = 0))
        assertEquals(1, HandwritingStrokeFx.deleteCharCount(activeLen = 1, lastSegLen = 3))
    }

    @Test
    fun `末段是整词时整词一起删`() {
        assertEquals(2, HandwritingStrokeFx.deleteCharCount(activeLen = 3, lastSegLen = 2))
    }
}
