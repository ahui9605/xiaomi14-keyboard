package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class DeleteGestureTest {
    @Test fun shortFlicksClearEvenWithLateralDrift() {
        for (ms in listOf(40L, 50L, 60L, 70L, 80L)) {
            for (dy in listOf(-25f, -32f, -45f, -60f)) {
                for (dx in listOf(-10f, 10f)) {
                    assertEquals(DeleteGesture.CLEAR, deleteGesture(dx, dy, 60f, ms, false))
                }
            }
        }
    }

    @Test fun fastJitterNeverClearsEvenOnShortKeys() {
        for (dp in 0..8) for (sign in listOf(-1, 1)) {
            assertEquals(DeleteGesture.TAP, deleteGesture(0f, dp.toFloat() * sign, 20f, 1, false))
        }
    }

    @Test fun distanceUsesMeasuredHeightWithCapAndFallback() {
        assertEquals(DeleteGesture.CLEAR, deleteGesture(0f, -16f, 40f, 200, false))
        assertEquals(DeleteGesture.TAP, deleteGesture(0f, -15.9f, 40f, 200, false))
        for (height in listOf(0f, 50f, 70f)) {
            assertEquals(DeleteGesture.CLEAR, deleteGesture(0f, -20f, height, 200, false))
            assertEquals(DeleteGesture.TAP, deleteGesture(0f, -19.9f, height, 200, false))
        }
    }

    @Test fun shortFlickRequiresSpeedAndMinimumDistance() {
        assertEquals(DeleteGesture.CLEAR, deleteGesture(3f, -14f, 50f, 40, false))
        assertEquals(DeleteGesture.TAP, deleteGesture(3f, -14f, 50f, 41, false))
        assertEquals(DeleteGesture.TAP, deleteGesture(3f, -14f, 50f, 0, false))
        assertEquals(DeleteGesture.TAP, deleteGesture(0f, -11.9f, 50f, 10, false))
        assertEquals(DeleteGesture.CLEAR, deleteGesture(0f, -12f, 50f, 30, false))
    }

    @Test fun diagonalHorizontalAndDownwardMotionsDoNotClear() {
        for (dx in listOf(-40f, -20f, 20f, 40f)) {
            assertEquals(DeleteGesture.TAP, deleteGesture(dx, -25f, 50f, 20, false))
        }
        assertEquals(DeleteGesture.TAP, deleteGesture(0f, 80f, 50f, 40, false))
    }

    @Test fun longPressTakesPriorityOverReleaseMovement() {
        for (dy in listOf(0f, -5f, -25f, -80f)) {
            assertEquals(DeleteGesture.LONG_PRESS, deleteGesture(0f, dy, 50f, 600, true))
        }
    }
}
