package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Test

/** 行内拼音显示串（BRO-518）：自动音节分隔 ' → 空格，用户自己按的 ' 保留，长度不变。 */
class InlinePreeditTest {

    @Test
    fun autoDelimiterBecomesSpace() {
        assertEquals("wo bu qing chu", inlinePreeditText("wo'bu'qing'chu", "wobuqingchu"))
    }

    @Test
    fun noDelimiterUnchanged() {
        assertEquals("ni", inlinePreeditText("ni", "ni"))
        assertEquals("wo bu", inlinePreeditText("wo bu", "wobu"))
    }

    @Test
    fun userTypedApostropheKept() {
        assertEquals("xi'an", inlinePreeditText("xi'an", "xi'an"))
        assertEquals("wo bu'an", inlinePreeditText("wo'bu'an", "wobu'an"))
    }

    @Test
    fun selectedHanziPrefixKept() {
        assertEquals("我bu qing", inlinePreeditText("我bu'qing", "wobuqing"))
    }

    @Test
    fun lengthUnchanged() {
        val display = "ce'shi'jin'xing'yi'xia'ce'dhi"
        assertEquals(display.length, inlinePreeditText(display, "ceshijinxingyixiacedhi").length)
    }
}
