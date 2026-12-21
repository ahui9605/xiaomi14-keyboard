package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.resolveRimeCandidateIndex

internal class CandidateSnapshot(
    val state: CandidateState,
    private val index: Int,
    private val expanded: Boolean = false,
) {
    private val rawInput = state.t9RawInput ?: state.inputText
    private val text = if (expanded) state.expandedCandidates.getOrNull(index)?.text else state.candidates.getOrNull(index)
    val action = if (expanded) state.expandedActions.getOrNull(index) else state.candidateActions.getOrNull(index)

    fun matches(current: CandidateState): Boolean {
        if (current.inputText != state.inputText || current.t9RawInput != state.t9RawInput) return false
        return if (expanded) {
            current.expandedCandidates.getOrNull(index) == state.expandedCandidates.getOrNull(index) &&
                current.expandedActions.getOrNull(index) == action
        } else {
            current.candidates.getOrNull(index) == text && current.candidateActions.getOrNull(index) == action &&
                current.candidateComments.getOrNull(index) == state.candidateComments.getOrNull(index)
        }
    }

    /** Negative indices represent direct commits and must never reach Rime. */
    fun verifiedIndex(
        current: CandidateState,
        engineInput: String,
        page: () -> List<String>,
        globalText: (Int) -> String?,
        deleting: Boolean = false,
        expectedText: String? = null,
    ): Int? {
        if (text.isNullOrEmpty() || (expectedText != null && expectedText != text)) return null
        if (engineInput != rawInput || !matches(current)) return null
        if (action != null && action.isPluginCandidate) return action.engineIndex.takeUnless { deleting }
        if (expanded) {
            val global = action?.engineIndex ?: index
            return global.takeIf { globalText(it) == text }
        }
        val candidates = page()
        // T9 actions address the filtered display list, not the raw page.
        val mapped = if (state.t9RawInput != null || (deleting && action == null)) {
            resolveRimeCandidateIndex(index, text, candidates)
        } else {
            action?.engineIndex ?: index
        }
        return mapped.takeIf { candidates.getOrNull(it) == text }
    }
}
