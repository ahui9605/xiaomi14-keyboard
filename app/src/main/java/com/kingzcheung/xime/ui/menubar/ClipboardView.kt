package com.kingzcheung.xime.ui.menubar

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.twotone.Image
import androidx.compose.material.icons.twotone.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.clipboard.ClipboardHistory
import com.kingzcheung.xime.clipboard.HistoryWindow
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.offset
import kotlin.math.roundToInt
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.kingzcheung.xime.R
import com.kingzcheung.xime.ui.keyboard.ClipboardPreview
import com.kingzcheung.xime.clipboard.mediaImageDrag
import com.kingzcheung.xime.clipboard.ClipboardDragSender
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.RecentMediaCollector
import com.kingzcheung.xime.clipboard.clipboardLongPressDrag
import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.ui.CLIPBOARD_CARD_MAX_PX
import com.kingzcheung.xime.ui.CLIPBOARD_GALLERY_MAX_PX
import com.kingzcheung.xime.ui.keyboard.WIDE_CONTAINER_WIDTH
import com.kingzcheung.xime.ui.keyboard.tolerantClick
import com.kingzcheung.xime.ui.rememberClipboardImageRequest
import com.kingzcheung.xime.util.PermissionHelper
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import kotlinx.coroutines.launch
import java.io.File

// 保留旧入口的索引语义，顶部显示顺序为剪贴板、链接条目、快捷发送。
internal const val CLIPBOARD_TAB = 0
internal const val QUICK_SEND_TAB = 1
internal const val CLIPBOARD_LINKS_TAB = 2

@Composable
fun ClipboardView(
    clipboardItems: List<ClipboardItem>,
    quickSendItems: List<ClipboardItem>,
    selectedTab: Int,
    backgroundColor: Color,
    keyTextColor: Color,
    keyBgColor: Color,
    viewModel: KeyboardViewModel,
    onSelectItem: (String) -> Unit,
    onSelectLink: ((ClipboardItem) -> Unit)? = null,
    onSplitWords: (String, Long) -> Unit,
    onBack: (() -> Unit)? = null,
    onClipboardTabChange: ((Int) -> Unit)? = null,
    bottomPaddingDp: Int = 0,
    modifier: Modifier = Modifier,
    onQuickSendAddClick: (() -> Unit)? = null,
    onQuickSendEditItem: ((Long, String, String) -> Unit)? = null,
    onPullRemote: (() -> Unit)? = null,
    pullRemoteAvailable: Boolean = false,
    /** 编辑剪贴板文本条目（复用快捷发送表单的输入路由）。 */
    onClipboardEditItem: ((ClipboardItem) -> Unit)? = null,
    /** 图片条目点选（直插/回写由服务层处理）。 */
    onSelectImage: ((ClipboardItem) -> Unit)? = null,
    onShareImage: ((ClipboardItem) -> Unit)? = null,
    /** 图片条目 → 本地绝对文件（不存在返回 null，用于缩略图与拖拽）。 */
    imageFileOf: ((ClipboardItem) -> File?)? = null,
    /** 拖拽发送已成功启动（收起输入法，露出目标应用的接收区域）。 */
    onDragSendStarted: (() -> Unit)? = null,
) {
    // 卡片/格子背景：与菜单项背景一致（keyBgColor，浅色纯白、深色跟随 keyboard.colors）
    val itemBgColor = keyBgColor
    val textColor = keyTextColor
    val subTextColor = keyTextColor.copy(alpha = 0.65f)
    val accentColor = MaterialTheme.colorScheme.primary
    // 图标按钮容器色：surface 与 primary 的混合色调（带种子色但不过于强烈）
    val iconButtonContainer = androidx.compose.ui.graphics.lerp(
        MaterialTheme.colorScheme.surface,
        MaterialTheme.colorScheme.primary,
        0.35f
    )
    val context = LocalContext.current
    val history = remember(context) { ClipboardManager.getInstance(context).history }
    var menuAnchor by remember(selectedTab) { mutableStateOf<MenuAnchor?>(null) }
    var isMultiSelect by remember(selectedTab) { mutableStateOf(false) }
    var selectedIds by remember(selectedTab) { mutableStateOf<Set<Long>>(emptySet()) }
    var showClearConfirm by remember(selectedTab) { mutableStateOf(false) }
    var showRetentionPanel by remember { mutableStateOf(false) }

    fun exitMultiSelect() {
        isMultiSelect = false
        selectedIds = emptySet()
    }

    // 布局按父容器真实宽度自适应（悬浮卡片/键盘收窄/分屏的容器宽 ≠ 屏幕宽），
    // 不读屏幕方向：宽容器（横屏全屏）用大边距，其余按竖屏形态
    BoxWithConstraints(modifier = modifier) {
        val isWide = maxWidth >= WIDE_CONTAINER_WIDTH

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 剪贴板同样是覆盖在键盘之上的页：玻璃下用近不透明的主题底，
            // 不把下面的键盘按键透出来（与表情页一致）
            .background(
                if (com.kingzcheung.xime.ui.theme.GlassEffect.enabled) backgroundColor.copy(alpha = 0.92f)
                else backgroundColor
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isWide) 50.dp else 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(iconButtonContainer)
                    .clickable { if (showRetentionPanel) showRetentionPanel = false else onBack?.invoke() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = tr(R.string.s_guanbimianban),
                    tint = accentColor,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Box(
                modifier = Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(iconButtonContainer)
                    .padding(2.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier.fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    listOf(
                        CLIPBOARD_TAB to tr(R.string.s_jiantieban),
                        CLIPBOARD_LINKS_TAB to "链接条目",
                        QUICK_SEND_TAB to tr(R.string.s_kuaijiefasong),
                    ).forEach { (tab, label) ->
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (selectedTab == tab) accentColor else Color.Transparent)
                                .clickable { onClipboardTabChange?.invoke(tab) }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (selectedTab == tab) MaterialTheme.colorScheme.onPrimary else textColor,
                                fontSize = 11.sp,
                                maxLines = 1,
                                fontWeight = if (selectedTab == tab) FontWeight.Medium else FontWeight.Normal
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            if (selectedTab == CLIPBOARD_TAB) {
                if (isMultiSelect) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(iconButtonContainer)
                            .clickable { exitMultiSelect() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = tr(R.string.s_tuichuduoxuan),
                            tint = accentColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    // 剪贴板同步已启用（配置+启用插件）时，提供主动拉取按钮
                    if (pullRemoteAvailable && onPullRemote != null) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(iconButtonContainer)
                                .clickable(onClick = onPullRemote),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.TwoTone.Sync,
                                contentDescription = tr(R.string.s_laquyuanduanjiantieban),
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    RetentionQuickPanelButton(
                        onClick = { showRetentionPanel = true },
                        modifier = Modifier.size(28.dp),
                        tint = accentColor,
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    if (clipboardItems.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(iconButtonContainer)
                                .clickable { showClearConfirm = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteSweep,
                                contentDescription = tr(R.string.s_qingkongjiantieban),
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (selectedTab == QUICK_SEND_TAB && onQuickSendAddClick != null) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(iconButtonContainer)
                        .clickable(onClick = onQuickSendAddClick),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = tr(R.string.s_tianjiakuaijiefasong),
                        tint = accentColor,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 顶部 Tab 直接切换内容：不做左右滑动翻页（滑动手势留给列表项删除）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (selectedTab != QUICK_SEND_TAB) {
                ClipboardTabContent(
                    history = history,
                    itemBgColor = itemBgColor,
                    textColor = textColor,
                    subTextColor = subTextColor,
                    accentColor = accentColor,
                    onSelect = onSelectItem,
                    onSelectLink = onSelectLink,
                    linksOnly = selectedTab == CLIPBOARD_LINKS_TAB,
                    onRemove = { id -> viewModel.removeClipboardItem(id) },
                    onAddToQuickSend = { id -> viewModel.addToQuickSend(id) },
                    onSplitWords = onSplitWords,
                    onLongPressItem = { item, isLeftColumn ->
                        menuAnchor = MenuAnchor(item, isLeftColumn, tab = CLIPBOARD_TAB)
                    },
                    isMultiSelect = isMultiSelect,
                    selectedIds = selectedIds,
                    onToggleSelect = { id ->
                        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                    },
                    onExitMultiSelect = { exitMultiSelect() },
                    onSelectImage = onSelectImage,
                    onShareImage = onShareImage,
                    imageFileOf = imageFileOf,
                    onDragSendStarted = onDragSendStarted,
                )
            } else {
                QuickSendTabContent(
                    items = quickSendItems,
                    itemBgColor = itemBgColor,
                    textColor = textColor,
                    subTextColor = subTextColor,
                    accentColor = accentColor,
                    viewModel = viewModel,
                    onSelect = onSelectItem,
                    onQuickSendAddClick = onQuickSendAddClick,
                    onQuickSendEditItem = onQuickSendEditItem,
                    onDragSendStarted = onDragSendStarted,
                    onLongPressItem = { item, isLeftColumn ->
                        menuAnchor = MenuAnchor(item, isLeftColumn, tab = QUICK_SEND_TAB)
                    }
                )
            }
            if (showRetentionPanel) {
                RetentionQuickPanel(
                    onDismiss = { showRetentionPanel = false },
                    containerColor = backgroundColor,
                    contentColor = textColor,
                )
            }
        }

        if (isMultiSelect) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(R.string.s_yixuan_xiang, selectedIds.size),
                    color = textColor,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (selectedIds.isNotEmpty()) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        )
                        .clickable(enabled = selectedIds.isNotEmpty()) {
                            viewModel.removeClipboardItems(selectedIds.toList())
                            exitMultiSelect()
                        }
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = tr(R.string.s_shanchu),
                            color = Color.White,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(if (isWide) 15.dp else bottomPaddingDp.dp))

        menuAnchor?.let { anchor ->
            val menuItems = if (anchor.tab == CLIPBOARD_TAB) {
                if (anchor.item.isImage) {
                    listOfNotNull(
                        onShareImage?.let { share ->
                            LongPressMenuEntry(
                                icon = Icons.Filled.Share,
                                label = tr(R.string.image_paste_share_menu),
                                onClick = { share(anchor.item) },
                            )
                        },
                        LongPressMenuEntry(
                            icon = Icons.Filled.PushPin,
                            label = if (anchor.item.isPinned) tr(R.string.s_quxiaozhiding)
                            else tr(R.string.s_zhiding),
                            onClick = { viewModel.toggleClipboardPin(anchor.item.id) }
                        ),
                        LongPressMenuEntry(
                            icon = Icons.Default.DoneAll,
                            label = tr(R.string.s_duoxuan),
                            onClick = {
                                isMultiSelect = true
                                selectedIds = emptySet()
                            }
                        ),
                        LongPressMenuEntry(
                            icon = Icons.Default.Delete,
                            label = tr(R.string.s_shanchu),
                            tint = MaterialTheme.colorScheme.error,
                            onClick = {
                                viewModel.removeClipboardItem(anchor.item.id)
                            }
                        )
                    )
                } else {
                    listOfNotNull(
                        LongPressMenuEntry(
                            icon = Icons.Filled.PushPin,
                            label = if (anchor.item.isPinned) tr(R.string.s_quxiaozhiding)
                            else tr(R.string.s_zhiding),
                            onClick = { viewModel.toggleClipboardPin(anchor.item.id) }
                        ),
                        onClipboardEditItem?.let { edit ->
                            LongPressMenuEntry(
                                icon = Icons.Default.Create,
                                label = tr(R.string.s_bianji),
                                onClick = { edit(anchor.item) }
                            )
                        },
                        LongPressMenuEntry(
                            icon = Icons.Default.ContentCut,
                            label = tr(R.string.s_chaici),
                            onClick = {
                                onSplitWords(anchor.item.text, anchor.item.id)
                            }
                        ),
                        LongPressMenuEntry(
                            icon = Icons.Outlined.StarBorder,
                            label = tr(R.string.s_kuaijie),
                            onClick = {
                                viewModel.addToQuickSend(anchor.item.id)
                            }
                        ),
                        LongPressMenuEntry(
                            icon = Icons.Default.DoneAll,
                            label = tr(R.string.s_duoxuan),
                            onClick = {
                                isMultiSelect = true
                                selectedIds = emptySet()
                            }
                        ),
                        LongPressMenuEntry(
                            icon = Icons.Default.Delete,
                            label = tr(R.string.s_shanchu),
                            tint = MaterialTheme.colorScheme.error,
                            onClick = {
                                viewModel.removeClipboardItem(anchor.item.id)
                            }
                        )
                    )
                }
            } else {
                listOfNotNull(
                    LongPressMenuEntry(
                        icon = Icons.Filled.PushPin,
                        label = tr(R.string.s_zhiding),
                        onClick = {
                            viewModel.togglePinQuickSend(anchor.item.id)
                        }
                    ),
                    onQuickSendEditItem?.let { edit ->
                        LongPressMenuEntry(
                            icon = Icons.Default.Create,
                            label = tr(R.string.s_bianji),
                            onClick = {
                                edit(anchor.item.id, anchor.item.text, anchor.item.code)
                            }
                        )
                    },
                    LongPressMenuEntry(
                        icon = Icons.Default.Delete,
                        label = tr(R.string.s_shanchu),
                        tint = MaterialTheme.colorScheme.error,
                        onClick = {
                            viewModel.removeQuickSendItem(anchor.item.id)
                        }
                    )
                )
            }
            LongPressMenuOverlay(
                text = if (anchor.item.isImage) clipboardImageLabel(anchor.item) else anchor.item.text,
                isLeftColumn = anchor.isLeftColumn,
                backgroundColor = backgroundColor,
                contentBgColor = itemBgColor,
                textColor = textColor,
                onDismiss = { menuAnchor = null },
                menuItems = menuItems
            )
        }

        val historyCount = if (showClearConfirm) {
            remember(history) { history.count }.collectAsState(initial = -1).value
        } else -1
        if (showClearConfirm && historyCount >= 0) {
            ClearClipboardConfirmOverlay(
                itemCount = historyCount,
                backgroundColor = backgroundColor,
                cardBgColor = itemBgColor,
                textColor = textColor,
                subTextColor = subTextColor,
                onCancel = { showClearConfirm = false },
                onConfirm = {
                    showClearConfirm = false
                    viewModel.clearClipboard()
                }
            )
        }
    }
    }
}

@Composable
private fun ClearClipboardConfirmOverlay(
    itemCount: Int,
    backgroundColor: Color,
    cardBgColor: Color,
    textColor: Color,
    subTextColor: Color,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(backgroundColor)
            .clickable(onClick = onCancel),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = cardBgColor
        ) {
            Column(
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = tr(R.string.s_qingkongjiantieban),
                    color = textColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = tr(R.string.s_jiangshanchuquanbu_tiaojiantie_12f1e, itemCount),
                    color = subTextColor,
                    fontSize = 13.sp
                )
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 18.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tr(R.string.s_quxiao),
                            color = textColor,
                            fontSize = 13.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.error)
                            .clickable(onClick = onConfirm)
                            .padding(horizontal = 18.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tr(R.string.s_qingkong),
                            color = Color.White,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

internal data class MenuAnchor(
    val item: ClipboardItem,
    val isLeftColumn: Boolean,
    val tab: Int
)

data class LongPressMenuEntry(
    val icon: ImageVector,
    val label: String,
    val tint: Color? = null,
    val onClick: () -> Unit
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ClipboardTabContent(
    history: ClipboardHistory,
    itemBgColor: Color,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color,
    onSelect: (String) -> Unit,
    onSelectLink: ((ClipboardItem) -> Unit)? = null,
    onRemove: (Long) -> Unit,
    onAddToQuickSend: (Long) -> Unit,
    onSplitWords: (String, Long) -> Unit,
    onLongPressItem: (ClipboardItem, Boolean) -> Unit,
    isMultiSelect: Boolean = false,
    selectedIds: Set<Long> = emptySet(),
    onToggleSelect: (Long) -> Unit = {},
    onExitMultiSelect: () -> Unit = {},
    onSelectImage: ((ClipboardItem) -> Unit)? = null,
    onShareImage: ((ClipboardItem) -> Unit)? = null,
    imageFileOf: ((ClipboardItem) -> File?)? = null,
    onDragSendStarted: (() -> Unit)? = null,
    linksOnly: Boolean = false,
) {
    val view = LocalView.current
    val gridState = androidx.compose.runtime.key(linksOnly) { rememberLazyGridState() }
    var window by remember(linksOnly) { mutableStateOf(HistoryWindow()) }
    var loaded by remember(linksOnly) { mutableStateOf(false) }
    LaunchedEffect(history, linksOnly) {
        history.changes.collectLatest {
            // 深页内容变动时从原位置前一个条目继续，避免每次操作回到开头。
            val index = gridState.firstVisibleItemIndex
            val anchor = window.items.getOrNull((index - 1).coerceAtLeast(0))?.takeIf { !window.atStart || index > 25 }
            var current = HistoryWindow(atStart = anchor == null)
                .extend(history.page(anchor, false, linksOnly), false)
            if (anchor != null) {
                val previous = history.page(current.items.firstOrNull(), true, linksOnly)
                current = current.extend(previous, true)
            }
            window = current
            loaded = true
            snapshotFlow {
                val layout = gridState.layoutInfo
                val first = gridState.firstVisibleItemIndex
                val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
                when {
                    !window.atStart && first < 16 -> true to window.items.firstOrNull()?.id
                    !window.atEnd && last >= window.items.size - 18 -> false to window.items.lastOrNull()?.id
                    else -> null
                }
            }.collect { request ->
                if (request != null) {
                    val newer = request.first
                    val cursor = if (newer) window.items.firstOrNull() else window.items.lastOrNull()
                    val page = history.page(cursor, newer, linksOnly)
                    window = window.extend(page, newer)
                    androidx.compose.runtime.withFrameNanos { }
                }
            }
        }
    }
    val displayedItems = window.items
    val showMediaHint = window.atStart && !linksOnly && !isMultiSelect && RecentMediaCollector.needsPermission.value
    val media by RecentMediaCollector.items.collectAsState()
    val showMedia = window.atStart && !linksOnly && !isMultiSelect && media.isNotEmpty()
    if (displayedItems.isEmpty() && !showMedia) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (!loaded) tr(R.string.s_jiazaizhong_2) else if (linksOnly) "暂无链接条目" else tr(R.string.s_jiantiebanweikong),
                    color = subTextColor,
                    fontSize = 13.sp
                )
                if (showMediaHint) {
                    MediaPermissionHint(
                        bgColor = itemBgColor,
                        textColor = textColor,
                        accentColor = accentColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
        }
    } else {
        // 退出多选、或相册扫描晚到时相册行插到最前，不能继续锚定原先的第一张历史卡片。
        LaunchedEffect(isMultiSelect, media.isNotEmpty()) {
            if (showMedia) gridState.scrollToItem(0)
        }
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (showMediaHint) {
                item(key = "media_permission_hint", span = { GridItemSpan(maxLineSpan) }) {
                    MediaPermissionHint(bgColor = itemBgColor, textColor = textColor, accentColor = accentColor)
                }
            }
            if (showMedia) {
                item(key = "gallery", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        Text(tr(R.string.s_clipboard_gallery), color = subTextColor, fontSize = 12.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(media, key = { it.id }) { image ->
                                val label = clipboardImageLabel(image)
                                val source = image.mediaUri ?: return@items
                                var menu by remember(source) { mutableStateOf(false) }
                                var preview by remember(source) { mutableStateOf(false) }
                                if (preview) ClipboardPreview(source, label) { preview = false }
                                Box {
                                    AsyncImage(
                                        model = rememberClipboardImageRequest(source, CLIPBOARD_GALLERY_MAX_PX),
                                        contentDescription = label,
                                        contentScale = if (image.height > image.width) ContentScale.Fit else ContentScale.Crop,
                                        modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp))
                                            .background(itemBgColor)
                                            .mediaImageDrag(
                                                image, onSelect = { onSelectImage?.invoke(image) },
                                                onLongPress = { menu = true }, onStarted = onDragSendStarted,
                                            )
                                    )
                                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                        DropdownMenuItem(text = { Text(tr(R.string.s_yulan)) }, onClick = {
                                            menu = false
                                            preview = true
                                        })
                                        DropdownMenuItem(text = { Text(tr(R.string.s_zhantie)) }, onClick = {
                                            menu = false
                                            onSelectImage?.invoke(image)
                                        })
                                        onShareImage?.let { share ->
                                            DropdownMenuItem(text = { Text(tr(R.string.image_paste_share_menu)) }, onClick = {
                                                menu = false
                                                share(image)
                                            })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            itemsIndexed(displayedItems, key = { _, item -> "${item.id}:${if (linksOnly) item.text else ""}" }) { index, item ->
                val highlighted = isMultiSelect && item.id in selectedIds
                val onClick: () -> Unit = {
                    if (linksOnly) {
                        onSelectLink?.invoke(item) ?: onSelect(item.text)
                    } else if (isMultiSelect) {
                        onToggleSelect(item.id)
                    } else if (item.isImage) {
                        onSelectImage?.invoke(item)
                    } else {
                        onSelect(item.text)
                    }
                }
                val onLongClick: () -> Unit = {
                    if (linksOnly) Unit
                    else if (isMultiSelect) onExitMultiSelect()
                    else onLongPressItem(item, index % 2 == 0)
                }
                // 拖拽发送：长按后拖出 slop 启动；多选态不启用（选择模式冲突）。
                // 启动失败（文件缺失/URI 获取失败/系统拒绝）由手势回退长按菜单。
                val onStartDrag: (() -> Boolean)? = if (isMultiSelect) null else {
                    {
                        val ok = ClipboardDragSender.startDragAndDrop(view, item, imageFileOf?.invoke(item))
                        if (ok) onDragSendStarted?.invoke()
                        ok
                    }
                }
                // 左滑删除（与 fcitx5 剪贴板一致：露出红色删除底色，划过阈值即删）；
                // 多选态下禁用手势，避免与勾选冲突。
                SwipeToDeleteBox(
                    enabled = !isMultiSelect && !linksOnly,
                    onDelete = { onRemove(item.id) },
                ) {
                    Box {
                    if (item.isImage) {
                        ClipboardImageCard(
                            item = item,
                            highlighted = highlighted,
                            bgColor = itemBgColor,
                            textColor = textColor,
                            subTextColor = subTextColor,
                            accentColor = accentColor,
                            file = imageFileOf?.invoke(item),
                            modifier = Modifier.fillMaxWidth().height(62.dp),
                            onClick = onClick,
                            onLongClick = onLongClick,
                            dragKey = item.id,
                            onStartDrag = onStartDrag,
                        )
                    } else {
                        GridItemCard(
                            text = item.text,
                            highlighted = highlighted,
                            bgColor = itemBgColor,
                            textColor = textColor,
                            accentColor = accentColor,
                            modifier = Modifier.fillMaxWidth().height(62.dp),
                            onClick = onClick,
                            onLongClick = onLongClick,
                            dragKey = item.id,
                            onStartDrag = onStartDrag,
                        )
                    }
                    // 置顶角标：小图钉，避免占用卡片内容宽度
                    if (item.isPinned) {
                        Icon(
                            imageVector = Icons.Filled.PushPin,
                            contentDescription = tr(R.string.s_zhiding),
                            tint = accentColor,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(14.dp),
                        )
                    }
                    }
                }
            }
        }
    }
}

/** 开了「新截图 / 新照片进剪贴板」却没有读图权限时的一行提示，点了去授权。 */
@Composable
private fun MediaPermissionHint(
    bgColor: Color,
    textColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .clickable { PermissionHelper.requestMediaImagesPermission(context) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.TwoTone.Image,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = tr(R.string.s_clipboard_gallery_hint),
            color = textColor,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 左滑删除容器：滑动时在卡片下方露出错误色底色与垃圾桶图标，
 * 越过阈值松手即触发 [onDelete]；[enabled] = false 时完全透传手势。
 */
@Composable
private fun SwipeToDeleteBox(
    enabled: Boolean,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var cardWidthPx by remember { mutableStateOf(1f) }
    // 外层尺寸跟随卡片本身（不 fillMaxWidth）：底板用 matchParentSize 才能与卡片严丝合缝，
    // 否则网格单元比卡片宽时，滑开会露出一圈多余的红色边。
    Box(
        modifier = Modifier.onSizeChanged {
            cardWidthPx = it.width.toFloat().coerceAtLeast(1f)
        }
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.errorContainer),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = tr(R.string.s_shanchu),
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .padding(end = 18.dp)
                    .size(20.dp),
            )
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(enabled, cardWidthPx) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (offsetX.value <= -cardWidthPx * 0.35f) {
                                scope.launch {
                                    offsetX.animateTo(-cardWidthPx, tween(140))
                                    onDelete()
                                    offsetX.snapTo(0f)
                                }
                            } else {
                                scope.launch { offsetX.animateTo(0f, tween(160)) }
                            }
                        },
                        onDragCancel = {
                            scope.launch { offsetX.animateTo(0f, tween(160)) }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                offsetX.snapTo(
                                    (offsetX.value + dragAmount).coerceIn(-cardWidthPx, 0f)
                                )
                            }
                        },
                    )
                },
        ) {
            content()
        }
    }
}

/** 图片条目的菜单/长按浮层文案（图片没有可展示的文本）。 */
internal fun clipboardImageLabel(item: ClipboardItem): String {
    val size = if (item.width > 0 && item.height > 0) " · ${item.width}×${item.height}" else ""
    return tr(R.string.s_tupian, size)
}

/**
 * 剪贴板图片卡片：缩略图（Coil 按目标尺寸降采样，不整图解码）。
 * 文件缺失（配额淘汰/被清理）时显示占位文案，点选不再上屏。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ClipboardImageCard(
    item: ClipboardItem,
    highlighted: Boolean,
    bgColor: Color,
    textColor: Color,
    subTextColor: Color,
    accentColor: Color,
    file: File?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    dragKey: Any? = null,
    onStartDrag: (() -> Boolean)? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    val bg = if (highlighted) accentColor.copy(alpha = 0.18f) else bgColor
    Box(
        modifier = modifier
            .border(1.5.dp, if (highlighted) accentColor else Color.Transparent, shape)
            .clip(shape)
            .background(bg)
            // 长按/拖拽由 clipboardLongPressDrag 处理（长按未拖 → onLongClick 弹菜单）。
            // 用 tolerantClick 而非 combinedClickable：卡片位于 LazyVerticalGrid 内且支持左滑删除，
            // 轻点的小位移会被父级手势判定吃掉（部分 ROM/高采样屏幕表现为“点了没反应”）。
            // onLongClick 仍须传空回调：长按触发后抬起不再 dispatch onClick，避免误上屏
            .tolerantClick(onClick = onClick, onLongClick = {})
            // 拖拽手势必须放在点击手势之后（更内层）：Main pass 内层先收，
            // 长按触发后外层点击手势会消费后续事件，外层收到的位移恒为 Zero
            .clipboardLongPressDrag(
                key = dragKey,
                enabled = onStartDrag != null,
                onLongPress = onLongClick,
                onStartDrag = onStartDrag ?: { false },
            )
    ) {
        if (file != null) {
            AsyncImage(
                // 显式上限：卡片约 165×62dp，按 512px 方框降采样解码（不整图进内存）
                model = rememberClipboardImageRequest(file, CLIPBOARD_CARD_MAX_PX),
                contentDescription = clipboardImageLabel(item),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.TwoTone.Image,
                    contentDescription = null,
                    tint = subTextColor,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = tr(R.string.s_tupianyiqingli),
                    color = subTextColor,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun GridItemCard(
    text: String,
    highlighted: Boolean,
    bgColor: Color,
    textColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    dragKey: Any? = null,
    onStartDrag: (() -> Boolean)? = null,
) {
    val shape = RoundedCornerShape(8.dp)
    val bg = if (highlighted) accentColor.copy(alpha = 0.18f) else bgColor
    Column(
        modifier = modifier
            .border(1.5.dp, if (highlighted) accentColor else Color.Transparent, shape)
            .clip(shape)
            .background(bg)
            // 长按/拖拽由 clipboardLongPressDrag 处理（长按未拖 → onLongClick 弹菜单）。
            // 用 tolerantClick 而非 combinedClickable：卡片位于 LazyVerticalGrid 内且支持左滑删除，
            // 轻点的小位移会被父级手势判定吃掉（部分 ROM/高采样屏幕表现为“点了没反应”）。
            // onLongClick 仍须传空回调：长按触发后抬起不再 dispatch onClick，避免误上屏
            .tolerantClick(onClick = onClick, onLongClick = {})
            // 拖拽手势必须放在点击手势之后（更内层）：Main pass 内层先收，
            // 长按触发后外层点击手势会消费后续事件，外层收到的位移恒为 Zero
            .clipboardLongPressDrag(
                key = dragKey,
                enabled = onStartDrag != null,
                onLongPress = onLongClick,
                onStartDrag = onStartDrag ?: { false },
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun LongPressMenuOverlay(
    text: String,
    isLeftColumn: Boolean,
    backgroundColor: Color,
    contentBgColor: Color,
    textColor: Color,
    onDismiss: () -> Unit,
    menuItems: List<LongPressMenuEntry>,
) {
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(backgroundColor)
                .clickable(onClick = onDismiss)
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 2.dp)
        ) {
            val menuMaxHeight = maxHeight - 12.dp
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier.weight(if (isLeftColumn) 2f else 1f),
                contentAlignment = Alignment.Center
            ) {
                if (isLeftColumn) {
                    ContentCard(
                        text = text,
                        bgColor = contentBgColor,
                        textColor = textColor
                    )
                } else {
                    MenuCard(
                        menuItems = menuItems,
                        cardBgColor = contentBgColor,
                        maxHeight = menuMaxHeight,
                        onDismiss = onDismiss,
                    )
                }
            }

            Box(
                modifier = Modifier.weight(if (isLeftColumn) 1f else 2f),
                contentAlignment = Alignment.Center
            ) {
                if (isLeftColumn) {
                    MenuCard(
                        menuItems = menuItems,
                        cardBgColor = contentBgColor,
                        maxHeight = menuMaxHeight,
                        onDismiss = onDismiss,
                    )
                } else {
                    ContentCard(
                        text = text,
                        bgColor = contentBgColor,
                        textColor = textColor
                    )
                }
            }
        }
        }
    }
}

@Composable
private fun ContentCard(
    text: String,
    bgColor: Color,
    textColor: Color,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = bgColor
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            maxLines = 8,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun MenuCard(
    menuItems: List<LongPressMenuEntry>,
    cardBgColor: Color,
    maxHeight: Dp = Dp.Unspecified,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = cardBgColor
    ) {
        Column(
            modifier = Modifier
                .then(if (maxHeight != Dp.Unspecified) Modifier.heightIn(max = maxHeight) else Modifier)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 6.dp)
        ) {
            menuItems.forEachIndexed { index, entry ->
                if (index > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                    )
                }
                LongPressMenuItem(
                    icon = entry.icon,
                    label = entry.label,
                    tint = entry.tint ?: MaterialTheme.colorScheme.onSurface,
                    onClick = {
                        onDismiss()
                        entry.onClick()
                    }
                )
            }
        }
    }
}

@Composable
fun LongPressMenuItem(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 14.sp
        )
    }
}
