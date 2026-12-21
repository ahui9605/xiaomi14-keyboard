package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** 一键恢复内置部署：只启用真实存在的内置方案，第三方方案不再自动启用。 */
class BuiltinRestoreSchemasTest {

    @Test
    fun keepsOnlyExistingBuiltinSchemasInBuiltinOrder() {
        val available = setOf("t9_pinyin", "rime_ice", "my_third_party")
        assertEquals(
            listOf("rime_ice"),
            SchemaManager.builtinSchemasForRestore(available),
        )
    }

    @Test
    fun thirdPartyNeverEnabledByRestore() {
        assertEquals(
            emptyList<String>(),
            SchemaManager.builtinSchemasForRestore(setOf("my_third_party", "another")),
        )
    }

    @Test
    fun missingBuiltinFilesAreSkipped() {
        assertEquals(
            emptyList<String>(),
            SchemaManager.builtinSchemasForRestore(setOf("wubi86")),
        )
    }
}
