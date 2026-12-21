package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class HabitFeedbackTest {
    private val f = HabitFixture()
    private val feedback = f.session.feedback
    private val key = f.after("觉得").feedbackKey("可以")

    @Test fun onlyContinuousVisibleFirstItemCanBeIgnored() {
        feedback.shown(1, key)
        f.now += 599
        feedback.inputStarted()
        assertNull(feedback.manual(key.copy(word = "不行")))
        feedback.shown(2, key)
        f.now += 800
        feedback.hidden(2)
        feedback.inputStarted()
        assertNull(feedback.manual(key.copy(word = "不行")))
        feedback.shown(3, key)
        f.now += 600
        feedback.shown(3, key)
        feedback.hidden(2)
        feedback.inputStarted()
        assertNull(feedback.manual(key))
        feedback.shown(42, key)
        f.now += 600
        feedback.inputStarted()
        assertNull(feedback.manual(key.copy(word = "可")))
        feedback.shown(4, key)
        f.now += 600
        feedback.inputStarted()
        assertEquals(key, feedback.manual(key.copy(word = "不行")))
        assertNull(feedback.manual(key.copy(word = "不行")))
    }

    @Test fun partialMatchWaitsForCompletionOrDivergence() {
        val afternoon = f.after("今天").feedbackKey("下午")
        for (tail in listOf("午", "班")) {
            feedback.shown(5, afternoon)
            f.now += 600
            feedback.inputStarted()
            assertNull(feedback.manual(afternoon.copy(word = "下")))
            assertEquals(if (tail == "班") afternoon else null, feedback.manual(afternoon.copy(word = tail)))
            assertNull(feedback.manual(afternoon.copy(word = "别的")))
        }
    }

    @Test fun threeRealMissesThenCooldownAndManualRecovery() {
        repeat(3) {
            f.session.reset(f.after("觉得"))
            feedback.shown(it.toLong(), key)
            f.now += 600
            f.type("不行")
            f.session.confirm(force = true)
        }
        val first = f.data.feedback.getValue(key)
        assertEquals(3, first.misses)
        assertEquals(f.now + 7 * DAY_MS, first.until)
        assertEquals(0.0, first.penalty(f.now), 0.0)
        assertEquals(1.0, first.penalty(first.until), 0.0)
        f.now = first.until
        repeat(3) { f.react(key, Reaction.MISS) }
        assertEquals(f.now + 30 * DAY_MS, f.data.feedback.getValue(key).until)
        f.session.reset(f.after("觉得"))
        f.type("可以")
        f.session.confirm(true)
        assertFalse(f.data.blocked(key, f.now))
        assertEquals(0, f.data.feedback.getValue(key).misses)
    }

    @Test fun penaltyAndAcceptOnlyResetMisses() {
        f.react(key, Reaction.MISS)
        assertEquals(0.75, f.data.feedback.getValue(key).penalty(f.now), 0.0)
        f.react(key, Reaction.MISS)
        assertEquals(0.5625, f.data.feedback.getValue(key).penalty(f.now), 0.0)
        feedback.accepted(key)
        assertEquals(0, f.data.feedback.getValue(key).misses)
        assertTrue(f.data.buckets.isEmpty())
    }

    @Test fun delayedSettlementUsesEachDeleteEventTime() {
        feedback.accepted(key)
        val picked = f.now
        f.now += 3500
        feedback.deleted("以", picked + 500)
        feedback.deleted("可", picked + 1999)
        assertTrue(f.data.blocked(key, f.now))
    }

    @Test fun actualExactUndoOnlyWithinSameSessionAndTwoSeconds() {
        feedback.accepted(key)
        feedback.deleted("以")
        assertFalse(f.data.blocked(key, f.now))
        f.now += 2000
        feedback.deleted("可")
        assertEquals(f.now + 7 * DAY_MS, f.data.feedback.getValue(key).until)
        for (days in listOf(30, 90)) {
            f.now = f.data.feedback.getValue(key).until
            feedback.accepted(key)
            feedback.deleted("可以")
            assertEquals(f.now + days * DAY_MS, f.data.feedback.getValue(key).until)
        }
        val other = key.copy(word = "不行")
        feedback.accepted(other)
        f.now += 2001
        feedback.deleted("不行")
        feedback.accepted(other)
        feedback.reset()
        feedback.deleted("不行")
        feedback.accepted(other)
        feedback.manual(key)
        feedback.deleted("不行")
        feedback.accepted(other)
        feedback.deleted("觉得不行")
        feedback.accepted(other)
        feedback.deleted("")
        assertFalse(f.data.blocked(other, f.now))
    }
}
