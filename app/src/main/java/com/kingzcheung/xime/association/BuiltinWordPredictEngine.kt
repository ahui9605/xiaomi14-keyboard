package com.kingzcheung.xime.association

import android.content.Context
import com.kingzcheung.xime.util.FileLogger
import java.io.File

/**
 * 内置词级联想引擎：直接查随包的词级联想库（WordPredict DB），无需模型下载。
 *
 * 数据库由 `tools/prediction/build_word_predict_db.py` 从 rime 词库生成，
 * 格式与读取端（jni/librime_jni/prediction_jni.cc）见该脚本头注释。
 *
 * 与 librime-predict 的关系：复用同一套 Darts 双数组索引与「前文 → 候选」
 * 的切分口径，但不注册 schema processor，也不改 Rime 的组合态——只提供
 * 「给定的已上屏文本 → 候选词」的纯查询，交给现有候选状态机（
 * `PredictionManager`）回填 associationCandidates，因此不会与现有
 * processor 抢 Context。
 */
object BuiltinWordPredictEngine {
    private const val TAG = "BuiltinWordPredictEngine"
    private const val LIB_NAME = "rime_jni"
    private const val ASSET_DIR = "predict"
    private const val DB_NAME = "xime_words.db"

    /** 上下文最多取末尾 [MAX_CONTEXT] 个字符：库里最长键是 2 字。 */
    private const val MAX_CONTEXT = 2

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var opened = false

    private var resolvedDbPath: String? = null

    /** 随包资产缺失时只记一次日志，避免每次推理刷屏。 */
    @Volatile
    private var missingAssetLogged = false

    fun isAvailable(context: Context): Boolean = synchronized(this) { ensureOpen(context) }

    /**
     * 查询候选（按库里权重排序，已去重）。未初始化或未命中都返回空表。
     * 与其他联想入口同口径：空白/标点/数字结尾不推理。
     */
    @Synchronized
    fun predict(contextText: String, topK: Int = 10): List<AssociationCandidate> {
        if (!opened || contextText.isEmpty()) return emptyList()
        if (!AssociationContextPolicy.isValid(contextText)) return emptyList()
        val key = contextText.takeLast(MAX_CONTEXT)
        val texts = try {
            nativeLookup(key, topK)
        } catch (e: UnsatisfiedLinkError) {
            FileLogger.e(TAG, "nativeLookup unavailable: ${e.message}")
            opened = false
            return emptyList()
        }
        if (texts.isNullOrEmpty()) return emptyList()
        // 库里只有「前文 → 后续词」，候选本身是接续片段，直接作为联想词展示。
        return texts.mapIndexed { index, text ->
            AssociationCandidate(text, (texts.size - index).toFloat())
        }
    }

    @Synchronized
    fun release() {
        if (!nativeLoaded) {
            opened = false
            return
        }
        runCatching { nativeClose() }
        opened = false
    }

    private fun ensureOpen(context: Context): Boolean {
        if (opened) return true
        if (!loadNativeLibrary()) return false
        val path = resolvedDbPath ?: resolveDb(context)?.absolutePath?.also { resolvedDbPath = it }
        if (path == null) {
            if (!missingAssetLogged) {
                missingAssetLogged = true
                FileLogger.w(TAG, "内置联想库资产缺失，回退到模型联想")
            }
            return false
        }
        val ok = try {
            nativeOpen(path)
        } catch (e: UnsatisfiedLinkError) {
            FileLogger.e(TAG, "nativeOpen unavailable: ${e.message}")
            false
        }
        opened = ok
        if (ok) FileLogger.i(TAG, "内置联想库已加载: ${File(path).name}")
        return ok
    }

    private fun loadNativeLibrary(): Boolean {
        if (nativeLoaded) return true
        return try {
            System.loadLibrary(LIB_NAME)
            nativeLoaded = true
            true
        } catch (e: UnsatisfiedLinkError) {
            FileLogger.e(TAG, "loadLibrary ${LIB_NAME} failed: ${e.message}")
            false
        }
    }

    /**
     * 定位数据库：优先用已解压的文件（升级后资产变了会按 hash 重解压），
     * 没有再尝试 assets 里的裸 .db。
     */
    private fun resolveDb(context: Context): File? {
        val target = File(File(context.filesDir, ASSET_DIR), DB_NAME)
        if (BuiltinPredictAsset.ensureInstalled(context, target)) return target
        return null
    }

    // ── native（实现见 jni/librime_jni/prediction_jni.cc）──
    private external fun nativeOpen(path: String): Boolean

    private external fun nativeLookup(context: String, limit: Int): Array<String>?

    private external fun nativeClose()

    private external fun nativeIsOpen(): Boolean

    /** 仅测试/诊断用：解压后的资产路径。 */
    internal fun dbFile(context: Context): File = File(File(context.filesDir, ASSET_DIR), DB_NAME)
}
