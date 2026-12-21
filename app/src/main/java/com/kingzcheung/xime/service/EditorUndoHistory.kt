package com.kingzcheung.xime.service

/** 完整编辑器快照，选区按 UTF-16 偏移保存。 */
internal data class EditorSnapshot(val text: String, val selectionStart: Int, val selectionEnd: Int) {
    var styledText: CharSequence = text
    val valid: Boolean
        get() = selectionStart in 0..text.length && selectionEnd in 0..text.length
}

internal data class ClearUndoPrompt(val id: Long, val canUndo: Boolean, val canRedo: Boolean)

/** 最近一次删除事务。只有快照和会话仍匹配时才应用，失败时保留可重试状态。 */
internal class EditorUndoHistory {
    private data class Edit(val session: Long, val before: EditorSnapshot, val after: EditorSnapshot)
    private var edit: Edit? = null
    private var undone = false
    private var nextId = 0L
    var prompt: ClearUndoPrompt? = null
        private set

    fun clear() {
        edit = null
        undone = false
        prompt = null
    }

    fun dismissPrompt(id: Long) {
        if (prompt?.id == id) prompt = null
    }

    fun record(session: Long, before: EditorSnapshot, after: EditorSnapshot, showPrompt: Boolean) {
        if (!before.valid || !after.valid || before.text == after.text) return
        edit = Edit(session, before, after)
        undone = false
        prompt = if (showPrompt) ClearUndoPrompt(++nextId, true, false) else null
    }

    fun apply(
        session: Long,
        current: EditorSnapshot?,
        redo: Boolean,
        replace: (EditorSnapshot, EditorSnapshot) -> Boolean,
    ): Boolean {
        val entry = edit ?: return false
        if (entry.session != session || current == null) {
            clear()
            return false
        }
        if (redo != undone) return true
        val expected = if (redo) entry.before else entry.after
        val target = if (redo) entry.after else entry.before
        if (current != expected) {
            clear()
            return false
        }
        if (!replace(expected, target)) return true
        undone = !redo
        prompt = null
        return true
    }
}
