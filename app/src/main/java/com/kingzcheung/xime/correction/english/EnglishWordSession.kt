package com.kingzcheung.xime.correction.english

import com.kingzcheung.xime.service.english.XimeKeyboardGeometry

data class EnglishTapSample(
    val letter: Char, val geometryId: Long, val placementId: Long, val xPx: Float, val yPx: Float,
    val downUptimeMs: Long, val pointerId: Long,
)

data class WordSample(val index: Int, val codePoint: Int, val tap: Tap?, val downUptimeMs: Long?)

data class QueryKey(
    val editorUndoSession: Long, val wordId: Long, val revision: Long, val startUtf16: Int, val raw: String,
    val geometryId: Long, val contextEpoch: Long, val settingsEpoch: Long, val memoryEpoch: Long,
)

data class EnglishWordSession(
    val session: Long,
    val wordId: Long,
    val startUtf16: Int,
    val geometryId: Long,
    val previousWord: String? = null,
    val sentenceStart: Boolean = false,
    val protectedToken: Boolean = false,
    val manualLowercaseRequested: Boolean = false,
    val revision: Long = 0,
    val raw: String = "",
    val samples: List<WordSample> = emptyList(),
    val lockedOriginal: Boolean = false,
    val rejected: Boolean = false,
    val memoryEpoch: Long = 0,
    val automaticInitial: Boolean = false,
) {
    fun lockOriginal() = copy(lockedOriginal = true, revision = revision + 1)

    fun withGeometry(id: Long): EnglishWordSession = if (geometryId == id) this else copy(
        geometryId = id, revision = revision + 1, samples = samples.map { it.copy(tap = null, downUptimeMs = null) },
    )

    fun appendCommitted(text: String, sample: EnglishTapSample?, geometry: Geometry?): EnglishWordSession {
        val base = withGeometry(geometry?.id ?: 0)
        val next = base.samples.toMutableList()
        var offset = 0
        while (offset < text.length) {
            val cp = text.codePointAt(offset)
            val index = raw.length + offset
            val tap = if (sample != null && geometry != null && text.length == 1 &&
                Character.toLowerCase(cp) == sample.letter.code
            ) XimeKeyboardGeometry.toTap(index, sample.geometryId, geometry, sample.xPx, sample.yPx) else null
            next += WordSample(index, cp, tap, sample?.downUptimeMs.takeIf { tap != null })
            offset += Character.charCount(cp)
        }
        return base.copy(raw = raw + text, samples = next, revision = base.revision + 1, lockedOriginal = false)
    }

    fun deleteLastCodePoint(): EnglishWordSession? = if (samples.size <= 1) null else copy(
        raw = raw.substring(0, samples.last().index), samples = samples.dropLast(1),
        revision = revision + 1, lockedOriginal = false,
    )

    fun restored(id: Long, layout: Geometry?) = withGeometry(layout?.id ?: 0).copy(
        wordId = id, rejected = true, lockedOriginal = false, revision = 1,
    )

    fun snapshotQuery(auto: Boolean, apostrophe: Boolean, pronoun: Boolean): Query? {
        if (samples.size !in 1..47 || geometryId == 0L) return null
        val mode = if (apostrophe) ApostropheMode.AUTO else ApostropheMode.SUGGEST_ONLY
        return Query(
            session, wordId, revision, raw, geometryId, samples.mapNotNull { it.tap }, sentenceStart,
            protectedToken, previousWord, rejected || lockedOriginal, auto, false, ApostrophePolicy(mode, mode),
            if (pronoun) PronounIMode.AUTO else PronounIMode.KEEP, manualLowercaseRequested, automaticInitial,
        )
    }

    fun evidence(layout: Geometry): TailEvidence? {
        if (geometryId != layout.id || adjacentTailTarget(if (automaticInitial) raw.lowercase() else raw) == null) return null
        val prev = samples[samples.lastIndex - 1]
        val last = samples.last()
        val p = last.tap ?: return null
        val a = XimeKeyboardGeometry.keyCenter(layout, prev.codePoint) ?: return null
        val b = XimeKeyboardGeometry.keyCenter(layout, last.codePoint) ?: return null
        val dx = (a[0] - b[0]).toFloat()
        val dy = (a[1] - b[1]).toFloat()
        val displacement = ((p.xPx - b[0]) * dx + (p.yPx - b[1]) * dy) / (dx * dx + dy * dy)
        return TailEvidence(displacement, (last.downUptimeMs ?: return null) - (prev.downUptimeMs ?: return null))
    }
}
