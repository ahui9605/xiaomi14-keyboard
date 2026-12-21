package com.kingzcheung.xime.service

/** 调度与批次边界在同一把锁内入队，避免补发退格跑到下一次输入后。 */
internal class DeleteKeyBatch {
    private var generation = 0L
    private var active = false
    private var pending = 0

    @Synchronized
    fun request(enqueue: (Long) -> Unit) {
        if (active) {
            pending++
        } else {
            active = true
            enqueue(generation)
        }
    }

    @Synchronized
    fun complete(ticket: Long, enqueue: (Long) -> Unit) {
        if (ticket != generation) return
        if (pending == 0) {
            active = false
        } else {
            pending--
            enqueue(generation)
        }
    }

    /** 会话切换时丢弃待处理请求，旧任务完成后不能补发。 */
    @Synchronized
    fun cancel() {
        pending = 0
        active = false
        generation++
    }

    @Synchronized
    fun boundary(enqueue: (Int) -> Unit) {
        val count = pending
        pending = 0
        active = false
        generation++
        enqueue(count)
    }
}
