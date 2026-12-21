package com.kingzcheung.xime.service

import com.kingzcheung.xime.correction.PersonalCorrectionMemory
import kotlin.math.abs

internal data class CorrectionPick(
    val code: String,
    val text: String,
    val comment: String,
    val declined: String? = null,
)

internal fun CandidateState.correctionPick(index: Int, expanded: Boolean = false): CorrectionPick? {
    if (!isComposing || isShowingRecentClipboard || preeditText.any { it.code >= 128 }) return null
    val selected = if (expanded) expandedCandidates.getOrNull(index)?.text else candidates.getOrNull(index)
    val comment = if (expanded) expandedCandidates.getOrNull(index)?.comment else candidateComments.getOrNull(index)
    val first = if (expanded) expandedCandidates.firstOrNull()?.comment else candidateComments.firstOrNull()
    val declined = if (index > 0 && first == CORRECTION_MEMORY_COMMENT && !comment.orEmpty().isCorrectionComment()) {
        if (expanded) expandedCandidates.first().text else candidates.firstOrNull()
    } else null
    return CorrectionPick(inputText, selected ?: return null, comment.orEmpty(), declined)
}

/** 只接收宿主已成功写入的候选和退格快照验证过的删除内容。 */
internal class RecentCorrectionRevisionTracker(
    private val memory: PersonalCorrectionMemory,
    private val clock: () -> Long,
) {
    private data class Recent(
        val target: EditorTarget,
        val pick: CorrectionPick,
        val start: Int,
        val time: Long,
        val epoch: Long,
        var remaining: String = pick.text,
    )

    private var recent: Recent? = null
    val active get() = recent != null

    fun reset() {
        recent = null
    }

    private fun current(target: EditorTarget, allowed: Boolean): Recent? {
        val last = recent ?: return null
        if (!target.permits(allowed) || last.epoch != memory.generation ||
            !last.target.matches(target)
        ) {
            reset()
            return null
        }
        return last
    }

    fun confirm(target: EditorTarget, allowed: Boolean, nextCommit: Boolean = false) {
        val last = current(target, allowed) ?: return
        if (last.pick.comment.isCorrectionComment() && (nextCommit || clock() - last.time >= GRACE_MS)) {
            memory.recordAccepted(last.pick.code, last.pick.text, last.pick.comment == CORRECTION_COMMENT)
            reset()
        }
    }

    fun committed(
        target: EditorTarget, allowed: Boolean, pick: CorrectionPick?, start: Int,
        onRevision: ((CorrectionPick, CorrectionPick) -> Unit)? = null,
    ) {
        confirm(target, allowed, nextCommit = true)
        val last = current(target, allowed)
        reset()
        if (!target.permits(allowed) || pick == null || !PersonalCorrectionMemory.validCode(pick.code) ||
            !PersonalCorrectionMemory.validText(pick.text)
        ) return
        val now = clock()
        if (last != null && last.remaining.isEmpty() && now - last.time in 0..REVISION_MS &&
            start >= 0 && start == last.start && pick.text != last.pick.text && !pick.comment.isCorrectionComment() &&
            isPlausibleTypoPair(last.pick.code, pick.code)
        ) {
            memory.recordRevision(last.pick.code, pick.text)
            onRevision?.invoke(last.pick, pick)
        }
        pick.declined?.takeIf { memory.lookupPrimary(pick.code) == it }?.let {
            memory.recordRejected(pick.code, it)
        }
        if (pick.comment.isCorrectionComment() || pick.code.length <= 24) {
            recent = Recent(target, pick, start, now, memory.generation)
        }
    }

    fun deleted(target: EditorTarget, allowed: Boolean, removed: String, eventTime: Long, before: Int?) {
        val last = current(target, allowed) ?: return
        if (removed.isEmpty()) return
        val age = eventTime - last.time
        if (age < 0 || (last.start >= 0 && before != null && last.start + last.remaining.length != before)) {
            return reset()
        }
        if (last.pick.comment.isCorrectionComment()) {
            // 长按可能连同前文一起删除。只要退格确实碰到了刚上屏的纠正词，就取消本次采纳。
            if (age > GRACE_MS) confirm(target, allowed, nextCommit = true)
            else if (last.remaining.endsWith(removed) || removed.endsWith(last.remaining)) {
                memory.recordRejected(last.pick.code, last.pick.text)
            }
            return reset()
        }
        if (age > REVISION_MS || !last.remaining.endsWith(removed)) return reset()
        last.remaining = last.remaining.dropLast(removed.length)
    }

    companion object {
        const val GRACE_MS = 2_000L
        const val REVISION_MS = 6_000L
    }
}

internal fun isPlausibleTypoPair(wrong: String, right: String): Boolean {
    val n = wrong.length
    val m = right.length
    if (n !in 2..24 || m !in 2..24 || abs(n - m) > 2 || wrong == right ||
        !PersonalCorrectionMemory.validCode(wrong) || !PersonalCorrectionMemory.validCode(right)
    ) return false

    // 相邻换位计一步。表的两个维度均不超过 25。
    val d = Array(n + 1) { i -> IntArray(m + 1) { j -> if (j == 0) i else j } }
    for (i in 1..n) for (j in 1..m) {
        val sub = if (wrong[i - 1] == right[j - 1]) 0 else 1
        d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + sub)
        if (i > 1 && j > 1 && wrong[i - 1] == right[j - 2] && wrong[i - 2] == right[j - 1]) {
            d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
    }
    val edits = d[n][m]
    if (edits == 1) return true
    if (edits > 2 && (edits != 3 || minOf(n, m) < 6 || edits * 3 > maxOf(n, m))) return false
    // “今天→明天”等改口只共享后半词，前一音节整体换掉。
    if (wrong.first() != right.first() && wrong.commonSuffixWith(right).length >= 4 &&
        !adjacentKeys(wrong.first(), right.first()) && !shiftedPair(wrong, right)
    ) return false
    val counts = IntArray(26)
    for (c in wrong) counts[c - 'a']++
    val shared = right.count { counts[it - 'a']-- > 0 }
    if (shared * 2 >= maxOf(n, m)) return true
    return n == m && wrong.indices.all { i -> wrong[i] == right[i] || adjacentKeys(wrong[i], right[i]) }
}

private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
private val rowOffsets = doubleArrayOf(0.0, 0.5, 1.5)

private fun adjacentKeys(a: Char, b: Char): Boolean {
    val from = rows.indexOfFirst { a in it }
    val to = rows.indexOfFirst { b in it }
    val x = rows[from].indexOf(a) + rowOffsets[from]
    val y = rows[to].indexOf(b) + rowOffsets[to]
    return if (from == to) abs(x - y) == 1.0 else abs(from - to) == 1 && abs(x - y) <= 0.5
}

// 两键连续向同一侧偏移，首键可越过一个键。
private fun shiftedPair(wrong: String, right: String): Boolean {
    fun shift(i: Int): Int {
        val row = rows.firstOrNull { wrong[i] in it && right[i] in it } ?: return 0
        return row.indexOf(right[i]) - row.indexOf(wrong[i])
    }
    return wrong.length == right.length && abs(shift(0)) == 2 && shift(0) == 2 * shift(1)
}
