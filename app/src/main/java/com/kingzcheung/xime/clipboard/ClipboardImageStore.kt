package com.kingzcheung.xime.clipboard

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/**
 * 剪贴板图片文件存储（内容寻址）。
 *
 * 目录：`files/clipboard_images/`（FileProvider `files-path path="."` 已覆盖，无需改 filepaths.xml）。
 */
class ClipboardImageStore(private val rootDir: File) {

    internal class TooLarge : IOException("image exceeds byte limit")
    internal data class Original(val path: String, val hash: String, val size: Long, val extension: String)

    companion object {
        const val DIR_NAME = "clipboard_images"

        /** 单张图片字节上限：超过即**拒收**（不压缩、不入库，并 Toast 提示用户）。 */
        const val MAX_IMAGE_BYTES = 50L * 1024 * 1024

        /** 支持采集的图片 MIME → 扩展名。 */
        private val MIME_TO_EXT = mapOf(
            "image/png" to "png",
            "image/jpeg" to "jpg",
            "image/gif" to "gif",
            "image/webp" to "webp",
            "image/bmp" to "bmp",
            "image/heic" to "heic",
            "image/avif" to "avif",
        )

        private val EXT_TO_MIME = mapOf(
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "gif" to "image/gif",
            "webp" to "image/webp",
            "bmp" to "image/bmp",
            "heic" to "image/heic",
            "avif" to "image/avif",
        )

        fun rootDirOf(filesDir: File): File = File(filesDir, DIR_NAME)

        /**
         * 绝对文件 → `files/` 下的相对路径（仅限本存储目录内，越界返回 null）。
         * 用于回写系统剪贴板时登记"淘汰保护集"。
         */
        fun relativePathOf(filesDir: File, file: File): String? {
            val root = rootDirOf(filesDir).canonicalFile
            val target = file.canonicalFile
            val rootPath = root.path + File.separator
            if (!target.path.startsWith(rootPath)) return null
            return DIR_NAME + "/" + target.path.removePrefix(rootPath)
        }

        /** MIME → 扩展名；非支持类型返回 null。 */
        fun extensionForMime(mime: String?): String? {
            val key = normalizeMime(mime) ?: return null
            return MIME_TO_EXT[key]
        }

        /** 扩展名 → MIME（存储与同步回写用）。 */
        fun mimeForExtension(extension: String?): String? =
            EXT_TO_MIME[extension?.trim()?.lowercase()]

        /**
         * 魔数嗅探图片类型（部分应用的 ClipData 不声明 MIME，或声明为 `application/octet-stream`）。
         * 返回扩展名；无法识别返回 null。
         */
        fun sniffExtension(bytes: ByteArray): String? {
            if (bytes.size < 12) return null
            fun u8(i: Int) = bytes[i].toInt() and 0xFF
            return when {
                // PNG: 89 50 4E 47 0D 0A 1A 0A
                u8(0) == 0x89 && u8(1) == 0x50 && u8(2) == 0x4E && u8(3) == 0x47 -> "png"
                // JPEG: FF D8 FF
                u8(0) == 0xFF && u8(1) == 0xD8 && u8(2) == 0xFF -> "jpg"
                // GIF: "GIF8"
                u8(0) == 0x47 && u8(1) == 0x49 && u8(2) == 0x46 && u8(3) == 0x38 -> "gif"
                // WebP: "RIFF" .... "WEBP"
                u8(0) == 0x52 && u8(1) == 0x49 && u8(2) == 0x46 && u8(3) == 0x46 &&
                    u8(8) == 0x57 && u8(9) == 0x45 && u8(10) == 0x42 && u8(11) == 0x50 -> "webp"
                // BMP: "BM"
                u8(0) == 0x42 && u8(1) == 0x4D -> "bmp"
                // HEIF/AVIF: offset 4 = "ftyp", brand 在 8..11
                u8(4) == 0x66 && u8(5) == 0x74 && u8(6) == 0x79 && u8(7) == 0x70 -> {
                    val brand = String(bytes, 8, 4, Charsets.US_ASCII)
                    when (brand) {
                        "heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1" -> "heic"
                        "avif", "avis" -> "avif"
                        else -> null
                    }
                }
                else -> null
            }
        }

        /**
         * 从 MIME 与字节内容综合判定扩展名：MIME 优先（可信度更高），
         * MIME 缺失/不支持时回退魔数嗅探。返回 null 表示"不是可采集的图片"。
         */
        fun resolveExtension(mime: String?, bytes: ByteArray): String? =
            extensionForMime(mime) ?: sniffExtension(bytes)

    }

    fun fileFor(hash: String, extension: String): File = File(rootDir, "$hash.$extension")

    /** 相对 `files/` 的路径（入库用），与 [absoluteFile] 互逆。 */
    fun relativePath(hash: String, extension: String): String = "$DIR_NAME/$hash.$extension"

    /** 相对路径 → 绝对文件（`files/` 根由 [rootDir] 的父目录体现）。 */
    fun absoluteFile(relativePath: String): File = File(rootDir.parentFile, relativePath)

    /** 文件是否落在本存储目录内（防越界路径）。 */
    private fun isInside(file: File): Boolean =
        file.canonicalPath.startsWith(rootDir.canonicalPath + File.separator)

    /** 一次读取，边写边散列。调用方持有图片锁并负责关闭输入流。 */
    internal fun saveOriginal(
        input: InputStream,
        mimeHint: String?,
        maxBytes: Long = MAX_IMAGE_BYTES,
        preferMagic: Boolean = false,
    ): Original? {
        rootDir.mkdirs()
        val tmp = File.createTempFile("clip-", ".tmp", rootDir)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            val header = ByteArray(12)
            var total = 0L
            tmp.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), maxBytes - total + 1).toInt())
                    if (n < 0) break
                    if (total + n > maxBytes) throw TooLarge()
                    if (total < header.size) {
                        val start = total.toInt()
                        buffer.copyInto(header, start, 0, minOf(n, header.size - start))
                    }
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                    total += n
                }
            }
            if (total == 0L) return null
            val magic = if (total >= header.size) sniffExtension(header) else null
            val ext = (if (preferMagic) magic ?: extensionForMime(mimeHint)
                       else extensionForMime(mimeHint) ?: magic) ?: return null
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            val target = fileFor(hash, ext)
            if (!isInside(target)) return null
            if (target.length() != total && !tmp.renameTo(target)) throw IOException("image rename failed")
            return Original(relativePath(hash, ext), hash, total, ext)
        } finally {
            tmp.delete()
        }
    }

    /** 删除相对路径对应的文件；不存在视为成功。 */
    fun delete(relativePath: String): Boolean {
        if (relativePath.isEmpty()) return false
        val file = absoluteFile(relativePath)
        if (!isInside(file)) return false
        return try {
            !file.exists() || file.delete()
        } catch (e: Exception) {
            false
        }
    }

    /** 当前目录占用字节数（统计页用）。 */
    fun usedBytes(): Long =
        rootDir.listFiles()?.sumOf { if (it.isFile) it.length() else 0L } ?: 0L

    /**
     * 清理数据库无记录的残留文件（含 .tmp 半成品）。
     * @param knownRelativePaths 数据库当前引用的相对路径集合
     * @return 删除的文件数
     */
    fun cleanupOrphans(knownRelativePaths: Set<String>): Int {
        val files = rootDir.listFiles() ?: return 0
        var removed = 0
        for (file in files) {
            if (!file.isFile) continue
            val relative = "$DIR_NAME/${file.name}"
            val isTmp = file.name.endsWith(".tmp")
            if (!isTmp && relative in knownRelativePaths) continue
            if (file.delete()) removed++
        }
        return removed
    }
}