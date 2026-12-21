package com.kingzcheung.xime.service

import com.kingzcheung.xime.association.Boundary
import com.kingzcheung.xime.association.HabitContext
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.*
import org.junit.Test

class PredictionEpochTest {
    @Test fun onlyLatestVisibleRequestOfSameSessionAndContextWins() {
        val counter = AtomicLong()
        val c = HabitContext(1, "chat", boundary = Boundary.EMPTY_EDITOR)
        val first = counter.incrementAndGet()
        val last = counter.incrementAndGet()
        fun valid(epoch: Long, current: HabitContext? = c, allowed: Boolean = true, visible: Boolean = true) =
            HabitEditorPolicy.current(epoch, counter.get(), c, current, allowed, visible)
        assertFalse(valid(first))
        assertTrue(valid(last))
        assertFalse(valid(last, c.copy(sessionId = 2)))
        assertFalse(valid(last, c.copy(boundary = Boundary.BLOCKED)))
        assertFalse(valid(last, null))
        assertFalse(valid(last, allowed = false))
        assertFalse(valid(last, visible = false))
        counter.incrementAndGet()
        assertFalse(valid(last))
    }
}
