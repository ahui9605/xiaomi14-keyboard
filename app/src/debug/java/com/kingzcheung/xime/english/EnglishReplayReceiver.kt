package com.kingzcheung.xime.english

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.kingzcheung.xime.correction.english.*
import com.kingzcheung.xime.service.EnglishAssetLoader
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.File

/**
 * BRO-467 调试入口（只在 debug 包里，release / 测速包没有）：在应用进程里用真库 + ALGO 规则跑同题回放
 * 和加载失败退回。离线缓存里没有 androidx.test，所以不走 androidTest，改成广播触发：
 *
 *   adb shell am broadcast -n com.ximegboard/com.kingzcheung.xime.english.EnglishReplayReceiver
 *
 * 结果写到 /sdcard/Android/data/com.ximegboard/files/：
 *   english_replay_quality.tsv  score_replay.py --quality 的读回格式（位置、边界、编号、打错的、原始读出、光标）
 *   english_replay_detail.tsv   逐行决定、首屏候选和耗时
 *   english_replay_summary.txt  失败退回两例、Aople / Converzation 首屏、耗时分位
 *
 * 回放口径：同一份 200 条，句首（无前词、isBos）和句中（前词 think）各一组，键中心，默认档的测试配置
 * （autoEnabled = true，两组缩写 A）。固定 20 条用逗号，其余单号空格、双号句号。
 * 「原始读出」= 前缀 + (autoText ?: 原词) + 分隔符，是拼出来的，没经过宿主输入框写入。
 */
class EnglishReplayReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val options = ReplayOptions.parse(
            intent.getStringExtra("variant") ?: "cap", intent.getStringExtra("profile") ?: "legacy",
            intent.getStringExtra("touch") ?: "center", intent.getStringExtra("queryMode") ?: "final",
            intent.getIntExtra("seed", 16001), intent.getIntExtra("budgetMs", 500),
            intent.getIntExtra("shard", 0), intent.getIntExtra("shardCount", 1),
        ) ?: return
        val pending = goAsync()
        Thread({
            try {
                run(context.applicationContext, options)
            } catch (t: Throwable) {
                Log.e(TAG, "replay failed", t)
            } finally {
                pending.finish()
            }
        }, "english-replay").start()
    }

    private fun run(ctx: Context, options: ReplayOptions) {
        val variant = options.variant
        val dir = File(ctx.getExternalFilesDir(null)!!, variant).apply { mkdirs() }
        val GEOMETRY = geometry(variant)
        val summary = StringBuilder()

        // 1. 加载失败退回（在打开真引擎之前做：坏清单不碰原生库的加载状态）
        val manifest = ctx.assets.open(EnglishAssetLoader.MANIFEST_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        for ((name, edit) in listOf<Pair<String, (JSONObject) -> Unit>>(
            "坏词典哈希" to { m -> m.getJSONObject("dict").put("sha256", "0".repeat(64)) },
            "词典头部版本不符" to { m -> m.getJSONObject("dict").put("version", "53") },
        )) {
            val m = JSONObject(manifest).also(edit)
            val loader = EnglishAssetLoader(ctx, m.toString())
            val e = runBlocking { loader.openEngine(GEOMETRY) }
            summary.append("退回[$name]：engine=${if (e == null) "null" else "非空(错)"} reason=${loader.lastFailure}\n")
            e?.close()
        }

        // 2. 真引擎
        val loader = EnglishAssetLoader(ctx)
        val t0 = System.nanoTime()
        val engine = runBlocking { loader.openEngine(GEOMETRY) }
        summary.append("真引擎加载：${if (engine == null) "失败 ${loader.lastFailure}" else "成功"}，${(System.nanoTime() - t0) / 1_000_000} ms\n")
        if (engine == null) {
            File(dir, "english_replay_summary.txt").writeText(summary.toString())
            return
        }
        val rules = EnglishRules(tuning = options.profile)
        fun query(raw: String, id: Long, previous: String?, auto: Boolean) = Query(
            session = 1, wordId = id, revision = id, raw = raw, geometryId = GEOMETRY.id,
            taps = emptyList(), sentenceStart = previous == null, protectedToken = false,
            previousWord = previous, rejected = false, autoEnabled = auto, emojiEnabled = false,
            apostrophes = ApostrophePolicy(ApostropheMode.AUTO, ApostropheMode.AUTO),
        )
        var id = 0L

        // 3. 首屏（成品口径 autoEnabled = false）
        for (raw in listOf("Aople", "Converzation", "dont", "im", "whats", "ive", "teh", "ok")) {
            val r = rules.suggest(query(raw, ++id, null, false), engine, System.nanoTime() + options.budgetNanos) { false }
            val row = listOf(raw) + r.corrections.map { it.text } + r.completions.map { it.text }
            summary.append("首屏 $raw：${row.joinToString(" ｜ ")}（${r.decision}）\n")
        }

        // 4. 同题 200 条
        val rows = ctx.assets.open("english/replay_inputs.tsv").bufferedReader(Charsets.UTF_8).readLines()
            .drop(1).filter { it.isNotBlank() }.map { it.split('\t').let { p -> p[0].toInt() to p[1] } }
        val q = StringBuilder("位置\t边界\t编号\t打错的\t原始读出\t光标\n")
        val d = StringBuilder("位置\t编号\t打错的\t决定\t自动上屏词\t纠正\t补全\t耗时微秒\t" +
            "profile\tposition\tcaseId\traw\tgeometryId\ttouchScenario\tseed\tvalidOriginal\texactFrequency\tpreviousWord\t" +
            "nativeTop1\tnativeTop2\tnativeTop3\tnativeTop4\tnativeTop5\tnormalizedScores\ttypedScore\temptyInput\t" +
            "selectedRule\tgate\tdecision\tautoText\tqueryUs\tqueueUs\tboundaryWaitUs\twriteOutcome\tcaret\tqueryMode\tbudgetMs\n")
        val micros = ArrayList<Long>()
        var spaces = 0
        for ((position, prefix, previous) in listOf(
            Triple("句首", "", null as String?),
            Triple("句中", "I think ", "think"),
        )) {
            for ((num, raw) in rows) {
                val (boundary, sep) = when {
                    num in PUNCT_IDS -> "逗号" to ","
                    num % 2 == 1 -> "空格" to " "
                    else -> "句号" to "."
                }
                if ((num - 1) % options.shardCount != options.shard) continue
                val sample = options.word(raw, num.toLong(), GEOMETRY)
                val base = query(raw, ++id, previous, true)
                fun prefix(n: Int, revision: Long) = base.copy(
                    raw = raw.take(n), revision = revision, taps = sample.samples.take(n).mapNotNull { it.tap },
                )
                var revision = 0L
                if (options.mode == "prefix" && raw.length > 1) {
                    for (n in 1..raw.length) {
                        rules.suggest(prefix(n, ++revision), engine, System.nanoTime() + options.budgetNanos) { false }
                    }
                    rules.suggest(prefix(raw.length - 1, ++revision), engine, System.nanoTime() + options.budgetNanos) { false }
                }
                val final = prefix(raw.length, ++revision)
                var batch: NativeBatch? = null
                val observed = object : EnglishEngine by engine {
                    override fun query(q: Query, deadlineNanos: Long, cancelled: () -> Boolean) =
                        engine.query(q, deadlineNanos, cancelled).also { batch = it }
                }
                val s = System.nanoTime()
                val r = rules.suggest(final, observed, s + options.budgetNanos, EnglishMemorySnapshot(), sample.evidence(GEOMETRY)) { false }
                val us = (System.nanoTime() - s) / 1000
                micros += us
                val word = r.autoText ?: raw
                if (word.any { it.isWhitespace() }) spaces++
                val full = prefix + word + sep
                q.append("$position\t$boundary\t$num\t$raw\t$full\t${full.length}\n")
                val top = batch?.items.orEmpty().sortedWith(nativeOrder).take(5)
                val fields = listOf(
                    options.profile.name.lowercase(), position, num, raw, GEOMETRY.id, options.touch, options.seed,
                    batch?.validOriginal, batch?.exactFrequency, previous,
                ) + List(5) { top.getOrNull(it)?.text } + listOf(
                    top.joinToString("|") { engine.normalizedScore(raw, it.text, it.score).toString() },
                    batch?.items?.firstOrNull { it.text == raw }?.score,
                    batch?.emptyInput?.joinToString("|") { it.text + ":" + it.score },
                    r.selectedRule, rules.classify(final).path, r.decision, r.autoText, us, 0, 0, "SIMULATED",
                    full.length, options.mode, options.budgetMs,
                )
                d.append(
                    "$position\t$num\t$raw\t${r.decision}\t${r.autoText ?: "-"}\t" +
                        r.corrections.joinToString("|") { it.text } + "\t" +
                        r.completions.joinToString("|") { it.text } + "\t$us\t" + fields.joinToString("\t") { it?.toString() ?: "-" } + "\n",
                )
            }
        }
        engine.close()
        if (micros.isEmpty()) return
        micros.sort()
        summary.append(
            "回放 ${micros.size} 次 suggest：p50 ${micros[micros.size / 2]} µs，p95 ${micros[micros.size * 95 / 100]} µs，" +
                "最大 ${micros.last()} µs；输出带空白 $spaces 条\n",
        )
        File(dir, "english_replay_quality.tsv").writeText(q.toString(), Charsets.UTF_8)
        File(dir, "english_replay_detail.tsv").writeText(d.toString(), Charsets.UTF_8)
        File(dir, "english_replay_summary.txt").writeText(summary.toString(), Charsets.UTF_8)
        Log.i(TAG, "done\n$summary")
    }

    companion object {
        private const val TAG = "EnglishReplay"
        val PUNCT_IDS = setOf(1, 7, 13, 19, 26, 32, 38, 44, 51, 59, 67, 76, 84, 92, 101, 109, 117, 126, 134, 142)

        /**
         * emulator-5682 / 5686（1200×2670）英文 26 键，以 q 键格左上角为原点。键中心取自 BRO-445 截图量的键位
         * （实验 e41f079 同一组），整格按键距推出。variant：
         *  cell = 键矩形和命中区都用整格；
         *  cap  = 键矩形用视觉键帽（整格四边缩 2dp × 4.25dp = 6 × 13 px），命中区用整格（和成品键盘一致）；
         *  cap4 = cap 再加第四排逗号、空格、句号（实验 e41f079 的做法）。
         */
        fun geometry(variant: String): Geometry {
            val keys = ArrayList<KeyRect>()
            val ix = if (variant == "cell") 0 else 6
            val iy = if (variant == "cell") 0 else 13
            fun key(code: Int, l: Int, t: Int, r: Int, b: Int, row: Int) {
                keys += KeyRect(code, l + ix, t + iy, r - ix, b - iy, l, t, r, b, row)
            }
            "qwertyuiop".forEachIndexed { i, c -> key(c.code, i * 120, 0, (i + 1) * 120, 195, 0) }
            "asdfghjkl".forEachIndexed { i, c -> key(c.code, 60 + i * 120, 195, 180 + i * 120, 390, 1) }
            val c3 = intArrayOf(232, 355, 478, 600, 723, 846, 969)
            "zxcvbnm".forEachIndexed { i, c -> key(c.code, c3[i] - 61, 390, c3[i] + 62, 585, 2) }
            var height = 585
            if (variant == "cap4") {
                key(','.code, 172, 585, 292, 780, 3)
                key(' '.code, 414, 585, 906, 780, 3)
                key('.'.code, 909, 585, 1029, 780, 3)
                height = 780
            }
            val id = when (variant) {
                "cell" -> 1L
                "cap" -> 2L
                "cap4" -> 3L
                else -> error("Unknown geometry")
            }
            return Geometry(id, 1200, height, 120, 195, keys)
        }
    }
}
