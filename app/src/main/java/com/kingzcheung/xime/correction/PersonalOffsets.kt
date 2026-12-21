package com.kingzcheung.xime.correction

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.abs

internal data class TapOffset(val x: Float, val y: Float) {
    fun clamped() = TapOffset(x.coerceIn(-.16f, .16f), y.coerceIn(-.12f, .12f))
}

/** 每键保留最近 256 个有效样本，手区统计与按键窗口同步淘汰。 */
internal class PersonalOffsets {
    private class Totals {
        var n = 0
        var x = 0.0
        var y = 0.0

        fun update(point: TapOffset, delta: Int) {
            n += delta
            x += point.x * delta
            y += point.y * delta
        }
    }

    private val samples = Array(26) { ArrayDeque<TapOffset>() }
    private val keys = Array(26) { Totals() }
    private val left = Totals()
    private val right = Totals()
    private val legacy = mutableMapOf<Char, TapOffset>()
    private var global: TapOffset? = null

    private fun hand(letter: Char) = if (letter in "qwertasdfgzxcvb") left else right

    private fun add(letter: Char, point: TapOffset) {
        val index = letter - 'a'
        val ring = samples[index]
        val key = keys[index]
        val hand = hand(letter)
        if (ring.size == CAPACITY) {
            val oldest = ring.removeFirst()
            key.update(oldest, -1)
            hand.update(oldest, -1)
        }
        ring.addLast(point)
        key.update(point, 1)
        hand.update(point, 1)
    }

    fun learn(taps: List<CorrectionTap>): Boolean {
        if (taps.isEmpty() || taps.any {
                it.letter !in 'a'..'z' || !it.hasOffset || abs(it.rawX) > .55f || abs(it.rawY) > .55f
            }) return false
        for (tap in taps) add(tap.letter, TapOffset(tap.rawX, tap.rawY))
        return true
    }

    fun estimate(letter: Char): TapOffset {
        if (letter !in 'a'..'z') return TapOffset(0f, 0f)
        val key = keys[letter - 'a']
        val hand = hand(letter)
        if (key.n == 0) legacy[letter]?.let { return it }
        if (hand.n == 0) global?.let { return it }
        // 区域均值向零收缩，按键均值再向区域收缩。直接用和计算，冷启动无需特判。
        fun mean(sum: Double, region: Double) =
            ((sum + 80 * region / (hand.n + 200)) / (key.n + 80)).toFloat()
        return TapOffset(mean(key.x, hand.x), mean(key.y, hand.y)).clamped()
    }

    fun residual(schema: String, tap: CorrectionTap): TapOffset {
        if (!tap.hasOffset || tap.letter !in 'a'..'z') return TapOffset(Float.NaN, Float.NaN)
        if (preservePhysicalCenter(schema, tap.rawX, tap.rawY)) return TapOffset(tap.rawX, tap.rawY)
        val offset = estimate(tap.letter)
        return TapOffset(tap.rawX - offset.x, tap.rawY - offset.y)
    }

    /** 只持久化每键均值和有效数量，不写输入序列。旧版中位数没有计数，仅作冷启动回退。 */
    fun snapshot(): JsonObject = buildJsonObject {
        put("version", 2)
        put("unit", "key_width_height")
        put("n_taps", left.n + right.n)
        global?.let { put("global", it.json()) }
        put("keys", buildJsonObject {
            for (letter in 'a'..'z') {
                val key = keys[letter - 'a']
                if (key.n > 0) {
                    put(letter.toString(), buildJsonArray {
                        add(JsonPrimitive(key.x / key.n))
                        add(JsonPrimitive(key.y / key.n))
                        add(JsonPrimitive(key.n))
                    })
                } else legacy[letter]?.let { put(letter.toString(), it.json()) }
            }
        })
    }

    private fun TapOffset.json() = JsonArray(listOf(JsonPrimitive(x), JsonPrimitive(y)))

    companion object {
        private const val CAPACITY = 256

        fun restore(json: String): PersonalOffsets {
            val model = PersonalOffsets()
            val state = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return model
            val v2 = (state["version"] as? JsonPrimitive)?.intOrNull == 2
            model.global = (state["global"] as? JsonArray)?.point()?.clamped()
            (state["keys"] as? JsonObject)?.forEach { (name, value) ->
                val letter = name.singleOrNull() ?: return@forEach
                if (letter !in 'a'..'z' || value !is JsonArray) return@forEach
                val point = value.point() ?: return@forEach
                if (v2 && value.size > 2) {
                    val n = (value[2] as? JsonPrimitive)?.intOrNull ?: return@forEach
                    if (n > 0) repeat(n.coerceAtMost(CAPACITY)) { model.add(letter, point) }
                } else model.legacy[letter] = point.clamped()
            }
            return model
        }

        private fun JsonArray.point(): TapOffset? {
            val x = (getOrNull(0) as? JsonPrimitive)?.floatOrNull ?: return null
            val y = (getOrNull(1) as? JsonPrimitive)?.floatOrNull ?: return null
            return if (abs(x) <= .55f && abs(y) <= .55f) TapOffset(x, y) else null
        }
    }
}
