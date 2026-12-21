package com.kingzcheung.xime.association

internal class HabitFixture(val pkg: String = "chat") {
    var now = DAY_MS * 100
    var id = 0L
    var data = HabitSnapshot()
    val empty = HabitContext(1, pkg, boundary = Boundary.EMPTY_EDITOR)
    val events = mutableListOf<Observation>()
    val session = HabitLearningSession(empty, { now }, { now }, ::learn, ::react)

    fun learn(samples: List<Observation>) {
        events.addAll(samples)
        val update = HabitUpdate(data, now)
        samples.forEach(update::confirmed)
        data = update.finish()
    }

    fun react(key: FeedbackKey, action: Reaction) {
        val entry = data.feedback[key] ?: FeedbackEntry()
        val update = HabitUpdate(data, now)
        update.react(key, entry.react(action, now))
        data = update.finish()
    }

    fun type(vararg words: String) {
        for (word in words) session.committed(++id, word, CommitOrigin.RIME_SELECTED)
    }

    fun nextDay() {
        session.complete(empty)
        now += DAY_MS
    }

    fun after(last: String, previous: String = "") =
        empty.copy(prev1 = last, prev2 = previous, boundary = Boundary.AFTER_WORD, trusted = true)

    fun predict(context: HabitContext, gram: HabitGramVerifier.Round? = null, vararg words: String) =
        PersonalHabitPredictor.predict(data, context, now, gram) { words.toList() }

    fun train(days: Int, vararg tokens: String) {
        repeat(days) {
            type(*tokens)
            nextDay()
        }
    }
}

internal fun goodGram() = HabitGramVerifier({ _, context, word ->
    when {
        context.isEmpty() -> -12.0
        word.charsCount() < 2 -> -8.0
        context.charsCount() == 1 -> -3.0
        else -> -2.0
    }
}, { 0L }).Round("rime_ice", 1)
