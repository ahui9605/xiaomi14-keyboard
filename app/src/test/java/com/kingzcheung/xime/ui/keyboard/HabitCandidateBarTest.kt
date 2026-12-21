package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.*
import org.junit.Test

class HabitCandidateBarTest {
    private fun state(
        typed: Boolean = false, clipboard: Boolean = false, blocked: Boolean = false,
        loading: Boolean = false, preedit: String = "", calculator: Boolean = false,
    ) = CandidateBarState.from(
        candidates = if (typed || clipboard) listOf("普通候选") else emptyList(),
        candidateComments = emptyList(), inputText = if (typed) "wo" else "",
        preeditText = preedit, isComposing = typed, associationCandidates = listOf("可以", "不行", "第三"),
        isShowingRecentClipboard = clipboard, hasNextPage = true, isCalculatorActive = calculator,
        isLoading = loading, habitBatchId = 9L, habitBlocked = blocked,
    )

    @Test fun personalBatchNeverMixesOrExpands() {
        val row = state() as CandidateBarState.AssociationOnly
        assertEquals(listOf("可以", "不行"), row.candidates)
        assertEquals(9L, row.habitBatchId)
        assertEquals(-1, row.highlightIndex)
        assertFalse(row.hasMore)
        val typed = state(typed = true) as CandidateBarState.ChineseCandidates
        assertTrue(typed.associationCandidates.isEmpty())
        assertTrue(state(clipboard = true) is CandidateBarState.ClipboardDisplay)
        assertSame(CandidateBarState.Idle, state(loading = true))
        assertSame(CandidateBarState.Idle, state(preedit = "ni"))
        assertSame(CandidateBarState.Idle, state(blocked = true))
        assertSame(CandidateBarState.Idle, state(calculator = true))
    }
}
