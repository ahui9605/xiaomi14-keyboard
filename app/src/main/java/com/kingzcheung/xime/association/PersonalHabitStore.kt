package com.kingzcheung.xime.association

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select

// 只在写协程构建下一版。未触及的桶与上一版共享，分母从不根据剩余目标反推。
internal class HabitUpdate(private val old: HabitSnapshot, private val now: Long) {
    private val buckets = old.buckets.toMutableMap()
    private val changed = mutableMapOf<HabitKey, MutableMap<String, HabitEntry>>()
    private val feedback = old.feedback.toMutableMap()
    private var rows = buckets.values.sumOf { it.size }

    private fun edit(key: HabitKey) = changed.getOrPut(key) {
        buckets[key].orEmpty().toMutableMap().also { buckets[key] = it }
    }

    fun learn(sample: Observation) {
        for (scope in listOf(sample.key.scope, GLOBAL)) {
            val key = sample.key.copy(scope = scope)
            val bucket = edit(key)
            fun add(word: String) {
                val entry = bucket[word]
                if (entry == null) rows++
                bucket[word] = entry?.increment(sample.at) ?: HabitEntry(1.0, sample.at, 1)
            }
            if (key.kind != Kind.WORD) add("")
            if (sample.word.isNotEmpty()) add(sample.word)
        }
    }

    fun confirmed(sample: Observation) {
        learn(sample)
        val key = sample.recovery ?: return
        feedback[key]?.let { feedback[key] = it.react(Reaction.ACCEPT, now) }
    }

    fun react(key: FeedbackKey, entry: FeedbackEntry) {
        feedback[key] = entry
    }

    private fun remove(key: HabitKey, word: String) {
        val bucket = edit(key)
        if (bucket.remove(word) != null) rows--
        if (bucket.size == 1 && bucket.remove("") != null) rows--
    }

    fun finish(
        maintenance: Boolean = false,
        maxRows: Int = HabitDefaults.MAX_STAT_ROWS,
        maxFeedback: Int = HabitDefaults.MAX_FEEDBACK_ROWS,
    ): HabitSnapshot {
        for (key in (if (maintenance) buckets.keys else changed.keys).toList()) {
            val bucket = buckets.getValue(key)
            val limit = when (key.kind) {
                Kind.WORD -> Int.MAX_VALUE
                Kind.STARTER -> 48
                else -> 16
            }
            if (maintenance) {
                for ((word, entry) in bucket.toList()) {
                    if ((word.isNotEmpty() || bucket.size == 1) && now - entry.at > 90 * DAY_MS &&
                        entry.count(now) < 0.2
                    ) remove(key, word)
                }
            }
            val remaining = buckets.getValue(key)
            if (remaining.size > limit && key.kind != Kind.WORD) {
                remaining.filterKeys { it.isNotEmpty() }.entries.sortedByDescending { it.value.keep(now) }
                    .drop(limit).forEach { remove(key, it.key) }
            }
        }
        if (rows > maxRows) {
            val ranked = buckets.flatMap { (key, bucket) ->
                bucket.mapNotNull { (word, value) ->
                    if (word.isEmpty() && bucket.size > 1) null else Triple(key, word, value)
                }
            }.sortedWith(compareBy({ it.third.activeDays(now) > 1 }, { it.third.keep(now) }, { it.third.at }))
            for ((key, word) in ranked) {
                if (rows <= maxRows) break
                remove(key, word)
            }
        }
        for (key in changed.keys) {
            val bucket = buckets.getValue(key)
            // 只见过句末的前文也有真实分母。最后一个目标被淘汰时由 remove 连带清理。
            if (bucket.isEmpty()) buckets.remove(key)
        }
        feedback.entries.removeAll { it.value.until <= now && now - it.value.at > 90 * DAY_MS }
        if (feedback.size > maxFeedback) {
            feedback.entries.sortedWith(compareBy({ it.value.until > now }, { it.value.at }))
                .take(feedback.size - maxFeedback).forEach { feedback.remove(it.key) }
        }
        return HabitSnapshot(buckets, feedback)
    }

    fun persist(db: SQLiteDatabase) {
        for (key in changed.keys) {
            val before = old.buckets[key].orEmpty()
            val after = buckets[key].orEmpty()
            val args = arrayOf<Any>(key.scope, key.kind.ordinal, key.prev2, key.prev1)
            for (word in before.keys - after.keys) {
                db.execSQL("DELETE FROM stat WHERE scope=? AND k=? AND p2=? AND p1=? AND y=?", args + word)
            }
            for ((word, item) in after) {
                if (item != before[word]) db.execSQL(
                    "INSERT OR REPLACE INTO stat VALUES(?,?,?,?,?,?,?,?)",
                    arrayOf(*args, word, item.mass, item.at, item.days),
                )
            }
        }
        for (key in old.feedback.keys - feedback.keys) {
            db.execSQL("DELETE FROM feedback WHERE pkg=? AND bos=? AND p2=? AND p1=? AND y=?", key.args())
        }
        for ((key, entry) in feedback) {
            if (entry != old.feedback[key]) db.execSQL(
                "INSERT OR REPLACE INTO feedback VALUES(?,?,?,?,?,?,?,?,?)",
                arrayOf(*key.args(), entry.misses, entry.undos, entry.until, entry.at),
            )
        }
    }

    private fun FeedbackKey.args() = arrayOf<Any>(pkg, if (bos) 1 else 0, prev2, prev1, word)
}

private class HabitDatabase(context: Context, path: File) :
    SQLiteOpenHelper(context, path.absolutePath, null, 1) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onConfigure(db: SQLiteDatabase) {
        db.execSQL("PRAGMA synchronous=FULL")
        db.rawQuery("PRAGMA busy_timeout=1000", null).use { it.moveToFirst() }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE stat(
                scope TEXT NOT NULL, k INTEGER NOT NULL CHECK(k BETWEEN 0 AND 3),
                p2 TEXT NOT NULL, p1 TEXT NOT NULL, y TEXT NOT NULL,
                mass REAL NOT NULL CHECK(mass >= 0), at_ms INTEGER NOT NULL, days INTEGER NOT NULL,
                PRIMARY KEY(scope,k,p2,p1,y)) WITHOUT ROWID"""
        )
        db.execSQL(
            """CREATE TABLE feedback(
                pkg TEXT NOT NULL, bos INTEGER NOT NULL,
                p2 TEXT NOT NULL, p1 TEXT NOT NULL, y TEXT NOT NULL,
                misses INTEGER NOT NULL, undos INTEGER NOT NULL, until_ms INTEGER NOT NULL, at_ms INTEGER NOT NULL,
                PRIMARY KEY(pkg,bos,p2,p1,y)) WITHOUT ROWID"""
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("未知的个人习惯库版本")
}

private fun SQLiteDatabase.readSnapshot(): HabitSnapshot {
    val buckets = mutableMapOf<HabitKey, MutableMap<String, HabitEntry>>()
    rawQuery("SELECT scope,k,p2,p1,y,mass,at_ms,days FROM stat", null).use { c ->
        while (c.moveToNext()) {
            val key = HabitKey(c.getString(0), Kind.entries[c.getInt(1)], c.getString(2), c.getString(3))
            buckets.getOrPut(key) { mutableMapOf() }[c.getString(4)] = HabitEntry(c.getDouble(5), c.getLong(6), c.getInt(7))
        }
    }
    val feedback = mutableMapOf<FeedbackKey, FeedbackEntry>()
    rawQuery("SELECT pkg,bos,p2,p1,y,misses,undos,until_ms,at_ms FROM feedback", null).use { c ->
        while (c.moveToNext()) {
            val key = FeedbackKey(c.getString(0), c.getInt(1) != 0, c.getString(2), c.getString(3), c.getString(4))
            feedback[key] = FeedbackEntry(c.getInt(5), c.getInt(6), c.getLong(7), c.getLong(8))
        }
    }
    return HabitSnapshot(buckets, feedback)
}

internal class HabitGeneration {
    private val counter = AtomicLong()
    val current get() = counter.get()
    fun advance() = counter.incrementAndGet()
    fun accepts(version: Long) = version == current
}

internal class PersonalHabitStore(
    private val app: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val openDatabase: (() -> SQLiteDatabase)? = null,
    private val elapsed: () -> Long = SystemClock::elapsedRealtime,
) {
    companion object {
        @Volatile private var instance: PersonalHabitStore? = null

        fun get(context: Context): PersonalHabitStore = instance ?: synchronized(this) {
            instance ?: PersonalHabitStore(context.applicationContext).also { instance = it }
        }
    }

    private sealed interface Event {
        val version: Long
        data class Learn(override val version: Long, val observations: List<Observation>) : Event
        data class React(override val version: Long, val key: FeedbackKey, val entry: FeedbackEntry) : Event
        data class Clear(override val version: Long, val done: CompletableDeferred<Boolean>) : Event
        data class Flush(override val version: Long, val maintain: Boolean = false) : Event
    }

    private val queue = Channel<Event>(128)
    private var paused = false
    val loaded = MutableStateFlow(false)
    private val generation = HabitGeneration()
    val version get() = generation.current
    val revisions = MutableStateFlow(0L)
    val stats = MutableStateFlow(HabitStats())
    private val overlay = mutableMapOf<FeedbackKey, Event.React>()
    private var published = HabitSnapshot()
    private val path by lazy { File(app.noBackupFilesDir, "personal_habits/habits.db").also { it.parentFile?.mkdirs() } }
    private val helper by lazy { HabitDatabase(app, path) }

    init {
        scope.launch { writeLoop() }
        scope.launch {
            while (isActive) {
                delay(HabitDefaults.FLUSH_INTERVAL_MS)
                flush(maintain = true)
            }
        }
    }

    @Synchronized
    fun snapshot(): HabitSnapshot = if (overlay.isEmpty()) published else
        published.copy(feedback = published.feedback + overlay.mapValues { it.value.entry })

    @Synchronized
    fun learn(ticket: Long, samples: List<Observation>) {
        if (!paused && generation.accepts(ticket)) queue.trySend(Event.Learn(ticket, samples))
    }

    // 反馈先在查询端生效，再交给同一写协程立即提交。
    @Synchronized
    fun react(ticket: Long, key: FeedbackKey, reaction: Reaction) {
        if (paused || !generation.accepts(ticket) || (key !in overlay && overlay.size >= 128)) return
        val previous = overlay[key]?.entry ?: published.feedback[key] ?: FeedbackEntry()
        if (reaction == Reaction.ACCEPT && previous.misses == 0) return
        val event = Event.React(ticket, key, previous.react(reaction, System.currentTimeMillis()))
        if (queue.trySend(event).isSuccess) overlay[key] = event
    }

    @Synchronized
    fun flush(maintain: Boolean = false) {
        if (!paused) queue.trySend(Event.Flush(version, maintain))
    }

    @Synchronized
    fun clear(): CompletableDeferred<Boolean> {
        val next = generation.advance()
        published = HabitSnapshot()
        overlay.clear()
        loaded.value = false
        stats.value = HabitStats()
        // 所有生产者都持有同一把锁，清空时为屏障腾出队列，唤醒退避中的写协程。
        while (true) {
            val old = queue.tryReceive().getOrNull() ?: break
            if (old is Event.Clear) old.done.complete(false)
        }
        val done = CompletableDeferred<Boolean>()
        check(queue.trySend(Event.Clear(next, done)).isSuccess)
        revisions.value = next
        return done
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private suspend fun writeLoop() {
        var durable: HabitSnapshot? = null
        var durableVersion = 0L
        var batch = mutableListOf<Event>(Event.Flush(0, maintain = true))
        var retry = 0
        while (true) {
            if (batch.isEmpty()) batch.add(queue.receive())
            val start = elapsed()
            while (batch.last() is Event.Learn && batch.size < 16 && retry == 0) {
                val left = HabitDefaults.WRITE_BATCH_MS - (elapsed() - start)
                if (left <= 0) break
                val next = select<Event?> {
                    queue.onReceive { it }
                    onTimeout(left) { null }
                } ?: break
                batch.add(next)
            }
            val barrier = batch.last() as? Event.Clear
            val target = barrier?.version ?: durableVersion
            if (!generation.accepts(target)) {
                barrier?.done?.complete(false)
                batch.clear()
                retry = 0
                continue
            }
            try {
                val db = openDatabase?.invoke() ?: helper.writableDatabase
                val current = if (barrier != null) HabitSnapshot() else durable ?: db.readSnapshot()
                val update = HabitUpdate(current, System.currentTimeMillis())
                for (event in batch) {
                    if (event.version != target || !generation.accepts(target)) continue
                    when (event) {
                        is Event.Learn -> event.observations.forEach(update::confirmed)
                        is Event.React -> update.react(event.key, event.entry)
                        else -> Unit
                    }
                }
                val next = update.finish(batch.any { it is Event.Flush && it.maintain })
                if (barrier != null || next != current) {
                    db.beginTransactionNonExclusive()
                    try {
                        if (barrier != null) {
                            db.execSQL("DELETE FROM stat")
                            db.execSQL("DELETE FROM feedback")
                        } else update.persist(db)
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                durable = next
                durableVersion = target
                if (barrier != null) {
                    runCatching {
                        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
                            it.moveToFirst() && it.getInt(0) == 0
                        }
                    }
                }
                val counts = IntArray(4)
                for ((key, bucket) in next.buckets) {
                    if (key.scope != GLOBAL) counts[key.kind.ordinal] += bucket.keys.count { it.isNotEmpty() }
                }
                val bytes = path.length() + File(path.path + "-wal").length() + File(path.path + "-shm").length()
                synchronized(this) {
                    if (generation.accepts(target)) {
                        paused = false
                        published = next
                        for (event in batch) {
                            if (event is Event.React && overlay[event.key] === event) overlay.remove(event.key)
                        }
                        stats.value = HabitStats(counts[0], counts[1], counts[2], bytes)
                        loaded.value = true
                    }
                }
                barrier?.done?.complete(true)
                batch = mutableListOf()
                retry = 0
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 保留原顺序重试，不能让旧事务越过清空屏障。
                retry++
                if (retry >= 3) {
                    synchronized(this) { if (generation.accepts(target)) paused = true }
                    barrier?.done?.complete(false)
                }
                withTimeoutOrNull(if (retry >= 3) HabitDefaults.FLUSH_INTERVAL_MS else 1_000L) {
                    revisions.first { it != target }
                }
            }
        }
    }
}
