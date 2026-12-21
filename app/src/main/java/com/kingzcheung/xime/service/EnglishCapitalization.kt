package com.kingzcheung.xime.service

import android.text.InputType

enum class ShiftOrigin { NONE, MANUAL, AUTOMATIC }
data class EnglishCaretAnchor(val session: Long, val position: Int)

internal class EnglishCapitalization {
    var origin = ShiftOrigin.NONE
        private set
    private var automaticAnchor: EnglishCaretAnchor? = null
    private var suppressedAnchor: EnglishCaretAnchor? = null

    fun manual(enabled: Boolean) {
        suppressedAnchor = if (!enabled && origin == ShiftOrigin.AUTOMATIC) automaticAnchor else null
        origin = if (enabled) ShiftOrigin.MANUAL else ShiftOrigin.NONE
    }

    fun suppressed(anchor: EnglishCaretAnchor) = suppressedAnchor == anchor

    fun update(anchor: EnglishCaretAnchor, requested: Boolean): Boolean? {
        if (origin == ShiftOrigin.MANUAL) return null
        if (suppressedAnchor != anchor) suppressedAnchor = null
        automaticAnchor = anchor
        val enabled = requested && !suppressed(anchor)
        origin = if (enabled) ShiftOrigin.AUTOMATIC else ShiftOrigin.NONE
        return enabled
    }

    fun reset(keepSuppression: Boolean = false) {
        origin = ShiftOrigin.NONE
        automaticAnchor = null
        if (!keepSuppression) suppressedAnchor = null
    }

    companion object {
        private val abbreviations = setOf("mr.", "mrs.", "ms.", "dr.", "prof.", "e.g.", "i.e.", "etc.", "vs.")

        fun sentenceStart(left: String, truncated: Boolean): Boolean {
            if (left.isEmpty()) return !truncated
            if (!left.last().isWhitespace()) return false
            val text = left.trimEnd(' ', '\t', '\u00a0')
            if (text.isEmpty()) return !truncated
            if (text.last() == '\n') return true
            val token = text.takeLastWhile { !it.isWhitespace() }.lowercase()
            return text.last() in ".!?。！？" && token !in abbreviations &&
                !(truncated && token.length == text.length) && !token.dropLast(1).contains('.')
        }

        fun predicted(text: String, type: Int, enabled: Boolean) = when {
            !enabled -> text
            type and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0 -> text.uppercase()
            type and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0 -> text.replaceFirstChar { it.uppercaseChar() }
            else -> text
        }

        fun requested(inputType: Int, caps: Int, left: String, truncated: Boolean): Boolean {
            val flags = caps and inputType
            if (flags and InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0) return true
            if (flags and InputType.TYPE_TEXT_FLAG_CAP_WORDS != 0) return true
            return flags and InputType.TYPE_TEXT_FLAG_CAP_SENTENCES != 0 && sentenceStart(left, truncated)
        }
    }
}
