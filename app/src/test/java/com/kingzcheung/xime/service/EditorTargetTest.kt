package com.kingzcheung.xime.service

import android.view.inputmethod.InputConnection
import java.lang.reflect.Proxy
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class EditorTargetTest {
    private fun connection() = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(InputConnection::class.java),
    ) { _, _, _ -> null } as InputConnection

    @Test fun replayRequiresOriginalSessionConnectionPackageAndPermission() {
        val ic = connection()
        val target = EditorTarget(1, ic, "chat", true)
        assertTrue(target.matches(1, ic, "chat"))
        assertFalse(target.matches(2, ic, "chat"))
        assertFalse(target.matches(1, connection(), "chat"))
        assertFalse(target.matches(1, ic, "other"))
        assertFalse(target.permits(false))
        assertFalse(EditorTarget(1, ic, "chat", false).permits(true))
        assertFalse(EditorTarget(1, null, "chat", true).permits(true))
    }

    @Test fun queuedFormCannotWriteAfterCloseOrRefocus() = runBlocking {
        val host = connection()
        val box = Any()
        val queued = EditorTarget(7, host, "host", true, EditorKind.QUICK_TEXT, box, 5)
        assertNull(queued.connection)
        assertFalse(queued.permits(true))
        val delayed = CompletableDeferred<Unit>()
        var live = queued
        val posted = async(start = CoroutineStart.UNDISPATCHED) {
            assertTrue(queued.matches(live))
            delayed.await()
            queued.matches(live)
        }
        live = EditorTarget(7, host, "host", true, focusGeneration = 6)
        delayed.complete(Unit)
        assertFalse(posted.await())
        assertFalse(queued.matches(7, host, "host", EditorKind.QUICK_CODE, box, 5))
        assertFalse(queued.matches(7, host, "host", EditorKind.QUICK_TEXT, Any(), 5))
        assertFalse(queued.matches(7, host, "host", EditorKind.QUICK_TEXT, box, 7))
    }

    @Test fun predictionBatchDiesOnCaretChangeReplacementOrNewSession() {
        val ic = connection()
        val target = EditorTarget(1, ic, "chat", true)
        val anchor = PredictionAnchor(8, target, 3, 3, 2)
        assertTrue(anchor.matches(8, target, 3, 3, 2))
        assertFalse(anchor.matches(8, target, 2, 2, 2))
        assertFalse(anchor.matches(8, target, 3, 4, 2))
        assertFalse(anchor.matches(8, target, 3, 3, 3))
        assertFalse(anchor.matches(9, target, 3, 3, 2))
        assertFalse(anchor.matches(8, EditorTarget(2, ic, "chat", true), 3, 3, 2))
    }

    @Test fun queuedTargetSurvivesDispatcherHopAndDoesNotLeak() = runBlocking {
        val binding = ThreadLocal<EditorTarget>()
        val target = EditorTarget(1, connection(), "chat", true)
        withContext(Dispatchers.Default + binding.asContextElement(target)) {
            withContext(Dispatchers.IO) {
                assertSame(target, binding.get())
                assertFalse(checkNotNull(binding.get()).matches(2, target.connection, "chat"))
            }
        }
        assertNull(binding.get())
    }
}
