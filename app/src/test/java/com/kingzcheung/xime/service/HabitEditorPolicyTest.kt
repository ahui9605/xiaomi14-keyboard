package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.association.AssociationOrigin
import com.kingzcheung.xime.settings.PrivacyInput
import org.junit.Assert.*
import org.junit.Test

class HabitEditorPolicyTest {
    private fun allowed(
        type: Int = InputType.TYPE_CLASS_TEXT, options: Int = 0, privacy: Boolean = false,
        feature: Boolean = true, host: Boolean = true, pkg: String? = "chat",
    ) = HabitEditorPolicy.allowed(pkg, type, options, privacy, feature, false, false, host)

    @Test fun failClosedForSensitiveAndNonTextEditors() {
        assertTrue(allowed())
        assertFalse(allowed(pkg = null))
        assertFalse(allowed(pkg = " "))
        assertFalse(allowed(privacy = true))
        assertFalse(allowed(feature = false))
        assertFalse(allowed(host = false))
        assertFalse(allowed(options = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        for (type in listOf(InputType.TYPE_NULL, InputType.TYPE_CLASS_NUMBER,
            InputType.TYPE_CLASS_PHONE, InputType.TYPE_CLASS_DATETIME)) assertFalse(allowed(type))
        for (variation in listOf(InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)) assertFalse(allowed(InputType.TYPE_CLASS_TEXT or variation))
    }

    @Test fun explicitT9LearningSharesThePrivacyGate() {
        assertTrue(PrivacyInput.permitsLearning(false, false, false, 0))
        assertFalse(PrivacyInput.permitsLearning(false, false, false, 0, InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        assertFalse(PrivacyInput.permitsLearning(false, false, false, null))
        assertFalse(PrivacyInput.permitsLearning(true, false, false, 0))
        assertFalse(PrivacyInput.permitsLearning(false, true, false, 0))
        assertFalse(PrivacyInput.permitsLearning(false, false, true, 0))
        assertFalse(PrivacyInput.permitsLearning(false, false, false, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
    }

    @Test fun idleChineseIsTheOnlyDisplaySlot() {
        val idle = CandidateState()
        assertTrue(HabitEditorPolicy.display(idle, true, false, false))
        assertFalse(HabitEditorPolicy.display(idle, false, false, false))
        assertFalse(HabitEditorPolicy.display(idle, true, true, false))
        assertFalse(HabitEditorPolicy.display(idle, true, false, true))
        for (busy in listOf(
            idle.copy(isShowingRecentClipboard = true), idle.copy(inputText = "wo"),
            idle.copy(preeditText = "wo"), idle.copy(isComposing = true), idle.copy(isGlideDecoding = true),
            idle.copy(pendingEnglishText = "word"), idle.copy(candidates = listOf("我")),
        )) assertFalse(HabitEditorPolicy.display(busy, true, false, false))
    }

    @Test fun coldStarterRequiresLoadedEvidenceAndFreeEmptyEditor() {
        val f = com.kingzcheung.xime.association.HabitFixture()
        fun retry(loaded: Boolean = true, dismissed: Boolean = false, start: Int = 0, state: CandidateState = CandidateState()) =
            HabitEditorPolicy.retryStarter(true, dismissed, loaded, start, 0, state, f.empty, f.data)
        assertFalse(retry())
        f.train(3, "你好")
        assertFalse(retry(loaded = false))
        assertTrue(retry())
        assertFalse(retry(dismissed = true))
        assertFalse(retry(start = 1))
        assertFalse(retry(state = CandidateState(isShowingRecentClipboard = true)))
        assertFalse(retry(state = CandidateState(candidates = listOf("词"))))
        assertFalse(retry(state = CandidateState(associationCandidates = listOf("已有"))))
    }

    @Test fun tappingAndSpaceReturnOnlyTheChosenWordAndEnforceBatch() {
        val state = CandidateState(
            associationOrigin = AssociationOrigin.PERSONAL_BIGRAM,
            associationCandidates = listOf("可以", "不错"), associationBatchId = 8,
        )
        assertEquals("可以", HabitEditorPolicy.choice(state, 8, 0, false, false))
        assertEquals("不错", HabitEditorPolicy.choice(state, 8, 1, false, false))
        assertEquals("可以", HabitEditorPolicy.choice(state, 8, 0, true, true))
        assertNull(HabitEditorPolicy.choice(state, 8, 0, true, false))
        assertNull(HabitEditorPolicy.choice(state, 7, 0, false, true))
        val starter = state.copy(associationOrigin = AssociationOrigin.PERSONAL_STARTER)
        assertNull(HabitEditorPolicy.choice(starter, 8, 0, true, true))
        assertFalse(HabitEditorPolicy.continueAfterPick(true, false, 1))
        assertFalse(HabitEditorPolicy.continueAfterPick(false, true, 1))
        assertTrue(HabitEditorPolicy.continueAfterPick(false, false, 1))
        assertFalse(HabitEditorPolicy.continueAfterPick(false, false, 2))
    }
}
