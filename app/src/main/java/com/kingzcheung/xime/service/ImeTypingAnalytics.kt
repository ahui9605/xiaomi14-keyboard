package com.kingzcheung.xime.service

import android.content.res.Configuration
import android.os.SystemClock
import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.analytics.*
import com.kingzcheung.xime.association.CommitOrigin
import com.kingzcheung.xime.correction.english.ResultEn
import com.kingzcheung.xime.service.english.XimeKeyboardGeometry
import com.kingzcheung.xime.settings.SettingsPreferences
import java.util.concurrent.atomic.AtomicInteger

/** 触点随本次同步按键回调传递，双指结算和长按各用自己的 DOWN。 */
internal data class TypingContact(
    val pointer: Int, val time: Long, val x: Float, val y: Float, val rootX: Float, val rootY: Float,
    val width: Float, val height: Float, val source: String = "tap",
) {
    val dx get() = if (width > 0) x / width - 0.5f else 0f
    val dy get() = if (height > 0) y / height - 0.5f else 0f

    companion object {
        private val active = ThreadLocal<TypingContact>()
        fun current(): TypingContact? = active.get()

        fun dispatch(contact: TypingContact?, block: () -> Unit) {
            if (contact == null) return block()
            val previous = active.get()
            active.set(contact)
            try {
                block()
            } finally {
                active.set(previous)
            }
        }
    }
}

internal fun analyticsContext(info: EditorInfo?, privacy: Boolean, secret: Boolean): TypingSessionContext {
    val type = info?.inputType ?: InputType.TYPE_NULL
    val options = info?.imeOptions ?: 0
    val field = when {
        options and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH -> "search"
        type and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_NUMBER -> "number"
        type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0 -> "multiline"
        else -> "plain"
    }
    return TypingSessionContext(
        pkg = info?.packageName.orEmpty(), field = field,
        isSecretEditor = secret || info == null || EditorInfoClassifier.isRestrictedEditor(info) ||
            type and InputType.TYPE_MASK_VARIATION in setOf(InputType.TYPE_TEXT_VARIATION_URI,
                InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS),
        noPersonalizedLearning = options and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0,
        isPasswordOrTerminal = EnglishEditorPolicy.isPasswordOrTerminal(info),
        privacyInputEnabled = privacy,
    )
}

internal class ImeTypingAnalytics(
    private val service: XimeInputMethodService,
    private val recorder: TypingBehaviorRecorder? = TypingBehaviorRecorder.globalOrNull(),
) {
    private class Session(val editor: Long, val start: Long, @Volatile var context: TypingSessionContext) {
        val keys = AtomicInteger()
        val deletes = AtomicInteger()
        val autos = AtomicInteger()
        val undos = AtomicInteger()
        val picks = AtomicInteger()
        val first = AtomicInteger()
        val paged = AtomicInteger()
        val indices = AtomicInteger()
        var lastDown = 0L

        fun summary() = TypingEventPayload.SessionEnd(
            SystemClock.uptimeMillis() - start, keys.get(), deletes.get(),
            deletes.get().toDouble() / keys.get().coerceAtLeast(1), autos.get(), undos.get(),
            indices.get().toDouble() / picks.get().coerceAtLeast(1), picks.get(), first.get(), paged.get(),
        )
    }

    @Volatile private var session: Session? = null
    private var lastLayout = 0L

    fun start(info: EditorInfo?) {
        val r = recorder ?: return
        if (!SettingsPreferences.typingAnalyticsEnabled(service)) return
        val c = analyticsContext(info, SettingsPreferences.isPrivacyInputEnabled(service), service.isSecretEditor())
        val sid = r.startSession(c.pkg, c.field, isSecretEditor = c.isSecretEditor,
            noPersonalizedLearning = c.noPersonalizedLearning, isPasswordOrTerminal = c.isPasswordOrTerminal,
            privacyInputEnabled = c.privacyInputEnabled)
        if (r.isCurrentContextBlocked()) return
        session = Session(service.editorUndoSession, SystemClock.uptimeMillis(), c.copy(sid = sid))
        update()
    }

    fun update(orientation: Int? = null) {
        val s = session ?: return
        val r = recorder ?: return
        val state = service.uiState.value
        val g = XimeKeyboardGeometry.snapshot()
        val config = service.resources.configuration
        val context = s.context.copy(
            mode = if (state.isAsciiMode) "en" else "zh", schema = state.currentSchemaId,
            orient = if ((orientation ?: config.orientation) == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait",
            layoutId = g?.id?.toString().orEmpty(),
        )
        s.context = context
        r.updateContext(context)
        if (g == null || lastLayout == g.id || !r.isEnabled() || !service.isHostEditorTarget()) return
        if (r.record(TypingEventPayload.Layout(context.layoutId, context.orient, g.width, g.height,
                g.pitchX.toFloat(), g.pitchY.toFloat(), config.densityDpi, g.keys.map {
                    KeyGeometry(it.codePoint.toChar().toString(), it.left.toFloat(), it.top.toFloat(),
                        it.right.toFloat(), it.bottom.toFloat(), it.hitLeft.toFloat(), it.hitTop.toFloat(),
                        it.hitRight.toFloat(), it.hitBottom.toFloat(), it.row)
                }))) lastLayout = g.id
    }

    fun end() {
        val s = session
        session = null
        val r = recorder ?: return
        if (s != null && r.isEnabled()) {
            r.record(s.summary())
            r.flushAsync()
        }
        r.updateContext(TypingSessionContext(isSecretEditor = true))
    }

    private inline fun emit(target: EditorTarget, payload: () -> TypingEventPayload) {
        val s = session ?: return
        val r = recorder ?: return
        if (!r.isEnabled() || r.isCurrentContextBlocked() || s.editor != target.session ||
            target.kind != EditorKind.HOST || !service.isCurrent(target) || service.isSecretEditor() ||
            service.uiState.value.privacyInputEnabled || SettingsPreferences.isPrivacyInputEnabled(service)
        ) return
        val c = s.context
        val event = payload()
        if (s !== session || !r.record(event, c.isSecretEditor, c.noPersonalizedLearning,
                c.isPasswordOrTerminal, c.privacyInputEnabled, c)) return
        when (event) {
            is TypingEventPayload.Key -> s.keys.incrementAndGet()
            is TypingEventPayload.Delete -> s.deletes.addAndGet(event.delCount)
            is TypingEventPayload.EnEvent -> if (event.outcome == "WRITTEN") {
                if (event.action == "auto_commit") s.autos.incrementAndGet()
                if (event.action == "undo_autocorrect") s.undos.incrementAndGet()
            }
            is TypingEventPayload.ZhPick -> {
                s.picks.incrementAndGet()
                s.indices.addAndGet(event.pickedIdx)
                if (event.pickedIdx == 0) s.first.incrementAndGet()
                if (event.hasPrevPage) s.paged.incrementAndGet()
            }
            else -> Unit
        }
    }

    fun key(target: EditorTarget, key: String, shift: Boolean, auto: Boolean, source: String) {
        val s = session ?: return
        val ui = service.uiState.value
        if (s.context.schema != ui.currentSchemaId || (s.context.mode == "en") != ui.isAsciiMode ||
            lastLayout != (XimeKeyboardGeometry.snapshot()?.id ?: 0L)) update()
        emit(target) {
            val touch = TypingContact.current()
            val time = touch?.time ?: SystemClock.uptimeMillis()
            val gap = if (s.lastDown > 0) (time - s.lastDown).coerceAtLeast(0) else 0L
            s.lastDown = time
            val pending = service.candidateState.value
            TypingEventPayload.Key(key, shift, if (auto) "auto" else if (shift) "manual" else "none",
                touch?.pointer ?: 0, touch?.x ?: 0f, touch?.y ?: 0f, touch?.rootX ?: 0f, touch?.rootY ?: 0f,
                touch?.dx ?: 0f, touch?.dy ?: 0f, gap, pending.inputText.ifEmpty { pending.pendingEnglishText }.length,
                touch?.source?.takeUnless { it == "tap" } ?: source)
        }
    }

    fun delete(target: EditorTarget, longPress: Boolean, reason: String = "edit", count: Int = 1) = emit(target) {
        val state = service.candidateState.value
        val before = state.inputText.ifEmpty { state.pendingEnglishText }
        TypingEventPayload.Delete(longPress, count, before.length, before.takeLast(count.coerceIn(0, 200)), reason)
    }

    fun zhPick(target: EditorTarget, state: CandidateState, index: Int, source: String) {
        if (session == null || state.isShowingRecentClipboard || state.inputText.isEmpty()) return
        val expanded = source == "expanded_page"
        fun text(i: Int) = if (expanded) state.expandedCandidates.getOrNull(i)?.text else state.candidates.getOrNull(i)
        fun comment(i: Int) = (if (expanded) state.expandedCandidates.getOrNull(i)?.comment
            else state.candidateComments.getOrNull(i)).orEmpty()
        val picked = text(index) ?: return
        val label = comment(index)
        emit(target) {
            TypingEventPayload.ZhPick(state.t9RawInput ?: state.inputText, state.preeditText, index, picked,
                label.isCorrectionComment(), (0..5).mapNotNull { i ->
                    text(i)?.let { ZhCandidateSnapshot(it, comment(i).isCorrectionComment(), comment(i)) }
                }, source, state.hasPrevPage, comment = label)
        }
        if (label.isCorrectionComment() || comment(0).isCorrectionComment()) emit(target) {
            val action = when {
                !label.isCorrectionComment() -> "rejected_keep_raw"
                label == CORRECTION_COMMENT -> "accepted_secondary"
                else -> "accepted_primary"
            }
            TypingEventPayload.ZhCorrect(action, state.inputText, picked, if (index > 0) text(0).orEmpty() else "")
        }
    }

    fun zhRevision(target: EditorTarget, wrong: CorrectionPick, right: CorrectionPick) = emit(target) {
        TypingEventPayload.ZhCorrect("revision_retype", wrong.code, right.text, wrong.text)
    }

    fun english(editor: EditorTarget, action: String, raw: String, target: String, sep: String,
        started: Long, outcome: String, result: ResultEn? = null, rule: String = action,
    ) = emit(editor) {
        val top = result?.let { it.corrections + it.completions }.orEmpty().take(5).map {
            EnCandidateSnapshot(it.text, it.score?.toDouble() ?: 0.0, it.kind.name)
        }
        TypingEventPayload.EnEvent(action, raw, target, sep, result?.selectedRule?.name ?: rule, top,
            (System.nanoTime() - started).coerceAtLeast(0) / 1_000_000, outcome)
    }

    fun commit(editor: EditorTarget, text: String, origin: CommitOrigin) {
        if (session == null) return
        val name = when (origin) {
            CommitOrigin.RIME_SELECTED, CommitOrigin.RIME_AUTO_COMMIT, CommitOrigin.T9_SELECTED -> "zh_cand"
            CommitOrigin.PUNCTUATION -> "punct"
            CommitOrigin.PASTE -> "clipboard_text"
            CommitOrigin.ASSOCIATION_PICK -> "habit_pred"
            CommitOrigin.UNKNOWN -> if (service.uiState.value.isAsciiMode) "en_word" else "literal"
            else -> origin.name.lowercase()
        }
        commit(editor, text, name)
    }

    fun commit(editor: EditorTarget, text: String, origin: String, gap: Long? = null, result: String? = null) =
        emit(editor) {
            TypingEventPayload.Commit(origin, TypingAnalyticsJson.truncateText(text, MAX_COMMIT_TEXT_LENGTH),
                text.length, gap, result)
        }
}
