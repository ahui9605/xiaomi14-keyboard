package com.kingzcheung.xime.service

import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.clipboard.ClipboardRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.verifyNoMoreInteractions
import org.mockito.kotlin.whenever

class ClipboardCardPasteTest {
    private val service = mock<XimeInputMethodService>()
    private val manager = mock<ClipboardManager>()
    private val commit = ImeTextCommit(service)

    @Test
    fun repeatedTapsCommitEveryTimeWithoutReordering() {
        whenever(service.clipboardManager).thenReturn(manager)
        val item = ClipboardItem(id = 8, text = "第一段")
        repeat(2) { assertNull(commit.selectClipboardCard(item)) }
        verify(service, times(2)).clipboardRowUse = any<ClipboardRow.Dismissal>()
        verify(service, times(2)).commitPastedText(item.text)
        verify(service, never()).closeClipboardRow()
        verify(manager, times(2)).copyToSystemClipboard(item.text, fromPaste = true)
        verifyNoMoreInteractions(manager)
    }

    @Test
    fun copyAfterTapBeforeHideTriggersRowOnReopen() {
        whenever(service.clipboardManager).thenReturn(manager)
        val b = ClipboardItem(id = 8, text = "B")
        commit.selectClipboardCard(b)
        val use = argumentCaptor<ClipboardRow.Dismissal>()
        verify(service).clipboardRowUse = use.capture()

        val a = ClipboardItem(id = 9, text = "A", timestamp = use.firstValue.at + 1)
        val reopenedAt = a.timestamp + 1
        assertNull(ClipboardRow.latestTrigger(listOf(b), use.firstValue, reopenedAt))
        assertEquals(a, ClipboardRow.latestTrigger(listOf(b, a), use.firstValue, reopenedAt))
    }

    @Test
    fun extractedLinkDoesNotReplaceSourceOrCloseRow() {
        whenever(service.clipboardManager).thenReturn(manager)
        val link = ClipboardItem(id = 8, text = "https://example.com", isExtractedLink = true)
        assertNull(commit.selectClipboardCard(link))
        verify(service).commitPastedText(link.text)
        verify(service, never()).closeClipboardRow()
        verifyNoInteractions(manager)
    }
}
