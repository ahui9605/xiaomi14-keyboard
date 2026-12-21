package com.kingzcheung.xime.association

import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.*
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PersonalHabitStoreTest {
    private val app = mock<Context> {
        on { noBackupFilesDir } doReturn File("build/tmp/habit-store-test")
    }
    private val db = mock<SQLiteDatabase>()
    private val key = FeedbackKey("chat", false, "", "今天", "下午")

    private fun TestScope.store() = PersonalHabitStore(app, backgroundScope, { db }, { testScheduler.currentTime })

    @Test fun coldLoadPublishesReadyAfterReadingBothTables() = runTest {
        val cursor = mock<Cursor>()
        whenever(db.rawQuery(any(), isNull())).thenReturn(cursor)
        val store = store()
        assertFalse(store.loaded.value)
        runCurrent()
        assertTrue(store.loaded.value)
        verify(db, times(2)).rawQuery(any(), isNull())
        assertTrue(store.snapshot().buckets.isEmpty())
    }

    @Test fun failedSnapshotPausesLearningButClearBypassesReadAndBackoff() = runTest {
        whenever(db.rawQuery(any(), isNull())).thenThrow(IllegalStateException("unreadable"))
        val store = store()
        advanceTimeBy(2100)
        assertFalse(store.loaded.value)
        store.react(0, key, Reaction.MISS)
        assertTrue(store.snapshot().feedback.isEmpty())
        val cleared = store.clear()
        runCurrent()
        assertTrue(cleared.await())
        verify(db).execSQL("DELETE FROM stat")
        verify(db).execSQL("DELETE FROM feedback")
        verify(db).setTransactionSuccessful()
        assertTrue(store.loaded.value)
        store.react(0, key, Reaction.MISS)
        assertTrue(store.snapshot().feedback.isEmpty())
        store.react(store.version, key, Reaction.MISS)
        assertEquals(1, store.snapshot().feedback[key]?.misses)
    }

    @Test fun fullQueueBoundsOverlayAndCannotStarveClear() = runTest {
        val store = store()
        repeat(1000) { store.react(0, key.copy(word = "词$it"), Reaction.MISS) }
        assertEquals(128, store.snapshot().feedback.size)
        val clear = store.clear()
        runCurrent()
        assertTrue(clear.await())
        assertTrue(store.snapshot().feedback.isEmpty())
        verify(db).execSQL("DELETE FROM stat")
        verify(db, never()).rawQuery(argThat<String> { startsWith("SELECT") }, isNull())
    }
}
