package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.BuildConfig
import android.net.Uri
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

class ImageCommitDiagnosticsTest {
    @Test fun eventsAndReportNeverExposeRawInputsAndMemoryRetainsOnlyNewestEighty() {
        val raw = "content://private/hidden-name.png"
        val request = ImageCommitDiagnostics.newRequest("$raw\n选区原文")
        val types = arrayOf("image/png;filename=hidden-name.png", "image/hidden-name.png", "/private/选区原文", raw)
        val error = SecurityException("原始异常 $raw").imageCommitError()
        ImageCommitDiagnostics.record("hidden.png", types, ImageCommitResult.COMMIT_EXCEPTION, errorKind = error)
        repeat(85) { index ->
            ImageCommitDiagnostics.trace(
                request, ImageStage.SELECTION_QUERY, reason = PasteBlockReason.SELECTION_QUERY_ERROR,
                declared = types, mime = raw, error = error, elapsedMs = index.toLong(),
            )
        }
        val events = ImageCommitDiagnostics.recentTraces
        if (!BuildConfig.IMAGE_COMMIT_TRACE) {
            assertTrue(events.isEmpty())
            return
        }
        assertEquals(80, events.size)
        assertTrue(events.first().endsWith(" ms=5"))
        assertTrue(events.last().endsWith(" ms=84"))
        assertTrue(events.all {
            it.startsWith("id=${request.id} stage=SELECTION_QUERY target=UNKNOWN") &&
                it.contains("error=SECURITY") && it.contains("mime=UNKNOWN declared=image/png,UNKNOWN")
        })
        val report = ImageCommitDiagnostics.formatReport()
        for (forbidden in listOf("content://", "private/", "hidden", "选区原文", "原始异常", "pid=", "uid=")) {
            assertFalse(events.any { it.contains(forbidden, ignoreCase = true) })
            assertFalse(report.contains(forbidden, ignoreCase = true))
        }
        assertFalse(events.any { it.contains('\n') || it.contains('\r') })
    }

    @Test fun uriIndexIsBoundedAndOnlyTracksShareDirectory() {
        fun trackedUri(path: String): Uri {
            val uri = mock<Uri>()
            whenever(uri.path).thenReturn(path)
            return uri
        }
        val request = ImageCommitDiagnostics.newRequest("host.app")
        val other = trackedUri("/files/ime_image_share/private.png")
        ImageCommitDiagnostics.trackShare(other, request)
        assertNull(ImageCommitDiagnostics.lookupShare(other))
        val uris = List(33) { trackedUri("/ime_image_share/private-$it.png") }
        uris.forEach { ImageCommitDiagnostics.trackShare(it, request) }
        assertNull(ImageCommitDiagnostics.lookupShare(uris.first()))
        if (!BuildConfig.IMAGE_COMMIT_TRACE) {
            uris.forEach { assertNull(ImageCommitDiagnostics.lookupShare(it)) }
            return
        }
        uris.drop(1).forEach { assertSame(request, ImageCommitDiagnostics.lookupShare(it)) }
        assertFalse(ImageCommitDiagnostics.formatReport().contains("/ime_image_share/"))
    }

    @Test fun providerCallerClassificationDoesNotExposeOtherPackages() {
        fun caller(pkg: String?) = providerCallerKind(pkg, "ime.owner", "com.tencent.mobileqq")
        assertEquals(ProviderCallerKind.ANONYMOUS, caller(null))
        assertEquals(ProviderCallerKind.SELF, caller("ime.owner"))
        assertEquals(ProviderCallerKind.TARGET, caller("com.tencent.mobileqq"))
        assertEquals(ProviderCallerKind.MIUI_PHRASE, caller("com.miui.phrase"))
        assertEquals(ProviderCallerKind.SYSTEM, caller("android"))
        assertEquals(ProviderCallerKind.SYSTEM, caller("com.android.systemui"))
        assertEquals(ProviderCallerKind.OTHER, caller("another.private.package"))
    }

    @Test fun plausibleFilenamesAndCustomSubtypesAreNeverReportedAndListIsBounded() {
        val types = arrayOf("image/private-name.png", "text/otp123456", "image/gif", "*/*", "image/*",
            "image/png", "image/jpeg", "image/webp", "image/bmp", "text/plain", "image/avif")
        ImageCommitDiagnostics.record("example.host", types, ImageCommitResult.MIME_MISMATCH)
        if (!BuildConfig.IMAGE_COMMIT_TRACE) {
            assertTrue(ImageCommitDiagnostics.entries.value.isEmpty())
            return
        }
        val safe = ImageCommitDiagnostics.entries.value.first().declaredMimeTypes
        assertEquals(8, safe.size)
        assertEquals(listOf("image/other", "other/*"), safe.take(2))
        val report = ImageCommitDiagnostics.formatReport()
        assertFalse(report.contains("private-name"))
        assertFalse(report.contains("otp123456"))
    }

    @Test fun keepsFiveNewestRecordsAndDropsPathsParametersAndUntrustedStrings() {
        val image = PreparedImage(mock(), "image/png", File("private-secret.png"), ImageUriKind.FILE_PROVIDER, "image/jpeg")
        for (i in 1..7) {
            ImageCommitDiagnostics.record(
                "sample.host$i",
                arrayOf(" IMAGE/PNG; filename=secret.png", "content://media/secret", "/secret/file", "image/*"),
                ImageCommitResult.COMMIT_EXCEPTION, image, ImageCommitError.SECURITY, clipboardFallback = true,
            )
        }
        val records = ImageCommitDiagnostics.entries.value
        if (!BuildConfig.IMAGE_COMMIT_TRACE) {
            assertTrue(records.isEmpty())
            return
        }
        assertEquals((7 downTo 3).map { "sample.host$it" }, records.map { it.packageName })
        assertEquals(listOf("image/png", "other/*", "image/*"), records.first().declaredMimeTypes)
        val report = ImageCommitDiagnostics.formatReport()
        assertTrue(report.contains("直插异常"))
        assertTrue(report.contains("image/jpeg"))
        assertTrue(report.contains("image/png"))
        assertTrue(report.contains("SECURITY"))
        assertTrue(report.contains("已复制 是"))
        assertFalse(report.contains("secret"))
        assertFalse(report.contains("content://"))
    }
}
