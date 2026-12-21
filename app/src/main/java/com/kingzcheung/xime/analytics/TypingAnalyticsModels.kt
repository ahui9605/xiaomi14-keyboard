package com.kingzcheung.xime.analytics

import java.util.Locale

/** 打字行为分析事件 schema 版本。 */
const val TYPING_ANALYTICS_SCHEMA_VERSION = 1

/** 低空间安全阀阈值：剩余可用空间低于 5 GiB 时自动暂停落盘。 */
const val MIN_FREE_BYTES = 5L * 1024L * 1024L * 1024L

/** 单条 commit 事件保留的最大文本字符数，避免大段剪贴板刷爆磁盘。 */
const val MAX_COMMIT_TEXT_LENGTH = 200

/** 有界非阻塞队列默认容量。 */
const val DEFAULT_QUEUE_CAPACITY = 4096

/** 后台写入器单批触发 flush 的事件条数阈值。 */
const val FLUSH_BATCH_SIZE = 64

/** 后台写入器定时 flush 间隔（毫秒）。 */
const val FLUSH_INTERVAL_MS = 2000L

/** 本地行为分析目录名（位于 `noBackupFilesDir` 下）。 */
const val ANALYTICS_DIR_NAME = "typing_analytics"

/** 按日滚动 JSONL 文件名前缀。 */
const val EVENT_FILE_PREFIX = "events_"

/** 按日滚动 JSONL 文件名后缀。 */
const val EVENT_FILE_SUFFIX = ".jsonl"

private const val BYTES_PER_GIB = 1024L * 1024L * 1024L

/**
 * 本地事件日志容量上限档位。
 */
enum class TypingAnalyticsLimit(val bytes: Long, val label: String) {
    GB_1(1L * BYTES_PER_GIB, "1 GB"),
    GB_5(5L * BYTES_PER_GIB, "5 GB"),
    GB_10(10L * BYTES_PER_GIB, "10 GB"),
    GB_20(20L * BYTES_PER_GIB, "20 GB"),
    ;

    companion object {
        val DEFAULT: TypingAnalyticsLimit = GB_10

        fun fromBytes(bytes: Long): TypingAnalyticsLimit =
            entries.firstOrNull { it.bytes == bytes } ?: DEFAULT

        fun fromName(name: String?): TypingAnalyticsLimit =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * 导出 AI 分析包的时间范围。
 */
enum class ExportRange(val days: Int?, val label: String) {
    LAST_7_DAYS(7, "最近 7 天"),
    LAST_30_DAYS(30, "最近 30 天"),
    ALL(null, "全部记录"),
    ;

    companion object {
        fun fromName(name: String?): ExportRange =
            entries.firstOrNull { it.name == name } ?: LAST_7_DAYS
    }
}

/**
 * 敏感输入框硬拦截判定。
 * 任一敏感条件命中时，必须 100% 拒绝入队与落盘，连时间戳和坐标都不记录。
 */
object TypingAnalyticsPrivacy {
    fun isBlocked(
        isSecretEditor: Boolean,
        noPersonalizedLearning: Boolean,
        isPasswordOrTerminal: Boolean,
        privacyInputEnabled: Boolean = false,
    ): Boolean = isSecretEditor || noPersonalizedLearning || isPasswordOrTerminal || privacyInputEnabled
}

/**
 * 当前输入会话的轻量上下文快照，供记录器自动填充公共头与隐私拦截判定。
 */
data class TypingSessionContext(
    val sid: Long = 0L,
    val pkg: String = "",
    val field: String = "plain",
    val mode: String = "zh",
    val schema: String = "",
    val orient: String = "portrait",
    val layoutId: String = "",
    val isSecretEditor: Boolean = false,
    val noPersonalizedLearning: Boolean = false,
    val isPasswordOrTerminal: Boolean = false,
    val privacyInputEnabled: Boolean = false,
)

/**
 * 每条 JSONL 事件的统一公共头。
 */
data class TypingEventHeader(
    val v: Int = TYPING_ANALYTICS_SCHEMA_VERSION,
    val seq: Long,
    val ts: Long,
    val up: Long,
    val sid: Long,
    val pkg: String,
    val field: String,
    val mode: String,
    val schema: String,
    val orient: String,
    val layoutId: String,
)

/**
 * 单个字母键的视觉键帽矩形与实际命中区矩形（px）。
 */
data class KeyGeometry(
    val k: String,
    val l: Float,
    val t: Float,
    val r: Float,
    val b: Float,
    val hl: Float,
    val ht: Float,
    val hr: Float,
    val hb: Float,
    val row: Int,
)

/**
 * 中文候选快照项。
 */
data class ZhCandidateSnapshot(
    val t: String,
    val corr: Boolean = false,
    val cmt: String = "",
)

/**
 * 英文候选快照项。
 */
data class EnCandidateSnapshot(
    val t: String,
    val score: Double = 0.0,
    val kind: String = "",
)

/**
 * 8 大类不可变打字行为事件载荷。
 */
sealed interface TypingEventPayload {
    val type: String

    /** 1. 键盘布局几何快照（每次布局尺寸/方向变化记录一次）。 */
    data class Layout(
        val layoutId: String,
        val orient: String,
        val widthPx: Int,
        val heightPx: Int,
        val pitchX: Float,
        val pitchY: Float,
        val densityDpi: Int,
        val keys: List<KeyGeometry>,
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "layout"
        }
    }

    /** 2. 按键与真实落点（归一化偏移 dx/dy 跨横竖屏可比）。 */
    data class Key(
        val k: String,
        val shift: Boolean = false,
        val shiftOrigin: String = "none",
        val ptr: Int = 0,
        val lx: Float = 0f,
        val ly: Float = 0f,
        val rx: Float = 0f,
        val ry: Float = 0f,
        val dx: Float = 0f,
        val dy: Float = 0f,
        val gapMs: Long = 0L,
        val pendingLen: Int = 0,
        val src: String = "tap",
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "key"
        }
    }

    /** 3. 退格、连删与回删重打。 */
    data class Delete(
        val longPress: Boolean = false,
        val delCount: Int = 1,
        val beforeLen: Int = 0,
        val removed: String = "",
        val reason: String = "edit",
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "delete"
        }
    }

    /** 4. 中文选词与偏好。 */
    data class ZhPick(
        val code: String,
        val preedit: String,
        val pickedIdx: Int,
        val pickedText: String,
        val isCorrection: Boolean = false,
        val topCands: List<ZhCandidateSnapshot> = emptyList(),
        val source: String = "tap",
        val hasPrevPage: Boolean = false,
        val pageIdx: Int = 0,
        val comment: String = "",
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "zh_pick"
        }
    }

    /** 5. 中文纠错采纳/拒绝/回删重打。 */
    data class ZhCorrect(
        val action: String,
        val wrongCode: String,
        val rightText: String,
        val rejectedText: String = "",
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "zh_correct"
        }
    }

    /** 6. 英文纠错全生命周期。 */
    data class EnEvent(
        val action: String,
        val raw: String,
        val target: String = "",
        val sep: String = "",
        val rule: String = "",
        val topCands: List<EnCandidateSnapshot> = emptyList(),
        val waitMs: Long = 0L,
        val outcome: String = "",
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "en_event"
        }
    }

    /** 7. 上屏提交与习惯事件（text 序列化时自动截断至 200 字符）。 */
    data class Commit(
        val origin: String,
        val text: String,
        val len: Int = text.length,
        val doubleSpaceGapMs: Long? = null,
        val doubleSpaceResult: String? = null,
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "commit"
        }
    }

    /** 8. 会话边界与摘要统计。 */
    data class SessionEnd(
        val durationMs: Long,
        val keyCount: Int,
        val deleteCount: Int,
        val deleteRate: Double,
        val autoCorrectCount: Int,
        val undoCorrectCount: Int,
        val avgZhPickIdx: Double,
        val zhPickCount: Int = 0,
        val zhFirstPickCount: Int = 0,
        val zhPagedPickCount: Int = 0,
    ) : TypingEventPayload {
        override val type: String = TYPE

        companion object {
            const val TYPE = "session_end"
        }
    }
}

/**
 * 完整的单条事件记录（公共头 + 事件载荷）。
 */
data class TypingEventRecord(
    val header: TypingEventHeader,
    val payload: TypingEventPayload,
) {
    /**
     * 序列化为单行合法 RFC 8259 JSON（无换行符，可直接追加至 JSONL 文件）。
     */
    fun toJsonLine(): String {
        val sb = StringBuilder(256)
        appendToJson(sb)
        return sb.toString()
    }

    /**
     * 直接追加序列化结果到已有 [StringBuilder]，减少后台批量写盘的临时分配。
     */
    fun appendToJson(sb: StringBuilder) {
        val w = TypingAnalyticsJson.Writer(sb, pretty = false)
        w.beginObject()
        w.field("v", header.v)
        w.field("seq", header.seq)
        w.field("ts", header.ts)
        w.field("up", header.up)
        w.field("sid", header.sid)
        w.field("pkg", header.pkg)
        w.field("field", header.field)
        w.field("mode", header.mode)
        w.field("schema", header.schema)
        w.field("orient", header.orient)
        w.field("layoutId", header.layoutId)
        w.field("e", payload.type)

        when (val p = payload) {
            is TypingEventPayload.Layout -> {
                w.field("widthPx", p.widthPx)
                w.field("heightPx", p.heightPx)
                w.field("pitchX", p.pitchX)
                w.field("pitchY", p.pitchY)
                w.field("densityDpi", p.densityDpi)
                w.beginArrayField("keys")
                for (key in p.keys) {
                    w.beginObject()
                    w.field("k", key.k)
                    w.field("l", key.l)
                    w.field("t", key.t)
                    w.field("r", key.r)
                    w.field("b", key.b)
                    w.field("hl", key.hl)
                    w.field("ht", key.ht)
                    w.field("hr", key.hr)
                    w.field("hb", key.hb)
                    w.field("row", key.row)
                    w.endObject()
                }
                w.endArray()
            }

            is TypingEventPayload.Key -> {
                w.field("k", p.k)
                w.field("shift", p.shift)
                w.field("shiftOrigin", p.shiftOrigin)
                w.field("ptr", p.ptr)
                w.field("lx", p.lx)
                w.field("ly", p.ly)
                w.field("rx", p.rx)
                w.field("ry", p.ry)
                w.field("dx", p.dx)
                w.field("dy", p.dy)
                w.field("gapMs", p.gapMs)
                w.field("pendingLen", p.pendingLen)
                w.field("src", p.src)
            }

            is TypingEventPayload.Delete -> {
                w.field("longPress", p.longPress)
                w.field("delCount", p.delCount)
                w.field("beforeLen", p.beforeLen)
                w.field("removed", p.removed)
                w.field("reason", p.reason)
            }

            is TypingEventPayload.ZhPick -> {
                w.field("code", p.code)
                w.field("preedit", p.preedit)
                w.field("pickedIdx", p.pickedIdx)
                w.field("pickedText", p.pickedText)
                w.field("isCorrection", p.isCorrection)
                if (p.comment.isNotEmpty()) {
                    w.field("comment", p.comment)
                }
                w.beginArrayField("topCands")
                for (cand in p.topCands) {
                    w.beginObject()
                    w.field("t", cand.t)
                    w.field("corr", cand.corr)
                    w.field("cmt", cand.cmt)
                    w.endObject()
                }
                w.endArray()
                w.field("source", p.source)
                w.field("hasPrevPage", p.hasPrevPage)
                w.field("pageIdx", p.pageIdx)
            }

            is TypingEventPayload.ZhCorrect -> {
                w.field("action", p.action)
                w.field("wrongCode", p.wrongCode)
                w.field("rightText", p.rightText)
                w.field("rejectedText", p.rejectedText)
            }

            is TypingEventPayload.EnEvent -> {
                w.field("action", p.action)
                w.field("raw", p.raw)
                w.field("target", p.target)
                w.field("sep", p.sep)
                w.field("rule", p.rule)
                w.beginArrayField("topCands")
                for (cand in p.topCands) {
                    w.beginObject()
                    w.field("t", cand.t)
                    w.field("score", cand.score)
                    w.field("kind", cand.kind)
                    w.endObject()
                }
                w.endArray()
                w.field("waitMs", p.waitMs)
                w.field("outcome", p.outcome)
            }

            is TypingEventPayload.Commit -> {
                w.field("origin", p.origin)
                w.field("text", TypingAnalyticsJson.truncateText(p.text, MAX_COMMIT_TEXT_LENGTH))
                w.field("len", p.len)
                if (p.doubleSpaceGapMs != null) {
                    w.field("doubleSpaceGapMs", p.doubleSpaceGapMs)
                }
                if (p.doubleSpaceResult != null) {
                    w.field("doubleSpaceResult", p.doubleSpaceResult)
                }
            }

            is TypingEventPayload.SessionEnd -> {
                w.field("durationMs", p.durationMs)
                w.field("keyCount", p.keyCount)
                w.field("deleteCount", p.deleteCount)
                w.field("deleteRate", p.deleteRate)
                w.field("autoCorrectCount", p.autoCorrectCount)
                w.field("undoCorrectCount", p.undoCorrectCount)
                w.field("avgZhPickIdx", p.avgZhPickIdx)
                w.field("zhPickCount", p.zhPickCount)
                w.field("zhFirstPickCount", p.zhFirstPickCount)
                w.field("zhPagedPickCount", p.zhPagedPickCount)
            }
        }
        w.endObject()
    }
}

/**
 * 本地记录器运行状态与磁盘统计快照。
 */
data class TypingAnalyticsStats(
    val eventCount: Long,
    val diskBytes: Long,
    val fileCount: Int,
    val oldestDate: String?,
    val newestDate: String?,
    val droppedEvents: Long,
    val pausedLowSpace: Boolean,
    val enabled: Boolean,
    val limit: TypingAnalyticsLimit,
    val usableBytes: Long,
)

/**
 * 纯 Kotlin、零外部依赖的轻量 JSON 序列化与解析工具，保证 JVM 与 Android 行为 100% 一致。
 */
internal object TypingAnalyticsJson {
    private const val HEX_DIGITS = "0123456789abcdef"

    /**
     * 安全截断文本到最多 [maxChars] 个 UTF-16 字符，避免截断代理项对。
     */
    fun truncateText(text: String, maxChars: Int): String {
        if (maxChars <= 0) return ""
        if (text.length <= maxChars) return text
        val end = if (Character.isHighSurrogate(text[maxChars - 1])) maxChars - 1 else maxChars
        return text.substring(0, end)
    }

    /**
     * 追加转义后的 JSON 字符串（包含前后双引号）。
     */
    fun appendQuotedString(sb: StringBuilder, value: String) {
        sb.append('"')
        for (i in value.indices) {
            val ch = value[i]
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\u2028' -> sb.append("\\u2028")
                '\u2029' -> sb.append("\\u2029")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u00")
                        sb.append(HEX_DIGITS[(ch.code ushr 4) and 0xF])
                        sb.append(HEX_DIGITS[ch.code and 0xF])
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    fun formatFloat(value: Float): String {
        if (!value.isFinite()) return "0"
        val rounded = Math.round(value.toDouble() * 10000.0) / 10000.0
        return trimDecimal(rounded)
    }

    fun formatDouble(value: Double): String {
        if (!value.isFinite()) return "0"
        val rounded = Math.round(value * 1_000_000.0) / 1_000_000.0
        return trimDecimal(rounded)
    }

    private fun trimDecimal(value: Double): String {
        if (value == 0.0) return "0"
        val longVal = value.toLong()
        if (value == longVal.toDouble()) return longVal.toString()
        val text = String.format(Locale.ROOT, "%.6f", value)
        var end = text.length
        while (end > 0 && text[end - 1] == '0') end--
        if (end > 0 && text[end - 1] == '.') end--
        return text.substring(0, end)
    }

    /**
     * 轻量流式 JSON 写出器（支持紧凑单行和缩进美化模式）。
     */
    class Writer(
        private val sb: StringBuilder = StringBuilder(256),
        private val pretty: Boolean = false,
    ) {
        private val needsComma = ArrayDeque<Boolean>()
        private var depth = 0

        fun beginObject(): Writer {
            prepareValue()
            sb.append('{')
            depth++
            needsComma.addLast(false)
            return this
        }

        fun endObject(): Writer {
            val hasItems = needsComma.removeLast()
            depth--
            if (pretty && hasItems) appendIndent()
            sb.append('}')
            return this
        }

        fun beginArray(): Writer {
            prepareValue()
            sb.append('[')
            depth++
            needsComma.addLast(false)
            return this
        }

        fun endArray(): Writer {
            val hasItems = needsComma.removeLast()
            depth--
            if (pretty && hasItems) appendIndent()
            sb.append(']')
            return this
        }

        fun beginObjectField(name: String): Writer {
            writeFieldName(name)
            sb.append('{')
            depth++
            needsComma.addLast(false)
            return this
        }

        fun beginArrayField(name: String): Writer {
            writeFieldName(name)
            sb.append('[')
            depth++
            needsComma.addLast(false)
            return this
        }

        fun field(name: String, value: String?): Writer {
            writeFieldName(name)
            if (value == null) sb.append("null") else appendQuotedString(sb, value)
            return this
        }

        fun field(name: String, value: Int): Writer {
            writeFieldName(name)
            sb.append(value)
            return this
        }

        fun field(name: String, value: Long): Writer {
            writeFieldName(name)
            sb.append(value)
            return this
        }

        fun field(name: String, value: Float): Writer {
            writeFieldName(name)
            sb.append(formatFloat(value))
            return this
        }

        fun field(name: String, value: Double): Writer {
            writeFieldName(name)
            sb.append(formatDouble(value))
            return this
        }

        fun field(name: String, value: Boolean): Writer {
            writeFieldName(name)
            sb.append(value)
            return this
        }

        fun value(value: String?): Writer {
            prepareValue()
            if (value == null) sb.append("null") else appendQuotedString(sb, value)
            return this
        }

        private fun writeFieldName(name: String) {
            prepareValue()
            appendQuotedString(sb, name)
            sb.append(if (pretty) ": " else ":")
        }

        private fun prepareValue() {
            if (needsComma.isEmpty()) return
            val hadPrev = needsComma.removeLast()
            if (hadPrev) sb.append(',')
            needsComma.addLast(true)
            if (pretty) appendIndent()
        }

        private fun appendIndent() {
            sb.append('\n')
            repeat(depth) { sb.append("  ") }
        }

        override fun toString(): String = sb.toString()
    }

    /**
     * 将单行 JSON 对象解析为 `Map<String, Any?>`；格式非法时返回 `null`。
     */
    fun parseObject(json: String): Map<String, Any?>? {
        val parser = Parser(json)
        return try {
            parser.skipWhitespace()
            val obj = parser.readObject() ?: return null
            parser.skipWhitespace()
            if (!parser.isAtEnd()) null else obj
        } catch (_: RuntimeException) {
            null
        }
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length) {
                when (text[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }

        fun readObject(): Map<String, Any?>? {
            if (pos >= text.length || text[pos] != '{') return null
            pos++
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readString() ?: return null
                skipWhitespace()
                if (pos >= text.length || text[pos] != ':') return null
                pos++
                skipWhitespace()
                val value = readValue()
                map[key] = value
                skipWhitespace()
                if (pos >= text.length) return null
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> return null
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // skip '['
            skipWhitespace()
            val list = ArrayList<Any?>()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                skipWhitespace()
                list.add(readValue())
                skipWhitespace()
                if (pos >= text.length) throw IllegalArgumentException("Unterminated array")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Invalid array separator")
                }
            }
        }

        private fun readValue(): Any? {
            if (pos >= text.length) throw IllegalArgumentException("Unexpected end of JSON")
            return when (text[pos]) {
                '"' -> readString() ?: throw IllegalArgumentException("Invalid string")
                '{' -> readObject() ?: throw IllegalArgumentException("Invalid object")
                '[' -> readArray()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected character: ${text[pos]}")
            }
        }

        private fun readLiteral(expected: String, result: Any?): Any? {
            if (text.regionMatches(pos, expected, 0, expected.length)) {
                pos += expected.length
                return result
            }
            throw IllegalArgumentException("Expected $expected")
        }

        private fun readString(): String? {
            if (pos >= text.length || text[pos] != '"') return null
            pos++
            val sb = StringBuilder()
            while (pos < text.length) {
                val ch = text[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= text.length) return null
                    when (val esc = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) return null
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16) ?: return null
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> return null
                    }
                } else if (ch.code < 0x20) {
                    return null
                } else {
                    sb.append(ch)
                }
            }
            return null
        }

        private fun readNumber(): Number {
            val start = pos
            var isFloating = false
            if (text[pos] == '-') pos++
            if (pos >= text.length) throw IllegalArgumentException("Invalid number")
            if (text[pos] == '0') {
                pos++
            } else if (text[pos] in '1'..'9') {
                while (pos < text.length && text[pos] in '0'..'9') pos++
            } else {
                throw IllegalArgumentException("Invalid number")
            }
            if (pos < text.length && text[pos] == '.') {
                isFloating = true
                pos++
                if (pos >= text.length || text[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction")
                }
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isFloating = true
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                if (pos >= text.length || text[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent")
                }
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            val token = text.substring(start, pos)
            return if (isFloating) {
                token.toDouble()
            } else {
                token.toLongOrNull() ?: token.toDouble()
            }
        }
    }
}
