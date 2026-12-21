package com.kingzcheung.xime.service

import android.content.SharedPreferences
import android.os.SystemClock
import com.kingzcheung.xime.association.Boundary
import com.kingzcheung.xime.association.CommitOrigin
import com.kingzcheung.xime.association.HabitContext
import com.kingzcheung.xime.association.HabitDefaults
import com.kingzcheung.xime.association.HabitGramVerifier
import com.kingzcheung.xime.association.HabitLearningSession
import com.kingzcheung.xime.association.PersonalHabitPredictor
import com.kingzcheung.xime.association.PersonalHabitStore
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.GramBundledModel
import com.kingzcheung.xime.settings.GramPreferences
import com.kingzcheung.xime.settings.GrammarProfile
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import android.util.Log
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.association.AssociationService
import com.kingzcheung.xime.association.BuiltinWordPredictEngine
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.settings.PredictionSourcePreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PredictionManager(
    private val context: XimeInputMethodService,
    private val serviceScope: CoroutineScope,
) {
    companion object {
        private const val TAG = "PredictionManager"
        private const val MAX_CONTEXT_LENGTH = 25
        const val MAX_ASSOCIATION_COUNT = 20

        /**
         * 联想上下文是否值得推理：最后一个字符必须是**文字**（汉字/字母），数字结尾不推理。
         *
         * 空格、标点、表情本身不承载语义——若照常推理，模型对 " "、"，" 这类输入
         * 同样会吐出一批候选，于是空按个空格或刚打完句号，候选栏就凭空冒出与前文
         * 无关的联想词。这类上屏只清空候选栏，不触发推理（upstream: 8cc277e9）。
         *
         * 数字结尾同理排除（「2024」「第3」「12.5」）：后面接的通常是单位、量词或下一句，
         * 字符级模型给的多是虚词，纯属噪音，还会把刚输完的号码/金额候选栏弄乱。
         * 注意 [Character.isLetter] 对全角数字「１」同样返回 false，无需单独判断。
         */
        internal fun isValidPredictionContext(text: String): Boolean =
            com.kingzcheung.xime.association.AssociationContextPolicy.isValid(text)
    }
    
    private var _lastCommittedText = ""
    val lastCommittedText: String get() = _lastCommittedText

    private val requestEpoch = AtomicLong()
    private var predictionJob: Job? = null
    private var confirmJob: Job? = null
    private var revisionJob: Job? = null
    private val reader = HabitContextReader(SystemClock::elapsedRealtime)
    private val verifier = HabitGramVerifier({ schema, previous, word ->
        context.rimeEngine.queryGramScore(schema, previous, word)
    })
    private var store: PersonalHabitStore? = null
    private var version = 0L
    private var session: HabitLearningSession? = null
    private var editor: EditorTarget? = null
    private var sessionId = 0L
    private var commitId = 0L
    private var visible = false
    private var dismissedStarter = false
    private var batchSchema = ""
    private var anchor: PredictionAnchor? = null
    private var textRevision = 0L
    private var expectedCaret: Int? = null

    private fun matches(position: PredictionAnchor?, batch: Long): Boolean =
        position != null && context.isCurrent(position.editor) && position.matches(
            batch, editor, context.habitSelectionStart, context.habitSelectionEnd, textRevision,
        )

    fun selectionChanged() {
        textRevision++
        // 首次回调可能只是宿主确认上屏，读光标前仍须监测下一次移动。
        val expected = expectedCaret
        if (anchor != null || expected != null && expected != context.habitSelectionStart) moved()
    }

    fun textChanged() {
        textRevision++
        withdraw()
    }
    private var lastSchema = ""
    private val grammarVersion get() = context.rimeEngine.gramVersion

    fun invalidatePendingPredictions() {
        requestEpoch.incrementAndGet()
        anchor = null
        expectedCaret = null
        predictionJob?.cancel()
    }

    fun withdraw(typing: Boolean = false) {
        invalidatePendingPredictions()
        val state = context.candidateState.value
        if (typing) session?.feedback?.inputStarted()
        if (!state.associationOrigin.personal) return
        session?.feedback?.hidden(state.associationBatchId)
        context.candidateState.value = state.withoutAssociations()
    }

    fun finish(discard: Boolean = false) {
        visible = false
        withdraw()
        confirmJob?.cancel()
        if (!discard && allowed()) {
            session?.confirm(force = true)
        }
        session = null
        editor = null
        store?.flush()
    }

    fun start(shown: Boolean, discard: Boolean = false) {
        finish(discard)
        visible = shown
        dismissedStarter = false
        val pkg = context.habitPackage() ?: return
        val db = PersonalHabitStore.get(context)
        store = db
        val ticket = db.version
        version = ticket
        if (revisionJob == null) {
            revisionJob = serviceScope.launch {
                launch { db.loaded.collect { if (it) retryStarter() } }
                db.revisions.collect { revision ->
                    if (revision != version) {
                        verifier.invalidate()
                        if (session != null) start(visible, discard = true)
                    }
                }
            }
        }
        val target = context.captureEditor()
        if (!context.canLearn(target)) return
        editor = target
        session = HabitLearningSession(
            HabitContext(++sessionId, pkg), System::currentTimeMillis, SystemClock::elapsedRealtime,
            { if (context.canLearn(target)) db.learn(ticket, it) },
            { key, reaction -> if (context.canLearn(target)) db.react(ticket, key, reaction) },
        )
        syncCursor(0L)
    }

    fun shown() {
        if (session == null) {
            start(true)
        } else {
            withdraw()
            visible = true
            syncCursor(0L)
        }
    }

    fun retryStarter() {
        val db = store ?: return
        val current = session ?: return
        if (predictionJob?.isActive == true || !allowed() || !context.canDisplayHabits()) return
        if (!HabitEditorPolicy.retryStarter(
                visible, dismissedStarter, db.loaded.value, context.habitSelectionStart, context.habitSelectionEnd,
                context.candidateState.value, current.context, db.snapshot(),
            )
        ) return
        syncCursor(0L)
    }

    fun settingsChanged() {
        if (SettingsPreferences.isPrivacyInputEnabled(context)) {
            clearCommittedText()
            verifier.invalidate()
        }
        start(visible, discard = true)
    }

    fun resetContext() {
        textChanged()
        confirmJob?.cancel()
        val current = session ?: return
        current.reset(HabitContext(current.context.sessionId, current.context.packageName))
    }

    fun schemaChanged() {
        context.rimeEngine.invalidateGrammar()
        verifier.invalidate()
        moved()
    }

    fun moved() {
        resetContext()
        if (visible && !context.uiState.value.isAsciiMode) syncCursor(100L)
    }

    fun newline() {
        withdraw()
        val current = session ?: return
        val captured = current.context
        current.complete(HabitContext(captured.sessionId, captured.packageName))
        val epoch = requestEpoch.incrementAndGet()
        predictionJob = serviceScope.launch {
            delay(50L)
            val actual = readCursor(epoch, captured.copy(boundary = Boundary.SENTENCE_START), "\n")
            if (epoch != requestEpoch.get() || current !== session || !allowed()) return@launch
            if (actual?.boundary == Boundary.SENTENCE_START) {
                current.restore(captured)
                committed("\n", CommitOrigin.PUNCTUATION, emptyList())
            } else resetContext()
        }
    }

    fun deleteStarted() {
        confirmJob?.cancel()
        session?.discardPending()
        withdraw()
    }

    fun deleted(removed: String, eventTime: Long) {
        if (removed.isEmpty() || !allowed()) return resetContext()
        withdraw()
        session?.deleted(removed, eventTime)
        dismissedStarter = false
        syncCursor(100L)
    }

    private fun allowed(): Boolean {
        val current = session ?: return false
        return editor?.let(context::canLearn) == true && store?.version == version && context.habitPackage() == current.context.packageName
    }

    private suspend fun readCursor(epoch: Long, captured: HabitContext, suffix: String = ""): HabitContext? {
        if (!allowed() || !context.canReadHabitCursor()) return null
        val connection = context.currentInputConnection ?: return null
        val start = context.habitSelectionStart
        val end = context.habitSelectionEnd
        val data = store?.snapshot() ?: return null
        val position = PredictionAnchor(epoch, editor ?: return null, start, end, textRevision)
        anchor = position
        return reader.read(
            captured, start, end, data,
            valid = {
                epoch == requestEpoch.get() && allowed() && context.canReadHabitCursor() &&
                    matches(position, epoch)
            },
            before = { connection.getTextBeforeCursor(HabitDefaults.CURSOR_WINDOW, 0) },
            after = { connection.getTextAfterCursor(1, 0) },
            requiredSuffix = suffix,
        )
    }

    private fun syncCursor(wait: Long) {
        val current = session ?: return
        if (!allowed()) return
        invalidatePendingPredictions()
        val epoch = requestEpoch.incrementAndGet()
        val captured = current.context
        predictionJob = serviceScope.launch {
            delay(wait)
            val restored = readCursor(epoch, captured) ?: return@launch
            if (epoch != requestEpoch.get() || !allowed() || captured != session?.context) return@launch
            current.restore(restored)
            if (visible && restored.starter && !dismissedStarter) request(restored)
        }
    }

    fun committed(text: String, origin: CommitOrigin, segments: List<String>, expectedCaret: Int? = null) {
        val current = session
        val manual = origin.manual && allowed()
        withdraw(typing = manual)
        if (current == null || !allowed() || !context.isChineseMode || context.uiState.value.isAsciiMode) {
            resetContext()
            return
        }
        dismissedStarter = false
        val starter = current.context.starter
        current.committed(++commitId, text, origin, segments)
        confirmJob?.cancel()
        if (manual || origin == CommitOrigin.PUNCTUATION) {
            confirmJob = serviceScope.launch {
                delay(HabitDefaults.LEARNING_GRACE_MS)
                if (session === current && allowed()) current.confirm(force = true)
            }
        }
        val next = current.context
        if (origin == CommitOrigin.ASSOCIATION_PICK && !HabitEditorPolicy.continueAfterPick(
                starter, SettingsPreferences.isSingleAssociationMode(context), next.predictionDepth,
            )
        ) return
        if (next.starter || next.boundary == Boundary.AFTER_WORD) {
            this.expectedCaret = expectedCaret
            request(next)
        }
    }

    private fun display(captured: HabitContext) = visible && context.canDisplayHabits() &&
        (!captured.starter || !dismissedStarter && SettingsPreferences.isHabitStarterEnabled(context))

    private fun request(captured: HabitContext) {
        val db = store ?: return
        if (!visible || !allowed() || !db.loaded.value) return
        val epoch = requestEpoch.incrementAndGet()
        val schema = context.uiState.value.currentSchemaId
        if (schema != lastSchema) {
            verifier.invalidate()
            lastSchema = schema
            context.rimeEngine.invalidateGrammar()
        }
        val ticket = version
        val config = grammarVersion
        fun valid() = HabitEditorPolicy.current(
            epoch, requestEpoch.get(), captured, session?.context, allowed(), display(captured),
        ) && schema == context.uiState.value.currentSchemaId && config == grammarVersion

        // 排在本次选词的候选栏更新之后，所有回填条件都在主线程复核。
        predictionJob = serviceScope.launch {
            delay(when (captured.boundary) {
                Boundary.EMPTY_EDITOR -> HabitDefaults.EMPTY_EDITOR_DELAY_MS
                Boundary.SENTENCE_START -> HabitDefaults.SENTENCE_DELAY_MS
                else -> 32L
            })
            if (!valid()) return@launch
            val actual = readCursor(epoch, captured, captured.prev1) ?: return@launch
            if (!valid() || !matches(anchor, epoch) || actual.boundary != captured.boundary) return@launch
            val result = withContext(Dispatchers.IO) {
                if (requestEpoch.get() != epoch || db.version != ticket) return@withContext null
                val data = db.snapshot()
                val language = if (captured.starter) "" else GramPreferences.activeLanguage(context)
                val gram = if (language == GramBundledModel.LANGUAGE && RimeEngine.isInitialized() &&
                    GramPreferences.profile(context, language) == GrammarProfile.BUNDLED
                ) verifier.Round(schema, config) {
                    epoch == requestEpoch.get() && ticket == db.version && !context.rimeEngine.isEngineBusy()
                } else null
                PersonalHabitPredictor.predict(data, captured, System.currentTimeMillis(), gram) { prefix ->
                    if (epoch != requestEpoch.get() || !BuiltinWordPredictEngine.isAvailable(context)) {
                        emptyList()
                    } else {
                        val exact = BuiltinWordPredictEngine.predict(prefix, MAX_ASSOCIATION_COUNT).map { it.text }
                        // 显式选择模型时，只允许在精确命中的补全里召回，仍须个人整词证据和复审。
                        if (usesBuiltinSource() || !AssociationManager.isInitialized()) exact else {
                            AssociationManager.predict(prefix, MAX_ASSOCIATION_COUNT).map { it.text }.filter { it in exact }
                        }
                    }
                }
            } ?: return@launch
            if (!valid() || !matches(anchor, epoch)) return@launch
            batchSchema = schema
            context.candidateState.value = context.candidateState.value.copy(
                associationCandidates = result.words, associationOrigin = result.origin, associationBatchId = epoch,
            )
        }
    }

    fun exposure(batch: Long, shown: Boolean) {
        val current = session ?: return
        val state = context.candidateState.value
        if (!shown) {
            current.feedback.hidden(batch)
        } else if (batch == state.associationBatchId && batch == requestEpoch.get() && matches(anchor, batch) && allowed() && display(current.context)) {
            val first = state.associationCandidates.firstOrNull() ?: return
            current.feedback.shown(batch, current.context.feedbackKey(first))
        }
    }

    fun dismiss(batch: Long) {
        if (batch != context.candidateState.value.associationBatchId || batch == 0L) return
        if (session?.context?.starter == true) dismissedStarter = true
        withdraw()
    }

    internal class Pick(val anchor: PredictionAnchor, val schema: String, val word: String)

    fun takePick(batch: Long, index: Int, space: Boolean): Pick? {
        val current = session ?: return null
        val position = anchor ?: return null
        if (batch != requestEpoch.get() || !matches(position, batch) || !allowed() || !display(current.context) ||
            batchSchema != context.uiState.value.currentSchemaId
        ) return null
        val word = HabitEditorPolicy.choice(
            context.candidateState.value, batch, index, space, SettingsPreferences.isSpaceCommitAssociationEnabled(context),
        ) ?: return null
        withdraw()
        return Pick(position, batchSchema, word)
    }

    fun accept(batch: Long, index: Int) {
        takePick(batch, index, false)?.let(::accept)
    }

    fun accept(pick: Pick) {
        val current = session ?: return
        if (!matches(pick.anchor, pick.anchor.batch) || !allowed() || !display(current.context) ||
            pick.schema != context.uiState.value.currentSchemaId
        ) return
        context.commitRimeText(pick.word, CommitOrigin.ASSOCIATION_PICK, target = pick.anchor.editor)
    }

    fun appendCommittedText(text: String) {
        if (!context.learningAllowed()) return
        _lastCommittedText = (_lastCommittedText + text.takeLast(MAX_CONTEXT_LENGTH)).takeLast(MAX_CONTEXT_LENGTH)
    }
    
    fun clearCommittedText() {
        _lastCommittedText = ""
    }
    
    fun deleteLastChar() {
        if (_lastCommittedText.isNotEmpty()) {
            _lastCommittedText = _lastCommittedText.dropLast(1)
        }
    }
    
    fun initialize() {
        FileLogger.i(TAG, "Initializing association system")
        serviceScope.launch(Dispatchers.IO) {
            val preferences = listOf("gram_model", "prediction_source_prefs").map { context.getSharedPreferences(it, 0) }
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> schemaChanged() }
            preferences.forEach { it.registerOnSharedPreferenceChangeListener(listener) }
            try {
                awaitCancellation()
            } finally {
                preferences.forEach { it.unregisterOnSharedPreferenceChangeListener(listener) }
            }
        }
        
        serviceScope.launch(Dispatchers.IO) {
            try {
                val trieInit = AssociationService.initialize(context)
                if (trieInit) {
                    FileLogger.i(TAG, "Trie association service initialized")
                } else {
                    FileLogger.w(TAG, "Trie association service initialization failed")
                }
                
                if (!ExtensionManager.isInitialized()) {
                    FileLogger.d(TAG, "ExtensionManager not initialized, initializing...")
                    ExtensionManager.initialize(context)
                }
                
                if (SettingsPreferences.isSmartPredictionEnabled(context)) {
                    if (usesBuiltinSource()) {
                        // 内置词级库：只 mmap 一个数据文件，不加载 MNN，也不碰 MNN 的模型槽位。
                        val ready = BuiltinWordPredictEngine.isAvailable(context)
                        FileLogger.i(TAG, "Built-in word prediction ready: $ready")
                    } else {
                        try {
                            val initialized = AssociationManager.initialize(context)
                            if (initialized) {
                                FileLogger.i(TAG, "Smart prediction initialized")
                            } else {
                                FileLogger.w(TAG, "Smart prediction initialization failed")
                            }
                        } catch (e: Exception) {
                            FileLogger.e(TAG, "Failed to initialize smart prediction: ${e.message}")
                        }
                    }
                }
            } catch (e: Exception) {
                FileLogger.e(TAG, "Failed to initialize association system: ${e.message}")
            }
        }
    }
    
    private fun usesBuiltinSource(): Boolean =
        PredictionSourcePreferences.isBuiltin(context)

    suspend fun getEnglishAssociations(text: String, limit: Int = MAX_ASSOCIATION_COUNT): List<String> {
        return try {
            AssociationService.getAssociations(context, text, true, limit)
        } catch (e: Exception) {
            Log.e(TAG, "English association failed")
            emptyList()
        }
    }
}
