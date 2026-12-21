package com.kingzcheung.xime.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 按键先后闸门：模拟 ImeKeyRouter 的用法，`sent` 记录按键交给处理队列（keyJobs.trySend）的先后。
 * 三种引擎状态：就绪、正忙（锁被上一个键占着，路由里算能接收）、没就绪。
 */
class KeyOrderGateTest {

    private enum class Engine { READY, BUSY, NOT_READY }

    private class Sim(var engine: Engine = Engine.READY, maxPending: Int = 64) {
        val gate = KeyOrderGate<String>(maxPending)
        val sent = mutableListOf<String>()
        var flushNeeded = false
        var pauses = 0
        /** 补发每交出一个键时的回调（模拟补发期间主线程又来了新键）。 */
        var onReplay: (String) -> Unit = {}
        /** 每次轮询等待时的回调（模拟等待期间引擎状态变化）。 */
        var onPause: () -> Unit = {}

        fun ready() = engine != Engine.NOT_READY

        fun press(key: String): KeyOrderGate.Offer {
            val offer = gate.offer(key, ::ready)
            if (offer == KeyOrderGate.Offer.DIRECT) sent += key
            else if (gate.claimFlush()) flushNeeded = true
            return offer
        }

        fun flush(maxPolls: Int = 40) = runBlocking {
            assertTrue("没有安排补发", flushNeeded)
            flushNeeded = false
            gate.runFlush(
                ready = ::ready,
                replay = { sent += it; onReplay(it) },
                pause = { pauses++; onPause() },
                maxPolls = maxPolls,
            )
        }
    }

    @Test fun candidateDownSettlesPriorLetterAndLiteralWaitsForReplay() {
        val sim = Sim(Engine.NOT_READY)
        val order = com.kingzcheung.xime.ui.keyboard.LetterTapOrder()
        val s = order.down(4) { sim.press("s") }
        order.settlePending()
        sim.engine = Engine.READY
        sim.press("pick")
        sim.press("Q!")
        sim.press("enter")
        s.finish(tap = true)
        assertTrue(sim.sent.isEmpty())
        sim.flush()
        assertEquals(listOf("s", "pick", "Q!", "enter"), sim.sent)
    }

    @Test
    fun `就绪时按键直接走，顺序不变`() {
        val sim = Sim(Engine.READY)
        "xiexie".forEach { assertEquals(KeyOrderGate.Offer.DIRECT, sim.press(it.toString())) }
        assertEquals("xiexie", sim.sent.joinToString(""))
        assertFalse(sim.flushNeeded)
    }

    /** 只测闸门：探测结果算「能接收」时键直接交出。「正忙」该不该算能接收由 RimeEngine.probeKeyReadiness 决定，这里不测。 */
    @Test
    fun `闸门只看探测结果：探测算能接收时键直接交出`() {
        val sim = Sim(Engine.BUSY)
        "xiexie".forEach { assertEquals(KeyOrderGate.Offer.DIRECT, sim.press(it.toString())) }
        assertEquals("xiexie", sim.sent.joinToString(""))
        assertEquals(0, sim.gate.pendingCount())
    }

    @Test
    fun `缓存里有键时后来的键即使引擎已就绪也不许插队`() {
        val sim = Sim(Engine.NOT_READY)
        assertEquals(KeyOrderGate.Offer.QUEUED, sim.press("x"))
        sim.engine = Engine.READY
        // 原来的毛病：这两个键判为就绪直接走，排到 x 前面
        assertEquals(KeyOrderGate.Offer.QUEUED, sim.press("i"))
        assertEquals(KeyOrderGate.Offer.QUEUED, sim.press("e"))
        assertTrue(sim.sent.isEmpty())
        sim.flush()
        assertEquals("xie", sim.sent.joinToString(""))
        // 补发完补发权已放掉，之后的键直接走
        assertEquals(KeyOrderGate.Offer.DIRECT, sim.press("x"))
        assertEquals("xiex", sim.sent.joinToString(""))
    }

    @Test
    fun `正忙时缓存里有键也要排队`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        sim.engine = Engine.BUSY
        assertEquals(KeyOrderGate.Offer.QUEUED, sim.press("i"))
        sim.flush()
        assertEquals("xi", sim.sent.joinToString(""))
    }

    @Test
    fun `补发进行中新到的键排在队尾，下一轮接着补`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        sim.press("i")
        sim.engine = Engine.READY
        val arriving = ArrayDeque(listOf("e", "x", "i"))
        sim.onReplay = { if (arriving.isNotEmpty()) assertEquals(KeyOrderGate.Offer.QUEUED, sim.press(arriving.removeFirst())) }
        sim.flush()
        assertEquals("xiexi", sim.sent.joinToString(""))
        assertEquals(0, sim.gate.pendingCount())
        assertEquals(KeyOrderGate.Offer.DIRECT, sim.press("e"))
    }

    @Test
    fun `补发中途引擎又没就绪：等就绪后接着按顺序补`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        sim.engine = Engine.READY
        sim.onReplay = {
            if (it == "x") {
                sim.press("i")
                sim.engine = Engine.NOT_READY
            }
        }
        sim.onPause = { if (sim.pauses == 3) sim.engine = Engine.READY }
        sim.flush()
        assertEquals("xi", sim.sent.joinToString(""))
        assertEquals(3, sim.pauses)
    }

    @Test
    fun `一直没就绪：约 40 次轮询后丢弃缓存（老行为），之后按键恢复直接走`() {
        val sim = Sim(Engine.NOT_READY)
        "xie".forEach { sim.press(it.toString()) }
        sim.flush(maxPolls = 40)
        assertEquals(40, sim.pauses)
        assertTrue(sim.sent.isEmpty())
        assertEquals(0, sim.gate.pendingCount())
        sim.engine = Engine.READY
        assertEquals(KeyOrderGate.Offer.DIRECT, sim.press("a"))
        assertEquals(listOf("a"), sim.sent)
    }

    @Test
    fun `缓存满了丢弃新键（老行为）`() {
        val sim = Sim(Engine.NOT_READY, maxPending = 3)
        repeat(3) { assertEquals(KeyOrderGate.Offer.QUEUED, sim.press("k$it")) }
        assertEquals(KeyOrderGate.Offer.DROPPED, sim.press("k3"))
        sim.engine = Engine.READY
        sim.flush()
        assertEquals(listOf("k0", "k1", "k2"), sim.sent)
    }

    @Test
    fun `补发出异常也会放掉补发权，不会让之后的键全卡在缓存里`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        sim.press("i")
        sim.engine = Engine.READY
        sim.onReplay = { throw IllegalStateException("boom") }
        try {
            sim.flush()
        } catch (_: IllegalStateException) {
        }
        assertEquals(0, sim.gate.pendingCount())
        assertTrue(sim.gate.claimFlush())
    }

    @Test
    fun `补发等待时被取消：缓存清空、补发权放掉，之后的键直接走`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        sim.press("i")
        sim.onPause = { throw CancellationException("服务销毁") }
        try {
            sim.flush()
            fail("取消应向上抛")
        } catch (_: CancellationException) {
        }
        assertEquals(0, sim.gate.pendingCount())
        sim.engine = Engine.READY
        assertEquals(KeyOrderGate.Offer.DIRECT, sim.press("e"))
        assertEquals(listOf("e"), sim.sent)
    }

    @Test
    fun `只安排一次补发`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        assertTrue(sim.flushNeeded)
        sim.flushNeeded = false
        sim.press("i")
        assertFalse("补发权已被占，不该再安排", sim.flushNeeded)
    }

    /**
     * BRO-479 冷启动：会话早就建好（探测已是就绪），但这次输入的中英状态还没设进引擎（引擎是方案默认的中文）。
     * 用真实的 [KeyReadinessRule] + 闸门模拟 ImeKeyRouter：收尾前一个键都不补发、超过 40 次轮询也不丢；
     * 服务先设英文、再放行，之后补发的每个键进引擎时都已是英文。
     */
    @Test
    fun `冷启动补发前先设好中英状态，等多久都不丢键`() = runBlocking {
        var setupDone = false
        var engineAscii = false
        val gate = KeyOrderGate<String>(64)
        val replayedAscii = mutableListOf<Pair<String, Boolean>>()
        var pauses = 0
        val probe = { com.kingzcheung.xime.rime.RimeEngine.KeyReadiness.READY }
        "hello".forEach {
            assertEquals(KeyOrderGate.Offer.QUEUED, gate.offer(it.toString()) { KeyReadinessRule.acceptsKey(setupDone, probe) })
        }
        assertTrue(gate.claimFlush())
        gate.runFlush(
            ready = { KeyReadinessRule.canFlush(setupDone, probe) },
            replay = { replayedAscii += it to engineAscii },
            pause = {
                pauses++
                // 增量维护约 9 秒 ≈ 360 次轮询后服务收尾：先 applyAfterEngineReady 设英文，再 onEngineSetupDone
                if (pauses == 360) {
                    engineAscii = true
                    setupDone = true
                }
            },
            maxPolls = 40,
            holdWhile = { !setupDone },
            maxHoldPolls = 1200,
        )
        assertEquals("hello", replayedAscii.joinToString("") { it.first })
        assertTrue("有键在设英文之前补发了：$replayedAscii", replayedAscii.all { it.second })
        assertEquals(0, gate.pendingCount())
        // 放行后新键直接走
        assertEquals(KeyOrderGate.Offer.DIRECT, gate.offer("x") { KeyReadinessRule.acceptsKey(setupDone, probe) })
    }

    @Test
    fun `冷启动收尾一直没完成：按冷启动上限封顶后丢弃，补发权放掉`() {
        val sim = Sim(Engine.NOT_READY)
        "hi".forEach { sim.press(it.toString()) }
        sim.flushNeeded = false
        runBlocking {
            sim.gate.runFlush(
                ready = { false },
                replay = { sim.sent += it },
                pause = { sim.pauses++ },
                maxPolls = 40,
                holdWhile = { true },
                maxHoldPolls = 1200,
            )
        }
        assertEquals(1200, sim.pauses)
        assertTrue(sim.sent.isEmpty())
        assertEquals(0, sim.gate.pendingCount())
        assertTrue(sim.gate.claimFlush())
    }

    @Test
    fun `收尾完成后没就绪照旧按 40 次轮询丢弃`() {
        val sim = Sim(Engine.NOT_READY)
        sim.press("x")
        var hold = true
        sim.onPause = { if (sim.pauses == 100) hold = false }
        sim.flushNeeded = false
        runBlocking {
            sim.gate.runFlush(sim::ready, { sim.sent += it }, { sim.pauses++; sim.onPause() }, 40, { hold }, 1200)
        }
        // 前 99 次在收尾期不计数；第 100 次起按老规矩数 40 次
        assertEquals(139, sim.pauses)
        assertTrue(sim.sent.isEmpty())
    }

    @Test
    fun `就绪规则：收尾没完成时不去探测引擎（探测会就地建会话卡住按键线程）`() {
        val probes = AtomicInteger(0)
        val ready = { probes.incrementAndGet(); com.kingzcheung.xime.rime.RimeEngine.KeyReadiness.READY }
        assertFalse(KeyReadinessRule.acceptsKey(false, ready))
        assertFalse(KeyReadinessRule.canFlush(false, ready))
        assertEquals(0, probes.get())
        assertTrue(KeyReadinessRule.acceptsKey(true, ready))
        assertTrue(KeyReadinessRule.canFlush(true, ready))
        val busy = { com.kingzcheung.xime.rime.RimeEngine.KeyReadiness.BUSY }
        assertTrue("正忙算能接收", KeyReadinessRule.acceptsKey(true, busy))
        assertFalse("补发只认就绪", KeyReadinessRule.canFlush(true, busy))
        val notReady = { com.kingzcheung.xime.rime.RimeEngine.KeyReadiness.NOT_READY }
        assertFalse(KeyReadinessRule.acceptsKey(true, notReady))
    }

    /**
     * 多线程压力：一个线程模拟主线程连按 5000 个键（引擎状态随机在三态间跳），
     * 补发在另一个单线程执行器上跑（同真实代码的 key-process 线程）。交出顺序必须严格等于按下顺序，一个不丢。
     */
    @Test
    fun `多线程下交出顺序严格等于按下顺序`() {
        val gate = KeyOrderGate<Int>(Int.MAX_VALUE)
        val sent = Collections.synchronizedList(mutableListOf<Int>())
        val notReady = AtomicBoolean(false)
        val rnd = java.util.Random(42)
        val keyThread = Executors.newSingleThreadExecutor()
        val flushes = AtomicInteger(0)
        val ready = { !notReady.get() }
        try {
            val total = 5000
            for (k in 0 until total) {
                when (rnd.nextInt(10)) {
                    0 -> notReady.set(true)
                    1, 2 -> notReady.set(false)
                }
                if (gate.offer(k, ready) == KeyOrderGate.Offer.DIRECT) {
                    sent += k
                } else if (gate.claimFlush()) {
                    flushes.incrementAndGet()
                    keyThread.execute {
                        runBlocking {
                            gate.runFlush(ready, { sent += it }, { Thread.yield(); notReady.set(false) }, Int.MAX_VALUE)
                        }
                    }
                }
                if (rnd.nextInt(50) == 0) Thread.sleep(0, 200_000)
            }
            notReady.set(false)
            keyThread.shutdown()
            assertTrue(keyThread.awaitTermination(20, TimeUnit.SECONDS))
            // 最后一批若还在缓存里（补发已结束且无人再安排），这里不会发生：补发只在缓存取空时才结束
            assertEquals(0, gate.pendingCount())
            assertEquals((0 until total).toList(), sent.toList())
            assertTrue("压力测试应走到补发路径", flushes.get() > 0)
        } finally {
            keyThread.shutdownNow()
        }
    }
}
