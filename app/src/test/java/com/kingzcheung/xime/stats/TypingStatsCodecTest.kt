package com.kingzcheung.xime.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 统计文本格式的往返：备份打包、手动导出、恢复导入都依赖 encode/decode 对称。
 *
 * 只测纯数据层——TypingStats 的 IO 需要 Context，端到端在真机上验。
 */
class TypingStatsCodecTest {

    private fun sample(): TypingStatsData {
        val d = TypingStatsData()
        d.add(0, TypingStatsData.Day.CHARS, 12)
        d.add(0, TypingStatsData.Day.KEYS, 40)
        d.add(0, TypingStatsData.Day.DELETES, 3)
        d.add(0, TypingStatsData.Day.CORRECTIONS, 2)
        d.add(0, TypingStatsData.Day.ACTIVE_MS, 30_000)
        d.add(0, TypingStatsData.Day.ACTIVE_CHARS, 10)
        d.fixes[TypingStatsData.Fix.REPLACE.ordinal] = 2
        d.wrongPairs[23 * 26 + 2] = 1
        d.bestSpeed = 142
        d.bestDayChars = 12
        d.bestDay = 0
        d.combo("rime_ice|full|zh", "简体全拼")?.counts?.set(TypingStatsData.Combo.CHARS, 12)
        return d
    }

    @Test
    fun `编码解码往返保留各项计数`() {
        val src = sample()
        val back = TypingStatsData.decode(src.encode())
        assertEquals(12L, back.total[TypingStatsData.Day.CHARS])
        assertEquals(40L, back.total[TypingStatsData.Day.KEYS])
        assertEquals(2L, back.total[TypingStatsData.Day.CORRECTIONS])
        assertEquals(2L, back.fixes[TypingStatsData.Fix.REPLACE.ordinal])
        assertEquals(1L, back.wrongPairs[23 * 26 + 2])
        assertEquals(142L, back.bestSpeed)
        assertEquals(12L, back.chars(0))
        assertEquals(12L, back.comboList().first().chars)
    }

    @Test
    fun `语音字数随总字数保存并可按日读取`() {
        val d = TypingStatsData()
        d.add(3, TypingStatsData.Day.CHARS, 8)
        d.add(3, TypingStatsData.Day.VOICE_CHARS, 5)

        val back = TypingStatsData.decode(d.encode())
        assertEquals(8L, back.chars(3))
        assertEquals(5L, back.voiceChars(3))
        assertEquals(5L, back.total[TypingStatsData.Day.VOICE_CHARS])
        assertEquals(0L, back.voiceChars(4))
    }

    @Test
    fun `旧格式缺少语音列时按零读取`() {
        val old = TypingStatsData.decode("v=1\ntotal=8\nd3=8")
        assertEquals(8L, old.chars(3))
        assertEquals(0L, old.voiceChars(3))
    }

    @Test
    fun typingAndVoiceAreSeparateSpeedRowsAndKeepBreakdown() {
        val stats = TypingStatsData()
        stats.add(0, TypingStatsData.Day.CHARS, 150)
        stats.add(0, TypingStatsData.Day.VOICE_CHARS, 50)
        stats.add(0, TypingStatsData.Day.ACTIVE_CHARS, 100)
        stats.add(0, TypingStatsData.Day.ACTIVE_MS, 60_000)
        stats.sources[TypingStatsData.Source.VOICE.ordinal] = 50
        stats.combo("kb/zh/full/qwerty", "简体全拼")?.apply {
            counts[TypingStatsData.Combo.CHARS] = 100
            counts[TypingStatsData.Combo.ACTIVE_CHARS] = 100
            counts[TypingStatsData.Combo.ACTIVE_MS] = 60_000
        }
        val rows = TypingStatsText.speedRows(stats)
        assertEquals(listOf("打字", "语音", "简体全拼"), rows.map { it.label })
        assertEquals(100L, rows[0].chars)
        assertEquals("100 字/分", rows[0].speed)
        assertEquals(50L, rows[1].chars)
        assertEquals(null, rows[1].speed)
        assertEquals(listOf("打字", "语音", "简体全拼"), TypingStatsText.speedRows(stats, forShare = true).map { it.label })
    }

    @Test
    fun voiceOnlyHistoryIsNotCountedAsTyping() {
        val stats = TypingStatsData()
        stats.add(0, TypingStatsData.Day.CHARS, 80)
        stats.add(0, TypingStatsData.Day.VOICE_CHARS, 80)
        assertEquals(listOf("语音"), TypingStatsText.speedRows(stats).map { it.label })
    }

    @Test
    fun `编码以版本号开头`() {
        assertTrue(sample().encode().startsWith("v=1"))
    }

    @Test
    fun `坏行与空文本不会抛异常`() {
        val empty = TypingStatsData.decode("")
        assertEquals(0L, empty.total[TypingStatsData.Day.CHARS])
        // 未知键、缺等号、数值非法：逐行跳过，不影响其余行
        val mixed = TypingStatsData.decode("v=1\ngarbage\nunknown=1,2,3\ntotal=x,y,z\nhours=1")
        assertEquals(0L, mixed.total[TypingStatsData.Day.CHARS])
        assertEquals(1L, mixed.hours[0])
    }
}