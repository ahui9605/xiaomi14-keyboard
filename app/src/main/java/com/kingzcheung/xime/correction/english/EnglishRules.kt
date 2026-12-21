package com.kingzcheung.xime.correction.english

import java.text.Normalizer
import java.util.Locale

class EnglishRules(
    @Suppress("UNUSED_PARAMETER") keywords: Nothing? = null,
    private val tuning: EnglishTuning = EnglishTuning.LEGACY,
) {
    fun memoryKey(raw: String): String = canonical(raw).lowercase(Locale.ROOT)

    fun caseOnly(raw: String, target: String): Boolean =
        canonical(raw) != canonical(target) && memoryKey(raw) == memoryKey(target)

    fun thresholds(): Limits = tuning.limits

    private fun hasWhitespace(text: String) = text.any { it.isWhitespace() || it == '\u0085' }

    fun withoutSplits(items: List<NativeItem>): List<NativeItem> = items.filter { item ->
        item.secondWordIndex == -1 && item.text.isNotEmpty() && !hasWhitespace(item.text)
    }

    fun classify(q: Query): Gate {
        val raw = q.raw
        val key = memoryKey(raw)
        val previous = q.previousWord?.lowercase(Locale.ROOT)
        val initial = raw.firstOrNull()?.isUpperCase() == true
        val mixed = raw.drop(1).any { it.isUpperCase() }
        val contraction = CONTRACTIONS[key]
        val capitalInSentence = initial && !q.sentenceStart
        val exactShape = raw == key || raw == key.replaceFirstChar { it.uppercaseChar() }
        if (q.protectedToken || q.rejected || raw.isEmpty() || mixed ||
            (contraction != null && !exactShape) ||
            raw.any { !it.isLetter() && it != '\'' && it != '’' } ||
            key.startsWith('\'') || key.endsWith('\'') || "''" in key ||
            previous in SIGNALS || (capitalInSentence && previous in NAME_SIGNALS) ||
            (capitalInSentence && contraction == null) || key in ABBREVIATIONS ||
            key in PINYIN_PHRASES
        ) {
            return Gate(RulePath.PROTECT, null, false)
        }
        if (contraction == null) return Gate(RulePath.ORDINARY, null, true)
        val (path, text) = contraction
        val target = if (initial) text.replaceFirstChar { it.uppercaseChar() } else text
        val mode = when (path) {
            RulePath.COMMON -> q.apostrophes.common
            RulePath.AMBIGUOUS -> q.apostrophes.ambiguous
            else -> ApostropheMode.SUGGEST_ONLY
        }
        return Gate(path, target, mode == ApostropheMode.AUTO)
    }

    fun suggest(
        q: Query,
        engine: EnglishEngine,
        deadlineNanos: Long,
        cancelled: () -> Boolean,
    ): ResultEn = suggest(q, engine, deadlineNanos, EnglishMemorySnapshot(), null, cancelled)

    fun suggest(
        q: Query,
        engine: EnglishEngine,
        deadlineNanos: Long,
        memory: EnglishMemorySnapshot,
        evidence: TailEvidence? = null,
        cancelled: () -> Boolean,
    ): ResultEn {
        if (q.automaticInitial && q.sentenceStart && q.raw.isNotEmpty() && q.raw.first() in 'A'..'Z' &&
            q.raw.length > 1 && q.raw.drop(1).all { it in 'a'..'z' }
        ) {
            val lower = q.copy(raw = q.raw.lowercase(Locale.US), automaticInitial = false)
            val result = suggest(lower, engine, deadlineNanos, memory, evidence, cancelled)
            fun capital(text: String) = text.replaceFirstChar { it.uppercaseChar() }
            return result.copy(
                raw = q.raw, autoText = result.autoText?.let(::capital), primaryText = capital(result.primaryText),
                corrections = result.corrections.map { it.copy(text = capital(it.text)) },
                completions = result.completions.map { it.copy(text = capital(it.text)) },
            )
        }
        fun expired() = cancelled() || System.nanoTime() - deadlineNanos >= 0
        fun incomplete(primary: String = q.raw) = ResultEn(
            q.session, q.revision, q.raw, emptyList(), emptyList(), null, primary,
            emptyMap(), Decision.INCOMPLETE, SelectedRule.TIMEOUT,
        )
        // 异常快照只保留 raw 供核对，不能把整段文字当候选回传。
        if (hasWhitespace(q.raw)) return incomplete("")
        if (q.raw.codePointCount(0, q.raw.length) !in 1..47 || expired()) return incomplete()
        val gate = classify(if (memory.protected) q.copy(rejected = true) else q)
        if (expired()) return incomplete()
        val batch = engineCall { engine.query(q, deadlineNanos, cancelled) } ?: return incomplete()
        if (expired()) return incomplete()

        val prepared = ranked(batch.items).map { restore(it, q.raw) }
        val typed = prepared.firstOrNull { it.text == q.raw }
        val original = canonical(q.raw)
        val candidates = withoutSplits(prepared.distinctBy { canonical(it.text) }).filter {
            canonical(it.text) != original && it.kind in DISPLAY_KINDS && !isEmoji(it.text)
        }
        val first = candidates.firstOrNull()
        val raw = q.raw
        var selected = when (gate.path) {
            RulePath.PROTECT -> if (q.rejected || memory.protected) SelectedRule.REJECTED else SelectedRule.PROTECTED
            RulePath.COMMON -> SelectedRule.CONTRACTION_COMMON
            RulePath.AMBIGUOUS -> SelectedRule.CONTRACTION_AMBIGUOUS
            else -> SelectedRule.NATIVE
        }
        val pronoun = raw == "i" && gate.allowAuto && q.pronounIMode == PronounIMode.AUTO &&
            q.autoEnabled && !q.manualLowercaseRequested
        fun allowed(item: NativeItem): Boolean {
            val count = memory.bigrams[memoryKey(item.text)] ?: 0.0
            val extra = if (count >= 12) 4 else if (count >= 6) 2 else 0
            return allows(raw, typed, item, batch.emptyInput, minOf(extra, tuning.personalBonusLimit))
        }
        val norms = mutableMapOf<NativeItem, Float>()
        fun norm(item: NativeItem): Float = norms.getOrPut(item) {
            if (expired()) Float.NaN else engine.normalizedScore(raw, item.text, item.score)
        }
        fun eligible(item: NativeItem): Boolean =
            item.kind == CORRECTION && item.score > 0 && !caseOnly(raw, item.text) &&
                !missingApostrophe(raw, item.text) && allowed(item) && !expired() && engine.isValidWord(item.text)
        fun promote(item: NativeItem, rule: SelectedRule): String {
            selected = rule
            return item.text
        }
        fun ordinary(top: NativeItem): String? {
            if (top.kind == COMPLETION || missingApostrophe(raw, top.text)) return null
            if (caseOnly(raw, top.text)) {
                if (top.kind != WHITELIST && allowed(top)) norm(top)
                return null
            }
            fun target(text: String?, k: Int, ratio: Double, floor: Float): NativeItem? {
                if (text == null || top.score <= 0) return null
                val item = candidates.take(k).firstOrNull { it.text == text } ?: return null
                return item.takeIf {
                    it.score.toDouble() / top.score >= ratio && eligible(it) && norm(it).isFinite() && norm(it) >= floor
                }
            }
            val tuned = tuning != EnglishTuning.LEGACY && raw.isLowerEnglish()
            if (tuned && raw.takeLastWhile { it == raw.last() }.length >= 4) return null
            val repeat = repeatedTailTarget(raw)
            if (tuned) {
                target(repeat, tuning.repeatTopK, tuning.repeatMinRatio, tuning.repeatMinNorm)?.let {
                    return promote(it, SelectedRule.REPEATED_TAIL)
                }
                if (memory.typoTarget != null && memory.typoTarget != repeat && memory.typoTarget != adjacentTailTarget(raw)) {
                    candidates.firstOrNull { it.text == memory.typoTarget && eligible(it) }?.let {
                        return promote(it, SelectedRule.PERSONAL_TYPO)
                    }
                }
                val second = candidates.getOrNull(1)
                if (tuning.omissionMinRatio > 0 && repeat == null && second != null &&
                    top.kind == CORRECTION && singleSubstitutionOrSwap(raw, top.text) &&
                    isSingleInternalOmission(raw, second.text) && allowed(top) &&
                    target(second.text, 2, tuning.omissionMinRatio, tuning.omissionMinNorm) != null &&
                    norm(top).isFinite() && norm(second) + tuning.omissionMaxGap >= norm(top)
                ) return promote(second, SelectedRule.INTERNAL_OMISSION)
            }
            val adjacent = adjacentTailTarget(raw)
            val guardedTail = tuning != EnglishTuning.LEGACY && (top.text == adjacent || top.text == repeat)
            if (!guardedTail && allowed(top) && (top.kind == WHITELIST ||
                    norm(top).isFinite() && norm(top) >= thresholds().threshold)
            ) return top.text
            if (tuning.adjacentMinRatio > 0) {
                val tail = adjacent ?: return null
                val context = batch.emptyInput.any { it.text == tail && it.kind == 8 && it.secondWordIndex == -1 } &&
                    batch.emptyInput.none { it.text == raw }
                if (tuning == EnglishTuning.AGGRESSIVE || evidence?.supports == true ||
                    context || memory.typoTarget == tail
                ) target(tail, 3, tuning.adjacentMinRatio, tuning.adjacentMinNorm)?.let {
                    return promote(it, SelectedRule.ADJACENT_TAIL)
                }
            }
            return null
        }
        val primary = when {
            !gate.allowAuto -> null
            pronoun -> "I".also { selected = SelectedRule.PRONOUN_I }
            gate.approvedText != null -> gate.approvedText
            batch.validOriginal != false || first == null -> null
            else -> (engineCall { ordinary(first).orEmpty() } ?: return incomplete()).ifEmpty { null }
        }
        val decision = when {
            q.rejected || memory.protected -> Decision.REJECTED
            gate.path == RulePath.PROTECT -> Decision.PROTECTED
            !q.autoEnabled -> Decision.DISABLED
            primary != null -> Decision.AUTO
            else -> Decision.KEEP
        }
        val (corrections, completions) = arrange(candidates, if (pronoun) "I" else gate.approvedText)
        if (expired()) return incomplete()
        return ResultEn(
            q.session, q.revision, q.raw, corrections, completions,
            primary.takeIf { decision == Decision.AUTO }, primary ?: q.raw, emptyMap(), decision, selected, batch.validOriginal,
        )
    }

    // 只处理引擎调用失败和原生库链接失败，整行作废。
    private inline fun <T> engineCall(call: () -> T): T? = try {
        call()
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        null
    } catch (_: Exception) {
        null
    } catch (_: LinkageError) {
        null
    }

    // 对照 HeliBoard 4.2 Suggest、AutoCorrectionUtils 与实验 e41f079 的允许条件。
    private fun allows(
        raw: String,
        typed: NativeItem?,
        first: NativeItem,
        predictions: List<NativeItem>,
        personalBonus: Int,
    ): Boolean {
        val whitelist = first.kind == WHITELIST
        if (!whitelist && first.kind != SHORTCUT && first.kindAndFlags and AUTO_FLAG == 0) return false
        val limit = tuning.limits.scoreLimit
        if (!whitelist && (raw.length <= 1 || typed != null) && first.score <= limit) {
            val empty = ranked(predictions)
            val candidate = empty.firstOrNull { it.text == first.text } ?: return false
            val original = empty.firstOrNull { it.text == raw }
            if (original != null && candidate.score.toLong() - original.score <= 20) return false
        }
        if (typed == null || typed.score <= limit) return true
        if (first.score < limit) return false
        val empty = ranked(predictions)
        fun score(text: String) = empty.firstOrNull { it.text == text }?.score?.toLong() ?: 0L
        var bonus = personalBonus + if (whitelist) 20 else 0
        if (raw.all { it in 'a'..'z' || (it.code < 128 && !it.isLetter()) }) bonus += 5
        if (first.score > typed.score) bonus += 5
        return score(first.text) + bonus >= score(raw) + 20
    }

    private fun arrange(items: List<NativeItem>, approved: String?): Pair<List<Word>, List<Word>> {
        val corrections = mutableListOf<Word>()
        val completions = mutableListOf<Word>()
        if (approved != null) {
            val score = items.firstOrNull { canonical(it.text) == approved }?.score
            corrections.add(Word(approved, WordKind.CORRECTION, score))
        }
        for (item in items) {
            if (approved != null && canonical(item.text) == approved) continue
            if (item.kind == COMPLETION) {
                completions.add(Word(item.text, WordKind.COMPLETION, item.score))
            } else {
                corrections.add(Word(item.text, WordKind.CORRECTION, item.score))
            }
        }
        // 只动第三格的展示次序，首纠正保持原位。
        if (corrections.size >= 3) {
            val root = memoryKey(corrections.first().text)
            val plurals = setOf(root + "s", root + "es")
            if (memoryKey(corrections[1].text) in plurals) {
                val i = corrections.indexOfFirst {
                    val key = memoryKey(it.text)
                    key.length > root.length && key.startsWith(root) && key !in plurals
                }
                if (i > 1) corrections.add(1, corrections.removeAt(i))
            }
        }
        return corrections.take(3) to completions.take(2)
    }

    private fun restore(item: NativeItem, raw: String): NativeItem {
        val text = item.text
        var word = when {
            raw.length > 1 && raw.all { it.isUpperCase() } -> text.uppercase(Locale.US)
            raw.first().isUpperCase() && raw.count { it.isUpperCase() } == 1 ->
                text.replaceFirstChar { it.uppercaseChar() }
            else -> text
        }
        val quotes = raw.takeLastWhile { it == '\'' || it == '’' }
        if (quotes.isNotEmpty()) {
            word += if ('\'' in word || '’' in word) quotes.drop(1) else quotes
        }
        return if (word == text) item else item.copy(text = word)
    }

    private fun missingApostrophe(raw: String, target: String): Boolean {
        val key = memoryKey(target)
        return '\'' in key && key.replace("'", "") == memoryKey(raw)
    }

    private companion object {
        const val CORRECTION = 1
        const val COMPLETION = 2
        const val WHITELIST = 3
        const val SHORTCUT = 7
        const val AUTO_FLAG = 0x10000000
        const val OOV_CORRECTION = 10
        val DISPLAY_KINDS = setOf(CORRECTION, COMPLETION, WHITELIST, SHORTCUT, OOV_CORRECTION)
        val NativeItem.kind get() = kindAndFlags and 0xff

        fun ranked(items: List<NativeItem>) = items.toSortedSet(nativeOrder).take(18)

        fun canonical(s: String) = if (s.all { it.code < 128 }) s
            else Normalizer.normalize(s, Normalizer.Form.NFC).replace('’', '\'')

        fun isEmoji(s: String) = s.codePoints().anyMatch {
            it >= 0x1F000 || it in 0x2600..0x27BF || it in 0x2190..0x21FF ||
                it in 0x2B00..0x2BFF || it == 0x3030 || it == 0x303D || it == 0x3297 || it == 0x3299 ||
                it == 0xFE0F || it == 0x20E3 || it == 0x00A9 || it == 0x00AE
        }

        val SIGNALS = setOf("acronym", "abbrev", "alias", "pinyin", "拼音")
        val NAME_SIGNALS = setOf("ask", "call", "meet", "dear")
        val ABBREVIATIONS = setOf(
            "lol", "lmao", "rofl", "brb", "afk", "ttyl", "omg", "btw", "idk", "tbh", "imo",
            "imho", "fyi", "asap", "irl", "thx", "np", "nvm", "smh", "ikr", "jk", "omw",
            "kg", "mg", "km", "cm", "mm", "ml", "gb", "mb", "kb", "hz", "mhz", "ghz",
        )

        // 按 BRO-466 冻结并补入情态动词 + 've。规范键只定位分组，原形和上文保护先于组开关。
        val CONTRACTIONS = buildMap<String, Pair<RulePath, String>> {
            fun group(path: RulePath, targets: String) {
                for (target in targets.split(' ')) {
                    val key = target.lowercase(Locale.ROOT).replace("'", "")
                    check(put(key, path to target) == null)
                }
            }
            group(
                RulePath.COMMON,
                "don't doesn't didn't isn't aren't wasn't weren't haven't hasn't hadn't can't " +
                    "won't wouldn't shouldn't couldn't mustn't needn't mightn't shan't ain't " +
                    "could've should've would've might've must've " +
                    "you're you've you'll you'd we've they're they've they'll they'd that's " +
                    "there's here's who's how's where's when's why's",
            )
            group(RulePath.AMBIGUOUS, "I'm I've what's")
            group(
                RulePath.SUGGEST_ONLY,
                "it's we'll we're I'll I'd he'll she'll he'd she'd we'd he's she's it'd it'll " +
                    "that'll that'd there'll there'd who'll who'd what'll let's",
            )
        }

        // 只保护明确短语。可切成音节的英文错拼照常判断，前词 pinyin / 拼音 由 SIGNALS 保护。
        val PINYIN_PHRASES = setOf(
            "nihao", "nihaoma", "dajiahao", "zaoshanghao", "wanan", "zaijian",
            "xiexie", "bukeqi", "duibuqi", "meiguanxi", "woaini",
            "pinyin", "hanyu", "zhongwen", "zhongguo", "beijing", "shanghai", "xi'an",
        )
    }
}
