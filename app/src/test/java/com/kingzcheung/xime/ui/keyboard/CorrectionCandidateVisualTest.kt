package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.kingzcheung.xime.service.CORRECTION_COMMENT
import com.kingzcheung.xime.service.CORRECTION_PRIMARY_COMMENT
import com.kingzcheung.xime.service.CORRECTION_MEMORY_COMMENT
import com.kingzcheung.xime.service.displayComment
import com.kingzcheung.xime.service.isCorrectionComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionCandidateVisualTest {
    private fun background(base: Color, dark: Boolean) = correctionCandidateBackground(
        CandidateBarVisuals(base, Color.Black, Color.Gray, isDarkTheme = dark, highlightFirstCandidate = false)
    )

    @Test
    fun realSurfaceWinsOverThemeAndContrastStaysSubtle() {
        val light = background(Color.White, true)
        val dark = background(Color.Black, false)
        assertEquals(Color.Black.copy(alpha = 0.085f), light)
        assertEquals(Color.White.copy(alpha = 0.14f), dark)
        assertTrue(light.compositeOver(Color.White).luminance() in 0.78f..0.9f)
        assertTrue(dark.compositeOver(Color.Black).luminance() in 0.01f..0.04f)
        assertEquals(light, background(Color.Transparent, false))
        assertEquals(dark, background(Color.White.copy(alpha = 0.05f), true))
    }

    @Test
    fun correctionTintPreservesContrastOnLightAndDarkGraySurfaces() {
        val light = Color(0xFFF1F3F4)
        val dark = Color(0xFF202124)
        val lightPill = background(light, true).compositeOver(light)
        val darkPill = background(dark, false).compositeOver(dark)
        assertTrue(lightPill.luminance() < light.luminance())
        assertTrue(darkPill.luminance() > dark.luminance())
        assertTrue((lightPill.luminance() + 0.05f) / (dark.luminance() + 0.05f) > 4.5f)
        assertTrue((light.luminance() + 0.05f) / (darkPill.luminance() + 0.05f) > 4.5f)
    }

    @Test
    fun bothTiersHideOnlyInternalComments() {
        for (marker in listOf(CORRECTION_COMMENT, CORRECTION_PRIMARY_COMMENT, CORRECTION_MEMORY_COMMENT)) {
            assertTrue(marker.isCorrectionComment())
            assertEquals("", marker.displayComment(true))
            assertEquals("", marker.displayComment(false))
        }
        assertFalse("ni hao".isCorrectionComment())
        assertEquals("ni hao", "ni hao".displayComment(true))
        assertEquals("", "ni hao".displayComment(false))
    }
}
