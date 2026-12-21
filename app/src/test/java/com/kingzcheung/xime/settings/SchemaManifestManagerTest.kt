package com.kingzcheung.xime.settings

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SchemaManifestManagerTest {

    @get:Rule
    val tempDir = TemporaryFolder()

    @Test
    fun `copyToBuiltinBackup creates nested parent dirs`() {
        val builtinDir = tempDir.newFolder("builtin")
        val src = tempDir.newFile("t9_preedit.lua")
        src.writeText("local t9 = {}")

        SchemaManifestManager.copyToBuiltinBackup(src, builtinDir, "lua/t9_preedit.lua")

        val dest = File(builtinDir, "lua/t9_preedit.lua")
        assertTrue("nested backup file should exist", dest.exists())
        assertEquals("local t9 = {}", dest.readText())
    }

    @Test
    fun `copyToBuiltinBackup flat path does not require parent creation`() {
        val builtinDir = tempDir.newFolder("builtin")
        val src = tempDir.newFile("default.yaml")
        src.writeText("patch:")

        SchemaManifestManager.copyToBuiltinBackup(src, builtinDir, "default.yaml")

        val dest = File(builtinDir, "default.yaml")
        assertTrue(dest.exists())
        assertEquals("patch:", dest.readText())
    }

    @Test
    fun `copyToBuiltinBackup skips missing source`() {
        val builtinDir = tempDir.newFolder("builtin")
        val missing = File(tempDir.root, "does_not_exist.lua")

        SchemaManifestManager.copyToBuiltinBackup(missing, builtinDir, "lua/missing.lua")

        assertTrue("no nested dir should be created for missing source", !File(builtinDir, "lua").exists())
        assertTrue("no destination file should exist", !File(builtinDir, "lua/missing.lua").exists())
    }

    @Test
    fun `copyToBuiltinBackup overwrites existing nested file`() {
        val builtinDir = tempDir.newFolder("builtin")
        val nested = File(builtinDir, "lua/uuid.lua")
        nested.parentFile.mkdirs()
        nested.writeText("old")
        val src = tempDir.newFile("uuid.lua")
        src.writeText("new content")

        SchemaManifestManager.copyToBuiltinBackup(src, builtinDir, "lua/uuid.lua")

        assertEquals("new content", nested.readText())
    }

    // ── v6 迁移：手写占位文件的属主从五笔包移到 shared ──

    private fun registryOf(name: String, owners: List<String>): JSONObject =
        JSONObject().apply {
            put(name, JSONObject().apply {
                put("sha256", "abc")
                put("size", 12)
                put("claimedBy", JSONArray(owners))
            })
        }

    @Test
    fun `moveFileClaim 把属主从五笔包换成 shared 且不动内容`() {
        val files = registryOf("handwriting.schema.yaml", listOf(BuiltinPackages.WUBI86))

        assertTrue(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))

        val entry = files.getJSONObject("handwriting.schema.yaml")
        assertEquals(listOf(BuiltinPackages.SHARED), SchemaManifestManager.jsonArrayToList(entry.getJSONArray("claimedBy")))
        assertEquals("abc", entry.getString("sha256"))
        assertEquals(12, entry.getInt("size"))
    }

    @Test
    fun `moveFileClaim 已是目标属主时幂等不改`() {
        val files = registryOf("handwriting.schema.yaml", listOf(BuiltinPackages.SHARED))

        assertFalse(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))
        assertEquals(
            setOf(BuiltinPackages.SHARED),
            SchemaManifestManager.jsonArrayToList(files.getJSONObject("handwriting.schema.yaml").getJSONArray("claimedBy")).toSet(),
        )
    }

    @Test
    fun `moveFileClaim 目标属主已存在时仍剔除来源属主`() {
        // refreshBuiltinManifest 重新认领后会出现 shared 与五笔包并存：
        // 只判"目标已在列表就跳过"会留下五笔包的声明，卸载五笔仍会按清单删掉手写
        val files = registryOf(
            "handwriting.schema.yaml",
            listOf(BuiltinPackages.WUBI86, BuiltinPackages.SHARED),
        )

        assertTrue(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))
        assertEquals(
            setOf(BuiltinPackages.SHARED),
            SchemaManifestManager.jsonArrayToList(files.getJSONObject("handwriting.schema.yaml").getJSONArray("claimedBy")).toSet(),
        )
    }

    @Test
    fun `moveFileClaim 重复执行结果稳定`() {
        val files = registryOf(
            "handwriting.schema.yaml",
            listOf(BuiltinPackages.WUBI86, BuiltinPackages.SHARED, "import_x"),
        )

        assertTrue(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))
        assertFalse(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))
        assertEquals(
            setOf(BuiltinPackages.SHARED, "import_x"),
            SchemaManifestManager.jsonArrayToList(files.getJSONObject("handwriting.schema.yaml").getJSONArray("claimedBy")).toSet(),
        )
    }

    @Test
    fun `moveFileClaim 保留其它属主的声明`() {
        val files = registryOf("handwriting.schema.yaml", listOf(BuiltinPackages.WUBI86, "import_x"))

        assertTrue(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))
        assertEquals(
            setOf(BuiltinPackages.SHARED, "import_x"),
            SchemaManifestManager.jsonArrayToList(files.getJSONObject("handwriting.schema.yaml").getJSONArray("claimedBy")).toSet(),
        )
    }

    @Test
    fun `moveFileClaim 注册表里没有该文件时不动`() {
        val files = JSONObject()

        assertFalse(SchemaManifestManager.moveFileClaim(files, "handwriting.schema.yaml", BuiltinPackages.WUBI86, BuiltinPackages.SHARED))
        assertEquals(0, files.length())
    }

    @Test
    fun splitBuiltinClaimsUsesSnapshotAndKeepsOtherOwners() {
        val files = JSONObject()
        for (i in 1..4) files.put("old$i", JSONObject("""{"claimedBy":["builtin"]}"""))
        files.put("mine", JSONObject("""{"claimedBy":["builtin","import_a"]}"""))
        SchemaManifestManager.splitBuiltinClaims(files)
        assertEquals(1, files.length())
        assertEquals("import_a", files.getJSONObject("mine").getJSONArray("claimedBy").getString(0))
    }
}
