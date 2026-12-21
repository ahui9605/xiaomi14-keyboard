package com.kingzcheung.xime.correction

import android.content.Context
import android.util.Log
import androidx.compose.ui.geometry.Rect
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 按键几何调试日志（默认关闭）。不写入按键字符、输入编码、方案名、候选、预编辑和上屏原文。
 * 坐标仍可能反映输入习惯，日志仅写本机。
 */
object KeyTapLogger {
    private const val TAG = "KeyTapLogger"
    internal const val LEGACY_LOG_NAME = "key_tap.jsonl"
    private const val FILE_NAME = "logs/key_tap_v3.jsonl"
    private const val VERSION = 3
    private const val MAX_BYTES = 32L * 1024 * 1024
    private const val KEEP_LINES_ON_TRIM = 200_000
    private const val MAX_CANDIDATES = 8

    /** 开关（由设置同步，见 XimeApplication / DeveloperScreen）。 */
    @Volatile
    var enabled: Boolean = false

    @Volatile
    var sensitiveInput: Boolean = false

    @Volatile
    private var legacyLogRemoved: Boolean = false

    /** 当前方案 id 仅用于邻键纠错，不写入日志。 */
    @Volatile
    var schemaProvider: (() -> String)? = null

    /** 当前键盘矩形（root px），由 KeyboardLayout 上报。 */
    @Volatile
    var keyboardBounds: Rect = Rect(0f, 0f, 0f, 0f)

    // 26 键真实几何（x/y 与 w/h，各 52 个 float，按键盘矩形归一化）
    private val keyCenters = FloatArray(52) { Float.NaN }
    private val keySizes = FloatArray(52) { Float.NaN }
    private val keySeen = BooleanArray(26)
    private var geometryCount = 0
    @Volatile
    private var geometryReady = false

    private var logFile: File? = null
    private val seq = AtomicLong(0)

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "KeyTapLog").apply { isDaemon = true }
    }

    /** 屏幕密度（dpi），Gboard 仿版把 px 换算成 mm 时使用。 */
    @Volatile
    private var densityDpi: Float = 0f

    @Synchronized
    fun init(context: Context) {
        legacyLogRemoved = removeLegacyLog(context.filesDir)
        if (!legacyLogRemoved) {
            Log.w(TAG, "Could not remove legacy key tap log; disabling logging")
        }
        if (logFile != null) return
        logFile = File(context.filesDir, FILE_NAME)
        densityDpi = context.resources.displayMetrics.densityDpi.toFloat()
    }

    // 新旧日志使用不同文件，删除失败时也绝不继续向旧日志追加。
    internal fun removeLegacyLog(filesDir: File): Boolean = runCatching {
        val legacy = File(filesDir, "logs/$LEGACY_LOG_NAME")
        !legacy.exists() || legacy.delete() || !legacy.exists()
    }.getOrDefault(false)

    /** 键盘布局完成后上报单键几何；只收 a..z 字母键。 */
    fun recordKeyGeometry(key: String, bounds: Rect) {
        if (key.length != 1) return
        val ch = key[0].lowercaseChar()
        if (ch !in 'a'..'z') return
        val kb = keyboardBounds
        if (kb.width <= 0f || kb.height <= 0f || bounds.width <= 0f || bounds.height <= 0f) return
        val idx = ch - 'a'
        val nx = (bounds.center.x - kb.left) / kb.width
        val ny = (bounds.center.y - kb.top) / kb.height
        val nw = bounds.width / kb.width
        val nh = bounds.height / kb.height
        if (keyCenters[idx * 2] == nx && keyCenters[idx * 2 + 1] == ny &&
            keySizes[idx * 2] == nw && keySizes[idx * 2 + 1] == nh
        ) return
        keyCenters[idx * 2] = nx
        keyCenters[idx * 2 + 1] = ny
        keySizes[idx * 2] = nw
        keySizes[idx * 2 + 1] = nh
        if (!keySeen[idx]) {
            keySeen[idx] = true
            geometryCount++
        }
        geometryReady = true
        if (CorrectionPriors.enabled) pushKeyGeometry()
    }

    /** 把已收集的 26 键几何送给 native 与 Gboard 仿版（纠错开启时调用）。 */
    fun pushKeyGeometry() {
        // 缺键时不要用半张真实表混静态表，等 26 键齐全再切
        if (!geometryReady || geometryCount < 26) return
        Log.i(TAG, "pushKeyGeometry: 26 keys")
        runCatching { CorrectionNative.setKeyGeometry(keyCenters, keySizes) }
        // Gboard 仿版需要 px 量纲的绝对几何来算高斯热区：
        // 归一化值乘以键盘矩形即可还原，屏幕密度用于 px -> mm 换算。
        runCatching {
            val kb = keyboardBounds
            if (kb.width <= 0f || kb.height <= 0f) return@runCatching
            val geos = HashMap<Char, SpatialTapModel.KeyGeometry>(26)
            for (i in 0 until 26) {
                val w = keySizes[i * 2] * kb.width
                val h = keySizes[i * 2 + 1] * kb.height
                if (w <= 0f || h <= 0f) continue
                val cx = kb.left + keyCenters[i * 2] * kb.width
                val cy = kb.top + keyCenters[i * 2 + 1] * kb.height
                geos[(97 + i).toChar()] = SpatialTapModel.KeyGeometry(cx, cy, w, h)
            }
            if (geos.size == 26) {
                CorrectionPriors.setKeyGeometry(geos, densityDpi)
            }
        }
    }

    /** 记录一次按键（几何）。仅在 [enabled] 时写盘，异常全部吞掉（采集不得影响输入）。 */
    fun recordTap(
        key: String,
        localX: Float,
        localY: Float,
        buttonBounds: Rect,
        density: Float,
    ) {
        val kb = keyboardBounds
        recordKeyGeometry(key, buttonBounds)
        if (enabled && legacyLogRemoved && !sensitiveInput) {
            write("tap") {
                put("lx", localX)
                put("ly", localY)
                put("bl", buttonBounds.left)
                put("bt", buttonBounds.top)
                put("bw", buttonBounds.width)
                put("bh", buttonBounds.height)
                put("kl", kb.left)
                put("kt", kb.top)
                put("kw", kb.width)
                put("kh", kb.height)
                put("d", density)
            }
        }
        // 邻键纠错（librime 插件版）：把按键几何作为先验送入插件（off 用同口径）
        if (CorrectionPriors.enabled && !sensitiveInput && key.length == 1) {
            val ch = key[0].lowercaseChar()
            if (ch in 'a'..'z') {
                val hasGeom = kb.width > 0f && kb.height > 0f &&
                    buttonBounds.width > 0f && buttonBounds.height > 0f
                val offX = if (hasGeom) (localX - buttonBounds.width / 2f) / buttonBounds.width else null
                val offY = if (hasGeom) (localY - buttonBounds.height / 2f) / buttonBounds.height else null
                CorrectionPriors.onTapLetter(
                    pressedIdx = ch - 'a',
                    offXValue = offX,
                    offYValue = offY,
                    schema = runCatching { schemaProvider?.invoke() ?: "" }.getOrDefault(""),
                )
            }
        }
    }

    fun recordComposition(committedLength: Int, ascii: Boolean, corrections: List<Boolean>) {
        if (!enabled || !legacyLogRemoved || sensitiveInput) return
        write("cmp") { compositionFields(committedLength, ascii, corrections) }
    }

    internal fun JsonObjectBuilder.compositionFields(
        committedLength: Int, ascii: Boolean, corrections: List<Boolean>,
    ) {
        put("cl", committedLength)
        put("a", ascii)
        put("c", buildJsonArray {
            corrections.take(MAX_CANDIDATES).forEachIndexed { index, isCorrection ->
                add(buildJsonObject {
                    put("i", index)
                    put("corr", isCorrection)
                })
            }
        })
    }

    fun recordDelete(inputLength: Int, pendingEnglishLength: Int) {
        if (!enabled || !legacyLogRemoved || sensitiveInput) return
        write("del") {
            put("n", inputLength)
            put("pl", pendingEnglishLength)
        }
    }

    fun recordCommit(text: String, isPaste: Boolean) {
        val length = text.length
        if (!enabled || !legacyLogRemoved || sensitiveInput || length == 0) return
        write("commit") {
            put("n", length)
            put("p", isPaste)
        }
    }

    private fun write(event: String, block: JsonObjectBuilder.() -> Unit) {
        val f = logFile ?: return
        val now = System.currentTimeMillis()
        val s = seq.incrementAndGet()
        executor.execute {
            try {
                val json = buildJsonObject {
                    put("v", VERSION)
                    put("e", event)
                    put("seq", s)
                    put("t", now)
                    block()
                }.toString()
                appendBounded(f, json)
            } catch (e: Exception) {
                Log.e(TAG, "write $event failed", e)
            }
        }
    }

    private fun appendBounded(file: File, line: String) {
        file.parentFile?.mkdirs()
        file.appendText(line + "\n")
        if (file.length() > MAX_BYTES) {
            val kept = file.readLines().takeLast(KEEP_LINES_ON_TRIM)
            file.writeText(kept.joinToString("\n") + "\n")
        }
    }
}
