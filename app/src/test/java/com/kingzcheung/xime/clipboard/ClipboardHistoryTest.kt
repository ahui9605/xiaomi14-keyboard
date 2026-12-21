package com.kingzcheung.xime.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.kingzcheung.xime.clipboard.db.ClipboardDao
import com.kingzcheung.xime.clipboard.db.ClipboardEntry
import kotlinx.coroutines.runBlocking
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class ClipboardHistoryTest {
    private fun page(n: Int) = (1..50).map {
        ClipboardItem(id = (50L * n + it), text = "第$n 页 $it", timestamp = 1234L)
    }

    @Test
    fun `滑到第六页释放第一页且可以反向补回`() {
        var window = HistoryWindow()
        for (i in 0..5) window = window.extend(page(i), false)
        assertEquals(250, window.items.size)
        assertEquals(51L, window.items.first().id)
        assertFalse(window.atStart)
        window = window.extend(emptyList(), false)
        assertTrue(window.atEnd)
        window = window.extend(page(0), true).extend(emptyList(), true)
        assertTrue(window.atStart)
        assertFalse(window.atEnd)
        assertEquals((1L..250L).toList(), window.items.map { it.id })
    }

    @Test
    fun `空库和不足一页都已到底`() {
        assertTrue(HistoryWindow().extend(emptyList(), false).atEnd)
        val window = HistoryWindow().extend(page(0).take(10), false)
        assertTrue(window.atStart && window.atEnd)
        assertEquals(10, window.items.size)
    }

    @Test
    fun `不限不查不删，有限档只删除超额批次`() = runBlocking {
        val dao = Mockito.mock(ClipboardDao::class.java, Mockito.CALLS_REAL_METHODS)
        assertTrue(dao.trimBatch(0).isEmpty())
        verify(dao, never()).overflow(any())
        verify(dao, never()).deleteClipboardByIds(any())
        val rows = listOf(ClipboardEntry(id = 7, text = "旧文字"),
            ClipboardEntry(id = 8, text = "", type = "image"))
        whenever(dao.overflow(500)).thenReturn(rows)
        assertEquals(rows, dao.trimBatch(500))
        verify(dao).deleteClipboardByIds(listOf(7L, 8L))
    }

    @Test
    fun `跨置顶分界双向读取，同一原文多个链接保持顺序`() = runBlocking {
        val dao = Mockito.mock(ClipboardDao::class.java)
        val pinned = ClipboardEntry(id = 1, text = "https://a.org https://b.org", isPinned = true)
        val normal = ClipboardEntry(id = 2, text = "https://c.org")
        whenever(dao.older(true, Long.MAX_VALUE, Long.MAX_VALUE, true, 50)).thenReturn(listOf(pinned))
        whenever(dao.older(false, Long.MAX_VALUE, Long.MAX_VALUE, true, 48)).thenReturn(listOf(normal))
        whenever(dao.newer(false, Long.MIN_VALUE, Long.MIN_VALUE, true, 50)).thenReturn(listOf(normal))
        whenever(dao.newer(true, Long.MIN_VALUE, Long.MIN_VALUE, true, 49)).thenReturn(listOf(pinned))
        val history = ClipboardHistory(dao) {
            ClipboardItem(id = it.id, text = it.text, isPinned = it.isPinned)
        }
        for (newer in listOf(false, true)) {
            val page = history.page(null, newer, true)
            assertEquals(listOf(1L, 1L, 2L), page.map { it.id })
            assertEquals(listOf("https://a.org", "https://b.org", "https://c.org"), page.map { it.text })
        }
    }
}
