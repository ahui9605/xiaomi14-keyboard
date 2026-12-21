package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 手写方案的"当前方案"解析。
 *
 * 手写不进 rime 引擎（ImeSchemaController 的手写分支只切键盘页、不调 switchSchema），
 * 所以引擎里的 current_schema 永远是上一个真实方案。这里固化解析顺序：
 * 手写页在态且持久化方案也是手写时，手写优先，不能被引擎值覆盖。
 */
class HandwritingSchemaResolutionTest {

    /** 与 ImeSessionController.updateSchemaName 的判定同构（纯函数便于回归）。 */
    private fun resolve(
        engineSchemaId: String,
        isHandwritingMode: Boolean,
        persistedSchema: String,
        isHandwriting: (String) -> Boolean,
    ): String = when {
        isHandwritingMode && isHandwriting(persistedSchema) -> persistedSchema
        engineSchemaId.isNotEmpty() && !isHandwriting(engineSchemaId) -> engineSchemaId
        else -> persistedSchema
    }

    private val hw: (String) -> Boolean = { it == "handwriting" }

    @Test
    fun `手写页在态且持久化为手写时保持手写`() {
        // 引擎仍旧值 rime_ice，不能被它覆盖（这正是"手写打不开"的回归点）
        assertEquals("handwriting", resolve("rime_ice", true, "handwriting", hw))
    }

    @Test
    fun `引擎已切到真实方案时以引擎为准`() {
        assertEquals("rime_ice", resolve("rime_ice", false, "wubi86", hw))
    }

    @Test
    fun `部署 fallback 残留时以引擎为准`() {
        // 页面还是手写但持久化已不是手写：引擎切换成功，手写页只是残留
        assertEquals("rime_ice", resolve("rime_ice", true, "rime_ice", hw))
    }

    @Test
    fun `引擎未就绪时回退持久化方案`() {
        assertEquals("wubi86", resolve("", false, "wubi86", hw))
        assertEquals("handwriting", resolve("", true, "handwriting", hw))
    }
}