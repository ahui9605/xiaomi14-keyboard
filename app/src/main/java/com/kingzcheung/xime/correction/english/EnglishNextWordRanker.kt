package com.kingzcheung.xime.correction.english

import kotlin.math.ln

internal fun String.isEnglishWord(): Boolean = length in 1..47 &&
    first().isAsciiLetter() && last().isAsciiLetter() &&
    all { it.isAsciiLetter() || it == '\'' || it == '’' }

internal fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'

internal data class PersonalPrediction(val word: String, val bigram: Double, val unigram: Double, val sessions: Int)

internal object EnglishNextWordRanker {
    fun rank(
        previous: String, native: List<NativeItem>, personal: List<PersonalPrediction>,
        safe: (String) -> Boolean,
    ): List<String> {
        fun key(word: String) = word.lowercase().replace('’', '\'')
        fun eligible(word: String) = word.isEnglishWord() && key(word) != key(previous) && safe(word)
        val predictions = native.asSequence()
            .filter { it.kindAndFlags and 0xff == 8 && it.secondWordIndex == -1 && eligible(it.text) }
            .sortedWith(nativeOrder).map { it.text }.distinctBy(::key).take(3).toList()
        val local = personal.sortedByDescending { it.bigram }.take(8).filter { eligible(it.word) }
            .distinctBy { key(it.word) }.associateBy { key(it.word) }
        val words = predictions + local.values.filter { it.bigram >= 3 && it.sessions >= 2 }.map { it.word }
        return words.distinctBy(::key).sortedByDescending { word ->
            val n = when (predictions.indexOf(word)) {
                0 -> 1.0
                1 -> 0.75
                2 -> 0.55
                else -> 0.0
            }
            val record = local[key(word)]
            val b = record?.bigram ?: 0.0
            val u = record?.unigram ?: 0.0
            0.48 * n + 0.42 * minOf(1.0, ln(1 + b) / ln(17.0)) +
                0.10 * minOf(1.0, ln(1 + u) / ln(65.0)) +
                if (b >= 8 && record != null && record.sessions >= 2) 0.12 else 0.0
        }.take(3)
    }

    fun insert(word: String, needsSpace: Boolean) = if (needsSpace) " $word" else word
}
