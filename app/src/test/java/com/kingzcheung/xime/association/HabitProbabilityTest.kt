package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class HabitProbabilityTest {
    @Test fun independentlyStoredDenominatorSurvivesEviction() {
        val f = HabitFixture()
        val key = f.after("觉得").key(Kind.BIGRAM)
        val update = HabitUpdate(f.data, f.now)
        for ((word, n) in listOf("可以" to 10, "不行" to 5, "其他" to 5)) {
            repeat(n) { update.learn(Observation(key, word, f.now)) }
        }
        val full = update.finish()
        val bucket = full.buckets.getValue(key)
        assertEquals(0.50, HabitRankingPolicy.probability(bucket, "可以", f.now, false), 1e-9)
        assertEquals(0.25, HabitRankingPolicy.probability(bucket, "其他", f.now, false), 1e-9)
        val pruned = HabitUpdate(full, f.now).finish(maxRows = 4)
        val kept = pruned.buckets.getValue(key)
        assertEquals(2, kept.size)
        assertEquals(10.0 / 21, HabitRankingPolicy.probability(kept, "可以", f.now), 1e-9)
        assertEquals(5.0 / 11, HabitRankingPolicy.probability(kept, "可以", f.now + 28 * DAY_MS), 1e-9)
        assertEquals(4, bucket.size)
    }

    @Test fun terminationsBeforeAnySuccessNeverDisappearFromProbability() {
        val f = HabitFixture()
        repeat(12) {
            f.type("结束")
            f.session.committed(++f.id, "。", CommitOrigin.PUNCTUATION)
            f.session.complete(f.empty)
        }
        f.train(2, "结束", "后续")
        val key = f.after("结束").key(Kind.BIGRAM)
        assertTrue(HabitRankingPolicy.probability(f.data.buckets.getValue(key), "后续", f.now) < 0.2)
        assertNull(f.predict(f.after("结束"), goodGram()))
    }

    @Test fun capacityIncludesTotalsAndPrioritizesActiveFeedback() {
        val f = HabitFixture()
        val update = HabitUpdate(f.data, f.now)
        repeat(5000) {
            val word = (0x4e00 + it).toChar().toString()
            update.learn(Observation(f.after(word).key(Kind.BIGRAM), "可以", f.now))
            update.react(f.empty.feedbackKey(word), FeedbackEntry(at = f.now, until = if (it == 1) f.now + 1 else 0L))
        }
        val data = update.finish()
        assertTrue(data.buckets.values.sumOf { it.size } <= 9000)
        assertTrue(data.buckets.values.all { it.size == 2 && "" in it })
        assertEquals(1000, data.feedback.size)
        assertTrue(data.feedback.containsKey(f.empty.feedbackKey("丁")))
    }

    @Test fun clearInvalidatesQueuedAndDelayedSamples() {
        val gen = HabitGeneration()
        val old = gen.current
        val queued = List(16) { old }
        gen.advance()
        assertFalse(queued.any(gen::accepts))
        assertFalse(gen.accepts(old))
        assertTrue(gen.accepts(gen.current))
    }
}
