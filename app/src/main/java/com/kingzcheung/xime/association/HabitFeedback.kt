package com.kingzcheung.xime.association

import kotlin.math.pow

internal data class FeedbackKey(
    val pkg: String, val bos: Boolean, val prev2: String, val prev1: String, val word: String,
)

internal enum class Reaction { MISS, ACCEPT, UNDO }

internal data class FeedbackEntry(
    val misses: Int = 0, val undos: Int = 0, val until: Long = 0, val at: Long = 0,
) {
    // 首轮冷却结束保留三次的标记，下一轮仍需连续三次。
    fun penalty(now: Long): Double = if (until > now) 0.0 else
        HabitDefaults.IGNORE_PENALTY.pow(misses % HabitDefaults.IGNORE_LIMIT)

    fun react(reaction: Reaction, now: Long): FeedbackEntry = when (reaction) {
        Reaction.ACCEPT -> if (undos > 0) copy(misses = 0) else FeedbackEntry(at = now)
        Reaction.MISS -> {
            val n = misses + 1
            val cooldown = when {
                n % HabitDefaults.IGNORE_LIMIT != 0 -> 0L
                n == HabitDefaults.IGNORE_LIMIT -> 7L
                else -> 30L
            }
            if (until > now) this else FeedbackEntry(n, 0, now + cooldown * DAY_MS, now)
        }
        Reaction.UNDO -> {
            val n = if (now - at <= 30 * DAY_MS) undos + 1 else 1
            val days = when (n) { 1 -> 7; 2 -> 30; else -> 90 }
            FeedbackEntry(0, n, now + days * DAY_MS, now)
        }
    }
}

internal class HabitFeedback(
    private val elapsed: () -> Long,
    private val record: (FeedbackKey, Reaction) -> Unit,
) {
    private data class Exposure(val batch: Long, val key: FeedbackKey, val since: Long)
    private data class Pick(val key: FeedbackKey, val time: Long, val remaining: String)
    private var visible: Exposure? = null
    private var ignored: FeedbackKey? = null
    private var matched = ""
    private var pick: Pick? = null

    fun shown(batch: Long, key: FeedbackKey) {
        if (visible?.batch != batch) visible = Exposure(batch, key, elapsed())
    }

    fun hidden(batch: Long) {
        if (visible?.batch == batch) visible = null
    }

    fun inputStarted() {
        val item = visible ?: return
        visible = null
        if (elapsed() - item.since >= HabitDefaults.IMPRESSION_MS && matched.isEmpty()) ignored = item.key
    }

    fun manual(key: FeedbackKey?, token: String? = key?.word): FeedbackKey? {
        pick = null
        val miss = ignored ?: return null
        if (token == null) return null
        val typed = matched + token
        if (typed != miss.word && miss.word.startsWith(typed)) {
            matched = typed
            return null
        }
        ignored = null
        matched = ""
        // 用户也可能分两次手动打出推荐词，只有明确换了表达才计忽略。
        return miss.takeUnless { typed.startsWith(it.word) }
    }

    fun accepted(key: FeedbackKey) {
        reset()
        record(key, Reaction.ACCEPT)
        pick = Pick(key, elapsed(), key.word)
    }

    // 多次短按可分段删完。只认宿主实际删除的连续后缀。
    fun deleted(removed: String, eventTime: Long = elapsed()) {
        val last = pick ?: return
        pick = null
        if (eventTime - last.time !in 0..HabitDefaults.UNDO_WINDOW_MS ||
            removed.isEmpty() || !last.remaining.endsWith(removed)
        ) return
        val rest = last.remaining.dropLast(removed.length)
        if (rest.isEmpty()) record(last.key, Reaction.UNDO) else pick = last.copy(remaining = rest)
    }

    fun reset() {
        visible = null
        ignored = null
        matched = ""
        pick = null
    }
}
