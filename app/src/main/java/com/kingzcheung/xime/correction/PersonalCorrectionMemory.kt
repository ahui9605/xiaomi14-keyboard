package com.kingzcheung.xime.correction

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.pow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class PersonalCorrectionMemory(
    private val file: File? = null,
    private val io: Executor = writer,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Record(
        val confirmCount: Int = 0,
        val rejectCount: Int = 0,
        val score: Double = 0.0,
        val lastUsedMs: Long = 0,
        val cooldownUntilMs: Long = 0,
    ) {
        fun effective(time: Long) =
            score * 0.5.pow((time - lastUsedMs).coerceAtLeast(0) / (90.0 * DAY))
    }

    private val records = mutableMapOf<String, MutableMap<String, Record>>()
    private var loading = file != null
    private var dirty = false
    private var scheduled: ScheduledFuture<*>? = null
    @Volatile var generation = 0L
        private set

    init {
        val source = file
        if (source != null) io.execute {
            val restored = runCatching {
                Json.decodeFromString<Map<String, Map<String, Record>>>(source.readText())
            }.getOrDefault(emptyMap())
            synchronized(this) {
                if (loading) {
                    val time = now()
                    for ((code, entries) in restored) {
                        if (!validCode(code)) continue
                        for ((text, record) in entries) {
                            if (validText(text) && (record.effective(time) >= 0.1 || record.cooldownUntilMs > time)) {
                                records.getOrPut(code) { mutableMapOf() }[text] = record
                            }
                        }
                    }
                    trim(time)
                    loading = false
                }
            }
        }
    }

    @Synchronized
    fun lookupPrimary(code: String): String? {
        val entries = records[code] ?: return null
        val time = now()
        var best: String? = null
        var highest = 0.0
        var runnerUp = 0.0
        for ((text, record) in entries) {
            if (time < record.cooldownUntilMs || record.confirmCount < 2) continue
            val score = record.effective(time)
            if (score > highest) {
                runnerUp = highest
                highest = score
                best = text
            } else runnerUp = maxOf(runnerUp, score)
        }
        return best?.takeIf { highest >= 2.0 && highest - runnerUp >= 0.25 }
    }

    @Synchronized
    fun coolingDown(code: String, text: String) = (records[code]?.get(text)?.cooldownUntilMs ?: 0) > now()

    fun recordAccepted(code: String, text: String, fromSecondary: Boolean) =
        update(code, text, if (fromSecondary) 1.4 else 1.1)

    fun recordRevision(wrongCode: String, rightText: String) = update(wrongCode, rightText, 1.4)

    fun recordRejected(code: String, text: String) = update(code, text, -3.0)

    @Synchronized
    private fun update(code: String, text: String, weight: Double) {
        if (!validCode(code) || !validText(text)) return
        if (loading) {
            val epoch = generation
            io.execute { synchronized(this) { if (epoch == generation) update(code, text, weight) } }
            return
        }
        val time = now()
        val entries = records.getOrPut(code) { mutableMapOf() }
        val previous = entries[text]
        val old = previous ?: Record()
        val score = (old.effective(time) + weight).coerceIn(0.0, 12.0)
        if (weight < 0 && old.rejectCount >= 1) {
            entries.remove(text)
            if (entries.isEmpty()) records.remove(code)
        } else {
            entries[text] = if (weight < 0) {
                Record(old.confirmCount, old.rejectCount + 1, score, time, time + 7 * DAY)
            } else {
                val thaw = old.rejectCount == 0 && score >= 2.0
                Record(old.confirmCount + 1, 0, score, time, if (thaw) 0 else old.cooldownUntilMs)
            }
        }
        if (previous == null) trim(time)
        if (file == null) return
        dirty = true
        if (scheduled == null) scheduled = writer.schedule({ flush() }, 3, TimeUnit.SECONDS)
    }

    private fun trim(time: Long) {
        repeat((size() - MAX_RECORDS).coerceAtLeast(0)) {
            var weakest = Double.POSITIVE_INFINITY
            var oldest = Long.MAX_VALUE
            var code = ""
            var text = ""
            for ((key, words) in records) for ((word, record) in words) {
                val score = record.effective(time)
                if (score < weakest || (score == weakest && record.lastUsedMs < oldest)) {
                    weakest = score
                    oldest = record.lastUsedMs
                    code = key
                    text = word
                }
            }
            val words = records.getValue(code)
            words.remove(text)
            if (words.isEmpty()) records.remove(code)
        }
    }

    @Synchronized
    fun size() = records.values.sumOf { it.size }

    @Synchronized
    fun rememberedCount(): Int {
        val time = now()
        return records.values.sumOf { words ->
            words.values.count { it.confirmCount > 0 && it.effective(time) >= 0.1 }
        }
    }

    fun whenLoaded(block: () -> Unit) = io.execute(block)

    @Synchronized
    fun clear() {
        generation++
        loading = false
        records.clear()
        scheduled?.cancel(false)
        scheduled = null
        dirty = false
        val target = file ?: return
        io.execute { persist(target, emptyMap()) }
    }

    // 和加载及反馈共用队列，序列化和原子替换不占用查询锁。
    @Synchronized
    fun flush() {
        val target = file ?: return
        if (!loading && !dirty) return
        val epoch = generation
        io.execute {
            val snapshot = synchronized(this) {
                if (!dirty || epoch != generation) return@execute
                scheduled?.cancel(false)
                scheduled = null
                dirty = false
                records.mapValues { it.value.toMap() }
            }
            persist(target, snapshot)
        }
    }

    private fun persist(target: File, snapshot: Map<String, Map<String, Record>>) {
        val temp = File(target.parentFile, target.name + ".tmp")
        runCatching {
            if (snapshot.isEmpty()) {
                Files.deleteIfExists(target.toPath())
                Files.deleteIfExists(temp.toPath())
            } else {
                target.parentFile?.mkdirs()
                temp.writeText(Json.encodeToString(snapshot))
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            }
        }.onFailure {
            temp.delete()
            synchronized(this) { dirty = true }
        }
    }

    companion object {
        private const val DAY = 86_400_000L
        private const val MAX_RECORDS = 4_000
        private val writer = Executors.newSingleThreadScheduledExecutor {
            Thread(it, "PersonalCorrectionMemory").apply { isDaemon = true }
        }
        private var shared: PersonalCorrectionMemory? = null

        @Synchronized
        fun shared(noBackupDir: File): PersonalCorrectionMemory = shared ?: PersonalCorrectionMemory(
            File(noBackupDir, "personal_habits/correction_memory.json")
        ).also { shared = it }

        fun validCode(code: String) = code.length in 2..28 && code.all { it in 'a'..'z' }
        fun validText(text: String) = text.length in 1..28 && text.all { it in '㐀'..'䶿' || it in '一'..'鿿' }
    }
}
