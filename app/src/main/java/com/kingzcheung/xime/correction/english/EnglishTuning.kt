package com.kingzcheung.xime.correction.english

import kotlin.math.pow

enum class EnglishTuning(
    val strength: Float,
    val repeatTopK: Int = 0,
    val repeatMinRatio: Double = 0.0,
    val repeatMinNorm: Float = 0f,
    val omissionMinRatio: Double = 0.0,
    val omissionMinNorm: Float = 0f,
    val omissionMaxGap: Float = 0f,
    val adjacentMinRatio: Double = 0.0,
    val adjacentMinNorm: Float = 0f,
    val personalBonusLimit: Int = 0,
) {
    LEGACY(0.24f),
    CONSERVATIVE(0.22f, 2, 0.90, 0.24f),
    BALANCED(0.24f, 4, 0.72, 0.20f, 0.93, 0.28f, 0.020f, 0.85, 0.13f),
    AGGRESSIVE(0.28f, 5, 0.65, 0.18f, 0.90, 0.25f, 0.035f, 0.82, 0.125f, 4);

    val limits = Limits(
        0.5f - 0.5f * strength.toDouble().pow(0.33).toFloat(),
        ((1.14 - 0.2 * (strength + 0.47).pow(3.5)) * 900000).toInt(),
    )
}

internal fun String.isLowerEnglish() = all { it in 'a'..'z' }

internal fun repeatedTailTarget(raw: String): String? {
    if (raw.length !in 4..24 || !raw.isLowerEnglish()) return null
    val count = raw.takeLastWhile { it == raw.last() }.length
    return raw.dropLast(1).takeIf { count in 2..3 }
}

internal fun adjacentTailTarget(raw: String): String? {
    if (raw.length !in 4..12 || !raw.isLowerEnglish()) return null
    val pair = raw.takeLast(2)
    return raw.dropLast(1).takeIf {
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").any { pair in it || pair.reversed() in it }
    }
}

internal fun isSingleInternalOmission(raw: String, target: String): Boolean =
    raw.length in 4..24 && raw.isLowerEnglish() && target.isLowerEnglish() &&
        target.length == raw.length + 1 && (1 until raw.length).any { target.removeRange(it, it + 1) == raw }

internal fun singleSubstitutionOrSwap(raw: String, first: String): Boolean {
    if (first.length != raw.length || !first.isLowerEnglish()) return false
    val diff = raw.indices.filter { raw[it] != first[it] }
    return diff.size == 1 || (diff.size == 2 && diff[1] == diff[0] + 1 &&
        raw[diff[0]] == first[diff[1]] && raw[diff[1]] == first[diff[0]])
}
