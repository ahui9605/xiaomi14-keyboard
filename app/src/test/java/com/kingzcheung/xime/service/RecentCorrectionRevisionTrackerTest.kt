package com.kingzcheung.xime.service

import android.view.inputmethod.InputConnection
import com.kingzcheung.xime.correction.PersonalCorrectionMemory
import com.kingzcheung.xime.rime.RimeCandidate
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class RecentCorrectionRevisionTrackerTest {
    private val ic = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(InputConnection::class.java)
    ) { _, _, _ -> null } as InputConnection
    private val editor = EditorTarget(1, ic, "chat", true)
    private var time = 0L
    private val memory = PersonalCorrectionMemory { time }
    private val tracker = RecentCorrectionRevisionTracker(memory) { time }
    private val wrong = CorrectionPick("mihao", "密好", "")
    private val right = CorrectionPick("nihao", "你好", "ni hao")
    private val accepted = CorrectionPick("mihao", "你好", CORRECTION_COMMENT)

    @Test fun plausiblePairsRequireSimilarSpelling() {
        for ((a, b) in listOf("mi" to "ni", "mo" to "ni", "nihao" to "nihso", "wmen" to "women",
            "mnhao" to "nihao", "cjidao" to "zhidao", "ynmen" to "tamen", "mnzhidao" to "nizhidao",
            "nhiao" to "nihao", "shjenme" to "shenme", "wobiwingchu" to "wobuqingchu")) {
            assertTrue(a, isPlausibleTypoPair(a, b))
            assertTrue(b, isPlausibleTypoPair(b, a))
        }
        for ((a, b) in listOf("wo" to "ni", "jintian" to "mingtian", "nihao" to "zaijian",
            "x" to "xi", "nihao" to "nihao", "Mi" to "ni", "a".repeat(25) to "a".repeat(24))) {
            assertFalse(a, isPlausibleTypoPair(a, b))
        }
    }

    @Test fun fullDeletionThenRetypeTwicePromotes() {
        val revisions = mutableListOf<Pair<CorrectionPick, CorrectionPick>>()
        repeat(2) {
            tracker.committed(editor, true, wrong, 8)
            tracker.deleted(editor, true, "好", time + 100, 10)
            tracker.deleted(editor, true, "密", time + 200, 9)
            time += 1500
            tracker.committed(editor, true, right, 8) { before, after -> revisions += before to after }
        }
        assertEquals(listOf(wrong to right, wrong to right), revisions)
        assertEquals("你好", memory.lookupPrimary("mihao"))
    }

    @Test fun revisionsPromoteAnUnlistedWordAndRejectingItRestoresTheOriginal() {
        val engine = listOf(RimeCandidate(wrong.text, "mi hao"), RimeCandidate("密", "mi"))
        fun display() = promoteCorrectionCandidates(
            engine, emptyList(), enabled = true, memoryPrimary = memory.lookupPrimary(wrong.code)
        )
        repeat(2) {
            tracker.committed(editor, true, wrong, 0)
            time += 100
            tracker.deleted(editor, true, wrong.text, time, 2)
            time += 900
            tracker.committed(editor, true, right, 0)
        }
        val result = display()
        assertEquals(listOf("你好", "密好", "密"), result.candidates.map { it.text })
        assertEquals(CandidateAction.correction("你好"), result.actions.first())
        assertEquals(CandidateAction.engine(0), result.actions[1])
        val state = CandidateState(
            inputText = wrong.code, isComposing = true,
            candidates = result.candidates.map { it.text },
            candidateComments = result.candidates.map { it.comment },
        )
        tracker.committed(editor, true, state.correctionPick(1), 2)
        assertEquals(engine, display().candidates)
        assertTrue(memory.coolingDown(wrong.code, right.text))
    }

    @Test fun partialDeletionOverDeleteCursorChangeAndTimeoutAreIgnored() {
        for ((removed, caret) in listOf("好" to 10, "多密好" to 10, "密好" to 11, "别的" to 10)) {
            tracker.committed(editor, true, wrong, 8)
            tracker.deleted(editor, true, removed, time, caret)
            tracker.committed(editor, true, right, 8)
        }
        tracker.committed(editor, true, wrong, 8)
        time += 6001
        tracker.deleted(editor, true, "密好", time, 10)
        tracker.committed(editor, true, right, 8)
        assertEquals(0, memory.size())
    }

    @Test fun confirmationWaitsTwoSecondsOrUntilNextCommit() {
        tracker.committed(editor, true, accepted, 0)
        time = 1999
        tracker.confirm(editor, true)
        assertEquals(0, memory.size())
        time++
        tracker.confirm(editor, true)
        assertEquals(1, memory.size())
        tracker.committed(editor, true, accepted, 2)
        tracker.committed(editor, true, right, 4)
        assertEquals("你好", memory.lookupPrimary("mihao"))
    }

    @Test fun backspacingAcceptedPrimaryCancelsPositiveAndCools() {
        repeat(2) { memory.recordRevision("mihao", "你好") }
        tracker.committed(editor, true, accepted.copy(comment = CORRECTION_MEMORY_COMMENT), 0)
        time = 1500
        tracker.deleted(editor, true, "好", time, 2)
        time = 3000
        tracker.confirm(editor, true)
        assertTrue(memory.coolingDown("mihao", "你好"))
        assertNull(memory.lookupPrimary("mihao"))
        memory.recordRejected("mihao", "你好")
        assertEquals(0, memory.size())
    }

    @Test fun originalAtIndexOneRejectsOnlyTheRememberedWordInEitherView() {
        val state = CandidateState(
            isComposing = true, inputText = "mihao",
            candidates = listOf("你好", "密好"),
            candidateComments = listOf(CORRECTION_MEMORY_COMMENT, ""),
            expandedCandidates = listOf(RimeCandidate("美好", CORRECTION_MEMORY_COMMENT), RimeCandidate("密好", ""))
        )
        assertEquals("美好", state.correctionPick(1, expanded = true)?.declined)
        assertNull(state.correctionPick(0)?.declined)
        repeat(2) { memory.recordRevision("mihao", "你好") }
        tracker.committed(editor, true, state.correctionPick(1), 0)
        assertTrue(memory.coolingDown("mihao", "你好"))
        assertNull(memory.lookupPrimary("mihao"))
    }

    @Test fun laterOriginalsCoolMemoryButOtherCorrectionsDoNot() {
        val items = listOf(
            RimeCandidate("我们", CORRECTION_MEMORY_COMMENT), RimeCandidate("文", ""),
            RimeCandidate("问", ""), RimeCandidate("稳", ""), RimeCandidate("我门", CORRECTION_COMMENT)
        )
        val state = CandidateState(
            isComposing = true, inputText = "wmen", candidates = items.map { it.text },
            candidateComments = items.map { it.comment }, expandedCandidates = items,
        )
        for (expanded in listOf(false, true)) {
            assertNull(state.correctionPick(4, expanded)?.declined)
            for (index in 2..3) {
                memory.clear()
                repeat(2) { memory.recordRevision("wmen", "我们") }
                tracker.committed(editor, true, state.correctionPick(index, expanded), 0)
                assertTrue(memory.coolingDown("wmen", "我们"))
                assertNull(memory.lookupPrimary("wmen"))
            }
        }
    }

    @Test fun backspacingThroughTheWholeWordRejectsEvenWhenTheBatchEndsAfterTheGracePeriod() {
        tracker.committed(editor, true, accepted.copy(comment = CORRECTION_PRIMARY_COMMENT), 1)
        time = 3100
        tracker.deleted(editor, true, "啊你好", 1900, 3)
        tracker.confirm(editor, true)
        assertTrue(memory.coolingDown("mihao", "你好"))
    }

    @Test fun clearedMemoryCannotBeRecreatedBySelectingAnOldOriginal() {
        repeat(2) { memory.recordRevision("mihao", "你好") }
        memory.clear()
        tracker.committed(editor, true, wrong.copy(declined = "你好"), 0)
        assertEquals(0, memory.size())
    }

    @Test fun revisionCannotCrossEditorPrivacyPasteCaretOrSessionBoundaries() {
        val next = EditorTarget(2, ic, "chat", true)
        val restricted = EditorTarget(1, ic, "chat", false)
        for (mode in 0..6) {
            tracker.reset()
            val start = if (mode == 6) -1 else 8
            tracker.committed(if (mode == 1) restricted else editor, true, wrong, start)
            tracker.deleted(editor, mode != 2, wrong.text, time, start + 2)
            if (mode == 3) tracker.reset()
            if (mode == 4) time += 6001
            tracker.committed(if (mode == 0) next else editor, true, right, if (mode == 5) 3 else start)
            assertEquals("mode=$mode", 0, memory.size())
        }
    }

    @Test fun onlyPlainPinyinCompositionsCanProducePicks() {
        val plain = CandidateState(isComposing = true, candidates = listOf("你好"), inputText = "nihao")
        assertEquals("你好", plain.correctionPick(0)?.text)
        assertNull(plain.copy(isComposing = false).correctionPick(0))
        assertNull(plain.copy(preeditText = "你hao").correctionPick(0))
        assertNull(plain.copy(isShowingRecentClipboard = true).correctionPick(0))
        assertNull(plain.correctionPick(1))
    }

    @Test fun privacySessionChangePasteAndClearInvalidatePendingFeedback() {
        tracker.committed(editor, false, accepted, 0)
        tracker.committed(editor, true, accepted, 0)
        time += 2100
        tracker.confirm(editor, false)
        tracker.committed(editor, true, accepted, 0)
        tracker.confirm(EditorTarget(2, ic, "chat", true), true, nextCommit = true)
        tracker.committed(editor, true, accepted, 0)
        tracker.reset()
        tracker.committed(editor, true, accepted, 0)
        memory.clear()
        time += 2100
        tracker.confirm(editor, true)
        assertEquals(0, memory.size())
    }
}
