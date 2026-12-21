package com.kingzcheung.xime.rime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 九键回车提交文本（#1371 本地适配）。
 *
 * 关键回归点：半提交片段与当前编码是两段独立文本，拼接时**不能去重**，
 * 否则重复字（「哈哈」+「ha」）会被展示层的合并逻辑吞掉一个字。
 */
class T9CommitTextTest {

    @Test
    fun `无半提交时提交当前编码`() {
        assertEquals("nihao", T9CommitText.commitText(emptyList(), "ni hao"))
        assertEquals("nihao", T9CommitText.commitText(emptyList(), "ni'hao"))
    }

    @Test
    fun `半提交片段与编码直接相连且不吞重复字`() {
        assertEquals("哈哈ha", T9CommitText.commitText(listOf("哈哈"), "ha"))
        assertEquals("看o", T9CommitText.commitText(listOf("看"), "o"))
        assertEquals("在看", T9CommitText.commitText(listOf("在", "看"), ""))
    }

    @Test
    fun `带调编码归一化为无调`() {
        assertEquals("nihao", T9CommitText.commitText(emptyList(), "nǐ hǎo"))
        assertEquals("dan", T9CommitText.commitText(emptyList(), "dàn"))
        assertEquals("lv", T9CommitText.commitText(emptyList(), "lǚ"))
    }

    @Test
    fun `展示用 prompt 不在编码里时按原样透传`() {
        assertEquals("z", T9CommitText.commitText(emptyList(), "z"))
    }

    @Test
    fun `plain 只去声调不动其它字符`() {
        assertEquals("haha", T9CommitText.plain("hāhǎ"))
        assertEquals("x", T9CommitText.plain("x"))
    }

    @Test
    fun `数字回退不进入提交文本（由调用方过滤）`() {
        // 调用方在 preedit 含数字时传空编码，这里校验拼接结果只剩半提交片段
        assertEquals("在看", T9CommitText.commitText(listOf("在", "看"), ""))
        assertEquals("", T9CommitText.commitText(emptyList(), ""))
    }
}
