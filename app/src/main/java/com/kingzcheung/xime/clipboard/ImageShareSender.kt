package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.BuildConfig
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import com.kingzcheung.xime.R
import com.kingzcheung.xime.i18n.tr
import kotlinx.coroutines.CancellationException

internal object ImageShareSender {
    fun canShareToPackage(context: Context, packageName: String?, mimeType: String): Boolean {
        if (packageName.isNullOrBlank() || packageName == context.packageName || packageName == "com.miui.phrase") {
            return false
        }
        return try {
            val probe = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                setPackage(packageName)
            }
            context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_DEFAULT_ONLY).any {
                it.activityInfo?.let { activity -> activity.exported && activity.packageName == packageName } == true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            false
        }
    }

    fun shareImage(context: Context, uri: Uri, mimeType: String, targetPackage: String? = null): Boolean {
        val intent = try {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(context.contentResolver, tr(R.string.s_tupian_2), uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            return false
        }
        val request = if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.lookupShare(uri) else null
        fun launch(detail: ImageTraceDetail, build: () -> Intent): Boolean {
            val ok = try {
                val activity = build()
                activity.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(activity)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: ActivityNotFoundException) {
                false
            } catch (_: SecurityException) {
                false
            } catch (_: RuntimeException) {
                false
            }
            if (BuildConfig.IMAGE_COMMIT_TRACE && request != null) {
                ImageCommitDiagnostics.trace(request, ImageStage.SHARE_START, detail, ok = ok)
            }
            return ok
        }

        if (targetPackage != null && canShareToPackage(context, targetPackage, mimeType) &&
            launch(ImageTraceDetail.DIRECT) { Intent(intent).apply { setPackage(targetPackage) } }
        ) return true
        return launch(ImageTraceDetail.CHOOSER) {
            Intent.createChooser(intent, tr(R.string.image_paste_share_title))
        }
    }
}
