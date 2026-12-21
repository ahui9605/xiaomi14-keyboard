package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.correction.english.*
import com.kingzcheung.xime.service.english.XimeKeyboardGeometry
import org.junit.Assert.*
import com.kingzcheung.xime.service.EnglishEditorAdapter.Result
import kotlinx.coroutines.runBlocking
import org.junit.Test

class EnglishSessionTest {
    private val g = XimeKeyboardGeometry
    private fun layout(x: Float, width: Int = 10): Geometry {
        val id = g.beginLayout()
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").forEachIndexed { row, letters ->
            letters.forEachIndexed { i, c ->
                val l = x + i * width
                g.reportKey(id, c.code, l, row * 10f, l + width, row * 10f + 10)
            }
        }
        g.finishLayout(id)
        return g.snapshot()!!
    }

    @Test fun coherentGeometry() {
        val first = layout(0f)
        val place = g.currentSnapshot()!!.placementId
        assertEquals(first.id, layout(24f).id)
        assertTrue(g.currentSnapshot()!!.placementId > place)
        assertTrue(layout(24f, 11).id > first.id)
        val previous = g.snapshot()
        val stale = g.beginLayout()
        val fresh = g.beginLayout()
        g.reportKey(stale, 'a'.code, 0f, 0f, 10f, 10f)
        g.finishLayout(fresh)
        assertSame(previous, g.snapshot())
    }

    @Test fun samplesTrackCodePoints() {
        val l = layout(20f)
        val tap = g.captureTap('q', 21.8f, 2.8f, 10, 100)!!
        val w = EnglishWordSession(1, 1, 3, l.id).appendCommitted("Q", tap, l)
            .appendCommitted("🍏", null, l).appendCommitted("q", tap.copy(pointerId = 101), l)
        assertEquals(listOf(0, 1, 3), w.samples.map { it.index })
        assertEquals(listOf(Tap(0, 1, 2), Tap(3, 1, 2)), w.snapshotQuery(true, true, true)!!.taps)
        assertEquals("Q", w.deleteLastCodePoint()!!.deleteLastCodePoint()!!.raw)
        assertTrue(w.restored(2, l).rejected)
        val changed = w.withGeometry(l.id + 1)
        assertEquals(w.raw, changed.raw)
        assertTrue(changed.samples.all { it.tap == null })
        val long = w.appendCommitted("x".repeat(45), null, l)
        assertNull(long.snapshotQuery(true, true, true))
        assertEquals(48, long.samples.size)
        assertNotNull(long.deleteLastCodePoint()!!.snapshotQuery(true, true, true))
    }

    @Test fun actualTailEvidence() {
        val l = layout(0f)
        val w = EnglishWordSession(1, 1, 0, l.id).appendCommitted("yo", null, l)
            .appendCommitted("u", g.captureTap('u', 65f, 5f, 10, 4), l)
            .appendCommitted("i", g.captureTap('i', 73f, 5f, 120, 5), l)
        assertTrue(w.evidence(l)!!.supports)
    }

    @Test fun fields() {
        fun policy(variation: Int = 0, flags: Int = 0, privacy: Boolean = false, internal: Boolean = false) =
            EnglishEditorPolicy.classify(EditorInfo().apply {
                inputType = InputType.TYPE_CLASS_TEXT or variation
                imeOptions = flags
            }, privacy, internal)
        assertTrue(policy().allowDoubleSpacePunctuation)
        assertFalse(policy(privacy = true).allowDoubleSpacePunctuation)
        assertFalse(policy(internal = true).allowDoubleSpacePunctuation)
        assertTrue(policy().personalize)
        assertTrue(policy().autocorrect)
        assertFalse(policy().capitalize)
        assertTrue(policy(InputType.TYPE_TEXT_FLAG_CAP_SENTENCES).capitalize)
        for (v in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)) assertFalse(policy(v).suggest)
        assertTrue(policy(InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).legacyOnly)
        assertTrue(policy(flags = EditorInfo.IME_ACTION_SEARCH).legacyOnly)
        assertFalse(policy(internal = true).personalize)
        assertFalse(policy(privacy = true).autocorrect)
        assertFalse(policy(flags = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING).personalize)
        assertTrue(policy(flags = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING).predictNext)
        assertFalse(EnglishEditorPolicy.classify(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = "com.termux"
        }, false).suggest)
    }

    @Test fun codeAndConnectedTokensAreProtected() {
        for (left in listOf("items[", "for ", "for (int ", "String ", "git --output ", "i := ", "foo.", "abc@", "10_", "x = ", "val ", "for (", "x/", "don’")) {
            assertTrue(left, EnglishContext(left.length, left, null, false).protected)
        }
        assertFalse(EnglishContext(6, "think ", null, false).protected)
        assertTrue(EnglishContext(6, "think ", 'd', false).protected)
    }

    @Test fun sentenceAndSuppression() {
        for (text in listOf("", "Hello. ", "?\n", "Really? ", "Great! ")) assertTrue(EnglishCapitalization.sentenceStart(text, false))
        for (text in listOf("Mr. ", "Dr. ", "e.g. ", "3.14 ", "example.com ", "Hello, ", "Hi.")) {
            assertFalse(EnglishCapitalization.sentenceStart(text, false))
        }
        assertFalse(EnglishCapitalization.sentenceStart("", true))
        assertFalse(EnglishCapitalization.requested(0, InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, "", false))
        val caps = EnglishCapitalization()
        val anchor = EnglishCaretAnchor(1, 42)
        assertEquals(true, caps.update(anchor, true))
        caps.manual(false)
        caps.reset(keepSuppression = true)
        assertEquals(false, caps.update(anchor, true))
        assertTrue(caps.suppressed(anchor))
        assertEquals(true, caps.update(anchor.copy(position = 43), true))
        caps.manual(true)
        assertNull(caps.update(anchor, false))
        assertEquals("THAT", EnglishCapitalization.predicted("that", InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, true))
        assertEquals("That", EnglishCapitalization.predicted("that", InputType.TYPE_TEXT_FLAG_CAP_WORDS, true))
    }

    @Test fun replacementRequiresReadBackAndNeverRetries() = runBlocking {
        var writes = 0
        suspend fun send(active: Boolean, allowed: Boolean, verified: Boolean, deadline: Long = Long.MAX_VALUE) =
            EnglishEditorAdapter.verifiedReplacement(
                deadline, { active }, { if (allowed) null else Result.NOT_SENT },
                { writes++; error("editor did not acknowledge") }, { verified },
            )
        assertEquals(Result.STALE, send(false, true, true))
        assertEquals(Result.NOT_SENT, send(true, false, true))
        assertEquals(Result.NOT_SENT, send(true, true, true, System.nanoTime() - 1))
        assertEquals(0, writes)
        assertEquals(Result.UNCERTAIN, send(true, true, false))
        assertEquals(1, writes)
        assertEquals(Result.WRITTEN, send(true, true, true))
        assertEquals(2, writes)
    }

    @Test fun boundariesAndJoinGuard() {
        for (c in ",.!?;:)]\"”") assertEquals(EnglishBoundary.TERMINAL, englishBoundary(c.toString()))
        for (c in "/\\@_-'’#$%&+=019") assertEquals(EnglishBoundary.JOINER, englishBoundary(c.toString()))
        val k = QueryKey(1, 1, 1, 0, "teh", 1, 0, 0, 0)
        val w = EnglishWordSession(1, 1, 0, 1, raw = k.raw)
        val record = UndoRecord(w, "the", ".", 1000, k)
        val state = EnglishBoundaryState()
        state.finish(record, PendingLearningEvent(1, "teh", "the", null, Feedback.FINISHED, 0))
        assertEquals("teh.com", state.join("c", 1100)!!.second + "om")
        assertNull(state.join("C", 1100))
        assertNull(state.join("c", 1601))
        assertNull(state.advance("c"))
        state.finish(null, PendingLearningEvent(1, "teh", "teh", null, Feedback.FINISHED, 0), ".")
        assertNull(state.advance("c"))
        assertNull(state.consumeUndo(1001, false))
        state.finish(record, null)
        assertNull(state.consumeUndo(6001, false))
        state.finish(record, null)
        assertNull(state.consumeUndo(1001, true))
        state.finish(record, null)
        assertEquals(record, state.consumeUndo(6000, false))
        assertNull(state.consumeUndo(6000, false))
    }
}
