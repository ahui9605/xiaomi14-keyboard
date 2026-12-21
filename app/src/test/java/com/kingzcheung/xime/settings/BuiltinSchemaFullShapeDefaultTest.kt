package com.kingzcheung.xime.settings

import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlScalar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 内置方案半角/全角开关必须有显式 `reset: 0`：
 * librime 只重置声明了 reset 的开关，缺省会沿用上一个方案的运行时状态。
 */
class BuiltinSchemaFullShapeDefaultTest {

    private val overlayDir = File("src/main/assets-upstream/rime")

    private fun isHalfFullShapeSwitch(file: File): Boolean =
        SchemaManager.parseSchemaSwitches(file).any {
            it.name == "full_shape" && it.states.take(2) == listOf("半角", "全角")
        }

    private fun fullShapeResetValue(text: String): Int? {
        val block = SchemaManager.extractSwitchesBlock(text) ?: return null
        val list = SchemaManager.yaml.parseToYamlNode(block) as? YamlList ?: return null
        val item = list.items
            .mapNotNull { it as? YamlMap }
            .firstOrNull { (it["name"] as? YamlScalar)?.content == "full_shape" }
            ?: return null
        return (item["reset"] as? YamlScalar)?.content?.toIntOrNull()
    }

    @Test
    fun `全拼和手写都显式默认半角`() {
        for (schema in listOf("rime_ice", "handwriting")) {
            val file = File(overlayDir, "$schema.schema.yaml")
            assertTrue("$schema 缺少半角全角开关", isHalfFullShapeSwitch(file))
            assertTrue("$schema 未显式默认半角", fullShapeResetValue(file.readText()) == 0)
        }
    }

    @Test
    fun `内置包和默认方案只列出保留项`() {
        assertEquals(listOf(BuiltinPackages.RIME_ICE), BuiltinPackages.USER_VISIBLE)
        assertEquals(
            listOf("rime_ice", "english"),
            SchemaManager.parseSchemaList(File(overlayDir, "default.yaml").readText()),
        )
        assertEquals(
            listOf("rime_ice"),
            SchemaManager.parseSchemaList(File(overlayDir, "default.custom.yaml").readText()),
        )
    }

    @Test
    fun `手写占位词典只依赖全拼`() {
        val text = File(overlayDir, "handwriting.schema.yaml").readText()
        assertFalse(text.contains("wubi86"))
        assertTrue(text.contains("dictionary: rime_ice"))
        assertTrue(text.contains("enable_user_dict: false"))
    }

    @Test
    fun `覆盖层不再提供五笔双拼或中文九键`() {
        val removed = checkNotNull(overlayDir.listFiles()).filter {
            it.name.startsWith("wubi86") || it.name.startsWith("wubi98") ||
                it.name.startsWith("double_pinyin") ||
                it.name in setOf("t9.schema.yaml", "t9_pinyin.schema.yaml", "pinyin_simp.dict.yaml")
        }
        assertTrue("仍有已移除资产 $removed", removed.isEmpty())
    }
}
