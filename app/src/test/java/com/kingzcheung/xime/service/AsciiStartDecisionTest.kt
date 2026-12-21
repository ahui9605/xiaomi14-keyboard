package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.service.AsciiModeController.Companion.isSameEditorContinuation
import com.kingzcheung.xime.service.AsciiModeController.Companion.startAscii
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 开始输入时的中英决策（纯逻辑）：
 * - 新会话（新输入框 / 收起后再弹 / 进程重启）→ 按 App 记录（remembered，没有或过期时它给英文）
 * - restarting、同一输入框被宿主重新发起（键盘没收起）→ 保持当前，不查记录
 * - 密码框 → 英文（优先于续接），不查记录
 */
class AsciiStartDecisionTest {

    private val text = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL

    private fun editor(
        pkg: String = "com.android.messaging",
        fieldId: Int = 42,
        inputType: Int = text,
        hint: String? = null,
    ): EditorInfo = EditorInfo().apply {
        packageName = pkg
        this.fieldId = fieldId
        this.inputType = inputType
        hintText = hint
    }

    private fun id(info: EditorInfo) = EditorInfoClassifier.identityOf(info)

    // ── startAscii ──

    private val failIfAsked: () -> Boolean = { throw AssertionError("续接 / 密码框不该查 App 记录") }

    @Test
    fun `new session follows app memory, not last session`() {
        // App 记的是中文：上一个会话是英文也用中文
        assertFalse(startAscii(restarting = false, isPassword = false, sameEditor = false, currentAscii = true, leftPassword = false) { false })
        // 没记录 / 过期（记录层给英文）：上一个会话是中文也回英文
        assertTrue(startAscii(restarting = false, isPassword = false, sameEditor = false, currentAscii = false, leftPassword = false) { true })
    }

    @Test
    fun `restarting keeps current mode`() {
        assertFalse(startAscii(restarting = true, isPassword = false, sameEditor = false, currentAscii = false, leftPassword = false, remembered = failIfAsked))
        assertTrue(startAscii(restarting = true, isPassword = false, sameEditor = false, currentAscii = true, leftPassword = false, remembered = failIfAsked))
    }

    @Test
    fun `same editor restarted without restarting flag keeps chinese`() {
        // 聊天 App 发完消息用 restarting=false 重新发起：仍是中文
        assertFalse(startAscii(restarting = false, isPassword = false, sameEditor = true, currentAscii = false, leftPassword = false, remembered = failIfAsked))
    }

    @Test
    fun `password editor is english and never reads memory`() {
        assertTrue(startAscii(restarting = false, isPassword = true, sameEditor = false, currentAscii = false, leftPassword = false, remembered = failIfAsked))
        assertTrue(startAscii(restarting = false, isPassword = true, sameEditor = true, currentAscii = false, leftPassword = false, remembered = failIfAsked))
        // 密码框优先于 restarting（GPT 并发审查第 14 条）
        assertTrue(startAscii(restarting = true, isPassword = true, sameEditor = false, currentAscii = false, leftPassword = false, remembered = failIfAsked))
    }

    @Test
    fun `leaving a password field goes back to app memory even when restarting`() {
        // WebView 里从密码框点回普通框是 restarting=true：密码框强制的英文不能带出来
        assertFalse(startAscii(restarting = true, isPassword = false, sameEditor = false, currentAscii = true, leftPassword = true) { false })
        assertFalse(startAscii(restarting = false, isPassword = false, sameEditor = true, currentAscii = true, leftPassword = true) { false })
        // 没记录的 App 照旧英文
        assertTrue(startAscii(restarting = true, isPassword = false, sameEditor = false, currentAscii = false, leftPassword = true) { true })
    }

    // ── isSameEditorContinuation ──

    @Test
    fun `same editor while keyboard shown is continuation`() {
        assertTrue(isSameEditorContinuation(false, id(editor()), id(editor())))
    }

    @Test
    fun `input type flag change is still same editor`() {
        val before = editor(inputType = text or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val after = editor(inputType = text or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        assertTrue(isSameEditorContinuation(false, id(before), id(after)))
    }

    @Test
    fun `keyboard hidden in between is new session`() {
        assertFalse(isSameEditorContinuation(true, id(editor()), id(editor())))
    }

    @Test
    fun `other field or other app is new session`() {
        assertFalse(isSameEditorContinuation(false, id(editor(fieldId = 42)), id(editor(fieldId = 43))))
        assertFalse(isSameEditorContinuation(false, id(editor()), id(editor(pkg = "test.imgpaste"))))
        assertFalse(isSameEditorContinuation(false, id(editor(hint = "搜索")), id(editor(hint = "消息"))))
        val password = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        assertFalse(isSameEditorContinuation(false, id(editor()), id(editor(inputType = password))))
    }

    @Test
    fun `no previous editor (process restarted) is new session`() {
        assertFalse(isSameEditorContinuation(false, null, id(editor())))
        assertNull(EditorInfoClassifier.identityOf(null))
    }

    @Test
    fun `identity ignores input type flags`() {
        val a = id(editor(inputType = text or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT))
        assertEquals(text, a?.inputClassAndVariation)
    }
}
