package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.service.ExpandedCandidatePager

/**
 * 候选展开页的纯规则（可 JVM 单测）。
 *
 * 这些条件原先分别写在服务层与键盘视图里，容易改一处漏一处；
 * 收敛到此处后，收起/数据源切换只有一个事实来源。
 */
object CandidatePageRules {

    /**
     * 展开页宽度基准：悬浮模式固定按卡片宽（卡片渲染在父容器内）；
     * 否则优先用实测宽（收窄/分屏），首帧尚未测量时回退屏宽。
     */
    fun expandedPageWidthDp(
        isFloating: Boolean,
        cardWidthDp: Int,
        measuredWidthDp: Int,
        screenWidthDp: Int,
    ): Int = when {
        isFloating -> cardWidthDp.coerceAtLeast(1)
        measuredWidthDp > 0 -> measuredWidthDp
        else -> screenWidthDp
    }

    /** 悬浮模式页高有限：右栏 4 键等分压缩（与横屏同款）。 */
    fun rightRailEqualSplit(isFloating: Boolean): Boolean = isFloating

    /**
     * 网格列数：扣除左右栏与内边距后按可用宽度估算。
     *
     * 注释占宽明显（每个候选多挂一行小字），开启时压到 3~4 列；
     * 关闭时手机 4~5 列、平板最多 6 列，避免过密或过疏。
     */
    fun gridColumnsFor(
        pageWidthDp: Int,
        showComments: Boolean,
        singleCharOnly: Boolean = false,
    ): Int {
        val available = (pageWidthDp - 100f).coerceAtLeast(160f)
        // 单字筛选：字宽需求小（约 42dp 一格），手机上正好一行 6 个；
        // 悬浮窄卡片放不下 6 个时退到 4 个。
        if (singleCharOnly) return (available / 42f).toInt().coerceIn(4, 6)
        val columns = if (showComments) available / 110f else available / 90f
        return columns.toInt().coerceIn(if (showComments) 3 else 4, if (showComments) 4 else 5)
    }

    /** 展开态且已有全量候选时，候选栏与展开页都切换到全量数据源。 */
    fun usesExpandedData(expanded: Boolean, expandedCount: Int): Boolean =
        expanded && expandedCount > 0

    /**
     * 选词结束后自动收起。
     *
     * 长句逐字选择时，最后一个字选完候选就用完了，此时才冒出「智能推测」
     * 联想候选——展开页应当立刻折叠，把位置让给下面的联想栏；
     * 只要还有待选候选就保持展开，不打断连续选字。
     */
    fun shouldAutoCollapse(
        expanded: Boolean,
        candidateCount: Int,
        @Suppress("UNUSED_PARAMETER") associationCount: Int = 0,
    ): Boolean = expanded && candidateCount == 0

    /**
     * 展开态候选栏条目：单字筛选只保留单字，且始终携带原始全局索引
     * （点选/长按要用它换算回全量列表位置）。
     */
    fun railItems(
        expandedData: Boolean,
        singleCharOnly: Boolean,
        all: List<RimeCandidate>,
    ): List<Pair<Int, RimeCandidate>> {
        if (!expandedData) return emptyList()
        return all.withIndex()
            .filter { !singleCharOnly || it.value.text.length == 1 }
            .map { it.index to it.value }
    }

    /** 右栏一个按键槽位：页内像素坐标（左上角 + 尺寸）。 */
    data class RailSlot(val kind: Kind, val x: Float, val y: Float, val width: Float, val height: Float) {
        enum class Kind { DELETE, PAGE_UP, PAGE_DOWN, ENTER }
    }

    /**
     * 右栏槽位：删除键落在主键盘退格键的实测矩形上，其余三键在剩余空间内分布。
     *
     * 各布局行数不同（26 键退格在第 3 行共 4 行，14/17/18 键在最底行），
     * 所以只能按实测矩形摆，不能按权重推算。删除键下方放得下就把回车放下面
     * （对齐键盘底行的回车位置），放不下时三键都排在删除键上方。
     */
    fun rightRailSlots(
        deleteLeft: Float,
        deleteTop: Float,
        deleteWidth: Float,
        deleteHeight: Float,
        pageHeight: Float,
        gap: Float,
        minKeyHeight: Float,
    ): List<RailSlot> {
        if (deleteWidth <= 0f || deleteHeight <= 0f || pageHeight <= 0f) return emptyList()
        val below = (pageHeight - (deleteTop + deleteHeight)).coerceAtLeast(0f)
        val above = deleteTop.coerceAtLeast(0f)
        val enterBelow = below >= deleteHeight * 0.75f
        val stacked = if (enterBelow) 2 else 3
        val keyHeight = ((above - gap * (stacked - 1)) / stacked)
            .coerceIn(minKeyHeight.coerceAtMost(deleteHeight), deleteHeight)
        val blockHeight = keyHeight * stacked + gap * (stacked - 1)
        val start = ((above - blockHeight) / 2f).coerceAtLeast(0f)

        val out = ArrayList<RailSlot>(4)
        out += RailSlot(RailSlot.Kind.DELETE, deleteLeft, deleteTop, deleteWidth, deleteHeight)
        val order = if (enterBelow) {
            listOf(RailSlot.Kind.PAGE_UP, RailSlot.Kind.PAGE_DOWN)
        } else {
            listOf(RailSlot.Kind.PAGE_UP, RailSlot.Kind.PAGE_DOWN, RailSlot.Kind.ENTER)
        }
        order.forEachIndexed { i, kind ->
            out += RailSlot(kind, deleteLeft, start + i * (keyHeight + gap), deleteWidth, keyHeight)
        }
        if (enterBelow) {
            val h = keyHeight.coerceAtMost(below - gap)
            if (h > 0f) {
                out += RailSlot(RailSlot.Kind.ENTER, deleteLeft, deleteTop + deleteHeight + gap, deleteWidth, h)
            }
        }
        return out
    }
}
