package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 内置资产判定。
 *
 * 回归点：`allAssetNames` 曾返回带 `rime/` 前缀的路径，而注册表里是相对 rime
 * 目录的路径，两者一个都匹配不上——`releaseMisclaimedBuiltinFiles` 于是把
 * **整个注册表清空**（真机实测，179 个文件的归属全丢）。
 */
class BuiltinPackagesAssetTest {

    private val assets = setOf(
        "symbols.yaml",
        "default.yaml",
        "cn_dicts/base.dict.yaml",
        "lua/t9.lua",
        "rime_ice.schema.yaml",
    )

    @Test
    fun `内置文件被认出`() {
        assertTrue(BuiltinPackages.isBuiltinAsset("symbols.yaml", assets))
        assertTrue(BuiltinPackages.isBuiltinAsset("cn_dicts/base.dict.yaml", assets))
        assertTrue(BuiltinPackages.isBuiltinAsset("lua/t9.lua", assets))
    }

    @Test
    fun `用户手拷的第三方方案不是内置资产`() {
        assertFalse(BuiltinPackages.isBuiltinAsset("wanxiang.schema.yaml", assets))
        assertFalse(BuiltinPackages.isBuiltinAsset("wanxiang_algebra.yaml", assets))
        assertFalse(BuiltinPackages.isBuiltinAsset("lua/wanxiang/super_filter.lua", assets))
        assertFalse(BuiltinPackages.isBuiltinAsset("opencc/wanxiang/STPhrases.ocd2", assets))
    }

    @Test
    fun `拿不到资产清单时保守认为属于内置`() {
        // 宁可少清理也不能误删：assets.list 失败时不能返回 false
        assertTrue(BuiltinPackages.isBuiltinAsset("anything.yaml", null))
    }

    @Test
    fun `带 rime 前缀的路径匹配不上`() {
        // 这正是线上那次的 bug 形态：前缀没去掉导致全不匹配
        assertFalse(BuiltinPackages.isBuiltinAsset("rime/symbols.yaml", assets))
    }

    private fun repoFile(rel: String): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null) {
            File(dir, rel).takeIf { it.exists() }?.let { return it }
            File(dir, "app/$rel").takeIf { it.exists() }?.let { return it }
            dir = dir.parentFile
        }
        error("file not found: $rel")
    }

    @Test
    fun `空路径不是内置资产`() {
        assertFalse(BuiltinPackages.isBuiltinAsset("", assets))
    }

    /**
     * 手写占位文件归 shared：它不经过 rime 引擎，卸载「五笔 86」不能连带删掉它。
     * 五笔自身的文件仍归五笔包，不受影响。
     */
    /**
     * 官方 2.2.2 覆盖资源只能包含可部署运行文件：不得带入 Git 冲突标记，
     * 也不得包含与 fork 引用不兼容的拼音扩展词库。
     */
    @Test
    fun `官方覆盖资源不含冲突标记且保留 fork 词库接线`() {
        val root = repoFile("src/main/assets-upstream/rime")
        val files = root.walkTopDown().filter { it.isFile }.toList()
        assertTrue("覆盖资源缺失", files.isNotEmpty())
        assertFalse("拼音扩展词库必须沿用 fork 的 cn_dicts/ext", File(root, "cn_dicts/ext.dict.yaml").exists())
        assertFalse("已删除的拼音方案不得被官方 default.yaml 重新启用", File(root, "default.yaml").readText().contains("schema: pinyin_simp"))
        assertTrue("官方新增的英文方案必须启用", File(root, "default.yaml").readText().contains("schema: english"))
        for (file in files) {
            val text = file.readText()
            assertFalse("${file.name} 含 Git 冲突标记", text.contains("<<<<<<<") || text.contains(">>>>>>>"))
        }
    }

    @Test
    fun `手写占位文件归共享包而非五笔包`() {
        assertEquals(BuiltinPackages.SHARED, BuiltinPackages.packageFor("handwriting.schema.yaml"))
        assertEquals(BuiltinPackages.WUBI86, BuiltinPackages.packageFor("wubi86.schema.yaml"))
        assertEquals(BuiltinPackages.WUBI86, BuiltinPackages.packageFor("wubi86.dict.yaml"))
        assertEquals(BuiltinPackages.WUBI86, BuiltinPackages.packageFor("wubi98.schema.yaml"))
    }
}
