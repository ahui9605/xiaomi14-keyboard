package com.kingzcheung.xime.association

internal class HabitLearningSession(
    initial: HabitContext,
    private val now: () -> Long,
    private val elapsed: () -> Long,
    private val learn: (List<Observation>) -> Unit,
    private val react: (FeedbackKey, Reaction) -> Unit,
) {
    val feedback = HabitFeedback(elapsed, react)
    var context = initial
        private set
    private var first: HabitContext? = null
    private var pending: List<Observation> = emptyList()
    private var due = 0L
    private var lastCommitId = -1L

    fun confirm(force: Boolean = false) {
        if (pending.isEmpty() || (!force && elapsed() < due)) return
        learn(pending)
        pending = emptyList()
    }

    fun complete(next: HabitContext) {
        confirm(force = true)
        reset(next)
    }

    fun reset(next: HabitContext) {
        pending = emptyList()
        first = null
        feedback.reset()
        context = next
    }

    fun restore(restored: HabitContext) {
        if (restored.sessionId == context.sessionId && !context.trusted) context = restored
    }

    fun discardPending() {
        pending = emptyList()
    }

    fun deleted(text: String, eventTime: Long = elapsed()) {
        discardPending()
        first = null
        feedback.deleted(text, eventTime)
        context = blank(Boundary.UNKNOWN)
    }

    private fun blank(boundary: Boundary) = HabitContext(context.sessionId, context.packageName, boundary = boundary)

    fun committed(
        id: Long,
        text: String,
        origin: CommitOrigin,
        segments: List<String> = listOf(text),
        success: Boolean = true,
    ) {
        if (id <= lastCommitId || !success) return
        lastCommitId = id
        if (origin.manual || origin == CommitOrigin.PUNCTUATION || origin == CommitOrigin.ASSOCIATION_PICK) {
            confirm(force = true)
        } else discardPending()
        if (origin == CommitOrigin.ASSOCIATION_PICK && text.isHabitWord()) {
            feedback.accepted(context.feedbackKey(text))
            first = null
            context = context.copy(
                prev2 = context.prev1, prev1 = text, boundary = Boundary.AFTER_WORD,
                predictionDepth = context.predictionDepth + 1, trusted = false,
            )
            return
        }
        if (origin == CommitOrigin.PUNCTUATION || origin.manual && text.isSentenceEnd(context.prev1.isNotEmpty())) {
            val end = text.isSentenceEnd(context.prev1.isNotEmpty())
            val samples = mutableListOf<Observation>()
            if (end && context.trusted) addTransitions(samples, "", now())
            reset(blank(if (end) Boundary.SENTENCE_START else Boundary.BLOCKED))
            stage(samples)
            return
        }
        // Rime 可能将确认的整词与本次按下的句末标点一次返回。仍只登记一次上屏。
        val ended = origin == CommitOrigin.RIME_AUTO_COMMIT && text.length > 1 &&
            text.takeLast(1).isSentenceEnd(true) && segments == listOf(text) && text.dropLast(1).isHabitWord()
        val tokens = if (ended) listOf(text.dropLast(1)) else segments
        if (!origin.manual || tokens.isEmpty() || !tokens.all { it.isHabitWord() } ||
            !ended && tokens.joinToString("") != text
        ) {
            reset(blank(Boundary.BLOCKED))
            return
        }

        feedback.inputStarted()
        val samples = mutableListOf<Observation>()
        val time = now()
        for (word in tokens) {
            val old = context
            val start = first
            first = null
            val starter = when {
                start != null -> old.prev1 + word
                old.starter && word.charsCount() == 1 -> { first = old; null }
                old.starter -> word
                else -> null
            }
            val key = when {
                starter != null && starter.isHabitWord() -> {
                    val bos = start ?: old
                    samples += Observation(bos.key(Kind.STARTER), starter, time)
                    bos.feedbackKey(starter)
                }
                old.starter -> null
                else -> old.feedbackKey(word)
            }
            samples += Observation(old.key(Kind.WORD), word, time, recovery = key)
            if (old.trusted) addTransitions(samples, word, time)
            feedback.manual(key, word)?.let { react(it, Reaction.MISS) }
            context = old.copy(
                // 恢复的词仅供本轮排序。手动输入连续两词后才重新收集三元组。
                prev2 = if (old.predictionDepth == 0) old.prev1 else "", prev1 = word,
                prev2Trusted = old.trusted,
                boundary = Boundary.AFTER_WORD, trusted = true, predictionDepth = 0,
            )
        }
        if (ended) {
            addTransitions(samples, "", time)
            first = null
            context = blank(Boundary.SENTENCE_START)
        }
        stage(samples)
    }

    private fun stage(samples: List<Observation>) {
        pending = samples
        due = elapsed() + HabitDefaults.LEARNING_GRACE_MS
    }

    private fun addTransitions(out: MutableList<Observation>, word: String, at: Long) {
        if (context.prev1.isEmpty()) return
        out += Observation(context.key(Kind.BIGRAM), word, at)
        if (context.prev2Trusted && context.prev2.isNotEmpty()) {
            out += Observation(context.key(Kind.TRIGRAM), word, at)
        }
    }
}
