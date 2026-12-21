package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/**
 * 引擎中英可靠设置（BRO-493，GPT 并发审查第 7 条）：
 * 锁被占时目标不丢，下一个键前在按键线程持锁补上并回读一致；没会话 / 部署中留着待设；补的过程中来了新目标按新目标。
 */
class EngineAsciiSyncTest {

    /** 假引擎：真锁 + 一个 ascii 值；可模拟没会话、写入被吞。 */
    private class FakeEngine : AsciiEngineOps {
        val rimeLock = ReentrantLock()
        var ascii = false
        var hasSession = true
        var ready = true
        var dropWrites = 0
        var writes = 0
        var onWrite: (() -> Unit)? = null

        override fun engineReady(): Boolean = ready
        override fun tryLock(): Boolean = rimeLock.tryLock()
        override fun lock() = rimeLock.lock()
        override fun unlock() = rimeLock.unlock()
        override fun readAsciiLocked(): Boolean? {
            check(rimeLock.isHeldByCurrentThread) { "读必须持锁" }
            return if (hasSession) ascii else null
        }
        override fun writeAsciiLocked(value: Boolean) {
            check(rimeLock.isHeldByCurrentThread) { "写必须持锁" }
            writes++
            onWrite?.invoke()
            if (dropWrites > 0) {
                dropWrites--
                return
            }
            ascii = value
        }
    }

    private val logs = mutableListOf<String>()
    private val engine = FakeEngine()
    private val sync = EngineAsciiSync(engine) { synchronized(logs) { logs += it } }

    /** 另一个线程（模拟部署 / 后台词库）占着引擎锁，直到 [release]。 */
    private fun holdLockElsewhere(): CountDownLatch {
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        thread(name = "deploy") {
            engine.rimeLock.lock()
            try {
                held.countDown()
                release.await(5, TimeUnit.SECONDS)
            } finally {
                engine.rimeLock.unlock()
            }
        }
        assertTrue(held.await(5, TimeUnit.SECONDS))
        return release
    }

    @Test
    fun `free lock sets immediately and reads back`() {
        engine.ascii = false
        assertTrue(sync.request(true, "start"))
        assertTrue(engine.ascii)
        assertFalse(sync.hasPending)
        assertNull(sync.pendingTarget())
    }

    @Test
    fun `same value does not write`() {
        engine.ascii = true
        assertTrue(sync.request(true, "start"))
        assertEquals(0, engine.writes)
        assertFalse(sync.hasPending)
    }

    @Test
    fun `lock busy keeps target and next key applies it with read back`() {
        // 复现 CEO 实测：部署占锁时弹键盘，界面英文、引擎仍是中文
        engine.ascii = false
        val release = holdLockElsewhere()
        assertFalse("锁被占不能当成功", sync.request(true, "applyStartDecision"))
        assertTrue(sync.hasPending)
        assertEquals(true, sync.pendingTarget())
        assertFalse("引擎还没被改", engine.ascii)
        assertTrue(logs.any { it.contains("锁被占") && it.contains("记成待设") })

        // 部署结束放锁；下一个键前（按键线程）补上
        release.countDown()
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertTrue("补上后引擎是英文", engine.ascii)
        assertFalse(sync.hasPending)
        assertTrue(logs.any { it.contains("syncBeforeKey") && it.contains("回读一致") })
    }

    @Test
    fun `sync waits for the lock instead of skipping`() {
        engine.ascii = false
        val release = holdLockElsewhere()
        assertFalse(sync.request(true, "start"))
        val done = CountDownLatch(1)
        var result = false
        thread(name = "key-process") {
            result = sync.syncBlocking("syncBeforeKey")
            done.countDown()
        }
        // 锁还被占着：按键线程在等，不会跳过
        assertFalse(done.await(200, TimeUnit.MILLISECONDS))
        assertFalse(engine.ascii)
        release.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertTrue(result)
        assertTrue(engine.ascii)
    }

    @Test
    fun `no session keeps target pending`() {
        engine.hasSession = false
        assertFalse(sync.request(true, "start"))
        assertTrue(sync.hasPending)
        assertFalse(sync.syncBlocking("syncBeforeKey"))
        assertTrue(sync.hasPending)
        // 会话建好后（重建会话 / 就绪）补上
        engine.hasSession = true
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertTrue(engine.ascii)
        assertFalse(sync.hasPending)
    }

    @Test
    fun `engine not ready does not block key thread and keeps target`() {
        engine.ready = false
        val release = holdLockElsewhere()
        assertFalse(sync.request(true, "start"))
        // 部署中：不去等锁，直接返回，目标留着
        assertFalse(sync.syncBlocking("syncBeforeKey"))
        assertTrue(sync.hasPending)
        release.countDown()
        engine.ready = true
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertTrue(engine.ascii)
    }

    @Test
    fun `write swallowed is not success`() {
        engine.ascii = false
        engine.dropWrites = 1
        assertFalse(sync.request(true, "start"))
        assertTrue(sync.hasPending)
        assertTrue(logs.any { it.contains("回读=false") && it.contains("不一致") })
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertTrue(engine.ascii)
        assertFalse(sync.hasPending)
    }

    @Test
    fun `newer target arriving during sync wins`() {
        engine.ascii = true
        val release = holdLockElsewhere()
        assertFalse(sync.request(false, "start"))
        release.countDown()
        // 按键线程正在设 false 的时候，主线程来了新目标 true（锁被按键线程占着，只能记成待设）
        var newerRequested = false
        engine.onWrite = {
            if (!newerRequested) {
                newerRequested = true
                val t = thread(name = "main") { sync.request(true, "applyShowDecision") }
                t.join()
            }
        }
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertTrue("最后是新目标", engine.ascii)
        assertFalse(sync.hasPending)
    }

    @Test
    fun `older target does not clear a newer one`() {
        // 先要中文（锁被占），再要英文（锁被占）：补的时候按最新的英文
        engine.ascii = false
        val release = holdLockElsewhere()
        assertFalse(sync.request(false, "a"))
        assertFalse(sync.request(true, "b"))
        release.countDown()
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertTrue(engine.ascii)
        assertFalse(sync.hasPending)
    }

    @Test
    fun `nothing pending is a no-op`() {
        assertTrue(sync.syncBlocking("syncBeforeKey"))
        assertEquals(0, engine.writes)
        assertFalse(engine.rimeLock.isLocked)
    }

    @Test
    fun `read blocking reads under lock`() {
        engine.ascii = true
        assertEquals(true, sync.readBlocking())
        engine.hasSession = false
        assertNull(sync.readBlocking())
        assertFalse(engine.rimeLock.isLocked)
    }
}
