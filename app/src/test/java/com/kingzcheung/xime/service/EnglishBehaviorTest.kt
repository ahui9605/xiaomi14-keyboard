package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.correction.english.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

@RunWith(Parameterized::class)
class EnglishBehaviorTest(private val id: String, private val operation: String, private val expected: String, private val rejects: Int) {
    companion object {
        @JvmStatic
        @Parameterized.Parameters(name = "{0}")
        fun rows(): List<Array<Any>> = EnglishBehaviorTest::class.java.getResourceAsStream("/english/behavior.tsv")!!
            .bufferedReader().useLines { lines ->
                lines.drop(1).map {
                    val p = it.replace('␠', ' ').split('\t')
                    arrayOf<Any>(p[0], p[2], p[3], p[4].toInt())
                }.toList().also { assertEquals(22, it.size) }
            }
    }

    private val policy = EnglishEditorPolicy.classify(EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT or when (id) {
            "email" -> InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            "url" -> InputType.TYPE_TEXT_VARIATION_URI
            else -> 0
        }
    }, false)
    private val state = EnglishBoundaryState()
    private val geometry = Geometry(1, 1, 1, 1, 1, emptyList())
    private var word: EnglishWordSession? = null
    private var text = ""
    private var now = 1000L
    private var lastSpace = 0L
    private var count = 0
    private var serial = 0L

    private fun result(w: EnglishWordSession): ResultEn? {
        val query = w.snapshotQuery(policy.autocorrect, true, policy.capitalize) ?: return null
        val target = mapOf("Aople" to "apple", "teh" to "the", "Jhon" to "john", "ok" to "OK")[w.raw]
        val batch = NativeBatch(listOfNotNull(target?.let { NativeItem(it, 550000, 0x10000001, -1) }), emptyList(), -1, false)
        return EnglishRules(tuning = EnglishTuning.BALANCED).suggest(
            query, FixtureEngine(batch.takeUnless { id == "loadFail" }, 0.5f), Long.MAX_VALUE,
        ) { false }
    }

    private fun key(w: EnglishWordSession) = QueryKey(1, w.wordId, w.revision, w.startUtf16, w.raw, 1, 0, 0, 0)

    private fun type(c: Char) {
        val s = c.toString()
        state.advance(s)
        if (c.isAsciiLetter()) {
            val ctx = EnglishContext(text.length, text, null, false)
            word = (word ?: EnglishWordSession(
                1, ++serial, text.length, geometry.id, ctx.previous, ctx.sentenceStart, ctx.protected,
            )).appendCommitted(s, null, geometry)
            text += c
            lastSpace = 0
            return
        }
        if (c == ' ' && DoubleSpacePunctuation.shouldReplace(id != "doubleOff", text, lastSpace, now)) {
            text = text.dropLast(1) + resolveDoubleSpacePunctuation(id != "doubleZh", "。")
            lastSpace = 0
            return
        }
        val w = word
        val target = w?.let { state.correction(it, s, result(it), true) }
        if (w != null && target != null) {
            text = text.take(w.startUtf16) + target
            state.finish(UndoRecord(w, target, s, now, key(w)), null)
        }
        text += s
        word = null
        lastSpace = if (c == ' ') now else 0
    }

    private fun step(action: String) {
        when {
            action == "退格" -> {
                val undo = state.consumeUndo(now, false)
                if (undo == null) text = text.dropLast(1) else {
                    assertEquals(undo.expected, text.drop(undo.word.startUtf16))
                    text = text.take(undo.word.startUtf16) + undo.word.raw
                    word = undo.word.restored(++serial, geometry)
                    count++
                }
                lastSpace = 0
            }
            "点" in action -> {
                action.substringBefore("点").forEach(::type)
                val pick = action.substringAfter("点")
                val w = checkNotNull(word)
                val row = EnglishDisplayRow.create(key(w), result(w))
                if (pick.startsWith("左")) {
                    assertEquals(EnglishCellKind.ORIGINAL, row.cells.first().token.kind)
                    word = w.copy(lockedOriginal = true, revision = w.revision + 1)
                    pick.drop(1).forEach(::type)
                } else {
                    val token = row.cells.single { it.token.text == pick }.token
                    assertTrue(row.accepts(token))
                    text = text.take(w.startUtf16) + token.text
                    word = null
                }
            }
            action == "逗号" -> type(',')
            action.startsWith("已有好再按") -> { text = "好"; type(' ') }
            else -> action.forEach(::type)
        }
    }

    @Test fun replay() {
        val actual = operation.split('|').map {
            now += if (id == "doubleLate") 451 else 90
            step(it)
            text
        }
        assertEquals(expected.split('|'), actual)
        assertEquals(rejects, count)
    }
}
