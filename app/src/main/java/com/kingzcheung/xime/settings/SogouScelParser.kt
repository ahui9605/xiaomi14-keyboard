package com.kingzcheung.xime.settings

import java.io.ByteArrayOutputStream

/**
 * 搜狗细胞词库（`.scel`）解析。
 *
 * 文件结构（全部小端）：
 * ```
 * 0x00  u32  头部长度（恒为 0x1540，拼音表起始偏移）
 * 0x04  "DCS\x01"  魔数
 * ...   标题/分类/描述等 UTF-16LE 字符串（仅取用标题）
 * 0x1540 u32 拼音表条目数 N，随后 2 字节填充
 *        重复 N 次：[u16 字节长度][UTF-16LE 拼音][u16 序号]
 * 之后   词条记录，重复到文件末尾：
 *        [u16 音节字节长][u16 拼音下标 × k][u16 词字节长][UTF-16LE 词][u16 附加块长=10][10 字节附加块]
 * ```
 *
 * 词条区的结束位置没有显式声明，且附加块之外可能有零散填充，因此按记录逐条前进，
 * 遇到不合格的字节就 2 字节对齐地重同步——解析结果以"恰好走到文件尾"为自校验条件。
 */
object SogouScelParser {

    /** 解析出的一个词条。 */
    data class Entry(
        /** 词条文本。 */
        val word: String,
        /** 逐字拼音，如 `["bei","jing","da","xue"]`。 */
        val syllables: List<String>,
    ) {
        /** 连写全拼，供 Rime 码表当编码用。 */
        val code: String get() = syllables.joinToString("")

        /** 首字母缩写（"北京大学" → "bjdx"）。 */
        val abbreviation: String get() = syllables.mapNotNull { it.firstOrNull()?.toString() }.joinToString("")
    }

    /** 解析结果；[dictionaryName] 取自文件头部的标题。 */
    data class Result(
        val dictionaryName: String,
        val entries: List<Entry>,
    )

    /** 头部长度字段的固定值（拼音表从该偏移开始）。 */
    private const val HEADER_LENGTH = 0x1540

    /** 单条音节序列的字节上限（正常音节 2~12 字节，留余量）。 */
    private const val MAX_SYLLABLE_BYTES = 256

    /** 单个词条的字节上限（最长机构名也不过几十字）。 */
    private const val MAX_WORD_BYTES = 400

    /** 附加块固定 10 字节；不为此值时不认为该记录有效。 */
    private const val EXTRA_BLOCK_BYTES = 10

    /**
     * 解析整个 `.scel`。
     *
     * @throws IllegalArgumentException 文件头不是搜狗细胞词库或结构损坏
     */
    fun parse(bytes: ByteArray): Result {
        require(bytes.size > HEADER_LENGTH) { "文件太小，不是搜狗细胞词库" }
        require(bytes[4] == 'D'.code.toByte() && bytes[5] == 'C'.code.toByte() &&
            bytes[6] == 'S'.code.toByte()) { "文件头不是 DCS，不是搜狗细胞词库" }

        val title = readTitle(bytes)
        val (syllables, wordAreaStart) = readSyllableTable(bytes)
        val entries = readEntries(bytes, wordAreaStart, syllables)
        return Result(title, entries)
    }

    /**
     * 解析并返回码表条目，编码是**连写全拼**（`abagaqiweidangxiao`）。
     *
     * 必须连写，不能写成空格分词的音节串。这条通道是
     * `table_translator` + `dictionary: ""` + `db_class: stabledb`（与 custom_phrase 同款），
     * 翻译器把**原始键入串**直接当查表键（table_translator.cc: `user_dict_->LookupWords(&uter, code)`，
     * 其中 code 就是 input）。表里的键则是 `编码 + " \t" + 词`：
     *   - 连写 `abagaqiweidangxiao` → 与 input 逐字符相同，命中 ✓
     *   - 分词 `a ba ga qi ...` → input 第 2 个字符起就对不上，一条也查不到 ✗
     *
     * 前缀补全由 translator 的 enable_completion 负责（打 `abagaqi` 就能命中整串）。
     */
    fun parseToDictEntries(bytes: ByteArray): Pair<String, List<DictEntry>> {
        val result = parse(bytes)
        val entries = result.entries.mapNotNull { entry ->
            if (entry.code.isEmpty()) null else DictEntry(entry.word, entry.code)
        }
        return result.dictionaryName to entries
    }

    // ── 内部实现 ──

    /**
     * 标题：头部区里第一段"含两个以上汉字且字符集合理"的 UTF-16 字符串。
     *
     * 头部夹着哈希、计数等二进制字段，按偏移硬编码不可靠（不同词库长度不同）。
     * 只认第一段是因为后面还有"词库示例词条"之类的长串，按最长取会挑错。
     */
    private fun readTitle(bytes: ByteArray): String {
        var i = 8
        while (i + 1 < HEADER_LENGTH) {
            val s = readUtf16UntilNul(bytes, i, limit = HEADER_LENGTH)
            if (s.count { it in '\u4e00'..'\u9fff' } >= 2 && s.all(::isTitleChar)) return s
            i += 2
        }
        return ""
    }

    /** 词库名允许出现的字符：汉字、ASCII 可打印、常见中英文括号与分隔符。 */
    private fun isTitleChar(c: Char): Boolean =
        c in '\u4e00'..'\u9fff' || c.code in 0x20..0x7e ||
            c in "（）【】、·—…《》〈〉“”‘’"

    /** 拼音表：返回 (拼音列表, 词条区起始偏移)。 */
    private fun readSyllableTable(bytes: ByteArray): Pair<List<String>, Int> {
        val start = u32(bytes, 0x00)
        require(start == HEADER_LENGTH) { "头部长度字段异常：$start" }
        val count = u32(bytes, start)
        require(count in 1..5000) { "拼音表条目数异常：$count" }

        val syllables = ArrayList<String>(count)
        var i = start + 6 // u32 条目数 + u16 填充
        repeat(count) {
            require(i + 2 <= bytes.size) { "拼音表被截断" }
            val len = u16(bytes, i)
            require(len % 2 == 0 && i + 2 + len + 2 <= bytes.size) { "拼音条目长度异常：$len" }
            syllables += decodeUtf16(bytes, i + 2, len)
            i += 2 + len + 2
        }
        return syllables to i
    }

    /** 逐条读取词条；不合格的字节按 2 字节对齐跳过。 */
    private fun readEntries(bytes: ByteArray, start: Int, syllables: List<String>): List<Entry> {
        val out = ArrayList<Entry>()
        var i = start
        while (i + 4 <= bytes.size) {
            val parsed = tryRecord(bytes, i, syllables)
            if (parsed != null) {
                out += parsed.first
                i = parsed.second
            } else {
                i += 2
            }
        }
        return out
    }

    /** 尝试在 [at] 处解析一条记录；成功返回 (词条, 下一条起始偏移)，失败返回 null。 */
    private fun tryRecord(bytes: ByteArray, at: Int, syllables: List<String>): Pair<Entry, Int>? {
        val syllableBytes = u16(bytes, at)
        if (syllableBytes == 0 || syllableBytes % 2 != 0 || syllableBytes > MAX_SYLLABLE_BYTES) return null

        val wordOffset = at + 2 + syllableBytes
        if (wordOffset + 2 > bytes.size) return null

        val indexes = IntArray(syllableBytes / 2) { u16(bytes, at + 2 + it * 2) }
        if (indexes.any { it >= syllables.size }) return null

        val wordBytes = u16(bytes, wordOffset)
        if (wordBytes == 0 || wordBytes % 2 != 0 || wordBytes > MAX_WORD_BYTES) return null
        val wordEnd = wordOffset + 2 + wordBytes
        if (wordEnd > bytes.size) return null

        val word = decodeUtf16(bytes, wordOffset + 2, wordBytes)
        if (!isPlausibleWord(word)) return null

        // 附加块：固定 10 字节（首 2 字节是其长度字段）
        if (wordEnd + 2 > bytes.size) return null
        if (u16(bytes, wordEnd) != EXTRA_BLOCK_BYTES) return null
        val next = wordEnd + 2 + EXTRA_BLOCK_BYTES
        if (next > bytes.size) return null

        return Entry(word, indexes.map { syllables[it] }) to next
    }

    /** 词语只由汉字/假名/ASCII 可打印字符构成，且不含控制字符。 */
    private fun isPlausibleWord(word: String): Boolean {
        if (word.isEmpty()) return false
        return word.all { c ->
            c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' || (c.code in 0x20..0x7e)
        }
    }

    private fun u16(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, at: Int): Int =
        (b[at].toInt() and 0xFF) or
            ((b[at + 1].toInt() and 0xFF) shl 8) or
            ((b[at + 2].toInt() and 0xFF) shl 16) or
            ((b[at + 3].toInt() and 0xFF) shl 24)

    private fun decodeUtf16(b: ByteArray, at: Int, len: Int): String =
        String(b, at, len, Charsets.UTF_16LE)

    private fun readUtf16UntilNul(b: ByteArray, at: Int, limit: Int): String {
        val out = ByteArrayOutputStream()
        var i = at
        while (i + 1 < limit && i + 1 < b.size) {
            val lo = b[i].toInt() and 0xFF
            val hi = b[i + 1].toInt() and 0xFF
            if (lo == 0 && hi == 0) break
            out.write(lo)
            out.write(hi)
            i += 2
        }
        return String(out.toByteArray(), Charsets.UTF_16LE)
    }
}
