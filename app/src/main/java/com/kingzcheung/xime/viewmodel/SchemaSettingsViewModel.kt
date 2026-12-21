package com.kingzcheung.xime.viewmodel

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.FileConflictInfo
import com.kingzcheung.xime.settings.ImportManager
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.settings.PersonalDictManager
import com.kingzcheung.xime.settings.SchemaManifestManager
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.DeployStage
import com.kingzcheung.xime.settings.SchemaPackageGroups
import com.kingzcheung.xime.settings.SchemaPresets
import com.kingzcheung.xime.settings.StorageStats
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.settings.SchemaMeta
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SchemaUiState(
    val allSchemas: List<SchemaMeta> = emptyList(),
    val enabledSchemas: List<String> = emptyList(),
    val currentSchema: String = "rime_ice",
    val isDeploying: Boolean = false,
    val isDownloading: Boolean = false,
    val toastMessage: String? = null,
    val marketPackages: List<SchemaManifestManager.MarketPackageInfo> = emptyList(),
    val showUninstallDialog: Boolean = false,
    /** 部署当前阶段（IDLE 时表示没有在部署）。 */
    val deployStage: DeployStage = DeployStage.IDLE,
    /** 粗略进度 0f..1f，仅供进度条观感，不代表精确百分比。 */
    val deployProgress: Float = 0f,
    /** schemaId → 所属方案包（来自注册表），用于按包分组。 */
    val schemaToPackage: Map<String, String> = emptyMap(),
    /** 包 id → 显示名。 */
    val packageNames: Map<String, String> = emptyMap(),
    /** 抽屉里当前选中的分组；null 表示「全部方案」。 */
    val selectedPackage: String? = null,
) {
    /** 按来源包分组后的列表（抽屉数据源）。 */
    val packageGroups: List<SchemaPackageGroups.Group>
        get() = SchemaPackageGroups.group(
            allSchemaIds = allSchemas.map { it.schemaId },
            schemaToPackage = schemaToPackage,
            packageNames = packageNames,
            enabledSchemaIds = enabledSchemas,
            ungroupedName = tr(R.string.s_weiguileifangan),
        )

    /** 当前分组下应展示的方案。 */
    val visibleSchemas: List<SchemaMeta>
        get() = SchemaPackageGroups.filter(
            allSchemas.map { it.schemaId }, schemaToPackage, selectedPackage,
        ).let { ids -> allSchemas.filter { it.schemaId in ids } }

    /** 显示名重复的方案 id（界面上必须带来源标签才能区分）。 */
    val duplicateNameIds: Set<String>
        get() = SchemaPackageGroups.duplicateNames(allSchemas.associate { it.schemaId to it.name })
}

class SchemaSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _uiState = MutableStateFlow(SchemaUiState())
    val uiState: StateFlow<SchemaUiState> = _uiState.asStateFlow()

    private val _importCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val importCompleted: SharedFlow<Unit> = _importCompleted.asSharedFlow()

    init {
        refresh()
    }

    fun refresh() {
        // 在 IO 线程读盘（discoverSchemas/getEnabledSchemas 扫描文件），避免 ON_RESUME 在主线程卡顿
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val schemas = SchemaManager.discoverSchemas(context)
                val enabled = SchemaManager.getEnabledSchemas(context)
                val current = SettingsPreferences.getCurrentSchema(context)
                val mapping = SchemaManifestManager.schemaPackageMapping(context)
                val names = mapping.values.toSet().associateWith { pkg ->
                    SchemaManifestManager.loadManifest(context, pkg)
                        ?.optString("displayName")
                        ?.takeIf { it.isNotBlank() } ?: pkg
                }
                Loaded(schemas, enabled, current, mapping, names)
            }
            val allSchemas = loaded.schemas
            val enabledSchemas = loaded.enabled
            val currentSchema = loaded.current
            val mapping = loaded.mapping
            val names = loaded.names
            val sorted = allSchemas.sortedByDescending { it.schemaId in enabledSchemas }
            _uiState.update {
                it.copy(
                    allSchemas = sorted,
                    enabledSchemas = enabledSchemas,
                    currentSchema = currentSchema,
                    schemaToPackage = mapping,
                    packageNames = names,
                    // 分组被卸载后自动回到「全部」
                    selectedPackage = it.selectedPackage?.takeIf { pkg -> pkg in names },
                )
            }
        }
    }

    /** 抽屉里切换来源包分组。 */
    fun selectPackage(packageId: String?) {
        _uiState.update { it.copy(selectedPackage = packageId) }
    }

    private class Loaded(
        val schemas: List<SchemaMeta>,
        val enabled: List<String>,
        val current: String,
        val mapping: Map<String, String>,
        val names: Map<String, String>,
    )

    /** 该方案在 build/ 里是否已有编译产物（缺了说明还没部署过）。 */
    private fun hasBuildArtifacts(schemaId: String): Boolean {
        val buildDir = java.io.File(SchemaManager.getRimeDir(context), "build")
        return buildDir.listFiles()?.any { it.name.startsWith("$schemaId.") } == true
    }

    fun toggleSchema(schema: SchemaMeta) {
        val enabled = _uiState.value.enabledSchemas.toMutableList()
        if (schema.schemaId in enabled) {
            if (enabled.size <= 1) {
                showToast(tr(R.string.s_zhishaoqiyongyigefangan))
                return
            }
            enabled.remove(schema.schemaId)
        } else {
            enabled.add(schema.schemaId)
        }
        // 先落 UI 状态：开关必须立即有反馈
        _uiState.update { it.copy(enabledSchemas = enabled) }
        val newlyEnabled = schema.schemaId in enabled
        viewModelScope.launch(Dispatchers.IO) {
            SchemaManager.setEnabledSchemas(context, enabled)
            // 取消启用后立即清掉它的编译产物（不被其他启用方案引用时），无需等到下次部署
            if (!newlyEnabled) RimeConfigHelper.pruneUnusedSchemaArtifacts(context)
            // 新启用的方案可能还没有编译产物（librime 只编译 schema_list 内的方案）。
            // 这里只把部署标记置失效，交给既有的 ensureDeployment（应用/服务启动时）
            // 去补编译——不在点击回调里直接跑部署，避免卡住开关、也避免与主流程抢锁。
            if (newlyEnabled && !hasBuildArtifacts(schema.schemaId)) {
                SettingsPreferences.setDeploymentHash(context, "")
            }
        }
    }

    fun selectSchema(schema: SchemaMeta) {
        if (_uiState.value.currentSchema == schema.schemaId) return
        val previous = _uiState.value.currentSchema
        SettingsPreferences.setCurrentSchema(context, schema.schemaId)
        _uiState.update { it.copy(currentSchema = schema.schemaId) }
        if (RimeEngine.isInitialized()) {
            val available = RimeEngine.getInstance().getAvailableSchemas()
            if (schema.schemaId in available) {
                // 部署/编译进行中 switchSchema 不阻塞返回 false，避免主线程等待
                val switched = RimeEngine.getInstance().switchSchema(schema.schemaId)
                if (switched) {
                    showToast(tr(R.string.s_yiqiehuandao, schema.name))
                } else {
                    rollbackSchemaSelection(previous)
                    showToast(tr(R.string.s_cikubushuzhong_qingshaohouzaiq_7d5ce))
                }
            } else {
                rollbackSchemaSelection(previous)
                showToast(tr(R.string.s_qingdianji_bushu_anniu))
            }
        }
    }

    /** 应用方案预设：启用目标方案、部署、切换当前方案。 */
    fun applyPreset(schemaId: String) {
        if (_uiState.value.isDeploying) return
        val preset = SchemaPresets.ALL.firstOrNull { it.schemaId == schemaId } ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeploying = true) }
            val current = withContext(Dispatchers.IO) { SchemaManager.getEnabledSchemas(context) }
            val newEnabled = (current.filter { it !in SchemaPresets.schemaIds } + schemaId).distinct()
            val (deployed, available) = withContext(Dispatchers.IO) {
                SchemaManager.setEnabledSchemas(context, newEnabled)
                RimeConfigHelper.ensureBuiltinBaseFiles(context)
                PersonalDictManager.ensureSchemaPacks(context)
                KeysConfigHelper.loadConfig(context)
                KeyboardThemes.reload(context)
                val engine = RimeEngine.getInstance()
                val ok = engine.deploy()
                if (ok) RimeConfigHelper.storeDeploymentHash(context)
                ok to if (ok) engine.getAvailableSchemas() else emptyArray<String>()
            }
            _uiState.update { it.copy(isDeploying = false, enabledSchemas = newEnabled) }
            if (deployed && schemaId in available) {
                SettingsPreferences.setCurrentSchema(context, schemaId)
                val switched = RimeEngine.getInstance().switchSchema(schemaId)
                if (switched) {
                    _uiState.update { it.copy(currentSchema = schemaId) }
                    val name = _uiState.value.allSchemas.firstOrNull { it.schemaId == schemaId }?.name
                        ?: preset.fallbackName
                    showToast(tr(R.string.s_yiqiehuandao, name))
                } else {
                    showToast(tr(R.string.s_cikubushuzhong_qingshaohouzaiq_7d5ce))
                }
            } else {
                showToast(tr(R.string.s_bushushibai))
            }
            refresh()
        }
    }

    /**
     * 切换失败时回滚偏好与 UI 状态。不回滚有两个后果：再次点击会被
     * [selectSchema] 开头的同值短路拦住（用户永远无法重试）；偏好与
     * 引擎实际方案脱节后，IME 重启的方案恢复逻辑会拿到偏差好。
     */
    private fun rollbackSchemaSelection(previous: String) {
        SettingsPreferences.setCurrentSchema(context, previous)
        _uiState.update { it.copy(currentSchema = previous) }
    }

    fun importSchemaFile(uri: Uri, packageName: String? = null) {
        viewModelScope.launch {
            when (val result = ImportManager.import(context, uri, packageName)) {
                is ImportManager.ImportResult.Content -> {
                    refresh()
                    _importCompleted.tryEmit(Unit)
                    showToast(
                        when {
                            result.conflicts.isNotEmpty() -> conflictMessage(result.conflicts)
                            !result.success -> tr(R.string.s_daorushibai)
                            result.installedDirect -> tr(R.string.s_daoruchenggong_yifangru_rime_mulu)
                            else -> tr(R.string.s_daoruchenggong_kezailiebiaozho_f4ac5)
                        }
                    )
                }
                is ImportManager.ImportResult.Plugin -> {
                    withContext(Dispatchers.IO) { PluginManager.loadEnabledPlugins() }
                    refresh()
                    _importCompleted.tryEmit(Unit)
                    showToast(tr(R.string.s_chajian_anzhuangchenggong, result.pluginInfo?.name))
                }
                is ImportManager.ImportResult.Failed -> showToast(tr(R.string.s_daorushibai_2, result.reason))
                is ImportManager.ImportResult.Unsupported -> showToast(tr(R.string.s_buzhichidewenjianleixing))
            }
        }
    }

    fun loadMarketPackages() {
        viewModelScope.launch {
            val packages = withContext(Dispatchers.IO) {
                SchemaManifestManager.getInstalledPackages(context)
            }
            _uiState.update { it.copy(marketPackages = packages) }
        }
    }

    fun showUninstallDialog() {
        loadMarketPackages()
        _uiState.update { it.copy(showUninstallDialog = true) }
    }

    fun dismissUninstallDialog() {
        _uiState.update { it.copy(showUninstallDialog = false) }
    }

    fun uninstallPackage(packageId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                SchemaManager.deleteSchemaFiles(context, packageId)
                SchemaManager.deleteSchemeArchive(context, packageId)
            }
            _uiState.update { it.copy(showUninstallDialog = false) }
            refresh()
            loadMarketPackages()
            showToast(tr(R.string.s_yixiezai))
        }
    }

    fun importFromUrl(url: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isDownloading = true) }
            val result = withContext(Dispatchers.IO) {
                SchemaManager.importFromUrl(getApplication(), url)
            }
            _uiState.update { it.copy(isDownloading = false) }
            refresh()
            _importCompleted.tryEmit(Unit)
            showToast(
                when {
                    result.conflicts.isNotEmpty() -> conflictMessage(result.conflicts)
                    result.success -> tr(R.string.s_daoruchenggong)
                    else -> tr(R.string.s_xiazaihuojieyashibai_qingjianc_5e8b6)
                }
            )
        }
    }

    /** 冲突提示：同名文件已被其他方案以不同内容安装，拒绝覆盖。 */
    private fun conflictMessage(conflicts: List<FileConflictInfo>): String {
        val first = conflicts.first()
        val owner = first.claimedBy.firstOrNull() ?: tr(R.string.s_qitafangan)
        return tr(R.string.s_daorushibai_yiyou_yibutongneir_887fd, first.fileName, owner)
    }

    fun deploySchema() {
        if (_uiState.value.isDeploying) return
        viewModelScope.launch { runDeploy(clearCacheFirst = false) }
    }

    /**
     * 强制重新编译：清空编译缓存后立即重新部署。
     * 与「部署方案」共用同一条部署链路，只是先丢弃旧产物。
     */
    fun rebuildSchema() {
        if (_uiState.value.isDeploying) return
        viewModelScope.launch { runDeploy(clearCacheFirst = true) }
    }

    private fun updateStage(stage: DeployStage, progress: Float) {
        _uiState.update {
            if (!it.isDeploying) it
            else it.copy(
                deployStage = stage,
                // 阶段之间只允许前进，避免"时间推进"与"阶段跳变"打架导致进度条回退
                deployProgress = maxOf(it.deployProgress, progress),
            )
        }
    }

    private suspend fun runDeploy(clearCacheFirst: Boolean) {
        _uiState.update {
            it.copy(isDeploying = true, deployStage = DeployStage.PREPARE_BASE, deployProgress = 0.05f)
        }
        // 进度由后台线程写入；librime 不给回调，靠"阶段 + 时间"粗估，
        // 只为让用户知道还在动、以及现在在做什么，不做精确百分比承诺。
        val progressTicker = viewModelScope.launch(Dispatchers.Default) {
            var elapsed = 0
            while (true) {
                delay(400)
                elapsed += 400
                _uiState.update { st ->
                    if (!st.isDeploying) return@update st
                    // 编译阶段最长：按时间把 0.35 渐近推到 0.9（永远到不了 1）
                    val current = st.deployProgress
                    val ceiling = when (st.deployStage) {
                        DeployStage.COMPILING, DeployStage.PREPARE_PATCHES -> 0.9f
                        else -> 0.95f
                    }
                    val next = if (current >= ceiling) current
                    else current + (ceiling - current) * 0.08f
                    st.copy(deployProgress = next)
                }
            }
        }
        if (clearCacheFirst) {
            withContext(Dispatchers.IO) {
                runCatching { StorageStats.clearCategory(context, StorageStats.ID_SCHEMA_CACHE) }
            }
        }
        val (success, missingReverseDicts) = withContext(Dispatchers.IO) {
            // 先补齐内置基础文件（symbols/default 等），避免方案 __include 失败导致编译报错
            RimeConfigHelper.ensureBuiltinBaseFiles(context)
            updateStage(DeployStage.PREPARE_PATCHES, 0.15f)
            PersonalDictManager.ensureSchemaPacks(context)
            updateStage(DeployStage.PREPARE_CONFIG, 0.22f)
            KeysConfigHelper.loadConfig(context)
            KeyboardThemes.reload(context)
            updateStage(DeployStage.COMPILING, 0.3f)
            val engine = RimeEngine.getInstance()
            val deployed = engine.deploy()
            if (deployed) {
                updateStage(DeployStage.PRUNE, 0.92f)
                RimeConfigHelper.storeDeploymentHash(context)
                // 部署会编译数据目录里的所有 schema.yaml：清掉未启用方案的产物
                RimeConfigHelper.pruneUnusedSchemaArtifacts(context)
            }
            deployed to RimeConfigHelper.missingReverseLookupTables(context)
        }
        progressTicker.cancel()
        if (success) updateStage(DeployStage.DONE, 1f) else Unit
        _uiState.update {
            it.copy(isDeploying = false, deployStage = DeployStage.IDLE, deployProgress = 0f)
        }
        val missing = missingReverseDicts.map { it.second }.distinct()
        if (missing.isNotEmpty()) {
            FileLogger.w(
                "SchemaSettings", "部署后反查词典仍缺编译产物: $missing（对应方案: ${missingReverseDicts.map { it.first }.distinct()}）"
            )
        }
        showToast(
            when {
                !success -> tr(R.string.s_bushushibai)
                missing.isEmpty() -> tr(R.string.s_bushuwancheng)
                // 反查词典由它自己的方案编译：缺产物时运行期会报 table.bin 不存在
                else -> tr(R.string.s_bushuwancheng_fanchacidian, missing.joinToString("、"))
            }
        )
        refresh()
    }

    /**
     * 清除**未使用**的编译产物：只清已删除/停用方案留下的 prism/table，已启用方案
     * 及其依赖的词典缓存保留，所以清完不需要重新部署。不动词库与自定义配置。
     */
    fun clearCompiledCache() {
        if (_uiState.value.isDeploying) return
        viewModelScope.launch {
            _uiState.update { it.copy(isDeploying = true) }
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    SchemaManager.clearUnusedCompiledOutputs(context)
                }.getOrNull()
            }
            _uiState.update { it.copy(isDeploying = false) }
            val title = tr(R.string.s_fanganbianyihuancun)
            showToast(
                when {
                    ok == null -> tr(R.string.s_qinglishibai_qingzhongshi, title)
                    // 一个都没删也算成功：说明没有遗留的旧编译产物
                    ok == 0 -> tr(R.string.s_meiyoukexinqinglideyibian, title)
                    else -> tr(R.string.s_yiqingli, title) + "（" + ok + "）"
                }
            )
            refresh()
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    private fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }
}
