package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.util.FileLogger
import java.io.File

/**
 * 统一的模型存储目录管理。
 *
 * 所有模型统一存放到 `filesDir/models/<modelId>/`，按模型 id 区分。
 *
 * 旧版本曾把模型分散存放在 `filesDir/`（联想）、`filesDir/asr_models/<id>/`（ASR）。
 * 通过 [migrateLegacy] 在首次访问时把旧目录中的
 * 模型文件自动迁移到新目录，保证升级后已下载的模型仍可用。
 */
object ModelStorage {

    /** 联想词模型文件名（MNN 格式，由 ONNX fp32 权重转换而来）。 */
    const val PREDICTION_MODEL_FILE = "model.mnn"

    /** 手写识别模型文件名（MNN 格式）。 */
    const val HANDWRITING_MODEL_FILE = "ochwpro.mnn"

    /**
     * 迁移到 MNN 后不再使用的旧权重：[modelId] → (新权重文件名, 旧权重文件名)。
     *
     * 只有新权重就位才删旧文件，避免把用户唯一可用的模型删掉。
     */
    private val OBSOLETE_SPECS: Map<String, Pair<String, List<String>>> = mapOf(
        "predictive-text-small" to (PREDICTION_MODEL_FILE to listOf("model_int8_dynamic.onnx")),
        "predictive-text-base" to (PREDICTION_MODEL_FILE to listOf("model_int8_dynamic.onnx")),
        "ximegboard-prediction" to (PREDICTION_MODEL_FILE to listOf("model_int8_dynamic.onnx")),
        "ochwpro" to (HANDWRITING_MODEL_FILE to listOf("ochwpro.onnx")),
        "zipformer-zh-int8" to (
            "encoder.mnn" to listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx")
            ),
        "x-asr-480ms-zh-en-punct-int8" to (
            "encoder.mnn" to listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx")
            ),
    )

    /**
     * 纯逻辑：给定现存文件名与「新权重是否就位」，返回应删除的废弃文件。
     * 新权重不齐时一律不删。
     */
    internal fun obsoleteToDelete(
        modelId: String,
        present: Set<String>,
        newModelPresent: Boolean,
    ): List<String> {
        if (!newModelPresent) return emptyList()
        return OBSOLETE_SPECS[modelId]?.second.orEmpty().filter { it in present }
    }

    /** 新权重就位后清理废弃的旧权重文件，返回释放的字节数。 */
    fun removeObsoleteFiles(context: Context, modelId: String): Long {
        val spec = OBSOLETE_SPECS[modelId] ?: return 0L
        val dir = getModelDir(context, modelId)
        if (!File(dir, spec.first).exists()) return 0L
        val present = dir.listFiles()?.filter { it.isFile }?.map { it.name }?.toSet().orEmpty()
        var freed = 0L
        for (name in obsoleteToDelete(modelId, present, true)) {
            val f = File(dir, name)
            val size = f.length()
            if (f.delete()) {
                freed += size
                FileLogger.i(TAG, "Removed obsolete model file: $name (${size / 1048576}MB)")
            }
        }
        return freed
    }

    /** ONNX 权重扫描结果。 */
    data class OnnxCleanupResult(val modelIds: Set<String>, val freedBytes: Long) {
        val isEmpty: Boolean get() = modelIds.isEmpty()
    }

    /**
     * 版本升级到 MNN 后一次性清理用户目录里的 ONNX 权重。
     *
     * 与 [removeObsoleteFiles] 不同：这里**不管新权重是否就位**都清，
     * 因为 MNN 引擎已完全无法读取 *.onnx，留着只是占空间（ASR 三件套约 167MB）。
     * 清理后由调用方提示用户重新导入或下载 MNN 模型。
     */
    fun cleanupLegacyOnnxModels(context: Context): OnnxCleanupResult {
        val affected = linkedSetOf<String>()
        var freed = 0L
        val roots = listOf(getModelsRoot(context), context.filesDir)
        val files = mutableListOf<File>()
        for (root in roots) {
            if (!root.isDirectory) continue
            if (root == context.filesDir) {
                // filesDir 根目录只扫 ONNX 权重本身，避免递归进 rime/ 等大目录
                root.listFiles { f -> f.isFile && f.name.endsWith(".onnx", true) }?.let { files += it }
            } else {
                root.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
                    dir.listFiles { f -> f.isFile && f.name.endsWith(".onnx", true) }?.let { files += it }
                }
            }
        }
        for (f in files) {
            val size = f.length()
            val modelId = f.parentFile?.name.orEmpty()
            if (f.delete()) {
                freed += size
                if (modelId.isNotEmpty()) affected += modelId
                FileLogger.i(TAG, "Removed legacy ONNX model: ${f.absolutePath} (${size / 1048576}MB)")
            }
        }
        return OnnxCleanupResult(affected, freed)
    }

    private const val TAG = "ModelStorage"

    /** 统一根目录：filesDir/models/ */
    fun getModelsRoot(context: Context): File = File(context.filesDir, "models")

    /** 某模型的目录：filesDir/models/<modelId>/ */
    fun getModelDir(context: Context, modelId: String): File {
        return File(getModelsRoot(context), modelId)
    }

    /**
     * 已知模型的旧路径迁移表。key 为模型 id，value 为旧目录下的文件名。
     * 旧目录由 [legacyDirFor] 根据模型 id 推导。
     */
    private fun legacyDirFor(context: Context, modelId: String): File? {
        return when (modelId) {
            "predictive-text-small" -> context.filesDir
            // 本分支自训联想模型的历史 id：以前以 small 的身份落在 filesDir 根目录。
            // 槽位已不预置，但老用户装过的模型仍要被搬进 files/models/<id>/ 才能继续用。
            "ximegboard-prediction" -> context.filesDir
            // base 联想模型是新增版本，无旧路径，无需迁移
            "predictive-text-base" -> null
            // 手写模型：旧版在 filesDir 根目录
            "ochwpro" -> context.filesDir
            else -> {
                // ASR 类：旧目录为 filesDir/asr_models/<id>/
                val asrDir = File(context.filesDir, "asr_models/$modelId")
                if (asrDir.exists() && asrDir.isDirectory) asrDir else null
            }
        }
    }

    /**
     * 按已知旧路径迁移模型到统一目录。
     * 调用方需在加载/检测模型前调用，确保已下载的旧版模型可用。
     * 联想模型（predictive-text-small）旧路径在 filesDir 根目录，仅迁移其两个模型文件，
     * 避免误移 rime 等其他数据。
     */
    fun migrateLegacyForModel(context: Context, modelId: String): Boolean {
        // 旧版联想 small 与手写模型直接放在 filesDir 根目录，仅迁移其专属文件，避免误移其他数据
        if (modelId == "predictive-text-small" || modelId == "ximegboard-prediction") {
            return migrateLegacy(
                context, modelId,
                listOf(context.filesDir),
                listOf("vocab.json", PREDICTION_MODEL_FILE)
            )
        }
        if (modelId == "ochwpro") {
            return migrateLegacy(
                context, modelId,
                listOf(context.filesDir),
                listOf(HANDWRITING_MODEL_FILE, "char_index.json")
            )
        }
        val legacyDir = legacyDirFor(context, modelId) ?: return false
        val targetDir = getModelDir(context, modelId)
        if (targetDir.listFiles()?.isNotEmpty() == true) return true
        legacyDir.listFiles()?.filter { it.isFile && it.length() > 0 }?.forEach { f ->
            val target = File(targetDir, f.name)
            if (!target.exists()) {
                try {
                    if (f.renameTo(target)) {
                        FileLogger.i(TAG, "Migrated ${f.name} to ${target.absolutePath}")
                    } else {
                        f.copyTo(target, overwrite = true); f.delete()
                    }
                } catch (e: Exception) {
                    FileLogger.e(TAG, "Failed to migrate ${f.name}: ${e.message}")
                }
            }
        }
        return true
    }

    /**
     * 迁移旧路径中的模型文件到统一目录。
     *
     * @param legacyDirs 可能存放旧模型的目录（按优先级，最先找到文件的优先）
     * @param fileNames  需要迁移的文件名（只迁移这些文件，避免误移其他数据）
     * @return true 表示找到了旧模型并迁移成功（或新目录已有模型无需迁移）
     */
    fun migrateLegacy(context: Context, modelId: String, legacyDirs: List<File>, fileNames: List<String>): Boolean {
        val targetDir = getModelDir(context, modelId)

        // 新目录已有模型文件，无需迁移
        if (targetDir.listFiles()?.isNotEmpty() == true) {
            return true
        }

        // 在旧目录中查找指定文件
        val legacyFiles = mutableListOf<Pair<File, File>>() // (source, targetName)
        for (legacyDir in legacyDirs) {
            if (!legacyDir.exists() || !legacyDir.isDirectory) continue
            for (name in fileNames) {
                val f = File(legacyDir, name)
                if (f.exists() && f.isFile && f.length() > 0) {
                    legacyFiles.add(Pair(f, File(targetDir, f.name)))
                }
            }
        }

        if (legacyFiles.isEmpty()) return false

        // 迁移到新目录
        targetDir.mkdirs()
        for ((source, target) in legacyFiles) {
            try {
                if (source.renameTo(target)) {
                    FileLogger.i(TAG, "Migrated ${source.name} to ${target.absolutePath}")
                } else {
                    source.copyTo(target, overwrite = true)
                    source.delete()
                    FileLogger.i(TAG, "Copied ${source.name} to ${target.absolutePath}")
                }
            } catch (e: Exception) {
                FileLogger.e(TAG, "Failed to migrate ${source.name}: ${e.message}")
            }
        }
        return true
    }
}
