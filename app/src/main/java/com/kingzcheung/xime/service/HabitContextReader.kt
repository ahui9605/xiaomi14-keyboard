package com.kingzcheung.xime.service

import com.kingzcheung.xime.association.Boundary
import com.kingzcheung.xime.association.HabitBucket
import com.kingzcheung.xime.association.HabitContext
import com.kingzcheung.xime.association.HabitDefaults
import com.kingzcheung.xime.association.HabitSnapshot
import com.kingzcheung.xime.association.Kind
import com.kingzcheung.xime.association.charsCount
import com.kingzcheung.xime.association.isSentenceEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

internal class HabitContextReader(
    private val clock: () -> Long,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val wall: () -> Long = System::currentTimeMillis,
) {
    private val gate = Mutex()

    // Binder 调用不能强行中断。取消旧请求后，仍等实际读取结束才放行最新请求。
    suspend fun read(
        context: HabitContext, start: Int, end: Int, snapshot: HabitSnapshot,
        valid: () -> Boolean, before: () -> CharSequence?, after: () -> CharSequence?,
        requiredSuffix: String = "",
    ): HabitContext {
        val unknown = HabitContext(context.sessionId, context.packageName)
        if (start < 0 || start != end || !valid()) return unknown
        val began = clock()
        // 宿主 IPC 不一定响应取消，超时后由工作线程持锁至返回，后续查询直接放弃。
        val read = CoroutineScope(io).async {
            if (!gate.tryLock()) return@async unknown
            try {
                if (clock() - began > 80) return@async unknown
                val left = before()?.takeLast(HabitDefaults.CURSOR_WINDOW)?.toString() ?: return@async unknown
                currentCoroutineContext().ensureActive()
                if (clock() - began > 80 || after()?.isEmpty() != true) return@async unknown
                if (requiredSuffix.isNotEmpty()) {
                    if (left.endsWith(requiredSuffix)) context else unknown
                } else restore(unknown, start, left, snapshot)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                unknown
            } finally {
                gate.unlock()
            }
        }
        val result = try {
            withTimeoutOrNull(80L - (clock() - began)) { read.await() } ?: unknown
        } finally {
            read.cancel()
        }
        return if (valid() && clock() - began in 0..80) result else unknown
    }

    private fun restore(
        empty: HabitContext, start: Int, left: String, snapshot: HabitSnapshot,
    ): HabitContext {
        if (left.isEmpty()) return if (start == 0) empty.copy(boundary = Boundary.EMPTY_EDITOR) else empty
        if (start == 0) return empty
        val afterChinese = left.length > 1 && Character.isIdeographic(left.codePointBefore(left.length - 1))
        if (left.takeLast(1).isSentenceEnd(afterChinese)) return empty.copy(boundary = Boundary.SENTENCE_START)
        val words = snapshot.buckets[empty.key(Kind.WORD)] ?: return empty
        val now = wall()
        fun known(bucket: HabitBucket?, word: String): Boolean {
            val entry = bucket?.get(word) ?: return false
            return entry.count(now) >= HabitDefaults.BIGRAM_MIN_COUNT && entry.activeDays(now) >= HabitDefaults.NEXT_MIN_DAYS
        }
        fun suffixes(text: String) = (1..minOf(text.charsCount(), HabitDefaults.MAX_TOKEN_CHARS)).mapNotNull { n ->
            val word = text.substring(text.offsetByCodePoints(text.length, -n))
            word.takeIf { known(words, it) }
        }
        val last = suffixes(left).singleOrNull() ?: return empty
        val pair = suffixes(left.dropLast(last.length)).singleOrNull {
            val bucket = snapshot.buckets[empty.copy(prev1 = it).key(Kind.BIGRAM)]
            known(bucket, last)
        }
        return empty.copy(prev2 = pair.orEmpty(), prev1 = last, boundary = Boundary.AFTER_WORD)
    }
}
