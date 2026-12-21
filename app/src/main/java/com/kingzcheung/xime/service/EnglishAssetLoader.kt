package com.kingzcheung.xime.service

import android.content.Context
import com.android.inputmethod.keyboard.ProximityInfo
import com.android.inputmethod.latin.BinaryDictionary
import com.kingzcheung.xime.correction.english.ApostropheMode
import com.kingzcheung.xime.correction.english.ApostrophePolicy
import com.kingzcheung.xime.correction.english.Geometry
import com.kingzcheung.xime.correction.english.Query
import com.kingzcheung.xime.service.english.HeliEngine
import com.kingzcheung.xime.service.english.HeliNative
import com.kingzcheung.xime.service.english.XimeKeyboardGeometry
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * 英文纠错资源加载（BRO-467，自写；方案 §7.2）。
 *
 * 顺序：读 heli_manifest_v1.json → 检查上次初始化有没有中途死掉 → 词典从 assets 流式解压到
 * noBackupFilesDir/english/<sha256>/，核长度、哈希后原子改名（已有缓存也重核）→ 核库（ABI、长度、SHA-256）
 * 并加载一次 → 打开、核格式 202 和头部 main:en_us / en_US / 54 → 建邻键表 → 试查一次。
 * 任何一步不过都返回 null，调用方退回不纠错；只记原因码 [lastFailure]，不记输入内容。
 *
 * 原生库致命崩溃 Kotlin 接不住：从加载原生库开始到试查结束（只包原生那几步，不包解压和算哈希），以及
 * 键位变了重建邻键表时，写「未完成」标记（安装版本 + 连续次数），成功或普通失败后删掉。只有同一个安装
 * 版本**连续 [MAX_UNFINISHED] 次**没走完才停用（一次被系统杀进程不算），装新包（lastUpdateTime 变了）
 * 自动清零；第 ④ 阶段的设置开关关了再开时调 [resetCrashGuard] 也能恢复。
 *
 * 不是线程安全的；由 [EnglishCorrectionController] 的串行执行器调用，返回的引擎也只在那里用。
 */
class EnglishAssetLoader internal constructor(
    private val context: Context,
    private val manifestJson: String?,
) {
    constructor(context: Context) : this(context, null)

    // 服务构造时 applicationContext 还没挂上，用到时再取。
    private val app: Context by lazy { context.applicationContext ?: context }
    @Volatile var lastFailure: String? = null
        private set

    private var verifiedDict: File? = null
    private var installTag: String? = null

    suspend fun openEngine(layout: Geometry): HeliEngine? = open(layout)

    private fun open(layout: Geometry): HeliEngine? {
        val manifest = runCatching { readManifest() }.getOrElse { return fail("manifest") }
        val root = File(app.noBackupFilesDir, "english")
        root.mkdirs()
        val marker = File(root, MARKER_NAME)
        val tag = runCatching {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            "${info.lastUpdateTime}:${manifest.optInt("manifestVersion")}"
        }.getOrDefault("unknown")
        installTag = tag
        if (unfinishedCount(marker, tag) >= MAX_UNFINISHED) return fail("previous_init_crashed")
        // 纯 Java 的一步（解压、核长度和哈希）放在标记外面。
        val d = runCatching { manifest.getJSONObject("dict") }.getOrElse { return fail("manifest") }
        val file = runCatching { ensureDict(root, d) }.getOrElse { return fail("dict_exception") }
            ?: return fail(lastFailure ?: "dict")
        beginNative(marker, tag)
        var dict: BinaryDictionary? = null
        var proximity: ProximityInfo? = null
        var engine: HeliEngine? = null
        try {
            val libs = manifest.getJSONObject("libs").let { o ->
                o.keys().asSequence().associateWith { abi ->
                    val l = o.getJSONObject(abi)
                    HeliNative.LibSpec(l.getString("entry"), l.getLong("length"), l.getString("sha256"))
                }
            }
            if (!HeliNative.loadVerified(app, libs)) {
                return failAndClear(marker, "lib:${HeliNative.failure}")
            }
            dict = BinaryDictionary(file.absolutePath, 0, file.length(), false, Locale.US, false)
            if (!dict.isValidDictionary) return failAndClear(marker, "dict_open")
            if (dict.formatVersion != d.getInt("formatVersion")) return failAndClear(marker, "dict_format")
            if (dict.isCorrupted) return failAndClear(marker, "dict_corrupted")
            val header = dict.headerAttributes.associate { it[0] to it[1] }
            if (header["dictionary"] != d.getString("dictionary") ||
                header["locale"] != d.getString("locale") ||
                header["version"] != d.getString("version")
            ) return failAndClear(marker, "dict_header")
            val prox = XimeKeyboardGeometry.buildProximityInfo(layout)
            proximity = prox
            if (prox.nativeProximityInfo == 0L) return failAndClear(marker, "proximity")
            engine = HeliEngine(dict, prox, layout)
            // 试查一次：键中心、句首、独立会话号，不进显示。
            val probe = Query(
                session = -1, wordId = -1, revision = 0, raw = "teh", geometryId = layout.id,
                taps = emptyList(), sentenceStart = true, protectedToken = false, previousWord = null,
                rejected = false, autoEnabled = false, emojiEnabled = false,
                apostrophes = ApostrophePolicy(ApostropheMode.AUTO, ApostropheMode.AUTO),
            )
            val batch = engine.query(probe, System.nanoTime() + PROBE_BUDGET_NANOS) { false }
            if (batch == null || batch.items.isEmpty()) return failAndClear(marker, "probe")
            runCatching { marker.delete() }
            lastFailure = null
            return engine.also { engine = null; dict = null; proximity = null }
        } catch (t: Throwable) {
            return failAndClear(marker, "exception:${t.javaClass.simpleName}")
        } finally {
            // 没成功交出去的都在这里释放：引擎建好了由它关库和邻键表，没建好（含构造时抛异常）就分别释放。
            val e = engine
            if (e != null) {
                runCatching { e.close() }
            } else {
                runCatching { proximity?.release() }
                runCatching { dict?.close() }
            }
        }
    }

    /**
     * 键位变了：只给 [engine] 换邻键表，词典不重开（转屏、调高度不再整套重载）。也是原生调用，照样包标记。
     * 失败返回 false（新表已释放，旧引擎原样可关），原因记在 [lastFailure]。
     */
    fun rebuildProximity(engine: HeliEngine, layout: Geometry): Boolean {
        val tag = installTag ?: return false.also { lastFailure = "rebuild_without_open" }
        val marker = File(File(app.noBackupFilesDir, "english"), MARKER_NAME)
        if (unfinishedCount(marker, tag) >= MAX_UNFINISHED) {
            lastFailure = "previous_init_crashed"
            return false
        }
        beginNative(marker, tag)
        var prox: ProximityInfo? = null
        try {
            prox = XimeKeyboardGeometry.buildProximityInfo(layout)
            if (prox.nativeProximityInfo == 0L) {
                lastFailure = "proximity"
                return false
            }
            engine.replaceProximity(prox, layout)
            prox = null
            return true
        } catch (t: Throwable) {
            lastFailure = "proximity_exception:${t.javaClass.simpleName}"
            return false
        } finally {
            runCatching { prox?.release() }
            runCatching { marker.delete() }
        }
    }

    /** 标记内容「安装版本\n次数」；不是这个安装版本的、读不出来的按 0 次算。 */
    private fun unfinishedCount(marker: File, tag: String): Int {
        if (!marker.isFile) return 0
        val lines = runCatching { marker.readText().lines() }.getOrNull() ?: return 0
        if (lines.getOrNull(0) != tag) return 0
        return lines.getOrNull(1)?.trim()?.toIntOrNull() ?: 1
    }

    private fun beginNative(marker: File, tag: String) {
        val next = unfinishedCount(marker, tag) + 1
        runCatching { marker.writeText("$tag\n$next") }
    }

    private fun readManifest(): JSONObject {
        val text = manifestJson ?: app.assets.open(MANIFEST_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
        return JSONObject(text)
    }

    /** 词典解压到 noBackupFilesDir/english/<sha256>/，核过才返回。缓存每次打开前也重核。 */
    private fun ensureDict(root: File, d: JSONObject): File? {
        val sha = d.getString("sha256").lowercase(Locale.ROOT)
        val length = d.getLong("length")
        val dir = File(root, sha)
        val target = File(dir, File(d.getString("asset")).name)
        verifiedDict?.let { if (it == target && it.isFile && it.length() == length) return it }
        if (target.isFile && target.length() == length &&
            target.inputStream().use { HeliNative.sha256(it) } == sha
        ) {
            verifiedDict = target
            return target
        }
        dir.mkdirs()
        val tmp = File(dir, target.name + ".tmp")
        try {
            app.assets.open(d.getString("asset")).use { input ->
                tmp.outputStream().use { out -> input.copyTo(out, 64 * 1024) }
            }
        } catch (_: Throwable) {
            tmp.delete()
            lastFailure = "dict_extract"
            return null
        }
        if (tmp.length() != length) {
            tmp.delete()
            lastFailure = "dict_length"
            return null
        }
        if (tmp.inputStream().use { HeliNative.sha256(it) } != sha) {
            tmp.delete()
            lastFailure = "dict_hash"
            return null
        }
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                lastFailure = "dict_rename"
                return null
            }
        }
        verifiedDict = target
        return target
    }

    private fun fail(reason: String): HeliEngine? {
        lastFailure = reason
        return null
    }

    private fun failAndClear(marker: File, reason: String): HeliEngine? {
        runCatching { marker.delete() }
        return fail(reason)
    }

    companion object {
        const val MANIFEST_ASSET = "english/heli_manifest_v1.json"
        private const val MARKER_NAME = "init_pending"
        /** 同一安装版本连续这么多次原生那几步没走完（进程死在里面）才停用。 */
        const val MAX_UNFINISHED = 3

        /** 清掉「未完成」计数，让停用了的英文纠错下次重试（给第 ④ 阶段的设置开关用）。 */
        fun resetCrashGuard(context: Context) {
            val app = context.applicationContext ?: context
            runCatching { File(File(app.noBackupFilesDir, "english"), MARKER_NAME).delete() }
        }
        private const val PROBE_BUDGET_NANOS = 2_000_000_000L
    }
}
