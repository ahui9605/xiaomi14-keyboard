package com.kingzcheung.xime.correction.english

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PersonalEnglishMemoryTest {
    private val day = 86_400_000L
    private val data = EnglishMemoryData()
    private fun feedback(action: Feedback, session: Long = 1L, target: String = "the", now: Long = 0L) {
        data.apply(PendingLearningEvent(session, "teh", target, "in", action, 0), now)
    }

    @Test fun protectionExpiresOrPins() {
        feedback(Feedback.REJECT)
        assertTrue(data.snapshot("teh", null, 29 * day).protected)
        assertFalse(data.snapshot("teh", null, 30 * day).protected)
        feedback(Feedback.REJECT)
        assertTrue(data.snapshot("teh", null, 364 * day).protected)
        assertFalse(data.snapshot("teh", null, 365 * day).protected)
        feedback(Feedback.REJECT)
        assertTrue(data.snapshot("teh", null, 3000 * day).protected)
    }

    @Test fun keepingOriginalNeverLearns() {
        repeat(3) { feedback(Feedback.KEEP) }
        assertFalse(data.snapshot("teh", null, 0).protected)
        feedback(Feedback.KEEP, 2)
        assertFalse(data.snapshot("teh", null, 0).protected)
    }

    @Test fun typoEvidenceAndCooldown() {
        repeat(5) { feedback(Feedback.ALTERNATE) }
        assertNull(data.snapshot("teh", null, 0).typoTarget)
        feedback(Feedback.ALTERNATE, 2)
        feedback(Feedback.ALTERNATE, 3)
        assertEquals("the", data.snapshot("teh", null, 0).typoTarget)
        assertNull(data.snapshot("teh", null, 120 * day).typoTarget)
        feedback(Feedback.REJECT)
        assertNull(data.snapshot("teh", null, 0).typoTarget)
        feedback(Feedback.FIRST)
        assertEquals("the", data.snapshot("teh", null, 0).typoTarget)
        repeat(5) { feedback(Feedback.FIRST, 3, "ten") }
        assertNull(data.snapshot("teh", null, 0).typoTarget)
    }

    @Test fun frequencyDecayDoesNotReinforceMapping() {
        repeat(10) { feedback(Feedback.FINISHED, it.toLong()) }
        assertEquals(5.0, data.predict("in", 60 * day).single().bigram, 0.0001)
        assertEquals(5.0, data.predict("in", 90 * day).single().unigram, 0.0001)
        assertNull(data.snapshot("teh", "in", 0).typoTarget)
    }

    @Test fun revisions() {
        val probe = RevisionProbe(1, 2, "teh", 0, 0)
        val w = EnglishWordSession(1, 1, 2, 1, raw = "the")
        assertTrue(probe.matches(w, 4000))
        assertFalse(probe.matches(w, 4001))
        assertFalse(probe.matches(w.copy(memoryEpoch = 1), 1))
        assertFalse(probe.matches(w.copy(startUtf16 = 0), 10))
        assertFalse(probe.matches(w.copy(raw = "you"), 10))
    }

    private class Store : EnglishMemoryStore {
        var loads = 0
        var saves = 0
        var unavailable = false
        val loading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        override fun load(): EnglishMemoryData {
            loads++
            loading.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            check(!unavailable)
            return EnglishMemoryData()
        }
        override fun save(data: EnglishMemoryData) { saves++ }
        override fun clear() = true
    }

    @Test fun clearDuringLoadingInvalidatesQueuedFeedback() = runBlocking {
        val store = Store()
        val memory = PersonalEnglishMemory(store)
        val old = PendingLearningEvent(1, "teh", "the", null, Feedback.REJECT, memory.generation)
        memory.record(old) { true }
        assertTrue(store.loading.await(5, TimeUnit.SECONDS))
        val done = CountDownLatch(1)
        memory.clear { if (it) done.countDown() }
        assertEquals(1L, memory.generation)
        assertFalse(memory.active(old.generation))
        assertFalse(memory.active(memory.generation))
        store.resume.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertTrue(memory.active(memory.generation))
        for (action in Feedback.entries) repeat(8) {
            memory.record(old.copy(session = it.toLong(), feedback = action)) { true }
        }
        assertTrue(memory.predict(1, "in") { true }.isEmpty())
        assertNull(memory.snapshot(1, "teh", "in") { true }!!.typoTarget)
        assertFalse(memory.snapshot(1, "teh", null) { true }!!.protected)
        assertEquals(0, store.saves)
    }

    @Test fun deniedOrMissingKeyStopsPersistence() = runBlocking {
        val store = Store()
        val memory = PersonalEnglishMemory(store)
        val event = PendingLearningEvent(1, "teh", "the", null, Feedback.REJECT, 0)
        memory.record(event) { false }
        assertNull(memory.snapshot(0, "teh", null) { false })
        assertEquals(0, store.loads)
        store.unavailable = true
        store.resume.countDown()
        memory.record(event) { true }
        memory.flush()
        assertNull(memory.snapshot(0, "teh", null) { true })
        assertEquals(1, store.loads)
        assertEquals(0, store.saves)
    }
}
