package com.kingzcheung.xime.clipboard

import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.core.content.FileProvider
import com.kingzcheung.xime.clipboard.db.ClipboardDatabase
import com.kingzcheung.xime.clipboard.db.ClipboardEntry
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileInputStream
import android.content.ClipboardManager as AndroidClipboardManager

data class ClipboardItem(
    val id: Long = 0,
    val text: String,
    /** 快捷发送触发编码（如 dh），空 = 仅内容命中不参与编码匹配。 */
    val code: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val isQuickSend: Boolean = false,
    val consumed: Boolean = false,
    /** 条目类型：[ClipboardEntry.TYPE_TEXT] / [ClipboardEntry.TYPE_IMAGE]（图片条目 text 为空串）。 */
    val type: String = ClipboardEntry.TYPE_TEXT,
    /** 图片文件在 `files/` 下的相对路径（如 `clipboard_images/<sha256>.png`）。 */
    val imagePath: String = "",
    /** 图片内容 SHA-256（去重键）。 */
    val imageHash: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0,
    val width: Int = 0,
    val height: Int = 0,
    /** 相册原图只保留引用，使用负 ID 与 Room 历史区分。 */
    val mediaUri: String? = null,
    val isScreenshot: Boolean = false,
    /** 仅用于候选展示，不写入历史。 */
    val isExtractedLink: Boolean = false,
) {
    val isImage: Boolean get() = type == ClipboardEntry.TYPE_IMAGE
}

/** 图片占用快照（剪贴板设置页"已用空间"用）。 */
data class ImageUsage(
    val count: Int = 0,
    val bytes: Long = 0,
    val fileBytes: Long = 0,
)

/** 设置页「导入剪贴板」的一条文本记录（时间戳由导入方排定，用于还原文件中的顺序）。 */
data class ClipboardImportItem(
    val text: String,
    val timestamp: Long,
    val pinned: Boolean = false,
)

class ClipboardManager private constructor(private val context: Context) {

    companion object {
        private const val TAG = "ClipboardManager"
        private const val MAX_QUICK_SEND_ITEMS = 2000
        private const val PREFS_NAME = "clipboard_prefs"
        private const val SELF_CLIP = "com.ximegboard.clipboard.paste"
        private const val LAST_CLIP = "last_system_clip_ms"
        private const val SHARE_NAME = "self_clipboard_share_name"
        private const val LAST_GALLERY_URI = "last_gallery_uri"
        private const val ROW_DISMISSED = "row_dismissed"
        private const val ROW_MEDIA_ID = "row_media_id"
        private const val KEY_CLIPBOARD_ITEMS = "clipboard_items"
        private const val KEY_QUICK_SEND_ITEMS = "quick_send_items"

        internal fun isSelfImageText(text: String, packageName: String): Boolean {
            val prefix = "content://$packageName.fileprovider/"
            if (!text.startsWith(prefix)) return false
            val path = text.substring(prefix.length)
            val directory = path.substringBeforeLast('/', "")
            if (directory != "ime_image_share" && directory != "files/clipboard_images") return false
            val file = path.substringAfterLast('/')
            return file.isNotEmpty() && file != "." && file != ".." &&
                file.all { it.isLetterOrDigit() || it in "-_." }
        }

        internal fun isGalleryEcho(authority: String?, uri: String?, last: String?): Boolean =
            authority == "media" && uri != null && uri == last

        /** 拒收提示（图片过大或保存失败）的去重窗口，避免连续复制时连环弹 Toast。 */
        private const val REJECT_TOAST_INTERVAL_MS = 10_000L

        /**
         * 下一次到点清理的等待毫秒数（最早过期条目 − now）。
         * 返回 null 表示无需排程（未启用保留策略或无普通条目）。
         */
        internal fun nextPurgeDelayMs(now: Long, oldest: Long?, retentionMinutes: Int): Long? {
            if (retentionMinutes <= 0 || oldest == null) return null
            return oldest + retentionMinutes * 60_000L - now
        }

        @Volatile
        private var instance: ClipboardManager? = null

        fun getInstance(context: Context): ClipboardManager {
            return instance ?: synchronized(this) {
                instance ?: ClipboardManager(context.applicationContext).also { instance = it }
            }
        }
    }

    private val androidClipboardManager = context.getSystemService(Context.CLIPBOARD_SERVICE) as AndroidClipboardManager

    /** 图片文件存储（内容寻址：`files/clipboard_images/<sha256>.<ext>`）。 */
    private val imageStore = ClipboardImageStore(ClipboardImageStore.rootDirOf(context.filesDir))

    /** 图片落盘/入库/配额收敛互斥：避免并发采集时孤儿清理误删刚写入的文件。 */
    private val imageMutex = Mutex()

    /** 拒收提示需在主线程弹 Toast。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 上次拒收提示时间（[REJECT_TOAST_INTERVAL_MS] 去重；采集在 IO 线程，故 volatile）。 */
    @Volatile
    private var lastRejectToastAt = 0L

    /**
     * 当前系统剪贴板仍指向的"本应用图片"相对路径：淘汰时豁免，
     * 否则粘贴方后续读取会因文件已删而失败。由 [copyImageToSystemClipboard] 写入，
     * 剪贴板变为其它内容时清空。
     */
    @Volatile
    private var selfClipboardImagePath: String? = null

    internal var onExternalClipboardChange: (() -> Unit)? = null
    private var sharedImageUri: Uri? = null
    private var sharedImageMime: String? = null
    internal var sharedImageTimestamp = 0L
        private set

    private fun clearSharedImage(keepFile: Boolean = false) {
        sharedImageUri = null
        sharedImageMime = null
        sharedImageTimestamp = 0L
        if (keepFile) return
        imageShareStore.selfClipboardShareFile = null
        if (prefs.contains(SHARE_NAME)) prefs.edit().remove(SHARE_NAME).apply()
    }

    private val clipboardListener = AndroidClipboardManager.OnPrimaryClipChangedListener {
        readClipboard()
    }

    /**
     * 采集系统剪贴板。
     *
     * 文本分支与旧行为一致（text → uri 字符串 → intent）；图片分支（[ClipData] 声明图片 MIME
     * 且带 uri）改为读取字节落盘为图片条目——旧实现会把 `content://…` 当**文本**存进历史，
     * 属既存缺陷，本次一并修掉（读取失败/非支持类型直接跳过，不再退化成 URI 文本）。
     */
    private fun readClipboard(retries: Int = 3, catchUp: Boolean = false) {
        try {
            // 弹键盘时先看时间，避免每次都向系统索取内容和 URI 授权。
            if (catchUp) {
                val stamp = androidClipboardManager.primaryClipDescription?.timestamp ?: return
                if (stamp <= 0 || stamp == prefs.getLong(LAST_CLIP, 0L)) return
            }
            val clipData = androidClipboardManager.primaryClip
            if (clipData != null && clipData.itemCount > 0) {
                val description = clipData.description
                val stamp = description.timestamp
                if (stamp > 0) prefs.edit().putLong(LAST_CLIP, stamp).apply()
                // 自己回写的相册 URI 和文字即使进程重启也不能当成新复制。
                val uri = clipData.getItemAt(0).uri
                val selfProvider = uri != null && isSelfProviderUri(uri)
                val check = sharedImageUri?.let { checkSharedClip(clipData, it, sharedImageTimestamp) }
                if (check != null) traceClipboardChange(check)
                if (check != SharedImageCheck.MATCH) {
                    onExternalClipboardChange?.invoke()
                    val protectedName = imageShareStore.selfClipboardShareFile?.name ?: prefs.getString(SHARE_NAME, null)
                    clearSharedImage(keepFile = selfProvider && protectedName != null &&
                        uri?.path == "/ime_image_share/$protectedName")
                }
                val lastGalleryUri = prefs.getString(LAST_GALLERY_URI, null)
                // 部分系统会丢掉 extras；换成别的剪贴板内容后不再拦截旧 URI。
                val galleryEcho = lastGalleryUri != null && isGalleryEcho(uri?.authority, uri?.toString(), lastGalleryUri)
                if (!galleryEcho && lastGalleryUri != null) prefs.edit().remove(LAST_GALLERY_URI).apply()
                // ROM 可能剥掉 extras 或图片 MIME，必须在任何文本回退之前拦截。
                if (selfProvider) return
                if (galleryEcho || description.extras?.getBoolean(SELF_CLIP) == true) {
                    clearSelfClipboardImage()
                    return
                }

                // 敏感剪贴板（密码等，API 33+ 系统标记）默认不入库，设置页可开
                if (isSensitiveClip(description) &&
                    !SettingsPreferences.isClipboardSensitiveCaptureEnabled(context)
                ) {
                    Log.d(TAG, "Sensitive clip ignored (setting off)")
                    clearSelfClipboardImage()
                    return
                }

                val imageUri = imageUriOf(clipData, description)
                if (imageUri != null) {
                    clearSelfClipboardImage()
                    // 设置页关闭"收集图片"时，图片剪贴板整体跳过（文本分支不受影响）
                    if (!SettingsPreferences.isClipboardImageCaptureEnabled(context)) {
                        Log.d(TAG, "Image capture disabled by settings, skip")
                        return
                    }
                    captureImage(imageUri, description, stamp.takeIf { it > 0 } ?: System.currentTimeMillis())
                    return
                }

                // 非图片剪贴板：此前写入的系统剪贴板图片已不再是当前内容，保护集失效
                clearSelfClipboardImage()

                val item = clipData.getItemAt(0)
                val text = when {
                    item.text != null -> item.text.toString()
                    item.uri != null -> item.uri.toString()
                    item.intent != null -> item.intent.toUri(0)
                    else -> null
                }
                if (!text.isNullOrEmpty()) {
                    if (isSelfImageText(text, context.packageName)) return
                    addItem(text, stamp.takeIf { it > 0 } ?: System.currentTimeMillis())
                    return
                }
            }
            if (clipData == null || clipData.itemCount == 0) {
                traceClipboardChange(if (clipData == null) SharedImageCheck.CLIP_UNAVAILABLE else SharedImageCheck.WRONG_ITEM_COUNT)
                onExternalClipboardChange?.invoke()
                // 锁屏或临时不可读时 null 不能证明系统已清空。
                if (clipData != null || (!catchUp && retries == 0 &&
                        context.getSystemService(KeyguardManager::class.java)?.isDeviceLocked == false &&
                        !androidClipboardManager.hasPrimaryClip() && androidClipboardManager.primaryClipDescription == null)
                ) {
                    clearSharedImage()
                    prefs.edit().remove(LAST_GALLERY_URI).apply()
                    return
                }
            }
            if (retries > 0) {
                Handler(Looper.getMainLooper()).postDelayed({ readClipboard(retries - 1) }, 100L)
            } else {
                Log.w(TAG, "Failed to read clipboard after all retries")
            }
        } catch (e: SecurityException) {
            traceClipboardChange(SharedImageCheck.SECURITY_ERROR)
            onExternalClipboardChange?.invoke()
            Log.w(TAG, "Cannot read clipboard: missing permission")
        } catch (e: Exception) {
            traceClipboardChange(SharedImageCheck.OTHER_ERROR)
            onExternalClipboardChange?.invoke()
            Log.e(TAG, "Unexpected error reading clipboard")
        }
    }

    /** 敏感剪贴板判定（API 33+ 由系统标记 `ClipDescription.EXTRA_IS_SENSITIVE`）。 */
    private fun isSensitiveClip(description: ClipDescription): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        return try {
            description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true
        } catch (e: Exception) {
            false
        }
    }

    /** 剪贴板图片 URI：仅接受声明图片 MIME 且首项带 uri 的 ClipData。 */
    private fun imageUriOf(clipData: ClipData, description: ClipDescription): Uri? {
        val hasImage = (0 until (description.mimeTypeCount)).any {
            normalizeMime(description.getMimeType(it))?.startsWith("image/") == true
        }
        if (!hasImage) return null
        val uri = clipData.getItemAt(0).uri ?: return null
        return when (uri.scheme?.lowercase()) {
            ContentResolver.SCHEME_CONTENT, ContentResolver.SCHEME_FILE -> uri
            else -> null
        }
    }

    private fun isSelfProviderUri(uri: Uri): Boolean =
        uri.authority == "${context.packageName}.fileprovider"

    /** 原图只走 IO，解码仅探测宽高。 */
    private fun captureImage(uri: Uri, description: ClipDescription, timestamp: Long) {
        captureForRow {
            try {
                val mime = description.getMimeType(0) ?: context.contentResolver.getType(uri)
                context.contentResolver.openInputStream(uri)?.use {
                    storeImage(it, mime, timestamp, external = false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cannot open clipboard image", e)
            }
        }
    }

    private fun notifyImageRejected(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastRejectToastAt < REJECT_TOAST_INTERVAL_MS) return
        lastRejectToastAt = now
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    private suspend fun storeImage(
        input: InputStream,
        mime: String?,
        timestamp: Long,
        external: Boolean,
    ): String? = withContext(Dispatchers.IO) {
        // 设备间上限不同也要能还原原件，同步和 ZIP 始终按默认 50 MiB。
        val maxMb = if (external) (ClipboardImageStore.MAX_IMAGE_BYTES / 1024 / 1024).toInt()
            else SettingsPreferences.getClipboardImageMaxMb(context)
        try {
            val row = imageMutex.withLock {
                val original = imageStore.saveOriginal(input, mime, maxMb * 1024L * 1024L, external)
                    ?: return@withLock null
                val existing = dao.findImageByHash(original.hash)
                if (existing != null) {
                    if (existing.imagePath != original.path && !imageStore.absoluteFile(existing.imagePath).isFile) {
                        val mimeType = ClipboardImageStore.mimeForExtension(original.extension) ?: "image/*"
                        dao.repairImage(existing.id, original.path, mimeType, original.size, timestamp)
                        existing.copy(imagePath = original.path, mimeType = mimeType, sizeBytes = original.size,
                            timestamp = timestamp, consumed = false)
                    } else {
                        if (existing.imagePath != original.path && original.path != selfClipboardImagePath &&
                            !dao.referencesPath(original.path)
                        ) imageStore.delete(original.path)
                        dao.recordCopy(existing.id, timestamp)
                        existing.copy(timestamp = timestamp, consumed = false)
                    }
                } else {
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(imageStore.absoluteFile(original.path).absolutePath, options)
                    val entry = ClipboardEntry(
                        text = "",
                        timestamp = timestamp,
                        type = ClipboardEntry.TYPE_IMAGE,
                        imagePath = original.path,
                        imageHash = original.hash,
                        mimeType = ClipboardImageStore.mimeForExtension(original.extension) ?: "image/*",
                        sizeBytes = original.size,
                        width = options.outWidth.coerceAtLeast(0),
                        height = options.outHeight.coerceAtLeast(0),
                    )
                    entry.copy(id = dao.insert(entry))
                }
            } ?: run {
                Log.w(TAG, "Empty or unsupported clipboard image")
                return@withContext null
            }
            enforceItemLimit()
            scheduleNextPurge()
            _clipboardChanged.emit(row.toClipboardItem())
            imageStore.absoluteFile(row.imagePath).absolutePath
        } catch (_: ClipboardImageStore.TooLarge) {
            Log.w(TAG, "Clipboard image exceeds $maxMb MiB, rejected")
            notifyImageRejected(tr(R.string.s_tupianchaoguo_mb_weibaocundaoj_71361, maxMb))
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Clipboard image was not saved", e)
            notifyImageRejected(tr(R.string.clipboard_image_save_failed))
            null
        }
    }

    suspend fun importImageFromSync(data: ByteArray, dataName: String?): String? =
        importImage(data, dataName)

    suspend fun importImage(
        data: ByteArray,
        dataName: String?,
        timestamp: Long = System.currentTimeMillis(),
    ): String? = importImage(data.inputStream(), dataName, timestamp)

    internal suspend fun importImage(input: InputStream, dataName: String?, timestamp: Long): String? =
        storeImage(input, mimeHintOf(dataName), timestamp, external = true)

    /** 从远端 `data_name`（`<hash>.<ext>`）推断 MIME，仅作类型兜底。 */
    private fun mimeHintOf(dataName: String?): String? {
        val extension = dataName?.substringAfterLast('.', "")?.lowercase()
        return if (extension.isNullOrEmpty()) null else ClipboardImageStore.mimeForExtension(extension)
    }

    /** 当前受保护的图片路径（系统剪贴板仍指向本应用文件时不淘汰）。 */
    private fun protectedImagePaths(): Set<String> =
        selfClipboardImagePath?.let { setOf(it) } ?: emptySet()

    private fun clearSelfClipboardImage() {
        selfClipboardImagePath = null
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val database = ClipboardDatabase.getInstance(context)
    private val dao = database.clipboardDao()
    private val scope = ClipboardDatabase.scope()
    internal val imageShareStore = ImeImageShareStore(context, scope) { prefs.getString(SHARE_NAME, null) }

    internal fun isProtectedBridge(uri: Uri) = prefs.getString(LAST_GALLERY_URI, null) == uri.toString()

    internal val unpinnedCount get() = dao.observeUnpinnedCount()
    internal val history = ClipboardHistory(dao) { it.toClipboardItem() }

    private val historyRevision = MutableStateFlow(0L)
    private val loading = MutableStateFlow(true)
    internal val rowLoading = loading.asStateFlow()
    private var pendingCaptures = 0

    private fun captureForRow(block: suspend () -> Unit) {
        synchronized(historyRevision) {
            pendingCaptures++
            loading.value = true
        }
        scope.launch { block() }.invokeOnCompletion {
            synchronized(historyRevision) {
                // 最后一笔写入后重订阅，等 Room 的新快照发布再交还候选栏。
                if (--pendingCaptures == 0) historyRevision.value++
            }
        }
    }

    private val _clipboardItems = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val clipboardItems: StateFlow<List<ClipboardItem>> = _clipboardItems.asStateFlow()

    private val _quickSendItems = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val quickSendItems: StateFlow<List<ClipboardItem>> = _quickSendItems.asStateFlow()

    private val _recentItems = MutableStateFlow<List<ClipboardItem>>(emptyList())
    val recentItems: StateFlow<List<ClipboardItem>> = _recentItems.asStateFlow()

    /** 本地剪贴板变更事件流（新增/更新条目时发射，供剪贴板同步等外部消费）。 */
    private val _clipboardChanged = MutableSharedFlow<ClipboardItem>(extraBufferCapacity = 16)
    val clipboardChanged: SharedFlow<ClipboardItem> = _clipboardChanged.asSharedFlow()

    /**
     * 本地删除事件（条目被删时回调 uuid）。供内置对象存储同步记墓碑，
     * 使「本地删除内容减量到储存筒」生效；插件桥不关心，可为空。
     */
    @Volatile
    var onEntryDeleted: ((uuid: String) -> Unit)? = null

    /** 到点主动清理的排程任务（见 [scheduleNextPurge]），重复排程会取消旧任务。 */
    private var scheduledPurge: Job? = null

    init {
        imageShareStore.scheduleCleanup()
        val saved = rowDismissal()
        val initial = ClipboardRow.initialDismissal(saved, System.currentTimeMillis())
        if (initial != saved) dismissRow(initial)
        migrateLegacyData()
        scope.launch {
            historyRevision.collectLatest { revision ->
                dao.observeRecent().collect { entries ->
                    val now = System.currentTimeMillis()
                    val trigger = if (entries.size == 50 && entries.none { !it.consumed && it.timestamp <= now }) {
                        dao.newestTrigger(now)
                    } else null
                    val recent = entries.map { it.toClipboardItem() }
                    _clipboardItems.value = if (trigger == null || recent.any { it.id == trigger.id }) recent
                        else recent + trigger.toClipboardItem()
                    synchronized(historyRevision) {
                        if (revision == historyRevision.value && pendingCaptures == 0) loading.value = false
                    }
                    updateRecentItems()
                }
            }
        }
        scope.launch {
            dao.observeQuickSend().collect { entries ->
                _quickSendItems.value = entries.map { it.toClipboardItem() }
            }
        }
        scope.launch {
            // 启动自检：多余图片文件（含上次被淘汰行残留、.tmp 半成品）
            runCatching {
                imageMutex.withLock {
                    imageStore.cleanupOrphans(dao.allImagePaths().toSet() + protectedImagePaths())
                }
            }.onFailure { Log.w(TAG, "Clipboard image startup cleanup failed", it) }
            // 启动自检：上次没删干净的中转图
            MediaBridge.sweepStale(context, prefs.getString(LAST_GALLERY_URI, null))
        }
        startListening()
        enforceItemLimit()
        purgeExpired()
    }

    /** 默认不限，不数全表。切回不限时停止后续批次。 */
    fun enforceItemLimit() {
        if (SettingsPreferences.getClipboardMaxItems(context) == 0) return
        scope.launch {
            runCatching {
                while (true) {
                    val removed = imageMutex.withLock {
                        val keep = SettingsPreferences.getClipboardMaxItems(context)
                        val rows = dao.trimBatch(keep)
                        afterDeletion(rows)
                        rows.size
                    }
                    if (removed == 0) break
                }
            }.onFailure { Log.w(TAG, "enforceItemLimit failed", it) }
        }
    }

    /**
     * 按「自动清理时间」删除过期条目（置顶与快捷发送不参与）。
     *
     * 触发时机：进程启动、设置里改完保留策略、打开剪贴板面板时，
     * 以及 [scheduleNextPurge] 排定的到点时刻——条目到期后即被删，
     * 不再依赖用户打开面板或重启进程。
     * 图片条目被删后其磁盘文件由 [deleteEntriesAndFiles] 一并回收。
     */
    fun purgeExpired(now: Long = System.currentTimeMillis()) {
        val minutes = SettingsPreferences.getClipboardRetentionMinutes(context)
        if (minutes <= 0) {
            Log.d(TAG, "purgeExpired disabled (minutes=$minutes)")
            scheduledPurge?.cancel()
            return
        }
        scope.launch {
            runCatching {
                val cutoff = now - minutes * 60_000L
                val expired = dao.findExpired(cutoff)
                Log.d(TAG, "purgeExpired: cutoff=$cutoff expired=${expired.size}")
                if (expired.isNotEmpty()) {
                    deleteEntriesAndFiles(expired.map { it.id })
                    Log.d(TAG, "purged ${expired.size} expired clipboard entries (>${minutes}min)")
                }
            }.onFailure { Log.w(TAG, "purgeExpired failed", it) }
            scheduleNextPurge()
        }
    }

    /**
     * 按最早过期的普通条目排定下一次 [purgeExpired]，到点即删。
     * 条目写入、清理完成、保留策略变更后调用；重复调用取消旧排程。
     */
    fun scheduleNextPurge() {
        val minutes = SettingsPreferences.getClipboardRetentionMinutes(context)
        scheduledPurge?.cancel()
        if (minutes <= 0) return
        scheduledPurge = scope.launch {
            val oldest = runCatching { dao.oldestUnpinned(1).firstOrNull()?.timestamp }.getOrNull()
            val wait = nextPurgeDelayMs(System.currentTimeMillis(), oldest, minutes)
            Log.d(TAG, "scheduleNextPurge: oldest=$oldest wait=$wait minutes=$minutes")
            if (wait == null) return@launch
            // 防抖下限 1s：条目恰好压线过期时避免反复空跑
            delay(wait.coerceAtLeast(1_000L))
            purgeExpired()
        }
    }

    /**
     * 将旧版 SharedPreferences 中的剪贴板/快捷发送数据一次性迁移到 Room。
     * 幂等：prefs 无数据时直接返回；迁移成功后删除 prefs 键，避免重复迁移。
     */
    fun migrateLegacyData() {
        val legacyClipboard = prefs.getString(KEY_CLIPBOARD_ITEMS, null)
        val legacyQuickSend = prefs.getString(KEY_QUICK_SEND_ITEMS, null)
        if (legacyClipboard == null && legacyQuickSend == null) return
        scope.launch {
            try {
                val entries = mutableListOf<ClipboardEntry>()
                legacyClipboard?.let { str ->
                    deserializeItems(str).forEach { item ->
                        entries.add(item.toEntry())
                    }
                }
                legacyQuickSend?.let { str ->
                    deserializeItems(str).forEach { item ->
                        entries.add(item.toEntry())
                    }
                }
                if (entries.isNotEmpty()) {
                    dao.insertAll(entries)
                }
                prefs.edit()
                    .remove(KEY_CLIPBOARD_ITEMS)
                    .remove(KEY_QUICK_SEND_ITEMS)
                    .apply()
                Log.i(TAG, "Migrated ${entries.size} legacy clipboard items to Room")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to migrate legacy clipboard items", e)
            }
        }
    }

    private fun updateRecentItems() {
        val now = System.currentTimeMillis()
        val cutoff = now - 10 * 1000L
        // 候选栏只投递文本条目：图片条目无文本可上屏，且其消费路径是剪贴板面板点选
        _recentItems.value = _clipboardItems.value.filter {
            it.timestamp >= cutoff && !it.isImage
        }
    }

    private fun deserializeItems(json: String): List<ClipboardItem> {
        if (json.isEmpty()) return emptyList()
        return json.split("|||").mapNotNull { itemStr ->
            val parts = itemStr.split(":::")
            if (parts.size == 5) {
                try {
                    ClipboardItem(
                        id = parts[0].toLong(),
                        text = parts[1].unescape(),
                        timestamp = parts[2].toLong(),
                        isPinned = parts[3].toBoolean(),
                        isQuickSend = parts[4].toBoolean()
                    )
                } catch (e: Exception) {
                    null
                }
            } else if (parts.size == 4) {
                try {
                    ClipboardItem(
                        id = parts[0].toLong(),
                        text = parts[1].unescape(),
                        timestamp = parts[2].toLong(),
                        isPinned = parts[3].toBoolean(),
                        isQuickSend = false
                    )
                } catch (e: Exception) {
                    null
                }
            } else null
        }
    }

    private fun String.unescape(): String {
        return this.replace("〈PIPE〉", "|||").replace("〈COLON〉", ":::")
    }

    private fun ClipboardItem.toEntry(): ClipboardEntry {
        return ClipboardEntry(
            id = 0,
            text = text,
            timestamp = timestamp,
            isPinned = isPinned,
            isQuickSend = isQuickSend,
            consumed = consumed,
            type = type,
            imagePath = imagePath,
            imageHash = imageHash,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            width = width,
            height = height
        )
    }

    private fun ClipboardEntry.toClipboardItem(): ClipboardItem {
        return ClipboardItem(
            id = id,
            text = text,
            code = code,
            timestamp = timestamp,
            isPinned = isPinned,
            isQuickSend = isQuickSend,
            consumed = consumed,
            type = type,
            imagePath = imagePath,
            imageHash = imageHash,
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            width = width,
            height = height
        )
    }

    /**
     * 系统剪贴板监听是否已注册（回归防线：b592c882 曾漏调用 [startListening]，
     * 使复制图片/文本整体不入库。androidTest 断言此状态，防止再次误删）。
     */
    @Volatile
    internal var isListeningToSystemClipboard = false
        private set

    /**
     * 注册系统剪贴板变化监听（采集入口，单例仅在 init 调用一次）。
     * 幂等：系统侧重复注册同一 listener 会让每次剪贴板变化回调两次。
     */
    private fun startListening() {
        if (isListeningToSystemClipboard) return
        androidClipboardManager.addPrimaryClipChangedListener(clipboardListener)
        isListeningToSystemClipboard = true
    }

    fun release() {
        // Singleton — no cleanup needed.
    }

    /** 进程被回收期间可能漏掉系统通知，只补读最后一条。 */
    fun catchUpClipboard() = readClipboard(retries = 0, catchUp = true)

    fun addItem(text: String, timestamp: Long = System.currentTimeMillis()) {
        if (text.isBlank()) return
        captureForRow {
            dao.upsertText(text, timestamp)
            enforceItemLimit()
            _clipboardChanged.emit(
                ClipboardItem(
                    text = text,
                    timestamp = System.currentTimeMillis()
                )
            )
            // 首条/清空后再写入时需要重新排定到点清理
            scheduleNextPurge()
        }
    }

    fun removeItem(id: Long) {
        scope.launch {
            deleteEntriesAndFiles(listOf(id))
        }
    }

    /** 批量删除剪贴板条目（仅 isQuickSend = 0，不影响快捷发送）。 */
    fun removeItems(ids: List<Long>) {
        if (ids.isEmpty()) return
        scope.launch {
            deleteEntriesAndFiles(ids)
        }
    }

    /** 清空剪贴板（异步；仅 isQuickSend = 0，不影响快捷发送）。见 [clearClipboardAndWait]。 */
    fun clearClipboard() {
        scope.launch { clearClipboardAndWait() }
    }

    /**
     * 清空剪贴板并等待完成（存储空间页清理后需立即重新统计，不能等异步任务）。
     * 文本条目随数据库删除；图片条目额外回收磁盘文件，最后兜底清理
     * 数据库已无引用的残留（半截 .tmp、异常退出遗留），保证统计页清理后占用归零。
     */
    suspend fun clearClipboardAndWait() {
        // 与图片落盘串行，避免清理过程中又有新图写入（清完即变孤儿）
        imageMutex.withLock {
            dao.clearAllClipboard()
            // 快捷发送也可能引用同一路径，只回收清空后确实已无引用的文件。
            val removed = imageStore.cleanupOrphans(dao.allImagePaths().toSet())
            if (removed > 0) Log.d(TAG, "Clipboard clear: removed $removed orphan image file(s)")
            // 历史已清空，系统剪贴板若仍指向本应用文件也不再需要保护
            clearSelfClipboardImage()
        }
    }

    /** 删除条目并回收对应图片文件（文本条目无文件，行为不变）。 */
    private suspend fun deleteEntriesAndFiles(ids: List<Long>) {
        ids.chunked(256).forEach { batch ->
            imageMutex.withLock {
                val entries = dao.findByIds(batch).filterNot { it.isQuickSend }
                dao.deleteClipboardByIds(batch)
                afterDeletion(entries)
            }
        }
    }

    private suspend fun afterDeletion(entries: List<ClipboardEntry>) {
        for (entry in entries) {
            if (entry.imagePath.isNotEmpty() && entry.imagePath != selfClipboardImagePath &&
                !dao.referencesImage(entry.imageHash)
            ) imageStore.delete(entry.imagePath)
        }
        onEntryDeleted?.let { cb ->
            entries.forEach { e ->
                val uuid = when {
                    e.type == ClipboardEntry.TYPE_IMAGE && e.imageHash.isNotBlank() -> "img_${e.imageHash}"
                    e.text.isNotBlank() -> "txt_" + sha256Hex(e.text)
                    else -> null
                }
                if (uuid != null) cb(uuid)
            }
        }
    }

    private fun sha256Hex(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun splitItem(id: Long) {
        scope.launch {
            val item = dao.findById(id)?.takeUnless { it.isQuickSend || it.type == ClipboardEntry.TYPE_IMAGE } ?: return@launch
            dao.deleteClipboardById(id)
            val now = System.currentTimeMillis()
            item.text.forEachIndexed { index, char ->
                dao.insert(
                    ClipboardEntry(
                        text = char.toString(),
                        timestamp = now + index
                    )
                )
            }
        }
    }

    fun clearAll() {
        scope.launch {
            imageMutex.withLock {
                dao.clearUnpinned()
                imageStore.cleanupOrphans(dao.allImagePaths().toSet() + protectedImagePaths())
            }
        }
    }

    fun addToQuickSend(id: Long) {
        scope.launch {
            dao.addQuickSend(id, System.currentTimeMillis(), MAX_QUICK_SEND_ITEMS)
        }
    }

    fun removeFromQuickSend(id: Long) {
        scope.launch {
            dao.deleteQuickSendById(id)
        }
    }

    fun togglePinQuickSend(id: Long) {
        scope.launch {
            dao.updateTimestamp(id, System.currentTimeMillis())
        }
    }

    /** 置顶/取消置顶剪贴板条目（置顶项排在最前，且不会被条数/容量清理淘汰）。 */
    fun toggleClipboardPin(id: Long) {
        scope.launch {
            val current = dao.findById(id)?.takeUnless { it.isQuickSend } ?: return@launch
            dao.updatePinned(id, !current.isPinned)
            enforceItemLimit()
            purgeExpired()
        }
    }

    /** 编辑剪贴板条目的文本内容；空白内容视为无效（避免产生空卡片）。 */
    fun updateClipboardItemText(id: Long, newText: String): Boolean {
        if (newText.isBlank()) return false
        scope.launch {
            dao.updateText(id, newText, System.currentTimeMillis())
        }
        return true
    }

    fun updateQuickSendItem(id: Long, newText: String, newCode: String = ""): Boolean {
        if (newText.isBlank()) return false
        val index = _quickSendItems.value.indexOfFirst { it.id == id }
        if (index < 0) return false
        scope.launch {
            dao.updateQuickSendItem(id, newText, newCode.trim(), System.currentTimeMillis())
        }
        return true
    }

    fun addQuickSendItem(text: String, code: String = "") {
        if (text.isBlank()) return
        scope.launch {
            dao.insertQuickSend(text, code.trim(), System.currentTimeMillis(), MAX_QUICK_SEND_ITEMS)
        }
    }

    fun copyToSystemClipboard(text: String, fromPaste: Boolean = false) {
        val clip = ClipData.newPlainText("kime_clipboard", text)
        if (fromPaste) clip.description.extras = android.os.PersistableBundle().apply { putBoolean(SELF_CLIP, true) }
        androidClipboardManager.setPrimaryClip(clip)
    }

    private fun traceClipboardChange(check: SharedImageCheck) {
        if (!BuildConfig.IMAGE_COMMIT_TRACE) return
        val request = sharedImageUri?.let(ImageCommitDiagnostics::lookupShare) ?: return
        ImageCommitDiagnostics.trace(request, ImageStage.CLIP_CHANGED, check = check, ok = check == SharedImageCheck.MATCH)
    }

    internal fun copySharedImageUri(image: PreparedImage): Boolean {
        val uri = image.uri ?: return false
        val request = if (BuildConfig.IMAGE_COMMIT_TRACE) ImageCommitDiagnostics.lookupShare(uri) else null
        try {
            writeSharedImage(uri, image)
        } catch (e: Exception) {
            if (request != null) {
                ImageCommitDiagnostics.trace(request, ImageStage.CLIP_WRITE, ok = false, error = e.imageCommitError())
            }
            throw e
        }
        if (request != null) {
            ImageCommitDiagnostics.trace(
                request, ImageStage.CLIP_WRITE, mime = image.mimeType, ok = true,
                reason = if (sharedImageTimestamp <= 0) PasteBlockReason.INVALID_TIMESTAMP else PasteBlockReason.NONE,
            )
        }
        return true
    }

    private fun writeSharedImage(uri: Uri, image: PreparedImage) {
        val clip = ClipData.newUri(context.contentResolver, tr(R.string.s_tupian_2), uri)
        clip.description.extras = android.os.PersistableBundle().apply { putBoolean(SELF_CLIP, true) }
        androidClipboardManager.setPrimaryClip(clip)
        selfClipboardImagePath = null
        sharedImageUri = uri
        sharedImageMime = normalizeMime(image.mimeType)
        imageShareStore.selfClipboardShareFile = image.file
        prefs.edit().putString(SHARE_NAME, image.file?.name)
            .putString(LAST_GALLERY_URI, uri.toString().takeIf { image.uriKind == ImageUriKind.MEDIA_BRIDGE })
            .apply()
        sharedImageTimestamp = try {
            androidClipboardManager.primaryClipDescription?.timestamp ?: -1L
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 系统已收到 URI，取不到时间戳只禁用快捷粘贴，不能回滚文件。
            -1L
        }
    }

    private fun checkSharedClip(clip: ClipData, uri: Uri, expectedTimestamp: Long): SharedImageCheck {
        if (expectedTimestamp <= 0) return SharedImageCheck.LOCAL_TIMESTAMP_CHANGED
        if (clip.itemCount != 1) return SharedImageCheck.WRONG_ITEM_COUNT
        val item = clip.getItemAt(0)
        if (item.uri != uri) return SharedImageCheck.ITEM_URI_CHANGED
        if (item.text != null || item.htmlText != null || item.intent != null) return SharedImageCheck.MIXED_CONTENT
        val description = clip.description
        if (description.timestamp != expectedTimestamp) return SharedImageCheck.TIMESTAMP_CHANGED
        val matches = (0 until description.mimeTypeCount).any {
            val mime = normalizeMime(description.getMimeType(it))
            mime == sharedImageMime && ClipboardImageStore.extensionForMime(mime) != null
        }
        return if (matches) SharedImageCheck.MATCH else SharedImageCheck.MIME_CHANGED
    }

    internal fun verifySharedImage(uri: Uri, expectedTimestamp: Long): SharedImageCheck {
        if (uri != sharedImageUri) return SharedImageCheck.LOCAL_URI_CHANGED
        if (expectedTimestamp <= 0 || expectedTimestamp != sharedImageTimestamp) {
            return SharedImageCheck.LOCAL_TIMESTAMP_CHANGED
        }
        return try {
            val clip = androidClipboardManager.primaryClip ?: return SharedImageCheck.CLIP_UNAVAILABLE
            checkSharedClip(clip, uri, expectedTimestamp)
        } catch (e: CancellationException) {
            throw e
        } catch (_: SecurityException) {
            SharedImageCheck.SECURITY_ERROR
        } catch (_: Exception) {
            SharedImageCheck.OTHER_ERROR
        }
    }

    internal fun isCurrentSharedImage(uri: Uri, expectedTimestamp: Long): Boolean =
        verifySharedImage(uri, expectedTimestamp) == SharedImageCheck.MATCH

    fun getCurrentClipboardText(): String? {
        val clipData = androidClipboardManager.primaryClip
        return if (clipData != null && clipData.itemCount > 0) {
            clipData.getItemAt(0).text?.toString()
        } else null
    }

    fun markConsumed(text: String) {
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        scope.launch { dao.findByText(text)?.let { dao.markConsumed(it.id, now) } }
    }

    fun markConsumedById(id: Long) {
        val now = System.currentTimeMillis()
        scope.launch { dao.markConsumed(id, now) }
    }

    internal fun dismissRow(dismissal: ClipboardRow.Dismissal) {
        prefs.edit().putLong(ROW_DISMISSED, dismissal.at)
            .putLong(ROW_MEDIA_ID, dismissal.mediaId).apply()
    }

    internal fun rowDismissal() = ClipboardRow.Dismissal(
        prefs.getLong(ROW_DISMISSED, 0L), prefs.getLong(ROW_MEDIA_ID, 0L)
    )

    /** 图片条目的绝对文件（不存在返回 null）——点选回写/直插用。 */
    fun imageFileOf(item: ClipboardItem): File? {
        if (!item.isImage || item.imagePath.isEmpty()) return null
        val file = imageStore.absoluteFile(item.imagePath)
        return if (file.exists()) file else null
    }

    /**
     * 图片占用快照（剪贴板设置页展示"已用空间"）。
     * @param count 图片条目数
     * @param bytes 条目登记的原始字节合计（用于与容量上限对比）
     * @param fileBytes 图片目录实际占用（含残留，用于展示清理效果）
     */
    suspend fun imageUsage(): ImageUsage = imageMutex.withLock {
        ImageUsage(
            count = dao.countImages(),
            bytes = dao.totalImageBytes(),
            fileBytes = imageStore.usedBytes(),
        )
    }

    /**
     * 导出快照：全部剪贴板条目（不含快捷发送），顺序与界面一致
     * （置顶在前，其余按时间倒序）。设置页「导出剪贴板」用。
     */
    suspend fun exportSnapshot(): List<ClipboardItem> = dao.allClipboardOnce()
        .sortedWith(compareByDescending<ClipboardEntry> { it.isPinned }.thenByDescending { it.timestamp }.thenByDescending { it.id })
        .map { it.toClipboardItem() }

    /**
     * 是否有**可导出**的图片（图片行存在且文件仍在）——决定「导出剪贴板」是 txt 还是 zip。
     * 只看行数会与导出结果不一致（行在、文件已丢的图片导出时会被跳过）。
     */
    suspend fun hasExportableImages(): Boolean =
        dao.allImages().any { it.imagePath.isNotEmpty() && imageStore.absoluteFile(it.imagePath).exists() }

    /**
     * 导入文本条目（设置页「导入剪贴板」）。
     *
     * 同一文本已存在时只更新时间戳与置顶（不产生重复行），导入的文件顺序由调用方
     * 通过递减的 [ClipboardImportItem.timestamp] 还原。
     *
     * @return 实际写入（新增或更新）的条目数
     */
    suspend fun importTextEntries(items: List<ClipboardImportItem>): Int {
        var written = 0
        for (item in items) {
            if (item.text.isBlank()) continue
            val existing = dao.findByText(item.text)
            if (existing != null) {
                dao.updateTimestamp(existing.id, item.timestamp)
                if (item.pinned && !existing.isPinned) dao.updatePinned(existing.id, true)
            } else {
                dao.insert(
                    ClipboardEntry(
                        text = item.text,
                        timestamp = item.timestamp,
                        isPinned = item.pinned,
                    )
                )
            }
            written++
        }
        if (written > 0) {
            Log.d(TAG, "Imported $written clipboard text entries")
            enforceItemLimit()
            purgeExpired()
        }
        return written
    }

    /**
     * 把图片写入系统剪贴板。
     *
     * @param imagePath 图片文件绝对路径
     * @param label ClipData 标签（默认沿用 Emoji 路径的 emoji_image）
     * @param shareCacheCopy true（Emoji 原行为）：先复制到 `cacheDir/emoji_cache` 再共享，
     *   避免把插件资源/临时文件直接暴露；false（剪贴板图片）：直接共享 `files/clipboard_images`
     *   原文件，配合淘汰保护集保证粘贴方读取期间文件不被回收。
     */
    fun copyImageToSystemClipboard(
        imagePath: String,
        label: String = "emoji_image",
        shareCacheCopy: Boolean = true,
    ): Boolean {
        return try {
            val imageFile = File(imagePath)
            if (!imageFile.exists()) {
                Log.e(TAG, "Image file not found: $imagePath")
                return false
            }

            val sharedFile = if (shareCacheCopy) {
                val cacheDir = File(context.cacheDir, "emoji_cache")
                if (!cacheDir.exists()) {
                    cacheDir.mkdirs()
                }
                val cacheFile = File(cacheDir, imageFile.name)
                FileInputStream(imageFile).use { input ->
                    cacheFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                cacheFile
            } else {
                imageFile
            }

            val uri = getContentUriForImage(sharedFile, imageFile) ?: return false

            val clip = ClipData.newUri(context.contentResolver, label, uri)
            androidClipboardManager.setPrimaryClip(clip)

            // 只有共享原文件（files/clipboard_images）时才需要淘汰保护；
            // cache 副本不受图片配额约束，无需保护
            selfClipboardImagePath = if (shareCacheCopy) {
                null
            } else {
                ClipboardImageStore.relativePathOf(context.filesDir, sharedFile)
            }

            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to copy image to clipboard", e)
            false
        }
    }

    private var dragImage: Pair<ClipboardItem, PreparedImage>? = null

    /** 按住期间在后台准备，系统请求开始拖拽时只取已就绪的副本。 */
    internal suspend fun prepareDragImage(item: ClipboardItem) {
        val source = item.mediaUri ?: return
        finishDragImage(started = false)
        if (item.sizeBytes > ClipboardImageStore.MAX_IMAGE_BYTES) return
        var prepared: PreparedImage? = null
        try {
            val uri = Uri.parse(source)
            withContext(Dispatchers.IO) {
                prepared = imageShareStore.prepare(uri, item.mimeType, null)
            }
            val image = prepared ?: return
            if (image.uri != null) {
                dragImage = item to image
                prepared = null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 无法读取时仍可打开长按菜单。
        } finally {
            prepared?.file?.let { discardDragFile(it) }
        }
    }

    private fun discardDragFile(file: File) {
        scope.launch(Dispatchers.IO) { file.delete() }
    }

    internal fun finishDragImage(started: Boolean, item: ClipboardItem? = null) {
        val current = dragImage ?: return
        if (item != null && current.first != item) return
        dragImage = null
        if (!started) current.second.file?.let { discardDragFile(it) }
    }

    /**
     * 拖拽发送用：图片的可共享 content URI。
     * 相册只用按住期间准备好的副本，本地历史图片直接共享。取不到则回退长按菜单。
     */
    fun dragImageUri(item: ClipboardItem): Uri? {
        if (item.mediaUri != null) return dragImage?.takeIf { it.first == item }?.second?.uri
        val file = imageFileOf(item) ?: return null
        try {
            return fileProviderUri(file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Log.w(TAG, "FileProvider unavailable for drag")
        }
        return null
    }

    /**
     * 生成图片 content URI（复制到系统剪贴板 / Emoji 共享）：FileProvider 优先，
     * 抛错时降级 [MediaBridge] 中转（不写相册）。
     *
     * @param sharedFile 共享给外部的文件（FileProvider 用）
     * @param sourceFile 原始图片文件（中转与 MIME 推断用）
     */
    private fun getContentUriForImage(sharedFile: File, sourceFile: File = sharedFile): Uri? {
        try {
            return fileProviderUri(sharedFile)
        } catch (e: Exception) {
            Log.w(TAG, "FileProvider getUriForFile failed, falling back to MediaStore bridge", e)
        }
        val mime = ClipboardImageStore.mimeForExtension(sourceFile.extension) ?: "image/jpeg"
        return MediaBridge.insert(context, sourceFile, mime)
    }

    /** FileProvider URI（`files-path` 已覆盖 `files/clipboard_images` 与 `cache/emoji_cache`）。 */
    private fun fileProviderUri(file: File): Uri = FileProvider.getUriForFile(
        context,
        "${context.packageName}.fileprovider",
        file,
    )
}
