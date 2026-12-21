package com.kingzcheung.xime.service

import android.content.Context
import com.kingzcheung.xime.util.FileLogger

/**
 * 按 App 记住中英（Owner 12-17）：键盘在每个 App 里沿用他上一次在这个 App 里选的中 / 英。
 *
 * - 每个 App（EditorInfo.packageName）落盘记两样：上一次手动选的中 / 英、最后一次在这个 App 里用键盘的时间。
 * - 弹出时：有记录且距最后使用 ≤ [TTL_MS]（30 天）→ 用记录并刷新时间；没有或过期 → 英文，过期记录删掉。
 * - 只有手动切换成功（USER_TOGGLE）才写语言；弹出 / 收起只刷新时间，不按键写盘。
 * - 密码框始终英文，不读不写记录。条数封顶 [MAX_ENTRIES]，按最后使用时间淘汰最旧的。
 */
internal object AppLanguageRule {
    /** 多久没在这个 App 里用键盘就回到英文（天）。 */
    const val TTL_DAYS = 30L
    const val TTL_MS = TTL_DAYS * 24L * 60L * 60L * 1000L

    /** 最多记多少个 App。 */
    const val MAX_ENTRIES = 200

    /** 一个 App 的记录：[ascii] = true 英文 / false 中文。 */
    data class Entry(val ascii: Boolean, val lastUsedMs: Long)

    /** 记录还算数：距最后使用 ≤ 30 天（正好 30 天也算；系统时间往回拨的也算）。 */
    fun isFresh(entry: Entry, nowMs: Long): Boolean = nowMs - entry.lastUsedMs <= TTL_MS

    /** 新会话的目标中英：密码框英文；有没过期的记录用记录；否则英文。 */
    fun startAscii(entry: Entry?, isPassword: Boolean, nowMs: Long): Boolean = when {
        isPassword -> true
        entry != null && isFresh(entry, nowMs) -> entry.ascii
        else -> true
    }

    /** 这次切换要不要写记录：只认用户手动切换，密码框和没有包名的不写；面板同步不算。 */
    fun shouldRecord(reason: AsciiModeController.Reason, isPassword: Boolean, pkg: String?): Boolean =
        reason == AsciiModeController.Reason.USER_TOGGLE && !isPassword && !pkg.isNullOrEmpty()

    /** 超出上限时要删的包名：按最后使用时间从旧到新，删到只剩 [max] 条。 */
    fun evictions(entries: Map<String, Entry>, max: Int = MAX_ENTRIES): List<String> {
        if (entries.size <= max) return emptyList()
        return entries.entries
            .sortedWith(compareBy<Map.Entry<String, Entry>> { it.value.lastUsedMs }.thenBy { it.key })
            .take(entries.size - max)
            .map { it.key }
    }

    /** 落盘格式：`en:<毫秒>` / `zh:<毫秒>`。 */
    fun encode(entry: Entry): String = (if (entry.ascii) "en:" else "zh:") + entry.lastUsedMs

    /** 解析落盘值；格式不对返回 null（当没有记录）。 */
    fun decode(raw: String?): Entry? {
        if (raw == null || raw.length < 4 || raw[2] != ':') return null
        val ascii = when (raw.substring(0, 2)) {
            "en" -> true
            "zh" -> false
            else -> return null
        }
        val time = raw.substring(3).toLongOrNull() ?: return null
        return Entry(ascii, time)
    }
}

/** 记录的存储（便于单测换成内存版）。 */
internal interface AppLanguageStore {
    fun get(pkg: String): String?
    fun all(): Map<String, String>
    fun put(pkg: String, value: String)
    fun remove(pkgs: Collection<String>)
}

/** 单独的偏好文件，不和设置混在一起；apply() 异步落盘，不阻塞调用线程。 */
private class PrefsAppLanguageStore(context: Context) : AppLanguageStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun get(pkg: String): String? = prefs.getString(pkg, null)

    override fun all(): Map<String, String> =
        prefs.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()

    override fun put(pkg: String, value: String) {
        prefs.edit().putString(pkg, value).apply()
    }

    override fun remove(pkgs: Collection<String>) {
        if (pkgs.isEmpty()) return
        prefs.edit().apply { pkgs.forEach { remove(it) } }.apply()
    }

    companion object {
        const val PREFS_NAME = "app_language_memory"
    }
}

/**
 * 按 App 的中英记录（规则见 [AppLanguageRule]）。主线程（弹出 / 收起）和按键线程（手动切换）都会调，方法互斥。
 * 读写失败只记日志，按没有记录处理（英文），不影响打字。
 */
internal class AppLanguageMemory(
    private val store: AppLanguageStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    /**
     * 键盘在 [pkg] 里开始新会话：返回目标 ascii。
     * 有没过期的记录 → 用记录并刷新时间；过期 → 删掉、英文；没有 → 英文。密码框英文且不读不写。
     */
    fun decideOnShow(pkg: String?, isPassword: Boolean): Boolean {
        if (isPassword || pkg.isNullOrEmpty()) return true
        return synchronized(lock) { decideLocked(pkg) }
    }

    private fun decideLocked(pkg: String): Boolean =
        runCatching {
            val now = clock()
            val entry = AppLanguageRule.decode(store.get(pkg))
            val ascii = AppLanguageRule.startAscii(entry, false, now)
            when {
                entry == null -> Unit
                AppLanguageRule.isFresh(entry, now) -> store.put(pkg, AppLanguageRule.encode(entry.copy(lastUsedMs = now)))
                else -> {
                    store.remove(listOf(pkg))
                    FileLogger.i(XimeInputMethodService.TAG, "AppLanguageMemory: $pkg 记录过期（>${AppLanguageRule.TTL_DAYS} 天），已清，回到英文")
                }
            }
            ascii
        }.getOrElse {
            FileLogger.w(XimeInputMethodService.TAG, "AppLanguageMemory: decide failed for $pkg", it)
            true
        }

    /** 键盘在 [pkg] 里收起：有没过期的记录就刷新时间；过期的删掉。没有记录不新建。 */
    fun touch(pkg: String?, isPassword: Boolean) {
        if (isPassword || pkg.isNullOrEmpty()) return
        synchronized(lock) { touchLocked(pkg) }
    }

    private fun touchLocked(pkg: String) {
        runCatching {
            val entry = AppLanguageRule.decode(store.get(pkg)) ?: return
            val now = clock()
            if (AppLanguageRule.isFresh(entry, now)) {
                store.put(pkg, AppLanguageRule.encode(entry.copy(lastUsedMs = now)))
            } else {
                store.remove(listOf(pkg))
            }
        }.onFailure { FileLogger.w(XimeInputMethodService.TAG, "AppLanguageMemory: touch failed for $pkg", it) }
    }

    /** 用户在 [pkg] 里手动切换成功：记下这次选的中英和时间，超上限淘汰最旧的。 */
    fun record(pkg: String?, ascii: Boolean) {
        if (pkg.isNullOrEmpty()) return
        synchronized(lock) { recordLocked(pkg, ascii) }
    }

    private fun recordLocked(pkg: String, ascii: Boolean) {
        runCatching {
            store.put(pkg, AppLanguageRule.encode(AppLanguageRule.Entry(ascii, clock())))
            val all = store.all()
            if (all.size > AppLanguageRule.MAX_ENTRIES) {
                val parsed = all.mapNotNull { (k, v) -> AppLanguageRule.decode(v)?.let { k to it } }.toMap()
                // 解析不了的脏值一并清掉
                val broken = all.keys - parsed.keys
                store.remove(broken + AppLanguageRule.evictions(parsed))
            }
            FileLogger.i(XimeInputMethodService.TAG, "AppLanguageMemory: $pkg 记为${if (ascii) "英文" else "中文"}")
        }.onFailure { FileLogger.w(XimeInputMethodService.TAG, "AppLanguageMemory: record failed for $pkg", it) }
    }

    companion object {
        fun forContext(context: Context): AppLanguageMemory = AppLanguageMemory(PrefsAppLanguageStore(context))
    }
}
