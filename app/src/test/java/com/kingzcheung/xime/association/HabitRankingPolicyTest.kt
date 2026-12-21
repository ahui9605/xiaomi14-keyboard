package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class HabitRankingPolicyTest {
    @Test fun trigramWinsWithoutFillingFromLowerOrder() {
        val f = HabitFixture()
        repeat(3) {
            repeat(2) {
                f.type("他", "觉得", "不行")
                f.session.complete(f.empty)
            }
            f.type("我", "觉得", "可以")
            f.nextDay()
        }
        val result = f.predict(f.after("觉得", "我"), goodGram())
        assertEquals(AssociationOrigin.PERSONAL_TRIGRAM, result?.origin)
        assertEquals(listOf("可以"), result?.words)
        assertEquals(listOf("不行"), f.predict(f.after("觉得"), goodGram())?.words)
    }

    @Test fun dispersedHighOrderStopsFallback() {
        val f = HabitFixture()
        f.train(8, "他", "觉得", "可以")
        for (word in listOf("不行", "不错", "很好", "一般", "其他")) {
            f.type("我", "觉得", word)
            f.nextDay()
        }
        assertNotNull(f.predict(f.after("觉得"), goodGram()))
        assertNull(f.predict(f.after("觉得", "我"), goodGram()))
    }

    @Test fun appAndGlobalHaveSeparateHardGates() {
        val f = HabitFixture()
        val context = f.after("今天")
        val key = context.key(Kind.BIGRAM)
        val global = key.copy(scope = GLOBAL)
        fun bucket(n: Int, total: Int) = mapOf(
            "" to HabitEntry(total.toDouble(), f.now, 7), "下午" to HabitEntry(n.toDouble(), f.now, 7),
        )
        fun pass(app: HabitBucket, all: HabitBucket) = HabitRankingPolicy.rank(
            HabitSnapshot(mapOf(key to app, global to all)), context, Kind.BIGRAM, f.now,
        ).isNotEmpty()
        assertFalse(pass(bucket(1, 1), bucket(99, 100)))
        assertFalse(pass(bucket(3, 20), bucket(80, 100)))
        assertFalse(pass(bucket(3, 3), bucket(3, 100)))
        assertTrue(pass(bucket(3, 3), bucket(3, 3)))
    }

    @Test fun singleCharacterNeedsStrongEvidenceAndCannotBeFiller() {
        for (word in listOf("的", "啊", "是", "要", "想", "我", "哈啊啊啊")) {
            val f = HabitFixture()
            f.train(3, "我", word)
            assertNull(f.predict(f.after("我"), goodGram()))
            f.train(4, "我", word)
            assertEquals(word == "要" || word == "想", f.predict(f.after("我")) != null)
        }
    }

    @Test fun containmentDeduplicationAndTwoItemLimit() {
        val f = HabitFixture()
        repeat(5) {
            for (w in listOf("你好", "你好吗", "再见")) {
                f.type(w)
                f.session.complete(f.empty)
            }
            f.nextDay()
        }
        val words = f.predict(f.empty)!!.words
        assertEquals(2, words.size)
        assertEquals(1, words.count { it.startsWith("你好") })
    }
}
