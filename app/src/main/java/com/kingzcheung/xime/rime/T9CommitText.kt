package com.kingzcheung.xime.rime

/**
 * 九键（T9）回车提交的完整编码。
 *
 * 回车要把「已半提交的片段」和「当前编码」原样拼起来上屏，两段是独立文本，
 * 不能走展示层的 [com.kingzcheung.xime.util.PreeditMergeHelper] 去重合并——
 * 那会把重复字吞掉（半提交「哈哈」+ 当前编码「ha」会变成「哈ha」）。
 *
 * 当前编码来自展示用 preedit，可能带调拼音（万象这类方案），需要先归一化成
 * 无调写法，再去掉空格与分词符。
 */
object T9CommitText {

    /** 带调字母 → 无调写法（ü→v，与 Rime algebra 的 xlit 口径一致）。 */
    private val PLAIN_MAP: Map<Char, Char> = buildMap {
        fun put(chars: String, plain: Char) = chars.forEach { put(it, plain) }
        put("āáǎà", 'a')
        put("ōóǒò", 'o')
        put("ēéěè", 'e')
        put("īíǐì", 'i')
        put("ūúǔù", 'u')
        put("ǖǘǚǜü", 'v')
        put("ńňǹ", 'n')
        put("ḿ", 'm')
    }

    /** 去掉声调；非带调字符原样保留。 */
    fun plain(text: String): String = buildString(text.length) {
        for (c in text) append(PLAIN_MAP[c] ?: c)
    }

    /**
     * 拼接半提交片段与当前编码并归一化。
     *
     * 片段之间直接相连（不去重、不加分隔）；当前编码去掉空格与 ' 分词符，
     * 这两者只是 rime 渲染音节边界用的，不属于用户输入。
     */
    fun commitText(partialTexts: List<String>, currentCode: String): String =
        plain(partialTexts.joinToString("") + currentCode)
            .replace(" ", "")
            .replace("'", "")
}
