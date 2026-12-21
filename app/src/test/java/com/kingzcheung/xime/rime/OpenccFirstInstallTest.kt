package com.kingzcheung.xime.rime

import android.content.Context
import android.content.res.AssetManager
import com.kingzcheung.xime.clipboard.sync.objstore.SyncTestPreferences
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.nio.file.Files

/**
 * BRO-491：全新安装走全量复制（copyAssetsRecursively）时，编译期生成的
 * opencc 目录下的 ocd2 词典也要落到 rime 目录，否则「简入繁出」要等进程重启后才生效。
 */
class OpenccFirstInstallTest {

    private val tmp: File = Files.createTempDirectory("opencc_first_install").toFile()
    private val assetsRoot = File(tmp, "assets")
    private val rimeDir = File(tmp, "rime")

    @After
    fun cleanup() {
        tmp.deleteRecursively()
    }

    private fun write(rel: String, text: String) {
        val f = File(assetsRoot, rel)
        f.parentFile!!.mkdirs()
        f.writeText(text)
    }

    /** 按 AssetManager 的约定：目录返回子项，文件 / 不存在返回空数组。 */
    private fun fakeContext(): Context {
        val assets = mock<AssetManager> {
            on { list(any()) } doAnswer { inv ->
                val f = File(assetsRoot, inv.getArgument<String>(0))
                if (f.isDirectory) f.list()!!.sortedArray() else emptyArray()
            }
            on { open(any()) } doAnswer { inv ->
                val f = File(assetsRoot, inv.getArgument<String>(0))
                if (!f.isFile) throw FileNotFoundException(f.path)
                FileInputStream(f)
            }
        }
        val prefs = SyncTestPreferences()
        val context = mock<Context> {
            on { getAssets() } doReturn assets
            on { getSharedPreferences(any(), any()) } doReturn prefs
        }
        whenever(context.applicationContext).thenReturn(context)
        return context
    }

    private fun runFreshInstallCopy(context: Context) {
        val m = RimeConfigHelper::class.java.getDeclaredMethod(
            "copyAssetsToRimeDir", Context::class.java, File::class.java,
        )
        m.isAccessible = true
        m.invoke(RimeConfigHelper, context, rimeDir)
    }

    @Test
    fun `全新目录全量复制后 opencc 的 ocd2 和文本词典都在`() {
        write("default.custom.yaml", "patch:\n  menu:\n    page_size: 20\n")
        write("rime/default.yaml", "schema_list:\n  - schema: rime_ice\n")
        write("rime/rime_ice.schema.yaml", "schema:\n  schema_id: rime_ice\n")
        write("rime/opencc/s2t.json", "{\"name\": \"s2t\"}\n")
        write("rime/opencc/STCharacters.txt", "汉\t漢\n")
        write("rime/opencc/STCharacters.ocd2", "ocd2-characters")
        write("rime/opencc/STPhrases.ocd2", "ocd2-phrases")
        write("rime/opencc/HKVariants.ocd2", "ocd2-hk")
        write("rime/opencc/LICENSE", "license text")
        rimeDir.mkdirs()
        assertFalse("前提：全新目录里还没有任何方案", File(rimeDir, "rime_ice.schema.yaml").exists())

        runFreshInstallCopy(fakeContext())

        assertTrue("应走全量复制：方案文件要在", File(rimeDir, "rime_ice.schema.yaml").isFile)
        val opencc = File(assetsRoot, "rime/opencc")
        val expected = opencc.listFiles()!!.filter { it.extension in setOf("json", "txt", "ocd2") }
        assertTrue("测试资产里要有 ocd2", expected.any { it.extension == "ocd2" })
        for (src in expected) {
            val dst = File(rimeDir, "opencc/${src.name}")
            assertTrue("全新安装后缺 opencc/${src.name}", dst.isFile)
            assertArrayEquals("opencc/${src.name} 内容要和 assets 一致", src.readBytes(), dst.readBytes())
        }
        assertFalse("说明文件不落进 rime 目录", File(rimeDir, "opencc/LICENSE").exists())
    }
}
