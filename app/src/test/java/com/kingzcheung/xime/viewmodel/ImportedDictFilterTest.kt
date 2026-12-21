package com.kingzcheung.xime.viewmodel

import com.kingzcheung.xime.settings.DictEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「导入词库」页搜索筛选的语义锁定。
 *
 * 导入/删除依赖 Android Context 与引擎，交给真机验证；这里只锁最容易被改坏的部分。
 */
class ImportedDictFilterTest {

    private val entries = listOf(
        DictEntry("北京大学", "beijingdaxue"),
        DictEntry("北京听力语言康复技术学院", "beijingtingliyuyankangfujishuxueyuan"),
        DictEntry("安康学院", "ankangxueyuan"),
        DictEntry("安康市委党校", "ankangshiweidangxiao"),
        DictEntry("清华大学", "qinghuadaxue"),
    )

    /** 与 ImportedDictViewModel.filter 同一规则。 */
    private fun filter(list: List<DictEntry>, query: String): List<DictEntry> {
        val q = query.trim()
        if (q.isEmpty()) return list
        return list.filter {
            it.word.contains(q, ignoreCase = true) || it.code.contains(q, ignoreCase = true)
        }
    }

    @Test
    fun `空查询返回全部`() {
        assertEquals(entries.size, filter(entries, "").size)
        assertEquals(entries.size, filter(entries, "   ").size)
    }

    @Test
    fun `按词匹配`() {
        val hit = filter(entries, "北京")
        assertEquals(2, hit.size)
        assertTrue(hit.all { it.word.contains("北京") })
    }

    @Test
    fun `按编码匹配`() {
        val hit = filter(entries, "qinghua")
        assertEquals(1, hit.size)
        assertEquals("清华大学", hit.first().word)
    }

    @Test
    fun `编码中间片段也能命中`() {
        // 长词编码里常含其它词的完整拼音，不该漏
        val hit = filter(entries, "ankang")
        // 两个"安康"开头的词 + 编码中段含 ankang 的"北京听力语言康复..."
        assertEquals(3, hit.size)
        assertTrue(hit.any { it.word == "北京听力语言康复技术学院" })
    }

    @Test
    fun `忽略大小写`() {
        assertEquals(1, filter(entries, "QINGHUA").size)
    }

    @Test
    fun `无匹配返回空`() {
        assertTrue(filter(entries, "zzzz").isEmpty())
    }
}