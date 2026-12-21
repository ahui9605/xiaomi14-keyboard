package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.i18n.tr
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas

import com.kingzcheung.xime.service.displayComment
import com.kingzcheung.xime.service.isCorrectionComment
import com.kingzcheung.xime.service.PredictionManager
import android.annotation.SuppressLint
import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyRow
import com.kingzcheung.xime.correction.english.EnglishCellKind
import com.kingzcheung.xime.correction.english.EnglishPickToken
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.twotone.Edit
import androidx.compose.material.icons.twotone.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import com.kingzcheung.xime.R
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.mediaImageDrag
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.PanelType
import com.kingzcheung.xime.keyboard.ToolbarAction
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.speech.RecognitionState
import com.kingzcheung.xime.ui.CLIPBOARD_CHIP_MAX_PX
import com.kingzcheung.xime.ui.rememberClipboardImageRequest
import java.io.File

@Immutable
data class CandidateBarVisuals(
    val backgroundColor: Color,
    val textColor: Color,
    val dividerColor: Color,
    val accentColor: Color = Color(0xFF1A73E8),
    val selectedTextColor: Color = Color(0xFF1A73E8),
    val isDarkTheme: Boolean = false,
    /** 候选注释（拼音/英文）颜色；与主候选同对比度，仅靠字号区分。 */
    val commentColor: Color = textColor,
    /** 编码气泡背景：传键盘背景色，避免暗色主题下气泡又白又灰。 */
    val preeditBubbleBackground: Color = backgroundColor,
    /** 编码气泡文字：传按键文字色，与键盘正文一致。 */
    val preeditBubbleTextColor: Color = textColor,
    /** 是否显著标注第一个候选词；关闭时首个候选不加底色、不用强调文字色。 */
    val highlightFirstCandidate: Boolean = true,
)

internal fun correctionCandidateBackground(visuals: CandidateBarVisuals): Color =
    correctionCandidateBackground(visuals.backgroundColor, visuals.isDarkTheme)

internal fun correctionCandidateBackground(background: Color, isDarkTheme: Boolean): Color {
    val dark = if (background.alpha > 0.1f) background.luminance() < 0.5f else isDarkTheme
    return if (dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.085f)
}

data class CandidateBarCallbacks(
    val onCandidateSelect: (Int) -> Unit,
    val onClipboardItemSelect: ((ClipboardItem) -> String?)? = null,
    val onLogoClick: (() -> Unit)? = null,
    /** Gboard 式工具栏编辑入口（铅笔按钮）：打开定制工具栏拖动排布。 */
    val onEditToolbar: (() -> Unit)? = null,
    val onUndoClear: (() -> Unit)? = null,
    val onDismissUndoClear: (() -> Unit)? = null,
    val onBack: (() -> Unit)? = null,
    val onHideKeyboard: (() -> Unit)? = null,
    val onShowMoreCandidates: (() -> Unit)? = null,
    val onClearAssociation: (() -> Unit)? = null,
    val onInputTextClick: (() -> Unit)? = null,
    val onAssociationSelect: ((Int) -> Unit)? = null,
    val onEnglishPick: ((EnglishPickToken) -> Unit)? = null,
    val onHabitExposure: ((Long, Boolean) -> Unit)? = null,
    // 长按候选：抛事件给宿主（键盘视图内弹确认覆盖层，不弹独立窗口——
    // 焦点型弹窗会抢焦点导致 IME 被系统收起）。
    val onCandidateLongPress: ((Int) -> Unit)? = null,
    /** 常驻语音：点按候选栏的频谱区域结束识别（与轻触空格同一条结束路径）。 */
    val onVoiceStart: (() -> Unit)? = null,
    val onVoiceStop: (() -> Unit)? = null
)

@Composable
fun CandidateBar(
    state: CandidateBarState,
    page: KeyboardPage = KeyboardPage.Main(com.kingzcheung.xime.keyboard.MainType.FULL),
    candidatePageExpanded: Boolean = false,
    toolbarActions: List<ToolbarAction> = emptyList(),
    visuals: CandidateBarVisuals,
    callbacks: CandidateBarCallbacks,
    inlineSuggestions: List<*> = listOf<Any>(),
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier,
    isFloatingMode: Boolean = false,
    isVoiceSticky: Boolean = false,
    voiceAmplitude: Float = 0f,
    voiceSpectrum: FloatArray = FloatArray(16),
    voiceRecognitionState: RecognitionState = RecognitionState.IDLE,
    voicePluginName: String = "",
    /** 剪贴板图片候选 → 本地文件（null 时渲染占位图标）。 */
    clipboardImageFileOf: ((ClipboardItem) -> File?)? = null,
    /** 滑动解码进行中：只叠加顶缘细条，不替换候选/工具栏内容。 */
    isDecoding: Boolean = false,
    showClearUndoPrompt: Boolean = false,
    /** 上滑清空的结果提示（BRO-509）：非空时占这一格，点 × 或几秒后消失。 */
    clearNotice: String = "",
) {
    val configuration = LocalConfiguration.current
    val isLandscape = !isFloatingMode && configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    // 候选栏左右留白：参考 Gboard，首个候选和末个操作按钮都不贴屏幕边缘
    val horizontalPadding = if (state is CandidateBarState.ClipboardDisplay) 6.dp else 12.dp
    val chipColor = if (visuals.isDarkTheme) MaterialTheme.colorScheme.surfaceContainerHigh
        else MaterialTheme.colorScheme.surfaceContainerLowest
    val context = LocalContext.current

    // M3 角色色：图标按钮背景用 surface 与 primary 的混合色调（带种子色但不过于强烈），
    // 按压态用 onSurface 12% state layer
    val iconButtonContainer = androidx.compose.ui.graphics.lerp(
        MaterialTheme.colorScheme.surface,
        MaterialTheme.colorScheme.primary,
        0.15f
    )
    val iconButtonTint = MaterialTheme.colorScheme.onSurfaceVariant
    // 工具栏图标色：Gboard 深色约 #E3E3E3、浅色约 #1F1F1F，比 onSurfaceVariant 的灰更实
    val toolbarIconTint = MaterialTheme.colorScheme.onSurface
    val showComments = SettingsPreferences.showCandidateComments(context)
    val correctionBackground = correctionCandidateBackground(visuals)
    // 分割线开关：关掉后与上游排版一致（不占那 1dp，一屏多显示一两个候选）
    val showDivider = SettingsPreferences.showCandidateDivider(context)
    // 每页候选词数（默认 50，设置里可调 5~100）；候选栏与引擎分页同口径
    val pageSize = SettingsPreferences.getPageSize(context)
        .coerceIn(1, SettingsPreferences.MAX_PAGE_SIZE)
    val candidateTextSize = SettingsPreferences.getCandidateTextSize(context)
    val candidateFontFamily = AppFonts.candidateFontFamily
    val commentFontFamily = AppFonts.commentFontFamily

    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val itemPaddingPx = with(density) { 16.dp.toPx() }
    val spacingPx = with(density) { 6.dp.toPx() }

    val screenWidthPx = with(density) { LocalConfiguration.current.screenWidthDp.dp.toPx() }
    val rowPaddingPx = with(density) { 16.dp.toPx() }
    val rightSidePx = with(density) {
        val moreBtn = if (callbacks.onShowMoreCandidates != null) 38.dp.toPx() else 0f
        val clearBtn = if (callbacks.onClearAssociation != null) 38.dp.toPx() else 0f
        val hideBtn = if (callbacks.onHideKeyboard != null) 38.dp.toPx() else 0f
        rowPaddingPx + maxOf(moreBtn, clearBtn) + hideBtn + 8.dp.toPx()
    }

    // 候选行滚动状态：需在 state 分支前声明——ChineseCandidates 的 hasAnyMore
    // 叠加 canScrollForward 判断（见分支内注释）
    val candidateListState = rememberLazyListState()

    val content = CandidateBarContent.from(
        state = state,
        pageSize = pageSize,
        canScrollForward = candidateListState.canScrollForward,
    )
    val displayCandidates = content.candidates
    val displayComments = content.comments
    val displayImages = content.images
    val hasAnyMore = content.hasAnyMore
    val showLeftIcon = content.showLeftIcon

    val displayAssociation: List<String> = when (val s = state) {
        is CandidateBarState.ChineseCandidates -> remember(
            s.associationCandidates, displayCandidates, s.inputText, textMeasurer
        ) {
            if (displayCandidates.isEmpty()) {
                s.associationCandidates.take(PredictionManager.MAX_ASSOCIATION_COUNT)
            } else {
                val measureText = { text: String ->
                    textMeasurer.measure(
                        text = AnnotatedString(text),
                        style = TextStyle(fontSize = candidateTextSize.sp)
                    ).size.width.toFloat()
                }
                val leftPx = with(density) { rowPaddingPx + 32.dp.toPx() }
                val rowWidthPx = screenWidthPx - leftPx - rightSidePx
                val regularWidthPx = displayCandidates.sumOf { c ->
                    measureText(c).toDouble() + itemPaddingPx
                }.toFloat()
                val dividerWidthPx = with(density) { 12.dp.toPx() }
                val availablePx = rowWidthPx - regularWidthPx - dividerWidthPx

                var used = 0f
                val result = mutableListOf<String>()
                for (c in s.associationCandidates) {
                    val w = measureText(c) + itemPaddingPx + (if (result.isEmpty()) 0f else spacingPx)
                    if (used + w <= availablePx) {
                        used += w
                        result.add(c)
                    } else break
                }
                result
            }
        }
        is CandidateBarState.AssociationOnly ->
            s.candidates.take(PredictionManager.MAX_ASSOCIATION_COUNT)
        else -> emptyList()
    }
    val showInputTextRow = when (page) {
        is KeyboardPage.Overlay -> page.route !is OverlayRoute.Clipboard
        else -> true
    }

    val habitBatch = (state as? CandidateBarState.AssociationOnly)?.habitBatchId ?: 0L
    LaunchedEffect(displayCandidates, habitBatch, (state as? CandidateBarState.ClipboardDisplay)?.items?.firstOrNull()) {
        candidateListState.scrollToItem(0)
    }

    // 编码气泡改由独立小窗渲染，文本直接取当前候选状态（不在组合期回写状态）。
    val showRawPinyin = SettingsPreferences.showDoublePinyinRawOutput(context)
    val chineseState = state as? CandidateBarState.ChineseCandidates
    val preeditBubbleText = if (showRawPinyin) {
        DoublePinyinRawOutput.display(
            input = chineseState?.inputText.orEmpty(),
            preedit = chineseState?.preeditText.orEmpty(),
        )
    } else {
        chineseState?.preeditText?.takeIf { it.isNotEmpty() } ?: chineseState?.inputText ?: ""
    }
    val preeditBubbleCaret = chineseState?.preeditCaretPos ?: -1
    // 拼音已显示在输入框里时不画气泡；密码框、不支持 composing 的框由服务层置 false，退回气泡（BRO-518）
    val showPreeditBubble = showInputTextRow && preeditBubbleText.isNotEmpty() &&
        chineseState?.preeditInInputBox != true

    // loading 条：解码中 + 用户未关闭该提示。
    // 独立于候选状态：解码时工具栏照常渲染，避免误触后短时间内无法操作。
    val isLoading = isDecoding && SettingsPreferences.isGlideLoadingBarEnabled(context)

    // 外层 Box：候选栏内容在下，底部叠一条细 loading 条（滑动解码未出结果时滚动）。
    // 用叠加而不是加高 Column，避免候选栏在滑动中变高导致键盘整体上移。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            // 玻璃下候选栏不另画底色，透出键盘同一张磨砂底
            .background(
                if (com.kingzcheung.xime.ui.theme.GlassEffect.enabled) Color.Transparent
                else visuals.backgroundColor
            ),
    ) {
    // 编码气泡：独立小窗渲染，能画到候选栏上沿之外（窗口内越界绘制会被裁）
    if (showPreeditBubble) {
        PreeditBubblePopup(
            text = preeditBubbleText,
            caretOffset = preeditBubbleCaret,
            bubbleColor = visuals.preeditBubbleBackground,
            textColor = visuals.preeditBubbleTextColor,
            isDarkTheme = visuals.isDarkTheme,
        )
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = horizontalPadding),
        verticalArrangement = Arrangement.Center
    ) {
        if (showClearUndoPrompt) {
            Row(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight()
                        .clickable { callbacks.onUndoClear?.invoke() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr(R.string.s_chexiao), color = visuals.accentColor)
                }
                Box(
                    modifier = Modifier.size(44.dp)
                        .clickable { callbacks.onDismissUndoClear?.invoke() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr(R.string.s_guanbitishi),
                        tint = iconButtonTint,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            return@Column
        }
        if (clearNotice.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(clearNotice, color = visuals.textColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    modifier = Modifier.size(44.dp)
                        .clickable { callbacks.onDismissUndoClear?.invoke() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = tr(R.string.s_guanbitishi),
                        tint = iconButtonTint,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            return@Column
        }

        if (state is CandidateBarState.EnglishCandidates && state.row != null && !isVoiceSticky) {
            val english = state.row
            Row(Modifier.fillMaxWidth().fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.runtime.key(english.key) {
                    LazyRow(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                        itemsIndexed(english.cells) { index, cell ->
                            val token = cell.token
                            val description = when {
                                cell.automatic -> tr(R.string.english_candidate_auto_description, token.text)
                                token.kind == EnglishCellKind.ORIGINAL -> tr(R.string.english_candidate_keep_description, token.text)
                                token.kind == EnglishCellKind.PREDICTION -> tr(R.string.english_prediction_description, token.text)
                                else -> token.text
                            }
                            Box(
                                Modifier.fillParentMaxWidth(1f / 3).fillMaxHeight()
                                    .semantics {
                                        contentDescription = description
                                        onClick {
                                            callbacks.onEnglishPick?.invoke(token)
                                            true
                                        }
                                    }
                                    .tolerantClick { callbacks.onEnglishPick?.invoke(token) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    token.text,
                                    modifier = Modifier.padding(horizontal = 3.dp)
                                        .background(if (cell.automatic) correctionBackground else Color.Transparent, RoundedCornerShape(10.dp))
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                    fontFamily = candidateFontFamily,
                                    fontSize = candidateTextSize.sp,
                                    fontWeight = if (cell.automatic) FontWeight.SemiBold else FontWeight.Normal,
                                    color = visuals.textColor, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (index < english.cells.lastIndex && showDivider) {
                                    Box(Modifier.align(Alignment.CenterEnd)) { CandidateBarDivider(visuals.dividerColor) }
                                }
                            }
                        }
                    }
                }
                Box(Modifier.size(40.dp).clickable { callbacks.onClearAssociation?.invoke() }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.Close, tr(R.string.s_guanbitishi), tint = iconButtonTint)
                }
            }
            return@Column
        }
        if (isVoiceSticky) {
            // 常驻语音模式：候选栏显示语音引擎名 + 频谱。
            // 整条候选栏可点：轻触频谱即结束识别，不必非去点空格。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .clickable(enabled = callbacks.onVoiceStop != null) {
                        callbacks.onVoiceStop?.invoke()
                    },
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (voicePluginName.isNotEmpty()) {
                    Text(
                        text = voicePluginName,
                        color = visuals.textColor.copy(alpha = 0.7f),
                        fontSize = 10.sp,
                        maxLines = 1,
                        textAlign = TextAlign.Center
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    AudioSpectrumAnimation(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp, vertical = 2.dp),
                        isActive = voiceRecognitionState == RecognitionState.LISTENING ||
                            voiceRecognitionState == RecognitionState.PROCESSING,
                        amplitude = voiceAmplitude,
                        spectrum = voiceSpectrum,
                        barWidthFactor = 4f,
                        barCount = 16,
                        spacingRatio = 1.6f,
                        heightScale = 0.6f
                    )
                }
            }
            return@Column
        }

        // 编码显示在候选栏上沿的独立气泡里，栏内不保留布局空间——
        // 打字态与联想态的候选行共用同一垂直位置。
        Row(
            modifier = Modifier
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showLeftIcon) {
                when (state) {
                    is CandidateBarState.Idle, is CandidateBarState.ClipboardDisplay -> {
                        if (page is KeyboardPage.Overlay && page.route is OverlayRoute.SchemaList && callbacks.onBack != null) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(iconButtonContainer)
                                    .clickable { callbacks.onBack() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = tr(R.string.s_fanhuicaidan),
                                    tint = visuals.accentColor,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(if (state is CandidateBarState.ClipboardDisplay) 36.dp else 32.dp)
                                    .clip(CircleShape)
                                    // 不铺底色：Gboard 的面板按钮是纯图标，和工具栏其它图标同款
                                    .clickable {
                                        if (state is CandidateBarState.ClipboardDisplay) callbacks.onClearAssociation?.invoke()
                                        callbacks.onLogoClick?.invoke()
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                // Gboard 风格的四方块图标：比品牌 logo 更能表达"展开工具面板"
                                ToolPanelGridIcon(
                                    // 中性色：与工具栏其它图标一致，不用主题蓝抢注意力；
                                    // 工具栏（Idle）下和其它工具栏图标同为 onSurface，剪贴板那一排保持原样
                                    tint = if (state is CandidateBarState.Idle) toolbarIconTint else iconButtonTint,
                                    modifier = Modifier.size(20.dp),
                                    contentDescription = tr(R.string.s_dakaigongjumianban),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    else -> {}
                }
            }

            if (inlineSuggestions.isNotEmpty()) {
                BoxWithConstraints(modifier = Modifier.weight(1f)) {
                    // 建议宽度不超过本行实际分到的栏宽（独占候选栏时仍为 180dp）：
                    // 与候选/剪贴板同显时本行只有一半栏宽，固定 180dp 会越界——
                    // InlineContentView 是独立 surface 渲染，clipToBounds 裁不住，
                    // 越界部分会压到右侧候选上（issue #1136）。
                    val suggestionWidth = minOf(maxWidth, 180.dp)
                    LazyRow(
                        // 占满配额：内容少时建议靠左、右侧留白到收起按钮（收起按钮
                        // 因此固定最右）；内容超出配额时占满并可横向滑动查看后续建议；
                        // clipToBounds：滑动时滑出边界的建议裁剪掉，避免与左侧 logo 重叠
                        modifier = Modifier
                            .fillMaxWidth()
                            .clipToBounds(),
                    ) {
                        itemsIndexed(inlineSuggestions, key = { index, _ -> index }) { _, suggestion ->
                            Box(modifier = Modifier.fillMaxHeight()) {
                                InlineSuggestionView(
                                    suggestion = suggestion,
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .width(suggestionWidth),
                                )
                                // 每条尾部 1dp 分隔线：条目之间为间隔，最后一条的尾线
                                // 同时充当与候选词区的分界（与旧平铺布局视觉一致）
                                InlineSuggestionDivider(
                                    modifier = Modifier.align(Alignment.CenterEnd),
                                    color = visuals.dividerColor,
                                )
                            }
                        }
                    }
                }
            }

            if (habitBatch != 0L && inlineSuggestions.isEmpty()) {
                LaunchedEffect(habitBatch, candidateListState) {
                    try {
                        snapshotFlow {
                            val layout = candidateListState.layoutInfo
                            layout.visibleItemsInfo.any {
                                it.key == "assoc-$habitBatch-0" && it.offset >= layout.viewportStartOffset &&
                                    it.offset + it.size <= layout.viewportEndOffset
                            }
                        }.collect { callbacks.onHabitExposure?.invoke(habitBatch, it) }
                    } finally {
                        callbacks.onHabitExposure?.invoke(habitBatch, false)
                    }
                }
            }
            LazyRow(
                modifier = if (state is CandidateBarState.Idle) Modifier else Modifier.weight(1f),
                state = candidateListState,
                horizontalArrangement = Arrangement.spacedBy(
                    6.dp, if (state is CandidateBarState.ClipboardDisplay) Alignment.CenterHorizontally else Alignment.Start
                ),
                // 图片候选芯片比文字候选高：居中对齐，避免同排文字候选被顶到上沿
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(displayCandidates, key = { index, _ ->
                    val card = (state as? CandidateBarState.ClipboardDisplay)?.items?.getOrNull(index)
                    if (card == null) index else "clip:${card.id}:$index"
                }) { index, candidate ->
                    val clipboardItem = (state as? CandidateBarState.ClipboardDisplay)?.items?.getOrNull(index)
                    val selectItem: () -> Unit = {
                        if (clipboardItem != null && callbacks.onClipboardItemSelect != null) {
                            callbacks.onClipboardItemSelect.invoke(clipboardItem)
                        } else callbacks.onCandidateSelect(index)
                    }
                    val imageItem = displayImages.getOrNull(index)
                    val hasFollowing = index < displayCandidates.lastIndex ||
                        displayAssociation.isNotEmpty()
                    if (state is CandidateBarState.ClipboardDisplay) {
                        ClipboardCard(
                            candidate, imageItem,
                            imageItem?.let { clipboardImageFileOf?.invoke(it) },
                            MaterialTheme.colorScheme.onSurface, chipColor, selectItem, callbacks.onHideKeyboard
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            val comment = if (state is CandidateBarState.Calculator) ""
                                else displayComments.getOrNull(index).orEmpty()
                            CandidateItem(
                                text = candidate,
                                index = index,
                                onClick = selectItem,
                                onLongClick = if (callbacks.onCandidateLongPress != null) {
                                    { callbacks.onCandidateLongPress(index) }
                                } else null,
                                textColor = visuals.textColor,
                                comment = comment.displayComment(showComments),
                                isCorrection = comment.isCorrectionComment(),
                                correctionBackgroundColor = correctionBackground,
                                isSelected = index == 0 && visuals.highlightFirstCandidate,
                                accentColor = visuals.accentColor,
                                selectedTextColor = visuals.selectedTextColor,
                                commentColor = visuals.commentColor,
                                fontSize = candidateTextSize.sp,
                                candidateFontFamily = candidateFontFamily,
                                commentFontFamily = commentFontFamily,
                                minWidth = 46.dp,
                            )
                            if (hasFollowing && showDivider) CandidateBarDivider(visuals.dividerColor)
                        }
                    }
                }

                itemsIndexed(displayAssociation, key = { index, _ -> "assoc-$habitBatch-$index" }) { index, candidate ->
                    val assocState = state as? CandidateBarState.AssociationOnly
                    val comment = assocState?.comments?.getOrNull(index).orEmpty()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CandidateItem(
                            text = candidate,
                            index = -1,
                            onClick = { callbacks.onAssociationSelect?.invoke(index) },
                            textColor = visuals.textColor,
                            comment = comment.displayComment(true),
                            isCorrection = comment.isCorrectionComment(),
                            correctionBackgroundColor = correctionBackground,
                            isSelected = habitBatch == 0L && assocState?.highlightIndex == index,
                            accentColor = visuals.accentColor,
                            selectedTextColor = visuals.selectedTextColor,
                            commentColor = visuals.commentColor,
                            fontSize = candidateTextSize.sp,
                            candidateFontFamily = candidateFontFamily,
                            commentFontFamily = commentFontFamily,
                            minWidth = 46.dp,
                        )
                        if (showDivider && index < displayAssociation.lastIndex) {
                            CandidateBarDivider(visuals.dividerColor)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            when {
                // 展开页优先显示收起/返回键：选词后即使回到 Idle 也保留入口，
                // 不会出现展开页还在、却没有按钮可收起的空页。
                candidatePageExpanded -> {
                    if (callbacks.onBack != null) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(iconButtonContainer)
                                .clickable { callbacks.onBack() },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowUp,
                                contentDescription = tr(R.string.s_fanhuijianpan),
                                tint = visuals.accentColor,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                state is CandidateBarState.Idle -> {
                    // 显示内联建议时隐藏工具栏按钮区，把宽度让给建议；logo 与
                    // 收起按钮保留，退格回到 idle 时的状态感知不变
                    if (inlineSuggestions.isEmpty()) {
                        // Gboard 式排布：图标在整行内等距铺开（SpaceEvenly 让两端留白与
                        // 图标间距一致），不再按槽宽把整组挤在中间
                        Box(
                            modifier = Modifier.weight(1f, fill = true),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (toolbarActions.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    toolbarActions.forEach { action ->
                                        val interactionSource = remember { MutableInteractionSource() }
                                        val isPressed by interactionSource.collectIsPressedAsState()
                                        // 38dp 圆形既是触区也是按压视觉
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .tolerantClick(
                                                    showRipple = false,
                                                    interactionSource = interactionSource,
                                                    onClick = action.onClick
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(CircleShape)
                                                    .background(
                                                        if (isPressed) iconButtonContainer.copy(alpha = 0.55f)
                                                        else Color.Transparent
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                ToolbarButtonIcon(
                                                    item = action.item,
                                                    tint = if (isPressed) toolbarIconTint.copy(alpha = 0.6f) else toolbarIconTint,
                                                    // 22dp：图形约 55 像素（1200 宽），和 Gboard 一样大
                                                    modifier = Modifier.size(22.dp),
                                                    iconOverride = action.iconOverride,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Gboard 式编辑入口：工具栏末端的铅笔按钮（收起键盘按钮之前）
                    if (inlineSuggestions.isEmpty() && callbacks.onEditToolbar != null) {
                        val editToolbarInteractionSource = remember { MutableInteractionSource() }
                        val isEditToolbarPressed by editToolbarInteractionSource.collectIsPressedAsState()
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isEditToolbarPressed) iconButtonContainer.copy(alpha = 0.55f)
                                    else Color.Transparent
                                )
                                .tolerantClick(
                                    showRipple = false,
                                    interactionSource = editToolbarInteractionSource,
                                    onClick = { callbacks.onEditToolbar() }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.TwoTone.Edit,
                                contentDescription = tr(R.string.s_dingzhigongjulan),
                                tint = if (isEditToolbarPressed) iconButtonTint.copy(alpha = 0.6f) else iconButtonTint,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    if (callbacks.onHideKeyboard != null) {
                        val hideKeyboardInteractionSource = remember { MutableInteractionSource() }
                        val isHideKeyboardPressed by hideKeyboardInteractionSource.collectIsPressedAsState()

                        Spacer(modifier = Modifier.width(2.dp))

                        // 最右：收起键盘 ⌄（Owner 12-17 定，不放固定麦克风）；颜色和工具栏其它图标一致
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isHideKeyboardPressed) iconButtonContainer.copy(alpha = 0.55f)
                                    else Color.Transparent
                                )
                                .clickable(
                                    interactionSource = hideKeyboardInteractionSource,
                                    indication = null,
                                    onClick = { callbacks.onHideKeyboard() }
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = tr(R.string.s_shouqijianpan),
                                tint = if (isHideKeyboardPressed) toolbarIconTint.copy(alpha = 0.6f) else toolbarIconTint,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                }
                state is CandidateBarState.ClipboardDisplay -> {
                    Box(
                        modifier = Modifier.size(34.dp).clip(CircleShape).background(chipColor)
                            .clickable(enabled = callbacks.onVoiceStart != null) { callbacks.onVoiceStart?.invoke() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Mic, tr(R.string.s_yuyinshuru),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (callbacks.onVoiceStart == null) 0.45f else 1f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                displayAssociation.isNotEmpty() && callbacks.onClearAssociation != null -> {
                    val clearInteractionSource = remember { MutableInteractionSource() }
                    val isClearPressed by clearInteractionSource.collectIsPressedAsState()

                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(28.dp)
                            .background(visuals.dividerColor).padding(end = 1.dp)
                    )
                    Box(
                        modifier = Modifier
                            .width(30.dp)
                            .height(24.dp)
                            .clip(CircleShape)
                            .background(
                                if (isClearPressed) (if (visuals.isDarkTheme) Color.White.copy(alpha = 0.15f) else Color.Black.copy(
                                    alpha = 0.1f
                                ))
                                else Color.Transparent
                            )
                            .clickable(
                                interactionSource = clearInteractionSource,
                                indication = null,
                                onClick = { callbacks.onClearAssociation() }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tr(R.string.s_qingkong),
                            color = if (isClearPressed) visuals.textColor.copy(alpha = 0.6f) else visuals.textColor,
                            fontSize = 11.sp
                        )
                    }
                }
                hasAnyMore && callbacks.onShowMoreCandidates != null -> {
                    val moreInteractionSource = remember { MutableInteractionSource() }
                    val isMorePressed by moreInteractionSource.collectIsPressedAsState()

                    Spacer(modifier = Modifier.width(4.dp))
                    Box(
                        modifier = Modifier
                            .width(30.dp)
                            .height(24.dp)
                            .clip(CircleShape)
                            .background(
                                if (isMorePressed) (if (visuals.isDarkTheme) Color.White.copy(alpha = 0.15f) else Color.Black.copy(
                                    alpha = 0.1f
                                ))
                                else Color.Transparent
                            )
                            .clickable(
                                interactionSource = moreInteractionSource,
                                indication = null,
                                onClick = { callbacks.onShowMoreCandidates() }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = tr(R.string.s_gengduohouxuan),
                            tint = if (isMorePressed) visuals.textColor.copy(alpha = 0.6f) else visuals.textColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }

        // 候选栏顶缘的细 loading 条：仅滑动解码进行中显示。
        // 放顶缘而不是底缘：候选栏底边紧贴按键区，1.5dp 会被按键背景吃掉；
        // 顶缘是候选栏与上方应用的天然分界，最不打扰也最容易被看到。
        if (isLoading) {
            GlideDecodingBar(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth(),
                color = visuals.accentColor,
                trackColor = visuals.dividerColor,
            )
        }
    }
}

/**
 * 候选栏顶缘的滑动解码指示条：2dp 高的轨道上有一段高亮在往复滚动。
 *
 * 只做视觉提示，不拦截触摸（不挂 clickable/pointerInput），也不改变候选栏高度——
 * 它叠在候选栏底部像素上，避免滑动过程中键盘整体跳动。
 */
@Composable
private fun GlideDecodingBar(
    modifier: Modifier = Modifier,
    color: Color = Color(0xFF1A73E8),
    trackColor: Color = Color.Transparent,
    barHeightDp: androidx.compose.ui.unit.Dp = 2.dp,
) {
    val transition = rememberInfiniteTransition(label = "glide-decoding")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "glide-decoding-progress",
    )
    Canvas(
        modifier = modifier
            .height(barHeightDp)
            .clipToBounds(),
    ) {
        val h = size.height
        if (trackColor.alpha > 0.01f) {
            drawRect(color = trackColor.copy(alpha = 0.35f), size = size)
        }
        // 高亮段占轨道 35%，从左侧外侧滑入到右侧外侧
        val segment = size.width * 0.35f
        val start = (size.width + segment) * progress - segment
        drawRect(
            color = color,
            topLeft = Offset(start, 0f),
            size = Size(segment, h),
        )
    }
}

@Composable
internal fun ClipboardPreview(source: Any, label: String, dismiss: () -> Unit) {
    val config = LocalConfiguration.current
    val width = (config.screenWidthDp * .9f).dp
    val height = (config.screenHeightDp * .65f).dp
    val request = with(LocalDensity.current) {
        rememberClipboardImageRequest(source, width.roundToPx(), height.roundToPx())
    }
    Popup(
        popupPositionProvider = PreviewPosition,
        properties = PopupProperties(focusable = true),
        onDismissRequest = dismiss,
    ) {
        AsyncImage(
            model = request, contentDescription = label, contentScale = ContentScale.Fit,
            modifier = Modifier.size(width, height).clip(RoundedCornerShape(16.dp))
                .background(Color.Black).clickable(onClick = dismiss),
        )
    }
}

private object PreviewPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize,
    ) = IntOffset(
        (windowSize.width - popupContentSize.width) / 2,
        (windowSize.height - popupContentSize.height) / 2,
    )
}

@Composable
private fun ClipboardCard(
    preview: String,
    image: ClipboardItem?,
    file: File?,
    textColor: Color,
    containerColor: Color,
    onClick: () -> Unit,
    onDragStarted: (() -> Unit)?,
) {
    val label = when {
        image == null -> preview
        image.isScreenshot -> tr(R.string.s_clipboard_screenshot)
        image.mediaUri != null -> tr(R.string.s_clipboard_photo)
        else -> tr(R.string.s_tupian_2)
    }
    val source = image?.mediaUri ?: file
    val action = if (source != null) {
        var showPreview by remember(source) { mutableStateOf(false) }
        if (showPreview) ClipboardPreview(source, label) { showPreview = false }
        if (image?.mediaUri != null) {
            Modifier.mediaImageDrag(image, onClick, { showPreview = true }, onDragStarted)
        } else Modifier.combinedClickable(onClick = onClick, onLongClick = { showPreview = true })
    } else Modifier.clickable(onClick = onClick)
    Row(
        modifier = Modifier.height(34.dp).widthIn(max = 172.dp)
            .clip(CircleShape).background(containerColor).then(action)
            .padding(start = if (image == null) 12.dp else 4.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (image == null) {
            Icon(Icons.Outlined.Assignment, null, tint = textColor, modifier = Modifier.size(18.dp))
        } else {
            if (source != null) {
                AsyncImage(
                    model = rememberClipboardImageRequest(source, CLIPBOARD_CHIP_MAX_PX),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(26.dp).clip(RoundedCornerShape(9.dp))
                )
            } else {
                Icon(Icons.TwoTone.Image, tr(R.string.s_tupianyiqingli), tint = textColor)
            }
        }
        Text(
            text = label,
            color = textColor, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CandidateBarDivider(color: Color) {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(18.dp)
            .background(color.copy(alpha = 0.5f))
    )
}

@Composable
fun CandidateItem(
    text: String,
    index: Int,
    onClick: () -> Unit,
    textColor: Color,
    comment: String = "",
    isSelected: Boolean = false,
    accentColor: Color = Color(0xFF1A73E8),
    selectedTextColor: Color = Color(0xFF1A73E8),
    /** 注释（拼音/英文）颜色；缺省回退主候选色。 */
    commentColor: Color = textColor,
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier,
    fontSize: androidx.compose.ui.unit.TextUnit = 19.sp,
    candidateFontFamily: androidx.compose.ui.text.font.FontFamily = androidx.compose.ui.text.font.FontFamily.Default,
    commentFontFamily: androidx.compose.ui.text.font.FontFamily = androidx.compose.ui.text.font.FontFamily.Default,
    onLongClick: (() -> Unit)? = null,
    /** 单字候选的最小占位宽度：参考 Gboard 的宽松单元格，避免候选挤在一起。 */
    minWidth: Dp = 0.dp,
    isCorrection: Boolean = false,
    correctionBackgroundColor: Color = Color.Transparent,
) {
    Row(
        modifier = modifier
            .widthIn(min = minWidth)
            .clip(RoundedCornerShape(8.dp))
            .background(
                when {
                    isCorrection -> correctionBackgroundColor
                    isSelected -> accentColor.copy(alpha = 0.12f)
                    else -> Color.Transparent
                }
            )
            // 候选栏在 LazyRow 内且外层还有滚动手势：用 tolerantClick 容忍轻点的小位移，
            // 避免 ROM 手势判定吃掉点击（部分平板/高采样率屏幕会表现为“点候选没反应”）
            .tolerantClick(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = if (isCorrection) 10.dp else 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            color = if (isSelected) selectedTextColor else textColor,
            fontSize = fontSize,
            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
            maxLines = 1,
            fontFamily = candidateFontFamily
        )
        if (comment.isNotEmpty()) {
            Spacer(modifier = Modifier.width(3.dp))
            Text(
                text = comment,
                // 拼音注释不再用 50% 透明度：浅灰底上会几乎不可见。
                // 与主候选同对比度，靠更小字号区分层级。
                color = if (isSelected) selectedTextColor else commentColor,
                fontSize = (fontSize.value * 11f / 19f).sp,
                fontWeight = FontWeight.Normal,
                maxLines = 1,
                fontFamily = commentFontFamily
            )
        }
    }
}

/**
 * 编码气泡：独立小窗里的圆角胶囊，浮在候选栏上沿之外。
 *
 * 为什么单开一个窗口：输入法窗口会按键盘高度裁剪（玻璃模糊模式下窗口高度=内容高度），
 * 而气泡要画在候选栏顶边之外，窗口内越界绘制会被裁掉；小窗不受窗口裁剪，两者可以并存。
 *
 * 视觉与原栏内绘制一致：主题背景色的圆角胶囊（4dp 圆角），文字取按键文字色、
 * 12sp 垂直居中，与候选栏顶部留 2dp 间隙，宽度自适应，右缘超界时整体左移钳制。
 */
internal fun preeditBubbleOffset(
    anchorBounds: IntRect,
    windowSize: IntSize,
    popupContentSize: IntSize,
    leftInsetPx: Int,
    gapPx: Int,
    screenMarginPx: Int,
): IntOffset {
    val maxX = (windowSize.width - popupContentSize.width - screenMarginPx)
        .coerceAtLeast(screenMarginPx)
    val x = (anchorBounds.left + leftInsetPx).coerceIn(screenMarginPx, maxX)
    return IntOffset(x = x, y = anchorBounds.top - popupContentSize.height - gapPx)
}

/** -1/越界表示光标在末尾或非编辑态，不显示竖线；有效偏移原样返回。 */
internal fun preeditCaretDisplayOffset(caretOffset: Int, textLength: Int): Int? =
    caretOffset.takeIf { it in 0 until textLength }

@Composable
private fun PreeditBubblePopup(
    text: String,
    caretOffset: Int,
    bubbleColor: Color,
    textColor: Color,
    isDarkTheme: Boolean,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 2.dp.roundToPx() }
    val leftInsetPx = with(density) { 4.dp.roundToPx() }
    val screenMarginPx = with(density) { 4.dp.roundToPx() }

    // 气泡底色优先用传入的主题背景色；全透明时按主题深浅兜底
    // （CandidateBarVisuals 可能传透明，真实背景由外层绘制）
    val bubbleBgColor = if (bubbleColor.alpha > 0.01f) {
        bubbleColor
    } else {
        if (isDarkTheme) Color(0xFF1E1F21) else Color(0xFFF1F3F4)
    }

    val positionProvider = remember(leftInsetPx, gapPx, screenMarginPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset = preeditBubbleOffset(
                anchorBounds = anchorBounds,
                windowSize = windowSize,
                popupContentSize = popupContentSize,
                leftInsetPx = leftInsetPx,
                gapPx = gapPx,
                screenMarginPx = screenMarginPx,
            )
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        properties = PopupProperties(
            // 气泡只负责显示：不抢焦点、不吃触摸、允许画到输入法窗口边界之外
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
        ),
        onDismissRequest = {},
    ) {
        Row(
            modifier = Modifier
                .background(bubbleBgColor, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp)
                .clearAndSetSemantics {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val caret = preeditCaretDisplayOffset(caretOffset, text.length)
            if (caret != null) {
                PreeditBubbleText(text.substring(0, caret), textColor)
                Box(
                    modifier = Modifier
                        .width(1.5.dp)
                        .height(14.dp)
                        .background(textColor),
                )
                PreeditBubbleText(text.substring(caret), textColor)
            } else {
                PreeditBubbleText(text, textColor)
            }
        }
    }
}

/** 气泡内的编码文字：字号/行高与候选栏同档，单行不换行。 */
@Composable
private fun PreeditBubbleText(text: String, textColor: Color) {
    Text(
        text = text,
        color = textColor,
        fontSize = 12.sp,
        lineHeight = 14.sp,
        maxLines = 1,
    )
}

/**
 * Gboard 风格的「四个方块」工具面板图标（2×2 圆角方块）。
 *
 * 用 Canvas 画而不是内置图标：方块间隙/圆角可按视觉微调，也不依赖扩展图标库。
 */
@Composable
private fun ToolPanelGridIcon(
    tint: Color,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier.semantics { this.contentDescription = contentDescription },
    ) {
        val gap = size.width * 0.16f
        val cell = (size.width - gap) / 2f
        val radius = CornerRadius(cell * 0.26f, cell * 0.26f)
        for (row in 0..1) {
            for (col in 0..1) {
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(col * (cell + gap), row * (cell + gap)),
                    size = Size(cell, cell),
                    cornerRadius = radius,
                )
            }
        }
    }
}
