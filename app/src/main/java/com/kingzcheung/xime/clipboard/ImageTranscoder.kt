package com.kingzcheung.xime.clipboard

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.media.ExifInterface
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException

internal object ImageTranscoder {
    private const val PIXEL_LIMIT = 8_000_000L

    internal fun sampleSize(width: Int, height: Int): Int {
        require(width > 0 && height > 0)
        var sample = 1
        while (((width - 1L) / sample + 1) * ((height - 1L) / sample + 1) > PIXEL_LIMIT) {
            sample *= 2
        }
        return sample
    }

    private fun orientationMatrix(orientation: Int): Matrix? {
        val values = when (orientation) {
            ExifInterface.ORIENTATION_NORMAL, ExifInterface.ORIENTATION_UNDEFINED -> return null
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> floatArrayOf(-1f, 0f, 0f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> floatArrayOf(-1f, 0f, 0f, -1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> floatArrayOf(1f, 0f, 0f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> floatArrayOf(0f, 1f, 1f, 0f)
            ExifInterface.ORIENTATION_ROTATE_90 -> floatArrayOf(0f, -1f, 1f, 0f)
            ExifInterface.ORIENTATION_TRANSVERSE -> floatArrayOf(0f, -1f, -1f, 0f)
            ExifInterface.ORIENTATION_ROTATE_270 -> floatArrayOf(0f, 1f, -1f, 0f)
            else -> throw IllegalArgumentException()
        }
        return Matrix().apply {
            setValues(floatArrayOf(values[0], values[1], 0f, values[2], values[3], 0f, 0f, 0f, 1f))
        }
    }

    fun convert(source: File, mime: String, output: File, target: String): Boolean {
        try {
            if (!isStatic(source, mime)) return false
            val matrix = orientationMatrix(ExifInterface(source.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            ))
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.path, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            var bitmap = BitmapFactory.decodeFile(source.path, options) ?: return false
            try {
                if (bitmap.width.toLong() * bitmap.height > PIXEL_LIMIT) return false
                if (matrix != null) {
                    val original = bitmap
                    bitmap = Bitmap.createBitmap(original, 0, 0, original.width, original.height, matrix, true)
                    if (bitmap !== original) original.recycle()
                }
                val format = when (target) {
                    "image/jpeg" -> {
                        if (bitmap.hasAlpha()) {
                            Canvas(bitmap).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
                            bitmap.setHasAlpha(false)
                        }
                        Bitmap.CompressFormat.JPEG
                    }
                    "image/png" -> Bitmap.CompressFormat.PNG
                    else -> return false
                }
                return output.outputStream().use { bitmap.compress(format, 92, it) } &&
                    output.length() in 1..ClipboardImageStore.MAX_IMAGE_BYTES
            } finally {
                bitmap.recycle()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        } catch (_: OutOfMemoryError) {
            return false
        }
    }

    // 按块跳过压缩数据。容器损坏或无法排除动画时保留原图。
    internal fun isStatic(file: File, mime: String): Boolean = when (mime) {
        "image/jpeg", "image/bmp" -> true
        "image/png", "image/webp", "image/heic", "image/avif" ->
            RandomAccessFile(file, "r").use { input ->
                when (mime) {
                    "image/webp" -> input.staticWebP()
                    "image/png" -> input.staticPng()
                    else -> input.staticIsoImage()
                }
            }
        else -> false
    }

    private fun RandomAccessFile.tag() = String(ByteArray(4).also { readFully(it) }, Charsets.US_ASCII)

    private fun RandomAccessFile.staticWebP(): Boolean {
        seek(12)
        var still = false
        while (filePointer + 8 <= length()) {
            val type = tag()
            val size = Integer.reverseBytes(readInt())
            val next = filePointer + size + (size and 1)
            if (size < 0 || next > length()) return false
            when (type) {
                "ANIM", "ANMF" -> return false
                "VP8X" -> if (size < 1 || readUnsignedByte() and 2 != 0) return false
                "VP8 ", "VP8L" -> still = true
            }
            seek(next)
        }
        return still && filePointer == length()
    }

    private fun RandomAccessFile.staticPng(): Boolean {
        seek(8)
        while (filePointer + 12 <= length()) {
            val size = readInt()
            val type = tag()
            val next = filePointer + size + 4L
            if (size < 0 || next > length()) return false
            when (type) {
                "acTL", "fcTL", "fdAT" -> return false
                "IDAT" -> return true
            }
            seek(next)
        }
        return false
    }

    private fun RandomAccessFile.staticIsoImage(): Boolean {
        val sequences = setOf("avis", "msf1", "hevc", "hevx", "hevm", "hevs")
        while (filePointer + 8 <= length()) {
            val start = filePointer
            val size = readInt()
            val type = tag()
            val next = start + size
            if (size < 8 || next > length() || type == "moov") return false
            if (type == "ftyp") {
                if (size !in 16..4096 || tag() in sequences) return false
                skipBytes(4)
                while (filePointer + 4 <= next) if (tag() in sequences) return false
            }
            seek(next)
        }
        return filePointer == length()
    }
}
