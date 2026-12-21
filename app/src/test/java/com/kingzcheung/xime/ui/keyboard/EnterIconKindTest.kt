package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** 回车键图标照 Gboard 跟着输入框动作变（BRO-476）。 */
class EnterIconKindTest {

    private fun kind(text: String) = enterIconKind(
        enterKeyText = text,
        search = "搜索", send = "发送", go = "前往", next = "下一项", done = "完成",
    )

    @Test
    fun `each editor action maps to its gboard icon`() {
        assertEquals(EnterIconKind.SEARCH, kind("搜索"))
        assertEquals(EnterIconKind.SEND, kind("发送"))
        assertEquals(EnterIconKind.GO, kind("前往"))
        assertEquals(EnterIconKind.NEXT, kind("下一项"))
        assertEquals(EnterIconKind.DONE, kind("完成"))
    }

    @Test
    fun `newline and anything else stay as return arrow`() {
        assertEquals(EnterIconKind.RETURN, kind("换行"))
        assertEquals(EnterIconKind.RETURN, kind("确定"))
        assertEquals(EnterIconKind.RETURN, kind(""))
    }

    @Test
    fun `enter icon is enlarged to gboard size`() {
        assertEquals(27f, EnterKeyIconSize.value, 0f)
    }
}
