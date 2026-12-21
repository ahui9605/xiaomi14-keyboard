package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class PersonalHabitPredictorTest {
    @Test fun coldStartMistakeAndSameDaySpamNeverRecommend() {
        val f = HabitFixture()
        var calls = 0
        for (c in listOf(f.empty, f.after("我"), f.after("今天"))) {
            assertNull(PersonalHabitPredictor.predict(f.data, c, f.now, goodGram()) {
                calls++
                listOf("下午")
            })
        }
        assertEquals(0, calls)
        repeat(20) {
            f.type("我觉得", "火星椅子")
            f.session.complete(f.empty)
            assertNull(f.predict(f.empty))
            assertNull(f.predict(f.after("我觉得"), goodGram()))
        }
    }

    @Test fun exactStarterAfterThreeDaysOnlyInOwnerApp() {
        val f = HabitFixture()
        f.train(2, "我", "觉得")
        assertNull(f.predict(f.empty))
        assertEquals(listOf("觉得"), f.predict(f.after("我"), goodGram())?.words)
        f.train(1, "我", "觉得")
        assertEquals(listOf("我觉得"), f.predict(f.empty)?.words)
        assertNull(f.predict(f.empty.copy(packageName = "work")))
        assertNull(f.predict(f.after("我").copy(packageName = "work"), goodGram()))
        f.now += 28 * DAY_MS
        assertNull(f.predict(f.empty))
    }

    @Test fun gramUnavailableHidesLowEvidenceButKeepsStrongColloquialUse() {
        val f = HabitFixture()
        f.train(2, "我觉得", "不太行")
        assertNull(f.predict(f.after("我觉得")))
        f.train(5, "我觉得", "不太行")
        assertEquals(listOf("不太行"), f.predict(f.after("我觉得"))?.words)
        assertNull(f.predict(f.after("我觉得").copy(predictionDepth = 2)))
    }

    @Test fun exactBuiltinRequiresWholeManualWordInSameAppAndGram() {
        for ((prefix, word) in listOf("今天" to "下午", "天气" to "预报")) {
            val f = HabitFixture()
            val c = f.after(prefix)
            f.train(1, prefix + word)
            assertNull(f.predict(c, goodGram(), word))
            f.train(1, prefix + word)
            assertNull(f.predict(c, null, word))
            assertNull(f.predict(c, goodGram(), "其他"))
            assertNull(f.predict(c.copy(packageName = "other"), goodGram(), word))
            val result = f.predict(c, goodGram(), word, word)
            assertEquals(AssociationOrigin.VERIFIED_BUILTIN, result?.origin)
            assertEquals(listOf(word), result?.words)
        }
    }

    @Test fun onlyExactManualContextRecoversAndUndoRemainsBlocked() {
        for (builtin in listOf(false, true)) {
            val f = HabitFixture()
            if (builtin) f.train(2, "今天下午") else f.train(2, "今天", "下午")
            val c = f.after("今天")
            val key = c.feedbackKey("下午")
            assertEquals(if (builtin) AssociationOrigin.VERIFIED_BUILTIN else AssociationOrigin.PERSONAL_BIGRAM,
                f.predict(c, goodGram(), "下午")?.origin)
            repeat(3) { f.react(key, Reaction.MISS) }
            val until = f.data.feedback.getValue(key).until
            f.type("就在", "今天", "下午")
            f.session.complete(f.empty)
            assertEquals(until, f.data.feedback.getValue(key).until)
            assertNull(f.predict(c, goodGram(), "下午"))
            f.type("今天", "下午")
            assertTrue(f.data.blocked(key, f.now))
            f.session.complete(f.empty)
            assertFalse(f.data.blocked(key, f.now))
            f.react(key, Reaction.UNDO)
            f.type("今天", "下午")
            f.session.complete(f.empty)
            assertTrue(f.data.blocked(key, f.now))
        }
    }

    @Test fun weakOrUnrelatedWholeWordsSkipBuiltinEntirely() {
        val f = HabitFixture()
        val c = f.after("今天")
        var calls = 0
        fun predict() = PersonalHabitPredictor.predict(f.data, c, f.now, goodGram()) {
            calls++
            listOf("下午")
        }
        f.train(3, "明天下午", "今天见")
        assertNull(predict())
        f.train(1, "今天下午")
        assertNull(predict())
        assertEquals(0, calls)
        f.train(1, "今天下午")
        assertEquals(listOf("下午"), predict()?.words)
        assertEquals(1, calls)
    }

    @Test fun feedbackSuppressesEveryFallbackForActualContext() {
        for (reaction in listOf(Reaction.MISS, Reaction.UNDO)) {
            val f = HabitFixture()
            f.train(2, "今天下午")
            f.train(2, "就在", "今天", "下午")
            val c = f.after("今天", "就在")
            assertEquals(AssociationOrigin.PERSONAL_TRIGRAM, f.predict(c, goodGram(), "下午")?.origin)
            repeat(if (reaction == Reaction.MISS) 3 else 1) { f.react(c.feedbackKey("下午"), reaction) }
            assertNull(f.predict(c, goodGram(), "下午"))
            assertNotNull(f.predict(f.after("今天"), goodGram(), "下午"))
        }
    }
}
