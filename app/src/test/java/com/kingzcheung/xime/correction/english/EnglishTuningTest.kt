package com.kingzcheung.xime.correction.english

import org.junit.Assert.*
import org.junit.Test

class EnglishTuningTest {
    private fun run(
        raw: String, vararg items: Pair<String, Int>, valid: Boolean? = false, norm: Float = 0.31f,
        evidence: TailEvidence? = null, memory: EnglishMemorySnapshot = EnglishMemorySnapshot(),
        profile: EnglishTuning = EnglishTuning.BALANCED, prediction: String? = null,
        query: Query = queryOf(raw), known: Boolean = true,
    ): ResultEn {
        val batch = NativeBatch(
            items.map { NativeItem(it.first, it.second, 0x10000001, -1) },
            listOfNotNull(prediction?.let { NativeItem(it, 70, 8, -1) }), -1, valid,
        )
        val engine = object : EnglishEngine by FixtureEngine(batch, norm) {
            override fun isValidWord(word: String) = known
        }
        return EnglishRules(tuning = profile).suggest(query, engine, Long.MAX_VALUE, memory, evidence) { false }
    }

    @Test fun thresholds() {
        assertEquals(listOf(971715, 976881, 971715, 960236), EnglishTuning.entries.map { it.limits.scoreLimit })
        assertEquals(0.1877951f, EnglishTuning.BALANCED.limits.threshold, 0.000001f)
    }

    @Test fun repeated() {
        for (raw in listOf("yourr", "goodd", "pleasee", "seee", "lovee", "needd")) {
            val target = raw.dropLast(1)
            val result = run(raw, "wrong" to 100, "other" to 85, "more" to 80, target to 72)
            assertEquals(SelectedRule.REPEATED_TAIL, result.selectedRule)
            assertEquals(target, result.autoText)
            assertNotEquals(target, run(raw, "wrong" to 100, target to 71).autoText)
            assertNull(run(raw, target to 100, known = false).autoText)
            assertNull(run(raw, target to 100, valid = null).autoText)
            assertNull(run(raw, target to 100, norm = 0.19f).autoText)
        }
        assertNull(run("noooo", "no" to 100).autoText)
        assertNull(repeatedTailTarget("HiII"))
    }

    @Test fun dictionaryCounterexamples() {
        val tails = javaClass.getResourceAsStream("/english/repeated-tail.txt")!!.bufferedReader().readLines()
        assertEquals(117, tails.size)
        val extra = "add all bee see too off egg inn odd jazz fizz buzz boss less pass will well full tall small stuff cliff cross press glass class dress guess hello call"
        for (raw in tails + extra.split(' ')) {
            for (valid in listOf(true, null)) {
                assertNull(raw, run(raw, raw.dropLast(1) to 100, valid = valid).autoText)
            }
        }
    }

    @Test fun omissions() {
        for ((raw, top, expected) in listOf(
            Triple("frend", "trend", "friend"), Triple("evry", "very", "every"), Triple("happend", "happens", "happened"),
        )) {
            assertEquals(expected, run(raw, top to 100, expected to 93).autoText)
            assertEquals(top, run(raw, top to 100, expected to 92).autoText)
            assertEquals(top, run(raw, top to 100, expected to 93, norm = 0.27f).autoText)
            assertEquals(top, run(raw, top to 100, expected to 93, profile = EnglishTuning.CONSERVATIVE).autoText)
        }
        assertEquals("thanks", run("thnks", "thanks" to 100, "thinks" to 98).autoText)
        assertEquals("need", run("needd", "needed" to 100, "need" to 90).autoText)
        assertFalse(isSingleInternalOmission("frend", "frends"))
        assertFalse(isSingleInternalOmission("frend", "afr end"))
    }

    @Test fun adjacentNeedsAdditionalEvidence() {
        val good = TailEvidence(0.18f, 110)
        for (raw in listOf("youi", "yourt")) {
            val pair = raw.dropLast(1) to 95
            for (bad in listOf(null, TailEvidence(0.179f, 100), TailEvidence(0.2f, 111))) {
                assertNull(run(raw, pair, evidence = bad).autoText)
            }
            assertEquals(pair.first, run(raw, pair, evidence = good, norm = 0.13f).autoText)
            assertNull(run(raw, pair, evidence = good, norm = 0.129f).autoText)
            assertEquals(pair.first, run(raw, pair, prediction = pair.first).autoText)
            assertEquals(pair.first, run(raw, pair, memory = EnglishMemorySnapshot(typoTarget = pair.first)).autoText)
            assertEquals(pair.first, run(raw, pair, profile = EnglishTuning.AGGRESSIVE).autoText)
        }
        assertNull(adjacentTailTarget("testa"))
    }

    @Test fun personalRequiresNativeEvidenceAndInvalidOriginal() {
        val memory = EnglishMemorySnapshot(typoTarget = "right")
        assertEquals("right", run("wrogn", "wrong" to 100, "right" to 90, memory = memory).autoText)
        assertEquals("wrong", run("wrogn", "wrong" to 100, memory = memory).autoText)
        assertEquals("wrong", run("wrogn", "wrong" to 100, "right" to 90, memory = memory, known = false).autoText)
        assertNull(run("wrong", "right" to 90, valid = true, memory = memory).autoText)
        assertNull(run("wrogn", "right" to 90, valid = null, memory = memory).autoText)
    }

    @Test fun grammarExceptions() {
        val i = queryOf("i").copy(pronounIMode = PronounIMode.AUTO)
        assertEquals("I", run("i", query = i).autoText)
        for (q in listOf(queryOf("i"), i.copy(manualLowercaseRequested = true), i.copy(rejected = true),
            i.copy(autoEnabled = false), i.copy(protectedToken = true))) assertNull(run("i", query = q).autoText)
        for (word in listOf("im", "ive", "whats", "dont", "i")) {
            val result = run(word, query = i.copy(raw = word), memory = EnglishMemorySnapshot(protected = true))
            assertEquals(Decision.REJECTED, result.decision)
            assertNull(result.autoText)
        }
    }

    @Test fun nativeScoresComeBeforeDeduplicationAndCutoff() {
        val native = listOf("That" to 5, "other" to 10, "it's" to 167, "it" to 188, "that" to 195)
            .map { NativeItem(it.first, it.second, 8, -1) }
        assertEquals(listOf("that", "it", "it's"), EnglishNextWordRanker.rank("think", native, emptyList()) { true })
    }

    @Test fun automaticInitialUsesBalancedStructure() {
        val q = queryOf("Evry").copy(sentenceStart = true, automaticInitial = true)
        val r = run("Evry", "very" to 100, "every" to 96, query = q)
        assertEquals("Every", r.autoText)
        assertEquals(SelectedRule.INTERNAL_OMISSION, r.selectedRule)
        assertEquals("Evry", r.raw)
        assertNull(run("Evry", "very" to 100, "every" to 96, query = q.copy(sentenceStart = false)).autoText)
    }

    @Test fun rankingAndOffensiveFilter() {
        val native = listOf("GOOD", "morning", "Morning", "night", "bad", "no way", "a.com", "123")
            .map { NativeItem(it, 10, 8, -1) } + NativeItem("invalid", 20, 1, -1) + NativeItem("split", 20, 8, 1)
        val personal = listOf(PersonalPrediction("start", 16.0, 64.0, 3), PersonalPrediction("never", 20.0, 6.0, 1))
        assertEquals(listOf("start", "night", "Morning"), EnglishNextWordRanker.rank("good", native, personal) { it != "bad" })
        assertEquals(" morning", EnglishNextWordRanker.insert("morning", true))
        assertEquals("morning", EnglishNextWordRanker.insert("morning", false))
    }

    @Test fun stalePicksAndHighlight() {
        val k = QueryKey(1, 2, 3, 4, "goodd", 5, 6, 7, 8)
        val row = EnglishDisplayRow.create(k, run(k.raw, "goods" to 100, "good" to 80))
        assertEquals(listOf("goodd", "good", "goods"), row.cells.map { it.token.text })
        assertEquals(listOf(false, true, false), row.cells.map { it.automatic })
        val token = row.cells[1].token
        assertTrue(row.accepts(token))
        for (key in listOf(k.copy(memoryEpoch = 0), k.copy(editorUndoSession = 0), k.copy(wordId = 0),
            k.copy(geometryId = 0), k.copy(contextEpoch = 0), k.copy(settingsEpoch = 0), k.copy(revision = 0))) {
            assertFalse(row.accepts(token.copy(key = key)))
        }
    }
}
