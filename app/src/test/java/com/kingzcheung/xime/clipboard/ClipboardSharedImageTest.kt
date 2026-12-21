package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.BuildConfig
import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.PersistableBundle
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Answers
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import android.content.ClipboardManager as SystemClipboard

class ClipboardSharedImageTest {
    private val manager = mock<ClipboardManager>(defaultAnswer = Answers.CALLS_REAL_METHODS)
    private val clipboard = mock<SystemClipboard>()
    private val store = mock<ImeImageShareStore>()
    private val resolver = mock<ContentResolver>()
    private val context = mock<Context>()
    private val clip = mock<ClipData>()
    private val description = mock<ClipDescription>()
    private val item = mock<ClipData.Item>()
    private val uri = mock<Uri>()

    private val prefs = mock<SharedPreferences>()
    private val editor = mock<SharedPreferences.Editor>(defaultAnswer = Answers.RETURNS_SELF)

    @Before fun setUp() {
        whenever(prefs.edit()).thenReturn(editor)
        whenever(context.packageName).thenReturn("com.ximegboard.owner")
        whenever(context.contentResolver).thenReturn(resolver)
        whenever(clipboard.primaryClipDescription).thenReturn(description)
        whenever(clipboard.primaryClip).thenReturn(clip)
        whenever(clip.description).thenReturn(description)
        whenever(description.timestamp).thenReturn(10L)
        whenever(description.mimeTypeCount).thenReturn(1)
        whenever(description.getMimeType(0)).thenReturn("image/png")
        whenever(clip.itemCount).thenReturn(1)
        whenever(clip.getItemAt(0)).thenReturn(item)
        whenever(item.uri).thenReturn(uri)
        whenever(uri.authority).thenReturn("com.ximegboard.owner.fileprovider")
        // 只注入读取链路依赖，避免启动 Room 单例和系统监听。
        for ((field, value) in mapOf("context" to context, "androidClipboardManager" to clipboard,
            "prefs" to prefs, "imageShareStore" to store, "scope" to CoroutineScope(Dispatchers.IO))) {
            ClipboardManager::class.java.getDeclaredField(field).apply { isAccessible = true }.set(manager, value)
        }
        doNothing().whenever(manager).addItem(any(), any())
    }

    @Test fun selfProviderWithoutExtrasOrImageMimeIsNeverStoredAsText() {
        whenever(description.extras).thenReturn(null)
        whenever(description.mimeTypeCount).thenReturn(0)
        whenever(uri.toString()).thenReturn("content://com.ximegboard.owner.fileprovider/ime_image_share/test.png")
        manager.catchUpClipboard()
        verify(uri).authority
        verify(item, never()).text
        verify(manager, never()).addItem(any(), any())
    }

    @Test fun ordinaryExternalUriStillReachesTextFallback() {
        whenever(description.mimeTypeCount).thenReturn(0)
        whenever(uri.authority).thenReturn("other")
        whenever(uri.toString()).thenReturn("content://other/document")
        manager.catchUpClipboard()
        verify(manager).addItem("content://other/document", 10L)
    }

    private fun copy(stamp: Long = 10L) {
        val file = File("share.png")
        val image = PreparedImage(uri, "image/png", file, ImageUriKind.FILE_PROVIDER)
        Mockito.mockStatic(ClipData::class.java).use { clips ->
            clips.`when`<ClipData> { ClipData.newUri(eq(resolver), any(), eq(uri)) }.thenReturn(clip)
            Mockito.mockConstruction(PersistableBundle::class.java).use { extras ->
                assertTrue(manager.copySharedImageUri(image))
                val marker = extras.constructed().single()
                verify(marker).putBoolean("com.ximegboard.clipboard.paste", true)
                verify(description).extras = marker
                verify(clipboard).setPrimaryClip(clip)
                verify(store).selfClipboardShareFile = file
                verify(editor).putString("self_clipboard_share_name", file.name)
                assertEquals(stamp > 0, manager.isCurrentSharedImage(uri, stamp))
            }
        }
    }

    @Test fun fallbackTagsClipAndRejectsMixedItemsWrongMimeAndDifferentTimestamp() {
        copy()
        whenever(item.text).thenReturn("hidden", null)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
        whenever(item.htmlText).thenReturn("<b>hidden</b>", null)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
        val intent = mock<android.content.Intent>()
        whenever(item.intent).thenReturn(intent, null)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
        whenever(clip.itemCount).thenReturn(2, 1)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
        for (mime in listOf("image/*", "image/private.png", "image/jpeg", "text/plain")) {
            whenever(description.getMimeType(0)).thenReturn(mime)
            assertFalse(manager.isCurrentSharedImage(uri, 10L))
        }
        whenever(description.getMimeType(0)).thenReturn("image/png")
        whenever(description.timestamp).thenReturn(11L)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
        assertFalse(manager.isCurrentSharedImage(uri, 11L))
        whenever(description.timestamp).thenReturn(10L)
        assertTrue(manager.isCurrentSharedImage(uri, 10L))
        whenever(item.uri).thenReturn(null)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
    }

    @Test fun distinguishesLocalStateFromSystemClipboardChangesAndReadFailures() {
        copy()
        fun check(expected: SharedImageCheck) {
            assertEquals(expected, manager.verifySharedImage(uri, 10L))
        }
        check(SharedImageCheck.MATCH)
        assertEquals(SharedImageCheck.LOCAL_URI_CHANGED, manager.verifySharedImage(mock(), 10L))
        for (stamp in listOf(-1L, 0L, 11L)) {
            assertEquals(SharedImageCheck.LOCAL_TIMESTAMP_CHANGED, manager.verifySharedImage(uri, stamp))
        }
        whenever(clipboard.primaryClip).thenReturn(null, clip)
        check(SharedImageCheck.CLIP_UNAVAILABLE)
        whenever(clip.itemCount).thenReturn(0, 2, 1)
        check(SharedImageCheck.WRONG_ITEM_COUNT)
        check(SharedImageCheck.WRONG_ITEM_COUNT)
        whenever(item.uri).thenReturn(null, uri)
        check(SharedImageCheck.ITEM_URI_CHANGED)
        whenever(item.text).thenReturn("隐私文字", null)
        check(SharedImageCheck.MIXED_CONTENT)
        whenever(item.htmlText).thenReturn("<b>隐私</b>", null)
        check(SharedImageCheck.MIXED_CONTENT)
        val intent = mock<android.content.Intent>()
        whenever(item.intent).thenReturn(intent, null)
        check(SharedImageCheck.MIXED_CONTENT)
        whenever(description.timestamp).thenReturn(0L, 11L, 10L)
        check(SharedImageCheck.TIMESTAMP_CHANGED)
        check(SharedImageCheck.TIMESTAMP_CHANGED)
        whenever(description.getMimeType(0)).thenReturn("image/jpeg", "image/png")
        check(SharedImageCheck.MIME_CHANGED)
        check(SharedImageCheck.MATCH)
        doThrow(SecurityException("隐私异常")).whenever(clipboard).primaryClip
        check(SharedImageCheck.SECURITY_ERROR)
        doThrow(IllegalStateException("隐私异常")).whenever(clipboard).primaryClip
        check(SharedImageCheck.OTHER_ERROR)
    }

    @Test fun zeroTimestampIsInvalidEvenWhenLocalAndSystemTimestampsMatch() {
        whenever(description.timestamp).thenReturn(0L)
        copy(0L)
        assertEquals(SharedImageCheck.LOCAL_TIMESTAMP_CHANGED, manager.verifySharedImage(uri, 0L))
        assertFalse(manager.isCurrentSharedImage(uri, 0L))
    }

    @Test fun tracesSelfEchoAndMixedReplacementWithoutClipboardData() {
        val request = ImageCommitDiagnostics.newRequest("com.example.host")
        whenever(uri.path).thenReturn("/ime_image_share/private-name.png")
        ImageCommitDiagnostics.trackShare(uri, request)
        copy()
        manager.catchUpClipboard()
        whenever(item.text).thenReturn("隐私文字")
        manager.catchUpClipboard()
        val trace = ImageCommitDiagnostics.recentTraces.filter { it.startsWith("id=${request.id} ") }
        if (!BuildConfig.IMAGE_COMMIT_TRACE) {
            assertTrue(trace.isEmpty())
            return
        }
        assertTrue(trace.any { it.contains("stage=CLIP_WRITE") && it.contains("ok=true") })
        assertTrue(trace.any { it.contains("stage=CLIP_CHANGED") && it.contains("check=MATCH") })
        assertTrue(trace.any { it.contains("stage=CLIP_CHANGED") && it.contains("check=MIXED_CONTENT") })
        assertFalse(trace.any { it.contains("隐私文字") || it.contains("private-name") })
    }

    @Test fun externalReplacementInvalidatesHintAndPersistedShareButSelfEchoDoesNot() {
        copy()
        var changes = 0
        manager.onExternalClipboardChange = { changes++ }
        manager.catchUpClipboard()
        assertEquals(0, changes)
        whenever(prefs.contains("self_clipboard_share_name")).thenReturn(true)
        whenever(item.uri).thenReturn(null)
        whenever(item.text).thenReturn("external")
        manager.catchUpClipboard()
        assertEquals(1, changes)
        verify(editor).remove("self_clipboard_share_name")
        verify(manager).addItem("external", 10L)
    }

    @Test fun clearRemovesShareButTemporarilyUnreadableClipboardDoesNot() {
        whenever(prefs.contains("self_clipboard_share_name")).thenReturn(true)
        whenever(clipboard.primaryClip).thenReturn(null, clip)
        manager.catchUpClipboard()
        verify(editor, never()).remove("self_clipboard_share_name")
        whenever(clip.itemCount).thenReturn(0)
        manager.catchUpClipboard()
        verify(editor).remove("self_clipboard_share_name")
    }

    @Test fun textifiedOwnUrisAreFilteredWithoutHidingOtherLinksOrProse() {
        val pkg = "com.ximegboard.owner"
        val prefix = "content://$pkg.fileprovider/"
        val self = prefix + "ime_image_share/share-test.png"
        whenever(item.uri).thenReturn(null)
        for (text in listOf(self, prefix + "files/clipboard_images/abcdef.jpg")) {
            assertTrue(ClipboardManager.isSelfImageText(text, pkg))
            whenever(item.text).thenReturn(text)
            manager.catchUpClipboard()
        }
        verify(manager, never()).addItem(any(), any())
        for (text in listOf("see $self", "$self text", self.replace("content:", "https:"),
            self.replace("owner.", "other."), prefix + "files/test.png", prefix + "ime_image_share/../other",
            prefix + "files/clipboard_images/other/ime_image_share/share.png")) {
            assertFalse(ClipboardManager.isSelfImageText(text, pkg))
        }
    }

    @Test fun mixedItemWithSameUriInvalidatesActionButKeepsFileUntilReplaced() {
        copy()
        var invalidated = false
        manager.onExternalClipboardChange = { invalidated = true }
        whenever(uri.path).thenReturn("/ime_image_share/share.png")
        whenever(prefs.getString("self_clipboard_share_name", null)).thenReturn("share.png")
        whenever(prefs.contains("self_clipboard_share_name")).thenReturn(true)
        whenever(item.text).thenReturn("injected")
        manager.catchUpClipboard()
        assertTrue(invalidated)
        verify(editor, never()).remove("self_clipboard_share_name")
        whenever(item.text).thenReturn(null)
        assertFalse(manager.isCurrentSharedImage(uri, 10L))
        whenever(uri.path).thenReturn("/files/clipboard_images/share.png")
        manager.catchUpClipboard()
        verify(editor).remove("self_clipboard_share_name")
    }

    @Test fun cancelledDragAndMissingProviderDiscardPrivateCopiesWithoutPublishing() = runBlocking<Unit> {
        val source = "content://media/external/images/media/42"
        val gallery = ClipboardItem(text = "", mediaUri = source, mimeType = "image/png")
        val media = mock<Uri>()
        val missing = mock<File>()
        val cancelled = mock<File>()
        val sent = mock<File>()
        whenever(store.prepare(eq(media), anyOrNull(), anyOrNull())).thenReturn(
            PreparedImage(null, "image/png", missing, null),
            PreparedImage(uri, "image/png", cancelled, ImageUriKind.FILE_PROVIDER),
            PreparedImage(uri, "image/png", sent, ImageUriKind.FILE_PROVIDER),
        )
        Mockito.mockStatic(Uri::class.java).use { uris ->
            uris.`when`<Uri> { Uri.parse(source) }.thenReturn(media)
            manager.prepareDragImage(gallery)
            assertNull(manager.dragImageUri(gallery))
            manager.prepareDragImage(gallery)
            assertEquals(uri, manager.dragImageUri(gallery))
            manager.finishDragImage(started = false, gallery)
            assertNull(manager.dragImageUri(gallery))
            manager.prepareDragImage(gallery)
            manager.finishDragImage(started = true, gallery)
            manager.finishDragImage(started = false, gallery)
        }
        Mockito.verify(missing, Mockito.timeout(2000)).delete()
        Mockito.verify(cancelled, Mockito.timeout(2000)).delete()
        verify(sent, never()).delete()
        verify(context, never()).applicationContext
        verify(resolver, never()).insert(any(), anyOrNull())
    }

    @Test fun galleryDragUsesOnlyPreparedCopyAndOversizeFallsBack() = runBlocking<Unit> {
        val source = "content://media/external/images/media/42"
        val gallery = ClipboardItem(text = "", mediaUri = source, mimeType = "image/png")
        val media = mock<Uri>()
        val dragFile = mock<File>()
        val image = PreparedImage(uri, "image/png", dragFile, ImageUriKind.FILE_PROVIDER)
        whenever(store.prepare(eq(media), anyOrNull(), anyOrNull())).thenReturn(image)
        Mockito.mockStatic(Uri::class.java).use { uris ->
            uris.`when`<Uri> { Uri.parse(source) }.thenReturn(media)
            assertNull(manager.dragImageUri(gallery))
            manager.prepareDragImage(gallery)
            assertEquals(uri, manager.dragImageUri(gallery))
            assertNull(manager.dragImageUri(gallery.copy(id = 3)))
            manager.prepareDragImage(gallery.copy(sizeBytes = ClipboardImageStore.MAX_IMAGE_BYTES + 1))
            assertNull(manager.dragImageUri(gallery))
        }
        verify(store).prepare(eq(media), anyOrNull(), anyOrNull())
        Mockito.verify(dragFile, Mockito.timeout(2000)).delete()
    }
}
