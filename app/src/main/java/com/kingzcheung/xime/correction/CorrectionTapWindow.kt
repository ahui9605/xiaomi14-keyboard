package com.kingzcheung.xime.correction

internal data class CorrectionTap(
    val letter: Char,
    val rawX: Float = Float.NaN,
    val rawY: Float = Float.NaN,
) {
    val hasOffset get() = rawX.isFinite() && rawY.isFinite()
}

/** 按编码位置保存原始触点。未知位置用 NaN 占位，交给原生层时即为无偏移。 */
internal class CorrectionTapWindow {
    var taps: List<CorrectionTap> = emptyList()
        private set
    private var previous: List<CorrectionTap>? = null
    private var edited = false

    fun clear() {
        taps = emptyList()
        previous = null
        edited = false
    }

    fun insert(input: String, index: Int, letter: Char, tap: CorrectionTap?) {
        sync(input)
        if (index !in 0..taps.size) return
        previous = taps
        if (index != taps.size) edited = true
        taps = taps.toMutableList().apply {
            add(index, tap?.takeIf { it.letter == letter } ?: CorrectionTap(letter))
        }
    }

    fun delete(input: String, index: Int) {
        sync(input)
        if (index !in taps.indices) return
        previous = taps
        edited = true
        taps = taps.toMutableList().apply { removeAt(index) }
    }

    /** 优先采用已知编辑位置，未处理的按键回滚，外部改写只保留能对齐的两端。 */
    fun sync(input: String, partialCommit: Boolean = false, hasCorrection: Boolean = false): Boolean {
        val code = input.lowercase()
        val before = previous
        previous = null
        if (partialCommit || hasCorrection) edited = true
        if (taps.matches(code)) {
            if (code.isEmpty()) clear()
            return false
        }
        if (code.isEmpty()) {
            clear()
            return true
        }
        edited = true
        if (!partialCommit && before != null && before.matches(code)) {
            taps = before
            return true
        }
        val old = taps
        var prefix = 0
        val limit = minOf(code.length, old.size)
        // 部分选词消费的是前段，重复字母也要从尾部对齐。
        if (!partialCommit) {
            while (prefix < limit && old[prefix].letter == code[prefix]) prefix++
        }
        var suffix = 0
        while (suffix < limit - prefix && old[old.lastIndex - suffix].letter == code[code.lastIndex - suffix]) {
            suffix++
        }
        taps = List(code.length) { i ->
            when {
                i < prefix -> old[i]
                i >= code.length - suffix -> old[old.size - code.length + i]
                else -> CorrectionTap(code[i])
            }
        }
        return true
    }

    fun cleanTaps(code: String): List<CorrectionTap> =
        if (previous == null && !edited && taps.matches(code) &&
            taps.all { it.hasOffset && it.letter in 'a'..'z' }) taps
        else emptyList()

    private fun List<CorrectionTap>.matches(code: String) =
        size == code.length && indices.all { this[it].letter == code[it] }
}
