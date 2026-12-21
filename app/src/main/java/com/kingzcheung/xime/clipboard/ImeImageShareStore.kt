package com.kingzcheung.xime.clipboard

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class ImageUriKind { FILE_PROVIDER, MEDIA_BRIDGE, MEDIASTORE }

internal data class PreparedImage(
    val uri: Uri?,
    val mimeType: String,
    val file: File?,
    val uriKind: ImageUriKind?,
    val transcodedFrom: String? = null,
)

/** 所有文件操作由 IO 协程调用。每次提交独占一份不可变副本。 */
internal class ImeImageShareStore(
    private val context: Context,
    private val scope: CoroutineScope,
    private val persistedClipboardShareName: () -> String? = { null },
) {
    private val directory = File(context.cacheDir, "ime_image_share")
    private val cleanupLock = Mutex()
    private var cleanupJob: Job? = null

    @Volatile
    var selfClipboardShareFile: File? = null

    private fun tempFile(prefix: String) =
        File.createTempFile(prefix, ".tmp", directory).also { activeTempFiles.add(it) }

    private fun releaseTemp(file: File) {
        activeTempFiles.remove(file)
        file.delete()
    }

    class SourceUnavailable(cause: Exception? = null) : IOException(cause)

    suspend fun prepare(mediaUri: Uri, mime: String?, declared: Array<String>?): PreparedImage =
        prepare(mime, declared) { context.contentResolver.openInputStream(mediaUri) }

    suspend fun prepare(sourceFile: File, mime: String?, declared: Array<String>?): PreparedImage =
        prepare(mime, declared) { sourceFile.inputStream() }

    private suspend fun prepare(
        mime: String?,
        declared: Array<String>?,
        open: () -> InputStream?,
    ): PreparedImage {
        directory.mkdirs()
        val tmp = tempFile("share-")
        var encoded: File? = null
        try {
            val input = try {
                open()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw SourceUnavailable(e)
            } ?: throw SourceUnavailable()
            val extension = input.use { copyImage(it, tmp, mime) }
            val actual = checkNotNull(ClipboardImageStore.mimeForExtension(extension))
            currentCoroutineContext().ensureActive()
            val target = chooseTranscodeTarget(declared, actual)
            if (target != null) {
                encoded = try {
                    tempFile("encode-")
                } catch (_: IOException) {
                    null
                }
                if (encoded != null && ImageTranscoder.convert(tmp, actual, encoded, target)) {
                    return publish(encoded, target, actual)
                }
            }
            return publish(tmp, actual, null)
        } finally {
            releaseTemp(tmp)
            encoded?.let(::releaseTemp)
        }
    }

    private suspend fun publish(tmp: File, mime: String, from: String?): PreparedImage {
        currentCoroutineContext().ensureActive()
        val ext = checkNotNull(ClipboardImageStore.extensionForMime(mime))
        val file = File(directory, "share-${UUID.randomUUID()}.$ext")
        if (file.exists() || !tmp.renameTo(file)) throw IOException()
        var shared = false
        try {
            val uri = try {
                providerUri(file).takeIf { normalizeMime(context.contentResolver.getType(it)) == mime }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            // 无法提供 URI 时只交还私有文件，由实际发送方决定是否中转。
            val image = PreparedImage(uri, mime, file, uri?.let { ImageUriKind.FILE_PROVIDER }, from)
            shared = true
            return image
        } finally {
            if (!shared) file.delete()
            scheduleCleanup()
        }
    }

    private fun providerUri(file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    @Synchronized
    fun scheduleCleanup() {
        cleanupJob?.cancel()
        cleanupJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val next = cleanupLock.withLock {
                    try {
                        cleanup()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // 清理失败稍后重试。
                        GRACE
                    }
                } ?: break
                delay(next)
            }
        }
    }

    internal fun cleanup(): Long? {
        return prune(directory, System.currentTimeMillis(), { file ->
            file == selfClipboardShareFile || file.name == persistedClipboardShareName()
        }) { file ->
            runCatching { context.revokeUriPermission(providerUri(file), Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    companion object {
        private val activeTempFiles = ConcurrentHashMap.newKeySet<File>()
        private const val TEMP_TTL = 60 * 60_000L
        private const val TTL = 24 * 60 * 60_000L
        private const val GRACE = 5 * 60_000L
        private const val MAX_BYTES = 100L * 1024 * 1024
        private const val MAX_COUNT = 60

        private suspend fun copyImage(input: InputStream, tmp: File, mime: String?): String {
            val limit = ClipboardImageStore.MAX_IMAGE_BYTES
            val header = ByteArray(12)
            var total = 0L
            val buffer = ByteArray(64 * 1024)
            tmp.outputStream().use { out ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - total + 1).toInt())
                    if (n < 0) break
                    if (total + n > limit) throw ClipboardImageStore.TooLarge()
                    if (total < header.size) {
                        val start = total.toInt()
                        buffer.copyInto(header, start, 0, minOf(n, header.size - start))
                    }
                    out.write(buffer, 0, n)
                    total += n
                }
            }
            if (total < header.size) throw IOException()
            ClipboardImageStore.sniffExtension(header)?.let { return it }
            // 声明不足以证明文件类型，未知头部需由解码器确认。
            val ext = ClipboardImageStore.extensionForMime(mime) ?: throw IOException()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tmp.path, bounds)
            if (bounds.outWidth <= 0 || ClipboardImageStore.extensionForMime(bounds.outMimeType) != ext) {
                throw IOException()
            }
            return ext
        }

        /** 返回下次检查的等待时长，保护期结束后即使没有新点击也会收回超额文件。 */
        internal fun prune(
            directory: File,
            now: Long,
            protected: (File) -> Boolean,
            revoke: (File) -> Unit,
        ): Long? {
            val all = directory.listFiles() ?: return null
            var next: Long? = null
            for (tmp in all) {
                if (tmp.extension != "tmp" || !tmp.isFile) continue
                val remaining = TEMP_TTL - (now - tmp.lastModified()).coerceAtLeast(0)
                if (remaining < 0 && tmp !in activeTempFiles && tmp.delete()) continue
                next = minOf(next ?: TEMP_TTL, if (remaining > 0) remaining else GRACE)
            }
            val files = all.filter { it.isFile && it.extension != "tmp" }.sortedBy { it.lastModified() }
            var count = files.size
            var bytes = files.sumOf { it.length() }
            for (file in files) {
                val age = (now - file.lastModified()).coerceAtLeast(0)
                val overLimit = count > MAX_COUNT || bytes > MAX_BYTES
                if (age < TTL && !overLimit) return minOf(next ?: TTL, TTL - age)
                if (age < GRACE) return minOf(next ?: GRACE, GRACE - age)
                if (!protected(file)) {
                    val size = file.length()
                    revoke(file)
                    if (file.delete()) {
                        count--
                        bytes -= size
                        continue
                    }
                }
                next = minOf(next ?: GRACE, GRACE)
            }
            return next
        }
    }
}
