package com.kingzcheung.xime.service

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.keyboard.KeyActionContext
import com.kingzcheung.xime.keyboard.KeyActionRegistry
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.rime.RimeProcessResult
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.keyboard.FloatingCardGeometry
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardResizeBounds
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.util.FileLogger
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 构建键盘回调集合（KeyboardCallbacks）。
 *
 * 所有回调直接操作服务层状态与方法；service 内部成员对同模块可见（internal）。
 * 仅当 [floatingMinY] 变化时重建；回调体内一律读 [XimeInputMethodService.uiState]
 * 现值——此前闭包捕获组合期的 state/effectiveScreenH，remember 只以 floatingMinY
 * 为 key，回调会拿着首组过期值工作（如悬浮拖动用了过期的屏幕高与模式开关）。
 */
@Composable
internal fun rememberImeKeyboardCallbacks(
    service: XimeInputMethodService,
    floatingMinY: Int,
): KeyboardCallbacks {
    val view = LocalView.current
    return remember(floatingMinY) {
        KeyboardCallbacks(
            onKeyPress = { key, isShifted ->
                service.keyRouter.handleKeyPress(key, isShifted)
            },
            onEnglishLetterPress = service.keyRouter::handleKeyPress,
            onKeyboardLiteral = service.keyRouter::handleKeyboardLiteral,
            onRepeatDelete = service.keyRouter::repeatDelete,
            onEnglishPick = { token ->
                service.textCommit.onNonImageInput()
                service.feedbackManager.performKeyPressEffect(view = view)
                service.keyRouter.handleEnglishPick(token)
            },
            onKeyPressDown = { key ->
                service.textCommit.onNonImageInput()
                if (key.length == 1 && key[0].isDigit() && isT9Schema(service.uiState.value.currentSchemaId)) {
                    service.predictionManager.withdraw(typing = true)
                }
                if (key == "shift" || key == "shift_caps") {
                    val vm = service.keyboardViewModel
                    service.typingAnalytics.key(service.captureEditor(), key, vm.isShifted.value, vm.automaticInitial(), "tap")
                }
                if (key == "delete") {
                    service.predictionManager.deleteStarted()
                    service.keyRouter.finishDeleteBatch()
                    service.noteDeletePressDown()
                }
                service.feedbackManager.performKeyPressDownEffect(key, view)
                // 打字统计：屏幕键盘按下的每个键（含删除）
                com.kingzcheung.xime.stats.TypingStats.onKeyDown(key)
            },
            onKeyRelease = { key ->
                if (key == "delete") service.keyRouter.finishDeleteBatch()
                service.feedbackManager.hapticFeedback(view, keyUp = true)
            },
            onCandidateSelect = { index ->
                val cs = service.candidateState.value
                val correction = cs.candidateComments.getOrNull(index)?.takeIf { it.isCorrectionComment() }.orEmpty()
                com.kingzcheung.xime.stats.TypingStats.onCandidatePicked(
                    index,
                    correction,
                    typedCode = if (correction.isEmpty()) "" else cs.inputText,
                    word = if (correction.isEmpty()) "" else cs.candidates.getOrNull(index).orEmpty(),
                )
                service.keyRouter.selectCandidate(index)
            },
            onPrepareCandidateDelete = { index, expanded, state, expectedText ->
                val target = service.captureEditor()
                fun() {
                    if (expanded) service.keyRouter.deleteCandidateGlobal(index, expectedText, state, target)
                    else service.keyRouter.deleteCandidate(index, expectedText, state, target)
                }
            },
            onCandidateDelete = { index ->
                service.keyRouter.deleteCandidate(index)
            },
            onHabitExposure = service.predictionManager::exposure,
            onHabitDismiss = service.predictionManager::dismiss,
            onHabitSelect = { batch, index ->
                service.textCommit.onNonImageInput()
                service.feedbackManager.performKeyPressEffect(view = view)
                service.predictionManager.accept(batch, index)
            },
            onAssociationSelect = select@{ index ->
                if (service.candidateState.value.associationOrigin.personal) return@select
                service.textCommit.onNonImageInput()
                service.feedbackManager.performKeyPressEffect(view = view)
                val cs = service.candidateState.value
                if (cs.englishRow != null || cs.pendingEnglishText.isNotEmpty()) return@select
                cs.associationCandidates.getOrNull(index)?.let {
                    service.commitText(it)
                    service.updateUI()
                }
            },
            onClearAssociation = clear@{
                service.englishCorrection.reset()
                if (service.candidateState.value.associationOrigin.personal) return@clear
                if (service.candidateState.value.isShowingRecentClipboard) service.closeClipboardRow()
                // 清空英文联想候选，并结束英文输入态：pendingEnglish 清空后，
                // 后续刷新不再触发联想异步回填（否则"清了又冒出来"，见
                // ImeSessionController/updateUIWithResult 的在途回填校验）。
                service.candidateState.value = service.candidateState.value.copy(
                    associationCandidates = emptyList(),
                    pendingEnglishText = ""
                )
            },
            onToggleDarkMode = { service.toggleDarkMode() },
            onClipboard = {},
            // 表情面板渲染在输入法窗口内（不是独立 Activity）：宿主输入框会被正常顶到
            // 面板上沿，搜索栏也在窗口内，不会另起系统键盘盖住面板。
            onEmoji = { service.openEmojiPanel() },
            onClipboardSelect = { text -> service.textCommit.selectClipboardItem(text) },
            onClipboardCardSelect = service.textCommit::selectClipboardCard,
            onClipboardItemSelect = { item ->
                if (item.isImage) service.textCommit.selectClipboardImage(item)
                else service.textCommit.selectClipboardItem(item.text, item.id, item.isExtractedLink)
                service.candidateState.value = CandidateState()
            },
            onClipboardImageSelect = { item -> service.textCommit.selectClipboardImage(item) },
            onClipboardImageShare = service.textCommit::shareClipboardImage,
            onClipboardPullRemote = {
                // 内置对象存储同步优先；未启用时回落到插件桥
                if (com.kingzcheung.xime.clipboard.sync.objstore.ClipboardObjectStoreSync.isBuiltinEnabled(service)) {
                    com.kingzcheung.xime.clipboard.sync.objstore.ObjectStorageSyncCoordinator.of(service)
                        .requestAutomatic(throttle = true)
                } else {
                    service.clipboardSyncBridge?.pullOnce()
                }
            },
            onCommitText = { text -> service.textCommit.commitClipboardText(text) },
            onGlassSplitChanged = { left, right -> service.updateGlassSplit(left, right) },
            onDeleteText = { count -> service.textCommit.deleteClipboardChars(count) },
            onHandwritingAutoCommit = { newTail, expectedTail ->
                if (expectedTail.isEmpty()) {
                    service.commitTextSilently(newTail, service.captureEditor(), origin = com.kingzcheung.xime.association.CommitOrigin.HANDWRITING)
                    true
                } else {
                    // 光标前文本与手写尾部不对应（用户移动过光标/退格过）时不上屏，
                    // 调用方重置手写尾部状态后以追加模式重建，避免误删/重复上屏
                    val target = service.captureEditor()
                    service.replaceBeforeCursor(expectedTail, newTail).also { accepted ->
                        if (accepted) service.typingAnalytics.commit(target, newTail, "handwriting")
                    }
                }
            },
            onHandwritingFinalize = { service.predictionManager.resetContext() },
            onQuickSend = {},
            onKeyboardResize = {
                if (service.isHostConstrained()) {
                    // 独立 IME 面板：调节页按屏幕尺寸给的边界远大于面板，确定/取消按钮会
                    // 落到可见区外关不掉，直接拒绝进入
                    android.widget.Toast.makeText(
                        service,
                        tr(R.string.s_dangqianxianshiquyubuzhichijia_20f47),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else {
                    val config = service.resources.configuration
                    val isLandscape = config.screenWidthDp > config.screenHeightDp
                    // 按当前屏宽收紧已存边距（横竖屏切换后旧值可能超出上限）
                    val maxMargin = KeyboardResizeBounds.maxHorizontalMarginDp(config.screenWidthDp)
                    val floating = service.uiState.value.isFloatingMode
                    // 调节层只服务于键盘本体：工具面板/快捷发送表单会占掉卡片外的高度
                    service.closeToolPanel()
                    service.uiState.value = service.uiState.value.copy(
                        showKeyboardResize = true,
                        floatingResize = floating,
                        // 悬浮卡片高度初值：由当前卡片缩放后的高反推回缩放前的值
                        resizePreviewHeightDp = if (floating) {
                            val screenHeight = (service.resources.displayMetrics.heightPixels / service.resources.displayMetrics.density).roundToInt() -
                                tryGetStatusBarHeightDp(service, service.window.window)
                            FloatingCardGeometry.floatingKeyboardHeightDp(
                                SettingsPreferences.getFloatingHeightDp(service),
                                SettingsPreferences.getKeyboardHeightDp(service, false),
                                screenHeight,
                            )
                        } else {
                            SettingsPreferences.getKeyboardHeightDp(service, isLandscape)
                        },
                        resizePreviewMarginStartDp = if (floating) {
                            val width = minOf(config.screenWidthDp, config.screenHeightDp)
                            FloatingCardGeometry.floatingCardWidthDp(width, config.screenWidthDp, 100) -
                                FloatingCardGeometry.floatingCardWidthDp(width, config.screenWidthDp, SettingsPreferences.getFloatingWidthPercent(service))
                        } else SettingsPreferences.getKeyboardMarginStartDp(service, isLandscape).coerceIn(0, maxMargin),
                        resizePreviewMarginEndDp = if (floating) 0 else
                            SettingsPreferences.getKeyboardMarginEndDp(service, isLandscape).coerceIn(0, maxMargin),
                    )
                }
            },
            onReloadConfig = { service.schemaController.reloadConfig() },
        onToggleOneHanded = { service.toggleOneHandedMode() },
        onTogglePrivacyInput = { service.togglePrivacyInput() },
            onSettings = { service.schemaController.openSettings() },
            onSwitchSchema = { schemaId ->
                service.predictionManager.schemaChanged()
                service.schemaController.switchSchema(schemaId)
            },
            onToggleSchemaSwitch = { sw -> service.sessionController.toggleSchemaSwitch(sw) },
            onHideKeyboard = { service.hideKeyboard() },
            onSwitchKeyboard = {
                val imm = service.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                @Suppress("DEPRECATION")
                imm.showInputMethodPicker()
            },
            onToolbarEditingAction = { action ->
                service.textCommit.onNonImageInput()
                service.schemaController.handleToolbarEditingAction(action)
            },
            onCommitImage = { imagePath -> service.textCommit.commitImage(imagePath) },
            onVoiceModeChange = { enabled ->
                if (enabled) service.englishCorrection.reset()
                if (!enabled) {
                    // 长按抬手/常驻语音轻触空格或点按候选栏频谱：结束语音会话
                    // （提交当前已识别文本并停止识别）。
                    // 常驻语音下补一次震动反馈——轻触空格没有任何按键事件，
                    // 不补就完全没有触感（与进入语音时的 performVibration 对称）。
                    if (service.uiState.value.voiceSticky) {
                        service.feedbackManager.performVibration()
                    }
                    service.endVoiceSession()
                } else if (!SettingsPreferences.isSttEnabled(service)) {
                    FileLogger.i(XimeInputMethodService.TAG, "voiceEnter ignored: stt disabled")
                } else if (service.uiState.value.isVoiceMode) {
                    // 上一次会话仍在收尾（等引擎最终结果）：长按被吞掉，用户感知为"按了没反应"
                    FileLogger.i(
                        XimeInputMethodService.TAG,
                        "voiceEnter ignored: still in voice mode (recording=" + service.voiceRecordingStarted + ")"
                    )
                } else {
                    service.uiState.value = service.uiState.value.copy(
                        isVoiceMode = true,
                        voiceSticky = false,
                        voiceButtonState = VoiceButtonState(bottomActive = true),
                        voiceRecognizedText = ""
                    )
                    service.keyboardViewModel.enterVoice()
                    service.feedbackManager.performVibration()
                    service.isTrackingVoiceButtons = true
                    service.keyboardContainer.enableVoiceButtonTracking()
                    service.voiceRecordingStarted = true
                    // 立即提前启动麦克风录音（等 150ms 的话模型常驻时加载极快，
                    // preStarted 可能还没创建好就被 startRecording 跳过，导致开头丢失）
                    service.voiceRecognitionHandler.startDelayedPreStart(0)
                    service.voiceRecognitionHandler.startRecognition()
                }
            },
            onVoiceStickyToggle = {
                val state = service.uiState.value
                if (state.isVoiceMode && state.voiceSticky) {
                    // 常驻语音中：点按空格/再次点击工具栏即结束
                    service.endVoiceSession()
                } else if (SettingsPreferences.isSttEnabled(service) && !state.isVoiceMode) {
                    // 进入常驻语音：保持正常键盘布局，候选栏显示频谱，空格键轻触结束
                    service.uiState.value = service.uiState.value.copy(
                        isVoiceMode = true,
                        voiceSticky = true,
                        voiceButtonState = VoiceButtonState(bottomActive = true),
                        voiceRecognizedText = ""
                    )
                    service.voiceRecordingStarted = true
                    service.voiceRecognitionHandler.startDelayedPreStart(0)
                    service.voiceRecognitionHandler.startRecognition()
                }
            },
            onPageDown = { service.keyRouter.pageDown() },
            onPageUp = { service.keyRouter.pageUp() },
            onGlobalCandidateSelect = { globalIndex ->
                service.keyRouter.selectCandidateGlobal(globalIndex)
            },
            onGlobalCandidateDelete = { globalIndex ->
                service.keyRouter.deleteCandidateGlobal(globalIndex)
            },
            onRequestExpandedCandidates = { service.refreshExpandedCandidates() },
            onCursorMove = { direction ->
                if (direction != 0) {
                    // 组合态移编码编辑光标 / 空闲态移编辑器光标，与光标键动作同一路径
                    service.moveCursor(direction)
                }
            },
            onGlideCandidates = { rawInput, texts ->
                // 滑动输入：整句候选投影到候选栏（未确认，不提交）
                service.applyGlideCandidates(rawInput, texts)
            },
            onGlidePreview = { raw, texts -> service.previewGlideCandidates(raw, texts) },
            onGlideDecodeStart = { service.beginGlideDecoding() },
            onGlideStart = {
                service.textCommit.onNonImageInput()
                // 已有候选时返回其编码作前缀继续累积；否则清空从零开始
                service.beginGlideComposition()
            },
            onGestureAction = { action, value ->
                KeyActionRegistry.execute(action, KeyActionContext(service), value)
            },
            onUpdateToolbarButtons = { buttons ->
                SettingsPreferences.setToolbarButtons(service, buttons)
                service.uiState.value = service.uiState.value.copy(toolbarButtons = buttons)
            },
            onOpenToolPanel = { pluginId -> service.openToolPanel(pluginId) },
            onToolPanelClose = { service.closeToolPanel() },
            onToolPanelItemClick = { item -> service.commitToolPanelItem(item.text) },
            onToolPanelAction = { actionId -> service.dispatchToolPanelAction(actionId) },
            onToolPanelFieldInput = { key, value -> service.onToolPanelFieldInput(key, value) },
            onToolPanelFocusChange = { focused ->
                service.editorFocusChanged()
                if (focused) service.textCommit.onNonImageInput()
                service.uiState.value = service.uiState.value.copy(
                    toolPanelInputFocused = focused,
                )
            },
            onKeyboardModeChange = { chineseMode ->
                service.typingAnalytics.update()
                if (service.isChineseMode != chineseMode) {
                    service.resetCorrectionFeedback()
                    service.isChineseMode = chineseMode
                    service.predictionManager.moved()
                    if (!chineseMode) {
                        service.candidateState.value = service.candidateState.value.copy(associationCandidates = emptyList())
                    }
                }
            },
            onDismissDeploying = { service.notifyDeploymentStatus(false, "") },
            onFloatingModeChange = { enabled -> service.schemaController.toggleFloatingMode(enabled, floatingMinY) },
            onFloatingKeyboardDrag = { dx, dy ->
                val s = service.uiState.value
                val config = service.resources.configuration
                val screenW = config.screenWidthDp
                val portraitWidth = minOf(screenW, config.screenHeightDp)
                val halfMargin = FloatingCardGeometry.halfMarginDp(
                    screenW, portraitWidth, SettingsPreferences.getFloatingWidthPercent(service),
                )
                // dx/dy 为原始屏幕位移（+x 右、+y 下）：x 直接累加，y 与 offsetY
                // 方向相反（offsetY = 卡片离底边的距离，上拖 dy<0 → 卡片上移）
                val newX = (s.floatingOffsetX + dx).roundToInt().coerceIn(-halfMargin, halfMargin)
                // 悬浮卡片恒为竖屏形态：有效屏高 = 物理高 - 状态栏（与 setContent 一致）
                val screenH = if (s.isFloatingMode) {
                    val metrics = service.resources.displayMetrics
                    (metrics.heightPixels / metrics.density).roundToInt() -
                        tryGetStatusBarHeightDp(service, service.window.window)
                } else config.screenHeightDp
                // 卡高以实测（onCardPositioned）为唯一真源，首帧实测前走几何兜底
                val cardHeightDp = if (service.currentFloatingCardHeightDp > 0) {
                    service.currentFloatingCardHeightDp
                } else {
                    FloatingCardGeometry.fallbackCardHeightDp(
                        FloatingCardGeometry.floatingKeyboardHeightDp(
                            userHeightDp = SettingsPreferences.getFloatingHeightDp(service),
                            dockedHeightDp = SettingsPreferences.getKeyboardHeightDp(service, false)
                                .coerceAtMost((config.screenHeightDp * 8) / 10),
                            availableHeightDp = screenH,
                        ),
                        s.keyboardBottomPaddingDp,
                    )
                }
                val rawY = (s.floatingOffsetY - dy).roundToInt()
                val newY = FloatingCardGeometry.clampOffsetY(
                    rawY,
                    minY = floatingMinY,
                    screenHeightDp = screenH,
                    cardHeightDp = cardHeightDp,
                )
                // 试图越过最低点（继续下拖）= 进入"松手切换非悬浮"提示态：边沿触发
                // 震动一次（不逐帧），同时点亮底部光效；拖离底部即退出提示态
                val atExitHint = rawY <= floatingMinY
                if (atExitHint != service.floatingExitHintState.value) {
                    service.floatingExitHintState.value = atExitHint
                    if (atExitHint) {
                        service.feedbackManager.performVibration()
                    }
                }
                service.uiState.value = s.copy(
                    floatingOffsetX = newX,
                    floatingOffsetY = newY,
                )
            },
            onFloatingKeyboardDragEnd = {
                if (service.floatingExitHintState.value) {
                    // 底部松手：切换为非悬浮（停靠），位置语义与菜单开关同一条出口
                    service.floatingExitHintState.value = false
                    service.schemaController.toggleFloatingMode(false)
                } else {
                    val s = service.uiState.value
                    val isLandscape = service.resources.configuration.screenWidthDp > service.resources.configuration.screenHeightDp
                    SettingsPreferences.setFloatingOffsetX(service, s.floatingOffsetX, isLandscape)
                    SettingsPreferences.setFloatingOffsetY(service, s.floatingOffsetY, isLandscape)
                }
            },
            onT9ReplaceFullPinyin = { pinyin ->
                if (pinyin.isNotEmpty() && pinyin != T9InputController.CLEAR_COMPOSITION_ONLY &&
                    pinyin != T9InputController.CLEAR_ALL
                ) service.predictionManager.withdraw(typing = true)
                val target = service.captureEditor()
                service.serviceScope.launch(service.keyProcessingDispatcher) {
                    if (!service.isCurrent(target)) return@launch
                    when {
                        pinyin == T9InputController.CLEAR_COMPOSITION_ONLY -> {
                            service.rimeEngine.clearComposition()
                        }
                        pinyin == T9InputController.CLEAR_ALL -> {
                            service.t9PartialSegments.clear()
                            service.rimeEngine.setInput("")
                            service.rimeEngine.clearComposition()
                        }
                        pinyin.isEmpty() -> {
                            service.rimeEngine.clearComposition()
                        }
                        else -> {
                            service.rimeEngine.setInput(pinyin)
                        }
                    }
                    val composition = service.rimeEngine.getComposition()
                    withContext(Dispatchers.Main) {
                        service.mainHandler.post {
                            if (service.isCurrent(target)) service.sessionController.applyComposition(composition)
                        }
                    }
                }
            },
            onT9DeleteStart = service.keyRouter::prepareT9Delete,
            onT9RightCommitUndone = { count ->
                // 半提交文本只存在于候选栏展示（t9PartialSegments），从未写入宿主输入框；
                // 输入框模式下它随编码一起在 composing 区域内，由随后的 applyComposition
                // 原地重写。因此这里只移除累积段，不得回删宿主字符——曾按撤销步数
                // deleteBeforeCursor，会把本次输入之前已上屏的文字误删。
                repeat(count.coerceIn(0, service.t9PartialSegments.size)) { service.t9PartialSegments.removeLastOrNull() }
            },
            onT9RefreshComposition = { composition, injections ->
                // composition 由 T9 控制器在 flush 后一次取回并传入。
                val search = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
                val searchGeneration = search.generation.takeIf { search.searchMode }
                val target = service.captureEditor()
                service.mainHandler.post {
                    if (!service.isCurrent(target)) return@post
                    if (searchGeneration != null && !search.isCurrentSearch(searchGeneration)) return@post
                    service.sessionController.applyComposition(composition, emptyList(), injections)
                }
            },
            onTCandidateTransform = { result ->
                // T9 后台线程（t9Dispatcher）调用：同步等插件至多 15ms，主线程零等待
                service.candidateTransform.transformForT9(result)
            },
            onT9SwitchAway = {
                service.keyRouter.postRimeJob {
                    service.sessionController.commitFirstCandidateAndClearT9()
                }
            },
            onCommitCandidateBeforeModeChange = {
                val cs = service.candidateState.value
                if (cs.pendingEnglishText.isEmpty() && !isT9Schema(service.uiState.value.currentSchemaId)
                    && cs.isComposing) {
                    if (cs.candidates.isNotEmpty()) {
                        if (service.rimeEngine.selectCandidate(0)) {
                            val text = service.rimeEngine.commit()
                            if (text.isNotEmpty()) service.commitText(text)
                        }
                    } else if (cs.preeditText.isNotEmpty()) {
                        // 提交原始键入串而非 preeditText：后者现为带回显分隔符的展示串（如 ni'hao），
                        // 直接上屏会混入分隔符。
                        service.commitText(cs.inputText)
                        service.rimeEngine.clearComposition()
                    }
                }
            },
            onShowQuickSendForm = {
                service.editorFocusChanged()
                service.textCommit.onNonImageInput()
                service.closeToolPanel()
                // 从 Overlay 页面（剪贴板面板）打开表单时必须退出 Overlay：
                // Overlay 渲染为全屏 clickable Box（吞点击），若不退出，表单会被
                // 盖在其下——可见但关闭按钮等点击全部失效（时灵时不灵的根源：
                // 从主键盘打开则无叠加）。
                service.keyboardViewModel.closeOverlay()
                val current = service.uiState.value
                service.uiState.value = current.copy(
                    showQuickSendForm = true,
                    quickSendFormFocused = true,
                    quickSendCodeFocused = false,
                    quickSendEditingItemId = null,
                    quickSendEditingItemText = "",
                    quickSendEditingItemCode = "",
                    quickSendEditClipboardItemId = null,
                    enterKeyText = tr(R.string.s_queding),
                )
                // 撑高由 SideEffect 驱动：uiState 变化 → Compose 内容高度变化 →
                // updateHeight 改容器物理高度 → relayout → onComputeInsets 自动重算。
            },
            onQuickSendEditItem = { id, text, code ->
                service.editorFocusChanged()
                service.textCommit.onNonImageInput()
                // 同 onShowQuickSendForm：编辑入口在剪贴板面板内，先退出 Overlay 防表单被盖
                service.keyboardViewModel.closeOverlay()
                service.uiState.value = service.uiState.value.copy(
                    showQuickSendForm = true,
                    quickSendFormFocused = true,
                    quickSendCodeFocused = false,
                    quickSendEditingItemId = id,
                    quickSendEditingItemText = text,
                    quickSendEditingItemCode = code,
                    quickSendEditClipboardItemId = null,
                    enterKeyText = tr(R.string.s_queding),
                )
                QuickSendFormEditTextHolder.editText?.let { et ->
                    et.setText(text)
                    et.setSelection(text.length)
                }
            },
            onClipboardEditItem = { id, text ->
                service.editorFocusChanged()
                service.textCommit.onNonImageInput()
                // 与快捷发送共用表单：仅替换标题与保存目标，按键输入路由完全一致
                service.keyboardViewModel.closeOverlay()
                service.uiState.value = service.uiState.value.copy(
                    showQuickSendForm = true,
                    quickSendFormFocused = true,
                    quickSendCodeFocused = false,
                    quickSendEditingItemId = null,
                    quickSendEditingItemText = text,
                    quickSendEditingItemCode = "",
                    quickSendEditClipboardItemId = id,
                    enterKeyText = tr(R.string.s_queding),
                )
                QuickSendFormEditTextHolder.editText?.let { et ->
                    et.setText(text)
                    et.setSelection(text.length)
                }
            },
            onHideQuickSendForm = service.keyRouter::closeQuickSendForm,
            onQuickSendFormFocusChange = { focused: Boolean ->
                service.editorFocusChanged()
                if (focused) service.textCommit.onNonImageInput()
                // 聚焦时回车键为"确定"；失焦不改文案——表单仍显示，回车保持"确定"
                // 语义（提交并关闭，由 handleKeyPress 的 showQuickSendForm 分支保证）。
                // 关闭表单时由 onHideQuickSendForm / onWindowHidden 统一还原"发送"。
                val s = service.uiState.value
                service.uiState.value = if (focused) {
                    // 文本框抢回焦点：编码焦点清除，按键输入回到文本框
                    s.copy(quickSendFormFocused = true, quickSendCodeFocused = false, enterKeyText = tr(R.string.s_queding))
                } else {
                    s.copy(quickSendFormFocused = false, quickSendCodeFocused = false)
                }
            },
            onQuickSendCodeFocusChange = { focused: Boolean ->
                service.editorFocusChanged()
                if (focused) service.textCommit.onNonImageInput()
                val s = service.uiState.value
                service.uiState.value = if (focused) {
                    // 编码框获得焦点：同样视为表单聚焦（回车"确定"/按键路由生效）
                    s.copy(quickSendFormFocused = true, quickSendCodeFocused = true, enterKeyText = tr(R.string.s_queding))
                } else {
                    s.copy(quickSendCodeFocused = false)
                }
            },
        )
    }
}
