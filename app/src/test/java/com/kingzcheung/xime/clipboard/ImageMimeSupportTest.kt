package com.kingzcheung.xime.clipboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageMimeSupportTest {
    @Test fun normalizesAliasesAndParametersOnly() {
        assertNull(normalizeMime(null))
        assertNull(normalizeMime(" ;param"))
        assertEquals("image/jpeg", normalizeMime("  ImAge/JPG ; quality=1 "))
        assertEquals("image/bmp", normalizeMime(" IMAGE/X-MS-BMP"))
        assertEquals("image/heic", normalizeMime("image/heif"))
        assertEquals("image/x-custom", normalizeMime(" IMAGE/X-CUSTOM "))
    }

    @Test fun matchesOnlyConcreteImageWithExactTypeOrWholeWildcard() {
        assertTrue(supportsMimeType(arrayOf("text/plain", " IMAGE/JPG ;q=1"), " image/JPEG "))
        assertTrue(supportsMimeType(arrayOf("IMAGE/*"), "IMAGE/PNG ; size=1"))
        assertTrue(supportsMimeType(arrayOf("*/*"), "image/webp"))
        for (bad in listOf(null, "", "image/", "imagefoo/png", "image/*", "image/p*g", "image/a/b", "text/plain")) {
            assertFalse(supportsMimeType(arrayOf("*/*", "image/*"), bad))
        }
        for (bad in listOf("imag/*", "imagefoo/*", "*/png", "image/p*", "image/", "image/jpeg")) {
            assertFalse(supportsMimeType(arrayOf(bad), "image/png"))
        }
        assertFalse(supportsMimeType(null, "image/png"))
        assertFalse(supportsMimeType(emptyArray(), "image/png"))
    }

    @Test fun negotiatesStaticFormatsOnlyWhenNeeded() {
        val both = arrayOf("image/JPG", " IMAGE/PNG; q=1")
        for (source in listOf("webp", "bmp", "heif", "avif")) {
            assertEquals("image/png", chooseTranscodeTarget(both, "image/$source"))
        }
        assertEquals("image/jpeg", chooseTranscodeTarget(arrayOf("image/jpg"), "image/png"))
        assertEquals("image/png", chooseTranscodeTarget(arrayOf("image/png"), "image/jpg"))
        for (source in listOf("gif", "svg+xml", "apng", "png", "jpeg", "*")) {
            assertNull(chooseTranscodeTarget(both, "image/$source"))
        }
        assertNull(chooseTranscodeTarget(arrayOf("image/*", "image/png"), "image/webp"))
        assertNull(chooseTranscodeTarget(arrayOf("text/plain"), "image/webp"))
        assertNull(chooseTranscodeTarget(null, "image/webp"))
        assertNull(chooseTranscodeTarget(emptyArray(), "image/webp"))
    }
}
