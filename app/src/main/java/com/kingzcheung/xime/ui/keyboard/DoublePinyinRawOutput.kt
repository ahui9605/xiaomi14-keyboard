package com.kingzcheung.xime.ui.keyboard

/**
 * 双拼「显示原始输出」时把键入串两两分组：vjkd → vj kd。
 *
 * 双拼每两键一个音节，连写成一串很难对齐；分组后能直接看出每次按键对应的音节边界。
 * 奇数长度时最后一组为单字符。
 */
internal object DoublePinyinRawOutput {
    fun group(raw: String): String {
        if (raw.length <= 2) return raw
        return raw.chunked(2).joinToString(" ")
    }

    /**
     * 原始输出气泡的最终文本。
     *
     * Rime 逐词选择部分候选后，已选中的候选文本会拼进 preedit 前缀，而 input
     * 仍保留包含已消费编码的完整键入串；此时只显示 input 会让已选内容从候选栏
     * 消失。检测到 preedit 里已有非拼音的已选内容时回退到 preedit，否则仍按
     * 两两分组显示原始键入串。
     */
    fun display(input: String, preedit: String): String {
        if (preedit.any { !isPinyinDisplayChar(it) }) return preedit
        if (input.isEmpty()) return preedit
        return group(input)
    }

    private fun isPinyinDisplayChar(ch: Char): Boolean =
        ch.isLetter() && ch.lowercaseChar() in 'a'..'z' || ch == ' ' || ch == '\'' || ch == 'ü'
}