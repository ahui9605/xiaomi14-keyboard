package com.kingzcheung.xime.association

import com.kingzcheung.xime.rime.RimeEngine
import org.junit.Assert.*
import org.junit.Test

class HabitGramVerifierTest {
    @Test fun inputWinsAgainstGramAndQueriesNeverQueue() {
        val engine = java.util.concurrent.locks.ReentrantLock()
        val gate = com.kingzcheung.xime.rime.GramQueryGate(engine)
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(2)
        try {
            val gram = pool.submit<Int> {
                gate.tryQuery(-1) {
                    entered.countDown()
                    release.await(2, java.util.concurrent.TimeUnit.SECONDS)
                    1
                }
            }
            assertTrue(entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(-1, gate.tryQuery(-1) { 2 })
            val input = pool.submit<Boolean> {
                if (!gate.tryInput()) return@submit false
                try { gate.tryQuery(-1) { 3 } == -1 } finally { engine.unlock() }
            }
            release.countDown()
            assertEquals(1, gram.get())
            assertTrue(input.get())
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun floorUnavailableAndUnsupportedTailFailClosed() {
        for (bad in listOf(-12.0, RimeEngine.GRAM_UNAVAILABLE, Double.NaN, Double.POSITIVE_INFINITY)) {
            val verifier = HabitGramVerifier({ _, _, _ -> bad }, { 0L })
            assertFalse(verifier.Round("a", 1).verify("今天", "下午", false))
        }
        val prefixOnly = HabitGramVerifier({ _, c, _ -> if (c.isEmpty()) -12.0 else -3.0 }, { 0L })
        assertFalse(prefixOnly.Round("a", 1).verify("我觉得", "可以鸭鸭", false))
        assertFalse(goodGram().verify("今天", "😊", true))
    }

    @Test fun staticNeedsWholeContextAndWholeTail() {
        val gram = HabitGramVerifier({ _, c, w ->
            when {
                c.isEmpty() || c == "明天" -> -12.0
                w.length == 1 -> -6.0
                else -> -3.0
            }
        }, { 0L })
        for ((c, w) in listOf("好的" to "产品", "好的" to "生活", "明天" to "科技")) {
            assertFalse(gram.Round("a", 1).verify(c, w, true))
        }
        assertTrue(goodGram().verify("今天", "下午", true))
        assertTrue(goodGram().verify("天气", "预报", true))
    }

    @Test fun cacheRespectsSchemaVersionBudgetAndBusyState() {
        var calls = 0
        var time = 0L
        val engine = HabitGramVerifier({ _, c, w ->
            calls++
            when { c.isEmpty() -> -12.0; w.length == 1 -> -6.0; else -> -3.0 }
        }, { time })
        val round = engine.Round("a", 1)
        repeat(2) { assertTrue(round.verify("我", "觉得", false)) }
        assertEquals(3, calls)
        assertTrue(round.verify("我", "可以", false))
        assertFalse(round.verify("我", "其他", false))
        assertEquals(7, calls)
        assertFalse(engine.Round("a", 1) { false }.verify("我", "觉得", false))
        assertTrue(engine.Round("b", 1).verify("我", "觉得", false))
        assertTrue(engine.Round("b", 2).verify("我", "觉得", false))
        assertEquals(13, calls)
        engine.invalidate()
        time = 5_000_001
        assertFalse(round.verify("我", "觉得", false))
    }
}
