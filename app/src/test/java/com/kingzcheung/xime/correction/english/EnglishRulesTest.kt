package com.kingzcheung.xime.correction.english

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class EnglishRulesTest {
    private val rules = EnglishRules(null)
    private val limit = 971715
    private val high = 0x10000001
    private val completion = 0x10000002
    private val ordinary = queryOf("teh")

    private fun item(text: String, score: Int = 500000, flags: Int = high, split: Int = -1) =
        NativeItem(text, score, flags, split)

    private fun engine(
        vararg items: NativeItem,
        empty: List<NativeItem> = emptyList(),
        norm: Float? = 0.5f,
        valid: Boolean? = false,
        frequency: Int = -1,
    ) = FixtureEngine(NativeBatch(items.toList(), empty, frequency, valid), norm)

    private fun run(q: Query, e: EnglishEngine = engine(item("the"))) =
        rules.suggest(q, e, System.nanoTime() + 5_000_000_000L) { false }

    @Test fun allFrozenRowsAndDecisions() {
        for (f in fixtures()) {
            val e = FixtureEngine(f.batch, f.normalized)
            val r = run(f.query, e)
            assertEquals(f.query.raw, f.decision, r.decision)
            assertEquals(f.primary, r.primaryText)
            assertEquals(f.primary.takeIf { f.decision == Decision.AUTO }, r.autoText)
            assertEquals(f.corrections, r.corrections.map { it.text })
            assertEquals(f.completions, r.completions.map { it.text })
            assertTrue(r.emojiByWord.isEmpty())
            assertEquals(if (f.normalized == null) 0 else 1, e.scores.size)
        }
    }

    @Test fun firstScreenWhenAutoIsOff() {
        val f = fixtures().single { it.query.raw == "Aople" }
        val r = run(f.query.copy(autoEnabled = false), FixtureEngine(f.batch, f.normalized))
        assertEquals(Decision.DISABLED, r.decision)
        assertNull(r.autoText)
        assertEquals("Apple", r.primaryText)
        assertEquals(listOf("Aople", "Apple", "Ample"), listOf(r.raw) + r.corrections.take(2).map { it.text })
        assertEquals(357934, r.corrections.first().score)
    }

    @Test fun exactSnapshotAndNormalizedArguments() {
        val q = queryOf("Aople").copy(taps = listOf(Tap(0, 5, 7)))
        val e = engine(item("apple", 428000))
        val r = run(q, e)
        assertSame(q, e.queries.single())
        assertEquals(Triple("Aople", "Apple", 428000), e.scores.single())
        assertEquals(Triple(q.session, q.revision, q.raw), Triple(r.session, r.revision, r.raw))
    }

    @Test fun codePointLimitNeverTruncates() {
        for (letter in listOf("t", "𐐨")) {
            val e = engine()
            for (n in listOf(47, 48, 49, 47)) {
                val raw = letter.repeat(n)
                val result = run(queryOf(raw), e)
                if (n >= 48) {
                    assertEquals(Decision.INCOMPLETE, result.decision)
                    assertEquals(raw, result.primaryText)
                    assertTrue(result.corrections.isEmpty())
                }
            }
            assertEquals(listOf(letter.repeat(47), letter.repeat(47)), e.queries.map { it.raw })
        }
    }

    @Test fun oneSurrogatePairAt47CodePoints() {
        val q = queryOf("t".repeat(46) + "🍏")
        assertEquals(48, q.raw.length)
        val e = engine()
        run(q, e)
        assertSame(q, e.queries.single())
    }

    @Test fun noWhitespaceInAnyDeliveredWord() {
        for (separator in listOf(" ", "\t", "\u00a0", "\u2028", "\u2002", "\n", "\u0085")) {
            val e = engine(item("a${separator}b", 980000, 3), item("a${separator}c", 970000, completion),
                item("the"), item("then", 400000, completion))
            val r = run(ordinary, e)
            assertEquals("the", r.autoText)
            assertEquals("the", r.primaryText)
            assertEquals("the", r.corrections.single().text)
            assertEquals("then", r.completions.single().text)
            val invalid = run(queryOf("a${separator}b"), e)
            assertEquals(Decision.INCOMPLETE, invalid.decision)
            assertEquals("", invalid.primaryText)
            assertEquals(1, e.queries.size)
        }
    }

    @Test fun emptyInvalidAndExpiredNeverAuthorize() {
        val e = engine(item("the"))
        assertEquals(Decision.INCOMPLETE, run(queryOf(""), e).decision)
        assertEquals(Decision.INCOMPLETE, rules.suggest(ordinary, e, System.nanoTime() - 1) { false }.decision)
        assertEquals(Decision.INCOMPLETE, rules.suggest(ordinary, e, Long.MAX_VALUE) { true }.decision)
        assertTrue(e.queries.isEmpty())
        val failed = run(queryOf("im"), FixtureEngine(null))
        assertEquals(Decision.INCOMPLETE, failed.decision)
        assertNull(failed.autoText)
        assertEquals("im", failed.primaryText)
        assertTrue(failed.corrections.isEmpty() && failed.completions.isEmpty())
    }

    @Test fun engineFailuresDiscardTheWholeRow() {
        val queryFailure = object : EnglishEngine by engine() {
            override fun query(q: Query, deadlineNanos: Long, cancelled: () -> Boolean): NativeBatch =
                error("查询失败")
        }
        val scoreFailure = object : EnglishEngine by engine(item("the"), item("then", flags = completion)) {
            override fun normalizedScore(typed: String, target: String, score: Int): Float =
                throw UnsatisfiedLinkError("归一分接口不可用")
        }
        for (row in listOf(run(queryOf("im"), queryFailure), run(ordinary, scoreFailure))) {
            assertEquals(Decision.INCOMPLETE, row.decision)
            assertEquals(row.raw, row.primaryText)
            assertNull(row.autoText)
            assertTrue(row.corrections.isEmpty() && row.completions.isEmpty())
        }
    }

    @Test fun cancellationAfterQueryOrScoreDropsWholeRow() {
        for (afterScore in listOf(false, true)) {
            val e = engine(item("the"))
            val r = rules.suggest(ordinary, e, System.nanoTime() + 5_000_000_000L) {
                if (afterScore) e.scores.isNotEmpty() else e.queries.isNotEmpty()
            }
            assertEquals(Decision.INCOMPLETE, r.decision)
            assertTrue(r.corrections.isEmpty())
            assertNull(r.autoText)
            assertEquals(if (afterScore) 1 else 0, e.scores.size)
        }
    }

    @Test fun nfcApostrophesAndLocaleIndependentKeys() {
        assertEquals("é'it", rules.memoryKey("E\u0301’IT"))
        assertTrue(rules.caseOnly("É’it", "e\u0301'IT"))
        assertFalse(rules.caseOnly("it's", "it’s"))
        assertFalse(rules.caseOnly("im", "I'm"))
        assertFalse(rules.caseOnly("Aople", "Apple"))
    }

    @Test fun caseOnlyBlocksEvenWhitelistAndNeverPromotesRunnerUp() {
        for ((raw, text) in listOf("ok" to "OK", "btw" to "BTW", "mL" to "ml", "i" to "I", "oak" to "Oak")) {
            val e = engine(item(text, 999999, 3), item("other", 900000), norm = null)
            val r = run(queryOf(raw).copy(sentenceStart = false), e)
            assertTrue(rules.caseOnly(raw, text))
            assertNull(raw, r.autoText)
            assertEquals(raw, r.primaryText)
            assertEquals(text, r.corrections.first().text)
        }
    }

    @Test fun onlyApprovedFormsOverrideRealWordOrShortLength() {
        val pairs = mapOf(
            "dont" to "don't", "Dont" to "Don't", "didnt" to "didn't",
            "cant" to "can't", "wont" to "won't",
            "im" to "I'm", "Im" to "I'm", "ive" to "I've", "Ive" to "I've",
            "whats" to "what's", "Whats" to "What's", "youll" to "you'll",
        )
        for ((raw, expected) in pairs) {
            for (bos in listOf(true, false)) {
                val q = queryOf(raw).copy(sentenceStart = bos, previousWord = if (bos) null else "think")
                val r = run(q, engine(item("other"), valid = true, frequency = 53, norm = null))
                assertEquals(raw, expected, r.autoText)
                assertEquals(Word(expected, WordKind.CORRECTION, null), r.corrections.first())
            }
        }
    }

    @Test fun independentSwitchesDoNotFallBackToOrdinary() {
        for (common in ApostropheMode.entries) for (ambiguous in ApostropheMode.entries) {
            val policy = ApostrophePolicy(common, ambiguous)
            for (raw in listOf("dont", "Dont", "im", "ive", "whats")) {
                val q = queryOf(raw).copy(apostrophes = policy)
                val gate = rules.classify(q)
                val mode = if (raw.equals("dont", true)) common else ambiguous
                val r = run(q, engine(item("different", Int.MAX_VALUE, 3)))
                assertEquals(mode == ApostropheMode.AUTO, r.autoText != null)
                assertEquals(gate.approvedText, r.corrections.first().text)
                assertEquals(r.autoText ?: raw, r.primaryText)
            }
        }
    }

    @Test fun canonicalDuplicatesDoNotRepeatApprovedItem() {
        val r = run(queryOf("dont"), engine(item("don’t"), item("don't", 470000)))
        assertEquals("don't", r.autoText)
        assertEquals(Word("don't", WordKind.CORRECTION, 500000), r.corrections.single())
    }

    @Test fun modalPerfectFollowsCommonSwitch() {
        for (verb in listOf("could", "should", "would", "might", "must")) {
            val raw = verb + "ve"
            val target = verb + "'ve"
            val q = queryOf(raw).copy(sentenceStart = false, previousWord = "think")
            assertEquals(RulePath.COMMON, rules.classify(q).path)
            assertEquals(raw, target, run(q, engine()).autoText)
            val off = q.copy(apostrophes = q.apostrophes.copy(common = ApostropheMode.SUGGEST_ONLY))
            val row = run(off, engine(item(target, 999999, 3)))
            assertNull(raw, row.autoText)
            assertEquals(target, row.corrections.single().text)
        }
    }

    @Test fun heLetsKeepsVerbAndOffersContractionWithoutNativeHint() {
        val q = queryOf("lets").copy(sentenceStart = false, previousWord = "He")
        assertEquals(RulePath.SUGGEST_ONLY, rules.classify(q).path)
        val row = run(q, engine())
        assertEquals(Decision.KEEP, row.decision)
        assertNull(row.autoText)
        assertEquals("lets", row.primaryText)
        assertEquals("let's", row.corrections.single().text)
    }

    @Test fun unapprovedContractionsOnlySuggest() {
        for ((raw, target) in listOf(
            "its" to "it's", "well" to "we'll", "were" to "we're", "id" to "I'd",
            "shell" to "she'll", "hell" to "he'll", "couldntve" to "couldn't've",
        )) {
            val r = run(queryOf(raw), engine(item(target, 999999, 3), item("next")))
            assertNull(r.autoText)
            assertEquals(raw, r.primaryText)
            assertEquals(target, r.corrections.first().text)
        }
    }

    @Test fun protectionPrecedesBothGroups() {
        for (raw in listOf("im", "ive", "whats", "dont")) {
            val q = queryOf(raw)
            assertEquals(Decision.REJECTED, run(q.copy(rejected = true)).decision)
            assertEquals(Decision.PROTECTED, run(q.copy(protectedToken = true)).decision)
            for (signal in listOf("ACRONYM", "Abbrev", "alias", "PinYin", "拼音")) {
                assertNull(run(q.copy(sentenceStart = false, previousWord = signal)).autoText)
            }
        }
        for (raw in listOf("IM", "IVE", "WHATS", "iM", "iVe", "wHaTs", "DoNt")) {
            assertEquals(Decision.PROTECTED, run(queryOf(raw)).decision)
        }
    }

    @Test fun sentenceMiddleAndNames() {
        for (word in listOf("Ask", "CALL", "meet", "dear")) {
            for (raw in listOf("Ive", "Jhon", "Dont")) {
                assertNull(run(queryOf(raw).copy(sentenceStart = false, previousWord = word)).autoText)
            }
        }
        for ((raw, target) in mapOf("Jhon" to "John", "Aople" to "Apple", "Converzation" to "Conversation")) {
            val q = queryOf(raw)
            val e = engine(item(target.lowercase()))
            assertEquals(target, run(q, e).autoText)
            val previous = if (raw == "Jhon") "Ask" else "think"
            val r = run(q.copy(sentenceStart = false, previousWord = previous), e)
            assertNull(r.autoText)
            assertEquals(raw, r.primaryText)
            assertEquals(target, r.corrections.first().text)
        }
    }

    @Test fun syllableBoundariesDoNotBlockEnglish() {
        // 归档 #35、83、90、145 的首项和归一分，词频和空输入模拟。
        for ((raw, first, norm) in listOf(
            Triple("mesage", item("message", 386377), 0.3312f),
            Triple("yuo", item("you", 320083), 0.2134f),
            Triple("abotu", item("about", 394053), 0.3152f),
            Triple("youre", item("you're", 742304, 0x30000001), 0.6186f),
        )) {
            val e = engine(first, norm = norm)
            assertEquals(raw, first.text, run(queryOf(raw), e).autoText)
            assertEquals(if (raw == "youre") 0 else 1, e.scores.size)
        }
        assertEquals(RulePath.ORDINARY, rules.classify(queryOf("ni")).path)
    }

    @Test fun explicitPinyinAndSignalsOverrideStrongSuggestions() {
        // 归档 #185–190 的拼写，合成强候选，避免因低分保留而漏测保护。
        val e = engine(item("other", Int.MAX_VALUE, 3))
        for (raw in listOf("nihao", "xiexie", "zaijian", "zhongguo", "woaini", "pinyin")) {
            val row = run(queryOf(raw), e)
            assertEquals(raw, Decision.PROTECTED, row.decision)
            assertEquals(raw, row.primaryText)
            assertNull(row.autoText)
        }
        for (word in listOf("PinYin", "拼音")) {
            val q = queryOf("ni").copy(sentenceStart = false, previousWord = word)
            assertEquals(Decision.PROTECTED, run(q, e).decision)
        }
    }

    @Test fun addressesCodesPinyinAndAbbreviations() {
        for (raw in listOf("@teh", "a.b", "https://t", "t_1", "t-b", "teh2", "x/y", "teh’",
            "zhongwen", "beijing", "xi'an", "woaini", "brb", "lmao", "km")) {
            assertEquals(raw, Decision.PROTECTED, run(queryOf(raw)).decision)
        }
        assertEquals("they’", run(queryOf("teh’"), engine(item("they"))).corrections.first().text)
    }

    @Test fun realWordUnknownAttributeAndNonWordEntry() {
        for (valid in listOf(true, null, false)) {
            val r = run(ordinary, engine(item("the"), valid = valid, frequency = 0))
            assertEquals(if (valid == false) "the" else null, r.autoText)
            assertEquals("the", r.corrections.single().text)
        }
    }

    @Test fun splitWhitespaceAndEmojiFilteredBeforeChoosing() {
        val invalid = listOf(" ", "\t", "\n", "\r", "\u0085", "\u00a0", "\u2003", "\u202f", "\u3000")
            .map { item("a${it}word", 900000) } + item("joined", 899999, split = 2)
        assertTrue(rules.withoutSplits(invalid).isEmpty())
        val symbols = listOf("🍏", "☀️", "⭐", "〰", "〽", "㊗", "㊙")
        val all = invalid + symbols.map { item(it, 880000) } + item("the")
        val result = run(ordinary, engine(*all.toTypedArray()))
        assertEquals("the", result.autoText)
        assertEquals("the", result.corrections.single().text)
        assertTrue(run(ordinary, engine(*invalid.toTypedArray())).corrections.isEmpty())
    }

    @Test fun limitBeforeFilteringAndCodePointTieBreaks() {
        val top = (1..18).map { item("split $it", 900000) }
        assertNull(run(ordinary, engine(*(top + item("the")).toTypedArray())).autoText)
        val ties = engine(item("bb"), item("aa"), item("𐐨"), item("aa"), item("long"))
        assertEquals(listOf("𐐨", "aa", "bb"), run(ordinary, ties).corrections.map { it.text })
    }

    @Test fun dedupAfterCapitalizingAndKeepHighestScore() {
        val r = run(queryOf("Aople"), engine(item("aople", 760000), item("apple", 990000),
            item("Apple", 800000), item("ample", 700000)))
        assertEquals(listOf("Apple", "Ample"), r.corrections.map { it.text })
        assertEquals(990000, r.corrections.first().score)
    }

    @Test fun completionNeverPromotesAnAutomaticCandidate() {
        val r = run(ordinary, engine(item("tehran", 999999, completion), item("the"),
            item("tech", 2, completion), item("ten", 1, completion), norm = null))
        assertNull(r.autoText)
        assertEquals(listOf("tehran", "tech"), r.completions.map { it.text })
        assertEquals("the", r.corrections.single().text)
    }

    @Test fun floatFormulaAndNormalizedBoundaries() {
        val limits = rules.thresholds()
        assertEquals(limit, limits.scoreLimit)
        assertEquals(0.1877951f, limits.threshold, 0.0000001f)
        for (norm in listOf(Math.nextDown(limits.threshold), Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY)) {
            val e = engine(item("the"), item("other", 400000, 3), norm = norm)
            assertNull(run(ordinary, e).autoText)
            assertEquals("the", e.scores.single().second)
        }
        assertEquals("the", run(ordinary, engine(item("the", 10), norm = limits.threshold)).autoText)
    }

    @Test fun kindsAndAutoFlag() {
        assertEquals("the", run(ordinary, engine(item("the", flags = 3), norm = null)).autoText)
        assertEquals("the", run(ordinary, engine(item("the", flags = 7))).autoText)
        assertNull(run(ordinary, engine(item("the", flags = 1), item("next", 10, 3), norm = null)).autoText)
        assertNull(run(ordinary, engine(item("the", flags = 0x10000008))).autoText)
    }

    @Test fun typedEntryAndSingleLetterRequireStrictAllows() {
        for (raw in listOf("teh", "x")) {
            fun evaluate(score: Int, vararg empty: NativeItem): String? {
                val items = mutableListOf(item("the", score))
                if (raw.length > 1) items.add(item(raw, 5, 0))
                return run(queryOf(raw), engine(*items.toTypedArray(), empty = empty.toList())).autoText
            }
            assertNull(evaluate(limit))
            assertEquals("the", evaluate(limit + 1))
            assertNull(evaluate(limit, item("the", 80), item(raw, 60)))
            assertEquals("the", evaluate(limit, item("the", 81), item(raw, 60)))
            assertEquals("the", evaluate(limit, item("the", 10)))
        }
    }

    @Test fun strongTypedEntryRequiresRawFloorAndPredictionBonus() {
        fun evaluate(score: Int, lead: Int, flags: Int = high, raw: String = "teh"): String? {
            val target = if (raw == "teh") "the" else "The"
            val e = engine(item(raw, limit + 2, 0), item(target, score, flags),
                empty = listOf(item(raw, 100), item(target, 100 + lead)))
            return run(queryOf(raw), e).autoText
        }
        assertNull(evaluate(limit - 1, 50, 3))
        assertEquals("the", evaluate(limit, -5, 3))
        assertNull(evaluate(limit + 3, 9))
        assertEquals("the", evaluate(limit + 3, 10))
        assertNull(evaluate(limit + 2, 14))
        assertEquals("the", evaluate(limit + 2, 15))
        // 这两例用合成的 Teh / The 预测验证加分边界。仅有小写预测时两项都按 0 分，保留 Teh。
        assertNull(evaluate(limit + 3, 14, raw = "Teh"))
        assertEquals("The", evaluate(limit + 3, 15, raw = "Teh"))
    }
}
