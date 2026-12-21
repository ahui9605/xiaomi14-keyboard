package com.kingzcheung.xime.service

import com.kingzcheung.xime.correction.english.*

internal data class UndoRecord(
    val word: EnglishWordSession, val corrected: String, val separator: String,
    val committedAt: Long, val key: QueryKey, val editor: EditorTarget? = null,
) {
    val expected get() = corrected + separator
}

internal data class JoinGuard(val record: UndoRecord) {
    fun recovery(next: String, now: Long): String? {
        if (now - record.committedAt !in 0..600 || record.word.protectedToken ||
            record.word.startUtf16 < 0 || !record.word.raw.isEnglishWord()
        ) return null
        val c = next.singleOrNull() ?: return null
        if (record.separator !in listOf(".", ":") || !(c in 'a'..'z' || c.isDigit() || c in "/\\-_")) return null
        return record.word.raw + record.separator + next
    }
}

internal class EnglishBoundaryState {
    private var last: UndoRecord? = null
    private var addressBoundary = false
    var pending: PendingLearningEvent? = null
        private set

    fun finish(record: UndoRecord?, learning: PendingLearningEvent?, separator: String? = record?.separator) {
        addressBoundary = separator == "." || separator == ":"
        last = record
        pending = learning
    }

    fun clear() = finish(null, null)

    fun consumeUndo(now: Long, longPress: Boolean): UndoRecord? {
        val record = last
        clear()
        return record?.takeIf { !longPress && now - it.committedAt in 0..5000 }
    }

    fun join(next: String, now: Long): Pair<UndoRecord, String>? {
        val record = last ?: return null
        return JoinGuard(record).recovery(next, now)?.let { record to it }
    }

    fun advance(next: String): PendingLearningEvent? {
        val event = pending
        val connected = (addressBoundary && next != " ") || englishBoundary(next) == EnglishBoundary.JOINER
        clear()
        return event?.takeIf { !connected && (next == " " || next.singleOrNull()?.isAsciiLetter() == true) }
    }

    fun correction(
        word: EnglishWordSession, separator: String, result: ResultEn?, punctuation: Boolean,
    ): String? {
        if (word.rejected || word.lockedOriginal || word.protectedToken || result?.decision != Decision.AUTO ||
            result.raw != word.raw || result.session != word.session || result.revision != word.revision
        ) return null
        return when (englishBoundary(separator)) {
            EnglishBoundary.SPACE -> result.autoText
            EnglishBoundary.TERMINAL -> result.autoText.takeIf { punctuation }
            else -> null
        }
    }
}
