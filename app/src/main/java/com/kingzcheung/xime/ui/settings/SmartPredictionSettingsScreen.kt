package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.association.UserDataExporter
import com.kingzcheung.xime.settings.CustomPredictionModelStore
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelImportCatalog
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.settings.PredictionSourcePreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.viewmodel.SmartPredictionSettingsViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartPredictionSettingsContent(
    onBack: () -> Unit,
    onNavigateToModelManagement: () -> Unit = {},
    onNavigateToModelDetail: (String) -> Unit = {},
    onNavigateToLearningData: () -> Unit = {},
    onNavigateToUserDict: () -> Unit = {},
) {
    val context = LocalContext.current
    val viewModel: SmartPredictionSettingsViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    // 模型清单来自远程 index（仅 PREDICTION 类别）；远程不可用时用离线导入目录兜底，
    // 保证「模型管理」导入的自训练模型始终可选；再并入历史自定义预测模型。
    val allModels by ModelManager.modelsFlow.collectAsStateWithLifecycle()
    var customVersion by remember { mutableStateOf(0) }
    val customModels = remember(customVersion) { CustomPredictionModelStore.asModelInfos(context) }
    val predictionModels =
        (ModelImportCatalog.merge(allModels).filter { it.category == ModelCategory.PREDICTION } + customModels)
            .distinctBy { it.id }
    // 本地可用集合：文件就绪或属于自定义导入；ON_RESUME 的 customVersion 变化后重查
    val availableIds = remember(customVersion, allModels) {
        predictionModels.filter {
            customModels.any { c -> c.id == it.id } || ModelManager.isModelDownloaded(context, it)
        }.map { it.id }.toSet()
    }

    // 从其它页面（导入/添加模型）返回时刷新模型文件状态，避免残留「请先下载模型」
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.refreshState()
                customVersion++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val userDataExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) viewModel.exportUserData(uri)
    }
    val modelExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) viewModel.exportModel(uri)
    }

    val savedModelId = remember {
        SettingsPreferences.getPredictionSelectedModel(context)
    }
    var selectedModelId by remember {
        mutableStateOf(
            if (savedModelId.isNotEmpty() && predictionModels.any { it.id == savedModelId })
                savedModelId
            else ""
        )
    }

    LaunchedEffect(uiState.toastMessage) {
        uiState.toastMessage?.let { message ->
            viewModel.showToast(message)
            viewModel.clearToast()
        }
    }

    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(tr(R.string.habit_confirm)) },
            text = { Text(tr(R.string.habit_clear_detail)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    viewModel.clearHabits()
                }) { Text(tr(R.string.s_qingkong), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text(tr(R.string.s_quxiao)) }
            },
        )
    }

    Scaffold(
        containerColor = settingsPageContainerColor(),
        topBar = {
            TopAppBar(
                title = { Text(tr(R.string.s_zhinenglianxiang)) },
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
            item {
                SettingsSection(title = tr(R.string.s_gongnengkaiguan), content = {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = tr(R.string.habit_title),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = tr(R.string.habit_detail),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (uiState.isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Switch(
                                checked = uiState.isEnabled,
                                onCheckedChange = { viewModel.setEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.primary,
                                    checkedTrackColor = MaterialTheme.colorScheme.primaryContainer
                                )
                            )
                        }
                    }

                    if (uiState.isEnabled) {
                        SettingsToggleItem(
                            icon = Icons.Default.AutoAwesome,
                            title = tr(R.string.habit_starter),
                            subtitle = tr(R.string.habit_starter_detail),
                            checked = uiState.starterEnabled,
                            onCheckedChange = viewModel::setStarterEnabled,
                        )
                    }

                    // 内置词级库随包分发：只有切到「模型联想」且没有模型文件时才提示下载。
                    if (uiState.source == PredictionSourcePreferences.SOURCE_MNN && !uiState.hasModel) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = tr(R.string.habit_no_model),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                })
            }

            item {
                SettingsSection(title = tr(R.string.s_lianxianglaiyuan), content = {
                    PredictionSourceRow(
                        title = tr(R.string.s_neizhicilianxiangku),
                        subtitle = tr(R.string.s_suibao_kaixiangjiyong_lixian_wuxu_56f0),
                        isSelected = uiState.source == PredictionSourcePreferences.SOURCE_BUILTIN,
                        onClick = { viewModel.selectSource(PredictionSourcePreferences.SOURCE_BUILTIN) }
                    )
                    PredictionSourceRow(
                        title = tr(R.string.s_benduan_mnn_moxing),
                        subtitle = tr(R.string.s_xuyaoxiazai_moxingwenjian_zhichi_l_9c1f2),
                        isSelected = uiState.source == PredictionSourcePreferences.SOURCE_MNN,
                        onClick = { viewModel.selectSource(PredictionSourcePreferences.SOURCE_MNN) }
                    )
                })
            }

            if (uiState.isEnabled) {
                item {
                    var spaceCommitEnabled by remember {
                        mutableStateOf(SettingsPreferences.isSpaceCommitAssociationEnabled(context))
                    }
                    var singleMode by remember {
                        mutableStateOf(SettingsPreferences.isSingleAssociationMode(context))
                    }
                    SettingsSection(title = tr(R.string.s_lianxiangxingwei), content = {
                        SettingsToggleItem(
                            icon = Icons.Default.AutoAwesome,
                            title = tr(R.string.s_konggeshangpinglianxianghouxuan),
                            subtitle = tr(R.string.habit_space),
                            checked = spaceCommitEnabled,
                            onCheckedChange = {
                                spaceCommitEnabled = it
                                SettingsPreferences.setSpaceCommitAssociationEnabled(context, it)
                            }
                        )
                        AssociationModeRow(
                            title = tr(R.string.s_lianxulianxiang),
                            subtitle = tr(R.string.habit_chain),
                            isSelected = !singleMode,
                            onClick = {
                                singleMode = false
                                SettingsPreferences.setAssociationSingleMode(context, false)
                            }
                        )
                        AssociationModeRow(
                            title = tr(R.string.s_dancilianxiang),
                            subtitle = tr(R.string.s_lianxiangcishangpingyicihoutin_29aac),
                            isSelected = singleMode,
                            onClick = {
                                singleMode = true
                                SettingsPreferences.setAssociationSingleMode(context, true)
                            }
                        )
                    })
                }
            }

            item {
                SettingsSection(title = tr(R.string.habit_records), content = {
                    val stats = uiState.habitStats
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        listOf(
                            tr(R.string.habit_openers) to tr(R.string.s_tiao_2, stats.starters),
                            tr(R.string.habit_pairs) to tr(R.string.s_tiao_2, stats.bigrams),
                            tr(R.string.habit_triples) to tr(R.string.s_tiao_2, stats.trigrams),
                            tr(R.string.habit_storage) to android.text.format.Formatter.formatShortFileSize(context, stats.bytes),
                        ).forEach { (label, amount) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                                Text(amount, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        TextButton(onClick = { confirmClear = true }, enabled = !uiState.clearingHabits) {
                            Text(tr(R.string.habit_clear), color = MaterialTheme.colorScheme.error)
                        }
                    }
                })
            }

            if (predictionModels.isNotEmpty()) {
                item {
                    SettingsSection(title = tr(R.string.s_xuanzemoxing), content = {
                        predictionModels.forEach { model ->
                            PredictionModelCard(
                                modelInfo = model,
                                isSelected = model.id == selectedModelId,
                                isAvailable = model.id in availableIds,
                                onSelect = {
                                    selectedModelId = model.id
                                    viewModel.selectModel(model.id)
                                },
                                onOpenInStore = { onNavigateToModelDetail(model.id) }
                            )
                            if (model != predictionModels.last()) {
                            }
                        }
                    })
                }
            }

            if (uiState.isInitialized) {
                item {
                    SettingsSection(title = tr(R.string.s_yonghuxuexishuju), content = {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = tr(R.string.s_huancundaxiao),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = tr(R.string.s_jiluyonghushuruxiguanyitisheng_3888f),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = tr(R.string.s_tiao_2, uiState.cacheSize),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            if (uiState.cacheSize > 0) {
                                Spacer(modifier = Modifier.height(12.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { viewModel.saveUserData() },
                                        enabled = !uiState.isSaving,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        if (uiState.isSaving) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(if (uiState.isSaving) tr(R.string.s_baocunzhong) else tr(R.string.s_baocunshuju))
                                    }

                                    OutlinedButton(
                                        onClick = { viewModel.refreshCacheSize() },
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(tr(R.string.s_shuaxin))
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            userDataExportLauncher.launch(UserDataExporter.suggestFileName())
                                        },
                                        enabled = !uiState.isExportingUserData,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        if (uiState.isExportingUserData) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(16.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                        }
                                        Text(
                                            if (uiState.isExportingUserData) tr(R.string.s_daochuzhong)
                                            else tr(R.string.s_daochuxuexishuju)
                                        )
                                    }
                                }
                            }
                        }
                    })
                }
            }

            item {
                SettingsSection(title = tr(R.string.s_moxingguanli), content = {
                    SettingsItem(
                        icon = Icons.Default.Build,
                        title = tr(R.string.s_moxingguanli),
                        subtitle = tr(R.string.s_guanlisuoyouyixiazaide_ai_moxing),
                        onClick = onNavigateToModelManagement,
                        showArrow = true
                    )
                })
            }

            // 用户私有数据：联想学习到的 n-gram 与输入时积累的用户词库，都能搜索、多选、删除
            item {
                SettingsSection(title = tr(R.string.s_yonghusiyoushuju), content = {
                    SettingsItem(
                        icon = Icons.Default.Storage,
                        title = tr(R.string.s_guanlixuexishuju),
                        subtitle = tr(R.string.s_xuexishuju_fu),
                        onClick = onNavigateToLearningData,
                        showArrow = true
                    )
                    SettingsItem(
                        icon = Icons.Default.Storage,
                        title = tr(R.string.s_guanliyonghuciku),
                        subtitle = tr(R.string.s_yonghuciku_liyong_siyoushuju_fu),
                        onClick = onNavigateToUserDict,
                        showArrow = true
                    )
                })
            }
        }
    }
}

@Composable
private fun PredictionSourceRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        RadioButton(selected = isSelected, onClick = onClick)
    }
}

@Composable
private fun AssociationModeRow(
    title: String,
    subtitle: String,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        RadioButton(selected = isSelected, onClick = onClick)
    }
}

@Composable
private fun PredictionModelCard(
    modelInfo: com.kingzcheung.xime.model.ModelInfo,
    isSelected: Boolean,
    /** 本地是否可用：可用时直接「使用」，不显示「去商店」。 */
    isAvailable: Boolean,
    onSelect: () -> Unit,
    onOpenInStore: () -> Unit
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (isAvailable) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.1f)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.AutoAwesome,
                contentDescription = null,
                tint = if (isAvailable) MaterialTheme.colorScheme.primary
                       else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(22.dp)
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = modelInfo.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (modelInfo.size.isNotEmpty()) {
                    Text(
                        text = modelInfo.size,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (isAvailable)
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                    else
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ) {
                    Text(
                        // 本地可用的模型直接标注「智能联想可用」，不再显示去商店入口
                        text = if (isAvailable) tr(R.string.s_zhinenglianxiangkeyong) else tr(R.string.s_weixiazai),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isAvailable) MaterialTheme.colorScheme.primary
                               else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        if (isAvailable) {
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onSelect,
                enabled = !isSelected,
                shape = RoundedCornerShape(50)
            ) {
                if (isSelected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(if (isSelected) tr(R.string.s_shiyongzhong) else tr(R.string.s_shiyong))
            }
        } else {
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(
                onClick = onOpenInStore,
                shape = RoundedCornerShape(50)
            ) {
                Icon(
                    Icons.Default.CloudDownload,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(tr(R.string.s_qushangdian))
            }
        }
    }
}
