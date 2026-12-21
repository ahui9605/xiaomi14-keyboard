package com.kingzcheung.xime.stats

import org.junit.Assert.assertEquals
import org.junit.Test

/** 纠错统计的类型判定与「想按 x 按成 y」下标。 */
class CorrectionStatsTest {

    private val stats = TypingStatsData()

    @Test
    fun `单字母替换归为错键`() {
        assertEquals(TypingStatsData.Fix.REPLACE, stats.classifyFix("abc", "abd"))
    }

    @Test
    fun `相邻互换归为颠倒`() {
        assertEquals(TypingStatsData.Fix.SWAP, stats.classifyFix("acb", "abc"))
    }

    @Test
    fun `无法判定时兜底为错键`() {
        assertEquals(TypingStatsData.Fix.REPLACE, stats.classifyFix("", "abc"))
        assertEquals(TypingStatsData.Fix.REPLACE, stats.classifyFix("ab", "abcd"))
        assertEquals(TypingStatsData.Fix.REPLACE, stats.classifyFix("abc", "xyz"))
    }

    @Test
    fun `单字母差异能定位到 x 按成 y`() {
        // 想按 c(2) 按成 x(23)
        val idx = stats.wrongPairIndex("abx", "abc")
        assertEquals(23 * 26 + 2, idx)
    }

    @Test
    fun `多字母差异不记字母对`() {
        assertEquals(-1, stats.wrongPairIndex("axy", "abc"))
        assertEquals(-1, stats.wrongPairIndex("abc", "abc"))
    }

    @Test
    fun `非字母不记字母对`() {
        assertEquals(-1, stats.wrongPairIndex("ab1", "abc"))
    }

    @Test
    fun `点选纠错候选时计数`() {
        val d = TypingStatsData()
        d.recordPick(0, 1, "纠错", typedCode = "abx", intendedCode = "abc")
        assertEquals(1L, d.total[TypingStatsData.Day.CORRECTIONS])
        assertEquals(1L, d.total[TypingStatsData.Day.PICKS])
        assertEquals(1L, d.fixes[TypingStatsData.Fix.REPLACE.ordinal])
        // 想按 c 按成 x → 下标 x*26 + c
        assertEquals(1L, d.wrongPairs[23 * 26 + 2])
    }

    @Test
    fun `点选普通候选不计纠错`() {
        val d = TypingStatsData()
        d.recordPick(0, 0, "", typedCode = "abc", intendedCode = "abc")
        assertEquals(0L, d.total[TypingStatsData.Day.CORRECTIONS])
        assertEquals(1L, d.total[TypingStatsData.Day.PICKS])
        assertEquals(0L, d.fixes[TypingStatsData.Fix.REPLACE.ordinal])
    }
}
