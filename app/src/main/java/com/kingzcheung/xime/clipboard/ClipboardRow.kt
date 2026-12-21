package com.kingzcheung.xime.clipboard

/** 未使用、未收起的新条目触发展开，卡片包含完整历史。 */
internal object ClipboardRow {
    val order = compareByDescending<ClipboardItem> { it.timestamp }.thenByDescending { kotlin.math.abs(it.id) }

    data class Dismissal(val at: Long = 0, val mediaId: Long = 0)

    // 首次升级没有旧相册 ID 可比，同秒内早于初始化的图片也按历史处理。
    fun initialDismissal(saved: Dismissal, now: Long) =
        if (saved.at == 0L) Dismissal(now, Long.MAX_VALUE) else saved

    fun shouldDismissOnInput(pending: Boolean, key: String = "", committed: String = "") =
        pending && (key.length == 1 || key == "space" || committed.isNotEmpty())

    // 切中英、进出 ?123 面板会重建候选栏，但不算收起：正在显示、未收起且没开始编码时原样保留。
    fun keepsOnRebuild(switchingLanguage: Boolean, showing: Boolean, pending: Boolean, composing: Boolean) =
        switchingLanguage && showing && pending && !composing

    // 计算器没在算时清掉它留下的候选；剪贴板一排不是计算结果，不跟着清。
    fun calculatorClearsCandidates(hasCandidates: Boolean, calculatorActive: Boolean, showingRow: Boolean) =
        hasCandidates && !calculatorActive && !showingRow

    fun dismissal(media: List<ClipboardItem>, now: Long) =
        Dismissal(now, media.maxOfOrNull { -it.id } ?: 0L)

    // 只合并相册仍可见的条目，避免已删除或已关闭类别的记录重新出现。
    fun applyUsage(media: List<ClipboardItem>, usedAt: (Long) -> Long): List<ClipboardItem> =
        media.map { item ->
            val used = usedAt(item.id)
            if (used > 0 && used >= item.timestamp) item.copy(timestamp = used, consumed = true) else item
        }.sortedWith(order)

    fun latestTrigger(items: List<ClipboardItem>, dismissed: Dismissal, now: Long): ClipboardItem? =
        items.firstOrNull {
            // DATE_ADDED 只有秒精度，收起后同一秒的新截图仍需提示。
            val newer = it.timestamp > dismissed.at ||
                (it.mediaUri != null && it.timestamp / 1000 == dismissed.at / 1000 && -it.id > dismissed.mediaId)
            newer && !it.consumed && it.timestamp <= now
        }

    fun cards(items: List<ClipboardItem>, extractLinks: Boolean): List<ClipboardItem> =
        ClipboardLinkExtractor.candidates(items, extractLinks)
}
