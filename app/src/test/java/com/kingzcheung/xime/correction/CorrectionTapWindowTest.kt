package com.kingzcheung.xime.correction

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionTapWindowTest {
    private val window = CorrectionTapWindow()

    private fun type(code: String) {
        for ((i, letter) in code.withIndex()) {
            val tap = CorrectionTap(letter, -.45f + i * .07f, i * .05f)
            window.insert(code.take(i), i, letter, tap)
            assertFalse(window.sync(code.take(i + 1)))
        }
    }

    @Test
    fun deleteLoggingAndSensitiveInputRespectCompositionBoundaries() {
        val sensitive = KeyTapLogger.sensitiveInput
        try {
            CorrectionPriors.clear()
            KeyTapLogger.sensitiveInput = false
            val m = CorrectionTap('m', -.45f, .12f)
            CorrectionPriors.prepareInsert("rime_ice", "", 0, 'm', m)
            CorrectionPriors.syncWithComposition("m")
            KeyTapLogger.recordDelete(1, 0)
            assertEquals(listOf(m), CorrectionPriors.cleanTaps("m"))

            KeyTapLogger.sensitiveInput = true
            CorrectionPriors.syncWithComposition("m")
            CorrectionPriors.prepareInsert("rime_ice", "", 0, 'm', m)
            KeyTapLogger.sensitiveInput = false
            assertTrue(CorrectionPriors.cleanTaps("m").isEmpty())
        } finally {
            KeyTapLogger.sensitiveInput = sensitive
            CorrectionPriors.clear()
        }
    }

    @Test
    fun backspaceKeepsRawPrefixThroughRetype() {
        type("mihap")
        val prefix = window.taps.take(4)
        window.delete("mihap", 4)
        assertEquals(prefix, window.taps)
        window.sync("miha")
        val o = CorrectionTap('o', .15f, -.12f)
        window.insert("miha", 4, 'o', o)
        repeat(3) { assertFalse(window.sync("mihao")) }
        assertEquals(prefix + o, window.taps)
        assertSame(prefix.first(), window.taps.first())
        assertEquals(-.45f, window.taps.first().rawX, 0f)
        assertTrue(window.cleanTaps("mihao").isEmpty())
    }

    @Test
    fun rapidEditsWaitForConfirmationAndKeepRepeatedKeysByPosition() {
        type("aaaa")
        val old = window.taps
        val next = CorrectionTap('a', .36f, .02f)
        window.insert("aaaa", 4, 'a', next)
        assertTrue(window.cleanTaps("aaaaa").isEmpty())
        window.sync("aaaaa")
        assertEquals(old + next, window.cleanTaps("aaaaa"))

        window.delete("aaaaa", 2)
        window.delete("aaaa", 1)
        window.sync("aaa", partialCommit = true)
        assertEquals(listOf(old[0], old[3], next), window.taps)
        window.sync("aa", partialCommit = true)
        assertEquals(listOf(old[3], next), window.taps)
        assertTrue(window.cleanTaps("aa").isEmpty())
    }

    @Test
    fun middleDeletionAndInsertionUseCaretEvenBetweenEqualLetters() {
        type("maam")
        val old = window.taps
        window.delete("maam", 1)
        window.sync("mam")
        assertSame(old[2], window.taps[1])
        val inserted = CorrectionTap('a', .33f, .19f)
        window.insert("mam", 1, 'a', inserted)
        window.sync("maam")
        assertEquals(listOf(old[0], inserted, old[2], old[3]), window.taps)
        assertTrue(window.cleanTaps("maam").isEmpty())
    }

    @Test
    fun unknownPositionsCarryNoOffsetAndDoNotEraseTheirNeighbors() {
        type("mihao")
        val old = window.taps
        window.sync("mixhao")
        assertSame(old[0], window.taps[0])
        assertSame(old[2], window.taps[3])
        assertFalse(window.taps[2].hasOffset)
        val residual = PersonalOffsets().residual("rime_ice", window.taps[2])
        assertTrue(residual.x.isNaN() && residual.y.isNaN())
        window.insert("mixhao", 3, 'a', null)
        window.sync("mixahao")
        assertFalse(window.taps[3].hasOffset)
        assertSame(old[4], window.taps.last())
        assertTrue(window.cleanTaps("mixahao").isEmpty())
    }

    @Test
    fun unprocessedEditRestoresTheExactPreviousTaps() {
        type("miim")
        val before = window.taps
        window.delete("miim", 1)
        assertTrue(window.sync("miim"))
        assertEquals(before, window.taps)
        window.insert("miim", 2, 'i', CorrectionTap('i', .25f, 0f))
        assertTrue(window.sync("miim"))
        assertEquals(before, window.taps)
    }

    @Test
    fun partialSelectionKeepsSuffixAndEmptyInputEndsTheWindow() {
        type("mimi")
        val suffix = window.taps.takeLast(2)
        window.sync("mi", partialCommit = true)
        assertEquals(suffix, window.taps)
        assertTrue(window.cleanTaps("mi").isEmpty())
        window.delete("mi", 1)
        window.sync("m")
        window.delete("m", 0)
        window.sync("")
        assertTrue(window.taps.isEmpty())
        type("ni")
        assertEquals(2, window.cleanTaps("ni").size)

        val next = CorrectionTap('i', .3f, .1f)
        window.clear()
        type("ii")
        val second = window.taps.last()
        window.insert("ii", 2, 'i', next)
        window.sync("ii", partialCommit = true)
        assertEquals(listOf(second, next), window.taps)
    }

    @Test
    fun correctedOrMismatchedCompositionNeverSuppliesSamples() {
        type("ni")
        assertTrue(window.cleanTaps("na").isEmpty())
        window.sync("ni", hasCorrection = true)
        assertTrue(window.cleanTaps("ni").isEmpty())
        window.clear()
        type("ma")
        assertEquals(2, window.cleanTaps("ma").size)
    }

    @Test
    fun legacySpatialRowsFollowEachTapAcrossEditsAndIceSkipsThem() {
        val keys = mapOf(
            'n' to SpatialTapModel.KeyGeometry(846f, 388.5f, 110f, 129f),
            'm' to SpatialTapModel.KeyGeometry(968f, 388.5f, 110f, 129f),
        )
        fun rows(schema: String = "wubi86", engine: Int = 1) = CorrectionPriors.spatialRows(
            schema, engine, window.taps.map { it.letter.code.toByte() }.toByteArray(),
            window.taps.map { it.rawX }.toFloatArray(), window.taps.map { it.rawY }.toFloatArray(),
            keys, 420f,
        )
        window.insert("", 0, 'm', CorrectionTap('m', -48f / 110, 0f))
        window.insert("m", 1, 'm', CorrectionTap('m', 0f, 0f))
        val original = rows()
        assertEquals(SpatialTapModel.candidates(920f, 388.5f, keys, 420f), original[0])
        assertEquals(SpatialTapModel.candidates(968f, 388.5f, keys, 420f), original[1])
        assertTrue(rows("rime_ice").isEmpty())
        assertTrue(rows(engine = 0).isEmpty())
        window.insert("mm", 1, 'n', null)
        assertEquals(listOf(original[0], emptyList(), original[1]), rows("wubi86_pinyin"))
        window.delete("mnm", 1)
        assertEquals(original, rows())
        window.sync("m", partialCommit = true)
        assertEquals(original.takeLast(1), rows())
    }
}
