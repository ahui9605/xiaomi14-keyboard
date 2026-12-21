package com.kingzcheung.xime.association

internal object PersonalHabitPredictor {
    inline fun predict(
        snapshot: HabitSnapshot,
        context: HabitContext,
        now: Long,
        gram: HabitGramVerifier.Round? = null,
        builtin: (String) -> List<String> = { emptyList() },
    ): HabitResult? {
        if (context.predictionDepth >= HabitDefaults.MAX_CHAIN_DEPTH) return null
        val kinds = when {
            context.starter -> listOf(Kind.STARTER)
            context.boundary != Boundary.AFTER_WORD || !context.prev1.isHabitWord() -> return null
            context.prev2.isEmpty() -> listOf(Kind.BIGRAM)
            else -> listOf(Kind.TRIGRAM, Kind.BIGRAM)
        }
        for (kind in kinds) {
            val ranked = HabitRankingPolicy.rank(snapshot, context, kind, now)
            val words = mutableListOf<String>()
            val previous = context.prev2 + context.prev1
            for (item in ranked) {
                if (words.any { it.contains(item.word) || item.word.contains(it) }) continue
                if (context.starter || item.strong || gram?.verify(previous, item.word, false) == true) {
                    words.add(item.word)
                }
                if (words.size >= (if (context.starter) HabitDefaults.MAX_STARTERS else HabitDefaults.MAX_NEXT_WORDS)) break
            }
            if (words.isNotEmpty()) {
                val origin = when (kind) {
                    Kind.STARTER -> AssociationOrigin.PERSONAL_STARTER
                    Kind.TRIGRAM -> AssociationOrigin.PERSONAL_TRIGRAM
                    else -> AssociationOrigin.PERSONAL_BIGRAM
                }
                return HabitResult(origin, words)
            }
            val total = snapshot.buckets[context.key(kind)]?.get("")?.count(now) ?: 0.0
            if (context.starter || total >= 4.0) return null
        }

        val prefix = context.prev1
        if (gram == null || prefix.charsCount() != 2) return null
        val evidence = snapshot.buckets[context.key(Kind.WORD)] ?: return null
        val eligible = mutableSetOf<String>()
        for ((whole, entry) in evidence) {
            if (!whole.startsWith(prefix) || entry.count(now) < HabitDefaults.BIGRAM_MIN_COUNT ||
                entry.activeDays(now) < HabitDefaults.NEXT_MIN_DAYS
            ) continue
            val tail = whole.substring(prefix.length)
            if (tail == prefix || !tail.isHabitWord() || tail.charsCount() !in 2..4) continue
            val feedback = snapshot.feedback[context.feedbackKey(tail)]
            if (feedback == null || feedback.penalty(now) == 1.0) eligible += tail
        }
        if (eligible.isEmpty()) return null
        val word = builtin(prefix).firstOrNull { it in eligible && gram.verify(prefix, it, true) } ?: return null
        return HabitResult(AssociationOrigin.VERIFIED_BUILTIN, listOf(word))
    }
}
