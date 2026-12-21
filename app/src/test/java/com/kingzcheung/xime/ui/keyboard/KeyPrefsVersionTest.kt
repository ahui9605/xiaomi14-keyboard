package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 键面设置版本号（[KeyPrefsVersion]）观察哪些设置键。
 *
 * 锁定：各行、各键组合阶段直接读的设置改了要让版本号变（回到输入框立即生效）；
 * 打字时会写的其它设置（例如当前方案）不能让版本号变，否则又回到整块重组。
 */
class KeyPrefsVersionTest {

    @Test
    fun `键面直接读的设置都在观察范围里`() {
        listOf(
            SettingsPreferences.KEY_HIDE_KEY_LABELS,
            SettingsPreferences.KEY_LONG_PRESS_BUBBLE_DELAY_MS,
            SettingsPreferences.KEY_KEYBOARD_LETTER_ORDER,
            SettingsPreferences.KEY_GLASS_EFFECT,
            SettingsPreferences.KEY_GLASS_BLUR_MODE,
            "frosted_glass_key_opacity_dark",
            "frosted_glass_enabled",
        ).forEach { assertTrue(it, KeyPrefsVersion.isWatchedKey(it)) }
        // 整份设置被清空时 key 为 null，也要刷新
        assertTrue(KeyPrefsVersion.isWatchedKey(null))
    }

    @Test
    fun `无关设置不让版本号变`() {
        listOf("current_schema", "dark_mode", "symbol_hint_style", "keyboard_height_dp")
            .forEach { assertFalse(it, KeyPrefsVersion.isWatchedKey(it)) }
    }
}
