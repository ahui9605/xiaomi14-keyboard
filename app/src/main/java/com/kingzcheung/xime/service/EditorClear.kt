package com.kingzcheung.xime.service

/**
 * 删除键上滑「清空整个输入框」（BRO-509）。
 *
 * 纯逻辑：输入框读写经 [Io] 注入，单测用假输入连接覆盖各分支。
 *
 * 清空顺序：
 * 1. 非密码框、读得到完整快照 → 按快照整框替换为空，之后核对确实空了（可下滑撤回）；
 * 2. 读不到完整快照 / 替换没生效 / 密码框 → 全选后提交空串；
 * 3. 还没清干净 → 按读得到的光标前后长度 deleteSurroundingText，循环到读不到内容为止（有轮数上限）；
 * 4. 最后核对：光标前后、选区都读得到且为空才算清空，否则交给调用方提示。
 *
 * 密码框不读快照、不保存原文，清完也不提供撤回。
 */
internal object EditorClear {

    /** 宿主输入框操作（主线程调用）。 */
    interface Io {
        /** 完整快照；读不到、不完整或对不上选区时返回 null。 */
        fun snapshot(): EditorSnapshot?
        /** 按快照把整框换成 [target]；写之前会再核对 [expected]。 */
        fun replace(expected: EditorSnapshot, target: EditorSnapshot): Boolean
        fun textBefore(max: Int): CharSequence?
        fun textAfter(max: Int): CharSequence?
        fun selectedText(): CharSequence?
        fun selectAll(): Boolean
        /** 提交空串（有选区时删掉选区）；[caretDelta] 为预期光标位移。 */
        fun commitEmpty(caretDelta: Int): Boolean
        fun deleteSurrounding(before: Int, after: Int): Boolean
    }

    enum class Step { FINISH_INPUT_STATE, CLEAR_EDITOR }

    enum class Outcome {
        /** 本来就是空的：什么都不做，不提示。 */
        ALREADY_EMPTY,
        /** 清空了，原文在 [Result.before]，可下滑撤回。 */
        CLEARED_UNDOABLE,
        /** 清空了，但没有可信的原文（读不到全文或密码框），不能撤回。 */
        CLEARED_NO_UNDO,
        /** 读得到内容，但清不掉。 */
        FAILED,
        /** 输入框读不到内容，没法确认清没清掉。 */
        UNVERIFIED,
    }

    data class Result(val outcome: Outcome, val before: EditorSnapshot? = null)

    /** 每轮读取 / 删除的窗口（UTF-16 单位）。 */
    const val CHUNK = 4096

    /** deleteSurroundingText 最多轮数：80 × 2 × 4096 远大于 SAFE_TEXT_LIMIT，防死循环。 */
    const val MAX_ROUNDS = 80

    private val EMPTY = EditorSnapshot("", 0, 0)

    /**
     * 上滑清空的步骤：有正在打的词 / 拼音时先结束输入态，
     * 同一次手势里接着清整个输入框（原先只清正在打的词，要滑两次）。
     */
    fun steps(hasInputState: Boolean): List<Step> =
        if (hasInputState) listOf(Step.FINISH_INPUT_STATE, Step.CLEAR_EDITOR) else listOf(Step.CLEAR_EDITOR)

    fun clear(io: Io, secret: Boolean): Result {
        val before = if (secret) null else io.snapshot()
        if (before != null) {
            if (before.text.isEmpty()) return Result(Outcome.ALREADY_EMPTY)
            if (io.replace(before, EMPTY) && probe(io).empty) return Result(Outcome.CLEARED_UNDOABLE, before)
        } else if (probe(io).empty) {
            return Result(Outcome.ALREADY_EMPTY)
        }
        forceClear(io)
        val after = probe(io)
        return when {
            after.empty -> if (before != null) {
                Result(Outcome.CLEARED_UNDOABLE, before)
            } else {
                Result(Outcome.CLEARED_NO_UNDO)
            }
            after.readable -> Result(Outcome.FAILED)
            else -> Result(Outcome.UNVERIFIED)
        }
    }

    /** 读不到完整文本时的兜底：全选提交空串，再按读得到的长度循环删。 */
    private fun forceClear(io: Io) {
        val caret = io.textBefore(CHUNK)?.length ?: 0
        if (io.selectAll()) io.commitEmpty(-caret)
        var lastBefore: String? = null
        var lastAfter: String? = null
        repeat(MAX_ROUNDS) {
            val state = probe(io)
            if (!state.readable || state.empty) return
            if (state.selected > 0) io.commitEmpty(0)
            val b = state.before!!
            val a = state.after!!
            // 整段都在窗口内、内容和上一轮一模一样 = 删除没生效，别再空转
            if (b.length < CHUNK && a.length < CHUNK && b == lastBefore && a == lastAfter && state.selected == 0) return
            lastBefore = b
            lastAfter = a
            if (b.isNotEmpty() || a.isNotEmpty()) io.deleteSurrounding(b.length, a.length)
        }
    }

    private class Probe(val before: String?, val after: String?, val selected: Int) {
        val readable: Boolean get() = before != null && after != null
        val empty: Boolean get() = readable && before!!.isEmpty() && after!!.isEmpty() && selected == 0
    }

    private fun probe(io: Io): Probe = Probe(
        io.textBefore(CHUNK)?.toString(),
        io.textAfter(CHUNK)?.toString(),
        io.selectedText()?.length ?: 0,
    )
}
