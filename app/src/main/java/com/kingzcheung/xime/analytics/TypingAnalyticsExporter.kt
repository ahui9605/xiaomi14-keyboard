package com.kingzcheung.xime.analytics

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 导出包设备与版本元信息。
 */
data class ExportMetadata(
    val deviceModel: String = "unknown",
    val androidApi: Int = 0,
    val appVersion: String = "unknown",
    val exportedAtMs: Long = System.currentTimeMillis(),
    val extraFields: Map<String, String> = emptyMap(),
)

/**
 * 可选附带导出的已有个人记忆快照（如 `personal_offset.json`、`correction_memory.json` 等）。
 */
data class MemoryExportEntry(
    val entryName: String,
    val writeTo: (OutputStream) -> Unit,
)

/**
 * ZIP 分析包导出参数。
 */
data class ExportRequest(
    val analyticsDir: File,
    val range: ExportRange = ExportRange.ALL,
    val metadata: ExportMetadata = ExportMetadata(),
    val droppedEvents: Long = 0L,
    val pausedLowSpace: Boolean = false,
    val recorderEnabled: Boolean = false,
    val storageLimitBytes: Long = TypingAnalyticsLimit.DEFAULT.bytes,
    val memoryEntries: List<MemoryExportEntry> = emptyList(),
    val zoneId: ZoneId = ZoneId.systemDefault(),
    val nowMs: Long = System.currentTimeMillis(),
    val onProgress: ((currentFile: String, copiedBytes: Long, totalBytes: Long) -> Unit)? = null,
)

/**
 * 导出完成后的结果摘要。
 */
data class ExportResult(
    val fileCount: Int,
    val totalEventBytes: Long,
    val totalEvents: Long,
    val range: ExportRange,
    val oldestDate: String?,
    val newestDate: String?,
    val includedMemoryEntries: List<String>,
    val summary: TypingAnalyticsSummary,
)

/**
 * 流式 ZIP 分析包导出器。
 *
 * 采用 64 KiB 缓冲逐文件流式汇总与拷贝，绝不把 GB 级日志一次性读入内存，
 * 可直接把输出流接至 Android SAF `ContentResolver.openOutputStream(uri)`。
 */
class TypingAnalyticsExporter {

    /**
     * 按选定范围将分析数据流式写入 `.zip` 输出流。
     * 注意：此方法会调用 `ZipOutputStream.finish()` 与 `flush()`，但**不会关闭**调用方传入的 [outputStream]。
     */
    fun exportToZip(request: ExportRequest, outputStream: OutputStream): ExportResult {
        val selectedFiles = listEventFilesInRange(
            analyticsDir = request.analyticsDir,
            range = request.range,
            nowMs = request.nowMs,
            zoneId = request.zoneId,
        )
        val totalEventBytes = selectedFiles.sumOf { it.length() }
        val oldestDate = selectedFiles.firstOrNull()?.let { TypingBehaviorRecorder.parseDateFromFileName(it.name) }
        val newestDate = selectedFiles.lastOrNull()?.let { TypingBehaviorRecorder.parseDateFromFileName(it.name) }

        // 第一遍流式扫描生成汇总指标（零全量驻留内存）。
        val summary = TypingAnalyticsSummaryBuilder.buildFromFiles(selectedFiles)
        val includedMemories = ArrayList<String>(request.memoryEntries.size)

        val buffered = BufferedOutputStream(outputStream, STREAM_BUFFER_BYTES)
        val zip = ZipOutputStream(buffered).apply {
            setLevel(Deflater.DEFAULT_COMPRESSION)
        }

        // 先规范化记忆条目名称，确保 meta.json 记录的名称与包内路径完全一致。
        val sanitizedMemories = request.memoryEntries.mapNotNull { entry ->
            val clean = sanitizeEntryName(entry.entryName) ?: return@mapNotNull null
            includedMemories.add(clean)
            clean to entry.writeTo
        }

        // 1. meta.json
        val metaJson = buildMetaJson(
            request = request,
            fileCount = selectedFiles.size,
            totalEventBytes = totalEventBytes,
            oldestDate = oldestDate,
            newestDate = newestDate,
            includedMemories = includedMemories,
            summary = summary,
        )
        writeUtf8Entry(zip, "meta.json", metaJson)

        // 2. schema_guide.md
        writeUtf8Entry(zip, "schema_guide.md", buildSchemaGuideMarkdown())

        // 3. summary_stats.json
        writeUtf8Entry(zip, "summary_stats.json", summary.toJson(pretty = true))

        // 4. memories/*（可选已有记忆快照，使用防关闭包装流防止回调提前关闭 ZIP）
        for ((cleanName, writer) in sanitizedMemories) {
            zip.putNextEntry(ZipEntry("memories/$cleanName"))
            val nonClosing = NonClosingOutputStream(zip)
            writer(nonClosing)
            nonClosing.flush()
            zip.closeEntry()
        }

        // 5. events/events_YYYYMMDD.jsonl（64 KiB 缓冲流式拷贝）
        val copyBuffer = ByteArray(STREAM_BUFFER_BYTES)
        var copiedBytes = 0L
        for (file in selectedFiles) {
            if (!file.isFile) continue
            zip.putNextEntry(ZipEntry("events/${file.name}"))
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(copyBuffer)
                    if (read <= 0) break
                    zip.write(copyBuffer, 0, read)
                    copiedBytes += read
                    request.onProgress?.invoke(file.name, copiedBytes, totalEventBytes)
                }
            }
            zip.closeEntry()
        }

        zip.finish()
        buffered.flush()

        return ExportResult(
            fileCount = selectedFiles.size,
            totalEventBytes = totalEventBytes,
            totalEvents = summary.totalEvents,
            range = request.range,
            oldestDate = oldestDate,
            newestDate = newestDate,
            includedMemoryEntries = includedMemories,
            summary = summary,
        )
    }

    /** 列出指定时间范围内将要导出的按日事件文件（升序）。 */
    fun listEventFilesInRange(
        analyticsDir: File,
        range: ExportRange,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<File> {
        val all = TypingBehaviorRecorder.listEventFilesInDir(analyticsDir)
        return TypingBehaviorRecorder.filterFilesByRange(all, range, nowMs, zoneId)
    }

    private fun writeUtf8Entry(zip: ZipOutputStream, entryName: String, content: String) {
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(content.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    private fun buildMetaJson(
        request: ExportRequest,
        fileCount: Int,
        totalEventBytes: Long,
        oldestDate: String?,
        newestDate: String?,
        includedMemories: List<String>,
        summary: TypingAnalyticsSummary,
    ): String {
        val exportedIso = Instant.ofEpochMilli(request.metadata.exportedAtMs)
            .atZone(request.zoneId)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

        val w = TypingAnalyticsJson.Writer(StringBuilder(1024), pretty = true)
        w.beginObject()
        w.field("schemaVersion", TYPING_ANALYTICS_SCHEMA_VERSION)
        w.field("deviceModel", request.metadata.deviceModel)
        w.field("androidApi", request.metadata.androidApi)
        w.field("appVersion", request.metadata.appVersion)
        w.field("exportedAt", exportedIso)
        w.field("exportedAtMs", request.metadata.exportedAtMs)
        w.field("range", request.range.name)
        w.field("rangeLabel", request.range.label)
        w.field("recorderEnabled", request.recorderEnabled)
        w.field("pausedLowSpace", request.pausedLowSpace)
        w.field("storageLimitBytes", request.storageLimitBytes)
        w.field("fileCount", fileCount)
        w.field("totalEventBytes", totalEventBytes)
        w.field("totalEvents", summary.totalEvents)
        w.field("malformedLines", summary.malformedLines)
        w.field("sessionCount", summary.sessionCount)
        w.field("droppedEvents", request.droppedEvents)
        w.field("oldestDate", oldestDate)
        w.field("newestDate", newestDate)

        w.beginObjectField("eventCountsByType")
        for ((type, count) in summary.eventCountsByType) {
            w.field(type, count)
        }
        w.endObject()

        w.beginArrayField("includedMemories")
        for (name in includedMemories) {
            w.value(name)
        }
        w.endArray()

        if (request.metadata.extraFields.isNotEmpty()) {
            w.beginObjectField("extra")
            for ((k, v) in request.metadata.extraFields) {
                w.field(k, v)
            }
            w.endObject()
        }
        w.endObject()
        return w.toString()
    }

    private fun sanitizeEntryName(raw: String): String? {
        val cleaned = raw.replace('\\', '/').trim().trimStart('/')
        if (cleaned.isEmpty()) return null
        val segments = cleaned.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
        return if (segments.isEmpty()) null else segments.joinToString("/")
    }

    private class NonClosingOutputStream(target: OutputStream) : FilterOutputStream(target) {
        override fun write(b: ByteArray, off: Int, len: Int) {
            out.write(b, off, len)
        }

        override fun close() {
            out.flush()
        }
    }

    companion object {
        private const val STREAM_BUFFER_BYTES = 64 * 1024

        /**
         * 生成内置简体中文分析说明文档，方便任何 AI 模型直接理解所有字段并展开分析。
         */
        fun buildSchemaGuideMarkdown(): String = buildString {
            appendLine("# 个人打字习惯分析包说明")
            appendLine()
            appendLine("本压缩包完全由手机本地离线生成，仅包含非敏感输入框中的打字行为与汇总统计。密码框、终端框、隐私输入及 `IME_FLAG_NO_PERSONALIZED_LEARNING` 输入框已从采集源头硬拦截。")
            appendLine()
            appendLine("## 目录结构")
            appendLine()
            appendLine("| 路径 | 说明 |")
            appendLine("| --- | --- |")
            appendLine("| `meta.json` | 设备型号、系统 API、键盘版本、导出时间、导出范围、总条数、丢弃数、起止日期 |")
            appendLine("| `schema_guide.md` | 本字段说明文档 |")
            appendLine("| `summary_stats.json` | 流式计算的聚合统计（按键偏移与退格率、混淆 Top 50、中文选词分布、英文纠错按规则统计、分应用概览） |")
            appendLine("| `memories/` | 可选附带的已有个人记忆快照（如偏移记忆、纠错记忆、用户词频缓存与英文记忆脱敏汇总） |")
            appendLine("| `events/events_YYYYMMDD.jsonl` | 按日滚动的原始事件明细，每行一条 JSON 对象 |")
            appendLine()
            appendLine("## 公共头字段（所有事件共有）")
            appendLine()
            appendLine("| 字段 | 类型 | 含义 |")
            appendLine("| --- | --- | --- |")
            appendLine("| `v` | int | Schema 版本（当前为 `1`） |")
            appendLine("| `seq` | long | 单调递增事件序号 |")
            appendLine("| `ts` | long | 墙钟毫秒时间戳 |")
            appendLine("| `up` | long | 单调开机时间（毫秒），用于精准计算按键间隔 |")
            appendLine("| `sid` | long | 输入会话 ID，切框或重开键盘递增 |")
            appendLine("| `pkg` | string | 宿主应用包名（如微信、浏览器、聊天工具） |")
            appendLine("| `field` | string | 输入框分类（`plain` / `search` / `email` / `url` / `multiline` 等） |")
            appendLine("| `mode` | string | 当前输入模式（`zh` / `en` / `num` / `sym` / `handwriting`） |")
            appendLine("| `schema` | string | 当前 Rime 方案标识 |")
            appendLine("| `orient` | string | 屏幕方向（`portrait` / `landscape`） |")
            appendLine("| `layoutId` | string | 关联的键盘布局快照 ID |")
            appendLine("| `e` | string | 事件类型（见下方 8 大类） |")
            appendLine()
            appendLine("## 8 大类事件详解")
            appendLine()
            appendLine("### 1. 键盘布局快照（`e: \"layout\"`）")
            appendLine("- 记录每次几何尺寸或横竖屏变化时的布局参数：`widthPx`、`heightPx`、`pitchX`、`pitchY`、`densityDpi`。")
            appendLine("- `keys` 数组中每项包含视觉键帽矩形（`l,t,r,b`）、实际命中区矩形（`hl,ht,hr,hb`）和行号（`row`），可用于绘制手指落点热力图与误触边界。")
            appendLine()
            appendLine("### 2. 按键与真实落点（`e: \"key\"`）")
            appendLine("- `k`：实际触发键名（字母、`space`、`enter`、`delete`、`shift` 或标点）。")
            appendLine("- `shift` / `shiftOrigin`：大写状态及来源（`none` / `manual` / `auto`）。")
            appendLine("- `ptr`：触点指针 ID，用于识别左右拇指交替或双指抢按。")
            appendLine("- `lx,ly`：键内局部坐标（px）；`rx,ry`：键盘根局部坐标（px）。")
            appendLine("- `dx,dy`：相对键中心的归一化偏移（按宽/高比例），跨横竖屏可直接对比。")
            appendLine("- `gapMs`：距上一键落下的时间间隔（毫秒）；`pendingLen`：当前未上屏编码长度。")
            appendLine("- `src`：触发来源（`tap` / `long_press` / `swipe_up` / `symbol_panel` / `hw` / `physical`）。")
            appendLine()
            appendLine("### 3. 退格与回删（`e: \"delete\"`）")
            appendLine("- `longPress`：是否长按连删；`delCount`：本次删除数量；`beforeLen`：删前未上屏长度。")
            appendLine("- `removed`：被删掉的编码字符或英文尾部（非敏感框）。")
            appendLine("- `reason`：`edit` / `undo_en_autocorrect` / `clear_all` / `swipe_delete`。")
            appendLine()
            appendLine("### 4. 中文选词与偏好（`e: \"zh_pick\"`）")
            appendLine("- `code`：原始输入拼音串；`preedit`：预编辑显示串；`pickedIdx`：选中位置（`0` 为首选）。")
            appendLine("- `pickedText`：实际选中的词；`isCorrection`：是否来自纠错提升；`comment`：可选候选注释。")
            appendLine("- `topCands`：候选栏前 6 项快照（`{t, corr, cmt}`）。")
            appendLine("- `source`：`tap` / `space` / `digit` / `auto_commit` / `expanded_page`；`hasPrevPage` / `pageIdx`：是否翻页选词。")
            appendLine()
            appendLine("### 5. 中文纠错反馈（`e: \"zh_correct\"`）")
            appendLine("- `action`：`accepted_primary` / `accepted_secondary` / `rejected_keep_raw` / `revision_retype`。")
            appendLine("- `wrongCode`：错误拼音；`rightText`：正确上屏词；`rejectedText`：被跳过或拒绝的候选文本。")
            appendLine()
            appendLine("### 6. 英文纠错生命周期（`e: \"en_event\"`）")
            appendLine("- `action`：`auto_commit` / `pick_raw_lock` / `pick_correction` / `pick_completion` / `pick_next_word` / `undo_autocorrect` / `join_guard_revert`。")
            appendLine("- `raw` / `target`：原始输入词与替换目标词；`sep`：边界字符；`rule`：命中规则名。")
            appendLine("- `topCands`：前 5 候选（含 `t`、`score`、`kind`）；`waitMs`：边界等待耗时；`outcome`：提交结果。")
            appendLine()
            appendLine("### 7. 上屏提交（`e: \"commit\"`）")
            appendLine("- `origin`：`zh_cand` / `en_word` / `punct` / `double_space` / `emoji` / `handwriting` / `clipboard_text` / `clipboard_image` / `voice` / `habit_pred` / `en_next_word`。")
            appendLine("- `text`：截断至最多 200 字符的提交文本；`len`：原始长度。")
            appendLine("- `doubleSpaceGapMs` / `doubleSpaceResult`：双空格转句号时的间隔与转换结果。")
            appendLine()
            appendLine("### 8. 会话边界摘要（`e: \"session_end\"`）")
            appendLine("- 记录本会话时长（`durationMs`）、击键数、退格数、回删率、自动纠错与撤销次数、中文选词平均索引及首选/翻页计数。")
            appendLine()
            appendLine("## 汇总统计口径（`summary_stats.json`）")
            appendLine("- `keyStats`：使用 Welford 在线算法流式计算每个键的 `meanDx/meanDy`、`stdDx/stdDy` 与紧跟退格率 `deleteAfterRate`。")
            appendLine("- `topConfusions`：按频次降序输出最多 50 条回删、中文拒绝纠错与英文撤销纠错序列。")
            appendLine("- `zhStats`：第 1/2/3/4+ 格选词分布、翻页占比，以及中文纠错采纳率与拒绝率。")
            appendLine("- `enStats`：按纠错规则分项统计自动提交、手选纠错、锁定原词、退格撤销率与综合采纳率。")
            appendLine("- `appStats`：按应用包名聚合击键数、退格事件数、删除字符数、退格率、选词与英文事件数。")
            appendLine()
            appendLine("## 推荐向 AI 提问方式")
            appendLine("1. 哪些按键的平均落点偏移最大或紧跟退格率最高？如何调整热区或按键宽度？")
            appendLine("2. 常见回删与纠错拒绝集中在哪些拼音/英文拼写模式？是否值得加入个人纠错规则？")
            appendLine("3. 英文纠错哪条规则的撤销率偏高？是否应该降权或改为仅候选展示？")
            appendLine("4. 不同应用（聊天/浏览器/提问）的打字节奏和误触率有何差异？")
        }
    }
}
