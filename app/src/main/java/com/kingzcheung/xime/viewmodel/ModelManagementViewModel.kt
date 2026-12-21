package com.kingzcheung.xime.viewmodel

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.model.ModelCategory
import com.kingzcheung.xime.model.ModelDownloadState
import com.kingzcheung.xime.model.ModelInfo
import com.kingzcheung.xime.model.ModelExporter
import com.kingzcheung.xime.model.ModelImporter
import com.kingzcheung.xime.model.ModelImportCatalog
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.model.ModelVersion
import com.kingzcheung.xime.settings.MarketVersionStore
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModelItemState(
    val model: ModelInfo,
    val isDownloaded: Boolean = false,
    val diskSize: Long = 0,
    val downloadState: ModelDownloadState = ModelDownloadState.Idle,
    /** 本地已下载的模型版本（无则未下载或版本未知） */
    val installedVersion: String? = null,
) {
    /** 是否已有更新：已下载且本地版本 != 索引默认版本。 */
    val hasUpdate: Boolean
        get() {
            if (!isDownloaded || installedVersion == null) return false
            val latest = model.resolvedVersion()?.version ?: return false
            return installedVersion != latest
        }
}

data class ModelManagementUiState(
    val models: List<ModelItemState> = emptyList(),
    val isLoading: Boolean = true,
    val toastMessage: String? = null,
    /** 当前选中的模型 id → 版本字符串（空表示默认版本） */
    val selectedVersions: Map<String, String> = emptyMap(),
    /** 分类过滤：null 表示全部 */
    val selectedCategory: ModelCategory? = null,
) {
    /** 按分类过滤后的模型列表。 */
    val filteredModels: List<ModelItemState>
        get() = if (selectedCategory == null) models
        else models.filter { it.model.category == selectedCategory }
}

internal suspend fun resolveModelDownload(
    model: ModelInfo,
    version: ModelVersion?,
    selected: String?,
    refresh: suspend () -> ModelInfo?,
): Pair<ModelInfo, ModelVersion>? {
    val requested = (version?.version ?: selected)?.takeIf { it.isNotBlank() }
    fun find(info: ModelInfo) = if (requested == null) info.resolvedVersion()
        else info.versions.firstOrNull { it.version == requested }
    fun usable(target: ModelVersion): Boolean = if (target.archiveUrl != null) {
        target.archiveUrl.isNotBlank()
    } else {
        target.files.isNotEmpty() && target.files.all { it.downloadUrl.isNotBlank() }
    }

    (version ?: find(model))?.takeIf(::usable)?.let { return model to it }
    val remote = refresh()?.takeIf { it.id == model.id } ?: return null
    return find(remote)?.takeIf(::usable)?.let { remote to it }
}

class ModelManagementViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    private val TAG = "ModelManagementViewModel"

    private val _uiState = MutableStateFlow(ModelManagementUiState())
    val uiState: StateFlow<ModelManagementUiState> = _uiState.asStateFlow()

    init {
        // 本地目录立即可用，手动进入商店后再接收新索引。
        viewModelScope.launch {
            ModelManager.modelsFlow.collect {
                loadModels()
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    private suspend fun loadModels() {
        val allModels = ModelImportCatalog.merge(ModelManager.getAllModels())
        val versions = withContext(Dispatchers.IO) {
            MarketVersionStore.getAllModelVersions(context)
        }
        val items = allModels.map { model ->
            val downloaded = withContext(Dispatchers.IO) {
                ModelManager.isModelDownloaded(context, model)
            }
            val size = if (downloaded) {
                withContext(Dispatchers.IO) {
                    ModelManager.getModelSizeOnDisk(context, model)
                }
            } else 0L
            ModelItemState(
                model = model,
                isDownloaded = downloaded,
                diskSize = size,
                installedVersion = if (downloaded) versions[model.id] else null,
            )
        }
        _uiState.update { state ->
            val previous = state.models.associateBy { it.model.id }
            state.copy(models = items.map { item ->
                val active = previous[item.model.id]
                when (val download = active?.downloadState) {
                    is ModelDownloadState.Downloading, is ModelDownloadState.Error -> item.copy(downloadState = download)
                    else -> item
                }
            })
        }
    }

    fun refreshMarket() {
        // 仅供商店手动刷新。
        if (_uiState.value.isLoading) return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            try {
                ModelManager.loadFromRemote(context)
            } catch (e: Exception) {
                FileLogger.w(TAG, "刷新模型市场失败: ${e.message}")
            } finally {
                _uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    /** 仅重新检查本地下载状态（不重新拉取远程 index），用于从本地管理页返回后同步。 */
    fun refreshDownloadedState() {
        if (_uiState.value.isLoading) return
        viewModelScope.launch { loadModels() }
    }

    fun selectVersion(modelId: String, version: String) {
        _uiState.update {
            it.copy(selectedVersions = it.selectedVersions + (modelId to version))
        }
    }

    fun selectCategory(category: ModelCategory?) {
        _uiState.update { it.copy(selectedCategory = category) }
    }

    fun downloadModel(modelId: String, version: ModelVersion? = null) {
        val item = _uiState.value.models.firstOrNull { it.model.id == modelId } ?: return
        if (item.downloadState is ModelDownloadState.Downloading) return

        viewModelScope.launch {
            updateModelState(modelId) {
                it.copy(downloadState = ModelDownloadState.Downloading(0f, 0, -1))
            }

            val target = try {
                resolveModelDownload(item.model, version, _uiState.value.selectedVersions[modelId]) {
                    ModelManager.loadFromRemote(context)
                    ModelManager.getModel(modelId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w(TAG, "Model index refresh failed: $modelId", e)
                null
            }
            if (target == null) {
                val message = tr(R.string.s_queshaoxiazaidizhi)
                updateModelState(modelId) { it.copy(downloadState = ModelDownloadState.Error(message)) }
                _uiState.update { it.copy(toastMessage = message) }
                return@launch
            }
            val (model, selectedVersion) = target
            var downloadError: String? = null
            ModelManager.downloadModel(context, model, { state ->
                when (state) {
                    is ModelDownloadState.Downloading -> {
                        updateModelState(modelId) { it.copy(downloadState = state) }
                    }
                    is ModelDownloadState.Error -> {
                        downloadError = state.message
                        updateModelState(modelId) { it.copy(downloadState = state) }
                    }
                    else -> {}
                }
            }, selectedVersion)

            if (downloadError != null) {
                _uiState.update { it.copy(toastMessage = downloadError) }
            } else {
                val downloaded = withContext(Dispatchers.IO) {
                    ModelManager.isModelDownloaded(context, model)
                }
                val size = if (downloaded) {
                    withContext(Dispatchers.IO) {
                        ModelManager.getModelSizeOnDisk(context, model)
                    }
                } else 0L
                // 记录本地下载版本（用于更新检测）；下载成功但版本未知时留空
                val actualVersion = if (downloaded) {
                    selectedVersion.version.takeIf { it.isNotBlank() }
                        ?.also {
                            withContext(Dispatchers.IO) {
                                MarketVersionStore.setModelVersion(context, modelId, it)
                            }
                        }
                } else null
                updateModelState(modelId) {
                    it.copy(
                        isDownloaded = downloaded,
                        diskSize = size,
                        installedVersion = actualVersion,
                        downloadState = ModelDownloadState.Idle
                    )
                }
                if (downloaded) {
                    _uiState.update { s -> s.copy(toastMessage = tr(R.string.s_moxingxiazaiwancheng)) }
                }
            }
        }
    }

    fun deleteModel(modelId: String) {
        viewModelScope.launch {
            val model = _uiState.value.models.firstOrNull { it.model.id == modelId }?.model
            val success = withContext(Dispatchers.IO) {
                model?.let { ModelManager.deleteModel(context, it) } ?: false
            }
            if (success) {
                withContext(Dispatchers.IO) {
                    MarketVersionStore.removeModelVersion(context, modelId)
                }
                updateModelState(modelId) {
                    it.copy(isDownloaded = false, diskSize = 0, installedVersion = null)
                }
                _uiState.update { s -> s.copy(toastMessage = tr(R.string.s_moxingyishanchu)) }
            }
        }
    }

    fun importModel(modelId: String, uri: Uri) {
        val model = _uiState.value.models.firstOrNull { it.model.id == modelId }?.model ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                ModelImporter.importFromUri(context, model, uri)
            }
            if (result.isSuccess) {
                val downloaded = withContext(Dispatchers.IO) { ModelManager.isModelDownloaded(context, model) }
                val size = withContext(Dispatchers.IO) { ModelManager.getModelSizeOnDisk(context, model) }
                updateModelState(modelId) {
                    it.copy(isDownloaded = downloaded, diskSize = size, downloadState = ModelDownloadState.Idle)
                }
                _uiState.update { it.copy(toastMessage = tr(R.string.s_moxingdaoruchenggong)) }
            } else {
                _uiState.update {
                    it.copy(toastMessage = tr(R.string.s_daorushibai_2, result.exceptionOrNull()?.message))
                }
            }
        }
    }

    /** 导出已下载模型到 SAF uri；不改变列表状态（导出不影响本地数据）。 */
    fun exportModel(modelId: String, uri: Uri) {
        viewModelScope.launch {
            val model = _uiState.value.models.firstOrNull { it.model.id == modelId }?.model
            if (model == null) {
                _uiState.update { it.copy(toastMessage = tr(R.string.s_moxingwenjianbuzai_wufadaochu)) }
                return@launch
            }
            val result = ModelExporter.exportTo(context, model, uri)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(toastMessage = tr(R.string.s_daochumoxingchenggong, ModelExporter.suggestFileName(model)))
                    }
                },
                onFailure = { error ->
                    _uiState.update { it.copy(toastMessage = error.message ?: tr(R.string.s_daochushibai, "")) }
                }
            )
        }
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    // 商店索引返回时可能改变本地列表的顺序。
    private fun updateModelState(modelId: String, transform: (ModelItemState) -> ModelItemState) {
        _uiState.update { state ->
            val index = state.models.indexOfFirst { it.model.id == modelId }
            if (index < 0) return@update state
            val updated = state.models.toMutableList()
            updated[index] = transform(updated[index])
            state.copy(models = updated)
        }
    }
}
