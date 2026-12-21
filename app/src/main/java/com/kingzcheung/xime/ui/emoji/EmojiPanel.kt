package com.kingzcheung.xime.ui.emoji

import com.kingzcheung.xime.R
import com.kingzcheung.xime.data.EmojiCategory
import com.kingzcheung.xime.data.EmojiData
import com.kingzcheung.xime.data.EmojiSearch
import com.kingzcheung.xime.data.RecentUsageStore
import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.ui.keyboard.EmojiCategoryTab
import com.kingzcheung.xime.ui.keyboard.PluginEmojiButton
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items as rowItems
import androidx.compose.foundation.lazy.itemsIndexed as rowItemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun EmojiSearchText(
    query: String,
    searching: Boolean,
    textColor: Color,
    cursorColor: Color,
    modifier: Modifier = Modifier,
) {
    var cursorVisible by remember(query, searching) { mutableStateOf(searching) }
    var textLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val scrollState = rememberScrollState()
    LaunchedEffect(query, searching) {
        if (searching) {
            while (isActive) {
                delay(500)
                cursorVisible = !cursorVisible
            }
        }
    }
    LaunchedEffect(query, scrollState.maxValue) {
        scrollState.scrollTo(scrollState.maxValue)
    }
    Box(modifier) {
        Text(
            text = if (searching) query else tr(R.string.s_sousuo),
            color = if (searching) textColor else textColor.copy(alpha = 0.45f),
            fontSize = 13.sp,
            maxLines = 1,
            softWrap = false,
            onTextLayout = { textLayout = it },
            modifier = Modifier
                .horizontalScroll(scrollState)
                .padding(end = 2.dp)
                .widthIn(min = 2.dp)
                .semantics { contentDescription = tr(R.string.s_sousuo) }
                .drawWithContent {
                    drawContent()
                    if (cursorVisible) {
                        textLayout?.let { layout ->
                            val cursor = layout.getCursorRect(layout.layoutInput.text.length)
                            val strokeWidth = 2.dp.toPx()
                            val cursorX = cursor.left.coerceAtLeast(strokeWidth / 2)
                            drawLine(
                                color = cursorColor,
                                start = Offset(cursorX, cursor.top),
                                end = Offset(cursorX, cursor.bottom),
                                strokeWidth = strokeWidth,
                            )
                        }
                    }
                },
        )
    }
}

/** 搜索态面板高度（dp）：键盘上方一个只显示搜索结果的小面板。 */
internal const val EMOJI_PANEL_SEARCH_HEIGHT_DP = 180

/** 只有搜索框与键盘同时显示时才增加高度。 */
internal fun emojiPanelExtraHeightDp(
    showPanel: Boolean,
    searchMode: Boolean,
    keyboardHidden: Boolean,
    availableExtraBudget: Int = EMOJI_PANEL_SEARCH_HEIGHT_DP,
): Int = if (showPanel && searchMode && !keyboardHidden) {
    availableExtraBudget.coerceIn(0, EMOJI_PANEL_SEARCH_HEIGHT_DP)
} else 0

internal fun emojiSearchBudgetDp(
    screenHeightDp: Int,
    hostHeightDp: Int,
    reservedDp: Int,
    minKeyboardDp: Int,
): Int {
    val height = if (hostHeightDp > 0) minOf(screenHeightDp, hostHeightDp) else screenHeightDp
    val free = (height - reservedDp - minKeyboardDp).coerceAtLeast(0)
    // 极小窗口优先保住搜索框和关闭按钮，剩余空间再留给宿主。
    val reserve = (free - 42).coerceIn(0, EMOJI_HOST_INPUT_RESERVE_DP)
    return free - reserve
}

internal fun emojiPanelBottomPaddingDp(fillContent: Boolean, keyboardBottomPaddingDp: Int): Int =
    if (fillContent) keyboardBottomPaddingDp.coerceAtLeast(0) else 0

/** 浏览态面板高度下限（dp），小屏横屏时别压没。 */
internal const val EMOJI_PANEL_MIN_HEIGHT_DP = 200

/** 宿主输入框至少要留在屏幕上的高度（dp），面板不得把它挤到屏幕外。 */
internal const val EMOJI_HOST_INPUT_RESERVE_DP = 120

/** 父容器未限定高度时按键盘高度兜底。小屏优先给宿主留空间，下限不拉高短键盘。 */
internal fun emojiPanelBrowseHeightDp(keyboardHeightDp: Int, screenHeightDp: Int): Int {
    val budget = (screenHeightDp - EMOJI_HOST_INPUT_RESERVE_DP).coerceAtLeast(EMOJI_PANEL_MIN_HEIGHT_DP)
    return minOf(keyboardHeightDp, budget)
}

/**
 * 表情面板浏览时填满键盘内容区，展开搜索键盘时仅占键盘上方一条。
 *
 * 搜索框不是 EditText：输入法窗口里的 EditText 会抢走输入连接、把宿主输入框
 * 挤到不可见。查询词由键盘按键注入 [EmojiSearchInput]，键盘保持可见可点。
 */
@Composable
fun EmojiPanelArea(
    backgroundColor: Color,
    textColor: Color,
    accentColor: Color,
    cardColor: Color,
    /** 浏览态的兜底高度或搜索键盘上方的固定高度。 */
    browseHeightDp: Int,
    /** 浏览态占满整块内容区（键盘已收起），搜索态只占固定一条。 */
    fillContent: Boolean = false,
    bottomPaddingDp: Int = 0,
    onSelect: (String) -> Unit,
    onImageSelect: (String) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    onClearComposition: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val categories by ExtensionManager.emojiCategoriesFlow.collectAsStateWithLifecycle()
    val builtins = remember(categories) {
        categories.filterNot { it.isPlugin }.ifEmpty { EmojiData.categories }
    }
    var dictionary by remember { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    LaunchedEffect(Unit) {
        dictionary = withContext(Dispatchers.IO) { EmojiSearch.loadDictionary(context) }
    }
    var recent by remember {
        mutableStateOf(RecentUsageStore.get(context, RecentUsageStore.KEY_RECENT_EMOJIS))
    }
    val pluginGroups = remember(categories) {
        categories.filter { it.isPlugin }.groupBy { it.pluginId ?: it.name }
    }
    val pluginNames = remember(categories) {
        ExtensionManager.getAllInstalledPlugins().associate { it.id to it.name }
    }
    var selectedPlugin by remember { mutableStateOf<String?>(null) }
    val activePlugin = selectedPlugin?.takeIf { it in pluginGroups }
    val pageCategories = if (activePlugin == null) builtins else pluginGroups[activePlugin].orEmpty()
    val query = EmojiSearchInput.query
    val displayQuery = query + EmojiSearchInput.composingText
    val searching = EmojiSearchInput.searchMode
    var results by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(query, builtins, dictionary) {
        results = if (query.isBlank()) emptyList()
        else withContext(Dispatchers.Default) { EmojiSearch.search(query, builtins, dictionary) }
    }
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val sectionStarts = remember(activePlugin, pageCategories, recent) {
        EmojiPickerIndex.sectionStarts(
            categoryItemCounts = pageCategories.map { category ->
                if (activePlugin == null) category.emojis.size else category.emojiItems.orEmpty().size
            },
            recentCount = if (activePlugin == null) recent.size else null,
            emptyCategoryPlaceholder = activePlugin != null,
        )
    }
    LaunchedEffect(activePlugin, searching) { gridState.scrollToItem(0) }
    fun selectEmoji(emoji: String) {
        recent = RecentUsageStore.record(context, RecentUsageStore.KEY_RECENT_EMOJIS, emoji)
        onSelect(emoji)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(if (fillContent) Modifier.fillMaxHeight() else Modifier)
            .height(browseHeightDp.dp)
            .background(cardColor),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    Icons.Default.KeyboardArrowDown,
                    contentDescription = tr(R.string.s_fanhuijianpan),
                    tint = textColor,
                    modifier = Modifier.size(20.dp),
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .background(textColor.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                    .clickable { EmojiSearchInput.enterSearch() }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    // 搜索态图标高对比，提示当前按键进的是搜索框
                    tint = textColor.copy(alpha = if (searching) 0.9f else 0.45f),
                    modifier = Modifier.size(15.dp),
                )
                EmojiSearchText(
                    query = displayQuery,
                    searching = searching,
                    textColor = textColor,
                    cursorColor = accentColor,
                    modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                )
                if (displayQuery.isNotEmpty()) {
                    Box(
                        Modifier.size(22.dp).clickable {
                            EmojiSearchInput.clearQuery()
                            onClearComposition()
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = null,
                            tint = textColor.copy(alpha = 0.5f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        if (!searching) {
            // 单独一层：网格滚动位置只在这里被读取，
            // 分类选中态变化只让本行重组，不把整块面板拖进重组。
            EmojiCategoryRow(
                gridState = gridState,
                sectionStarts = sectionStarts,
                pageCategories = pageCategories,
                showRecentTab = activePlugin == null,
                textColor = textColor,
                accentColor = accentColor,
                onSelectSection = { target ->
                    scope.launch { gridState.scrollToItem(sectionStarts.getOrElse(target) { 0 }) }
                },
            )
        }
        HorizontalDivider(color = textColor.copy(alpha = 0.12f))
        LazyVerticalGrid(
            columns = GridCells.Fixed(8),
            state = gridState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
        ) {
            if (searching) {
                // 刚进搜索态还没输入时提示可打字，不要显示成"无结果"
                if (query.isBlank()) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                        PickerEmpty(tr(R.string.s_shuruguanjiancisousuo))
                    }
                } else if (results.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                        PickerEmpty(tr(R.string.s_meiyou_sousuo_jieguo))
                    }
                }
                items(results, key = { "s:" + it }, contentType = { "emoji" }) { emoji ->
                    PickerEmoji(emoji, textColor) { selectEmoji(emoji) }
                }
            } else if (activePlugin == null) {
                item(span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                    PickerHeading(tr(R.string.s_zuijinshiyong), textColor)
                }
                if (recent.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                    PickerEmpty(tr(R.string.s_zanwuzuijinshiyong))
                }
                items(recent, key = { "r:" + it }, contentType = { "emoji" }) { emoji ->
                    PickerEmoji(emoji, textColor) { selectEmoji(emoji) }
                }
                pageCategories.forEachIndexed { index, category ->
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                        PickerHeading(category.name, textColor)
                    }
                    items(
                        items = category.emojis,
                        key = { "b:$index:$it" },
                        contentType = { "emoji" },
                    ) { emoji ->
                        PickerEmoji(emoji, textColor) { selectEmoji(emoji) }
                    }
                }
            } else {
                pageCategories.forEachIndexed { categoryIndex, category ->
                    val matches = category.emojiItems.orEmpty()
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "heading") {
                        PickerHeading(category.name, textColor)
                    }
                    if (matches.isEmpty()) {
                        item(span = { GridItemSpan(maxLineSpan) }, contentType = "empty") {
                            PickerEmpty(tr(R.string.s_zanwuzuijinshiyong))
                        }
                    }
                    items(
                        items = matches,
                        key = { "p:" + categoryIndex + ":" + category.pluginId + ":" + category.name + ":" + it.id },
                        // 分别复用图片和文本的组合结构。
                        contentType = { if (it.imageUrl != null) "plugin-image" else "plugin-text" },
                    ) { item ->
                        PluginEmojiButton(
                            emojiItem = item,
                            onClick = {
                                val image = item.imageUrl
                                if (image != null) onImageSelect(image)
                                else selectEmoji(item.insertText ?: item.text)
                            },
                            defaultHeightDp = category.layoutItemHeightDp.coerceIn(40, 120),
                            backgroundColor = Color.Transparent,
                            textColor = textColor,
                            modifier = Modifier.fillMaxWidth().padding(2.dp),
                        )
                    }
                }
            }
        }
        // 搜索态收成一条：分类栏与底部操作栏都不显示，高度只够搜索栏
        if (!searching) {
        HorizontalDivider(color = textColor.copy(alpha = 0.12f))
        Row(
            modifier = Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = activePlugin == null,
                onClick = { selectedPlugin = null; EmojiSearchInput.query = "" },
                label = { Text("Emoji") },
            )
            LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowItems(pluginGroups.keys.toList()) { id ->
                    FilterChip(
                        selected = activePlugin == id,
                        onClick = { selectedPlugin = id; EmojiSearchInput.query = "" },
                        label = {
                            Text(pluginNames[id] ?: id, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        },
                    )
                }
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                Text("⌫", color = textColor, fontSize = 18.sp)
            }
        }
        }
        if (bottomPaddingDp > 0) Spacer(Modifier.height(bottomPaddingDp.dp))
    }
}

/**
 * 分类栏。滚动位置 → 当前分类的推导放在这一层内部：
 * 只有这里读取网格滚动状态，选中态变化只重组该行，不波及表情网格。
 */
@Composable
private fun EmojiCategoryRow(
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    sectionStarts: List<Int>,
    pageCategories: List<EmojiCategory>,
    showRecentTab: Boolean,
    textColor: Color,
    accentColor: Color,
    onSelectSection: (Int) -> Unit,
) {
    val selectedBookmark by remember(gridState, sectionStarts) {
        derivedStateOf {
            EmojiPickerIndex.selectedSection(sectionStarts, gridState.firstVisibleItemIndex)
        }
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showRecentTab) item(key = "recent", contentType = "category") {
            EmojiCategoryTab(
                icon = "🕘",
                pluginIcon = null,
                isSelected = selectedBookmark == 0,
                onClick = { onSelectSection(0) },
                backgroundColor = Color.Transparent,
                textColor = textColor,
                selectedBackgroundColor = accentColor.copy(alpha = 0.3f),
                modifier = Modifier.size(30.dp),
            )
        }
        rowItemsIndexed(
            items = pageCategories,
            key = { index, category -> "cat:$index:" + category.pluginId + ":" + category.name },
            contentType = { _, _ -> "category" },
        ) { index, category ->
            val target = index + if (showRecentTab) 1 else 0
            Box(Modifier.semantics { contentDescription = category.name }) {
                EmojiCategoryTab(
                    icon = category.icon,
                    pluginIcon = category.pluginIcon,
                    isSelected = selectedBookmark == target,
                    onClick = { onSelectSection(target) },
                    backgroundColor = Color.Transparent,
                    textColor = textColor,
                    selectedBackgroundColor = accentColor.copy(alpha = 0.3f),
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}

@Composable
private fun PickerHeading(title: String, textColor: Color) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = textColor.copy(alpha = 0.65f),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun PickerEmpty(message: String) {
    Text(
        message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/** 表情格子的最小高度。 */
private val EmojiCellHeight = 40.dp

@Composable
private fun PickerEmoji(emoji: String, textColor: Color, onClick: () -> Unit) {
    val density = LocalDensity.current
    val textSizePx = with(density) { 24.sp.toPx() }
    val paint = remember(textSizePx, textColor) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            color = textColor.toArgb()
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT
        }
    }
    val fontMetrics = remember(paint) { paint.fontMetrics }
    val baselineOffset = -(fontMetrics.ascent + fontMetrics.descent) / 2f
    val cellHeight = with(density) {
        (fontMetrics.bottom - fontMetrics.top).toDp().coerceAtLeast(EmojiCellHeight)
    }
    // 固定格子内直接绘制，省去每个表情的段落排版。
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(cellHeight)
            .clickable(onClick = onClick)
            .semantics { contentDescription = emoji },
    ) {
        drawContext.canvas.nativeCanvas.drawText(
            emoji, size.width / 2f, size.height / 2f + baselineOffset, paint,
        )
    }
}
