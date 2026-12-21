package com.kingzcheung.xime.correction.english

/** 供 score_replay.py 调用。输入不含编号、目标、类型或归档决定。 */
object ArchiveReplay {
    @JvmStatic
    fun main(args: Array<String>) {
        val rules = EnglishRules(null)
        val fixtures = fixtures()
        val output = System.out.bufferedWriter(Charsets.UTF_8)
        System.`in`.bufferedReader(Charsets.UTF_8).forEachLine { line ->
            val (raw, score, suggestions) = line.split('\t')
            val items = suggestions.split(" | ").map {
                val (text, points, flags) = it.split(':')
                NativeItem(text, points.toInt(), flags.removePrefix("0x").toInt(16), -1)
            }
            val first = items.first()
            val norm = score.toFloat()
            // 归档不含真词属性。未记录归一分且非白名单时按无法核实处理。
            val valid = if (norm.isNaN() && first.kindAndFlags and 0xff != 3) null else false
            val batch = NativeBatch(items, emptyList(), -1, valid)
            val engine = object : EnglishEngine {
                override fun query(q: Query, deadlineNanos: Long, cancelled: () -> Boolean) = batch

                override fun normalizedScore(typed: String, target: String, score: Int): Float {
                    if (target == first.text && score == first.score) return norm
                    // 原归一分只属于原首项。拆词过滤换首项时，严格匹配已标明的模拟分。
                    val fixture = fixtures.single {
                        it.query.raw == typed && it.batch.items.take(2) == items.take(2)
                    }
                    check(items[1].text == target && items[1].score == score)
                    return checkNotNull(fixture.normalized)
                }

                override fun close() = Unit
            }

            fun decide(q: Query): String {
                val row = rules.suggest(q, engine, Long.MAX_VALUE) { false }
                check(row.decision != Decision.INCOMPLETE)
                return row.autoText ?: row.raw
            }
            val start = queryOf(raw)
            val middle = start.copy(sentenceStart = false, previousWord = "think")
            output.appendLine(listOf(raw, decide(start), decide(middle)).joinToString("\t"))
        }
        output.flush()
    }
}
