package com.kingzcheung.xime.viewmodel

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.settings.BuiltinPackages
import com.kingzcheung.xime.settings.BuiltinSeedState
import com.kingzcheung.xime.settings.FileConflictInfo
import com.kingzcheung.xime.settings.SchemaManifestManager
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SchemaManager.InstallFromDirResult
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.UpgradeTransaction
import com.kingzcheung.xime.rime.RimeConfigHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 「内置方案」聚合卡片使用的虚拟包 id（不对应任何真实包）。 */
internal const val BUILTIN_GROUP_ID = "builtin_group_all"

data class LocalPackageItem(
    val packageId: String,
    val displayName: String,
    val version: String,
    val downloaded: Boolean,
    val installed: Boolean,
    val schemaCount: Int = 0,
    val fileCount: Int = 0,
    val restorable: Boolean = false,
    /**
     * 聚合项的子包 id（仅「内置方案」聚合卡片使用）。
     *
     * 「已导入」页把多个内置包收敛成一张「内置方案」卡片展示，避免三张卡片
     * 平铺让用户以为要分别管理。非空表示这是聚合项，子包名见 [memberNames]。
     */
    val memberPackageIds: List<String> = emptyList(),
    /** 聚合项展示的内置包名称。 */
    val memberNames: List<String> = emptyList(),
) {
    /** 是否为内置包的聚合条目。 */
    val isBuiltinGroup: Boolean get() = memberPackageIds.isNotEmpty()
    val isImport: Boolean get() = packageId.startsWith("import_")
    val statusLabel: String
        get() = when {
            restorable -> tr(R.string.s_yixiezai)
            installed && downloaded -> tr(R.string.s_yianzhuang)
            installed -> tr(R.string.s_yianzhuang)
            downloaded -> tr(R.string.s_yixiazai)
            else -> ""
        }
}

/**
 * 已导入页顶部计数（共 N 个 / 已安装 / 可安装）。
 *
 * 「可安装」= 列表里还没装上的条目数（含已下载的归档包与可恢复的内置包）。
 * 不能再用「已下载 − 已安装」：内置包已安装但不在 market 目录里（downloaded=false），
 * 那样会算出负数（曾显示「可安装 -1」）。
 */
internal data class LocalPackageCounts(
    val total: Int,
    val installed: Int,
    val installable: Int,
)

/** 计数纯函数：恒满足 total = installed + installable，且两者都不为负。 */
internal fun countLocalPackages(items: List<LocalPackageItem>): LocalPackageCounts {
    val installed = items.count { it.installed }
    return LocalPackageCounts(
        total = items.size,
        installed = installed,
        installable = items.size - installed,
    )
}

/** 本地包操作阶段（安装与部署分开显示）。 */
enum class LocalPackagePhase { INSTALLING, DEPLOYING }

data class SchemaLocalUiState(
    val packages: List<LocalPackageItem> = emptyList(),
    val isLoading: Boolean = false,
    val installingId: String? = null,
    val phase: LocalPackagePhase? = null,
    val errorMessage: String? = null,
    val toastMessage: String? = null,
    val conflictPackageId: String? = null,
    val conflictingSchemeIds: List<String> = emptyList(),
    val builtinSeedDisabled: Boolean = false,
)

class SchemaLocalViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _uiState = MutableStateFlow(SchemaLocalUiState())
    val uiState: StateFlow<SchemaLocalUiState> = _uiState.asStateFlow()

    init {
        loadLocalPackages()
    }

    fun loadLocalPackages() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            val installedPkgs = withContext(Dispatchers.IO) {
                SchemaManifestManager.migrateLegacySchemas(context)
                SchemaManifestManager.getInstalledPackages(context)
                    .filter { it.packageId != BuiltinPackages.SHARED }
            }
            val downloadedIds = withContext(Dispatchers.IO) {
                val marketDir = SchemaManager.getMarketDir(context)
                if (!marketDir.exists()) emptySet()
                else marketDir.listFiles()?.mapNotNull { sub ->
                    if (sub.isDirectory && sub.listFiles()?.any { it.isFile } == true) sub.name
                    else null
                }?.toSet() ?: emptySet()
            }
            val installedMap = installedPkgs.associateBy { it.packageId }
            val allIds = (downloadedIds + installedMap.keys)
                .filter { it != "builtin" && (!BuiltinPackages.isBuiltin(it) || it in BuiltinPackages.USER_VISIBLE) }
                .sorted()
            val packages = allIds.map { id ->
                val info = installedMap[id]
                LocalPackageItem(
                    packageId = id,
                    displayName = info?.displayName ?: id,
                    version = info?.version ?: "",
                    downloaded = id in downloadedIds,
                    installed = info != null,
                    schemaCount = info?.schemaCount ?: 0,
                    fileCount = info?.fileCount ?: 0,
                )
            }
            val disabled = withContext(Dispatchers.IO) {
                BuiltinSeedState.disabledPackages(context)
            }
            val restorable = BuiltinPackages.USER_VISIBLE
                .filter { it in disabled && it !in installedMap }
                .map { id ->
                    LocalPackageItem(
                        packageId = id,
                        displayName = BuiltinPackages.displayName(id),
                        version = "",
                        downloaded = false,
                        installed = false,
                        restorable = true,
                    )
                }
            val allItems = packages + restorable
            // 「已导入」页将内置包归到一张卡片，第三方包保持独立。
            val builtinItems = allItems.filter { BuiltinPackages.isBuiltin(it.packageId) }
            val thirdPartyItems = allItems.filter { !BuiltinPackages.isBuiltin(it.packageId) }
            val grouped = if (builtinItems.isEmpty()) {
                thirdPartyItems
            } else {
                val group = LocalPackageItem(
                    packageId = BUILTIN_GROUP_ID,
                    displayName = tr(R.string.s_neizhifangan),
                    version = "",
                    downloaded = builtinItems.all { it.downloaded },
                    installed = builtinItems.any { it.installed },
                    schemaCount = builtinItems.sumOf { it.schemaCount },
                    fileCount = builtinItems.sumOf { it.fileCount },
                    memberPackageIds = builtinItems.map { it.packageId },
                    memberNames = builtinItems.map { it.displayName },
                )
                listOf(group) + thirdPartyItems
            }
            _uiState.update {
                it.copy(
                    packages = grouped,
                    isLoading = false,
                    builtinSeedDisabled = disabled.isNotEmpty(),
                )
            }
        }
    }

    fun installPackage(item: LocalPackageItem, overwriteConflicts: Boolean = false) {
        if (_uiState.value.installingId != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(installingId = item.packageId, phase = LocalPackagePhase.INSTALLING) }

            // 同 ID 已安装视为升级：直接覆盖，保留当前启用列表。
            // 新包先尝试安装，由注册表返回真实冲突文件，只卸载真正冲突的包；
            // 不再因为“已有任意方案”就预先把所有内置包列成卸载目标。
            val isUpgrade = item.installed

            // 直接安装，成功后自动部署
            val result = try {
                withContext(Dispatchers.IO) {
                    SchemaManager.installPackageFromMarketDir(
                        context = context,
                        packageId = item.packageId,
                        displayName = item.displayName,
                        version = item.version,
                        fromMarket = !item.isImport,
                        switchEnabled = !isUpgrade,
                        withRollback = isUpgrade,
                        overwriteConflicts = overwriteConflicts,
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("SchemaLocalViewModel", "installPackage exception", e)
                InstallFromDirResult(success = false, failureReason = tr(R.string.s_anzhuangyichang, e.message))
            }
            if (result.success) {
                // 装完即部署，用户常忘记点「部署」
                _uiState.update { st -> st.copy(phase = LocalPackagePhase.DEPLOYING) }
                val deployed = deployAfterInstall()
                val transaction = result.transaction
                var rolledBack = false
                if (deployed) {
                    transaction?.commit()
                } else if (transaction != null) {
                    rolledBack = withContext(Dispatchers.IO) {
                        val ok = transaction.rollback()
                        if (ok) RimeConfigHelper.deployInstalledSchema(context)
                        ok
                    }
                }
                _uiState.update { st -> st.copy(installingId = null, phase = null) }
                val msg = buildString {
                    append(if (deployed) tr(R.string.s_yianzhuang_bingwanchengbushu, item.displayName)
                           else tr(R.string.s_yianzhuang_qingdian_bushu_shen_cf341, item.displayName))
                    if (rolledBack) append("\n" + tr(R.string.s_yihuigun))
                    if (result.parseFailures.isNotEmpty()) {
                        append(tr(R.string.s_nyixiafanganjiexishibai))
                        result.parseFailures.forEach { append("\n  · $it") }
                    }
                }
                showToast(msg)
            } else if (result.conflicts.isNotEmpty()) {
                _uiState.update { st -> st.copy(installingId = null, phase = null) }
                // 注册表冲突 → 只把真正冲突文件的 claimedBy 包列为卸载目标
                val targetIds = result.conflicts
                    .flatMap { it.claimedBy }
                    .distinct()
                    .filter { it != item.packageId && it != BuiltinPackages.SHARED }
                    .ifEmpty { BuiltinPackages.USER_VISIBLE }
                _uiState.update {
                    it.copy(
                        conflictPackageId = item.packageId,
                        conflictingSchemeIds = targetIds,
                    )
                }
            } else {
                _uiState.update { st -> st.copy(installingId = null, phase = null) }
                showToast(result.failureReason ?: tr(R.string.s_anzhuangshibai))
            }
            loadLocalPackages()
        }
    }

    fun confirmInstallWithUninstall() {
        if (_uiState.value.installingId != null) return
        val pkgId = _uiState.value.conflictPackageId ?: return
        val item = _uiState.value.packages.firstOrNull { it.packageId == pkgId } ?: return
        viewModelScope.launch {
            _uiState.update {
                it.copy(conflictPackageId = null, installingId = pkgId, phase = LocalPackagePhase.INSTALLING)
            }
            // 卸载前备份旧包；安装/部署失败时整体回滚
            val backups = mutableListOf<UpgradeTransaction>()
            val backupIds = mutableListOf<String>()
            for (sid in _uiState.value.conflictingSchemeIds) {
                val backup = withContext(Dispatchers.IO) {
                    try {
                        // 先刷新 builtin 清单：APP 更新后可能新增了未被清单追踪的文件
                        SchemaManifestManager.refreshBuiltinManifest(context)
                        SchemaManifestManager.prepareUpgradeTransaction(context, sid)
                    } catch (e: Exception) {
                        android.util.Log.e("SchemaLocalViewModel", "backup $sid failed", e)
                        null
                    }
                }
                if (backup != null) {
                    backups += backup
                    backupIds += sid
                }
                if (BuiltinPackages.isBuiltin(sid)) {
                    BuiltinSeedState.setDisabled(context, sid, true)
                }
                val uninstallOk = withContext(Dispatchers.IO) {
                    try {
                        SchemaManifestManager.uninstallWithManifest(context, sid).success
                    } catch (e: Exception) {
                        android.util.Log.e("SchemaLocalViewModel", "uninstall $sid failed", e)
                        false
                    }
                }
                if (!uninstallOk) {
                    withContext(Dispatchers.IO) {
                        backups.asReversed().forEach { it.rollback() }
                        backupIds.forEach { BuiltinSeedState.setDisabled(context, it, false) }
                        RimeConfigHelper.deployInstalledSchema(context)
                    }
                    _uiState.update {
                        it.copy(installingId = null, phase = null, conflictPackageId = null, conflictingSchemeIds = emptyList())
                    }
                    showToast(tr(R.string.s_xiezaichongtufangan_shibai_anz_ab29f, sid))
                    loadLocalPackages()
                    return@launch
                }
            }
            val result = try {
                withContext(Dispatchers.IO) {
                    SchemaManager.installPackageFromMarketDir(
                        context = context,
                        packageId = pkgId,
                        displayName = item.displayName,
                        version = item.version,
                        fromMarket = !item.isImport,
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("SchemaLocalViewModel", "confirmInstallWithUninstall exception", e)
                InstallFromDirResult(success = false, failureReason = tr(R.string.s_anzhuangyichang, e.message))
            }
            if (result.success) {
                _uiState.update { st -> st.copy(phase = LocalPackagePhase.DEPLOYING) }
                val deployed = deployAfterInstall()
                var restored = false
                if (deployed) {
                    withContext(Dispatchers.IO) { backups.forEach { it.commit() } }
                } else if (backups.isNotEmpty()) {
                    restored = withContext(Dispatchers.IO) {
                        runCatching { SchemaManifestManager.uninstallWithManifest(context, pkgId) }
                        backups.asReversed().forEach { it.rollback() }
                        backupIds.forEach { BuiltinSeedState.setDisabled(context, it, false) }
                        RimeConfigHelper.deployInstalledSchema(context)
                        true
                    }
                }
                _uiState.update { st ->
                    st.copy(installingId = null, phase = null, conflictingSchemeIds = emptyList())
                }
                val msg = buildString {
                    append(if (deployed) tr(R.string.s_yianzhuang_bingwanchengbushu, item.displayName)
                           else tr(R.string.s_yianzhuang_qingdian_bushu_shen_cf341, item.displayName))
                    if (restored) append("\n" + tr(R.string.s_yihuigun))
                    if (result.parseFailures.isNotEmpty()) {
                        append(tr(R.string.s_nyixiafanganjiexishibai))
                        result.parseFailures.forEach { append("\n  · $it") }
                    }
                }
                showToast(msg)
            } else {
                val restored = withContext(Dispatchers.IO) {
                    if (backups.isEmpty()) false else {
                        runCatching { SchemaManifestManager.uninstallWithManifest(context, pkgId) }
                        backups.asReversed().forEach { it.rollback() }
                        backupIds.forEach { BuiltinSeedState.setDisabled(context, it, false) }
                        RimeConfigHelper.deployInstalledSchema(context)
                        true
                    }
                }
                _uiState.update { st -> st.copy(installingId = null, phase = null, conflictingSchemeIds = emptyList()) }
                val reason = if (result.failureReason != null) {
                    result.failureReason
                } else if (result.conflicts.isNotEmpty()) {
                    result.conflicts.joinToString("、") { conflict ->
                        tr(R.string.s_wenjian_chongtu_shiyong, conflict.fileName, conflict.claimedBy.joinToString("、"))
                    }
                } else {
                    tr(R.string.s_anzhuangshibai)
                }
                showToast(if (restored) reason + "\n" + tr(R.string.s_yihuigun) else reason)
            }
            loadLocalPackages()
        }
    }

    /** 安装后自动部署；失败不抛异常，调用方回退为提示手动部署。 */
    private suspend fun deployAfterInstall(): Boolean = withContext(Dispatchers.IO) {
        runCatching { RimeConfigHelper.deployInstalledSchema(context) }.getOrDefault(false)
    }

    fun cancelConflictInstall() {
        _uiState.update { it.copy(conflictPackageId = null, conflictingSchemeIds = emptyList()) }
    }

    /** 覆盖安装：不卸载冲突方案，同名文件以本包为准（所有权从旧属主转移）。 */
    fun confirmInstallWithOverwrite() {
        val pkgId = _uiState.value.conflictPackageId ?: return
        val item = _uiState.value.packages.firstOrNull { it.packageId == pkgId } ?: return
        _uiState.update { it.copy(conflictPackageId = null, conflictingSchemeIds = emptyList()) }
        installPackage(item, overwriteConflicts = true)
    }

    fun deleteDownloaded(item: LocalPackageItem) {
        if (BuiltinPackages.isBuiltin(item.packageId)) { showToast(tr(R.string.s_neizhifanganbukeshanchu)); return }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val dir = SchemaManager.getMarketDir(context, item.packageId)
                if (dir.exists()) { dir.deleteRecursively(); true } else false
            }
            showToast(if (ok) tr(R.string.s_yishanchu_2) else tr(R.string.s_shanchushibai))
            loadLocalPackages()
        }
    }

    fun uninstall(item: LocalPackageItem) {
        viewModelScope.launch {
            val isBuiltin = BuiltinPackages.isBuiltin(item.packageId)
            if (isBuiltin && item.packageId != BuiltinPackages.SHARED) {
                BuiltinSeedState.setDisabled(context, item.packageId, true)
            }
            withContext(Dispatchers.IO) {
                SchemaManager.deleteSchemaFiles(context, item.packageId)
                SchemaManager.deleteSchemeArchive(context, item.packageId)
                // 当前方案随包被删时，切到仍启用的第一个方案，避免引擎停在已删除方案。
                val enabled = SchemaManager.getEnabledSchemas(context)
                val current = SettingsPreferences.getCurrentSchema(context)
                if (current !in enabled && enabled.isNotEmpty()) {
                    SettingsPreferences.setCurrentSchema(context, enabled.first())
                    if (RimeEngine.isInitialized()) {
                        runCatching { RimeEngine.getInstance().switchSchema(enabled.first()) }
                    }
                }
            }
            // 若卸载后没有已安装的方案了，全量清理 rime/ 残留。
            // 卸载内置包时跳过：保留用户词库/自定义短语，且避免下次启动被 assets 灌回。
            val remaining = withContext(Dispatchers.IO) {
                SchemaManifestManager.getInstalledPackages(context)
                    .filter { it.packageId != BuiltinPackages.SHARED }
            }
            if (remaining.isEmpty() && !BuiltinSeedState.isDisabled(context)) {
                withContext(Dispatchers.IO) {
                    SchemaManager.cleanRimeDir(context)
                }
            }
            showToast(tr(R.string.s_yixiezai))
            loadLocalPackages()
        }
    }

    /** 恢复单个内置包，其他已卸载包保持卸载。 */
    fun restoreBuiltinPackage(item: LocalPackageItem) {
        if (_uiState.value.installingId != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(installingId = item.packageId, phase = LocalPackagePhase.INSTALLING)
            }
            val ok = withContext(Dispatchers.IO) {
                RimeConfigHelper.restoreBuiltinPackage(context, item.packageId)
            }
            val disabled = withContext(Dispatchers.IO) { BuiltinSeedState.isDisabled(context) }
            _uiState.update {
                it.copy(installingId = null, phase = null, builtinSeedDisabled = disabled)
            }
            showToast(
                if (ok) tr(R.string.s_yianzhuang_bingwanchengbushu, item.displayName)
                else tr(R.string.s_anzhuangshibai)
            )
            loadLocalPackages()
        }
    }

    /** 从 assets 恢复全部内置方案包（用户卸载后可手动恢复）。 */
    fun restoreBuiltinSeed() {
        if (_uiState.value.installingId != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    installingId = BuiltinPackages.RIME_ICE,
                    phase = LocalPackagePhase.INSTALLING,
                )
            }
            val ok = withContext(Dispatchers.IO) {
                RimeConfigHelper.restoreBuiltinSeed(context)
            }
            _uiState.update { it.copy(installingId = null, phase = null, builtinSeedDisabled = !ok) }
            showToast(
                if (ok) tr(R.string.s_yianzhuang_bingwanchengbushu, tr(R.string.s_huifuneizhifangan))
                else tr(R.string.s_anzhuangshibai)
            )
            loadLocalPackages()
        }
    }

    /**
     * 一键恢复内置方案部署：内置文件回填 + 启用列表重置 + 清编译产物重新部署。
     * 第三方方案文件保留，只是不再自动启用。
     */
    fun restoreBuiltinDeployment() {
        if (_uiState.value.installingId != null) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    installingId = BuiltinPackages.RIME_ICE,
                    phase = LocalPackagePhase.DEPLOYING,
                )
            }
            val ok = withContext(Dispatchers.IO) {
                RimeConfigHelper.restoreBuiltinDeployment(context)
            }
            val disabled = withContext(Dispatchers.IO) { BuiltinSeedState.isDisabled(context) }
            _uiState.update {
                it.copy(installingId = null, phase = null, builtinSeedDisabled = disabled)
            }
            showToast(
                if (ok) tr(R.string.s_yihuifuneizhibushu) else tr(R.string.s_anzhuangshibai)
            )
            loadLocalPackages()
        }
    }

    fun clearToast() = _uiState.update { it.copy(toastMessage = null) }

    private fun showToast(message: String) = _uiState.update { it.copy(toastMessage = message) }
}
