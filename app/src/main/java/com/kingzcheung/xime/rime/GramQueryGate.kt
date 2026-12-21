package com.kingzcheung.xime.rime

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** 只有已进入 JNI 的一次 Gram 查询可让输入线程等候，部署等长操作仍走原有就绪检查。 */
internal class GramQueryGate(private val engine: ReentrantLock) {
    private val query = ReentrantLock()
    private val inputs = AtomicInteger()

    fun tryInput(): Boolean {
        inputs.incrementAndGet()
        try {
            if (engine.tryLock()) return true
            return query.withLock { engine.tryLock() }
        } finally {
            inputs.decrementAndGet()
        }
    }

    fun <T> tryQuery(unavailable: T, block: () -> T): T {
        if (inputs.get() != 0 || !query.tryLock()) return unavailable
        try {
            if (inputs.get() != 0 || engine.isLocked || !engine.tryLock()) return unavailable
            try {
                return block()
            } finally {
                engine.unlock()
            }
        } finally {
            query.unlock()
        }
    }
}
