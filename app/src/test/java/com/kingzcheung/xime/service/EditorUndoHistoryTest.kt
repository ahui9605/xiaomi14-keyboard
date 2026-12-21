package com.kingzcheung.xime.service

import org.junit.Assert.*
import org.junit.Test

class EditorUndoHistoryTest {
    private val before = EditorSnapshot("你😀好\nworld", 4, 2)
    private val empty = EditorSnapshot("", 0, 0)

    @Test
    fun clearUndoRedoRestoresTextAndReversedSelection() {
        val history = EditorUndoHistory()
        history.record(1, before, empty, showPrompt = true)
        assertTrue(history.prompt!!.canUndo)
        var current = empty
        val replace: (EditorSnapshot, EditorSnapshot) -> Boolean = { expected, target ->
            assertEquals(expected, current)
            current = target
            true
        }
        assertTrue(history.apply(1, current, false, replace))
        assertEquals(before, current)
        assertNull(history.prompt)
        assertTrue(history.apply(1, current, true, replace))
        assertEquals(empty, current)
        assertTrue(history.apply(1, current, false, replace))
        assertEquals(before, current)
    }

    @Test
    fun sessionChangeDiscardsTransaction() {
        val history = EditorUndoHistory()
        history.record(1, before, empty, true)
        assertFalse(history.apply(2, empty, false) { _, _ -> error("wrong editor") })
        assertNull(history.prompt)
    }

    @Test
    fun changedTextOrCaretDiscardsTransaction() {
        for (probe in listOf(EditorSnapshot("other", 0, 0), before.copy(selectionStart = 0))) {
            val history = EditorUndoHistory()
            history.record(1, before, empty, true)
            val current = if (probe.text == before.text) {
                history.apply(1, empty, false) { _, _ -> true }
                probe
            } else probe
            assertFalse(history.apply(1, current, probe.text == before.text) { _, _ -> error("mismatch") })
            assertNull(history.prompt)
        }
    }

    @Test
    fun failedWriteKeepsUndoRetryableAndPromptVisible() {
        val history = EditorUndoHistory()
        history.record(1, before, empty, true)
        assertTrue(history.apply(1, empty, false) { _, _ -> false })
        assertNotNull(history.prompt)
        assertTrue(history.apply(1, empty, false) { _, target -> target == before })
        assertNull(history.prompt)
    }

    @Test
    fun duplicateUndoDoesNotFallThroughToNativeInverseWrite() {
        val history = EditorUndoHistory()
        history.record(1, before, empty, true)
        history.apply(1, empty, false) { _, _ -> true }
        assertTrue(history.apply(1, before, false) { _, _ -> error("duplicate undo") })
    }

    @Test
    fun dismissHidesPromptWhileKeepingUndoAndNewEditReplacesRedo() {
        val history = EditorUndoHistory()
        history.record(1, before, empty, true)
        history.dismissPrompt(history.prompt!!.id)
        assertNull(history.prompt)
        assertTrue(history.apply(1, empty, false) { _, _ -> true })
        val partial = EditorSnapshot("你😀", 3, 3)
        history.record(1, before, partial, false)
        assertNull(history.prompt)
        assertTrue(history.apply(1, partial, false) { _, target -> target == before })
    }

    @Test
    fun invalidAndUnchangedSnapshotsCreateNoTransaction() {
        val history = EditorUndoHistory()
        history.record(1, before.copy(selectionStart = -1), empty, true)
        history.record(1, before, before, true)
        assertFalse(history.apply(1, before, false) { _, _ -> error("invalid") })
        assertNull(history.prompt)
    }
}
