package com.kingzcheung.xime.correction.english

import org.junit.Assert.assertEquals
import org.junit.Test

class EnglishModelsTest {
    @Test fun snapshotsCarryWordAndContext() {
        val q = queryOf("go").copy(previousWord = "very", sentenceStart = false)
        val next = q.copy(raw = "goo", revision = q.revision + 1)
        assertEquals(q.wordId, next.wordId)
        assertEquals("very", next.previousWord)
        assertEquals(false, next.sentenceStart)
        assertEquals("go", q.raw)
    }

    @Test fun fixtureKeepsNativeFlagsAndEmptyInputSeparate() {
        val samples = fixtures()
        val apple = samples.single { it.query.raw == "Aople" }
        assertEquals(NativeItem("apple", 357934, 0x10000001, -1), apple.batch.items.first())
        assertEquals("the", apple.batch.emptyInput.single().text)
        assertEquals(53, samples.single { it.query.raw == "whats" }.batch.exactFrequency)
        assertEquals(null, samples.single { it.query.raw.isEmpty() }.batch.validOriginal)
    }
}
