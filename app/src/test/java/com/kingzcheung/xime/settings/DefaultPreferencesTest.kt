package com.kingzcheung.xime.settings

import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.keyboard.ToolbarButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** 默认工具栏、智能纠错与纠错引擎的首次取值，以及既有显式偏好的兼容性。 */
class DefaultPreferencesTest {

    private class FakePrefs : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values

        override fun getString(key: String, defValue: String?): String? =
            (values[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? MutableSet<String>) ?: defValues

        override fun getInt(key: String, defValue: Int): Int = (values[key] as? Int) ?: defValue

        override fun getLong(key: String, defValue: Long): Long = (values[key] as? Long) ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = (values[key] as? Float) ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            (values[key] as? Boolean) ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { values[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply { this@FakePrefs.values[key] = values }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { values[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { values[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { values[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { values[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply { values.remove(key) }
            override fun clear(): SharedPreferences.Editor = apply { values.clear() }
            override fun commit(): Boolean = true
            override fun apply() {}
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private fun context(prefs: FakePrefs): Context {
        val context: Context = mock()
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
        return context
    }

    private val defaultToolbar = listOf("clipboard", "emoji", "select_all", "undo")

    @Test
    fun `默认工具栏顺序为剪贴板表情全选撤销`() {
        // Owner 12-17 定：四方块（左端固定）、剪贴板、表情、全选、撤销、收起 ⌄（右端固定）
        val prefs = FakePrefs()
        assertEquals(defaultToolbar, SettingsPreferences.getToolbarButtons(context(prefs)))
        assertEquals(
            listOf(
                ToolbarButton.CLIPBOARD,
                ToolbarButton.EMOJI,
                ToolbarButton.SELECT_ALL,
                ToolbarButton.UNDO,
            ),
            ToolbarButton.DEFAULT_VISIBLE,
        )
        // 全新安装只读不写列表：以后默认再变也能自动跟上
        assertFalse(prefs.contains("toolbar_buttons"))
    }

    @Test
    fun `旧版空工具栏偏好迁移为新的默认顺序`() {
        val prefs = FakePrefs().apply { values["toolbar_buttons"] = "" }
        val buttons = SettingsPreferences.getToolbarButtons(context(prefs))
        // 不再一次性补「设置」：新默认里没有设置
        assertEquals(defaultToolbar, buttons)
        assertTrue(prefs.getBoolean("toolbar_default_migrated", false))
    }

    @Test
    fun `已有自定义工具栏顺序保持不变`() {
        val prefs = FakePrefs().apply {
            values["toolbar_buttons"] = "settings,symbol,clipboard"
            values["toolbar_default_migrated"] = true
            values["toolbar_settings_migrated"] = true
        }
        assertEquals(
            listOf("settings", "symbol", "clipboard"),
            SettingsPreferences.getToolbarButtons(context(prefs)),
        )
        assertEquals("settings,symbol,clipboard", prefs.values["toolbar_buttons"])
    }

    /** 盖装前存下的列表 → 盖装后第一次读到的结果。 */
    private fun upgradedFrom(stored: String, vararg extra: Pair<String, Any>): Pair<List<String>, FakePrefs> {
        val prefs = FakePrefs().apply {
            values["toolbar_buttons"] = stored
            extra.forEach { (k, v) -> values[k] = v }
        }
        return SettingsPreferences.getToolbarButtons(context(prefs)) to prefs
    }

    @Test
    fun `盖装迁移_上游旧默认换成新默认`() {
        val (buttons, prefs) = upgradedFrom("one_handed,emoji,clipboard,edit")
        assertEquals(defaultToolbar, buttons)
        assertEquals(defaultToolbar.joinToString(","), prefs.values["toolbar_buttons"])
        assertTrue(prefs.getBoolean("toolbar_owner4_migrated", false))
    }

    @Test
    fun `盖装迁移_旧默认被补过设置的也换成新默认`() {
        // owner.2 及以前：存下旧默认后，「补设置」迁移会在最前面加上 settings
        val (buttons, prefs) = upgradedFrom(
            "settings,one_handed,emoji,clipboard,edit",
            "toolbar_settings_migrated" to true,
        )
        assertEquals(defaultToolbar, buttons)
        assertEquals(defaultToolbar.joinToString(","), prefs.values["toolbar_buttons"])
    }

    @Test
    fun `盖装迁移_外观第一批默认剪贴板设置换成新默认`() {
        val (buttons, prefs) = upgradedFrom("clipboard,settings", "toolbar_settings_migrated" to true)
        assertEquals(defaultToolbar, buttons)
        assertEquals(defaultToolbar.joinToString(","), prefs.values["toolbar_buttons"])
    }

    @Test
    fun `盖装迁移_用户改过的列表不动也不补设置`() {
        // 顺序不同、多一个少一个都算改过
        listOf(
            "clipboard,one_handed,emoji,edit",
            "one_handed,emoji,clipboard",
            "clipboard,settings,emoji",
            "emoji,clipboard",
        ).forEach { stored ->
            val (buttons, prefs) = upgradedFrom(stored)
            assertEquals(stored, buttons.joinToString(","))
            assertEquals(stored, prefs.values["toolbar_buttons"])
            assertTrue(prefs.getBoolean("toolbar_owner4_migrated", false))
        }
    }

    @Test
    fun `迁移只做一次_之后用户自己选回旧默认也保留`() {
        val ctx1 = context(FakePrefs())
        SettingsPreferences.getToolbarButtons(ctx1)
        SettingsPreferences.setToolbarButtons(ctx1, listOf("clipboard", "settings"))
        assertEquals(listOf("clipboard", "settings"), SettingsPreferences.getToolbarButtons(ctx1))

        // 没读过就直接存（定制页先存）也一样不被换掉
        val ctx2 = context(FakePrefs())
        SettingsPreferences.setToolbarButtons(ctx2, listOf("one_handed", "emoji", "clipboard", "edit"))
        assertEquals(
            listOf("one_handed", "emoji", "clipboard", "edit"),
            SettingsPreferences.getToolbarButtons(ctx2),
        )
    }

    @Test
    fun `用户主动清空工具栏不再被默认顺序填回`() {
        val prefs = FakePrefs().apply {
            values["toolbar_buttons"] = ""
            values["toolbar_default_migrated"] = true
        }
        assertTrue(SettingsPreferences.getToolbarButtons(context(prefs)).isEmpty())
    }

    @Test
    fun `智能纠错与 Gboard 仿版引擎默认启用`() {
        val context = context(FakePrefs())
        assertTrue(SettingsPreferences.isCorrectorEnabled(context))
        assertEquals(1, SettingsPreferences.getCorrectionEngine(context))
    }

    @Test
    fun `已保存的纠错关闭与原版引擎选择保持不变`() {
        val prefs = FakePrefs()
        val context = context(prefs)
        SettingsPreferences.setCorrectorEnabled(context, false)
        SettingsPreferences.setCorrectionEngine(context, 0)

        assertFalse(SettingsPreferences.isCorrectorEnabled(context))
        assertEquals(0, SettingsPreferences.getCorrectionEngine(context))
    }
}
