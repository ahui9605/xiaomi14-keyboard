package com.kingzcheung.xime.settings

import android.content.Context
import android.net.Uri
import com.kingzcheung.xime.util.FileLogger
import java.io.File
import java.io.IOException

/**
 * 搜狗细胞词库（`.scel`）导入。
 *
 * 细胞词库是搜狗自有二进制格式，Rime 无法直接读取。这里把它转成 **Rime 文本码表**
 * （`词<TAB>连写全拼`），再合并进统一的导入词库表——
 * 不引入新格式、不改 native，导入后立刻能在候选里用。
 *
 * 编码必须连写（北京大学 → `beijingdaxue`）：这条通道的翻译器拿原始键入串
 * 直接当查表键，空格分词的键与它逐字符对不上（详见 SogouScelParser.parseToDictEntries）。
 */
object SogouScelImporter {

    private const val TAG = "SogouScelImporter"

    /** 细胞词库体积上限：官方最大包十几 MB，超过基本是选错文件。 */
    internal const val MAX_SCEL_BYTES = 64 * 1024 * 1024

    /** 导入结果。 */
    data class Result(
        /** 词库自带的名字（来自文件头）。 */
        val dictionaryName: String,
        /** 解析出的原始词条数。 */
        val parsed: Int,
        /** 实际写进用户词库的条数（去掉了无编码/重复项）。 */
        val imported: Int,
        /** 写入的目标用户词库名。 */
        val targetDict: String,
    )

    /** 预览结果，供导入前给用户确认（词库名 + 条数 + 前几条样例）。 */
    data class Preview(
        val dictionaryName: String,
        val entries: List<DictEntry>,
        val samples: List<DictEntry>,
    ) {
        val count: Int get() = entries.size
    }

    /**
     * 只解析不写入：给 UI 展示"这个文件是什么词库、有多少词"。
     *
     * @throws IllegalArgumentException 文件不是搜狗细胞词库
     * @throws IOException 文件过大或读取失败
     */
    fun preview(context: Context, uri: Uri): Preview {
        val bytes = readAll(context, uri)
        val (name, entries) = SogouScelParser.parseToDictEntries(bytes)
        return Preview(
            dictionaryName = name,
            entries = entries,
            samples = entries.take(SAMPLE_COUNT),
        )
    }

    /**
     * 导入到 [targetDict] 用户词库（合并语义：同码词条取较大频率，不清空原有内容）。
     *
     * @return 导入结果；失败抛出带可读原因的异常
     */
    fun import(context: Context, uri: Uri, targetDict: String): Result {
        if (targetDict.isBlank()) throw IOException("未指定目标用户词库")
        val bytes = readAll(context, uri)
        val (name, entries) = SogouScelParser.parseToDictEntries(bytes)
        if (entries.isEmpty()) throw IOException("没有从这个词库里解析出任何词条")

        // 同一码表内去重：userdb 是精确键匹配，重复词只会互相覆盖
        val unique = entries.distinctBy { it.word + "\u0000" + it.code }
        val text = buildCodeTable(unique)
        val wrote = UserDictIoManager.importFromText(context, targetDict, text).getOrThrow()
        FileLogger.i(TAG, "imported '$name': $wrote/${entries.size} entries into $targetDict")
        return Result(
            dictionaryName = name,
            parsed = entries.size,
            imported = wrote,
            targetDict = targetDict,
        )
    }

    /** 生成 Rime 文本码表正文（每行 `词<TAB>码`）。纯函数。 */
    internal fun buildCodeTable(entries: List<DictEntry>): String = buildString {
        for (entry in entries) {
            val word = entry.word.replace("\t", " ").replace("\n", " ")
            val code = entry.code.replace("\t", "").replace("\n", "")
            if (word.isBlank() || code.isBlank()) continue
            append(word).append('\t').append(code).append('\n')
        }
    }

    /** 预览里展示的样例条数。 */
    private const val SAMPLE_COUNT = 5

    /** 从 Uri 取展示名（去掉扩展名），取不到时返回默认名。 */
    fun fileDisplayName(context: Context, uri: Uri): String {
        val name = runCatching {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()
        return name.substringBeforeLast('.').ifBlank { "导入词库" }
    }

    /** 读取所选 `.scel` 的原始字节（带体积上限）。 */
    fun readBytes(context: Context, uri: Uri): ByteArray = readAll(context, uri)

    private fun readAll(context: Context, uri: Uri): ByteArray {
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            UserDictIoManager.readAllBytesLimited(input, MAX_SCEL_BYTES)
        } ?: throw IOException("无法读取所选文件")
        if (bytes.size > MAX_SCEL_BYTES) {
            throw IOException("文件过大，超过 ${MAX_SCEL_BYTES / 1024 / 1024}MB")
        }
        return bytes
    }

    /** 建议的导出/备份文件名（去掉非法字符）。 */
    internal fun suggestFileName(dictionaryName: String): String {
        val safe = dictionaryName.map { if (it in "/\\:*?\"<>|" ) '_' else it }.joinToString("")
        return safe.ifBlank { "sogou-dict" } + ".txt"
    }
}
