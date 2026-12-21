package com.kingzcheung.xime.ui.emoji

import com.kingzcheung.xime.ui.keyboard.KeyboardHostFit
import org.junit.Assert.assertEquals
import org.junit.Test

class EmojiPanelHeightTest {

    @Test
    fun `浏览态贴合键盘高度且不随大屏拉高`() {
        for (keyboard in listOf(270, 290, 320)) {
            for (screen in listOf(800, 890, 1200)) {
                assertEquals(keyboard, emojiPanelBrowseHeightDp(keyboardHeightDp = keyboard, screenHeightDp = screen))
            }
        }
    }

    @Test
    fun `仅面板打开且搜索键盘展开时叠加搜索高度`() {
        assertEquals(0, emojiPanelExtraHeightDp(showPanel = false, searchMode = true, keyboardHidden = false))
        assertEquals(0, emojiPanelExtraHeightDp(showPanel = true, searchMode = false, keyboardHidden = false))
        assertEquals(180, emojiPanelExtraHeightDp(showPanel = true, searchMode = true, keyboardHidden = false))
        assertEquals(0, emojiPanelExtraHeightDp(showPanel = true, searchMode = true, keyboardHidden = true))
    }

    @Test
    fun `浏览和收起搜索键盘时保留正常键盘的宿主高度预算`() {
        fun fitted(extra: Int) = KeyboardHostFit.fitContentHeightDp(
            requestedDp = 290, hostHeightDp = 280, reservedDp = 24, extraPanelDp = extra,
        )
        val normal = fitted(0)
        assertEquals(256, normal)
        assertEquals(normal, fitted(emojiPanelExtraHeightDp(true, false, false)))
        assertEquals(normal, fitted(emojiPanelExtraHeightDp(true, true, true)))
    }

    @Test
    fun `小屏兜底预留宿主空间并保护下限但不拉高短键盘`() {
        assertEquals(240, emojiPanelBrowseHeightDp(keyboardHeightDp = 290, screenHeightDp = 360))
        assertEquals(200, emojiPanelBrowseHeightDp(keyboardHeightDp = 240, screenHeightDp = 240))
        assertEquals(160, emojiPanelBrowseHeightDp(keyboardHeightDp = 160, screenHeightDp = 240))
    }

    @Test
    fun browseReservesBottomPaddingOnlyOnce() {
        assertEquals(24, emojiPanelBottomPaddingDp(true, 24))
        assertEquals(0, emojiPanelBottomPaddingDp(false, 24))
        assertEquals(0, emojiPanelBottomPaddingDp(true, 0))
    }

    @Test
    fun searchFitsHostScreenAndFloatingCard() {
        assertEquals(42, emojiSearchBudgetDp(720, 300, 18, 120))
        assertEquals(102, emojiSearchBudgetDp(360, 0, 18, 120))
        assertEquals(0, emojiPanelExtraHeightDp(true, true, false, -1))
        for (height in listOf(240, 300, 360, 720)) {
            for (reserved in listOf(18, 42, 64)) {
                val budget = emojiSearchBudgetDp(height, 800, reserved, 120)
                val extra = emojiPanelExtraHeightDp(true, true, false, budget)
                val keyboard = minOf(240, 120 + budget - extra)
                assertEquals(minOf(180, budget), extra)
                org.junit.Assert.assertTrue(keyboard + extra + reserved <= height)
            }
        }
    }
}
