package com.kingzcheung.xime.analytics

import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.Reader
import kotlin.math.sqrt

/**
 * 单个按键的落点偏差与退格率统计。
 */
data class KeyAggregateStat(
    val k: String,
    val count: Long,
    val meanDx: Double,
    val meanDy: Double,
    val stdDx: Double,
    val stdDy: Double,
    val deleteAfterCount: Long,
    val deleteAfterRate: Double,
)

/**
 * 常见混淆或回删序列条目。
 */
data class ConfusionEntry(
    val sequence: String,
    val category: String,
    val count: Long,
)

/**
 * 中文选词位置分布与纠错采纳/拒绝汇总。
 */
data class ZhSummaryStats(
    val totalPicks: Long,
    val pickIdx0Count: Long,
    val pickIdx1Count: Long,
    val pickIdx2Count: Long,
    val pickIdx3PlusCount: Long,
    val pickIdx0Rate: Double,
    val pickIdx1Rate: Double,
    val pickIdx2Rate: Double,
    val pickIdx3PlusRate: Double,
    val pagedPickCount: Long,
    val pagedPickRate: Double,
    val avgPickedIdx: Double,
    val correctionPickCount: Long,
    val acceptedPrimaryCount: Long,
    val acceptedSecondaryCount: Long,
    val rejectedKeepRawCount: Long,
    val revisionRetypeCount: Long,
    val acceptanceRate: Double,
    val rejectionRate: Double,
)

/**
 * 英文纠错按规则分项的采纳与撤销统计。
 */
data class EnRuleStat(
    val rule: String,
    val autoCommitCount: Long,
    val pickCorrectionCount: Long,
    val pickRawLockCount: Long,
    val pickCompletionCount: Long,
    val pickNextWordCount: Long,
    val undoCount: Long,
    val joinGuardRevertCount: Long,
    val acceptanceRate: Double,
    val undoRate: Double,
)

/**
 * 英文纠错整体统计。
 */
data class EnSummaryStats(
    val totalAutoCommits: Long,
    val totalPickCorrections: Long,
    val totalPickRawLocks: Long,
    val totalUndos: Long,
    val overallUndoRate: Double,
    val byRule: List<EnRuleStat>,
)

/**
 * 按宿主应用（包名）聚合的打字概览。
 */
data class AppSummaryStat(
    val pkg: String,
    val keyCount: Long,
    val deleteEvents: Long,
    val deletedChars: Long,
    val deleteRate: Double,
    val zhPickCount: Long,
    val enEventCount: Long,
    val commitCount: Long,
    val sessionEndCount: Long,
)

/**
 * 流式汇总得到的完整分析摘要。
 */
data class TypingAnalyticsSummary(
    val totalEvents: Long,
    val malformedLines: Long,
    val sessionCount: Long,
    val oldestTs: Long?,
    val newestTs: Long?,
    val eventCountsByType: Map<String, Long>,
    val keyStats: List<KeyAggregateStat>,
    val topConfusions: List<ConfusionEntry>,
    val zhStats: ZhSummaryStats,
    val enStats: EnSummaryStats,
    val appStats: List<AppSummaryStat>,
) {
    fun toJson(pretty: Boolean = true): String {
        val w = TypingAnalyticsJson.Writer(StringBuilder(4096), pretty = pretty)
        w.beginObject()
        w.field("schemaVersion", TYPING_ANALYTICS_SCHEMA_VERSION)
        w.field("totalEvents", totalEvents)
        w.field("malformedLines", malformedLines)
        w.field("sessionCount", sessionCount)
        if (oldestTs != null) w.field("oldestTs", oldestTs)
        if (newestTs != null) w.field("newestTs", newestTs)

        w.beginObjectField("eventCountsByType")
        for ((type, count) in eventCountsByType) {
            w.field(type, count)
        }
        w.endObject()

        w.beginArrayField("keyStats")
        for (item in keyStats) {
            w.beginObject()
            w.field("k", item.k)
            w.field("count", item.count)
            w.field("meanDx", item.meanDx)
            w.field("meanDy", item.meanDy)
            w.field("stdDx", item.stdDx)
            w.field("stdDy", item.stdDy)
            w.field("deleteAfterCount", item.deleteAfterCount)
            w.field("deleteAfterRate", item.deleteAfterRate)
            w.endObject()
        }
        w.endArray()

        w.beginArrayField("topConfusions")
        for (item in topConfusions) {
            w.beginObject()
            w.field("sequence", item.sequence)
            w.field("category", item.category)
            w.field("count", item.count)
            w.endObject()
        }
        w.endArray()

        w.beginObjectField("zhStats")
        w.field("totalPicks", zhStats.totalPicks)
        w.field("pickIdx0Count", zhStats.pickIdx0Count)
        w.field("pickIdx1Count", zhStats.pickIdx1Count)
        w.field("pickIdx2Count", zhStats.pickIdx2Count)
        w.field("pickIdx3PlusCount", zhStats.pickIdx3PlusCount)
        w.field("pickIdx0Rate", zhStats.pickIdx0Rate)
        w.field("pickIdx1Rate", zhStats.pickIdx1Rate)
        w.field("pickIdx2Rate", zhStats.pickIdx2Rate)
        w.field("pickIdx3PlusRate", zhStats.pickIdx3PlusRate)
        w.field("pagedPickCount", zhStats.pagedPickCount)
        w.field("pagedPickRate", zhStats.pagedPickRate)
        w.field("avgPickedIdx", zhStats.avgPickedIdx)
        w.field("correctionPickCount", zhStats.correctionPickCount)
        w.field("acceptedPrimaryCount", zhStats.acceptedPrimaryCount)
        w.field("acceptedSecondaryCount", zhStats.acceptedSecondaryCount)
        w.field("rejectedKeepRawCount", zhStats.rejectedKeepRawCount)
        w.field("revisionRetypeCount", zhStats.revisionRetypeCount)
        w.field("acceptanceRate", zhStats.acceptanceRate)
        w.field("rejectionRate", zhStats.rejectionRate)
        w.endObject()

        w.beginObjectField("enStats")
        w.field("totalAutoCommits", enStats.totalAutoCommits)
        w.field("totalPickCorrections", enStats.totalPickCorrections)
        w.field("totalPickRawLocks", enStats.totalPickRawLocks)
        w.field("totalUndos", enStats.totalUndos)
        w.field("overallUndoRate", enStats.overallUndoRate)
        w.beginArrayField("byRule")
        for (rule in enStats.byRule) {
            w.beginObject()
            w.field("rule", rule.rule)
            w.field("autoCommitCount", rule.autoCommitCount)
            w.field("pickCorrectionCount", rule.pickCorrectionCount)
            w.field("pickRawLockCount", rule.pickRawLockCount)
            w.field("pickCompletionCount", rule.pickCompletionCount)
            w.field("pickNextWordCount", rule.pickNextWordCount)
            w.field("undoCount", rule.undoCount)
            w.field("joinGuardRevertCount", rule.joinGuardRevertCount)
            w.field("acceptanceRate", rule.acceptanceRate)
            w.field("undoRate", rule.undoRate)
            w.endObject()
        }
        w.endArray()
        w.endObject()

        w.beginArrayField("appStats")
        for (app in appStats) {
            w.beginObject()
            w.field("pkg", app.pkg)
            w.field("keyCount", app.keyCount)
            w.field("deleteEvents", app.deleteEvents)
            w.field("deletedChars", app.deletedChars)
            w.field("deleteRate", app.deleteRate)
            w.field("zhPickCount", app.zhPickCount)
            w.field("enEventCount", app.enEventCount)
            w.field("commitCount", app.commitCount)
            w.field("sessionEndCount", app.sessionEndCount)
            w.endObject()
        }
        w.endArray()

        w.endObject()
        return w.toString()
    }
}

/**
 * 纯 Kotlin 流式打字行为汇总计算器。
 * 逐行处理 JSONL，使用 Welford 在线算法与有界哈希表，支持 GB 级历史文件零 OOM 汇总。
 */
class TypingAnalyticsSummaryBuilder(
    private val maxConfusionSequences: Int = 50,
    private val maxTrackedKeys: Int = 256,
    private val maxTrackedApps: Int = 500,
    private val maxConfusionBucketSize: Int = 10_000,
    private val maxRecentSessions: Int = 64,
) {
    private class WelfordAccumulator {
        var count = 0L
        var meanX = 0.0
        var m2X = 0.0
        var meanY = 0.0
        var m2Y = 0.0
        var deleteAfterCount = 0L

        fun add(dx: Double, dy: Double) {
            count++
            val deltaX = dx - meanX
            meanX += deltaX / count
            m2X += deltaX * (dx - meanX)

            val deltaY = dy - meanY
            meanY += deltaY / count
            m2Y += deltaY * (dy - meanY)
        }

        fun stdX(): Double = if (count <= 1L) 0.0 else sqrt((m2X / count).coerceAtLeast(0.0))
        fun stdY(): Double = if (count <= 1L) 0.0 else sqrt((m2Y / count).coerceAtLeast(0.0))
    }

    private class EnRuleAccumulator {
        var autoCommitCount = 0L
        var pickCorrectionCount = 0L
        var pickRawLockCount = 0L
        var pickCompletionCount = 0L
        var pickNextWordCount = 0L
        var undoCount = 0L
        var joinGuardRevertCount = 0L
    }

    private class AppAccumulator {
        var keyCount = 0L
        var deleteEvents = 0L
        var deletedChars = 0L
        var zhPickCount = 0L
        var enEventCount = 0L
        var commitCount = 0L
        var sessionEndCount = 0L
    }

    private class SessionTrail {
        var lastNonDeleteKey: String? = null
        val recentKeys = ArrayDeque<String>()

        fun pushKey(k: String) {
            lastNonDeleteKey = k
            recentKeys.addLast(k)
            while (recentKeys.size > 12) {
                recentKeys.removeFirst()
            }
        }
    }

    private data class ConfusionKey(val category: String, val sequence: String)

    private var totalEvents = 0L
    private var malformedLines = 0L
    private var oldestTs: Long? = null
    private var newestTs: Long? = null
    private val seenSessions = LinkedHashSet<Long>()
    private var explicitSessionEnds = 0L
    private val eventCountsByType = LinkedHashMap<String, Long>()

    private val keyAccumulators = LinkedHashMap<String, WelfordAccumulator>()
    private val confusionCounts = HashMap<ConfusionKey, Long>()
    private val sessionTrails = LinkedHashMap<Long, SessionTrail>(16, 0.75f, true)

    private var zhTotalPicks = 0L
    private var zhPickIdx0 = 0L
    private var zhPickIdx1 = 0L
    private var zhPickIdx2 = 0L
    private var zhPickIdx3Plus = 0L
    private var zhPagedPicks = 0L
    private var zhPickIdxSum = 0L
    private var zhCorrectionPicks = 0L
    private var zhAcceptedPrimary = 0L
    private var zhAcceptedSecondary = 0L
    private var zhRejectedKeepRaw = 0L
    private var zhRevisionRetype = 0L

    private val enByRule = LinkedHashMap<String, EnRuleAccumulator>()
    private val appAccumulators = LinkedHashMap<String, AppAccumulator>()

    /** 流式消费单个 JSONL 文件。 */
    fun acceptFile(file: File, bufferBytes: Int = 64 * 1024): TypingAnalyticsSummaryBuilder {
        if (!file.isFile) return this
        BufferedReader(InputStreamReader(FileInputStream(file), Charsets.UTF_8), bufferBytes).use { reader ->
            acceptReader(reader)
        }
        return this
    }

    /** 流式消费多个 JSONL 文件。 */
    fun acceptFiles(files: Iterable<File>, bufferBytes: Int = 64 * 1024): TypingAnalyticsSummaryBuilder {
        for (file in files) {
            acceptFile(file, bufferBytes)
        }
        return this
    }

    /** 流式消费字符流。 */
    fun acceptReader(reader: Reader): TypingAnalyticsSummaryBuilder {
        val buffered = if (reader is BufferedReader) reader else BufferedReader(reader)
        while (true) {
            val line = buffered.readLine() ?: break
            acceptLine(line)
        }
        return this
    }

    /** 解析并累计单行 JSONL；空行忽略，非法行计数不抛异常。 */
    fun acceptLine(line: String): TypingAnalyticsSummaryBuilder {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return this
        val obj = TypingAnalyticsJson.parseObject(trimmed)
        if (obj == null) {
            malformedLines++
            return this
        }
        val type = obj.string("e") ?: run {
            malformedLines++
            return this
        }

        totalEvents++
        eventCountsByType[type] = (eventCountsByType[type] ?: 0L) + 1L

        val ts = obj.longOrNull("ts")
        if (ts != null) {
            if (oldestTs == null || ts < oldestTs!!) oldestTs = ts
            if (newestTs == null || ts > newestTs!!) newestTs = ts
        }

        val sid = obj.longOrNull("sid") ?: 0L
        if (sid > 0L && seenSessions.size < MAX_TRACKED_SESSIONS) {
            seenSessions.add(sid)
        }

        val pkg = obj.string("pkg").orEmpty()
        val app = if (pkg.isNotEmpty()) getOrCreateApp(pkg) else null

        when (type) {
            TypingEventPayload.Key.TYPE -> handleKey(obj, sid, app)
            TypingEventPayload.Delete.TYPE -> handleDelete(obj, sid, app)
            TypingEventPayload.ZhPick.TYPE -> handleZhPick(obj, app)
            TypingEventPayload.ZhCorrect.TYPE -> handleZhCorrect(obj)
            TypingEventPayload.EnEvent.TYPE -> handleEnEvent(obj, app)
            TypingEventPayload.Commit.TYPE -> app?.let { it.commitCount++ }
            TypingEventPayload.SessionEnd.TYPE -> {
                explicitSessionEnds++
                app?.let { it.sessionEndCount++ }
            }
        }
        return this
    }

    private fun handleKey(obj: Map<String, Any?>, sid: Long, app: AppAccumulator?) {
        val k = obj.string("k") ?: return
        val dx = obj.doubleOrZero("dx")
        val dy = obj.doubleOrZero("dy")

        val keyAcc = keyAccumulators[k] ?: if (keyAccumulators.size < maxTrackedKeys) {
            WelfordAccumulator().also { keyAccumulators[k] = it }
        } else {
            null
        }
        keyAcc?.add(dx, dy)

        val trail = getOrCreateTrail(sid)
        if (k == "delete" || k == "backspace") {
            val prevKey = trail.lastNonDeleteKey
            if (prevKey != null) {
                keyAccumulators[prevKey]?.let { it.deleteAfterCount++ }
                trail.lastNonDeleteKey = null
            }
        } else {
            trail.pushKey(k)
        }

        app?.let { it.keyCount++ }
    }

    private fun handleDelete(obj: Map<String, Any?>, sid: Long, app: AppAccumulator?) {
        val delCount = (obj.longOrNull("delCount") ?: 1L).coerceAtLeast(1L)
        val removed = obj.string("removed").orEmpty()
        val trail = getOrCreateTrail(sid)

        val prevKey = trail.lastNonDeleteKey
        if (prevKey != null) {
            keyAccumulators[prevKey]?.let { it.deleteAfterCount++ }
            trail.lastNonDeleteKey = null
        }

        val sequence = if (removed.isNotEmpty()) {
            removed.take(64)
        } else {
            val takeN = delCount.coerceAtMost(trail.recentKeys.size.toLong()).toInt()
            if (takeN > 0) {
                val tail = trail.recentKeys.toList().takeLast(takeN).joinToString("")
                repeat(takeN) { if (trail.recentKeys.isNotEmpty()) trail.recentKeys.removeLast() }
                tail.take(64)
            } else {
                ""
            }
        }
        if (sequence.isNotEmpty()) {
            recordConfusion("delete", sequence)
        }

        app?.let {
            it.deleteEvents++
            it.deletedChars += delCount
        }
    }

    private fun handleZhPick(obj: Map<String, Any?>, app: AppAccumulator?) {
        val pickedIdx = (obj.longOrNull("pickedIdx") ?: 0L).coerceAtLeast(0L)
        val isCorrection = obj.boolOrFalse("isCorrection")
        val hasPrevPage = obj.boolOrFalse("hasPrevPage")
        val pageIdx = obj.longOrNull("pageIdx") ?: 0L
        val source = obj.string("source").orEmpty()

        zhTotalPicks++
        zhPickIdxSum += pickedIdx
        when {
            pickedIdx == 0L -> zhPickIdx0++
            pickedIdx == 1L -> zhPickIdx1++
            pickedIdx == 2L -> zhPickIdx2++
            else -> zhPickIdx3Plus++
        }
        if (hasPrevPage || pageIdx > 0L || source == "expanded_page") {
            zhPagedPicks++
        }
        if (isCorrection) {
            zhCorrectionPicks++
        }
        app?.let { it.zhPickCount++ }
    }

    private fun handleZhCorrect(obj: Map<String, Any?>) {
        val action = obj.string("action").orEmpty()
        val wrongCode = obj.string("wrongCode").orEmpty()
        val rightText = obj.string("rightText").orEmpty()
        val rejectedText = obj.string("rejectedText").orEmpty()

        when (action) {
            "accepted_primary" -> zhAcceptedPrimary++
            "accepted_secondary" -> zhAcceptedSecondary++
            "rejected_keep_raw" -> {
                zhRejectedKeepRaw++
                if (wrongCode.isNotEmpty()) {
                    val target = if (rejectedText.isNotEmpty()) rejectedText else rightText
                    recordConfusion("zh_correction", if (target.isNotEmpty()) "$wrongCode->$target" else wrongCode)
                }
            }
            "revision_retype" -> {
                zhRevisionRetype++
                if (wrongCode.isNotEmpty() || rightText.isNotEmpty()) {
                    recordConfusion("zh_correction", "$wrongCode->$rightText")
                }
            }
        }
    }

    private fun handleEnEvent(obj: Map<String, Any?>, app: AppAccumulator?) {
        val action = obj.string("action").orEmpty()
        val rule = obj.string("rule").takeUnless { it.isNullOrBlank() } ?: "UNKNOWN"
        val raw = obj.string("raw").orEmpty()
        val target = obj.string("target").orEmpty()

        val acc = enByRule.getOrPut(rule) { EnRuleAccumulator() }
        when (action) {
            "auto_commit" -> acc.autoCommitCount++
            "pick_correction" -> acc.pickCorrectionCount++
            "pick_raw_lock" -> acc.pickRawLockCount++
            "pick_completion" -> acc.pickCompletionCount++
            "pick_next_word" -> acc.pickNextWordCount++
            "undo_autocorrect" -> {
                acc.undoCount++
                if (raw.isNotEmpty()) {
                    recordConfusion("en_undo", if (target.isNotEmpty()) "$raw->$target" else raw)
                }
            }
            "join_guard_revert" -> acc.joinGuardRevertCount++
        }
        app?.let { it.enEventCount++ }
    }

    private fun getOrCreateApp(pkg: String): AppAccumulator? {
        appAccumulators[pkg]?.let { return it }
        if (appAccumulators.size >= maxTrackedApps) return null
        return AppAccumulator().also { appAccumulators[pkg] = it }
    }

    private fun getOrCreateTrail(sid: Long): SessionTrail {
        sessionTrails[sid]?.let { return it }
        if (sessionTrails.size >= maxRecentSessions) {
            val eldestKey = sessionTrails.keys.firstOrNull()
            if (eldestKey != null) sessionTrails.remove(eldestKey)
        }
        return SessionTrail().also { sessionTrails[sid] = it }
    }

    private fun recordConfusion(category: String, sequence: String) {
        val key = ConfusionKey(category, sequence)
        val existing = confusionCounts[key]
        if (existing != null) {
            confusionCounts[key] = existing + 1L
            return
        }
        if (confusionCounts.size >= maxConfusionBucketSize) {
            // 超出桶上限时清理仅出现 1 次的冷门项，避免长尾噪声耗尽内存。
            val iter = confusionCounts.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value <= 1L) iter.remove()
            }
            if (confusionCounts.size >= maxConfusionBucketSize) return
        }
        confusionCounts[key] = 1L
    }

    /** 生成不可变汇总对象。 */
    fun build(): TypingAnalyticsSummary {
        val keys = keyAccumulators.entries
            .map { (k, acc) ->
                KeyAggregateStat(
                    k = k,
                    count = acc.count,
                    meanDx = acc.meanX,
                    meanDy = acc.meanY,
                    stdDx = acc.stdX(),
                    stdDy = acc.stdY(),
                    deleteAfterCount = acc.deleteAfterCount,
                    deleteAfterRate = ratio(acc.deleteAfterCount, acc.count),
                )
            }
            .sortedWith(compareByDescending<KeyAggregateStat> { it.count }.thenBy { it.k })

        val confusions = confusionCounts.entries
            .sortedWith(
                compareByDescending<Map.Entry<ConfusionKey, Long>> { it.value }
                    .thenBy { it.key.category }
                    .thenBy { it.key.sequence }
            )
            .take(maxConfusionSequences.coerceAtLeast(0))
            .map { ConfusionEntry(sequence = it.key.sequence, category = it.key.category, count = it.value) }

        val zhDecisionDenominator = zhAcceptedPrimary + zhAcceptedSecondary + zhRejectedKeepRaw
        val zhSummary = ZhSummaryStats(
            totalPicks = zhTotalPicks,
            pickIdx0Count = zhPickIdx0,
            pickIdx1Count = zhPickIdx1,
            pickIdx2Count = zhPickIdx2,
            pickIdx3PlusCount = zhPickIdx3Plus,
            pickIdx0Rate = ratio(zhPickIdx0, zhTotalPicks),
            pickIdx1Rate = ratio(zhPickIdx1, zhTotalPicks),
            pickIdx2Rate = ratio(zhPickIdx2, zhTotalPicks),
            pickIdx3PlusRate = ratio(zhPickIdx3Plus, zhTotalPicks),
            pagedPickCount = zhPagedPicks,
            pagedPickRate = ratio(zhPagedPicks, zhTotalPicks),
            avgPickedIdx = if (zhTotalPicks == 0L) 0.0 else zhPickIdxSum.toDouble() / zhTotalPicks.toDouble(),
            correctionPickCount = zhCorrectionPicks,
            acceptedPrimaryCount = zhAcceptedPrimary,
            acceptedSecondaryCount = zhAcceptedSecondary,
            rejectedKeepRawCount = zhRejectedKeepRaw,
            revisionRetypeCount = zhRevisionRetype,
            acceptanceRate = ratio(zhAcceptedPrimary + zhAcceptedSecondary, zhDecisionDenominator),
            rejectionRate = ratio(zhRejectedKeepRaw, zhDecisionDenominator),
        )

        var enTotalAuto = 0L
        var enTotalPickCorr = 0L
        var enTotalRawLock = 0L
        var enTotalUndo = 0L
        val enRules = enByRule.entries
            .map { (rule, acc) ->
                enTotalAuto += acc.autoCommitCount
                enTotalPickCorr += acc.pickCorrectionCount
                enTotalRawLock += acc.pickRawLockCount
                enTotalUndo += acc.undoCount
                val accepted = acc.autoCommitCount + acc.pickCorrectionCount
                val decisionDenom = accepted + acc.pickRawLockCount + acc.undoCount
                EnRuleStat(
                    rule = rule,
                    autoCommitCount = acc.autoCommitCount,
                    pickCorrectionCount = acc.pickCorrectionCount,
                    pickRawLockCount = acc.pickRawLockCount,
                    pickCompletionCount = acc.pickCompletionCount,
                    pickNextWordCount = acc.pickNextWordCount,
                    undoCount = acc.undoCount,
                    joinGuardRevertCount = acc.joinGuardRevertCount,
                    acceptanceRate = ratio(accepted, decisionDenom),
                    undoRate = ratio(acc.undoCount, acc.autoCommitCount),
                )
            }
            .sortedByDescending { it.autoCommitCount + it.pickCorrectionCount + it.undoCount }

        val enSummary = EnSummaryStats(
            totalAutoCommits = enTotalAuto,
            totalPickCorrections = enTotalPickCorr,
            totalPickRawLocks = enTotalRawLock,
            totalUndos = enTotalUndo,
            overallUndoRate = ratio(enTotalUndo, enTotalAuto),
            byRule = enRules,
        )

        val apps = appAccumulators.entries
            .map { (pkg, acc) ->
                AppSummaryStat(
                    pkg = pkg,
                    keyCount = acc.keyCount,
                    deleteEvents = acc.deleteEvents,
                    deletedChars = acc.deletedChars,
                    deleteRate = ratio(acc.deleteEvents, acc.keyCount),
                    zhPickCount = acc.zhPickCount,
                    enEventCount = acc.enEventCount,
                    commitCount = acc.commitCount,
                    sessionEndCount = acc.sessionEndCount,
                )
            }
            .sortedWith(compareByDescending<AppSummaryStat> { it.keyCount }.thenBy { it.pkg })

        val sessions = if (seenSessions.isNotEmpty()) seenSessions.size.toLong() else explicitSessionEnds

        return TypingAnalyticsSummary(
            totalEvents = totalEvents,
            malformedLines = malformedLines,
            sessionCount = sessions,
            oldestTs = oldestTs,
            newestTs = newestTs,
            eventCountsByType = LinkedHashMap(eventCountsByType),
            keyStats = keys,
            topConfusions = confusions,
            zhStats = zhSummary,
            enStats = enSummary,
            appStats = apps,
        )
    }

    /** 直接输出格式清晰的汇总 JSON 字符串。 */
    fun buildJson(pretty: Boolean = true): String = build().toJson(pretty = pretty)

    companion object {
        private const val MAX_TRACKED_SESSIONS = 100_000

        fun buildFromFiles(files: Iterable<File>): TypingAnalyticsSummary =
            TypingAnalyticsSummaryBuilder().acceptFiles(files).build()

        fun buildJsonFromFiles(files: Iterable<File>, pretty: Boolean = true): String =
            TypingAnalyticsSummaryBuilder().acceptFiles(files).buildJson(pretty = pretty)

        private fun ratio(numerator: Long, denominator: Long): Double =
            if (denominator <= 0L) 0.0 else numerator.toDouble() / denominator.toDouble()

        private fun Map<String, Any?>.string(key: String): String? = this[key] as? String

        private fun Map<String, Any?>.boolOrFalse(key: String): Boolean = this[key] as? Boolean ?: false

        private fun Map<String, Any?>.longOrNull(key: String): Long? = when (val v = this[key]) {
            is Long -> v
            is Int -> v.toLong()
            is Double -> if (v.isFinite()) v.toLong() else null
            is Number -> v.toLong()
            else -> null
        }

        private fun Map<String, Any?>.doubleOrZero(key: String): Double = when (val v = this[key]) {
            is Double -> if (v.isFinite()) v else 0.0
            is Float -> if (v.isFinite()) v.toDouble() else 0.0
            is Number -> v.toDouble()
            else -> 0.0
        }
    }
}
