package com.kingzcheung.xime.correction

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PersonalCorrectionMemoryTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 1_000L
    private val day = 86_400_000L
    private val memory = PersonalCorrectionMemory { time }

    @Test fun acceptanceThresholdDecayAndCompetingWords() {
        memory.recordAccepted("mihao", "你好", true)
        assertNull(memory.lookupPrimary("mihao"))
        memory.recordAccepted("mihao", "你好", true)
        assertEquals("你好", memory.lookupPrimary("mihao"))
        repeat(2) { memory.recordRevision("mihao", "美好") }
        assertNull(memory.lookupPrimary("mihao"))
        memory.recordAccepted("mihao", "你好", false)
        assertEquals("你好", memory.lookupPrimary("mihao"))
        time += 90 * day
        assertNull(memory.lookupPrimary("mihao"))
    }

    @Test fun primaryAcceptanceAndRejectionCooldown() {
        repeat(6) { memory.recordAccepted("sjenme", "什么", false) }
        assertEquals("什么", memory.lookupPrimary("sjenme"))
        memory.recordRejected("sjenme", "什么")
        assertTrue(memory.coolingDown("sjenme", "什么"))
        assertNull(memory.lookupPrimary("sjenme"))
        time += 7 * day
        assertEquals("什么", memory.lookupPrimary("sjenme"))
        memory.recordRejected("sjenme", "什么")
        assertEquals(0, memory.size())
    }

    @Test fun cooldownRequiresTwoFreshAcceptancesEvenWhenOldScoreWasHigh() {
        for (count in listOf(2, 12)) {
            memory.clear()
            repeat(count) { memory.recordAccepted("wmen", "我们", true) }
            memory.recordRejected("wmen", "我们")
            memory.recordAccepted("wmen", "我们", true)
            assertTrue(memory.coolingDown("wmen", "我们"))
            memory.recordAccepted("wmen", "我们", true)
            assertFalse(memory.coolingDown("wmen", "我们"))
            assertEquals("我们", memory.lookupPrimary("wmen"))
        }
    }

    @Test fun ninetyDayHalfLifeAndTwelvePointCap() {
        repeat(20) { memory.recordRevision("mi", "你") }
        time += 225 * day
        assertEquals("你", memory.lookupPrimary("mi"))
        time += 10 * day
        assertNull(memory.lookupPrimary("mi"))
    }

    @Test fun scheduledWriteCombinesBurstAndCleanFlushDoesNothing() {
        val file = File(temp.root, "memory.json")
        val written = CountDownLatch(1)
        var calls = 0
        val io = Executor {
            calls++
            it.run()
            if (file.exists()) written.countDown()
        }
        val store = PersonalCorrectionMemory(file, io) { time }
        repeat(20) { store.recordAccepted("zhdao", "知道", true) }
        assertEquals(1, calls)
        assertTrue(written.await(6, TimeUnit.SECONDS))
        store.flush()
        assertEquals(2, calls)
        assertEquals("知道", PersonalCorrectionMemory(file, Executor { it.run() }) { time }.lookupPrimary("zhdao"))
    }

    @Test fun clearInvalidatesPendingFlushWithoutLosingLaterUpdates() {
        val file = File(temp.root, "memory.json")
        val queue = ArrayDeque<Runnable>()
        val store = PersonalCorrectionMemory(file, Executor { queue.add(it) }) { time }
        queue.removeFirst().run()
        store.recordRevision("mi", "你")
        store.flush()
        store.clear()
        repeat(2) { store.recordRevision("zhdao", "知道") }
        store.flush()
        while (queue.isNotEmpty()) queue.removeFirst().run()
        val restored = PersonalCorrectionMemory(file, Executor { it.run() }) { time }
        assertEquals(1, restored.size())
        assertEquals("知道", restored.lookupPrimary("zhdao"))
    }

    @Test fun neverStoresInvalidCodesOrNonChinese() {
        for (code in listOf("a", "Mihao", "a1", "a".repeat(29), "今天", "ni hao")) {
            memory.recordAccepted(code, "你好", false)
        }
        for (text in listOf("", "hello", "你好 ", "验证码123")) memory.recordRevision("mihao", text)
        assertEquals(0, memory.size())
    }

    @Test fun capacityIsGlobalAndPreservesStrongerAndMoreRecentRecords() {
        repeat(3) { memory.recordRevision("mihao", "你好") }
        repeat(4_000) {
            time += 1000
            memory.recordRevision("aaa", ('一' + it).toString())
        }
        assertEquals(4_000, memory.size())
        assertEquals("你好", memory.lookupPrimary("mihao"))
        memory.recordRevision("aaa", "一")
        assertNull(memory.lookupPrimary("aaa"))
        memory.recordRevision("aaa", ('一' + 3_999).toString())
        assertEquals(('一' + 3_999).toString(), memory.lookupPrimary("aaa"))
    }

    @Test fun negativeOnlyRecordsDoNotCountAsRememberedSuggestions() {
        memory.recordRejected("mihao", "你好")
        assertEquals(0, memory.rememberedCount())
        assertTrue(memory.coolingDown("mihao", "你好"))
        memory.recordRevision("mimen", "你们")
        assertEquals(1, memory.rememberedCount())
        memory.clear()
        assertFalse(memory.coolingDown("mihao", "你好"))
        assertEquals(0, memory.rememberedCount())
    }

    @Test fun atomicPersistenceCooldownAndClear() {
        val file = File(temp.root, "personal_habits/correction_memory.json")
        val direct = Executor { it.run() }
        fun read() = PersonalCorrectionMemory(file, direct) { time }
        val store = read()
        repeat(2) { store.recordRevision("sjenme", "什么") }
        assertFalse(file.exists())
        store.flush()
        assertTrue(file.exists())
        assertFalse(File(file.path + ".tmp").exists())
        assertEquals("什么", read().lookupPrimary("sjenme"))
        store.recordRejected("sjenme", "什么")
        store.flush()
        assertTrue(read().coolingDown("sjenme", "什么"))
        val habits = File(file.parentFile, "habits.db").apply { writeText("habits") }
        val pending = File(file.path + ".tmp").apply { writeText("old") }
        store.clear()
        assertFalse(pending.exists())
        assertEquals("habits", habits.readText())
        assertEquals(0, store.size())
        assertFalse(file.exists())
        assertEquals(0, read().size())
        file.writeText("{")
        assertEquals(0, read().size())
    }

    @Test fun queuedUpdatesMergeWithRestoredRecordsAndExpiredScoresDropOut() {
        val file = File(temp.root, "memory.json")
        val direct = Executor { it.run() }
        PersonalCorrectionMemory(file, direct) { time }.apply {
            recordAccepted("mihao", "你好", true)
            flush()
        }
        val queue = ArrayDeque<Runnable>()
        val store = PersonalCorrectionMemory(file, Executor { queue.add(it) }) { time }
        store.recordAccepted("mihao", "你好", true)
        store.flush()
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertEquals("你好", store.lookupPrimary("mihao"))
        assertEquals("你好", PersonalCorrectionMemory(file, direct) { time }.lookupPrimary("mihao"))
        time += 90 * day * 6
        assertEquals(0, PersonalCorrectionMemory(file, direct) { time }.size())
    }

    @Test fun secondarySelectionCarriesMoreWeightButNeverPromotesOnTheFirstPick() {
        memory.recordAccepted("mihao", "你好", true)
        assertNull(memory.lookupPrimary("mihao"))
        memory.recordAccepted("mihao", "你好", true)
        repeat(2) { memory.recordAccepted("mimen", "你们", false) }
        assertEquals("你们", memory.lookupPrimary("mimen"))
        time += 20 * day
        assertEquals("你好", memory.lookupPrimary("mihao"))
        assertNull(memory.lookupPrimary("mimen"))
    }

    @Test fun clearInvalidatesQueuedLoadAndFeedback() {
        val queue = ArrayDeque<Runnable>()
        val file = File(temp.root, "memory.json")
        val store = PersonalCorrectionMemory(file, Executor { queue.add(it) }) { time }
        repeat(2) { store.recordRevision("sjenme", "什么") }
        store.clear()
        while (queue.isNotEmpty()) queue.removeFirst().run()
        assertNull(store.lookupPrimary("sjenme"))
        assertFalse(file.exists())
    }
}
