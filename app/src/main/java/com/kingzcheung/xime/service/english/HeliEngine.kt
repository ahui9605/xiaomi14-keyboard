/*
 * 改写自 HeliBoard 4.2（BRO-467，2026-12-17；只保留「一次前缀查询 + 空输入预测 + 原形词频 / 真词核实 + 归一分」，
 * 排序、去重、大小写和放行全在 correction/english/EnglishRules.kt）。多源合并，逐个保留原声明：
 *   helium314/keyboard/latin/Suggest.kt（非滑行查词）
 *     Copyright (C) 2008 The Android Open Source Project, modified
 *   helium314/keyboard/latin/NgramContext.java、utils/NgramContextUtils.java（前词编码 outputToArray）
 *     Copyright (C) 2014 The Android Open Source Project, modified
 *   com/android/inputmethod/latin/BinaryDictionary.java（查询与会话）
 *     Copyright (C) 2008 The Android Open Source Project, modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */
package com.kingzcheung.xime.service.english

import com.android.inputmethod.keyboard.ProximityInfo
import com.android.inputmethod.latin.BinaryDictionary
import com.android.inputmethod.latin.utils.BinaryDictionaryUtils
import com.kingzcheung.xime.correction.english.EnglishEngine
import com.kingzcheung.xime.correction.english.Geometry
import com.kingzcheung.xime.correction.english.NativeBatch
import com.kingzcheung.xime.correction.english.NativeItem
import com.kingzcheung.xime.correction.english.Query
import com.kingzcheung.xime.correction.english.NextWordQuery

/**
 * [EnglishEngine] 的原生实现。只能在一个串行执行器上调用（词典、遍历会话都不是线程安全的）。
 *
 * 遍历会话复用（方案 §2.1 / §7.1）：只有同一 session + wordId、同一 previousWord + sentenceStart、
 * 同一 geometryId，且本次 revision 紧接上一次成功的非空查询、末尾只多一个码点、已有码点和落点
 * 逐个不变时才接着搜；其余一律先 [BinaryDictionary.resetTraversal] 再查。取消、超时、失败都作废
 * 续搜资格。空输入预测用独立会话（BinaryDictionary 内部新建、查完释放），只在同词同上文时复用结果。
 */
class HeliEngine internal constructor(
    private val dict: BinaryDictionary,
    private var proximity: ProximityInfo,
    private var layout: Geometry,
) : EnglishEngine {

    private data class ContextKey(
        val session: Long,
        val wordId: Long,
        val previousWord: String?,
        val sentenceStart: Boolean,
        val geometryId: Long,
    )

    private class Prefix(val key: ContextKey, val revision: Long, val points: InputPoints)

    private var lastPrefix: Prefix? = null
    private var emptyKey: ContextKey? = null
    private var emptyItems: List<NativeItem> = emptyList()
    private var closed = false

    val geometryId: Long get() = layout.id

    override fun query(q: Query, deadlineNanos: Long, cancelled: () -> Boolean): NativeBatch? {
        fun expired() = cancelled() || System.nanoTime() - deadlineNanos >= 0
        if (closed || q.geometryId != layout.id) return invalidate()
        val points = inputPoints(q) ?: return invalidate()
        val key = ContextKey(q.session, q.wordId, q.previousWord, q.sentenceStart, q.geometryId)
        val last = lastPrefix
        // 先作废：本次没成功走完，下次就不算「接着上一次」。
        lastPrefix = null
        if (last == null || !continues(last, key, q.revision, points)) dict.resetTraversal()
        if (expired()) return invalidate()
        val ctx = nativeContext(q.previousWord, q.sentenceStart)
        val raw = dict.getSuggestions(
            proximity.nativeProximityInfo, points.xs, points.ys, points.cps, points.cps.size,
            ctx.prevWords, ctx.isBos, ctx.prevWordCount, true,
        ) ?: return invalidate()
        if (expired()) return invalidate()
        val empty = if (emptyKey == key) {
            emptyItems
        } else {
            val e = dict.getEmptyInputSuggestions(
                proximity.nativeProximityInfo, ctx.prevWords, ctx.isBos, ctx.prevWordCount, true,
            ) ?: return invalidate()
            e.map { NativeItem(it.mWord, it.mScore, it.mKindAndFlags, it.mIndexOfTouchPointOfSecondWord) }
                .also { emptyKey = key; emptyItems = it }
        }
        if (expired()) return invalidate()
        val original = q.raw.replace('’', '\'')
        val frequency = dict.getFrequency(original)
        val valid = validOriginal(original)
        if (expired()) return invalidate()
        lastPrefix = Prefix(key, q.revision, points)
        return NativeBatch(
            items = raw.map { NativeItem(it.mWord, it.mScore, it.mKindAndFlags, it.mIndexOfTouchPointOfSecondWord) },
            emptyInput = empty,
            exactFrequency = if (frequency < 0) -1 else frequency,
            validOriginal = valid,
        )
    }

    private val predictions = object : LinkedHashMap<NextWordQuery, List<NativeItem>>(512, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<NextWordQuery, List<NativeItem>>) = size > 512
    }

    override fun isValidWord(word: String) = !closed && dict.checkWord(word) == BinaryDictionary.WORD_VALID

    fun isSafePrediction(word: String) = !closed && dict.isSafePrediction(word)

    override fun predictNext(q: NextWordQuery, deadlineNanos: Long, cancelled: () -> Boolean): List<NativeItem>? {
        fun expired() = cancelled() || System.nanoTime() >= deadlineNanos
        if (closed || q.geometryId != layout.id || expired()) return null
        predictions[q]?.let { return it }
        val ctx = nativeContext(q.previousWord, q.sentenceStart)
        lastPrefix = null
        val items = dict.getEmptyInputSuggestions(
            proximity.nativeProximityInfo, ctx.prevWords, ctx.isBos, ctx.prevWordCount, true,
        ) ?: return null
        if (expired()) return null
        return items.map { NativeItem(it.mWord, it.mScore, it.mKindAndFlags, it.mIndexOfTouchPointOfSecondWord) }
            .also { predictions[q] = it }
    }

    override fun normalizedScore(typed: String, target: String, score: Int): Float {
        if (closed) return Float.NaN
        return BinaryDictionaryUtils.calcNormalizedScore(typed, target, score)
    }

    override fun close() {
        if (closed) return
        closed = true
        lastPrefix = null
        predictions.clear()
        emptyKey = null
        dict.close()
        proximity.release()
    }

    /**
     * 键位变了（转屏、调键盘高度）：只换邻键表，词典不重开。旧邻键表在这里释放；续搜和空输入缓存都作废
     * （它们绑着旧 geometryId）。调用方负责新表已建好、非 0。
     */
    internal fun replaceProximity(newProximity: ProximityInfo, newLayout: Geometry) {
        check(!closed) { "engine closed" }
        val old = proximity
        proximity = newProximity
        layout = newLayout
        lastPrefix = null
        predictions.clear()
        emptyKey = null
        emptyItems = emptyList()
        dict.resetTraversal()
        old.release()
    }

    private fun invalidate(): NativeBatch? {
        lastPrefix = null
        if (!closed) dict.resetTraversal()
        return null
    }

    private fun continues(last: Prefix, key: ContextKey, revision: Long, now: InputPoints): Boolean {
        if (last.key != key || last.revision + 1 != revision) return false
        val n = last.points.cps.size
        if (n == 0 || now.cps.size != n + 1) return false
        for (i in 0 until n) {
            if (now.cps[i] != last.points.cps[i] || now.xs[i] != last.points.xs[i] ||
                now.ys[i] != last.points.ys[i]
            ) return false
        }
        return true
    }

    /**
     * 核实是不是真词，口径照 `tools/english/README.md`（validOriginal 那一条；BRO-466 ALGO 04:27、审-C3 04:37 同意）：
     * 先查原形；首字母大写（含全大写）时再依次查全小写、只留首字母大写、只把首字母改小写，跳过重复
     * （句首 `The`、全大写 `THE` 不当错词）。任一形有效就 true；否则有属性读不出来就 null（只建议）；
     * 全部未收录或只是纠错入口才 false。exactFrequency 仍只查原形（规则层不读它）。
     */
    private fun validOriginal(original: String): Boolean? {
        val forms = LinkedHashSet<String>()
        forms.add(original)
        if (original.isNotEmpty() && original[0].isUpperCase()) {
            forms.add(original.lowercase(java.util.Locale.US))
            forms.add(original[0] + original.substring(1).lowercase(java.util.Locale.US))
            forms.add(original[0].lowercaseChar() + original.substring(1))
        }
        var unknown = false
        for (form in forms) {
            when (dict.checkWord(form)) {
                BinaryDictionary.WORD_VALID -> return true
                BinaryDictionary.WORD_UNKNOWN -> unknown = true
                else -> {}
            }
        }
        return if (unknown) null else false
    }

    /** 照 4.2 NgramContext.outputToArray：只填第一个槽，其余两个清成空数组和 false（§2.1）。 */
    private fun nativeContext(previousWord: String?, sentenceStart: Boolean): NativeContext {
        val prev = Array(BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM) { IntArray(0) }
        val bos = BooleanArray(BinaryDictionary.MAX_PREV_WORD_COUNT_FOR_N_GRAM)
        when {
            sentenceStart -> bos[0] = true
            !previousWord.isNullOrEmpty() ->
                prev[0] = previousWord.replace('’', '\'').codePoints().toArray()
        }
        return NativeContext(prev, bos, 1)
    }

    /**
     * 原词码点和落点逐个对齐。照 4.2 copyCodePointsExceptTrailingSingleQuotes 先去掉词尾撇号。
     * 有触点用触点（Tap.index 是 UTF-16 偏移），缺点回退该键中心；键盘上没有这个键返回 null（禁自动改）。
     * 空串或 ≥ 48 码点不进原生（4.2 非滑行只允许 n < 48）。
     */
    private fun inputPoints(q: Query): InputPoints? {
        val word = q.raw.trimEnd('\'', '’')
        val cps = word.codePoints().toArray()
        if (cps.isEmpty() || cps.size >= BinaryDictionary.DICTIONARY_MAX_WORD_LENGTH) return null
        val byOffset = q.taps.associateBy { it.index }
        val xs = IntArray(cps.size)
        val ys = IntArray(cps.size)
        var offset = 0
        for (i in cps.indices) {
            val tap = byOffset[offset]
            if (tap != null && tap.xPx in 0 until layout.width && tap.yPx in 0 until layout.height) {
                xs[i] = tap.xPx
                ys[i] = tap.yPx
            } else {
                val c = XimeKeyboardGeometry.keyCenter(layout, cps[i]) ?: return null
                xs[i] = c[0]
                ys[i] = c[1]
            }
            offset += Character.charCount(cps[i])
        }
        return InputPoints(cps, xs, ys)
    }
}

internal class NativeContext(val prevWords: Array<IntArray>, val isBos: BooleanArray, val prevWordCount: Int)

internal class InputPoints(val cps: IntArray, val xs: IntArray, val ys: IntArray)
