/*
 * 键位和坐标变换自写（BRO-467，2026-12-17）。
 * 三排触点校正 Y / 半径摘自 HeliBoard 4.2 res/values/touch-position-correction.xml 的
 * touch_position_correction_data_holo（Copyright (C) 2011 The Android Open Source Project，
 * SPDX-License-Identifier: Apache-2.0），改写为数组。
 */
package com.kingzcheung.xime.service.english

import com.android.inputmethod.keyboard.ProximityInfo
import com.kingzcheung.xime.correction.english.Geometry
import com.kingzcheung.xime.correction.english.KeyRect
import com.kingzcheung.xime.correction.english.Tap
import kotlin.math.floor
import com.kingzcheung.xime.correction.english.EnglishTapSample

data class GeometrySnapshot(
    val geometry: Geometry, val originX: Float, val originY: Float, val placementId: Long, val layoutGeneration: Long,
)

/**
 * 英文字母键的实测键位 → [Geometry] → [ProximityInfo]。
 *
 * 键盘渲染时每个英文字母键把自己在根布局里的矩形报给 [reportKey]；[snapshot] 以这些键的
 * 外接矩形左上角为原点（英文键区，不含工具栏、候选栏），x 向右、y 向下，单位 px。
 * 键矩形用视觉键帽（整格按 KeyButton 视觉 padding 缩进），命中区用整格（KeyButton 整格都响应点击）。
 * 只在主线程写、读快照时整体复制，不可变快照交给后台。
 */
object XimeKeyboardGeometry {
    // HeliBoard touch_position_correction_data_holo：三排的 Y 偏移和半径（X 在 4.2 已作废）
    private val CORRECTION_Y = floatArrayOf(-0.0005677f, 0.0381731f, 0.0880847f)
    private val CORRECTION_R = floatArrayOf(0.1577026f, 0.1529972f, 0.1522819f)
    private const val GRID_WIDTH = 32
    private const val GRID_HEIGHT = 16

    private data class RootRect(
        val left: Float, val top: Float, val right: Float, val bottom: Float,
        val insetX: Float, val insetY: Float,
    )

    private val keys = HashMap<Int, RootRect>()
    @Volatile private var current: GeometrySnapshot? = null
    @Volatile var onComplete: (() -> Unit)? = null
    private var generation = 0L

    fun currentSnapshot() = current
    fun snapshot() = current?.geometry

    @Synchronized
    fun beginLayout(): Long {
        keys.clear()
        return ++generation
    }

    @Synchronized
    fun reportKey(
        generation: Long, codePoint: Int, left: Float, top: Float, right: Float, bottom: Float,
        insetX: Float = 0f, insetY: Float = 0f,
    ) {
        if (generation != this.generation || codePoint !in 'a'.code..'z'.code ||
            !listOf(left, top, right, bottom, insetX, insetY).all { it.isFinite() } ||
            right <= left || bottom <= top
        ) return
        keys[codePoint] = RootRect(left, top, right, bottom, insetX.coerceAtLeast(0f), insetY.coerceAtLeast(0f))
    }

    @Synchronized
    fun finishLayout(generation: Long) {
        if (generation != this.generation || current?.layoutGeneration == generation || keys.size != 26) return
        val minL = keys.values.minOf { it.left }
        val minT = keys.values.minOf { it.top }
        val maxR = keys.values.maxOf { it.right }
        val maxB = keys.values.maxOf { it.bottom }
        // 按上沿分行（同一行的键上沿相同，取整后比较）
        val rowTops = keys.values.map { Math.round(it.top) }.distinct().sorted()
        val rects = keys.entries.sortedBy { it.key }.map { (cp, r) ->
            val l = Math.round(r.left - minL)
            val t = Math.round(r.top - minT)
            val rr = Math.round(r.right - minL)
            val b = Math.round(r.bottom - minT)
            // 键帽 = 整格缩进；缩进大到没剩宽高就退回整格
            val cl = Math.round(r.left + r.insetX - minL)
            val ct = Math.round(r.top + r.insetY - minT)
            val cr = Math.round(r.right - r.insetX - minL)
            val cb = Math.round(r.bottom - r.insetY - minT)
            if (cr > cl && cb > ct) KeyRect(cp, cl, ct, cr, cb, l, t, rr, b, rowTops.indexOf(Math.round(r.top)))
            else KeyRect(cp, l, t, rr, b, l, t, rr, b, rowTops.indexOf(Math.round(r.top)))
        }
        // 最常见键距 = 命中区（整格，含空隙）的众数，和 HeliBoard 的 mostCommonKeyWidth / Height 同口径
        val widths = rects.map { it.hitRight - it.hitLeft }.groupingBy { it }.eachCount()
        val heights = rects.map { it.hitBottom - it.hitTop }.groupingBy { it }.eachCount()
        val pitchX = widths.maxByOrNull { it.value }!!.key
        val pitchY = heights.maxByOrNull { it.value }!!.key
        val width = Math.round(maxR - minL)
        val height = Math.round(maxB - minT)
        if (rowTops.size != 3 || pitchX <= 0 || pitchY <= 0) return
        for ((row, letters) in listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").withIndex()) {
            if (rects.filter { it.row == row }.sortedBy { it.left }
                    .joinToString("") { it.codePoint.toChar().toString() } != letters) return
        }
        val old = current
        val layout = Geometry(old?.geometry?.id ?: 0L, width, height, pitchX, pitchY, rects)
        val changed = layout != old?.geometry
        val moved = changed || old?.originX != minL || old.originY != minT
        val next = GeometrySnapshot(
            if (changed) layout.copy(id = layout.id + 1) else layout,
            minL, minT, (old?.placementId ?: 0) + if (moved) 1 else 0, generation,
        )
        current = next
        if (changed) onComplete?.invoke()
    }

    fun captureTap(letter: Char, rootX: Float, rootY: Float, downUptimeMs: Long, pointerId: Long): EnglishTapSample? {
        val snapshot = current ?: return null
        val x = rootX - snapshot.originX
        val y = rootY - snapshot.originY
        val geometry = snapshot.geometry
        if (toTap(0, geometry.id, geometry, x, y) == null) return null
        return EnglishTapSample(letter.lowercaseChar(), geometry.id, snapshot.placementId, x, y, downUptimeMs, pointerId)
    }

    /** 方案 §7.3：Geometry → 原生邻键表。调用方负责 release()。 */
    fun buildProximityInfo(layout: Geometry): ProximityInfo {
        val simple = layout.keys.map { k ->
            ProximityInfo.SimpleKey(
                k.codePoint, k.left, k.top, k.right - k.left, k.bottom - k.top,
                k.hitLeft, k.hitTop, k.hitRight, k.hitBottom,
            )
        }
        return ProximityInfo(
            GRID_WIDTH, GRID_HEIGHT, layout.width, layout.height, layout.pitchX, layout.pitchY,
            simple, CORRECTION_Y, CORRECTION_R,
        )
    }

    /** 方案 §7.3 toTap：同版、有限、在键区内才给，按非负像素向下取整。 */
    fun toTap(index: Int, geometryId: Long, layout: Geometry, localXPx: Float, localYPx: Float): Tap? {
        if (layout.id != geometryId || index < 0) return null
        if (!localXPx.isFinite() || !localYPx.isFinite()) return null
        if (localXPx < 0f || localYPx < 0f || localXPx >= layout.width || localYPx >= layout.height) return null
        return Tap(index, floor(localXPx).toInt(), floor(localYPx).toInt())
    }

    /** 缺触点时回退到该码点（按小写）所在键的中心；没有这个键返回 null。 */
    fun keyCenter(layout: Geometry, codePoint: Int): IntArray? {
        val lower = Character.toLowerCase(codePoint)
        val k = layout.keys.firstOrNull { it.codePoint == lower } ?: return null
        return intArrayOf((k.left + k.right) / 2, (k.top + k.bottom) / 2)
    }
}
