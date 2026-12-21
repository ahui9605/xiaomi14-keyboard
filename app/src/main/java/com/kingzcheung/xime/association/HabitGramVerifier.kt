package com.kingzcheung.xime.association

import com.kingzcheung.xime.rime.RimeEngine

internal class HabitGramVerifier(
    private val query: (String, String, String) -> Double,
    private val nanos: () -> Long = System::nanoTime,
) {
    private data class Key(val schema: String, val version: Long, val context: String, val word: String)
    private val cache = object : LinkedHashMap<Key, Double>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Double>?) = size > 128
    }

    fun invalidate() = synchronized(cache) { cache.clear() }

    inner class Round(
        private val schema: String, private val version: Long, private val idle: () -> Boolean = { true },
    ) {
        private var remaining = 7
        private var start: Long? = null

        private fun score(context: String, word: String): Double? {
            if (schema.isBlank() || !idle()) return null
            val began = start ?: nanos().also { start = it }
            if (nanos() - began > 5_000_000L) return null
            val key = Key(schema, version, context, word)
            synchronized(cache) { cache[key]?.let { return it } }
            if (remaining-- <= 0 || !idle()) return null
            val value = runCatching { query(schema, context, word) }.getOrNull() ?: return null
            if (!value.isFinite() || value == RimeEngine.GRAM_UNAVAILABLE || !idle()) return null
            synchronized(cache) { cache[key] = value }
            return value.takeIf { nanos() - began <= 5_000_000L }
        }

        fun verify(context: String, word: String, builtin: Boolean): Boolean {
            if (context.isBlank() || !word.isHabitWord()) return false
            val base = score("", word) ?: return false
            val full = score(context, word) ?: return false
            val minGain = if (builtin) HabitDefaults.STATIC_GRAM_GAIN else HabitDefaults.PERSONAL_GRAM_GAIN
            if (full - base < minGain) return false
            if (word.charsCount() > 1) {
                val shorter = word.substring(0, word.offsetByCodePoints(word.length, -1))
                val prefix = score(context, shorter) ?: return false
                val tail = if (builtin) HabitDefaults.STATIC_TAIL_GAIN else HabitDefaults.PERSONAL_TAIL_GAIN
                if (full - prefix < tail) return false
            }
            if (!builtin) return true
            val last = context.substring(context.offsetByCodePoints(context.length, -1))
            val suffix = score(last, word) ?: return false
            return full - suffix >= HabitDefaults.STATIC_CONTEXT_GAIN
        }
    }
}
