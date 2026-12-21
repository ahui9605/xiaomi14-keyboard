package com.kingzcheung.xime.service

/**
 * 行内拼音（BRO-518）：把引擎回显的编码变成写进输入框的样子。
 *
 * 照 Gboard：音节之间用空格分开（`wo bu qing chu`）。引擎回显里自动插入的音节分隔符 `'`
 * 换成空格；用户自己按出来的 `'`（原始键入串里有）原样保留。一对一替换，长度不变，
 * 所以 [ImeSessionController] 里按显示串算的光标偏移照样能用。
 *
 * @param display 引擎回显（如 `wo'bu'qing'chu`，可能带已选汉字前缀 `我bu'qing`）
 * @param raw 原始键入串（如 `wobuqingchu`），用来认出用户自己按的 `'`
 */
internal fun inlinePreeditText(display: String, raw: String): String {
    if (display.indexOf('\'') < 0) return display
    val sb = StringBuilder(display.length)
    var r = 0
    for (ch in display) {
        if (r < raw.length && ch == raw[r]) {
            // 和原始键入对得上（包括用户自己按的 '）：原样保留
            sb.append(ch)
            r++
        } else if (ch == '\'') {
            // 引擎自动插入的音节分隔
            sb.append(' ')
        } else {
            // 已选汉字前缀、方案改写过的字符等：原样保留，不推进原始串
            sb.append(ch)
        }
    }
    return sb.toString()
}

/** 断开前没来得及删掉、被宿主定案留在输入框里的行内拼音（BRO-518）。 */
internal class OrphanInline(val pkg: String, val fieldId: Int, val text: String, val end: Int, val at: Long)

/**
 * 回到某个输入框时，从遗留拼音里挑出该删的那一条（BRO-518 返工 1）。
 *
 * 同一 App、同一 fieldId、光标（无选区）正好在那段拼音末尾的几条里，**从新到旧逐条**
 * 比光标前的文字，第一条一字不差的才算；一条都对不上返回 null（不删）。
 * 网页里几个输入框共用一个 fieldId，两段拼音末尾位置也可能相同，只看最新一条会挑错。
 *
 * @param orphans 遗留列表，旧的在前、新的在后
 * @param textBefore 读光标前 n 个字符；读不到返回 null
 */
internal fun pickOrphanInline(
    orphans: List<OrphanInline>,
    pkg: String?,
    fieldId: Int,
    selStart: Int,
    selEnd: Int,
    textBefore: (Int) -> String?,
): OrphanInline? {
    if (selStart != selEnd) return null
    val read = HashMap<Int, String?>()
    for (o in orphans.asReversed()) {
        if (o.pkg != pkg || o.fieldId != fieldId || o.end != selStart) continue
        val before = read.getOrPut(o.text.length) { textBefore(o.text.length) }
        if (before == o.text) return o
    }
    return null
}
