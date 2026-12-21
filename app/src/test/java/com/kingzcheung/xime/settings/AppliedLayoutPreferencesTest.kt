package com.kingzcheung.xime.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import java.io.File
import java.nio.file.Files

/** 已应用布局的展示名称与复位清理。 */
class AppliedLayoutPreferencesTest {

    private fun contextWith(prefs: SharedPreferences): Context = mock<Context>().also { context ->
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
    }

    @Test
    fun `保存布局时同时记录显示名称`() {
        val prefs = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()
        whenever(prefs.edit()).thenReturn(editor)
        whenever(editor.putString(any(), any())).thenReturn(editor)
        whenever(editor.remove(any())).thenReturn(editor)

        SettingsPreferences.setAppliedLayout(
            contextWith(prefs), "gboard", "1.0.0", listOf("xime.custom.yaml"), "Gboard 风格布局",
        )

        verify(editor).putString("applied_layout_id", "gboard")
        verify(editor).putString("applied_layout_version", "1.0.0")
        verify(editor).putString("applied_layout_name", "Gboard 风格布局")
        verify(editor).putString("applied_layout_files", "xime.custom.yaml")
        verify(editor).apply()
    }

    @Test
    fun `旧偏好没有名称时回退到布局 id`() {
        val prefs = mock<SharedPreferences>()
        whenever(prefs.getString("applied_layout_id", "")).thenReturn("gboard")
        whenever(prefs.getString("applied_layout_name", "")).thenReturn("")
        val context = contextWith(prefs)

        assertEquals("gboard", SettingsPreferences.getAppliedLayoutName(context).ifBlank {
            SettingsPreferences.getAppliedLayoutId(context)
        })
    }

    @Test
    fun `清除布局状态时移除全部字段`() {
        val prefs = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()
        whenever(prefs.edit()).thenReturn(editor)
        whenever(editor.remove(any())).thenReturn(editor)

        SettingsPreferences.clearAppliedLayout(contextWith(prefs))

        verify(editor).remove("applied_layout_id")
        verify(editor).remove("applied_layout_version")
        verify(editor).remove("applied_layout_name")
        verify(editor).remove("applied_layout_files")
        verify(editor).apply()
    }

    @Test
    fun `布局文件清理失败时返回失败且不删除配置`() {
        val filesDir = Files.createTempDirectory("applied-layout").toFile()
        val rimeDir = File(filesDir, "rime").apply { mkdirs() }
        File(rimeDir, "xime.custom.yaml").apply { mkdirs() }
            .resolve("occupied.txt").writeText("keep")
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(filesDir)

        val reset = runBlocking { XimeIndexSource.resetLayout(context, emptyList()) }

        assertFalse(reset)
        assertTrue(File(rimeDir, "xime.custom.yaml").isDirectory)
    }
}
