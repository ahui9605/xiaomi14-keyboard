package com.kingzcheung.xime.english

import com.kingzcheung.xime.correction.english.EnglishTuning
import org.junit.Assert.*
import org.junit.Test

class EnglishReplayReceiverTest {
    @Test fun whitelist() {
        assertEquals(EnglishTuning.LEGACY, ReplayOptions.parse()!!.profile)
        for (p in EnglishTuning.entries) assertEquals(p, ReplayOptions.parse(profile = p.name.lowercase())!!.profile)
        assertNull(ReplayOptions.parse(variant = "../"))
        assertNull(ReplayOptions.parse(profile = "guess"))
        assertNull(ReplayOptions.parse(touch = "real"))
        assertNull(ReplayOptions.parse(mode = "each"))
        assertNull(ReplayOptions.parse(budgetMs = -1))
        assertNull(ReplayOptions.parse(shard = 1))
    }

    @Test fun seedAndEdge() {
        val layout = EnglishReplayReceiver.geometry("cap")
        for (touch in listOf("center", "gaussian", "biased", "edge")) {
            val option = ReplayOptions.parse(touch = touch, mode = "prefix")!!
            val word = option.word("youi", 1, layout)
            assertEquals(word, option.word("youi", 1, layout))
            assertEquals(4, word.samples.count { it.tap != null })
            if (touch == "edge") assertTrue(word.evidence(layout)!!.supports)
        }
    }
}
