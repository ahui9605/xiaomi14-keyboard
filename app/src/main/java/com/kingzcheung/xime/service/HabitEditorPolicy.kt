package com.kingzcheung.xime.service

import android.text.InputType
import com.kingzcheung.xime.settings.PrivacyInput
import com.kingzcheung.xime.association.AssociationOrigin
import com.kingzcheung.xime.association.HabitContext
import com.kingzcheung.xime.association.HabitSnapshot
import com.kingzcheung.xime.association.Kind
import com.kingzcheung.xime.association.HabitDefaults

internal object HabitEditorPolicy {
    fun allowed(
        packageName: String?, inputType: Int, imeOptions: Int, privacy: Boolean,
        enabled: Boolean, secret: Boolean, restricted: Boolean, host: Boolean,
    ): Boolean {
        if (packageName.isNullOrBlank() || !host || !enabled) return false
        if (!PrivacyInput.permitsLearning(privacy, secret, restricted, imeOptions, inputType) ||
            inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT
        ) return false
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> false
            else -> true
        }
    }

    fun display(
        state: CandidateState, chinese: Boolean, clipboardPending: Boolean, busy: Boolean,
    ) = chinese && !clipboardPending && !busy && !state.isShowingRecentClipboard &&
        !state.isComposing && state.inputText.isEmpty() && state.preeditText.isEmpty() &&
        state.pendingEnglishText.isEmpty() && state.candidates.isEmpty() && !state.isGlideDecoding &&
        (state.associationCandidates.isEmpty() || state.associationOrigin.personal)

    fun retryStarter(
        visible: Boolean, dismissed: Boolean, loaded: Boolean, start: Int, end: Int,
        state: CandidateState, context: HabitContext, snapshot: HabitSnapshot,
    ) = visible && !dismissed && loaded && start == 0 && end == 0 &&
        state.associationCandidates.isEmpty() && state.candidates.isEmpty() && !state.isShowingRecentClipboard &&
        !snapshot.buckets[context.key(Kind.STARTER)].isNullOrEmpty()

    fun current(
        expected: Long, epoch: Long, snapshot: HabitContext, actual: HabitContext?,
        allowed: Boolean, display: Boolean,
    ) = expected == epoch && snapshot == actual && allowed && display

    fun choice(state: CandidateState, batch: Long, index: Int, space: Boolean, spaceEnabled: Boolean): String? {
        if (!state.associationOrigin.personal || batch == 0L || batch != state.associationBatchId) return null
        if (space && (!spaceEnabled || state.associationOrigin == AssociationOrigin.PERSONAL_STARTER)) return null
        return state.associationCandidates.getOrNull(index)
    }

    fun continueAfterPick(starter: Boolean, single: Boolean, depth: Int) =
        !starter && !single && depth < HabitDefaults.MAX_CHAIN_DEPTH
}
