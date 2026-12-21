package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.clipboard.transfer.ClipboardTransferArchive
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ClipboardImageStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun filesDir(): File = tempFolder.root

    private fun store(): ClipboardImageStore =
        ClipboardImageStore(ClipboardImageStore.rootDirOf(filesDir()))

    // ── 构造测试用字节 ──

    private fun png(bytes: Int = 64): ByteArray {
        val data = ByteArray(bytes)
        data[0] = 0x89.toByte(); data[1] = 0x50; data[2] = 0x4E; data[3] = 0x47
        data[4] = 0x0D; data[5] = 0x0A; data[6] = 0x1A; data[7] = 0x0A
        return data
    }

    private fun jpeg(bytes: Int = 64): ByteArray {
        val data = ByteArray(bytes)
        data[0] = 0xFF.toByte(); data[1] = 0xD8.toByte(); data[2] = 0xFF.toByte()
        return data
    }

    private fun bytesWith(prefix: ByteArray, size: Int = 64): ByteArray {
        val data = ByteArray(size)
        prefix.copyInto(data, endIndex = minOf(prefix.size, size))
        return data
    }

    // ── 魔数嗅探 ──

    @Test
    fun `魔数嗅探识别常见图片格式`() {
        assertEquals("png", ClipboardImageStore.sniffExtension(png()))
        assertEquals("jpg", ClipboardImageStore.sniffExtension(jpeg()))
        assertEquals("gif", ClipboardImageStore.sniffExtension(bytesWith("GIF89a".toByteArray())))
        assertEquals("bmp", ClipboardImageStore.sniffExtension(bytesWith("BM".toByteArray())))
        assertEquals(
            "webp",
            ClipboardImageStore.sniffExtension(
                bytesWith("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.ISO_8859_1))
            )
        )
        // HEIF：4 字节长度 + "ftyp" + brand
        assertEquals(
            "heic",
            ClipboardImageStore.sniffExtension(
                bytesWith("\u0000\u0000\u0000\u0018ftypheic".toByteArray(Charsets.ISO_8859_1))
            )
        )
        assertEquals(
            "avif",
            ClipboardImageStore.sniffExtension(
                bytesWith("\u0000\u0000\u0000\u0018ftypavif".toByteArray(Charsets.ISO_8859_1))
            )
        )
    }

    @Test
    fun `非图片与过短字节不识别`() {
        assertNull(ClipboardImageStore.sniffExtension(bytesWith("%PDF-1.7".toByteArray())))
        assertNull(ClipboardImageStore.sniffExtension(byteArrayOf(1, 2, 3)))
        assertNull(ClipboardImageStore.sniffExtension(ByteArray(0)))
        // ftyp 但 brand 未知（如 mp4 的 isom）→ 不当作图片
        assertNull(
            ClipboardImageStore.sniffExtension(
                bytesWith("\u0000\u0000\u0000\u0018ftypisom".toByteArray(Charsets.ISO_8859_1))
            )
        )
    }

    // ── MIME 映射与判定 ──

    @Test
    fun `MIME 与扩展名互转`() {
        assertEquals("png", ClipboardImageStore.extensionForMime("image/png"))
        assertEquals("jpg", ClipboardImageStore.extensionForMime("image/jpeg"))
        assertEquals("jpg", ClipboardImageStore.extensionForMime("IMAGE/JPEG; charset=binary"))
        assertEquals("heic", ClipboardImageStore.extensionForMime("image/heic"))
        assertNull(ClipboardImageStore.extensionForMime("application/pdf"))
        assertNull(ClipboardImageStore.extensionForMime(null))

        assertEquals("image/png", ClipboardImageStore.mimeForExtension("png"))
        assertEquals("image/jpeg", ClipboardImageStore.mimeForExtension("JPG"))
        assertNull(ClipboardImageStore.mimeForExtension("pdf"))
    }

    @Test
    fun `扩展名判定优先 MIME 其次魔数`() {
        // MIME 可用：以 MIME 为准
        assertEquals("png", ClipboardImageStore.resolveExtension("image/png", jpeg()))
        // MIME 缺失或不可用：回退魔数
        assertEquals("jpg", ClipboardImageStore.resolveExtension(null, jpeg()))
        assertEquals("png", ClipboardImageStore.resolveExtension("application/octet-stream", png()))
        // 两者都不行 → 不可采集
        assertNull(ClipboardImageStore.resolveExtension("application/pdf", bytesWith("%PDF".toByteArray())))
    }

    @Test
    fun `流式入库不改变原图，分段读取也能识别格式并去重`() {
        val store = store()
        val data = jpeg(150_000)
        val stream = object : java.io.ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, minOf(7, len))
        }
        val original = store.saveOriginal(stream, null, data.size.toLong())!!
        val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(data).joinToString("") { "%02x".format(it) }
        assertEquals("clipboard_images/$hash.jpg", original.path)
        assertEquals(original, store.saveOriginal(data.inputStream(), "image/jpeg"))
        assertTrue(data.contentEquals(store.absoluteFile(original.path).readBytes()))
        assertEquals(data.size.toLong(), store.usedBytes())
    }

    @Test
    fun `默认五十兆，手设上限只多读一字节且拒收不留临时文件`() {
        assertEquals(50L * 1024 * 1024, ClipboardImageStore.MAX_IMAGE_BYTES)
        val store = store()
        val data = png(65538).inputStream()
        org.junit.Assert.assertThrows(ClipboardImageStore.TooLarge::class.java) {
            store.saveOriginal(data, "image/png", 65536)
        }
        assertEquals(1, data.available())
        assertNull(store.saveOriginal(ByteArray(0).inputStream(), "image/png"))
        assertNull(store.saveOriginal(ByteArray(64).inputStream(), null))
        assertTrue(ClipboardImageStore.rootDirOf(filesDir()).listFiles()!!.isEmpty())
    }

    @Test
    fun `相对路径换算仅限存储目录内`() {
        val filesDir = filesDir()
        val store = store()
        val inside = store.absoluteFile("clipboard_images/hash.png")
        inside.parentFile?.mkdirs()
        inside.writeBytes(png())

        assertEquals(
            "clipboard_images/hash.png",
            ClipboardImageStore.relativePathOf(filesDir, inside)
        )
        // files/ 根下的其它文件不属于剪贴板图片目录
        val outside = File(filesDir, "rime/xime.yaml").apply {
            parentFile?.mkdirs()
            writeText("x")
        }
        assertNull(ClipboardImageStore.relativePathOf(filesDir, outside))
    }

    @Test
    fun `删除与孤儿清理`() {
        val store = store()
        val keep = store.saveOriginal(png().inputStream(), null)!!.path
        val orphan = store.saveOriginal(png(96).inputStream(), null)!!.path
        // 模拟上次淘汰残留的半成品文件
        File(ClipboardImageStore.rootDirOf(filesDir()), "broken.png.tmp").writeBytes(png())

        assertTrue(store.absoluteFile(orphan).exists())
        assertTrue(store.delete(orphan))
        assertFalse(store.absoluteFile(orphan).exists())

        // 再写一个孤儿（不入库）后清理：只保留已知路径
        val extra = store.saveOriginal(png(80).inputStream(), null)!!.path
        val removed = store.cleanupOrphans(setOf(keep))
        assertTrue("应清理未入库文件与 .tmp", removed >= 1)
        assertTrue(store.absoluteFile(keep).exists())
        assertFalse(store.absoluteFile(extra).exists())
        assertFalse(File(ClipboardImageStore.rootDirOf(filesDir()), "broken.png.tmp").exists())
    }

    @Test
    fun `旧 ZIP 流式落原件，超限后仍能继续导入下一张`() = runBlocking {
        val store = store()
        val first = File(filesDir(), "big.png").apply { writeBytes(png(100_000)) }
        val second = File(filesDir(), "ok.png").apply { writeBytes(png(4096)) }
        val archive = File(filesDir(), "old.zip")
        archive.outputStream().use {
            ClipboardTransferArchive.write(it, "test", linkedMapOf("big.png" to first, "ok.png" to second))
        }
        val imported = archive.inputStream().use {
            ClipboardTransferArchive.streamImages(it, mapOf("big.png" to 1L, "ok.png" to 2L)) { _, stream, _ ->
                try {
                    val original = store.saveOriginal(stream, null, maxBytes = 4096)
                    original != null && store.absoluteFile(original.path).readBytes().contentEquals(png(4096))
                } catch (_: ClipboardImageStore.TooLarge) {
                    false
                }
            }
        }
        assertEquals(setOf("ok.png"), imported)
        assertEquals(4096L, store.usedBytes())
    }
}
