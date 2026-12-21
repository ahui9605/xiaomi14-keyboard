package com.kingzcheung.xime.ui.keyboard

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.keyboard.KeyboardDimensions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BubbleBodyHeight = KeyboardDimensions.BubbleHeightDown
private val BubbleCornerRadius = KeyboardDimensions.BubbleCornerRadius
private val BubbleScreenMargin = 4.dp

private val bubblePath = Path()
private val bubbleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val bubbleBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val bubbleLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val SHADOW_COLOR = android.graphics.Color.argb(0x26, 0, 0, 0)

data class BubbleDrawData(
    val boxLeft: Float,
    val boxTop: Float,
    val pathBodyLeft: Float,
    val pathBodyWidth: Float,
    val pointerLeftInBox: Float,
    val keyWidthPx: Float,
    val bodyHeightPx: Float,
    val pointerHeightPx: Float,
    val cornerRadiusPx: Float,
    val isLeftFlush: Boolean,
    val isRightFlush: Boolean,
    val bgColor: Int,
    val textColor: Int,
    val displayText: String?,
    val isLongPressMode: Boolean,
    val longPressItems: List<String>,
    val selectedLongPressIndex: Int,
    val bodyWidth: Float,
    val textStartX: Float,
    val keyLabelTypeface: Typeface,
    val shadowRadiusPx: Float,
    val textSizePx: Float,
    val selectedFontSizePx: Float,
    val normalFontSizePx: Float,
    val selectedBgRadiusPx: Float,
    val longPressIconBitmaps: List<Bitmap> = emptyList(),
    val accentArgb: Int = 0xFF8F73E2.toInt(),
    /** 选中项文字色：按强调色亮度取深蓝/白，保证实心圆上可读。 */
    val selectedTextColorArgb: Int = android.graphics.Color.WHITE,
    /** 单项长按：整个气泡为圆形，没有向下尖角。 */
    val isSingleLongPress: Boolean = false,
    /** 长按气泡每行列数（0 = 单行）。 */
    val longPressColumns: Int = 0,
    /** 字母键按压气泡：圆形、无尖角。 */
    val isCircularPress: Boolean = false,
)

/** 圆角气泡的半径修正（px）：在 dp 圆角（已乘气泡缩放）之上再补的像素，随字号一起放大时不失真。 */
private const val BUBBLE_RADIUS_DELTA_PX = 3f

/** 按压气泡抬起后的滞留时长：随抬起瞬间消失看不清键位提示（主流输入法约 50~80ms），取中值。 */
private const val PRESS_BUBBLE_RELEASE_DELAY_MS = 60L

/**
 * 气泡出现 / 消失动画：逐值对照 Gboard 反编译资源。
 *
 * 动画 XML res/anim/0x7f010002.xml（出现）：
 *   ```
 *   <scale interpolator=decelerate duration=@integer/0x7f0c0002
 *          pivotX=50% pivotY=100%
 *          fromXScale=0.9 toXScale=1  fromYScale=0.9 toYScale=1/>
 *   <alpha interpolator=decelerate duration=@integer/0x7f0c0003
 *          fromAlpha=0 toAlpha=1/>
 *   ```
 * 时长来自 resources.arsc 解析（res/values 未被桥接解码，直接解 arsc 取到）：
 *   - 0x7f0c0002 = 220ms（出现：缩放段）
 *   - 0x7f0c0003 = 150ms（出现：透明度段）
 *
 * 原来用 100ms、起始缩放 0.72，两项都比 Gboard 激进——尤其时长只有实际的 45%，
 * 这就是"出现动画明显不同"的主因。
 */
private const val APPEAR_SCALE_DURATION_MS = 220
private const val APPEAR_ALPHA_DURATION_MS = 150
private const val BUBBLE_SCALE_FROM = 0.9f

/**
 * 消失动画（逐值对照 Gboard 反编译资源）：
 * - res/5T8.xml：scale 1→0.9，pivotX=50% pivotY=100%，duration 220ms（0x7f0c0002）
 * - res/UXQ.xml：alpha 1→0，duration 150ms（0x7f0c0003）
 * 之前松手是瞬间移除，缺少缩回按键的收尾，长按动画因此与 Gboard 不一致。
 */
private const val HIDE_SCALE_DURATION_MS = 220
private const val HIDE_ALPHA_DURATION_MS = 150

/** Android `@android:anim/decelerate_interpolator` = PathInterpolator(0, 0, 0.2, 1)。 */
private val DecelerateEasing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

/**
 * 各布局共享的气泡状态持有器。
 *
 * 封装"按压气泡抬起后短暂滞留"逻辑：抬起瞬间不清空状态，而是保留气泡内容与位置
 * [PRESS_BUBBLE_RELEASE_DELAY_MS] 毫秒再消失；期间任意新手势（新键按压/滑动/长按）
 * 会立即取消滞留并切换为新气泡，快速连打无延迟感。
 * 仅对按压气泡滞留——滑动选择与长按选择的气泡在松手时语义上已结束（候选已提交），立即消失。
 */
class SwipeBubbleController(private val scope: CoroutineScope) {
    var state by mutableStateOf(SwipeState())
        private set
    var keyBounds by mutableStateOf(Rect(0f, 0f, 0f, 0f))
        private set
    private var releaseJob: Job? = null

    /**
     * 出现动画进度：Gboard 的 scale 与 alpha 是两个独立时长
     * （0x7f0c0002=220ms / 0x7f0c0003=150ms），因此分别跟踪。
     */
    private val scaleAnim = Animatable(1f)
    private val alphaAnim = Animatable(1f)
    /** 消失动画：1→0（缩放 220ms / 透明度 150ms，与出现独立）。 */
    private val hideScale = Animatable(1f)
    private val hideAlpha = Animatable(1f)
    /** 缩放进度 0→1。 */
    val appearProgress: Float get() = scaleAnim.value * hideScale.value
    /** 透明度进度 0→1（比缩放先完成）。 */
    val appearAlpha: Float get() = alphaAnim.value * hideAlpha.value
    private var gestureSession by mutableIntStateOf(0)
    private var animJob: Job? = null
    private var hideJob: Job? = null

    /** 按 Gboard 的两段时长收起气泡；动画结束后才真正清空状态。 */
    private fun startHide() {
        hideJob?.cancel()
        hideJob = scope.launch {
            val kept = state
            launch { hideAlpha.animateTo(0f, tween(HIDE_ALPHA_DURATION_MS, easing = DecelerateEasing)) }
            hideScale.animateTo(0f, tween(HIDE_SCALE_DURATION_MS, easing = DecelerateEasing))
            if (state === kept) state = SwipeState()
            hideScale.snapTo(1f)
            hideAlpha.snapTo(1f)
        }
    }

    fun update(newState: SwipeState, bounds: Rect) {
        releaseJob?.cancel()
        releaseJob = null
        val prev = state
        val gestureActive = newState.isSwiping || newState.isPressed || newState.isLongPress
        if (gestureActive) {
            // 新手势打断消失动画：复位到完全显示，避免气泡停在半透明状态
            hideJob?.cancel()
            hideJob = null
            scope.launch {
                hideScale.snapTo(1f)
                hideAlpha.snapTo(1f)
            }
        }
        if (!gestureActive &&
            prev.isPressed && prev.pressedText != null &&
            !prev.isSwiping && !prev.isLongPress
        ) {
            state = prev
            keyBounds = bounds
            releaseJob = scope.launch {
                delay(PRESS_BUBBLE_RELEASE_DELAY_MS)
                startHide()
            }
            return
        }
        // 新手势开始（上次无手势）→ 触发一次扩展动画
        val wasActive = prev.isSwiping || prev.isPressed || prev.isLongPress
        if (gestureActive && !wasActive) {
            gestureSession++
            animJob?.cancel()
            animJob = scope.launch {
                scaleAnim.snapTo(0f)
                alphaAnim.snapTo(0f)
                launch {
                    alphaAnim.animateTo(1f, tween(APPEAR_ALPHA_DURATION_MS, easing = DecelerateEasing))
                }
                scaleAnim.animateTo(1f, tween(APPEAR_SCALE_DURATION_MS, easing = DecelerateEasing))
            }
        }
        if (!gestureActive && (prev.isSwiping || prev.isLongPress)) {
            // 滑动选择/长按选择松手：立即走收起动画（候选已提交）
            startHide()
        }
        state = newState
        keyBounds = bounds
    }
}

@Composable
fun rememberSwipeBubbleController(): SwipeBubbleController {
    val scope = rememberCoroutineScope()
    return remember { SwipeBubbleController(scope) }
}

/**
 * 长按遮罩 + 按键气泡覆盖层。气泡状态只在这里读：按下、松手只重组这一小块，不拖着整块键盘。
 * 放在键盘 Box 最后一个子项并铺满，画在所有键之上（与原来父级 drawWithContent 先内容后气泡同序），
 * 不挂手势、不挡触摸。[fadeIn] = false 时透明度恒为 1（面板原来就不渐变）。
 */
@Composable
internal fun SwipeBubbleOverlay(
    controller: SwipeBubbleController,
    keyBackgroundColor: Color,
    keyTextColor: Color,
    accentColor: Color,
    keyboardWidth: Float,
    fadeIn: Boolean,
    modifier: Modifier,
) {
    val state = controller.state
    val keyBounds = controller.keyBounds
    val bubbleData = rememberSwipeBubbleDrawData(
        swipeState = state,
        keyBounds = keyBounds,
        keyBackgroundColor = keyBackgroundColor,
        keyTextColor = keyTextColor,
        accentColor = accentColor,
        keyWidth = if (state.isSwiping || state.isPressed) keyBounds.width else 0f,
        keyboardWidth = keyboardWidth,
    )
    Spacer(
        modifier.drawBehind {
            drawLongPressScrim(controller.state.isLongPress)
            // 动画进度在画图阶段读：每帧只重画
            bubbleData?.let {
                drawSwipeBubble(it, controller.appearProgress, if (fadeIn) controller.appearAlpha else 1f)
            }
        }
    )
}

@Composable
fun rememberSwipeBubbleDrawData(
    swipeState: SwipeState,
    keyBounds: Rect,
    keyBackgroundColor: Color,
    keyTextColor: Color,
    accentColor: Color = Color(0xFF8F73E2),
    keyWidth: Float,
    keyboardWidth: Float,
): BubbleDrawData? {
    val context = LocalContext.current
    // 点按气泡恒开：非滑动、非点按、非长按时不绘制
    if (!swipeState.isSwiping && !swipeState.isPressed && !swipeState.isLongPress) return null

    val isLongPressMode = swipeState.isLongPress && swipeState.longPressItems.isNotEmpty()
    val displayText = if (isLongPressMode) null
        else if (swipeState.isPressed) swipeState.pressedText
        else swipeState.swipeText
    if (!isLongPressMode && displayText.isNullOrEmpty()) return null

    val density = LocalDensity.current
    val referenceHeightDp =
        if (LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE) 44f else 56f
    val contentScale = adaptiveKeyContentScale(
        keyHeightDp = keyBounds.height / density.density,
        referenceHeightDp = referenceHeightDp,
    )
    val bubbleScale = adaptiveBubbleScale(contentScale)
    val rowHeightPx = with(density) { BubbleBodyHeight.toPx() } * bubbleScale
    // 长按气泡按配置列数换行（句号键 8 列 × 2 行）；其余气泡单行。
    val longPressColumns = if (isLongPressMode) {
        swipeState.longPressColumns.takeIf { it > 0 }
            ?: swipeState.longPressItems.size.coerceAtLeast(1)
    } else 0
    val longPressRows = if (isLongPressMode && longPressColumns > 0) {
        (swipeState.longPressItems.size + longPressColumns - 1) / longPressColumns
    } else 1
    // Gboard 实际观感：点按（含字母键）浮起的是**圆形**气泡。
    // 因此点按气泡与单项长按同为圆形，只有多项长按（符号/变音候选）才用圆角矩形网格。
    val singleLongPress = isLongPressMode && swipeState.longPressItems.size == 1
    val circularPress = swipeState.isPressed && !swipeState.isLongPress && swipeState.isLetterPress
    val isRoundBubble = singleLongPress || circularPress
    // 圆形气泡直径：逐值取自 Gboard 反编译资源。
    //
    // 布局 res/layout/0x7f0e063f（tag=".popup-item.for-keytop-popup"）的
    // android:minWidth 与 android:minHeight 指向同一个 attr 0x7f0402a2 —— 方形下限，
    // 这正是圆形气泡的直径来源。该 attr 在 arsc 里的取值是 40/44/46/50dp（主题变体），
    // 手机取 40dp、平板取 46dp。气泡内字号来自主题属性 0x7f0402f6 = 25/28/30dp（默认 28dp）。
    //
    // 结论：Gboard 的圆形气泡直径是**固定的 40dp 量级**，不跟随键高。
    // 之前用键高(61.8dp)当直径，比 Gboard 大 55%，这就是"大小明显不同"的主因。
    val circularBaseDp = if (bubbleScale > 1.2f) 50.dp else 46.dp
    // 用户微调：在基准直径上再补半径（直径 = +2×该值）。当前 +3px 半径，
    // 对应直径 +6px —— 字母长按/悬浮的圆形气泡看着更饱满一点。
    val circularRadiusExtraPx = 3f
    val roundTextPx = with(density) { 27.sp.toPx() }
    val roundDiameterPx = maxOf(
        with(density) { circularBaseDp.toPx() },
        roundTextPx * 1.15f + with(density) { 8.dp.toPx() },
    ) + circularRadiusExtraPx * 2f
    val bodyHeightPx = if (isRoundBubble) {
        roundDiameterPx
    } else {
        rowHeightPx * longPressRows
    }
    // Gboard MaterialPopupView：下方提示块高度 = tailSize(≈键高的一半) + 键高 - 键底内边距，
    // 宽度等于主体宽度（整块下方)，用来罩住手指按住的键位；不是细尖角。
    // 长按气泡没有下方块，整体悬在键上方。
    val pointerHeightPx = if (isLongPressMode || circularPress) 0f else keyBounds.height * 0.62f
    val cornerRadiusPx = when {
        // 圆形气泡：半径取自加高后的高度
        isRoundBubble -> bodyHeightPx / 2f
        // 多项长按气泡：圆角同样 +2px，与点击气泡的放大幅度保持一致
        isLongPressMode -> with(density) { BubbleCornerRadius.toPx() } * bubbleScale +
            BUBBLE_RADIUS_DELTA_PX
        // 点按气泡：圆角与长按气泡同步放大，保持视觉一致
        else -> with(density) { BubbleCornerRadius.toPx() } * bubbleScale +
            BUBBLE_RADIUS_DELTA_PX
    }
    val screenMarginPx = with(density) { BubbleScreenMargin.toPx() }
    val keyWidthPx = keyWidth
    // Gboard：气泡主体宽度取内容宽（文字 + 内边距）与键宽两者的较大值，不再强制 1.8 倍键宽；
    // 过宽会让气泡明显大于按键、也不再贴合键位。
    val minBodyWidthPx = keyWidthPx
    val shadowRadiusPx = with(density) { 3.dp.toPx() } * bubbleScale

    val accentArgb = accentColor.toArgb()
    val selectedTextColorArgb = if (Color(accentArgb).luminance() > 0.5f) {
        0xFF072D6B.toInt()
    } else {
        android.graphics.Color.WHITE
    }
    val bgColor = (if (swipeState.isDanger) {
        if (swipeState.isSwipeDown) Color(0xFF1A73E8) else Color(0xFFD93025)
    } else keyBackgroundColor).toArgb()
    val textColor = (if (swipeState.isDanger) Color.White else keyTextColor).toArgb()

    val keyLabelTypeface = AppFonts.keyLabelTypeface

    // 气泡字号：圆形气泡 20sp（直径已固定 40dp，字号若随键尺寸放大就会撑满圆），
    // 多项长按 18sp，滑动气泡 20sp。
    val targetTextSizeSp = if (isRoundBubble) 20.sp else if (isLongPressMode) 18.sp else 20.sp
    // 圆形气泡不再乘以 bubbleScale：直径固定为 40dp，字号也应固定，
    // 否则 20sp × 1.1558 ≈ 23sp 会把 40dp 的圆撑得过满。
    val textScale = if (isRoundBubble) 1f else bubbleScale
    val textPaint = remember(textScale, targetTextSizeSp) {
        Paint().apply {
            textSize = with(density) { targetTextSizeSp.toPx() } * textScale
            isAntiAlias = true
        }
    }

    val textSizePx = with(density) { targetTextSizeSp.toPx() } * textScale
    val cellWidthPx = if (isLongPressMode) {
        longPressCellWidthPx(
            items = swipeState.longPressItems,
            keyWidthPx = keyWidthPx,
            textSizePx = textSizePx,
            paddingPx = with(density) { 6.dp.toPx() } * bubbleScale,
            measureText = swipeState.longPressDrawableIds.isEmpty(),
        )
    } else {
        keyWidthPx
    }

    val bodyWidth = if (singleLongPress || circularPress) {
        bodyHeightPx
    } else if (isLongPressMode) {
        // 英文变音候选可能到 9 项、符号气泡 8 列，宽度必须钳制在键盘内。
        minOf(cellWidthPx * longPressColumns, keyboardWidth - screenMarginPx * 2f)
    } else {
        maxOf(textPaint.measureText(displayText!!) + with(density) { 20.dp.toPx() } * bubbleScale, minBodyWidthPx)
    }

    // 选中项字号统一放大、与气泡整体字号保持一致（避免忽大忽小）。
    val selectedFontSizePx = with(density) {
        (if (longPressRows > 1) 19.sp else 22.sp).toPx()
    } * bubbleScale
    val normalFontSizePx = with(density) { 18.sp.toPx() } * bubbleScale
    val selectedBgRadiusPx = with(density) { 6.dp.toPx() } * bubbleScale

    val pointerCenterX = keyBounds.left + keyBounds.width / 2f
    // 长按气泡按手指位置摆放：手指落在第一格中心；靠近屏幕边缘时整体左移钳制，
    // 这样右侧（如句号键）也能从当前格向左/右滑动选择，而不是从最左格开始。
    val anchorX = if (isLongPressMode && swipeState.longPressAnchorX > 0f) {
        swipeState.longPressAnchorX
    } else {
        keyBounds.left + keyBounds.width / 2f
    }
    val bodyLeft = if (isLongPressMode) {
        longPressBodyLeft(
            anchorX = anchorX,
            bodyWidthPx = bodyWidth,
            columns = longPressColumns,
            keyboardWidthPx = keyboardWidth,
            marginPx = screenMarginPx,
        )
    } else {
        (anchorX - bodyWidth / 2f).coerceIn(
            screenMarginPx,
            maxOf(screenMarginPx, keyboardWidth - bodyWidth - screenMarginPx)
        )
    }
    val bodyRight = bodyLeft + bodyWidth
    // Gboard 的下方块与主体同宽（MaterialPopupView 用主体宽度测量下方块），
    // 因此指示块左右缘直接取主体左右缘，整块罩住被按的键。
    val pointerLeft = bodyLeft
    val pointerRight = bodyRight
    val boxLeft = minOf(bodyLeft, pointerLeft)
    // 宽体（显示文字的主体）底部对齐按键顶部，悬在按键正上方不被手指遮挡；
    // 尖端从宽体底部向下延伸 pointerHeightPx（≈按键上半部）指示归属键。
    // 单项圆形气泡没有尖角，额外留 4dp 间隙。
    // 长按与短按气泡共用同一垂直位置，消除两类气泡的错位（原先 10dp/4dp/0dp 三档间隙）
    val boxTop = keyBounds.top - bodyHeightPx - with(density) { 4.dp.toPx() }
    val boxRight = maxOf(bodyRight, pointerRight)

    // 下方块与主体同宽后不再有"尖角贴边"的差异，左右缘恒等——flush 分支自然消失。
    val isLeftFlush = false
    val isRightFlush = false
    val bodyLeftInBox = bodyLeft - boxLeft
    val pointerLeftInBox = pointerLeft - boxLeft
    val pointerRightInBox = pointerLeftInBox + (pointerRight - pointerLeft)
    val pathBodyLeft = bodyLeftInBox
    val pathBodyWidth = bodyWidth

    val paddingPx = with(density) { 10.dp.toPx() } * bubbleScale

    val longPressIconBitmaps = remember(swipeState.longPressDrawableIds, textColor) {
        swipeState.longPressDrawableIds.mapNotNull { id ->
            val drawable = context.resources.getDrawable(id, context.theme)?.mutate() ?: return@mapNotNull null
            drawable.setTint(textColor)
            val w = drawable.intrinsicWidth.coerceAtLeast(1)
            val h = drawable.intrinsicHeight.coerceAtLeast(1)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val bmpCanvas = android.graphics.Canvas(bitmap)
            drawable.setBounds(0, 0, w, h)
            drawable.draw(bmpCanvas)
            bitmap
        }
    }

    return BubbleDrawData(
        boxLeft = boxLeft,
        boxTop = boxTop,
        pathBodyLeft = pathBodyLeft,
        pathBodyWidth = pathBodyWidth,
        pointerLeftInBox = pointerLeftInBox,
        keyWidthPx = keyWidthPx,
        bodyHeightPx = bodyHeightPx,
        pointerHeightPx = pointerHeightPx,
        cornerRadiusPx = cornerRadiusPx,
        isLeftFlush = isLeftFlush,
        isRightFlush = isRightFlush,
        bgColor = bgColor,
        textColor = textColor,
        displayText = displayText,
        isLongPressMode = isLongPressMode,
        longPressItems = swipeState.longPressItems,
        selectedLongPressIndex = swipeState.selectedLongPressIndex,
        bodyWidth = bodyWidth,
        textStartX = bodyLeftInBox + paddingPx,
        keyLabelTypeface = keyLabelTypeface,
        shadowRadiusPx = shadowRadiusPx,
        textSizePx = textSizePx,
        selectedFontSizePx = selectedFontSizePx,
        normalFontSizePx = normalFontSizePx,
        selectedBgRadiusPx = selectedBgRadiusPx,
        longPressIconBitmaps = longPressIconBitmaps,
        accentArgb = accentArgb,
        selectedTextColorArgb = selectedTextColorArgb,
        isSingleLongPress = singleLongPress,
        longPressColumns = longPressColumns,
        isCircularPress = circularPress,
    )
}

private fun buildBubblePath(data: BubbleDrawData): Path {
    val bodyLeft = data.pathBodyLeft
    val bodyWidth = data.pathBodyWidth
    val bodyHeight = data.bodyHeightPx
    val pointerLeft = data.pointerLeftInBox
    val pointerWidth = data.keyWidthPx
    val pointerHeight = data.pointerHeightPx
    val cornerRadius = data.cornerRadiusPx
    val isLeftFlush = data.isLeftFlush
    val isRightFlush = data.isRightFlush

    if (data.isSingleLongPress || data.isCircularPress) {
        bubblePath.rewind()
        bubblePath.addOval(0f, 0f, bodyWidth, bodyHeight, Path.Direction.CW)
        return bubblePath
    }
    if (data.isLongPressMode) {
        bubblePath.rewind()
        bubblePath.addRoundRect(
            0f, 0f, bodyWidth, bodyHeight, cornerRadius, cornerRadius, Path.Direction.CW
        )
        return bubblePath
    }

    // Gboard MaterialPopupView 几何：上方圆角矩形主体 + 底部同宽方块（罩住按下的键）。
    // 下方块比主体窄时不做喇叭口收窄，直接沿用主体左右缘、底部圆角收边。
    val bodyRight = bodyLeft + bodyWidth
    val bodyBottom = bodyHeight
    val pointerBottom = bodyBottom + pointerHeight

    val r = cornerRadius.coerceAtMost(bodyWidth / 2f).coerceAtMost(bodyHeight / 2f)
    val pr = cornerRadius.coerceAtMost(bodyWidth / 2f).coerceAtMost(pointerHeight / 2f)

    bubblePath.rewind()
    bubblePath.moveTo(bodyLeft + r, 0f)
    bubblePath.lineTo(bodyRight - r, 0f)
    bubblePath.quadTo(bodyRight, 0f, bodyRight, r)
    bubblePath.lineTo(bodyRight, pointerBottom - pr)
    bubblePath.quadTo(bodyRight, pointerBottom, bodyRight - pr, pointerBottom)
    bubblePath.lineTo(bodyLeft + pr, pointerBottom)
    bubblePath.quadTo(bodyLeft, pointerBottom, bodyLeft, pointerBottom - pr)
    bubblePath.lineTo(bodyLeft, r)
    bubblePath.quadTo(bodyLeft, 0f, bodyLeft + r, 0f)
    bubblePath.close()
    return bubblePath
}

/** 长按气泡出现时压暗键盘表层；点按/滑动气泡不触发。 */
fun DrawScope.drawLongPressScrim(visible: Boolean) {
    if (visible) {
        drawRect(Color.Black.copy(alpha = 0.20f))
    }
}

/**
 * 动画进度由调用方在 drawWithContent 里读 [SwipeBubbleController] 后传入：
 * 只在画图阶段读动画值，动画每帧只重画、不让整个键盘重组。
 */
fun DrawScope.drawSwipeBubble(data: BubbleDrawData, appearProgress: Float = 1f, appearAlpha: Float = 1f) {
    val path = buildBubblePath(data)

    // Gboard 式扩展性视觉：气泡从键侧（底部）平滑放大浮现，快速但有弹性伸展感。
    val p = appearProgress.coerceIn(0f, 1f)
    // Gboard: fromXScale/fromYScale = 0.9。早期实现取 0.72 过大，观感比 Gboard 夸张。
    val s = BUBBLE_SCALE_FROM + (1f - BUBBLE_SCALE_FROM) * p
    // 锚点＝气泡底边中点（贴近按键），气泡向上"长"出来
    // Gboard ahaa.m(): setPivotX(w*0.5), setPivotY(h) —— 支点恒在气泡底边中点。
    // 圆形气泡没有下伸方块，其底边悬在按键上方 10dp，若按体高算支点会让缩放
    // 起点离键更远；这里统一按"贴键边"取支点，保证从键上长出来。
    val pivotY = data.boxTop + data.bodyHeightPx + data.pointerHeightPx +
        if (data.isCircularPress) with(density) { 10.dp.toPx() } else 0f
    val pivot = Offset(data.boxLeft + data.bodyWidth / 2f, pivotY)
    // Gboard alpha 段单独 150ms：用独立进度，不跟随缩放
    val fillAlpha = (255 * appearAlpha.coerceIn(0f, 1f)).toInt()

    scale(scaleX = s, scaleY = s, pivot = pivot) {
    drawIntoCanvas { composeCanvas ->
        val canvas = composeCanvas.nativeCanvas
        canvas.save()
        canvas.translate(data.boxLeft, data.boxTop)

        // 阴影：向下偏移的半透明暗色路径（硬件画布兼容）。setShadowLayer 在硬件加速的
        // drawPath 上不渲染且会触发软件回退（GPU/CPU 开销），改为轻量绘制副本。
        bubbleFillPaint.color = SHADOW_COLOR
        bubbleFillPaint.alpha = (fillAlpha * 0.5f).toInt()
        canvas.save()
        canvas.translate(0f, data.shadowRadiusPx * 0.5f)
        canvas.drawPath(path, bubbleFillPaint)
        canvas.restore()
        bubbleFillPaint.color = data.bgColor
        bubbleFillPaint.alpha = fillAlpha
        canvas.drawPath(path, bubbleFillPaint)

        if (data.isLongPressMode) {
            canvas.save()
            canvas.clipRect(0f, 0f, data.bodyWidth, data.bodyHeightPx)
            val accentColor = data.accentArgb
            val columns = data.longPressColumns.coerceAtLeast(1)
            val rows = (data.longPressItems.size + columns - 1) / columns
            val cellWidth = data.bodyWidth / columns
            val cellHeight = data.bodyHeightPx / rows
            val textBounds = android.graphics.Rect()

            data.longPressItems.forEachIndexed { index, item ->
                val row = index / columns
                val col = index % columns
                val itemLeft = col * cellWidth
                val itemTop = row * cellHeight
                val itemCenterY = itemTop + cellHeight / 2f
                if (index == data.selectedLongPressIndex && !data.isSingleLongPress) {
                    // 多项气泡的选中项使用实心强调圆（设计稿：圆形而不是方形）。
                    // 单项气泡整体就是选中项，保持键帽同色圆形，不再套一圈蓝色。
                    bubbleBgPaint.color = accentColor
                    val radius = minOf(cellWidth, cellHeight) * 0.48f
                    canvas.drawCircle(
                        itemLeft + cellWidth / 2f,
                        itemCenterY,
                        radius,
                        bubbleBgPaint
                    )
                }
                if (data.longPressIconBitmaps.isNotEmpty() && index < data.longPressIconBitmaps.size) {
                    val icon = data.longPressIconBitmaps[index]
                    val iconSize = cellHeight * 0.45f
                    val iconLeft = itemLeft + (cellWidth - iconSize) / 2f
                    val iconTop = itemTop + (cellHeight - iconSize) / 2f
                    canvas.drawBitmap(
                        icon, null,
                        android.graphics.RectF(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize),
                        null
                    )
                } else {
                    val fontSize = if (index == data.selectedLongPressIndex) data.selectedFontSizePx else data.normalFontSizePx
                    bubbleLabelPaint.color = if (
                        index == data.selectedLongPressIndex && !data.isSingleLongPress
                    ) {
                        data.selectedTextColorArgb
                    } else {
                        data.textColor
                    }
                    bubbleLabelPaint.textSize = fontSize
                    bubbleLabelPaint.textAlign = Paint.Align.LEFT
                    bubbleLabelPaint.isFakeBoldText = true
                    bubbleLabelPaint.typeface = data.keyLabelTypeface
                    // 全角标点的字形墨迹偏在 em 方框左侧，按实际墨迹水平居中而不是按 advance。
                    bubbleLabelPaint.getTextBounds(item, 0, item.length, textBounds)
                    val inkCenterOffset = (textBounds.left + textBounds.right) / 2f
                    val textY = itemCenterY -
                        (bubbleLabelPaint.fontMetrics.ascent + bubbleLabelPaint.fontMetrics.descent) / 2f
                    canvas.drawText(item, itemLeft + cellWidth / 2f - inkCenterOffset, textY, bubbleLabelPaint)
                }
            }
            canvas.restore()
        } else if (data.displayText != null) {
            canvas.save()
            canvas.clipRect(0f, 0f, data.bodyWidth, data.bodyHeightPx)
            bubbleTextPaint.color = data.textColor
            bubbleTextPaint.alpha = fillAlpha
            bubbleTextPaint.textSize = data.textSizePx
            bubbleTextPaint.textAlign = Paint.Align.LEFT
            bubbleTextPaint.typeface = data.keyLabelTypeface
            bubbleTextPaint.isFakeBoldText = true
            val textCenterX = data.pathBodyLeft + data.pathBodyWidth / 2f
            val textBounds = android.graphics.Rect()
            bubbleTextPaint.getTextBounds(data.displayText, 0, data.displayText.length, textBounds)
            val inkCenterOffset = (textBounds.left + textBounds.right) / 2f
            val textY = data.bodyHeightPx / 2f - (bubbleTextPaint.fontMetrics.ascent + bubbleTextPaint.fontMetrics.descent) / 2f
            canvas.drawText(data.displayText, textCenterX - inkCenterOffset, textY, bubbleTextPaint)
            canvas.restore()
        }

        canvas.restore()
    }
    }
}
