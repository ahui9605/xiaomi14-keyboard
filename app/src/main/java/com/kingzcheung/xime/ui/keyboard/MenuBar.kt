package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.R
import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import com.kingzcheung.xime.keyboard.isBuiltinToolbarButtonAvailable
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.viewmodel.SchemaSwitchUiState
import com.kingzcheung.xime.viewmodel.currentIcon
import com.kingzcheung.xime.viewmodel.currentLabel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import android.os.SystemClock
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.twotone.Edit
import androidx.compose.material.icons.twotone.KeyboardAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

/** 工具条/工具面板统一数据项。 */
data class MenuTool(
    val id: String,
    val label: String,
    val icon: Painter? = null,
    val textIcon: String? = null,
    val action: () -> Unit,
)

data class MenuBarState(
    val isVisible: Boolean,
    val isDarkTheme: Boolean,
    val darkMode: Int = 2,
    val backgroundColor: Color,
    val keyBgColor: Color = Color.White,
    val keyTextColor: Color = Color(0xFF202124),
    val isFloatingMode: Boolean = false,
    val schemaSwitches: List<SchemaSwitchUiState> = emptyList(),
    val canResizeKeyboard: Boolean = true,
    /** 单手模式当前值（0 关闭 / 1 左手 / 2 右手），决定工具卡片显示"进入"还是"退出"。 */
    val oneHandedMode: Int = com.kingzcheung.xime.settings.OneHandedMode.OFF,
    val canFloatKeyboard: Boolean = true,
    val toolbarButtons: List<String> = emptyList(),
    val toolbarPluginButtons: List<ToolbarButtonItem.Plugin> = emptyList(),
    val isSttEnabled: Boolean = true,
    /** 隐私输入是否开启：决定卡片显示「隐私输入」还是「退出隐私输入」。 */
    val privacyInputEnabled: Boolean = false,
)

/** 工具栏顶部最多容纳的功能数（Gboard 式：顶部分散放 5 个）。 */
private const val TOOLBAR_MAX_ITEMS = 5

/** 顶部工具栏里「输入方案」槽位的虚拟 id（它不是普通工具栏按钮，单独记位置）。 */
private const val SCHEMA_SLOT_ID = "sys_schema_slot"

/** 提交顶部栏后的结果：工具栏按钮、方案按钮位置、方案按钮是否还显示。 */
internal data class StripCommit(
    val draft: List<String>,
    val schemaIndex: Int,
    val schemaVisible: Boolean,
)

/**
 * 顶部栏统一提交规则（纯函数）：
 * - 列表里还有方案槽位 → 记下它的位置，保持显示；
 * - 拖出栏外后列表里没有它 → 记成隐藏（下次打开也不出现），可从功能池再拖回；
 * - 功能数超过上限时挤掉最早的。
 */
internal fun commitStripSlots(newSlots: List<String>, maxItems: Int, insertedId: String? = null): StripCommit {
    val slots = newSlots.toMutableList()
    val limit = maxItems.coerceAtLeast(0)
    while (slots.count { it != SCHEMA_SLOT_ID } > limit) {
        val index = slots.indexOfFirst { it != SCHEMA_SLOT_ID && (limit == 0 || it != insertedId) }
        if (index < 0) break
        slots.removeAt(index)
    }
    val schemaIndex = slots.indexOf(SCHEMA_SLOT_ID)
    val draft = slots.filter { it != SCHEMA_SLOT_ID }
    return StripCommit(
        draft = draft,
        schemaIndex = if (schemaIndex >= 0) schemaIndex else draft.size,
        schemaVisible = schemaIndex >= 0,
    )
}

internal fun canSwapStripSlot(slots: List<String>, from: Int, to: Int): Boolean =
    from != to && from in slots.indices && to in slots.indices &&
        slots[from] != SCHEMA_SLOT_ID && slots[to] != SCHEMA_SLOT_ID

/** 把方案槽位插进工具栏按钮序列（slot < 0 表示放末尾）。 */
internal fun withSchemaSlot(draft: List<String>, slot: Int): List<String> {
    val index = if (slot < 0) draft.size else slot.coerceIn(0, draft.size)
    return draft.toMutableList().apply { add(index, SCHEMA_SLOT_ID) }
}

data class MenuBarCallbacks(
    val onDismiss: () -> Unit,
    val onClipboard: () -> Unit,
    val onQuickSend: () -> Unit,
    val onKeyboardResize: () -> Unit,
    /** 单手模式开关（进入/退出），由键盘服务实现。 */
    val onToggleOneHanded: (() -> Unit)? = null,
    val onEmoji: () -> Unit,
    val onReloadConfig: () -> Unit,
    val onSettings: () -> Unit,
    val onSchemaList: () -> Unit,
    val onToggleDarkMode: () -> Unit,
    val onFloatingModeToggle: (() -> Unit)? = null,
    val onToolbarCustomize: () -> Unit = {},
    val onToggleSchemaSwitch: ((SchemaSwitchUiState) -> Unit)? = null,
    val onUpdateToolbarButtons: (List<String>) -> Unit = {},
    val onToolbarButtonClick: (String) -> Unit = {},
)

/**
 * 单一工具栏状态机：普通态展示，编辑态排布，完成时一次性保存。
 * 编辑态保留顶部真实工具栏（Gboard 式）：直接在工具栏上长按拖动排序，
 * 点按移除；下方为可添加工具池，点按卡片即入栏。
 */
@Composable
fun MenuBar(
    state: MenuBarState,
    callbacks: MenuBarCallbacks,
    modifier: Modifier = Modifier,
) {
    if (!state.isVisible) return
    val context = LocalContext.current
    val textColor = state.keyTextColor
    val cardColor = state.keyBgColor

    var editing by remember { mutableStateOf(false) }
    var draft by remember(state.toolbarButtons) { mutableStateOf(state.toolbarButtons) }
    // 顶部工具栏条的屏幕区域：编辑态卡片拖入该区域即加入工具栏（Gboard 拖动到顶部栏目）
    var toolbarStripBounds by remember { mutableStateOf(Rect.Zero) }
    // 有卡片悬停在顶部栏目上方：栏目描边高亮，提示松手即入栏
    var dropActive by remember { mutableStateOf(false) }
    // 顶部各槽位中心（由 ToolbarStrip 实测回传）：外部卡片据此算插入位置
    var slotCenters by remember { mutableStateOf<Map<Int, Offset>>(emptyMap()) }
    // 外部卡片拖进来时的落点（-1 = 不在栏内）
    var externalDropIndex by remember { mutableStateOf(-1) }
    // 拖动中的磁贴：工具 + 手指位置 + 是否大卡片形态
    var dragTool by remember { mutableStateOf<MenuTool?>(null) }
    var dragCenter by remember { mutableStateOf(Offset.Zero) }
    var dragBig by remember { mutableStateOf(true) }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    val builtin = ToolbarButton.entries.filter {
        // 输入方案已固定为右端独立槽位，不再作为可拖入的功能重复出现
        it != ToolbarButton.SCHEMA &&
        isBuiltinToolbarButtonAvailable(
            it,
            state.isSttEnabled,
            { com.kingzcheung.xime.handwriting.HandwritingEngine.hasModel(context) },
            isDebugLogEnabled = SettingsPreferences.isVerboseLoggingEnabled(context),
            canResizeKeyboard = state.canResizeKeyboard,
        )
    }.map { b ->
        // 单手模式是"开关"：已开启时同一张卡片显示"退出单手模式"，图标换成四角箭头
        val oneHandedOn = b == ToolbarButton.ONE_HANDED &&
            state.oneHandedMode != com.kingzcheung.xime.settings.OneHandedMode.OFF
        // 隐私输入同样是开关：已开启时卡片显示"退出隐私输入"、图标改成睁眼
        val privacyOn = b == ToolbarButton.PRIVACY && state.privacyInputEnabled
        val label = when {
            oneHandedOn -> tr(R.string.s_tuichudanshou)
            privacyOn -> tr(R.string.s_tuichuyinsishuru)
            else -> b.label
        }
        val icon = when {
            oneHandedOn -> Icons.Filled.OpenInFull
            // 隐私已开启：划掉的眼睛（输入已隐藏/不再记录）
            privacyOn -> Icons.Rounded.VisibilityOff
            else -> b.icon
        }
        MenuTool(b.id, label, rememberVectorPainter(icon)) {
            callbacks.onToolbarButtonClick(b.id)
        }
    }
    val switches = state.schemaSwitches.map { sw ->
        val key = sw.name.ifEmpty { sw.options.joinToString("+").ifEmpty { sw.states.joinToString("+") } }
        MenuTool("switch:$key", sw.currentLabel().ifEmpty { sw.currentIcon() }, textIcon = sw.currentIcon()) {
            callbacks.onToggleSchemaSwitch?.invoke(sw)
        }
    }
    val plugins = state.toolbarPluginButtons.map { p ->
        MenuTool(p.id, p.label, textIcon = p.label.take(1)) {
            callbacks.onToolbarButtonClick(p.id)
        }
    }
    val allTools = builtin + switches + plugins
    val byId = remember(allTools) { allTools.associateBy { it.id } }
    val activeIds = (if (editing) draft else state.toolbarButtons).filter { byId.containsKey(it) }
    val activeTools = activeIds.mapNotNull { byId[it] }
    val availableTools = allTools.filter { it.id !in activeIds }
    // 可拖入工具栏的真实按钮 id（内置 + 方案开关 + 插件），系统专属动作不可入栏
    val toolbarableIds = remember(allTools) { allTools.map { it.id }.toSet() }

    // 「输入方案」作为可拖动槽位参与排序，位置持久化在 menu_schema_slot
    var schemaSlot by remember { mutableIntStateOf(SettingsPreferences.getMenuSchemaSlot(context)) }
    // 方案按钮可以从工具栏拖出去删除；删掉后它会回到下方功能池，能再拖回来
    var schemaVisible by remember { mutableStateOf(SettingsPreferences.isMenuSchemaVisible(context)) }
    val schemaTool = MenuTool(
        SCHEMA_SLOT_ID,
        tr(R.string.s_shurufangan),
        rememberVectorPainter(ToolbarButton.SCHEMA.icon),
    ) { callbacks.onSchemaList() }
    val stripTools = remember(allTools, schemaTool) { allTools + schemaTool }
    val slots = remember(draft, schemaSlot, schemaVisible, byId) {
        // 过滤失效 id（插件卸载、旧版本残留），方案按钮固定在最右端独立槽位
        val alive = draft.filter { it in byId }
        if (schemaVisible) withSchemaSlot(alive, Int.MAX_VALUE) else alive
    }

    /** 统一提交：写回工具栏按钮、方案按钮位置与可见性，拖完立刻生效。 */
    fun commitSlots(newSlots: List<String>, insertedId: String? = null) {
        val commit = commitStripSlots(newSlots, TOOLBAR_MAX_ITEMS, insertedId)
        draft = commit.draft
        schemaVisible = commit.schemaVisible
        SettingsPreferences.setMenuSchemaVisible(context, commit.schemaVisible)
        if (commit.schemaVisible) {
            schemaSlot = commit.schemaIndex
            SettingsPreferences.setMenuSchemaSlot(context, commit.schemaIndex)
        }
    }

    /** 把某个功能插到顶部栏指定位置（功能池点按/拖入都走这里）。 */
    fun addToStrip(id: String, index: Int) {
        val base = slots.toMutableList()
        base.add(index.coerceIn(0, base.size), id)
        commitSlots(base, id)
    }

    val darkLabel = when (state.darkMode) {
        0 -> tr(R.string.s_shensemoshi)
        1 -> tr(R.string.s_qiansemoshi)
        else -> tr(R.string.s_gensuixitong)
    }
    // 候选栏目功能列表：编辑/普通态一致，含方案设置（简/繁等开关）。
    // 基于 availableTools（未入栏）：拖上工具栏少一个、拖下多一个（动态池）。
    // 再附加系统专属动作（调节/深色/部署，不可入栏，常驻）。
    // 方案按钮被拖出删除后回到功能池，可再拖回/点回顶部
    // 功能池顺序：手写找字排第一、单手模式排第二，其余保持原序（稳定排序）
    val orderedTools = availableTools.sortedBy {
        when (it.id) {
            ToolbarButton.HANDWRITING_LOOKUP.id -> 0
            ToolbarButton.ONE_HANDED.id -> 1
            else -> 2
        }
    }
    val candidateTools = orderedTools +
        (if (schemaVisible) emptyList() else listOf(schemaTool)) + buildList {
        add(MenuTool("sys_dark", darkLabel, rememberVectorPainter(ToolbarButton.SYMBOL.icon), action = callbacks.onToggleDarkMode))
        add(MenuTool("sys_deploy", tr(R.string.s_bushufangan), rememberVectorPainter(ToolbarButton.SCHEMA.icon), action = callbacks.onReloadConfig))
    }

    val onDragVisual: (MenuTool?, Offset, Boolean) -> Unit = { tool, center, big ->
        dragTool = tool
        dragCenter = center
        dragBig = big
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(state.backgroundColor)
            .onGloballyPositioned { overlayOrigin = it.boundsInRoot().topLeft },
    ) {
        val side = if (maxWidth >= WIDE_CONTAINER_WIDTH) 50.dp else 16.dp
        Column(Modifier.fillMaxSize().padding(horizontal = side, vertical = 8.dp)) {
            // ===== 顶部工具栏（普通态与编辑态同一条，Gboard 式直接在栏上编辑）=====
            ToolbarStrip(
                editing = editing,
                slots = slots,
                allTools = stripTools,
                onSlotsChange = { newSlots ->
                    commitSlots(newSlots)
                    // 普通态没有"完成"按钮，拖动结果立即落盘
                    if (!editing) callbacks.onUpdateToolbarButtons(draft)
                },
                textColor = textColor,
                cardColor = cardColor,
                onDismiss = { callbacks.onDismiss() },
                onFinishEdit = {
                    callbacks.onUpdateToolbarButtons(draft)
                    editing = false
                },
                onSchemaList = { callbacks.onSchemaList() },
                onStripBounds = { toolbarStripBounds = it },
                dropHighlight = dropActive,
                externalDropIndex = if (editing) externalDropIndex else -1,
                onSlotCenters = { slotCenters = it },
                onDragVisual = onDragVisual,
            )

            if (editing) {
                ToolbarEditBody(
                    candidateTools = candidateTools,
                    toolbarableIds = toolbarableIds + SCHEMA_SLOT_ID,
                    textColor = textColor,
                    cardColor = cardColor,
                    draft = draft,
                    onDraftChange = { draft = it },
                    onAddToStrip = ::addToStrip,
                    toolbarStripBounds = toolbarStripBounds,
                    slotCenters = slotCenters,
                    onHoverStrip = { dropActive = it },
                    onDropIndex = { externalDropIndex = it },
                    onDragVisual = onDragVisual,
                    onDone = {
                        callbacks.onUpdateToolbarButtons(draft)
                        editing = false
                        externalDropIndex = -1
                    },
                )
            } else {
                ToolbarNormalBody(
                    candidateTools = candidateTools,
                    textColor = textColor,
                    cardColor = cardColor,
                    onEdit = { draft = state.toolbarButtons; editing = true },
                )
            }
        }

        // 拖动磁贴叠加层：栏内画小图标、栏外画大卡片，跨区自动切换形态
        dragTool?.let { tool ->
            DragTileOverlay(
                tool = tool,
                center = dragCenter,
                origin = overlayOrigin,
                big = dragBig,
                textColor = textColor,
                cardColor = cardColor,
            )
        }
    }
}

/**
 * 顶部工具栏条：左侧返回/收起，中间是一排「磁贴槽位」。
 *
 * 方案按钮不再固定在右端，而是作为其中一个槽位参与排序（位置记在 menu_schema_slot）。
 * 编辑态：
 * - 长按任一槽位抬起，横向经过其他槽位即交换，图标一直跟着手指；
 * - 往下拖出栏外，图标就地变成大卡片（松手即移出工具栏回到下方功能池）；
 * - 外部卡片拖进来时按落点插入，栏内用虚线圈占位预览。
 */
@Composable
private fun ToolbarStrip(
    editing: Boolean,
    slots: List<String>,
    allTools: List<MenuTool>,
    onSlotsChange: (List<String>) -> Unit,
    textColor: Color,
    cardColor: Color,
    onDismiss: () -> Unit,
    onFinishEdit: () -> Unit,
    onSchemaList: () -> Unit,
    onStripBounds: (Rect) -> Unit = {},
    dropHighlight: Boolean = false,
    externalDropIndex: Int = -1,
    onSlotCenters: (Map<Int, Offset>) -> Unit = {},
    onDragVisual: (MenuTool?, Offset, Boolean) -> Unit = { _, _, _ -> },
) {
    val positions = remember { mutableStateMapOf<Int, Offset>() }
    var dragSlot by remember { mutableStateOf(-1) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var outOfStrip by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val threshold = with(density) { 40.dp.toPx() }
    val outThreshold = with(density) { 64.dp.toPx() }
    val currentSlots by rememberUpdatedState(slots)
    val haptics = LocalHapticFeedback.current
    // 换位动画（对齐 Gboard aach：200ms 线性位移）：记住每个按钮上次的横坐标，位置变了就从旧位置滑过去
    val slideScope = androidx.compose.runtime.rememberCoroutineScope()
    val lastSlotX = remember { mutableMapOf<String, Float>() }
    val slotSlide = remember { mutableMapOf<String, androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>>() }

    // 「输入方案」固定在右端独立槽位：不参与中间那排的等距分布与互相换位
    val schemaPinned = slots.lastOrNull() == SCHEMA_SLOT_ID
    val middleSlots = if (schemaPinned) slots.dropLast(1) else slots

    // 槽位中心同步给外部（下方卡片据此算插入位置）
    LaunchedEffect(slots.size, positions.size) { onSlotCenters(positions.toMap()) }

    /**
     * 单个工具槽位：长按抬起磁贴跟手拖动，经过别的槽位即交换；拖出栏外松手即移出。
     * 单击语义按模式区分：编辑态移出工具栏，普通态执行该功能。
     */
    @Composable
    fun SlotTile(slot: Int, id: String) {
        val tool = allTools.firstOrNull { it.id == id } ?: return
        key(id) {
            val dragGuard = remember { longArrayOf(0L) }
            Box(
                Modifier
                    .padding(horizontal = 2.dp)
                    .size(40.dp)
                    .onGloballyPositioned { c ->
                        val root = c.positionInRoot()
                        positions[slot] = root + Offset(c.size.width / 2f, c.size.height / 2f)
                        val prev = lastSlotX[id]
                        lastSlotX[id] = root.x
                        if (prev != null && kotlin.math.abs(prev - root.x) > 1f) {
                            val anim = slotSlide.getOrPut(id) { androidx.compose.animation.core.Animatable(0f) }
                            slideScope.launch {
                                anim.snapTo(anim.value + prev - root.x)
                                anim.animateTo(
                                    0f,
                                    androidx.compose.animation.core.tween(200, easing = androidx.compose.animation.core.LinearEasing),
                                )
                            }
                        }
                    }
                    .graphicsLayer {
                        // 拖动中的槽位本体隐藏：视觉由根层叠加的"磁贴"承担
                        alpha = if (slot == dragSlot) 0f else 1f
                        translationX = slotSlide[id]?.value ?: 0f
                    }
                    .clip(CircleShape)
                    // Gboard 普通态图标没有底色，按下才出圆形水波；编辑态保留底色，便于看出可拖动的槽位
                    .then(if (editing) Modifier.background(cardColor) else Modifier)
                    // 长按拖动放在 clickable 外层：先拿到按下事件，单击仍交给 clickable
                    .pointerInput(id) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dragGuard[0] = SystemClock.uptimeMillis()
                                dragSlot = currentSlots.indexOf(id)
                                dragOffset = Offset.Zero
                                outOfStrip = false
                                positions[dragSlot]?.let { onDragVisual(tool, it, false) }
                            },
                            onDrag = { change, amount ->
                                change.consume()
                                dragOffset += amount
                                val from = currentSlots.indexOf(id)
                                val base = positions[from] ?: return@detectDragGesturesAfterLongPress
                                val dragged = base + dragOffset
                                // 拖出栏外：就地变回大卡片，松手即移出工具栏
                                val nowOut = dragOffset.y > outThreshold
                                if (nowOut != outOfStrip) outOfStrip = nowOut
                                onDragVisual(tool, dragged, nowOut)
                                if (nowOut) return@detectDragGesturesAfterLongPress
                                // 固定槽位只支持拖出移除，不参与换位
                                if (id == SCHEMA_SLOT_ID) return@detectDragGesturesAfterLongPress
                                var target = -1
                                var best = Float.MAX_VALUE
                                positions.forEach { (i, p) ->
                                    if (!canSwapStripSlot(currentSlots, from, i)) return@forEach
                                    val d = (p - dragged).getDistance()
                                    if (d < best) { best = d; target = i }
                                }
                                if (target >= 0 && best < threshold &&
                                    from in currentSlots.indices && target in currentSlots.indices
                                ) {
                                    val toCenter = positions[target]
                                    val mutable = currentSlots.toMutableList()
                                    val moved = mutable.removeAt(from)
                                    mutable.add(target, moved)
                                    onSlotsChange(mutable)
                                    // 扣掉新旧槽位中心差，图标留在手指下，才能一路拖过去
                                    if (toCenter != null) {
                                        dragOffset = adjustDragOffsetAfterSwap(dragOffset, base, toCenter)
                                    }
                                    dragSlot = target
                                }
                            },
                            onDragEnd = {
                                dragGuard[0] = SystemClock.uptimeMillis()
                                if (outOfStrip && id in currentSlots) {
                                    onSlotsChange(currentSlots - id)
                                }
                                dragSlot = -1
                                dragOffset = Offset.Zero
                                outOfStrip = false
                                onDragVisual(null, Offset.Zero, false)
                            },
                            onDragCancel = {
                                dragGuard[0] = SystemClock.uptimeMillis()
                                dragSlot = -1
                                dragOffset = Offset.Zero
                                outOfStrip = false
                                onDragVisual(null, Offset.Zero, false)
                            },
                        )
                    }
                    .clickable {
                        // 刚拖完的这一次抬手不要顺带触发单击
                        if (SystemClock.uptimeMillis() - dragGuard[0] < 300L) return@clickable
                        if (editing) {
                            if (id == SCHEMA_SLOT_ID) onSchemaList() else onSlotsChange(slots - id)
                        } else {
                            tool.action()
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                ToolIcon(tool, textColor, 24.dp)
            }
        }
    }

    Row(
        Modifier.fillMaxWidth().height(52.dp)
            .then(
                if (dropHighlight) {
                    Modifier.border(1.5.dp, textColor.copy(alpha = .55f), RoundedCornerShape(26.dp))
                } else Modifier
            )
            .onGloballyPositioned { c -> onStripBounds(c.boundsInRoot()) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircleAction(
            icon = if (editing) Icons.AutoMirrored.Filled.ArrowBack else Icons.Default.Close,
            tint = textColor,
            bg = cardColor,
            label = if (editing) tr(R.string.s_wancheng) else tr(R.string.s_quxiao),
            size = 24.dp,
        ) {
            if (editing) onFinishEdit() else onDismiss()
        }
        // 中间一排快捷功能：等距铺开
        Row(
            Modifier.weight(1f).padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            middleSlots.forEachIndexed { index, id ->
                // 外部拖入的落点占位：虚线圈提示"松手会插在这里"
                if (index == externalDropIndex) DropGhost(textColor)
                SlotTile(index, id)
            }
            if (externalDropIndex == middleSlots.size) DropGhost(textColor)
        }
        // 右端独立槽位：输入方案
        if (schemaPinned) {
            SlotTile(middleSlots.size, SCHEMA_SLOT_ID)
        }
    }
}

/** 外部卡片拖入时的落点占位虚线圈。 */
@Composable
private fun DropGhost(textColor: Color) {
    Box(
        Modifier.padding(horizontal = 2.dp).size(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(34.dp)
                .clip(CircleShape)
                .border(1.5.dp, textColor.copy(alpha = .45f), CircleShape)
        )
    }
}

/** 编辑态主体：Gboard 提示文案 + 候选功能 grid 两列多行（点按加入工具栏，拖到上方即插入该位置）。 */
@Composable
private fun ToolbarEditBody(
    candidateTools: List<MenuTool>,
    toolbarableIds: Set<String>,
    textColor: Color,
    cardColor: Color,
    draft: List<String>,
    onDraftChange: (List<String>) -> Unit,
    toolbarStripBounds: Rect,
    /** 把功能插到顶部栏指定位置（含方案按钮的恢复）。 */
    onAddToStrip: (String, Int) -> Unit = { _, _ -> },
    slotCenters: Map<Int, Offset>,
    onHoverStrip: (Boolean) -> Unit = {},
    onDropIndex: (Int) -> Unit = {},
    onDragVisual: (MenuTool?, Offset, Boolean) -> Unit = { _, _, _ -> },
    onDone: () -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Text(
                tr(R.string.s_tuodonggexiangyitianjiahuochongxinpaiuxu),
                color = textColor.copy(alpha = .55f),
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            // 编辑态：候选栏目 grid 两列多行（纵向滚动），卡片可像纸牌一样拖动摆放。
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                candidateTools.chunked(2).forEach { rowTools ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowTools.forEach { tool ->
                            DraggableToolCard(
                                tool = tool,
                                textColor = textColor,
                                cardColor = cardColor,
                                toolbarStripBounds = toolbarStripBounds,
                                slotCenters = slotCenters,
                                modifier = Modifier.weight(1f).height(64.dp),
                                onTap = {
                                    // 点按加入栏尾（方案按钮被删掉后也从这里回来）
                                    if (tool.id in toolbarableIds && tool.id !in draft) {
                                        onAddToStrip(tool.id, Int.MAX_VALUE)
                                    }
                                },
                                onDragIntoToolbar = { index ->
                                    if (tool.id in toolbarableIds && tool.id !in draft) {
                                        onAddToStrip(tool.id, index)
                                    }
                                },
                                onDragMove = { center, isDragging ->
                                    if (!isDragging) {
                                        onDragVisual(null, Offset.Zero, false)
                                        onDropIndex(-1)
                                    } else {
                                        // 悬停在顶部栏目上方时，卡片变形成小图标并算插入位置
                                        val over = toolbarStripBounds != Rect.Zero &&
                                            center.y <= toolbarStripBounds.bottom &&
                                            center.x >= toolbarStripBounds.left &&
                                            center.x <= toolbarStripBounds.right
                                        onDragVisual(tool, center, !over)
                                        onDropIndex(if (over) dropIndexFor(center.x, slotCenters) else -1)
                                    }
                                },
                                onHoverStrip = onHoverStrip,
                            )
                        }
                        if (rowTools.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.Center) {
                Box(
                    Modifier
                        .fillMaxWidth(.5f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardColor)
                        .clickable { onDone() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tr(R.string.s_wancheng), color = textColor, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
            Spacer(Modifier.height(6.dp))
        }
    }
}

/**
 * 由落点横坐标算插入下标：落在某槽位中心左侧就插到它前面。
 *
 * 槽位中心来自顶部横排的实测位置，因此拖到两个图标之间会插在中间，
 * 而不是像 FIFO 那样一律追加到末尾。
 */
internal fun dropIndexFor(x: Float, centers: Map<Int, Offset>): Int {
    if (centers.isEmpty()) return 0
    for ((index, center) in centers.toList().sortedBy { it.first }) {
        if (x < center.x) return index
    }
    return centers.keys.max() + 1
}

/**
 * 普通态主体：两页排版（左右滑动翻页），每页 2 列 × 3 行，按钮大小统一一致 + 右下角铅笔进入定制。
 * 展示与编辑态一致的功能列表（含方案设置）。编辑态则为两列多行 grid（见 ToolbarEditBody）。
 */
@Composable
private fun ToolbarNormalBody(
    candidateTools: List<MenuTool>,
    textColor: Color,
    cardColor: Color,
    onEdit: () -> Unit,
) {
    // 对齐 Gboard 两列三行胶囊面板
    val pageSize = 6
    val pages = candidateTools.chunked(pageSize)
    val pagerState = rememberPagerState(pageCount = { pages.size.coerceAtLeast(1) })
    Column(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            pageSpacing = 0.dp,
        ) { pageIndex ->
            val pageTools = pages.getOrNull(pageIndex) ?: emptyList()
            Column(
                Modifier.fillMaxHeight().padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pageTools.chunked(2).forEach { rowTools ->
                    Row(
                        Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        rowTools.forEach { tool ->
                            ToolCard(tool, textColor, cardColor, Modifier.weight(1f).fillMaxHeight())
                        }
                        if (rowTools.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
        // 底部：页码圆点居中，编辑入口为右下角描边胶囊（Gboard 工具栏样式）
        Box(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            // 页码圆点：6dp、间距 6dp，只有一页时不显示（对齐 Gboard PageIndicatorView）
            if (pages.size > 1) {
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(pages.size) { index ->
                        val active = index == pagerState.currentPage
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(textColor.copy(alpha = if (active) 0.9f else 0.3f))
                        )
                    }
                }
            }
            val editShape = RoundedCornerShape(50)
            Row(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clip(editShape)
                    .border(1.dp, textColor.copy(alpha = 0.5f), editShape)
                    .clickable { onEdit() }
                    .padding(horizontal = 22.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.TwoTone.Edit,
                    contentDescription = tr(R.string.s_dingzhigongjulan),
                    tint = textColor,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    bg: Color,
    label: String,
    size: Dp = 22.dp,
    buttonSize: Dp = 32.dp,
    onClick: () -> Unit,
) {
    Box(Modifier.size(buttonSize).clip(CircleShape).background(bg).clickable { onClick() }, contentAlignment = Alignment.Center) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(size))
    }
}

/**
 * 工具图标统一渲染：文字图标与矢量图标统一居中在同一 size 方框内（视觉等大、对齐一致），
 * 修复不同按钮图标大小不一、错位问题。
 */
@Composable
private fun ToolIcon(tool: MenuTool, textColor: Color, size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (tool.textIcon != null) {
            // 文字图标字号随图标框尺寸缩放，与矢量图标视觉等大、居中对齐
            Text(
                tool.textIcon,
                color = textColor.copy(alpha = .82f),
                fontSize = (size.value * 0.82f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        } else if (tool.icon != null) {
            Icon(tool.icon, tool.label, tint = textColor.copy(alpha = .82f), modifier = Modifier.fillMaxSize())
        }
    }
}

/** 工具面板网格格子：圆形图标底 + 下方单行文字（Gboard 面板样式，无右箭头）。 */
@Composable
private fun ToolGridCell(tool: MenuTool, textColor: Color, cardColor: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable { tool.action() }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(cardColor.copy(alpha = 0.88f)),
            contentAlignment = Alignment.Center,
        ) {
            ToolIcon(tool, textColor, 24.dp)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            tool.label,
            color = textColor,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ToolCard(tool: MenuTool, textColor: Color, cardColor: Color, modifier: Modifier = Modifier, onClick: () -> Unit = tool.action) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(34.dp))
            .background(cardColor.copy(alpha = 0.88f))
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ToolIcon(tool, textColor, 30.dp)
        // 文字占满剩余宽度并省略：4 个字的条目不能把右侧箭头挤出卡片
        // （此前 Text 无宽度约束 + Spacer(weight) 争抢，长标签会把 Chevron 顶到卡片外）
        Text(
            tool.label,
            color = textColor,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            // 两行：4 个字的条目（如「单手模式」「隐私输入」）不会被截成"单…"，
            // 同时 weight(1f) 保证右侧箭头永远留在卡片内
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        // 移除右箭头：Gboard 胶囊面板里无右箭头
    }
}

/**
 * 可拖动工具卡：点按加入栏尾；长按拖动跟手。
 *
 * 拖到顶部栏目上方时卡片会就地「变小图标」，落点决定插入位置，
 * 松手才真正插入；拖回下方则恢复成大卡片。
 */
@Composable
private fun DraggableToolCard(
    tool: MenuTool,
    textColor: Color,
    cardColor: Color,
    toolbarStripBounds: Rect,
    slotCenters: Map<Int, Offset>,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onDragIntoToolbar: (Int) -> Unit,
    onDragMove: (center: Offset, isDragging: Boolean) -> Unit = { _, _ -> },
    onHoverStrip: (Boolean) -> Unit = {},
) {
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dragging by remember { mutableStateOf(false) }
    var cardRootCenter by remember { mutableStateOf(Offset.Zero) }
    var added by remember { mutableStateOf(false) }
    // 是否正悬停在顶部栏目上方：拖动中只做高亮预览，松手才真正入栏（磁贴手感）
    var overStrip by remember { mutableStateOf(false) }
    var dropIndex by remember { mutableStateOf(-1) }

    Box(
        modifier = modifier
            .onGloballyPositioned { c ->
                val b = c.boundsInRoot()
                cardRootCenter = Offset((b.left + b.right) / 2f, (b.top + b.bottom) / 2f)
            }
            .graphicsLayer {
                translationX = dragOffset.x
                translationY = dragOffset.y
                // 拖到上方栏目后本体隐藏（改由叠加层画小图标），避免"大卡片悬在栏上"
                val lift = if (dragging) 1.04f else 1f
                scaleX = lift
                scaleY = lift
                // rotationZ 已移除：Gboard 拖动时不旋转
                alpha = if (dragging && overStrip) 0f else 1f
                shadowElevation = if (dragging && !overStrip) 8f else 0f
                shape = RoundedCornerShape(24.dp)
                clip = dragging && !overStrip
            }
            .pointerInput(tool.id) {
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        dragging = true
                        added = false
                        dragOffset = Offset.Zero
                        onDragMove(cardRootCenter, true)
                    },
                    onDrag = { change, amount ->
                        change.consume()
                        dragOffset += amount
                        val center = cardRootCenter + dragOffset
                        onDragMove(center, true)
                        val over = toolbarStripBounds != Rect.Zero &&
                            center.y <= toolbarStripBounds.bottom &&
                            center.x >= toolbarStripBounds.left &&
                            center.x <= toolbarStripBounds.right
                        if (over != overStrip) {
                            overStrip = over
                            onHoverStrip(over)
                        }
                        dropIndex = if (over) dropIndexFor(center.x, slotCenters) else -1
                    },
                    onDragEnd = {
                        // 松手时才吸附：悬停在栏目上方就插到当前落点
                        if (!added && overStrip) {
                            added = true
                            onDragIntoToolbar(dropIndex.coerceAtLeast(0))
                        }
                        overStrip = false
                        dropIndex = -1
                        onHoverStrip(false)
                        dragging = false
                        dragOffset = Offset.Zero
                        onDragMove(Offset.Zero, false)
                    },
                    onDragCancel = {
                        overStrip = false
                        dropIndex = -1
                        onHoverStrip(false)
                        dragging = false
                        dragOffset = Offset.Zero
                        onDragMove(Offset.Zero, false)
                    },
                )
            }
    ) {
        ToolCard(tool, textColor, cardColor, Modifier.fillMaxSize(), onClick = onTap)
    }
}

/** 拖动中的磁贴叠加层：栏内是小图标，栏外是大卡片，跨区时形态自动切换。 */
@Composable
private fun DragTileOverlay(
    tool: MenuTool,
    center: Offset,
    origin: Offset,
    big: Boolean,
    textColor: Color,
    cardColor: Color,
) {
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    val width = if (big) 220.dp else 44.dp
    val height = if (big) 64.dp else 44.dp
    Box(
        Modifier
            .onSizeChanged { size = it }
            .offset {
                androidx.compose.ui.unit.IntOffset(
                    (center.x - origin.x - size.width / 2).toInt(),
                    (center.y - origin.y - size.height / 2).toInt(),
                )
            }
            .graphicsLayer {
                shadowElevation = if (big) 16f else 6f
                scaleX = 1f
                scaleY = 1f
                shape = if (big) RoundedCornerShape(24.dp) else CircleShape
                clip = true
            }
            ,
        contentAlignment = Alignment.Center,
    ) {
        if (big) {
            ToolCard(tool, textColor, cardColor, Modifier.width(width).height(height))
        } else {
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(cardColor),
                contentAlignment = Alignment.Center,
            ) {
                ToolIcon(tool, textColor, 22.dp)
            }
        }
    }
}


/**
 * 交换两个槽位后修正拖动偏移，保证被拖图标仍停在手指下。
 *
 * 视觉位置 = 槽位中心 + 偏移。交换后槽位中心从 [fromCenter] 变成 [toCenter]，
 * 若不补偿，图标会瞬间跳走，后续移动检测不到邻近槽位——
 * 表现就是长按后「一次只能往前/往后挪一格」。
 */
internal fun adjustDragOffsetAfterSwap(
    dragOffset: Offset,
    fromCenter: Offset,
    toCenter: Offset,
): Offset = dragOffset - (toCenter - fromCenter)
