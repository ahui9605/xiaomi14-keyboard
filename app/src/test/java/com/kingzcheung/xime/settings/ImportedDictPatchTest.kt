package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导入词库写入 custom.yaml 的拼装逻辑（#1370 本地适配的核心）。 */
class ImportedDictPatchTest {

    private val appendKey = "\"engine/translators/+\":"

    @Test
    fun `首次挂载生成 patch 块与翻译器`() {
        val out = ImportedDictPatch.patchCustomYaml("", enable = true, t9 = false)
        assertTrue(out.startsWith("patch:"))
        assertTrue(out.contains(appendKey))
        assertTrue(out.contains("- table_translator@imported_dicts"))
        assertTrue(out.contains("\"imported_dicts\":"))
        assertTrue(out.contains("user_dict: imported_dicts"))
        assertTrue(out.contains("db_class: stabledb"))
    }

    @Test
    fun `全键盘开启前缀补全，九键关闭`() {
        val full = ImportedDictPatch.patchCustomYaml("", enable = true, t9 = false)
        assertTrue(full.contains("enable_completion: true"))
        assertEquals(1, full.split("initial_quality: 90").size - 1)

        val t9 = ImportedDictPatch.patchCustomYaml("", enable = true, t9 = true)
        assertTrue(t9.contains("enable_completion: false"))
        assertTrue(t9.contains("initial_quality: 80"))
    }

    @Test
    fun `并入快捷短语已有的 translators 列表而不新建同名键`() {
        val existing = """patch:
  "engine/translators/+":
    - table_translator@custom_phrase
  "custom_phrase":
    dictionary: ""
    user_dict: custom_phrase
    db_class: stabledb
    initial_quality: 99
""".trimIndent() + "\n"
        val out = ImportedDictPatch.patchCustomYaml(existing, enable = true, t9 = false)
        // 关键：translators/+ 键在全文中只能出现一次（重复键会静默丢一边）
        assertEquals(1, out.split(appendKey).size - 1)
        assertTrue(out.contains("- table_translator@custom_phrase"))
        assertTrue(out.contains("- table_translator@imported_dicts"))
        assertTrue(out.contains("initial_quality: 99"))
    }

    @Test
    fun `行内列表形式也能并入`() {
        val existing = "patch:\n  \"engine/translators/+\": [\"table_translator@custom_phrase\"]\n"
        val out = ImportedDictPatch.patchCustomYaml(existing, enable = true, t9 = false)
        assertTrue(out.contains("table_translator@custom_phrase"))
        assertTrue(out.contains("table_translator@imported_dicts"))
        assertTrue("行内列表未被拆成块状", out.contains("[") && out.contains("]"))
    }

    @Test
    fun `重复挂载保持幂等`() {
        val once = ImportedDictPatch.patchCustomYaml("", enable = true, t9 = false)
        val twice = ImportedDictPatch.patchCustomYaml(once, enable = true, t9 = false)
        assertEquals(once, twice)
        assertEquals(1, twice.split("- table_translator@imported_dicts").size - 1)
    }

    @Test
    fun `撤下时只摘自己的项并保留快捷短语`() {
        val existing = """patch:
  "engine/translators/+":
    - table_translator@custom_phrase
  "custom_phrase":
    dictionary: ""
    user_dict: custom_phrase
""".trimIndent() + "\n"
        val mounted = ImportedDictPatch.patchCustomYaml(existing, enable = true, t9 = false)
        val removed = ImportedDictPatch.patchCustomYaml(mounted, enable = false, t9 = false)
        assertFalse(removed.contains("table_translator@imported_dicts"))
        assertFalse(removed.contains("\"imported_dicts\":"))
        assertTrue("快捷短语必须保留", removed.contains("table_translator@custom_phrase"))
        assertTrue(removed.contains("user_dict: custom_phrase"))
    }

    @Test
    fun `撤下后无内容时返回空串`() {
        val removed = ImportedDictPatch.patchCustomYaml("", enable = false, t9 = false)
        assertEquals("", removed)
    }

    @Test
    fun `块外用户内容原样保留`() {
        val existing = """patch:
  "speller/algebra":
    - derive/^([a-z]).+$/$1/
# 用户手写注释
  "menu/page_size": 9
""".trimIndent() + "\n"
        val out = ImportedDictPatch.patchCustomYaml(existing, enable = true, t9 = false)
        assertTrue(out.contains("derive/^([a-z]).+$/$1/"))
        assertTrue(out.contains("# 用户手写注释"))
        assertTrue(out.contains("menu/page_size"))
    }

    @Test
    fun `旧版无标记的两段式块会被识别并重写`() {
        val legacy = """patch:
  "engine/translators/+":
    - table_translator@imported_dicts
  "imported_dicts":
    dictionary: ""
    user_dict: imported_dicts
    db_class: stabledb
""".trimIndent() + "\n"
        val out = ImportedDictPatch.patchCustomYaml(legacy, enable = true, t9 = true)
        assertEquals(1, out.split(appendKey).size - 1)
        assertEquals(1, out.split("- table_translator@imported_dicts").size - 1)
        assertTrue("旧块被重写成九键参数", out.contains("enable_completion: false"))
    }

    // ── 合并表：全拼 + 九键数字码双写 ──

    @Test
    fun `连写全拼转九键数字码`() {
        // h=4 a=2 h=4 a=2
        assertEquals("4242", ImportedDictPatch.t9Code("haha"))
        // b=2 a=2 m=6 a=2
        assertEquals("2262", ImportedDictPatch.t9Code("bama"))
        // n=6 i=4 h=4 a=2 o=6
        assertEquals("64426", ImportedDictPatch.t9Code("nihao"))
        assertEquals("大写同样可转", "4242", ImportedDictPatch.t9Code("HaHa"))
    }

    @Test
    fun `带分隔符或非字母的编码不生成数字码`() {
        assertNull(ImportedDictPatch.t9Code("ni hao"))
        assertNull(ImportedDictPatch.t9Code("ni'hao"))
        assertNull(ImportedDictPatch.t9Code(""))
        assertNull(ImportedDictPatch.t9Code("hello1"))
    }

    @Test
    fun `合并表同时写全拼与数字码且不重复`() {
        val entries = listOf(
            DictEntry("北京大学", "beijingdaxue"),
            DictEntry("哈哈", "haha"),
            DictEntry("重复", "haha"),
        )
        val text = ImportedDictPatch.buildMergedTable(entries)
        assertTrue(text.contains("北京大学\tbeijingdaxue"))
        assertTrue(text.contains("北京大学\t234546432983"))
        assertTrue(text.contains("哈哈\thaha"))
        assertTrue(text.contains("哈哈\t4242"))
        assertTrue(text.contains("重复\thaha"))
        assertEquals("同码不同词都保留，同词同码只写一次", 6, text.lines().count { it.contains("\t") && !it.startsWith("#") })
        assertTrue("表头符合 stabledb 格式", text.startsWith("# Rime table"))
        assertTrue(text.contains("#@/db_type\ttabledb"))
    }

    @Test
    fun `关闭九键别名时只写全拼`() {
        val text = ImportedDictPatch.buildMergedTable(
            listOf(DictEntry("哈哈", "haha")),
            includeT9 = false,
        )
        assertEquals(1, text.lines().count { it.contains("\t") && !it.startsWith("#") })
        assertFalse(text.contains("哈哈\t4242"))
    }

    @Test
    fun `九键数字码与全拼键互不相交`() {
        val text = ImportedDictPatch.buildMergedTable(listOf(DictEntry("啊", "a")))
        val codes = text.lines().filter { it.contains("\t") && !it.startsWith("#") }.map { it.substringAfter("\t") }
        assertEquals(listOf("a", "2"), codes)
        codes.forEach { assertNotNull(it) }
    }

    @Test
    fun `行内列表撤下时只删自己的一项`() {
        val existing = "patch:" + "\n  " + '"' + "engine/translators/+" + '"' + ": [" + '"' + "table_translator@custom_phrase" + '"' + ", " + '"' + "table_translator@imported_dicts" + '"' + "]" + "\n"
        val removed = ImportedDictPatch.patchCustomYaml(existing, enable = false, t9 = false)
        assertFalse(removed.contains("imported_dicts"))
        assertTrue("兄弟项必须保留", removed.contains("table_translator@custom_phrase"))
        assertTrue("仍是行内列表", removed.contains("["))
    }

    @Test
    fun `空文件首次挂载生成合法 patch 结构`() {
        val out = ImportedDictPatch.patchCustomYaml("", enable = true, t9 = true)
        val lines = out.trimEnd().lines()
        assertEquals("patch:", lines.first())
        assertTrue(lines.any { it.trim() == '"' + "engine/translators/+" + '"' + ":" })
        assertTrue(lines.any { it.trim() == "- table_translator@imported_dicts" })
        assertTrue("patch 下必须有子项", lines.size > 2)
    }
}
