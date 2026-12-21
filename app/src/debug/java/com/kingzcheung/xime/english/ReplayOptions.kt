package com.kingzcheung.xime.english

import com.kingzcheung.xime.correction.english.*
import java.util.Random

internal data class ReplayOptions(
    val variant: String, val profile: EnglishTuning, val touch: String, val mode: String,
    val seed: Int, val budgetMs: Int, val shard: Int, val shardCount: Int,
) {
    val budgetNanos get() = budgetMs * 1_000_000L

    fun word(raw: String, id: Long, layout: Geometry): EnglishWordSession {
        val rng = Random(seed.toLong() + id)
        var word = EnglishWordSession(1, id, 0, layout.id)
        raw.forEachIndexed { index, c ->
            val tap = layout.keys.firstOrNull { it.codePoint == c.lowercaseChar().code }?.let { k ->
                val w = k.hitRight - k.hitLeft
                val h = k.hitBottom - k.hitTop
                val cx = (k.left + k.right) / 2
                val cy = (k.top + k.bottom) / 2
                var x = cx.toFloat()
                var y = cy.toFloat()
                when (touch) {
                    "gaussian", "biased" -> {
                        val biased = touch == "biased"
                        val bias = if (!biased) 0.0 else if (cx < layout.width / 2) -0.08 else 0.08
                        do {
                            x = (cx + w * (bias + rng.nextGaussian() * if (biased) 0.16 else 0.15)).toFloat()
                            y = (cy + h * (0.04 + rng.nextGaussian() * if (biased) 0.13 else 0.12)).toFloat()
                        } while (x < k.hitLeft || x >= k.hitRight || y < k.hitTop || y >= k.hitBottom)
                    }
                    "edge" -> {
                        val prev = layout.keys.firstOrNull { it.codePoint == raw.getOrNull(index - 1)?.lowercaseChar()?.code }
                        x += w * (if (prev != null && prev.left < k.left) -0.40f else 0.40f)
                    }
                }
                EnglishTapSample(c.lowercaseChar(), layout.id, 1, x, y, index * 70L, index.toLong())
            }
            word = word.appendCommitted(c.toString(), tap, layout)
        }
        return word
    }

    companion object {
        fun parse(
            variant: String = "cap", profile: String = "legacy", touch: String = "center", mode: String = "final",
            seed: Int = 16001, budgetMs: Int = 500, shard: Int = 0, shardCount: Int = 1,
        ): ReplayOptions? {
            val tuning = EnglishTuning.entries.singleOrNull { it.name.lowercase() == profile } ?: return null
            if (variant !in setOf("cell", "cap", "cap4") || touch !in setOf("center", "gaussian", "biased", "edge") ||
                mode !in setOf("final", "prefix") || budgetMs !in 1..500 || shardCount !in 1..200 || shard !in 0 until shardCount
            ) return null
            return ReplayOptions(variant, tuning, touch, mode, seed, budgetMs, shard, shardCount)
        }
    }
}
