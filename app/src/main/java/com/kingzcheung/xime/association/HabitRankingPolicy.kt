package com.kingzcheung.xime.association

internal object HabitRankingPolicy {
    data class Ranked(val word: String, val score: Double, val count: Double, val at: Long, val strong: Boolean)

    fun probability(bucket: HabitBucket, word: String, now: Long, smooth: Boolean = true): Double {
        val total = bucket[""]?.count(now) ?: return 0.0
        val count = bucket[word]?.count(now) ?: return 0.0
        if (total <= 0 || count > total + 1e-6) return 0.0
        return count / (total + if (smooth) 1.0 else 0.0)
    }

    fun rank(
        snapshot: HabitSnapshot, context: HabitContext, kind: Kind, now: Long,
    ): List<Ranked> = with(HabitDefaults) {
        val key = context.key(kind)
        val app = snapshot.buckets[key] ?: return@with emptyList()
        val global = snapshot.buckets[key.copy(scope = GLOBAL)].orEmpty()
        val starter = kind == Kind.STARTER
        val tri = kind == Kind.TRIGRAM
        val weight = if (starter) STARTER_APP_WEIGHT else NEXT_APP_WEIGHT
        val items = mutableListOf<Ranked>()
        for ((word, entry) in app) {
            if (!word.isHabitWord() || word == context.prev1) continue
            val count = entry.count(now)
            val days = entry.activeDays(now)
            val local = probability(app, word, now)
            val p = weight * local + (1 - weight) * probability(global, word, now)
            val qualified = when {
                starter -> count >= STARTER_MIN_COUNT && days >= STARTER_MIN_DAYS &&
                    local >= STARTER_MIN_PROB && p >= STARTER_MIN_PROB
                tri -> count >= TRIGRAM_MIN_COUNT && days >= NEXT_MIN_DAYS && local >= 0.25 && p >= TRIGRAM_MIN_PROB
                else -> count >= BIGRAM_MIN_COUNT && days >= NEXT_MIN_DAYS && local >= 0.20 && p >= BIGRAM_MIN_PROB
            }
            if (!qualified) continue
            val penalty = snapshot.feedback[context.feedbackKey(word)]?.penalty(now) ?: 1.0
            val strong = count >= STRONG_MIN_COUNT && days >= STRONG_MIN_DAYS && p >= STRONG_MIN_PROB && penalty == 1.0
            if (word.charsCount() == 1 && (starter || !strong || word in "的了啊吗呢吧是在")) continue
            val score = (0.75 * p + 0.15 * minOf(count / 6, 1.0) + 0.10 * minOf(days / 5.0, 1.0)) * penalty
            if (score >= (if (kind == Kind.BIGRAM) 0.32 else 0.30)) {
                items += Ranked(word, score, count, entry.at, strong)
            }
        }
        items.sortedWith(compareByDescending<Ranked> { it.score }.thenByDescending { it.count }
            .thenByDescending { it.at }.thenBy { it.word })
    }
}
