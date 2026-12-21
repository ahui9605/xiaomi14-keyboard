package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo

internal data class EnglishCapabilities(
    val suggest: Boolean = false,
    val legacyOnly: Boolean = false,
    val autocorrect: Boolean = false,
    val predictNext: Boolean = false,
    val capitalize: Boolean = false,
    val personalize: Boolean = false,
    val allowDoubleSpacePunctuation: Boolean = false,
)

internal object EnglishEditorPolicy {
    fun isPasswordOrTerminal(info: EditorInfo?) = info == null || EditorInfoClassifier.isSecretEditor(info) ||
        info.packageName in setOf("com.termux", "jackpal.androidterm", "com.termux.x11")

    fun classify(info: EditorInfo?, privacy: Boolean, internalEditor: Boolean = false): EnglishCapabilities {
        if (privacy || info == null || isPasswordOrTerminal(info) ||
            info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT
        ) return EnglishCapabilities()
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (variation in setOf(
                InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
            )
        ) return EnglishCapabilities()
        if (EditorInfoClassifier.isLegacyEnglishOnly(info) ||
            info.imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH ||
            variation == InputType.TYPE_TEXT_VARIATION_FILTER || internalEditor
        ) return EnglishCapabilities(suggest = true, legacyOnly = true)
        if (variation == InputType.TYPE_TEXT_VARIATION_PERSON_NAME ||
            info.fieldName?.lowercase() in setOf("username", "login", "account", "code")
        ) return EnglishCapabilities(suggest = true)
        val caps = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_CAP_WORDS or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        return EnglishCapabilities(
            true, false, true, true, info.inputType and caps != 0,
            info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0,
            allowDoubleSpacePunctuation = true,
        )
    }
}

internal val AUTO_TERMINALS = setOf(',', '.', '!', '?', ';', ':', ')', ']', '"', '”')
internal enum class EnglishBoundary { SPACE, TERMINAL, JOINER, OTHER }

internal fun englishBoundary(text: String): EnglishBoundary {
    val c = text.singleOrNull() ?: return EnglishBoundary.OTHER
    return when {
        c == ' ' -> EnglishBoundary.SPACE
        c in AUTO_TERMINALS -> EnglishBoundary.TERMINAL
        c in "/\\@_-'’#$%&+=\u0060~^*<>{}|" || c.isDigit() -> EnglishBoundary.JOINER
        else -> EnglishBoundary.OTHER
    }
}
