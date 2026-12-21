package com.kingzcheung.xime.settings

import android.content.Context
import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File

/**
 * BRO-503：全新安装的方案列表和地球键表（反例单测）。
 * - 资源还没复制完时读启用方案，不许落盘（BRO-506 抓到兜底把 double_pinyin 写进 default.custom.yaml）；
 * - 补齐标记一次写完，中间态被读到也不会把五笔、九键补进来；
 * - 地球键表只留英文和雾凇，历史坏表迁移掉；自己开的五笔照样能用，但不自动进地球键表。
 */
class SchemaFirstInstallTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 和真的 SharedPreferences 一样：put 先攒着，apply/commit 时一次生效，生效后回调 [onApply]。 */
    private class FakePrefs : SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        var onApply: (() -> Unit)? = null

        override fun getAll(): MutableMap<String, *> = values
        override fun getString(key: String, defValue: String?): String? = (values[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String, defValue: Int): Int = (values[key] as? Int) ?: defValue
        override fun getLong(key: String, defValue: Long): Long = (values[key] as? Long) ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = (values[key] as? Float) ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = (values[key] as? Boolean) ?: defValue
        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            val pending = mutableMapOf<String, Any?>()
            val removed = mutableSetOf<String>()
            var clear = false
            override fun putString(key: String, value: String?) = apply { pending[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
            override fun putInt(key: String, value: Int) = apply { pending[key] = value }
            override fun putLong(key: String, value: Long) = apply { pending[key] = value }
            override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean {
                if (clear) values.clear()
                removed.forEach { values.remove(it) }
                values.putAll(pending)
                onApply?.invoke()
                return true
            }
            override fun apply() { commit() }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private lateinit var prefs: FakePrefs
    private lateinit var context: Context
    private lateinit var rimeDir: File

    private val english = LanguageSwitchTable.ENGLISH_ID

    /** 包里带的 default.custom.yaml（只启用雾凇）。 */
    private val shippedCustom: String by lazy {
        File("src/main/assets-upstream/rime/default.custom.yaml").readText()
    }

    @Before
    fun setUp() {
        prefs = FakePrefs()
        val filesDir = tmp.newFolder("files")
        context = mock()
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
        whenever(context.filesDir).thenReturn(filesDir)
        rimeDir = File(filesDir, "rime").apply { mkdirs() }
        SchemaManager.resourcesReady = false
    }

    @After
    fun tearDown() {
        SchemaManager.resourcesReady = false
    }

    private fun customFile() = File(rimeDir, "default.custom.yaml")
    private fun defaultYaml() = File(rimeDir, "default.yaml")

    private fun schema(vararg ids: String) {
        for (id in ids) File(rimeDir, "$id.schema.yaml").writeText("schema:\n  schema_id: $id\n  name: $id\n")
    }

    private fun compiled(vararg ids: String) {
        val build = File(rimeDir, "build").apply { mkdirs() }
        for (id in ids) File(build, "$id.prism.bin").writeText("x")
    }

    /** 已经切过方案的样子：getCurrentSchema 直接读偏好，不去碰引擎。 */
    private fun currentSchema(id: String) {
        prefs.values["current_schema"] = id
        prefs.values["current_schema_dual"] = true
    }

    // ---- 第一类：资源没就位前不落盘 ----

    @Test
    fun `资源复制到一半时连读两次不落盘也不出双拼`() {
        // 复制按字母序：default.custom.yaml、default.yaml、double_pinyin 都到了，雾凇还没到
        customFile().writeText(shippedCustom)
        defaultYaml().writeText("config_version: \"1\"\nschema_list:\n  - schema: rime_ice\n")
        val defaultBefore = defaultYaml().readText()
        schema("double_pinyin", "double_pinyin_flypy")

        repeat(2) {
            val result = SchemaManager.getEnabledSchemas(context)
            assertFalse("第${it + 1}次读不能把双拼当成启用方案：$result", result.any { id -> id.startsWith("double_pinyin") })
        }
        assertEquals("default.custom.yaml 一个字都不能改", shippedCustom, customFile().readText())
        assertEquals("default.yaml 一个字都不能改", defaultBefore, defaultYaml().readText())
        assertEquals("补齐标记不能提前记", 0, SettingsPreferences.builtinSchemasMergedVersion(context))
    }

    @Test
    fun `资源没就位且还没有 custom yaml 时不建文件`() {
        schema("double_pinyin", "wubi86", "t9_pinyin")

        repeat(2) {
            val result = SchemaManager.getEnabledSchemas(context)
            assertFalse("临时结果不能有五笔九键双拼：$result", result.any { id -> id != "rime_ice" })
        }
        assertFalse("不能提前建 default.custom.yaml", customFile().exists())
        assertEquals("补齐标记不能提前记", 0, SettingsPreferences.builtinSchemasMergedVersion(context))
    }

    @Test
    fun `资源就位后才落盘而且只有雾凇`() {
        customFile().writeText(shippedCustom)
        schema("double_pinyin", "rime_ice", "wubi86", "wubi86_pinyin", "t9_pinyin")
        SchemaManager.resourcesReady = true

        assertEquals(listOf("rime_ice"), SchemaManager.getEnabledSchemas(context))
        assertEquals(SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION, SettingsPreferences.builtinSchemasMergedVersion(context))
        // 部署成功后再读（杀进程重开也是这一步）
        prefs.values["deployed_version_code"] = 2026121701
        assertEquals(listOf("rime_ice"), SchemaManager.getEnabledSchemas(context))
        assertEquals(shippedCustom, customFile().readText())
    }

    // ---- 第二类：补齐标记一次写 ----

    @Test
    fun `补齐标记写到一半被读到也不会补五笔九键`() {
        customFile().writeText(shippedCustom)
        schema("rime_ice", "wubi86", "wubi86_pinyin", "t9_pinyin")
        SchemaManager.resourcesReady = true

        // 每次偏好生效后，模拟另一条线程这时来读：拿当时的补齐版本号算启用方案
        val seen = mutableListOf<Int>()
        prefs.onApply = {
            val v = SettingsPreferences.builtinSchemasMergedVersion(context)
            seen += v
            val state = object : SchemaManager.EnabledSchemaState {
                override fun customSchemaList() = listOf("rime_ice")
                override fun writeSchemaList(ids: List<String>) {}
                override fun mergedVersion() = v
                override fun markMerged(version: Int) {}
                override fun deployedVersionCode() = 0
                override fun hasDisabledBuiltinPackages() = false
                override fun isAvailable(schemaId: String) = true
            }
            assertEquals("中间态（补齐版本号=$v）被读到时只能有雾凇", listOf("rime_ice"), SchemaManager.resolveEnabledSchemas(state))
        }

        assertEquals(listOf("rime_ice"), SchemaManager.getEnabledSchemas(context))
        assertEquals("补齐标记只提交一次：$seen", listOf(SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION), seen)
    }

    // ---- 第三类：地球键表只留英文和雾凇 ----

    @Test
    fun `历史坏地球键表迁移成雾凇和英文`() {
        val bad = listOf("double_pinyin", "wubi86", "wubi86_pinyin", "t9_pinyin", "rime_ice")
        customFile().writeText(SchemaManager.replaceSchemaListBlock(shippedCustom, bad))
        schema(*bad.toTypedArray())
        compiled(*bad.toTypedArray())
        prefs.values["builtin_schemas_merged_version"] = SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION
        currentSchema("double_pinyin")
        prefs.values["language_key_switch_table"] = (bad + english).joinToString("\n")
        prefs.values["language_key_switch_table_known"] = bad.joinToString("\n")
        SchemaManager.resourcesReady = true

        repeat(2) {
            assertEquals(listOf("rime_ice", english), LanguageSwitchTable.get(context))
        }
        assertEquals("rime_ice\n$english", prefs.values["language_key_switch_table"])
        // 当前停在双拼的英文态，按一下地球键回到雾凇
        assertEquals("rime_ice", LanguageSwitchTable.next(LanguageSwitchTable.get(context), "double_pinyin", true))
    }

    @Test
    fun `全新安装地球键只在英文和雾凇之间`() {
        customFile().writeText(shippedCustom)
        schema("double_pinyin", "rime_ice", "wubi86", "t9_pinyin")
        compiled("rime_ice")
        SchemaManager.resourcesReady = true

        val table = LanguageSwitchTable.get(context)
        assertEquals(listOf("rime_ice", english), table)
        assertEquals(english, LanguageSwitchTable.next(table, "rime_ice", false))
        assertEquals("rime_ice", LanguageSwitchTable.next(table, "rime_ice", true))
    }

    @Test
    fun `自己开的五笔杀进程后还在但不自动进地球键表`() {
        customFile().writeText(shippedCustom)
        schema("rime_ice", "wubi86", "t9_pinyin")
        compiled("rime_ice")
        SchemaManager.resourcesReady = true
        assertEquals(listOf("rime_ice"), SchemaManager.getEnabledSchemas(context))
        assertEquals(listOf("rime_ice", english), LanguageSwitchTable.get(context))
        prefs.values["deployed_version_code"] = 2026121701

        // 设置里开五笔，部署后五笔有产物
        SchemaManager.setEnabledSchemas(context, listOf("rime_ice", "wubi86"))
        compiled("wubi86")
        // 杀进程重开：资源就位标记回到 false，读两次再就位
        SchemaManager.resourcesReady = false
        repeat(2) { assertTrue("wubi86" in SchemaManager.getEnabledSchemas(context)) }
        SchemaManager.resourcesReady = true

        assertEquals(listOf("rime_ice", "wubi86"), SchemaManager.getEnabledSchemas(context))
        assertTrue("五笔在地球键表设置页里能选", LanguageSwitchTable.availableSchemas(context).any { it.schemaId == "wubi86" })
        assertEquals("五笔不自动进地球键循环", listOf("rime_ice", english), LanguageSwitchTable.get(context))
    }

    @Test
    fun `设置页里自己排的地球键表照用`() {
        customFile().writeText(SchemaManager.replaceSchemaListBlock(shippedCustom, listOf("rime_ice", "wubi86")))
        schema("rime_ice", "wubi86")
        compiled("rime_ice", "wubi86")
        prefs.values["builtin_schemas_merged_version"] = SchemaManager.BUILTIN_SCHEMA_MERGE_VERSION
        SchemaManager.resourcesReady = true

        LanguageSwitchTable.set(context, listOf("rime_ice", "wubi86", english))
        assertEquals(listOf("rime_ice", "wubi86", english), LanguageSwitchTable.get(context))
    }
}
