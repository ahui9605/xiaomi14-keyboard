package com.kingzcheung.xime.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class GlassBlurMode(val preferenceValue: String) {
    KEYBOARD_WINDOW(com.kingzcheung.xime.settings.SettingsPreferences.GLASS_BLUR_MODE_KEYBOARD),
    IME_WINDOW(com.kingzcheung.xime.settings.SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW);

    companion object {
        fun fromPreference(value: String): GlassBlurMode = entries.firstOrNull { it.preferenceValue == value }
            ?: KEYBOARD_WINDOW
    }
}

internal fun canUseMainWindowGlassBlur(
    apiLevel: Int,
    crossWindowBlurEnabled: Boolean,
    glassEnabled: Boolean,
    floating: Boolean,
    compact: Boolean,
    oneHanded: Boolean = false,
    split: Boolean = false,
    overlayActive: Boolean = false,
    windowConstrained: Boolean = false,
    fullWidth: Boolean = false,
): Boolean = apiLevel >= 31 && crossWindowBlurEnabled && glassEnabled &&
    !floating && !compact && !oneHanded && !split && !overlayActive && windowConstrained && fullWidth

internal fun mainWindowBlurRadius(
    apiLevel: Int,
    crossWindowBlurEnabled: Boolean,
    glassEnabled: Boolean,
    floating: Boolean,
    compact: Boolean,
    blurRadiusDp: Float,
    density: Float,
    oneHanded: Boolean = false,
    split: Boolean = false,
    overlayActive: Boolean = false,
    windowConstrained: Boolean = false,
    fullWidth: Boolean = false,
): Int {
    if (!canUseMainWindowGlassBlur(
            apiLevel, crossWindowBlurEnabled, glassEnabled, floating, compact,
            oneHanded, split, overlayActive, windowConstrained, fullWidth,
        )
    ) return 0
    val radius = blurRadiusDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 0f
    val scale = density.takeIf { it.isFinite() && it > 0f } ?: return 0
    return (radius * scale).toInt()
}

/** 玻璃效果开关（Compose 状态：读它的合成会自动重组）。 */
object GlassEffect {
    private var requested by mutableStateOf(false)
    var enabled: Boolean
        get() = requested && !MinimalPowerMode.enabled
        internal set(value) { requested = value }
}
