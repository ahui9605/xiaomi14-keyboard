package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the pure [SchemaManager.replaceSchemaListBlock] used by F1
 * (writing the enabled schema list directly into default.yaml so librime
 * actually compiles the enabled schemes).
 */
class SchemaListBlockTest {

    private val defaultYaml = """
        # Rime default settings
        # encoding: utf-8

        config_version: "0.36"

        schema_list:
          - schema: wubi86
          - schema: wubi86_pinyin
          - schema: pinyin_simp

        switcher:
          caption: "〔方案选单〕"
    """.trimIndent()

    /** Pull the schema ids out of the schema_list block of a yaml string. */
    private fun extractSchemaList(yaml: String): List<String> {
        val out = mutableListOf<String>()
        var inBlock = false
        for (line in yaml.lines()) {
            if (line.trim() == "schema_list:") { inBlock = true; continue }
            if (inBlock) {
                val t = line.trim()
                if (t.startsWith("- schema:")) {
                    out.add(t.removePrefix("- schema:").trim())
                } else if (t.isNotEmpty()) {
                    break
                }
            }
        }
        return out
    }

    @Test
    fun `replaces existing block with a single enabled schema`() {        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, listOf("quick5"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
        assertFalse("old schemas must be gone", result.contains("wubi86"))
    }

    @Test
    fun `replaces existing block with multiple enabled schemas in order`() {
        val result = SchemaManager.replaceSchemaListBlock(
            defaultYaml, listOf("cangjie5", "quick5", "pinyin_simp")
        )
        assertEquals(listOf("cangjie5", "quick5", "pinyin_simp"), extractSchemaList(result))
    }

    @Test
    fun `preserves content before and after the block`() {
        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, listOf("quick5"))
        assertTrue("config_version kept", result.contains("""config_version: "0.36""""))
        assertTrue("switcher block kept", result.contains("switcher:"))
        assertTrue("nested switcher content kept", result.contains("〔方案选单〕"))
        assertTrue("leading comment kept", result.contains("# Rime default settings"))
    }

    @Test
    fun `keeps the two-space indentation style of list items`() {
        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, listOf("quick5"))
        assertTrue(result.contains("\n  - schema: quick5"))
    }

    @Test
    fun `handles a schema_list block at end of file`() {
        val atEof = "config_version: \"0.36\"\n\nschema_list:\n  - schema: wubi86\n"
        val result = SchemaManager.replaceSchemaListBlock(atEof, listOf("quick5"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
        assertTrue(result.contains("config_version"))
    }

    @Test
    fun `empty enabled list leaves text unchanged`() {
        val result = SchemaManager.replaceSchemaListBlock(defaultYaml, emptyList())
        assertEquals(defaultYaml, result)
    }

    @Test
    fun `preserves CRLF line endings`() {
        val crlf = "config_version: \"0.36\"\r\n\r\nschema_list:\r\n  - schema: wubi86\r\n\r\nswitcher:\r\n"
        val result = SchemaManager.replaceSchemaListBlock(crlf, listOf("quick5"))
        assertTrue("CRLF must be preserved", result.contains("\r\n"))
        // 去掉所有 CRLF 后不应残留任何裸 LF（即没有被规范化成 LF 的行）
        assertFalse("no lone LF introduced", result.replace("\r\n", "").contains("\n"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
    }

    @Test
    fun `inserts a block when none exists`() {
        val noBlock = "config_version: \"0.36\"\n\nswitcher:\n  caption: x\n"
        val result = SchemaManager.replaceSchemaListBlock(noBlock, listOf("quick5"))
        assertEquals(listOf("quick5"), extractSchemaList(result))
        assertTrue(result.contains("switcher:"))
    }

    // ---- mergeBuiltinSchemas：老版本升级用户的内置方案补齐 ----
    // 断言写成「结构性质」而不是写死列表：内置方案以后还会加，写死一次就要跟着改一次。

    @Test
    fun `老列表缺新内置方案时补到尾部`() {
        val enabled = listOf("wubi86", "wubi86_pinyin", "pinyin_simp")
        val merged = SchemaManager.mergeBuiltinSchemas(enabled)
        assertEquals("用户原有顺序保持在前", enabled, merged.take(enabled.size))
        assertEquals(
            "补上的正好是缺失的内置方案，按内置顺序",
            SchemaManager.BUILTIN_SCHEMAS.filter { it !in enabled },
            merged.drop(enabled.size),
        )
        assertTrue("内置方案都在", merged.containsAll(SchemaManager.BUILTIN_SCHEMAS))
        assertEquals("不重复", merged.size, merged.toSet().size)
    }

    @Test
    fun `内置方案齐全时原样返回`() {
        val reversed = SchemaManager.BUILTIN_SCHEMAS.reversed()
        assertEquals("用户自己的顺序不被改写", reversed, SchemaManager.mergeBuiltinSchemas(reversed))
    }

    @Test
    fun `用户顺序与第三方方案保持不变`() {
        val enabled = listOf("my_custom_schema", "pinyin_simp", "wubi86")
        val merged = SchemaManager.mergeBuiltinSchemas(enabled)
        assertEquals("第三方方案与用户顺序原样保留", enabled, merged.take(enabled.size))
        assertEquals(
            "缺失的内置方案按内置顺序补在尾部",
            SchemaManager.BUILTIN_SCHEMAS.filter { it !in enabled },
            merged.drop(enabled.size),
        )
    }

    @Test
    fun `空列表补齐全量内置方案`() {
        assertEquals(
            SchemaManager.BUILTIN_SCHEMAS,
            SchemaManager.mergeBuiltinSchemas(emptyList()),
        )
    }

    // ---- BRO-465：全新安装默认只启用雾凇，第二次读也不能被「内置方案补齐」补回来 ----

    /** 模拟 custom.yaml + 偏好里的补齐版本号 / 部署过的版本号，读写都落在内存里。 */
    private class FakeState(
        var custom: List<String>?,
        var merged: Int = 0,
        var deployed: Int = 0,
        val available: Set<String> = setOf("rime_ice", "wubi86", "wubi86_trad", "t9_pinyin"),
    ) : SchemaManager.EnabledSchemaState {
        var writes = 0
        override fun customSchemaList() = custom
        override fun writeSchemaList(ids: List<String>) { custom = ids; writes++ }
        override fun mergedVersion() = merged
        override fun markMerged(version: Int) { merged = version }
        override fun deployedVersionCode() = deployed
        override fun hasDisabledBuiltinPackages() = false
        override fun isAvailable(schemaId: String) = schemaId in available
    }

    private val shippedDefaultCustom: List<String> by lazy {
        // 单测工作目录是 app/；覆盖层这份会在打包时盖掉子模块里的同名文件
        val f = java.io.File("src/main/assets-upstream/rime/default.custom.yaml")
        SchemaManager.parseSchemaList(f.readText())
    }

    @Test
    fun `包里带的 default custom yaml 只启用雾凇`() {
        assertEquals(listOf("rime_ice"), shippedDefaultCustom)
        assertEquals(SchemaManager.DEFAULT_ENABLED_SCHEMAS, shippedDefaultCustom)
    }

    @Test
    fun `用户目录缺文件时补回去的根目录模板也只启用雾凇`() {
        // parseSchemaList 不去行尾注释：模板里 `- schema:` 行末不能带注释，否则方案名会被读成「rime_ice # …」
        val f = java.io.File("src/main/assets/default.custom.yaml")
        assertEquals(listOf("rime_ice"), SchemaManager.parseSchemaList(f.readText()))
    }

    @Test
    fun `全新安装带 custom yaml 连读两次都只有雾凇`() {
        val state = FakeState(custom = shippedDefaultCustom)
        assertEquals(listOf("rime_ice"), SchemaManager.resolveEnabledSchemas(state))
        assertEquals("第一次读就把补齐版本号记成当前值", SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION, state.merged)
        // 模拟部署成功后再读（杀进程重开也是这一步）
        state.deployed = 2026121501
        assertEquals(listOf("rime_ice"), SchemaManager.resolveEnabledSchemas(state))
        assertEquals(listOf("rime_ice"), state.custom)
        assertEquals("没有改写过方案列表", 0, state.writes)
    }

    @Test
    fun `全新安装没有 custom yaml 连读两次都只有雾凇`() {
        val state = FakeState(custom = null)
        assertEquals(listOf("rime_ice"), SchemaManager.resolveEnabledSchemas(state))
        assertEquals(listOf("rime_ice"), state.custom)
        assertEquals(SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION, state.merged)
        state.deployed = 2026121501
        assertEquals(listOf("rime_ice"), SchemaManager.resolveEnabledSchemas(state))
    }

    @Test
    fun `已补齐过的老用户启用列表不变`() {
        val mine = listOf("wubi86", "rime_ice")
        val state = FakeState(custom = mine, merged = SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION, deployed = 20261215)
        assertEquals(mine, SchemaManager.resolveEnabledSchemas(state))
        assertEquals(0, state.writes)
    }

    @Test
    fun `升级补齐不再写回五笔和九键`() {
        for (old in listOf(1, SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION - 1)) {
            val state = FakeState(custom = listOf("rime_ice"), merged = old, deployed = 20261215)
            val result = SchemaManager.resolveEnabledSchemas(state)!!
            assertEquals(listOf("rime_ice"), result)
            assertEquals(0, state.writes)
            assertEquals(SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION, state.merged)
        }
    }

    @Test
    fun `版本号是 0 但部署过的老用户只补齐雾凇`() {
        val state = FakeState(custom = listOf("my_schema"), deployed = 20261215, available = setOf("my_schema", "rime_ice"))
        assertEquals(listOf("my_schema", "rime_ice"), SchemaManager.resolveEnabledSchemas(state))
    }

    @Test
    fun `needsBuiltinMerge 只对全新安装跳过`() {
        assertFalse(SchemaManager.needsBuiltinMerge(0, 0))
        assertTrue(SchemaManager.needsBuiltinMerge(0, 20261215))
        assertTrue(SchemaManager.needsBuiltinMerge(1, 0))
        assertFalse(SchemaManager.needsBuiltinMerge(SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION, 20261215))
    }
}