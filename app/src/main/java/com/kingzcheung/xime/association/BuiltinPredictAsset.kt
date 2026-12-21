package com.kingzcheung.xime.association

import android.content.Context
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * 内置词级联想库的落盘。
 *
 * 库文件较大（未压缩约 4MB），随包时以 `assets/predict/xime_words.db.gz.b64`
 * （gzip + base64 文本）分发，便于在仓库里审阅与重新生成；也支持直接放裸
 * `assets/predict/xime_words.db`（本地构建时的快捷方式）。
 *
 * 与 [com.kingzcheung.xime.settings.BundledResources] 同样的口径：内容变了就覆盖，
 * 但这里不设版本号——用资产字节的 SHA-256 做键，重新构建后自然生效。
 */
internal object BuiltinPredictAsset {
    private const val TAG = "BuiltinPredictAsset"
    private const val ASSET_DIR = "predict"
    private const val DB_NAME = "xime_words.db"
    private const val B64_NAME = "xime_words.db.gz.b64"
    private const val PREFS = "builtin_predict_asset"
    private const val KEY_HASH = "installed_hash"

    fun ensureInstalled(context: Context, target: File): Boolean {
        if (target.isFile && target.length() > 0) {
            val installed = installedHash(context)
            if (installed != null && installed == assetHash(context)) return true
            // 没有记录（老装机）或资产变了：重建一次。约 2MB 的解压只发生在启动早期，
            // 失败会被兜住并回退到模型联想。
        }
        return install(context, target)
    }

    private fun install(context: Context, target: File): Boolean {
        val hash = assetHash(context) ?: return false
        return try {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$DB_NAME.tmp")
            val raw = readAsset(context) ?: return false
            FileOutputStream(tmp).use { it.write(raw) }
            if (tmp.length() <= 0L) {
                tmp.delete()
                return false
            }
            if (target.exists() && !target.delete()) {
                tmp.delete()
                return false
            }
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return false
            }
            prefs(context).edit().putString(KEY_HASH, hash).apply()
            Log.i(TAG, "builtin predict db installed: ${raw.size} bytes")
            true
        } catch (e: Exception) {
            Log.w(TAG, "install builtin predict db failed", e)
            false
        }
    }

    /** 与构建脚本 MAGIC 一致：用来识别空文件/被截断的资产。 */
    private val MAGIC = "Rime::WordPredict/1.0".toByteArray(Charsets.US_ASCII)

    /**
     * 优先读 gzip+base64（仓库里的正式形态），没有再读裸 .db（本地构建产物）。
     * 裸 .db 必须通过 magic 校验——仓库里可能残留 0 字节的占位文件。
     */
    private fun readAsset(context: Context): ByteArray? = try {
        val names = context.assets.list(ASSET_DIR).orEmpty().toSet()
        when {
            B64_NAME in names -> decodeB64(context)
            DB_NAME in names -> readRaw(context)?.takeIf { hasMagic(it) }
            else -> null
        }
    } catch (e: Exception) {
        Log.w(TAG, "read builtin predict asset failed", e)
        null
    }

    private fun decodeB64(context: Context): ByteArray? {
        val encoded = context.assets.open("$ASSET_DIR/$B64_NAME").use { it.readBytes() }
        if (encoded.isEmpty()) return null
        val gz = Base64.getMimeDecoder().decode(encoded)
        val raw = GZIPInputStream(gz.inputStream()).use { it.readBytes() }
        return raw.takeIf { hasMagic(it) }
    }

    private fun readRaw(context: Context): ByteArray? =
        context.assets.open("$ASSET_DIR/$DB_NAME").use { it.readBytes() }

    private fun hasMagic(raw: ByteArray): Boolean {
        if (raw.size < MAGIC.size) return false
        for (i in MAGIC.indices) if (raw[i] != MAGIC[i]) return false
        return true
    }

    private fun assetHash(context: Context): String? = try {
        val digest = MessageDigest.getInstance("SHA-256")
        val names = context.assets.list(ASSET_DIR).orEmpty().toSet()
        val name = when {
            B64_NAME in names -> B64_NAME
            DB_NAME in names -> DB_NAME
            else -> null
        }
        if (name == null) {
            null
        } else {
            context.assets.open("$ASSET_DIR/$name").use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    digest.update(buf, 0, n)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
    } catch (e: Exception) {
        null
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun installedHash(context: Context): String? = prefs(context).getString(KEY_HASH, null)
}
