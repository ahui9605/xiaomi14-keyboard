package com.kingzcheung.xime.service

import com.kingzcheung.xime.ui.keyboard.finishTolerantPress
import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteKeyBatchTest {
    @Test
    fun singleTapQueuesActualDeleteBeforeReleaseAndSettlesWithoutAnotherKey() {
        val batch = DeleteKeyBatch()
        val jobs = ArrayDeque<() -> Unit>()
        var active = false
        val trace = mutableListOf<String>()
        finishTolerantPress(true, false, true, onPressEnd = {
            batch.boundary { pending ->
                assertEquals(0, pending)
                jobs.addLast { trace.add("finish"); active = false }
            }
        }, onTap = {
            batch.request { ticket ->
                jobs.addLast {
                    active = true
                    trace.add("delete")
                    batch.complete(ticket) { error("unexpected follow-up") }
                }
            }
        })
        while (jobs.isNotEmpty()) jobs.removeFirst().invoke()
        assertEquals(listOf("delete", "finish"), trace)
        assertEquals(false, active)
    }

    @Test
    fun cancellationAndLongPressDoNotDeleteAgainAndOrdinaryTapsKeepTheirOrder() {
        val trace = mutableListOf<String>()
        fun press(up: Boolean, suppress: Boolean, delete: Boolean) =
            finishTolerantPress(up, suppress, delete, { trace.add("end $it") }, { trace.add("tap") })
        press(false, false, true)
        press(true, true, true)
        press(true, false, false)
        assertEquals(listOf("end false", "end true", "end true", "tap"), trace)
    }

    @Test
    fun cancelDiscardsPendingAndOldCompletionCannotScheduleDelete() {
        val batch = DeleteKeyBatch()
        var ticket = -1L
        batch.request { ticket = it }
        batch.request { error("request should coalesce") }
        batch.request { error("request should coalesce") }
        batch.cancel()
        batch.complete(ticket) { error("cancelled batch must not schedule a follow-up") }
        batch.boundary { assertEquals(0, it) }
    }

    @Test
    fun oldCompletionAfterNewSessionStartsCannotConsumeNewPending() {
        val batch = DeleteKeyBatch()
        var oldTicket = -1L
        var newTicket = -1L
        batch.request { oldTicket = it }
        batch.request { error("request should coalesce") }
        batch.cancel()
        batch.request { newTicket = it }
        batch.request { error("request should coalesce") }
        batch.complete(oldTicket) { error("old task must not consume new-session pending") }
        val followUps = mutableListOf<Long>()
        batch.complete(newTicket, followUps::add)
        assertEquals(listOf(newTicket), followUps)
        batch.complete(newTicket) { error("new batch should now be drained") }
    }

    @Test
    fun followUpsKeepOriginalSessionAndMainThreadRejectsStaleDelete() {
        val batch = DeleteKeyBatch()
        var session = 10L
        val dispatcher = ArrayDeque<() -> Unit>()
        val main = ArrayDeque<() -> Unit>()
        val deletedSessions = mutableListOf<Long>()
        fun enqueue(ticket: Long, capturedSession: Long) {
            dispatcher.addLast {
                if (capturedSession == session) {
                    main.addLast {
                        if (capturedSession == session) deletedSessions.add(capturedSession)
                    }
                }
                batch.complete(ticket) { nextTicket -> enqueue(nextTicket, capturedSession) }
            }
        }
        batch.request { enqueue(it, session) }
        batch.request { error("request should coalesce") }
        dispatcher.removeFirst().invoke()
        // 在 dispatcher 已发出 Main 回调后切换字段，旧回调与补发任务都不能删新字段。
        session = 11L
        batch.cancel()
        dispatcher.removeFirst().invoke()
        main.removeFirst().invoke()
        assertEquals(emptyList<Long>(), deletedSessions)
        batch.request { enqueue(it, session) }
        dispatcher.removeFirst().invoke()
        main.removeFirst().invoke()
        assertEquals(listOf(11L), deletedSessions)
    }

    @Test
    fun repeatedDeletesCoalesceUntilCompletion() {
        val batch = DeleteKeyBatch()
        val jobs = mutableListOf<Long>()
        batch.request(jobs::add)
        batch.request(jobs::add)
        batch.request(jobs::add)
        assertEquals(1, jobs.size)
        batch.complete(jobs[0], jobs::add)
        batch.complete(jobs[1], jobs::add)
        batch.complete(jobs[2], jobs::add)
        assertEquals(3, jobs.size)
    }

    @Test
    fun boundaryDrainsPendingBeforeUndoAndNewTyping() {
        val batch = DeleteKeyBatch()
        val queue = mutableListOf<String>()
        var oldTicket = -1L
        batch.request { oldTicket = it; queue.add("delete") }
        batch.request { error("coalesced") }
        batch.request { error("coalesced") }
        batch.boundary { queue.add("drain $it"); queue.add("finish") }
        queue.add("undo")
        batch.request { queue.add("new delete") }
        batch.complete(oldTicket) { error("old task crossed boundary") }
        assertEquals(listOf("delete", "drain 2", "finish", "undo", "new delete"), queue)
    }

    @Test
    fun completionBeforeBoundaryEnqueuesFollowUpBeforeBoundary() {
        val batch = DeleteKeyBatch()
        val queue = mutableListOf<String>()
        var ticket = -1L
        batch.request { ticket = it; queue.add("delete") }
        batch.request { error("coalesced") }
        batch.complete(ticket) { queue.add("follow up") }
        batch.boundary { queue.add("drain $it") }
        assertEquals(listOf("delete", "follow up", "drain 0"), queue)
    }
}
