package com.kingzcheung.xime.stats

import android.content.Context
import android.os.SystemClock
import com.kingzcheung.xime.settings.PrivacyInput
import com.kingzcheung.xime.stats.TypingStatsData.Combo
import com.kingzcheung.xime.stats.TypingStatsData.Day
import java.io.File
import java.util.TimeZone
import java.util.concurrent.Executors

/**
 * 打字统计的记录入口。只在本机计数，不记录、不保存、不发送打过的任何文字。
 *
 * 打字路径上只做内存里的加法（一把不争用的锁，微秒级），不读写磁盘；
 * 键盘收起时才在后台线程写一次文件。无痕（手动无痕、密码框、不学习的输入框、剪贴板搜索）时什么都不记。
 */
object TypingStats {
    private const val FILE_NAME = "typing_stats.txt"
    const val PREF_ENABLED = "typing_stats_enabled"

    private val lock = Any()
    private val fileLock = Any()
    private val io = Executors.newSingleThreadExecutor { Thread(it, "typing-stats").apply { isDaemon = true } }
    private var generation = 0L
    @Volatile private var appContext: Context? = null
    @Volatile private var enabled = true
    @Volatile private var loaded = false
    private var data = TypingStatsData()
    private var dirty = false

    // 速度：一段连续打字（间隔不超过 ACTIVE_GAP_MS）的字数和时长，停下来时结算最快纪录。
    private var lastTypedAt = 0L
    private var burstChars = 0L
    private var burstMs = 0L

    // 按输入方式分开记：按键和点选候选发生在上屏之前，先攒着，下一次上屏时记到那次上屏的输入方式上。
    private var pendingKeys = 0L
    private var pendingDeletes = 0L
    private var pendingPicks = 0L
    private var pendingFirstPicks = 0L

    /** 输入法服务和设置页启动时调用；读盘在后台线程。 */
    fun init(context: Context) {
        if (appContext != null) return
        val app = context.applicationContext
        appContext = app
        enabled = prefs(app).getBoolean(PREF_ENABLED, true)
        io.execute { ensureLoaded() }
    }

    private fun prefs(context: Context) =
        com.kingzcheung.xime.settings.SettingsPreferences.getPrefsPublic(context)

    private fun recording(): Boolean =
        enabled && appContext?.let { !PrivacyInput.isEnabled(it) } == true

    /** 屏幕键盘按下一个键（含删除键）。 */
    fun onKeyDown(key: String) {
        if (!recording()) return
        val today = today()
        synchronized(lock) {
            data.add(today, Day.KEYS, 1)
            pendingKeys++
            if (key == "delete") { data.add(today, Day.DELETES, 1); pendingDeletes++ }
            dirty = true
        }
    }

    /**
     * 文字上屏。[softKeyboard] 为 false（接着实体键盘）时这些字不进码长。
     * 粘贴只记字数，不算打字量、不算速度。[combo] 是这次上屏的「语言 · 方案 · 布局」；语音不传时记成「语音」。
     */
    fun onCommit(text: String, isPaste: Boolean, source: TypingStatsData.Source, softKeyboard: Boolean = true,
        combo: TypingStatsCombo? = null) {
        if (!recording()) return
        val chars = TypingStatsText.countChars(text)
        if (chars == 0L) return
        val now = System.currentTimeMillis()
        val today = dayIndex(now)
        val elapsed = SystemClock.elapsedRealtime()
        synchronized(lock) {
            dirty = true
            if (isPaste) {
                data.add(today, Day.PASTED, chars)
                clearPendingLocked()
                endTypingSessionLocked()
                return
            }
            data.add(today, Day.CHARS, chars)
            // 语音字数已计入 CHARS，另记一份用于每日语音统计。
            if (source == TypingStatsData.Source.VOICE) data.add(today, Day.VOICE_CHARS, chars)
            data.hours[hourOf(now)] += chars
            data.sources[source.ordinal] += chars
            val keyed = softKeyboard && source != TypingStatsData.Source.VOICE && source != TypingStatsData.Source.HANDWRITING
            if (keyed) data.add(today, Day.KEY_CHARS, chars)
            val c = (combo ?: if (source == TypingStatsData.Source.VOICE) TypingStatsCombo.VOICE else null)
                ?.let { data.combo(it.id, it.label) }
            if (c != null) {
                c.counts[Combo.CHARS] += chars
                data.markComboDay(c, today)
                if (keyed) {
                    c.counts[Combo.KEY_CHARS] += chars
                    c.counts[Combo.KEYS] += pendingKeys
                    c.counts[Combo.DELETES] += pendingDeletes
                }
                c.counts[Combo.PICKS] += pendingPicks
                c.counts[Combo.FIRST_PICKS] += pendingFirstPicks
            }
            clearPendingLocked()
            // 语音上屏结束当前打字段，避免后续打字把语音间隔计入速度。
            if (source == TypingStatsData.Source.VOICE) {
                endTypingSessionLocked()
                return
            }
            val gap = elapsed - lastTypedAt
            if (lastTypedAt > 0 && gap in 0..TypingStatsData.ACTIVE_GAP_MS) {
                data.add(today, Day.ACTIVE_MS, gap)
                data.add(today, Day.ACTIVE_CHARS, chars)
                if (c != null) { c.counts[Combo.ACTIVE_MS] += gap; c.counts[Combo.ACTIVE_CHARS] += chars }
                burstMs += gap
                burstChars += chars
            } else {
                finishBurstLocked()
            }
            lastTypedAt = elapsed
        }
    }

    /**
     * 点选了第 [index] 个候选。
     *
     * [correction] 是该候选的纠错标记（没纠错为空）；[typedCode] 是本次键入串，
     * [word] 是上屏的词——纠错统计靠"键入串 vs 词的规范编码"判断错的是哪个字母。
     */
    fun onCandidatePicked(index: Int, correction: String, typedCode: String = "", word: String = "") {
        if (!recording()) return
        val today = today()
        // 只有确实是纠错候选时才去反查规范编码（要读引擎，不能每点一次都付这个代价）
        val intended = if (correction.isEmpty() || word.isEmpty()) "" else
            runCatching {
                com.kingzcheung.xime.rime.RimeEngine.getInstance().lookupText(word)
                    .replace(" ", "")
                    .lowercase()
            }.getOrDefault("")
        synchronized(lock) {
            data.recordPick(today, index, correction, typedCode.lowercase(), intended)
            pendingPicks++
            if (index == 0) pendingFirstPicks++
            dirty = true
        }
    }

    /** 选了联想词；只记字数。 */
    fun onAssociationPicked(word: String) {
        if (!recording()) return
        val chars = TypingStatsText.countChars(word)
        if (chars == 0L) return
        val today = today()
        synchronized(lock) { data.add(today, Day.ASSOC_CHARS, chars); dirty = true }
    }

    /** 键盘收起：结算这一段速度，后台写盘。 */
    fun flush() {
        zone = TimeZone.getDefault()
        synchronized(lock) {
            endTypingSessionLocked()
            clearPendingLocked()
            if (!dirty) return
        }
        io.execute { save() }
    }

    /** 给统计页：读盘（如还没读）后的一份拷贝。在后台线程调用。 */
    fun snapshot(context: Context): TypingStatsData {
        init(context)
        ensureLoaded()
        synchronized(lock) {
            val copy = data.copy()
            // 正在打的这一段也算进最快纪录，页面上不用等键盘收起。
            if (burstMs >= MIN_BURST_MS && burstChars >= MIN_BURST_CHARS) {
                TypingStatsData.speedOf(burstChars, burstMs)?.let { if (it > copy.bestSpeed) copy.bestSpeed = it }
            }
            return copy
        }
    }

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(PREF_ENABLED, true)

    fun setEnabled(context: Context, value: Boolean) {
        init(context)
        enabled = value
        prefs(context).edit().putBoolean(PREF_ENABLED, value).apply()
    }

    /**
     * 导出当前统计为文本（与 `typing_stats.txt` 同格式），供备份打包与手动导出。
     *
     * 先结算当前这一段的速度纪录并裁剪过期日，导出的是"现在"的内容，
     * 而不是上次键盘收起时落盘的那份。
     */
    fun exportText(context: Context): String {
        init(context)
        ensureLoaded()
        synchronized(lock) {
            finishBurstLocked()
            zone = TimeZone.getDefault()
            data.prune(today())
            return data.encode()
        }
    }

    /**
     * 用给定文本覆盖当前统计（备份恢复 / 手动导入）。
     *
     * 解析不出任何计数时保持原数据不变并返回 false——空文件或坏文件不该把已有统计抹掉。
     */
    fun replaceFromText(context: Context, text: String): Boolean {
        init(context)
        if (!isUsableBackupText(text)) return false
        val target = file() ?: return false
        val ok = synchronized(fileLock) {
            val written = writeTextAtomic(target, text)
            if (written) {
                val parsed = runCatching { TypingStatsData.decode(text) }.getOrNull()
                if (parsed != null) {
                    synchronized(lock) {
                        generation++
                        data = parsed
                        dirty = false
                        loaded = true
                        lastTypedAt = 0; burstChars = 0; burstMs = 0
                        clearPendingLocked()
                    }
                }
            }
            written
        }
        return ok
    }

    /**
     * 备份恢复写入统计文件：校验文本后原子覆盖并丢弃内存态。
     *
     * 与后台 [save] 共用 [fileLock] 和代际校验，避免恢复前积压的异步写把刚恢复的统计盖回去；
     * 空文件/坏文件不覆盖本机已有统计（与 [replaceFromText] 同口径）。
     */
    fun restoreFromBackup(filesDir: File, text: String): Boolean {
        if (!isUsableBackupText(text)) return false
        val target = File(filesDir, FILE_NAME)
        val ok = synchronized(fileLock) {
            val written = writeTextAtomic(target, text)
            if (written) invalidateLoaded()
            written
        }
        return ok
    }

    /** 只有能解析出至少一天或累计字数的文本才允许覆盖现有统计。 */
    private fun isUsableBackupText(text: String): Boolean {
        val parsed = runCatching { TypingStatsData.decode(text) }.getOrNull() ?: return false
        return parsed.days.isNotEmpty() || parsed.total[Day.CHARS] != 0L
    }

    private fun writeTextAtomic(target: File, text: String): Boolean = runCatching {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            target.delete()
            if (!tmp.renameTo(target)) {
                tmp.delete()
                return@runCatching false
            }
        }
        true
    }.getOrDefault(false)

    /**
     * 丢弃内存态，下次读取重新从磁盘加载。
     *
     * 备份恢复把新的 `typing_stats.txt` 写进 filesDir 之后必须调用一次，
     * 否则内存里还是旧数据，下一次 [flush] 会把刚恢复的内容覆盖回去。
     */
    fun invalidateLoaded() {
        // 恢复备份会把 kime_settings.typing_stats_enabled 一起换掉，内存开关也要跟着同步。
        appContext?.let { ctx -> enabled = prefs(ctx).getBoolean(PREF_ENABLED, true) }
        synchronized(fileLock) {
            synchronized(lock) {
                generation++
                data = TypingStatsData()
                dirty = false
                loaded = false
                lastTypedAt = 0; burstChars = 0; burstMs = 0
                clearPendingLocked()
            }
        }
    }

    /** 恢复备份后重新读取「记录打字统计」开关（invalidateLoaded 在冷进程可能还没绑 Context）。 */
    fun reloadEnabled(context: Context) {
        enabled = prefs(context).getBoolean(PREF_ENABLED, true)
    }

    /** 清空统计（内存 + 文件一起删）；设置页提供入口。 */
    fun clear(context: Context) {
        init(context)
        val gen = synchronized(lock) {
            generation++
            data = TypingStatsData()
            dirty = false
            lastTypedAt = 0; burstChars = 0; burstMs = 0
            clearPendingLocked()
            generation
        }
        io.execute {
            synchronized(fileLock) {
                // 排队删除期间若恢复了备份/导入了统计，不能把新文件删掉。
                if (synchronized(lock) { generation } == gen) runCatching { file()?.delete() }
            }
        }
    }

    fun today(): Int = dayIndex(System.currentTimeMillis())

    /** TimeZone.getDefault() 每次都复制一份；按键路径上用存下的这份，键盘收起时再换新（换了时区跟着变）。 */
    @Volatile private var zone: TimeZone = TimeZone.getDefault()

    fun dayIndex(millis: Long): Int {
        val local = millis + zone.getOffset(millis)
        return Math.floorDiv(local, 86_400_000L).toInt()
    }

    private fun hourOf(millis: Long): Int {
        val local = millis + zone.getOffset(millis)
        return (Math.floorMod(local, 86_400_000L) / 3_600_000L).toInt()
    }

    private const val MIN_BURST_MS = 10_000L
    private const val MIN_BURST_CHARS = 10L

    private fun clearPendingLocked() {
        pendingKeys = 0; pendingDeletes = 0; pendingPicks = 0; pendingFirstPicks = 0
    }

    private fun endTypingSessionLocked() {
        finishBurstLocked()
        lastTypedAt = 0
    }

    private fun finishBurstLocked() {
        if (burstMs >= MIN_BURST_MS && burstChars >= MIN_BURST_CHARS) {
            TypingStatsData.speedOf(burstChars, burstMs)?.let { if (it > data.bestSpeed) data.bestSpeed = it }
        }
        burstChars = 0; burstMs = 0
    }

    private fun file(): File? = appContext?.filesDir?.let { File(it, FILE_NAME) }

    private val loadLock = Any()

    private fun ensureLoaded() {
        while (true) {
            if (loaded) return
            synchronized(loadLock) {
                if (loaded) return
                val gen = synchronized(lock) { generation }
                val stored = runCatching { file()?.takeIf { it.exists() }?.readText() }.getOrNull()
                    ?.let { runCatching { TypingStatsData.decode(it) }.getOrNull() }
                synchronized(lock) {
                    // 读盘期间若发生了恢复/导入（代际已变），丢弃这份旧快照并重读。
                    if (gen == generation) {
                        if (stored != null) data = stored.plus(data)
                        loaded = true
                        return
                    }
                }
            }
        }
    }

    private fun save() {
        ensureLoaded()
        val snapshot = synchronized(lock) {
            if (!dirty) return
            dirty = false
            data.prune(today())
            generation to data.encode()
        }
        val target = file() ?: return
        synchronized(fileLock) {
            // 快照生成后若被恢复/导入替换，旧内存数据不得再写回磁盘。
            if (synchronized(lock) { generation } != snapshot.first) return
            // 先写临时文件再改名，写到一半断电也不会把旧统计弄坏。
            writeTextAtomic(target, snapshot.second)
        }
    }
}
