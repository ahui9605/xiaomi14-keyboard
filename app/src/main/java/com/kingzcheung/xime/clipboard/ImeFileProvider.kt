package com.kingzcheung.xime.clipboard

import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.kingzcheung.xime.BuildConfig

internal fun providerCallerKind(caller: String?, self: String?, target: String?): ProviderCallerKind = when (caller) {
    null -> ProviderCallerKind.ANONYMOUS
    self -> ProviderCallerKind.SELF
    target -> ProviderCallerKind.TARGET
    "com.miui.phrase" -> ProviderCallerKind.MIUI_PHRASE
    "android", "com.android.systemui" -> ProviderCallerKind.SYSTEM
    else -> ProviderCallerKind.OTHER
}

class ImeFileProvider : FileProvider() {
    private fun caller(request: ImageRequest): ProviderCallerKind = try {
        providerCallerKind(callingPackage, context?.packageName, request.targetPackage)
    } catch (_: RuntimeException) {
        ProviderCallerKind.UNKNOWN
    }

    override fun getType(uri: Uri): String? = super.getType(uri).also { mime ->
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.lookupShare(uri)?.let {
            ImageCommitDiagnostics.trace(it, ImageStage.PROVIDER_TYPE, caller = caller(it), mime = mime)
        }
    }

    override fun getTypeAnonymous(uri: Uri): String? = super.getTypeAnonymous(uri).also { mime ->
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.lookupShare(uri)?.let {
            ImageCommitDiagnostics.trace(
                it, ImageStage.PROVIDER_TYPE_ANON, caller = ProviderCallerKind.ANONYMOUS, mime = mime,
            )
        }
    }

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?,
    ): Cursor = super.query(uri, projection, selection, selectionArgs, sortOrder).also {
        if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.lookupShare(uri)?.let { request ->
            ImageCommitDiagnostics.trace(
                request, ImageStage.PROVIDER_QUERY, caller = caller(request),
                displayName = projection == null || OpenableColumns.DISPLAY_NAME in projection,
                size = projection == null || OpenableColumns.SIZE in projection,
            )
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (!BuildConfig.IMAGE_COMMIT_TRACE) return super.openFile(uri, mode)
        val request = ImageCommitDiagnostics.lookupShare(uri) ?: return super.openFile(uri, mode)
        val caller = caller(request)
        return try {
            super.openFile(uri, mode).also {
                ImageCommitDiagnostics.trace(request, ImageStage.PROVIDER_OPEN, caller = caller, ok = it != null)
            }
        } catch (e: Exception) {
            ImageCommitDiagnostics.trace(
                request, ImageStage.PROVIDER_OPEN, caller = caller, ok = false, error = e.imageCommitError(),
            )
            throw e
        }
    }
}
