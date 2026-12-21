package com.kingzcheung.xime.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 连按两次空格的触发条件。
 *
 * 关键回归：光标在行首（前面没有任何字符）时连按两次空格，
 * 第一次空格把空文本变成 " "，第二次如果只看"末尾是空格"就会误插标点。
 */
class DoubleSpacePunctuationTest {

    private val withinWindow = 100L

    private fun should(prev: String?, now: Long = 200L) =
        DoubleSpacePunctuation.shouldReplace(true, prev, 100L, now)

    @Test
    fun `前有可见字符加空格时触发`() {
        assertTrue(should("a "))
        assertTrue(should("字 "))
    }

    @Test
    fun `光标在行首时不触发`() {
        // 第一次空格后光标前只有 " "，没有任何可见字符
        assertFalse(should(" "))
        assertFalse(should(""))
        assertFalse(should(null))
    }

    @Test
    fun `连续多个空格不触发`() {
        assertFalse(should("  "))
        assertFalse(should("a  "))
    }

    @Test
    fun `末尾不是空格时不触发`() {
        assertFalse(should("ab"))
    }

    @Test
    fun `超出时间窗不触发`() {
        assertFalse(should("a ", now = 100L + DoubleSpacePunctuation.TIMEOUT_MS + 1))
    }

    @Test
    fun `未开启时永不触发`() {
        assertFalse(DoubleSpacePunctuation.shouldReplace(false, "a ", 100L, 200L))
    }

    @Test
    fun `没有上一次空格记录时不触发`() {
        assertFalse(DoubleSpacePunctuation.shouldReplace(true, "a ", 0L, 200L))
    }
}