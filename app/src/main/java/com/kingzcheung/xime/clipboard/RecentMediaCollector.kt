package com.kingzcheung.xime.clipboard

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore.Images.Media as Images
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import com.kingzcheung.xime.clipboard.db.ClipboardEntry
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.util.PermissionHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 只展示媒体库引用，独立于剪贴板数据库、导出、同步和容量清理。 */
internal object RecentMediaCollector {
    enum class Kind { SCREENSHOT, PHOTO }

    private const val TAG = "RecentMediaCollector"
    private const val PER_KIND = 24
    private val SCREENSHOT_MARKS = listOf("Screenshot", "截屏", "截图")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var scan: Job? = null
    private var observer: ContentObserver? = null
    private val media = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val items = media.asStateFlow()
    val needsPermission = mutableStateOf(false)

    /** 按文件路径、所在相册名判断是截图还是相机照片；都不是返回 null。 */
    fun kindOf(path: String?, bucket: String?): Kind? {
        val p = path.orEmpty()
        val b = bucket.orEmpty()
        if (SCREENSHOT_MARKS.any { p.contains(it, ignoreCase = true) || b.contains(it, ignoreCase = true) }) {
            return Kind.SCREENSHOT
        }
        if (b.equals("Camera", ignoreCase = true) || ("/" + p).contains("/DCIM/Camera/", ignoreCase = true)) {
            return Kind.PHOTO
        }
        return null
    }

    fun isEnabled(context: Context): Boolean =
        SettingsPreferences.isClipboardScreenshotCaptureEnabled(context) ||
            SettingsPreferences.isClipboardPhotoCaptureEnabled(context)

    fun refreshPermissionState(context: Context) {
        needsPermission.value = isEnabled(context) && !PermissionHelper.hasMediaImagesPermission(context)
    }

    private val loading = MutableStateFlow(false)
    internal val scanning = loading.asStateFlow()

    fun onKeyboardShown(context: Context) {
        val app = context.applicationContext
        refreshPermissionState(app)
        if (!isEnabled(app) || needsPermission.value) {
            onKeyboardHidden(app)
            return
        }
        if (observer == null) {
            val created = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    if (observer === this) requestScan(app, 200L)
                }
            }
            runCatching {
                app.contentResolver.registerContentObserver(Images.EXTERNAL_CONTENT_URI, true, created)
                observer = created
            }.onFailure { Log.w(TAG, "Cannot watch media store", it) }
        }
        requestScan(app, 0L)
    }

    fun onKeyboardHidden(context: Context) {
        scan?.cancel()
        scan = null
        media.value = emptyList()
        loading.value = false
        val current = observer ?: return
        observer = null
        runCatching { context.applicationContext.contentResolver.unregisterContentObserver(current) }
    }

    // 只记最近用过的媒体 ID 和操作时间。相册查询决定哪些引用仍然有效。
    private lateinit var usage: SharedPreferences

    fun markUsed(item: ClipboardItem) {
        // 首次扫描还没读完偏好时不记录，免得未初始化崩溃。
        if (!::usage.isInitialized) return
        val now = System.currentTimeMillis()
        val prefs = usage
        val editor = prefs.edit().putLong(item.id.toString(), now)
        prefs.all.entries.filter { it.key != item.id.toString() }
            .sortedByDescending { it.value as Long }.drop(2 * PER_KIND - 1)
            .forEach { editor.remove(it.key) }
        editor.apply()
        media.value = ClipboardRow.applyUsage(media.value) { if (it == item.id) now else 0L }
    }

    private fun requestScan(app: Context, delayMs: Long) {
        val previous = scan
        scan = null
        previous?.cancel()
        loading.value = true
        val job = scope.launch {
            delay(delayMs)
            val (prefs, rows) = withContext(Dispatchers.IO) {
                val store = app.getSharedPreferences("recent_media_usage", Context.MODE_PRIVATE)
                store.all // 首次加载等待读盘，发布相册条目前在 IO 线程完成。
                store to runCatching {
                    buildList {
                        if (SettingsPreferences.isClipboardScreenshotCaptureEnabled(app)) addAll(query(app, Kind.SCREENSHOT))
                        if (SettingsPreferences.isClipboardPhotoCaptureEnabled(app)) addAll(query(app, Kind.PHOTO))
                    }
                }.onFailure { Log.w(TAG, "Cannot query recent media", it) }.getOrDefault(emptyList())
            }
            refreshPermissionState(app)
            usage = prefs
            media.value = if (needsPermission.value) emptyList() else ClipboardRow.applyUsage(rows) {
                prefs.getLong(it.toString(), 0L)
            }
        }
        scan = job
        job.invokeOnCompletion { if (scan === job) loading.value = false }
    }

    private fun query(context: Context, kind: Kind): List<ClipboardItem> {
        val path = if (Build.VERSION.SDK_INT >= 29) Images.RELATIVE_PATH else Images.DATA
        val bucket = Images.BUCKET_DISPLAY_NAME
        val filter = when (kind) {
            Kind.SCREENSHOT -> SCREENSHOT_MARKS.joinToString(" OR ") { "$bucket LIKE '%$it%' OR $path LIKE '%$it%'" }
            Kind.PHOTO -> "$bucket LIKE 'Camera' OR $path LIKE '%DCIM/Camera/%'"
        }
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, buildString {
                append("($filter) AND ${Images.SIZE} > 0")
                if (Build.VERSION.SDK_INT >= 29) append(" AND ${Images.IS_PENDING} = 0")
                if (Build.VERSION.SDK_INT >= 30) append(" AND ${Images.IS_TRASHED} = 0")
            })
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${Images.DATE_ADDED} DESC, ${Images._ID} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, PER_KIND)
        }
        val uri = Images.EXTERNAL_CONTENT_URI
        val columns = arrayOf(Images._ID, Images.DATE_ADDED, Images.MIME_TYPE, Images.SIZE,
            Images.WIDTH, Images.HEIGHT, path, bucket, Images.DATE_TAKEN)
        val rows = mutableListOf<ClipboardItem>()
        context.contentResolver.query(uri, columns, args, null)?.use { cursor ->
            while (rows.size < PER_KIND && cursor.moveToNext()) {
                if (kindOf(cursor.getString(6), cursor.getString(7)) != kind) continue
                val id = cursor.getLong(0)
                val added = cursor.getLong(1) * 1000L
                val mime = normalizeMime(cursor.getString(2))?.takeIf { it.startsWith("image/") } ?: continue
                rows.add(ClipboardItem(
                    id = -id, text = "", type = ClipboardEntry.TYPE_IMAGE,
                    mediaUri = ContentUris.withAppendedId(uri, id).toString(),
                    isScreenshot = kind == Kind.SCREENSHOT,
                    timestamp = cursor.getLong(8).takeIf { it in added until added + 1000 } ?: added,
                    mimeType = mime, sizeBytes = cursor.getLong(3),
                    width = cursor.getInt(4), height = cursor.getInt(5),
                ))
            }
        }
        return rows
    }
}
