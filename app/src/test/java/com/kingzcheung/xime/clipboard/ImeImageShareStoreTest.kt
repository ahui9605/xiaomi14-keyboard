package com.kingzcheung.xime.clipboard

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PorterDuff
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.mockito.stubbing.Answer

class ImeImageShareStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val context = mock<Context>()
    private val resolver = mock<ContentResolver>()
    private val uri = mock<Uri>()
    private val dir get() = File(temp.root, "ime_image_share")
    private val store by lazy {
        whenever(context.cacheDir).thenReturn(temp.root)
        whenever(context.packageName).thenReturn("ime")
        whenever(context.contentResolver).thenReturn(resolver)
        ImeImageShareStore(context, CoroutineScope(Job().apply { cancel() }))
    }

    // Android 编译类路径不含 java.desktop，测试运行时从 JDK 加载 ImageIO。
    private object JvmImageCodec {
        private val image = Class.forName("java.awt.image.BufferedImage")
        private val io = Class.forName("javax.imageio.ImageIO")
        private val write = io.getMethod("write", Class.forName("java.awt.image.RenderedImage"),
            String::class.java, OutputStream::class.java)

        fun dimensions(file: File): Pair<Int, Int> {
            val pixels = io.getMethod("read", File::class.java).invoke(null, file)
            return image.getMethod("getWidth").invoke(pixels) as Int to image.getMethod("getHeight").invoke(pixels) as Int
        }

        fun encode(width: Int, height: Int, format: String, out: OutputStream): Boolean {
            val type = image.getField(if (format == "png") "TYPE_INT_ARGB" else "TYPE_INT_RGB").getInt(null)
            val pixels = image.getConstructor(Integer.TYPE, Integer.TYPE, Integer.TYPE).newInstance(width, height, type)
            return write.invoke(null, pixels, format, out) as Boolean
        }
    }

    private fun image(type: String): File = temp.newFile().also { file ->
        file.outputStream().use { assertTrue(JvmImageCodec.encode(16, 12, type, it)) }
    }

    private fun withProvider(block: suspend () -> Unit) {
        Mockito.mockStatic(FileProvider::class.java, Answer {
            val file = it.getArgument<File>(2)
            assertTrue(file.isFile)
            assertEquals("ime.fileprovider", it.getArgument<String>(1))
            whenever(resolver.getType(uri)).thenReturn(ClipboardImageStore.mimeForExtension(file.extension))
            uri
        }).use { runBlocking { block() } }
    }

    @Test fun fragmentedGalleryStreamAndSameNamedFileGetDistinctCorrectCopies() = withProvider {
        val source = image("png")
        val bytes = source.inputStream().use { it.readNBytes(4096) }
        val media = mock<Uri>()
        whenever(resolver.openInputStream(media)).thenReturn(object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(2, len))
        })
        val first = store.prepare(media, "image/jpeg", arrayOf("image/*"))
        val second = store.prepare(source, "image/bmp", null)
        assertEquals("image/png", first.mimeType)
        assertEquals(ImageUriKind.FILE_PROVIDER, first.uriKind)
        assertTrue(first.file!!.name.matches(Regex("share-[a-f0-9-]+[.]png")))
        assertTrue(second.file != first.file)
        for (file in dir.listFiles()!!) {
            assertArrayEquals(bytes, file.inputStream().use { it.readNBytes(4096) })
        }
        assertEquals(2, dir.listFiles()!!.size)
    }

    @Test fun overLimitAndCancelledCopiesNeverPublishOrLeakTemporaryFiles() {
        val media = mock<Uri>()
        val stream = object : InputStream() {
            var count = 0L
            override fun read() = error("buffered reads only")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                count += len
                return len
            }
        }
        whenever(resolver.openInputStream(media)).thenReturn(stream)
        assertThrows(ClipboardImageStore.TooLarge::class.java) {
            runBlocking { store.prepare(media, "image/jpeg", null) }
        }
        assertEquals(ClipboardImageStore.MAX_IMAGE_BYTES + 1, stream.count)
        whenever(resolver.openInputStream(media)).thenReturn(object : InputStream() {
            override fun read(): Int = throw CancellationException()
        })
        assertThrows(CancellationException::class.java) { runBlocking { store.prepare(media, null, null) } }
        assertThrows(ImeImageShareStore.SourceUnavailable::class.java) {
            runBlocking { store.prepare(File(temp.root, "missing"), null, null) }
        }
        assertThrows(IOException::class.java) { runBlocking { store.prepare(temp.newFile(), "image/png", null) } }
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun sampleSizeRoundsUpAndLimitsExtremeAspectRatios() {
        assertEquals(1, ImageTranscoder.sampleSize(4000, 2000))
        assertEquals(2, ImageTranscoder.sampleSize(4000, 4000))
        assertEquals(2, ImageTranscoder.sampleSize(4001, 4000))
        assertEquals(4, ImageTranscoder.sampleSize(4001, 16000))
        assertEquals(2, ImageTranscoder.sampleSize(1200, 15000))
        assertEquals(4, ImageTranscoder.sampleSize(1200, 30000))
        assertEquals(512, ImageTranscoder.sampleSize(Int.MAX_VALUE, 1))
    }

    // JVM 的 BitmapFactory 是空壳。用 ImageIO 编解码真实像素，核对 Android 调用及产物。
    @Test fun pngAndJpegAreEncodedRecycledAndPublishedWithMatchingTypes() = withProvider {
        for ((source, target) in listOf("png" to "jpeg", "jpeg" to "png")) {
            val original = image(source)
            val bitmap = mock<Bitmap>()
            whenever(bitmap.hasAlpha()).thenReturn(source == "png")
            val format = if (target == "jpeg") Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            whenever(bitmap.compress(eq(format), eq(92), any())).thenAnswer {
                val (w, h) = JvmImageCodec.dimensions(original)
                JvmImageCodec.encode(w, h, target, it.getArgument<OutputStream>(2))
            }
            Mockito.mockConstruction(Canvas::class.java).use { canvas ->
                Mockito.mockStatic(BitmapFactory::class.java, Answer {
                    val options = it.getArgument<BitmapFactory.Options>(1)
                    if (options.inJustDecodeBounds) {
                        val pixels = JvmImageCodec.dimensions(File(it.getArgument<String>(0)))
                        options.outWidth = pixels.first
                        options.outHeight = pixels.second
                        null
                    } else {
                        assertEquals(1, options.inSampleSize)
                        assertTrue(options.inMutable)
                        bitmap
                    }
                }).use {
                    val result = store.prepare(original, null, arrayOf("image/$target"))
                    assertEquals("image/$source", result.transcodedFrom)
                    assertEquals("image/$target", result.mimeType)
                    val file = result.file!!
                    val header = file.inputStream().use { it.readNBytes(12) }
                    assertEquals(ClipboardImageStore.sniffExtension(header), file.extension)
                    assertEquals(16, JvmImageCodec.dimensions(file).first)
                    verify(bitmap).recycle()
                    if (source == "png") {
                        verify(canvas.constructed().single()).drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
                        verify(bitmap).setHasAlpha(false)
                    } else assertTrue(canvas.constructed().isEmpty())
                }
            }
        }
        assertFalse(dir.listFiles()!!.any { it.extension == "tmp" })
    }

    @Test fun missingOrMislabeledProviderLeavesOnlyAnUnpublishedPrivateFile() {
        whenever(resolver.getType(uri)).thenReturn("image/jpeg")
        for (unavailable in listOf(false, true)) {
            Mockito.mockStatic(FileProvider::class.java, Answer {
                if (unavailable) throw IllegalArgumentException()
                uri
            }).use {
                val result = runBlocking { store.prepare(image("png"), "image/jpeg", null) }
                assertEquals(null, result.uri)
                assertEquals(null, result.uriKind)
                assertEquals(dir.listFiles()!!.single(), result.file)
                assertTrue(result.file!!.delete())
            }
        }
        verify(context, never()).applicationContext
        verify(resolver, never()).insert(any(), org.mockito.kotlin.anyOrNull())
    }

    @Test fun bmpProviderAliasStillUsesPrivateUri() {
        whenever(resolver.getType(uri)).thenReturn("image/x-ms-bmp")
        Mockito.mockStatic(FileProvider::class.java, Answer { uri }).use {
            val result = runBlocking { store.prepare(image("bmp"), null, null) }
            assertEquals(uri, result.uri)
            assertEquals("image/bmp", result.mimeType)
            assertEquals(ImageUriKind.FILE_PROVIDER, result.uriKind)
        }
    }

    @Test fun lockedRestartKeepsPersistedFileWithoutReadingSystemClipboard() = withProvider {
        val original = image("png")
        val file = store.prepare(original, null, null).file!!
        assertTrue(file.setLastModified(System.currentTimeMillis() - 25 * 60 * 60_000L))
        var persisted: String? = file.name
        val restarted = ImeImageShareStore(context, CoroutineScope(Job())) { persisted }
        restarted.cleanup()
        verify(context, never()).getSystemService(any<String>())
        verify(context, never()).getSystemService(android.content.ClipboardManager::class.java)
        verify(context, never()).revokeUriPermission(any(), any())
        assertArrayEquals(original.readBytes(), file.readBytes())
        persisted = null
        restarted.cleanup()
        assertFalse(file.exists())
    }

    @Test fun cleanupRemovesOnlyStaleOrphanTempsAndSkipsActiveWrites() = withProvider {
        val now = System.currentTimeMillis()
        val media = mock<Uri>()
        whenever(resolver.openInputStream(media)).thenReturn(object : ByteArrayInputStream(image("png").readBytes()) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos == 0) {
                    val active = dir.listFiles()!!.single()
                    val old = File.createTempFile("encode-", ".tmp", dir)
                    val recent = File.createTempFile("share-", ".tmp", dir)
                    for (file in listOf(active, old)) assertTrue(file.setLastModified(now - 3_600_001L))
                    ImeImageShareStore.prune(dir, now, { false }) { error("temporary files have no grants") }
                    assertTrue(active.isFile && recent.isFile)
                    assertFalse(old.exists())
                }
                return super.read(b, off, len)
            }
        })
        assertEquals(uri, store.prepare(media, null, null).uri)
    }

    @Test fun jpegToPngPreservesAllEightExifCornerOrdersAndRecyclesBitmaps() = withProvider {
        val source = image("jpeg")
        // A B / C D 为原图四角，按输出从上到下、从左到右读出。
        val orders = listOf("ABCD", "BADC", "DCBA", "CDAB", "ACBD", "CADB", "DBCA", "BDAC")
        var orientation = 1
        var values = floatArrayOf()
        var decoded = mock<Bitmap>()
        var transformed = mock<Bitmap>()
        val exif = Mockito.mockConstruction(ExifInterface::class.java) { reader, _ ->
            whenever(reader.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)).thenReturn(orientation)
        }
        val matrices = Mockito.mockConstruction(Matrix::class.java) { matrix, _ ->
            Mockito.doAnswer { values = it.getArgument<FloatArray>(0); null }.whenever(matrix).setValues(any())
        }
        val decoder = Mockito.mockStatic(BitmapFactory::class.java, Answer {
            val opts = it.getArgument<BitmapFactory.Options>(1)
            opts.outWidth = 16
            opts.outHeight = 12
            if (opts.inJustDecodeBounds) null else decoded
        })
        val transforms = Mockito.mockStatic(Bitmap::class.java, Answer {
            assertEquals("createBitmap", it.method.name)
            assertEquals(decoded, it.arguments[0])
            assertEquals(matrices.constructed().last(), it.arguments[5])
            transformed
        })
        try {
            for (expected in orders) {
                decoded = mock()
                transformed = mock()
                whenever(decoded.width).thenReturn(16)
                whenever(decoded.height).thenReturn(12)
                values = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                val output = if (orientation == 1) decoded else transformed
                val size = if (orientation <= 4) 16 to 12 else 12 to 16
                whenever(output.compress(eq(Bitmap.CompressFormat.PNG), eq(92), any())).thenAnswer {
                    val w = kotlin.math.abs(values[0] * 16 + values[1] * 12).toInt()
                    val h = kotlin.math.abs(values[3] * 16 + values[4] * 12).toInt()
                    JvmImageCodec.encode(w, h, "png", it.getArgument(2))
                }
                val result = store.prepare(source, null, arrayOf("image/png"))
                assertEquals("image/jpeg", result.transcodedFrom)
                assertEquals(size, JvmImageCodec.dimensions(result.file!!))
                val corners = listOf(0 to 0, 15 to 0, 0 to 11, 15 to 11)
                val actual = corners.indices.sortedWith(compareBy(
                    { values[3] * corners[it].first + values[4] * corners[it].second },
                    { values[0] * corners[it].first + values[1] * corners[it].second },
                )).joinToString("") { "ABCD"[it].toString() }
                assertEquals(expected, actual)
                verify(decoded).recycle()
                if (orientation != 1) verify(transformed).recycle()
                orientation++
            }
        } finally {
            transforms.close()
            decoder.close()
            matrices.close()
            exif.close()
        }
    }

    @Test fun invalidExifOrRotationOomFallsBackToOriginalBytes() = withProvider {
        val original = image("jpeg")
        val bitmap = mock<Bitmap>()
        for (orientation in listOf(99, 6)) {
            Mockito.mockConstruction(ExifInterface::class.java) { reader, _ ->
                whenever(reader.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)).thenReturn(orientation)
            }.use {
                Mockito.mockStatic(BitmapFactory::class.java, Answer {
                    val opts = it.getArgument<BitmapFactory.Options>(1)
                    opts.outWidth = 16
                    opts.outHeight = 12
                    if (opts.inJustDecodeBounds) null else bitmap
                }).use {
                    Mockito.mockStatic(Bitmap::class.java, Answer { throw OutOfMemoryError() }).use {
                        val result = store.prepare(original, null, arrayOf("image/png"))
                        assertEquals(null, result.transcodedFrom)
                        assertArrayEquals(original.readBytes(), result.file!!.readBytes())
                    }
                }
            }
        }
        verify(bitmap).recycle()
    }

    @Test fun decoderFailurePreservesOriginal() = withProvider {
        val result = store.prepare(image("png"), "image/png", arrayOf("image/jpeg"))
        assertEquals("image/png", result.mimeType)
        assertEquals(null, result.transcodedFrom)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test fun animatedContainersAreNotFlattened() {
        fun static(mime: String, data: ByteArray): Boolean {
            val file = temp.newFile().apply { writeBytes(data) }
            return ImageTranscoder.isStatic(file, mime)
        }
        val still = ByteArray(12) + "VP8 ".toByteArray() + ByteArray(4)
        assertTrue(static("image/webp", still))
        assertFalse(static("image/webp", still + "ANIM".toByteArray() + ByteArray(4)))
        assertFalse(static("image/png", ByteArray(12) + "acTL".toByteArray() + ByteArray(4)))
        assertFalse(static("image/avif", byteArrayOf(0, 0, 0, 16) + "ftypavis".toByteArray() + ByteArray(4)))
        assertFalse(static("image/gif", ByteArray(12)))
    }

    @Test fun cleanupRevokesBeforeDeletionHonorsAgeCountSizeAndProtections() {
        val now = System.currentTimeMillis()
        fun file(minutes: Int, mb: Int = 0) = File.createTempFile("share-", ".png", temp.root).apply {
            if (mb > 0) RandomAccessFile(this, "rw").use { it.setLength(mb * 1024L * 1024) }
            setLastModified(now - minutes * 60_000L)
        }
        val protected = file(2000)
        val expired = file(1500)
        val oldest = file(180)
        repeat(58) { file(10 + it) }
        val revoked = mutableListOf<File>()
        fun prune() = ImeImageShareStore.prune(temp.root, now, { it == protected }) {
            assertTrue(it.exists())
            revoked.add(it)
        }
        prune()
        assertEquals(listOf(expired), revoked)
        val recent = file(4)
        prune()
        assertFalse(oldest.exists())
        assertEquals(60, temp.root.listFiles()!!.size)
        val large = file(9, 50)
        repeat(3) { file(1, 40) }
        assertEquals(60_000L, prune())
        assertFalse(large.exists())
        assertTrue(protected.exists() && recent.exists())
        assertEquals(5, temp.root.listFiles()!!.size)
        ImeImageShareStore.prune(temp.root, now + 5 * 60_000L, { it == protected }) { revoked.add(it) }
        assertEquals(3, temp.root.listFiles()!!.size)
        assertTrue(protected.exists())
    }
}
