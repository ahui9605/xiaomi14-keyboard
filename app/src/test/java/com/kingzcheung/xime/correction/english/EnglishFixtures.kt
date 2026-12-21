package com.kingzcheung.xime.correction.english

internal fun queryOf(raw: String) = Query(
    session = 11L, wordId = 7L, revision = 23L, raw = raw,
    geometryId = 5L, taps = emptyList(), sentenceStart = true,
    protectedToken = false, previousWord = null, rejected = false,
    autoEnabled = true, emojiEnabled = false,
    apostrophes = ApostrophePolicy(ApostropheMode.AUTO, ApostropheMode.AUTO),
)

internal class FixtureEngine(
    val batch: NativeBatch?,
    private val normalized: Float? = null,
) : EnglishEngine {
    val queries = mutableListOf<Query>()
    val scores = mutableListOf<Triple<String, String, Int>>()

    override fun query(q: Query, deadlineNanos: Long, cancelled: () -> Boolean): NativeBatch? {
        queries.add(q)
        return batch
    }

    override fun normalizedScore(typed: String, target: String, score: Int): Float {
        scores.add(Triple(typed, target, score))
        return checkNotNull(normalized) { "此例不应求归一分" }
    }

    override fun close() = Unit
}

/** corrections 和 completions 均为展示顺序，来源列说明归档与合成字段。 */
internal class EnglishFixture(columns: List<String>) {
    val query = queryOf(columns[0].orEmptyField())
    val batch = NativeBatch(
        items(columns[1]), items(columns[2]), columns[3].toInt(),
        columns[4].takeUnless { it == "null" }?.toBooleanStrict(),
    )
    val normalized = columns[5].orEmptyField().ifEmpty { null }?.toFloat()
    val corrections = words(columns[6])
    val completions = words(columns[7])
    val primary = columns[8].orEmptyField()
    val decision = Decision.valueOf(columns[9])

    private fun String.orEmptyField() = if (this == "-") "" else this
    private fun words(field: String) = if (field == "-") emptyList() else field.split('|')
    private fun items(field: String) = words(field).map {
        val (text, score, flags, index) = it.split(':')
        NativeItem(text, score.toInt(), flags.toInt(16), index.toInt())
    }
}

internal fun fixtures() = checkNotNull(EnglishFixture::class.java.getResourceAsStream("/english/native.tsv"))
    .bufferedReader().useLines { lines ->
        lines.drop(1).map { EnglishFixture(it.split('\t')) }.toList()
    }
