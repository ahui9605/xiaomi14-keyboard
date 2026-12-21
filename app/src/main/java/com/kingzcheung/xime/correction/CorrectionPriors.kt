package com.kingzcheung.xime.correction

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.content.Context
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

// 以一格的百分之一容纳整数像素取整误差，物理键心不减去用户偏移。
internal fun preservePhysicalCenter(schema: String, x: Float, y: Float): Boolean =
    schema == "rime_ice" && abs(x) <= .01f && abs(y) <= .01f

/** 把按键线程上的原始触点与 Rime 编码对齐，向原生纠错引擎推送校准后的残差。 */
object CorrectionPriors {
    private const val TAG = "CorrectionPriors"
    private const val MAX_TAPS = 12
    private const val ICE_MAX_TAPS = 48
    /** 配置缺失时的兜底（xime.yaml correction.schemas 正常都有，防旧 APK/解析失败）。 */
    private val SCHEMAS_FALLBACK = setOf("wubi86", "wubi86_pinyin", "rime_ice")

    private const val STATE_FILE = "corrector/personal_offset.json"
    private const val PERSIST_MIN_MS = 60_000L
    private var appContext: Context? = null
    private val window = CorrectionTapWindow()
    private var schemaId = ""
    private var pendingTap: CorrectionTap? = null
    private var offsets = PersonalOffsets()
    private var stateLoaded = false
    private var lastPersistAt = 0L
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "PersonalOffsets").apply { isDaemon = true } }

    // ── Gboard 仿版：真实键几何（px，键盘局部坐标）──
    // 由键盘布局在几何就绪时写入；为空时 Gboard 模式自动回退到原版行为。
    @Volatile
    private var keyGeometries: Map<Char, SpatialTapModel.KeyGeometry> = emptyMap()

    @Volatile
    private var densityDpi: Float = 0f

    /** 当前纠错引擎：0=原版（Xime），1=Gboard 仿版；启动时由偏好覆盖。 */
    @Volatile
    var engine: Int = 1

    /** 记录/更新 26 键真实几何（Gboard 仿版用）。 */
    fun setKeyGeometry(geometries: Map<Char, SpatialTapModel.KeyGeometry>, dpi: Float) {
        keyGeometries = geometries
        densityDpi = dpi
    }

    /** native 侧是否曾被成功启用。关闭态下所有 JNI 调用必须短路：
     *  CorrectionNative 的 loaded 是 lazy 的，任何访问都会触发 rime_jni 的
     *  dlopen——开关关闭的用户不该在冷启动/每次退格时代价这笔加载。 */
    @Volatile
    private var nativeActive = false

    /** 最近一次推送状态（供设置页/日志诊断）。 */
    @Volatile
    var lastPush: String = tr(R.string.s_weichushihua)

    @Volatile
    @set:Synchronized
    var enabled: Boolean = true
        set(value) {
            field = value
            if (value) {
                val ok = ensureLoaded()
                lastPush = if (ok) tr(R.string.s_yiqiyong_dengdaianjian) else tr(R.string.s_qiyongshibai_moxing_mabiaobukeyong)
                if (ok) KeyTapLogger.pushKeyGeometry()
                FileLogger.i(TAG, "enabled=$ok ctx=${appContext != null}")
            } else {
                if (nativeActive) {
                    CorrectionNative.setEnabled(false)
                    CorrectionNative.clearTaps()
                    nativeActive = false
                }
                clear()
                lastPush = tr(R.string.s_yiguanbi)
                FileLogger.i(TAG, "disabled")
            }
        }

    fun init(context: Context) {
        appContext = context.applicationContext
        FileLogger.i(TAG, "init")
    }

    /**
     * 该方案是否启用纠错（xime.yaml / xime.custom.yaml 的 correction.schemas 声明）。
     * 供按键先验门与 schema 补丁注入（RimeEngine）共用，保证两路口径一致。
     */
    fun isCorrectionSchema(schemaId: String): Boolean {
        val ctx = appContext ?: return false
        val id = schemaId.trim()
        val schemas = KeysConfigHelper.correctionSchemas(ctx)

        // 显式白名单优先（形码等需要补 weight 列的方案在此声明）
        if (id in schemas.ifEmpty { SCHEMAS_FALLBACK }) return true

        // 通解：凡是「按键字母 = 输入串」的方案都启用纠错。
        // native 侧 TapsFor 只要求最近 N 次按键字母与 Rime 输入串尾部一致，
        // 与方案的拼写运算无关——双拼/雾凇/自然码敲的都是字母键，同样能对齐。
        // 因此按 schema 的 speller/alphabet 自动识别，用户无需手改 xime.yaml。
        return isLetterInputSchema(ctx, id)
    }

    /** schema 字母表缓存：id -> 是否纯字母输入方案。 */
    private val letterSchemaCache = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    private var letterCacheStamp: Long = -1L

    private fun isLetterInputSchema(ctx: Context, schemaId: String): Boolean {
        // 部署产物变更后让缓存失效，新装方案无需重启即可生效
        val stamp = runCatching {
            java.io.File(ctx.filesDir, "rime/build").lastModified()
        }.getOrDefault(0L)
        if (stamp != letterCacheStamp) {
            letterCacheStamp = stamp
            letterSchemaCache.clear()
        }
        letterSchemaCache[schemaId]?.let { return it }

        val letterOnly = runCatching {
            val alphabet = RimeEngine.getInstance()
                .getSchemaString(schemaId, "speller/alphabet")
                .orEmpty()
            // 纯字母：含 a-z，且不含 0-9（排除九键型方案）
            alphabet.any { it in 'a'..'z' } && alphabet.none { it in '0'..'9' }
        }.getOrDefault(false)

        letterSchemaCache[schemaId] = letterOnly
        return letterOnly
    }

    @Synchronized
    fun ensureLoaded(): Boolean {
        val ctx = appContext ?: run {
            FileLogger.e(TAG, "no context")
            return false
        }
        val modelPath = CorrectionNative.ensureChannelModel(ctx)
        // 插件内部日志写进应用日志目录（文件名前缀 kime_ 便于 FileLogger 轮转管理）
        CorrectionNative.setLogFile(FileLogger.correctionSinkPath())
        if (modelPath == null) {
            FileLogger.e(TAG, "channel model unavailable")
            return false
        }
        if (!stateLoaded) {
            val file = File(ctx.filesDir, STATE_FILE)
            try {
                if (file.exists()) offsets = PersonalOffsets.restore(file.readText())
                stateLoaded = true
            } catch (e: Exception) {
                FileLogger.i(TAG, "offset state unavailable: ${e.message}")
            }
        }
        // 语言分与出词均来自各方案自己的 rime 词典（wubi86 词典已补 weight 列），
        // 无独立码表资产。
        FileLogger.i(TAG, "channel=$modelPath")
        CorrectionNative.setModelPaths(modelPath)
        CorrectionNative.setEnabled(true)
        nativeActive = true
        return true
    }

    /** 仅在编辑器确认上屏、候选通过原码校验后调用。 */
    @Synchronized
    internal fun learnConfirmed(taps: List<CorrectionTap>) {
        if (!enabled || KeyTapLogger.sensitiveInput || !offsets.learn(taps)) return
        val ctx = appContext ?: return
        val now = System.currentTimeMillis()
        if (!stateLoaded || now - lastPersistAt < PERSIST_MIN_MS) return
        lastPersistAt = now
        val snapshot = offsets.snapshot()
        writer.execute {
            try {
                val file = File(ctx.filesDir, STATE_FILE)
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, file.name + ".tmp")
                temp.writeText(snapshot.toString())
                check(temp.renameTo(file))
            } catch (e: Exception) {
                FileLogger.i(TAG, "persist offset state failed: ${e.message}")
            }
        }
    }

    private fun round2(v: Float): Double = Math.round(v * 10000.0) / 10000.0

    /**
     * 启动自检：确认生效的 schema 里确实挂上了 correction_translator。
     * 这是"插件是否真的参与合成"的硬证据（读的是合并 custom.yaml 后的最终配置），
     * 因为 librime 内部日志在部分 ROM 上不可观测。
     */
    fun selfCheck(schemaId: String) {
        try {
            val translators = RimeEngine.getInstance().getSchemaTranslators(schemaId)
            val has = translators.any { it.startsWith("correction_translator") }
            FileLogger.i(TAG, "selfCheck schema=$schemaId translators=$translators => correction=$has")
        } catch (e: Throwable) {
            FileLogger.e(TAG, "selfCheck failed: ${e.message}")
        }
    }

    /** 幂等注入 schema 补丁；返回 true 表示刚写入（需要重新部署）。 */
    fun ensureSchemaPatch(schema: String, userDataDir: String): Boolean {
        val written = CorrectionNative.ensureSchemaPatch(schema, userDataDir)
        if (written) FileLogger.i(TAG, "injected patch into $schema.custom.yaml")
        return written
    }

    /** 点击与路由同步发生，先绑定本次触点，排队期间不改动上一键的原生先验。 */
    @Synchronized
    fun onTapLetter(pressedIdx: Int, offXValue: Float?, offYValue: Float?, schema: String) {
        pendingTap = null
        if (!enabled || KeyTapLogger.sensitiveInput || pressedIdx !in 0..25 || !isCorrectionSchema(schema)) return
        pendingTap = CorrectionTap('a' + pressedIdx, offXValue ?: Float.NaN, offYValue ?: Float.NaN)
    }

    @Synchronized
    internal fun takeTap(key: String): CorrectionTap? {
        val tap = pendingTap
        pendingTap = null
        return tap?.takeIf { it.letter == key.singleOrNull()?.lowercaseChar() }
    }

    @Synchronized
    internal fun prepareInsert(schema: String, input: String, index: Int, letter: Char, tap: CorrectionTap?) {
        if (!enabled || KeyTapLogger.sensitiveInput) return
        if (schemaId != schema && schemaId.isNotEmpty()) clear()
        if (tap == null && window.taps.isEmpty()) return
        schemaId = schema
        window.insert(input, index, letter, tap)
        push(index)
    }

    @Synchronized
    internal fun onDeleteAt(input: String, index: Int = input.lastIndex) {
        if (!enabled || KeyTapLogger.sensitiveInput || window.taps.isEmpty()) return
        window.delete(input, index)
        push()
    }

    private fun push(inserted: Int = -1) {
        if (!nativeActive) return
        val taps = window.taps
        val limit = if (schemaId == "rime_ice") ICE_MAX_TAPS else MAX_TAPS
        val n = minOf(limit, taps.size)
        lastSpatialHint = ""
        if (n == 0) {
            CorrectionNative.clearTaps()
            return
        }
        val start = taps.size - n
        val letters = ByteArray(n)
        val ox = FloatArray(n)
        val oy = FloatArray(n)
        for (i in 0 until n) {
            val tap = taps[start + i]
            val residual = offsets.residual(schemaId, tap)
            letters[i] = tap.letter.code.toByte()
            ox[i] = residual.x
            oy[i] = residual.y
        }
        val rows = spatialRows(schemaId, engine, letters, ox, oy, keyGeometries, densityDpi)
        if (rows.isEmpty()) {
            CorrectionNative.setTaps(letters, ox, oy)
        } else {
            lastSpatialHint = rows.getOrNull(inserted - start).orEmpty()
                .joinToString(",") { "${it.letter}:${round2(it.logProbability)}" }
            val maxCand = 6
            val cl = ByteArray(n * maxCand)
            val cs = FloatArray(n * maxCand)
            val cc = IntArray(n)
            for ((pos, spatial) in rows.withIndex()) {
                cc[pos] = minOf(spatial.size, maxCand)
                for (k in 0 until cc[pos]) {
                    cl[pos * maxCand + k] = spatial[k].letter.code.toByte()
                    cs[pos * maxCand + k] = spatial[k].logProbability
                }
            }
            CorrectionNative.setTapsEx(letters, ox, oy, cl, cs, cc, maxCand)
        }
        lastPush = tr(R.string.s_yituisong_code_off, "${n}位", "")
    }

    /** 最近一次空间候选（Gboard 仿版诊断用）。 */
    @Volatile
    var lastSpatialHint: String = ""

    /** JNI 每次替换整窗。旧信道逐位读取空间候选，雾凇只读取残差。 */
    internal fun spatialRows(
        schema: String, engine: Int, letters: ByteArray, ox: FloatArray, oy: FloatArray,
        geos: Map<Char, SpatialTapModel.KeyGeometry>, dpi: Float,
    ): List<List<SpatialTapModel.SpatialCandidate>> {
        if (schema == "rime_ice" || engine != 1 || geos.isEmpty() || !dpi.isFinite() || dpi <= 0f) {
            return emptyList()
        }
        return List(letters.size) { i ->
            if (!ox[i].isFinite() || !oy[i].isFinite()) return@List emptyList()
            val geo = geos[letters[i].toInt().toChar()] ?: return@List emptyList()
            val touchX = geo.centerXPx + ox[i] * geo.widthPx
            val touchY = geo.centerYPx + oy[i] * geo.heightPx
            SpatialTapModel.candidates(touchX, touchY, geos, dpi)
        }.takeIf { rows -> rows.any { it.isNotEmpty() } }.orEmpty()
    }

    @Synchronized
    fun clear() {
        pendingTap = null
        schemaId = ""
        lastSpatialHint = ""
        window.clear()
        if (nativeActive) CorrectionNative.clearTaps()
    }

    /** 仅在窗口发生变化时重推。 */
    @Synchronized
    fun syncWithComposition(inputText: String, partialCommit: Boolean = false, hasCorrection: Boolean = false) {
        if (!enabled || schemaId.isEmpty()) return
        if (inputText.isEmpty() || KeyTapLogger.sensitiveInput) {
            clear()
        } else if (window.sync(inputText, partialCommit, hasCorrection)) {
            push()
        }
    }

    @Synchronized
    internal fun matchesInput(schema: String, code: String): Boolean =
        enabled && !KeyTapLogger.sensitiveInput && schemaId == schema && code.isNotEmpty() &&
            window.taps.size == code.length && window.taps.indices.all { window.taps[it].letter == code[it] }

    @Synchronized
    internal fun cleanTaps(code: String): List<CorrectionTap> =
        if (enabled && !KeyTapLogger.sensitiveInput) window.cleanTaps(code) else emptyList()

    @Synchronized
    internal fun tier2Alternatives(code: String): List<String> =
        if (enabled && nativeActive && schemaId == "rime_ice" && code.isNotEmpty() && !KeyTapLogger.sensitiveInput) {
            CorrectionNative.getTier2Alternatives(code)
        } else {
            emptyList()
        }
}
