package com.kingzcheung.xime.settings

import android.content.Context
import com.kingzcheung.xime.clipboard.sync.objstore.SyncTestPreferences
import com.kingzcheung.xime.rime.RimeConfigHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File

class OwnerPruneMigrationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `升级重置失效偏好且之后不再清理用户文件`() {
        val prefs = SyncTestPreferences()
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(folder.root)
        whenever(context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)).thenReturn(prefs)
        val dir = folder.newFolder("rime")
        val old = File(dir, "wubi86.schema.yaml").apply { writeText("old") }
        prefs.edit().putInt("owner_prune_version", 11).apply()
        SettingsPreferences.setMinimalPowerMode(context, true)
        SettingsPreferences.setCurrentSchema(context, "wubi86")
        SettingsPreferences.setDeploymentHash(context, "before")
        SettingsPreferences.setKeyboardLayoutPreset(context, "17")
        SettingsPreferences.setKeyboardLetterOrder(context, "abcde")
        SettingsPreferences.setGlideTypingEnabled(context, true)
        SettingsPreferences.setGlideTraceEnabled(context, true)

        OwnerPruneMigration.runIfNeeded(context)
        assertFalse(old.exists())
        assertEquals(12, prefs.getInt("owner_prune_version", 0))
        assertFalse(SettingsPreferences.isMinimalPowerMode(context))
        assertFalse(com.kingzcheung.xime.ui.theme.MinimalPowerMode.enabled)
        assertFalse(prefs.getBoolean(SettingsPreferences.KEY_MINIMAL_POWER_MODE, true))
        prefs.edit().putBoolean(SettingsPreferences.KEY_MINIMAL_POWER_MODE, true).apply()
        assertFalse(SettingsPreferences.isMinimalPowerMode(context))
        assertEquals("", SettingsPreferences.getDeploymentHash(context))
        assertEquals("rime_ice", SettingsPreferences.getCurrentSchema(context))
        assertEquals("26", SettingsPreferences.getKeyboardLayoutPreset(context))
        assertEquals("qwerty", SettingsPreferences.getKeyboardLetterOrder(context))
        assertFalse(SettingsPreferences.isGlideTypingEnabled(context))
        assertFalse(SettingsPreferences.isGlideNeuralEnabled(context))
        assertFalse(SettingsPreferences.isGlideTraceEnabled(context))

        old.writeText("user import")
        SettingsPreferences.setCurrentSchema(context, "handwriting")
        OwnerPruneMigration.runIfNeeded(context)
        assertEquals("user import", old.readText())
        assertEquals("handwriting", SettingsPreferences.getCurrentSchema(context))
    }

    @Test
    fun `缺失方案回退全拼并保留本地第三方方案`() {
        val context = mock<Context>()
        whenever(context.filesDir).thenReturn(folder.root)
        val dir = folder.newFolder("rime")
        File(dir, "third_party.schema.yaml").writeText("local")
        assertEquals("rime_ice", SchemaConfigHelper.resolveLocalSchema(context, "wubi86"))
        assertEquals("third_party", SchemaConfigHelper.resolveLocalSchema(context, "third_party"))
    }

    @Test
    fun `覆盖安装只删除指定资产与编译文件且可重复执行`() {
        val dir = folder.newFolder("rime")
        val removed = listOf(
            "wubi86.schema.yaml", "wubi86_trad_pinyin.schema.yaml", "wubi86_extra.dict.yaml",
            "wubi98.dict.yaml", "double_pinyin.schema.yaml", "build/wubi86_extra.table.bin",
            "t9.schema.yaml", "t9_pinyin.schema.yaml", "pinyin_simp.dict.yaml",
            "rime_ice_14jian.schema.yaml",
            "build/wubi86.table.bin", "build/wubi98.prism.bin",
            "build/double_pinyin_sogou.schema.yaml", "build/t9.prism.bin", "build/t9_pinyin.schema.yaml",
            "build/pinyin_simp.reverse.bin", "build/rime_ice_17jian_abcde.prism.bin",
        ) + listOf("abc", "double_pinyin", "flypy", "jiajia", "mspy", "sogou", "ziguang").map {
            "en_dicts/cn_en_$it.txt"
        }
        val kept = listOf(
            "wubi86_extra.schema.yaml", "build/wubi86_extra.schema.yaml", "build/wubi86_extra.prism.bin",
            "double_pinyin_flypy.custom.yaml", "pinyin_17jian_abcde.custom.yaml", "other_18jian.schema.yaml",
            "rime_ice_abcde.custom.yaml", "build/other_abcde.schema.yaml", "rime_ice_14jian.custom.yaml",
            "wubi86_mine.dict.yaml", "wubi98_notes.txt", "double_pinyin.local.backup", "mine_abcde.custom.yaml",
            "wanxiang_14jian_x.schema.yaml", "wubi86.custom.yaml", "build/wubi86.table.bin.backup",
            "build/wubi86.custom.yaml", "build/wubi86_local.prism.bin", "build/t9.userdb/LOG",
            "rime_ice.schema.yaml", "rime_ice.dict.yaml", "rime_ice.custom.yaml", "cn_dicts/base.dict.yaml",
            "en_dicts/cn_en.txt", "en_dicts/en.dict.yaml", "en_dicts/en_ext.dict.yaml", "en_dicts/cn_en_other.txt",
            "english.schema.yaml", "melt_eng.dict.yaml", "melt_eng.schema.yaml", "radical_pinyin.schema.yaml",
            "handwriting.schema.yaml", "numbers.schema.yaml", "symbols.yaml", "opencc/s2t.json", "lua/t9.lua",
            "custom_phrase.txt", "xime.yaml", "xime.custom.yaml", "rime_ice.userdb/CURRENT", "wubi86.userdb/LOG",
            "wubi98.userdb.txt", "double_pinyin.userdb.bak", "build/wubi86.userdb.txt", "build/english.schema.yaml",
            "build/rime_ice.table.bin", "build/t9_custom.prism.bin", "wanxiang.schema.yaml", "my.dict.yaml",
            "my_wubi86.schema.yaml", "backup/wubi98.schema.yaml", "user_14jian.dict.yaml",
            "symbols_abcde.custom.yaml", "xime_17jian.custom.yaml", "radical_pinyin.dict.yaml",
            "build/numbers.schema.yaml", "build/handwriting.schema.yaml", "build/radical_pinyin.table.bin",
            "build/melt_eng.table.bin", "build/wanxiang.schema.yaml", "rime_ice_17jian.userdb.txt",
        )
        for (path in removed + kept) {
            val file = File(dir, path)
            file.parentFile!!.mkdirs()
            file.writeText(path)
        }
        val custom = File(dir, "default.custom.yaml")
        custom.writeText("patch:\n  schema_list:\n    - schema: wubi98\n    - schema: wanxiang\n")
        val report = OwnerPruneMigration.pruneRimeDirectory(dir)
        assertEquals(removed.size, report.deletedFiles)
        assertTrue(report.rewrittenCustom)
        for (path in removed) assertFalse(path, File(dir, path).exists())
        for (path in kept) assertEquals(path, File(dir, path).readText())
        assertEquals("patch:\n  schema_list:\n    - schema: wanxiang\n", custom.readText())
        assertEquals(OwnerPruneMigration.PruneReport(0, false), OwnerPruneMigration.pruneRimeDirectory(dir))
    }

    @Test
    fun `用户导入的同前缀方案也保留`() {
        val dir = folder.newFolder("rime")
        SchemaManifestManager.getRegistryFile(folder.root).writeText(
            """{"files":{"double_pinyin_mine.schema.yaml":{"claimedBy":["builtin_rime_ice","import_local"]}}}"""
        )
        File(dir, "double_pinyin_mine.schema.yaml").writeText("imported")
        File(dir, "default.custom.yaml").writeText("schema_list:\n  - schema: double_pinyin_mine")
        assertEquals(OwnerPruneMigration.PruneReport(0, false), OwnerPruneMigration.pruneRimeDirectory(dir))
    }

    @Test
    fun `旧位置的清单和注册表保护导入方案及其补丁和编译产物`() {
        val dir = folder.newFolder("rime")
        val manifests = SchemaManifestManager.getManifestsDir(dir).apply { mkdirs() }
        File(manifests, "import_local.json").writeText(
            """{"files":{"wubi86_mine.schema.yaml":{},"en_dicts/cn_en_abc.txt":{}}}"""
        )
        SchemaManifestManager.getRegistryFile(dir).writeText(
            """{"files":{"my_14jian.schema.yaml":{"claimedBy":["market_custom"]}}}"""
        )
        val kept = listOf(
            "wubi86_mine.schema.yaml", "wubi86_mine.custom.yaml", "en_dicts/cn_en_abc.txt",
            "build/wubi86_mine.table.bin", "my_14jian.schema.yaml", "build/my_14jian.prism.bin",
        )
        for (name in kept) {
            val file = File(dir, name)
            file.parentFile!!.mkdirs()
            file.writeText(name)
        }
        val custom = File(dir, "default.custom.yaml")
        custom.writeText("schema_list:\n  - schema: wubi86_mine\n  - schema: my_14jian\n  - schema: wubi98\n")
        val report = OwnerPruneMigration.pruneRimeDirectory(dir)
        assertEquals(OwnerPruneMigration.PruneReport(0, true), report)
        kept.forEach { assertEquals(it, File(dir, it).readText()) }
        assertEquals(listOf("wubi86_mine", "my_14jian"), SchemaManager.parseSchemaList(custom.readText()))
    }

    @Test
    fun `注释和引号后的合法方案不会在部署修复时丢失`() {
        val input = "patch:\n  schema_list:\n    - schema: t9\n    # keep\n\n" +
            "    - schema: 'handwriting' # local\n    - {schema: english}\n    - {schema: wubi98}\n"
        val result = OwnerPruneMigration.pruneDefaultCustomYaml(input)
        val expected = "patch:\n  schema_list:\n    # keep\n\n    - schema: 'handwriting' # local\n    - {schema: english}\n"
        assertEquals(expected, result)
        assertEquals(listOf("handwriting", "english"), SchemaManager.parseSchemaList(result))
        assertNull(RimeConfigHelper.repairDefaultCustomText(result, listOf("rime_ice")))
    }

    @Test
    fun `只剔除方案列表内的失效项并保留注释换行和其他补丁`() {
        val header = "patch:\r\n  schema_list:\r\n"
        val retained = "    # 注释\r\n    - schema: english\r\n    - schema: third_party\r\n"
        val tail = "  other:\r\n    - schema: wubi86\r\n"
        val input = header + "    - schema: 'wubi86_pinyin' # 旧\r\n" + retained +
            "    - schema: double_pinyin_abc\r\n    - schema: rime_ice_18jian_abcde\r\n" + tail
        assertEquals(header + retained + tail, OwnerPruneMigration.pruneDefaultCustomYaml(input))
    }

    @Test
    fun `剔除完毕在原位置保底全拼`() {
        val input = "patch:\n  schema_list:\n    - schema: t9\n    - schema: t9_pinyin\n  menu:\n    page_size: 5"
        assertEquals(
            "patch:\n  schema_list:\n    - schema: rime_ice\n  menu:\n    page_size: 5",
            OwnerPruneMigration.pruneDefaultCustomYaml(input),
        )
    }

    @Test
    fun `未命中时不改写`() {
        for (text in listOf("schema_list:\n  - schema: wubi86_extra", "schema_list:\n  - schema: rime_ice\n  - schema: handwriting\n", "patch:\n  foo: wubi86")) {
            assertEquals(text, OwnerPruneMigration.pruneDefaultCustomYaml(text))
        }
    }

    @Test
    fun malformedRegistryDoesNotMaskOtherOwners() {
        val dir = folder.newFolder("rime")
        SchemaManifestManager.getRegistryFile(dir).writeText("{")
        val manifests = SchemaManifestManager.getManifestsDir(folder.root).apply { mkdirs() }
        File(manifests, "import_bad.json").writeText("{")
        File(manifests, "import_good.json").writeText("""{"files":{"wubi86.schema.yaml":{}}}""")
        File(dir, "wubi86.schema.yaml").writeText("mine")
        File(dir, "t9.schema.yaml").writeText("old")
        assertEquals(1, OwnerPruneMigration.pruneRimeDirectory(dir).deletedFiles)
        assertEquals("mine", File(dir, "wubi86.schema.yaml").readText())
    }

    @Test
    fun legacyMoveKeepsConflictingUserDatabasesAndFailedMoves() {
        val dir = folder.newFolder("rime")
        val old = File(dir, "user").apply { mkdir() }
        for (base in listOf(dir, old)) {
            val db = File(base, "mine.userdb").apply { mkdir() }
            File(db, "LOG").writeText(base.name)
        }
        File(old, "moved").writeText("ok")
        RimeConfigHelper.mergeLegacyDirectory(old, dir)
        assertEquals("rime", File(dir, "mine.userdb/LOG").readText())
        assertEquals("user", File(old, "mine.userdb/LOG").readText())
        assertEquals("ok", File(dir, "moved").readText())
        val shared = File(dir, "shared").apply { mkdir() }
        File(shared, "dict").writeText("keep")
        RimeConfigHelper.mergeLegacyDirectory(shared, File(dir, "missing"))
        assertEquals("keep", File(shared, "dict").readText())
        RimeConfigHelper.mergeLegacyDirectory(shared, dir)
        assertFalse(shared.exists())
    }

    @Test
    fun preserveOtherSectionsAndOpaqueSchemaEntries() {
        val header = "patch:\n  schema_list:"
        val other = "\n  other:\n    - schema: wubi86\n"
        assertEquals(header + "\n    - schema: rime_ice" + other,
            RimeConfigHelper.repairDefaultCustomText(header + other, listOf("rime_ice")))
        for (body in listOf(" [{schema: mine}]", "\n    - {schema: mine, alias: custom}\n    - schema: t9",
            "\n    - schema: mine\n      alias: custom")) {
            val text = header + body + other
            assertEquals("mine", SchemaManager.parseSchemaList(text).first())
            assertNull(RimeConfigHelper.repairDefaultCustomText(text, listOf("rime_ice")))
            assertEquals(text, OwnerPruneMigration.pruneDefaultCustomYaml(text))
            assertEquals(text, SchemaManager.replaceSchemaListBlock(text, listOf("english")))
        }
    }

    @Test
    fun legacyMetadataMergeKeepsFilesAndUnionsRegistryOwners() {
        for (registry in listOf(false, true)) {
            val source = folder.newFile("old$registry")
            val target = folder.newFile("new$registry")
            source.writeText("""{"files":{"old":{},"both":{"claimedBy":["import_a"]}}}""")
            target.writeText("""{"files":{"new":{},"both":{"claimedBy":["import_b"]}}}""")
            SchemaManifestManager.mergeLegacyMetadata(source, target, registry)
            val files = org.json.JSONObject(target.readText()).getJSONObject("files")
            assertEquals(3, files.length())
            assertFalse(source.exists())
            val owners = files.getJSONObject("both").getJSONArray("claimedBy")
            assertEquals(if (registry) 2 else 1, owners.length())
            assertEquals("import_b", owners.getString(0))
        }
    }

    @Test
    fun unreadableManifestDirectoryDefersDeletion() {
        val dir = folder.newFolder("rime")
        SchemaManifestManager.getManifestsDir(dir).writeText("not a directory")
        val old = File(dir, "wubi86.schema.yaml").apply { writeText("mine") }
        assertTrue(OwnerPruneMigration.pruneRimeDirectory(dir).retry)
        assertEquals("mine", old.readText())
    }

    @Test
    fun failedManifestMergePreservesBothCopiesAndMigrationVersion() = kotlinx.coroutines.runBlocking {
        val context = mock<Context>()
        val prefs = SyncTestPreferences()
        whenever(context.filesDir).thenReturn(folder.root)
        whenever(context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)).thenReturn(prefs)
        val dir = folder.newFolder("rime")
        val source = SchemaManifestManager.getRegistryFile(dir)
        val target = SchemaManifestManager.getRegistryFile(folder.root)
        val content = """{"files":{"mine":{"claimedBy":["import_a"]}}}"""
        source.writeText(content)
        target.writeText("{")
        SchemaManifestManager.migrateLegacySchemas(context)
        assertEquals(content, source.readText())
        assertEquals("{", target.readText())
        assertEquals(0, prefs.getInt("manifest_migration_version", 0))
    }
}
