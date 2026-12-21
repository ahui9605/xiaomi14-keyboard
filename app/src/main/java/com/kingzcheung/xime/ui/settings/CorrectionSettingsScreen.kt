package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.semantics.Role
import com.kingzcheung.xime.analytics.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.correction.CorrectionPriors
import com.kingzcheung.xime.correction.PersonalCorrectionMemory
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SettingsPreferences.EnglishOption
import com.kingzcheung.xime.correction.english.PersonalEnglishMemory

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CorrectionSettingsContent(onBack: () -> Unit) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.isCorrectorEnabled(context)) }
    var engine by remember { mutableStateOf(SettingsPreferences.getCorrectionEngine(context)) }

    // 页面进入时把持久化值同步到运行时，避免冷启动后引擎回落到默认
    remember { CorrectionPriors.engine = engine; true }

    val analytics = rememberAnalyticsActions()
    Scaffold(
        containerColor = settingsPageContainerColor(),
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.s_zhinengjiucuo)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = tr(R.string.s_fanhui)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = settingsPageContainerColor(),
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(vertical = 8.dp)
        ) {
            item { EnglishInputSettings() }
            item { TypingAnalyticsSettings(analytics) }
            item {
                SettingsSection(title = tr(R.string.s_gongnengkaiguan), content = {
                    SettingsToggleItem(
                        icon = Icons.Default.AutoFixHigh,
                        title = tr(R.string.s_qiyongzhinengjiucuo),
                        subtitle = tr(R.string.s_ancuoxianglinjianshi_zaihouxua_df488),
                        checked = enabled,
                        onCheckedChange = {
                            enabled = it
                            SettingsPreferences.setCorrectorEnabled(context, it)
                            // 插件版：开/关先验推送器（立即生效，无需重启）
                            CorrectionPriors.enabled = it
                        }
                    )
                    Text(
                        text = "滑动输入默认使用高斯热区纠错；此处的开关和引擎选择用于普通点按。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                })
            }

            item { CorrectionMemorySettings() }

            item {
                SettingsSection(title = "纠错引擎", content = {
                    Column(modifier = Modifier.padding(16.dp)) {
                        CorrectionEngineOption(
                            selected = engine == 0,
                            title = "Xime 原版",
                            subtitle = "单键偏移 + 神经网络信道模型；上游实现，稳定保守",
                            onClick = {
                                engine = 0
                                SettingsPreferences.setCorrectionEngine(context, 0)
                                CorrectionPriors.engine = 0
                            },
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        CorrectionEngineOption(
                            selected = engine == 1,
                            title = "Gboard 仿版",
                            subtitle = "高斯热区 + 邻键竞争；更接近 Gboard 的「按键不精确也能纠正」",
                            onClick = {
                                engine = 1
                                SettingsPreferences.setCorrectionEngine(context, 1)
                                CorrectionPriors.engine = 1
                            },
                        )
                        if (engine == 1) {
                            Text(
                                text = "需要键盘布局完成一次测量（进入输入状态后自动收集），首次使用可能尚未生效。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                })
            }

            item {
                SettingsSection(title = tr(R.string.s_shuoming), content = {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = tr(R.string.s_morenzhichi_wubi86_wubipinyin_048a6),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (engine == 0) tr(R.string.s_jiucuoyinqing_xime_yuanban_shuo)
                                   else tr(R.string.s_jiucuoyinqing_gboard_fangban_shuo),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = tr(R.string.s_jinggao1_cigongnengshiyanxingz_daa71),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = tr(R.string.s_jinggao2_buzhichirenhezidingyi_aaabd),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = tr(R.string.s_jiuzhenghouxuanbiaozhu_jiucuo_23e5d),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        Text(
                            text = tr(R.string.s_buhuizidongtihuannishurudeneir_d0291),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                })
            }
        }
    }
}

@Composable
private fun CorrectionMemorySettings() {
    val context = LocalContext.current
    val memory = remember(context) { PersonalCorrectionMemory.shared(context.noBackupFilesDir) }
    var count by remember(memory) { mutableIntStateOf(memory.rememberedCount()) }
    var confirm by remember { mutableStateOf(false) }
    LaunchedEffect(memory) {
        suspendCancellableCoroutine { continuation ->
            memory.whenLoaded { continuation.resume(Unit) }
        }
        count = memory.rememberedCount()
    }
    SettingsSection(title = tr(R.string.correction_memory_title), content = {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr(R.string.correction_memory_count, count),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = { confirm = true }) {
                Text(tr(R.string.correction_memory_clear))
            }
        }
    })
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(tr(R.string.correction_memory_confirm)) },
            text = { Text(tr(R.string.correction_memory_detail)) },
            confirmButton = {
                TextButton(onClick = {
                    memory.clear()
                    count = 0
                    confirm = false
                }) { Text(tr(R.string.s_qingkong)) }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(tr(R.string.s_quxiao)) }
            },
        )
    }
}

/** 纠错引擎单选行。 */
@Composable
private fun CorrectionEngineOption(
    selected: Boolean,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Column(modifier = Modifier.padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EnglishInputSettings() {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<Boolean?>(null) }
    val options = remember {
        listOf(
            Triple(EnglishOption.AUTO, R.string.english_autocorrect, R.string.english_autocorrect_summary),
            Triple(EnglishOption.PUNCTUATION, R.string.english_punctuation_autocorrect, R.string.english_punctuation_autocorrect_summary),
            Triple(EnglishOption.CAPITALIZE, R.string.english_auto_capitalize, R.string.english_auto_capitalize_summary),
            Triple(EnglishOption.NEXT, R.string.english_next_word, R.string.english_next_word_summary),
            Triple(EnglishOption.APOSTROPHE, R.string.english_apostrophe, R.string.english_apostrophe_summary),
            Triple(EnglishOption.PERSONAL, R.string.english_personal_learning, R.string.english_personal_learning_summary),
        )
    }
    SettingsSection(title = tr(R.string.english_input_title), content = {
        for ((option, title, summary) in options) {
            var checked by remember(option) { mutableStateOf(SettingsPreferences.englishEnabled(context, option)) }
            SettingsToggleItem(
                icon = Icons.Default.AutoFixHigh,
                title = tr(title),
                subtitle = tr(summary),
                checked = checked,
                onCheckedChange = {
                    checked = it
                    SettingsPreferences.setEnglishEnabled(context, option, it)
                },
            )
        }
        Column(Modifier.fillMaxWidth().clickable { confirm = true }.padding(16.dp)) {
            Text(tr(R.string.english_clear_memory), color = MaterialTheme.colorScheme.error)
            Text(
                tr(when (outcome) {
                    true -> R.string.english_clear_memory_success
                    false -> R.string.english_clear_memory_failure
                    null -> R.string.english_clear_memory_summary
                }),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    })
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr(R.string.english_clear_memory_confirm_title)) },
        text = { Text(tr(R.string.english_clear_memory_confirm_message)) },
        confirmButton = {
            TextButton(onClick = {
                confirm = false
                PersonalEnglishMemory.shared(context.noBackupFilesDir).clear { success ->
                    android.os.Handler(context.mainLooper).post { outcome = success }
                }
            }) { Text(tr(R.string.s_qingkong)) }
        },
        dismissButton = {
            TextButton(onClick = { confirm = false }) { Text(tr(R.string.s_quxiao)) }
        },
    )
}

private class AnalyticsActions(
    val range: ExportRange,
    val setRange: (ExportRange) -> Unit,
    val busy: Boolean,
    val message: Int?,
    val export: () -> Unit,
    val clear: () -> Unit,
)

@Composable
private fun rememberAnalyticsActions(): AnalyticsActions {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var range by rememberSaveable { mutableStateOf(ExportRange.LAST_7_DAYS) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Int?>(null) }

    fun execute(success: Int, operation: (TypingBehaviorRecorder) -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) { operation(checkNotNull(TypingBehaviorRecorder.globalOrNull())) }
                message = success
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                message = R.string.typing_analytics_error
            } finally {
                busy = false
            }
        }
    }

    val createZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val selected = range
        execute(R.string.typing_analytics_exported) { recorder ->
            check(recorder.flushSync())
            val stats = recorder.snapshotStats()
            val memories = listOf(
                File(context.filesDir, "corrector/personal_offset.json"),
                File(context.noBackupFilesDir, "personal_habits/correction_memory.json"),
                File(context.filesDir, "user_ngram_cache.json"),
            ).filter { it.isFile }.map { file ->
                MemoryExportEntry(file.name) { out -> file.inputStream().use { it.copyTo(out) } }
            }
            val request = ExportRequest(
                File(context.noBackupFilesDir, ANALYTICS_DIR_NAME), selected,
                ExportMetadata(android.os.Build.MODEL, android.os.Build.VERSION.SDK_INT, com.kingzcheung.xime.BuildConfig.VERSION_NAME),
                stats.droppedEvents, stats.pausedLowSpace, stats.enabled, stats.limit.bytes, memories,
            )
            checkNotNull(context.contentResolver.openOutputStream(uri, "w")).use {
                TypingAnalyticsExporter().exportToZip(request, it)
            }
        }
    }
    return AnalyticsActions(range, { range = it }, busy, message,
        export = { createZip.launch("xime-typing.zip") },
        clear = { execute(R.string.typing_analytics_cleared) { it.clearAll() } },
    )
}

@Composable
private fun TypingAnalyticsSettings(actions: AnalyticsActions) {
    val context = LocalContext.current
    var enabled by remember { mutableStateOf(SettingsPreferences.typingAnalyticsEnabled(context)) }
    var limit by remember { mutableStateOf(SettingsPreferences.typingAnalyticsLimit(context)) }
    var stats by remember { mutableStateOf<TypingAnalyticsStats?>(null) }
    var confirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(enabled, limit, actions.busy) {
        do {
            stats = withContext(Dispatchers.IO) {
                runCatching { TypingBehaviorRecorder.globalOrNull()?.snapshotStats() }.getOrNull()
            }
            if (enabled) delay(3000)
        } while (enabled)
    }
    SettingsSection(title = tr(R.string.typing_analytics_title), content = {
        SettingsToggleItem(
            icon = Icons.Default.AutoFixHigh,
            title = tr(R.string.typing_analytics_enabled),
            subtitle = tr(R.string.typing_analytics_detail),
            checked = enabled,
            onCheckedChange = {
                enabled = it
                SettingsPreferences.setTypingAnalyticsEnabled(context, it)
            },
        )
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            stats?.let { snapshot ->
                Text(tr(R.string.typing_analytics_status, snapshot.eventCount,
                    android.text.format.Formatter.formatShortFileSize(context, snapshot.diskBytes), limit.label))
                val oldest = snapshot.oldestDate
                val newest = snapshot.newestDate
                Text(if (oldest == null || newest == null) tr(R.string.typing_analytics_empty)
                    else tr(R.string.typing_analytics_dates, oldest, newest), style = MaterialTheme.typography.bodySmall)
                if (snapshot.pausedLowSpace) {
                    Text(tr(R.string.typing_analytics_low_space), color = MaterialTheme.colorScheme.error)
                }
            }
            Text(tr(R.string.typing_analytics_limit), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                TypingAnalyticsLimit.entries.forEach { item ->
                    AnalyticsOption(item.label, limit == item) {
                        limit = item
                        SettingsPreferences.setTypingAnalyticsLimit(context, item)
                    }
                }
            }
            Text(tr(R.string.typing_analytics_range), style = MaterialTheme.typography.titleSmall)
            Column(Modifier.selectableGroup()) {
                ExportRange.entries.forEach { item ->
                    val label = when (item) {
                        ExportRange.LAST_7_DAYS -> R.string.typing_analytics_week
                        ExportRange.LAST_30_DAYS -> R.string.typing_analytics_month
                        ExportRange.ALL -> R.string.typing_analytics_all
                    }
                    AnalyticsOption(tr(label), actions.range == item) { actions.setRange(item) }
                }
            }
            Text(tr(R.string.typing_analytics_export_detail), style = MaterialTheme.typography.bodySmall)
            Button(onClick = actions.export, enabled = !actions.busy, modifier = Modifier.fillMaxWidth()) {
                Text(tr(R.string.typing_analytics_export))
            }
            TextButton(onClick = { confirm = true }, enabled = !actions.busy) {
                Text(tr(R.string.typing_analytics_clear), color = MaterialTheme.colorScheme.error)
            }
            if (actions.busy) Text(tr(R.string.typing_analytics_busy))
            actions.message?.let { Text(tr(it)) }
        }
    })
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr(R.string.typing_analytics_confirm)) },
        text = { Text(tr(R.string.typing_analytics_clear_detail)) },
        confirmButton = {
            TextButton(onClick = { confirm = false; actions.clear() }) { Text(tr(R.string.s_qingkong)) }
        },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr(R.string.s_quxiao)) } },
    )
}

@Composable
private fun AnalyticsOption(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}
