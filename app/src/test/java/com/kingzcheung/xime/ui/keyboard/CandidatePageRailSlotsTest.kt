package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 右栏删除键与主键盘退格键同位置。
 *
 * 回归点：展开页右栏此前是固定 46dp 方块、贴着右栏顶部，而主键盘退格键
 * 随布局变化（26 键在第 3 行共 4 行、14/17/18 键在最底行），展开后按键会跳位。
 * 现在删除键直接落在实测矩形上。
 */
class CandidatePageRailSlotsTest {

    private fun slots(
        top: Float,
        height: Float = 150f,
        pageHeight: Float = 900f,
    ) = CandidatePageRules.rightRailSlots(
        deleteLeft = 800f,
        deleteTop = top,
        deleteWidth = 120f,
        deleteHeight = height,
        pageHeight = pageHeight,
        gap = 8f,
        minKeyHeight = 60f,
    )

    private fun CandidatePageRules.RailSlot.overlaps(other: CandidatePageRules.RailSlot): Boolean {
        val xOverlap = x < other.x + other.width && other.x < x + width
        val yOverlap = y < other.y + other.height && other.y < y + height
        return xOverlap && yOverlap
    }

    @Test
    fun `删除键落在实测矩形上`() {
        val delete = slots(top = 450f).first { it.kind == CandidatePageRules.RailSlot.Kind.DELETE }
        assertEquals(800f, delete.x, 0.01f)
        assertEquals(450f, delete.y, 0.01f)
        assertEquals(120f, delete.width, 0.01f)
        assertEquals(150f, delete.height, 0.01f)
    }

    @Test
    fun `键盘底部行的退格键把回车留在下方`() {
        // 14/17/18 键：退格在最底行，下方放不下 → 三键都排在删除键上方
        val out = slots(top = 700f, pageHeight = 900f)
        assertEquals(4, out.size)
        val enter = out.first { it.kind == CandidatePageRules.RailSlot.Kind.ENTER }
        assertTrue("回车不应压到删除键上", enter.y + enter.height <= 700f)
    }

    @Test
    fun `有下方空间时回车排到删除键下面`() {
        // 26 键：退格在第 3 行，下面还有底行 → 回车对齐底行
        val out = slots(top = 500f, pageHeight = 1000f)
        val enter = out.first { it.kind == CandidatePageRules.RailSlot.Kind.ENTER }
        assertTrue("回车应在删除键下方", enter.y >= 500f + 150f)
    }

    @Test
    fun `四个槽位互不重叠`() {
        listOf(450f, 700f).forEach { top ->
            val out = slots(top = top)
            for (i in out.indices) for (j in i + 1 until out.size) {
                assertTrue(
                    "槽位重叠：${out[i]} / ${out[j]}",
                    !out[i].overlaps(out[j]),
                )
            }
        }
    }

    @Test
    fun `尺寸非法时返回空表`() {
        val out = CandidatePageRules.rightRailSlots(
            deleteLeft = 0f, deleteTop = 0f, deleteWidth = 0f,
            deleteHeight = 0f, pageHeight = 900f, gap = 8f, minKeyHeight = 60f,
        )
        assertTrue(out.isEmpty())
    }
}
