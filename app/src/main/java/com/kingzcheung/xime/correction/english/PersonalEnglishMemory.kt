package com.kingzcheung.xime.correction.english

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.pow

private const val DAY = 86_400_000L
private val rules = EnglishRules()

internal data class RevisionProbe(
    val session: Long, val start: Int, val raw: String, val time: Long, val memoryEpoch: Long,
) {
    fun matches(word: EnglishWordSession, now: Long): Boolean {
        val target = word.raw
        if (session != word.session || memoryEpoch != word.memoryEpoch || start != word.startUtf16 ||
            now - time !in 0..4000 ||
            raw.length !in 3..24 || target.length !in 3..24 || abs(raw.length - target.length) > 2
        ) return false
        val a = raw.lowercase()
        val b = target.lowercase()
        val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (j == 0) i else j } }
        for (i in 1..a.length) for (j in 1..b.length) {
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i-1] == b[j-1]) 0 else 1)
            if (i > 1 && j > 1 && a[i-1] == b[j-2] && a[i-2] == b[j-1]) {
                d[i][j] = minOf(d[i][j], d[i-2][j-2] + 1)
            }
        }
        return d[a.length][b.length] in 1..(if (minOf(a.length, b.length) >= 6) 2 else 1)
    }
}

internal enum class Feedback { REJECT, KEEP, FIRST, ALTERNATE, REVISED, FINISHED }

internal data class PendingLearningEvent(
    val session: Long, val raw: String, val target: String, val previous: String?, val feedback: Feedback,
    val generation: Long,
)

@Serializable
internal data class Count(
    val surface: String, val value: Double, val at: Long, val sessions: Set<Long> = emptySet(),
    val confirmations: Int = 0, val until: Long = 0L,
) {
    fun decayed(now: Long, halfLife: Int) =
        value * 2.0.pow(-(now - at).coerceAtLeast(0).toDouble() / (halfLife * DAY))
}

@Serializable
internal class EnglishMemoryData(
    private val rejected: MutableMap<String, Count> = linkedMapOf(),
    private val kept: MutableMap<String, Count> = linkedMapOf(),
    private val typos: MutableMap<String, MutableMap<String, Count>> = linkedMapOf(),
    private val singles: MutableMap<String, Count> = linkedMapOf(),
    private val pairs: MutableMap<String, MutableMap<String, Count>> = linkedMapOf(),
) {
    private fun key(s: String) = rules.memoryKey(s)
    private fun MutableMap<String, Count>.record(
        word: String, weight: Double, session: Long, now: Long, halfLife: Int, limit: Int,
        confirm: Boolean = false, until: Long? = null,
    ) {
        val id = key(word)
        val old = remove(id)
        val sessions = old?.sessions.orEmpty()
        put(id, Count(
            word, (old?.decayed(now, halfLife) ?: 0.0) + weight, now,
            if (sessions.size < 3 && (halfLife != 120 || confirm)) sessions + session else sessions,
            (old?.confirmations ?: 0) + if (confirm) 1 else 0, until ?: old?.until ?: 0,
        ))
        if (size > limit) remove(keys.first())
    }

    private fun MutableMap<String, MutableMap<String, Count>>.group(id: String) =
        (remove(id) ?: linkedMapOf()).also { put(id, it) }

    fun apply(event: PendingLearningEvent, now: Long) {
        val (session, raw, word, prev, action) = event
        if (!raw.isEnglishWord() || !word.isEnglishWord()) return
        val id = key(raw)
        when (action) {
            Feedback.REJECT -> {
                val until = when (rejected[id]?.confirmations ?: 0) {
                    0 -> now + 30 * DAY
                    1 -> now + 365 * DAY
                    else -> Long.MAX_VALUE
                }
                rejected.record(raw, 1.0, session, now, 365, 10000, true, until)
                typos.group(id).record(word, -4.0, session, now, 120, 4, until = now + 30 * DAY)
            }
            Feedback.KEEP -> return
            Feedback.FIRST, Feedback.ALTERNATE, Feedback.REVISED -> {
                val explicit = action != Feedback.REVISED
                if (explicit && rejected[id]?.until != Long.MAX_VALUE) rejected.remove(id)
                val weight = if (!explicit) 0.7 else if (action == Feedback.FIRST) 1.0 else 1.4
                typos.group(id).record(word, weight, session, now, 120, 4, explicit, if (explicit) 0 else null)
            }
            Feedback.FINISHED -> {
                singles.record(word, 1.0, session, now, 90, 30000)
                if (prev != null && prev.isEnglishWord()) pairs.group(key(prev)).record(word, 1.0, session, now, 60, 32)
            }
        }
    }

    fun compact(now: Long) {
        fun trim(groups: MutableMap<String, MutableMap<String, Count>>, limit: Int) {
            var count = groups.values.sumOf { it.size }
            while (count > limit) count -= groups.remove(groups.keys.first())!!.size
        }
        trim(typos, 20000)
        trim(pairs, 80000)
        kept.values.removeAll { it.decayed(now, 365) < 0.1 }
    }

    fun validate(now: Long) {
        fun validateGroup(map: Map<String, Count>, limit: Int) {
            require(map.size <= limit)
            for ((id, c) in map) {
                require(c.surface.isEnglishWord() && id == key(c.surface) && c.sessions.size <= 3)
                require(c.at in 0..now + DAY && c.value.isFinite() && abs(c.value) < 1e9 && c.confirmations >= 0)
                require(c.until == Long.MAX_VALUE || c.until in 0..now + 366 * DAY)
            }
        }
        validateGroup(rejected, 10000)
        validateGroup(kept, 20000)
        validateGroup(singles, 30000)
        for ((id, group) in typos) { require(id.isEnglishWord()); validateGroup(group, 4) }
        for ((id, group) in pairs) { require(id.isEnglishWord()); validateGroup(group, 32) }
        compact(now)
    }

    fun snapshot(raw: String, previous: String?, now: Long): EnglishMemorySnapshot {
        val id = key(raw)
        val protected = (rejected[id]?.until ?: 0) > now
        val ordered = typos[id]?.values.orEmpty().sortedByDescending { it.decayed(now, 120) }
        val best = ordered.firstOrNull()?.takeIf {
            !protected && it.confirmations >= 5 && it.sessions.size >= 3 && it.until <= now &&
                it.decayed(now, 120) >= 6 && it.decayed(now, 120) - (ordered.getOrNull(1)?.decayed(now, 120) ?: 0.0) >= 3
        }
        val bigrams = previous?.let { pairs[key(it)] }?.mapValues { it.value.decayed(now, 60) }.orEmpty()
        return EnglishMemorySnapshot(protected, best?.surface, bigrams)
    }

    fun predict(previous: String, now: Long) = pairs[key(previous)]?.map { (id, c) ->
        PersonalPrediction(c.surface, c.decayed(now, 60), singles[id]?.decayed(now, 90) ?: 0.0, c.sessions.size)
    }.orEmpty()
}

internal interface EnglishMemoryStore {
    fun load(): EnglishMemoryData
    fun save(data: EnglishMemoryData)
    fun clear(): Boolean
}

@Serializable
private data class Envelope(val version: Int, val iv: String, val ciphertext: String)

private class EncryptedStore(dir: File) : EnglishMemoryStore {
    private val folder = File(dir, "english/personal")
    private val file = AtomicFile(File(folder, "memory-v1.json"))
    private val key: SecretKey by lazy {
        val alias = "xime.english.personal.v1"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        store.getKey(alias, null) as? SecretKey ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build())
            generateKey()
        }
    }

    override fun load(): EnglishMemoryData {
        val secret = key
        if (!file.baseFile.exists() && !File(folder, "memory-v1.json.bak").exists()) return EnglishMemoryData()
        require(file.baseFile.length() <= 64L * 1024 * 1024)
        val envelope = Json.decodeFromString<Envelope>(file.readFully().decodeToString())
        val iv = Base64.getDecoder().decode(envelope.iv)
        require(envelope.version == 1 && iv.size == 12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret, GCMParameterSpec(128, iv))
        val clear = cipher.doFinal(Base64.getDecoder().decode(envelope.ciphertext))
        return Json.decodeFromString<EnglishMemoryData>(clear.decodeToString()).also { it.validate(System.currentTimeMillis()) }
    }

    override fun save(data: EnglishMemoryData) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encrypted = cipher.doFinal(Json.encodeToString(data).encodeToByteArray())
        val encoder = Base64.getEncoder()
        val json = Json.encodeToString(Envelope(1, encoder.encodeToString(cipher.iv), encoder.encodeToString(encrypted)))
        val stream = file.startWrite()
        try {
            stream.write(json.encodeToByteArray())
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    override fun clear() = !folder.exists() || folder.deleteRecursively()
}

internal class PersonalEnglishMemory(private val store: EnglishMemoryStore) {
    private val writer = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "xime-english-memory").apply { isDaemon = true }
    }
    private val dispatcher = writer.asCoroutineDispatcher()
    private val epoch = AtomicLong()
    val generation get() = epoch.get()
    private var data: EnglishMemoryData? = null
    @Volatile private var loadedGeneration = 0L
    fun active(id: Long) = generation == id && loadedGeneration == id
    @Volatile var onClear: (() -> Unit)? = null
    private var paused = false
    private var dirty = 0
    private var timer: ScheduledFuture<*>? = null

    private fun load(id: Long): EnglishMemoryData? {
        if (paused || generation != id || loadedGeneration != id) return null
        return data ?: runCatching { store.load() }.onFailure { paused = true }.getOrNull()
            ?.takeIf { generation == id }?.also { data = it }
    }

    suspend fun snapshot(id: Long, raw: String, prev: String?, allowed: () -> Boolean) = withContext(dispatcher) {
        if (!allowed()) null else load(id)?.takeIf { allowed() && generation == id }
            ?.snapshot(raw, prev, System.currentTimeMillis())
    }

    suspend fun predict(id: Long, previous: String, allowed: () -> Boolean) = withContext(dispatcher) {
        if (!allowed()) emptyList() else load(id)?.takeIf { allowed() && generation == id }
            ?.predict(previous, System.currentTimeMillis()).orEmpty()
    }

    fun record(event: PendingLearningEvent, allowed: () -> Boolean) {
        if (event.feedback == Feedback.KEEP || !active(event.generation)) return
        writer.execute {
            if (!allowed()) return@execute
            val d = load(event.generation) ?: return@execute
            if (generation != event.generation || !allowed()) return@execute
            d.apply(event, System.currentTimeMillis())
            if (++dirty >= 64) save(event.generation)
            else if (timer == null) timer = writer.schedule({ save(event.generation) }, 3, TimeUnit.SECONDS)
        }
    }

    private fun save(id: Long) {
        if (generation != id) return
        timer?.cancel(false)
        timer = null
        if (dirty == 0 || paused) return
        val d = data ?: return
        runCatching {
            d.compact(System.currentTimeMillis())
            if (generation == id) store.save(d)
        }.onFailure { paused = true; data = null }
        dirty = 0
    }

    fun flush() {
        val id = generation
        writer.execute { save(id) }
    }

    @Synchronized
    fun clear(done: (Boolean) -> Unit) {
        val id = epoch.incrementAndGet()
        writer.execute {
            timer?.cancel(false)
            timer = null
            dirty = 0
            data = null
            paused = !runCatching { store.clear() }.getOrDefault(false)
            loadedGeneration = id
            done(!paused)
        }
        onClear?.invoke()
    }

    companion object {
        @Volatile private var instance: PersonalEnglishMemory? = null

        @Synchronized
        fun shared(dir: File) = instance ?: PersonalEnglishMemory(EncryptedStore(dir)).also { instance = it }
    }
}
