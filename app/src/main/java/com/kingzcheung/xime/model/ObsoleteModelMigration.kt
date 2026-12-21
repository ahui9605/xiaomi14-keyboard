package com.kingzcheung.xime.model

import android.content.Context
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.FileLogger

/**
 * ONNX → MNN 切换后的旧模型清理。
 *
 * MNN 引擎读不了 `*.onnx`，升级后这些文件既不能用又占空间（ASR 三件套近 167MB）。
 * 每次版本变化检查一次：真清掉文件时记下受影响的模型 id，由 UI 提示用户重新导入或下载。
 * 用"是否有文件被删"而不是"版本号变了"作为是否需要提示的依据，避免升级后反复弹窗。
 */
object ObsoleteModelMigration {

    private const val TAG = "ObsoleteModelMigration"

    /** 清理结果。[changed] 为 true 时调用方才应提示用户。 */
    data class Result(val changed: Boolean, val freedBytes: Long, val modelIds: Set<String>)

    /**
     * 执行一次清理。
     *
     * @param force 忽略"已清理过"标记强制再扫一遍（设置页的手动入口用）。
     */
    fun runIfNeeded(context: Context, force: Boolean = false): Result {
        val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionCode }
            .getOrNull() ?: 0
        val lastVersion = SettingsPreferences.getCheckpointVersion(context)
        if (!force && lastVersion == version) {
            return Result(false, 0L, emptySet())
        }
        SettingsPreferences.setCheckpointVersion(context, version)

        val cleanup = runCatching { ModelStorage.cleanupLegacyOnnxModels(context) }
            .onFailure { FileLogger.w(TAG, "ONNX cleanup failed: " + it.message) }
            .getOrElse { return Result(false, 0L, emptySet()) }

        if (cleanup.isEmpty) {
            FileLogger.i(TAG, "No legacy ONNX model found")
            return Result(false, 0L, emptySet())
        }
        // 只有真删了东西才提示，避免每次启动都弹窗
        SettingsPreferences.setNeedsMnnModelNotice(context, true)
        FileLogger.w(
            TAG,
            "Removed legacy ONNX models of " + cleanup.modelIds.joinToString() +
                ", freed " + cleanup.freedBytes / 1048576 + "MB",
        )
        return Result(true, cleanup.freedBytes, cleanup.modelIds)
    }
}
