package com.kingzcheung.xime.service

import android.content.ClipDescription
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.RemoteException
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import androidx.compose.runtime.mutableStateOf
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.clipboard.ImageCommitDiagnostics
import com.kingzcheung.xime.clipboard.ImageCommitError
import com.kingzcheung.xime.clipboard.ImageCommitResult
import com.kingzcheung.xime.clipboard.ImageShareSender
import com.kingzcheung.xime.clipboard.ImageTraceDetail
import com.kingzcheung.xime.clipboard.ImageUriKind
import com.kingzcheung.xime.clipboard.ImeImageShareStore
import com.kingzcheung.xime.clipboard.PreparedImage
import com.kingzcheung.xime.clipboard.SharedImageCheck
import com.kingzcheung.xime.clipboard.db.ClipboardEntry
import com.kingzcheung.xime.ui.emoji.EmojiSearchInput
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doSuspendableAnswer
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.eq
import org.mockito.kotlin.inOrder
import org.mockito.kotlin.isNull
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.same
import org.mockito.kotlin.times
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever

class ImeImageCommitTest {
    @Before
    @After
    fun resetEmojiSearch() = EmojiSearchInput.reset()


    private val service = mock<XimeInputMethodService>()
    private val manager = mock<ClipboardManager>()
    private val store = mock<ImeImageShareStore>()
    private val sender = mock<ImageShareSender>()
    private val ic = mock<InputConnection>()
    private val editor = EditorInfo().apply {
        packageName = "host.qq"
        inputType = InputType.TYPE_CLASS_TEXT
        contentMimeTypes = arrayOf("image/*")
    }
    private val ui = mutableStateOf(InputUIState(inputSessionId = 10))
    private val candidates = mutableStateOf(CandidateState())
    private val file = File("local.png")
    private val item = ClipboardItem(id = 12, text = "", type = ClipboardEntry.TYPE_IMAGE, mimeType = "image/png")
    private val uri = mock<Uri>()
    private val image = PreparedImage(uri, "image/png", mock(), ImageUriKind.FILE_PROVIDER)
    private val last get() = ImageCommitDiagnostics.entries.value.first()
    private var hint: ClipboardHint? = null
    private lateinit var commit: ImeTextCommit

    private fun scenario(block: suspend TestScope.() -> Unit) = runTest {
        val prediction = mock<PredictionManager>()
        whenever(service.isInputViewShown).thenReturn(true)
        whenever(service.predictionManager).thenReturn(prediction)
        whenever(service.clipboardManager).thenReturn(manager)
        whenever(service.packageName).thenReturn("ime")
        whenever(service.currentInputEditorInfo).thenReturn(editor)
        whenever(service.currentInputConnection).thenReturn(ic)
        whenever(service.captureEditor()).thenAnswer { EditorTarget(10, ic, editor.packageName, false) }
        whenever(service.isCurrent(any())).thenReturn(true)
        whenever(service.editorSelectionStart).thenReturn(2)
        whenever(service.editorSelectionEnd).thenReturn(2)
        whenever(manager.sharedImageTimestamp).thenReturn(123L)
        whenever(service.serviceScope).thenReturn(this)
        whenever(service.uiState).thenReturn(ui)
        whenever(service.candidateState).thenReturn(candidates)
        whenever(service.clipboardHint).thenAnswer { hint }
        doAnswer { hint = it.getArgument(0) }.whenever(service).clipboardHint = anyOrNull()
        whenever(manager.imageShareStore).thenReturn(store)
        whenever(manager.imageFileOf(item)).thenReturn(file)
        whenever(manager.copySharedImageUri(any())).thenReturn(true)
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.MATCH)
        whenever(service.dispatchImagePaste(same(ic), eq(uri), eq(123L), any())).thenAnswer {
            if (it.getArgument<() -> Boolean>(3)()) true else null
        }
        whenever(store.prepare(eq(file), anyOrNull(), anyOrNull())).thenReturn(image)
        commit = ImeTextCommit(service, StandardTestDispatcher(testScheduler), sender)
        block()
        verify(service, never()).performEditorMenuAction(any())
        verify(ic, never()).performContextMenuAction(any())
    }

    private fun TestScope.send() {
        commit.selectClipboardImage(item)
        testScheduler.advanceUntilIdle()
    }

    @Test fun noEditorOrConnectionDoesNotPrepareOrCopy() = scenario {
        whenever(service.currentInputEditorInfo).thenReturn(null)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.NO_EDITOR, last.result)
        whenever(service.currentInputEditorInfo).thenReturn(editor)
        whenever(service.currentInputConnection).thenReturn(null)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.NO_CONNECTION, last.result)
        verifyNoInteractions(store)
        verify(manager, never()).copySharedImageUri(any())
        assertNull(hint)
    }

    @Test fun sensitiveEditorsBlockSharing() = scenario {
        for (type in listOf(InputType.TYPE_NULL, InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)) {
            editor.inputType = type
            send()
        }
        editor.inputType = InputType.TYPE_CLASS_TEXT
        editor.hintText = "请输入验证码"
        send()
        verifyNoInteractions(store, ic)
        verify(service, never()).grantUriPermission(any(), any(), any())
        assertNull(hint)
    }

    @Test fun acceptedGalleryImageGrantsOnlyPreparedUriBeforeCommitAndDoesNotCopy() = scenario {
        val source = mock<Uri>()
        val gallery = item.copy(mediaUri = "content://media/external/images/media/42", isScreenshot = true)
        val converted = image.copy(transcodedFrom = "image/jpeg")
        whenever(store.prepare(eq(source), anyOrNull(), anyOrNull())).thenReturn(converted)
        whenever(ic.commitContent(any(), any(), isNull())).thenReturn(true)
        candidates.value = CandidateState(isComposing = true)
        Mockito.mockStatic(Uri::class.java).use { uris ->
            uris.`when`<Uri> { Uri.parse(gallery.mediaUri) }.thenReturn(source)
            Mockito.mockConstruction(ClipDescription::class.java) { _, args ->
                assertEquals(listOf("image/png"), (args.arguments()[1] as Array<*>).toList())
            }.use { descriptions ->
                Mockito.mockConstruction(InputContentInfo::class.java) { _, args ->
                    assertEquals(uri, args.arguments()[0])
                    assertEquals(descriptions.constructed().single(), args.arguments()[1])
                }.use {
                    assertNull(commit.selectClipboardCard(gallery))
                    editor.contentMimeTypes!![0] = "text/plain"
                    testScheduler.advanceUntilIdle()
                }
            }
        }
        inOrder(ic, service) {
            verify(ic).finishComposingText()
            verify(service).grantUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            verify(ic).commitContent(any(), eq(InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION), isNull())
        }
        verify(manager, never()).copySharedImageUri(any())
        verify(manager, never()).markConsumedById(any())
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            assertEquals(ImageCommitResult.ACCEPTED, last.result)
            assertEquals(listOf("image/*"), last.declaredMimeTypes)
            assertEquals("image/jpeg", last.actualMime)
            assertEquals("image/png", last.transcodedTo)
            assertFalse(last.clipboardFallback)
        }
        assertNull(hint)
    }

    @Test fun repeatedCardTapsAndEmojiDeliverOncePerTapWithoutReordering() = scenario {
        whenever(ic.commitContent(any(), any(), isNull())).thenReturn(true)
        repeat(2) { assertNull(commit.selectClipboardCard(item)) }
        commit.commitImage(file.path)
        testScheduler.advanceUntilIdle()
        verify(ic, times(3)).commitContent(any(), any(), isNull())
        verify(manager, never()).markConsumedById(any())
        verify(manager, never()).copySharedImageUri(any())
        verify(service, never()).closeClipboardRow()
    }

    @Test fun absentAndMismatchedTypesCopyWithGrantButNeverAutoPaste() = scenario {
        editor.contentMimeTypes = null
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            assertEquals(ImageCommitResult.NO_DECLARED_MIME, last.result)
            assertTrue(last.clipboardFallback)
        }
        assertEquals("已复制图片，可点粘贴或长按输入框", hint!!.message)
        assertTrue(hint!!.canPaste)
        editor.contentMimeTypes = arrayOf("image/gif")
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.MIME_MISMATCH, last.result)
        assertTrue(hint!!.canPaste)
        verify(ic, times(2)).getSelectedText(0)
        verify(service, times(2)).grantUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(manager, times(2)).copySharedImageUri(same(image))
        verify(manager, times(2)).markConsumedById(item.id)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
        hint!!.onPaste!!.invoke()
        verify(service).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
        assertNull(hint)
    }

    @Test fun browserPackagesMatchExactlyAfterLowercasing() {
        for (pkg in listOf("com.UCMobile", "com.microsoft.emmx.canary", "org.mozilla.firefox_beta", "com.tencent.mtt")) {
            assertTrue(isAutoImagePasteBrowser(pkg))
        }
        for (pkg in listOf(null, "", "com.microsoft.emmx.extra", "host.com.android.chrome", "com.tencent.mobileqq")) {
            assertFalse(isAutoImagePasteBrowser(pkg))
        }
    }

    @Test fun browsersPasteOnceAfterVerifiedCopyWithoutCreatingAHint() = scenario {
        editor.contentMimeTypes = null
        whenever(ic.getSelectedText(0)).thenReturn("")
        for ((index, pkg) in listOf("com.microsoft.emmx", "com.android.chrome").withIndex()) {
            editor.packageName = pkg
            commit.selectClipboardCard(item)
            testScheduler.advanceUntilIdle()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.NO_DECLARED_MIME, last.result)
            assertNull(hint)
            verify(service, times(index + 1)).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
            if (BuildConfig.IMAGE_COMMIT_TRACE) {
                val trace = ImageCommitDiagnostics.recentTraces.last()
                assertTrue(trace.contains("stage=MENU_DISPATCH target=$pkg reason=NONE ok=true ms="))
            }
            updateSelection(3)
        }
        inOrder(manager, ic, service) {
            repeat(2) {
                verify(manager).copySharedImageUri(same(image))
                verify(ic).getSelectedText(0)
                verify(manager).verifySharedImage(uri, 123L)
                verify(service).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
            }
        }
        verify(service, never()).clipboardHint = any<ClipboardHint>()
        verify(manager, never()).markConsumedById(any())
        verify(ic, never()).commitContent(any(), any(), anyOrNull())
        verify(ic, never()).sendKeyEvent(any())
        verifyNoInteractions(sender)
    }

    @Test fun browserOnlyAutoPastesOnMimeMismatchAndNeverAfterAttempt() = scenario {
        editor.packageName = "com.microsoft.emmx"
        whenever(ic.getSelectedText(0)).thenReturn("")
        editor.contentMimeTypes = arrayOf("image/gif")
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.MIME_MISMATCH, last.result)
        assertNull(hint)
        editor.contentMimeTypes = arrayOf("image/*")
        whenever(ic.commitContent(any(), any(), isNull())).thenReturn(false, true)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.COMMIT_REJECTED, last.result)
        assertTrue(hint!!.canPaste)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.ACCEPTED, last.result)
        assertNull(hint)
        verify(ic, times(2)).commitContent(any(), any(), isNull())
        verify(manager, times(2)).copySharedImageUri(same(image))
        verify(service).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
    }

    @Test fun browserBlocksUnsafeSelectionsAndCompositionEvenWhenCursorRecovers() = scenario {
        editor.packageName = "com.microsoft.emmx"
        editor.contentMimeTypes = null
        for ((start, end) in listOf(2 to 4, 4 to 2, -1 to -1, -1 to 0)) {
            whenever(service.editorSelectionStart).thenReturn(start)
            whenever(service.editorSelectionEnd).thenReturn(end)
            send()
            assertFalse(hint!!.canPaste)
            updateSelection(2)
            assertEquals(start < 0, hint!!.canPaste)
        }
        whenever(ic.getSelectedText(0)).thenReturn("保留选区", "")
        send()
        assertFalse(hint!!.canPaste)
        candidates.value = CandidateState(isComposing = true)
        send()
        assertFalse(hint!!.canPaste)
        candidates.value = CandidateState()
        whenever(service.hasImagePasteComposition()).thenReturn(true)
        send()
        assertFalse(hint!!.canPaste)
        whenever(service.hasImagePasteComposition()).thenReturn(false)
        updateSelection(2)
        assertTrue(hint!!.canPaste)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun browserRechecksSelectionClipboardAndSessionBeforeDispatch() = scenario {
        editor.packageName = "com.microsoft.emmx"
        editor.contentMimeTypes = null
        whenever(manager.copySharedImageUri(image)).thenReturn(false, true)
        send()
        assertFalse(hint!!.canPaste)
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.ITEM_URI_CHANGED)
        send()
        assertFalse(hint!!.canPaste)
        doAnswer {
            whenever(service.editorSelectionEnd).thenReturn(3)
            SharedImageCheck.MATCH
        }.whenever(manager).verifySharedImage(uri, 123L)
        send()
        assertFalse(hint!!.canPaste)
        whenever(service.editorSelectionEnd).thenReturn(2)
        doAnswer {
            ui.value = InputUIState(inputSessionId = 11)
            SharedImageCheck.MATCH
        }.whenever(manager).verifySharedImage(uri, 123L)
        send()
        assertNull(hint)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun browserCannotAutoPasteAfterHiddenWindowOrInitiallyUnknownSelection() = scenario {
        editor.packageName = "com.microsoft.emmx"
        editor.contentMimeTypes = null
        whenever(service.editorSelectionStart).thenReturn(-1)
        whenever(service.editorSelectionEnd).thenReturn(-1)
        commit.selectClipboardImage(item)
        updateSelection(2)
        testScheduler.advanceUntilIdle()
        assertTrue(hint!!.canPaste)
        commit.selectClipboardImage(item)
        commit.onImageWindowHidden()
        testScheduler.advanceUntilIdle()
        assertNull(hint)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun rejectedCommitReusesCopyWithoutRetryAndStaleHintCannotPaste() = scenario {
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.COMMIT_REJECTED, last.result)
        assertTrue(hint!!.canPaste)
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertTrue(last.clipboardFallback)
        assertEquals("图片已复制，请确认后再粘贴", hint!!.message)
        verify(ic).commitContent(any(), any(), isNull())
        verify(manager).copySharedImageUri(same(image))
        verify(manager).markConsumedById(item.id)
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.ITEM_URI_CHANGED)
        hint!!.onPaste!!.invoke()
        assertEquals("粘贴失败，请长按输入框重试", hint!!.message)
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.MATCH)
        send()
        editor.inputType = InputType.TYPE_CLASS_NUMBER
        hint!!.onPaste!!.invoke()
        editor.inputType = InputType.TYPE_CLASS_TEXT
        send()
        ui.value = InputUIState(inputSessionId = 11)
        hint!!.onPaste!!.invoke()
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun exceptionsAreClassifiedWithoutRetainingTheirMessages() = scenario {
        val exceptions = listOf(
            SecurityException("secret.png") to ImageCommitError.SECURITY,
            IllegalArgumentException("secret.png") to ImageCommitError.ILLEGAL_ARGUMENT,
            RemoteException("secret.png") to ImageCommitError.REMOTE,
            IOException("secret.png") to ImageCommitError.OTHER,
        )
        for ((e, kind) in exceptions) {
            doAnswer { throw e }.whenever(ic).commitContent(any(), any(), isNull())
            send()
            if (BuildConfig.IMAGE_COMMIT_TRACE) {
                assertEquals(ImageCommitResult.COMMIT_EXCEPTION, last.result)
                assertEquals(kind, last.errorKind)
            }
            assertTrue(hint!!.canPaste)
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertTrue(last.clipboardFallback)
        }
        assertFalse(ImageCommitDiagnostics.formatReport().contains("secret"))
        verify(ic, times(4)).commitContent(any(), any(), isNull())
        verify(manager, times(4)).copySharedImageUri(same(image))
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun grantFailureStillAllowsProtocolGrantAndIsDiagnosed() = scenario {
        doThrow(SecurityException()).whenever(service).grantUriPermission(any(), any(), any())
        whenever(ic.commitContent(any(), any(), isNull())).thenReturn(true)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            assertEquals(ImageCommitResult.ACCEPTED, last.result)
            assertEquals(ImageCommitError.SECURITY, last.errorKind)
        }
        verify(manager, never()).copySharedImageUri(any())
    }

    @Test fun bridgeAndOwnPackageNeverReceiveExplicitGrant() = scenario {
        whenever(store.prepare(eq(file), anyOrNull(), anyOrNull()))
            .thenReturn(image.copy(uriKind = ImageUriKind.MEDIA_BRIDGE), image)
        send()
        editor.packageName = service.packageName
        send()
        verify(service, never()).grantUriPermission(any(), any(), any())
    }

    @Test fun missingPrepareAndClipboardFailuresDoNotMarkConsumedOrOfferPaste() = scenario {
        whenever(manager.imageFileOf(item)).thenReturn(null, file)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SOURCE_UNAVAILABLE, last.result)
        assertEquals("图片已失效，请重新选择", hint!!.message)
        assertFalse(hint!!.canPaste)
        doAnswer { throw IOException() }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.PREPARE_FAILED, last.result)
        assertEquals("图片复制失败", hint!!.message)
        doAnswer { image }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
        whenever(manager.copySharedImageUri(image)).thenReturn(false)
        send()
        assertEquals("图片复制失败", hint!!.message)
        assertFalse(hint!!.canPaste)
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertFalse(last.clipboardFallback)
        verify(manager, never()).markConsumedById(any())
    }

    @Test fun changeDuringPrepareAbandonsAllSideEffects() = scenario {
        val switches = listOf<() -> Unit>(
            { ui.value = InputUIState(inputSessionId = 11) },
            { editor.packageName = "host.other" },
            { commit.finishImageSession() },
            { whenever(service.currentInputConnection).thenReturn(null) },
        )
        for (switch in switches) {
            doAnswer { switch(); image }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
            send()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
            assertNull(hint)
        }
        verifyNoInteractions(ic)
        verify(manager, never()).copySharedImageUri(any())
        verify(service, never()).grantUriPermission(any(), any(), any())
    }

    @Test fun sessionLostWhileHostRejectsDoesNotOverwriteNewClipboard() = scenario {
        whenever(ic.commitContent(any(), any(), isNull())).thenAnswer {
            editor.packageName = "another.host"
            false
        }
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
        verify(ic).commitContent(any(), any(), isNull())
        verify(manager, never()).copySharedImageUri(any())
        verify(manager, never()).markConsumedById(any())
        assertNull(hint)
    }

    @Test fun clipboardSecurityFailureIsNotReportedAsSuccessfulCopy() = scenario {
        editor.contentMimeTypes = emptyArray()
        whenever(manager.copySharedImageUri(image)).thenThrow(SecurityException("content://private"))
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            assertEquals(ImageCommitResult.NO_DECLARED_MIME, last.result)
            assertEquals(ImageCommitError.SECURITY, last.errorKind)
        }
        assertFalse(hint!!.canPaste)
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertFalse(last.clipboardFallback)
        assertEquals("图片复制失败", hint!!.message)
        assertFalse(ImageCommitDiagnostics.formatReport().contains("content://private"))
        verifyNoInteractions(ic)
        verify(manager, never()).markConsumedById(any())
    }

    @Test fun selectionUnknownNonCollapsedOrNonEmptyNeverOffersOrPerformsPaste() = scenario {
        editor.contentMimeTypes = null
        for ((start, end) in listOf(0 to 3, 3 to 0, -1 to -1, -1 to 0)) {
            whenever(service.editorSelectionStart).thenReturn(2)
            whenever(service.editorSelectionEnd).thenReturn(2)
            send()
            whenever(service.editorSelectionStart).thenReturn(start)
            whenever(service.editorSelectionEnd).thenReturn(end)
            hint!!.onPaste!!.invoke()
            assertEquals("粘贴失败，请长按输入框重试", hint!!.message)
            send()
            assertFalse(hint!!.canPaste)
        }
        whenever(service.editorSelectionStart).thenReturn(0)
        whenever(service.editorSelectionEnd).thenReturn(0)
        whenever(ic.getSelectedText(0)).thenReturn("不能删除")
        send()
        assertFalse(hint!!.canPaste)
        doAnswer { throw SecurityException() }.whenever(ic).getSelectedText(0)
        send()
        assertFalse(hint!!.canPaste)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun changedSelectionCompositionAndSecretEditorBlockPreviouslyOfferedAction() = scenario {
        send()
        whenever(ic.getSelectedText(0)).thenReturn("保留", "")
        hint!!.onPaste!!.invoke()
        send()
        whenever(service.editorSelectionEnd).thenReturn(4)
        hint!!.onPaste!!.invoke()
        whenever(service.editorSelectionEnd).thenReturn(2)
        send()
        candidates.value = CandidateState(isComposing = true)
        hint!!.onPaste!!.invoke()
        candidates.value = CandidateState()
        send()
        editor.inputType = InputType.TYPE_NULL
        hint!!.onPaste!!.invoke()
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun selectionChangedDuringClipboardCheckBlocksMenuPaste() = scenario {
        send()
        doAnswer {
            whenever(service.editorSelectionEnd).thenReturn(3)
            SharedImageCheck.MATCH
        }.whenever(manager).verifySharedImage(uri, 123L)
        hint!!.onPaste!!.invoke()
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    private fun updateSelection(start: Int, end: Int = start) {
        whenever(service.editorSelectionStart).thenReturn(start)
        whenever(service.editorSelectionEnd).thenReturn(end)
        commit.onImageSelectionChanged()
    }

    @Test fun unknownCursorCanRecoverTwiceWithinOneCopyWithoutPastingAutomatically() = scenario {
        editor.contentMimeTypes = null
        whenever(service.editorSelectionStart).thenReturn(-1)
        whenever(service.editorSelectionEnd).thenReturn(-1)
        send()
        val id = hint!!.requestId
        assertFalse(hint!!.canPaste)
        assertTrue(hint!!.onDismiss != null)
        verifyNoInteractions(ic)
        updateSelection(0)
        val oldPaste = hint!!.onPaste!!
        updateSelection(-1)
        assertFalse(hint!!.canPaste)
        updateSelection(2)
        assertEquals(id, hint!!.requestId)
        assertTrue(hint!!.canPaste)
        oldPaste()
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
        hint!!.onPaste!!.invoke()
        verify(service).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
        verify(manager, times(3)).verifySharedImage(uri, 123L)
        verify(manager).copySharedImageUri(image)
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            val trace = ImageCommitDiagnostics.recentTraces.filter { it.startsWith("id=$id ") }
            assertTrue(trace.any { it.contains("reason=UNKNOWN_SELECTION") })
            assertTrue(trace.any { it.contains("stage=MENU_DISPATCH") && it.contains("ok=true") })
        }
    }

    @Test fun selectedRangeOrSelectedTextPermanentlyRevokesPasteForThisCopy() = scenario {
        send()
        val oldPaste = hint!!.onPaste!!
        updateSelection(5, 2)
        updateSelection(-1)
        updateSelection(2)
        assertFalse(hint!!.canPaste)
        verifyNoInteractions(sender)
        oldPaste()
        whenever(ic.getSelectedText(0)).thenReturn("隐私选区", "")
        send()
        updateSelection(0)
        assertFalse(hint!!.canPaste)
        assertFalse(ImageCommitDiagnostics.recentTraces.any { it.contains("隐私选区") })
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun selectionQueryFailureShowsRetryAndOnlyRecordsCategory() = scenario {
        send()
        val shown = hint!!
        doAnswer { throw SecurityException("选区异常原文") }.whenever(ic).getSelectedText(0)
        shown.onPaste!!.invoke()
        assertEquals("粘贴失败，请长按输入框重试", hint!!.message)
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            val trace = ImageCommitDiagnostics.recentTraces.filter { it.startsWith("id=${shown.requestId} ") }
            assertTrue(trace.any {
                it.contains("stage=SELECTION_QUERY") && it.contains("reason=SELECTION_QUERY_ERROR") &&
                    it.contains("error=SECURITY") && it.contains("ms=")
            })
            assertFalse(trace.any { it.contains("选区异常原文") })
        }
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun compositionInvalidClipboardAndInvalidStampPreventRecovery() = scenario {
        send()
        whenever(service.hasImagePasteComposition()).thenReturn(true)
        updateSelection(2)
        assertFalse(hint!!.canPaste)
        whenever(service.hasImagePasteComposition()).thenReturn(false)
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.SECURITY_ERROR)
        updateSelection(2)
        assertFalse(hint!!.canPaste)
        updateSelection(2)
        verify(manager, times(2)).verifySharedImage(uri, 123L)
        commit.onExternalClipboardChange()
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.MATCH)
        updateSelection(2)
        assertNull(hint)
        whenever(manager.sharedImageTimestamp).thenReturn(0L)
        send()
        updateSelection(2)
        assertFalse(hint!!.canPaste)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun closeAndTimeoutInvalidatePasteAndPreventRecovery() = scenario {
        for (cause in listOf(ImageTraceDetail.CLOSE_BUTTON, ImageTraceDetail.TIMEOUT)) {
            send()
            val shown = hint!!
            commit.onImageHintShown(shown)
            shown.onDismiss!!.invoke(cause.name)
            updateSelection(-1)
            updateSelection(3)
            shown.onPaste!!.invoke()
            assertNull(hint)
            if (BuildConfig.IMAGE_COMMIT_TRACE) {
                assertTrue(ImageCommitDiagnostics.recentTraces.any {
                    it.startsWith("id=${shown.requestId} stage=HINT_DISMISS ") && it.contains("detail=$cause")
                })
            }
        }
        verifyNoInteractions(sender)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun menuFalseNullAndExceptionShowRetryWithoutAnotherCommand() = menuFailures(automatic = false)

    @Test fun browserMenuFailureShowsRetryWithoutAnotherCommand() = menuFailures(automatic = true)

    private fun menuFailures(automatic: Boolean) = scenario {
        if (automatic) {
            whenever(ic.getSelectedText(0)).thenReturn("")
            editor.packageName = "com.microsoft.emmx"
            editor.contentMimeTypes = null
        }
        for (reason in listOf("MENU_RETURNED_FALSE", "STALE_REQUEST", "MENU_EXCEPTION")) {
            doAnswer {
                when (reason) {
                    "MENU_RETURNED_FALSE" -> false
                    "MENU_EXCEPTION" -> throw SecurityException("敏感异常")
                    else -> null
                }
            }.whenever(service).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
            send()
            val shown = hint!!
            if (!automatic) shown.onPaste!!.invoke()
            assertEquals("粘贴失败，请长按输入框重试", hint!!.message)
            assertFalse(hint!!.canPaste)
            if (BuildConfig.IMAGE_COMMIT_TRACE) {
                val trace = ImageCommitDiagnostics.recentTraces.filter { it.startsWith("id=${shown.requestId} ") }
                assertTrue(trace.any {
                    it.contains("stage=MENU_DISPATCH") && it.contains("reason=$reason") && it.contains("ok=false")
                })
                assertFalse(trace.any { it.contains("敏感异常") })
            }
        }
        verify(service, times(3)).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
        verify(ic, never()).sendKeyEvent(any())
        verifyNoInteractions(sender)
    }

    @Test fun realDispatchChecksAgainAfterResetAndReturnsHostBoolean() {
        whenever(service.currentInputConnection).thenReturn(ic)
        whenever(service.clipboardManager).thenReturn(manager)
        whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.MATCH)
        whenever(service.dispatchImagePaste(any(), any(), any(), any())).thenCallRealMethod()
        assertNull(service.dispatchImagePaste(ic, uri, 123L) { false })
        verify(service, never()).resetImagePasteContext()
        var checks = 0
        assertNull(service.dispatchImagePaste(ic, uri, 123L) { ++checks == 1 })
        assertEquals(2, checks)
        verifyNoInteractions(ic)
        whenever(ic.performContextMenuAction(android.R.id.paste)).thenReturn(false, true)
        assertEquals(false, service.dispatchImagePaste(ic, uri, 123L) { true })
        assertEquals(true, service.dispatchImagePaste(ic, uri, 123L) { true })
        whenever(service.isInternalEditorFocused()).thenReturn(true)
        assertNull(service.dispatchImagePaste(ic, uri, 123L) { true })
        verify(ic, times(2)).performContextMenuAction(android.R.id.paste)
        verify(service, times(3)).resetImagePasteContext()
    }

    @Test fun nonBrowsersOnlyOfferManualPasteAndDismissWithoutProbingShareTargets() = scenario {
        editor.contentMimeTypes = emptyArray()
        for (pkg in listOf("com.tencent.mobileqq", "host.qq")) {
            editor.packageName = pkg
            send()
            val shown = hint!!
            assertEquals("已复制图片，可点粘贴或长按输入框", shown.message)
            assertTrue(shown.canPaste)
            commit.onImageHintShown(shown)
            if (BuildConfig.IMAGE_COMMIT_TRACE) {
                val trace = ImageCommitDiagnostics.recentTraces.last()
                assertTrue(trace.contains("stage=HINT_SHOWN target=$pkg paste=true share=false"))
            }
            shown.onDismiss!!.invoke(ImageTraceDetail.CLOSE_BUTTON.name)
            assertNull(hint)
        }
        verifyNoInteractions(sender)
        verify(manager, times(2)).copySharedImageUri(image)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
        verify(ic, never()).commitContent(any(), any(), anyOrNull())
        verify(ic, never()).sendKeyEvent(any())
    }

    @Test fun longPressShareUsesIndependentCopyWithoutGrantClipboardOrCommit() = scenario {
        whenever(sender.shareImage(service, uri, image.mimeType, editor.packageName)).thenReturn(true, false)
        commit.shareClipboardImage(item)
        verifyNoInteractions(store, sender)
        testScheduler.advanceUntilIdle()
        assertNull(hint)
        verify(store).prepare(eq(file), eq(item.mimeType), isNull())
        verify(image.file!!, never()).delete()
        val gallery = item.copy(mediaUri = "content://media/external/images/media/42")
        val source = mock<Uri>()
        val secondFile = mock<File>()
        whenever(store.prepare(eq(source), anyOrNull(), isNull())).thenReturn(image.copy(file = secondFile))
        Mockito.mockStatic(Uri::class.java).use { uris ->
            uris.`when`<Uri> { Uri.parse(gallery.mediaUri) }.thenReturn(source)
            commit.shareClipboardImage(gallery)
            testScheduler.advanceUntilIdle()
        }
        verify(sender, times(2)).shareImage(service, uri, image.mimeType, editor.packageName)
        verify(secondFile).delete()
        assertEquals("图片分享失败，请重试", hint!!.message)
        verify(manager, never()).copySharedImageUri(any())
        verify(service, never()).grantUriPermission(any(), any(), any())
        verifyNoInteractions(ic)
    }

    @Test fun wechatAndChatGptKeepAcceptedUriAcrossModalWithoutWritingClipboard() = scenario {
        val pm = mock<PackageManager>()
        whenever(service.packageManager).thenReturn(pm)
        val app = ApplicationInfo().apply { uid = 12345 }
        whenever(service.checkUriPermission(uri, -1, app.uid, Intent.FLAG_GRANT_READ_URI_PERMISSION))
            .thenReturn(PackageManager.PERMISSION_GRANTED, PackageManager.PERMISSION_DENIED)
        for (pkg in listOf("com.tencent.mm", "com.openai.chatgpt")) {
            editor.packageName = pkg
            whenever(pm.getApplicationInfo(pkg, 0)).thenReturn(app)
            doAnswer { commit.finishImageSession(); true }.whenever(ic).commitContent(any(), any(), isNull())
            send()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.ACCEPTED, last.result)
            assertNull(hint)
            val grant = if (pkg == "com.tencent.mm") "GRANTED" else "DENIED"
            if (BuildConfig.IMAGE_COMMIT_TRACE) {
                assertTrue(ImageCommitDiagnostics.recentTraces.any {
                    it.contains("stage=GRANT target=$pkg detail=$grant") && !it.contains("12345")
                })
            }
        }
        verify(ic, times(2)).commitContent(any(), any(), isNull())
        verify(manager, never()).copySharedImageUri(any())
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
        verify(service, never()).revokeUriPermission(any(), any(), any())
        verify(image.file!!, never()).delete()
        verifyNoInteractions(sender)
    }

    @Test fun miuiPhraseNeverReceivesTheImageOrExplicitPermission() = scenario {
        editor.packageName = "com.miui.phrase"
        send()
        verify(service, never()).grantUriPermission(any(), any(), any())
        verify(manager, never()).copySharedImageUri(any())
        verifyNoInteractions(store, ic, sender)
    }

    @Test fun emojiSearchEvenIfClosedDuringPreparationInvalidatesTarget() = scenario {
        try {
            EmojiSearchInput.enterSearch()
            send()
            verifyNoInteractions(store)
            EmojiSearchInput.exitSearch()
            doAnswer {
                EmojiSearchInput.enterSearch()
                EmojiSearchInput.exitSearch()
                image
            }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
            send()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
            verifyNoInteractions(ic)
            verify(service, never()).grantUriPermission(any(), any(), any())
            verify(manager, never()).copySharedImageUri(any())
            verify(image.file!!).delete()
        } finally {
            EmojiSearchInput.reset()
        }
    }

    @Test fun onlyLatestTapCanPublishWhileSecondPreparationIsSuspended() = scenario {
        val resume = CompletableDeferred<Unit>()
        var calls = 0
        doSuspendableAnswer {
            if (++calls == 2) resume.await()
            image
        }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
        repeat(2) { commit.selectClipboardImage(item) }
        testScheduler.runCurrent()
        assertEquals(2, calls)
        verify(manager, never()).copySharedImageUri(image)
        assertNull(hint)
        resume.complete(Unit)
        testScheduler.advanceUntilIdle()
        assertTrue(hint!!.canPaste)
        verify(manager).copySharedImageUri(image)
        val stale = hint!!.onPaste!!
        commit.onNonImageInput()
        assertNull(hint)
        stale()
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun subsequentPinyinNeverGetsClearedByOldImage() = scenario {
        for (alreadyComposing in listOf(false, true)) {
            candidates.value = CandidateState(isComposing = alreadyComposing)
            doAnswer {
                if (alreadyComposing) commit.onNonImageInput()
                candidates.value = CandidateState(isComposing = true, inputText = "ni")
                image
            }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
            send()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
        }
        verifyNoInteractions(ic)
        verify(service, never()).finishImageComposition(any())
        verify(manager, never()).copySharedImageUri(any())
    }

    @Test fun samePackageNewConnectionInternalEditorAndChangedEditorTargetCannotReceiveImage() = scenario {
        val replacement = mock<InputConnection>()
        for (switch in listOf<() -> Unit>(
            { whenever(service.currentInputConnection).thenReturn(replacement) },
            { whenever(service.isCurrent(any())).thenReturn(false) },
            { whenever(service.isInternalEditorFocused()).thenReturn(true) },
            { editor.inputType = InputType.TYPE_NULL },
        )) {
            whenever(service.currentInputConnection).thenReturn(ic)
            whenever(service.isCurrent(any())).thenReturn(true)
            whenever(service.isInternalEditorFocused()).thenReturn(false)
            doAnswer { switch(); image }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
            send()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
        }
        verifyNoInteractions(ic, replacement)
        verify(service, never()).grantUriPermission(any(), any(), any())
        verify(manager, never()).copySharedImageUri(any())
        verify(image.file!!, times(4)).delete()
    }

    @Test fun blockingHostRunsOffMainAndAcceptanceSurvivesEditorSwitch() = scenario {
        val main = Thread.currentThread()
        commit = ImeTextCommit(service, Dispatchers.IO)
        for (accepted in listOf(true, false)) {
            val entered = CompletableDeferred<Thread>()
            val release = CountDownLatch(1)
            doAnswer {
                entered.complete(Thread.currentThread())
                check(release.await(5, TimeUnit.SECONDS))
                accepted
            }.whenever(ic).commitContent(any(), any(), isNull())
            commit.selectClipboardImage(item)
            try {
                assertTrue(entered.await() !== main)
                ui.value = InputUIState(inputSessionId = ui.value.inputSessionId + 1)
            } finally {
                release.countDown()
            }
            coroutineContext.job.children.toList().joinAll()
            if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(if (accepted) ImageCommitResult.ACCEPTED else ImageCommitResult.SESSION_CHANGED, last.result)
            assertNull(hint)
        }
        verify(service).revokeUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(manager, never()).copySharedImageUri(any())
        verify(manager).markConsumedById(item.id)
    }

    @Test fun finishKeepsGrantAndFileUntilBlockedHostRejects() = scenario {
        commit = ImeTextCommit(service, Dispatchers.IO)
        val entered = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        doAnswer {
            entered.complete(Unit)
            check(unblock.await(5, TimeUnit.SECONDS))
            false
        }.whenever(ic).commitContent(any(), any(), isNull())
        commit.selectClipboardImage(item)
        try {
            entered.await()
            commit.finishImageSession()
            verify(service, never()).revokeUriPermission(any(), any(), any())
            verify(image.file!!, never()).delete()
        } finally {
            unblock.countDown()
        }
        coroutineContext.job.children.toList().joinAll()
        verify(service).revokeUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(image.file!!).delete()
        verify(manager, never()).markConsumedById(any())
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
    }

    @Test fun finishCancelsRunningPreparationAndQueuedTap() = scenario {
        var cancelled = false
        doSuspendableAnswer {
            try { awaitCancellation() } finally { cancelled = true }
        }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
        repeat(2) { commit.selectClipboardImage(item) }
        testScheduler.runCurrent()
        commit.finishImageSession()
        testScheduler.advanceUntilIdle()
        assertTrue(cancelled)
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
        verify(service, never()).grantUriPermission(any(), any(), any())
        verify(manager, never()).copySharedImageUri(any())
        verify(store).prepare(eq(file), anyOrNull(), anyOrNull())
        verifyNoInteractions(ic)
        assertNull(hint)
    }

    @Test fun rejectedAndFailedCopyRevokeOnlyOnceForTheTargetAndDeleteFile() = scenario {
        whenever(manager.copySharedImageUri(image)).thenReturn(false)
        send()
        verify(service).grantUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(service).revokeUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(service, never()).revokeUriPermission(any(), any())
        verify(image.file!!).delete()
        verify(manager, never()).markConsumedById(any())
    }

    @Test fun finishDuringPreparationDiscardsLateFileWithoutGranting() = scenario {
        doAnswer { commit.finishImageSession(); image }.whenever(store).prepare(eq(file), anyOrNull(), anyOrNull())
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
        verifyNoInteractions(ic)
        verify(service, never()).grantUriPermission(any(), any(), any())
        verify(manager, never()).copySharedImageUri(any())
        verify(image.file!!).delete()
        assertNull(hint)
    }

    @Test fun finishAfterGrantBeforeCommitRollsBackWithoutSending() = scenario {
        Mockito.mockConstruction(InputContentInfo::class.java) { _, _ -> commit.finishImageSession() }.use {
            send()
        }
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
        verifyNoInteractions(ic)
        verify(service).grantUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(service).revokeUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(manager, never()).copySharedImageUri(any())
        verify(image.file!!).delete()
        assertNull(hint)
    }

    @Test fun finishWhileAcceptingKeepsGrantAndMarksConsumed() = scenario {
        doAnswer { commit.finishImageSession(); true }.whenever(ic).commitContent(any(), any(), isNull())
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) assertEquals(ImageCommitResult.ACCEPTED, last.result)
        verify(service).grantUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(service, never()).revokeUriPermission(any(), any(), any())
        verify(image.file!!, never()).delete()
        verify(manager, never()).copySharedImageUri(any())
        verify(manager).markConsumedById(item.id)
        assertNull(hint)
    }

    @Test fun finishBeforeHostExceptionRollsBackWithoutCopying() = scenario {
        doAnswer {
            commit.finishImageSession()
            verify(service, never()).revokeUriPermission(any(), any(), any())
            verify(image.file!!, never()).delete()
            throw SecurityException()
        }.whenever(ic).commitContent(any(), any(), isNull())
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            assertEquals(ImageCommitResult.SESSION_CHANGED, last.result)
            assertEquals(ImageCommitError.SECURITY, last.errorKind)
        }
        verify(service).revokeUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(image.file!!).delete()
        verify(manager, never()).copySharedImageUri(any())
        verify(manager, never()).markConsumedById(any())
        assertNull(hint)
    }

    @Test fun finishDuringSuccessfulClipboardCopyKeepsGrantWithoutHint() = scenario {
        editor.contentMimeTypes = null
        doAnswer { commit.finishImageSession(); true }.whenever(manager).copySharedImageUri(image)
        send()
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            assertEquals(ImageCommitResult.NO_DECLARED_MIME, last.result)
            assertTrue(last.clipboardFallback)
        }
        verifyNoInteractions(ic)
        verify(service, never()).revokeUriPermission(any(), any(), any())
        verify(image.file!!, never()).delete()
        verify(manager).markConsumedById(item.id)
        assertNull(hint)
    }

    @Test fun cancellationDoesNotCopyOrPublishFailure() = scenario {
        val previous = ImageCommitDiagnostics.entries.value
        doAnswer { throw CancellationException() }.whenever(ic).commitContent(any(), any(), isNull())
        send()
        assertEquals(previous, ImageCommitDiagnostics.entries.value)
        verify(service).revokeUriPermission("host.qq", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        verify(image.file!!).delete()
        verify(manager, never()).copySharedImageUri(any())
        assertNull(hint)
    }

    @Test fun browserDirectRequiresEmptySelectionAndNoComposition() = scenario {
        editor.packageName = "com.android.chrome"
        whenever(ic.getSelectedText(0)).thenReturn("")
        updateSelection(1, 4)
        send()
        assertFalse(hint!!.canPaste)
        updateSelection(2)
        candidates.value = CandidateState(isComposing = true)
        send()
        assertFalse(hint!!.canPaste)
        candidates.value = CandidateState()
        whenever(service.hasImagePasteComposition()).thenReturn(true)
        send()
        whenever(service.hasImagePasteComposition()).thenReturn(false)
        whenever(ic.getSelectedText(0)).thenReturn("selected")
        send()
        verify(ic, never()).finishComposingText()
        verify(ic, never()).commitContent(any(), any(), anyOrNull())
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun browserNullSelectionRequiresExplicitPasteEvenForDirectMime() = scenario {
        editor.packageName = "com.microsoft.emmx"
        for (mime in listOf(null, arrayOf("image/*"))) {
            editor.contentMimeTypes = mime
            send()
            assertTrue(hint!!.canPaste)
            verify(ic, never()).commitContent(any(), any(), anyOrNull())
        }
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
        hint!!.onPaste!!.invoke()
        verify(service).dispatchImagePaste(same(ic), eq(uri), eq(123L), any())
    }

    @Test fun browserCursorMovementOrSelectionQueryFailureNeedsConfirmation() = scenario {
        editor.packageName = "com.android.chrome"
        editor.contentMimeTypes = null
        whenever(ic.getSelectedText(0)).thenReturn("")
        commit.selectClipboardImage(item)
        updateSelection(5)
        testScheduler.advanceUntilIdle()
        assertTrue(hint!!.canPaste)
        doAnswer { throw SecurityException() }.whenever(ic).getSelectedText(0)
        send()
        assertTrue(hint!!.canPaste)
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
    }

    @Test fun browserCommitExceptionCannotAutomaticallyPasteAgain() = scenario {
        editor.packageName = "com.android.chrome"
        whenever(ic.getSelectedText(0)).thenReturn("")
        doAnswer { throw RemoteException() }.whenever(ic).commitContent(any(), any(), isNull())
        send()
        verify(ic).commitContent(any(), any(), isNull())
        verify(service, never()).dispatchImagePaste(any(), any(), any(), any())
        assertTrue(hint!!.canPaste)
    }

    @Test fun externalClipboardChangeDuringPrepareOrHiddenWindowPreventsWrite() = scenario {
        editor.contentMimeTypes = null
        commit.selectClipboardImage(item)
        commit.onExternalClipboardChange()
        testScheduler.advanceUntilIdle()
        whenever(service.isInputViewShown).thenReturn(false)
        send()
        verify(manager, never()).copySharedImageUri(any())
        assertNull(hint)
    }

    @Test fun clipboardReplacementDuringResetStopsRealDispatch() = scenario {
        editor.packageName = "com.android.chrome"
        editor.contentMimeTypes = null
        whenever(ic.getSelectedText(0)).thenReturn("")
        doAnswer {
            whenever(manager.verifySharedImage(uri, 123L)).thenReturn(SharedImageCheck.TIMESTAMP_CHANGED)
            Unit
        }.whenever(service).resetImagePasteContext()
        Mockito.doCallRealMethod().whenever(service).dispatchImagePaste(any(), any(), any(), any())
        send()
        inOrder(service, manager) {
            verify(manager).verifySharedImage(uri, 123L)
            verify(service).resetImagePasteContext()
            verify(manager).verifySharedImage(uri, 123L)
        }
        verify(ic, never()).performContextMenuAction(any())
    }

    @Test fun disabledTracingSkipsPermissionProbeAndHistory() = scenario {
        if (BuildConfig.IMAGE_COMMIT_TRACE) return@scenario
        val previous = ImageCommitDiagnostics.entries.value
        whenever(ic.commitContent(any(), any(), isNull())).thenReturn(true)
        send()
        verify(service, never()).checkUriPermission(any(), any(), any(), any())
        verify(service, never()).currentInputBinding
        assertEquals(previous, ImageCommitDiagnostics.entries.value)
        assertTrue(ImageCommitDiagnostics.recentTraces.isEmpty())
    }
}
