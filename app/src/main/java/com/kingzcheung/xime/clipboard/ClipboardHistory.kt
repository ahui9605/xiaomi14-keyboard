package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.clipboard.db.ClipboardDao
import com.kingzcheung.xime.clipboard.db.ClipboardEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 置顶在前，同一毫秒用 id 定序。链接页的游标指向原文，不拆开同一条的链接。 */
internal class ClipboardHistory(
    private val dao: ClipboardDao,
    private val convert: (ClipboardEntry) -> ClipboardItem,
) {
    val changes get() = dao.observeRecent()
    val count get() = dao.observeCount()

    suspend fun page(anchor: ClipboardItem?, newer: Boolean, links: Boolean): List<ClipboardItem> =
        withContext(Dispatchers.Default) {
            val result = mutableListOf<ClipboardItem>()
            var cursor = anchor
            var pinned = anchor?.isPinned ?: !newer
            val edge = if (newer) Long.MIN_VALUE else Long.MAX_VALUE
            while (result.size < PAGE_SIZE) {
                val stamp = cursor?.timestamp ?: edge
                val id = cursor?.id ?: edge
                val n = PAGE_SIZE - result.size
                val rows = if (newer) dao.newer(pinned, stamp, id, links, n)
                    else dao.older(pinned, stamp, id, links, n)
                for (row in rows) {
                    val item = convert(row)
                    if (links) {
                        val urls = ClipboardLinkExtractor.extract(item.text)
                        for (url in if (newer) urls.asReversed() else urls) {
                            result.add(item.copy(text = url, isExtractedLink = true))
                        }
                    } else result.add(item)
                }
                if (rows.size == n) {
                    cursor = convert(rows.last())
                } else {
                    if (pinned == newer) break
                    pinned = newer
                    cursor = null
                }
            }
            if (newer) result.reverse()
            result
        }

    companion object {
        const val PAGE_SIZE = 50
    }
}

/** 最多驻留五页。网格用稳定键保住可见行，反向预取时补回释放的页。 */
internal data class HistoryWindow(
    val pages: List<List<ClipboardItem>> = emptyList(),
    val atStart: Boolean = true,
    val atEnd: Boolean = false,
) {
    // 翻页与数据库更新可能交错，同一原文的同一链接只给网格一个稳定键。
    val items = pages.flatten().distinctBy { it.id to if (it.isExtractedLink) it.text else null }

    fun extend(page: List<ClipboardItem>, newer: Boolean): HistoryWindow {
        val full = page.size >= ClipboardHistory.PAGE_SIZE
        if (page.isEmpty()) return if (newer) copy(atStart = true) else copy(atEnd = true)
        val all = if (newer) listOf(page) + pages else pages + listOf(page)
        return if (newer) HistoryWindow(all.take(5), !full, atEnd && all.size <= 5)
            else HistoryWindow(all.takeLast(5), atStart && all.size <= 5, !full)
    }
}
