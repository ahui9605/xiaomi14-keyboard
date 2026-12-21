package com.kingzcheung.xime.service

import com.kingzcheung.xime.association.Boundary
import com.kingzcheung.xime.association.HabitFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class HabitContextReaderTest {
    private val f = HabitFixture()
    private val reader = HabitContextReader({ f.now }, Dispatchers.Unconfined, { f.now })
    private val c = f.empty

    private suspend fun read(left: String?, right: String?, start: Int = 0, end: Int = start) =
        reader.read(c, start, end, f.data, { true }, { left }, { right })

    @Test fun onlyVerifiedEmptyAndSentenceEndStart() = runTest {
        assertEquals(Boundary.EMPTY_EDITOR, read("", "").boundary)
        assertEquals(Boundary.SENTENCE_START, read("句末。", "", 3).boundary)
        for (result in listOf(read("", "后"), read(null, ""), read("", null), read("", "", 1),
            read("句末。", "字", 3), read("", "", 0, 2), read("3.", "", 2), read("任意", "", 2))) {
            assertEquals(Boundary.UNKNOWN, result.boundary)
        }
    }

    @Test fun deniedStaleSlowOrFailingReadsRemainUnknown() = runTest {
        var calls = 0
        val denied = reader.read(c, 0, 0, f.data, { false }, { calls++; "" }, { calls++; "" })
        assertEquals(0, calls)
        assertEquals(Boundary.UNKNOWN, denied.boundary)
        val slow = reader.read(c, 0, 0, f.data, { true }, { f.now += 81; "" }, { calls++; "" })
        assertEquals(0, calls)
        assertEquals(Boundary.UNKNOWN, slow.boundary)
        val failed = reader.read(c, 0, 0, f.data, { true }, { error("宿主不可读") }, { "" })
        assertEquals(Boundary.UNKNOWN, failed.boundary)
        var valid = true
        val late = reader.read(c, 0, 0, f.data, { valid }, { "" }, { valid = false; "" })
        assertEquals(Boundary.UNKNOWN, late.boundary)
    }

    @Test fun blockedHostCannotHoldUpNextRequest() = kotlinx.coroutines.runBlocking {
        val gate = java.util.concurrent.CountDownLatch(1)
        val started = java.util.concurrent.CountDownLatch(1)
        val slow = HabitContextReader({ System.nanoTime() / 1_000_000L })
        try {
            val result = slow.read(c, 0, 0, f.data, { true }, {
                started.countDown()
                gate.await(2, java.util.concurrent.TimeUnit.SECONDS)
                ""
            }, { "" })
            assertEquals(Boundary.UNKNOWN, result.boundary)
            assertEquals(0L, started.count)
            var called = false
            val next = slow.read(c, 0, 0, f.data, { true }, { called = true; "" }, { "" })
            assertEquals(Boundary.UNKNOWN, next.boundary)
            assertFalse(called)
        } finally {
            gate.countDown()
        }
    }

    @Test fun knownSuffixOnlyAndNeverTrustedForLearning() = runTest {
        f.train(3, "我", "觉得")
        val result = read("我觉得", "", 3)
        assertEquals("觉得", result.prev1)
        assertEquals("我", result.prev2)
        assertFalse(result.trusted)
        f.now += 28 * com.kingzcheung.xime.association.DAY_MS
        assertEquals(Boundary.UNKNOWN, read("我觉得", "", 3).boundary)
        assertEquals(Boundary.UNKNOWN, read("不知道", "", 3).boundary)
    }
}
