package com.kingzcheung.xime.settings

import android.content.Context
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.rime.RimeEngine

/**
 * 隐私输入同时控制 Rime、T9 显式调频和个人习惯。个人习惯总开关不影响 Rime 调频。
 *
 * 已有词库与模型文件不受影响，读库、删词条、导入导出都照常。
 * librime 的开关是进程内全局量，引擎重建（进程重启/切换方案后重建）后要重新落一次，
 * 见 [apply] 在各初始化点的调用。
 */
object PrivacyInput {

    private var editorPermitsLearning = false

    @Synchronized
    internal fun editorChanged(context: Context, info: EditorInfo?, secret: Boolean, restricted: Boolean) {
        editorPermitsLearning = permitsLearning(false, secret, restricted, info?.imeOptions, info?.inputType)
        apply(context)
    }

    internal fun permitsLearning(
        privacy: Boolean, secret: Boolean, restricted: Boolean, imeOptions: Int?, inputType: Int? = 0,
    ): Boolean =
        !privacy && !secret && !restricted && imeOptions != null &&
            imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0 &&
            inputType != null && inputType and android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0

    fun isEnabled(context: Context): Boolean = SettingsPreferences.isPrivacyInputEnabled(context)

    /** 切换开关：先落盘，再同步到 librime。 */
    fun setEnabled(context: Context, enabled: Boolean) {
        SettingsPreferences.setPrivacyInputEnabled(context, enabled)
        apply(context)
    }

    /** 把当前开关同步到 librime（引擎初始化/重建后调用）。 */
    @Synchronized
    fun apply(context: Context) {
        runCatching {
            RimeEngine.getInstance().setUserDictLearningEnabled(editorPermitsLearning && !isEnabled(context))
        }
    }
}
