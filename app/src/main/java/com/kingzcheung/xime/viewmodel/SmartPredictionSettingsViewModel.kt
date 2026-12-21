package com.kingzcheung.xime.viewmodel

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.association.UserDataExporter
import com.kingzcheung.xime.model.ModelExporter
import com.kingzcheung.xime.model.ModelImportCatalog
import com.kingzcheung.xime.model.ModelManager
import com.kingzcheung.xime.model.ModelRuntime
import com.kingzcheung.xime.model.ModelStorage
import com.kingzcheung.xime.association.BuiltinWordPredictEngine
import com.kingzcheung.xime.settings.CustomPredictionModelStore
import com.kingzcheung.xime.settings.PredictionSourcePreferences
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.kingzcheung.xime.association.HabitStats
import com.kingzcheung.xime.association.PersonalHabitStore
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class SmartPredictionUiState(
    val isEnabled: Boolean = true,
    val starterEnabled: Boolean = true,
    val habitStats: HabitStats = HabitStats(),
    val clearingHabits: Boolean = false,
    val isInitialized: Boolean = false,
    val cacheSize: Int = 0,
    val isSaving: Boolean = false,
    val isExportingUserData: Boolean = false,
    val isLoading: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val downloadStatus: String = "",
    val modelRepo: String = "",
    val hasModel: Boolean = false,
    /** 联想来源：见 [PredictionSourcePreferences]（builtin / mnn）。 */
    val source: String = PredictionSourcePreferences.SOURCE_BUILTIN,
    /** MNN 模型文件是否就绪（切换到模型联想时给 UI 提示用）。 */
    val mnnReady: Boolean = false,
    val showRepoDialog: Boolean = false,
    val tempRepo: String = "",
    val toastMessage: String? = null
)

class SmartPredictionSettingsViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext
    
    private val _uiState = MutableStateFlow(SmartPredictionUiState(
        isEnabled = SettingsPreferences.isSmartPredictionEnabled(context),
        starterEnabled = SettingsPreferences.isHabitStarterEnabled(context),
        isInitialized = AssociationManager.isInitialized(),
        source = PredictionSourcePreferences.getSource(context),
        modelRepo = SettingsPreferences.getPredictionModelRepo(context)
    ))
    val uiState: StateFlow<SmartPredictionUiState> = _uiState.asStateFlow()
    
    private var initializationGeneration = 0L

    init {
        checkModelState()
        loadCacheSize()
        viewModelScope.launch {
            PersonalHabitStore.get(context).stats.collect { stats ->
                _uiState.update { it.copy(habitStats = stats) }
            }
        }
    }

    private fun checkModelState() {
        val modelId = SettingsPreferences.getPredictionSelectedModel(context)
        ModelStorage.migrateLegacyForModel(context, modelId)
        val modelDir = ModelStorage.getModelDir(context, modelId)
        val vocabFile = modelDir.resolve("vocab.json")
        val modelFile = modelDir.resolve(ModelStorage.PREDICTION_MODEL_FILE)
        val hasModel = vocabFile.isFile && vocabFile.length() > 0 &&
            modelFile.isFile && modelFile.length() > 0
        _uiState.update { it.copy(hasModel = hasModel, mnnReady = hasModel) }
    }
    
    private fun loadCacheSize() {
        viewModelScope.launch {
            val size = withContext(Dispatchers.IO) {
                AssociationManager.getCacheSize()
            }
            _uiState.update { it.copy(cacheSize = size) }
        }
    }
    
    fun setStarterEnabled(enabled: Boolean) {
        SettingsPreferences.setHabitStarterEnabled(context, enabled)
        _uiState.update { it.copy(starterEnabled = enabled) }
    }

    fun clearHabits() {
        if (_uiState.value.clearingHabits) return
        _uiState.update { it.copy(clearingHabits = true) }
        val completion = PersonalHabitStore.get(context).clear()
        viewModelScope.launch {
            val success = completion.await()
            _uiState.update { it.copy(
                clearingHabits = false,
                toastMessage = tr(if (success) R.string.habit_cleared else R.string.habit_clear_failed),
            ) }
        }
    }

    fun setEnabled(enabled: Boolean) {
        SettingsPreferences.setSmartPredictionEnabled(context, enabled)
        initializationGeneration++
        _uiState.update { it.copy(isEnabled = enabled, isLoading = false) }
        
        if (enabled) {
            if (needsModelFiles()) {
                if (!_uiState.value.isInitialized && _uiState.value.hasModel) {
                    loadModel()
                    if (_uiState.value.isInitialized) {
                        ModelRuntime.keepWarm("predictive_text")
                    }
                }
            } else {
                val generation = initializationGeneration
                viewModelScope.launch { initializeBuiltin(generation) }
            }
        } else {
            if (_uiState.value.source == PredictionSourcePreferences.SOURCE_MNN) {
                ModelRuntime.releaseWarm("predictive_text")
            }
            releaseModel()
        }
    }

    private fun needsModelFiles(): Boolean =
        PredictionSourcePreferences.getSource(context) == PredictionSourcePreferences.SOURCE_MNN

    /**
     * 切换联想来源（内置词级库 / MNN 模型）。
     *
     * MNN 模型缺失时保留当前来源和开关。功能关闭时只保存选择。
     */
    fun selectSource(source: String) {
        val normalized = PredictionSourcePreferences.normalize(source)
        if (normalized == PredictionSourcePreferences.getSource(context)) return
        if (normalized == PredictionSourcePreferences.SOURCE_MNN) {
            checkModelState()
            if (!_uiState.value.hasModel) {
                _uiState.update { it.copy(toastMessage = tr(R.string.s_qingxianxiazaimoxingwenjian)) }
                return
            }
        }
        PredictionSourcePreferences.setSource(context, normalized)
        val generation = ++initializationGeneration
        _uiState.update { it.copy(source = normalized, isInitialized = false, isLoading = false) }
        if (!_uiState.value.isEnabled) return

        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                BuiltinWordPredictEngine.release()
                AssociationManager.release()
            }
            if (generation != initializationGeneration) return@launch
            ModelRuntime.releaseWarm("predictive_text")
            if (normalized == PredictionSourcePreferences.SOURCE_MNN) {
                loadModel()
            } else {
                initializeBuiltin(generation)
            }
        }
    }
    
    private suspend fun initializeBuiltin(generation: Long) {
        val ready = withContext(Dispatchers.IO) { BuiltinWordPredictEngine.isAvailable(context) }
        if (generation != initializationGeneration) return
        _uiState.update { it.copy(isInitialized = ready) }
        if (!ready) {
            _uiState.update { it.copy(toastMessage = tr(R.string.s_neizhilianxiangbukeyong)) }
        }
    }

    private fun loadModel() {
        if (!_uiState.value.isEnabled || !needsModelFiles()) return
        val generation = ++initializationGeneration
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            
            val success = withContext(Dispatchers.IO) {
                AssociationManager.initialize(context)
            }
            if (generation != initializationGeneration) return@launch
            
            _uiState.update { it.copy(
                isInitialized = success,
                isLoading = false
            )}
            
            if (!success) {
                _uiState.update { it.copy(toastMessage = tr(R.string.s_moxingjiazaishibai_qingjiancha_f290f)) }
            }
        }
    }
    
    private fun releaseModel() {
        val generation = ++initializationGeneration
        _uiState.update { it.copy(isInitialized = false, isLoading = false) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AssociationManager.release()
            }
            if (generation == initializationGeneration) {
                _uiState.update { it.copy(isInitialized = false) }
            }
        }
    }
    
    fun saveUserData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isSaving = true) }
            
            withContext(Dispatchers.IO) {
                AssociationManager.saveUserData()
            }
            
            _uiState.update { it.copy(isSaving = false) }
        }
    }
    
    /**
     * 选择要使用的预测模型。
     *
     * 切换后必须重新检测模型文件并尝试加载，否则 hasModel / isInitialized 仍是
     * 上一个模型的状态，界面会残留「请先下载模型」。
     */
    fun selectModel(modelId: String) {
        SettingsPreferences.setPredictionSelectedModel(context, modelId)
        checkModelState()
        loadCacheSize()
        // 新模型已就绪且开关打开时直接加载，省去用户再点一次
        if (_uiState.value.isEnabled && _uiState.value.hasModel) {
            loadModel()
        }
    }

    /** 外部（如导入模型 / 从其它页面返回）触发的状态刷新。 */
    fun refreshState() {
        checkModelState()
        loadCacheSize()
    }

    /** 首次进入时按需刷新一次缓存条数，避免与导出并发写盘。 */
    fun exportUserData(uri: android.net.Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isExportingUserData = true) }
            val result = UserDataExporter.exportTo(context, uri)
            _uiState.update { it.copy(isExportingUserData = false) }
            result.fold(
                onSuccess = { snapshot ->
                    _uiState.update {
                        it.copy(
                            cacheSize = snapshot.bigramCount + snapshot.trigramCount,
                            toastMessage = tr(
                                R.string.s_daochuxuexishujuchenggong,
                                snapshot.bigramCount + snapshot.trigramCount
                            )
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(toastMessage = error.message ?: tr(R.string.s_daochushibai, ""))
                    }
                }
            )
        }
    }

    /** 导出当前选中的预测模型目录（智能联想页入口）。 */
    fun exportModel(uri: android.net.Uri) {
        val modelId = SettingsPreferences.getPredictionSelectedModel(context)
        val model = ModelImportCatalog.merge(ModelManager.getAllModels()).find { it.id == modelId }
            ?: CustomPredictionModelStore.asModelInfos(context).find { it.id == modelId }
        if (model == null) {
            _uiState.update { it.copy(toastMessage = tr(R.string.s_moxingwenjianbuzai_wufadaochu)) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isExportingUserData = true) }
            val result = ModelExporter.exportTo(context, model, uri)
            _uiState.update { it.copy(isExportingUserData = false) }
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(toastMessage = tr(R.string.s_daochumoxingchenggong, ModelExporter.suggestFileName(model)))
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(toastMessage = error.message ?: tr(R.string.s_daochushibai, ""))
                    }
                }
            )
        }
    }

    fun refreshCacheSize() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AssociationManager.saveUserData()
            }
            val size = AssociationManager.getCacheSize()
            _uiState.update { it.copy(cacheSize = size) }
        }
    }
    
    fun downloadModelFiles() {
        viewModelScope.launch {
            _uiState.update { it.copy(
                isDownloading = true,
                downloadProgress = 0f,
                downloadStatus = tr(R.string.s_zhunbeixiazai)
            )}
            
            try {
                val baseUrl = _uiState.value.modelRepo.trimEnd('/')
                val modelId = SettingsPreferences.getPredictionSelectedModel(context)

                val modelDir = ModelStorage.getModelDir(context, modelId)
                modelDir.mkdirs()
                // 兼容旧版：下载前先把旧路径模型迁移到统一目录
                ModelStorage.migrateLegacyForModel(context, modelId)

                val filesToDownload = listOf(
                    "vocab.json" to File(modelDir, "vocab.json"),
                    ModelStorage.PREDICTION_MODEL_FILE to File(modelDir, ModelStorage.PREDICTION_MODEL_FILE)
                )
                
                val totalFiles = filesToDownload.size
                
                filesToDownload.forEachIndexed { index, (fileName, targetFile) ->
                    _uiState.update { it.copy(
                        downloadStatus = tr(R.string.s_xiazai_2, fileName, index + 1, totalFiles)
                    )}
                    
                    withContext(Dispatchers.IO) {
                        val downloadUrl = when {
                            baseUrl.contains("modelscope.cn") -> {
                                val cleanUrl = baseUrl.trimEnd('/')
                                "$cleanUrl/resolve/master/$fileName"
                            }
                            else -> "$baseUrl/$fileName"
                        }
                        
                        val conn = URL(downloadUrl).openConnection() as HttpURLConnection
                        conn.connectTimeout = 30000
                        conn.readTimeout = 120000
                        conn.inputStream.use { input ->
                            FileOutputStream(targetFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                    
                    _uiState.update { it.copy(
                        downloadProgress = (index + 1).toFloat() / totalFiles
                    )}
                }
                
                _uiState.update { it.copy(
                    downloadStatus = tr(R.string.s_xiazaiwancheng),
                    hasModel = true,
                    toastMessage = tr(R.string.s_moxingxiazaichenggong)
                )}
                
                if (_uiState.value.isInitialized) {
                    releaseModel()
                }
                
                if (_uiState.value.isEnabled) {
                    loadModel()
                }
            } catch (e: Exception) {
                _uiState.update { it.copy(
                    downloadStatus = tr(R.string.s_xiazaishibai, e.message),
                    toastMessage = tr(R.string.s_xiazaishibai, e.message)
                )}
            } finally {
                _uiState.update { it.copy(
                    isDownloading = false,
                    downloadProgress = 0f,
                    downloadStatus = ""
                )}
            }
        }
    }
    
    fun deleteModel() {
        val modelId = SettingsPreferences.getPredictionSelectedModel(context)
        val modelDir = ModelStorage.getModelDir(context, modelId)
        val vocabFile = modelDir.resolve("vocab.json")
        val modelFile = modelDir.resolve(ModelStorage.PREDICTION_MODEL_FILE)
        vocabFile.delete()
        modelFile.delete()
        
        viewModelScope.launch {
            if (_uiState.value.isInitialized) {
                withContext(Dispatchers.IO) {
                    AssociationManager.release()
                }
            }
            
            _uiState.update { it.copy(
                hasModel = false,
                mnnReady = false,
                isInitialized = false,
                toastMessage = tr(R.string.s_moxingyishanchu)
            )}
        }
    }
    
    fun showRepoDialog() {
        _uiState.update { it.copy(
            showRepoDialog = true,
            tempRepo = it.modelRepo
        )}
    }
    
    fun hideRepoDialog() {
        _uiState.update { it.copy(showRepoDialog = false) }
    }
    
    fun setTempRepo(repo: String) {
        _uiState.update { it.copy(tempRepo = repo) }
    }
    
    fun saveRepo() {
        SettingsPreferences.setPredictionModelRepo(context, _uiState.value.tempRepo)
        _uiState.update { it.copy(
            modelRepo = it.tempRepo,
            showRepoDialog = false
        )}
    }
    
    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }
    
    fun showToast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}