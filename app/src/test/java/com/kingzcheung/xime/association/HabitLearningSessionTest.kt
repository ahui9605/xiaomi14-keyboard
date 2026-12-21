package com.kingzcheung.xime.association

import org.junit.Assert.*
import org.junit.Test

class HabitLearningSessionTest {
    private val f = HabitFixture()

    @Test fun realSegmentsAndWholePhrasesStayDistinct() {
        f.type("我", "觉得", "可以")
        f.nextDay()
        assertEquals(2, f.events.count { it.key.kind == Kind.BIGRAM })
        assertEquals(1, f.events.count { it.key.kind == Kind.TRIGRAM })
        assertEquals("我觉得", f.events.single { it.key.kind == Kind.STARTER }.word)
        val triple = f.events.single { it.key.kind == Kind.TRIGRAM }
        assertEquals(HabitKey(f.pkg, Kind.TRIGRAM, "我", "觉得"), triple.key)
        f.events.clear()
        f.type("我觉得", "可以")
        f.nextDay()
        assertEquals("我觉得", f.events.single { it.key.kind == Kind.BIGRAM }.key.prev1)
        assertTrue(f.events.none { it.key.kind == Kind.TRIGRAM })
    }

    @Test fun t9OnlyFullVerifiedCommitAndUniqueId() {
        val s = f.session
        val parts = listOf("我", "觉得", "可以")
        s.committed(1, "我", CommitOrigin.T9_SELECTED, success = false)
        s.confirm(true)
        assertTrue(f.events.isEmpty())
        s.committed(2, "我觉得可以", CommitOrigin.T9_SELECTED, parts)
        s.committed(2, "我觉得可以", CommitOrigin.T9_SELECTED, parts)
        s.confirm(true)
        assertEquals(3, f.events.count { it.key.kind == Kind.WORD })
        assertEquals(1, f.events.count { it.key.kind == Kind.TRIGRAM })
        f.events.clear()
        s.committed(3, "选错", CommitOrigin.T9_SELECTED, parts)
        s.confirm(true)
        assertTrue(f.events.isEmpty())
    }

    @Test fun strongBoundaryCountsOnlyTerminationAndStartsNewSentence() {
        f.type("今天")
        f.session.committed(++f.id, "。", CommitOrigin.PUNCTUATION)
        assertEquals(Boundary.SENTENCE_START, f.session.context.boundary)
        f.type("下午")
        f.nextDay()
        val key = f.after("今天").key(Kind.BIGRAM)
        assertEquals(1.0, f.data.buckets.getValue(key).getValue("").mass, 0.0)
        assertFalse(f.data.buckets.getValue(key).containsKey("下午"))
        assertEquals(2, f.events.count { it.key.kind == Kind.STARTER })
        assertTrue(f.events.none { it.word == "。" })
    }

    @Test fun automaticWordAndPunctuationAreOneUndoableObservation() {
        f.type("今天")
        f.session.committed(++f.id, "下午。", CommitOrigin.RIME_AUTO_COMMIT)
        assertEquals(Boundary.SENTENCE_START, f.session.context.boundary)
        f.type("新的")
        f.nextDay()
        val transitions = f.events.filter { it.key.kind == Kind.BIGRAM }
        assertEquals(listOf("下午", ""), transitions.map { it.word })
        assertTrue(f.events.none { it.word.contains("。") })
    }

    @Test fun invalidTokensCutTheChainAndDoNotTriggerStarters() {
        for (separator in listOf("，", "、", " ", "123", "１２", "😊", "http://test", "这个短语有很多个字")) {
            val run = HabitFixture()
            run.type("我", separator, "觉得")
            run.nextDay()
            assertTrue(separator, run.events.all { it.key.kind == Kind.WORD })
        }
        assertTrue(".".isSentenceEnd(true))
        assertFalse(".".isSentenceEnd(false))
        assertTrue("\n".isSentenceEnd(false))
        assertTrue("𠀀字".isHabitWord())
        assertEquals(2, "𠀀字".charsCount())
    }

    @Test fun correctionResetAndPasteDropGraceButNormalCompletionLearns() {
        f.type("误词")
        f.now += 100
        f.session.reset(f.empty)
        f.type("错字")
        f.session.committed(++f.id, "粘贴", CommitOrigin.PASTE)
        f.type("保留")
        f.session.complete(f.empty)
        assertEquals(listOf("保留"), f.events.filter { it.key.kind == Kind.WORD }.map { it.word })
    }

    @Test fun slowOrUnreadableDeleteDiscardsUnconfirmedSample() {
        f.type("误词")
        f.now += 100
        f.session.discardPending()
        f.now += 2000
        f.session.confirm(true)
        assertTrue(f.events.isEmpty())
        f.type("错字")
        f.now += 2100
        f.session.deleted("字", f.now - 2000)
        assertTrue(f.events.isEmpty())
    }

    @Test fun manualGraceAndImmediateCorrection() {
        f.type("错字")
        f.now += 1499
        f.session.confirm()
        assertTrue(f.events.isEmpty())
        f.session.deleted("字")
        f.now += 10
        f.session.confirm()
        assertTrue(f.events.isEmpty())
        f.type("正确")
        f.now += 1500
        f.session.confirm()
        assertEquals("正确", f.events.single().word)
        f.type("继续", "输入")
        assertTrue(f.events.any { it.word == "继续" })
        f.session.reset(f.empty)
        assertFalse(f.events.any { it.word == "输入" })
    }

    @Test fun recoveredPrefixCanRankButNeverEnterTraining() {
        f.session.reset(f.after("恢复").copy(trusted = false))
        f.type("新的")
        assertEquals("恢复", f.session.context.prev2)
        f.type("输入", "完成")
        f.nextDay()
        assertTrue(f.events.none { it.key.prev2 == "恢复" || it.key.prev1 == "恢复" })
        assertEquals(1, f.events.count { it.key.kind == Kind.TRIGRAM })
    }

    @Test fun picksNeverReinforceAndRestoredContextIsUntrusted() {
        repeat(100) { f.session.committed(++f.id, "可以", CommitOrigin.ASSOCIATION_PICK) }
        f.session.confirm(true)
        assertTrue(f.events.isEmpty())
        f.type("继续")
        assertEquals(0, f.session.context.predictionDepth)
        f.session.reset(f.after("恢复").copy(trusted = false))
        f.type("输入")
        f.nextDay()
        assertTrue(f.events.all { it.key.kind == Kind.WORD })
    }
}
