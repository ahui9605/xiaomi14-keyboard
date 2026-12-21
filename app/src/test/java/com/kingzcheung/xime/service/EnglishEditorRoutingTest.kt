package com.kingzcheung.xime.service

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 英文纠错（BRO-467）按输入框分流：
 * - 普通文本框 → 新引擎（canSuggestEnglish）
 * - 「不要建议」普通框（搜索框等）→ 旧英文补全照旧（isLegacyEnglishOnly，CEO 12-17 04:23）
 * - 密码、网址、邮箱、终端 → 新旧都不给
 */
class EnglishEditorRoutingTest {

    private fun info(inputType: Int): EditorInfo = EditorInfo().apply { this.inputType = inputType }

    private val text = InputType.TYPE_CLASS_TEXT
    private val noSug = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS

    @Test
    fun `普通文本框走新引擎`() {
        assertTrue(EditorInfoClassifier.canSuggestEnglish(info(text)))
        assertFalse(EditorInfoClassifier.isLegacyEnglishOnly(info(text)))
    }

    @Test
    fun `不要建议的普通框和搜索框只走旧补全`() {
        for (t in listOf(text or noSug, text or noSug or InputType.TYPE_TEXT_VARIATION_FILTER)) {
            assertFalse(EditorInfoClassifier.canSuggestEnglish(info(t)))
            assertTrue(EditorInfoClassifier.isLegacyEnglishOnly(info(t)))
        }
    }

    @Test
    fun `网址邮箱框带不要建议也新旧都不给`() {
        for (v in listOf(
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        )) {
            assertFalse(EditorInfoClassifier.canSuggestEnglish(info(text or v)))
            assertFalse(EditorInfoClassifier.isLegacyEnglishOnly(info(text or v)))
            assertFalse(EditorInfoClassifier.canSuggestEnglish(info(text or v or noSug)))
            assertFalse(EditorInfoClassifier.isLegacyEnglishOnly(info(text or v or noSug)))
        }
    }

    @Test
    fun `密码框和终端新旧都不给`() {
        for (t in listOf(
            text or InputType.TYPE_TEXT_VARIATION_PASSWORD or noSug,
            text or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or noSug,
            text or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD or noSug,
            InputType.TYPE_NULL,
        )) {
            assertFalse(EditorInfoClassifier.canSuggestEnglish(info(t)))
            assertFalse(EditorInfoClassifier.isLegacyEnglishOnly(info(t)))
        }
        assertFalse(EditorInfoClassifier.isLegacyEnglishOnly(null))
    }

    @Test
    fun `数字框不算不要建议框`() {
        assertFalse(EditorInfoClassifier.isLegacyEnglishOnly(info(InputType.TYPE_CLASS_NUMBER or noSug)))
    }
}
