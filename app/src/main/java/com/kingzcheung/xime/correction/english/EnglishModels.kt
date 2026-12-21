package com.kingzcheung.xime.correction.english

enum class WordKind { CORRECTION, COMPLETION }

/** index 为词内 UTF-16 偏移，坐标相对同版键区，缺点由引擎回退到键中心。 */
data class Tap(val index: Int, val xPx: Int, val yPx: Int)

data class KeyRect(
    val codePoint: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val hitLeft: Int,
    val hitTop: Int,
    val hitRight: Int,
    val hitBottom: Int,
    val row: Int,
)

/** keys 按不可变快照交付，构造前复制之后仍需修改的列表。 */
data class Geometry(
    val id: Long,
    val width: Int,
    val height: Int,
    val pitchX: Int,
    val pitchY: Int,
    val keys: List<KeyRect>,
)

enum class PronounIMode { KEEP, AUTO }

data class NextWordQuery(
    val previousWord: String,
    val sentenceStart: Boolean,
    val geometryId: Long,
    val session: Long,
)

data class EnglishMemorySnapshot(
    val protected: Boolean = false,
    val typoTarget: String? = null,
    val bigrams: Map<String, Double> = emptyMap(),
)

data class TailEvidence(val displacement: Float, val intervalMillis: Long) {
    val supports get() = displacement.isFinite() && displacement >= 0.18f && intervalMillis in 0..110
}

enum class SelectedRule {
    NATIVE, CONTRACTION_COMMON, CONTRACTION_AMBIGUOUS, PRONOUN_I, REPEATED_TAIL,
    ADJACENT_TAIL, INTERNAL_OMISSION, PERSONAL_TYPO, PROTECTED, REJECTED, TIMEOUT,
}

enum class ApostropheMode { AUTO, SUGGEST_ONLY }

data class ApostrophePolicy(val common: ApostropheMode, val ambiguous: ApostropheMode)

/**
 * 仅在允许建议的框构造快照，交付后不再修改列表。词起点改变、重打、恢复时换 wordId。
 * 同一引擎续搜须同时满足
 * 1. session、wordId 和词起点一致
 * 2. previousWord 和 sentenceStart 一致
 * 3. geometryId 一致
 * 4. 上次成功有效的非空查询到本次 revision 相邻，末尾只加一个码点，已有码点、落点及时间不变。
 * 跳过、取消、回删或替换后由引擎重建遍历。空输入预测不能充当前缀。
 */
data class Query(
    val session: Long,
    val wordId: Long,
    val revision: Long,
    val raw: String,
    val geometryId: Long,
    val taps: List<Tap>,
    val sentenceStart: Boolean,
    val protectedToken: Boolean,
    val previousWord: String?,
    val rejected: Boolean,
    val autoEnabled: Boolean,
    val emojiEnabled: Boolean,
    val apostrophes: ApostrophePolicy,
    val pronounIMode: PronounIMode = PronounIMode.KEEP,
    val manualLowercaseRequested: Boolean = false,
    val automaticInitial: Boolean = false,
)

data class Word(val text: String, val kind: WordKind, val score: Int?)

internal val nativeOrder = compareByDescending<NativeItem> { it.score }
    .thenBy { it.text.codePointCount(0, it.text.length) }
    .thenBy { it.text }

data class NativeItem(
    val text: String,
    val score: Int,
    val kindAndFlags: Int,
    val secondWordIndex: Int,
)

/** 两列表均须为不可变快照，空输入与当前词共用上文。exactFrequency 为 -1 表示未命中，validOriginal 为 null 表示未核实。 */
data class NativeBatch(
    val items: List<NativeItem>,
    val emptyInput: List<NativeItem>,
    val exactFrequency: Int,
    val validOriginal: Boolean?,
)

data class Limits(val threshold: Float, val scoreLimit: Int)

enum class RulePath { PROTECT, COMMON, AMBIGUOUS, SUGGEST_ONLY, ORDINARY }

data class Gate(val path: RulePath, val approvedText: String?, val allowAuto: Boolean)

enum class Decision { AUTO, KEEP, PROTECTED, REJECTED, DISABLED, INCOMPLETE }

/**
 * 列表和映射均按不可变快照消费，点选和边界仍须验证显示凭证。
 * 空格上屏和粗体只看 [autoText]，仅 AUTO 可有值，为 null 时保留 [raw]。
 * DISABLED 时 [primaryText] 仍可为纠正词，只用于展示第二格和查表情。
 * INCOMPLETE 时 [primaryText] 可能为空串，只走原键。
 */
data class ResultEn(
    val session: Long,
    val revision: Long,
    val raw: String,
    val corrections: List<Word>,
    val completions: List<Word>,
    val autoText: String?,
    val primaryText: String,
    val emojiByWord: Map<String, List<String>>,
    val decision: Decision,
    val selectedRule: SelectedRule = SelectedRule.NATIVE,
    val validOriginal: Boolean? = null,
)

/** 由后台串行调用，截止时间与 System.nanoTime() 同源。失效或失败返回 null。 */
interface EnglishEngine : AutoCloseable {
    fun query(q: Query, deadlineNanos: Long, cancelled: () -> Boolean): NativeBatch?
    fun predictNext(q: NextWordQuery, deadlineNanos: Long, cancelled: () -> Boolean): List<NativeItem>? = null
    fun isValidWord(word: String): Boolean = false
    fun normalizedScore(typed: String, target: String, score: Int): Float
    override fun close()
}
