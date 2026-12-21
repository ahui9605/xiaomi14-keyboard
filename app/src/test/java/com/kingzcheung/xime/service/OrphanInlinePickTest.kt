package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 遗留行内拼音挑选（BRO-518 返工 1）：同 App、同 fieldId、光标在末尾的几条里
 * 从新到旧逐条比文字，第一条对得上的才删。
 */
class OrphanInlinePickTest {

    private val pkg = "org.chromium.webview_shell"

    private fun orphan(text: String, end: Int, fieldId: Int = 7, p: String = pkg) =
        OrphanInline(p, fieldId, text, end, 0L)

    /** 模拟光标前的文字（光标在末尾） */
    private fun before(field: String): (Int) -> String? = { n -> field.takeLast(n) }

    @Test
    fun sameEndDifferentText_picksTheOneMatchingText() {
        // 网页 A 框打 nihao、B 框打 haode，两段 end 都是 6、fieldId 相同；回到 A
        val a = orphan("ni hao", 6)
        val b = orphan("hao de", 6)
        val picked = pickOrphanInline(listOf(a, b), pkg, 7, 6, 6, before("ni hao"))
        assertSame(a, picked)
    }

    @Test
    fun sameEndDifferentText_backToB_picksB() {
        val a = orphan("ni hao", 6)
        val b = orphan("hao de", 6)
        assertSame(b, pickOrphanInline(listOf(a, b), pkg, 7, 6, 6, before("hao de")))
    }

    @Test
    fun noneMatchesText_returnsNull() {
        val a = orphan("ni hao", 6)
        val b = orphan("hao de", 6)
        assertNull(pickOrphanInline(listOf(a, b), pkg, 7, 6, 6, before("你好吗啊啊")))
    }

    @Test
    fun differentLengths_eachComparedWithItsOwnLength() {
        // 新的那条更短、对不上；旧的那条长度不同、对得上
        val a = orphan("wo bu", 5)
        val b = orphan("ma", 5)
        assertSame(a, pickOrphanInline(listOf(a, b), pkg, 7, 5, 5, before("wo bu")))
    }

    @Test
    fun bothMatch_newestWins() {
        val old = orphan("ni", 2)
        val new = orphan("ni", 2)
        assertSame(new, pickOrphanInline(listOf(old, new), pkg, 7, 2, 2, before("ni")))
    }

    @Test
    fun single_matches_picked() {
        val a = orphan("ni hao", 6)
        assertSame(a, pickOrphanInline(listOf(a), pkg, 7, 6, 6, before("ni hao")))
    }

    @Test
    fun single_textDiffers_null() {
        val a = orphan("ni hao", 6)
        assertNull(pickOrphanInline(listOf(a), pkg, 7, 6, 6, before("你好")))
    }

    @Test
    fun single_cursorNotAtEnd_null() {
        val a = orphan("ni hao", 6)
        assertNull(pickOrphanInline(listOf(a), pkg, 7, 3, 3, before("ni hao")))
    }

    @Test
    fun single_selectionNotCollapsed_null() {
        val a = orphan("ni hao", 6)
        assertNull(pickOrphanInline(listOf(a), pkg, 7, 0, 6, before("ni hao")))
    }

    @Test
    fun single_otherPackageOrField_null() {
        val a = orphan("ni hao", 6)
        assertNull(pickOrphanInline(listOf(a), "com.other", 7, 6, 6, before("ni hao")))
        assertNull(pickOrphanInline(listOf(a), pkg, 8, 6, 6, before("ni hao")))
    }

    @Test
    fun readFails_null() {
        val a = orphan("ni hao", 6)
        assertNull(pickOrphanInline(listOf(a), pkg, 7, 6, 6) { null })
    }

    @Test
    fun noCandidate_doesNotReadText() {
        var reads = 0
        val a = orphan("ni hao", 6)
        assertNull(pickOrphanInline(listOf(a), pkg, 7, 4, 4) { reads++; "x" })
        assertEquals(0, reads)
    }
}
