package com.kingzcheung.xime.ui.theme

import com.kingzcheung.xime.settings.SettingsPreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class GlassBlurModeTest {
    @Test
    fun defaultsUnknownModeToKeyboardWindow() {
        assertEquals(
            GlassBlurMode.KEYBOARD_WINDOW,
            GlassBlurMode.fromPreference(SettingsPreferences.GLASS_BLUR_MODE_KEYBOARD),
        )
        assertEquals(GlassBlurMode.KEYBOARD_WINDOW, GlassBlurMode.fromPreference("unknown"))
    }

    @Test
    fun resolvesImeWindowMode() {
        assertEquals(
            GlassBlurMode.IME_WINDOW,
            GlassBlurMode.fromPreference(SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW),
        )
    }

    @Test
    fun mainWindowBlurRequiresSupportedUnconstrainedKeyboardWindow() {
        assertEquals(0, mainWindowBlurRadius(30, true, true, false, false, 18f, 3f))
        assertEquals(0, mainWindowBlurRadius(31, false, true, false, false, 18f, 3f))
        assertEquals(0, mainWindowBlurRadius(31, true, false, false, false, 18f, 3f))
        assertEquals(0, mainWindowBlurRadius(31, true, true, true, false, 18f, 3f))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, true, 18f, 3f))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, false, 18f, 3f, oneHanded = true, windowConstrained = true))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, false, 18f, 3f, split = true, windowConstrained = true))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, false, 18f, 3f, overlayActive = true, windowConstrained = true))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, false, 18f, 3f, windowConstrained = false))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, false, 0f, 3f, windowConstrained = true, fullWidth = true))
        assertEquals(0, mainWindowBlurRadius(31, true, true, false, false, 18f, 3f, windowConstrained = true))
        assertEquals(54, mainWindowBlurRadius(31, true, true, false, false, 18f, 3f, windowConstrained = true, fullWidth = true))
    }
}
