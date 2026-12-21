package com.kingzcheung.xime.service

import android.content.ClipDescription
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.R
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.ClipboardRow
import com.kingzcheung.xime.clipboard.ImageCommitDiagnostics
import com.kingzcheung.xime.clipboard.ImageCommitError
import com.kingzcheung.xime.clipboard.ImageCommitResult
import com.kingzcheung.xime.clipboard.ImageRequest
import com.kingzcheung.xime.clipboard.ImageShareSender
import com.kingzcheung.xime.clipboard.ImageStage
import com.kingzcheung.xime.clipboard.ImageTraceDetail
import com.kingzcheung.xime.clipboard.ImageUriKind
import com.kingzcheung.xime.clipboard.ImeImageShareStore
import com.kingzcheung.xime.clipboard.MediaBridge
import com.kingzcheung.xime.clipboard.PasteBlockReason
import com.kingzcheung.xime.clipboard.PreparedImage
import com.kingzcheung.xime.clipboard.RecentMediaCollector
import com.kingzcheung.xime.clipboard.SharedImageCheck
import com.kingzcheung.xime.clipboard.imageCommitError
import com.kingzcheung.xime.clipboard.supportsMimeType
import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.ui.emoji.EmojiSearchInput
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class ClipboardHint(
    val message: String,
    val onPaste: (() -> Unit)? = null,
    val requestId: Long = 0L,
    val onDismiss: ((String) -> Unit)? = null,
) {
    val canPaste get() = onPaste != null
}

private fun elapsedMs(start: Long) = (System.nanoTime() - start) / 1_000_000L

private val autoImagePasteBrowsers = setOf(
    "com.microsoft.emmx", "com.microsoft.emmx.beta", "com.microsoft.emmx.dev", "com.microsoft.emmx.canary",
    "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
    "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix",
    "com.brave.browser", "com.opera.browser", "com.opera.mini.native", "com.vivaldi.browser",
    "com.kiwibrowser.browser", "com.sec.android.app.sbrowser", "com.ucmobile", "com.quark.browser",
    "com.tencent.mtt", "com.android.browser", "mark.via", "com.duckduckgo.mobile.android", "com.ecosia.android",
)

internal fun isAutoImagePasteBrowser(packageName: String?): Boolean =
    packageName != null && packageName.lowercase() in autoImagePasteBrowsers

private val otpHint = Regex(
    "验证码|校验码|动态码|(?:^|[^a-z])otp|one[ _-]?time[ _-]?(code|password)|verification[ _-]?code",
    RegexOption.IGNORE_CASE,
)

/**
 * 文本上屏与剪贴板提交。
 *
 * 承载 commitImage（图片上屏）、剪贴板候选提交（selectClipboardItem/commitClipboardText/
 * deleteClipboardChars）与语音撤销/搜索动作（performUndo/performSearch）。
 * 共享状态通过 service 引用访问。
 */
internal class ImeTextCommit(
    private val service: XimeInputMethodService,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val shareSender: ImageShareSender = ImageShareSender,
) {
    internal fun commitEmojiSearchText(text: String): Boolean {
        val input = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        val generation = service.keyRouter.searchCommitGeneration
        if (generation != null) {
            input.commitText(text, generation)
            return true
        }
        if (!service.uiState.value.showEmojiPanel || !input.searchMode) return false
        input.commitText(text, input.generation)
        return true
    }

    internal fun performUndo() {
        val currentTextBeforeCursor = service.currentInputConnection?.getTextBeforeCursor(1000, 0)?.toString() ?: ""
        val currentLength = currentTextBeforeCursor.length
        
        val charsToDelete = currentLength - service.voiceRecognitionHandler.textLengthBeforeVoiceInput
        
        if (charsToDelete > 0) {
            for (i in 0 until charsToDelete) {
                service.currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                service.currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            }
        }
        
        service.voiceRecognitionHandler.textBeforeVoiceInput = ""
        service.voiceRecognitionHandler.textLengthBeforeVoiceInput = 0
    }
    
    internal fun performSearch() {
        service.currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        service.currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }

    internal fun commitImage(imagePath: String, mimeType: String = "image/jpeg") {
        val store = service.clipboardManager.imageShareStore
        sendImage { declared -> store.prepare(File(imagePath), mimeType, declared) }
    }

    /** 胶囊支持连续点选，不能通过 markConsumed / markUsed 刷新时间或触发重排。 */
    internal fun selectClipboardCard(item: ClipboardItem): String? {
        service.clipboardRowUse = ClipboardRow.dismissal(RecentMediaCollector.items.value, System.currentTimeMillis())
        if (item.isImage) {
            sendClipboardImage(item, fromRow = true)
            return null
        }
        service.commitPastedText(item.text)
        if (!item.isExtractedLink) service.clipboardManager.copyToSystemClipboard(item.text, fromPaste = true)
        return null
    }

    internal fun selectClipboardItem(text: String, sourceId: Long? = null, extractedLink: Boolean = false) {
        if (service.candidateState.value.isComposing) {
            service.keyRouter.postRimeJob {
                service.rimeEngine.clearComposition()
                withContext(Dispatchers.Main) {
                    service.updateUI()
                }
            }
        }
        service.closeClipboardRow()
        // 最近用过的条目排在前面，但不再触发自动展开。
        if (sourceId != null) service.clipboardManager.markConsumedById(sourceId)
        else service.clipboardManager.markConsumed(text)
        // 粘贴不计打字统计（不投 text_committed），联想照常
        service.commitPastedText(text)
        if (!extractedLink) service.clipboardManager.copyToSystemClipboard(text, fromPaste = true)
    }

    internal fun selectClipboardImage(item: ClipboardItem) {
        service.closeClipboardRow()
        sendClipboardImage(item, fromRow = false)
    }

    internal fun shareClipboardImage(item: ClipboardItem) {
        sendClipboardImage(item, fromRow = false, shareOnly = true)
    }

    private fun sendClipboardImage(item: ClipboardItem, fromRow: Boolean, shareOnly: Boolean = false) {
        val manager = service.clipboardManager
        sendImage(shareOnly = shareOnly, onDelivered = {
            if (!fromRow && !shareOnly) {
                if (item.mediaUri != null) RecentMediaCollector.markUsed(item)
                else manager.markConsumedById(item.id)
            }
        }) { declared ->
            if (item.mediaUri != null) {
                manager.imageShareStore.prepare(Uri.parse(item.mediaUri), item.mimeType, declared)
            } else {
                val file = manager.imageFileOf(item) ?: throw ImeImageShareStore.SourceUnavailable()
                manager.imageShareStore.prepare(file, item.mimeType, declared)
            }
        }
    }

    private class ImageSession(
        val id: Long,
        val target: String?,
        val declared: Array<String>?,
        val generation: Long,
        val connection: InputConnection,
        val editorTarget: EditorTarget,
        val request: ImageRequest,
        val editGeneration: Long,
        val searchGeneration: Int,
        val composingAtClick: Boolean,
        val inputAtClick: String,
        val preeditAtClick: String,
        val browser: Boolean,
        val autoPasteAtClick: Boolean,
        val selStart: Int,
        val selEnd: Int,
        val externalClipboardGenAtClick: Long,
    )

    private var imageQueue = Mutex()
    private val imageJobs = mutableSetOf<Job>()
    private var generation = 0L
    private var externalClipboardGeneration = 0L
    private var latestRequest: ImageRequest? = null
    private var lastImageTime = 0L
    private val editGeneration = AtomicLong()

    private class CopiedImage(
        val session: ImageSession,
        val image: PreparedImage,
        val stamp: Long,
        val supported: Boolean,
    ) {
        var waitingForCursor = false
        var confirmedEmptySelection = false
    }

    private var copied: CopiedImage? = null
    private var rangeSelected = false

    private fun dismissHint(detail: ImageTraceDetail) {
        copied = null
        val hint = service.clipboardHint ?: return
        if (BuildConfig.IMAGE_COMMIT_TRACE) latestRequest?.takeIf { it.id == hint.requestId }?.let {
            ImageCommitDiagnostics.trace(it, ImageStage.HINT_DISMISS, detail)
        }
        service.clipboardHint = null
    }

    internal fun onExternalClipboardChange() {
        externalClipboardGeneration++
        if (copied != null) dismissHint(ImageTraceDetail.CLIP_CHANGED)
    }

    internal fun onNonImageInput() {
        editGeneration.incrementAndGet()
        dismissHint(ImageTraceDetail.EDIT)
        latestRequest = null
    }

    private fun recentRequest() = latestRequest?.takeIf {
        imageJobs.isNotEmpty() || service.clipboardHint != null || elapsedMs(lastImageTime) < 5_000
    }

    internal fun onImageWindowHidden() {
        if (BuildConfig.IMAGE_COMMIT_TRACE) recentRequest()?.let { ImageCommitDiagnostics.trace(it, ImageStage.SESSION_END, ImageTraceDetail.WINDOW_HIDDEN) }
        dismissHint(ImageTraceDetail.WINDOW_HIDDEN)
        latestRequest = null
    }

    internal fun finishImageSession(detail: ImageTraceDetail = ImageTraceDetail.DESTROY) {
        if (BuildConfig.IMAGE_COMMIT_TRACE) recentRequest()?.let { ImageCommitDiagnostics.trace(it, ImageStage.SESSION_END, detail) }
        generation++
        editGeneration.incrementAndGet()
        dismissHint(detail)
        latestRequest = null
        imageJobs.toList().forEach { it.cancel() }
        imageQueue = Mutex()
    }

    private fun sensitive(info: EditorInfo): Boolean =
        EditorInfoClassifier.isSecretEditor(info) || EditorInfoClassifier.isNumberEditor(info) ||
            otpHint.containsMatchIn(info.hintText ?: "") || otpHint.containsMatchIn(info.fieldName.orEmpty())

    private fun sessionBlock(session: ImageSession): PasteBlockReason {
        val info = service.currentInputEditorInfo
        return when {
            info == null || session.generation != generation || session.id != service.uiState.value.inputSessionId ->
                PasteBlockReason.SESSION_CHANGED
            session.editGeneration != editGeneration.get() -> PasteBlockReason.EDIT_CHANGED
            session.target != info.packageName -> PasteBlockReason.TARGET_CHANGED
            service.currentInputConnection !== session.connection -> PasteBlockReason.CONNECTION_CHANGED
            !service.isCurrent(session.editorTarget) -> PasteBlockReason.SESSION_CHANGED
            service.isInternalEditorFocused() -> PasteBlockReason.INTERNAL_EDITOR
            EmojiSearchInput.searchMode || session.searchGeneration != EmojiSearchInput.generation -> PasteBlockReason.EMOJI_SEARCH
            sensitive(info) -> PasteBlockReason.SECRET_EDITOR
            else -> PasteBlockReason.NONE
        }
    }

    private fun connection(session: ImageSession): InputConnection? {
        var reason = sessionBlock(session)
        if (reason == PasteBlockReason.NONE) {
            val state = service.candidateState.value
            if (state.isComposing && (!session.composingAtClick || state.inputText != session.inputAtClick ||
                    state.preeditText != session.preeditAtClick)
            ) reason = PasteBlockReason.COMPOSING
        }
        if (reason != PasteBlockReason.NONE) {
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(session.request, ImageStage.SESSION_CHECK, reason = reason, ok = false)
            return null
        }
        return session.connection
    }

    private fun sendImage(
        shareOnly: Boolean = false,
        onDelivered: () -> Unit = {},
        prepare: suspend (Array<String>?) -> PreparedImage,
    ) {
        service.resetCorrectionFeedback()
        dismissHint(ImageTraceDetail.REPLACED)
        val editor = service.currentInputEditorInfo
        val target = editor?.packageName
        val declared = editor?.contentMimeTypes?.clone()
        val request = if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.newRequest(target) else ImageRequest(null)
        latestRequest = request
        if (BuildConfig.IMAGE_COMMIT_TRACE) lastImageTime = System.nanoTime()
        rangeSelected = service.editorSelectionStart >= 0 && service.editorSelectionEnd >= 0 &&
            service.editorSelectionStart != service.editorSelectionEnd
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SELECT, declared = declared, share = shareOnly)
        val ic = service.currentInputConnection
        val reason = when {
            editor == null -> PasteBlockReason.SESSION_CHANGED
            target == "com.miui.phrase" -> PasteBlockReason.TARGET_CHANGED
            sensitive(editor) -> PasteBlockReason.SECRET_EDITOR
            service.isInternalEditorFocused() -> PasteBlockReason.INTERNAL_EDITOR
            EmojiSearchInput.searchMode -> PasteBlockReason.EMOJI_SEARCH
            ic == null -> PasteBlockReason.CONNECTION_CHANGED
            else -> PasteBlockReason.NONE
        }
        if (reason != PasteBlockReason.NONE || ic == null) {
            val result = if (reason == PasteBlockReason.CONNECTION_CHANGED) ImageCommitResult.NO_CONNECTION
                else ImageCommitResult.NO_EDITOR
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SESSION_CHECK, result = result, reason = reason, ok = false)
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.record(target, declared, result)
            return
        }
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SESSION_CHECK, ok = true)
        val state = service.candidateState.value
        val browser = isAutoImagePasteBrowser(target)
        val session = ImageSession(
            service.uiState.value.inputSessionId, target, declared, generation, ic, service.captureEditor(),
            request, editGeneration.get(), EmojiSearchInput.generation, state.isComposing, state.inputText, state.preeditText,
            browser = browser,
            autoPasteAtClick = !shareOnly && browser && selectionBlock() == PasteBlockReason.NONE,
            selStart = service.editorSelectionStart,
            selEnd = service.editorSelectionEnd,
            externalClipboardGenAtClick = externalClipboardGeneration,
        )
        service.predictionManager.resetContext()
        val queue = imageQueue
        val job = service.serviceScope.launch(start = CoroutineStart.LAZY) {
            queue.withLock {
                val delivery = ImageDelivery(session)
                try {
                    if (delivery.send(shareOnly, prepare)) onDelivered()
                } catch (e: CancellationException) {
                    if (session.generation != generation) delivery.sessionChanged()
                    throw e
                } finally {
                    delivery.release()
                }
            }
        }
        imageJobs.add(job)
        job.invokeOnCompletion { imageJobs.remove(job) }
        job.start()
    }

    private inner class ImageDelivery(private val session: ImageSession) {
        private val request = session.request
        private val target = session.target
        private val declared = session.declared
        private var prepared: PreparedImage? = null
        private var bridge: Uri? = null
        private var granted = false
        private var delivered = false
        private var error: ImageCommitError? = null

        fun sessionChanged(): Boolean {
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SESSION_CHECK, result = ImageCommitResult.SESSION_CHANGED, ok = false)
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.record(target, declared, ImageCommitResult.SESSION_CHANGED, prepared, error)
            return false
        }

        suspend fun send(shareOnly: Boolean, prepare: suspend (Array<String>?) -> PreparedImage): Boolean {
            if (connection(session) == null) return sessionChanged()
            val started = if (BuildConfig.IMAGE_COMMIT_TRACE) System.nanoTime() else 0L
            val image = try {
                // 在 IO 内登记资源，切回主线程时即使收到取消也能清理。
                withContext(io) { prepared = prepare(if (shareOnly) null else declared) }
                val local = checkNotNull(prepared)
                if (connection(session) == null) return sessionChanged()
                if (local.uri != null) local else {
                    if (shareOnly) throw ImeImageShareStore.SourceUnavailable()
                    val manager = service.clipboardManager
                    val main = currentCoroutineContext().minusKey(Job)
                    withContext(io) {
                        bridge = MediaBridge.insert(
                            service, checkNotNull(local.file), local.mimeType,
                            checkActive = { ensureActive() }, protected = manager::isProtectedBridge,
                            canPublish = { withContext(main) { connection(session) != null } },
                        )
                    }
                    local.copy(uri = checkNotNull(bridge), file = null, uriKind = ImageUriKind.MEDIA_BRIDGE)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (connection(session) == null) return sessionChanged()
                val missing = e is ImeImageShareStore.SourceUnavailable
                val result = if (missing) ImageCommitResult.SOURCE_UNAVAILABLE else ImageCommitResult.PREPARE_FAILED
                val failure = if (BuildConfig.IMAGE_COMMIT_TRACE) (e.cause ?: e).imageCommitError() else null
                if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(
                    request, ImageStage.PREPARE, result = result, ok = false, error = failure, elapsedMs = elapsedMs(started),
                )
                if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.record(target, declared, result, errorKind = failure)
                val message = when {
                    missing -> R.string.image_paste_unavailable
                    shareOnly -> R.string.image_paste_share_failed
                    else -> R.string.image_paste_failed
                }
                showHint(session, message)
                return false
            }

            val uri = checkNotNull(image.uri)
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trackShare(uri, request)
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(
                request, ImageStage.PREPARE, mime = image.mimeType, kind = image.uriKind, ok = true,
                elapsedMs = elapsedMs(started),
            )
            val ic = connection(session) ?: return sessionChanged()
            if (shareOnly) {
                delivered = sharePreparedImage(session, image)
                return delivered
            }
            val supported = supportsMimeType(declared, image.mimeType)
            if (supported && !session.browser && session.composingAtClick && service.candidateState.value.isComposing) {
                try {
                    ic.finishComposingText()
                    if (connection(session) == null) return sessionChanged()
                    service.finishImageComposition { session.editGeneration == editGeneration.get() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (BuildConfig.IMAGE_COMMIT_TRACE) error = e.imageCommitError()
                    return sessionChanged()
                }
            }
            if (image.uriKind == ImageUriKind.FILE_PROVIDER && !target.isNullOrBlank() && target != service.packageName) {
                try {
                    service.grantUriPermission(target, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    granted = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (BuildConfig.IMAGE_COMMIT_TRACE) error = e.imageCommitError()
                }
                if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(
                    request, ImageStage.GRANT, grantStatus(target, uri), ok = granted, error = error,
                )
            } else {
                if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.GRANT, ImageTraceDetail.UNKNOWN, ok = false)
            }
            if (connection(session) == null) return sessionChanged()
            val commitStart = if (BuildConfig.IMAGE_COMMIT_TRACE) System.nanoTime() else 0L
            val result = when {
                declared.isNullOrEmpty() -> ImageCommitResult.NO_DECLARED_MIME
                !supported -> ImageCommitResult.MIME_MISMATCH
                session.browser && !canCommitToBrowser(session) -> ImageCommitResult.SELECTION_UNCONFIRMED
                else -> try {
                    val description = ClipDescription(tr(R.string.s_tupian_2), arrayOf(image.mimeType))
                    val content = InputContentInfo(uri, description, null)
                    if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.COMMIT, mime = image.mimeType)
                    val request = currentCoroutineContext()
                    // 交出 URI 前检查取消，交出后即使失焦也要等宿主返回。
                    val accepted = withContext(NonCancellable) {
                        withContext(io) {
                            request.ensureActive()
                            ic.commitContent(content, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
                        }
                    }
                    if (accepted) ImageCommitResult.ACCEPTED else ImageCommitResult.COMMIT_REJECTED
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (BuildConfig.IMAGE_COMMIT_TRACE) error = e.imageCommitError()
                    ImageCommitResult.COMMIT_EXCEPTION
                }
            }

            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(
                request, ImageStage.COMMIT, result = result, ok = result == ImageCommitResult.ACCEPTED,
                error = error, elapsedMs = elapsedMs(commitStart),
            )
            if (result == ImageCommitResult.ACCEPTED) {
                delivered = true
                if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.record(target, declared, result, image, error)
                return true
            }
            if (!canWriteClipboard(session)) return sessionChanged()
            delivered = try {
                service.clipboardManager.copySharedImageUri(image)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (BuildConfig.IMAGE_COMMIT_TRACE) error = e.imageCommitError()
                false
            }
            if (canWriteClipboard(session)) {
                if (delivered) onImageCopied(session, image, service.clipboardManager.sharedImageTimestamp, result)
                else showHint(session, R.string.image_paste_failed)
            }
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.record(target, declared, result, image, error, delivered)
            return delivered
        }

        @Suppress("DEPRECATION")
        private fun grantStatus(target: String, uri: Uri): ImageTraceDetail = if (!BuildConfig.IMAGE_COMMIT_TRACE) {
            ImageTraceDetail.UNKNOWN
        } else try {
            val uid = service.currentInputBinding?.uid?.takeIf { it > 0 }
                ?: service.packageManager.getApplicationInfo(target, 0).uid
            when (service.checkUriPermission(uri, -1, uid, Intent.FLAG_GRANT_READ_URI_PERMISSION)) {
                PackageManager.PERMISSION_GRANTED -> ImageTraceDetail.GRANTED
                PackageManager.PERMISSION_DENIED -> ImageTraceDetail.DENIED
                else -> ImageTraceDetail.UNKNOWN
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ImageTraceDetail.UNKNOWN
        }

        suspend fun release() {
            if (delivered && bridge == null) return
            val file = prepared?.file
            if (granted && !delivered) {
                try {
                    service.revokeUriPermission(
                        checkNotNull(target), checkNotNull(prepared?.uri), Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    )
                } catch (_: Exception) {
                    // 即使系统拒绝撤权也要清除文件。
                }
            }
            withContext(NonCancellable + io) {
                if (!delivered) bridge?.let { MediaBridge.discard(service, it) }
                file?.delete()
            }
        }
    }

    private fun canWriteClipboard(session: ImageSession): Boolean =
        session.request === latestRequest && service.isInputViewShown && !service.uiState.value.isCompact &&
            connection(session) != null && externalClipboardGeneration == session.externalClipboardGenAtClick

    private fun sameCursor(session: ImageSession): Boolean =
        session.selStart == service.editorSelectionStart && session.selEnd == service.editorSelectionEnd

    private fun canCommitToBrowser(session: ImageSession): Boolean =
        session.autoPasteAtClick && sameCursor(session) && selectionBlock() == PasteBlockReason.NONE &&
            querySelection(session) == ImageTraceDetail.EMPTY_TEXT && session.request === latestRequest &&
            connection(session) != null && sameCursor(session) && selectionBlock() == PasteBlockReason.NONE

    private fun selectionBlock(): PasteBlockReason {
        val start = service.editorSelectionStart
        val end = service.editorSelectionEnd
        if (start >= 0 && end >= 0 && start != end) rangeSelected = true
        return when {
            rangeSelected -> PasteBlockReason.RANGE_SELECTED
            start < 0 || end < 0 -> PasteBlockReason.UNKNOWN_SELECTION
            service.candidateState.value.isComposing || service.hasImagePasteComposition() -> PasteBlockReason.COMPOSING
            else -> PasteBlockReason.NONE
        }
    }

    private fun pasteBlock(copy: CopiedImage): PasteBlockReason {
        if (copy.session.request !== latestRequest) return PasteBlockReason.STALE_REQUEST
        val session = sessionBlock(copy.session)
        if (session != PasteBlockReason.NONE) return session
        if (copy.stamp <= 0) return PasteBlockReason.INVALID_TIMESTAMP
        return selectionBlock()
    }

    private fun querySelection(session: ImageSession): ImageTraceDetail? {
        val started = if (BuildConfig.IMAGE_COMMIT_TRACE) System.nanoTime() else 0L
        var error: ImageCommitError? = null
        val detail = try {
            val selected = session.connection.getSelectedText(0)
            when {
                selected == null -> ImageTraceDetail.NULL_TEXT
                selected.isEmpty() -> ImageTraceDetail.EMPTY_TEXT
                else -> ImageTraceDetail.NON_EMPTY_TEXT
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.IMAGE_COMMIT_TRACE) error = e.imageCommitError()
            null
        }
        if (detail == ImageTraceDetail.NON_EMPTY_TEXT) rangeSelected = true
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            val reason = when (detail) {
                null -> PasteBlockReason.SELECTION_QUERY_ERROR
                ImageTraceDetail.NON_EMPTY_TEXT -> PasteBlockReason.SELECTED_TEXT
                else -> PasteBlockReason.NONE
            }
            ImageCommitDiagnostics.trace(
                session.request, ImageStage.SELECTION_QUERY, detail, reason = reason, error = error, elapsedMs = elapsedMs(started),
            )
        }
        return detail
    }

    private fun canPaste(copy: CopiedImage, offering: Boolean = false): Boolean {
        val session = copy.session
        val request = session.request
        var reason = pasteBlock(copy)
        if (reason == PasteBlockReason.NONE) {
            val detail = querySelection(session)
            copy.confirmedEmptySelection = detail == ImageTraceDetail.EMPTY_TEXT
            if (detail == null && !(offering && session.browser)) reason = PasteBlockReason.SELECTION_QUERY_ERROR
            if (detail == ImageTraceDetail.NON_EMPTY_TEXT) reason = PasteBlockReason.SELECTED_TEXT
            if (reason == PasteBlockReason.NONE) reason = pasteBlock(copy)
        }
        if (reason == PasteBlockReason.NONE) {
            val check = service.clipboardManager.verifySharedImage(checkNotNull(copy.image.uri), copy.stamp)
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.CLIP_VERIFY, check = check)
            reason = if (check == SharedImageCheck.MATCH) pasteBlock(copy) else PasteBlockReason.CLIP_CHANGED
        }
        copy.waitingForCursor = reason == PasteBlockReason.UNKNOWN_SELECTION || reason == PasteBlockReason.COMPOSING
        val ok = reason == PasteBlockReason.NONE
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.PASTE_GATE, reason = reason, ok = ok)
        return ok
    }

    internal fun onImageSelectionChanged() {
        val request = latestRequest ?: return
        if (!BuildConfig.IMAGE_COMMIT_TRACE && imageJobs.isEmpty() && copied == null) return
        if (service.editorSelectionStart != service.editorSelectionEnd) rangeSelected = true
        val reason = selectionBlock()
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SELECTION, reason = reason)
        val copy = copied ?: return
        val hint = service.clipboardHint ?: return
        if (hint.requestId != request.id || copy.session.request !== request) return
        if (sessionBlock(copy.session) != PasteBlockReason.NONE) {
            dismissHint(ImageTraceDetail.EDIT)
            return
        }
        if (reason != PasteBlockReason.NONE) {
            copy.waitingForCursor = reason == PasteBlockReason.UNKNOWN_SELECTION || reason == PasteBlockReason.COMPOSING
            if (hint.canPaste) showCopiedHint(copy, false)
        } else if (copy.waitingForCursor && copy.stamp > 0) {
            copy.waitingForCursor = false
            if (canPaste(copy, offering = true) && service.clipboardHint === hint) showCopiedHint(copy, true)
        }
    }

    private fun onImageCopied(session: ImageSession, image: PreparedImage, stamp: Long, result: ImageCommitResult) {
        val noAttempt = result == ImageCommitResult.NO_DECLARED_MIME || result == ImageCommitResult.MIME_MISMATCH
        val copy = CopiedImage(session, image, stamp, supported = !noAttempt)
        copied = copy
        val allowed = canPaste(copy, offering = true)
        if (copied !== copy) return
        // 直发可能只是超时，只有从未提交过的图片才允许自动粘贴。
        if (noAttempt && session.autoPasteAtClick && allowed && copy.confirmedEmptySelection && sameCursor(session)) {
            dispatchPaste(copy, automatic = true)
        } else {
            showCopiedHint(copy, allowed)
        }
    }

    private fun showCopiedHint(copy: CopiedImage, canPaste: Boolean) {
        val message = if (canPaste && !copy.supported) R.string.image_paste_copied else R.string.image_paste_rejected
        showHint(copy.session, message, copy, canPaste)
    }

    private fun showHint(session: ImageSession, message: Int, copy: CopiedImage? = null, canPaste: Boolean = false) {
        val request = session.request
        if (request !== latestRequest || sessionBlock(session) != PasteBlockReason.NONE) {
            if (copy != null && copied === copy) dismissHint(ImageTraceDetail.EDIT)
            return
        }
        copied = copy
        lateinit var hint: ClipboardHint
        hint = ClipboardHint(
            message = tr(message), requestId = request.id,
            onPaste = if (canPaste && copy != null) ({
                if (service.clipboardHint === hint) {
                    if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.HINT_BUTTON, ImageTraceDetail.PASTE)
                    pasteImage(copy)
                }
            }) else null,
            onDismiss = { cause ->
                if (service.clipboardHint === hint) {
                    val detail = if (cause == ImageTraceDetail.TIMEOUT.name) ImageTraceDetail.TIMEOUT
                        else ImageTraceDetail.CLOSE_BUTTON
                    dismissHint(detail)
                }
            },
        )
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.HINT_CREATE, paste = canPaste, share = false)
        service.clipboardHint = hint
    }

    internal fun onImageHintShown(hint: ClipboardHint) {
        if (BuildConfig.IMAGE_COMMIT_TRACE) latestRequest?.takeIf { it.id == hint.requestId }?.let {
            ImageCommitDiagnostics.trace(it, ImageStage.HINT_SHOWN, paste = hint.canPaste, share = false)
        }
    }

    private fun sharePreparedImage(session: ImageSession, image: PreparedImage): Boolean {
        val request = session.request
        if (request !== latestRequest || connection(session) == null) {
            if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SHARE_START, ok = false, reason = PasteBlockReason.STALE_REQUEST)
            return false
        }
        val ok = try {
            shareSender.shareImage(service, checkNotNull(image.uri), image.mimeType, session.target)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.trace(request, ImageStage.SHARE_START, ok = ok, mime = image.mimeType)
        if (!ok) showHint(session, R.string.image_paste_share_failed)
        return ok
    }

    private fun pasteImage(copy: CopiedImage) {
        if (!canPaste(copy) || copied !== copy) {
            if (copied === copy) dismissHint(ImageTraceDetail.PASTE)
            showHint(copy.session, R.string.image_paste_retry)
            return
        }
        dispatchPaste(copy)
    }

    private fun dispatchPaste(copy: CopiedImage, automatic: Boolean = false) {
        val session = copy.session
        val request = session.request
        val started = if (BuildConfig.IMAGE_COMMIT_TRACE) System.nanoTime() else 0L
        var error: ImageCommitError? = null
        val dispatched = try {
            service.dispatchImagePaste(session.connection, checkNotNull(copy.image.uri), copy.stamp) {
                copied === copy && pasteBlock(copy) == PasteBlockReason.NONE && (!automatic || sameCursor(session))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (BuildConfig.IMAGE_COMMIT_TRACE) error = e.imageCommitError()
            false
        }
        if (BuildConfig.IMAGE_COMMIT_TRACE) {
            val reason = when {
                error != null -> PasteBlockReason.MENU_EXCEPTION
                dispatched == false -> PasteBlockReason.MENU_RETURNED_FALSE
                dispatched == null -> pasteBlock(copy).takeUnless { it == PasteBlockReason.NONE }
                    ?: PasteBlockReason.STALE_REQUEST
                else -> PasteBlockReason.NONE
            }
            ImageCommitDiagnostics.trace(
                request, ImageStage.MENU_DISPATCH, ok = dispatched == true, reason = reason,
                error = error, elapsedMs = elapsedMs(started),
            )
        }
        if (copied === copy && dispatched == null && automatic && !sameCursor(session)) {
            showCopiedHint(copy, canPaste(copy, offering = true))
        } else if (copied === copy) {
            dismissHint(ImageTraceDetail.PASTE)
            if (dispatched != true) showHint(session, R.string.image_paste_retry)
        }
    }

    internal fun commitClipboardText(text: String) {
        service.commitPastedText(text)
    }

    internal fun deleteClipboardChars(count: Int) {
        service.resetCorrectionFeedback()
        onNonImageInput()
        service.predictionManager.resetContext()
        service.noteSelfWriteCaretDelta(-count)
        val target = service.captureEditor()
        if (service.isCurrent(target) && target.connection?.deleteSurroundingText(count, 0) == true) {
            service.typingAnalytics.delete(target, false, "swipe_delete", count)
        }
    }
}
