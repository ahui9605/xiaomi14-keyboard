package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class HabitReplayTest {
    @Test fun predictBeforeLearningAcrossAppsAndBoundaries() {
        val f = HabitFixture()
        var hits = 0
        repeat(10) { day ->
            val next = f.predict(f.after("觉得", "我"), goodGram())
            val first = f.predict(f.empty)
            if (day < 2) assertNull(next)
            if (day < 3) assertNull(first)
            if (day >= 8) {
                assertEquals("可以", next?.words?.first())
                assertEquals("我觉得", first?.words?.first())
                hits++
            }
            assertNull(f.predict(f.empty.copy(packageName = "office")))
            f.type("我", "觉得", "可以")
            f.session.committed(++f.id, "。", CommitOrigin.PUNCTUATION)
            f.type("123.45")
            f.session.committed(++f.id, "粘贴", CommitOrigin.PASTE)
            f.nextDay()
        }
        assertEquals(2, hits)
        assertTrue(f.events.none { it.word in listOf("123.45", "粘贴") })
    }
}
