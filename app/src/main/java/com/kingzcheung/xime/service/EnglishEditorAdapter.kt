package com.kingzcheung.xime.service

import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import android.view.inputmethod.InputConnection
import com.kingzcheung.xime.correction.english.isEnglishWord

internal data class EnglishContext(
    val caret: Int, val before: String, val after: Char?, val truncated: Boolean,
) {
    private val codeContext get(): Boolean {
        val line = before.substringAfterLast('\n').trimEnd()
        if (line.isEmpty()) return false
        if (line.last() in "=+@_$/\\#`{<|&" || line.endsWith("->")) return true
        val left = line.trimEnd('(', '[').trimEnd()
        val token = left.takeLastWhile { !it.isWhitespace() }.trimStart('(')
        return (left != line && token.isNotEmpty()) || token in declarations ||
            token.startsWith("-") || line.startsWith("$ ") || line.contains(" = ") ||
            line.contains(":=") || line.contains("=>")
    }

    fun endsAt(start: Int, text: String): Boolean = start >= 0 && caret == start + text.length &&
        before.endsWith(text) && (after == null || after.isWhitespace() || after in AUTO_TERMINALS)

    fun accepts(start: Int, text: String): Boolean {
        if (!endsAt(start, text)) return false
        val prefix = before.dropLast(text.length)
        return if (text == " ") prefix.lastOrNull()?.isWhitespace() == false
        else !copy(caret = start, before = prefix).protected
    }

    private companion object {
        val declarations = setOf("var", "val", "fun", "def", "const", "let", "class", "import", "for",
            "int", "long", "short", "float", "double", "boolean", "bool", "char", "byte", "string",
            "String", "Int", "Long", "Double", "Float", "Char", "Boolean", "auto", "size_t", "void",
            "struct", "enum", "interface", "function", "return", "export")
    }

    val protected get() = codeContext || (before.isEmpty() && truncated) ||
        (before.isNotEmpty() && !before.last().isWhitespace() && before.last() !in "([“\"") ||
        (after != null && !after.isWhitespace() && after !in AUTO_TERMINALS)
    val sentenceStart get() = EnglishCapitalization.sentenceStart(before, truncated)
    val previous get() = before.trimEnd().takeLastWhile { !it.isWhitespace() }
        .takeIf { !sentenceStart && (!truncated || it.length < before.trimEnd().length) && it.isEnglishWord() }
}

internal class EnglishEditorAdapter(
    private val service: XimeInputMethodService,
    private val reads: CoroutineScope,
) {
    enum class Result {
        WRITTEN, NOT_SENT, REJECTED_UNCHANGED, UNCERTAIN, STALE;

        val retryKey get() = this == NOT_SENT || this == REJECTED_UNCHANGED
    }

    fun read(ic: InputConnection?, count: Int = 96): EnglishContext? {
        if (ic == null || Build.VERSION.SDK_INT < 31) return null
        return runCatching {
            val st = ic.getSurroundingText(count, 1, 0) ?: return null
            val i = st.selectionStart
            if (st.offset < 0 || i != st.selectionEnd || i !in 0..st.text.length) return null
            EnglishContext(st.offset + i, st.text.subSequence(0, i).toString(), st.text.getOrNull(i), st.offset > 0)
        }.getOrNull()
    }

    suspend fun readAsync(editor: EditorTarget, count: Int, deadline: Long = Long.MAX_VALUE): EnglishContext? {
        val remaining = minOf(40L, (deadline - System.nanoTime()) / 1_000_000L)
        if (remaining < 1 || !service.isCurrent(editor) || !service.englishContextAllowed()) return null
        val version = service.englishEditVersion
        val task = reads.async {
            if (service.isCurrent(editor) && service.englishContextAllowed()) read(editor.connection, count) else null
        }
        val context = withTimeoutOrNull(remaining) { task.await() }
        if (context == null) task.cancel()
        return context?.takeIf { service.isCurrent(editor) && version == service.englishEditVersion }
    }

    suspend fun matches(editor: EditorTarget, start: Int, expected: String, deadline: Long = Long.MAX_VALUE): Boolean {
        if (!service.isCurrent(editor) || !service.englishRangeAllowed()) return false
        val state = readAsync(editor, 96, deadline) ?: return false
        return service.englishRangeAllowed() && state.accepts(start, expected)
    }

    suspend fun replaceAndFinish(
        editor: EditorTarget, start: Int, raw: String, target: String, separator: String,
        deadline: Long = Long.MAX_VALUE, eligible: () -> Boolean,
    ): Result {
        if (!raw.isEnglishWord() || !target.isEnglishWord() ||
            (separator.isNotEmpty() && englishBoundary(separator) !in setOf(EnglishBoundary.SPACE, EnglishBoundary.TERMINAL))
        ) return Result.NOT_SENT
        return replace(editor, start, raw, target + separator, deadline, eligible)
    }

    suspend fun replace(
        editor: EditorTarget, start: Int, expected: String, replacement: String,
        deadline: Long = Long.MAX_VALUE, eligible: () -> Boolean,
    ): Result {
        if (!service.isCurrent(editor)) return Result.STALE
        if (Build.VERSION.SDK_INT < 34) return Result.NOT_SENT
        val ic = editor.connection ?: return Result.NOT_SENT
        var version = service.englishEditVersion
        val result = verifiedRange(
            start, expected, replacement, deadline,
            current = { service.isCurrent(editor) && version == service.englishEditVersion },
            rangeAllowed = { service.englishRangeAllowed() && service.englishContextAllowed() },
            eligible = eligible,
            read = { readAsync(editor, 96, deadline) },
            send = {
                service.noteEnglishSelfWrite(replacement.length - expected.length)
                version = service.englishEditVersion
                ic.replaceText(start, start + expected.length, replacement, 1, null)
            },
        )
        if (result == Result.REJECTED_UNCHANGED) service.cancelEnglishSelfWrite(replacement.length - expected.length)
        return result
    }

    companion object {
        internal suspend fun verifiedRange(
            start: Int, expected: String, replacement: String, deadline: Long,
            current: () -> Boolean, rangeAllowed: () -> Boolean, eligible: () -> Boolean,
            read: suspend () -> EnglishContext?, send: () -> Boolean,
        ): Result {
            var original: EnglishContext? = null
            var observed: EnglishContext? = null
            return verifiedReplacement(
                deadline, current,
                preflight = {
                    original = if (rangeAllowed() && eligible()) read() else null
                    when {
                        original?.let { it.caret != start + expected.length } == true -> Result.STALE
                        !rangeAllowed() || original?.accepts(start, expected) != true || !eligible() -> Result.NOT_SENT
                        else -> null
                    }
                },
                send = send,
                readBack = {
                    observed = if (rangeAllowed()) read() else null
                    rangeAllowed() && observed?.endsAt(start, replacement) == true
                },
                unchanged = { rangeAllowed() && observed != null && observed == original },
            )
        }

        internal suspend fun verifiedReplacement(
            deadline: Long,
            current: () -> Boolean,
            preflight: suspend () -> Result?,
            send: () -> Boolean,
            readBack: suspend () -> Boolean,
            unchanged: () -> Boolean = { false },
        ): Result {
            if (!current()) return Result.STALE
            if (System.nanoTime() >= deadline) return Result.NOT_SENT
            val failure = preflight()
            if (!current()) return Result.STALE
            if (failure != null) return failure
            if (System.nanoTime() >= deadline) return Result.NOT_SENT
            val accepted = runCatching { send() }.getOrNull()
            if (!current()) return Result.STALE
            val written = readBack()
            return when {
                !current() -> Result.STALE
                written -> Result.WRITTEN
                accepted == false && unchanged() -> Result.REJECTED_UNCHANGED
                else -> Result.UNCERTAIN
            }
        }
    }
}
