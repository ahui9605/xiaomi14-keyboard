package com.kingzcheung.xime.analytics

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.LockSupport
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * 本地全维度打字行为非阻塞记录器。
 *
 * 设计要点：
 * 1. `record(...)` 仅做开关判断、敏感框硬拦截、轻量对象构造与有界队列 `offer`，绝不在主线程做 IO 或 JSON 序列化。
 * 2. 独立单线程后台写入器按日滚动写 `events_YYYYMMDD.jsonl`，每 64 条或 2 秒 flush 一次。
 * 3. 超空间上限时按日期从旧到新自动删除最旧 JSONL 文件；可用空间低于 5 GiB 安全阀时自动暂停落盘。
 * 4. 所有时间、目录、磁盘可用空间均支持依赖注入，方便 JVM 单元测试 100% 覆盖。
 */
class TypingBehaviorRecorder(
    private val baseDir: File,
    enabled: Boolean = false,
    limit: TypingAnalyticsLimit = TypingAnalyticsLimit.DEFAULT,
    private val queueCapacity: Int = DEFAULT_QUEUE_CAPACITY,
    private val flushBatchSize: Int = FLUSH_BATCH_SIZE,
    private val flushIntervalMs: Long = FLUSH_INTERVAL_MS,
    private val minFreeBytes: Long = MIN_FREE_BYTES,
    private val wallClockMs: () -> Long = { System.currentTimeMillis() },
    private val uptimeClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val usableSpaceProvider: (File) -> Long = { dir -> resolveUsableSpace(dir) },
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) : Closeable {

    private data class QueuedEntry(
        val generation: Long,
        val record: TypingEventRecord,
    )

    @Volatile
    private var enabledFlag: Boolean = enabled

    @Volatile
    private var limitValue: TypingAnalyticsLimit = limit

    /** 仅供单元测试注入小容量上限，验证真实写入路径下的按日期淘汰逻辑。 */
    @Volatile
    internal var maxBytesOverrideForTest: Long? = null

    @Volatile
    private var pausedLowSpaceFlag: Boolean = false

    @Volatile
    private var currentContext: TypingSessionContext = TypingSessionContext()

    @Volatile
    private var closed: Boolean = false

    private val queue = ArrayBlockingQueue<QueuedEntry>(queueCapacity.coerceAtLeast(1))
    private val generation = AtomicLong(1L)
    private val seqCounter = AtomicLong(0L)
    private val sessionCounter = AtomicLong(0L)
    private val droppedCounter = AtomicLong(0L)

    // 用于追踪上次按键单调时间，便于调用方计算 gapMs。
    private val lastKeyUpMs = AtomicLong(-1L)

    // 后台写入线程协调状态（热路径不加锁）。
    private val writerInitLock = Any()
    private val fileLock = ReentrantLock()
    private val flushWaitLock = ReentrantLock()
    private val flushDoneCondition = flushWaitLock.newCondition()
    private val flushTargetSeq = AtomicLong(0L)
    private val flushCompletedSeq = AtomicLong(0L)
    private val writerParked = AtomicBoolean(false)
    private val shutdownRequested = AtomicBoolean(false)

    @Volatile
    private var writerThread: Thread? = null

    // 以下状态仅在持有 fileLock 时读写。
    private var activeDate: String? = null
    private var activeFile: File? = null
    private var activeWriter: BufferedWriter? = null
    private val fileCounts = LinkedHashMap<String, Long>()
    private var metaLoaded = false
    private var cachedDiskBytes = 0L
    private var cachedFileCount = 0
    private var cachedOldestDate: String? = null
    private var cachedNewestDate: String? = null
    private var cachedEventCount = 0L

    private val metaFile: File
        get() = File(baseDir, META_FILE_NAME)

    /** 更新当前会话上下文；若编辑器处于敏感状态，后续 `record(payload)` 会自动拦截。 */
    fun updateContext(context: TypingSessionContext) {
        currentContext = context
    }

    /** 开启新会话并返回单调递增的会话 ID。 */
    fun startSession(
        pkg: String,
        field: String = "plain",
        mode: String = "zh",
        schema: String = "",
        orient: String = "portrait",
        layoutId: String = "",
        isSecretEditor: Boolean = false,
        noPersonalizedLearning: Boolean = false,
        isPasswordOrTerminal: Boolean = false,
        privacyInputEnabled: Boolean = false,
    ): Long {
        val sid = sessionCounter.incrementAndGet()
        lastKeyUpMs.set(-1L)
        currentContext = TypingSessionContext(
            sid = sid,
            pkg = pkg,
            field = field,
            mode = mode,
            schema = schema,
            orient = orient,
            layoutId = layoutId,
            isSecretEditor = isSecretEditor,
            noPersonalizedLearning = noPersonalizedLearning,
            isPasswordOrTerminal = isPasswordOrTerminal,
            privacyInputEnabled = privacyInputEnabled,
        )
        return sid
    }

    /** 计算距上次按键落下的毫秒间隔（首个按键返回 0），并更新上次时间。 */
    fun nextKeyGapMs(): Long {
        if (!enabledFlag || isCurrentContextBlocked()) return 0L
        val now = uptimeClockMs()
        val prev = lastKeyUpMs.getAndSet(now)
        return if (prev < 0L || now < prev) 0L else now - prev
    }

    /** 判断当前上下文是否被隐私规则硬拦截。 */
    fun isCurrentContextBlocked(): Boolean {
        val ctx = currentContext
        return TypingAnalyticsPrivacy.isBlocked(
            isSecretEditor = ctx.isSecretEditor,
            noPersonalizedLearning = ctx.noPersonalizedLearning,
            isPasswordOrTerminal = ctx.isPasswordOrTerminal,
            privacyInputEnabled = ctx.privacyInputEnabled,
        )
    }

    /** 开关本地详细记录；关闭时会异步请求把队列内未落盘的旧事件排空。 */
    fun setEnabled(enabled: Boolean) {
        enabledFlag = enabled
        if (enabled && !closed) {
            ensureWriterStarted()
        } else {
            flushAsync()
        }
    }

    fun isEnabled(): Boolean = enabledFlag

    /** 调整空间上限档位，并在下次后台循环触发空间裁剪。 */
    fun setLimit(limit: TypingAnalyticsLimit) {
        limitValue = limit
        if (!closed && writerThread != null) {
            flushAsync()
        }
    }

    fun getLimit(): TypingAnalyticsLimit = limitValue

    /**
     * 使用当前会话上下文异步记录一条事件（零 IO、零 JSON 序列化、非阻塞）。
     *
     * @return 成功入队返回 `true`；关闭、未开启、命中敏感框拦截或队列已满时返回 `false`。
     */
    fun record(payload: TypingEventPayload): Boolean {
        val ctx = currentContext
        return recordInternal(
            ctx = ctx,
            payload = payload,
            isSecretEditor = ctx.isSecretEditor,
            noPersonalizedLearning = ctx.noPersonalizedLearning,
            isPasswordOrTerminal = ctx.isPasswordOrTerminal,
            privacyInputEnabled = ctx.privacyInputEnabled,
        )
    }

    /**
     * 显式传入隐私判定参数异步记录一条事件（供 `ImeKeyRouter` / `KeyButton` 等直接调用）。
     *
     * 任何敏感标志为 `true` 时立即返回 `false`，不读取时钟、不递增序号、不入队。
     */
    fun record(
        payload: TypingEventPayload,
        isSecretEditor: Boolean,
        noPersonalizedLearning: Boolean,
        isPasswordOrTerminal: Boolean,
        privacyInputEnabled: Boolean = false,
        contextOverride: TypingSessionContext? = null,
    ): Boolean {
        return recordInternal(
            ctx = contextOverride ?: currentContext,
            payload = payload,
            isSecretEditor = isSecretEditor,
            noPersonalizedLearning = noPersonalizedLearning,
            isPasswordOrTerminal = isPasswordOrTerminal,
            privacyInputEnabled = privacyInputEnabled,
        )
    }

    private fun recordInternal(
        ctx: TypingSessionContext,
        payload: TypingEventPayload,
        isSecretEditor: Boolean,
        noPersonalizedLearning: Boolean,
        isPasswordOrTerminal: Boolean,
        privacyInputEnabled: Boolean,
    ): Boolean {
        if (!enabledFlag || closed) return false
        if (
            TypingAnalyticsPrivacy.isBlocked(
                isSecretEditor = isSecretEditor,
                noPersonalizedLearning = noPersonalizedLearning,
                isPasswordOrTerminal = isPasswordOrTerminal,
                privacyInputEnabled = privacyInputEnabled,
            )
        ) {
            return false
        }
        val gen = generation.get()
        val header = TypingEventHeader(
            v = TYPING_ANALYTICS_SCHEMA_VERSION,
            seq = seqCounter.incrementAndGet(),
            ts = wallClockMs(),
            up = uptimeClockMs(),
            sid = ctx.sid,
            pkg = ctx.pkg,
            field = ctx.field,
            mode = ctx.mode,
            schema = ctx.schema,
            orient = ctx.orient,
            layoutId = if (payload is TypingEventPayload.Layout) payload.layoutId else ctx.layoutId,
        )
        val entry = QueuedEntry(gen, TypingEventRecord(header, payload))
        if (!queue.offer(entry)) {
            droppedCounter.incrementAndGet()
            wakeWriter()
            return false
        }
        ensureWriterStarted()
        if (queue.size >= flushBatchSize || writerParked.get()) {
            wakeWriter()
        }
        return true
    }

    /** 异步请求后台线程尽快 flush 已入队事件。 */
    fun flushAsync() {
        if (closed) return
        flushTargetSeq.incrementAndGet()
        if (writerThread != null) {
            wakeWriter()
        }
    }

    /** 同步等待后台线程把当前已入队事件处理完毕（用于导出前、切后台或单元测试）。 */
    fun flushSync(timeoutMs: Long = 5_000L): Boolean {
        if (closed) return true
        if (writerThread == null) {
            // 尚未启动线程且队列为空时直接刷新空间/元数据状态即可。
            if (queue.isEmpty()) {
                fileLock.withLock {
                    ensureMetaLoadedLocked()
                    refreshDiskStatsLocked()
                }
                return true
            }
            ensureWriterStarted()
        }
        val target = flushTargetSeq.incrementAndGet()
        wakeWriter()
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.coerceAtLeast(1L))
        flushWaitLock.withLock {
            while (flushCompletedSeq.get() < target) {
                val remaining = deadlineNanos - System.nanoTime()
                if (remaining <= 0L) return false
                wakeWriter()
                flushDoneCondition.awaitNanos(remaining)
            }
        }
        return true
    }

    /**
     * 安全清空所有已落盘 `events_*.jsonl`、临时文件与统计元数据。
     * 通过递增 generation 丢弃队列里仍在飞行中的旧事件，防止并发写回已删除文件。
     */
    fun clearAll() {
        generation.incrementAndGet()
        queue.clear()
        droppedCounter.set(0L)
        lastKeyUpMs.set(-1L)
        fileLock.withLock {
            closeActiveWriterLocked()
            if (baseDir.exists()) {
                val files = baseDir.listFiles().orEmpty()
                for (file in files) {
                    if (
                        isEventFile(file.name) ||
                        file.name.endsWith(".tmp") ||
                        file.name.endsWith(".part") ||
                        file.name == META_FILE_NAME
                    ) {
                        file.delete()
                    }
                }
            }
            fileCounts.clear()
            metaLoaded = true
            cachedEventCount = 0L
            cachedDiskBytes = 0L
            cachedFileCount = 0
            cachedOldestDate = null
            cachedNewestDate = null
            pausedLowSpaceFlag = false
        }
    }

    /** 返回当前统计快照（线程安全，可供设置页直接展示）。 */
    fun snapshotStats(): TypingAnalyticsStats {
        val usable = safeUsableSpace()
        return fileLock.withLock {
            ensureMetaLoadedLocked()
            refreshDiskStatsLocked()
            TypingAnalyticsStats(
                eventCount = cachedEventCount,
                diskBytes = cachedDiskBytes,
                fileCount = cachedFileCount,
                oldestDate = cachedOldestDate,
                newestDate = cachedNewestDate,
                droppedEvents = droppedCounter.get(),
                pausedLowSpace = pausedLowSpaceFlag,
                enabled = enabledFlag,
                limit = limitValue,
                usableBytes = usable,
            )
        }
    }

    /** 按日期升序返回当前目录中的全部 `events_YYYYMMDD.jsonl` 文件。 */
    fun listEventFiles(): List<File> = listEventFilesInDir(baseDir)

    override fun close() {
        if (closed) return
        flushSync(timeoutMs = 3_000L)
        closed = true
        shutdownRequested.set(true)
        val thread = writerThread
        if (thread != null) {
            LockSupport.unpark(thread)
            runCatching { thread.join(3_000L) }
        }
        fileLock.withLock {
            closeActiveWriterLocked()
        }
    }

    private fun ensureWriterStarted() {
        if (writerThread != null || closed) return
        synchronized(writerInitLock) {
            if (writerThread != null || closed) return
            val thread = Thread(::writerLoop, "XimeTypingAnalyticsWriter").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
            }
            writerThread = thread
            thread.start()
        }
    }

    private fun wakeWriter() {
        val thread = writerThread ?: return
        LockSupport.unpark(thread)
    }

    private fun writerLoop() {
        val batch = ArrayList<QueuedEntry>(flushBatchSize.coerceAtLeast(16))
        val lineBuilder = StringBuilder(512)
        var lastFlushAt = wallClockMs()

        while (!shutdownRequested.get() || !queue.isEmpty()) {
            val requestedFlush = flushTargetSeq.get()
            val drained = queue.drainTo(batch, flushBatchSize.coerceAtLeast(16))
            if (drained > 0) {
                val now = wallClockMs()
                val shouldFlushNow =
                    batch.size >= flushBatchSize ||
                        now - lastFlushAt >= flushIntervalMs ||
                        requestedFlush > flushCompletedSeq.get() ||
                        shutdownRequested.get()
                if (shouldFlushNow) {
                    writeBatch(batch, lineBuilder)
                    batch.clear()
                    lastFlushAt = now
                } else {
                    // 等待更多事件汇聚成一个小批次再落盘，降低磁盘唤醒次数。
                    writerParked.set(true)
                    try {
                        val waitMs = (flushIntervalMs - (now - lastFlushAt)).coerceIn(1L, flushIntervalMs)
                        if (
                            queue.isEmpty() &&
                            flushTargetSeq.get() <= flushCompletedSeq.get() &&
                            !shutdownRequested.get()
                        ) {
                            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(waitMs))
                        }
                    } finally {
                        writerParked.set(false)
                    }
                    // 唤醒后继续拉取，若到达间隔或有显式 flush 则立即落盘。
                    if (
                        wallClockMs() - lastFlushAt >= flushIntervalMs ||
                        flushTargetSeq.get() > flushCompletedSeq.get() ||
                        shutdownRequested.get()
                    ) {
                        queue.drainTo(batch, flushBatchSize.coerceAtLeast(16))
                        if (batch.isNotEmpty()) {
                            writeBatch(batch, lineBuilder)
                            batch.clear()
                        }
                        lastFlushAt = wallClockMs()
                    }
                }
            } else {
                if (batch.isNotEmpty()) {
                    writeBatch(batch, lineBuilder)
                    batch.clear()
                    lastFlushAt = wallClockMs()
                }
                if (requestedFlush > flushCompletedSeq.get()) {
                    // 确保即使无新事件也执行一次空间检查与元数据刷新。
                    fileLock.withLock {
                        ensureMetaLoadedLocked()
                        checkLowSpaceLocked()
                        if (!pausedLowSpaceFlag) {
                            enforceStorageLimitLocked()
                        }
                        flushActiveWriterLocked()
                        refreshDiskStatsLocked()
                    }
                    completeFlush(requestedFlush)
                    continue
                }
                if (shutdownRequested.get()) break
                writerParked.set(true)
                try {
                    if (
                        queue.isEmpty() &&
                        flushTargetSeq.get() <= flushCompletedSeq.get() &&
                        !shutdownRequested.get()
                    ) {
                        LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(flushIntervalMs.coerceAtLeast(10L)))
                    }
                } finally {
                    writerParked.set(false)
                }
            }
            if (requestedFlush > flushCompletedSeq.get() && queue.isEmpty() && batch.isEmpty()) {
                completeFlush(requestedFlush)
            }
        }

        if (batch.isNotEmpty()) {
            writeBatch(batch, lineBuilder)
            batch.clear()
        }
        val finalTarget = flushTargetSeq.get()
        if (finalTarget > flushCompletedSeq.get()) {
            completeFlush(finalTarget)
        }
    }

    private fun completeFlush(completed: Long) {
        flushWaitLock.withLock {
            if (completed > flushCompletedSeq.get()) {
                flushCompletedSeq.set(completed)
            }
            flushDoneCondition.signalAll()
        }
    }

    private fun writeBatch(batch: List<QueuedEntry>, lineBuilder: StringBuilder) {
        fileLock.withLock {
            val currentGen = generation.get()
            ensureMetaLoadedLocked()
            if (checkLowSpaceLocked()) {
                // 低空间安全阀已触发：放弃落盘避免撑爆存储。
                closeActiveWriterLocked()
                return
            }
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                return
            }

            var wroteAny = false
            for (entry in batch) {
                if (entry.generation != currentGen) continue
                val dateKey = formatDateKey(entry.record.header.ts)
                val writer = ensureWriterForDateLocked(dateKey) ?: return
                lineBuilder.setLength(0)
                entry.record.appendToJson(lineBuilder)
                lineBuilder.append('\n')
                writer.write(lineBuilder.toString())
                val fileName = eventFileName(dateKey)
                fileCounts[fileName] = (fileCounts[fileName] ?: 0L) + 1L
                wroteAny = true
            }

            if (wroteAny) {
                flushActiveWriterLocked()
                enforceStorageLimitLocked()
                persistMetaLocked()
                refreshDiskStatsLocked()
            }
        }
    }

    private fun checkLowSpaceLocked(): Boolean {
        val usable = safeUsableSpace()
        val isLow = usable < minFreeBytes
        pausedLowSpaceFlag = isLow
        return isLow
    }

    private fun safeUsableSpace(): Long = runCatching { usableSpaceProvider(baseDir) }.getOrDefault(Long.MAX_VALUE)

    private fun ensureWriterForDateLocked(dateKey: String): BufferedWriter? {
        if (activeDate == dateKey && activeWriter != null) {
            return activeWriter
        }
        closeActiveWriterLocked()
        val file = File(baseDir, eventFileName(dateKey))
        val writer = runCatching {
            BufferedWriter(OutputStreamWriter(FileOutputStream(file, true), Charsets.UTF_8), WRITER_BUFFER_BYTES)
        }.getOrNull() ?: return null
        activeDate = dateKey
        activeFile = file
        activeWriter = writer
        return writer
    }

    private fun flushActiveWriterLocked() {
        runCatching { activeWriter?.flush() }
    }

    private fun closeActiveWriterLocked() {
        runCatching { activeWriter?.flush() }
        runCatching { activeWriter?.close() }
        activeWriter = null
        activeFile = null
        activeDate = null
    }

    /**
     * 超出空间上限时按日期从旧到新删除最旧 JSONL 文件，直至总体积不超过上限。
     */
    private fun enforceStorageLimitLocked() {
        val maxBytes = maxBytesOverrideForTest ?: limitValue.bytes
        val files = listEventFilesInDir(baseDir)
        var total = 0L
        for (file in files) {
            total += file.length()
        }
        if (total <= maxBytes) return

        for (file in files) {
            if (total <= maxBytes) break
            val size = file.length()
            if (activeFile?.absolutePath == file.absolutePath) {
                closeActiveWriterLocked()
            }
            if (file.delete() || !file.exists()) {
                total -= size
                fileCounts.remove(file.name)
            }
        }
    }

    private fun ensureMetaLoadedLocked() {
        if (metaLoaded) return
        metaLoaded = true
        fileCounts.clear()
        val meta = metaFile
        if (meta.isFile) {
            runCatching {
                meta.forEachLine(Charsets.UTF_8) { line ->
                    val idx = line.indexOf('=')
                    if (idx > 0) {
                        val name = line.substring(0, idx).trim()
                        val count = line.substring(idx + 1).trim().toLongOrNull()
                        if (isEventFile(name) && count != null && count >= 0L) {
                            fileCounts[name] = count
                        }
                    }
                }
            }
        }
    }

    private fun persistMetaLocked() {
        if (!baseDir.exists() && !baseDir.mkdirs()) return
        val tmp = File(baseDir, "$META_FILE_NAME.tmp")
        val target = metaFile
        runCatching {
            BufferedWriter(OutputStreamWriter(FileOutputStream(tmp, false), Charsets.UTF_8)).use { out ->
                for ((name, count) in fileCounts) {
                    out.write(name)
                    out.write("=")
                    out.write(count.toString())
                    out.write("\n")
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }

    private fun refreshDiskStatsLocked() {
        val files = listEventFilesInDir(baseDir)
        val presentNames = HashSet<String>(files.size)
        var bytes = 0L
        var events = 0L
        var countChanged = false

        for (file in files) {
            presentNames.add(file.name)
            bytes += file.length()
            val known = fileCounts[file.name]
            if (known != null) {
                events += known
            } else {
                val counted = countLines(file)
                fileCounts[file.name] = counted
                events += counted
                countChanged = true
            }
        }

        val iterator = fileCounts.keys.iterator()
        while (iterator.hasNext()) {
            val name = iterator.next()
            if (name !in presentNames) {
                iterator.remove()
                countChanged = true
            }
        }
        if (countChanged && baseDir.exists()) {
            persistMetaLocked()
        }

        cachedDiskBytes = bytes
        cachedFileCount = files.size
        cachedOldestDate = files.firstOrNull()?.let { parseDateFromFileName(it.name) }
        cachedNewestDate = files.lastOrNull()?.let { parseDateFromFileName(it.name) }
        cachedEventCount = events
    }

    private fun formatDateKey(tsMs: Long): String =
        Instant.ofEpochMilli(tsMs).atZone(zoneId).toLocalDate().format(DATE_FORMATTER)

    companion object {
        private const val META_FILE_NAME = "stats.meta"
        private const val WRITER_BUFFER_BYTES = 32 * 1024
        private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd")
        private val EVENT_FILE_REGEX = Regex("^events_(\\d\\d\\d\\d\\d\\d\\d\\d)\\.jsonl$")

        @Volatile
        private var sharedInstance: TypingBehaviorRecorder? = null

        /** 配置全局单例（通常在 `Application` 或 `InputMethodService` 启动时调用）。 */
        fun configure(
            baseDir: File,
            enabled: Boolean,
            limit: TypingAnalyticsLimit = TypingAnalyticsLimit.DEFAULT,
        ): TypingBehaviorRecorder {
            synchronized(this) {
                val existing = sharedInstance
                if (existing != null && existing.baseDir.absolutePath == baseDir.absolutePath && !existing.closed) {
                    existing.setLimit(limit)
                    existing.setEnabled(enabled)
                    return existing
                }
                existing?.close()
                val created = TypingBehaviorRecorder(baseDir = baseDir, enabled = enabled, limit = limit)
                sharedInstance = created
                return created
            }
        }

        /** 获取已配置的全局记录器实例；未初始化时返回 `null`。 */
        fun globalOrNull(): TypingBehaviorRecorder? = sharedInstance

        /** 便捷静态埋点：未初始化、关闭或命中隐私拦截时直接返回 `false`。 */
        fun record(
            payload: TypingEventPayload,
            isSecretEditor: Boolean,
            noPersonalizedLearning: Boolean,
            isPasswordOrTerminal: Boolean,
            privacyInputEnabled: Boolean = false,
            contextOverride: TypingSessionContext? = null,
        ): Boolean = sharedInstance?.record(
            payload = payload,
            isSecretEditor = isSecretEditor,
            noPersonalizedLearning = noPersonalizedLearning,
            isPasswordOrTerminal = isPasswordOrTerminal,
            privacyInputEnabled = privacyInputEnabled,
            contextOverride = contextOverride,
        ) ?: false

        /** 便捷静态埋点：复用全局实例当前会话上下文。 */
        fun record(payload: TypingEventPayload): Boolean = sharedInstance?.record(payload) ?: false

        internal fun eventFileName(dateKey: String): String = "$EVENT_FILE_PREFIX$dateKey$EVENT_FILE_SUFFIX"

        internal fun isEventFile(fileName: String): Boolean = EVENT_FILE_REGEX.matches(fileName)

        internal fun parseDateFromFileName(fileName: String): String? =
            EVENT_FILE_REGEX.matchEntire(fileName)?.groupValues?.get(1)

        internal fun listEventFilesInDir(dir: File): List<File> {
            if (!dir.isDirectory) return emptyList()
            return dir.listFiles()
                ?.filter { it.isFile && isEventFile(it.name) }
                ?.sortedBy { it.name }
                .orEmpty()
        }

        internal fun filterFilesByRange(
            files: List<File>,
            range: ExportRange,
            nowMs: Long,
            zoneId: ZoneId,
        ): List<File> {
            val days = range.days ?: return files
            val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
            val minDateKey = today.minusDays((days - 1).toLong()).format(DATE_FORMATTER)
            return files.filter { file ->
                val dateKey = parseDateFromFileName(file.name) ?: return@filter false
                dateKey >= minDateKey
            }
        }

        private fun resolveUsableSpace(dir: File): Long {
            var probe: File? = dir
            while (probe != null && !probe.exists()) {
                probe = probe.parentFile
            }
            return probe?.usableSpace ?: Long.MAX_VALUE
        }

        private fun countLines(file: File): Long {
            var count = 0L
            runCatching {
                file.inputStream().buffered(64 * 1024).use { input ->
                    val buf = ByteArray(64 * 1024)
                    var lastByte = -1
                    var sawAny = false
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        sawAny = true
                        for (i in 0 until read) {
                            if (buf[i] == '\n'.code.toByte()) count++
                        }
                        lastByte = buf[read - 1].toInt()
                    }
                    if (sawAny && lastByte != '\n'.code) count++
                }
            }
            return count
        }

        internal fun parseLocalDateOrNull(dateKey: String?): LocalDate? {
            if (dateKey == null || dateKey.length != 8) return null
            return runCatching { LocalDate.parse(dateKey, DATE_FORMATTER) }.getOrNull()
        }
    }
}
