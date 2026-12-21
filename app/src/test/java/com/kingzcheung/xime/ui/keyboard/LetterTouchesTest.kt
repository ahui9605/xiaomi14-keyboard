package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.keyboard.GestureAction
import com.kingzcheung.xime.settings.KeyAction
import org.junit.Assert.*
import org.junit.Test

class LetterTouchesTest {
    @Test fun bothReleaseOrdersAndSameKeyCommitExactlyOnce() {
        for (b in "ba") for (reverse in listOf(true, false)) {
            val text = StringBuilder()
            val order = LetterTapOrder()
            val first = order.down(42) { text.append("a") }
            assertEquals("", text.toString())
            val next = order.down(3) { text.append(b) }
            assertEquals("a", text.toString())
            val presses = listOf(first, next)
            for (press in if (reverse) presses.reversed() else presses) press.finish(true)
            assertEquals("a$b", text.toString())
        }
    }

    @Test fun settlePendingCommitsOnceEvenWhenReenteredOrReleasedLater() {
        val order = LetterTapOrder()
        val out = StringBuilder()
        order.settlePending()
        val a = order.down(1) {
            out.append('a')
            order.settlePending()
        }
        order.settlePending()
        assertTrue(a.finished)
        order.settlePending()
        val b = order.down(2) { out.append('b') }
        a.finish(true)
        a.detach()
        assertEquals("a", out.toString())
        order.settlePending()
        b.finish(false)
        assertEquals("ab", out.toString())
    }

    @Test fun settlePendingSkipsDetachedAndCancelledPresses() {
        val order = LetterTapOrder()
        val detached = order.down(1) { fail() }
        detached.detach()
        order.settlePending()
        assertFalse(detached.finished)
        order.down(2) { fail() }.finish(false)
        order.settlePending()
        val next = order.down(3) {}
        detached.finish(false)
        order.settlePending()
        assertTrue(next.finished)
    }

    @Test fun oldFingerCannotDismissNewBubble() {
        val order = LetterTapOrder()
        val a = order.down(1) {}
        val b = order.down(2) {}
        assertFalse(a.releaseBubble())
        assertTrue(b.releaseBubble())
        assertFalse(b.releaseBubble())
    }

    @Test fun oldReleaseCannotRemoveNewPendingKey() {
        val text = StringBuilder()
        val order = LetterTapOrder()
        val a = order.down(0) { text.append("a") }
        val b = order.down(1) { text.append("b") }
        a.finish(true)
        val c = order.down(2) { text.append("c") }
        assertEquals("ab", text.toString())
        c.finish(true)
        b.finish(true)
        assertEquals("abc", text.toString())
    }

    @Test fun dragLongPressAndCancellationAreNotFlushed() {
        val order = LetterTapOrder()
        val a = order.down(1) { fail() }
        a.detach()
        order.down(2) { fail() }.finish(false)
        order.down(3) { fail() }.finish(false)
        a.finish(false)
    }

    @Test fun modifiersAndRemappedCommandsDoNotJoinLetterOrder() {
        for (key in listOf("shift", "?123", "globe", "delete", "1")) assertFalse(isOrderedLetter(key, null))
        assertFalse(isOrderedLetter("a", GestureAction.NONE))
        assertFalse(isOrderedLetter("b", GestureAction.COMMAND))
        assertTrue(isOrderedLetter("Q", null))
        assertTrue(isOrderedLetter("m", GestureAction.SEND_RIME))
    }

    @Test fun shortMovesNeverTriggerBoundActions() {
        for (step in listOf(5f, 15f, 30f)) for (sign in listOf(-1, 1)) {
            val d = step * sign
            assertNull(letterSwipe(d, 0f, 30f, 30f, true, true, true, true))
            assertNull(letterSwipe(0f, d, 30f, 30f, true, true, true, true))
        }
    }

    @Test fun horizontalCancellationUsesPeakDistanceAndDirection() {
        for (sign in listOf(-1, 1)) {
            assertFalse(cancelsHorizontalTap(sign * 59f, 0f, 60f))
            assertTrue(cancelsHorizontalTap(sign * 60f, 0f, 60f))
            assertTrue(cancelsHorizontalTap(sign * 65f, 10f, 60f))
            assertFalse(cancelsHorizontalTap(sign * 65f, 60f, 60f))
            assertFalse(cancelsHorizontalTap(0f, sign * 65f, 60f))
        }
    }

    @Test fun unboundDirectionsDoNotTriggerShortcuts() {
        assertNull(KeyAction(GestureAction.NONE, label = "x").activeSwipe())
        assertNotNull(KeyAction(GestureAction.COMMIT, value = "1").activeSwipe())
        for ((x, y) in listOf(0f to 450f, -450f to 0f, 450f to 0f, 65f to 400f)) {
            assertNull(letterSwipe(x, y, 40f, 50f, true, false, false, false))
        }
        assertNull(letterSwipe(0f, -500f, 40f, 50f, false, true, true, true))
    }

    @Test fun configuredShortcutsKeepStrictThresholds() {
        fun swipe(x: Float, y: Float) = letterSwipe(x, y, 40f, 50f, true, true, true, true)
        assertNull(swipe(0f, -50f))
        assertNull(swipe(40f, 0f))
        assertEquals(LetterSwipe.UP, swipe(0f, -51f))
        assertEquals(LetterSwipe.DOWN, swipe(0f, 51f))
        assertEquals(LetterSwipe.LEFT, swipe(-41f, 0f))
        assertEquals(LetterSwipe.RIGHT, swipe(41f, 0f))
    }
}
