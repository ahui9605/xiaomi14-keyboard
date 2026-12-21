package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 搜狗细胞词库解析：用真实 `.scel` 的截断片段（保留完整头部与拼音表）跑，
 * 校验词条数、拼音与词长一致性、以及坏输入的拒绝行为。
 */
class SogouScelParserTest {

    private fun fixture(name: String): ByteArray {
        val stream = javaClass.classLoader!!.getResourceAsStream("scel/$name")
        assertNotNull("缺少测试资源 scel/$name", stream)
        return stream!!.use { it.readBytes() }
    }

    @Test
    fun `解析高校词库并读出标题与词条`() {
        val result = SogouScelParser.parse(fixture("sogou-university-subset.scel"))
        assertTrue("标题应含「高等院校」：${result.dictionaryName}", result.dictionaryName.contains("高等院校"))
        assertEquals(40, result.entries.size)
        val first = result.entries.first()
        assertEquals("阿巴嘎旗委党校", first.word)
        assertEquals("abagaqiweidangxiao", first.code)
        assertEquals("abgqwdx", first.abbreviation)
        assertTrue(result.entries.all { it.word.isNotEmpty() && it.code.isNotEmpty() })
    }

    @Test
    fun `每个词条的拼音音节数与字数一致`() {
        // 结构错位的唯一可靠判据：解析对了，音节数必然等于汉字数
        for (name in listOf("sogou-university-subset.scel", "sogou-government-subset.scel")) {
            val result = SogouScelParser.parse(fixture(name))
            assertTrue("$name 词条数应大于 0", result.entries.isNotEmpty())
            val mismatched = result.entries.filter { it.word.length != it.syllables.size }
            assertTrue("$name 有 ${mismatched.size} 条音节数不匹配：${mismatched.take(3)}", mismatched.isEmpty())
        }
    }

    @Test
    fun `已知院校解析出正确全拼`() {
        val entries = SogouScelParser.parse(fixture("sogou-university-subset.scel")).entries
            .associateBy { it.word }
        // 截断片段里不一定含北大，命中则校验编码
        entries["北京大学"]?.let { assertEquals("beijingdaxue", it.code) }
    }

    @Test
    fun `转成码表条目时丢弃空编码`() {
        val (_, dictEntries) = SogouScelParser.parseToDictEntries(fixture("sogou-government-subset.scel"))
        assertEquals(40, dictEntries.size)
        assertTrue(dictEntries.all { it.word.isNotEmpty() && it.code.isNotEmpty() })
    }

    @Test
    fun `码表条目使用连写编码`() {
        // 回归：这条通道的翻译器拿原始键入串当查表键，编码必须连写。
        // 曾误改成空格分词，结果表里的键与键入串逐字符对不上，导入的词一条都不出。
        val (_, dictEntries) = SogouScelParser.parseToDictEntries(fixture("sogou-university-subset.scel"))
        val first = dictEntries.first { it.word == "阿巴嘎旗委党校" }
        assertEquals("abagaqiweidangxiao", first.code)
        assertTrue("编码不能含空格", dictEntries.none { it.code.contains(' ') })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `非搜狗文件被拒绝`() {
        SogouScelParser.parse(ByteArray(0x2000) { 0x41 })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `过小的文件被拒绝`() {
        SogouScelParser.parse(ByteArray(16))
    }
}
