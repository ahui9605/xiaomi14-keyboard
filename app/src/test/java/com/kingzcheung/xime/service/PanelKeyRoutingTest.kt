package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 快捷发送表单 / 工具面板输入框的按键路由。
 * 模拟：keyJobs = 单线程执行器（同真实的 key-process，FIFO）；引擎编码 = engineInput；
 * 候选栏状态故意一直不刷新（最坏情况：前面的字母处理完了，界面还没来得及更新）。
 */
class PanelKeyRoutingTest {

    @Test
    fun `工具面板里退格、空格、单个字符都排队，回车和其他功能键不在这里排`() {
        listOf("delete", "space", "a", "Z", "1", ",", "。").forEach {
            assertTrue(it, PanelKeyRouting.queuedInToolPanel(it))
        }
        listOf("enter", "shift", "clear_all", "ime_switch").forEach {
            assertFalse(it, PanelKeyRouting.queuedInToolPanel(it))
        }
    }

    @Test
    fun `组合态以引擎编码为准，界面没刷新也算在组合`() {
        assertTrue(PanelKeyRouting.hasComposition("nihao", uiComposing = false, uiInput = ""))
        assertTrue(PanelKeyRouting.hasComposition("", uiComposing = true, uiInput = ""))
        assertTrue(PanelKeyRouting.hasComposition("", uiComposing = false, uiInput = "n"))
        assertFalse(PanelKeyRouting.hasComposition("", uiComposing = false, uiInput = ""))
    }

    /** 引擎正忙（字母还在 keyJobs 里排着）时按退格：退格排在字母后面，删的是编码最后一个字母，输入框文字不动、不丢键。 */
    @Test
    fun `字母排队中来退格，退格排在后面执行`() {
        repeat(20) {
            val keyJobs = Executors.newSingleThreadExecutor()
            var engineInput = ""
            var fieldText = "原文"
            val uiComposing = false // 候选栏一直没刷新
            try {
                // 主线程连按 n i h a o 退格：每个键都只排队，不在主线程碰引擎
                "nihao".forEach { ch ->
                    keyJobs.execute {
                        Thread.sleep(3) // 引擎处理一个字母要几毫秒，退格到达时字母多半还没处理完
                        engineInput += ch
                    }
                }
                keyJobs.execute {
                    if (PanelKeyRouting.hasComposition(engineInput, uiComposing, "")) {
                        engineInput = engineInput.dropLast(1)
                    } else {
                        fieldText = fieldText.dropLast(1)
                    }
                }
                keyJobs.shutdown()
                assertTrue(keyJobs.awaitTermination(5, TimeUnit.SECONDS))
                assertEquals("niha", engineInput)
                assertEquals("原文", fieldText)
            } finally {
                keyJobs.shutdownNow()
            }
        }
    }

    /** 没在组合时，排队的退格删输入框文字；排在它前面的字符先上框，退格删的就是刚上框的那个。 */
    @Test
    fun `没在组合时字符和退格按到达顺序作用到输入框`() {
        val keyJobs = Executors.newSingleThreadExecutor()
        var fieldText = ""
        try {
            listOf("a", "b", "delete", "c").forEach { key ->
                keyJobs.execute {
                    Thread.sleep(2)
                    fieldText = if (key == "delete") {
                        check(!PanelKeyRouting.hasComposition("", false, ""))
                        fieldText.dropLast(1)
                    } else {
                        fieldText + key
                    }
                }
            }
            keyJobs.shutdown()
            assertTrue(keyJobs.awaitTermination(5, TimeUnit.SECONDS))
            assertEquals("ac", fieldText)
        } finally {
            keyJobs.shutdownNow()
        }
    }
}
