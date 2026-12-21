package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kingzcheung.xime.handwriting.HandwritingCandidate
import com.kingzcheung.xime.handwriting.HandwritingStrokeFx
import com.kingzcheung.xime.ui.theme.renderFrostedBackdrop
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.keyboard.MainType
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.PanelType
import com.kingzcheung.xime.keyboard.ToolbarAction
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import com.kingzcheung.xime.keyboard.isBuiltinToolbarButtonAvailable
import com.kingzcheung.xime.keyboard.resolveToolbarButtonItem
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.ExpandedCandidatePager
import com.kingzcheung.xime.service.displayComment
import com.kingzcheung.xime.service.isCorrectionComment
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.isTablet
import com.kingzcheung.xime.ui.menubar.ClipboardView
import com.kingzcheung.xime.ui.menubar.CLIPBOARD_TAB
import com.kingzcheung.xime.ui.menubar.QUICK_SEND_TAB
import com.kingzcheung.xime.ui.menubar.SchemaListView
import com.kingzcheung.xime.ui.menubar.ToolbarCustomizeView
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.keyboardBackground
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.util.PermissionHelper
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import com.kingzcheung.xime.viewmodel.asToolbarItem
import kotlin.math.roundToInt

val LocalStretchFactor = compositionLocalOf { 1f }
val LocalSuppressCursorMove = compositionLocalOf { mutableStateOf(false) }

/**
 * 父层光标手势是否已接管本次横向滑动。
 *
 * 父层激活光标手势后会 consume 横向位移（[KeyboardView] 内 activationThresholdPx），
 * 按键层的拖拽累积随之停止增长，仍可能小于点击取消阈值，导致"光标已移动、按键又打出字"。
 * 按键层据此放弃点击判定：横向滑动已被父层消费，就不该再算作点击。
 */
val LocalCursorGestureActive = compositionLocalOf { mutableStateOf(false) }

@Composable
fun KeyboardView(
    viewModel: KeyboardViewModel,
    state: KeyboardUiState,
    callbacks: KeyboardCallbacks,
    emojiPanelExtraDp: Int,
    modifier: Modifier = Modifier,
    inlineSuggestions: List<*> = listOf<Any>(),
    onCardPositioned: (left: Int, top: Int, right: Int, bottom: Int) -> Unit = { _: Int, _: Int, _: Int, _: Int -> },
    candidateState: State<CandidateState> = remember { mutableStateOf(CandidateState()) },
    voiceAmplitudeState: State<Float> = remember { mutableFloatStateOf(0f) },
    voiceSpectrumState: State<FloatArray> = remember { mutableStateOf(FloatArray(16)) },
    /**
     * 非按键交互（符号/表情面板、菜单栏、候选栏按钮等）的振动钩子。
     * 按键本身的反馈走 onKeyPressDown 回调（服务层 FeedbackManager），
     * 此处只覆盖没有经过按键回调链路的点击交互，宿主按按键振动同款语义实现。
     */
    onHapticFeedback: (() -> Unit)? = null,
) {
    // 供回调闭包使用的 Context（MenuBar 的 onToolbarButtonClick 不在 composable 作用域内）
    val callbackContext = LocalContext.current
    val keyboardState by viewModel.keyboardState.collectAsStateWithLifecycle()
    val page by viewModel.page.collectAsStateWithLifecycle()
    val candidatePageExpanded by viewModel.candidatePageExpanded.collectAsStateWithLifecycle()
    val singleCharFilter by viewModel.singleCharFilter.collectAsStateWithLifecycle()

    // 候选展开页自动收起：候选选完（只剩智能推测联想）就收起；
    // 仍有待选候选时保持展开，避免长候选选择中选一个字就收起。
    LaunchedEffect(
        candidatePageExpanded,
        candidateState.value.candidates.size,
        candidateState.value.associationCandidates.size
    ) {
        if (CandidatePageRules.shouldAutoCollapse(
                candidatePageExpanded,
                candidateState.value.candidates.size,
                candidateState.value.associationCandidates.size,
            )
        ) {
            viewModel.setCandidatePageExpanded(false)
        }
    }
    val viewState by viewModel.viewState.collectAsStateWithLifecycle()
    val isLandscape = if (state.isFloatingMode) false
        else LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    SideEffect {
        val isHandwriting = page is KeyboardPage.Main && (page as KeyboardPage.Main).type == MainType.HANDWRITING
        val active = isHandwriting || (
            (keyboardState is KeyboardLayoutState.Chinese || keyboardState is KeyboardLayoutState.Stroke || keyboardState is KeyboardLayoutState.T9Pinyin)
            && page is KeyboardPage.Main && (page as KeyboardPage.Main).type == MainType.FULL
        )
        callbacks.onKeyboardModeChange?.invoke(active)
    }

    val t9Controller = remember {
        T9InputController(
            onCompositionRefresh = { composition, snapshots ->
                callbacks.onT9RefreshComposition?.invoke(composition, snapshots)
            },
            onRightCommitUndone = callbacks.onT9RightCommitUndone,
            candidateTransform = callbacks.onTCandidateTransform,
        )
    }

    LaunchedEffect(state.inputSessionId) {
        t9Controller.reset()
        FileLogger.i("XimeKeyboard", "InputSessionStarted: isAsciiMode=${state.isAsciiMode}, schemaId=${state.currentSchemaId}, kb=$keyboardState, vs=$viewState, page=$page, restarting=${state.isInputSessionRestarting}")
        // restarting（同一编辑框刷新，如聊天发送消息后 app restartInput）不是新会话：
        // 不清 ascii 记忆——否则"主键盘=中文"的记忆丢失，退出符号/数字面板时
        // targetFor(MAIN) 会 fallback 到引擎的面板态（面板首入默认英文），主键盘被误留英文。
        if (!state.isInputSessionRestarting) {
            viewModel.asciiStateMachine.reset()
        }
        viewModel.dispatch(
            KeyboardDispatchAction.InputSessionStarted(state.isAsciiMode, state.currentSchemaId)
        )
    }

    LaunchedEffect(state.isAsciiMode, state.currentSchemaId) {
        FileLogger.i("XimeKeyboard", "AsciiModeChanged: isAsciiMode=${state.isAsciiMode}, schemaId=${state.currentSchemaId}, kb=$keyboardState, vs=$viewState, page=$page")
        viewModel.dispatch(
            KeyboardDispatchAction.AsciiModeChanged(state.isAsciiMode, state.currentSchemaId)
        )
    }

    // 键盘 ascii 同步点（attach/detach）：键盘上下文切换时，
    // 先保存离开键盘的记忆，再按进入键盘的记忆同步引擎。
    var lastAsciiContext by remember { mutableStateOf<AsciiKeyboardContext?>(null) }
    LaunchedEffect(viewState) {
        val prevContext = lastAsciiContext
        val curContext = viewState.asciiContext()
        lastAsciiContext = curContext
        // curContext 为 null（符号面板）时不参与同步：不进/退该面板都不碰引擎中英态
        if (prevContext == null || curContext == null || prevContext == curContext) return@LaunchedEffect
        viewModel.asciiStateMachine.saveMemory(prevContext, state.isAsciiMode)
        val target = viewModel.asciiStateMachine.targetFor(curContext, state.isAsciiMode)
        if (target != null) {
            FileLogger.i("XimeKeyboard", "ascii sync: ${prevContext.name}(${state.isAsciiMode}) -> ${curContext.name}($target)")
            // 面板上下文同步走 ime_switch_panel（PANEL_SYNC）：切引擎但不写 user.yaml，
            // 临时态不污染用户显式中英选择
            callbacks.onKeyPress("ime_switch_panel", false)
        }
    }

    SideEffect {
        callbacks.onT9RightCandidateWillBeSelected = { pinyin, text, textLength ->
            // 返回 C++ T9RightCommitHandler 的 full_commit 权威标志，
            // 不依赖 RIME 引擎 input（full_commit 后引擎 input 可能残留，判断会失真）
            if (pinyin.isNullOrBlank()) {
                t9Controller.onRightCandidateSelectedByDirectCommit()
            } else {
                t9Controller.onRightCandidateSelected(pinyin, text, textLength)
            }
        }
        callbacks.onT9ForceSendToRime = {
            t9Controller.forceSendToRime()
        }
        callbacks.onFilterT9Candidates = { candidates, comments ->
            Pair(candidates, comments)  // no-op: t9_processor handles filtering
        }
    }

    LaunchedEffect(state.t9ResetSignal) {
        t9Controller.reset()
    }

    LaunchedEffect(keyboardState) {
        FileLogger.i("XimeKeyboard", "keyboardState switched: $keyboardState, vs=$viewState, page=$page, ascii=${state.isAsciiMode}")
    }

    // 手写找字面板开关：Column 与菜单覆盖层都要读写，提到函数作用域
    var isHandwritingLookup by remember { mutableStateOf(false) }

    val kbColors = KeysConfigHelper.getKeyboardColors()
    val kbShadow = KeysConfigHelper.getKeyboardShadow()
    val kbKey = KeysConfigHelper.getKeyboardKeyConfig()
    // 按键外观固定为 Gboard 风格（样式切换开关已移除，见 PROGRESS 记录）
    val longToColor: (Long) -> androidx.compose.ui.graphics.Color = { if (it > 0xFFFFFF) androidx.compose.ui.graphics.Color(it) else androidx.compose.ui.graphics.Color(0xFF000000 or it) }
    val keyboardBgColor = KeyboardThemes.getKeyboardBackgroundColor(state.themeId, state.isDarkTheme)
    val keyBgColor = KeyboardThemes.getKeyBgColorOverride(state.themeId, state.isDarkTheme)
        ?: if (state.isDarkTheme) longToColor(kbColors.keyBgColorDark)
        else longToColor(kbColors.keyBgColor)
    val keyTextColor = KeyboardThemes.getKeyTextColorOverride(state.themeId, state.isDarkTheme)
        ?: if (state.isDarkTheme) longToColor(kbColors.keyTextColorDark)
        else longToColor(kbColors.keyTextColor)
    val accentColor = KeyboardThemes.getAccentColor(state.themeId, state.isDarkTheme)
    val themeScheme = KeyboardThemes.getThemeById(state.themeId)
    // 功能键取主题色；全局 special_key 不再压过主题，保证自定义主题功能键颜色生效。
    val specialKeyBgColor = KeyboardThemes.getSpecialKeyColor(state.themeId, state.isDarkTheme)
    val specialKeyTextColor = KeyboardThemes.getSpecialKeyTextColorForBackground(
        specialKeyBgColor, keyTextColor
    )
    val candidateTextColor = KeyboardThemes.getCandidateTextColorOverride(state.themeId, state.isDarkTheme)
        ?: if (state.isDarkTheme) longToColor(kbColors.candidateTextColorDark)
        else longToColor(kbColors.candidateTextColor)
    val candidateSelectedTextColor = KeyboardThemes.getCandidateSelectedTextColorOverride(state.themeId, state.isDarkTheme)
        ?: KeyboardThemes.getCandidateSelectedTextColor(state.themeId, state.isDarkTheme)
    val dividerColor = if (state.isDarkTheme) androidx.compose.ui.graphics.Color(0xFF3C4043) else androidx.compose.ui.graphics.Color(0xFFDADCE0)

    val clipboardTab = (page as? KeyboardPage.Overlay)?.let {
        (it.route as? OverlayRoute.Clipboard)?.tab
    } ?: 0
    val screenW = LocalConfiguration.current.screenWidthDp
    val screenH = LocalConfiguration.current.screenHeightDp
    val portraitScreenWidth = minOf(screenW, screenH)
    val cardWidthDp = FloatingCardGeometry.floatingCardWidthDp(portraitScreenWidth, screenW, state.floatingWidthPercent)
    val floatScaleFactor = if (state.isFloatingMode) FloatingCardGeometry.widthFraction(portraitScreenWidth, screenW, state.floatingWidthPercent)
        else FloatingCardGeometry.CARD_SCALE
    val floatFontScale = if (state.isFloatingMode) FloatingCardGeometry.CARD_SCALE else 1f
    // 键盘调节支持左右收窄后，实际渲染宽 ≠ 屏宽（屏幕宽度只作首帧兜底）：
    // 展开候选页的行宽/九键左栏宽度按实测宽计算，收窄后不高估每行容量
    val densityForMeasure = LocalDensity.current
    var measuredWidthDp by remember { mutableIntStateOf(0) }

    val contentModifier = if (state.isFloatingMode) {
        modifier.keyboardBackground(themeScheme.keyboardBackground, state.isDarkTheme, keyboardBgColor)
    } else {
        // 非浮动模式：渐变背景由 XimeInputMethodService 外层 Box 统一绘制（含导航栏区，
        // 保证延伸到屏幕底部时渐变连续），此处不再叠加第二层背景。
        modifier
    }

    FloatingKeyboardContainer(
        isFloatingMode = state.isFloatingMode,
        scaleFactor = floatScaleFactor,
        fontScaleFactor = floatFontScale,
        cardHeightDp = state.keyboardHeightDp + FloatingCardGeometry.DRAG_BAR_HEIGHT_DP + emojiPanelExtraDp,
        offsetX = state.floatingOffsetX,
        offsetY = state.floatingOffsetY,
        onDrag = { dx, dy -> callbacks.onFloatingKeyboardDrag?.invoke(dx, dy) },
        onDragEnd = { callbacks.onFloatingKeyboardDragEnd?.invoke() },
        onRestore = { callbacks.onFloatingModeChange?.invoke(false) },
        onAdjust = { callbacks.onKeyboardResize?.invoke() },
        onCardPositioned = onCardPositioned,
    ) {
    Box(
        modifier = contentModifier
            .onSizeChanged { size ->
                measuredWidthDp = with(densityForMeasure) { size.width.toDp().value.roundToInt() }
            }
    ) {
        Box {
        // 长按候选删除自造词：确认覆盖层状态（键盘视图内渲染，不弹独立
        // 窗口——焦点型弹窗会抢焦点导致 IME 被系统收起）
        // 长按删除待确认项：词文本 + 确认后执行（候选栏/展开页共用同一确认覆盖层）
        var deletePending by remember { mutableStateOf<DeletePendingWord?>(null) }
        fun prepareDelete(word: String, index: Int, expanded: Boolean, shown: CandidateState) {
            val confirm = callbacks.onPrepareCandidateDelete?.invoke(index, expanded, shown, word)
            deletePending = DeletePendingWord(word) {
                if (confirm != null) {
                    confirm()
                } else if (CandidateSnapshot(shown, index, expanded).matches(candidateState.value)) {
                    if (expanded) callbacks.onGlobalCandidateDelete?.invoke(index)
                    else callbacks.onCandidateDelete?.invoke(index)
                }
            }
        }

        val emojiBrowseMode = state.showEmojiPanel && emojiPanelExtraDp == 0
        CompositionLocalProvider(LocalLetterTapOrder provides remember { LetterTapOrder() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
        ) {
            var handwritingCandidates by remember { mutableStateOf<List<String>>(emptyList()) }
            var handwritingComments by remember { mutableStateOf<List<String>>(emptyList()) }
            var handwritingClearSignal by remember { mutableIntStateOf(0) }
            // 手写叠写状态真源：tailText=屏上手写会话尾部文本（含固化+活动字）；
            // activeLen=其中活动部分长度（可被识别结果替换/固化/撤销）；
            // lastSegLen=最后一次识别的段长（停顿定型不清零）——点选替换据此定位
            // "最后上屏的字"（停顿后再点候选仍可替换，而非追加）
            var handwritingTail by remember { mutableStateOf("") }
            var handwritingActiveLen by remember { mutableStateOf(0) }
            var handwritingLastSegLen by remember { mutableStateOf(0) }

            // 数据源（展开与否即切换点）：展开态下候选栏与展开页同吃全量列表
            // （expandedCandidates，展开时服务层重新拉取）；非展开态候选栏保持
            // 引擎当前页（"每页候选词数"）
            val expandedDataMode = CandidatePageRules.usesExpandedData(
                candidatePageExpanded, candidateState.value.expandedCandidates.size
            )

            val isHandwritingPage = page is KeyboardPage.Main && (page as KeyboardPage.Main).type == MainType.HANDWRITING
            val showHandwritingCandidates = (isHandwritingPage || isHandwritingLookup) && handwritingCandidates.isNotEmpty()

            val cs = candidateState.value
            // 展开态候选栏数据源：全量列表（筛选态取单字子列表，仍是同源关系）。
            // 每项携带全量原索引：筛选态过滤掉词组后位置索引 ≠ 全局索引，
            // 点选/长按必须经 first 换算回全局索引，与展开页 globalIndices 同口径
            val railExpanded = CandidatePageRules.railItems(
                expandedDataMode, singleCharFilter, cs.expandedCandidates
            )
            val habitBatch = if (cs.associationOrigin.personal) cs.associationBatchId else 0L
            val habitBlocked = state.isAsciiMode || cs.pendingEnglishText.isNotEmpty() || inlineSuggestions.isNotEmpty() ||
                candidatePageExpanded || isHandwritingPage || page !is KeyboardPage.Main || state.showEmojiPanel
            val candidateBarState = remember(
                habitBatch, habitBlocked, cs.englishRow, inlineSuggestions.isEmpty(), state.isAsciiMode, state.showEmojiPanel,
                cs.candidates, cs.candidateComments, cs.inputText, cs.preeditText, cs.isComposing,
                cs.isGlideDecoding,
                cs.associationCandidates, cs.pendingEnglishText, cs.isShowingRecentClipboard, cs.hasNextPage,
                state.isCalculatorMode, handwritingCandidates, handwritingComments, showHandwritingCandidates,
                railExpanded, cs.preeditCaretPos, state.recentClipboardItems, cs.preeditInInputBox,
            ) {
                if (showHandwritingCandidates) {
                    CandidateBarState.AssociationOnly(
                        candidates = handwritingCandidates,
                        comments = handwritingComments,
                        highlightIndex = 0,
                    )
                } else if (state.isAsciiMode && cs.englishRow != null && !cs.isShowingRecentClipboard &&
                    !cs.isComposing && inlineSuggestions.isEmpty() && !state.showEmojiPanel && !state.isCalculatorMode
                ) {
                    CandidateBarState.EnglishCandidates(pendingText = cs.pendingEnglishText, row = cs.englishRow)
                } else {
                    CandidateBarState.from(
                        candidates = if (railExpanded.isNotEmpty()) railExpanded.map { it.second.text } else cs.candidates,
                        candidateComments = if (railExpanded.isNotEmpty()) railExpanded.map { it.second.comment } else cs.candidateComments,
                        inputText = cs.inputText,
                        preeditText = cs.preeditText,
                        isComposing = cs.isComposing,
                        associationCandidates = if (cs.pendingEnglishText.isNotEmpty() && cs.englishReplaceSupported) {
                            listOf(cs.pendingEnglishText) + cs.associationCandidates
                        } else {
                            cs.associationCandidates
                        },
                        isShowingRecentClipboard = cs.isShowingRecentClipboard,
                        hasNextPage = cs.hasNextPage,
                        isCalculatorActive = state.isCalculatorMode,
                        habitBatchId = habitBatch,
                        habitBlocked = habitBlocked,
                        preeditCaretPos = cs.preeditCaretPos,
                        isLoading = cs.isGlideDecoding,
                        preeditInInputBox = cs.preeditInInputBox,
                        clipboardItems =if (cs.isShowingRecentClipboard && railExpanded.isEmpty()) state.recentClipboardItems else emptyList(),
                        // 剪贴板态：与 cs.candidates 同序同长，非图片位为 null（展开态数据源不同则不带图片）
                        clipboardImages = if (cs.isShowingRecentClipboard && railExpanded.isEmpty()) {
                            state.recentClipboardItems.map { if (it.isImage) it else null }
                        } else {
                            emptyList()
                        },
                    )
                }
            }

            if (state.showEmojiPanel) {
                com.kingzcheung.xime.ui.emoji.EmojiPanelArea(
                    backgroundColor = Color.Transparent,
                    textColor = keyTextColor,
                    accentColor = accentColor,
                    cardColor = keyboardBgColor,
                    browseHeightDp = if (emojiBrowseMode) {
                        com.kingzcheung.xime.ui.emoji.emojiPanelBrowseHeightDp(
                            keyboardHeightDp = state.keyboardHeightDp,
                            screenHeightDp = screenH,
                        )
                    } else emojiPanelExtraDp,
                    fillContent = emojiBrowseMode,
                    bottomPaddingDp = com.kingzcheung.xime.ui.emoji.emojiPanelBottomPaddingDp(
                        emojiBrowseMode, state.keyboardBottomPaddingDp,
                    ),
                    onSelect = { emoji ->
                        onHapticFeedback?.invoke()
                        callbacks.onCommitText?.invoke(emoji)
                    },
                    onImageSelect = { url ->
                        onHapticFeedback?.invoke()
                        callbacks.onCommitImage?.invoke(url)
                    },
                    onDelete = { callbacks.onKeyPress("delete", false) },
                    onClose = {
                        callbacks.onEmoji?.invoke()
                        viewModel.closeOverlay()
                    },
                    onClearComposition = {
                        t9Controller.reset()
                        callbacks.onKeyPress("clear_composition", false)
                    },
                )
            }

            if (state.showQuickSendForm) {
                val tapOrder = LocalLetterTapOrder.current
                QuickSendFormArea(
                    backgroundColor = Color.Transparent,
                    textColor = keyTextColor,
                    accentColor = accentColor,
                    isFocused = state.quickSendFormFocused,
                    initialText = state.quickSendEditingItemText,
                    initialCode = state.quickSendEditingItemCode,
                    cardBgColor = keyBgColor,
                    editingItemId = state.quickSendEditingItemId,
                    titleOverride = if (state.quickSendEditClipboardItemId != null) {
                        tr(R.string.s_bianjirongjian)
                    } else null,
                    showCodeField = state.quickSendEditClipboardItemId == null,
                    onTextChanged = { text ->
                        state.quickSendEditClipboardItemId?.let { id ->
                            viewModel.autoSaveClipboardEdit(id, text)
                        }
                    },
                    onClose = {
                        tapOrder?.settlePending()
                        callbacks.onHideQuickSendForm?.invoke()
                    },
                    onFocusChange = { focused: Boolean ->
                        callbacks.onQuickSendFormFocusChange?.invoke(focused)
                    },
                    onCodeFocusChange = { focused: Boolean ->
                        callbacks.onQuickSendCodeFocusChange?.invoke(focused)
                    },
                )
            }

            // ACTIVE 输入面板在候选栏上方（需要 EditText 输入，保留候选栏可见）；
            // PASSIVE 纯展示面板走 Overlay 全屏（KeyboardView 底部 Overlay 分支渲染 InfoPanel）
            if (state.toolPanelVisible && state.toolPanelDisplay != "PASSIVE") {
                ToolPanel(
                    title = state.toolPanelTitle,
                    isFocused = state.toolPanelInputFocused,
                    isLoading = state.toolPanelLoading,
                    initialText = state.toolPanelPrefillText,
                    controls = state.toolPanelUiNodes,
                    backgroundColor = Color.Transparent,
                    textColor = keyTextColor,
                    accentColor = accentColor,
                    cardBgColor = keyBgColor,
                    onClose = { callbacks.onToolPanelClose?.invoke() },
                    onFocusChange = { focused -> callbacks.onToolPanelFocusChange?.invoke(focused) },
                    onFieldInput = { key, value -> callbacks.onToolPanelFieldInput?.invoke(key, value) },
                    onPanelAction = { actionId -> callbacks.onToolPanelAction?.invoke(actionId) },
                )
            }

            val toolbarContext = LocalContext.current
            if (!emojiBrowseMode) {
            val startVoice: () -> Unit = {
                if (PermissionHelper.hasRecordAudioPermission(toolbarContext)) {
                    callbacks.onVoiceStickyToggle?.invoke()
                } else {
                    android.widget.Toast.makeText(toolbarContext, tr(R.string.s_xuyaomaikefengquanxiancainengs_3b6e4), android.widget.Toast.LENGTH_SHORT).show()
                    PermissionHelper.requestRecordAudioPermission(toolbarContext)
                }
            }
            CandidateBar(
                state = candidateBarState,
                page = page,
                candidatePageExpanded = candidatePageExpanded,
                isFloatingMode = state.isFloatingMode,
                // 候选栏图片候选的缩略图文件（不存在返回 null → 渲染占位图标）
                clipboardImageFileOf = { item -> viewModel.clipboardManager.imageFileOf(item) },
                isDecoding = cs.isGlideDecoding,
                showClearUndoPrompt = state.showClearUndoPrompt,
                clearNotice = state.clearNotice,
                isVoiceSticky = state.voiceSticky,
                voiceAmplitude = voiceAmplitudeState.value,
                voiceSpectrum = voiceSpectrumState.value,
                voiceRecognitionState = state.voiceRecognitionState,
                voicePluginName = state.voicePluginName,
                toolbarActions = state.toolbarButtons.mapNotNull { id ->
                    val item = resolveToolbarButtonItem(
                        id,
                        state.toolbarPluginButtons,
                        state.schemaSwitches.map { it.asToolbarItem() },
                    ) ?: return@mapNotNull null
                    // 承载区受限（独立 IME 面板）：浮动键盘没有意义也放不下，隐藏入口
                    if (state.isHostConstrained &&
                        item is ToolbarButtonItem.Builtin &&
                        item.button == ToolbarButton.FLOAT
                    ) {
                        return@mapNotNull null
                    }
                    // 与定制列表同一口径（关掉语音转文本 / 未装手写模型则不显示）
                    if (item is ToolbarButtonItem.Builtin &&
                        !isBuiltinToolbarButtonAvailable(
                            item.button,
                            isSttEnabled = state.isSttEnabled,
                            hasHandwritingModel = {
                                com.kingzcheung.xime.handwriting.HandwritingEngine.hasModel(toolbarContext)
                            },
                            isDebugLogEnabled = SettingsPreferences.isVerboseLoggingEnabled(toolbarContext),
                            canResizeKeyboard = !state.isHostConstrained,
                        )
                    ) {
                        return@mapNotNull null
                    }
                    android.util.Log.d("ToolbarDbg", "item=" + item.id + " kind=" + item::class.simpleName)
                    val onClick: () -> Unit = when (item) {
                        is ToolbarButtonItem.Builtin -> when (item.button) {
                            ToolbarButton.SETTINGS -> ({ callbacks.onSettings?.invoke() })
                            ToolbarButton.EMOJI -> ({ callbacks.onEmoji?.invoke() })
                            ToolbarButton.CLIPBOARD -> ({ viewModel.showOverlay(OverlayRoute.Clipboard(CLIPBOARD_TAB)) })
                            ToolbarButton.SCHEMA -> ({ viewModel.showOverlay(OverlayRoute.SchemaList, listOf(OverlayRoute.Menu)) })
                            ToolbarButton.QUICK_PHRASE -> ({ viewModel.showOverlay(OverlayRoute.Clipboard(QUICK_SEND_TAB)) })
                            ToolbarButton.SYMBOL -> ({ viewModel.showOverlay(OverlayRoute.Symbol) })
                            ToolbarButton.UNDO -> ({ callbacks.onToolbarEditingAction?.invoke("undo") })
                            ToolbarButton.REDO -> ({ callbacks.onToolbarEditingAction?.invoke("redo") })
                            ToolbarButton.SELECT_ALL -> ({ callbacks.onToolbarEditingAction?.invoke("select_all") })
                            ToolbarButton.COPY -> ({ callbacks.onToolbarEditingAction?.invoke("copy") })
                            ToolbarButton.PASTE -> ({ callbacks.onToolbarEditingAction?.invoke("paste") })
                            ToolbarButton.HOME -> ({ callbacks.onToolbarEditingAction?.invoke("home") })
                            ToolbarButton.END -> ({ callbacks.onToolbarEditingAction?.invoke("end") })
                            ToolbarButton.FLOAT -> ({ callbacks.onFloatingModeChange?.invoke(!state.isFloatingMode) })
                            ToolbarButton.KEYBOARD_RESIZE -> ({ callbacks.onKeyboardResize?.invoke() })
                            ToolbarButton.ONE_HANDED -> ({ callbacks.onToggleOneHanded?.invoke() })
                            ToolbarButton.PRIVACY -> ({ callbacks.onTogglePrivacyInput?.invoke() })
                            ToolbarButton.HANDWRITING_LOOKUP -> ({ isHandwritingLookup = !isHandwritingLookup })
                            ToolbarButton.EDIT -> ({ viewModel.showOverlay(OverlayRoute.Edit) })
                            ToolbarButton.DEBUG_GLIDE -> ({})
                            ToolbarButton.VOICE -> startVoice
                        }
                        is ToolbarButtonItem.Plugin -> ({
                            if (item.action == "open_panel") {
                                callbacks.onOpenToolPanel?.invoke(item.pluginId)
                            }
                        })
                        // 方案开关（含导入方案自带开关）：点击即切换
                        is ToolbarButtonItem.SchemaSwitch -> ({
                            state.schemaSwitches.firstOrNull { it.asToolbarItem().id == item.id }
                                ?.let { sw -> callbacks.onToggleSchemaSwitch?.invoke(sw) }
                        })
                    }
                    // 隐私输入是开关：开启时工具栏条也要显示「已隐藏」的划眼图标，
                    // 否则按钮在不同状态下长得一样，看不出当前处于哪种模式。
                    val privacyActive = item is ToolbarButtonItem.Builtin &&
                        item.button == ToolbarButton.PRIVACY && state.privacyInputEnabled
                    ToolbarAction(
                        item = item,
                        onClick = {
                            onHapticFeedback?.invoke()
                            onClick()
                        },
                        iconOverride = if (privacyActive) Icons.Rounded.VisibilityOff else null,
                    )
                },
                visuals = CandidateBarVisuals(
                    backgroundColor = if (themeScheme.keyboardBackground?.type == "gradient" ||
                        com.kingzcheung.xime.ui.theme.GlassEffect.enabled
                    ) Color.Transparent else keyboardBgColor,
                    textColor = candidateTextColor,
                    dividerColor = dividerColor,
                    accentColor = accentColor,
                    selectedTextColor = candidateSelectedTextColor,
                    isDarkTheme = state.isDarkTheme,
                    // 注释（拼音/英文）与候选同对比度，避免浅灰底上不可见；主题可单独指定
                    commentColor = (KeyboardThemes.getCandidateCommentColor(
                        state.themeId, state.isDarkTheme
                    ) ?: candidateTextColor).let { KeyboardThemes.ensureContrast(it, keyboardBgColor) },
                    // 编码气泡跟随键盘底色/按键文字色，暗色模式下不再是白底灰字
                    preeditBubbleBackground = keyboardBgColor,
                    preeditBubbleTextColor = keyTextColor,
                    // 自定义配色可关闭"强调第一个候选"；内置主题恒为 true
                    highlightFirstCandidate = KeyboardThemes.highlightFirstCandidate(
                        state.themeId
                    ),
                ),
                callbacks = CandidateBarCallbacks(
                    onClipboardItemSelect = callbacks.onClipboardCardSelect,
                    onUndoClear = { callbacks.onToolbarEditingAction?.invoke("undo") },
                    onDismissUndoClear = { callbacks.onToolbarEditingAction?.invoke("dismiss_clear_undo") },
                    // 常驻语音：点按候选栏频谱区域结束识别。
                    // 复用 onVoiceModeChange(false) 而非 onVoiceStickyToggle——
                    // 前者就是"轻触空格结束"走的同一条路径（含震动反馈）。
                    onVoiceStart = startVoice.takeIf { state.isSttEnabled },
                    onVoiceStop = { callbacks.onVoiceModeChange?.invoke(false) },
                    onCandidateSelect = { index ->
                        if (showHandwritingCandidates && index in handwritingCandidates.indices) {
                            // 手写候选点选绕过了服务层 selectCandidate（其入口统一有按键反馈），
                            // 这里补齐同款反馈，保证各键盘点选手感一致
                            callbacks.onKeyPressDown?.invoke("standard")
                            if (isHandwritingLookup) {
                                // 手写查词：直接上屏（原有行为）
                                val ch = handwritingCandidates[index]
                                callbacks.onCommitText?.invoke(ch)
                                handwritingCandidates = emptyList()
                                handwritingComments = emptyList()
                                handwritingClearSignal++
                            } else {
                                // 兜底路径（AssociationOnly 正常走 onAssociationSelect）：
                                // 与点选替换同语义；点选即结束选择期，候选栏清空
                                val ch = handwritingCandidates[index]
                                if (index > 0 && handwritingLastSegLen > 0) {
                                    val newTail = handwritingTail.dropLast(handwritingLastSegLen) + ch
                                    val ok = callbacks.onHandwritingAutoCommit?.invoke(newTail, handwritingTail) ?: false
                                    if (ok || handwritingTail.isEmpty()) handwritingTail = newTail
                                    handwritingLastSegLen = ch.length
                                }
                                handwritingActiveLen = 0
                                callbacks.onHandwritingFinalize?.invoke()
                                handwritingCandidates = emptyList()
                                handwritingComments = emptyList()
                                handwritingClearSignal++
                            }
                        } else if (expandedDataMode) {
                            // 展开态候选栏数据源=全量列表（筛选态为其单字子列表）：
                            // 位置索引经 railExpanded 换算全局索引再走全局链路
                            val globalIndex = railExpanded.getOrNull(index)?.first
                            if (globalIndex != null && CandidateSnapshot(cs, globalIndex, true).matches(candidateState.value)) {
                                callbacks.onGlobalCandidateSelect?.invoke(globalIndex)
                                // 展开态选词后保持展开，直到用户主动收起。
                            }
                        } else if (CandidateSnapshot(cs, index).matches(candidateState.value)) {
                            callbacks.onCandidateSelect(index)
                        }
                    },
                    onCandidateLongPress = { index ->
                        val railEntry = if (expandedDataMode) railExpanded.getOrNull(index) else null
                        val word = if (expandedDataMode) railEntry?.second?.text else cs.candidates.getOrNull(index)
                        if (!word.isNullOrEmpty()) {
                            prepareDelete(word, railEntry?.first ?: index, expandedDataMode, cs)
                        }
                    },
                    onHabitExposure = callbacks.onHabitExposure,
                    onEnglishPick = callbacks.onEnglishPick,
                    onClearAssociation = {
                        onHapticFeedback?.invoke()
                        if (showHandwritingCandidates) {
                            handwritingCandidates = emptyList()
                            handwritingComments = emptyList()
                            handwritingClearSignal++
                        } else if (habitBatch != 0L) {
                            callbacks.onHabitDismiss?.invoke(habitBatch)
                        } else {
                            callbacks.onClearAssociation?.invoke()
                        }
                    },
                    onLogoClick = { viewModel.showOverlay(OverlayRoute.Menu) },
                    onBack = {
                        onHapticFeedback?.invoke()
                        if (showHandwritingCandidates) {
                            handwritingCandidates = emptyList()
                            handwritingComments = emptyList()
                            handwritingClearSignal++
                        } else {
                            when (page) {
                                is KeyboardPage.Overlay -> {
                                    if ((page as KeyboardPage.Overlay).backStack.isEmpty())
                                        viewModel.closeOverlay()
                                    else viewModel.popOverlay()
                                }
                                is KeyboardPage.Panel -> viewModel.exitPanel()
                                is KeyboardPage.Main -> viewModel.setCandidatePageExpanded(false)
                            }
                        }
                    },
                    onHideKeyboard = {
                        onHapticFeedback?.invoke()
                        callbacks.onHideKeyboard?.invoke()
                        if (!com.kingzcheung.xime.ui.emoji.EmojiSearchInput.keyboardHidden) {
                            viewModel.resetKeyboard(state.isAsciiMode, state.currentSchemaId)
                        }
                    },
                    onShowMoreCandidates = {
                        onHapticFeedback?.invoke()
                        viewModel.setCandidatePageExpanded(true)
                        // 拉取跨页全量候选（展开页数据源，含首次展开）
                        callbacks.onRequestExpandedCandidates?.invoke()
                    },
                    onInputTextClick = {
                        if (candidateState.value.inputText.isNotEmpty()) {
                            callbacks.onClipboardSelect?.invoke(candidateState.value.inputText)
                        }
                    },
                    onAssociationSelect = { index ->
                        if (showHandwritingCandidates && index in handwritingCandidates.indices) {
                            // 手写候选点选绕过了服务层 onAssociationSelect（其入口统一有按键反馈），
                            // 这里补齐同款反馈，保证各键盘点选手感一致
                            callbacks.onKeyPressDown?.invoke("standard")
                            if (isHandwritingLookup) {
                                // 手写查词：查词结果直接上屏（原有行为，与叠写状态无关）
                                val ch = handwritingCandidates[index]
                                callbacks.onCommitText?.invoke(ch)
                                handwritingCandidates = emptyList()
                                handwritingComments = emptyList()
                                handwritingClearSignal++
                            } else if (index == 0) {
                                // 首选已自动上屏：点选固化当前字并触发联想。
                                // 点选即结束选择期：候选栏清空（下一轮书写重新填充）
                                handwritingActiveLen = 0
                                callbacks.onHandwritingFinalize?.invoke()
                                handwritingCandidates = emptyList()
                                handwritingComments = emptyList()
                                handwritingClearSignal++
                            } else {
                                // 替换最后上屏的字为点选候选（停顿定型后仍可替换）。
                                // 点选即结束选择期：候选栏清空，笔画清空
                                val ch = handwritingCandidates[index]
                                val newTail = handwritingTail.dropLast(handwritingLastSegLen) + ch
                                val ok = callbacks.onHandwritingAutoCommit?.invoke(newTail, handwritingTail) ?: false
                                if (ok || handwritingTail.isEmpty()) handwritingTail = newTail
                                handwritingActiveLen = 0
                                handwritingLastSegLen = ch.length
                                callbacks.onHandwritingFinalize?.invoke()
                                handwritingCandidates = emptyList()
                                handwritingComments = emptyList()
                                handwritingClearSignal++
                            }
                        } else if (habitBatch != 0L) {
                            callbacks.onHabitSelect?.invoke(habitBatch, index)
                        } else {
                            callbacks.onAssociationSelect?.invoke(index)
                        }
                    },
                ),
                inlineSuggestions = inlineSuggestions,
            )
            }

            if (!emojiBrowseMode && isHandwritingLookup) {
                val radius = keyCornerRadiusFor(kbKey, "handwriting", isTablet())
                val highlight = KeyboardThemes.getKeyPressHighlightColor(state.themeId, state.isDarkTheme)
                CompositionLocalProvider(LocalKeyPressHighlightColor provides highlight) {
                    key(state.swipeCancelEpoch) {
                        HandwritingLookupKeyboard(
                            keyTextColor = keyTextColor,
                            specialKeyBgColor = specialKeyBgColor,
                            specialKeyTextColor = specialKeyTextColor,
                            keyboardBgColor = keyboardBgColor,
                            shadowEnabled = kbShadow.enabled,
                            shadowElevation = kbShadow.elevation.dp,
                            shadowShapeRadius = maxOf(kbShadow.shapeRadius.dp, radius),
                            keyCornerRadius = radius,
                            onKeyPress = { callbacks.onKeyPress(it, false) },
                            onButtonFeedback = { callbacks.onKeyPressDown?.invoke(it) },
                            onCandidates = { candidates ->
                                handwritingCandidates = candidates.map { it.char }
                                handwritingComments = handwritingCandidates.map { RimeEngine.getInstance().lookupText(it) }
                            },
                            onExit = { isHandwritingLookup = false },
                            clearSignal = handwritingClearSignal,
                            uiState = state,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (state.keyboardBottomPaddingDp > 0) Spacer(Modifier.height(state.keyboardBottomPaddingDp.dp))
            } else if (!emojiBrowseMode && candidatePageExpanded) {
                // 候选展开页：候选栏的在位展开态（顶部即真实候选栏，实时跟随编码/删除变化）。
                // 数据源为服务层的跨页全量候选（expandedCandidates），行分组惰性渲染
                // （LazyColumn 只画可见行），可上下滑动 + 翻页键滚动一屏，不驱动 rime 翻页。
                val expandedState = candidateState.value
                val allExpanded = expandedState.expandedCandidates
                // 编码注释开关：展开页有独立开关（【布局与显示】→ 编码注释），
                // 不再依赖候选栏的注音开关——那个开关只控制候选栏里的小字。
                // 默认关闭——展开后每个候选都挂拼音会让长列表显得杂乱。
                val commentContext = LocalContext.current
                fun readExpandedComments() =
                    SettingsPreferences.showExpandedCandidateComments(commentContext)
                var showExpandedComments by remember { mutableStateOf(readExpandedComments()) }
                // 展开页布局：流式（按词长换行）/ 网格（固定列数更整齐），设置改动即时生效
                var expandedStyle by remember {
                    mutableStateOf(SettingsPreferences.expandedCandidateStyle(commentContext))
                }
                DisposableEffect(commentContext) {
                    val prefs = SettingsPreferences.getPrefsPublic(commentContext)
                    val listener =
                        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                            if (key == SettingsPreferences.KEY_SHOW_CANDIDATE_COMMENTS ||
                                key == SettingsPreferences.KEY_SHOW_EXPANDED_CANDIDATE_COMMENTS
                            ) {
                                showExpandedComments = readExpandedComments()
                            }
                            if (key == SettingsPreferences.KEY_EXPANDED_CANDIDATE_STYLE) {
                                expandedStyle =
                                    SettingsPreferences.expandedCandidateStyle(commentContext)
                            }
                        }
                    prefs.registerOnSharedPreferenceChangeListener(listener)
                    onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
                }
                // 左栏符号复刻当前键盘左栏：九键/笔画各自的可自定义 side_symbols
                // （configVersion 参与重组，保证设置改动后刷新）；其余布局用默认快捷符号
                val configVersion by KeysConfigHelper.configVersion.collectAsStateWithLifecycle()
                val customRailSymbols = remember(configVersion, keyboardState) {
                    when (keyboardState) {
                        is KeyboardLayoutState.T9Pinyin -> KeysConfigHelper.getT9SideSymbols()
                        is KeyboardLayoutState.Stroke -> KeysConfigHelper.getStrokeSideSymbols()
                        else -> null
                    }
                }
                // 九键左栏复刻：输入/选择态显示音节拼音候选（与键盘左栏同源，
                // 点击切换音节后服务层重拉全量候选刷新本页），空闲态回落 side_symbols；
                // 左栏宽度 = 九键键盘左栏列宽（与键盘态同一条公式 [t9LeftRailWidthDp]）：
                // 键位区基数 = 页宽 − 两侧外围留白（手机 4dp / 平板 16dp）− 2 个列间隙(2dp)，
                // 左栏列 = 基数×0.8/5（浮点不取整，取整会有 ±1dp 背景宽度差）。
                // 水平缩进（keySpacingX）由展开页容器自理——与键盘态面板的
                // LocalKeyVisualPadding 同源，展开/收起切换背景块尺寸不变
                // （手机横屏九键无左栏不缩放；平板横屏与竖屏同款，有左栏）。
                // 页宽基准：悬浮模式展开页渲染在卡片内（0.85×短边宽），必须按卡片宽
                // 计算——此前用全屏 screenWidthDp，横屏悬浮下左栏 ≈0.16×长边，占掉
                // 窄卡片四成宽度，中间候选区被压成细条（候选字裁成"细线"）
                val expandedPageWidthDp = CandidatePageRules.expandedPageWidthDp(
                    isFloating = state.isFloatingMode,
                    cardWidthDp = cardWidthDp,
                    measuredWidthDp = measuredWidthDp,
                    screenWidthDp = screenW,
                )
                val isT9Layout = keyboardState is KeyboardLayoutState.T9Pinyin
                val hasT9LeftRail = isT9Layout && t9HasLeftRail(isLandscape, isTablet())
                val t9RailWidthDp = if (hasT9LeftRail) {
                    t9LeftRailWidthDp(expandedPageWidthDp.toFloat(), isTablet())
                } else 0f
                // 左栏垂直缩进与九键左栏面板同源（keySpacingY ?: 2dp），展开/收起
                // 切换时左栏顶部不跳位；其余布局 6dp = 原 Row 垂直边距
                val t9RailInsetDp = if (hasT9LeftRail)
                    (kbKey.spacingFor("t9").second ?: 2f).toInt() else 6
                // 左栏水平缩进与九键面板 LocalKeyVisualPadding 同源（keySpacingX ?: 2dp）
                val t9RailInsetXDp = if (hasT9LeftRail)
                    kbKey.spacingFor("t9").first ?: 2f else 0f
                // 键位视觉缩进垂直分量（keySpacingY ?: 2dp）：列表容器/切换键在键位区内缩
                val t9RailInsetYDp = if (hasT9LeftRail)
                    kbKey.spacingFor("t9").second ?: 2f else 0f
                // 键位区底部留白 = 九键键盘根容器的 bottom=8dp（T9KeyboardLayout 竖屏分支），
                // 对齐其符号键底边
                val t9RailBottomInsetDp = if (hasT9LeftRail) 8 else 0
                val railPinyinOptions =
                    if (isT9Layout) t9Controller.firstOptions.map { it.pinyin } else emptyList()
                val railSelectedPinyinIndex =
                    if (isT9Layout && t9Controller.leftPanelState ==
                        T9InputController.LeftPanelState.SELECTION
                    ) t9Controller.firstOptions.indexOf(t9Controller.selectedOption) else -1
                // 展开页展示全量候选；行分组按字符当量估算，仅作展示分组。
                // 宽度基准同左栏：悬浮按卡片宽，否则按全屏宽（估算偏差只影响每行
                // 词数，行内条目宽度自适应拉伸，不会溢出）
                val rowWidthUnits = with(LocalDensity.current) {
                    ExpandedCandidatePager.rowWidthUnits(
                        screenWidthPx = expandedPageWidthDp.dp.toPx(),
                        density = density,
                        scaledDensity = density * fontScale
                    )
                }
                // 网格列数：仅在网格布局下 >0；按展开页真实宽度估算（悬浮/收窄/分屏自适应）
                val gridColumns =
                    if (expandedStyle == SettingsPreferences.EXPANDED_STYLE_GRID) {
                        // 扣掉左右栏（约 86dp）与内边距；关注释时手机 4~5 列
                        CandidatePageRules.gridColumnsFor(
                            expandedPageWidthDp,
                            showExpandedComments,
                            singleCharOnly = singleCharFilter,
                        )
                    } else 0
                val candidateRows = remember(
                    allExpanded, singleCharFilter, rowWidthUnits, showExpandedComments, gridColumns
                ) {
                    val indices = ExpandedCandidatePager.filterIndices(allExpanded, singleCharFilter)
                    val rows = if (gridColumns > 0) {
                        ExpandedCandidatePager.gridRows(indices, gridColumns)
                    } else {
                        ExpandedCandidatePager.flowRows(
                            indices, allExpanded, rowWidthUnits,
                            includeComment = showExpandedComments,
                        )
                    }
                    rows.map { row ->
                        row.map { gi ->
                            CandidateEntry(
                                text = allExpanded[gi].text,
                                // 关掉编码注释时展开页不再逐字挂拼音；开关在【布局与显示】
                                comment = allExpanded[gi].comment.displayComment(showExpandedComments),
                                isCorrection = allExpanded[gi].comment.isCorrectionComment(),
                                globalIndex = gi,
                            )
                        }
                    }
                }
                CandidatePage(
                    state = CandidatePageState(
                        candidateRows = candidateRows,
                        correctionBackgroundColor = correctionCandidateBackground(keyboardBgColor, state.isDarkTheme),
                        associationCandidates = if (cs.associationOrigin.personal) emptyList() else cs.associationCandidates.toList(),
                        backgroundColor = keyboardBgColor,
                        textColor = candidateTextColor,
                        keyBackgroundColor = keyBgColor,
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        singleCharFilter = singleCharFilter,
                        gridColumns = gridColumns,
                        railSymbols = customRailSymbols.orEmpty(),
                        leftRailWidthDp = t9RailWidthDp,
                        leftRailInsetDp = t9RailInsetDp,
                        leftRailInsetXDp = t9RailInsetXDp,
                        leftRailInsetYDp = t9RailInsetYDp,
                        leftRailBottomInsetDp = t9RailBottomInsetDp,
                        // 右栏列宽与九键右列同公式（右列/左列同为 0.8/5 权重）
                        rightRailWidthDp = t9RailWidthDp,
                        // 阴影仅九键竖屏左栏复刻（其余布局左栏历来无阴影，保持原样）
                        railShadowEnabled = hasT9LeftRail && kbShadow.enabled,
                        railShadowElevationDp = kbShadow.elevation.toFloat(),
                        railShadowRadiusDp = kbShadow.shapeRadius.toFloat(),
                        railPinyinOptions = railPinyinOptions,
                        railSelectedPinyinIndex = railSelectedPinyinIndex,
                        railAccentColor = accentColor,
                        rightRailEqualSplit = CandidatePageRules.rightRailEqualSplit(state.isFloatingMode),
                        // 删除键与主键盘退格键同位置：用键盘渲染时实测的矩形
                        backspaceRectPx = KeyboardGeometry.deleteKeyBoundsPx,
                    ),
                    callbacks = CandidatePageCallbacks(
                        onCandidateSelect = { entry ->
                            // entry.globalIndex 即跨页全局索引（引擎侧 select_candidate）
                            val snapshot = CandidateSnapshot(expandedState, entry.globalIndex, expanded = true)
                            if (allExpanded.getOrNull(entry.globalIndex)?.text == entry.text && snapshot.matches(candidateState.value)) {
                                callbacks.onGlobalCandidateSelect?.invoke(entry.globalIndex)
                            }
                            // 选词后保持展开页，方便继续从长候选列表中选词。
                        },
                        onCandidateLongPress = { entry ->
                            // 长按删除自造词：与候选栏共用确认弹窗
                            if (entry.text.isNotEmpty() && allExpanded.getOrNull(entry.globalIndex)?.text == entry.text) {
                                onHapticFeedback?.invoke()
                                prepareDelete(entry.text, entry.globalIndex, true, expandedState)
                            }
                        },
                        onToggleSingleCharFilter = {
                            onHapticFeedback?.invoke()
                            viewModel.toggleSingleCharFilter()
                        },
                        onAssociationSelect = { index ->
                            callbacks.onAssociationSelect?.invoke(index)
                            // 联想词点选后保持展开页。
                        },
                        onRailPinyinSelect = { index ->
                            onHapticFeedback?.invoke()
                            if (isT9Layout) {
                                // 与九键键盘左栏同语义：切换音节选项，引擎重组后
                                // 服务层重拉全量候选，展开页内容随之刷新
                                t9Controller.firstOptions.getOrNull(index)?.let {
                                    t9Controller.onChoiceSelected(it)
                                }
                            }
                        },
                        onCommitText = { text ->
                            onHapticFeedback?.invoke()
                            if (customRailSymbols != null) {
                                // 九键/笔画左栏符号：与键盘本体左栏同路径（onKeyPress，
                                // 由 rime punctuator 决定顶屏/上屏行为）
                                callbacks.onKeyPress(text, false)
                            } else {
                                callbacks.onCommitText?.invoke(text)
                            }
                        },
                        onDelete = {
                            onHapticFeedback?.invoke()
                            if (isT9Layout) {
                                // 与九键键盘本体退格键（T9KeyboardLayout.handleDelete）
                                // 完全同路径：T9 撤销模型（删未分配数字/撤销左栏选择/
                                // 撤销上屏），buffer→rime 经 FlushRimeInput 同步；
                                // 引擎不消费时才转服务层普通删除。此前直接走
                                // onKeyPress("delete") 缺 flush，T9 buffer 已回退但
                                // rime composition 不刷新，表现为连按多次才删掉
                                t9Controller.onDeleted { result ->
                                    when (result) {
                                        T9InputController.DeleteResult.UNDO_COMMIT ->
                                            t9Controller.clearRimeAndResend()
                                        T9InputController.DeleteResult.NOT_CONSUMED ->
                                            callbacks.onKeyPress("delete", false)
                                        else -> {}
                                    }
                                }
                            } else {
                                callbacks.onKeyPress("delete", false)
                            }
                        },
                        onEnter = {
                            onHapticFeedback?.invoke()
                            callbacks.onKeyPress("enter", false)
                        },
                    ),
                    pageScrollEvents = viewModel.expandedPageScrollEvents,
                    onHapticFeedback = onHapticFeedback,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            } else if (!emojiBrowseMode) {
            val isMainKeyboard = page is KeyboardPage.Main
            if (isMainKeyboard) {
                val mainType = (page as KeyboardPage.Main).type
                when (mainType) {
                    MainType.FULL -> {
                        val suppressCursorMove = remember { mutableStateOf(false) }
                        val cursorGestureActive = remember { mutableStateOf(false) }
                        // 滑动输入方案：不再提供整区左右滑动光标（用户明确要求）。
                        // 光标定位通过输入框点选/编码区编辑/编辑面板完成；
                        // 保留两个 CompositionLocal 供 KeyButton 读取，避免破坏现有引用。
                        val cursorMod = Modifier
                        val context = LocalContext.current
                        var keyboardTextScale by remember {
                            mutableFloatStateOf(
                                SettingsPreferences.getKeyboardTextScale(context) / 100f
                            )
                        }
                        DisposableEffect(context) {
                            val prefs = SettingsPreferences.getPrefsPublic(context)
                            val listener =
                                android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                                    if (key == SettingsPreferences.KEY_KEYBOARD_TEXT_SCALE) {
                                        keyboardTextScale =
                                            SettingsPreferences.getKeyboardTextScale(context) / 100f
                                    }
                                }
                            prefs.registerOnSharedPreferenceChangeListener(listener)
                            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
                        }

                        var modeChangeTarget: KeyboardLayoutAction by remember {
                            mutableStateOf(
                                if (SettingsPreferences.getModeChangeTargetIsNumber(context))
                                    KeyboardLayoutAction.SwitchToNumber
                                else
                                    KeyboardLayoutAction.SwitchToCommonSymbol
                            )
                        }

                        val fullScreenOnKeyPress: (String) -> Unit = { key ->
                            when (key) {
                                "shift" -> viewModel.toggleShift()
                                "shift_single" -> viewModel.singleTapShift()
                                "shift_caps" -> viewModel.doubleTapShift()
                                "mode_change" -> {
                                    callbacks.onCommitCandidateBeforeModeChange?.invoke()
                                    viewModel.setKeyboardState(keyboardState.transition(
                                        modeChangeTarget, state.isAsciiMode
                                    ))
                                    if (!state.isAsciiMode || modeChangeTarget != KeyboardLayoutAction.SwitchToCommonSymbol) {
                                        callbacks.onKeyPress("clear_composition", false)
                                    }
                                }
                                "mode_change_symbol" -> viewModel.showOverlay(OverlayRoute.Symbol)
                                "mode_change_number" -> {
                                    callbacks.onCommitCandidateBeforeModeChange?.invoke()
                                    modeChangeTarget = KeyboardLayoutAction.SwitchToNumber
                                    SettingsPreferences.setModeChangeTargetIsNumber(context, true)
                                    viewModel.setKeyboardState(KeyboardLayoutState.Number)
                                }
                                "mode_change_common_symbol" -> {
                                    callbacks.onCommitCandidateBeforeModeChange?.invoke()
                                    modeChangeTarget = KeyboardLayoutAction.SwitchToCommonSymbol
                                    SettingsPreferences.setModeChangeTargetIsNumber(context, false)
                                    viewModel.setKeyboardState(keyboardState.transition(
                                        KeyboardLayoutAction.SwitchToCommonSymbol, state.isAsciiMode
                                    ))
                                }
                                "emoji" -> callbacks.onEmoji?.invoke()
                                // 与 emoji 同档：command: symbol / 自定义键发 "symbol" 时打开符号面板
                                "symbol" -> viewModel.showOverlay(OverlayRoute.Symbol)
                                else -> {
                                    // 同一帧内可能刚按过 Shift，不能等重组刷新大小写。
                                    callbacks.onKeyPress(key, viewModel.isShifted.value)
                                    if (key.length == 1 && key[0].lowercaseChar() in 'a'..'z') viewModel.onCharacterTyped()
                                }
                            }
                        }
                        val numberOnKeyPress: (String) -> Unit = { key ->
                            when (key) {
                                // 面板上的 shift/caps 键（caps 功能键 id 发 "shift_caps"）：
                                // 接入 26 键同款 shift 状态机，避免字符串落到引擎被当成编码
                                "shift", "shift_single", "shift_caps" -> viewModel.consumeShiftKey(key)
                                "abc" -> {
                                    callbacks.onKeyPress("abc", false)
                                    viewModel.returnToMain(state.isAsciiMode, state.currentSchemaId)
                                }
                                "symbol" -> {
                                    viewModel.showOverlay(OverlayRoute.Symbol)
                                }
                                "emoji" -> {
                                    callbacks.onEmoji?.invoke()
                                }
                                else -> callbacks.onKeyPress(key, false)
                            }
                        }
                        val symbolOnKeyPress: (String) -> Unit = { key ->
                            when (key) {
                                "abc" -> viewModel.returnToMain(state.isAsciiMode, state.currentSchemaId)
                                "?123" -> {
                                    callbacks.onCommitCandidateBeforeModeChange?.invoke()
                                    viewModel.setKeyboardState(keyboardState.transition(
                                        KeyboardLayoutAction.SwitchToNumber, state.isAsciiMode
                                    ))
                                    callbacks.onKeyPress("clear_composition", false)
                                }
                                else -> callbacks.onKeyPress(key, false)
                            }
                        }
                        val commonSymbolOnKeyPress: (String) -> Unit = { key ->
                            when (key) {
                                "shift", "shift_single", "shift_caps" -> viewModel.consumeShiftKey(key)
                                // 返回主键盘：符号/数字页不碰引擎中英态，布局跟随引擎当前状态
                                "abc" -> viewModel.returnToMain(state.isAsciiMode, state.currentSchemaId)
                                "number" -> {
                                    viewModel.setKeyboardState(keyboardState.transition(
                                        KeyboardLayoutAction.SwitchToNumber, state.isAsciiMode
                                    ))
                                }
                                "symbol" -> {
                                    viewModel.showOverlay(OverlayRoute.Symbol)
                                }
                                "emoji" -> {
                                    callbacks.onEmoji?.invoke()
                                }
                                else -> callbacks.onKeyPress(key, false)
                            }
                        }
                        val strokeOnKeyPress: (String) -> Unit = { key ->
                            when (key) {
                                "abc" -> viewModel.setKeyboardState(keyboardState.transition(
                                    KeyboardLayoutAction.SwitchToFull, state.isAsciiMode
                                ))
                                "number" -> viewModel.setKeyboardState(keyboardState.transition(
                                    KeyboardLayoutAction.SwitchToNumber, state.isAsciiMode
                                ))
                                "symbol" -> viewModel.showOverlay(OverlayRoute.Symbol)
                                "emoji" -> callbacks.onEmoji?.invoke()
                                else -> callbacks.onKeyPress(key, false)
                            }
                        }
                        val t9OnKeyPress: (String) -> Unit = { key ->
                            when (key) {
                                "abc" -> viewModel.setKeyboardState(
                                    initialKeyboardLayoutState(state.isAsciiMode, state.currentSchemaId)
                                )
                                "number" -> {
                                    callbacks.onT9SwitchAway?.invoke()
                                    viewModel.setKeyboardState(keyboardState.transition(
                                        KeyboardLayoutAction.SwitchToNumber, state.isAsciiMode
                                    ))
                                }
                                "symbol" -> viewModel.showOverlay(OverlayRoute.Symbol)
                                "emoji" -> callbacks.onEmoji?.invoke()
                                "ime_switch" -> {
                                    callbacks.onT9SwitchAway?.invoke()
                                    callbacks.onKeyPress(key, false)
                                }
                                else -> callbacks.onKeyPress(key, false)
                            }
                        }
                        val currentOnKeyPress = when (keyboardState) {
                            is KeyboardLayoutState.Chinese,
                            is KeyboardLayoutState.English -> fullScreenOnKeyPress
                            is KeyboardLayoutState.Number -> numberOnKeyPress
                            is KeyboardLayoutState.CommonSymbol -> commonSymbolOnKeyPress
                            is KeyboardLayoutState.Stroke -> strokeOnKeyPress
                            is KeyboardLayoutState.T9Pinyin -> t9OnKeyPress
                            is KeyboardLayoutState.Symbol -> symbolOnKeyPress
                        }
                        CompositionLocalProvider(
                            LocalSuppressCursorMove provides suppressCursorMove,
                            LocalCursorGestureActive provides cursorGestureActive,
                            LocalKeyFontScale provides keyboardTextScale,
                            LocalGlassSplitReporter provides callbacks.onGlassSplitChanged,
                        ) {
                            KeyboardLayoutScreen(
                                keyboardState = keyboardState,
                                uiState = state,
                                candidateState = candidateState,
                                viewModel = viewModel,
                                callbacks = callbacks,
                                onKeyPress = currentOnKeyPress,
                                modifier = Modifier.weight(1f).then(cursorMod),
                                t9Controller = t9Controller,
                            )
                            if (state.keyboardBottomPaddingDp > 0) {
                                Spacer(modifier = Modifier.height(state.keyboardBottomPaddingDp.dp))
                            }
                        }
                    }

                    MainType.HANDWRITING -> {
                        HandwritingKeyboardLayout(
                            onKeyPress = { key ->
                                when (key) {
                                    "delete" -> {
                                        when {
                                            handwritingActiveLen > 0 -> {
                                                // 只删最后一个字：叠写时活动区可能有多个字，整段删会把
                                                // 连着写的字一起清掉；删完即结束本笔画窗口（剩余字固化）
                                                val del = HandwritingStrokeFx.deleteCharCount(
                                                    handwritingActiveLen,
                                                    handwritingLastSegLen,
                                                )
                                                callbacks.onDeleteText?.invoke(del)
                                                handwritingTail = handwritingTail.dropLast(del)
                                                handwritingActiveLen = 0
                                                handwritingLastSegLen = 0
                                                handwritingCandidates = emptyList()
                                                handwritingComments = emptyList()
                                                handwritingClearSignal++
                                            }
                                            handwritingTail.isNotEmpty() -> {
                                                // 无活动字：退格删固化尾字，tail 乐观修剪（下次替换校验兜底）。
                                                // 候选栏同步失效（tail 已变，点选替换无意义）
                                                callbacks.onDeleteText?.invoke(1)
                                                handwritingTail = handwritingTail.dropLast(1)
                                                handwritingLastSegLen = 0
                                                handwritingCandidates = emptyList()
                                                handwritingComments = emptyList()
                                            }
                                            else -> callbacks.onKeyPress("delete", false)
                                        }
                                    }
                                    "symbol" -> viewModel.enterPanel(PanelType.COMMON_SYMBOL)
                                    "number" -> viewModel.enterPanel(PanelType.NUMBER)
                                    "ime_switch" -> {
                                        // 离开手写页即卸载手写模型（回到手写页时布局重建重载）
                                        com.kingzcheung.xime.handwriting.HandwritingEngine.release()
                                        viewModel.switchMain(MainType.FULL)
                                        callbacks.onKeyPress("ime_switch", false)
                                    }
                                    "space" -> {
                                        // 当前字已自动上屏：空格=固化 + 上屏空格（全量 commitText 触发联想）。
                                        // 选择期结束：清候选栏
                                        handwritingActiveLen = 0
                                        handwritingLastSegLen = 0
                                        handwritingCandidates = emptyList()
                                        handwritingComments = emptyList()
                                        callbacks.onCommitText?.invoke(" ")
                                    }
                                    "enter" -> {
                                        // 换行定稿：选择期结束
                                        handwritingActiveLen = 0
                                        handwritingLastSegLen = 0
                                        handwritingCandidates = emptyList()
                                        handwritingComments = emptyList()
                                        callbacks.onKeyPress("enter", false)
                                    }
                                    else -> {
                                        // 标点等直接上屏：固化活动字 + 选择期结束
                                        handwritingActiveLen = 0
                                        handwritingLastSegLen = 0
                                        handwritingCandidates = emptyList()
                                        handwritingComments = emptyList()
                                        callbacks.onCommitText?.invoke(key)
                                    }
                                }
                            },
                            onRecognition = { segments ->
                                val segText = segments.mapNotNull { seg ->
                                    seg.candidates.firstOrNull()?.char
                                }.joinToString("")
                                if (segText.isNotEmpty()) {
                                    // 替换式上屏：活动区整体重写为最新识别结果（边写边上屏）。
                                    // 校验失败（光标漂移）时重置尾部状态，后续识别以追加模式重建
                                    val newTail = handwritingTail.dropLast(handwritingActiveLen) + segText
                                    val ok = callbacks.onHandwritingAutoCommit?.invoke(newTail, handwritingTail) ?: false
                                    handwritingTail = if (ok || handwritingTail.isEmpty()) newTail else ""
                                    handwritingActiveLen = segText.length
                                    handwritingLastSegLen = segText.length
                                    handwritingCandidates = segments.last().candidates.map { it.char }
                                    handwritingComments = emptyList()
                                }
                            },
                            onSegmentSettled = { ch ->
                                // 叠写满上限：最早段固化（屏上不动，退出活动区）
                                handwritingActiveLen = (handwritingActiveLen - ch.length).coerceAtLeast(0)
                            },
                            onUndoActive = {
                                if (handwritingActiveLen > 0) {
                                    callbacks.onDeleteText?.invoke(handwritingActiveLen)
                                    handwritingTail = handwritingTail.dropLast(handwritingActiveLen)
                                    handwritingActiveLen = 0
                                    handwritingCandidates = emptyList()
                                    handwritingComments = emptyList()
                                    handwritingClearSignal++
                                }
                            },
                            onButtonFeedback = { key ->
                                callbacks.onKeyPressDown?.invoke(key)
                            },
                            clearSignal = handwritingClearSignal,
                            keyBackgroundColor = keyBgColor,
                            keyTextColor = keyTextColor,
                            specialKeyBackgroundColor = specialKeyBgColor,
                            specialKeyTextColor = specialKeyTextColor,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.keyboardBottomPaddingDp > 0) {
                            Spacer(modifier = Modifier.height(state.keyboardBottomPaddingDp.dp))
                        }
                    }

                    MainType.STROKE -> {
                        // Stroke is handled via keyboardState within FULL for now
                    }

                    MainType.VOICE -> {
                        VoiceKeyboardLayout(
                            keyBackgroundColor = keyBgColor,
                            keyTextColor = keyTextColor,
                            specialKeyBackgroundColor = specialKeyBgColor,
                            keyboardBackgroundColor = keyboardBgColor,
                            modifier = Modifier.weight(1f),
                            isDarkTheme = state.isDarkTheme,
                            themeId = state.themeId,
                            bottomActive = state.voiceBottomActive,
                            leftActive = state.voiceLeftActive,
                            rightActive = state.voiceRightActive,
                            pluginName = state.voicePluginName,
                            recognitionState = state.voiceRecognitionState,
                            recognizedText = state.voiceRecognizedText,
                            amplitude = voiceAmplitudeState.value,
                            spectrum = voiceSpectrumState.value
                        )
                    }
                }
            }

            val isPanelKeyboard = page is KeyboardPage.Panel
            if (isPanelKeyboard) {
                val panelType = (page as KeyboardPage.Panel).type
                // 面板圆角与平板 26 键共用同一条规则（yaml 按键盘覆盖优先 → 设备档默认，
                // 平板用大键面档）：xime.yaml 写 keyboard.key.number/symbol.corner_radius 可单独调
                val numberPanelRadius = keyCornerRadiusFor(kbKey, "number", isTablet())
                val symbolPanelRadius = keyCornerRadiusFor(kbKey, "symbol", isTablet())
                when (panelType) {
                    PanelType.NUMBER -> PanelKeyboardLayout(
                        section = "number",
                        onKeyPress = { key ->
                            when (key) {
                                "shift", "shift_single", "shift_caps" -> viewModel.consumeShiftKey(key)
                                "abc" -> viewModel.exitPanel()
                                "symbol" -> {
                                    viewModel.showOverlay(OverlayRoute.Symbol)
                                }
                                "emoji" -> {
                                    callbacks.onEmoji?.invoke()
                                }
                                else -> callbacks.onKeyPress(key, false)
                            }
                        },
                        viewModel = viewModel,
                        callbacks = callbacks,
                        uiState = state,
                        isAsciiMode = state.isAsciiMode,
                        keyBackgroundColor = keyBgColor,
                        keyTextColor = keyTextColor,
                        specialKeyBackgroundColor = specialKeyBgColor,
                        bubbleBackgroundColor = specialKeyBgColor,
                        keyboardBackgroundColor = keyboardBgColor,
                        shadowEnabled = kbShadow.enabled,
                        shadowElevation = kbShadow.elevation.dp,
                        // 平板参数档：阴影圆角不小于键圆角（与主键盘同规则）
                        shadowShapeRadius = maxOf(kbShadow.shapeRadius.dp, numberPanelRadius),
                        keyCornerRadius = numberPanelRadius,
                        keySpacingX = kbKey.spacingFor("number").first?.dp ?: if (isTablet()) 4.dp else null,
                        keySpacingY = kbKey.spacingFor("number").second?.dp ?: if (isTablet()) 6.dp else null,
                        onKeyPressDown = callbacks.onKeyPressDown,
                        isFloatingMode = state.isFloatingMode,
                        specialKeyTextColor = specialKeyTextColor,
                        landscapeSplit = SettingsPreferences.isLandscapeSplitKeyboardEnabled(LocalContext.current),
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )

                    PanelType.COMMON_SYMBOL -> PanelKeyboardLayout(
                        section = "common_symbols",
                        onKeyPress = { key ->
                            when (key) {
                                "shift", "shift_single", "shift_caps" -> viewModel.consumeShiftKey(key)
                                "abc" -> {
                                    viewModel.exitPanel()
                                }
                                "number" -> {
                                    viewModel.enterPanel(PanelType.NUMBER)
                                }
                                "symbol" -> {
                                    viewModel.showOverlay(OverlayRoute.Symbol)
                                }
                                "emoji" -> {
                                    callbacks.onEmoji?.invoke()
                                }
                                else -> callbacks.onKeyPress(key, false)
                            }
                        },
                        viewModel = viewModel,
                        callbacks = callbacks,
                        uiState = state,
                        isAsciiMode = state.isAsciiMode,
                        keyBackgroundColor = keyBgColor,
                        keyTextColor = keyTextColor,
                        specialKeyBackgroundColor = specialKeyBgColor,
                        bubbleBackgroundColor = specialKeyBgColor,
                        keyboardBackgroundColor = keyboardBgColor,
                        shadowEnabled = kbShadow.enabled,
                        shadowElevation = kbShadow.elevation.dp,
                        shadowShapeRadius = maxOf(kbShadow.shapeRadius.dp, symbolPanelRadius),
                        keyCornerRadius = symbolPanelRadius,
                        keySpacingX = kbKey.spacingFor("symbol").first?.dp ?: if (isTablet()) 4.dp else null,
                        keySpacingY = kbKey.spacingFor("symbol").second?.dp ?: if (isTablet()) 6.dp else null,
                        onKeyPressDown = callbacks.onKeyPressDown,
                        isFloatingMode = state.isFloatingMode,
                        specialKeyTextColor = specialKeyTextColor,
                        landscapeSplit = SettingsPreferences.isLandscapeSplitKeyboardEnabled(LocalContext.current),
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )

                }
                // 面板键盘与主键盘共用同一份底部留白：数字输入框直接进数字面板时，
                // 不再因为缺这段 Spacer 而贴着屏幕底边（与主键盘 ?123 进入的面板高度不一致）。
                if (state.keyboardBottomPaddingDp > 0) {
                    Spacer(modifier = Modifier.height(state.keyboardBottomPaddingDp.dp))
                }
            }
            } // candidatePageExpanded else

            val configuration = LocalConfiguration.current
            val isLandscapeBottom = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        }
        }

        if (state.isDeploying) {
            val isError = state.deploymentMessage.contains("超时") || state.deploymentMessage.contains("失败")
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .background(keyboardBgColor.copy(alpha = 0.9f))
                    .clickable(enabled = isError && callbacks.onDismissDeploying != null) {
                        callbacks.onDismissDeploying?.invoke()
                    },
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = state.deploymentMessage.ifEmpty { tr(R.string.s_zhengzaichushihua) },
                        color = keyTextColor,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyLarge
                    )
                    if (isError) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = tr(R.string.s_dianjiguanbi),
                            color = keyTextColor.copy(alpha = 0.5f),
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Text(
                            text = tr(R.string.s_qingshaohou),
                            color = keyTextColor.copy(alpha = 0.7f),
                            style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        }

        // 长按候选删除自造词：键盘视图内确认覆盖层（同窗口不夺焦点，
        // 避免焦点型弹窗导致 IME 被系统收起）；确认后按来源分发——
        // 候选栏走 delete_candidate_on_current_page，展开页走全局索引删除。
        deletePending?.let { pending ->
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { deletePending = null },
                contentAlignment = Alignment.Center
            ) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.widthIn(max = 300.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                ) {
                    Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                        Text(
                            text = tr(R.string.s_shanchuzizaoci),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = tr(R.string.s_jiang_congyonghucidianzhongyichu, pending.word),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                onHapticFeedback?.invoke()
                                deletePending = null
                            }) {
                                Text(tr(R.string.s_quxiao), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(4.dp))
                            TextButton(onClick = {
                                onHapticFeedback?.invoke()
                                deletePending = null
                                pending.onConfirm()
                            }) {
                                Text(tr(R.string.s_shanchu), color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }

        if (page is KeyboardPage.Overlay) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { }
            ) {
            when (val p = page) {
                is KeyboardPage.Overlay -> when (p.route) {
                    is OverlayRoute.Menu -> MenuBar(
                        state = MenuBarState(
                            isVisible = true,
                            isDarkTheme = state.isDarkTheme,
                            darkMode = state.darkMode,
                            backgroundColor = keyboardBgColor,
                            keyBgColor = keyBgColor,
                            keyTextColor = keyTextColor,
                            isFloatingMode = state.isFloatingMode,
                            schemaSwitches = state.schemaSwitches,
                            canResizeKeyboard = !state.isHostConstrained,
                            canFloatKeyboard = !state.isHostConstrained,
                            oneHandedMode = state.oneHandedMode,
                            toolbarButtons = state.toolbarButtons,
                            toolbarPluginButtons = state.toolbarPluginButtons,
                            isSttEnabled = state.isSttEnabled,
                            privacyInputEnabled = state.privacyInputEnabled,
                        ),
                        callbacks = MenuBarCallbacks(
                            onDismiss = { onHapticFeedback?.invoke(); viewModel.closeOverlay() },
                            onClipboard = { onHapticFeedback?.invoke(); viewModel.showOverlay(OverlayRoute.Clipboard(CLIPBOARD_TAB)); callbacks.onClipboard?.invoke() },
                            onQuickSend = { onHapticFeedback?.invoke(); viewModel.showOverlay(OverlayRoute.Clipboard(QUICK_SEND_TAB)); callbacks.onQuickSend?.invoke() },
                            onKeyboardResize = { onHapticFeedback?.invoke(); callbacks.onKeyboardResize?.invoke(); viewModel.closeOverlay() },
                            onToggleOneHanded = { onHapticFeedback?.invoke(); callbacks.onToggleOneHanded?.invoke(); viewModel.closeOverlay() },
                            onEmoji = { onHapticFeedback?.invoke(); callbacks.onEmoji?.invoke() },
                            onReloadConfig = { onHapticFeedback?.invoke(); callbacks.onReloadConfig?.invoke(); viewModel.closeOverlay() },
                            onSettings = { onHapticFeedback?.invoke(); callbacks.onSettings?.invoke(); viewModel.closeOverlay() },
                            onSchemaList = { onHapticFeedback?.invoke(); viewModel.pushOverlay(OverlayRoute.SchemaList) },
                            onToggleDarkMode = { onHapticFeedback?.invoke(); callbacks.onToggleDarkMode?.invoke() },
                            onToolbarCustomize = { onHapticFeedback?.invoke(); viewModel.showOverlay(OverlayRoute.ToolbarCustomize) },
                            onFloatingModeToggle = { onHapticFeedback?.invoke(); callbacks.onFloatingModeChange?.invoke(!state.isFloatingMode); viewModel.closeOverlay() },
                            // 调整半角/全角、简/繁等开关后保持菜单栏展开，方便连续调整。
                            onToggleSchemaSwitch = { sw -> onHapticFeedback?.invoke(); callbacks.onToggleSchemaSwitch?.invoke(sw) },
                            onUpdateToolbarButtons = { buttons -> callbacks.onUpdateToolbarButtons?.invoke(buttons) },
                            // 工具面板点按分发：与候选栏工具栏按钮同一套语义
                            onToolbarButtonClick = { id ->
                                val item = resolveToolbarButtonItem(
                                    id,
                                    state.toolbarPluginButtons,
                                    state.schemaSwitches.map { it.asToolbarItem() },
                                )
                                onHapticFeedback?.invoke()
                                when (item) {
                                    is ToolbarButtonItem.Builtin -> when (item.button) {
                                        ToolbarButton.SETTINGS -> callbacks.onSettings?.invoke()
                                        ToolbarButton.EMOJI -> {
                                            viewModel.closeOverlay()
                                            callbacks.onEmoji?.invoke()
                                        }
                                        ToolbarButton.CLIPBOARD -> viewModel.showOverlay(OverlayRoute.Clipboard(CLIPBOARD_TAB))
                                        ToolbarButton.SCHEMA -> viewModel.showOverlay(OverlayRoute.SchemaList, listOf(OverlayRoute.Menu))
                                        ToolbarButton.QUICK_PHRASE -> viewModel.showOverlay(OverlayRoute.Clipboard(QUICK_SEND_TAB))
                                        ToolbarButton.SYMBOL -> viewModel.showOverlay(OverlayRoute.Symbol)
                                        ToolbarButton.UNDO -> callbacks.onToolbarEditingAction?.invoke("undo")
                                        ToolbarButton.REDO -> callbacks.onToolbarEditingAction?.invoke("redo")
                                        ToolbarButton.SELECT_ALL -> callbacks.onToolbarEditingAction?.invoke("select_all")
                                        ToolbarButton.COPY -> callbacks.onToolbarEditingAction?.invoke("copy")
                                        ToolbarButton.PASTE -> callbacks.onToolbarEditingAction?.invoke("paste")
                                        ToolbarButton.HOME -> callbacks.onToolbarEditingAction?.invoke("home")
                                        ToolbarButton.END -> callbacks.onToolbarEditingAction?.invoke("end")
                                        ToolbarButton.FLOAT -> callbacks.onFloatingModeChange?.invoke(!state.isFloatingMode)
                                        ToolbarButton.KEYBOARD_RESIZE -> {
                                            callbacks.onKeyboardResize?.invoke()
                                            viewModel.closeOverlay()
                                        }
                                        ToolbarButton.ONE_HANDED -> callbacks.onToggleOneHanded?.invoke()
                                        ToolbarButton.PRIVACY -> callbacks.onTogglePrivacyInput?.invoke()
                                        // 手写找字：菜单里直接切到手写面板（此前抛给编辑动作，没有处理器，点了没反应）
                                        ToolbarButton.HANDWRITING_LOOKUP -> {
                                            viewModel.closeOverlay()
                                            isHandwritingLookup = true
                                        }
                                        ToolbarButton.EDIT -> viewModel.showOverlay(OverlayRoute.Edit)
                                        ToolbarButton.VOICE -> callbacks.onVoiceStickyToggle?.invoke()
                                        ToolbarButton.DEBUG_GLIDE -> Unit
                                    }
                                    is ToolbarButtonItem.Plugin -> if (item.action == "open_panel") {
                                        callbacks.onOpenToolPanel?.invoke(item.pluginId)
                                    }
                                    is ToolbarButtonItem.SchemaSwitch -> {
                                        state.schemaSwitches.firstOrNull { it.asToolbarItem().id == id }
                                            ?.let { sw -> callbacks.onToggleSchemaSwitch?.invoke(sw) }
                                    }
                                    null -> Unit
                                }
                            },
                        ),
                        modifier = Modifier.fillMaxWidth().fillMaxHeight()
                    )
                    is OverlayRoute.SchemaList -> SchemaListView(
                        schemas = state.schemas,
                        currentSchemaId = state.currentSchemaId,
                        backgroundColor = keyboardBgColor,
                        accentColor = accentColor,
                        keyTextColor = keyTextColor,
                        keyBgColor = keyBgColor,
                        onSelectSchema = { schemaId ->
                            callbacks.onSwitchSchema?.invoke(schemaId)
                            viewModel.closeOverlay()
                        },
                        onBack = { viewModel.popOverlay() },
                        modifier = Modifier.fillMaxWidth().fillMaxHeight()
                    )
                    is OverlayRoute.Clipboard -> ClipboardView(
                        clipboardItems = state.clipboardItems,
                        quickSendItems = state.quickSendItems,
                        selectedTab = p.route.tab,
                        backgroundColor = keyboardBgColor,
                        keyTextColor = keyTextColor,
                        keyBgColor = keyBgColor,
                        viewModel = viewModel,
                        onSelectLink = { item ->
                            callbacks.onClipboardItemSelect?.invoke(item)
                                ?: callbacks.onClipboardSelect?.invoke(item.text)
                            viewModel.closeOverlay()
                        },
                        onSelectItem = { text ->
                            callbacks.onClipboardSelect?.invoke(text)
                            viewModel.closeOverlay()
                        },
                        onSelectImage = { item ->
                            callbacks.onClipboardImageSelect?.invoke(item)
                            viewModel.closeOverlay()
                        },
                        onShareImage = callbacks.onClipboardImageShare,
                        imageFileOf = { item -> viewModel.clipboardManager.imageFileOf(item) },
                        onSplitWords = { text, _ -> viewModel.pushOverlay(OverlayRoute.SplitWords(text)) },
                        onBack = { viewModel.closeOverlay() },
                        onClipboardTabChange = { viewModel.pushOverlay(OverlayRoute.Clipboard(it)) },
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                        onQuickSendAddClick = {
                            viewModel.closeOverlay()
                            callbacks.onShowQuickSendForm?.invoke()
                        },
                        onQuickSendEditItem = { id, text, code ->
                            viewModel.closeOverlay()
                            callbacks.onQuickSendEditItem?.invoke(id, text, code)
                        },
                        onClipboardEditItem = { item ->
                            viewModel.closeOverlay()
                            callbacks.onClipboardEditItem?.invoke(item.id, item.text)
                        },
                        onPullRemote = callbacks.onClipboardPullRemote,
                        pullRemoteAvailable = state.clipboardSyncEnabled,
                        // 拖拽发送启动成功后收起键盘：露出目标应用输入框（Gboard 式体验），
                        // 复用系统隐藏链路（clearInputState + requestHideSelf）
                        onDragSendStarted = callbacks.onHideKeyboard,
                    )
                    is OverlayRoute.ToolbarCustomize -> ToolbarCustomizeView(
                        toolbarButtons = state.toolbarButtons,
                        pluginButtons = state.toolbarPluginButtons,
                        switchItems = state.schemaSwitches.map { it.asToolbarItem() },
                        isSttEnabled = state.isSttEnabled,
                        canResizeKeyboard = !state.isHostConstrained,
                        keyTextColor = keyTextColor,
                        backgroundColor = keyboardBgColor,
                        accentColor = accentColor,
                        keyBgColor = keyBgColor,
                        onUpdateToolbarButtons = callbacks.onUpdateToolbarButtons,
                        onDismiss = { viewModel.closeOverlay() },
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        modifier = Modifier.fillMaxWidth().fillMaxHeight()
                    )
                    is OverlayRoute.Edit -> {
                        val editAction: (String) -> Unit = { action ->
                            when (action) {
                                "delete" -> callbacks.onKeyPress("delete", false)
                                "enter" -> callbacks.onKeyPress("enter", false)
                                else -> callbacks.onToolbarEditingAction?.invoke(action)
                            }
                        }
                        EditKeyboardLayout(
                            onAction = editAction,
                            onBack = { viewModel.closeOverlay() },
                            backgroundColor = keyboardBgColor,
                            textColor = keyTextColor,
                            accentColor = accentColor,
                            keyBgColor = keyBgColor,
                            bottomPaddingDp = state.keyboardBottomPaddingDp,
                            keyCornerRadius = overlayKeyCornerRadius(kbKey, isTablet()),
                            shadowEnabled = kbShadow.enabled,
                            shadowElevation = kbShadow.elevation.dp,
                            shadowShapeRadius = kbShadow.shapeRadius.dp,
                            hasSelection = state.hasSelection,
                            modifier = Modifier.fillMaxWidth().fillMaxHeight()
                        )
                    }
                    is OverlayRoute.Emoji -> EmojiKeyboardLayout(
                        onEmojiSelect = { emoji ->
                            onHapticFeedback?.invoke()
                            if (emoji == "delete") {
                                callbacks.onKeyPress("delete", false)
                            } else {
                                callbacks.onCommitText?.invoke(emoji)
                            }
                        },
                        onImageEmojiSelect = callbacks.onCommitImage,
                        onBack = { viewModel.closeOverlay() },
                        backgroundColor = keyboardBgColor,
                        textColor = keyTextColor,
                        accentColor = accentColor,
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                        onHapticFeedback = onHapticFeedback,
                    )
                    is OverlayRoute.Symbol -> SymbolKeyboardLayout(
                        onDeletePress = { callbacks.onKeyPressDown?.invoke("delete") },
                        onDeleteRelease = { callbacks.onKeyRelease?.invoke("delete") },
                        onRepeatDelete = callbacks.onRepeatDelete,
                        onSelect = { symbol ->
                            if (symbol != "delete") onHapticFeedback?.invoke()
                            if (symbol == "delete") {
                                callbacks.onKeyPress("delete", false)
                            } else {
                                (callbacks.onKeyboardLiteral ?: callbacks.onCommitText)?.invoke(symbol)
                            }
                        },
                        onBack = { viewModel.closeOverlay() },
                        backgroundColor = keyboardBgColor,
                        textColor = keyTextColor,
                        accentColor = accentColor,
                        keyBgColor = keyBgColor,
                        specialKeyBgColor = specialKeyBgColor,
                        specialKeyTextColor = specialKeyTextColor,
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                        onHapticFeedback = onHapticFeedback,
                    )
                    is OverlayRoute.SplitWords -> SplitWordsView(
                        text = p.route.text,
                        backgroundColor = keyboardBgColor,
                        viewModel = viewModel,
                        onBack = { viewModel.popOverlay() },
                        onNavigateToQuickSend = { viewModel.pushOverlay(OverlayRoute.Clipboard(QUICK_SEND_TAB)) },
                        onSelectChar = { char -> callbacks.onCommitText?.invoke(char) },
                        onDeleteText = { count -> callbacks.onDeleteText?.invoke(count) },
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        modifier = Modifier.fillMaxWidth().fillMaxHeight()
                    )
                    is OverlayRoute.ToolPanel -> InfoPanel(
                        title = state.toolPanelTitle,
                        nodes = state.toolPanelUiNodes ?: emptyList(),
                        items = state.toolPanelItems,
                        isLoading = state.toolPanelLoading,
                        backgroundColor = keyboardBgColor,
                        textColor = keyTextColor,
                        accentColor = accentColor,
                        itemBgColor = keyBgColor,
                        bottomPaddingDp = state.keyboardBottomPaddingDp,
                        onClose = { callbacks.onToolPanelClose?.invoke() },
                        onAction = { actionId -> callbacks.onToolPanelAction?.invoke(actionId) },
                        onItemClick = { item -> callbacks.onToolPanelItemClick?.invoke(item) },
                        modifier = Modifier.fillMaxWidth().fillMaxHeight()
                    )
                }
                else -> {}
            }
        }
        }
    }
    }
}
}


/** 长按删除待确认项：词文本 + 用户确认后执行的删除动作（候选栏/展开页共用）。 */
private data class DeletePendingWord(
    val word: String,
    val onConfirm: () -> Unit,
)

/**
 * 面板类键盘（数字 / 常用符号）上的 shift / caps 键：`caps` 功能键 id 会发 "shift_caps"，
 * 而面板没有可作用的字符，这里接到与 26 键相同的 shift 状态机（大写锁定保留，回 26 键生效），
 * 返回 true 表示已消费——否则这些字符串会继续走到引擎被当成编码输入。
 */
private fun KeyboardViewModel.consumeShiftKey(key: String): Boolean = when (key) {
    "shift" -> {
        toggleShift(); true
    }
    "shift_single" -> {
        singleTapShift(); true
    }
    "shift_caps" -> {
        doubleTapShift(); true
    }
    else -> false
}
