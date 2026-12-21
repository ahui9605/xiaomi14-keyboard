package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

/** 双拼「显示原始输出」的两两分组。 */
class DoublePinyinRawOutputTest {

    @Test
    fun `每两个字母一组`() {
        assertEquals("vj kd", DoublePinyinRawOutput.group("vjkd"))
        assertEquals("ab ag aq iw ei da ng xi ao", DoublePinyinRawOutput.group("abagaqiweidangxiao"))
    }

    @Test
    fun `短串原样返回`() {
        assertEquals("", DoublePinyinRawOutput.group(""))
        assertEquals("a", DoublePinyinRawOutput.group("a"))
        assertEquals("ab", DoublePinyinRawOutput.group("ab"))
    }

    @Test
    fun `奇数长度最后一组单字符`() {
        assertEquals("ab c", DoublePinyinRawOutput.group("abc"))
    }

    @Test
    fun `未逐词选择时显示分组的原始键入串`() {
        assertEquals(
            "wo ui vs go rf",
            DoublePinyinRawOutput.display("wouivsgorf", "wo shi zhong guo ren")
        )
    }

    @Test
    fun `逐词选择后保留 preedit 中已选中的内容`() {
        // Rime 仍返回完整 input，但 preedit 前缀已有已选中的「我始终」
        assertEquals(
            "我始终guo ren",
            DoublePinyinRawOutput.display("wouivsgorf", "我始终guo ren")
        )
    }

    @Test
    fun `input 为空时回退 preedit`() {
        assertEquals("你好", DoublePinyinRawOutput.display("", "你好"))
        assertEquals("", DoublePinyinRawOutput.display("", ""))
    }
}