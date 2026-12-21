package com.kingzcheung.xime.service

import org.junit.Assert.*
import org.junit.Test

/** 删除键上滑清空（BRO-509）：分支选择用假输入连接覆盖。 */
class EditorClearTest {

    /** 假输入框：按 Android InputConnection 的语义模拟选区、删除和全选。 */
    private class FakeEditor(
        var text: String,
        var selStart: Int = text.length,
        var selEnd: Int = selStart,
        /** 读得到完整快照（getExtractedText 正常）。 */
        val snapshotOk: Boolean = true,
        /** 读得到光标前后文本。 */
        val readable: Boolean = true,
        /** 宿主不理 setSelection：按快照替换时选区不变，只在光标处提交空串。 */
        val ignoresSetSelection: Boolean = false,
        val selectAllOk: Boolean = true,
        val deleteOk: Boolean = true,
    ) : EditorClear.Io {
        var snapshotCalls = 0
        var deleteCalls = 0
        var writes = 0

        override fun snapshot(): EditorSnapshot? {
            snapshotCalls++
            return if (snapshotOk && readable) EditorSnapshot(text, selStart, selEnd) else null
        }

        override fun replace(expected: EditorSnapshot, target: EditorSnapshot): Boolean {
            if (snapshot() != expected) return false
            writes++
            if (ignoresSetSelection) {
                commitAtSelection()
            } else {
                text = target.text
                selStart = target.selectionStart
                selEnd = target.selectionEnd
            }
            return true
        }

        override fun textBefore(max: Int): CharSequence? =
            if (readable) text.substring(maxOf(0, selStart - max), selStart) else null

        override fun textAfter(max: Int): CharSequence? =
            if (readable) text.substring(selEnd, minOf(text.length, selEnd + max)) else null

        override fun selectedText(): CharSequence? =
            if (readable && selEnd > selStart) text.substring(selStart, selEnd) else null

        override fun selectAll(): Boolean {
            if (!selectAllOk) return false
            selStart = 0
            selEnd = text.length
            return true
        }

        override fun commitEmpty(caretDelta: Int): Boolean {
            writes++
            commitAtSelection()
            return true
        }

        override fun deleteSurrounding(before: Int, after: Int): Boolean {
            deleteCalls++
            writes++
            if (!deleteOk) return true
            val b = minOf(before, selStart)
            val a = minOf(after, text.length - selEnd)
            text = text.substring(0, selStart - b) + text.substring(selStart, selEnd) +
                text.substring(selEnd + a)
            selStart -= b
            selEnd -= b
            return true
        }

        private fun commitAtSelection() {
            text = text.substring(0, selStart) + text.substring(selEnd)
            selEnd = selStart
        }
    }

    @Test
    fun inputStateIsFinishedThenWholeEditorClearedInSameGesture() {
        assertEquals(
            listOf(EditorClear.Step.FINISH_INPUT_STATE, EditorClear.Step.CLEAR_EDITOR),
            EditorClear.steps(hasInputState = true),
        )
        assertEquals(listOf(EditorClear.Step.CLEAR_EDITOR), EditorClear.steps(hasInputState = false))
    }

    @Test
    fun englishPendingWordAlreadyInEditorIsClearedWithTheRest() {
        // 英文打 hello world 不按空格：world 已在输入框里，结束输入态后整框清掉、可撤回
        val editor = FakeEditor("hello world")
        val result = EditorClear.clear(editor, secret = false)
        assertEquals(EditorClear.Outcome.CLEARED_UNDOABLE, result.outcome)
        assertEquals("hello world", result.before!!.text)
        assertEquals(11, result.before!!.selectionStart)
        assertEquals("", editor.text)
        assertEquals(0, editor.deleteCalls)
    }

    @Test
    fun readableSnapshotKeepsSelectionForUndo() {
        val editor = FakeEditor("你😀好\nworld", selStart = 2, selEnd = 4)
        val result = EditorClear.clear(editor, secret = false)
        assertEquals(EditorClear.Outcome.CLEARED_UNDOABLE, result.outcome)
        assertEquals(EditorSnapshot("你😀好\nworld", 2, 4), result.before)
        assertEquals("", editor.text)
    }

    @Test
    fun alreadyEmptyDoesNothing() {
        val editor = FakeEditor("")
        assertEquals(EditorClear.Outcome.ALREADY_EMPTY, EditorClear.clear(editor, secret = false).outcome)
        assertEquals(0, editor.writes)
        val noSnapshot = FakeEditor("", snapshotOk = false)
        assertEquals(EditorClear.Outcome.ALREADY_EMPTY, EditorClear.clear(noSnapshot, secret = false).outcome)
        assertEquals(0, noSnapshot.writes)
    }

    @Test
    fun noFullSnapshotFallsBackToSelectAllAndCannotUndo() {
        val editor = FakeEditor("网页里的搜索词", selStart = 3, snapshotOk = false)
        val result = EditorClear.clear(editor, secret = false)
        assertEquals(EditorClear.Outcome.CLEARED_NO_UNDO, result.outcome)
        assertNull(result.before)
        assertEquals("", editor.text)
        assertEquals(0, editor.deleteCalls)
    }

    @Test
    fun noSelectAllFallsBackToDeleteSurroundingLoopForLongText() {
        // 比一轮窗口长得多、光标在中间、内容全一样（不能误判成"删了没生效"）
        val text = "a".repeat(EditorClear.CHUNK * 5 + 7)
        val editor = FakeEditor(text, selStart = EditorClear.CHUNK * 2 + 3, snapshotOk = false, selectAllOk = false)
        val result = EditorClear.clear(editor, secret = false)
        assertEquals(EditorClear.Outcome.CLEARED_NO_UNDO, result.outcome)
        assertEquals("", editor.text)
        assertTrue(editor.deleteCalls in 2..EditorClear.MAX_ROUNDS)
    }

    @Test
    fun selectionInMiddleIsRemovedTooWhenSelectAllUnsupported() {
        val editor = FakeEditor("abcdef", selStart = 2, selEnd = 4, snapshotOk = false, selectAllOk = false)
        assertEquals(EditorClear.Outcome.CLEARED_NO_UNDO, EditorClear.clear(editor, secret = false).outcome)
        assertEquals("", editor.text)
    }

    @Test
    fun passwordIsClearedWithoutReadingSnapshotOrOfferingUndo() {
        val editor = FakeEditor("p@ssw0rd")
        val result = EditorClear.clear(editor, secret = true)
        assertEquals(EditorClear.Outcome.CLEARED_NO_UNDO, result.outcome)
        assertNull(result.before)
        assertEquals(0, editor.snapshotCalls)
        assertEquals("", editor.text)
    }

    @Test
    fun hostIgnoringSetSelectionStillClearsAndKeepsUndo() {
        // 按快照替换"成功"但宿主不理 setSelection：核对发现没空，走兜底，原文仍可撤回
        val editor = FakeEditor("短信内容", selStart = 2, ignoresSetSelection = true)
        val result = EditorClear.clear(editor, secret = false)
        assertEquals(EditorClear.Outcome.CLEARED_UNDOABLE, result.outcome)
        assertEquals("短信内容", result.before!!.text)
        assertEquals("", editor.text)
    }

    @Test
    fun deleteIgnoredReportsFailureWithoutSpinning() {
        val editor = FakeEditor("顽固的内容", snapshotOk = false, selectAllOk = false, deleteOk = false)
        assertEquals(EditorClear.Outcome.FAILED, EditorClear.clear(editor, secret = false).outcome)
        assertTrue("应很快放弃，实际删了 ${editor.deleteCalls} 轮", editor.deleteCalls <= 2)
    }

    @Test
    fun unreadableEditorReportsUnverified() {
        val editor = FakeEditor("读不到", readable = false)
        assertEquals(EditorClear.Outcome.UNVERIFIED, EditorClear.clear(editor, secret = false).outcome)
    }
}
