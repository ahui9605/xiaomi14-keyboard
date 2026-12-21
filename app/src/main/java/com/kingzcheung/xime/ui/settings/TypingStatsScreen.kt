package com.kingzcheung.xime.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.twotone.QueryStats
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.widget.Toast
import com.kingzcheung.xime.stats.TypingStats
import com.kingzcheung.xime.stats.TypingStatsData
import com.kingzcheung.xime.stats.TypingStatsData.Day
import com.kingzcheung.xime.stats.TypingStatsText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 打字统计（设置首页「智能」组或标题栏右边的小字进来）：今天、每天、时段、效率、纠错、趣味换算。
 * 只读本机计数，不联网、不记文字；卡片用 [SettingsSection]，跟着主题和玻璃走。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TypingStatsScreen(onBack: () -> Unit) {
    // 系统返回键：回上一级设置页（页面是内嵌渲染的，不接管会直接退出应用）
    androidx.activity.compose.BackHandler { onBack() }
    val context = LocalContext.current
    var data by remember { mutableStateOf<TypingStatsData?>(null) }
    var enabled by remember { mutableStateOf(TypingStats.isEnabled(context)) }
    val scope = rememberCoroutineScope()
    var reloadKey by remember { mutableStateOf(0) }
    LaunchedEffect(reloadKey) { data = withContext(Dispatchers.IO) { TypingStats.snapshot(context) } }
    val today = remember { TypingStats.today() }
    var selectedTab by remember { mutableStateOf(0) }

    fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()

    // 导出：写一份与 typing_stats.txt 同格式的纯文本，可再导回来，也能直接读
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val text = TypingStats.exportText(context)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                        ?: return@runCatching false
                    true
                }.getOrDefault(false)
            }
            toast(if (ok) "统计已导出" else "导出失败")
        }
    }

    // 导入：整体覆盖当前统计（与备份恢复同语义），解析不出计数时不动现有数据
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val text = context.contentResolver.openInputStream(uri)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: return@runCatching false
                    TypingStats.replaceFromText(context, text)
                }.getOrDefault(false)
            }
            toast(if (ok) "统计已导入" else "文件无效或没有统计数据")
            if (ok) reloadKey++
        }
    }

    Scaffold(modifier = Modifier.testTag("typing-stats"), containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(title = { Text("打字统计") }, navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            }, colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface))
        }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("统计") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("数据") })
            }
            val stats = data ?: TypingStatsData()
            if (selectedTab == 0) {
                TodayCard(stats, today)
                DailyCard(stats, today)
                DailyVoiceCard(stats, today)
                HoursCard(stats)
                EfficiencyCard(stats)
                ComboSpeedCard(stats)
                CorrectionCard(stats)
                FunCard(stats)
            } else {
                DataTransferCard(
                    onExport = { exportLauncher.launch("typing-stats.txt") },
                    onImport = { importLauncher.launch(arrayOf("text/plain", "*/*")) },
                )
                SettingsSection(title = "设置", content = {
                    SettingsToggleItem(Icons.TwoTone.QueryStats, "记录打字统计", "关闭后停止计数，已有数据保留",
                        checked = enabled, onCheckedChange = { enabled = it; TypingStats.setEnabled(context, it) })
                })
                Text(
                    "只在本机计数，不记录输入内容，不联网。隐私输入/密码框不计数。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** 统计数据选项卡：导出当前统计，或加载一份之前导出的统计覆盖当前数据。 */
@Composable
private fun DataTransferCard(onExport: () -> Unit, onImport: () -> Unit) {
    SettingsSection(title = "统计数据", content = {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("导出为纯文本，可直接阅读，也可再加载回来。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("加载会覆盖当前统计；文件无效或没有统计数据时保持不变。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                FilledTonalButton(onClick = onExport) { Text("导出统计") }
                TextButton(onClick = onImport) { Text("加载统计") }
            }
        }
    })
}

// ---------- 卡片 ----------

@Composable
private fun TodayCard(stats: TypingStatsData, today: Int) {
    val total = stats.total[Day.CHARS]
    val title = TypingStatsText.titleFor(total)
    SettingsSection(title = "今天", content = {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(TypingStatsText.count(stats.chars(today)), fontSize = 44.sp, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, lineHeight = 46.sp)
                Text(" 字", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 6.dp))
                Spacer(Modifier.weight(1f))
                Text("${title.badge} ${title.name}", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp).clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 4.dp))
            }
            TypingStatsText.nextTitle(total)?.let { (next, left) ->
                Text("距「${next.name}」还差 ${TypingStatsText.count(left)} 字", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MiniStat(stats.speed(today)?.toString() ?: "—", "速度 字/分", Modifier.weight(1f))
                MiniStat(stats.bestSpeed.takeIf { it > 0 }?.toString() ?: "—", "最快 字/分", Modifier.weight(1f))
                MiniStat("${stats.streak(today)}", "连续天数", Modifier.weight(1f))
                MiniStat(TypingStatsText.count(total), "累计字数", Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            StatRow("今日语音", "${TypingStatsText.count(stats.voiceChars(today))} 字")
            StatRow("累计语音", "${TypingStatsText.count(stats.total[Day.VOICE_CHARS])} 字")
        }
    })
}

@Composable
private fun MiniStat(value: String, label: String, modifier: Modifier = Modifier) {
    Column(modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f))
        .padding(vertical = 8.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
    }
}

@Composable
private fun DailyCard(stats: TypingStatsData, today: Int) {
    var year by remember { mutableStateOf(false) }
    SettingsSection(title = "每日字数", content = {
        Column(Modifier.padding(16.dp)) {
            RangePills(year) { year = it }
            Spacer(Modifier.height(12.dp))
            ContributionHeatmap(
                values = { stats.chars(it) },
                today = today,
                year = year,
                summary = if (year) "近一年活跃 ${(0 until 365).count { stats.chars(today - it) > 0 }} 天"
                else "单日最高 ${TypingStatsText.count(stats.bestDayChars)} 字",
                valueLabel = "当日字数",
            )
        }
    })
}

@Composable
private fun DailyVoiceCard(stats: TypingStatsData, today: Int) {
    var year by remember { mutableStateOf(false) }
    SettingsSection(title = "每日语音", content = {
        Column(Modifier.padding(16.dp)) {
            RangePills(year) { year = it }
            Spacer(Modifier.height(12.dp))
            ContributionHeatmap(
                values = { stats.voiceChars(it) },
                today = today,
                year = year,
                summary = if (year) "近一年语音 ${TypingStatsText.count(stats.total[Day.VOICE_CHARS])} 字"
                else "近 30 天语音 ${TypingStatsText.count((0 until 30).sumOf { stats.voiceChars(today - it) })} 字",
                valueLabel = "当日语音",
            )
        }
    })
}

@Composable
private fun RangePills(year: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pill("近 30 天", !year) { onChange(false) }
        Pill("全年", year) { onChange(true) }
    }
}

/**
 * GitHub 提交热力图：一列一周、每行一个星期几，最右一列是本周；颜色越深当天字数越多。
 *
 * 色块固定为小尺寸，不随屏幕宽度放大；点击色块显示当天数据，再点一次取消选中。
 * [year] 为 false 时只看最近 30 天（约 5 周）。
 */
@Composable
private fun ContributionHeatmap(
    values: (Int) -> Long,
    today: Int,
    year: Boolean,
    summary: String,
    valueLabel: String,
) {
    val accent = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    var selectedDay by remember(year) { mutableStateOf<Int?>(null) }
    // 1970-01-01 是星期四；换算成 0 = 星期一。
    val weekday = Math.floorMod(today + 3, 7)
    val weeks = if (year) 53 else 5
    val start = today - weekday - (weeks - 1) * 7
    val max = (start..today).maxOf { values(it) }.coerceAtLeast(1)
    val gap = if (year) 2.dp else 3.dp
    // 色块固定为小尺寸：近 30 天 14dp，全年 11dp；全年 53 周放不下时横向滑动，不压缩到点不中。
    val cell = if (year) 11.dp else 14.dp
    Row(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(end = 4.dp).height(IntrinsicSize.Min),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            listOf("一", "", "三", "", "五", "", "日").forEach {
                Text(it, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Column(
            Modifier
                .weight(1f)
                .then(if (year) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
        ) {
            for (row in 0 until 7) {
                Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                    for (col in 0 until weeks) {
                        val day = start + col * 7 + row
                        if (day > today) {
                            Spacer(Modifier.size(cell))
                            continue
                        }
                        val value = values(day)
                        // GitHub 提交热力图的四级色阶：按当天字数占区间最大值的比例分档。
                        val color = when {
                            value <= 0L -> empty
                            value * 4 <= max -> accent.copy(alpha = 0.25f)
                            value * 4 <= max * 2 -> accent.copy(alpha = 0.5f)
                            value * 4 <= max * 3 -> accent.copy(alpha = 0.75f)
                            else -> accent
                        }
                        Box(
                            Modifier
                                .size(cell)
                                .clip(RoundedCornerShape(2.dp))
                                .background(color)
                                .then(
                                    if (selectedDay == day) Modifier.border(
                                        1.5.dp, MaterialTheme.colorScheme.onSurface, RoundedCornerShape(2.dp),
                                    ) else Modifier
                                )
                                .semantics {
                                    contentDescription = "${formatStatDay(day)} ${valueLabel} ${TypingStatsText.count(value)} 字"
                                }
                                .clickable { selectedDay = if (selectedDay == day) null else day }
                        )
                    }
                }
            }
        }
    }
    AxisLabels(if (year) listOf("一年前", "本周") else listOf("约 30 天前", "今天"))
    val selected = selectedDay
    if (selected != null) {
        Text("${formatStatDay(selected)} · ${valueLabel} ${TypingStatsText.count(values(selected))} 字",
            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp))
    }
    Text(summary, style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
}

/** 日序号 → 本地「yyyy-MM-dd」；1970-01-01 是第 0 天。 */
private fun formatStatDay(dayIndex: Int): String =
    java.time.LocalDate.ofEpochDay(dayIndex.toLong()).toString()

@Composable
private fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Text(text, style = MaterialTheme.typography.labelLarge,
        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 5.dp))
}

@Composable
private fun AxisLabels(labels: List<String>) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun HoursCard(stats: TypingStatsData) {
    val accent = MaterialTheme.colorScheme.tertiary
    val empty = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
    val peak = stats.hours.indices.maxByOrNull { stats.hours[it] }?.takeIf { stats.hours[it] > 0 }
    SettingsSection(title = "时段分布", content = {
        Column(Modifier.padding(16.dp)) {
            val max = stats.hours.max().coerceAtLeast(1)
            Canvas(Modifier.fillMaxWidth().height(56.dp)) {
                val gap = 2.dp.toPx()
                val w = (size.width - gap * 23) / 24
                stats.hours.forEachIndexed { i, v ->
                    val h = if (v == 0L) 2.dp.toPx() else (size.height * v / max).coerceAtLeast(3.dp.toPx())
                    drawRoundRect(if (v == 0L) empty else accent, Offset(i * (w + gap), size.height - h), Size(w, h),
                        CornerRadius(2.dp.toPx()))
                }
            }
            AxisLabels(listOf("0 点", "6", "12", "18", "23 点"))
            if (peak != null) Text("高峰 $peak:00–${peak + 1}:00", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EfficiencyCard(stats: TypingStatsData) {
    val colors = sourceColors()
    SettingsSection(title = "效率", content = {
        Column(Modifier.padding(16.dp)) {
            StatRow("平均码长", stats.keysPerChar()?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "—")
            StatRow("首选率", stats.firstPickRate()?.let(TypingStatsText::percent) ?: "—")
            StatRow("联想上屏", "${TypingStatsText.count(stats.total[Day.ASSOC_CHARS])} 字")
            StatRow("粘贴", "${TypingStatsText.count(stats.total[Day.PASTED])} 字")
            val sum = stats.sources.sum()
            if (sum > 0) {
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp))) {
                    stats.sources.forEachIndexed { i, v ->
                        if (v > 0) Box(Modifier.weight(v.toFloat()).fillMaxSize().background(colors[i]))
                    }
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TypingStatsData.Source.entries.forEachIndexed { i, source ->
                        val v = stats.sources[i]
                        if (v > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(colors[i]))
                            Text(" ${source.label} ${TypingStatsText.percent(v.toDouble() / sum)}",
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    })
}

/**
 * 打字和语音汇总，以及按语言、方案、布局细分的速度和用量。
 */
@Composable
private fun ComboSpeedCard(stats: TypingStatsData) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rows = remember(stats) { TypingStatsText.speedRows(stats) }
    val version = com.kingzcheung.xime.BuildConfig.VERSION_NAME
    val scheme = MaterialTheme.colorScheme
    val cardColors = TypingStatsShare.CardColors(background = scheme.surface.toArgb(), onBackground = scheme.onSurface.toArgb(),
        muted = scheme.onSurfaceVariant.toArgb(), accent = scheme.primary.toArgb())
    SettingsSection(title = "各输入方式速度", content = {
        Column(Modifier.padding(16.dp)) {
            if (rows.isEmpty()) {
                Text("暂无数据。按语言、方案、布局分别统计。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                val max = rows.maxOf { it.chars }.coerceAtLeast(1)
                rows.forEach { c ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(c.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f), maxLines = 1)
                            Text(c.speed ?: "—", style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        }
                        Text(c.detail, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f))) {
                            Box(Modifier.fillMaxWidth((c.chars.toFloat() / max).coerceIn(0.02f, 1f)).fillMaxSize()
                                .background(MaterialTheme.colorScheme.primary))
                        }
                    }
                }
                Text("速度按连续输入时间计算，语音不计速度。", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { TypingStatsShare.shareText(context, stats, version) }) { Text("分享文字") }
                    FilledTonalButton(onClick = {
                        scope.launch {
                            val uri = runCatching {
                                withContext(Dispatchers.IO) { TypingStatsShare.writeCard(context, stats, version, cardColors) }
                            }.onFailure {
                                // 画图或 FileProvider 失败时仍然让用户能分享，但必须留痕：
                                // 之前这里静默吞掉异常，出问题只能看到「分享图片没反应」。
                                com.kingzcheung.xime.util.FileLogger.e("TypingStats", "writeCard failed", it)
                            }.getOrNull()
                            if (uri != null) TypingStatsShare.shareCard(context, uri, stats, version)
                            else TypingStatsShare.shareText(context, stats, version)
                        }
                    }) { Text("分享图片") }
                }
            }
        }
    })
}

/** 七种输入方式的颜色：第一种跟主题色，其余固定色相，深色主题下调亮。 */
@Composable
private fun sourceColors(): List<Color> {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .5f
    val fixed = listOf(0xFF7E57C2, 0xFF26A69A, 0xFFFFA726, 0xFF42A5F5, 0xFFEC407A, 0xFF8D6E63).map {
        val c = Color(it)
        if (dark) Color.White.copy(alpha = 0.15f).compositeOver(c) else c
    }
    return listOf(MaterialTheme.colorScheme.primary) + fixed
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun CorrectionCard(stats: TypingStatsData) {
    val fixes = stats.fixes
    SettingsSection(title = "纠错", content = {
        Column(Modifier.padding(16.dp)) {
            StatRow("自动纠错", "${TypingStatsText.count(stats.total[Day.CORRECTIONS])} 次")
            // 内置纠错只做单字母替换，其余类型恒为 0；总数为 0 时不展示这行，避免一排「0 · 0 · 0 · 0」
            if (fixes.any { it > 0 }) {
                StatRow(
                    TypingStatsData.Fix.entries.joinToString(" · ") { it.label },
                    fixes.joinToString(" · ") { TypingStatsText.count(it) },
                )
            }
            StatRow("删除键占比", stats.deleteRate()?.let(TypingStatsText::percent) ?: "—")
            val wrong = stats.wrongKeyCounts()
            if (wrong.any { it > 0 }) {
                Spacer(Modifier.height(10.dp))
                WrongKeyHeatmap(wrong)
                val pairs = stats.topWrongPairs(3).filter { it.first != it.second }
                if (pairs.isNotEmpty()) Text(
                    "常见误触：" + pairs.joinToString("　") { (typed, intended, _) -> "$intended→$typed" },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp))
            } else {
                Text("暂无误触记录。26 键、双拼选用纠错候选后显示。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp))
            }
        }
    })
}

/** 一块小键盘，按错越多的键越红。 */
@Composable
private fun WrongKeyHeatmap(wrong: LongArray) {
    val max = wrong.max().coerceAtLeast(1)
    val red = Color(0xFFE53935)
    val keyBase = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { c ->
                    val v = wrong[c - 'a']
                    val strength = v.toFloat() / max
                    Box(Modifier.size(28.dp).clip(RoundedCornerShape(6.dp))
                        .background(if (v > 0) red.copy(alpha = 0.15f + 0.7f * strength) else keyBase),
                        contentAlignment = Alignment.Center) {
                        Text(c.toString(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                            color = if (strength > 0.5f) Color.White else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

@Composable
private fun FunCard(stats: TypingStatsData) {
    val chars = stats.total[Day.CHARS]
    val essays = chars / TypingStatsText.ESSAY_CHARS
    SettingsSection(title = "累计", content = {
        Column(Modifier.padding(16.dp)) {
            StatRow("按键次数", TypingStatsText.count(stats.total[Day.KEYS]))
            StatRow("输入时长", formatDuration(stats.total[Day.ACTIVE_MS]))
            StatRow("折合 800 字作文", "${TypingStatsText.count(essays)} 篇")
        }
    })
}

private fun formatDuration(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "$minutes 分钟" else "${minutes / 60} 小时 ${minutes % 60} 分钟"
}
