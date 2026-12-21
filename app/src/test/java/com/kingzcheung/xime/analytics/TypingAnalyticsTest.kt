package com.kingzcheung.xime.analytics

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipInputStream
import kotlin.math.sqrt

class TypingAnalyticsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val utc: ZoneId = ZoneOffset.UTC

    private fun epochMs(year: Int, month: Int, day: Int, hour: Int = 12): Long =
        LocalDate.of(year, month, day).atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun baseHeader(seq: Long = 1L, ts: Long = epochMs(2026, 12, 21), sid: Long = 1L, pkg: String = "com.tencent.mm"): TypingEventHeader =
        TypingEventHeader(
            v = 1,
            seq = seq,
            ts = ts,
            up = 1000L + seq * 100L,
            sid = sid,
            pkg = pkg,
            field = "plain",
            mode = "zh",
            schema = "rime_ice",
            orient = "portrait",
            layoutId = "lay_p_1080",
        )

    @Test
    fun constantsAndEnums_matchSpec() {
        assertEquals(5L * 1024L * 1024L * 1024L, MIN_FREE_BYTES)
        assertEquals(TypingAnalyticsLimit.GB_10, TypingAnalyticsLimit.DEFAULT)
        assertEquals(1L * 1024L * 1024L * 1024L, TypingAnalyticsLimit.GB_1.bytes)
        assertEquals(5L * 1024L * 1024L * 1024L, TypingAnalyticsLimit.GB_5.bytes)
        assertEquals(10L * 1024L * 1024L * 1024L, TypingAnalyticsLimit.GB_10.bytes)
        assertEquals(20L * 1024L * 1024L * 1024L, TypingAnalyticsLimit.GB_20.bytes)
        assertEquals(7, ExportRange.LAST_7_DAYS.days)
        assertEquals(30, ExportRange.LAST_30_DAYS.days)
        assertNull(ExportRange.ALL.days)
    }

    @Test
    fun jsonSerialization_escapesSpecialCharsAndCoversAllEightEvents() {
        val specialText = "引号\"反斜杠\\换行\n回车\r制表\t控制\u0001Emoji😀"
        val longText = "a".repeat(199) + "😀" + "b".repeat(50) // 199 + 2(代理项) + 50 > 200

        val records = listOf(
            TypingEventRecord(
                baseHeader(seq = 1L),
                TypingEventPayload.Layout(
                    layoutId = "lay_p_1080",
                    orient = "portrait",
                    widthPx = 1080,
                    heightPx = 780,
                    pitchX = 108f,
                    pitchY = 140f,
                    densityDpi = 440,
                    keys = listOf(KeyGeometry("q", 0f, 0f, 100f, 120f, 0f, 0f, 108f, 140f, 0)),
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 2L),
                TypingEventPayload.Key(
                    k = "q",
                    shift = true,
                    shiftOrigin = "manual",
                    ptr = 1,
                    lx = 52.5f,
                    ly = 61.25f,
                    rx = 52.5f,
                    ry = 61.25f,
                    dx = 0.05f,
                    dy = Float.NaN, // 非有限浮点必须序列化为合法数值 0
                    gapMs = 123L,
                    pendingLen = 2,
                    src = "tap",
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 3L),
                TypingEventPayload.Delete(
                    longPress = true,
                    delCount = 2,
                    beforeLen = 5,
                    removed = specialText,
                    reason = "edit",
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 4L),
                TypingEventPayload.ZhPick(
                    code = "sjenme",
                    preedit = "shen'me",
                    pickedIdx = 1,
                    pickedText = "什么",
                    isCorrection = true,
                    topCands = listOf(
                        ZhCandidateSnapshot("什么", corr = true, cmt = "纠错"),
                        ZhCandidateSnapshot("深么", corr = false, cmt = ""),
                    ),
                    source = "tap",
                    hasPrevPage = false,
                    pageIdx = 0,
                    comment = "纠错提升",
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 5L),
                TypingEventPayload.ZhCorrect(
                    action = "rejected_keep_raw",
                    wrongCode = "sjenme",
                    rightText = "什么",
                    rejectedText = "深么",
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 6L),
                TypingEventPayload.EnEvent(
                    action = "auto_commit",
                    raw = "teh",
                    target = "the",
                    sep = " ",
                    rule = "NATIVE",
                    topCands = listOf(EnCandidateSnapshot("the", 0.98, "corr")),
                    waitMs = 12L,
                    outcome = "WRITTEN",
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 7L),
                TypingEventPayload.Commit(
                    origin = "clipboard_text",
                    text = longText,
                    len = longText.length,
                    doubleSpaceGapMs = 180L,
                    doubleSpaceResult = "。",
                ),
            ),
            TypingEventRecord(
                baseHeader(seq = 8L),
                TypingEventPayload.SessionEnd(
                    durationMs = 42000L,
                    keyCount = 120,
                    deleteCount = 10,
                    deleteRate = 10.0 / 120.0,
                    autoCorrectCount = 3,
                    undoCorrectCount = 1,
                    avgZhPickIdx = 0.42,
                    zhPickCount = 24,
                    zhFirstPickCount = 18,
                    zhPagedPickCount = 2,
                ),
            ),
        )

        val expectedTypes = listOf("layout", "key", "delete", "zh_pick", "zh_correct", "en_event", "commit", "session_end")
        records.forEachIndexed { idx, record ->
            val line = record.toJsonLine()
            assertFalse("JSONL 单行不得包含原始换行符", line.contains('\n') || line.contains('\r'))
            val parsed = JSONObject(line)
            assertEquals(1, parsed.getInt("v"))
            assertEquals(expectedTypes[idx], parsed.getString("e"))
            assertEquals((idx + 1).toLong(), parsed.getLong("seq"))
            assertEquals("com.tencent.mm", parsed.getString("pkg"))
            when (idx) {
                0 -> assertEquals(1, parsed.getJSONArray("keys").length())
                1 -> assertEquals(0.0, parsed.getDouble("dy"), 1e-6)
                2 -> assertEquals(specialText, parsed.getString("removed"))
                3 -> {
                    assertEquals(true, parsed.getBoolean("isCorrection"))
                    assertEquals(2, parsed.getJSONArray("topCands").length())
                }
                6 -> {
                    // 代理项对在第 199..200 位置，截断后长度应为 199，避免产生孤立高代理项。
                    val truncated = parsed.getString("text")
                    assertEquals(199, truncated.length)
                    assertEquals(longText.length, parsed.getInt("len"))
                    assertEquals("。", parsed.getString("doubleSpaceResult"))
                }
                7 -> assertEquals(24, parsed.getInt("zhPickCount"))
            }
        }
    }

    @Test
    fun privacyBlock_blocksAllSensitiveFlagsWithoutTouchingClockOrDisk() {
        assertFalse(TypingAnalyticsPrivacy.isBlocked(false, false, false))
        assertTrue(TypingAnalyticsPrivacy.isBlocked(true, false, false))
        assertTrue(TypingAnalyticsPrivacy.isBlocked(false, true, false))
        assertTrue(TypingAnalyticsPrivacy.isBlocked(false, false, true))
        assertTrue(TypingAnalyticsPrivacy.isBlocked(false, false, false, privacyInputEnabled = true))

        val clockCalls = AtomicInteger(0)
        val dir = File(tempFolder.root, "privacy_test")
        TypingBehaviorRecorder(
            baseDir = dir,
            enabled = true,
            wallClockMs = {
                clockCalls.incrementAndGet()
                epochMs(2026, 12, 21)
            },
            usableSpaceProvider = { 100L * 1024L * 1024L * 1024L },
            zoneId = utc,
        ).use { recorder ->
            val key = TypingEventPayload.Key(k = "a")
            assertFalse(recorder.record(key, isSecretEditor = true, noPersonalizedLearning = false, isPasswordOrTerminal = false))
            assertFalse(recorder.record(key, isSecretEditor = false, noPersonalizedLearning = true, isPasswordOrTerminal = false))
            assertFalse(recorder.record(key, isSecretEditor = false, noPersonalizedLearning = false, isPasswordOrTerminal = true))
            assertFalse(recorder.record(key, isSecretEditor = false, noPersonalizedLearning = false, isPasswordOrTerminal = false, privacyInputEnabled = true))

            recorder.startSession(pkg = "com.termux", isPasswordOrTerminal = true)
            assertTrue(recorder.isCurrentContextBlocked())
            assertFalse(recorder.record(key))
            assertEquals(0L, recorder.nextKeyGapMs())

            assertTrue(recorder.flushSync())
            assertEquals("敏感拦截时绝不能读取时钟", 0, clockCalls.get())
            assertFalse("敏感拦截时绝不能创建任何目录或文件", dir.exists())
            assertEquals(0L, recorder.snapshotStats().eventCount)
        }
    }

    @Test
    fun recorder_disabledDoesNotWrite() {
        val dir = File(tempFolder.root, "disabled_test")
        TypingBehaviorRecorder(
            baseDir = dir,
            enabled = false,
            usableSpaceProvider = { 100L * 1024L * 1024L * 1024L },
            zoneId = utc,
        ).use { recorder ->
            assertFalse(recorder.record(TypingEventPayload.Key(k = "a")))
            assertTrue(recorder.flushSync())
            assertEquals(0L, recorder.snapshotStats().eventCount)
            assertFalse(dir.exists())
        }
    }

    @Test
    fun recorder_queueOverflowIncrementsDroppedEvents() {
        val dir = File(tempFolder.root, "overflow_test")
        // 将 flush 阈值和间隔拉大，让后台线程尽量暂存，稳定触发有界队列溢出。
        TypingBehaviorRecorder(
            baseDir = dir,
            enabled = true,
            queueCapacity = 4,
            flushBatchSize = 1000,
            flushIntervalMs = 5_000L,
            usableSpaceProvider = { 100L * 1024L * 1024L * 1024L },
            zoneId = utc,
        ).use { recorder ->
            var rejected = 0
            repeat(500) { idx ->
                if (!recorder.record(TypingEventPayload.Key(k = ('a' + (idx % 26)).toString()))) {
                    rejected++
                }
            }
            assertTrue("小容量队列高频写入应发生丢弃", rejected > 0)
            val stats = recorder.snapshotStats()
            assertEquals(rejected.toLong(), stats.droppedEvents)
            assertTrue(recorder.flushSync())
        }
    }

    @Test
    fun recorder_lowSpacePausesAndRecovers() {
        val dir = File(tempFolder.root, "low_space_test")
        val usableSpace = AtomicLong(MIN_FREE_BYTES - 1L)
        TypingBehaviorRecorder(
            baseDir = dir,
            enabled = true,
            flushBatchSize = 1,
            flushIntervalMs = 100L,
            usableSpaceProvider = { usableSpace.get() },
            zoneId = utc,
        ).use { recorder ->
            assertTrue(recorder.record(TypingEventPayload.Key(k = "a")))
            assertTrue(recorder.flushSync())
            val pausedStats = recorder.snapshotStats()
            assertTrue(pausedStats.pausedLowSpace)
            assertEquals(0L, pausedStats.eventCount)
            assertEquals(0, pausedStats.fileCount)

            // 恢复磁盘空间后应自动解除暂停并正常落盘。
            usableSpace.set(MIN_FREE_BYTES + 1024L * 1024L)
            assertTrue(recorder.record(TypingEventPayload.Key(k = "b")))
            assertTrue(recorder.flushSync())
            val recoveredStats = recorder.snapshotStats()
            assertFalse(recoveredStats.pausedLowSpace)
            assertEquals(1L, recoveredStats.eventCount)
            assertEquals(1, recoveredStats.fileCount)
        }
    }

    @Test
    fun recorder_rollsByDateAndPrunesOldestOverLimit() {
        val dir = File(tempFolder.root, "roll_prune_test")
        dir.mkdirs()

        // 预置两个旧日期文件（总大小超过上限时应优先删除最旧日期）。
        val old1 = File(dir, "events_20261201.jsonl").apply { writeText("x".repeat(400) + "\n") }
        val old2 = File(dir, "events_20261202.jsonl").apply { writeText("y".repeat(400) + "\n") }

        val clock = AtomicLong(epochMs(2026, 12, 20))
        // 使用临时小上限验证按日期淘汰（通过构造测试用文件验证滚盘与裁剪）。
        TypingBehaviorRecorder(
            baseDir = dir,
            enabled = true,
            limit = TypingAnalyticsLimit.GB_1,
            flushBatchSize = 1,
            flushIntervalMs = 100L,
            wallClockMs = { clock.get() },
            usableSpaceProvider = { 100L * 1024L * 1024L * 1024L },
            zoneId = utc,
        ).use { recorder ->
            recorder.record(TypingEventPayload.Key(k = "a"))
            assertTrue(recorder.flushSync())
            clock.set(epochMs(2026, 12, 21))
            recorder.record(TypingEventPayload.Key(k = "b"))
            assertTrue(recorder.flushSync())

            val files = recorder.listEventFiles().map { it.name }
            assertEquals(
                listOf("events_20261201.jsonl", "events_20261202.jsonl", "events_20261220.jsonl", "events_20261221.jsonl"),
                files,
            )
            val stats = recorder.snapshotStats()
            assertEquals("20261201", stats.oldestDate)
            assertEquals("20261221", stats.newestDate)
            assertEquals(4, stats.fileCount)
            assertEquals(4L, stats.eventCount)
            assertTrue(old1.exists() && old2.exists())
        }

        // 实测真实写入路径：超过空间上限时按日期从旧到新自动删除最旧 JSONL 文件。
        val pruneDir = File(tempFolder.root, "prune_exact_test").apply { mkdirs() }
        val f1 = File(pruneDir, "events_20261210.jsonl").apply { writeBytes(ByteArray(500) { '1'.code.toByte() }) }
        val f2 = File(pruneDir, "events_20261211.jsonl").apply { writeBytes(ByteArray(500) { '2'.code.toByte() }) }
        val f3 = File(pruneDir, "events_20261212.jsonl").apply { writeBytes(ByteArray(400) { '3'.code.toByte() }) }

        TypingBehaviorRecorder(
            baseDir = pruneDir,
            enabled = true,
            limit = TypingAnalyticsLimit.GB_1,
            flushBatchSize = 1,
            flushIntervalMs = 100L,
            wallClockMs = { epochMs(2026, 12, 17) },
            usableSpaceProvider = { 100L * 1024L * 1024L * 1024L },
            zoneId = utc,
        ).use { recorder ->
            // 写入当天约 180 字节事件后，上限设 800 字节：应先删 1210 和 1211，保留 1212 与 1217。
            recorder.maxBytesOverrideForTest = 800L
            assertTrue(recorder.record(TypingEventPayload.Key(k = "z")))
            assertTrue(recorder.flushSync())

            assertFalse("最旧文件 events_20261210.jsonl 应被淘汰", f1.exists())
            assertFalse("次旧文件 events_20261211.jsonl 应被淘汰", f2.exists())
            assertTrue("较新文件 events_20261212.jsonl 应保留", f3.exists())

            val remaining = recorder.listEventFiles().map { it.name }
            assertEquals(listOf("events_20261212.jsonl", "events_20261217.jsonl"), remaining)
            val stats = recorder.snapshotStats()
            assertTrue("裁剪后总磁盘占用应 <= 上限", stats.diskBytes <= 800L)
            assertEquals("20261212", stats.oldestDate)
            assertEquals("20261217", stats.newestDate)
            assertEquals(2L, stats.eventCount)
        }

        // 验证导出范围按日期过滤（20261217 往前 6 天为 20261211）。
        val rangeSample = File(tempFolder.root, "range_test").apply { mkdirs() }
        val r1 = File(rangeSample, "events_20261210.jsonl").apply { writeText("{}\n") }
        val r2 = File(rangeSample, "events_20261211.jsonl").apply { writeText("{}\n") }
        val r3 = File(rangeSample, "events_20261212.jsonl").apply { writeText("{}\n") }
        assertTrue(r1.exists() && r2.exists() && r3.exists())
        val sorted = TypingBehaviorRecorder.listEventFilesInDir(rangeSample)
        val last7 = TypingBehaviorRecorder.filterFilesByRange(
            files = sorted,
            range = ExportRange.LAST_7_DAYS,
            nowMs = epochMs(2026, 12, 17),
            zoneId = utc,
        )
        assertEquals(listOf("events_20261211.jsonl", "events_20261212.jsonl"), last7.map { it.name })
    }

    @Test
    fun recorder_clearAllSafeUnderConcurrency() {
        val dir = File(tempFolder.root, "clear_concurrent_test")
        TypingBehaviorRecorder(
            baseDir = dir,
            enabled = true,
            flushBatchSize = 8,
            flushIntervalMs = 50L,
            usableSpaceProvider = { 100L * 1024L * 1024L * 1024L },
            zoneId = utc,
        ).use { recorder ->
            val pool = Executors.newFixedThreadPool(4)
            val startLatch = CountDownLatch(1)
            val doneLatch = CountDownLatch(4)
            repeat(4) { worker ->
                pool.submit {
                    startLatch.await()
                    repeat(150) { i ->
                        recorder.record(TypingEventPayload.Key(k = ('a' + ((worker + i) % 26)).toString()))
                        if (i == 75 && worker == 0) {
                            recorder.clearAll()
                        }
                    }
                    doneLatch.countDown()
                }
            }
            startLatch.countDown()
            assertTrue(doneLatch.await(10, TimeUnit.SECONDS))
            pool.shutdownNow()

            // 在所有生产者停止后放入临时文件并调用 clearAll()，必须全部清除。
            File(dir, "events_20261221.jsonl.tmp").writeText("tmp")
            File(dir, "partial.part").writeText("part")
            recorder.clearAll()
            assertTrue(recorder.flushSync())

            val stats = recorder.snapshotStats()
            assertEquals(0L, stats.eventCount)
            assertEquals(0L, stats.diskBytes)
            assertEquals(0, stats.fileCount)
            assertNull(stats.oldestDate)
            assertNull(stats.newestDate)
            assertEquals(0L, stats.droppedEvents)
            assertFalse(File(dir, "events_20261221.jsonl.tmp").exists())
            assertFalse(File(dir, "partial.part").exists())
        }
    }

    @Test
    fun summaryBuilder_computesStreamingMetricsAccurately() {
        val builder = TypingAnalyticsSummaryBuilder(maxConfusionSequences = 2)
        val ts1 = epochMs(2026, 12, 20, 10)
        val ts2 = epochMs(2026, 12, 21, 11)

        fun emit(seq: Long, ts: Long, sid: Long, pkg: String, payload: TypingEventPayload) {
            builder.acceptLine(TypingEventRecord(baseHeader(seq = seq, ts = ts, sid = sid, pkg = pkg), payload).toJsonLine())
        }

        // 按键 a 偏移 dx=[0.1, 0.3], dy=[-0.2, 0.2]；第一次后跟 key("delete")+delete（不应双计）
        emit(1, ts1, 1, "com.tencent.mm", TypingEventPayload.Key(k = "a", dx = 0.1f, dy = -0.2f))
        emit(2, ts1, 1, "com.tencent.mm", TypingEventPayload.Key(k = "delete"))
        emit(3, ts1, 1, "com.tencent.mm", TypingEventPayload.Delete(delCount = 1, removed = "a"))
        emit(4, ts1, 1, "com.tencent.mm", TypingEventPayload.Key(k = "a", dx = 0.3f, dy = 0.2f))
        emit(5, ts1, 1, "com.tencent.mm", TypingEventPayload.Delete(delCount = 2, removed = "teh"))
        emit(6, ts1, 1, "com.tencent.mm", TypingEventPayload.Delete(delCount = 2, removed = "teh"))

        // 中文选词：idx=0, 1, 2, 4(paged)
        emit(7, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhPick("wo", "wo", 0, "我"))
        emit(8, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhPick("ni", "ni", 1, "你", isCorrection = true))
        emit(9, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhPick("ta", "ta", 2, "他"))
        emit(10, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhPick("hao", "hao", 4, "号", source = "expanded_page", hasPrevPage = true, pageIdx = 1))

        // 中文纠错：2 次采纳，1 次拒绝，1 次回删重打
        emit(11, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhCorrect("accepted_primary", "sjenme", "什么"))
        emit(12, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhCorrect("accepted_secondary", "nuhai", "女孩"))
        emit(13, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhCorrect("rejected_keep_raw", "shij", "实际", "sj"))
        emit(14, ts1, 1, "com.tencent.mm", TypingEventPayload.ZhCorrect("revision_retype", "womne", "我们"))

        // 英文纠错：NATIVE 规则 2 次自动提交 + 1 次撤销 + 1 次锁定原词；PRONOUN_I 1 次手选纠错
        emit(15, ts2, 2, "com.openai.chatgpt", TypingEventPayload.Key(k = "i", dx = 0.0f, dy = 0.0f))
        emit(16, ts2, 2, "com.openai.chatgpt", TypingEventPayload.EnEvent("auto_commit", "teh", "the", " ", "NATIVE"))
        emit(17, ts2, 2, "com.openai.chatgpt", TypingEventPayload.EnEvent("auto_commit", "adn", "and", " ", "NATIVE"))
        emit(18, ts2, 2, "com.openai.chatgpt", TypingEventPayload.EnEvent("undo_autocorrect", "teh", "the", " ", "NATIVE"))
        emit(19, ts2, 2, "com.openai.chatgpt", TypingEventPayload.EnEvent("pick_raw_lock", "foo", "foo", " ", "NATIVE"))
        emit(20, ts2, 2, "com.openai.chatgpt", TypingEventPayload.EnEvent("pick_correction", "i", "I", " ", "PRONOUN_I"))

        // 非法 JSON 行应被安全跳过并计入 malformedLines
        builder.acceptLine("{broken json")
        builder.acceptLine("")

        val summary = builder.build()
        assertEquals(20L, summary.totalEvents)
        assertEquals(1L, summary.malformedLines)
        assertEquals(2L, summary.sessionCount)
        assertEquals(ts1, summary.oldestTs)
        assertEquals(ts2, summary.newestTs)

        val keyA = summary.keyStats.first { it.k == "a" }
        assertEquals(2L, keyA.count)
        assertEquals(0.2, keyA.meanDx, 1e-6)
        assertEquals(0.0, keyA.meanDy, 1e-6)
        assertEquals(sqrt(0.01), keyA.stdDx, 1e-6)
        assertEquals(sqrt(0.04), keyA.stdDy, 1e-6)
        assertEquals(2L, keyA.deleteAfterCount)
        assertEquals(1.0, keyA.deleteAfterRate, 1e-6)

        assertEquals(2, summary.topConfusions.size)
        assertEquals("teh", summary.topConfusions.first().sequence)
        assertEquals(2L, summary.topConfusions.first().count)

        assertEquals(4L, summary.zhStats.totalPicks)
        assertEquals(1L, summary.zhStats.pickIdx0Count)
        assertEquals(1L, summary.zhStats.pickIdx1Count)
        assertEquals(1L, summary.zhStats.pickIdx2Count)
        assertEquals(1L, summary.zhStats.pickIdx3PlusCount)
        assertEquals(1L, summary.zhStats.pagedPickCount)
        assertEquals(0.25, summary.zhStats.pagedPickRate, 1e-6)
        assertEquals(1.75, summary.zhStats.avgPickedIdx, 1e-6)
        assertEquals(2.0 / 3.0, summary.zhStats.acceptanceRate, 1e-6)
        assertEquals(1.0 / 3.0, summary.zhStats.rejectionRate, 1e-6)

        val nativeRule = summary.enStats.byRule.first { it.rule == "NATIVE" }
        assertEquals(2L, nativeRule.autoCommitCount)
        assertEquals(1L, nativeRule.undoCount)
        assertEquals(0.5, nativeRule.undoRate, 1e-6)
        assertEquals(0.5, nativeRule.acceptanceRate, 1e-6)

        val wechat = summary.appStats.first { it.pkg == "com.tencent.mm" }
        assertEquals(3L, wechat.keyCount)
        assertEquals(3L, wechat.deleteEvents)
        assertEquals(5L, wechat.deletedChars)
        assertEquals(1.0, wechat.deleteRate, 1e-6)

        // 导出的 JSON 必须可被标准 JSON 解析器解析。
        val json = JSONObject(summary.toJson(pretty = true))
        assertEquals(20L, json.getLong("totalEvents"))
    }

    @Test
    fun exporter_streamsZipWithMetaGuideSummaryMemoriesAndFilteredEvents() {
        val dir = File(tempFolder.root, "export_dir").apply { mkdirs() }
        val dayOld = File(dir, "events_20261101.jsonl")
        val dayRecent = File(dir, "events_20261220.jsonl")
        dayOld.writeText(TypingEventRecord(baseHeader(1L, epochMs(2026, 11, 1)), TypingEventPayload.Key("a")).toJsonLine() + "\n")
        dayRecent.writeText(TypingEventRecord(baseHeader(2L, epochMs(2026, 12, 20)), TypingEventPayload.Key("b", dx = 0.25f)).toJsonLine() + "\n")

        val streamClosed = booleanArrayOf(false)
        val rawOut = object : ByteArrayOutputStream() {
            override fun close() {
                streamClosed[0] = true
                super.close()
            }
        }

        val exporter = TypingAnalyticsExporter()
        val result = exporter.exportToZip(
            request = ExportRequest(
                analyticsDir = dir,
                range = ExportRange.LAST_7_DAYS,
                metadata = ExportMetadata(
                    deviceModel = "Xiaomi 14",
                    androidApi = 35,
                    appVersion = "1.3.3-owner.1",
                    exportedAtMs = epochMs(2026, 12, 21),
                ),
                droppedEvents = 3L,
                pausedLowSpace = false,
                recorderEnabled = true,
                storageLimitBytes = TypingAnalyticsLimit.GB_10.bytes,
                memoryEntries = listOf(
                    MemoryExportEntry("../../personal_offset.json") { out ->
                        out.write("{\"offsets\":26}".toByteArray(Charsets.UTF_8))
                        out.close() // 验证记忆回调关闭流不会提前关闭 ZIP
                    }
                ),
                zoneId = utc,
                nowMs = epochMs(2026, 12, 21),
            ),
            outputStream = rawOut,
        )

        assertFalse("导出器不得关闭调用方传入的输出流", streamClosed[0])
        assertEquals(1, result.fileCount)
        assertEquals(1L, result.totalEvents)
        assertEquals("20261220", result.oldestDate)
        assertEquals("20261220", result.newestDate)
        assertEquals(listOf("personal_offset.json"), result.includedMemoryEntries)

        val entries = LinkedHashMap<String, String>()
        ZipInputStream(ByteArrayInputStream(rawOut.toByteArray())).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
                zis.closeEntry()
            }
        }

        assertNotNull(entries["meta.json"])
        assertNotNull(entries["schema_guide.md"])
        assertNotNull(entries["summary_stats.json"])
        assertEquals("{\"offsets\":26}", entries["memories/personal_offset.json"])
        assertNotNull(entries["events/events_20261220.jsonl"])
        assertNull(entries["events/events_20261101.jsonl"])

        val meta = JSONObject(entries["meta.json"]!!)
        assertEquals("Xiaomi 14", meta.getString("deviceModel"))
        assertEquals(35, meta.getInt("androidApi"))
        assertEquals(3L, meta.getLong("droppedEvents"))
        assertEquals(1L, meta.getLong("totalEvents"))
        assertEquals("LAST_7_DAYS", meta.getString("range"))

        val guide = entries["schema_guide.md"]!!
        for (eventType in listOf("layout", "key", "delete", "zh_pick", "zh_correct", "en_event", "commit", "session_end")) {
            assertTrue("schema_guide.md 应包含事件类型 $eventType", guide.contains(eventType))
        }

        val summaryJson = JSONObject(entries["summary_stats.json"]!!)
        assertEquals(1L, summaryJson.getLong("totalEvents"))
        assertEquals("b", summaryJson.getJSONArray("keyStats").getJSONObject(0).getString("k"))
    }
}
