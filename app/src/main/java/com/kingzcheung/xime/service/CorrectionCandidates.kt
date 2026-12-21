package com.kingzcheung.xime.service

import com.kingzcheung.xime.rime.RimeCandidate

internal const val CORRECTION_COMMENT = "纠错"
internal const val CORRECTION_PRIMARY_COMMENT = "xime:primary"
internal const val CORRECTION_MEMORY_COMMENT = "xime:memory"

internal fun String.isCorrectionComment() =
    this == CORRECTION_COMMENT || this == CORRECTION_PRIMARY_COMMENT || this == CORRECTION_MEMORY_COMMENT

internal fun String.displayComment(showComments: Boolean): String =
    if (showComments && !isCorrectionComment()) this else ""

/** 引擎引用与显示位置一起移动，离线注入的词只提交文本。 */
internal fun promoteCorrectionCandidates(
    candidates: List<RimeCandidate>,
    actions: List<CandidateAction>,
    enabled: Boolean,
    extraAlternatives: List<String> = emptyList(),
    memoryPrimary: String? = null,
    demotePrimary: Boolean = false,
): CandidateTransformResult {
    val hasExtras = enabled && (extraAlternatives.isNotEmpty() || !memoryPrimary.isNullOrEmpty())
    if (!hasExtras && candidates.none { it.comment.isCorrectionComment() }) {
        return CandidateTransformResult(candidates, actions)
    }

    val out = ArrayList<RimeCandidate>(candidates.size + 2)
    val mapped = ArrayList<CandidateAction>(candidates.size + 2)
    fun append(candidate: RimeCandidate, action: CandidateAction) {
        out.add(candidate)
        mapped.add(action)
    }
    fun action(index: Int) = actions.getOrNull(index) ?: CandidateAction.engine(index)
    val original = candidates.firstOrNull { !it.comment.isCorrectionComment() }
    val remembered = memoryPrimary?.takeIf { enabled && it.isNotEmpty() }
    if (remembered != null) {
        if (remembered != original?.text) {
            append(RimeCandidate(remembered, CORRECTION_MEMORY_COMMENT), CandidateAction.correction(remembered))
        }
    } else if (enabled && !demotePrimary) {
        val primary = candidates.indexOfFirst { it.comment == CORRECTION_PRIMARY_COMMENT }
        if (primary >= 0) append(candidates[primary], action(primary))
    }

    // 原码首选始终保留原操作。其他词按首次出现的位置去重，最多补两个纠正建议。
    val seen = hashSetOf(out.firstOrNull()?.text)
    val normal = ArrayList<Int>()
    val secondary = ArrayList<Pair<RimeCandidate, CandidateAction>>(2)
    for ((index, item) in candidates.withIndex()) {
        if (item.comment.isCorrectionComment()) {
            if (enabled && secondary.size < 2 && item.text != original?.text && seen.add(item.text)) {
                secondary.add(RimeCandidate(item.text, CORRECTION_COMMENT) to action(index))
            }
        } else if (!enabled || seen.add(item.text)) {
            normal.add(index)
        }
    }
    if (enabled && normal.isNotEmpty()) {
        for (text in extraAlternatives) {
            if (secondary.size >= 2) break
            if (text.isNotEmpty() && seen.add(text)) {
                secondary.add(RimeCandidate(text, CORRECTION_COMMENT) to CandidateAction.correction(text))
            }
        }
    }
    normal.firstOrNull()?.let { append(candidates[it], action(it)) }
    for ((candidate, pick) in secondary) append(candidate, pick)
    for (i in 1 until normal.size) {
        val index = normal[i]
        append(candidates[index], action(index))
    }
    return CandidateTransformResult(out, mapped)
}

/** 清除先验后再用独立会话核对原码同位候选。 */
internal fun isConfirmedOriginal(
    written: Boolean,
    sensitive: Boolean,
    schema: String,
    text: String,
    engineIndex: Int,
    lookup: (Int) -> Array<RimeCandidate>,
): Boolean {
    if (!written || sensitive || text.isEmpty() || engineIndex < 0) return false
    if (schema != "rime_ice") return true
    val original = lookup(engineIndex + 1).getOrNull(engineIndex) ?: return false
    return original.text == text && !original.comment.isCorrectionComment()
}
