package com.kingzcheung.xime.service

import android.os.SystemClock
import com.kingzcheung.xime.R
import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.correction.english.EnglishPickToken
import com.kingzcheung.xime.correction.english.EnglishTapSample
import com.kingzcheung.xime.correction.english.isAsciiLetter
import android.util.Log
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.association.AssociationOrigin
import com.kingzcheung.xime.association.CommitOrigin
import com.kingzcheung.xime.clipboard.ClipboardRow
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.correction.CorrectionPriors
import com.kingzcheung.xime.correction.CorrectionTap
import com.kingzcheung.xime.correction.KeyTapLogger
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.rime.T9CommitText
import com.kingzcheung.xime.rime.resolveRimeCandidateIndex
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.settings.WubiSchemas
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.asContextElement

/**
 * 按键输入路由。
 *
 * 承载按键派发（handleKeyPress）、长按退格合并、候选选择/翻页、计算器候选等逻辑。
 * 所有共享状态通过 service 引用访问（同模块 internal 成员）。
 */
internal class ImeKeyRouter(private val service: XimeInputMethodService) {
    private companion object {
        /** 引擎未就绪时缓存按键的上限，防止异常堆积。 */
        const val MAX_PENDING_KEYS = 64
        /** 补发轮询：每 25ms 看一次就绪，连续 40 次（约 1 秒）没就绪就丢弃缓存（老行为）。 */
        const val FLUSH_POLL_MS = 25L
        const val FLUSH_MAX_POLLS = 40
        /** 冷启动收尾没做完时多等：增量维护约 9 秒，留足 30 秒（1200 × 25ms），超过按老行为丢弃。 */
        const val COLD_START_MAX_POLLS = 1200
    }

    /**
     * 冷启动收尾完成：会话、方案、选项和这次输入的中英决策（AsciiModeController.applyAfterEngineReady）
     * 都已设进引擎。没完成前按键一律进缓存，否则会话一建好就补发，键按方案默认的中文进引擎（BRO-479）。
     */
    @Volatile private var engineSetupDone = false

    /** 服务在冷启动收尾（设好中英状态）之后调用；初始化失败也调，按老行为放行。 */
    internal fun onEngineSetupDone() {
        engineSetupDone = true
    }

    /** 缓存的按键：键值、是否 shift、入队时的表情搜索代号（不在搜索时为 null）。 */
    private data class PendingKey(
        val key: String, val shifted: Boolean, val searchGeneration: Int?,
        val target: EditorTarget, val spacePick: PredictionManager.Pick?,
        val tap: CorrectionTap? = null, val eventTime: Long = SystemClock.uptimeMillis(),
        val englishTap: EnglishTapSample? = null,
        val inputNanos: Long = System.nanoTime(),
        val longDelete: Boolean = false,
        val layout: KeyboardLayoutState? = null,
        val source: String = "tap",
        val automaticShift: Boolean = false,
        val literal: String? = null,
        val englishPick: EnglishPickToken? = null,
    )

    private suspend fun <T> onEditor(block: suspend CoroutineScope.() -> T): T =
        withContext(Dispatchers.Main) {
            val target = service.queuedEditor.get()
            if (target == null || !service.isCurrent(target)) throw kotlinx.coroutines.CancellationException()
            block()
        }

    // 引擎冷启动/切方案竞态期：按键先入队，引擎就绪后按序补发，避免"切换输入法后短时间无法打字"。
    // 闸门保证先后：缓存里有键或补发没结束时，新键一律排队尾，不许绕过（见 KeyOrderGate）。
    private val keyGate = KeyOrderGate<PendingKey>(MAX_PENDING_KEYS)
    @Volatile
    internal var searchCommitGeneration: Int? = null
        private set
    /** 五笔 z 键拼音反查：当前反查编码（空串 = 不在反查模式）。 */
    @Volatile private var wubiReverseLookupInput = ""

    init {
        // 登记按键线程：probeKeyReadiness 只在这个线程持锁时才算「正忙」
        service.serviceScope.launch(service.keyProcessingDispatcher) {
            service.rimeEngine.keyInputThread = Thread.currentThread()
        }
    }

    /**
     * 引擎是否已能接收按键（已初始化且会话就绪）。非阻塞，主线程可调。
     * 「正忙」只认按键线程（key-process）自己持锁，即上一个键正在处理：新键排进 keyJobs，
     * 按 FIFO 一定在那个键处理完、放锁之后才执行，所以算能接收。
     * 锁被别的线程（滑行后台查询、主线程刷界面、部署/切方案等管理路径）占着，或没初始化/没会话，
     * 都算没就绪，照旧进缓存等补发。冷启动收尾（中英状态设进引擎）没做完也算没就绪（BRO-479）。
     */
    private fun engineReady(): Boolean =
        KeyReadinessRule.acceptsKey(engineSetupDone) { service.rimeEngine.probeKeyReadiness() }

    /** 补发只认「就绪」：补发跑在按键线程上，按键线程自己不可能正持锁，「正忙」在这里只会是误判。 */
    private fun engineReadyForFlush(): Boolean =
        KeyReadinessRule.canFlush(engineSetupDone) { service.rimeEngine.probeKeyReadiness() }

    /**
     * 安排补发：在按键处理线程上轮询就绪，就绪后按到达顺序把缓存的键交回 [handleKeyPress]（replayed = true）。
     *
     * 先后怎么保证：补发的键和主线程来的新键最终都经 keyJobs（FIFO）排队执行，顺序 = trySend 的先后。
     * 补发权从入缓存那一刻起一直占着，直到缓存在补发线程上被取空才在闸门锁里放掉；占着期间主线程的新键
     * 都排到缓存尾部（下一轮接着补），放掉之后缓存已空，新键直接走。所以不会有新键先于缓存里的键 trySend。
     */
    private fun scheduleFlush() {
        if (!keyGate.claimFlush()) return
        service.serviceScope.launch(service.keyProcessingDispatcher) {
            keyGate.runFlush(
                ready = ::engineReadyForFlush,
                replay = ::replayPendingKey,
                pause = { kotlinx.coroutines.delay(FLUSH_POLL_MS) },
                maxPolls = FLUSH_MAX_POLLS,
                holdWhile = { !engineSetupDone },
                maxHoldPolls = COLD_START_MAX_POLLS,
            )
        }
    }

    /** 补发一个缓存的键（按键处理线程）。单键出错只记日志，不影响后面的键。 */
    private fun replayPendingKey(pending: PendingKey) {
        if (!service.isCurrent(pending.target)) return
        val generation = pending.searchGeneration
        if (generation != null && !com.kingzcheung.xime.ui.emoji.EmojiSearchInput.isCurrentSearch(generation)) return
        try {
            routeKey(pending, replayed = true)
        } catch (t: Throwable) {
            FileLogger.e(XimeInputMethodService.TAG, "replay pending key failed", t)
        }
    }

    internal fun closeQuickSendForm() {
        val target = service.captureEditor()
        if (target.kind == EditorKind.QUICK_TEXT || target.kind == EditorKind.QUICK_CODE) {
            routeKey(PendingKey("close_quick_form", false, null, target, null), false)
        }
    }

    // 回车和关闭共用队列，只有回车提交快捷发送条目。
    private fun finishQuickSendForm(submit: Boolean) {
        val s = service.uiState.value
        if (!s.showQuickSendForm) return
        val text = QuickSendFormEditTextHolder.editText?.text?.toString() ?: ""
        val code = QuickSendFormCodeEditTextHolder.editText?.text?.toString()?.trim() ?: ""
        val editingId = s.quickSendEditingItemId
        val clipboardId = s.quickSendEditClipboardItemId
        if (submit && text.isNotBlank()) {
            when {
                clipboardId != null ->
                    service.keyboardViewModel.updateClipboardItemText(clipboardId, text)
                editingId != null ->
                    service.keyboardViewModel.updateQuickSendItem(editingId, text, code)
                else -> service.keyboardViewModel.addQuickSendText(text, code)
            }
        }
        service.editorFocusChanged()
        service.uiState.value = s.copy(
            enterKeyText = tr(R.string.s_fasong),
            showQuickSendForm = false,
            quickSendFormFocused = false,
            quickSendCodeFocused = false,
            quickSendEditingItemId = null,
            quickSendEditingItemText = "",
            quickSendEditingItemCode = "",
            quickSendEditClipboardItemId = null
        )
        QuickSendFormEditTextHolder.editText = null
        QuickSendFormCodeEditTextHolder.editText = null
        service.keyboardViewModel.showOverlay(OverlayRoute.Clipboard(if (clipboardId != null) 0 else 1))
    }


    /**
     * 候选词变换（hotPath 插件能力）+ 发送 UI 更新。
     * 必须在 key-processing 线程调用：同步等插件至多 15ms；
     * 超时/失败/插件不干预（null）均回退原始候选（actions 为空 = 纯引擎语义）。
     */
    private fun sendTransformedResult(
        result: RimeProcessResult,
        editorSession: Long = service.captureEditor().session,
        afterUpdate: (suspend () -> Unit)? = null,
    ) {
        val target = service.captureEditor()
        val promoted = displayFor(result)
        // 调试用组合快照不记录候选、预编辑和上屏原文。
        if (KeyTapLogger.enabled) {
            KeyTapLogger.recordComposition(
                result.committedText.length, result.isAsciiMode,
                promoted.candidates.map { it.comment.isCorrectionComment() }
            )
        }

        service.uiEventChannel.trySend {
            if (editorSession != service.editorUndoSession || !service.isCurrent(target)) return@trySend
            service.sessionController.updateUIWithResult(
                result.copy(candidates = promoted.candidates.toTypedArray()),
                promoted.actions
            )
            if (afterUpdate != null) afterUpdate()
        }
    }

    private fun displayFor(result: RimeProcessResult): CandidateTransformResult {
        val fullPlainInput = !result.isAsciiMode && result.inputText.isNotEmpty() &&
            result.committedText.isEmpty() && result.preeditText.all { it.code < 128 }
        val extraTier2 = if (fullPlainInput) CorrectionPriors.tier2Alternatives(result.inputText) else emptyList()
        CorrectionPriors.syncWithComposition(
            result.inputText, partialCommit = result.committedText.isNotEmpty(),
            hasCorrection = result.candidates.any { it.comment.isCorrectionComment() } || extraTier2.isNotEmpty()
        )
        val transformed = service.candidateTransform.transformFor(result)
        return service.correctionSession.display(
            transformed?.candidates ?: result.candidates.toList(),
            transformed?.actions.orEmpty(), result.inputText, fullPlainInput && !result.hasPrevPage,
            if (result.hasPrevPage) emptyList() else extraTier2
        )
    }

    internal fun prepareT9Delete(): () -> Unit {
        val target = service.captureEditor()
        val time = SystemClock.uptimeMillis()
        service.predictionManager.deleteStarted()
        return {
            if (service.isCurrent(target)) {
                routeKey(PendingKey("delete", false, null, target, null, null, time), replayed = false)
                finishDeleteBatch()
            }
        }
    }

    internal fun handleKeyboardLiteral(text: String) {
        if (text.isEmpty()) return
        if (text.length == 1 && service.uiState.value.isAsciiMode && !service.isInternalEditorFocused() &&
            !text.single().isAsciiLetter()
        ) {
            handleKeyPress(if (text == " ") "space" else text, false)
            return
        }
        routeKey(PendingKey("literal", false, null, service.captureEditor(), null, source = "symbol_panel", literal = text), false)
    }

    internal fun handleEnglishPick(token: EnglishPickToken) {
        routeKey(PendingKey("english_pick", false, null, service.captureEditor(), null, englishPick = token), false)
    }

    internal fun handleKeyPress(key: String, isShifted: Boolean, englishTap: EnglishTapSample? = null) {
        enqueueKey(key, isShifted, englishTap, false)
    }

    internal fun repeatDelete() = enqueueKey("delete", false, null, true)

    internal fun physicalKey(key: String, shift: Boolean, repeated: Boolean) =
        enqueueKey(key, shift, null, repeated && key == "delete", physical = true)

    private fun enqueueKey(key: String, isShifted: Boolean, englishTap: EnglishTapSample?, longDelete: Boolean, physical: Boolean = false) {
        service.textCommit.onNonImageInput()
        val search = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        val state = service.candidateState.value
        val target = service.captureEditor()
        val repeated = key == "delete" && (service.consumeDeleteLongPress() || longDelete)
        val layout = service.keyboardViewModel.keyboardState.value
        val source = TypingContact.current()?.source?.takeUnless { it == "tap" } ?: when {
            physical -> "physical"
            repeated -> "long_press"
            layout is KeyboardLayoutState.CommonSymbol || layout is KeyboardLayoutState.Symbol -> "symbol_panel"
            else -> "tap"
        }
        val tap = CorrectionPriors.takeTap(key)
        val pick = if (key == "space" && !state.isComposing && state.associationCandidates.isNotEmpty() &&
            state.associationOrigin.personal &&
            state.associationOrigin != AssociationOrigin.PERSONAL_STARTER &&
            SettingsPreferences.isSpaceCommitAssociationEnabled(service)
        ) service.predictionManager.takePick(state.associationBatchId, 0, true) ?: return else null
        routeKey(PendingKey(
            key, isShifted, search.generation.takeIf { search.searchMode }, target, pick, tap,
            englishTap = englishTap,
            longDelete = repeated, layout = layout, source = source,
            automaticShift = !physical && isShifted && service.keyboardViewModel.automaticInitial(),
        ), replayed = false)
    }

    private fun routeKey(pending: PendingKey, replayed: Boolean) {
        val (key, isShifted, _, target, spacePick, tap) = pending
        if (!service.isCurrent(target)) return
        // 空键无任何按键语义，且下游 Rime 路由按 key[0] 取码（key.lowercase()[0]），
        // 空串会越界崩溃（2026-09-14 真机实证：滑动手势 commit 值为空时触发）。
        if (key.isEmpty()) return
        if (!replayed && pending.englishPick == null) {
            service.typingAnalytics.key(target, pending.literal ?: key, isShifted, pending.automaticShift, pending.source)
        }
        if (!replayed && key == "delete") service.predictionManager.deleteStarted()
        if (!replayed && key != "space") {
            when (key) {
                "ime_switch", "ime_switch_panel", "undo", "redo", "undo_clear" -> service.predictionManager.resetContext()
                else -> service.predictionManager.withdraw(typing = key.length == 1 && key[0].isLetterOrDigit())
            }
        }
        if (key == "undo" || key == "redo" || key == "undo_clear") {
            if (target.kind != EditorKind.HOST) return
            if (com.kingzcheung.xime.ui.emoji.EmojiSearchInput.searchMode) return
            finishDeleteBatch()
            val session = service.editorUndoSession
            postRimeJob(target) {
                onEditor {
                    if (session != service.editorUndoSession) return@onEditor
                    val hasInput = hasInputState(service.candidateState.value)
                    service.englishCorrection.reset()
                    if (key == "undo_clear" && hasInput) return@onEditor
                    val redo = key == "redo"
                    if (!hasInput && service.performEditorUndo(redo)) return@onEditor
                    if (hasInput) service.invalidateEditorUndo()
                    val text = service.lastClearedText
                    if (!redo && text.isNotEmpty() && service.isUndoAnchorValid()) {
                        service.currentInputConnection?.let { ic ->
                            service.noteSelfWriteCaretDelta(text.length)
                            if (ic.commitText(text, 1)) {
                                service.lastClearedText = ""
                                service.lastUndoAnchorText = null
                            }
                        }
                    } else if (key != "undo_clear") {
                        service.sendNativeEditorUndo(redo)
                    }
                }
            }
            return
        }
        if (key != "delete") finishDeleteBatch(invalidateUndo = key != "clear_all")
        // 敲键即视为"用户要正常输入"：结束还在跑的滑动解码，避免 loading 残影挡住操作
        service.abortGlideDecoding()
        // 引擎冷启动/切方案竞态：引擎未就绪时缓存按键，就绪后按序补发，避免"无法打字"；
        // 缓存里有键或补发没结束时，新键也排进缓存，不许插队
        if (!replayed) {
            if (keyGate.offer(pending, ::engineReady) != KeyOrderGate.Offer.DIRECT) {
                scheduleFlush()
                return
            }
        }
        pending.englishPick?.let { token ->
            postRimeJob(target) { onEditor { service.englishCorrection.pick(target, token) } }
            return
        }
        pending.literal?.let { text ->
            postRimeJob(target) { onEditor { service.commitText(text) } }
            return
        }
        // 搜索按键与候选共用 FIFO，执行时再判断组合，避免快打后的空格读到旧状态。
        val emojiSearch = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        if (service.uiState.value.showEmojiPanel && emojiSearch.searchMode &&
            (key.length == 1 || key in listOf("delete", "space", "enter", "newline", "word_separator", "clear_all", "clear_composition", "ime_switch", "ime_switch_panel"))
        ) {
            val generation = emojiSearch.generation
            postRimeJob(target) {
                if (!emojiSearch.isCurrentSearch(generation)) return@postRimeJob
                handleEmojiSearchKey(key, isShifted, generation, tap)
            }
            return
        }
        if (target.kind == EditorKind.TOOL) {
            when (key) {
                "enter" -> {
                    postRimeJob(target) {
                        val input = service.rimeEngine.getInput()
                        if (input.isNotEmpty()) service.rimeEngine.clearComposition()
                        onEditor {
                            if (input.isNotEmpty()) {
                                val box = target.instance as? android.widget.EditText ?: return@onEditor
                                val start = box.selectionStart.coerceAtLeast(0)
                                box.text?.replace(start, box.selectionEnd.coerceAtLeast(start), input)
                                service.candidateState.value = CandidateState()
                            }
                            service.triggerToolPanelGenerate()
                        }
                    }
                    return
                }
                else -> if (PanelKeyRouting.queuedInToolPanel(key)) {
                    // 退格、空格、字符都经 keyJobs 排队，和前面还没处理完的字母按到达顺序执行；
                    // 组合态在执行时再判断，输入框增删切回主线程做
                    postRimeJob(target) { handleToolPanelKey(key, isShifted, tap) }
                    return
                }
            }
        }
        // 表单显示期间（无论 EditText 是否持有焦点）都拦截：
        // 焦点可能因点击表单外区域丢失，此时回车仍应提交并关闭表单、
        // 退格仍应作用于表单输入框，否则按键落入普通输入语义造成"关闭无效"。
        if (target.kind == EditorKind.QUICK_TEXT || target.kind == EditorKind.QUICK_CODE) {
            when (key) {
                "enter", "close_quick_form" -> {
                    postRimeJob(target) {
                        if (service.rimeEngine.getInput().isNotEmpty()) service.rimeEngine.clearComposition()
                        onEditor {
                            service.candidateState.value = CandidateState()
                            finishQuickSendForm(submit = key == "enter")
                        }
                    }
                    return
                }
                "delete" -> {
                    // 经 keyJobs 排队，排在前面还没处理完的字母后面；组合态在执行时再判断
                    postRimeJob(target) {
                        if (hasPanelComposition()) {
                            // Rime 有组合态 → 转发退格到 Rime 清空候选字母/联想词
                            deleteInComposition()
                        } else {
                            // 无组合态 → 按焦点路由删除表单内（文本框/触发编码框）已上屏文字
                            onEditor { service.deleteInQuickSendForm() }
                        }
                    }
                    return
                }
            }
        }
        service.dismissClipboardOnInput(key = key)
        // 常驻语音模式下开始打字：先结束语音会话（提交已识别文本），再处理按键
        val current = service.uiState.value
        if (current.isVoiceMode && current.voiceSticky) {
            // 回车/换行会立即触发宿主动作（聊天应用里回车即"发送"）：必须先封口，
            // 否则收尾等待中的最终结果在发送之后才落进输入框，内容重复/错位。
            if (key == "enter" || key == "newline") {
                service.sealVoiceSessionForSend()
            } else {
                service.endVoiceSession()
            }
        }
        // 长按退格以固定频率重复派发，走合并路径，避免 keyJobs 堆积导致候选栏抖动
        if (key == "delete") {
            if (firstDeleteTime == null) firstDeleteTime = pending.eventTime
            lastDeleteTime = pending.eventTime
            handleDeleteKey(target, pending.longDelete)
            if (replayed) finishDeleteBatch()
            return
        }
        val job = service.serviceScope.launch(
            service.keyProcessingDispatcher + service.queuedEditor.asContextElement(target), start = CoroutineStart.LAZY,
        ) {
            if (!service.isCurrent(target)) return@launch
            val state = service.uiState.value
            // 快速连按时，上一键的候选可能还在主线程队列里。先对齐再决定选词或输入空格。
            if (key != "space") service.lastSpaceCommitAt = 0L
            if (state.isAsciiMode) {
                val text = when (key) {
                    "space" -> " "
                    else -> if (key.singleOrNull()?.isAsciiLetter() == true && isShifted) key.uppercase() else key
                }
                if (onEditor { service.englishCorrection.beforeKey(target, text) }) return@launch
                if (key.length != 1 && key !in listOf("space", "abc", "common_symbol", "number")) {
                    onEditor { service.englishCorrection.reset() }
                }
            }
            if (key == "space" && !state.isAsciiMode && state.currentSchemaId == "rime_ice") {
                val input = service.rimeEngine.getInput()
                if (input.isNotEmpty() && input != service.candidateState.value.inputText) {
                    withContext(Dispatchers.Main) {
                        if (service.isCurrent(target) && input != service.candidateState.value.inputText) {
                            service.updateUI()
                        }
                    }
                    if (!service.isCurrent(target)) return@launch
                }
            }
            val candState = service.candidateState.value
            var needsUIUpdate = false
            var pendingResult: com.kingzcheung.xime.rime.RimeProcessResult? = null
            var committedText: String? = null
            var autoCommitted = false
            
            when (key) {
                "clear_composition" -> {
                    // 只清输入态（预编辑/候选/联想/partial 累积/计算器/左栏），不动已上屏文本。
                    // 清理逻辑见 clearInputStateForKeys()（与 clear_all 输入态分支共用）。
                    // 进出 ?123 面板也发这个键：剪贴板一排不是输入态，保留时不再刷新候选栏
                    clearInputStateForKeys(keepClipboardRow = true)
                    needsUIUpdate = !service.candidateState.value.isShowingRecentClipboard
                }
                // command: show_ime_picker 的值同样走按键路由；弹选择器要在主线程
                "show_ime_picker" -> onEditor {
                    service.executeCommand("show_ime_picker")
                }
                "clear_all" -> {
                    // BRO-509：有正在打的词 / 拼音时先结束输入态，同一次手势里接着清整个输入框
                    for (step in EditorClear.steps(hasInputState(candState))) when (step) {
                        EditorClear.Step.FINISH_INPUT_STATE -> clearInputStateForKeys()
                        EditorClear.Step.CLEAR_EDITOR -> {
                            service.calculatorEngine.clear()
                            updateCalculatorCandidates()
                            onEditor { service.clearEditorText() }
                        }
                    }
                    needsUIUpdate = true
                }
                "enter" -> {
                    // 五笔连打：回车先把整句落盘，再走常规回车语义
                    if (service.chainedCommit.isEmpty.not()) {
                        onEditor { service.drainChainedBuffer() }
                    }
                    // 动态回车：组合态提交编码；空闲态按编辑器 imeOptions 执行动作（发送/搜索/下一项…）或换行。
                    service.calculatorEngine.clear()
                    updateCalculatorCandidates()
                    if (candState.isComposing) {
                        commitComposingInput(candState, state.currentSchemaId)
                        needsUIUpdate = true
                    } else {
                        service.rimeEngine.clearComposition()
                        onEditor {
                            val imeOptions = service.currentInputEditorInfo?.imeOptions ?: 0
                            val action = imeOptions and EditorInfo.IME_MASK_ACTION
                            val noEnterAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
                            when {
                                noEnterAction -> service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                                action == EditorInfo.IME_ACTION_GO ||
                                action == EditorInfo.IME_ACTION_SEARCH ||
                                action == EditorInfo.IME_ACTION_SEND ||
                                action == EditorInfo.IME_ACTION_NEXT ||
                                action == EditorInfo.IME_ACTION_DONE -> {
                                    service.predictionManager.resetContext()
                                    service.currentInputConnection?.performEditorAction(action)
                                }
                                else -> service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                            }
                        }
                    }
                    resetEnterLikeCandidates(state.currentSchemaId)
                }
                "newline" -> {
                    if (target.kind != EditorKind.HOST) {
                        onEditor { service.commitText("\n") }
                        return@launch
                    }
                    // 纯换行：无视编辑器 imeOptions，恒定发送换行；组合态先提交编码再换行。
                    service.calculatorEngine.clear()
                    updateCalculatorCandidates()
                    if (candState.isComposing) {
                        commitComposingInput(candState, state.currentSchemaId)
                        needsUIUpdate = true
                    } else {
                        service.rimeEngine.clearComposition()
                    }
                    onEditor { service.sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER) }
                    resetEnterLikeCandidates(state.currentSchemaId)
                }
                "space" -> {
                    if (spacePick != null) {
                        service.lastSpaceCommitAt = 0L
                        onEditor { service.predictionManager.accept(spacePick) }
                        return@launch
                    }
                    // 五笔连打：空格把累积的整句一次性上屏（连打时它才是"结束这句"的动作）
                    if (service.chainedCommit.isEmpty.not() || service.isChainedInputActive()) {
                        if (service.chainedCommit.isEmpty.not()) {
                            onEditor { service.drainChainedBuffer() }
                            needsUIUpdate = true
                            return@launch
                        }
                    }
                    val pendingEnglish = candState.pendingEnglishText
                    val now = pending.eventTime
                    val lastSpaceAt = service.lastSpaceCommitAt
                    val withinDoubleSpaceWindow = pendingEnglish.isEmpty() && !candState.isComposing &&
                        lastSpaceAt > 0L && now - lastSpaceAt in 0..DoubleSpacePunctuation.TIMEOUT_MS
                    val converted = withinDoubleSpaceWindow && onEditor {
                        service.englishCorrection.allowDoubleSpace(target) && service.englishCorrection.doubleSpace(
                            target, resolveDoubleSpacePunctuation(state.isAsciiMode, SettingsPreferences.getDoubleSpacePunctuation(service)),
                            pending.inputNanos + EnglishCorrectionController.AUTO_BUDGET_NANOS, now - lastSpaceAt,
                        )
                    }
                    if (converted) {
                        needsUIUpdate = true
                    } else if (pendingEnglish.isNotEmpty()) {
                        onEditor { service.englishCorrection.finishWord(target, " ", now, pending.inputNanos) }
                    } else if (candState.isComposing) {
                        service.lastSpaceCommitAt = 0L
                        if (candState.candidates.isNotEmpty()) {
                            selectCandidateAsync(0, source = "space")
                        } else {
                            val input = candState.inputText
                            if (input.isNotEmpty()) {
                                onEditor {
                                    service.commitText(input)
                                    service.candidateState.value = service.candidateState.value.copy(
                                        inputText = "",
                                        preeditText = "",
                                        isComposing = false,
                                        pendingEnglishText = "",
                                        candidates = emptyList(),
                                        candidateComments = emptyList(),
                                        associationCandidates = emptyList(),
                                        candidateActions = emptyList()
                                    )
                                }
                                service.rimeEngine.clearComposition()
                                // T9模式：清空partialCommit累积文本，避免下一轮输入
                                // preedit中残留上一轮的提交内容（如"看"→下一轮"看jihua"）
                                if (isT9Schema(state.currentSchemaId)) {
                                    onEditor {
                                        service.t9PartialSegments.clear()
                                        service.uiState.value = service.uiState.value.copy(
                                            t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                                            t9RightCandidateSelectedCount = 0,
                                            t9SelectedCandidatePinyin = ""
                                        )
                                    }
                                }
                                needsUIUpdate = true
                            }
                        }
                    } else if (!state.isAsciiMode &&
                        SettingsPreferences.isSpaceCommitAssociationEnabled(service) &&
                        candState.associationCandidates.isNotEmpty() &&
                        !candState.associationOrigin.personal
                    ) {
                        service.lastSpaceCommitAt = 0L
                        onEditor {
                            service.commitText(candState.associationCandidates.first())
                        }
                    } else {
                        onEditor {
                            val position = service.editorSelectionStart + 1
                            if (service.commitEnglishText(" ", target)) {
                                service.englishCorrection.noteSpace(target, now, position)
                                if (state.isAsciiMode) service.englishCorrection.refreshCaps()
                            }
                        }
                    }
                }
                "word_separator" -> {
                    if (candState.isComposing || candState.inputText.isNotEmpty()) {
                        val raw = service.rimeEngine.getInput()
                        val caretAt = service.editingCaretPos
                        if (caretAt in 0 until raw.length) {
                            // 编码编辑光标在中间：分隔符插到光标处（与字母插入同路径），
                            // 不做自动音节切分，由用户手动切分（xi' + an）
                            val newInput = raw.substring(0, caretAt) + "'" + raw.substring(caretAt)
                            CorrectionPriors.prepareInsert(state.currentSchemaId, raw, caretAt, '\'', null)
                            if (!applyEditingInput(raw, newInput, caretAt + 1)) return@launch
                            sendTransformedResult(service.rimeEngine.getProcessResult(true)) {
                                if (service.calculatorEngine.isActive()) updateCalculatorCandidates()
                            }
                        } else {
                            // 输入末尾插入分隔符（0x27 = '）
                            val result = processCompositionKey(0x27, 0, null)
                            if (result.processed) {
                                sendTransformedResult(result)
                            } else {
                                needsUIUpdate = true
                            }
                        }
                    } else {
                        needsUIUpdate = true
                    }
                }
                "shift" -> {
                }
                "mode_change" -> {
                }
                "ime_switch" -> service.schemaController.cycleLanguageKey()
                "ime_switch_panel" -> {
                    // 面板来源走 PANEL_SYNC：不持久化，见 dispatchAsciiSwitch
                    dispatchAsciiSwitch(persist = false)
                }
                "abc" -> {
                    service.calculatorEngine.clear()
                    updateCalculatorCandidates()
                }
                "number", "common_symbol" -> {
                    // Number/CommonSymbol 内部切换由 KeyboardView 的 key handler 处理
                }
                "emoji" -> {
                    onEditor {
                        service.openEmojiPanel()
                    }
                }
                else -> {
                    val isNumberKeyboard = pending.layout is KeyboardLayoutState.Number
                    val isCommonSymbolKeyboard = pending.layout is KeyboardLayoutState.CommonSymbol

                    if (state.isAsciiMode && isCommonSymbolKeyboard && key.length == 1) {
                        onEditor { service.englishCorrection.finishWord(target, key, pending.eventTime, pending.inputNanos) }
                        return@launch
                    }
                    val routeResult = com.kingzcheung.xime.calculator.routeCalculatorKey(
                        key = key,
                        isNumberKeyboard = isNumberKeyboard,
                        isCommonSymbolKeyboard = isCommonSymbolKeyboard,
                        calculatorEngine = service.calculatorEngine,
                    )
                    if (routeResult is com.kingzcheung.xime.calculator.CalculatorRouteResult.Handled) {
                        onEditor { service.commitText(routeResult.commitText) }
                        if (isNumberKeyboard) updateCalculatorCandidates()
                        needsUIUpdate = true
                        return@launch
                    }

                    val pendingEnglish = candState.pendingEnglishText
                    
                    // 非计算器键清除计算器状态
                    if (!key.matches(Regex("[0-9]")) && key !in listOf("+", "-", "*", "/", ".")) {
                        if (service.calculatorEngine.isActive() || service.calculatorEngine.getCandidate() != null) {
                            service.calculatorEngine.clear()
                            updateCalculatorCandidates()
                        }
                    }
                    
                    // 计算器模式：追踪数字、运算符和小数点
                    if (key.matches(Regex("[0-9]")) || key in listOf("+", "-", "*", "/", ".")) {
                        if (key.matches(Regex("[0-9]")) || key == ".") {
                            service.calculatorEngine.handleDigit(key)
                        } else {
                            service.calculatorEngine.handleOperator(key)
                        }
                        updateCalculatorCandidates()
                    }
                    
                    // 数字选词拦截（插件候选变换存在时）：数字键不进入引擎——rime 会自行选
                    // 引擎候选并返回 committedText，绕过插件候选；映射为对应位置显示候选的
                    // 点击（selectCandidateAsync 按 candidateActions 分流上屏）。
                    // actions 为空（无变换）时保持原生数字选词行为不变。
                    if (!state.isAsciiMode && candState.isComposing &&
                        key.length == 1 && key[0] in '1'..'9'
                    ) {
                        val actions = service.candidateState.value.candidateActions
                        val digitIndex = key[0] - '1'
                        if (actions.isNotEmpty() && digitIndex < service.candidateState.value.candidates.size) {
                            selectCandidateAsync(digitIndex, source = "digit")
                            return@launch
                        }
                    }

                    // 所有按键统一经过 Rime 引擎
                    // 字母键不进入此分支（即使 pendingEnglish 非空），需要继续积累编码
                    // 英文模式（isAsciiMode）下非字母键（QWERTY 上滑的数字/符号、数字/符号面板）
                    // 直接上屏，不进入 Rime 引擎与 pendingEnglish 累积（上滑字符即输即上）。
                    if ((state.isAsciiMode || pendingEnglish.isNotEmpty()) && key.singleOrNull()?.isAsciiLetter() != true) {
                        onEditor { service.englishCorrection.finishWord(target, key, pending.eventTime, pending.inputNanos) }
                    } else {
                        val isChinese = !state.isAsciiMode
                        val char = key
                        val keyCode = key.lowercase()[0].code
                        val mask = if (isShifted) KeyEvent.META_SHIFT_ON else 0
                        val isLetter = key.matches(Regex("[a-zA-Z]"))
                        val isShiftedChinese = isShifted && isChinese && isLetter

                        // ── 五笔 z 键拼音反查（app 层兜底）──────────────────────────────
                        // 策略：先让引擎处理 z，若引擎自己产出候选（方案内置反查），直接用引擎结果；
                        // 引擎无候选时才激活 app 层 bypassLookup 兜底，实现对所有五笔方案通用。
                        val currentSchemaForZ = state.currentSchemaId
                        val zReverseLookupEnabled = isChinese && !isShifted &&
                            WubiSchemas.isWubi(currentSchemaForZ) &&
                            SettingsPreferences.isWubiZReverseLookupEnabled(service)
                        if (zReverseLookupEnabled) {
                            val rlInput = wubiReverseLookupInput
                            if (rlInput.isNotEmpty() && isLetter) {
                                // 已在 app 层反查模式：追加字母，继续走 bypassLookup
                                val newRlInput = rlInput + key.lowercase()
                                wubiReverseLookupInput = newRlInput
                                val pinyinQuery = newRlInput.substring(1) // 去掉前缀 z
                                val showCode = SettingsPreferences.isWubiReverseLookupShowCode(service)
                                val results = if (pinyinQuery.isEmpty()) emptyArray()
                                    else service.rimeEngine.bypassLookup(pinyinQuery, 50)
                                service.candidateState.value = service.candidateState.value.copy(
                                    inputText = newRlInput,
                                    preeditText = "$newRlInput〔拼音〕",
                                    isComposing = true,
                                    candidates = results.map { it.text },
                                    candidateComments = results.map { if (showCode) it.comment else "" },
                                    hasNextPage = false,
                                    hasPrevPage = false,
                                )
                                return@launch
                            }
                            // z 键首次按下：先交给引擎处理
                            if (key == "z" && rlInput.isEmpty() && !candState.isComposing &&
                                candState.inputText.isEmpty()
                            ) {
                                val engineResult = processCompositionKey(keyCode, mask, tap)
                                val engineHasCandidates = engineResult.candidates.isNotEmpty()
                                if (engineHasCandidates) {
                                    // 引擎自己有反查候选（如 wubi86_pinyin），直接用引擎结果
                                    sendTransformedResult(engineResult)
                                } else {
                                    // 引擎无候选，启动 app 层兜底反查
                                    wubiReverseLookupInput = "z"
                                    service.candidateState.value = service.candidateState.value.copy(
                                        inputText = "z",
                                        preeditText = "z〔拼音〕",
                                        isComposing = true,
                                        candidates = emptyList(),
                                        candidateComments = emptyList(),
                                    )
                                }
                                return@launch
                            }
                        }
                        // ── end 反查 ──────────────────────────────────────────────────────

                        // 非 ASCII 可打印字符（全角符号/中文标点）：直接上屏，不进入 Rime 引擎。
                        // Rime processKey 只接受标准键码，全角键码（如 U+FF0F）无法识别会被静默
                        // 丢弃，导致中文模式下符号面板点击全角字符无输出（与 rime 生态既有行为一致）。
                        if (char.isNotEmpty() && char.any { it.code > 0x7E }) {
                            committedText = char
                            needsUIUpdate = true
                        } else if (isShifted && !isLetter) {
                            if (char.length == 1) {
                                val charCode = char[0].code
                                val processed = service.rimeEngine.processKey(charCode, 0)
                                if (processed) {
                                    val result = service.rimeEngine.getProcessResult(processed)
                                    // commitText 不走 CONFLATED channel：channel 会覆盖丢弃未消费事件，
                                    // 快速打字时中间的 commitText 会被吞（吃键）。
                                    if (result.committedText.isNotEmpty()) {
                                        onEditor { service.commitRimeText(result.committedText, CommitOrigin.RIME_AUTO_COMMIT) }
                                    }
                                    sendTransformedResult(result) { if (service.calculatorEngine.isActive()) updateCalculatorCandidates() }
                                } else {
                                    committedText = char
                                    needsUIUpdate = true
                                }
                            } else {
                                committedText = char
                                needsUIUpdate = true
                            }
                        } else {
                            // 注：T9 数字键不经过此处（T9KeyboardLayout 直接调
                            // controller.onDigitPressed → applyComposition）。
                            // 编码编辑态：宿主把字母插入光标处并 setInput 整串重建——
                            // librime caret 恒在编码末尾，候选始终针对整个编码转换。
                            val editingCaret = service.editingCaretPos
                            val editingInput = if (editingCaret >= 0) service.rimeEngine.getInput() else ""
                            if (!state.isAsciiMode && candState.isComposing && !isShifted &&
                                editingCaret in 0..editingInput.length && editingInput.isNotEmpty()
                            ) {
                                val ch = key.lowercase()[0]
                                val newInput = editingInput.substring(0, editingCaret) + ch +
                                    editingInput.substring(editingCaret)
                                CorrectionPriors.prepareInsert(state.currentSchemaId, editingInput, editingCaret, ch, tap)
                                if (!applyEditingInput(editingInput, newInput, editingCaret + 1)) return@launch
                                sendTransformedResult(service.rimeEngine.getProcessResult(true)) {
                                    if (service.calculatorEngine.isActive()) updateCalculatorCandidates()
                                }
                                return@launch
                            } else {
                                val result = if (isChinese && isLetter && !isShifted) {
                                    processCompositionKey(keyCode, mask, tap)
                                } else service.rimeEngine.processKeyAndGetResult(keyCode, mask)
                            if (result.processed) {
                                if (isShiftedChinese && result.committedText != char) {
                                    service.rimeEngine.clearComposition()
                                    committedText = char
                                    needsUIUpdate = true
                                } else {
                                    val committed = result.committedText
                                    if (state.isAsciiMode && committed.isNotEmpty() && result.inputText.isEmpty() && result.candidates.isEmpty()) {
                                        onEditor { service.englishCorrection.commitLetter(target, committed, pending.englishTap, pending.automaticShift) }
                                        sendTransformedResult(result) { if (service.calculatorEngine.isActive()) updateCalculatorCandidates() }
                                    } else {
                                        if (committed.isNotEmpty()) {
                                            // 五笔连打：满码先攒进候选栏，不逐字上屏
                                            onEditor {
                                                if (!service.appendToChainedBuffer(committed)) {
                                                    service.commitRimeText(
                                                        committed, CommitOrigin.RIME_AUTO_COMMIT,
                                                        partial = result.inputText.isNotEmpty(),
                                                    )
                                                }
                                            }
                                        }
                                        sendTransformedResult(result) { if (service.calculatorEngine.isActive()) updateCalculatorCandidates() }
                                    }
                                }
                            } else {
                                val isAscii = state.isAsciiMode
                                if (!candState.isComposing || isShiftedChinese) {
                                    if (isAscii) {
                                        val text = if (isShifted) char.uppercase() else char.lowercase()
                                        onEditor { service.englishCorrection.commitLetter(target, text, pending.englishTap, pending.automaticShift) }
                                        needsUIUpdate = true
                                    } else {
                                        committedText = char
                                        needsUIUpdate = true
                                    }
                                } else {
                                    val candidateText = if (service.rimeEngine.selectCandidate(0)) {
                                        service.rimeEngine.commit()
                                    } else {
                                        ""
                                    }
                                    committedText = candidateText + char
                                    autoCommitted = candidateText.isNotEmpty()
                                    needsUIUpdate = true
                                }
                            }
                            }
                        }
                    }
                }
            }
            
            if (needsUIUpdate) {
                val result = pendingResult
                val textToCommit = committedText
                if (result != null) {
                    if (textToCommit != null) {
                        onEditor {
                            if (autoCommitted) service.commitRimeText(textToCommit, CommitOrigin.RIME_AUTO_COMMIT)
                            else service.commitKeyText(textToCommit)
                        }
                    }
                    sendTransformedResult(result) {
                        if (service.calculatorEngine.isActive()) {
                            updateCalculatorCandidates()
                        }
                    }
                } else {
                    val capturedInputText = service.rimeEngine.getInput()
                    val capturedCandidates = service.rimeEngine.getCandidatesWithComments()
                    val capturedIsAscii = service.rimeEngine.isAsciiMode()
                    val capturedHasNext = service.rimeEngine.hasNextPage()
                    val capturedHasPrev = service.rimeEngine.hasPrevPage()
                    // 候选词变换（hotPath 插件能力）：内联刷新路径（无 RimeProcessResult），
                    // key-processing 线程同步调用；ascii 场景不变换（调用点语义与 transformFor 一致）
                    val transformed = if (capturedInputText.isNotEmpty() && !capturedIsAscii) {
                        service.candidateTransform.transform(
                            capturedInputText, "", capturedCandidates.toList(), capturedIsAscii
                        )
                    } else {
                        null
                    }
                    val display = service.correctionSession.display(
                        transformed?.candidates ?: capturedCandidates.toList(),
                        transformed?.actions.orEmpty(), capturedInputText,
                        !capturedIsAscii && !capturedHasPrev && textToCommit == null
                    )
                    if (textToCommit != null) {
                        onEditor {
                            if (autoCommitted) service.commitRimeText(textToCommit, CommitOrigin.RIME_AUTO_COMMIT)
                            else service.commitKeyText(textToCommit)
                        }
                    }
                    service.uiEventChannel.trySend {
                        if (!service.isCurrent(target)) return@trySend
                        val pendingEnglish = service.candidateState.value.pendingEnglishText
                        val (filteredTexts, filteredComments) = if (capturedIsAscii) {
                            val filtered = capturedCandidates.filterNot { candidate ->
                                candidate.text.any { it.code in 0x4E00..0x9FFF }
                            }
                            filtered.map { it.text } to filtered.map { it.comment }
                        } else {
                            display.candidates.map { it.text } to display.candidates.map { it.comment }
                        }
                        // 秘密输入框（密码/终端）禁英文联想：联想会泄漏输入前缀，
                        // 回删替换也会破坏受限宿主的输入。NO_SUGGESTIONS 只是宿主
                        // 不要内联补全，候选栏联想仍提供（与退格/applyComposition 路径同口径）。
                        val secret = service.isSecretEditor()
                        service.candidateState.value = service.candidateState.value.copy(
                            inputText = capturedInputText,
                            candidates = filteredTexts,
                            candidateComments = filteredComments,
                            isComposing = capturedInputText.isNotEmpty(),
                            associationCandidates = if (secret || ((capturedIsAscii || !service.isChineseMode) && pendingEnglish.isEmpty())) emptyList() else service.candidateState.value.associationCandidates,
                            isShowingRecentClipboard = false,
                            hasNextPage = capturedHasNext,
                            hasPrevPage = capturedHasPrev,
                            candidateActions = display.actions
                        )
                        if (capturedIsAscii != service.uiState.value.isAsciiMode) {
                            FileLogger.i(XimeInputMethodService.TAG, "keyRouter UI refresh: ascii ${service.uiState.value.isAsciiMode}->$capturedIsAscii")
                        }
                        service.uiState.value = service.uiState.value.copy(isAsciiMode = capturedIsAscii)
                        if (service.calculatorEngine.isActive()) {
                            updateCalculatorCandidates()
                        }
                    }
                }
            }
        }
        service.keyJobs.trySend(job)
    }

    /** 表单/面板执行时的组合态：引擎编码优先（前面的字母刚处理完、候选栏还没刷新时也算在组合）。 */
    private fun hasPanelComposition(): Boolean {
        val cand = service.candidateState.value
        return PanelKeyRouting.hasComposition(service.rimeEngine.getInput(), cand.isComposing, cand.inputText)
    }

    private fun applyEditingInput(input: String, newInput: String, caret: Int): Boolean {
        if (!service.rimeEngine.setInput(newInput)) {
            CorrectionPriors.syncWithComposition(input)
            return false
        }
        service.editingCaretPos = if (newInput.isEmpty()) -1 else caret
        service.editingCaretInput = newInput
        return true
    }

    private fun processCompositionKey(keyCode: Int, mask: Int, tap: CorrectionTap?): RimeProcessResult {
        if (!CorrectionPriors.enabled || KeyTapLogger.sensitiveInput) {
            return service.rimeEngine.processKeyAndGetResult(keyCode, mask)
        }
        val schema = service.uiState.value.currentSchemaId
        val result = service.rimeEngine.processKeyAndGetResult(keyCode, mask) { input ->
            if (keyCode == 0xff08) CorrectionPriors.onDeleteAt(input)
            else CorrectionPriors.prepareInsert(schema, input, input.length, keyCode.toChar(), tap)
        }
        if (!result.processed) CorrectionPriors.syncWithComposition(result.inputText)
        return result
    }

    /** 组合态退格（按键线程）：退格交给 Rime，编码删空就清组合，候选栏经 uiEventChannel 回主线程刷新。 */
    private fun deleteInComposition() {
        val result = processCompositionKey(0xff08, 0, null)
        if (result.inputText.isEmpty()) service.rimeEngine.clearComposition()
        sendTransformedResult(result)
    }

    /** 工具面板输入框的退格 / 空格 / 字符（keyJobs 里执行，按键线程）。 */
    private suspend fun handleToolPanelKey(key: String, isShifted: Boolean, tap: CorrectionTap?) {
        val composing = hasPanelComposition()
        val insert = when {
            key == "delete" -> if (composing) {
                deleteInComposition()
                return
            } else null
            key == "space" -> if (composing && (service.candidateState.value.candidates.isNotEmpty() ||
                    service.rimeEngine.getCandidates().isNotEmpty())
            ) {
                selectCandidateAsync(0)
                return
            } else " "
            // 中文模式：字母进 Rime 拼音组合，候选栏选词后经 commitText 重定向进面板输入框
            key.matches(Regex("[a-zA-Z]")) && !service.uiState.value.isAsciiMode -> {
                val result = processCompositionKey(key.lowercase()[0].code, 0, tap)
                if (result.processed) sendTransformedResult(result)
                return
            }
            else -> if (isShifted) key.uppercase() else key
        }
        onEditor {
            ToolPanelEditTextHolder.editText?.let { et ->
                val start = et.selectionStart.coerceAtLeast(0)
                val end = et.selectionEnd.coerceAtLeast(start)
                if (insert != null) {
                    et.text?.insert(start, insert)
                    try { et.setSelection(start + insert.length) } catch (_: Exception) {}
                } else if (start == end && start > 0) {
                    et.text?.delete(start - 1, start)
                    try { et.setSelection(start - 1) } catch (_: Exception) {}
                } else if (end > start) {
                    et.text?.delete(start, end)
                    try { et.setSelection(start) } catch (_: Exception) {}
                }
            }
        }
    }

    private suspend fun handleEmojiSearchKey(key: String, isShifted: Boolean, generation: Int, tap: CorrectionTap?) {
        val input = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        if (!input.isCurrentSearch(generation) || !service.uiState.value.showEmojiPanel) return
        val hasComposition = service.rimeEngine.getInput().isNotEmpty() || service.candidateState.value.isComposing
        when (key) {
            "delete" -> if (hasComposition) {
                val result = processCompositionKey(0xff08, 0, null)
                input.composingText = result.preeditText.ifEmpty { result.inputText }
                applyEmojiSearchResult(result, generation)
            } else if (input.query.isNotEmpty()) input.query = input.query.dropLast(1)
            "space", "enter", "newline" -> {
                if (hasComposition && service.candidateState.value.candidates.isNotEmpty()) {
                    selectCandidateAsync(0)
                } else if (hasComposition) {
                    input.query += service.rimeEngine.getInput()
                    service.rimeEngine.clearComposition()
                    input.composingText = ""
                    clearEmojiSearchCompositionUi()
                } else if (key == "space") input.query += " "
            }
            "ime_switch" -> {
                service.rimeEngine.clearComposition()
                input.composingText = ""
                clearEmojiSearchCompositionUi()
                service.schemaController.cycleLanguageKey()
            }
            "ime_switch_panel" -> {
                service.rimeEngine.clearComposition()
                input.composingText = ""
                clearEmojiSearchCompositionUi()
                dispatchAsciiSwitch(persist = false)
            }
            "clear_composition", "clear_all" -> {
                service.rimeEngine.clearComposition()
                service.t9PartialSegments.clear()
                input.composingText = ""
                if (key == "clear_all") input.query = ""
                clearEmojiSearchCompositionUi()
            }
            "word_separator" -> if (hasComposition) {
                val result = processCompositionKey(0x27, 0, null)
                if (result.processed) {
                    input.composingText = result.preeditText.ifEmpty { result.inputText }
                    applyEmojiSearchResult(result, generation)
                }
            }
            else -> if (key.length == 1) {
                if (!service.uiState.value.isAsciiMode) {
                    val code = key.lowercase()[0].code
                    val mask = if (isShifted) KeyEvent.META_SHIFT_ON else 0
                    val result = if (!isShifted && code.toChar() in 'a'..'z') {
                        processCompositionKey(code, mask, tap)
                    } else service.rimeEngine.processKeyAndGetResult(code, mask)
                    if (result.processed) {
                        if (result.committedText.isNotEmpty()) input.commitText(result.committedText, generation)
                        applyEmojiSearchResult(result, generation)
                    } else input.query += if (isShifted) key.uppercase() else key
                } else input.query += if (isShifted) key.uppercase() else key
            }
        }
    }

    private suspend fun applyEmojiSearchResult(result: RimeProcessResult, generation: Int) {
        val display = displayFor(result)
        onEditor {
            if (!com.kingzcheung.xime.ui.emoji.EmojiSearchInput.isCurrentSearch(generation)) return@onEditor
            service.sessionController.updateUIWithResult(
                result.copy(candidates = display.candidates.toTypedArray()), display.actions
            )
        }
    }

    internal fun discardEmojiSearchComposition() {
        postRimeJob {
            service.rimeEngine.clearComposition()
            service.t9PartialSegments.clear()
            onEditor {
                service.uiState.value = service.uiState.value.copy(
                    t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                    t9RightCandidateSelectedCount = 0,
                    t9SelectedCandidatePinyin = ""
                )
                clearEmojiSearchCompositionUi()
            }
        }
    }

    private fun clearEmojiSearchCompositionUi() {
        service.candidateState.value = service.candidateState.value.copy(
            inputText = "", preeditText = "", pendingEnglishText = "",
            candidates = emptyList(), candidateComments = emptyList(), expandedCandidates = emptyList(),
            associationCandidates = emptyList(), isComposing = false, candidateActions = emptyList(),
            hasNextPage = false, hasPrevPage = false
        )
        service.keyboardViewModel.setCandidatePageExpanded(false)
    }

    /**
     * 提交当前组合态编码（enter / newline 组合态共用）。
     *
     * T9 模式提交完整预编辑（含 partial commit 累积），非 T9 模式用 RIME input；
     * 提交后清除组合态并结束输入框 composing。
     */
    private suspend fun commitComposingInput(candState: CandidateState, schemaId: String) {
        val isT9 = isT9Schema(schemaId)
        val input = if (isT9) {
            // preedit 是展示形态：可能带声调、方案 prompt，或已被 t9_filter 改写成拼音。
            // 回车上屏的是「半提交片段 + 当前编码」的纯编码：片段直接拼（不去重），
            // 当前编码由 T9CommitText 统一去调、去空格与分词符。
            // 引擎回退成原始数字串时（合成切不出词）不提交编码，避免把数字打上屏；
            // 此时半提交片段仍然照常提交。
            val currentCode = candState.preeditText.takeUnless { it.any { c -> c.isDigit() } }.orEmpty()
            T9CommitText.commitText(service.t9PartialSegments.map { it.text }, currentCode)
        } else {
            service.rimeEngine.getInput()
        }
        if (input.isNotEmpty()) {
            onEditor { service.commitText(input) }
        }
        if (isT9) {
            // 同步清空，避免异步 postRimeJob 延迟导致后续 backspace 拿到旧状态。
            service.t9PartialSegments.clear()
            service.rimeEngine.setInput("")
            service.rimeEngine.clearComposition()
        } else {
            service.rimeEngine.clearComposition()
        }
        onEditor { service.endComposingInputBox() }
    }

    /** 回车类按键收尾：清空候选态（enter / newline 共用），T9 方案额外复位分段选择状态。 */
    private suspend fun resetEnterLikeCandidates(schemaId: String) {
        onEditor {
            service.candidateState.value = service.candidateState.value.copy(
                inputText = "",
                preeditText = "",
                pendingEnglishText = "",
                candidates = emptyList(),
                candidateComments = emptyList(),
                associationCandidates = emptyList(),
                isComposing = false
            )
            if (isT9Schema(schemaId)) {
                service.uiState.value = service.uiState.value.copy(
                    t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                    t9RightCandidateSelectedCount = 0,
                    t9SelectedCandidatePinyin = ""
                )
            }
        }
    }

    /**
     * ascii 切换统一分发（key-processing 协程内执行）。
     *
     * 乐观更新：立即按目标模式切换 UI（主键盘布局/面板字符），不等引擎异步切换，
     * 消除"进入面板/切键盘后才闪变"的可见延迟（引擎切换完成后权威同步，一致则无感）。
     * [persist] 仅决定日志溯源原因（USER_TOGGLE / PANEL_SYNC）；ascii 为会话级
     * 状态，两种来源均不写 user.yaml，收起键盘后回到默认中文。
     */
    private suspend fun dispatchAsciiSwitch(persist: Boolean) {
        val original = service.uiState.value.isAsciiMode
        val optimisticTarget = !original
        val schemaId = service.rimeEngine.getCurrentSchema()
        onEditor {
            service.resetCorrectionFeedback()
            service.uiState.value = service.uiState.value.copy(isAsciiMode = optimisticTarget)
            service.keyboardViewModel.dispatch(
                com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(optimisticTarget, schemaId)
            )
        }
        // 在 key-processing 线程上执行切换：toggleAsciiMode 阻塞等待 rimeLock
        // （部署/维护持锁时排队，完成后自动切换），不在主线程阻塞避免 ANR。
        val t0 = System.nanoTime()
        FileLogger.i(XimeInputMethodService.TAG, "dispatchAsciiSwitch(persist=$persist): ui ascii=${service.uiState.value.isAsciiMode}, thread=${Thread.currentThread().name}")
        val reason = if (persist) AsciiModeController.Reason.USER_TOGGLE else AsciiModeController.Reason.PANEL_SYNC
        // 面板里的中英键同地球键：切换不收起剪贴板一排
        service.languageSwitching = true
        val switched = try {
            service.asciiModeController.switchAscii(reason)
        } finally {
            service.languageSwitching = false
        }
        if (!switched) {
            // 引擎不可用：回滚乐观状态到切换前的原值
            onEditor {
                service.uiState.value = service.uiState.value.copy(isAsciiMode = original)
                service.keyboardViewModel.dispatch(
                    com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(original, schemaId)
                )
            }
        }
        FileLogger.i(XimeInputMethodService.TAG, "dispatchAsciiSwitch handled, total ${(System.nanoTime() - t0) / 1_000_000}ms (queue+rimeLock+main)")
    }

    /**
     * 退格键合并入口（主线程调用）。
     *
     * 同一批次只保持一个排队任务，重复请求由 [deleteBatch] 合并。
     * 抬手或其他按键固定批次边界，补发请求在边界前排空。
     */
    private var firstDeleteTime: Long? = null
    private var lastDeleteTime = 0L

    internal fun handleDeleteKey(target: EditorTarget = service.captureEditor(), repeated: Boolean = false) {
        // 五笔连打：先删候选栏里攒着的字，删空后才落进常规退格（也避免触发删除会话记账）
        if (service.deleteChainedLast()) {
            service.uiState.value = service.uiState.value.copy(
                // 触发一次候选栏重绘（缓冲已由 deleteChainedLast 内部刷新）
                voiceRecognizedText = service.uiState.value.voiceRecognizedText,
            )
            return
        }
        val longPress = repeated
        deleteBatch.request { ticket -> launchDeleteJob(ticket, target, longPress) }
    }

    private val deleteBatch = DeleteKeyBatch()

    private fun launchDeleteJob(ticket: Long, target: EditorTarget, longPress: Boolean = false) {
        val job = service.serviceScope.launch(
            service.keyProcessingDispatcher + service.queuedEditor.asContextElement(target), start = CoroutineStart.LAZY,
        ) {
            try {
                if (service.isCurrent(target)) processDeleteKey(target.session, longPress)
            } catch (t: Throwable) {
                FileLogger.e(XimeInputMethodService.TAG, "processDeleteKey failed", t)
            } finally {
                deleteBatch.complete(ticket) { nextTicket -> launchDeleteJob(nextTicket, target, longPress = true) }
            }
        }
        service.keyJobs.trySend(job)
    }

    internal fun cancelDeleteBatch() {
        firstDeleteTime = null
        deleteBatch.cancel()
    }

    internal fun finishDeleteBatch(invalidateUndo: Boolean = false) {
        val session = service.editorUndoSession
        val time = lastDeleteTime
        val first = firstDeleteTime ?: time
        firstDeleteTime = null
        deleteBatch.boundary { pending ->
            postRimeJob {
                if (session != service.editorUndoSession) return@postRimeJob
                repeat(pending) { processDeleteKey(session, longPress = true) }
                onEditor {
                    if (session != service.editorUndoSession) return@onEditor
                    service.finishDeleteSession(time, first)
                    if (invalidateUndo) service.invalidateEditorUndo()
                }
            }
        }
    }

    /** 单次退格处理（service.keyProcessingDispatcher 上执行）。 */
    internal suspend fun processDeleteKey(session: Long, longPress: Boolean = false) {
        if (session != service.editorUndoSession) return
        if (onEditor {
                val target = service.captureEditor()
                val undo = service.englishCorrection.undo(target, longPress)
                service.typingAnalytics.delete(target, longPress, if (undo) "undo_en_autocorrect" else "edit")
                undo
            }) return
        onEditor {
            if (session != service.editorUndoSession) return@onEditor
            service.predictionManager.deleteStarted()
            service.beginDeleteSession(longPress)
        }
        if (session != service.editorUndoSession) return
        // 快捷发送表单显示：退格按焦点路由到表单内 EditText（与单击退格同一路径），不进入 Rime
        if (service.uiState.value.showQuickSendForm) {
            onEditor {
                if (session != service.editorUndoSession) return@onEditor
                service.deleteInQuickSendForm()
            }
            return
        }
        val candState = service.candidateState.value
        // 会话日志：退格前输入串（用于识别"回删重打"纠错对）
        KeyTapLogger.recordDelete(candState.inputText.length, candState.pendingEnglishText.length)
        // 退格改变输入上下文：使在途的联想预测结果失效，防止过期结果迟到回填
        // associationCandidates，导致长按退格删除时候选栏在"联想词↔空"之间闪动。
        service.predictionManager.invalidatePendingPredictions()
        // 计算器模式：追踪退格
        service.calculatorEngine.handleDelete()
        updateCalculatorCandidates()

        // 数字/符号键盘：直接发送系统退格，不经过 Rime
        // 防止 T9 残留状态被 Rime 退格修改导致 UI 不一致
        val layoutState = service.keyboardViewModel.keyboardState.value
        if (layoutState is KeyboardLayoutState.Number || layoutState is KeyboardLayoutState.Symbol) {
            onEditor {
                if (session != service.editorUndoSession) return@onEditor
                service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            }
        } else when {
            // 0. 五笔 z 键反查模式退格
            wubiReverseLookupInput.isNotEmpty() -> {
                val newRl = wubiReverseLookupInput.dropLast(1)
                wubiReverseLookupInput = newRl
                if (newRl.isEmpty()) {
                    // 退出反查模式
                    service.candidateState.value = service.candidateState.value.copy(
                        inputText = "",
                        preeditText = "",
                        isComposing = false,
                        candidates = emptyList(),
                        candidateComments = emptyList(),
                    )
                } else {
                    val pinyinQuery = newRl.substring(1)
                    val showCode = SettingsPreferences.isWubiReverseLookupShowCode(service)
                    val results = if (pinyinQuery.isEmpty()) emptyArray()
                        else service.rimeEngine.bypassLookup(pinyinQuery, 50)
                    service.candidateState.value = service.candidateState.value.copy(
                        inputText = newRl,
                        preeditText = "$newRl〔拼音〕",
                        candidates = results.map { it.text },
                        candidateComments = results.map { if (showCode) it.comment else "" },
                    )
                }
            }
            // 1. 英文待处理文本：逐个删除字符，重新加载联想
            candState.pendingEnglishText.isNotEmpty() -> {
                onEditor {
                    service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                    service.englishCorrection.deleted(service.captureEditor(), longPress)
                }
            }

            candState.isComposing || candState.inputText.isNotEmpty() ||
                (service.uiState.value.currentSchemaId == "rime_ice" && service.rimeEngine.getInput().isNotEmpty()) -> {
                val editingCaret = service.editingCaretPos
                if (editingCaret == 0) return
                val editingInput = if (editingCaret > 0) service.rimeEngine.getInput() else ""
                if (editingCaret > 0 && editingInput.length >= editingCaret) {
                    // 编码编辑态：宿主删除光标前字符并 setInput 整串重建——librime caret
                    // 恒在编码末尾，候选始终针对整个编码转换（光标只是编辑位置）
                    val newInput = editingInput.removeRange(editingCaret - 1, editingCaret)
                    CorrectionPriors.onDeleteAt(editingInput, editingCaret - 1)
                    if (!applyEditingInput(editingInput, newInput, editingCaret - 1)) return
                    val result = service.rimeEngine.getProcessResult(true)
                    if (result.inputText.isEmpty()) {
                        service.rimeEngine.clearComposition()
                        service.editingCaretPos = -1
                    }
                    if (session != service.editorUndoSession) return
                    sendTransformedResult(result, editorSession = session) { if (service.calculatorEngine.isActive()) updateCalculatorCandidates() }
                } else {
                    val result = processCompositionKey(0xff08, 0, null)
                    if (result.inputText.isEmpty()) {
                        service.rimeEngine.clearComposition()
                        // T9 部分提交：剩余编码删完后，已上屏/ composing 的部分候选词无法用
                        // RIME 退格删除，会一直卡在候选栏。这里撤销最近一次部分提交：
                        // 清空 composing 区域（或删除上屏文本）并从累积列表移除。
                        if (service.t9PartialSegments.isNotEmpty()) {
                            val len = service.t9PartialSegments.last().text.length
                            onEditor {
                                if (session != service.editorUndoSession) return@onEditor
                                if (service.preeditInInputBox()) {
                                    service.endComposingInputBox()
                                } else {
                                    service.deleteBeforeCursor(len)
                                }
                            }
                            if (session != service.editorUndoSession) return
                            // 半提交未调频，仅撤销显示段。
                            service.t9PartialSegments.removeLastOrNull()
                        }
                    }
                    if (session != service.editorUndoSession) return
                    sendTransformedResult(result, editorSession = session) { if (service.calculatorEngine.isActive()) updateCalculatorCandidates() }
                }
            }

            // 3. 联想词或剪贴板：仅清空候选栏，不回删已上屏字符
            (!candState.associationOrigin.personal && candState.associationCandidates.isNotEmpty()) ||
                candState.isShowingRecentClipboard -> {
                if (session != service.editorUndoSession) return
                if (candState.isShowingRecentClipboard) service.closeClipboardRow()
                service.candidateState.value = service.candidateState.value.copy(
                    candidates = emptyList(),
                    candidateComments = emptyList(),
                    associationCandidates = emptyList(),
                    isShowingRecentClipboard = false
                )
                // 选词结束（无候选/联想）时收起展开页。
                service.maybeCollapseCandidatePage()
            }

            // 4. 无候选也无编码：直接回删已上屏文本
            else -> {
                service.predictionManager.deleteLastChar()

                onEditor {
                    if (session != service.editorUndoSession) return@onEditor
                    service.sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
                }

                service.candidateState.value = service.candidateState.value.copy(
                    candidates = emptyList(),
                    candidateComments = emptyList(),
                    associationCandidates = emptyList(),
                    isShowingRecentClipboard = false
                )
                // 选词结束（无候选/联想）时收起展开页。
                service.maybeCollapseCandidatePage()
            }
        }
    }

    /**
     * Posts a rime operation to [keyJobs] for sequential execution.
     * Ensures no interleaving with key processing.
     */
    internal fun postRimeJob(
        target: EditorTarget = service.captureEditor(), block: suspend CoroutineScope.() -> Unit,
    ) {
        val search = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        val searchGeneration = search.generation.takeIf { search.searchMode }
        val job = service.serviceScope.launch(
            service.keyProcessingDispatcher + service.queuedEditor.asContextElement(target), start = CoroutineStart.LAZY,
        ) {
            if (!service.isCurrent(target)) return@launch
            if (searchGeneration != null && !search.isCurrentSearch(searchGeneration)) return@launch
            searchCommitGeneration = searchGeneration
            try {
                block()
            } finally {
                searchCommitGeneration = null
            }
        }
        service.keyJobs.trySend(job)
    }

    private fun postCandidateJob(
        target: EditorTarget,
        snapshot: CandidateSnapshot,
        deleting: Boolean = false,
        expectedText: String? = null,
        apply: suspend (Int) -> Unit,
    ) {
        postRimeJob(target) {
            val engine = service.rimeEngine
            val engineIndex = snapshot.verifiedIndex(
                service.candidateState.value, engine.getInput(),
                page = { engine.getCandidates().asList() },
                globalText = { engine.getAllCandidates(it + 1).getOrNull(it)?.text },
                deleting = deleting, expectedText = expectedText,
            )
            if (!service.isCurrent(target)) return@postRimeJob
            if (engineIndex == null || !snapshot.matches(service.candidateState.value)) {
                onEditor { service.updateUI() }
                return@postRimeJob
            }
            apply(engineIndex)
        }
    }

    suspend fun selectCandidateAsync(
        index: Int,
        expandedCandidate: RimeCandidate? = null,
        state: CandidateState = service.candidateState.value,
        verifiedIndex: Int? = null,
        source: String = "tap",
    ) {
        val target = service.captureEditor()
        if (!service.isCurrent(target)) return
        if (service.glidePreviewActive) return // 抬手后的正式候选才能确认上屏。
        val session = service.editorUndoSession
        // 展开页点选（expandedCandidate 非空）：取词/注释以展开页显示的同一份
        // 全量列表为准（所见即所得）。index 是全量索引，不得用于索引引擎当前页的
        // candidates/candidateComments——部分选拼音（SELECTION 态）或候选超页时
        // 两列表错位，全局索引套在当前页上会取错词（如点长词只上屏另一短词）。
        // 插件候选 actions 按页内索引记录，展开页索引同样不适用，直接跳过检测。
        val pendingAction = if (expandedCandidate == null) {
            state.candidateActions.getOrNull(index)
        } else {
            null
        }
        if (pendingAction != null && pendingAction.isPluginCandidate) {
            // 防御：中英/方案切换后引擎组合已清空但 candidateState 残留旧候选+actions，
            // 此时点选必须回落原生路径（引擎侧 selectCandidate 失败自动防呆，与旧行为一致），
            // 否则残留插件候选会绕过引擎校验直接上屏。
            val engineHasComposition = service.rimeEngine.getInput().isNotEmpty() ||
                service.rimeEngine.getCandidates().isNotEmpty()
            if (!engineHasComposition && verifiedIndex != null) {
                onEditor { service.updateUI() }
                return
            }
            if (engineHasComposition) {
                service.typingAnalytics.zhPick(target, state, index, source)
                commitPluginCandidate(
                    pendingAction.commitText, pendingAction.glideConfirmed, pendingAction.correctionAlternative,
                    state.correctionPick(index),
                )
                return
            }
        }

        val selectedCandidate = expandedCandidate?.text ?: state.candidates.getOrNull(index)

        val isT9 = isT9Schema(service.uiState.value.currentSchemaId)
        val candidatePinyin = if (isT9) {
            expandedCandidate?.comment?.takeIf { it.isNotEmpty() }
                ?: state.candidateComments.getOrNull(index)
        } else {
            null
        }

        // 在 RIME 真正 select/commit 之前，先同步通知 T9 控制器消费数字。
        // 控制器返回 true 表示输入序列已被该候选词完整消费，服务层应视为 full commit。
        // 传入候选文本用于 C++ (comment, text) 双条件精确定位（注释歧义防错码）。
        val candidateTextLength = selectedCandidate?.length ?: 0
        val fullyConsumed = if (isT9) {
            service.keyboardCallbacks?.onT9RightCandidateWillBeSelected?.invoke(candidatePinyin, selectedCandidate, candidateTextLength) ?: false
        } else {
            false
        }

        // T9：跳过 service.rimeEngine.selectCandidate，消费已由 T9 处理器（t9_processor）
        // 独立完成。selectCandidate 会遗留 [confirmed, phony] 残留 composition 状态，
        // 导致后续 forceSendToRime 的 setInput 无法正常重建候选项（对齐 main 分支）。
        // 非 T9 才调用 selectCandidate，并用 resolveRimeCandidateIndex 修正候选 index，
        // 避免 UI 候选被过滤/重排后上屏错词。
        if (!service.isCurrent(target)) return
        var rimeIndex = index
        val selectRimeOk = if (isT9) {
            true
        } else {
            rimeIndex = verifiedIndex ?: if (pendingAction != null && pendingAction.engineIndex >= 0) {
                // 变换映射记录的引擎候选索引（比按显示文本回查更准）
                pendingAction.engineIndex
            } else if (selectedCandidate != null) {
                resolveRimeCandidateIndex(index, selectedCandidate, service.rimeEngine.getCandidates().toList())
            } else {
                index
            }
            service.rimeEngine.selectCandidate(rimeIndex)
        }
        if (!selectRimeOk) {
            // 引擎拒绝该索引（通常是界面候选与引擎当前页不一致）：刷新候选让两者重新对齐，
            // 而不是静默无反应（用户会表现为"点候选没反应"）
            FileLogger.w(
                XimeInputMethodService.TAG,
                "selectCandidateAsync: engine rejected index=$index text=$selectedCandidate, refresh UI",
            )
            service.updateUI()
            return
        }

        // T9：跳过 service.rimeEngine.commit()，用用户点选的 selectedCandidate 作为权威上屏文本。
        if (!service.isCurrent(target)) return
        service.typingAnalytics.zhPick(target, state, index, source)
        val committedText = if (isT9) "" else service.rimeEngine.commit()
        // T9 模式下 fullyConsumed 是判断 full/partial commit 的唯一权威：
        // 当控制器明确 partial commit 时，即使 RIME commit() 返回非空文本
        // （RIME 内部做了 partial commit），也不应走 full commit 路径。
        val isFullCommit = if (isT9) {
            fullyConsumed && selectedCandidate != null
        } else {
            committedText.isNotEmpty()
        }
        if (isFullCommit) {
            // T9 full commit：以用户点选的候选词文本为权威上屏文本；
            // 非 T9 仍用 RIME committedText（可能含简繁转换等处理）。
            val textToMerge = if (isT9 && selectedCandidate != null) {
                selectedCandidate
            } else if (committedText.isNotEmpty()) {
                committedText
            } else {
                selectedCandidate!!
            }
            // T9 full commit：partial commit 累积文本（未单独上屏，只存在于
            // service.t9PartialSegments 的 composing 区）与本次上屏文本是独立词，必须拼接，
            // 不能去重（mergePartialCommitText 仅用于显示，会吞掉重复的词）。
            // 但若点击的是 partial 词本身（RIME 无菜单、候选栏显示的就是 partial 词，
            // 无拼音注释 candidatePinyin==null），则只提交累积的 partial 文本，避免重复。
            val partialTexts = service.t9PartialSegments.map { it.text }
            val fullCommitText = if (isT9 && partialTexts.isNotEmpty()) {
                if (candidatePinyin == null) {
                    partialTexts.joinToString("")
                } else {
                    partialTexts.joinToString("") + textToMerge
                }
            } else {
                textToMerge
            }
            // 调频拼音与上屏文本同源：partial 累积拼音 + 当前候选拼音（如 "ji hu a"）。
            val fullCommitPinyin = buildString {
                service.t9PartialSegments.forEachIndexed { i, seg ->
                    if (i > 0) append(' ')
                    append(seg.pinyin)
                }
                if (candidatePinyin != null) {
                    if (isNotEmpty()) append(' ')
                    append(candidatePinyin)
                }
            }
            val samples = if (!isT9 && !state.hasPrevPage && selectedCandidate == fullCommitText &&
                state.candidateComments.none { it.isCorrectionComment() } && !service.uiState.value.isAsciiMode &&
                service.canLearn(target)
            ) CorrectionPriors.cleanTaps(state.inputText) else emptyList()
            val (written, canMemorize) = onEditor {
                val input = service.candidateState.value.inputText
                val segments = if (isT9 && partialTexts.isNotEmpty()) {
                    if (candidatePinyin == null) partialTexts else partialTexts + textToMerge
                } else listOf(fullCommitText)
                val origin = when {
                    isT9 -> CommitOrigin.T9_SELECTED
                    pendingAction?.glideConfirmed == true -> CommitOrigin.GLIDE_CONFIRMED
                    else -> CommitOrigin.RIME_SELECTED
                }
                val wrote = service.commitRimeText(
                    fullCommitText, origin, segments, target,
                    correctionPick = if (isT9) null else state.correctionPick(index)
                )
                if (!service.isCurrent(target)) return@onEditor false to false
                if (wrote) com.kingzcheung.xime.glide.GlideTraceRecorder.labelConfirmed(
                    service.glideLastTraceId(), fullCommitText, input, service.canLearn(target),
                )
                service.t9PartialSegments.clear()
                // 编码已随候选整串上屏：退出编码编辑态（光标复位到末尾语义）
                service.editingCaretPos = -1
                service.editingCaretInput = ""
                service.candidateState.value = service.candidateState.value.copy(
                    inputText = "",
                    preeditText = "",
                    candidates = emptyList(),
                    candidateComments = emptyList(),
                    isComposing = false,
                    hasNextPage = false,
                    hasPrevPage = false,
                    candidateActions = emptyList(),
                    isShowingRecentClipboard = false
                )
                service.clearGlideSession()
                service.uiState.value = service.uiState.value.copy(
                    t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                    t9RightCandidateSelectedCount = 0,
                    t9SelectedCandidatePinyin = ""
                )
                wrote to (isT9 && wrote && service.canLearn(target))
            }
            if (samples.isNotEmpty() && service.isCurrent(target) && service.canLearn(target)) {
                val original = isConfirmedOriginal(
                    written, KeyTapLogger.sensitiveInput || !service.canLearn(target),
                    service.uiState.value.currentSchemaId, fullCommitText, rimeIndex
                ) { count -> service.rimeEngine.bypassLookup(state.inputText, count) }
                if (original && service.isCurrent(target) && service.canLearn(target)) {
                    CorrectionPriors.learnConfirmed(samples)
                }
            }
            // 用户词典调频：记忆实际上屏文本（后台线程，rimeLock 保护）。
            if (isT9 && canMemorize && service.canLearn(target) &&
                fullCommitText.isNotEmpty() && fullCommitPinyin.isNotEmpty()
            ) {
                service.rimeEngine.t9Memorize(fullCommitText, fullCommitPinyin)
            }
            // T9 跳过了 service.rimeEngine.commit()，需显式清除 RIME composition，
            // 防止残留状态影响后续输入（在 service.keyProcessingDispatcher 上执行）。
            if (isT9 && service.isCurrent(target)) service.rimeEngine.clearComposition()
        } else {
            onEditor {
                if (isT9) {
                    // partial commit：累积候选文本与拼音，供合并显示与 full commit 调频拼接。
                    if (selectedCandidate != null) {
                        service.t9PartialSegments.add(T9PartialSegment(selectedCandidate, candidatePinyin ?: ""))
                    }
                    // 保留状态字段，供 UI 层感知右侧选词事件
                    service.uiState.value = service.uiState.value.copy(
                        t9RightCandidateSelectedCount = service.uiState.value.t9RightCandidateSelectedCount + 1,
                        t9SelectedCandidatePinyin = candidatePinyin ?: ""
                    )
                    // RIME composition 未被 selectCandidate 修改（已跳过），
                    // 直接发送剩余数字到 RIME 重建 composition。
                    // 候选栏由 forceSendToRime 异步 post 刷新；此处不可同步调 updateUI，
                    // 否则与 refreshOnBackground 竞争 rimeLock，空数据覆盖候选栏。
                    service.keyboardCallbacks?.onT9ForceSendToRime?.invoke()
                } else {
                    CorrectionPriors.syncWithComposition(service.rimeEngine.getInput(), partialCommit = true)
                    // 非 T9 非 full commit（确认段未覆盖全部输入）：选词动作已结束
                    // 编辑会话，复位编码编辑态（displayCaretOffset 亦会失同步自愈兜底）
                    service.editingCaretPos = -1
                    service.editingCaretInput = ""
                    service.updateUI()
                }
            }
        }
    }

    /**
     * 插件候选直接上屏（所见即所得）：不经引擎 select/commit。
     * 先上屏并清空候选状态（与 enter 提交分支同序），再清引擎组合态。
     */
    private suspend fun commitPluginCandidate(
        text: String, glideConfirmed: Boolean = false, correctionAlternative: Boolean = false,
        pick: CorrectionPick? = null,
    ) {
        val target = service.captureEditor()
        if (correctionAlternative && (pick == null || pick.code != service.rimeEngine.getInput() ||
                pick.text != text || !service.correctionSession.canCommit(target, pick))
        ) {
            if (service.isCurrent(target)) service.updateUI()
            return
        }
        onEditor {
            if (!service.isCurrent(target)) return@onEditor
            val input = service.candidateState.value.inputText
            val origin = when {
                glideConfirmed -> CommitOrigin.GLIDE_CONFIRMED
                correctionAlternative -> CommitOrigin.RIME_SELECTED
                else -> CommitOrigin.PLUGIN
            }
            val wrote = service.commitRimeText(
                text, origin, target = target, correctionPick = pick.takeIf { correctionAlternative }
            )
            if (!service.isCurrent(target)) return@onEditor
            if (wrote) com.kingzcheung.xime.glide.GlideTraceRecorder.labelConfirmed(
                service.glideLastTraceId(), text, input, service.canLearn(target),
            )
            service.clearGlideSession()
            service.candidateState.value = service.candidateState.value.copy(
                inputText = "",
                preeditText = "",
                candidates = emptyList(),
                candidateComments = emptyList(),
                associationCandidates = emptyList(),
                pendingEnglishText = "",
                isComposing = false,
                isShowingRecentClipboard = false,
                hasNextPage = false,
                hasPrevPage = false,
                candidateActions = emptyList()
            )
            // T9：清 partial 累积与左栏状态（与引擎候选 full commit 同款清理，
            // 防残留 partial 混入下一轮 preedit / 左侧面板残留）
            service.t9PartialSegments.clear()
            service.uiState.value = service.uiState.value.copy(
                t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                t9RightCandidateSelectedCount = 0,
                t9SelectedCandidatePinyin = ""
            )
        }
        service.rimeEngine.clearComposition()
    }
    
    /**
     * 输入态判定（clear_all 与 undo_clear 共用）。
     *
     * 输入态 = 存在未上屏内容：RIME 组合（candidateState 派生字段）或英文输入
     *（pendingEnglishText 非空——英文按键不经 RIME，故 inputText/preeditText/isComposing 恒空，
     * 漏判会让 clear_all 把 composing 区文本与 pendingEnglishText 重复拼接）
     * 或 T9 partial 累积。
     * 不能用 RIME getInput()——tryLocked 锁竞争时静默返回空，会误判空闲态。
     */
    private fun hasInputState(candState: CandidateState): Boolean =
        candState.isComposing ||
            candState.inputText.isNotEmpty() ||
            candState.preeditText.isNotEmpty() ||
            candState.pendingEnglishText.isNotEmpty() ||
            service.t9PartialSegments.isNotEmpty()

    /**
     * 清空输入态（预编辑/候选/联想/partial 累积/计算器），不动已上屏文本。
     * 供 clear_composition 与 clear_all 输入态分支共用。
     *
     * 显式清 preeditText（与提交路径"残留根治"一致），不依赖 updateUI 自愈；
     * 输入框模式清 composing 区；T9 方案重置左侧候选区（其他键盘无左栏，跳过）。
     */
    private suspend fun clearInputStateForKeys(keepClipboardRow: Boolean = false) {
        wubiReverseLookupInput = ""
        service.calculatorEngine.clear()
        updateCalculatorCandidates()
        service.t9PartialSegments.clear()
        service.rimeEngine.clearComposition()
        service.candidateState.value = service.keepClipboardRow(service.candidateState.value.copy(
            candidates = emptyList(),
            candidateComments = emptyList(),
            associationCandidates = emptyList(),
            pendingEnglishText = "",
            inputText = "",
            preeditText = "",
            isComposing = false,
            isShowingRecentClipboard = false
        ), switching = keepClipboardRow)
        if (service.preeditInInputBox()) {
            onEditor { service.endComposingInputBox() }
        }
        if (isT9Schema(service.uiState.value.currentSchemaId)) {
            service.uiState.value = service.uiState.value.copy(
                t9ResetSignal = service.uiState.value.t9ResetSignal + 1,
                t9RightCandidateSelectedCount = 0,
                t9SelectedCandidatePinyin = ""
            )
        }
    }

    /**
     * 更新计算器候选栏显示
     * 显示两个候选：
     * - index 0: 计算结果（如 "2"），点击直接替换为结果
     * - index 1: 带公式的结果（如 "1+1=2"），点击显示公式和结果
     */
    internal fun updateCalculatorCandidates() {
        val candidate = service.calculatorEngine.getCandidate()
        val result = service.calculatorEngine.getResult()
        service.candidateState.value = if (candidate != null && result.isNotEmpty()) {
            service.candidateState.value.copy(
                candidates = listOf(result, candidate),
                candidateComments = emptyList()
            )
        } else {
            // 如果计算器之前有显示但现在已清除，也要清空候选栏（剪贴板一排除外）
            val cs = service.candidateState.value
            if (ClipboardRow.calculatorClearsCandidates(
                    cs.candidates.isNotEmpty(), service.calculatorEngine.isActive(), cs.isShowingRecentClipboard
                )) {
                service.candidateState.value.copy(
                    candidates = emptyList(),
                    candidateComments = emptyList()
                )
            } else {
                service.candidateState.value
            }
        }
    }

    internal fun selectCandidate(index: Int) {
        if (!service.candidateState.value.isShowingRecentClipboard ||
            service.recentClipboardItemsState.value.getOrNull(index)?.isImage != true
        ) service.textCommit.onNonImageInput()
        val target = service.captureEditor()
        service.composeViewRef?.let { service.feedbackManager.performKeyPressEffect(view = it) }

        // 五笔 z 键反查模式：直接上屏 bypassLookup 结果，不经引擎
        if (wubiReverseLookupInput.isNotEmpty()) {
            val text = service.candidateState.value.candidates.getOrNull(index) ?: return
            wubiReverseLookupInput = ""
            service.serviceScope.launch(Dispatchers.Main + service.queuedEditor.asContextElement(target)) {
                if (!service.isCurrent(target)) return@launch
                service.commitText(text)
                service.candidateState.value = service.candidateState.value.copy(
                    inputText = "",
                    preeditText = "",
                    isComposing = false,
                    candidates = emptyList(),
                    candidateComments = emptyList(),
                )
            }
            return
        }

        // 计算器模式（仅在数字/常用符号键盘下生效，防止状态残留导致其他键盘候选词点击异常）
        val layoutState = service.keyboardViewModel.keyboardState.value
        val isCalculatorKeyboard = layoutState is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.Number
                || layoutState is com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState.CommonSymbol
        if (service.calculatorEngine.isActive() && isCalculatorKeyboard) {
            val result = service.calculatorEngine.getResult()
            val expression = service.calculatorEngine.getExpression()
            val formulaResult = service.calculatorEngine.getFormulaResult()
            if (result.isNotEmpty() && expression.isNotEmpty()) {
                val textToCommit: String
                // index 0: 纯结果（如 "2"）
                // index 1: 公式结果（如 "1+1=2"）
                textToCommit = when (index) {
                    0 -> result
                    1 -> formulaResult
                    else -> ""
                }
                if (textToCommit.isNotEmpty()) {
                    service.calculatorEngine.clear()
                    service.serviceScope.launch(Dispatchers.Main + service.queuedEditor.asContextElement(target)) {
                        if (!service.isCurrent(target)) return@launch
                        service.predictionManager.resetContext()
                        val ic = target.connection
                        if (ic != null) {
                            // 删除表达式 + 提交结果：净光标位移 = 结果长度 - 表达式长度
                            service.noteSelfWriteCaretDelta(textToCommit.length - expression.length)
                            // 删除输入框中已键入的表达式
                            if (!ic.deleteSurroundingText(expression.length, 0) || !service.isCurrent(target)) return@launch
                            if (ic.commitText(textToCommit, textToCommit.length)) {
                                service.typingAnalytics.commit(target, textToCommit, "calculator")
                            }
                        }
                        service.candidateState.value = CandidateState()
                    }
                }
            }
            return
        }
        
        if (service.candidateState.value.isShowingRecentClipboard && index >= 0 && index < service.recentClipboardItemsState.value.size) {
            // 文本与图片共用同一候选索引空间：图片走"commitContent 直插 → 失败落系统剪贴板"链路
            val item = service.recentClipboardItemsState.value[index]
            service.textCommit.selectClipboardCard(item)
        } else {
            val snapshot = CandidateSnapshot(service.candidateState.value, index)
            postCandidateJob(target, snapshot) { engineIndex ->
                selectCandidateAsync(index, state = snapshot.state, verifiedIndex = engineIndex)
            }
        }
    }

    /**
     * 长按候选删除自造词（键盘无关，T9/全键盘通用）。
     * 标准 C API delete_candidate_on_current_page：librime 对 userdb 词条
     * 做 tombstone 标记（UpdateEntry -1），对非用户词由 rime 侧自行判定。
     * 显示索引经 resolveRimeCandidateIndex 映射回引擎原始索引（插件候选
     * 注入会使两者错位，与 selectCandidateAsync 同口径），删除后刷新候选。
     */
    internal fun deleteCandidate(
        displayIndex: Int,
        expectedText: String? = null,
        state: CandidateState = service.candidateState.value,
        target: EditorTarget = service.captureEditor(),
    ) {
        val snapshot = CandidateSnapshot(state, displayIndex)
        postCandidateJob(target, snapshot, deleting = true, expectedText = expectedText) { engineIndex ->
            val text = state.candidates[displayIndex]
            val ok = service.rimeEngine.deleteCandidateOnCurrentPage(engineIndex)
            FileLogger.i(
                XimeInputMethodService.TAG,
                "DeleteCandidate: text='$text' display=$displayIndex engine=$engineIndex ok=$ok"
            )
            if (ok) {
                onEditor {
                    service.updateUI()
                }
            }
        }
    }
    
    internal fun pageDown() {
        postRimeJob {
            service.rimeEngine.pageDown()
            onEditor {
                service.updateUI()
            }
        }
    }
    
    internal fun pageUp() {
        postRimeJob {
            service.rimeEngine.pageUp()
            onEditor {
                service.updateUI()
            }
        }
    }

    /**
     * 候选展开页点选：按跨页全局索引选词（select_candidate，区别于候选栏的
     * 当前页内索引 select_candidate_on_current_page）。
     *
     * 关键：rime 的 select 只是把候选放进内部 commit 缓冲，宿主必须再调
     * [RimeEngine.commit]（get_commit）拉取文本并自行上屏——只刷新 composition
     * 拿不到上屏内容（编码已消费、字却丢失，即此前"展开页点选无法上屏"的根因）。
     */
    internal fun selectCandidateGlobal(globalIndex: Int) {
        service.textCommit.onNonImageInput()
        val target = service.captureEditor()
        // 点选震动反馈与候选栏同源（performKeyPressEffect），保证手感一致
        service.composeViewRef?.let { service.feedbackManager.performKeyPressEffect(view = it) }
        // 入队前先按全局索引取全量候选：调用线程读到的 expandedCandidates 正是
        // UI 渲染的同一份列表；入队后再取可能被编码刷新清空/重建而扑空
        val state = service.candidateState.value
        val expandedCandidate = state.expandedCandidates.getOrNull(globalIndex)
        // 外部候选（智能纠错）：不属于实时会话候选页，直接上屏其文本并清空组合，
        // 不能走 select_candidate(globalIndex)（会选到引擎侧同序号候选）。
        val snapshot = CandidateSnapshot(state, globalIndex, expanded = true)
        postCandidateJob(target, snapshot) { engineIndex ->
            val action = snapshot.action
            if (action != null && action.isPluginCandidate) {
                service.typingAnalytics.zhPick(target, state, globalIndex, "expanded_page")
                commitPluginCandidate(
                    action.commitText, action.glideConfirmed, action.correctionAlternative,
                    state.correctionPick(globalIndex, expanded = true)
                )
                return@postCandidateJob
            }
            // T9 方案的选词消费由 t9_processor 独立完成，直接调引擎 select 会
            // 遗留 [confirmed, phony] 残留组合态（见 selectCandidateAsync 注释），
            // 降级走候选栏同款路径；取词/注释必须用展开页同一份全量候选——
            // 全局索引与引擎当前页列表错位时会取错词/丢字
            if (isT9Schema(service.uiState.value.currentSchemaId)) {
                selectCandidateAsync(globalIndex, expandedCandidate, state, engineIndex, "expanded_page")
                return@postCandidateJob
            }
            val ok = service.rimeEngine.selectCandidateByGlobalIndex(engineIndex)
            FileLogger.i(
                "ImeKeyRouter",
                "selectCandidateGlobal: index=$globalIndex ok=$ok"
            )
            if (!ok || !service.isCurrent(target)) return@postCandidateJob
            service.typingAnalytics.zhPick(target, state, globalIndex, "expanded_page")

            val committedText = service.rimeEngine.commit()
            if (committedText.isNotEmpty()) {
                onEditor {
                    service.commitRimeText(
                        committedText, target = target, correctionPick = state.correctionPick(globalIndex, expanded = true)
                    )
                    if (!service.isCurrent(target)) return@onEditor
                    service.candidateState.value = service.candidateState.value.copy(
                        inputText = "",
                        preeditText = "",
                        candidates = emptyList(),
                        candidateComments = emptyList(),
                        isComposing = false,
                        hasNextPage = false,
                        hasPrevPage = false,
                        isShowingRecentClipboard = false,
                        expandedCandidates = emptyList(),
                        expandedActions = emptyList()
                    )
                }
            } else {
                CorrectionPriors.syncWithComposition(service.rimeEngine.getInput(), partialCommit = true)
                // 引擎未产生 commit（选中后继续组句的多段场景）：刷新组合态
                onEditor {
                    service.updateUI()
                }
            }
        }
    }

    /** 候选展开页长按删除自造词：按跨页全局索引删除，删除后重拉全量候选 */
    internal fun deleteCandidateGlobal(
        globalIndex: Int,
        expectedText: String? = null,
        state: CandidateState = service.candidateState.value,
        target: EditorTarget = service.captureEditor(),
    ) {
        val snapshot = CandidateSnapshot(state, globalIndex, expanded = true)
        postCandidateJob(target, snapshot, deleting = true, expectedText = expectedText) { engineIndex ->
            val text = state.expandedCandidates[globalIndex].text
            val ok = service.rimeEngine.deleteCandidateByGlobalIndex(engineIndex)
            FileLogger.i(
                "ImeKeyRouter",
                "deleteCandidateGlobal: text='$text' index=$globalIndex ok=$ok"
            )
            if (!ok) return@postCandidateJob
            onEditor {
                service.updateUI()
            }
        }
    }

}

/**
 * 快捷发送表单 / 工具面板输入框的按键路由（纯逻辑，便于单测）。
 * 这两个界面原来在主线程直接调引擎，和 keyJobs 里排着的字母抢先后（退格插到字母前、锁被占时丢键），
 * 现在这些键一律经 keyJobs 排队，组合态在执行时判断。
 */
internal object PanelKeyRouting {
    /** 工具面板输入框里经 keyJobs 排队的键：退格、空格、单个字符（回车仍走原路径）。 */
    fun queuedInToolPanel(key: String): Boolean = key == "delete" || key == "space" || key.length == 1

    /** 执行时是否在组合：引擎当前编码非空就算（界面状态可能还没刷新），否则看界面状态。 */
    fun hasComposition(engineInput: String, uiComposing: Boolean, uiInput: String): Boolean =
        engineInput.isNotEmpty() || uiComposing || uiInput.isNotEmpty()
}

/**
 * 按键就绪规则（纯逻辑，便于单测）：冷启动收尾（中英状态已设进引擎）没做完一律算没就绪，
 * 而且不去探测引擎——探测在没会话时会就地建会话，冷启动维护期间会把按键线程卡住好几秒。
 */
internal object KeyReadinessRule {
    /** 新键能否直接走：正忙也算能接收（见 RimeEngine.probeKeyReadiness）。inline：每个键都走，不多分配对象。 */
    inline fun acceptsKey(setupDone: Boolean, probe: () -> RimeEngine.KeyReadiness): Boolean =
        setupDone && probe() != RimeEngine.KeyReadiness.NOT_READY

    /** 补发能否开始：只认就绪。 */
    inline fun canFlush(setupDone: Boolean, probe: () -> RimeEngine.KeyReadiness): Boolean =
        setupDone && probe() == RimeEngine.KeyReadiness.READY
}

/**
 * 按键先后闸门（纯逻辑，不依赖 Android，便于单测）。
 *
 * 规则：缓存为空、没有补发在进行、且引擎能接收时，新键才直接走；否则一律排到缓存尾部。
 * 补发权（[claimFlush]）从安排补发起一直占着，直到补发线程在本类锁里确认缓存已空才放掉，
 * 所以「新键直接走」只可能发生在缓存里的键全部交出去之后，不会插队。
 */
internal class KeyOrderGate<T>(private val maxPending: Int) {
    enum class Offer {
        /** 可以直接走正常处理链路。 */
        DIRECT,
        /** 已排进缓存，等补发。 */
        QUEUED,
        /** 缓存已满被丢弃（老行为）。 */
        DROPPED,
    }

    private val lock = Any()
    private val queue = ArrayDeque<T>()
    private var flushClaimed = false

    /** 新键到达。[ready] 只在缓存为空且没有补发时才调用（非阻塞探测）。 */
    fun offer(item: T, ready: () -> Boolean): Offer = synchronized(lock) {
        if (queue.isEmpty() && !flushClaimed && ready()) return Offer.DIRECT
        if (queue.size >= maxPending) return Offer.DROPPED
        queue.addLast(item)
        Offer.QUEUED
    }

    /** 抢补发权；已有补发在进行返回 false。 */
    fun claimFlush(): Boolean = synchronized(lock) {
        if (flushClaimed) false else {
            flushClaimed = true
            true
        }
    }

    /** 缓存里的键数（单测/诊断用）。 */
    fun pendingCount(): Int = synchronized(lock) { queue.size }

    /**
     * 补发循环（持补发权的一方调用）：就绪就整批取出、按序 [replay]；replay 期间新到的键排在队尾，下一轮接着补；
     * 取到空才放补发权。连续 [maxPolls] 次没就绪（每次之间 [pause]）就丢弃缓存并放权（老行为）。
     * [holdWhile] 为真（冷启动收尾没做完）的轮询不计入 [maxPolls]，另按 [maxHoldPolls] 封顶。
     * 异常或取消退出时也丢弃缓存并放权，避免补发权永远占着、之后的键全卡在缓存里。
     */
    suspend fun runFlush(
        ready: () -> Boolean,
        replay: (T) -> Unit,
        pause: suspend () -> Unit,
        maxPolls: Int,
        holdWhile: () -> Boolean = { false },
        maxHoldPolls: Int = 0,
    ) {
        var released = false
        try {
            var polls = 0
            var heldPolls = 0
            while (true) {
                if (ready()) {
                    val batch = synchronized(lock) {
                        if (queue.isEmpty()) {
                            flushClaimed = false
                            released = true
                            null
                        } else {
                            queue.toList().also { queue.clear() }
                        }
                    } ?: return
                    batch.forEach(replay)
                    polls = 0
                    continue
                }
                pause()
                if (holdWhile()) {
                    if (++heldPolls >= maxHoldPolls) return
                } else if (++polls >= maxPolls) return
            }
        } finally {
            if (!released) synchronized(lock) {
                queue.clear()
                flushClaimed = false
            }
        }
    }
}
