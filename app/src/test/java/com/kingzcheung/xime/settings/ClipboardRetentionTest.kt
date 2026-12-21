package com.kingzcheung.xime.settings

import com.kingzcheung.xime.clipboard.ClipboardManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import android.content.SharedPreferences
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ClipboardRetentionTest {

    @Test
    fun `升级一次清除旧条数和单图设置，之后手选不再重置`() {
        val prefs = mock<SharedPreferences>()
        val editor = Mockito.mock(SharedPreferences.Editor::class.java, Mockito.RETURNS_SELF)
        whenever(prefs.edit()).thenReturn(editor)
        val values = mutableMapOf<String, Any>("clipboard_max_items" to 1000, "clipboard_image_max_mb" to 5)
        whenever(prefs.getBoolean(any(), any())).thenAnswer { values[it.arguments[0]] ?: it.arguments[1] }
        whenever(prefs.getInt(any(), any())).thenAnswer { values[it.arguments[0]] ?: it.arguments[1] }
        whenever(editor.remove(any())).thenAnswer { values.remove(it.arguments[0]); editor }
        whenever(editor.putBoolean(any(), any())).thenAnswer { values[it.arguments[0] as String] = it.arguments[1]; editor }
        whenever(editor.putInt(any(), any())).thenAnswer { values[it.arguments[0] as String] = it.arguments[1]; editor }
        assertEquals(1000, prefs.getInt("clipboard_max_items", 0))
        assertEquals(0, SettingsPreferences.migrateClipboardLimits(prefs).getInt("clipboard_max_items", 0))
        assertEquals(50, prefs.getInt("clipboard_image_max_mb", 50))
        prefs.edit().putInt("clipboard_max_items", 500).putInt("clipboard_image_max_mb", 8).apply()
        assertEquals(500, SettingsPreferences.migrateClipboardLimits(prefs).getInt("clipboard_max_items", 0))
        assertEquals(8, prefs.getInt("clipboard_image_max_mb", 50))
        verify(editor).remove("clipboard_max_items")
        verify(editor).remove("clipboard_image_max_mb")
        verify(editor).putBoolean("clipboard_limits_migrated_v2", true)
    }

    @Test
    fun `不限和异常值都不裁剪且保留旧档`() {
        for (value in listOf(-1, 0, 49, 2001, Int.MAX_VALUE)) {
            assertEquals(0, SettingsPreferences.clipboardLimit(value))
        }
        for (value in listOf(50, 123, 500, 1000, 2000)) {
            assertEquals(value, SettingsPreferences.clipboardLimit(value))
        }
    }

    @Test
    fun `旧版天数迁移到分钟`() {
        assertEquals(0, SettingsPreferences.legacyRetentionDaysToMinutes(0))
        assertEquals(1440, SettingsPreferences.legacyRetentionDaysToMinutes(1))
        assertEquals(10080, SettingsPreferences.legacyRetentionDaysToMinutes(7))
        assertEquals(43200, SettingsPreferences.legacyRetentionDaysToMinutes(30))
        assertEquals(129600, SettingsPreferences.legacyRetentionDaysToMinutes(90))
        assertEquals(0, SettingsPreferences.legacyRetentionDaysToMinutes(2))
    }

    @Test
    fun `自动清理候选包含小时档并保持递增`() {
        val options = SettingsPreferences.CLIPBOARD_RETENTION_MINUTE_OPTIONS
        assertTrue(60 in options)
        assertTrue(180 in options)
        assertTrue(360 in options)
        assertTrue(720 in options)
        assertTrue(1440 in options)
        assertEquals(options.sorted(), options)
        assertEquals(options.first(), 0)
    }

    @Test
    fun `到点清理按最早过期条目计算等待时间`() {
        val now = 1_000_000L
        val oldest = now - 10 * 60_000L
        // 10 分钟前的条目、保留 30 分钟 → 20 分钟后到期
        assertEquals(20 * 60_000L, ClipboardManager.nextPurgeDelayMs(now, oldest, 30))
        // 已过线的条目返回负等待，由调用方立即清理（下限防抖在调用侧处理）
        assertEquals(-5 * 60_000L, ClipboardManager.nextPurgeDelayMs(now, oldest, 5))
        // 无普通条目或未启用保留策略 → 不排程
        assertNull(ClipboardManager.nextPurgeDelayMs(now, null, 30))
        assertNull(ClipboardManager.nextPurgeDelayMs(now, oldest, 0))
    }
}
