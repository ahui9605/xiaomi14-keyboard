package com.kingzcheung.xime.service

/**
 * 连按两次空格插入标点的判定。
 *
 * 仅当第一次空格确实以空格字符上屏、且第二次空格在 [TIMEOUT_MS] 内到达时触发；
 * 光标前必须是「非空格字符 + 空格」两个字符——只判断末尾是空格的话，
 * 光标本来就在行首时（第一次空格把空文本变成 " "）也会触发，
 * 表现为没有任何输入也能凭空插入标点。
 */
internal object DoubleSpacePunctuation {
    /** 两次空格的最大间隔：超过则视为普通连续空格。 */
    const val TIMEOUT_MS = 450L

    fun shouldReplace(
        enabled: Boolean,
        previousText: String?,
        lastSpaceAt: Long,
        now: Long,
    ): Boolean {
        if (!enabled) return false
        if (lastSpaceAt <= 0L || now < lastSpaceAt) return false
        if (now - lastSpaceAt > TIMEOUT_MS) return false
        // 需要「一个非空格的可见字符 + 一个空格」：只有一个空格说明前面什么都没有
        val text = previousText.orEmpty()
        if (text.length < 2) return false
        if (!text.endsWith(" ")) return false
        return !text[text.length - 2].isWhitespace()
    }
}
internal fun resolveDoubleSpacePunctuation(ascii: Boolean, configured: String): String =
    if (!ascii) configured.ifBlank { "。" } else when (configured) {
        "", "。" -> "."
        "！" -> "!"
        "？" -> "?"
        "，" -> ","
        else -> configured
    }
