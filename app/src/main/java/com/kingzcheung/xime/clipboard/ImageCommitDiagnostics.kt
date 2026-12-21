package com.kingzcheung.xime.clipboard

import android.net.Uri
import android.os.RemoteException
import android.util.Log
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.R
import com.kingzcheung.xime.i18n.tr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class ImageStage {
    SELECT, SESSION_CHECK, PREPARE, GRANT, COMMIT, CLIP_WRITE, CLIP_CHANGED, HINT_CREATE, HINT_SHOWN,
    HINT_DISMISS, HINT_BUTTON, PASTE_GATE, SELECTION, SELECTION_QUERY, CLIP_VERIFY, MENU_DISPATCH,
    PROVIDER_TYPE, PROVIDER_TYPE_ANON, PROVIDER_QUERY, PROVIDER_OPEN, DRAG_START, SHARE_START, SESSION_END,
}

internal enum class PasteBlockReason {
    NONE, STALE_REQUEST, SESSION_CHANGED, CONNECTION_CHANGED, TARGET_CHANGED, EDIT_CHANGED, SECRET_EDITOR,
    INTERNAL_EDITOR, EMOJI_SEARCH, UNKNOWN_SELECTION, RANGE_SELECTED, COMPOSING, SELECTED_TEXT,
    SELECTION_QUERY_ERROR, INVALID_TIMESTAMP, CLIP_CHANGED, MENU_RETURNED_FALSE, MENU_EXCEPTION,
}

internal enum class SharedImageCheck {
    MATCH, LOCAL_URI_CHANGED, LOCAL_TIMESTAMP_CHANGED, CLIP_UNAVAILABLE, WRONG_ITEM_COUNT, ITEM_URI_CHANGED,
    MIXED_CONTENT, TIMESTAMP_CHANGED, MIME_CHANGED, SECURITY_ERROR, OTHER_ERROR,
}

internal enum class ProviderCallerKind { SELF, TARGET, SYSTEM, MIUI_PHRASE, OTHER, ANONYMOUS, UNKNOWN }

internal enum class ImageTraceDetail {
    GRANTED, DENIED, UNKNOWN, PASTE, SHARE, CLOSE_BUTTON, TIMEOUT, REPLACED, EDIT, CLIP_CHANGED,
    START_INPUT, FINISH_INPUT_VIEW, FINISH_INPUT, WINDOW_HIDDEN, DESTROY, DIRECT, CHOOSER,
    NULL_TEXT, EMPTY_TEXT, NON_EMPTY_TEXT,
}

internal class ImageRequest(val targetPackage: String?) {
    val id = nextId.incrementAndGet()

    private companion object {
        val nextId = AtomicLong()
    }
}

internal enum class ImageCommitResult(val label: Int) {
    ACCEPTED(R.string.image_paste_accepted),
    NO_EDITOR(R.string.image_paste_no_editor),
    NO_CONNECTION(R.string.image_paste_no_connection),
    NO_DECLARED_MIME(R.string.image_paste_no_mime),
    MIME_MISMATCH(R.string.image_paste_mismatch),
    SOURCE_UNAVAILABLE(R.string.image_paste_unavailable),
    PREPARE_FAILED(R.string.image_paste_prepare_failed),
    SELECTION_UNCONFIRMED(R.string.image_paste_rejected),
    COMMIT_REJECTED(R.string.image_paste_commit_rejected),
    COMMIT_EXCEPTION(R.string.image_paste_exception),
    SESSION_CHANGED(R.string.image_paste_session_changed),
}

internal enum class ImageCommitError { SECURITY, ILLEGAL_ARGUMENT, REMOTE, OTHER }

internal fun Throwable.imageCommitError() = when (this) {
    is SecurityException -> ImageCommitError.SECURITY
    is IllegalArgumentException -> ImageCommitError.ILLEGAL_ARGUMENT
    is RemoteException -> ImageCommitError.REMOTE
    else -> ImageCommitError.OTHER
}

/** 只记录协议元数据，进程退出即清空。 */
internal object ImageCommitDiagnostics {
    data class Entry(
        val timestampMs: Long,
        val packageName: String?,
        val declaredMimeTypes: List<String>,
        val actualMime: String?,
        val transcodedTo: String?,
        val uriKind: ImageUriKind?,
        val result: ImageCommitResult,
        val errorKind: ImageCommitError?,
        val clipboardFallback: Boolean,
    ) {
        fun summary() = listOfNotNull(packageName, transcodedTo ?: actualMime, tr(result.label)).joinToString(" · ")
    }

    private val history = MutableStateFlow<List<Entry>>(emptyList())
    val entries = history.asStateFlow()
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:[.][A-Za-z0-9_]+)*")
    private val standardTypes = setOf(
        "*/*", "image/*", "image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp",
        "image/heic", "image/heif", "image/avif", "text/plain", "text/html", "application/octet-stream",
    )

    private fun safeMime(raw: String?): String? {
        val mime = normalizeMime(raw) ?: return null
        return when {
            mime in standardTypes -> mime
            mime.startsWith("image/") -> "image/other"
            else -> "other/*"
        }
    }

    private fun traceMime(raw: String?): String =
        normalizeMime(raw)?.takeIf { it in standardTypes } ?: ImageTraceDetail.UNKNOWN.name

    private val shares = LinkedHashMap<Uri, ImageRequest>()
    private val traces = ArrayDeque<String>()

    private fun safePackage(value: String?) = value?.takeIf {
        it.length <= 255 && packagePattern.matches(it) &&
            ClipboardImageStore.mimeForExtension(it.substringAfterLast('.', "")) == null
    }

    fun newRequest(target: String?) = ImageRequest(safePackage(target))

    // URI 仅作内存索引。其他 FileProvider 目录（更新包、历史图片等）不参与追踪。
    fun trackShare(uri: Uri, request: ImageRequest) {
        if (!BuildConfig.IMAGE_COMMIT_TRACE) return
        if (uri.path?.startsWith("/ime_image_share/") != true) return
        synchronized(shares) {
            shares[uri] = request
            if (shares.size > 32) shares.remove(shares.keys.first())
        }
    }

    fun lookupShare(uri: Uri): ImageRequest? = synchronized(shares) { shares[uri] }

    val recentTraces: List<String> get() = synchronized(traces) { traces.toList() }

    fun trace(
        request: ImageRequest,
        stage: ImageStage,
        detail: ImageTraceDetail? = null,
        reason: PasteBlockReason? = null,
        check: SharedImageCheck? = null,
        result: ImageCommitResult? = null,
        error: ImageCommitError? = null,
        caller: ProviderCallerKind? = null,
        mime: String? = null,
        declared: Array<String>? = null,
        kind: ImageUriKind? = null,
        ok: Boolean? = null,
        paste: Boolean? = null,
        share: Boolean? = null,
        displayName: Boolean? = null,
        size: Boolean? = null,
        elapsedMs: Long? = null,
    ) {
        if (!BuildConfig.IMAGE_COMMIT_TRACE) return
        val line = buildString {
            append("id=").append(request.id).append(" stage=").append(stage.name)
            append(" target=").append(safePackage(request.targetPackage) ?: "UNKNOWN")
            detail?.let { append(" detail=").append(it.name) }
            reason?.let { append(" reason=").append(it.name) }
            check?.let { append(" check=").append(it.name) }
            result?.let { append(" result=").append(it.name) }
            error?.let { append(" error=").append(it.name) }
            caller?.let { append(" caller=").append(it.name) }
            mime?.let { append(" mime=").append(traceMime(it)) }
            declared?.let {
                append(" declared=").append(it.asSequence().map(::traceMime).distinct().take(8).joinToString(","))
            }
            kind?.let { append(" kind=").append(it.name) }
            ok?.let { append(" ok=").append(it) }
            paste?.let { append(" paste=").append(it) }
            share?.let { append(" share=").append(it) }
            displayName?.let { append(" displayName=").append(it) }
            size?.let { append(" size=").append(it) }
            elapsedMs?.let { append(" ms=").append(it.coerceAtLeast(0)) }
        }
        synchronized(traces) {
            if (traces.size == 80) traces.removeFirst()
            traces.addLast(line)
        }
        runCatching { Log.i("XimeImg", line) }
    }

    fun record(
        packageName: String?,
        declared: Array<String>?,
        result: ImageCommitResult,
        prepared: PreparedImage? = null,
        errorKind: ImageCommitError? = null,
        clipboardFallback: Boolean = false,
    ) {
        if (!BuildConfig.IMAGE_COMMIT_TRACE) return
        val entry = Entry(
            System.currentTimeMillis(), safePackage(packageName),
            declared.orEmpty().asSequence().mapNotNull(::safeMime).distinct().take(8).toList(),
            safeMime(prepared?.transcodedFrom ?: prepared?.mimeType),
            if (prepared?.transcodedFrom != null) safeMime(prepared.mimeType) else null,
            prepared?.uriKind, result, errorKind, clipboardFallback,
        )
        history.update { listOf(entry) + it.take(4) }
    }

    fun formatReport(): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        return entries.value.joinToString("\n\n") {
            tr(
                R.string.image_paste_report,
                time.format(Date(it.timestampMs)), it.packageName ?: "—", tr(it.result.label),
                it.declaredMimeTypes.joinToString().ifEmpty { "—" }, it.actualMime ?: "—",
                it.transcodedTo ?: "—", it.uriKind?.name ?: "—", it.result.name, it.errorKind?.name ?: "—",
                tr(if (it.clipboardFallback) R.string.image_paste_yes else R.string.image_paste_no),
            )
        }
    }
}
