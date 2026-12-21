package com.kingzcheung.xime.association

import kotlin.math.pow

object HabitDefaults {
    const val HALF_LIFE_DAYS = 28

    const val MAX_STAT_ROWS = 9_000
    const val MAX_FEEDBACK_ROWS = 1_000

    const val MAX_TOKEN_CHARS = 6
    const val MAX_CONTEXT_WORDS = 2
    const val CURSOR_WINDOW = 32

    const val STARTER_MIN_COUNT = 2.75
    const val STARTER_MIN_DAYS = 2
    const val STARTER_MIN_PROB = 0.25
    const val STARTER_APP_WEIGHT = 0.80

    const val BIGRAM_MIN_COUNT = 1.85
    const val BIGRAM_MIN_PROB = 0.35

    const val TRIGRAM_MIN_COUNT = 1.85
    const val TRIGRAM_MIN_PROB = 0.30

    const val NEXT_MIN_DAYS = 2
    const val NEXT_APP_WEIGHT = 0.35

    const val STRONG_MIN_COUNT = 5.0
    const val STRONG_MIN_DAYS = 3
    const val STRONG_MIN_PROB = 0.50

    const val MAX_STARTERS = 2
    const val MAX_NEXT_WORDS = 2
    const val MAX_STATIC_WORDS = 1

    const val MAX_CHAIN_DEPTH = 2

    const val EMPTY_EDITOR_DELAY_MS = 180L
    const val SENTENCE_DELAY_MS = 220L
    const val IMPRESSION_MS = 600L
    const val UNDO_WINDOW_MS = 2_000L
    const val LEARNING_GRACE_MS = 1_500L

    const val IGNORE_LIMIT = 3
    const val IGNORE_PENALTY = 0.75

    const val PERSONAL_GRAM_GAIN = 4.0
    const val PERSONAL_TAIL_GAIN = 0.30

    const val STATIC_GRAM_GAIN = 8.0
    const val STATIC_TAIL_GAIN = 0.50
    const val STATIC_CONTEXT_GAIN = 0.01

    const val WRITE_BATCH_MS = 500L
    const val FLUSH_INTERVAL_MS = 30_000L
}

internal const val DAY_MS = 86_400_000L
internal const val GLOBAL = "*"

enum class AssociationOrigin {
    NONE, PERSONAL_STARTER, PERSONAL_TRIGRAM, PERSONAL_BIGRAM, VERIFIED_BUILTIN, LEGACY;

    val personal get() = this != NONE && this != LEGACY
}

internal enum class CommitOrigin {
    RIME_SELECTED, RIME_AUTO_COMMIT, T9_SELECTED, GLIDE_CONFIRMED,
    PUNCTUATION, ASSOCIATION_PICK, PASTE, VOICE, HANDWRITING, PLUGIN, TOOL_PANEL,
    QUICK_SEND, INTERNAL, UNKNOWN;

    val manual get() = this == RIME_SELECTED || this == RIME_AUTO_COMMIT ||
        this == T9_SELECTED || this == GLIDE_CONFIRMED
}

internal enum class Boundary { UNKNOWN, EMPTY_EDITOR, SENTENCE_START, AFTER_WORD, BLOCKED }

internal data class HabitContext(
    val sessionId: Long,
    val packageName: String,
    val prev2: String = "",
    val prev1: String = "",
    val boundary: Boundary = Boundary.UNKNOWN,
    val trusted: Boolean = false,
    val predictionDepth: Int = 0,
    val prev2Trusted: Boolean = trusted,
) {
    val starter get() = boundary == Boundary.EMPTY_EDITOR || boundary == Boundary.SENTENCE_START

    fun feedbackKey(word: String) = FeedbackKey(packageName, starter, prev2, prev1, word)
    fun key(kind: Kind) = HabitKey(
        packageName, kind, if (kind == Kind.TRIGRAM) prev2 else "",
        if (kind == Kind.BIGRAM || kind == Kind.TRIGRAM) prev1 else "",
    )
}

internal enum class Kind { STARTER, BIGRAM, TRIGRAM, WORD }

internal data class HabitKey(val scope: String, val kind: Kind, val prev2: String = "", val prev1: String = "")
internal data class Observation(
    val key: HabitKey, val word: String, val at: Long, val recovery: FeedbackKey? = null,
)
internal data class HabitEntry(val mass: Double, val at: Long, val days: Int) {
    fun count(now: Long): Double =
        mass * 2.0.pow(-(now - at).coerceAtLeast(0L).toDouble() / (HabitDefaults.HALF_LIFE_DAYS * DAY_MS))

    private fun bitmap(now: Long): Int {
        val shift = (now / DAY_MS - at / DAY_MS).coerceIn(0, 28).toInt()
        return (days shl shift) and 0x0fffffff
    }

    fun activeDays(now: Long) = Integer.bitCount(bitmap(now))
    fun increment(now: Long) = HabitEntry(count(now) + 1, maxOf(now, at), bitmap(now) or 1)
    fun keep(now: Long) = count(now) * (1 + 0.15 * activeDays(now).coerceAtMost(5))
}

internal typealias HabitBucket = Map<String, HabitEntry>

internal data class HabitSnapshot(
    val buckets: Map<HabitKey, HabitBucket> = emptyMap(),
    val feedback: Map<FeedbackKey, FeedbackEntry> = emptyMap(),
) {
    fun blocked(key: FeedbackKey, now: Long) = (feedback[key]?.until ?: 0L) > now
}

internal data class HabitResult(val origin: AssociationOrigin, val words: List<String>)

data class HabitStats(val starters: Int = 0, val bigrams: Int = 0, val trigrams: Int = 0, val bytes: Long = 0)

internal fun String.charsCount() = codePointCount(0, length)

internal fun String.isHabitWord(): Boolean {
    if (length !in 1..HabitDefaults.MAX_TOKEN_CHARS * 2 || charsCount() > HabitDefaults.MAX_TOKEN_CHARS) return false
    var i = 0
    var previous = -1
    var repeated = 0
    while (i < length) {
        val cp = codePointAt(i)
        if (!Character.isIdeographic(cp)) return false
        repeated = if (cp == previous) repeated + 1 else 1
        if (repeated >= 3) return false
        previous = cp
        i += Character.charCount(cp)
    }
    return true
}

internal fun String.isSentenceEnd(afterChinese: Boolean) =
    length == 1 && (first() in "。？！!?\n" || (afterChinese && this == "."))
