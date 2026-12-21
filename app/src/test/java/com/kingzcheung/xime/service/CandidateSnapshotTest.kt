package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CandidateSnapshotTest {
    private val shown = CandidateState(inputText = "ni", candidates = listOf("A", "B"))
    private val expanded = shown.copy(
        expandedCandidates = listOf(RimeCandidate("B", "")),
        expandedActions = listOf(CandidateAction.engine(2)),
    )

    private fun CandidateSnapshot.resolve(
        current: CandidateState = state,
        input: String = "ni",
        page: List<String> = shown.candidates,
        global: List<String> = listOf("A", "C", "B"),
        delete: Boolean = false,
        confirmed: String? = null,
    ) = verifiedIndex(current, input, { page }, global::getOrNull, delete, confirmed)

    @Test fun confirmationRejectsReorderReplacementAndChangedInput() {
        val pending = CandidateSnapshot(shown, 1)
        assertNull(pending.resolve(shown.copy(candidates = listOf("B", "A")), delete = true, confirmed = "B"))
        assertNull(pending.resolve(shown.copy(candidates = listOf("A", "C")), delete = true, confirmed = "B"))
        assertNull(pending.resolve(shown.copy(inputText = "nin"), delete = true, confirmed = "B"))
        assertNull(pending.resolve(delete = true, confirmed = "C"))
        assertNull(pending.resolve(input = "nin", delete = true))
    }

    @Test fun deletionNeverUsesUnverifiedFallback() {
        val pending = CandidateSnapshot(shown, 1)
        assertNull(pending.resolve(page = listOf("A", "C"), delete = true))
        assertNull(pending.resolve(page = emptyList(), delete = true))
        assertEquals(0, pending.resolve(page = listOf("B", "C"), delete = true))
    }

    @Test fun clickRejectsReorderedEngineEvenWhenWordStillExists() {
        val click = CandidateSnapshot(shown, 0)
        assertNull(click.resolve(page = listOf("B", "A")))
        assertNull(click.resolve(input = "nin"))
        assertNull(click.resolve(shown.copy(candidates = listOf("C", "B"))))
        assertNull(click.resolve(shown.copy(candidateActions = listOf(CandidateAction.plugin("A")))))
        assertEquals(0, click.resolve())
    }

    @Test fun mappedEngineIndexMustStillContainDisplayedWord() {
        val click = CandidateSnapshot(shown.copy(candidateActions = listOf(CandidateAction.engine(1))), 0)
        assertNull(click.resolve())
        assertNull(click.resolve(delete = true))
        assertEquals(1, click.resolve(page = listOf("B", "A")))
    }

    @Test fun globalClickAndDeleteVerifyGlobalMappingAndDisplay() {
        val pending = CandidateSnapshot(expanded, 0, expanded = true)
        for (delete in listOf(false, true)) {
            assertNull(pending.resolve(global = listOf("B", "C", "A"), delete = delete))
            assertNull(pending.resolve(global = emptyList(), delete = delete))
            assertNull(pending.resolve(expanded.copy(expandedActions = emptyList()), delete = delete))
            assertNull(pending.resolve(expanded.copy(expandedCandidates = emptyList()), delete = delete))
            assertNull(pending.resolve(input = "nin", delete = delete))
            assertEquals(2, pending.resolve(delete = delete))
        }
    }

    @Test fun externalCandidatesCannotDeleteOrCommitAfterActionChange() {
        val state = shown.copy(candidateActions = listOf(CandidateAction.correction("A")))
        val click = CandidateSnapshot(state, 0)
        assertNull(click.resolve(delete = true))
        assertNull(click.resolve(shown))
        assertNull(click.resolve(input = "nin"))
        assertEquals(-1, click.resolve())
    }

    @Test fun t9ChecksRawCodeAndResolvesFilteredPage() {
        val click = CandidateSnapshot(shown.copy(t9RawInput = "64"), 0)
        assertNull(click.resolve(input = "65"))
        assertEquals(1, click.resolve(input = "64", page = listOf("C", "A")))
    }
}
