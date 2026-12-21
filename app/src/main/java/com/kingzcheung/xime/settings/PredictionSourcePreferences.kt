package com.kingzcheung.xime.settings

import android.content.Context

/**
 * 联想引擎来源偏好（与 [SettingsPreferences] 分离，避免多人同时改同一个大文件）。
 *
 * - [SOURCE_MNN]：原行为，走 MNN 端侧模型（需下载模型文件）；
 * - [SOURCE_BUILTIN]：随包词级联想库（tools/prediction/build_word_predict_db.py 生成），
 *   开箱即用、离线、无模型文件依赖。
 *
 * 默认 [SOURCE_BUILTIN]：P0 要求「开箱默认开启/选择内置引擎」，且内置库无需下载。
 * 内置库不可用（资产缺失或 native 打不开）时由调用方回退到 MNN，不改变用户选择。
 */
object PredictionSourcePreferences {
    private const val PREFS = "prediction_source_prefs"
    private const val KEY_SOURCE = "prediction_engine_source"

    const val SOURCE_BUILTIN = "builtin"
    const val SOURCE_MNN = "mnn"

    fun getSource(context: Context): String {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SOURCE, SOURCE_BUILTIN)
        return normalize(raw)
    }

    fun setSource(context: Context, source: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SOURCE, normalize(source)).apply()
    }

    fun normalize(source: String?): String =
        if (source == SOURCE_MNN) SOURCE_MNN else SOURCE_BUILTIN

    fun isBuiltin(context: Context): Boolean = getSource(context) == SOURCE_BUILTIN
}
