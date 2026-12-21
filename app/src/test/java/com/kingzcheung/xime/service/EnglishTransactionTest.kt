package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.analytics.TypingAnalyticsPrivacy
import com.kingzcheung.xime.correction.english.*
import com.kingzcheung.xime.service.EnglishEditorAdapter.Result
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class EnglishTransactionTest {
    private class Host(var text: String) {
        var reads = 0
        var sends = 0
        var current = true
        var range = true
        var eligible = true
        var accept = true
        var write = true
        var unknownOffset = false
        var onRead: (Int) -> Unit = {}

        suspend fun replace(expected: String, replacement: String, deadline: Long = Long.MAX_VALUE) =
            EnglishEditorAdapter.verifiedRange(text.length - expected.length, expected, replacement, deadline,
                current = { current }, rangeAllowed = { range }, eligible = { eligible },
                read = {
                    onRead(++reads)
                    if (unknownOffset) null else EnglishContext(text.length, text, null, false)
                },
                send = {
                    sends++
                    if (write) text = text.dropLast(expected.length) + replacement
                    accept
                },
            )
    }

    @Test fun explicitRejectionRetriesOnlyUnchangedOriginal() = runBlocking {
        for ((expected, replacement, fallback) in listOf(
            Triple("im", "I'm ", " "), Triple("teh", "the.", "."), Triple("the.", "teh.c", "c"),
            Triple(" ", ".", " "), Triple("the ", "teh", "delete"),
        )) {
            val prefix = if (expected == " ") "good" else "🍏 "
            val host = Host("$prefix$expected").apply { write = false; accept = false }
            val result = host.replace(expected, replacement)
            assertEquals(Result.REJECTED_UNCHANGED, result)
            if (result.retryKey) host.text = if (fallback == "delete") host.text.dropLast(1) else host.text + fallback
            assertEquals(if (fallback == "delete") "🍏 the" else "$prefix$expected$fallback", host.text)
            assertEquals(1, host.sends)
            assertEquals(2, host.reads)
        }
    }

    @Test fun sentOrAmbiguousCommandsNeverReplay() = runBlocking {
        val written = Host("teh").apply { accept = false }
        assertEquals(Result.WRITTEN, written.replace("teh", "the "))
        val delayed = Host("teh").apply { write = false }
        assertEquals(Result.UNCERTAIN, delayed.replace("teh", "the "))
        val changed = Host("a teh").apply {
            write = false
            accept = false
            onRead = { if (it == 2) text = "b teh" }
        }
        assertEquals(Result.UNCERTAIN, changed.replace("teh", "the "))
        val unknown = Host("im").apply { accept = false; onRead = { if (it == 2) unknownOffset = true } }
        assertEquals(Result.UNCERTAIN, unknown.replace("im", "I'm "))
        val stale = Host("im").apply { onRead = { if (it == 2) current = false } }
        assertEquals(Result.STALE, stale.replace("im", "I'm "))
        assertEquals(setOf(Result.NOT_SENT, Result.REJECTED_UNCHANGED), Result.entries.filter { it.retryKey }.toSet())
    }

    @Test fun changedLeftContextBlocksRangeButKeepsSeparator() = runBlocking {
        val host = Host("a teh").apply { onRead = { text = "a@teh" } }
        if (host.replace("teh", "the ").retryKey) host.text += " "
        assertEquals("a@teh ", host.text)
        assertEquals(0, host.sends)
        val code = Host("items[i")
        assertEquals(Result.NOT_SENT, code.replace("i", "I]"))
        assertEquals(0, code.sends)
    }

    @Test fun preflightRevalidatesEligibilityAndTargetAfterRead() = runBlocking {
        val changed = Host("im").apply { onRead = { eligible = false } }
        assertEquals(Result.NOT_SENT, changed.replace("im", "I'm "))
        assertEquals(0, changed.sends)
        val stale = Host("im").apply { onRead = { current = false } }
        assertEquals(Result.STALE, stale.replace("im", "I'm "))
        assertEquals(0, stale.sends)
        val selected = Host("im").apply { onRead = { range = false } }
        assertEquals(Result.NOT_SENT, selected.replace("im", "I'm "))
        assertEquals(0, selected.sends)
        val prediction = Host("think ").apply { onRead = { eligible = false } }
        assertEquals(Result.NOT_SENT, prediction.replace("think ", "think that"))
        assertEquals(0, prediction.sends)
    }

    @Test fun doubleSpaceInRestrictedFieldsDoesNotReadOrReplace() = runBlocking {
        val info = EditorInfo().apply { packageName = "chat" }
        for (type in listOf(129, InputType.TYPE_NULL,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) {
            info.inputType = type
            val host = Host("aaa ").apply { eligible = EnglishEditorPolicy.classify(info, false).allowDoubleSpacePunctuation }
            if (host.replace(" ", ".").retryKey) host.text += " "
            assertEquals("aaa  ", host.text)
            assertEquals(0, host.reads)
            assertEquals(0, host.sends)
        }
    }

    @Test fun rawLockDoesNotRequireAnAbsoluteOffset() {
        val word = EnglishWordSession(1, 2, -1, 1, raw = "im")
        val locked = word.lockOriginal()
        assertTrue(locked.lockedOriginal)
        val result = ResultEn(1, locked.revision, "im", emptyList(), emptyList(), "I'm", "I'm",
            emptyMap(), Decision.AUTO)
        val state = EnglishBoundaryState()
        assertNull(state.correction(locked, " ", result, true))
        assertNull(state.pending)
        assertFalse(locked.rejected)
    }

    @Test fun exhaustedBudgetNeverSendsOrWaitsForReadback() = runBlocking {
        val host = Host("im")
        assertEquals(Result.NOT_SENT, host.replace("im", "I'm ", System.nanoTime() - 1))
        assertEquals(0, host.sends)
        assertTrue(host.reads <= 1)
    }

    @Test fun sensitiveContextsAndTouchOffsets() {
        fun blocked(info: EditorInfo?, privacy: Boolean = false): Boolean {
            val c = analyticsContext(info, privacy, false)
            return TypingAnalyticsPrivacy.isBlocked(c.isSecretEditor, c.noPersonalizedLearning,
                c.isPasswordOrTerminal, c.privacyInputEnabled)
        }
        val info = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; packageName = "host" }
        assertFalse(blocked(info))
        assertTrue(blocked(null))
        assertTrue(blocked(info, privacy = true))
        info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        assertTrue(blocked(info))
        info.imeOptions = 0
        info.packageName = "com.termux"
        assertTrue(blocked(info))
        info.packageName = "host"
        info.inputType = 129
        assertTrue(blocked(info))
        val touch = TypingContact(4, 120, 75f, 10f, 125f, 130f, 100f, 40f)
        TypingContact.dispatch(touch) {
            assertSame(touch, TypingContact.current())
            assertEquals(0.25f, touch.dx, 0f)
            assertEquals(-0.25f, touch.dy, 0f)
        }
        assertNull(TypingContact.current())
    }
}
