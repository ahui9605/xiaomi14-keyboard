package com.kingzcheung.xime.rime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * BRO-482：冷启动两个线程同时初始化 rime 目录，互相踩出三个毛病——
 * 每次都跑增量维护、误删雾凇等内置文件、把 default.custom.yaml 写坏。
 */
class InitRaceGuardTest {

    // ---- 同时到达的初始化只真正跑一次 ----

    /** 先到的正在跑时后到的进来：先到的跑完前放后到的进门，返回两个调用各自的结果和真正跑的次数。 */
    private fun raceTwo(flight: SingleFlight<String>, ownerBlock: suspend () -> String): Triple<Result<String>, Result<String>, Int> {
        val runs = AtomicInteger()
        val ownerInside = CountDownLatch(1)
        val joinerEntered = CountDownLatch(1)
        var ownerResult: Result<String>? = null
        var joinerResult: Result<String>? = null
        var joined = false
        val owner = thread {
            ownerResult = runCatching {
                runBlocking {
                    flight.run {
                        runs.incrementAndGet()
                        ownerInside.countDown()
                        assertTrue(joinerEntered.await(5, TimeUnit.SECONDS))
                        Thread.sleep(200) // 让后到的走到排队那一步
                        ownerBlock()
                    }
                }
            }
        }
        assertTrue(ownerInside.await(5, TimeUnit.SECONDS))
        val joiner = thread {
            joinerEntered.countDown()
            joinerResult = runCatching {
                runBlocking {
                    flight.run(onJoin = { joined = true }) {
                        runs.incrementAndGet()
                        "second"
                    }
                }
            }
        }
        owner.join(10_000)
        joiner.join(10_000)
        assertEquals("并入与否要和是否真的跑一致", joined, runs.get() == 1)
        return Triple(ownerResult!!, joinerResult!!, runs.get())
    }

    @Test
    fun concurrentCallsRunBlockOnce() {
        val (owner, joiner, runs) = raceTwo(SingleFlight()) { "done" }
        assertEquals("同时到达的两次调用只该真正跑一次", 1, runs)
        assertEquals("done", owner.getOrThrow())
        assertEquals("后到的直接用先到的结果", "done", joiner.getOrThrow())
    }

    @Test
    fun joinerRunsItselfWhenOwnerFails() {
        val (owner, joiner, runs) = raceTwo(SingleFlight()) { throw IllegalStateException("boom") }
        assertEquals("boom", owner.exceptionOrNull()?.message)
        assertEquals("先到的失败了，后到的要自己跑一遍", "second", joiner.getOrThrow())
        assertEquals(2, runs)
    }

    @Test
    fun laterCallRunsAgainAfterCompletion() = runBlocking {
        val flight = SingleFlight<Int>()
        val runs = AtomicInteger()
        assertEquals(1, flight.run { runs.incrementAndGet() })
        assertEquals(2, flight.run { runs.incrementAndGet() })
    }

    @Test
    fun failureIsClearedSoNextCallRetries() = runBlocking {
        val flight = SingleFlight<Int>()
        try {
            flight.run { throw IllegalStateException("boom") }
            fail("应抛出异常")
        } catch (e: IllegalStateException) {
            assertEquals("boom", e.message)
        }
        assertEquals(7, flight.run { 7 })
    }

    // ---- assets 清单读不全时不误删 ----

    private val incompleteAssets = setOf(
        // 实测并发时清单少了一大截：雾凇本身不在里面，但同包（RIME_ICE）的 melt_eng 还在。
        // 有它，「整包下架、不碰」那条就挡不住雾凇文件，只能靠删前再问 assets 保住。
        "melt_eng.schema.yaml",
        "t9.schema.yaml",
        "t9_pinyin.schema.yaml",
        "wubi86.schema.yaml",
    )

    @Test
    fun incompleteAssetListDoesNotDeleteShippedFiles() {
        val shipped = setOf("rime_ice.schema.yaml", "rime_ice.dict.yaml")
        val names = listOf("rime_ice.schema.yaml", "rime_ice.dict.yaml", "pinyin_simp.schema.yaml", "wanxiang.schema.yaml")
        val doomed = RimeConfigHelper.obsoleteBuiltinFilesToRemove(names, incompleteAssets, emptySet()) { it in shipped }
        assertFalse("包里还有雾凇方案，不能删", "rime_ice.schema.yaml" in doomed)
        assertFalse("包里还有雾凇词库，不能删", "rime_ice.dict.yaml" in doomed)
        assertFalse("第三方方案不能删", "wanxiang.schema.yaml" in doomed)
        assertEquals("真下架的照样清理", listOf("pinyin_simp.schema.yaml"), doomed)
    }

    @Test
    fun assetCheckIsOnlyAskedForDeletionCandidates() {
        val asked = mutableListOf<String>()
        RimeConfigHelper.obsoleteBuiltinFilesToRemove(
            listOf("rime_ice.schema.yaml", "wanxiang.schema.yaml"),
            setOf("rime_ice.schema.yaml", "t9.schema.yaml"),
            emptySet(),
        ) { asked += it; false }
        assertTrue("清单里有的、第三方的都不用再问 assets", asked.isEmpty())
    }

    // ---- 补方案列表补在 schema_list 下面，不再写坏文件 ----

    @Test
    fun refillGoesUnderHeaderNotFileEnd() {
        val kept = listOf("patch:", "  schema_list:", "", "  menu:", "    page_size: 50", "  recognizer:", "    patterns:")
        val out = RimeConfigHelper.refillSchemaListLines(kept, "\n", listOf("wubi86", "t9_pinyin"))
        assertEquals(
            listOf("patch:", "  schema_list:", "    - schema: wubi86\n    - schema: t9_pinyin", "", "  menu:",
                "    page_size: 50", "  recognizer:", "    patterns:"),
            out,
        )
    }

    // ---- 覆盖安装自愈：认出旧版写坏的 default.custom.yaml ----

    private val brokenCustom = """
        |patch:
        |  # BRO-465：全新安装默认只启用雾凇
        |  schema_list:
        |
        |  # Menu
        |  menu:
        |    page_size: 50
        |  recognizer:
        |    patterns:
        |      email: "^[-_.0-9A-Za-z]+@.*${'$'}"
        |
        |    - schema: wubi86
        |    - schema: t9_pinyin""".trimMargin()

    @Test
    fun brokenCustomIsRepairedToDefaults() {
        val fixed = RimeConfigHelper.repairDefaultCustomText(brokenCustom, listOf("rime_ice"))!!
        assertEquals(
            """
            |patch:
            |  # BRO-465：全新安装默认只启用雾凇
            |  schema_list:
            |    - schema: rime_ice
            |
            |  # Menu
            |  menu:
            |    page_size: 50
            |  recognizer:
            |    patterns:
            |      email: "^[-_.0-9A-Za-z]+@.*${'$'}"
            |
            |    - schema: wubi86
            |    - schema: t9_pinyin""".trimMargin(),
            fixed,
        )
        assertNull("修好之后再跑一次不该再改", RimeConfigHelper.repairDefaultCustomText(fixed, listOf("rime_ice")))
    }

    @Test
    fun healthyCustomIsLeftAlone() {
        val ok = "patch:\n  schema_list:\n    - schema: wubi86\n    - schema: rime_ice\n  menu:\n    page_size: 50\n"
        assertNull("用户自己选的方案（没雾凇也算）不能被改", RimeConfigHelper.repairDefaultCustomText(ok, listOf("rime_ice")))
        assertNull("没有 schema_list 块不归这里管", RimeConfigHelper.repairDefaultCustomText("patch:\n  menu:\n", listOf("rime_ice")))
    }

    @Test
    fun crlfIsPreserved() {
        val fixed = RimeConfigHelper.repairDefaultCustomText(brokenCustom.replace("\n", "\r\n"), listOf("rime_ice"))!!
        assertFalse(fixed.replace("\r\n", "").contains("\n"))
        assertTrue(fixed.contains("schema_list:\r\n    - schema: rime_ice\r\n"))
    }

    // ---- default.yaml 一次写成，内容没变就不写（不再触发维护） ----

    @Test
    fun composedDefaultYamlCarriesEnabledList() {
        val builtin = "config_version: \"1\"\nschema_list:\n  - schema: rime_ice\n  - schema: wubi86\nmenu:\n  page_size: 5\n"
        assertEquals(
            "config_version: \"1\"\nschema_list:\n  - schema: rime_ice\nmenu:\n  page_size: 5\n",
            RimeConfigHelper.composeDefaultYaml(builtin, listOf("rime_ice")),
        )
        assertEquals("启用列表为空时保持内置版", builtin, RimeConfigHelper.composeDefaultYaml(builtin, emptyList()))
    }

    @Test
    fun unchangedContentIsNotRewritten() {
        val dir = Files.createTempDirectory("bro482").toFile()
        try {
            val f = File(dir, "default.yaml")
            assertTrue("文件不存在时要写", RimeConfigHelper.writeTextIfChanged(f, "a: 1\n"))
            f.setLastModified(1_000_000L)
            assertFalse("内容一样不写", RimeConfigHelper.writeTextIfChanged(f, "a: 1\n"))
            assertEquals("没写就不动修改时间（librime 增量按时间戳判断）", 1_000_000L, f.lastModified())
            assertTrue("内容变了要写", RimeConfigHelper.writeTextIfChanged(f, "a: 2\n"))
            assertEquals("a: 2\n", f.readText())
            assertEquals("临时文件不留下", listOf("default.yaml"), dir.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }
}
