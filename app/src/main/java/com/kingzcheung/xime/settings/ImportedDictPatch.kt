package com.kingzcheung.xime.settings

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 导入词库写入 `<schema>.custom.yaml` 的补丁拼装（纯函数，便于单测）。
 *
 * 为什么不再"新建一个 `"engine/translators/+"` 键"：快捷短语（[PersonalDictManager]）
 * 已经占用同一个键。YAML 重复键后写者赢，于是两个功能只有一个生效，而且**没有任何报错**
 * （与上游 issue #1369 同源）。这里改为"找到已有的 translators/+ 列表，把本功能的项合并进去"。
 *
 * 托管块（`# >>> xime:imported-dicts` … `# <<< xime:imported-dicts`）只承载
 * `"imported_dicts"` 这段翻译器配置；块内整块重写，块外一字不动。
 */
object ImportedDictPatch {

    /** 翻译器 id，与 [ImportedDictStore.MERGED_NAME] 保持一致。 */
    const val TRANSLATOR_KEY = "imported_dicts"

    /** 追加到 `engine/translators/+` 的列表项。 */
    const val TRANSLATOR_ITEM = "table_translator@" + TRANSLATOR_KEY

    private const val BLOCK_BEGIN = "# >>> xime:imported-dicts"
    private const val BLOCK_END = "# <<< xime:imported-dicts"

    /** 匹配 `"engine/translators/+":` 这类键行（引号可有可无）。 */
    private val APPEND_KEY = Regex("""^(\s*)"?engine/translators/\+"?\s*:(.*)$""")

    /** 旧版本直接追加的两段式块（无托管标记），升级时要被识别并重写。 */
    private val LEGACY_BLOCK = Regex(
        """\n?(\s*)"engine/translators/\+":\s*\n\s*- table_translator@""" + TRANSLATOR_KEY +
            """\s*\n\s*"""" + TRANSLATOR_KEY + """":\s*(?:\n[ \t]{4}[^\n]*)+"""
    )

    // ── 合并表（stabledb 内容） ──

    /** 九键字母→数字映射，与九键键盘的 ABC/DEF/GHI/JKL/MNO/PQRS/TUV/WXYZ 一致。 */
    private val T9_DIGIT: Map<Char, Char> = buildMap {
        fun put(letters: String, digit: Char) = letters.forEach { put(it, digit) }
        put("abc", '2')
        put("def", '3')
        put("ghi", '4')
        put("jkl", '5')
        put("mno", '6')
        put("pqrs", '7')
        put("tuv", '8')
        put("wxyz", '9')
    }

    /**
     * 连写全拼 → 九键数字串；含非 a-z 字符（分词、大写拼写外的符号、已有数字）时返回 null。
     *
     * 九键把**数字串**直接当查表键发给引擎（t9_processor 的 fast-path），
     * 因此只有数字码的表项才可能在九键命中。
     */
    fun t9Code(plainCode: String): String? {
        if (plainCode.isEmpty()) return null
        val sb = StringBuilder(plainCode.length)
        for (c in plainCode) {
            val d = T9_DIGIT[c.lowercaseChar()] ?: return null
            sb.append(d)
        }
        return sb.toString()
    }

    /**
     * 生成合并表（`imported_dicts.txt`）正文。
     *
     * 每个词条写两行：连写全拼（全键盘查表）与九键数字码（九键查表）。
     * 两行指向同一个词、键互不相交；重复项按「词 + 码」去重。
     */
    fun buildMergedTable(entries: List<DictEntry>, includeT9: Boolean = true): String {
        val seen = HashSet<String>()
        val sb = StringBuilder()
        sb.append("# Rime table\n")
        sb.append("# coding: utf-8\n")
        sb.append("#@/db_name\t").append(ImportedDictStore.MERGED_NAME).append('\n')
        sb.append("#@/db_type\ttabledb\n#\n")
        fun emit(word: String, code: String) {
            if (word.isBlank() || code.isBlank()) return
            if (!seen.add(word + "\u0000" + code)) return
            sb.append(word).append('\t').append(code).append('\n')
        }
        for (e in entries) emit(e.word, e.code)
        if (includeT9) {
            for (e in entries) t9Code(e.code)?.let { emit(e.word, it) }
        }
        return sb.toString()
    }

    // ── custom.yaml 拼装 ──

    /** `"imported_dicts"` 配置段；九键关掉前缀补全，只做精确数字码命中。 */
    fun translatorConfigYaml(t9: Boolean): String = buildString {
        append("  \"").append(TRANSLATOR_KEY).append("\":\n")
        append("    dictionary: \"\"\n")
        append("    user_dict: ").append(ImportedDictStore.MERGED_NAME).append('\n')
        append("    db_class: stabledb\n")
        append("    enable_completion: ").append(if (t9) "false" else "true").append('\n')
        // 九键方案会注入 t9_filter，只给「注释非空」的候选做展示转换；导入词库的候选
        // 没有注释，显式让引擎生成注释，避免候选在过滤阶段因空注释被丢掉。
        append("    always_show_comments: ").append(if (t9) "true" else "false").append('\n')
        append("    enable_sentence: false\n")
        append("    initial_quality: ").append(if (t9) 80 else 90).append('\n')
    }

    /**
     * 计算挂载 / 撤下导入词库后的 custom.yaml 全文。
     *
     * @param existing 原文件内容（不存在传空串）
     * @param enable true=挂载；false=只摘掉本功能写入的内容
     * @param t9 目标方案是否为九键（决定翻译器参数）
     */
    fun patchCustomYaml(existing: String, enable: Boolean, t9: Boolean): String {
        var text = LEGACY_BLOCK.replace(removeManagedBlock(existing), "\n")
        text = text.replace(Regex("\n{3,}"), "\n\n").trimEnd()
        if (!enable) {
            val cleaned = removeTranslatorItem(text, TRANSLATOR_ITEM).trimEnd()
            return if (cleaned.isBlank()) "" else cleaned + "\n"
        }
        text = ensureTranslatorItem(text, TRANSLATOR_ITEM)
        return insertConfigBlock(text, translatorConfigYaml(t9))
    }

    /** 摘掉托管块（含标记行），其余内容一字不动。 */
    internal fun removeManagedBlock(text: String): String {
        val pattern = Regex(
            "(?ms)^[ \t]*" + Regex.escape(BLOCK_BEGIN) + ".*?^[ \t]*" +
                Regex.escape(BLOCK_END) + "[ \t]*\r?\n?"
        )
        return pattern.replace(text, "")
    }

    /** 把配置块插到 `patch:` 下；没有 patch 行时新建。 */
    internal fun insertConfigBlock(text: String, body: String): String {
        val rendered = buildString {
            append("  ").append(BLOCK_BEGIN).append('\n')
            append(body.trimEnd('\n')).append('\n')
            append("  ").append(BLOCK_END)
        }
        val cleaned = text.trimEnd()
        if (cleaned.isBlank()) return "patch:\n" + rendered + "\n"
        val inlineEmpty = Regex("""(?m)^patch:[ \t]*\{[ \t]*\}[ \t]*$""")
        val base = if (inlineEmpty.containsMatchIn(cleaned)) {
            inlineEmpty.replaceFirst(cleaned, "patch:")
        } else {
            cleaned
        }
        val patchLine = Regex("(?m)^patch:[ \t]*(?:#.*)?$").find(base)
            ?: return base + "\n\npatch:\n" + rendered + "\n"
        val at = patchLine.range.last + 1
        return base.substring(0, at) + "\n" + rendered + base.substring(at) + "\n"
    }

    /**
     * 确保 `engine/translators/+` 列表里有 [item]。
     *
     * 已有该键（快捷短语写入、或第三方方案自带）时**只往列表里追加一项**，
     * 不再新建同名键；没有该键时才追加新键。
     */
    internal fun ensureTranslatorItem(text: String, item: String): String {
        val lines = text.lines().toMutableList()
        val keyIdx = lines.indexOfFirst { APPEND_KEY.matches(it) }
        val quoted = "\"" + item + "\""
        if (text.isBlank()) {
            return "patch:\n  \"engine/translators/+\":\n    - " + item
        }
        if (keyIdx < 0) {
            return text.trimEnd() + "\n  \"engine/translators/+\":\n    - " + item
        }
        if (lines.any { it.trim() == "- " + item || it.trim() == "- " + quoted }) return text
        val value = APPEND_KEY.matchEntire(lines[keyIdx])?.groupValues?.get(2).orEmpty().trim()

        // 行内列表：["a", "b"] → 在右括号前补一项
        if (value.startsWith("[")) {
            val close = value.lastIndexOf(']')
            if (close >= 0) {
                val inner = value.substring(1, close).trim()
                val sep = if (inner.isEmpty()) "" else ", "
                val next = value.substring(0, close).trimEnd() + sep + quoted + value.substring(close)
                val indent = lines[keyIdx].takeWhile { it == ' ' }
                lines[keyIdx] = indent + "\"engine/translators/+\": " + next
                return lines.joinToString("\n")
            }
        }

        // 块状列表：追加到最后一条 "- xxx" 之后（列表为空时紧跟键行）
        var lastItem = keyIdx
        var i = keyIdx + 1
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank()) { i++; continue }
            val indent = line.length - line.trimStart().length
            if (indent <= 2) break
            if (line.trimStart().startsWith("- ")) lastItem = i
            i++
        }
        val itemIndent = if (lastItem > keyIdx) {
            lines[lastItem].takeWhile { it == ' ' }
        } else {
            lines[keyIdx].takeWhile { it == ' ' } + "  "
        }
        lines.add(lastItem + 1, itemIndent + "- " + item)
        return lines.joinToString("\n")
    }

    /** 从 `engine/translators/+` 列表里摘掉 [item]；列表空了连同键行一起删。 */
    internal fun removeTranslatorItem(text: String, item: String): String {
        val lines = text.lines().toMutableList()
        val quoted = "\"" + item + "\""
        val keyIdx = lines.indexOfFirst { APPEND_KEY.matches(it) }
        val itemIdx = lines.indexOfFirst { it.trim() == "- " + item || it.trim() == "- " + quoted }
        if (itemIdx < 0) {
            // 行内列表形式：从方括号里删掉对应项，别把整行键误删
            if (keyIdx < 0) return text
            val value = APPEND_KEY.matchEntire(lines[keyIdx])?.groupValues?.get(2).orEmpty().trim()
            if (!value.startsWith("[")) return text
            val close = value.lastIndexOf(']')
            if (close < 0) return text
            val rest = value.substring(1, close)
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .filterNot { it.trim('"', '\'') == item }
            val indent = lines[keyIdx].takeWhile { it == ' ' }
            if (rest.isEmpty()) {
                lines.removeAt(keyIdx)
            } else {
                lines[keyIdx] = indent + "\"engine/translators/+\": [" + rest.joinToString(", ") + "]"
            }
            return lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trimEnd()
        }
        lines.removeAt(itemIdx)
        if (keyIdx >= 0) {
            val value = APPEND_KEY.matchEntire(lines[keyIdx])?.groupValues?.get(2).orEmpty().trim()
            if (value.startsWith("[")) {
                val inner = value.substring(1, value.lastIndexOf(']')).trim()
                if (inner.isEmpty() || inner == "\"\"") lines.removeAt(keyIdx)
            } else {
                val hasSibling = lines.drop(keyIdx + 1)
                    .takeWhile { it.isBlank() || (it.length - it.trimStart().length) > 2 }
                    .any { it.trimStart().startsWith("- ") }
                if (!hasSibling) lines.removeAt(keyIdx)
            }
        }
        return lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trimEnd()
    }

    /** 原子写：同目录临时文件 + rename，避免写一半被杀留下坏档（坏档会让整份补丁被丢弃）。 */
    fun write(file: File, content: String) {
        val dir = file.parentFile ?: error("no parent dir: " + file.path)
        dir.mkdirs()
        if (content.isBlank()) {
            file.delete()
            return
        }
        val tmp = File.createTempFile(file.name + ".", ".tmp", dir)
        try {
            tmp.writeText(content, Charsets.UTF_8)
            try {
                Files.move(
                    tmp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }
}
