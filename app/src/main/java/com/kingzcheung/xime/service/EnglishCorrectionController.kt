package com.kingzcheung.xime.service

import android.os.Build
import android.os.SystemClock
import com.kingzcheung.xime.correction.english.*
import com.kingzcheung.xime.service.EnglishEditorAdapter.Result
import com.kingzcheung.xime.service.english.HeliEngine
import com.kingzcheung.xime.service.english.XimeKeyboardGeometry
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SettingsPreferences.EnglishOption
import com.kingzcheung.xime.util.FileLogger
import java.util.concurrent.Executors
import kotlinx.coroutines.*

/** 编辑状态只在主线程变更。按键队列可以挂起，但不在主线程等待词典或磁盘。 */
internal class EnglishCorrectionController(private val service: XimeInputMethodService) {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "xime-english").apply { isDaemon = true } }
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "xime-english-read").apply { isDaemon = true } }
    private val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    private val reads = CoroutineScope(SupervisorJob() + reader.asCoroutineDispatcher())
    private val loader = EnglishAssetLoader(service)
    private val rules = EnglishRules(tuning = EnglishTuning.BALANCED)
    private val adapter = EnglishEditorAdapter(service, reads)
    private val clearHook: () -> Unit = { service.mainHandler.post { settingsChanged() } }
    private val memory by lazy {
        PersonalEnglishMemory.shared(service.noBackupFilesDir).also { it.onClear = clearHook }
    }
    private val boundary = EnglishBoundaryState()
    private var engine: HeliEngine? = null
    private var engineGeometryId = 0L
    private var failed = false
    private var word: EnglishWordSession? = null
    private var wordEditor: EditorTarget? = null
    private var serial = 0L
    private var settingsEpoch = 0L
    private var contextEpoch = 0L
    private var probe: RevisionProbe? = null
    private var capsJob: Job? = null
    private var prediction: Job? = null
    private var chain = 0
    private var spaceAnchor: EnglishCaretAnchor? = null
    private val sessionBase = System.nanoTime()
    private data class Suggestion(val result: ResultEn?, val row: EnglishDisplayRow?)
    private data class Flight(val key: QueryKey, val reply: Deferred<Suggestion>)
    private var flight: Flight? = null
    private var published: Suggestion? = null
    private val ui get() = service.candidateState
    private val geometry get() = XimeKeyboardGeometry.snapshot()
    private val prewarmHook: () -> Unit = {
        service.typingAnalytics.update()
        prewarm()
        service.mainHandler.post {
            word?.let {
                val updated = it.withGeometry(geometry?.id ?: 0L)
                if (updated != it) setWord(updated)
            }
        }
    }

    init {
        XimeKeyboardGeometry.onComplete = prewarmHook
    }

    fun prewarm() {
        scope.launch { ensureEngine() }
    }

    private fun enabled(option: EnglishOption) = SettingsPreferences.englishEnabled(service, option)

    private fun capabilities() = EnglishEditorPolicy.classify(
        service.currentInputEditorInfo, SettingsPreferences.isPrivacyInputEnabled(service), service.isInternalEditorFocused(),
    )

    private fun canLearn(editor: EditorTarget) = service.canLearn(editor) && capabilities().personalize &&
        enabled(EnglishOption.PERSONAL) && service.uiState.value.isAsciiMode && service.isHostEditorTarget()

    private fun key(w: EnglishWordSession) = QueryKey(
        w.session, w.wordId, w.revision, w.startUtf16, w.raw, w.geometryId, contextEpoch, settingsEpoch, w.memoryEpoch,
    )

    private fun current(k: QueryKey) = service.editorUndoSession == k.editorUndoSession &&
        service.uiState.value.isAsciiMode && k.contextEpoch == contextEpoch && k.settingsEpoch == settingsEpoch &&
        memory.active(k.memoryEpoch) && (geometry?.id ?: 0L) == k.geometryId

    private fun setWord(next: EnglishWordSession?, query: Boolean = true) {
        word = next
        if (next == null) wordEditor = null
        flight?.reply?.cancel()
        flight = null
        published = null
        ui.value = ui.value.copy(
            pendingEnglishText = next?.raw.orEmpty(), englishRow = null,
            associationCandidates = emptyList(), englishReplaceSupported = false,
        )
        if (next != null && query) requestSuggestions()
    }

    fun reset() {
        service.englishEditVersion++
        contextEpoch++
        capsJob?.cancel()
        prediction?.cancel()
        boundary.clear()
        probe = null
        spaceAnchor = null
        service.lastSpaceCommitAt = 0L
        chain = 0
        if (word != null || ui.value.englishRow != null || ui.value.pendingEnglishText.isNotEmpty()) setWord(null)
    }

    fun settingsChanged() {
        settingsEpoch++
        boundary.clear()
        probe = null
        prediction?.cancel()
        if (word != null || ui.value.englishRow != null) setWord(word?.takeIf { memory.active(it.memoryEpoch) })
        service.lastSpaceCommitAt = 0L
        refreshCaps()
    }

    fun finishSession() {
        reset()
        memory.flush()
    }

    fun refreshCaps() {
        capsJob?.cancel()
        if (!service.uiState.value.isAsciiMode || word != null) return
        val editor = service.captureEditor()
        val type = service.currentInputEditorInfo?.inputType ?: return
        val ic = editor.connection ?: return
        if (!capabilities().capitalize || !enabled(EnglishOption.CAPITALIZE)) {
            service.keyboardViewModel.automaticShift(EnglishCaretAnchor(editor.session, -1), false)
            return
        }
        capsJob = service.serviceScope.launch(Dispatchers.Main) {
            val task = reads.async {
                if (!service.isCurrent(editor) || !service.englishContextAllowed()) return@async null
                val state = adapter.read(ic) ?: return@async null
                val caps = runCatching { ic.getCursorCapsMode(type) }.getOrDefault(0)
                state.caret to (!state.protected && EnglishCapitalization.requested(type, caps, state.before, state.truncated))
            }
            val (pos, shift) = withTimeoutOrNull(60) { task.await() } ?: return@launch
            if (word == null && service.isCurrent(editor) && service.uiState.value.isAsciiMode) {
                service.keyboardViewModel.automaticShift(EnglishCaretAnchor(editor.session, pos), shift,
                    type and android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS != 0)
            }
        }
    }

    private fun requestSuggestions() {
        val w = word ?: return
        val policy = capabilities()
        if (!policy.suggest || w.samples.size !in 1..47) return
        val k = key(w)
        if (!current(k) || flight?.key == k) return
        val editor = service.captureEditor()
        val legacy = policy.legacyOnly || Build.VERSION.SDK_INT < 34
        val q = w.snapshotQuery(
            policy.autocorrect && enabled(EnglishOption.AUTO), enabled(EnglishOption.APOSTROPHE),
            policy.capitalize && enabled(EnglishOption.CAPITALIZE),
        )
        if (!legacy && (q == null || w.startUtf16 < 0)) return
        val deadline = System.nanoTime() + SUGGEST_BUDGET_NANOS
        val layout = geometry
        val learn = !legacy && !w.protectedToken && canLearn(editor)
        val reply = scope.async {
            val active = coroutineContext.job
            val cancelled = { !active.isActive || service.editorUndoSession != w.session || !memory.active(k.memoryEpoch) }
            try {
                if (legacy) {
                    val items = service.predictionManager.getEnglishAssociations(w.raw)
                    return@async Suggestion(null, EnglishDisplayRow.create(k, null, items))
                }
                val native = ensureEngine() ?: return@async Suggestion(null, null)
                if (cancelled() || native.geometryId != w.geometryId) return@async Suggestion(null, null)
                val personal = if (learn) memory.snapshot(k.memoryEpoch, w.raw, w.previousWord) {
                    !cancelled() && canLearn(editor)
                } else null
                val result = rules.suggest(
                    checkNotNull(q), native, deadline, personal ?: EnglishMemorySnapshot(),
                    layout?.let(w::evidence), cancelled,
                )
                if (result.decision == Decision.INCOMPLETE) Suggestion(null, null)
                else Suggestion(result, EnglishDisplayRow.create(k, result))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Suggestion(null, null)
            } catch (_: LinkageError) {
                Suggestion(null, null)
            }
        }
        flight = Flight(k, reply)
        service.serviceScope.launch(Dispatchers.Main) {
            val suggestion = reply.await()
            if (!current(k) || flight?.reply !== reply || !service.isCurrent(editor) || ui.value.pendingEnglishText != w.raw) return@launch
            published = suggestion
            ui.value = ui.value.copy(englishRow = suggestion.row)
        }
    }

    private fun record(event: PendingLearningEvent?, editor: EditorTarget) {
        if (event == null || !canLearn(editor)) return
        memory.record(event) { canLearn(editor) }
    }

    private fun event(
        w: EnglishWordSession, target: String, feedback: Feedback, generation: Long,
    ) = PendingLearningEvent(sessionBase + w.session, w.raw, target, w.previousWord, feedback, generation)

    /** 消费上一笔边界，返回 true 表示本键已随地址恢复一并写入。 */
    suspend fun beforeKey(editor: EditorTarget, text: String): Boolean {
        prediction?.cancel()
        capsJob?.cancel()
        chain = 0
        if (text != " ") service.lastSpaceCommitAt = 0
        if (wordEditor?.let { !service.isCurrent(it) } == true) reset()
        if (ui.value.englishRow != null && word == null) ui.value = ui.value.copy(englishRow = null)
        val join = boundary.join(text, SystemClock.uptimeMillis())
        if (join != null) {
            boundary.clear()
            val (undo, replacement) = join
            fun allowed() = current(undo.key) && undo.editor?.let(service::isCurrent) == true &&
                capabilities().autocorrect && enabled(EnglishOption.AUTO) && enabled(EnglishOption.PUNCTUATION)
            if (allowed()) {
                val started = System.nanoTime()
                val result = adapter.replace(editor, undo.word.startUtf16, undo.expected, replacement, eligible = ::allowed)
                service.typingAnalytics.english(editor, "join_guard_revert", undo.expected, replacement, text, started, result.name)
                if (result == Result.WRITTEN) service.typingAnalytics.commit(editor, replacement, "en_word")
                if (!result.retryKey) return true
            }
        }
        record(boundary.advance(text), editor)
        return false
    }

    suspend fun commitLetter(editor: EditorTarget, text: String, tap: EnglishTapSample?, automatic: Boolean) {
        val policy = capabilities()
        if (!policy.suggest) {
            service.commitEnglishText(text, editor)
            if (word != null) setWord(null)
            return
        }
        val generation = memory.generation
        val start = word
        val epoch = contextEpoch
        val ctx = if (start == null && policy.suggest && !service.isInternalEditorFocused()) {
            adapter.readAsync(editor, 96, System.nanoTime() + 12_000_000L)
        } else null
        if (!service.isCurrent(editor)) return
        if (epoch != contextEpoch) return
        val committed = service.commitEnglishText(text, editor)
        if (!memory.active(generation) || !capabilities().suggest || !text.isEnglishWord() || contextEpoch != epoch ||
            (!committed && !service.isInternalEditorFocused())
        ) {
            setWord(null)
            return
        }
        val base = start ?: EnglishWordSession(
            editor.session, ++serial, ctx?.caret ?: -1, geometry?.id ?: 0L, ctx?.previous, ctx?.sentenceStart == true,
            ctx?.protected != false, service.keyboardViewModel.suppressedLowercase(EnglishCaretAnchor(editor.session, ctx?.caret ?: -1)),
            memoryEpoch = generation, automaticInitial = automatic && ctx?.sentenceStart == true,
        )
        if (start == null) wordEditor = editor
        setWord(base.appendCommitted(text, tap, geometry))
        if (!base.protectedToken && service.currentInputEditorInfo?.inputType?.and(android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS) != 0 &&
            policy.capitalize && enabled(EnglishOption.CAPITALIZE)
        ) service.keyboardViewModel.automaticShift(EnglishCaretAnchor(editor.session, base.startUtf16 + base.raw.length + text.length), true, continuous = true)
    }

    private suspend fun resolve(k: QueryKey, deadline: Long): ResultEn? {
        val request = flight?.takeIf { it.key == k } ?: return null
        published?.let { return it.result }
        val remaining = (deadline - System.nanoTime() - WRITE_RESERVE_NANOS) / 1_000_000L
        if (remaining < 1) return null
        return try {
            withTimeoutOrNull(remaining) { request.reply.await().result }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    suspend fun finishWord(editor: EditorTarget, separator: String, time: Long, inputNanos: Long) {
        val deadline = inputNanos + AUTO_BUDGET_NANOS
        val version = service.englishEditVersion
        val w = word
        val k = w?.let(::key)
        val terminal = englishBoundary(separator)
        val punctuation = enabled(EnglishOption.PUNCTUATION)
        val eligible = terminal == EnglishBoundary.SPACE || terminal == EnglishBoundary.TERMINAL && punctuation
        val result = if (k != null && eligible) resolve(k, deadline) else null
        if (!service.isCurrent(editor) || service.englishEditVersion != version) return
        fun fresh() = w != null && k != null && current(k) && word == w && key(w) == k &&
            ui.value.pendingEnglishText == w.raw && wordEditor?.let(service::isCurrent) == true
        fun allowed() = fresh() && capabilities().autocorrect && enabled(EnglishOption.AUTO) &&
            (terminal == EnglishBoundary.SPACE || terminal == EnglishBoundary.TERMINAL && enabled(EnglishOption.PUNCTUATION))
        val auto = if (w != null && allowed()) boundary.correction(w, separator, result, punctuation) else null
        val outcome = if (auto == null || w == null) Result.NOT_SENT
            else adapter.replaceAndFinish(editor, w.startUtf16, w.raw, auto, separator, deadline, ::allowed)
        if (!service.isCurrent(editor) || outcome == Result.STALE) return
        val corrected = outcome == Result.WRITTEN
        if (auto != null && w != null) {
            service.typingAnalytics.english(editor, "auto_commit", w.raw, auto, separator, inputNanos, outcome.name, result)
            if (corrected) service.typingAnalytics.commit(editor, auto + separator, "en_word")
        }
        val sent = corrected || outcome.retryKey && service.commitEnglishText(separator, editor)
        if (!service.isCurrent(editor)) return
        val valid = fresh()
        setWord(null)
        val final = if (corrected) auto else w?.raw
        if (sent && separator == " ") {
            val position = if (valid && w != null && w.startUtf16 >= 0 && final != null) w.startUtf16 + final.length + 1 else null
            noteSpace(editor, time, position)
        }
        val revision = probe
        probe = null
        if (sent && valid && w != null && k != null && final != null && result != null &&
            !w.protectedToken && !w.lockedOriginal && eligible && current(k)
        ) {
            val undo = if (corrected) UndoRecord(w, final, separator, SystemClock.uptimeMillis(), k, editor) else null
            val learn = canLearn(editor) && !w.rejected && result.decision != Decision.PROTECTED
            val pending = if (learn) event(w, final, Feedback.FINISHED, k.memoryEpoch) else null
            boundary.finish(undo, if (corrected) pending else null, separator)
            if (!corrected && learn) {
                val writtenVersion = service.englishEditVersion
                service.serviceScope.launch(Dispatchers.Main) {
                    if (!current(k) || writtenVersion != service.englishEditVersion ||
                        !adapter.matches(editor, w.startUtf16, final + separator) ||
                        writtenVersion != service.englishEditVersion || !current(k) || !service.isCurrent(editor)
                    ) return@launch
                    boundary.finish(null, pending, separator)
                    if (separator == " " && result.validOriginal == true && revision != null &&
                        revision.matches(w, SystemClock.uptimeMillis())
                    ) record(event(w.copy(raw = revision.raw), final, Feedback.REVISED, k.memoryEpoch), editor)
                }
            }
            if (separator == " ") predict(editor, final, w.startUtf16, true, k.memoryEpoch)
        }
        if (sent) refreshCaps()
    }

    fun allowDoubleSpace(editor: EditorTarget) = service.isCurrent(editor) && service.englishRangeAllowed() &&
        capabilities().allowDoubleSpacePunctuation && SettingsPreferences.isDoubleSpacePunctuationEnabled(service)

    fun noteSpace(editor: EditorTarget, time: Long, position: Int?) {
        spaceAnchor = null
        service.lastSpaceCommitAt = 0L
        if (!allowDoubleSpace(editor)) return
        val pos = position ?: return
        if (pos <= 0) return
        spaceAnchor = EnglishCaretAnchor(editor.session, pos)
        service.lastSpaceCommitAt = time
    }

    suspend fun doubleSpace(editor: EditorTarget, punctuation: String, deadline: Long, gap: Long): Boolean {
        val anchor = spaceAnchor ?: return false
        spaceAnchor = null
        service.lastSpaceCommitAt = 0L
        if (anchor.session != editor.session || !allowDoubleSpace(editor)) return false
        val version = service.englishEditVersion
        if (Build.VERSION.SDK_INT >= 34) {
            val outcome = adapter.replace(editor, anchor.position - 1, " ", punctuation, deadline) {
                allowDoubleSpace(editor)
            }
            service.typingAnalytics.commit(editor, if (outcome == Result.WRITTEN) punctuation else "",
                "double_space", gap, if (outcome == Result.WRITTEN) punctuation else outcome.name)
            return !outcome.retryKey
        }
        val remaining = (deadline - System.nanoTime()) / 1_000_000
        if (remaining <= 0) return false
        val task = reads.async {
            if (!allowDoubleSpace(editor)) null
            else runCatching { editor.connection?.getTextBeforeCursor(2, 0)?.toString() }.getOrNull()
        }
        val before = withTimeoutOrNull(remaining) { task.await() }
        if (!service.isCurrent(editor) || service.englishEditVersion != version) return true
        if (!allowDoubleSpace(editor) || before == null || !before.endsWith(" ") ||
            before.getOrNull(before.lastIndex - 1)?.isWhitespace() != false
        ) return false
        if (editor.connection?.deleteSurroundingText(1, 0) != true) return false
        if (service.isCurrent(editor)) {
            service.commitKeyText(punctuation)
            service.typingAnalytics.commit(editor, punctuation, "double_space", gap, punctuation)
        }
        return true
    }

    suspend fun undo(editor: EditorTarget, longPress: Boolean): Boolean {
        service.lastSpaceCommitAt = 0
        prediction?.cancel()
        capsJob?.cancel()
        if (word == null && ui.value.englishRow != null) ui.value = ui.value.copy(englishRow = null)
        if (longPress) probe = null
        val record = boundary.consumeUndo(SystemClock.uptimeMillis(), longPress) ?: return false
        fun allowed() = current(record.key) && record.editor?.let(service::isCurrent) == true &&
            capabilities().autocorrect && enabled(EnglishOption.AUTO)
        if (!allowed()) return false
        val original = record.word
        val started = System.nanoTime()
        val outcome = adapter.replace(editor, original.startUtf16, record.expected, original.raw, eligible = ::allowed)
        service.typingAnalytics.english(editor, "undo_autocorrect", record.corrected, original.raw,
            record.separator, started, outcome.name)
        return when (outcome) {
            Result.NOT_SENT, Result.REJECTED_UNCHANGED -> false
            Result.WRITTEN -> {
                if (!allowed()) return true
                record(event(original, record.corrected, Feedback.REJECT, record.key.memoryEpoch), editor)
                wordEditor = editor
                setWord(original.restored(++serial, geometry))
                true
            }
            else -> true
        }
    }

    fun deleted(editor: EditorTarget, longPress: Boolean) {
        val old = word
        if (old != null && memory.active(old.memoryEpoch) && !longPress && !old.protectedToken && probe == null && canLearn(editor)) {
            probe = RevisionProbe(old.session, old.startUtf16, old.raw, SystemClock.uptimeMillis(), old.memoryEpoch)
        }
        setWord(old?.deleteLastCodePoint(), !longPress)
        if (word == null) refreshCaps()
    }

    suspend fun pick(editor: EditorTarget, token: EnglishPickToken) {
        val started = System.nanoTime()
        val row = ui.value.englishRow ?: return
        val k = token.key
        if (!row.accepts(token) || !current(k) || !service.isCurrent(editor) || !capabilities().suggest) return
        service.lastSpaceCommitAt = 0
        if (token.kind == EnglishCellKind.PREDICTION) {
            fun allowed() = predictionAllowed(k, editor) && ui.value.englishRow?.accepts(token) == true
            if (!allowed()) {
                cancelPrediction()
                return
            }
            val type = service.currentInputEditorInfo?.inputType ?: return
            val picked = EnglishCapitalization.predicted(token.text, type,
                capabilities().capitalize && enabled(EnglishOption.CAPITALIZE))
            val text = EnglishNextWordRanker.insert(picked, !k.raw.endsWith(" "))
            val result = adapter.replace(editor, k.startUtf16, k.raw, k.raw + text, eligible = ::allowed)
            service.typingAnalytics.english(editor, "pick_next_word", k.raw, picked, "", started, result.name)
            if (result == Result.WRITTEN) service.typingAnalytics.commit(editor, text, "en_next_word")
            val valid = allowed()
            if (ui.value.englishRow == row) cancelPrediction()
            if (result != Result.WRITTEN || !valid) return
            record(boundary.advance(" "), editor)
            val w = EnglishWordSession(editor.session, ++serial, k.startUtf16 + k.raw.length + text.length - picked.length,
                k.geometryId, previousWord = k.raw.trimEnd(), raw = picked, memoryEpoch = k.memoryEpoch)
            if (canLearn(editor)) boundary.finish(null, event(w, picked, Feedback.FINISHED, k.memoryEpoch))
            chain++
            predict(editor, picked, w.startUtf16, false, k.memoryEpoch)
            return
        }
        val w = word ?: return
        fun allowed() = current(k) && service.isCurrent(editor) && word == w && k == key(w) &&
            ui.value.pendingEnglishText == w.raw && wordEditor?.let(service::isCurrent) == true &&
            ui.value.englishRow == row && capabilities().suggest
        if (!allowed()) return
        boundary.clear()
        probe = null
        if (token.kind == EnglishCellKind.ORIGINAL) {
            setWord(w.lockOriginal(), query = false)
            service.typingAnalytics.english(editor, "pick_raw_lock", w.raw, w.raw, "", started, "LOCKED")
            return
        }
        val legacy = service.isInternalEditorFocused() || Build.VERSION.SDK_INT < 34
        val outcome = if (legacy) {
            if (service.replaceBeforeCursor(w.raw, token.text, ::allowed)) Result.WRITTEN else Result.NOT_SENT
        } else adapter.replaceAndFinish(editor, w.startUtf16, w.raw, token.text, "", eligible = ::allowed)
        val accepted = outcome == Result.WRITTEN
        val action = if (token.kind == EnglishCellKind.CORRECTION) "pick_correction" else "pick_completion"
        service.typingAnalytics.english(editor, action, w.raw, token.text, "", started, outcome.name, published?.result)
        if (accepted) service.typingAnalytics.commit(editor, token.text, "en_word")
        if (!allowed()) return
        setWord(null)
        if (!accepted || legacy || w.protectedToken || capabilities().legacyOnly) return
        if (token.kind == EnglishCellKind.CORRECTION) {
            record(event(w, token.text, if (token.index == 1) Feedback.FIRST else Feedback.ALTERNATE, k.memoryEpoch), editor)
        }
        if (canLearn(editor)) boundary.finish(null, event(w, token.text, Feedback.FINISHED, k.memoryEpoch))
        predict(editor, token.text, w.startUtf16, false, k.memoryEpoch)
    }

    fun cancelPrediction() {
        prediction?.cancel()
        prediction = null
        if (ui.value.englishRow?.cells?.firstOrNull()?.token?.kind == EnglishCellKind.PREDICTION) {
            ui.value = ui.value.copy(englishRow = null)
        }
    }

    private fun predictionAllowed(k: QueryKey, editor: EditorTarget) = current(k) && service.isCurrent(editor) &&
        word == null && chain < 3 && capabilities().predictNext && enabled(EnglishOption.NEXT) &&
        !service.blocksEnglishPrediction()

    private fun predict(editor: EditorTarget, previous: String, start: Int, spaced: Boolean, generation: Long) {
        if (!previous.isEnglishWord()) return
        val id = geometry?.id ?: return
        val k = QueryKey(editor.session, ++serial, 0, start, previous + if (spaced) " " else "",
            id, contextEpoch, settingsEpoch, generation)
        if (!predictionAllowed(k, editor)) return
        val personal = canLearn(editor)
        prediction?.cancel()
        prediction = service.serviceScope.launch(Dispatchers.Main) {
            delay(35)
            if (!predictionAllowed(k, editor)) return@launch
            val deadline = System.nanoTime() + 35_000_000L
            val words = withContext(scope.coroutineContext.minusKey(Job)) {
                val active = coroutineContext.job
                val cancel = { !active.isActive || !memory.active(k.memoryEpoch) || System.nanoTime() >= deadline }
                runCatching {
                    val native = ensureEngine() ?: return@runCatching emptyList()
                    val items = native.predictNext(NextWordQuery(previous, false, id, editor.session), deadline, cancel)
                        ?: return@runCatching emptyList()
                    val local = if (personal) memory.predict(k.memoryEpoch, previous) {
                        !cancel() && canLearn(editor)
                    } else emptyList()
                    EnglishNextWordRanker.rank(previous, items, local) { !cancel() && native.isSafePrediction(it) }
                }.getOrDefault(emptyList())
            }
            if (words.isEmpty() || !predictionAllowed(k, editor) || !adapter.matches(editor, k.startUtf16, k.raw) ||
                !predictionAllowed(k, editor) || !isActive
            ) return@launch
            val cells = words.mapIndexed { index, text -> EnglishCell(EnglishPickToken(k, index, text, EnglishCellKind.PREDICTION)) }
            ui.value = ui.value.copy(englishRow = EnglishDisplayRow(k, cells))
        }
    }

    private fun ensureEngine(): HeliEngine? {
        if (failed) return null
        val geometry = XimeKeyboardGeometry.snapshot() ?: return null
        val current = engine
        if (current != null) {
            if (engineGeometryId == geometry.id) return current
            // 键位变了（转屏、调高度）：只换邻键表，词典不重开。
            val t0 = System.nanoTime()
            if (loader.rebuildProximity(current, geometry)) {
                engineGeometryId = geometry.id
                FileLogger.i(TAG, "proximity rebuilt in ${(System.nanoTime() - t0) / 1_000_000} ms")
                return current
            }
            runCatching { current.close() }
            engine = null
            failed = true
            FileLogger.w(TAG, "english proximity rebuild failed: ${loader.lastFailure}")
            return null
        }
        val t0 = System.nanoTime()
        val opened = kotlinx.coroutines.runBlocking { loader.openEngine(geometry) }
        if (opened == null) {
            failed = true
            FileLogger.w(TAG, "english engine unavailable: ${loader.lastFailure}")
            return null
        }
        FileLogger.i(TAG, "english engine ready in ${(System.nanoTime() - t0) / 1_000_000} ms")
        engine = opened
        engineGeometryId = geometry.id
        return opened
    }
    fun release() {
        if (XimeKeyboardGeometry.onComplete === prewarmHook) XimeKeyboardGeometry.onComplete = null
        finishSession()
        if (memory.onClear === clearHook) memory.onClear = null
        reads.cancel()
        reader.shutdownNow()
        scope.launch { engine?.close() }
        executor.shutdown()
    }

    companion object {
        private const val TAG = "EnglishCorrection"
        const val SUGGEST_BUDGET_NANOS = 50_000_000L
        const val AUTO_BUDGET_NANOS = 12_000_000L
        const val WRITE_RESERVE_NANOS = 2_000_000L
    }
}
