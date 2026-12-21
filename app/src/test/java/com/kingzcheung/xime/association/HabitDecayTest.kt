package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class HabitDecayTest {
    @Test fun halfLifeAndRollingDays() {
        val first = HabitEntry(10.0, DAY_MS, 1)
        assertEquals(5.0, first.count(29 * DAY_MS), 1e-9)
        assertEquals(2.5, first.count(57 * DAY_MS), 1e-9)
        assertEquals(0, first.activeDays(29 * DAY_MS))
        val second = first.increment(3 * DAY_MS)
        assertEquals(5, second.days)
        assertEquals(2, second.activeDays(28 * DAY_MS))
        assertEquals(1, second.activeDays(29 * DAY_MS))
        assertEquals(1, second.increment(500 * DAY_MS).days)
    }

    @Test fun rollbackNeverCreatesMassOrExtraDays() {
        val first = HabitEntry(4.0, 20 * DAY_MS, 1)
        assertEquals(4.0, first.count(0), 0.0)
        val next = first.increment(DAY_MS)
        assertEquals(5.0, next.mass, 0.0)
        assertEquals(first.at, next.at)
        assertEquals(1, next.days)
        assertEquals(1, next.increment(first.at).days)
    }
}
