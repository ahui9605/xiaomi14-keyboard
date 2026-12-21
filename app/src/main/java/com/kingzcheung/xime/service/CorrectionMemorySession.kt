package com.kingzcheung.xime.service

import android.os.SystemClock
import com.kingzcheung.xime.correction.CorrectionNative
import com.kingzcheung.xime.correction.CorrectionPriors
import com.kingzcheung.xime.correction.KeyTapLogger
import com.kingzcheung.xime.correction.PersonalCorrectionMemory
import com.kingzcheung.xime.rime.RimeCandidate
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class CorrectionMemorySession(private val service: XimeInputMethodService) {
    private val memory = PersonalCorrectionMemory.shared(service.noBackupFilesDir)
    private val tracker = RecentCorrectionRevisionTracker(memory, SystemClock::elapsedRealtime)
    private var expiry: Job? = null

    private fun allowed(target: EditorTarget): Boolean {
        val ui = service.uiState.value
        val info = service.currentInputEditorInfo ?: return false
        return CorrectionPriors.enabled && !KeyTapLogger.sensitiveInput && !ui.isAsciiMode &&
            service.isChineseMode && service.canLearn(target) &&
            HabitEditorPolicy.allowed(
                info.packageName, info.inputType, info.imeOptions, ui.privacyInputEnabled,
                true, service.isSecretEditor(), service.isEditorRestricted(), service.isHostEditorTarget()
            ) && CorrectionPriors.isCorrectionSchema(ui.currentSchemaId)
    }

    fun display(
        candidates: List<RimeCandidate>, actions: List<CandidateAction>, code: String, plain: Boolean,
        extras: List<String> = if (plain) CorrectionPriors.tier2Alternatives(code) else emptyList(),
    ): CandidateTransformResult {
        val schema = service.uiState.value.currentSchemaId
        val active = plain && CorrectionPriors.matchesInput(schema, code)
        val primary = candidates.firstOrNull { it.comment == CORRECTION_PRIMARY_COMMENT }
        val learned = if (active) memory.lookupPrimary(code) else null
        val cooled = active && primary != null && memory.coolingDown(code, primary.text)
        if ((learned == null && !cooled) || !allowed(service.captureEditor())) {
            return promoteCorrectionCandidates(candidates, actions, CorrectionPriors.enabled, extras)
        }
        val remembered = eligibleCorrectionMemory(learned, schema, code, candidates, CorrectionNative::allowsMemory)
        return promoteCorrectionCandidates(
            candidates, actions, CorrectionPriors.enabled, extras, remembered, demotePrimary = cooled
        )
    }

    fun canCommit(target: EditorTarget, pick: CorrectionPick): Boolean =
        CorrectionPriors.matchesInput(service.uiState.value.currentSchemaId, pick.code) &&
            (pick.comment != CORRECTION_MEMORY_COMMENT ||
                (allowed(target) && memory.lookupPrimary(pick.code) == pick.text))

    fun committed(target: EditorTarget, pick: CorrectionPick?, start: Int) {
        if (pick == null && !tracker.active) return
        expiry?.cancel()
        if (!allowed(target)) return reset()
        tracker.committed(target, true, pick, start) { wrong, right ->
            service.typingAnalytics.zhRevision(target, wrong, right)
        }
        if (pick != null && tracker.active) {
            expiry = service.serviceScope.launch {
                if (pick.comment.isCorrectionComment()) {
                    delay(RecentCorrectionRevisionTracker.GRACE_MS)
                    if (!service.deletingText) tracker.confirm(target, allowed(target))
                } else {
                    delay(RecentCorrectionRevisionTracker.REVISION_MS)
                    tracker.reset()
                }
            }
        }
    }

    fun deleted(removed: String, time: Long, before: Int?) {
        if (!tracker.active) return
        val target = service.captureEditor()
        val allowed = allowed(target)
        tracker.deleted(target, allowed, removed, time, before)
        tracker.confirm(target, allowed)
    }

    fun flush() = memory.flush()

    fun reset() {
        expiry?.cancel()
        expiry = null
        tracker.reset()
    }
}

// 雾凇使用本轮原码证据，其他方案只提升该方案自己召回的备选。
internal inline fun eligibleCorrectionMemory(
    learned: String?, schema: String, code: String, candidates: List<RimeCandidate>,
    allowsMemory: (String) -> Boolean,
): String? = learned?.takeIf { text ->
    if (schema == "rime_ice") allowsMemory(code)
    else candidates.any { it.text == text && it.comment.isCorrectionComment() }
}
