package com.kingzcheung.xime.service.english

import android.content.Context
import android.os.Process
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * 加载 HeliBoard 4.2 现成的 libjni_latinime.so（BRO-467，自写）。
 *
 * 五个同名 Java 类的静态块都调 [load]；但真正的 System.loadLibrary 只在 [loadVerified]
 * 核过本包里那份库（进程 ABI、长度、SHA-256 和清单一致）之后做一次。没核过就调用
 * Java 类的 native 方法会抛 UnsatisfiedLinkError，由加载器接住并退回不纠错。
 * 只记原因码，不记输入内容。
 */
object HeliNative {
    const val LIB_NAME = "jni_latinime"

    @Volatile private var verified = false
    @Volatile var loaded = false
        private set
    /** 失败原因码（null = 没失败或还没试）。 */
    @Volatile var failure: String? = null
        private set

    /** 供五个 Java 类的静态块调用：只有已核过才加载，否则什么都不做。 */
    @JvmStatic
    @Synchronized
    fun load() {
        if (!verified || loaded || failure != null) return
        try {
            System.loadLibrary(LIB_NAME)
            loaded = true
        } catch (t: Throwable) {
            failure = "load:${t.javaClass.simpleName}"
        }
    }

    /**
     * 后台调用：核对本包里对应 ABI 的库，再加载一次（JNI_OnLoad 在这里注册五类 native 方法）。
     * @param libs 清单里的 ABI → (APK 条目、长度、SHA-256)
     */
    @Synchronized
    fun loadVerified(context: Context, libs: Map<String, LibSpec>): Boolean {
        if (loaded) return true
        if (failure != null) return false
        val reason = verify(context, libs)
        if (reason != null) {
            failure = reason
            return false
        }
        verified = true
        load()
        return loaded
    }

    data class LibSpec(val entry: String, val length: Long, val sha256: String)

    private fun verify(context: Context, libs: Map<String, LibSpec>): String? {
        val is64 = Process.is64Bit()
        val abis = (if (is64) android.os.Build.SUPPORTED_64_BIT_ABIS else android.os.Build.SUPPORTED_32_BIT_ABIS)
            .toList()
        val apks = buildList {
            add(context.applicationInfo.sourceDir)
            context.applicationInfo.splitSourceDirs?.let { addAll(it) }
        }
        // 进程 ABI 优先顺序里，第一个在包里真有这份库的 ABI 就是系统会加载的那份。
        for (abi in abis) {
            val entryName = "lib/$abi/lib$LIB_NAME.so"
            for (apk in apks) {
                val found = runCatching {
                    ZipFile(apk).use { zip ->
                        val entry = zip.getEntry(entryName) ?: return@use null
                        val spec = libs[abi] ?: return@use "abi_not_in_manifest"
                        if (spec.entry != entryName) return@use "entry_mismatch"
                        if (entry.size != spec.length) return@use "lib_length"
                        val sha = zip.getInputStream(entry).use { sha256(it) }
                        if (!sha.equals(spec.sha256, ignoreCase = true)) "lib_hash" else ""
                    }
                }.getOrElse { "apk_read" }
                if (found != null) return found.ifEmpty { null }
            }
        }
        // 老式打包（库解压到 nativeLibraryDir）时也核一次
        val extracted = File(context.applicationInfo.nativeLibraryDir ?: "", "lib$LIB_NAME.so")
        if (extracted.isFile) {
            val abi = abis.firstOrNull { libs[it] != null } ?: return "abi_not_in_manifest"
            val spec = libs.getValue(abi)
            if (extracted.length() != spec.length) return "lib_length"
            val sha = extracted.inputStream().use { sha256(it) }
            return if (sha.equals(spec.sha256, ignoreCase = true)) null else "lib_hash"
        }
        return "lib_missing"
    }

    internal fun sha256(input: java.io.InputStream): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
