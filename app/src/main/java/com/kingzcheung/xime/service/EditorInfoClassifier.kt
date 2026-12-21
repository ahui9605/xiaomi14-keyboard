package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * EditorInfo（inputType）纯函数分类器：判定当前输入框的能力约束，
 * 供键盘行为适配使用（受限框禁英文联想、数字框自动数字键盘）。
 *
 * 线程契约：无状态纯函数，任意线程可调。
 */
internal object EditorInfoClassifier {

    /**
     * 受限输入框：补全/联想类功能应禁用。
     * - TYPE_NULL：终端等宿主要求原始按键语义（如 Termux）
     * - 密码类变体：联想会泄漏前缀，候选"回删替换"会破坏输入
     * - NO_SUGGESTIONS：宿主显式声明不要建议
     */
    fun isRestrictedEditor(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return true
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT) {
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) {
                return true
            }
            val flags = inputType and InputType.TYPE_MASK_FLAGS
            if (flags and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0) {
                return true
            }
        }
        if (cls == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return true
        }
        return false
    }

    /**
     * 秘密输入框：TYPE_NULL（终端等宿主要求原始按键语义，回删替换会破坏输入）
     * 与密码类变体（联想会泄漏输入前缀）。英文联想/回删替换在此类框必须完全禁用。
     * 注意 NO_SUGGESTIONS 不在此列：该 flag 只表示宿主不要系统内联补全，
     * 候选栏英文联想仍应提供（否则搜索框等场景无英文联想，且与退格路径行为不一致）。
     */
    fun isSecretEditor(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return true
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT) {
            if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            ) {
                return true
            }
        }
        if (cls == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return true
        }
        return false
    }

    /**
     * 英文纠错（BRO-467，方案 §3.2(1)）能不能查词、给建议：只有普通文本框可以。
     * 拦掉：未知框 / TYPE_NULL、非文本类（数字、电话、日期）、密码类、禁止建议标志、
     * 网址和邮箱地址变体（变体按 TYPE_MASK_VARIATION 精确比较，不按位猜）。
     * 邮件主题（EMAIL_SUBJECT）算普通框。
     * 不许时：「不要建议」框（见 [isLegacyEnglishOnly]）照旧给旧英文补全、不走新引擎；其余新旧都不给。
     */
    fun canSuggestEnglish(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return false
        if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        if (isRestrictedEditor(info) || isSecretEditor(info)) return false
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> false
            else -> true
        }
    }

    /**
     * CEO 12-17 04:23 裁定：带 NO_SUGGESTIONS 的普通文本框（搜索框等）保持原样——旧英文补全照旧给，
     * 新引擎不查、不自动改。密码、网址、邮箱框不算（那些新旧都不给）。
     */
    fun isLegacyEnglishOnly(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return false
        if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        if (inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS == 0) return false
        if (isSecretEditor(info)) return false
        return when (inputType and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> false
            else -> true
        }
    }

    /**
     * 数字类输入框（数字/电话/日期时间，含数字密码框）：适合自动弹出数字键盘。
     *
     * 数字密码框（支付密码/验证码等，TYPE_CLASS_NUMBER + TYPE_NUMBER_VARIATION_PASSWORD）
     * 也纳入：此类宿主常在每次输入后重新发起 onStartInput（restarting=false），
     * 若排除密码框，用户手动进入的数字面板会被 onStartInput 的键盘重置切回主键盘
     * （表现为“每输入一个数字都跳回主键盘”）。纳入后密码框与普通数字框一致：
     * 自动进入数字面板，且每次会话重置仍保持数字面板。
     */
    fun isNumberEditor(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return false
        val cls = inputType and InputType.TYPE_MASK_CLASS
        return cls == InputType.TYPE_CLASS_NUMBER ||
            cls == InputType.TYPE_CLASS_PHONE ||
            cls == InputType.TYPE_CLASS_DATETIME
    }

    /**
     * 密码类输入框：会话开始时强制英文模式（AsciiModeController.applyStartDecision 的
     * 临时决策，不持久化）。仅密码变体；TYPE_NULL（终端）不在其列——终端场景
     * 用户仍可能需要中文输入。
     */
    fun isPasswordEditor(info: EditorInfo?): Boolean {
        if (info == null) return false
        val inputType = info.inputType
        if (inputType == InputType.TYPE_NULL) return false
        val cls = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        }
        if (cls == InputType.TYPE_CLASS_NUMBER) {
            return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        return false
    }

    /**
     * 输入框身份：有些 App（聊天发完消息等）会对同一个输入框用 restarting=false 重新发起
     * onStartInput，靠它认出「还是刚才那个框」，中英状态不回落英文。
     * inputType 只取类别 + 变体，忽略自动大写等 flag 的变化。
     */
    data class EditorIdentity(
        val packageName: String?,
        val fieldId: Int,
        val fieldName: String?,
        val inputClassAndVariation: Int,
        val hintText: String?,
    )

    fun identityOf(info: EditorInfo?): EditorIdentity? {
        if (info == null) return null
        return EditorIdentity(
            packageName = info.packageName,
            fieldId = info.fieldId,
            fieldName = info.fieldName,
            inputClassAndVariation = info.inputType and
                (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION),
            hintText = info.hintText?.toString(),
        )
    }
}
