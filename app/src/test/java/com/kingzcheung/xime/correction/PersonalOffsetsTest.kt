package com.kingzcheung.xime.correction

import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalOffsetsTest {
    private val model = PersonalOffsets()
    private val zero = TapOffset(0f, 0f)
    private val tolerance = .000001f

    @Test
    fun typingOnlyUsesExistingCalibrationAndCleanCommitLearnsRawSamples() {
        val window = CorrectionTapWindow()
        val raw = CorrectionTap('n', .12f, -.06f)
        window.insert("", 0, 'n', raw)
        window.sync("n")
        assertEquals(TapOffset(.12f, -.06f), model.residual("rime_ice", raw))
        assertEquals(zero, model.estimate('n'))
        val confirmed = window.cleanTaps("n")
        window.clear()
        assertTrue(model.learn(confirmed))
        val expected = (.12f + 80 * .12f / 201) / 81
        assertEquals(expected, model.estimate('n').x, tolerance)
        assertEquals(-expected / 2, model.estimate('n').y, tolerance)
        assertEquals(.12f - expected, model.residual("rime_ice", raw).x, tolerance)
    }

    @Test
    fun handsShrinkSeparatelyAndUnseenKeysBorrowOnlyFromTheirHand() {
        model.learn(List(100) { CorrectionTap('n', .12f, -.06f) })
        model.learn(List(100) { CorrectionTap('m', .08f, .02f) })
        model.learn(List(100) { CorrectionTap('a', -.12f, .09f) })
        val n = model.estimate('n')
        assertEquals((100 * .12f + 80 * .05f) / 180, n.x, tolerance)
        assertEquals((100 * -.06f + 80 * -.01f) / 180, n.y, tolerance)
        assertEquals(.05f, model.estimate('j').x, tolerance)
        assertEquals(-.04f, model.estimate('s').x, tolerance)
        assertEquals(.03f, model.estimate('s').y, tolerance)
    }

    @Test
    fun evictionRemovesOldContributionsWithoutZeroPadding() {
        model.learn(List(256) { CorrectionTap('m', -.1f, .1f) })
        repeat(8) { model.learn(List(256) { CorrectionTap('m', .1f, -.05f) }) }
        val hand = .1f * 256 / (256 + 200)
        assertEquals(256, model.snapshot().getValue("n_taps").jsonPrimitive.int)
        assertEquals(hand, model.estimate('n').x, tolerance)
        assertEquals(-hand / 2, model.estimate('n').y, tolerance)
        assertEquals((.1f * 256 + 80 * hand) / 336, model.estimate('m').x, tolerance)
        assertEquals(zero, model.estimate('a'))
    }

    @Test
    fun clampsBothAxesAndPreservesPhysicalCenterIncludingBoundary() {
        model.learn(List(256) { CorrectionTap('m', .5f, -.5f) })
        model.learn(List(256) { CorrectionTap('a', -.5f, .5f) })
        assertEquals(TapOffset(.16f, -.12f), model.estimate('m'))
        assertEquals(TapOffset(-.16f, .12f), model.estimate('a'))
        assertEquals(zero, model.residual("rime_ice", CorrectionTap('m', 0f, 0f)))
        assertEquals(TapOffset(.01f, -.01f), model.residual("rime_ice", CorrectionTap('m', .01f, -.01f)))
        assertEquals(-.14f, model.residual("rime_ice", CorrectionTap('m', .02f, 0f)).x, tolerance)
    }

    @Test
    fun invalidSamplesCannotPoisonAWord() {
        assertFalse(model.learn(emptyList()))
        assertFalse(model.learn(listOf(CorrectionTap('n', .1f, 0f), CorrectionTap('i'))))
        assertFalse(model.learn(listOf(CorrectionTap('n', .56f, 0f))))
        assertFalse(model.learn(listOf(CorrectionTap('n', 0f, Float.POSITIVE_INFINITY))))
        assertEquals(zero, model.estimate('n'))
    }

    @Test
    fun legacyGlobalAndKeyOffsetsSurviveMigrationWithoutInventingCounts() {
        val json = """{"n_taps":99999,"global":[0.03,-0.04],"keys":{"n":[0.08,-0.09],"m":[0.4,-0.3]}}"""
        val old = PersonalOffsets.restore(json)
        assertEquals(TapOffset(.03f, -.04f), old.estimate('a'))
        assertEquals(TapOffset(.08f, -.09f), old.estimate('n'))
        assertEquals(TapOffset(.16f, -.12f), old.estimate('m'))
        old.learn(List(60) { CorrectionTap('a', .08f, -.04f) })
        val state = old.snapshot()
        assertEquals(2, state.getValue("version").jsonPrimitive.int)
        assertEquals(60, state.getValue("n_taps").jsonPrimitive.int)
        val restored = PersonalOffsets.restore(state.toString())
        for (letter in 'a'..'z') {
            assertEquals(old.estimate(letter).x, restored.estimate(letter).x, tolerance)
            assertEquals(old.estimate(letter).y, restored.estimate(letter).y, tolerance)
        }
    }

    @Test
    fun malformedLegacyEntriesDoNotDiscardValidKeys() {
        val old = PersonalOffsets.restore("""{"global":[],"keys":{"a":[],"m":[0.1,0.05],"n":[{},null]}}""")
        assertEquals(TapOffset(.1f, .05f), old.estimate('m'))
        assertEquals(zero, old.estimate('n'))
        assertEquals(zero, PersonalOffsets.restore("{").estimate('m'))
    }

    @Test
    fun invalidCountIsNotALegacyBiasAndSeparatorsHaveNoEstimate() {
        val restored = PersonalOffsets.restore(
            """{"version":2,"keys":{"a":[0.4,0.3,"bad"],"m":[0.08,0.04],"q":[0.1,0.1,500]}}"""
        )
        assertEquals(zero, restored.estimate('-'))
        assertEquals(restored.estimate('s'), restored.estimate('a'))
        assertEquals(TapOffset(.08f, .04f), restored.estimate('m'))
        assertEquals(256, restored.snapshot().getValue("n_taps").jsonPrimitive.int)
    }
}
