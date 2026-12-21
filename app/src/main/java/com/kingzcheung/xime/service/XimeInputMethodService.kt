package com.kingzcheung.xime.service

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.database.ContentObserver
import android.provider.Settings
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height

import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.kingzcheung.xime.ui.theme.keyboardTopSoftEdge
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.ui.keyboard.LocalStretchFactor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kingzcheung.xime.ui.keyboard.FloatingCardGeometry
import com.kingzcheung.xime.ui.keyboard.FloatingExitGlow
import com.kingzcheung.xime.ui.keyboard.KeyboardResizeOverlay
import com.kingzcheung.xime.ui.keyboard.KeyboardResizeBounds
import com.kingzcheung.xime.ui.keyboard.KeyboardHostFit
import com.kingzcheung.xime.ui.keyboard.HardwareKeyboardCandidateBar
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.asCoroutineDispatcher
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kingzcheung.xime.MainActivity
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.association.CommitOrigin
import com.kingzcheung.xime.association.isSentenceEnd
import com.kingzcheung.xime.keyboard.SmartQuoteCycle
import com.kingzcheung.xime.ui.keyboard.KeyboardCallbacks
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.viewmodel.KeyboardUiState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import com.kingzcheung.xime.association.AssociationService
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.clipboard.ClipboardRow
import com.kingzcheung.xime.clipboard.ClipboardLinkExtractor
import com.kingzcheung.xime.clipboard.ImageTraceDetail
import com.kingzcheung.xime.clipboard.RecentMediaCollector
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import com.kingzcheung.xime.clipboard.sync.ClipboardSyncBridge
import com.kingzcheung.xime.clipboard.sync.objstore.ClipboardObjectStoreSync
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.clipboard.sync.objstore.ObjectStorageSyncCoordinator
import com.kingzcheung.xime.clipboard.sync.P2pClipboardPlugin
import com.kingzcheung.xime.p2p.P2pSyncController
import com.kingzcheung.xime.plugin.ActivePluginSelection
import com.kingzcheung.xime.plugin.ExtensionManager
import com.kingzcheung.xime.plugin.core.api.ToolPlugin
import com.kingzcheung.xime.plugin.core.api.ToolResult
import com.kingzcheung.xime.plugin.core.js.PluginEvent
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.speech.AsrBackendFactory
import com.kingzcheung.xime.speech.RecognitionState
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.rime.T9InputController
import com.kingzcheung.xime.rime.buildT9DisplayState
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.resolveRimeCandidateIndex

import com.kingzcheung.xime.correction.CorrectionPriors
import com.kingzcheung.xime.correction.KeyTapLogger
import com.kingzcheung.xime.settings.AppLocale
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SyncManager
import com.kingzcheung.xime.settings.UserDictMigration
import com.kingzcheung.xime.settings.WubiSchemas
import com.kingzcheung.xime.ui.keyboard.KeyboardView
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.ui.keyboard.isHandwritingSchema
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.keyboardBackground
import kotlin.math.abs
import kotlin.math.roundToInt
import com.kingzcheung.xime.settings.KeysConfigHelper
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.util.FileLogger
import com.kingzcheung.xime.util.PreeditMergeHelper
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.clipboard.SharedImageCheck
import com.kingzcheung.xime.keyboard.ActionExecutor
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.ToolbarButtonItem
import com.kingzcheung.xime.plugin.core.api.PluginResultItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import android.os.Bundle
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.core.view.updateLayoutParams
import java.io.File
import java.io.FileInputStream

object QuickSendFormEditTextHolder {
    @Volatile var editText: android.widget.EditText? = null
}

/** 快捷发送表单的触发编码输入框 holder（与内容输入框独立）。 */
object QuickSendFormCodeEditTextHolder {
    @Volatile var editText: android.widget.EditText? = null
}

/** 通用工具面板输入框 holder（与快捷发送独立，避免互相覆盖）。 */
object ToolPanelEditTextHolder {
    /** 当前聚焦的输入框（软/硬按键路由目标；主输入框与控件行字段共用，谁聚焦指向谁）。 */
    @Volatile var editText: android.widget.EditText? = null

    /** 主输入框（预填与生成取词的锚点；控件行字段聚焦时与 editText 不同）。 */
    var main: android.widget.EditText? = null

    /** 用户是否手动编辑过主输入框：true 后宿主不再回填 prefill（防覆盖用户正在输入的内容）。 */
    var userEdited: Boolean = false

    /** 宿主程序化写入输入框期间的抑制标志：写入不标记 userEdited。 */
    var applyingProgrammatically: Boolean = false
}

/**
 * T9 九键 partial commit 段：右选部分提交时累积的（文本, 拼音）对。
 * 文本用于 preedit 拼接与上屏，拼音用于用户词典调频/回滚，两者同源同步维护。
 */
data class T9PartialSegment(val text: String, val pinyin: String)

class XimeInputMethodService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner, ActionExecutor {

    override fun attachBaseContext(newBase: Context) {
        // 键盘与设置页共用同一语言（zh-MO 归一化到 zh-HK）
        localeBaseContext = newBase
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    /** 语言覆盖前的原始 Context，用于切换语言后重建 Compose 资源。 */
    private var localeBaseContext: Context? = null

    /** 按当前语言重新包装 Context（语言切换后 Compose 需要新资源）。 */
    private fun localizedContext(): Context = AppLocale.wrap(localeBaseContext ?: this)

    private var lastLocales: android.os.LocaleList = android.os.LocaleList.getDefault()

    companion object {
        internal const val TAG = "XimeInputMethodService"
        /** 留在输入框里的行内拼音，超过这个时间回来也不删（BRO-518）。 */
        private const val ORPHAN_INLINE_TTL_MS = 10 * 60 * 1000L
        private const val ORPHAN_INLINE_MAX = 4
        private const val DARK_MODE_LIGHT = 0
        private const val DARK_MODE_DARK = 1
        private const val DARK_MODE_SYSTEM = 2
        private const val HARDWARE_CANDIDATE_BAR_HEIGHT = 72
        internal const val SAFE_TEXT_LIMIT = 262144

        /**
         * 撤回快照 / 落点校验读取输入框的窗口（code unit，2026-10-02）。
         * 足够覆盖单次删除会话（长按连删），避免按 [SAFE_TEXT_LIMIT] 整段读取时
         * 每次手势都拷贝几百 KB 字符串。
         */
        internal const val UNDO_TEXT_WINDOW = 4096

        /** 上滑清空结果提示在候选栏停留的时间（BRO-509）。 */
        private const val CLEAR_NOTICE_MS = 3000L

        /**
         * 滑动排序取的前文字数。
         *
         * gram 的 collocation_max_length 默认 5，n-gram 最长也就看 5 个字，
         * 取 8 已足够覆盖所有可命中的上下文，再多只是白读字符串。
         */
        internal const val GLIDE_CONTEXT_CHARS = 8

        /** 面板 loading 延迟显示阈值：此时间内完成的动作不显示进度条（面板高度也不变，防闪烁）。 */
        private const val TOOL_PANEL_LOADING_SHOW_DELAY_MS = 250L
    }

    /** release 构建不输出调试日志，减少 logcat 写入开销。 */
    private fun debugLog(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.d(TAG, msg)
        }
    }

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    internal val rimeEngine = RimeEngine.getInstance()
    
    internal lateinit var clipboardManager: ClipboardManager

    internal var clipboardSyncBridge: ClipboardSyncBridge? = null

    /** 内置对象存储剪切板同步引擎（与插件桥互斥）。 */
    internal var clipboardObjectStoreSync: com.kingzcheung.xime.clipboard.sync.objstore.ClipboardObjectStoreSync? = null
    /** 局域网直连的 2 秒拉取循环（插件通道不跑这个循环）。 */
    private var p2pPullJob: Job? = null
    
    internal lateinit var keyboardContainer: VoiceKeyboardContainer
    
    internal val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal val keyProcessingDispatcher = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "key-process").also { it.isDaemon = true }
    }.asCoroutineDispatcher()
    
    internal val keyJobs = Channel<Job>(Channel.UNLIMITED)
    internal val uiEventChannel = Channel<suspend () -> Unit>(Channel.CONFLATED)

    init {
        serviceScope.launch {
            keyJobs.consumeEach { job ->
                try {
                    // 中英待设目标（之前锁被占没设进引擎的）在这个键执行前补上：按键线程持锁设置并回读（BRO-493）。
                    // 没有待设时只读一个 volatile，不切线程、不碰引擎
                    if (asciiModeController.engineSync.hasPending) {
                        withContext(keyProcessingDispatcher) { asciiModeController.syncBeforeKey() }
                    }
                    job.join()
                } catch (e: CancellationException) {
                    // 服务销毁时正常取消：必须继续向上抛出，否则消费者会吞掉取消信号
                    throw e
                } catch (e: Throwable) {
                    // 单个按键任务失败不能让消费者协程退出，否则后续按键/候选点选会永久堆积失效
                    FileLogger.e(TAG, "key job failed, keep consuming", e)
                }
            }
        }
        serviceScope.launch(Dispatchers.Main) {
            uiEventChannel.consumeEach { work -> work() }
        }
    }
    
    internal val mainHandler = Handler(Looper.getMainLooper())
    
    internal val uiState = mutableStateOf(InputUIState())
    /** 悬浮键盘拖到底部"松手切换非悬浮"的提示态：拖动回调边沿写入（进入时震动一次），
     *  松手在 onFloatingKeyboardDragEnd 消费；底部光效（FloatingExitGlow）按它显隐 */
    internal val floatingExitHintState = mutableStateOf(false)
    internal val candidateState = mutableStateOf(CandidateState())
    private val clipboardItemsState = mutableStateOf<List<com.kingzcheung.xime.clipboard.ClipboardItem>>(emptyList())
    private val voiceAmplitudeState = mutableFloatStateOf(0f)
    private val voiceSpectrumState = mutableStateOf(FloatArray(16))
    private val quickSendItemsState = mutableStateOf<List<com.kingzcheung.xime.clipboard.ClipboardItem>>(emptyList())
    internal val recentClipboardItemsState = mutableStateOf<List<com.kingzcheung.xime.clipboard.ClipboardItem>>(emptyList())


    private val bottomInsetPxState = mutableStateOf(0)
    /** 左右 inset（px）：手机上键盘内容避让挖孔/横屏导航栏，平板不做避让（候选栏按钮靠边）。 */
    private val horizontalInsetPxState = mutableStateOf(0 to 0)
    /**
     * 宿主承载区（`android.R.id.inputArea`）实测高度 px；0 = 尚未测得。
     *
     * 手机/平板上它等于整屏高度，键盘恒装得下；独立 IME 面板（如 Horizon OS）
     * 只给键盘一段区域，而 `configuration` 上报的屏高是整块虚拟屏，
     * 键盘高度必须按这个实测值夹取（见 [KeyboardHostFit]）。
     */
    private val hostAreaHeightPxState = mutableStateOf(0)
    private val hostAreaLayoutListener =
        View.OnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != hostAreaHeightPxState.value) {
                hostAreaHeightPxState.value = h
                // 承载区比键盘还小（独立 IME 面板）：上次会话留下的浮动键盘无处安放，
                // 直接退回停靠态，否则用户找不到退出悬浮的入口（入口已隐藏）
                if (uiState.value.isFloatingMode && isHostConstrained()) {
                    schemaController.toggleFloatingMode(false)
                }
            }
        }
    private var hostAreaView: View? = null
    private var hasHardwareKeyboard = false
    /** 物理 Shift 按下到抬起之间是否有其他按键（组合输入大写等），抬起时据此决定是否切换中英文。 */
    private var shiftComboDetected = false
    /** 当前输入框是否受限（密码/终端/NO_SUGGESTIONS，见 EditorInfoClassifier）。
     *  主线程写（onStartInput）、key-processing 线程读（英文联想短路），volatile 保证可见性。 */
    @Volatile
    private var editorRestricted: Boolean = false
    /** 秘密输入框（密码/TYPE_NULL）：英文联想与回删替换的统一禁用线 */
    @Volatile private var editorSecret: Boolean = false
    /** 上一次空格字符上屏的时间（uptimeMillis）；0 = 没有可连按的空格。 */
    @Volatile
    internal var lastSpaceCommitAt: Long = 0L

    internal var isTrackingVoiceButtons = false
    internal var voiceRecordingStarted = false
    private var pendingVoiceAction: (() -> Unit)? = null
    internal var composeViewRef: View? = null
    internal var lastClearedText: String = ""
    internal var lastUndoAnchorText: String? = null
    private val editorUndoHistory = EditorUndoHistory()
    @Volatile internal var editorUndoSession = 0L
        private set

    // 随按键协程跨线程传递，主线程上的其它同步操作不会继承排队中的目标。
    internal val queuedEditor = ThreadLocal<EditorTarget>()

    @Volatile private var focusGeneration = 0L

    internal fun editorFocusChanged() {
        focusGeneration++
        englishCorrection.reset()
    }

    private fun liveEditor(learning: Boolean): EditorTarget {
        val state = uiState.value
        val search = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        val (kind, box) = when {
            state.showQuickSendForm && state.quickSendCodeFocused ->
                EditorKind.QUICK_CODE to QuickSendFormCodeEditTextHolder.editText
            state.showQuickSendForm -> EditorKind.QUICK_TEXT to QuickSendFormEditTextHolder.editText
            state.toolPanelInputFocused -> EditorKind.TOOL to ToolPanelEditTextHolder.editText
            state.showEmojiPanel && search.searchMode -> EditorKind.EMOJI to null
            else -> EditorKind.HOST to null
        }
        return EditorTarget(editorUndoSession, currentInputConnection, currentInputEditorInfo?.packageName,
            learning, kind, box, focusGeneration, search.generation.takeIf { kind == EditorKind.EMOJI })
    }

    internal fun captureEditor() = queuedEditor.get() ?: liveEditor(learningAllowed())

    internal fun isCurrent(target: EditorTarget) = target.matches(liveEditor(false))

    internal fun learningAllowed() = com.kingzcheung.xime.settings.PrivacyInput.permitsLearning(
        SettingsPreferences.isPrivacyInputEnabled(this), editorSecret, editorRestricted,
        currentInputEditorInfo?.imeOptions, currentInputEditorInfo?.inputType,
    )

    internal fun canLearn(target: EditorTarget) = isCurrent(target) && target.permits(learningAllowed())

    internal fun captureLearningPermit(): () -> Boolean {
        val target = captureEditor()
        return { canLearn(target) }
    }

    internal var editorSelectionStart = -1
        private set
    internal var editorSelectionEnd = -1
        private set

    internal fun hasImagePasteComposition(): Boolean {
        val state = candidateState.value
        return editorComposingStart >= 0 || inputBoxComposingActive || t9PartialSegments.isNotEmpty() ||
            state.isComposing || state.inputText.isNotEmpty() || state.preeditText.isNotEmpty() ||
            state.pendingEnglishText.isNotEmpty()
    }

    private var applyingEditorUndo = false
    private var deleteSessionActive = false
    internal val deletingText get() = deleteSessionActive
    private var deleteSessionBeforeText = ""
    private var deleteSessionBeforeCode = ""
    private var deleteSessionSnapshot: EditorSnapshot? = null
    private var deleteSessionId = 0L
    private var deleteRequestCount = 0
    private var deleteLongPress = false
    private var deletePressDownAt = 0L

    private val smartQuoteCycle = SmartQuoteCycle()
    private val smartSingleQuoteCycle = SmartQuoteCycle(left = "‘", right = "’")

    /** 系统夜间模式快照：不依赖 IME 窗口是否收到 onConfigurationChanged。 */
    private val systemDarkState = mutableStateOf(false)
    private val uiNightModeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshSystemDarkMode()
        }
    }

    /** 累积的 partial commit 段列表（多段选词场景下逐段追加，文本+拼音同源，供调频/回滚） */
    internal val t9PartialSegments = mutableListOf<T9PartialSegment>()
    /**
     * 组合态编码编辑光标（raw input 字符偏移，-1 = 位于末尾/非编辑态）。
     * 仅全键盘（非 T9）使用：滑动移动此位置，退格/字母键在编辑态由宿主直接改
     * 编码串后 setInput 整串重建——librime caret 恒在编码末尾，候选始终针对
     * 整个编码转换，编辑位置只影响插入/删除点。
     * 主线程（滑动）写、key-processing 线程（编辑拦截）读写，人手操作天然串行。
     */
    @Volatile
    internal var editingCaretPos: Int = -1
    /** 编辑态建立时的编码快照：displayCaretOffset 比对检测非编辑路径的编码变化
     *  （Shift+字母清组合、选词、外部清空等），不一致即复位编辑态（失同步自愈）。 */
    @Volatile
    internal var editingCaretInput: String = ""
    /** 键盘回调引用，用于在 RIME selectCandidate 前同步通知 T9 控制器 */
    internal var keyboardCallbacks: KeyboardCallbacks? = null
    internal var isChineseMode = true
    private var imageHintBounds: android.graphics.Rect? = null
        set(value) {
            if (field == value) return
            field = value
            window.window?.decorView?.requestLayout()
        }

    /** 悬浮卡片实测矩形（窗口坐标，px）：FloatingKeyboardContainer 布局后回传，
     *  触摸区（onComputeInsets）的唯一真源；null = 尚未实测（走 FloatingCardGeometry 兜底） */
    internal var floatingCardBounds: FloatingCardGeometry.CardBounds? = null
    /** 悬浮卡片实测高（dp）；0 = 尚未实测（拖动钳制此时用 FloatingCardGeometry 兜底） */
    internal var currentFloatingCardHeightDp: Int = 0
    internal var previousSchemaId: String = ""
    
    internal val calculatorEngine = com.kingzcheung.xime.calculator.CalculatorEngine()

    private val _viewModelStore = ViewModelStore()
    override val viewModelStore: ViewModelStore get() = _viewModelStore

    internal val keyboardViewModel: KeyboardViewModel by lazy {
        ViewModelProvider(
            _viewModelStore,
            androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory(applicationContext as android.app.Application)
        ).get(KeyboardViewModel::class.java)
    }

    /** 候选展开页自动收起：一次选词结束（候选与联想均空）后收起并恢复键盘 UI。
     *  选词过程中仍有候选/联想时保持展开，避免选一个字就中断长候选选择。 */
    internal fun maybeCollapseCandidatePage() {
        val cs = candidateState.value
        if (com.kingzcheung.xime.ui.keyboard.CandidatePageRules.shouldAutoCollapse(
                keyboardViewModel.candidatePageExpanded.value,
                cs.candidates.size,
                cs.associationCandidates.size,
            )
        ) {
            keyboardViewModel.setCandidatePageExpanded(false)
        }
    }

    /** 刷新展开页的跨页全量候选；非展开态清空以省内存。编码变化与展开动作时调用 */
    /**
     * 滑动输入整句候选投影：写入候选栏但**不提交**，等待用户确认。
     * 编码区显示首选候选对应的原码，便于用户看到并编辑。
     */
    internal var glidePreviewActive = false
        private set

    /** 由键盘层创建 controller 后注入。 */
    internal var glideSessionReset: () -> Unit = {}

    /** 最近一次滑动候选对应的采集轨迹 id（键盘层注入；未开启采集时为空串）。 */
    internal var glideLastTraceId: () -> String = { "" }

    /**
     * 滑动排序用的编辑器前文（最近若干字）。
     *
     * gram 是**条件**概率：不带前文时所有候选都落到 non_collocation_penalty，
     * 等于退化成无条件词频，"在/再""他/她"这类同音选择就只剩词频可依。
     * 键盘层在滑动开始时通过这个钩子取一次即可（结果缓存到本次手势）。
     */
    internal var glidePrecedingText: () -> String = {
        runCatching { readTextBeforeCursorWindowed().orEmpty().takeLast(GLIDE_CONTEXT_CHARS) }
            .getOrDefault("")
    }

    /**
     * 显示底部工具按钮所需的「真实底部留白」下限（dp）。
     *
     * 键盘完全贴底（无系统导航栏/手势条留白）时按钮会叠到功能键上，挡住打字。
     * 因此定一个标准：键盘底边到屏幕底边至少留出这么多真实空间才显示按钮，
     * 不够就整块隐藏——宁可没有按钮，也不能挡键盘。
     *
     * 24dp 的取法：按钮直径按留白的 72% 自适应，24dp 时约 17dp，
     * 是图标还能辨认、且不会压到下一行功能键的最小值。
     */
    private val BOTTOM_BAR_MIN_GAP_DP = 24

    /** 底部工具条占用的留白带高度（dp）：实测全面屏手势下约 49dp，取 44 留余量。 */
    private val BOTTOM_BAR_BAND_DP = 56

    /**
     * 自身写入（上屏/删除）后的静默窗口：这期间回报的光标位移是宿主对写入的回应，
     * 不是用户移动光标，不能据此退出联想（否则刚算出的联想会被立刻撤掉）。
     */
    private val SELF_WRITE_QUIET_MS = 200L

    /**
     * 单手模式的「调整键盘大小」：进入和常规调节层同一个界面，只是落盘目标不同——
     * 确认后写入单手专用高度/宽度，不动横屏/竖屏的常规尺寸。
     */
    internal fun startOneHandedResize() {
        val screenW = resources.configuration.screenWidthDp
        val mode = uiState.value.oneHandedMode
        if (mode == com.kingzcheung.xime.settings.OneHandedMode.OFF) return
        val width = uiState.value.oneHandedWidthDp.takeIf { it > 0 }
            ?: (screenW * com.kingzcheung.xime.settings.OneHandedMode.WIDTH_RATIO).toInt()
        val gap = com.kingzcheung.xime.settings.OneHandedMode.gapDpForWidth(screenW, width)
        val height = uiState.value.oneHandedHeightDp.takeIf { it > 0 } ?: uiState.value.keyboardHeightDp
        val onLeft = com.kingzcheung.xime.settings.OneHandedMode.isKeyboardOnLeft(mode)
        FileLogger.i(TAG, "startOneHandedResize: width=$width height=$height onLeft=$onLeft")
        uiState.value = uiState.value.copy(
            showKeyboardResize = true,
            oneHandedResize = true,
            resizePreviewHeightDp = height,
            resizePreviewMarginStartDp = if (onLeft) 0 else gap,
            resizePreviewMarginEndDp = if (onLeft) gap else 0,
        )
    }

    /**
     * 工具栏「隐私输入」：一次开关同时停掉用户词库学习与联想记录。
     *
     * 文案说明"不学习"而不是"不记录"——已有词库/学习数据不会被删，只是不再新增。
     */
    internal fun togglePrivacyInput() {
        val enabled = !SettingsPreferences.isPrivacyInputEnabled(this)
        com.kingzcheung.xime.settings.PrivacyInput.setEnabled(this, enabled)
        if (uiState.value.privacyInputEnabled != enabled) {
            uiState.value = uiState.value.copy(privacyInputEnabled = enabled)
        }
        android.widget.Toast.makeText(
            this,
            tr(if (enabled) R.string.s_yinsishuru_kaiqi else R.string.s_yinsishuru_guanbi),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    /** 工具栏面板的「单手模式」按钮：关闭时进入（默认靠右），已开启时退出。 */
    internal fun toggleOneHandedMode() {
        val current = SettingsPreferences.getOneHandedMode(this)
        FileLogger.i(TAG, "toggleOneHandedMode: current=" + current)
        setOneHandedMode(
            if (current == com.kingzcheung.xime.settings.OneHandedMode.OFF) {
                com.kingzcheung.xime.settings.OneHandedMode.DEFAULT_SIDE
            } else {
                com.kingzcheung.xime.settings.OneHandedMode.OFF
            }
        )
    }

    /** 浏览时用表情面板替换键盘，搜索时再展开键盘。 */
    internal fun openEmojiPanel() {
        // 已展开时同一个入口即收起：工具栏/表情键/命令三处共用，重复点按不会卡在展开态
        if (uiState.value.showEmojiPanel) {
            closeEmojiPanel()
            return
        }
        if (uiState.value.showQuickSendForm) {
            editorFocusChanged()
            uiState.value = uiState.value.copy(
                showQuickSendForm = false,
                quickSendFormFocused = false,
                quickSendCodeFocused = false,
            )
        }
        closeToolPanel()
        // 打开面板前清掉未上屏的拼音/英文，避免旧组合混进宿主输入框
        englishCorrection.reset()
        val pending = candidateState.value
        if (pending.isComposing || pending.inputText.isNotEmpty() || pending.pendingEnglishText.isNotEmpty()) {
            rimeEngine.clearComposition()
            endComposingInputBox()
            candidateState.value = candidateState.value.copy(
                inputText = "",
                preeditText = "",
                pendingEnglishText = "",
                candidates = emptyList(),
                candidateComments = emptyList(),
                associationCandidates = emptyList(),
                isComposing = false,
                candidateActions = emptyList(),
            )
        }
        com.kingzcheung.xime.ui.emoji.EmojiSearchInput.open()
        uiState.value = uiState.value.copy(showEmojiPanel = true)
    }

    /** 关闭表情面板；容器高度随之还原，IME inset 回到键盘高度。 */
    internal fun closeEmojiPanel() {
        if (!uiState.value.showEmojiPanel) return
        val search = com.kingzcheung.xime.ui.emoji.EmojiSearchInput
        val wasSearching = search.searchMode
        search.reset()
        uiState.value = uiState.value.copy(showEmojiPanel = false)
        if (wasSearching) keyRouter.discardEmojiSearchComposition()
    }

    /** 切换单手模式（[com.kingzcheung.xime.settings.OneHandedMode]：0 关闭 / 1 左手 / 2 右手）。 */
    internal fun setOneHandedMode(mode: Int) {
        SettingsPreferences.setOneHandedMode(this, mode)
        if (uiState.value.oneHandedMode != mode) {
            uiState.value = uiState.value.copy(oneHandedMode = mode)
        }
    }

    /** 底部工具条按钮动作分发。 */
    internal fun onBottomBarAction(action: com.kingzcheung.xime.settings.BottomBarAction) {
        when (action) {
            com.kingzcheung.xime.settings.BottomBarAction.SWITCH_IME -> {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                @Suppress("DEPRECATION")
                imm.showInputMethodPicker()
            }
            com.kingzcheung.xime.settings.BottomBarAction.SWITCH_LANGUAGE -> {
                // 与主键盘中英切换同一条路径：引擎切换不能在主线程阻塞等待 rimeLock
                CoroutineScope(Dispatchers.IO).launch {
                    asciiModeController.switchAscii(AsciiModeController.Reason.USER_TOGGLE)
                }
            }
            com.kingzcheung.xime.settings.BottomBarAction.SWITCH_SCHEMA -> {
                keyRouter.postRimeJob { schemaController.cycleLanguageKey() }
            }
            com.kingzcheung.xime.settings.BottomBarAction.CLIPBOARD ->
                keyboardViewModel.showOverlay(com.kingzcheung.xime.keyboard.OverlayRoute.Clipboard(0))
            com.kingzcheung.xime.settings.BottomBarAction.QUICK_PHRASE ->
                keyboardViewModel.showOverlay(com.kingzcheung.xime.keyboard.OverlayRoute.Clipboard(1))
            com.kingzcheung.xime.settings.BottomBarAction.EMOJI -> openEmojiPanel()
            com.kingzcheung.xime.settings.BottomBarAction.SETTINGS -> schemaController.openSettings()
            com.kingzcheung.xime.settings.BottomBarAction.HIDE_KEYBOARD -> hideKeyboard()
            com.kingzcheung.xime.settings.BottomBarAction.NONE -> Unit
        }
    }

    /**
     * 用户开始了新的输入动作（敲键）：立刻结束还在跑的滑动解码。
     *
     * 误触滑动时 loading 条会挂一小段时间，这里让任何按键都立即把它收掉，
     * 保证"想打字就能打"，不会被上一次误触的残影拖住。
     */
    internal fun abortGlideDecoding() {
        if (!candidateState.value.isGlideDecoding) return
        candidateState.value = candidateState.value.copy(isGlideDecoding = false)
        glideSessionReset()
    }

    /** 候选确认或放弃后，清理候选预览锁并通知 controller 丢弃旧会话。 */
    internal fun clearGlideSession() {
        glidePreviewActive = false
        candidateState.value = candidateState.value.copy(isGlideDecoding = false)
        glideSessionReset()
    }

    /**
     * 滑动开始：已有未确认候选时保留组合，返回其编码作为追加前缀；
     * 无候选时清空从零开始。只清组合与候选，不动已上屏文本。
     * @return 本次滑动要追加到的编码前缀；无前缀返回空串。
     */
    internal fun beginGlideComposition(): String {
        predictionManager.withdraw(typing = true)
        glidePreviewActive = true
        val state = candidateState.value
        val prefix = if (state.isComposing && state.inputText.isNotEmpty()) state.inputText else ""
        if (prefix.isEmpty()) {
            runCatching { rimeEngine.clearComposition() }
            candidateState.value = state.copy(
                inputText = "",
                preeditText = "",
                candidates = emptyList(),
                candidateComments = emptyList(),
                candidateActions = emptyList(),
                associationCandidates = emptyList(),
                isComposing = false,
                hasNextPage = false,
                hasPrevPage = false,
            )
        }
        return prefix
    }

    /**
     * 抬手后、最终结果确定前：在候选栏底部显示滚动 loading 条。
     *
     * 神经解码要跑模型推理 + 约束 beam，抬手到出结果有明显的几十到几百毫秒，
     * 这段时间候选栏若毫无反馈，用户会以为滑动没被识别。
     */
    internal fun beginGlideDecoding() {
        predictionManager.withdraw(typing = true)
        candidateState.value = candidateState.value.copy(isGlideDecoding = true)
    }

    /** 结果已确定（无论成功与否）：收起 loading 条。 */
    private fun endGlideDecoding() {
        if (!candidateState.value.isGlideDecoding) return
        candidateState.value = candidateState.value.copy(isGlideDecoding = false)
    }

    /** 滑动中只投影组合预览，抬手后才安装主组合与可确认候选。 */
    internal fun previewGlideCandidates(rawInput: String, texts: List<String>) {
        glidePreviewActive = rawInput.isNotEmpty() || texts.isNotEmpty()
        candidateState.value = candidateState.value.copy(
            inputText = rawInput,
            preeditText = rawInput,
            candidates = texts,
            candidateComments = List(texts.size) { "" },
            candidateActions = texts.map { CandidateAction.plugin(it) },
            associationCandidates = emptyList(),
            isComposing = rawInput.isNotEmpty(),
            hasNextPage = false,
            hasPrevPage = false,
        )
    }

    internal fun applyGlideCandidates(rawInput: String, texts: List<String>) {
        glidePreviewActive = false
        endGlideDecoding()
        if (texts.isEmpty()) return
        // 把首选编码装进主组合，使引擎有真实组合态：
        // 这样点选候选会走正常 Rime 选词/学习路径，而不是我们的假 isComposing。
        runCatching { rimeEngine.setInput(rawInput) }
        // 候选优先取引擎真实候选（提交时走 Rime 正常选词，引擎自行清组合）；
        // 引擎拿不到对应文本时才回退到 plugin 直提交，保证不丢候选。
        val engineTexts = rimeEngine.getCandidates().toList()
        val resolved = texts.map { t -> engineTexts.indexOf(t) }
        candidateState.value = candidateState.value.copy(
            candidates = texts,
            candidateComments = List(texts.size) { "" },
            inputText = rawInput,
            preeditText = rawInput,
            isComposing = true,
            hasNextPage = false,
            hasPrevPage = false,
            associationCandidates = emptyList(),
            candidateActions = texts.mapIndexed { i, t ->
                val idx = resolved[i]
                val action = if (idx >= 0) CandidateAction.engine(idx) else CandidateAction.plugin(t)
                action.copy(glideConfirmed = true)
            },
        )
    }

    internal fun refreshExpandedCandidates() {
        if (!keyboardViewModel.candidatePageExpanded.value) {
            if (candidateState.value.expandedCandidates.isNotEmpty()) {
                candidateState.value = candidateState.value.copy(
                    expandedCandidates = emptyList(),
                    expandedActions = emptyList()
                )
            }
            return
        }
        val perfT0 = android.os.SystemClock.elapsedRealtime()
        val state = candidateState.value
        val all = rimeEngine.getAllCandidates().toList()
        val display = correctionSession.display(
            all, emptyList(), state.inputText, !uiState.value.isAsciiMode && state.preeditText.all { it.code < 128 }
        )
        candidateState.value = candidateState.value.copy(
            expandedCandidates = display.candidates,
            expandedActions = display.actions
        )
        android.util.Log.d(
            "CandidatePerf",
            "refreshExpandedCandidates: count=${all.size} cost=${android.os.SystemClock.elapsedRealtime() - perfT0}ms"
        )
    }

    /** 硬件键盘在展开态按 DPAD_DOWN/UP：展开页滚动一屏（经事件流驱动 UI） */
    private fun expandedPageScroll(direction: Int) {
        keyboardViewModel.requestExpandedPageScroll(direction)
    }
    
    internal val correctionSession by lazy { CorrectionMemorySession(this) }
    internal fun resetCorrectionFeedback() = correctionSession.reset()
    internal val predictionManager = PredictionManager(this, serviceScope)
    internal val habitSelectionStart get() = editorSelectionStart
    internal val habitSelectionEnd get() = editorSelectionEnd

    internal fun habitPackage(): String? {
        val info = currentInputEditorInfo ?: return null
        return info.packageName?.takeIf {
            HabitEditorPolicy.allowed(
                it, info.inputType, info.imeOptions, SettingsPreferences.isPrivacyInputEnabled(this),
                SettingsPreferences.isSmartPredictionEnabled(this), editorSecret, editorRestricted,
                isHostEditorTarget() && !uiState.value.showQuickSendForm && uiState.value.toolPanelPluginId.isBlank(),
            )
        }
    }

    internal fun canReadHabitCursor(): Boolean {
        if (!isChineseMode || uiState.value.isAsciiMode) return false
        val cs = candidateState.value
        return editorSelectionStart >= 0 && editorSelectionStart == editorSelectionEnd &&
            editorComposingStart < 0 && !cs.isComposing && cs.inputText.isEmpty() &&
            cs.preeditText.isEmpty() && cs.pendingEnglishText.isEmpty() && !deleteSessionActive
    }

    internal fun canDisplayHabits(): Boolean {
        val state = uiState.value
        val page = keyboardViewModel.page.value
        return HabitEditorPolicy.display(
            candidateState.value, isChineseMode && !state.isAsciiMode && !languageSwitching,
            clipboardRowPending || clipboardRowLoading || !::clipboardManager.isInitialized ||
                clipboardManager.rowLoading.value || RecentMediaCollector.scanning.value,
            !canReadHabitCursor() || state.isDeploying || state.showEmojiPanel || glidePreviewActive ||
                page !is KeyboardPage.Main || page.type == com.kingzcheung.xime.keyboard.MainType.HANDWRITING ||
                keyboardViewModel.candidatePageExpanded.value || !chainedCommit.isEmpty || calculatorEngine.isActive() ||
                inlineSuggestionManager?.suggestions?.isNotEmpty() == true,
        )
    }

    /** 丢弃读取期间发生编辑的英文范围核验。 */
    internal var englishEditVersion = 0L
    internal val typingAnalytics = ImeTypingAnalytics(this)
    internal val englishCorrection = EnglishCorrectionController(this)

    internal fun englishContextAllowed() = !editorSecret && isHostEditorTarget() &&
        EnglishEditorPolicy.classify(currentInputEditorInfo, SettingsPreferences.isPrivacyInputEnabled(this)).suggest

    internal fun englishRangeAllowed() = isHostEditorTarget() && editorComposingStart < 0 && editorComposingEnd < 0 &&
        editorSelectionStart >= 0 &&
        !inputBoxComposingActive && editorSelectionStart == editorSelectionEnd && !candidateState.value.isComposing

    internal fun blocksEnglishPrediction() = clipboardRowPending || candidateState.value.isShowingRecentClipboard ||
        inlineSuggestionManager?.suggestions?.isNotEmpty() == true || uiState.value.showEmojiPanel ||
        !englishRangeAllowed() || calculatorEngine.isActive()

    internal fun isInternalEditorFocused(): Boolean =
        uiState.value.showQuickSendForm || uiState.value.toolPanelInputFocused

    /** 英文纠错写入前登记自身光标位移，免得 onUpdateSelection 当成用户移动光标。 */
    internal fun cancelEnglishSelfWrite(delta: Int) {
        selfWriteCaret.noteWrite(-delta, SystemClock.uptimeMillis())
    }

    internal fun noteEnglishSelfWrite(delta: Int) {
        noteSelfWriteCaretDelta(delta)
    }
    
    internal val voiceRecognitionHandler = VoiceRecognitionHandler(
        context = this,
        onStateChanged = { newState -> uiState.value = newState },
        getState = { uiState.value },
        getInputConnection = { currentInputConnection },
        onVoiceComplete = {
            val action = pendingVoiceAction
            pendingVoiceAction = null
            action?.invoke()

            restoreAfterVoiceFinish()
        },
        onAmplitudeChanged = { amplitude ->
            voiceAmplitudeState.floatValue = amplitude
        },
        onSpectrumChanged = { spectrum ->
            voiceSpectrumState.value = spectrum
        },
        onComposingWritten = { markInputBoxComposing() },
        onVoiceCommitted = { text ->
            com.kingzcheung.xime.stats.TypingStats.onCommit(
                text, isPaste = false, com.kingzcheung.xime.stats.TypingStatsData.Source.VOICE,
            )
        },
    )

    /**
     * 结束语音会话的统一出口：停止预启动并进入收尾——等待引擎最终结果后提交，
     * 超时回退提交部分结果（见 VoiceRecognitionHandler.finishRecognition）。
     * 键盘状态在收尾完成时经 onVoiceComplete → [restoreAfterVoiceFinish] 恢复，
     * 期间语音面板保持"正在识别..."显示，避免用户感知到结果被截断。
     * 幂等：收尾已在进行中时重复调用自动跳过。
     */
    internal fun endVoiceSession() {
        voiceRecognitionHandler.cancelPreStart()
        voiceRecognitionHandler.finishRecognition()
    }

    /**
     * 发送类动作前的语音会话收尾：立即冲刷已识别文本并丢弃迟到结果
     * （见 [VoiceRecognitionHandler.sealPendingForSend]），随后结束会话。
     *
     * 与 [endVoiceSession] 的区别是"不等引擎最终结果"——宿主动作（聊天应用的回车即"发送"）
     * 马上就要执行，等来的最终结果只会落在动作之后，造成输入框内容重复或错位。
     */
    internal fun sealVoiceSessionForSend() {
        voiceRecognitionHandler.sealPendingForSend()
        endVoiceSession()
    }

    /** 语音会话真正完成（最终结果已提交/超时兜底/出错）后恢复键盘状态。幂等。 */
    internal fun restoreAfterVoiceFinish() {
        // 兜底：会话结束的任何路径都确保录音已请求停止（幂等，正常松手路径
        // recordingThread 已置空时直接返回）。UI 状态一旦清零，松手停止链就失效，
        // 这里漏一次 stop 麦克风/引擎连接就会一直后台占用。
        voiceRecognitionHandler.stopRecognition()
        keyboardViewModel.exitVoice()
        isTrackingVoiceButtons = false
        voiceRecordingStarted = false
        voiceAmplitudeState.floatValue = 0f
        uiState.value = uiState.value.copy(
            isVoiceMode = false,
            voiceSticky = false,
            voiceButtonState = VoiceButtonState(),
            voiceRecognitionState = RecognitionState.IDLE,
            voiceRecognizedText = "",
            voiceAmplitude = 0f
        )
    }
    
    private var sharedPrefsListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var clipboardCollectorJob: kotlinx.coroutines.Job? = null
    
    internal val feedbackManager = FeedbackManager(this)

    internal val keyRouter = ImeKeyRouter(this)

    internal val sessionController = ImeSessionController(this)

    internal val schemaController = ImeSchemaController(this)

    /** ascii（中/西文）模式唯一控制入口：切换/会话决策/归位均收敛于此 */
    internal val asciiModeController = AsciiModeController(this)

    internal val textCommit = ImeTextCommit(this)
    
    private val inlineSuggestionManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        InlineSuggestionManager(this)
    } else null
    
    private fun loadDarkModePreference() {
        val isLandscape = resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        val isFloatingMode = SettingsPreferences.isFloatingMode(this, isLandscape)
        val loadedX = SettingsPreferences.getFloatingOffsetX(this, isLandscape)
        val loadedY = SettingsPreferences.getFloatingOffsetY(this, isLandscape)
        val screenW = resources.configuration.screenWidthDp
        val screenH = resources.configuration.screenHeightDp
        val portraitWidth = minOf(screenW, screenH)
        val halfMargin = FloatingCardGeometry.halfMarginDp(
            screenW, portraitWidth, SettingsPreferences.getFloatingWidthPercent(this),
        )
        val effectiveH = if (isFloatingMode) (resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt() - tryGetStatusBarHeightDp(this, window.window) else screenH
        val kbH = FloatingCardGeometry.floatingKeyboardHeightDp(
            SettingsPreferences.getFloatingHeightDp(this),
            SettingsPreferences.getKeyboardHeightDp(this, false),
            effectiveH,
        )
        val cardH = FloatingCardGeometry.fallbackCardHeightDp(kbH, 0)
        val navBarDp = tryGetNavBarHeightDp(this, window.window)
        val physicalH = resources.displayMetrics.heightPixels / resources.displayMetrics.density
        val navBarAlreadyExcluded = (physicalH - screenH) >=
            (navBarDp + tryGetStatusBarHeightDp(this, window.window) - 3)
        val minY = if (isFloatingMode && !navBarAlreadyExcluded) {
            tryGetVisibleNavBarHeightDp(this, window.window)
        } else 0
        val maxY = FloatingCardGeometry.clampOffsetY(Int.MAX_VALUE, minY, effectiveH, cardH)
        val clampedX = loadedX.coerceIn(-halfMargin, halfMargin)
        val clampedY = loadedY.coerceIn(minY, maxY)
        if (clampedX != loadedX || clampedY != loadedY) {
            SettingsPreferences.setFloatingOffsetX(this, clampedX, isLandscape)
            SettingsPreferences.setFloatingOffsetY(this, clampedY, isLandscape)
        }
        // 边距按当前屏宽收紧：横竖屏/折叠屏切换后旧值可能超出上限（键盘会收到负宽）
        val maxMargin = KeyboardResizeBounds.maxHorizontalMarginDp(screenW)
        val darkMode = SettingsPreferences.getDarkMode(this)
        val isDarkNow = when (darkMode) {
            1 -> true
            0 -> false
            else -> systemDarkNow()
        }
        uiState.value = uiState.value.copy(
            darkMode = darkMode,
            themeId = SettingsPreferences.getKeyboardThemeForMode(this, isDarkNow),
            isSttEnabled = SettingsPreferences.isSttEnabled(this@XimeInputMethodService),
            privacyInputEnabled = SettingsPreferences.isPrivacyInputEnabled(this@XimeInputMethodService),
            keyboardHeightDp = SettingsPreferences.getKeyboardHeightDp(this, isLandscape),
            keyboardBottomPaddingDp = SettingsPreferences.getKeyboardBottomPaddingDp(this),
            keyboardFlushBottom = SettingsPreferences.isKeyboardFlushBottom(this),
            keyboardMarginStartDp = SettingsPreferences.getKeyboardMarginStartDp(this, isLandscape)
                .coerceIn(0, maxMargin),
            keyboardMarginEndDp = SettingsPreferences.getKeyboardMarginEndDp(this, isLandscape)
                .coerceIn(0, maxMargin),
            oneHandedMode = SettingsPreferences.getOneHandedMode(this),
            oneHandedHeightDp = SettingsPreferences.getOneHandedHeightDp(this),
            oneHandedWidthDp = SettingsPreferences.getOneHandedWidthDp(this),
            // 调节进行中的预览值同样收紧（旋转/折叠切换后可能超出新屏宽上限）
            resizePreviewMarginStartDp = uiState.value.resizePreviewMarginStartDp.coerceIn(0, maxMargin),
            resizePreviewMarginEndDp = uiState.value.resizePreviewMarginEndDp.coerceIn(0, maxMargin),
            toolbarButtons = SettingsPreferences.getToolbarButtons(this),
            isFloatingMode = isFloatingMode,
            floatingOffsetX = clampedX,
            floatingOffsetY = clampedY,
        )
    }
    
    private fun registerSharedPrefsListener() {
        val prefs = SettingsPreferences.getPrefsPublic(this)
        sharedPrefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when (key) {
                "dark_mode", "keyboard_theme_light", "keyboard_theme_dark" -> {
                    // 自定义配色可能只改了内置主题 id 的缓存内容；主题切换时重载，
                    // 避免 IME 与设置页处于不同进程/时序时继续用旧色板。
                    KeyboardThemes.reload(this)
                    loadDarkModePreference()
                    applyWindowBackground()
                }
                "show_bottom_buttons", "keyboard_height_dp", "keyboard_bottom_padding_dp", "keyboard_flush_bottom" -> {
                    loadDarkModePreference()
                    applyWindowBackground()
                }
                "floating_mode", "floating_mode_landscape" -> {
                    loadDarkModePreference()
                    applyWindowBackground()
                }
                SettingsPreferences.KEY_GLASS_EFFECT, SettingsPreferences.KEY_GLASS_BLUR_MODE -> {
                    mainWindowGlassBlurRequested =
                        SettingsPreferences.getGlassBlurMode(this) == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW
                    loadDarkModePreference()
                    applyWindowBackground()
                    glassBlurRect?.let(::updateGlassBlur)
                    if (isInputViewShown) {
                        setInputView(onCreateInputView())
                    }
                    if (::keyboardContainer.isInitialized) {
                        keyboardContainer.requestApplyInsets()
                        keyboardContainer.post {
                            window.window?.let { win ->
                                if (!mainWindowGlassBlurRequested) mainWindowGlassBlurBounds = null
                                applyKeyboardWindowHeight(win, mainWindowGlassBlurBounds?.height())
                                applyMainWindowGlassBlur(win)
                                win.decorView?.requestApplyInsets()
                            }
                        }
                    }
                }
                "corrector_enabled" -> {
                    if (!SettingsPreferences.isCorrectorEnabled(this)) {
                        correctionSession.reset()
                        CorrectionPriors.enabled = false
                        // 同码 setInput 会复用旧菜单。选项通知只重译未确认段，保留已选前缀。
                        if (uiState.value.currentSchemaId == "rime_ice") {
                            val session = editorUndoSession
                            keyRouter.postRimeJob {
                                if (session == editorUndoSession && !CorrectionPriors.enabled && rimeEngine.getInput().isNotEmpty()) {
                                    rimeEngine.setOption("_xime_correction", false)
                                    withContext(Dispatchers.Main) {
                                        if (session == editorUndoSession) updateUI()
                                    }
                                }
                            }
                        }
                    }
                }
                in SettingsPreferences.EnglishOption.entries.map { it.key } -> englishCorrection.settingsChanged()
                SettingsPreferences.KEY_TYPING_ANALYTICS_ENABLED -> {
                    typingAnalytics.end()
                    typingAnalytics.start(currentInputEditorInfo)
                }
                SettingsPreferences.KEY_PRIVACY_INPUT -> {
                    typingAnalytics.end()
                    englishCorrection.reset()
                    editorUndoSession++
                    typingAnalytics.start(currentInputEditorInfo)
                    resetEditorUndo()
                    clearGlideSession()
                    predictionManager.settingsChanged()
                    // 设置页/工具栏任一处切换后，IME 侧状态与 librime 开关都要跟上
                    com.kingzcheung.xime.settings.PrivacyInput.apply(this@XimeInputMethodService)
                    resetCorrectionSession()
                    uiState.value = uiState.value.copy(
                        privacyInputEnabled = SettingsPreferences.isPrivacyInputEnabled(this@XimeInputMethodService)
                    )
                }
                "stt_enabled" -> {
                    val sttEnabled = SettingsPreferences.isSttEnabled(this@XimeInputMethodService)
                    uiState.value = uiState.value.copy(isSttEnabled = sttEnabled)
                    // 关闭开关时结束进行中的语音会话
                    if (!sttEnabled && (uiState.value.isVoiceMode || voiceRecordingStarted)) {
                        endVoiceSession()
                    }
                }
                SettingsPreferences.KEY_STT_KEEP_ENGINE_ALIVE -> {
                    // 开启时立即预热模型常驻待命（走 AsrSupport.warmup 注册常驻后端）；
                    // 关闭时不主动销毁，:asr 服务端按同步到的设置恢复空闲回收，
                    // 且下一会话开始时 OfflineAsrBackend 会重新同步设置
                    if (SettingsPreferences.isSttKeepEngineAlive(this@XimeInputMethodService)) {
                        Thread { AsrBackendFactory.warmup(this@XimeInputMethodService) }.start()
                    }
                }
                SettingsPreferences.KEY_STT_ENGINE -> {
                    // 引擎切换要立刻生效：释放当前后端（引擎常驻时 backend 不会自己过期，
                    // 不释放就会出现"设置里换了引擎、实际还在用旧的"），下一次长按按新选择重建。
                    voiceRecognitionHandler.onEngineChanged()
                    // 切到本地引擎时预热，避免第一句语音现加载模型丢掉开头
                    if (SettingsPreferences.getSttEngine(this@XimeInputMethodService) ==
                        com.kingzcheung.xime.speech.SttEngine.LOCAL &&
                        AsrBackendFactory.getLocalName(this@XimeInputMethodService) != null
                    ) {
                        Thread { AsrBackendFactory.warmup(this@XimeInputMethodService) }.start()
                    }
                }
                SettingsPreferences.KEY_STT_USE_LOCAL,
                SettingsPreferences.KEY_STT_ONLINE_PLUGIN_ID -> {
                    // 本地模型开关/在线插件选择同样影响实际引擎：释放旧后端，下次按新配置重建
                    voiceRecognitionHandler.onEngineChanged()
                }
                SettingsPreferences.KEY_ONE_HANDED_MODE -> {
                    uiState.value = uiState.value.copy(
                        oneHandedMode = SettingsPreferences.getOneHandedMode(this@XimeInputMethodService),
                    )
                }
                SettingsPreferences.KEY_SMART_PREDICTION_ENABLED -> {
                    predictionManager.settingsChanged()
                    onPredictionSettingChanged()
                }
                SettingsPreferences.KEY_HABIT_STARTER, SettingsPreferences.KEY_ASSOCIATION_SINGLE_MODE,
                SettingsPreferences.KEY_SPACE_COMMIT_ASSOCIATION ->
                    predictionManager.settingsChanged()
                SettingsPreferences.KEY_CLIPBOARD_SYNC_ENABLED,
                ClipboardObjectStoreSync.PREF_ENGINE,
                ClipboardObjectStoreSync.PREF_MODE,
                "os_protocol", "os_endpoint", "os_bucket", "os_ak", "os_sk", "os_sk_enc", "os_private" -> {
                    stopClipboardSync()
                    updateClipboardSync()
                }
                SettingsPreferences.KEY_CLIPBOARD_SYNC_PLUGIN_ID -> {
                    stopClipboardSync()
                    updateClipboardSync()
                }
                SettingsPreferences.KEY_CLIPBOARD_SYNC_TRANSPORT,
                SettingsPreferences.KEY_CLIPBOARD_SYNC_PEERS_REVISION -> {
                    stopClipboardSync()
                    updateClipboardSync()
                }
                SettingsPreferences.KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED -> {
                    hasHardwareKeyboard = SettingsPreferences.isHardwareKeyboardDetectionEnabled(this@XimeInputMethodService) &&
                        resources.configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS
                    applyCompactMode()
                    applyWindowBackground()
                    updateCursorUpdateMonitoring()
                }
                else -> if (key?.startsWith("frosted_glass_") == true) {
                    glassBlurRect?.let(::updateGlassBlur)
                }
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(sharedPrefsListener)
    }

    /** 设置驱动：智能联想开启时加载联想引擎，关闭时卸载。 */
    private fun onPredictionSettingChanged() {
        val enabled = SettingsPreferences.isSmartPredictionEnabled(this)
        if (enabled) {
            serviceScope.launch(Dispatchers.IO) {
                if (com.kingzcheung.xime.settings.PredictionSourcePreferences.isBuiltin(this@XimeInputMethodService)) {
                    // 内置词级库：只 mmap，不占用 MNN 的模型槽位（MNN 仍可用于手写/语音）。
                    com.kingzcheung.xime.association.BuiltinWordPredictEngine.isAvailable(this@XimeInputMethodService)
                } else {
                    com.kingzcheung.xime.association.AssociationManager.initialize(this@XimeInputMethodService)
                }
            }
        } else {
            com.kingzcheung.xime.association.AssociationManager.release()
            com.kingzcheung.xime.association.BuiltinWordPredictEngine.release()
        }
    }
    
    private fun saveDarkModePreference(mode: Int) {
        SettingsPreferences.setDarkMode(this, mode)
        uiState.value = uiState.value.copy(darkMode = mode)
    }
    
    fun toggleDarkMode() {
        val currentMode = uiState.value.darkMode
        val newMode = when (currentMode) {
            DARK_MODE_LIGHT -> DARK_MODE_DARK
            DARK_MODE_DARK -> DARK_MODE_LIGHT
            else -> { // DARK_MODE_SYSTEM: 切换到当前系统主题的反面
                if (isDarkTheme()) DARK_MODE_LIGHT else DARK_MODE_DARK
            }
        }
        saveDarkModePreference(newMode)
    }
    
    fun isDarkTheme(): Boolean {
        return when (uiState.value.darkMode) {
            DARK_MODE_DARK -> true
            DARK_MODE_SYSTEM -> systemDarkNow()
            else -> false
        }
    }

    /**
     * 系统夜间模式：优先读 secure ui_night_mode（不依赖 IME 是否收到配置变更），
     * 读不到再回退 resources.configuration。这样系统切换时键盘无需重建也能换色板。
     */
    private fun systemDarkNow(): Boolean {
        val setting = try {
            Settings.Secure.getInt(contentResolver, "ui_night_mode", -1)
        } catch (_: Exception) {
            -1
        }
        return when (setting) {
            2 -> true
            1 -> false
            else -> (resources.configuration.uiMode and
                android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
    }

    private fun refreshSystemDarkMode() {
        val dark = systemDarkNow()
        if (systemDarkState.value == dark) return
        systemDarkState.value = dark
        loadDarkModePreference()
        applyWindowBackground()
    }

    override fun onCreate() {
        // 打字统计：读开关与历史数据（后台读盘）
        com.kingzcheung.xime.stats.TypingStats.init(this)
        super.onCreate()
        // 允许 IME 窗口绘制到摄像头挖孔/刘海区域（横屏时背景覆盖全屏）
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            window.window?.attributes?.layoutInDisplayCutoutMode =
                android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        savedStateRegistryController.performRestore(null)
        window.window?.decorView?.setViewTreeLifecycleOwner(this)
        window.window?.decorView?.setViewTreeSavedStateRegistryOwner(this)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        
        
        FileLogger.init(this)
        KeyTapLogger.init(this)
        KeyTapLogger.enabled = SettingsPreferences.isKeyTapLogEnabled(this)
        KeyTapLogger.schemaProvider = { uiState.value.currentSchemaId }
        FileLogger.i(TAG, "XimeInputMethodService created")
        FileLogger.i(
            TAG,
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), " +
                "screen=${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels}@${resources.displayMetrics.density}"
        )
        
        feedbackManager.initialize()

        systemDarkState.value = systemDarkNow()
        contentResolver.registerContentObserver(
            Settings.Secure.getUriFor("ui_night_mode"),
            false,
            uiNightModeObserver,
        )
        loadDarkModePreference()
        mainWindowGlassBlurRequested =
            SettingsPreferences.getGlassBlurMode(this) == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW
        registerSharedPrefsListener()
        
        initRimeEngine()
        
        serviceScope.launch(Dispatchers.IO) {
            try {
                initClipboardManager()
                initAssociationEngine()
                initSpeechRecognition()

                withContext(Dispatchers.Main) {
                    FileLogger.i(TAG, "Service initialization completed")
                }
            } catch (e: Exception) {
                FileLogger.e(TAG, "Initialization failed: ${e.message}")
            }
        }
    }
    
    private fun initSpeechRecognition() {
        voiceRecognitionHandler.initialize()
    }
    
    private fun initAssociationEngine() {
        predictionManager.initialize()
    }
    
    
    private fun initRimeEngine() {
        Log.d(TAG, "initRimeEngine: Starting initialization...")
        
        // 键盘按键配置必须在首帧组合前就绪，否则上滑/下滑符号与手势不生效。
        // 但全量 YAML 解析在真机实测可阻塞 ~1.8s：放在 onStartInput 的同步路径上时，
        // 用户恰好在初始化窗口内点按就会被系统判为「无响应」（万象这类大包尤其明显）。
        //
        // 因此改为：配置已加载过（进程内缓存命中）就直接复用，不再重复同步解析；
        // 首次加载才同步一次，并且只解析一次。
        if (!KeysConfigHelper.isConfigLoaded()) {
            val configStartAt = android.os.SystemClock.elapsedRealtime()
            runBlocking(Dispatchers.IO) {
                KeysConfigHelper.loadConfig(this@XimeInputMethodService)
            }
            KeysConfigHelper.markConfigLoaded()
            // 冷启动性能基线：超过 100ms 说明配置解析/资产读取又想主线程要时间了
            val configCost = android.os.SystemClock.elapsedRealtime() - configStartAt
            if (configCost > 100L) {
                FileLogger.w(TAG, "initRimeEngine: keys config load blocked main thread " + configCost + "ms")
            }
        }

        // 引擎异步就绪前先以持久化方案填充 UI 状态：键盘首帧事件链（InputSessionStarted/
        // AsciiModeChanged）即携带正确 schemaId 推导布局，避免弹出时先渲染全键盘、
        // 引擎就绪后才切九键/笔画的闪烁。引擎实际方案随后由 updateSchemaName 权威覆盖
        uiState.value = uiState.value.copy(
            currentSchemaId = SettingsPreferences.getCurrentSchema(this)
        )
        
        RimeEngine.setDeploymentCallback { isDeploying, message ->
            serviceScope.launch(Dispatchers.Main) {
                predictionManager.schemaChanged()
                uiState.value = uiState.value.copy(
                    isDeploying = isDeploying,
                    deploymentMessage = message
                )
            }
        }
        
        val initJob = serviceScope.launch(Dispatchers.IO) {
            try {
                notifyDeploymentStatus(true, tr(R.string.s_zhengzaichushihua))
                
                val (userDataDir, sharedDataDir) = RimeConfigHelper.initializeRimeDataAsync(this@XimeInputMethodService)
                
                notifyDeploymentStatus(true, tr(R.string.s_zhengzaijiazaishurufayinqing))
                rimeEngine.initialize(userDataDir, sharedDataDir)
                // 隐私输入是进程内开关：引擎重建后重新落一次（否则会退回"一直学习"）
                com.kingzcheung.xime.settings.PrivacyInput.apply(this@XimeInputMethodService)

                // 检查词库是否已部署（deploymentDone 标记 + 部署 hash 一致）
                val deploymentDone = SettingsPreferences.isDeploymentDone(this@XimeInputMethodService)
                val needsDeployment = !deploymentDone || !RimeConfigHelper.isDeploymentComplete(this@XimeInputMethodService)

                if (needsDeployment) {
                    // 统一部署入口（进程内互斥，hash 一致时内部跳过）。
                    // 与 XimeApplication 预初始化共享，避免两者并发触发两次全量编译。
                    notifyDeploymentStatus(true, tr(R.string.s_zhengzaibianyiciku))
                    if (RimeConfigHelper.ensureDeployment(this@XimeInputMethodService)) {
                        rimeEngine.updateLastBuildTime()
                    } else {
                        FileLogger.e(TAG, "initRimeEngine: ensureDeployment failed, deployment may not have completed")
                    }
                } else {
                    Log.d(TAG, "initRimeEngine: Already deployed, creating session directly")
                }

                // 创建 session（已部署时跳过 maintenance 直接创建）
                val sessionReady = rimeEngine.ensureSession(180_000L)
                if (sessionReady) {
                    Log.d(TAG, "initRimeEngine: Session ready")
                    // 确保部署成功后才标记完成，避免首次部署超时后误标记
                    if (needsDeployment) {
                        SettingsPreferences.setDeploymentDone(this@XimeInputMethodService, true)
                        RimeConfigHelper.storeDeploymentHash(this@XimeInputMethodService)
                    }
                } else {
                    FileLogger.w(TAG, "initRimeEngine: Session not ready after 60s, continuing in background")
                }
                notifyDeploymentStatus(false, "")

                // 升级到「用户词库记录为一本」后的首次启动：把旧的多本 userdb 合并进统一词库
                runCatching { UserDictMigration.migrateIfNeeded(this@XimeInputMethodService) }
                    .onFailure { FileLogger.w(TAG, "user dict migration failed", it) }

                // 恢复备份时若引擎未就绪，自造词快照只落了盘没合并：此处补做一次
                // （librime 按时间戳合并，不会吃掉本机新词）。失败保留标记，下次引擎就绪再试。
                if (SettingsPreferences.isPendingDictMerge(this@XimeInputMethodService)) {
                    val merged = SyncManager.mergePendingSnapshots(this@XimeInputMethodService)
                    FileLogger.i(
                        TAG,
                        "initRimeEngine: pending 自造词快照合并=${merged.getOrNull() ?: "失败"}"
                    )
                    if (merged.isSuccess) SettingsPreferences.setPendingDictMerge(this@XimeInputMethodService, false)
                }

                withContext(Dispatchers.Main) {
                    val savedSchema = SettingsPreferences.getCurrentSchema(this@XimeInputMethodService)
                    val availableSchemas = rimeEngine.getAvailableSchemas()
                    val currentSchema = rimeEngine.getCurrentSchema()
                    Log.d(TAG, "initRimeEngine: currentSchema=$currentSchema, savedSchema=$savedSchema, availableSchemas=${availableSchemas.joinToString()}")
                    
                    when {
                        isHandwritingSchema(savedSchema) -> {
                            // 手写方案：不要调 rimeEngine.switchSchema（Rime 没有手写引擎），
                            // 也不要覆盖 savedSchema（由 onStartInput 恢复 UI）
                            Log.d(TAG, "initRimeEngine: savedSchema is handwriting, keeping current Rime schema")
                            // UI 布局恢复：冷启动时第一次 onStartInput 先于引擎初始化完成，
                            // RimeEngine.isInitialized()=false 会跳过 handwriting UI 恢复，
                            // 此处必须补切，否则第一次弹出键盘停留在默认全键盘
                            val hwDir = com.kingzcheung.xime.model.ModelStorage.getModelDir(
                                this@XimeInputMethodService, "ochwpro"
                            )
                            com.kingzcheung.xime.model.ModelStorage.migrateLegacyForModel(
                                this@XimeInputMethodService, "ochwpro"
                            )
                            val modelOk = java.io.File(hwDir, com.kingzcheung.xime.model.ModelStorage.HANDWRITING_MODEL_FILE).exists() &&
                                java.io.File(hwDir, "char_index.json").exists()
                            if (modelOk) {
                                val page = keyboardViewModel.page.value
                                val alreadyHandwriting = page is com.kingzcheung.xime.keyboard.KeyboardPage.Main &&
                                    page.type == com.kingzcheung.xime.keyboard.MainType.HANDWRITING
                                if (!alreadyHandwriting) {
                                    keyboardViewModel.switchMain(com.kingzcheung.xime.keyboard.MainType.HANDWRITING)
                                }
                                // 手写模型按"用键盘时加载"管理：不在此预载，
                                // HandwritingKeyboardLayout 创建时（LaunchedEffect）负责加载
                            } else {
                                FileLogger.w(TAG, "initRimeEngine: handwriting model missing, keep full keyboard")
                                android.widget.Toast.makeText(
                                    this@XimeInputMethodService,
                                    tr(R.string.s_qingxianxiazaishouxiemoxing),
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                        savedSchema in availableSchemas -> {
                            // 即使 savedSchema == currentSchema 也要调用 switchSchema，
                            // 因为 nativeCreateSession 后 schema 的 processor/translator 等
                            // 可能未完全初始化，switchSchema 会触发完整的初始化流程
                            Log.d(TAG, "initRimeEngine: Switching to saved schema: $savedSchema")
                            schemaController.applyPageSizeSetting(savedSchema)
                            rimeEngine.switchSchema(savedSchema)
                        }
                        SchemaManager.isSchemaCompiled(this@XimeInputMethodService, savedSchema) -> {
                            Log.d(TAG, "initRimeEngine: Schema compiled but not in get_schema_list, switching anyway")
                            schemaController.applyPageSizeSetting(savedSchema)
                            rimeEngine.switchSchema(savedSchema)
                        }
                        availableSchemas.isNotEmpty() -> {
                            val fallbackSchema = availableSchemas.firstOrNull { it == "rime_ice" }
                                ?: availableSchemas.first()
                            Log.d(TAG, "initRimeEngine: savedSchema '$savedSchema' not available, falling back to '$fallbackSchema'")
                            schemaController.applyPageSizeSetting(fallbackSchema)
                            rimeEngine.switchSchema(fallbackSchema)
                            SettingsPreferences.setCurrentSchema(this@XimeInputMethodService, fallbackSchema)
                        }
                    }
                    
                    sessionController.updateSchemaName()
                    // 部署/维护结束前后仍有并发维护可能刚销毁会话，导致上面的
                    // switchSchema 被跳过；这里校验一次，不一致就再补切
                    //（switchSchema 内部会补建会话，见 RimeEngine.switchSchema）。
                    if (savedSchema in availableSchemas && RimeEngine.isInitialized() &&
                        rimeEngine.getCurrentSchema() != savedSchema
                    ) {
                        val retried = rimeEngine.switchSchema(savedSchema)
                        FileLogger.w(
                            TAG,
                            "initRimeEngine: schema mismatch, retry switch $savedSchema -> $retried, " +
                                "current=${rimeEngine.getCurrentSchema()}"
                        )
                    }
                    // onStartInput 在部署进行中会跳过 schema 切换与选项恢复，
                    // 部署完成后这里补齐 UI 状态，保证键盘可用
                    sessionController.restorePersistedSchemaOptions()
                    // 冷启动时引擎晚于 onStartInput 就绪：把本会话的中英（按 App 记录）设进引擎，
                    // 键盘布局跟着同步（冷启动时 onStartInput 没重置过键盘，首帧是英文）
                    asciiModeController.applyAfterEngineReady(currentInputEditorInfo, currentInputStarted)?.let { readyAscii ->
                        val schemaId = uiState.value.currentSchemaId.ifBlank { SettingsPreferences.getCurrentSchema(this@XimeInputMethodService) }
                        keyboardViewModel.dispatch(
                            com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(readyAscii, schemaId)
                        )
                    }
                    // 中英状态设进引擎后才放行缓存的键，否则键按方案默认的中文进引擎（BRO-479）
                    keyRouter.onEngineSetupDone()
                    updateUI()
                    Log.d(TAG, "initRimeEngine: Rime engine initialized successfully")
                }
            } catch (e: Exception) {
                FileLogger.e(TAG, "initRimeEngine: Failed to initialize Rime engine", e)
                // 初始化失败：按老行为放行按键，别让键一直卡在缓存里
                keyRouter.onEngineSetupDone()
                notifyDeploymentStatus(false, tr(R.string.s_chushihuashibai))
            }
        }
        
        // Watchdog: force-clear loading state after 190s
        // withTimeout cannot cancel native JNI calls; if rimeEngine.initialize() hangs
        // in librime, the IO coroutine would block forever. This watchdog ensures the
        // user is never permanently stuck on the loading screen.
        // 首次编译最多等 120s + ensureSession 60s + 10s 缓冲
        serviceScope.launch(Dispatchers.Main) {
            delay(190_000L)
            if (uiState.value.isDeploying) {
                FileLogger.w(TAG, "initRimeEngine: Watchdog triggered - native init appears stuck, forcing loading state cleared")
                uiState.value = uiState.value.copy(
                    isDeploying = false,
                    deploymentMessage = tr(R.string.s_chushihuachaoshi_qingzhongqish_4e17f)
                )
            }
        }
    }
    
    internal fun notifyDeploymentStatus(isDeploying: Boolean, message: String) {
        serviceScope.launch(Dispatchers.Main) {
            predictionManager.schemaChanged()
            uiState.value = uiState.value.copy(
                isDeploying = isDeploying,
                deploymentMessage = message
            )
            // 部署结束：会话重建后 ascii_mode 落回方案默认，按界面中英补设（BRO-493）
            if (!isDeploying) asciiModeController.reassertAfterRebuild("deployDone")
        }
    }
    
    private val clearImageHint: () -> Unit = { textCommit.onExternalClipboardChange() }

    private fun initClipboardManager() {
        Log.d(TAG, "initClipboardManager: Starting initialization...")
        try {
            clipboardManager = ClipboardManager.getInstance(this)
            clipboardManager.onExternalClipboardChange = clearImageHint
            clipboardItemsState.value = clipboardManager.clipboardItems.value
            quickSendItemsState.value = clipboardManager.quickSendItems.value

            serviceScope.launch {
                clipboardManager.clipboardItems.collect { items ->
                    clipboardItemsState.value = items
                }
            }
            serviceScope.launch {
                clipboardManager.quickSendItems.collect { items ->
                    quickSendItemsState.value = items
                    // 快捷发送列表变更 → 插件事件（仅投递给 manifest 声明
                    // capabilities.events 含 quick_send_changed 的插件）
                    PluginManager.dispatchEvent(
                        com.kingzcheung.xime.plugin.core.js.PluginEvent(
                            com.kingzcheung.xime.plugin.core.js.PluginEvent.TYPE_QUICK_SEND_CHANGED,
                            mapOf(com.kingzcheung.xime.plugin.core.js.PluginEvent.FIELD_COUNT to items.size)
                        )
                    )
                }
            }
            startClipboardSyncIfEnabled()
            serviceScope.launch {
                PluginManager.pluginInstancesFlow.collect {
                    updateClipboardSync()
                    refreshToolbarPluginButtons()
                    closeToolPanelIfPluginGone()
                }
            }
            Log.d(TAG, "initClipboardManager: Clipboard manager initialized successfully")
        } catch (e: Exception) {
            FileLogger.e(TAG, "initClipboardManager: Failed to initialize clipboard manager", e)
        }
    }

    private fun startClipboardSyncIfEnabled() {
        if (clipboardSyncBridge != null || clipboardObjectStoreSync != null) return
        try {
            if (!SettingsPreferences.isClipboardSyncEnabled(this)) {
                Log.d(TAG, "Clipboard sync disabled in settings")
                return
            }
            if (SettingsPreferences.getClipboardSyncTransport(this) ==
                SettingsPreferences.ClipboardSyncTransport.P2P
            ) {
                startP2pClipboardSync()
            } else if (ClipboardObjectStoreSync.isBuiltinEnabled(this)) {
                // 内置对象存储优先：启用后不再启动任何插件桥（两者互斥，避免双跑）
                val engine = ObjectStorageSyncCoordinator.of(this).engine
                engine.start()
                clipboardObjectStoreSync = engine
                uiState.value = uiState.value.copy(clipboardSyncEnabled = true)
                Log.d(TAG, "Clipboard object-store sync started (builtin)")
                return
            }
            val enabled = ExtensionManager.getEnabledClipboardSyncPlugins(this)
            if (enabled.isEmpty()) return
            val preferredId = SettingsPreferences.getClipboardSyncPluginId(this)
            // 与插件管理页共用同一判定规则（ActivePluginSelection），避免"引擎在跑、页面显示未使用"
            val resolvedId = ActivePluginSelection.resolve(preferredId, enabled.map { it.first })
            val selected = enabled.firstOrNull { it.first == resolvedId } ?: enabled.first()
            // 偏好为空或指向未启用插件时回填实际选中项：让状态收敛，而不是长期并存两种"真相"
            if (resolvedId != preferredId) {
                SettingsPreferences.setClipboardSyncPluginId(this, selected.first)
                Log.d(TAG, "Clipboard sync plugin id resolved: '$preferredId' -> '${selected.first}'")
            }
            // 能力声明校验：未声明同步协议的插件不启动（manifest.capabilities.clipboard_sync.protocols）
            val clipboardSyncCapabilities = ExtensionManager.getAllInstalledPlugins()
                .firstOrNull { it.id == selected.first }
                ?.capabilities?.clipboardSync
            if (clipboardSyncCapabilities?.protocols.isNullOrEmpty()) {
                FileLogger.w(TAG, "Clipboard sync plugin ${selected.first} 未声明同步协议，拒绝启动")
                return
            }
            val plugin = selected.second
            // 拉取间隔由所选插件的配置提供（插件 settings.schema 声明 pull_interval_seconds），
            // 每次拉取节流时动态读取，插件设置修改后即时生效
            val syncConfigStore = PluginManager.configStoreFactory
                .create(applicationContext as android.app.Application, selected.first)
            clipboardSyncBridge = ClipboardSyncBridge(
                clipboardManager,
                plugin,
                pluginId = selected.first,
                // 未声明 attachments 的插件自动降级为仅文本同步（图片不推送、远端图片不落盘）
                supportsAttachments = clipboardSyncCapabilities.attachments,
                pullIntervalSeconds = {
                    syncConfigStore.get(ClipboardSyncBridge.CONFIG_KEY_PULL_INTERVAL_SECONDS)
                }
            )
            clipboardSyncBridge?.start()
            uiState.value = uiState.value.copy(clipboardSyncEnabled = true)
            Log.d(TAG, "Clipboard sync started: ${selected.first}")
        } catch (e: Exception) {
            FileLogger.e(TAG, "Failed to start clipboard sync", e)
        }
    }

    private fun stopClipboardSync() {
        p2pPullJob?.cancel()
        p2pPullJob = null
        clipboardSyncBridge?.release()
        clipboardSyncBridge = null
        clipboardObjectStoreSync?.release()
        clipboardObjectStoreSync = null
        if (::clipboardManager.isInitialized) clipboardManager.onEntryDeleted = null
        P2pSyncController.stop()
        uiState.value = uiState.value.copy(clipboardSyncEnabled = false)
    }

    /** 局域网直连：节点在输入法进程内启停，bridge 只负责去重、回声抑制与写回。 */
    private fun startP2pClipboardSync() {
        if (!P2pSyncController.start(this)) {
            Log.d(TAG, "P2P 节点未启动（无已配对设备或原生库缺失）")
            return
        }
        clipboardSyncBridge = ClipboardSyncBridge(
            clipboardManager,
            P2pClipboardPlugin(),
            pluginId = P2pSyncController.PLUGIN_ID,
            supportsAttachments = false,
            // 直连没有插件配置：2 秒轮询一次事件队列
            pullIntervalSeconds = { "2" }
        )
        clipboardSyncBridge?.start()
        startP2pPullLoop()
        uiState.value = uiState.value.copy(clipboardSyncEnabled = true)
        Log.d(TAG, "Clipboard sync started: p2p (paired=${P2pSyncController.pairedCount})")
    }

    private fun startP2pPullLoop() {
        p2pPullJob?.cancel()
        p2pPullJob = serviceScope.launch {
            while (isActive) {
                delay(2_000)
                val bridge = clipboardSyncBridge ?: break
                if (bridge.pluginId != P2pSyncController.PLUGIN_ID) break
                bridge.pullOnce()
            }
        }
    }

    /** 剪贴板同步设置或插件状态变化时调用，按条件动态启停。 */
    private fun updateClipboardSync() {
        if (!::clipboardManager.isInitialized) return
        if (!SettingsPreferences.isClipboardSyncEnabled(this)) {
            stopClipboardSync()
            return
        }
        val transport = SettingsPreferences.getClipboardSyncTransport(this)
        val p2pBridge = clipboardSyncBridge?.pluginId == P2pSyncController.PLUGIN_ID
        if (transport == SettingsPreferences.ClipboardSyncTransport.P2P) {
            if (!p2pBridge) {
                stopClipboardSync()
                startClipboardSyncIfEnabled()
            }
            return
        }
        if (p2pBridge) {
            stopClipboardSync()
            startClipboardSyncIfEnabled()
            return
        }
        if (ClipboardObjectStoreSync.isBuiltinEnabled(this)) {
            if (clipboardSyncBridge != null) stopClipboardSync()
            startClipboardSyncIfEnabled()
            return
        }
        if (clipboardObjectStoreSync != null) stopClipboardSync()
        if (clipboardSyncBridge == null) {
            startClipboardSyncIfEnabled()
            return
        }
        if (ExtensionManager.getEnabledClipboardSyncPlugins(this).isEmpty()) {
            stopClipboardSync()
            return
        }
        // 当前 bridge 使用的插件与偏好选中的插件不一致时，重启切换到偏好插件
        val enabled = ExtensionManager.getEnabledClipboardSyncPlugins(this)
        val preferredId = SettingsPreferences.getClipboardSyncPluginId(this)
        // 与 startClipboardSyncIfEnabled 同一解析规则（含"首个已启用项"回退）
        val resolvedId = ActivePluginSelection.resolve(preferredId, enabled.map { it.first })
        val shouldUse = enabled.firstOrNull { it.first == resolvedId } ?: return
        if (resolvedId != preferredId) SettingsPreferences.setClipboardSyncPluginId(this, resolvedId)
        // 能力声明也会随插件热更新变化（典型：插件从"仅文本"升级到声明 attachments）：
        // 能力变了必须重建 bridge，否则会一直沿用旧能力（表现成"图片永远不同步"）
        val attachments = ExtensionManager.getAllInstalledPlugins()
            .firstOrNull { it.id == shouldUse.first }
            ?.capabilities?.clipboardSync?.attachments == true
        if (shouldUse.first != clipboardSyncBridge?.pluginId ||
            attachments != clipboardSyncBridge?.supportsAttachments
        ) {
            stopClipboardSync()
            startClipboardSyncIfEnabled()
        }
    }

    /**
     * 刷新已启用插件声明的工具栏按钮到 uiState（插件启用/加载/卸载变化时调用）。
     * 两层显示控制的第一层：只有启用插件的按钮进入候选池；toolbar_buttons 偏好决定最终显示。
     */
    private fun refreshToolbarPluginButtons() {
        serviceScope.launch(Dispatchers.IO) {
            val buttons = ExtensionManager.getAllInstalledPlugins()
                .filter { SettingsPreferences.isPluginEnabled(this@XimeInputMethodService, it.id) }
                .flatMap { info ->
                    info.toolbarButtons.map { btn ->
                        ToolbarButtonItem.Plugin(
                            id = btn.id,
                            label = btn.label.ifBlank { btn.id },
                            icon = ExtensionManager.extractToolbarButtonIcon(
                                this@XimeInputMethodService, info.id, info, btn.icon
                            ) ?: ExtensionManager.extractPluginManifestIcon(this@XimeInputMethodService, info),
                            pluginId = info.id,
                            action = btn.action,
                        )
                    }
                }
            withContext(Dispatchers.Main) {
                uiState.value = uiState.value.copy(toolbarPluginButtons = buttons)
            }
        }
    }

    /** 面板打开时记录的输入框选区起止（上屏前恢复以替换原选区）。 */
    private var toolPanelSelection: Pair<Int, Int>? = null

    /** 面板生成轮询任务（流式生成期间持续刷新候选）。 */
    private var toolPanelPollJob: Job? = null

    /** 面板 loading 延迟显示任务：快速动作（互换语言等）不闪进度条、面板高度不跳动。 */
    private var toolPanelLoadingJob: Job? = null

    /**
     * 延迟显示面板 loading 指示（标题栏小圈）：阈值内完成的快速动作（本地互换、快速插件）
     * 全程不显示，避免指示器闪烁；慢动作（网络类 onAction / 生成）超时后照常反馈。
     * 面板重开（epoch 递增）后过期自动作废。
     */
    private fun scheduleToolPanelLoading(epoch: Long) {
        toolPanelLoadingJob?.cancel()
        toolPanelLoadingJob = serviceScope.launch {
            delay(TOOL_PANEL_LOADING_SHOW_DELAY_MS)
            if (uiState.value.toolPanelRequestEpoch == epoch && uiState.value.toolPanelVisible) {
                uiState.value = uiState.value.copy(toolPanelLoading = true)
            }
        }
    }

    /**
     * 插件工具栏按钮 action=open_panel 的宿主入口：打开该插件的通用面板。
     * 记录选区、按优先级收集上下文预填、向插件取初始面板状态并渲染。
     */
    internal fun openToolPanel(pluginId: String) {
        if (uiState.value.isFloatingMode ||
            resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
        ) {
            Toast.makeText(this, tr(R.string.s_gongjumianbanbuzhichizaixuanfu_69e6b), Toast.LENGTH_SHORT).show()
            return
        }
        if (uiState.value.showQuickSendForm) {
            editorFocusChanged()
            uiState.value = uiState.value.copy(
                showQuickSendForm = false,
                quickSendFormFocused = false,
                quickSendCodeFocused = false,
                quickSendEditingItemId = null,
                quickSendEditingItemText = "",
                quickSendEditingItemCode = "",
                quickSendEditClipboardItemId = null,
            )
            QuickSendFormEditTextHolder.editText = null
            QuickSendFormCodeEditTextHolder.editText = null
        }
        // 打开面板前清理宿主输入框残留输入态（未上屏的拼音/英文），
        // 避免旧组合混入面板输入、或面板关闭后覆盖宿主输入框中段文字。
        englishCorrection.reset()
        val pending = candidateState.value
        if (pending.isComposing || pending.inputText.isNotEmpty() || pending.pendingEnglishText.isNotEmpty()) {
            rimeEngine.clearComposition()
            endComposingInputBox()
            candidateState.value = candidateState.value.copy(
                candidates = emptyList(),
                candidateComments = emptyList(),
                associationCandidates = emptyList(),
                pendingEnglishText = "",
                inputText = "",
                candidateActions = emptyList(),
                preeditText = "",
                isComposing = false,
                isShowingRecentClipboard = false,
                hasNextPage = false,
                hasPrevPage = false
            )
        }
        toolPanelSelection = readCurrentSelection()
        // 每次打开都是新会话：清空用户编辑标记，允许宿主回填一次 prefill
        ToolPanelEditTextHolder.userEdited = false
        val contextText = collectToolPanelContext()
        val pluginName = ExtensionManager.getAllInstalledPlugins()
            .firstOrNull { it.id == pluginId }?.name ?: pluginId
        val display = ExtensionManager.getAllInstalledPlugins()
            .firstOrNull { it.id == pluginId }?.capabilities?.tool?.display
        val epoch = uiState.value.toolPanelRequestEpoch + 1
        editorFocusChanged()
        uiState.value = uiState.value.copy(
            toolPanelVisible = true,
            toolPanelInputFocused = display != ToolResult.PASSIVE,
            toolPanelPluginId = pluginId,
            toolPanelTitle = pluginName,
            toolPanelPrefillText = contextText,
            toolPanelItems = emptyList(),
            toolPanelDisplay = display?.name,
            toolPanelUiNodes = null,
            toolPanelLoading = false,
            toolPanelRequestEpoch = epoch,
            enterKeyText = if (display == ToolResult.PASSIVE) tr(R.string.s_fasong) else tr(R.string.s_shengcheng),
        )
        scheduleToolPanelLoading(epoch)
        serviceScope.launch(Dispatchers.IO) {
            // runCatching：插件异常（超时/中毒/网络失败）时不卡 loading，面板恢复可交互
            val state = runCatching {
                (ExtensionManager.getPluginById(pluginId) as? ToolPlugin)
                    ?.getPanelState(contextText)
            }.getOrNull()
            // inputText 契约：插件未返回 = 沿用上下文（适配器已解析）；
            // 返回空串 = 插件明确要求空输入框（如翻译插件拒绝剪贴板预填）
            val prefill = state?.inputText ?: contextText
            withContext(Dispatchers.Main) {
                if (uiState.value.toolPanelRequestEpoch != epoch || !uiState.value.toolPanelVisible) {
                    return@withContext
                }
                toolPanelLoadingJob?.cancel()
                uiState.value = uiState.value.copy(
                    toolPanelPrefillText = prefill,
                    toolPanelItems = state?.items ?: emptyList(),
                    toolPanelUiNodes = state?.ui,
                    toolPanelLoading = false,
                )
            }
        }
        if (display == ToolResult.PASSIVE) {
            // 纯展示面板与表情/符号同级：Overlay 全屏覆盖键盘，不撑高候选栏上方区域
            keyboardViewModel.showOverlay(OverlayRoute.ToolPanel)
        }
    }

    /**
     * 面板 action（InfoPanel 按钮 / direct 控件行按钮，如互换语言）：通知插件后单次重拉
     * getPanelState 刷新 ui 节点（action 改变数据后面板立即反映）。
     * 先置 loading 再执行：同步生成（插件 onPanelAction 阻塞返回）期间面板显示加载态。
     * 上下文与打开面板/生成时同口径（最近一次 prefill），避免 ai-reply 这类
     * "inputText 变化即重置缓存"的插件在按钮动作后被空上下文清状态。
     */
    internal fun dispatchToolPanelAction(actionId: String) {
        val pluginId = uiState.value.toolPanelPluginId
        val epoch = uiState.value.toolPanelRequestEpoch
        val contextText = uiState.value.toolPanelPrefillText
        // 延迟显示 loading：本地快动作（如互换语言）不闪指示器
        scheduleToolPanelLoading(epoch)
        serviceScope.launch(Dispatchers.IO) {
            val plugin = ExtensionManager.getPluginById(pluginId) as? ToolPlugin ?: return@launch
            // runCatching：插件异常（超时/中毒）时不卡 loading，面板恢复可交互
            val state = runCatching {
                plugin.onPanelInput("", contextText)
                plugin.onPanelAction(actionId)
                plugin.getPanelState(contextText)
            }.getOrNull()
            toolPanelLoadingJob?.cancel()
            withContext(Dispatchers.Main) {
                if (uiState.value.toolPanelRequestEpoch == epoch && uiState.value.toolPanelVisible) {
                    uiState.value = uiState.value.copy(
                        toolPanelUiNodes = state?.ui,
                        toolPanelItems = state?.items ?: uiState.value.toolPanelItems,
                        toolPanelLoading = state?.loading ?: false,
                    )
                }
            }
        }
    }

    /**
     * 控件行字段变更（文本输入/下拉选择）：实时通知插件（key = ui 节点 key）。
     * 插件自行保存状态，宿主不代存；UI 同步返回，插件侧由 JsScriptRuntime 全量捕获异常。
     */
    internal fun onToolPanelFieldInput(key: String, value: String) {
        val pluginId = uiState.value.toolPanelPluginId
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                (ExtensionManager.getPluginById(pluginId) as? ToolPlugin)?.onPanelInput(key, value)
            }
        }
    }

    internal fun closeToolPanel() {        toolPanelSelection = null
        stopToolPanelPoll()
        // 面板相关 Overlay 页面（ToolPanel 纯展示页）开着时联动关闭
        val page = keyboardViewModel.page.value
        if (page is com.kingzcheung.xime.keyboard.KeyboardPage.Overlay &&
            page.route == OverlayRoute.ToolPanel
        ) {
            keyboardViewModel.closeOverlay()
        }
        if (uiState.value.toolPanelInputFocused) editorFocusChanged()
        uiState.value = uiState.value.copy(
            toolPanelVisible = false,
            toolPanelInputFocused = false,
            toolPanelPluginId = "",
            toolPanelTitle = "",
            toolPanelPrefillText = "",
            toolPanelItems = emptyList(),
            toolPanelDisplay = null,
            toolPanelUiNodes = null,
            toolPanelLoading = false,
            enterKeyText = tr(R.string.s_fasong),
        )
        ToolPanelEditTextHolder.editText = null
        ToolPanelEditTextHolder.main = null
        ToolPanelEditTextHolder.userEdited = false
        toolPanelLoadingJob?.cancel()
    }

    /**
     * 面板候选条目上屏：有选区时先恢复选区再提交（替换原选区），无选区时光标处追加。
     * 直接经 InputConnection 提交，不走 commitText 重定向（避免注入回面板输入框）。
     */
    internal fun commitToolPanelItem(text: String) {
        val pluginId = uiState.value.toolPanelPluginId
        val itemId = uiState.value.toolPanelItems.firstOrNull { it.text == text }?.id ?: text
        serviceScope.launch(Dispatchers.IO) {
            (ExtensionManager.getPluginById(pluginId) as? ToolPlugin)?.onPanelItemClick(itemId)
        }
        val ic = currentInputConnection ?: return
        toolPanelSelection?.let { (start, end) ->
            runCatching { ic.setSelection(start, end) }
        }
        predictionManager.resetContext()
        if (ic.commitText(text, 1) && isChineseMode) predictionManager.appendCommittedText(text)
        closeToolPanel()
    }

    /**
     * 面板触发生成：通知插件输入变化并触发 generate，异步轮询取回最新面板状态。
     * 同步生成（智能回复）阻塞返回后一次取回；流式生成（帮写）期间插件 loading=true，
     * 宿主持续轮询刷新，直到 loading 结束或面板关闭。
     * 代际号防旧结果回填：新请求/重开会递增 epoch，旧结果回来时检测到已过期则丢弃。
     */
    internal fun triggerToolPanelGenerate() {
        val pluginId = uiState.value.toolPanelPluginId
        // passive 纯展示面板：无生成语义，enter 不触发（数据由事件驱动 + InfoPanel 点击 action 刷新）
        if (uiState.value.toolPanelDisplay == ToolResult.PASSIVE.name) {
            return
        }
        // 使用前授权检测：插件有未授权网络域名时先引导授权，不发起请求
        if (!com.kingzcheung.xime.plugin.PluginNetworkAuthHelper.ensureAuthorized(this, pluginId)) {
            return
        }
        // 生成取词固定读主输入框（控件行字段聚焦时按键路由指向字段本身，不影响生成上下文）
        val inputText = ToolPanelEditTextHolder.main?.text?.toString() ?: ""
        // 捕获当前代际号（openToolPanel 时递增）。轮询期间持续对比：
        // 面板被重新打开（epoch 递增）即视为过期，丢弃本轮结果。
        val epoch = uiState.value.toolPanelRequestEpoch
        val epochStartTime = System.currentTimeMillis()
        toolPanelPollJob?.cancel()
        toolPanelPollJob = serviceScope.launch(Dispatchers.IO) {
            val plugin = ExtensionManager.getPluginById(pluginId) as? ToolPlugin
            plugin?.onPanelInput("", inputText)
            plugin?.onPanelAction("generate")
            while (uiState.value.toolPanelVisible) {
                val state = plugin?.getPanelState(inputText) ?: break
                val items = state.items
                val loading = state.loading
                withContext(Dispatchers.Main) {
                    if (uiState.value.toolPanelRequestEpoch == epoch) {
                        // 轮询接管 loading（插件报告），取消尚未触发的延迟显示
                        toolPanelLoadingJob?.cancel()
                        uiState.value = uiState.value.copy(
                            toolPanelItems = items,
                            toolPanelLoading = loading,
                        )
                    }
                }
                if (!loading) break
                delay(200)
            }
            // 结果交互：生成结束后按结果显示方式决策——
            //   display=DIRECT → 直接上屏替换选区并关闭面板（AI 翻译/帮写等单结果场景，无需点击）
            //   display=PASSIVE → 面板本身全屏展示 items（InfoPanel 点选上屏），无需分派
            //   display=null（未声明）→ 直接上屏（旧行为为按数量兜底开页面，页面已并入 passive 面板）
            //   空结果 → 保持面板（用户可重新生成）
            withContext(Dispatchers.Main) {
                if (uiState.value.toolPanelVisible) {
                    val items = uiState.value.toolPanelItems
                    when {
                        items.isEmpty() -> {
                            // 空结果：静默失败。原因已记录到 PluginErrorLog
                            // （插件中心错误弹窗 / 设置→日志查看器可查看），不打断用户。
                            com.kingzcheung.xime.plugin.core.security.PluginErrorLog
                                .getLastError(pluginId)
                                ?.let { lastError ->
                                    FileLogger.w(
                                        TAG,
                                        "tool panel generate empty result, plugin error: ${
                                            com.kingzcheung.xime.plugin.core.security.PluginErrorLog
                                                .userMessage(lastError)
                                        } ${lastError.message}"
                                    )
                                }
                        }
                        else -> commitToolPanelItem(items[0].text)
                    }
                }
            }
        }
    }

    private fun stopToolPanelPoll() {
        toolPanelPollJob?.cancel()
        toolPanelPollJob = null
    }

    /**
     * 面板所属插件被禁用/卸载时自动关闭面板（工具栏按钮候选池同步移除，
     * toolbar_buttons 偏好中残留 id 匹配不到自然不显示，无需清理偏好）。
     */
    private fun closeToolPanelIfPluginGone() {
        val state = uiState.value
        if (!state.toolPanelVisible) return
        val pluginId = state.toolPanelPluginId
        if (pluginId.isBlank()) return
        val stillEnabled = ExtensionManager.getAllInstalledPlugins().any {
            it.id == pluginId && SettingsPreferences.isPluginEnabled(this, it.id)
        }
        if (!stillEnabled) {
            closeToolPanel()
        }
    }

    /** 读取当前输入框选区（起止不等时返回，供上屏替换原选区）。 */
    private fun readCurrentSelection(): Pair<Int, Int>? {
        val ic = currentInputConnection ?: return null
        return runCatching {
            val req = android.view.inputmethod.ExtractedTextRequest()
            val extracted = ic.getExtractedText(req, 0)
            if (extracted != null && extracted.selectionStart >= 0 && extracted.selectionEnd > extracted.selectionStart) {
                Pair(extracted.selectionStart, extracted.selectionEnd)
            } else null
        }.getOrNull()
    }

    /** 收集面板上下文：仅选中文本；未选中时返回空串（不预填输入框全文/剪贴板，待用户自行输入）。 */
    /**
     * 工具面板上下文收集（选区 > 输入框选区 > 剪贴板）：
     * 对方消息通常来自聊天 App 复制而非输入框选区，剪贴板兜底是 AI 回复等
     * 插件拿到上下文的关键路径（插件契约见 plugins/ai-reply/main.ts）。
     */
    private fun collectToolPanelContext(): String {
        val ic = currentInputConnection
        if (ic != null) {
            runCatching {
                val sel = ic.getSelectedText(0)?.toString()
                if (!sel.isNullOrBlank()) return sel
            }
            runCatching {
                val req = android.view.inputmethod.ExtractedTextRequest()
                val extracted = ic.getExtractedText(req, 0)
                if (extracted != null && extracted.selectionStart >= 0 && extracted.selectionEnd > extracted.selectionStart) {
                    val t = extracted.text?.toString()
                    if (t != null) {
                        val s = extracted.selectionStart.coerceIn(0, t.length)
                        val e = extracted.selectionEnd.coerceIn(s, t.length)
                        if (e > s) return t.substring(s, e)
                    }
                }
            }
        }
        // 剪贴板兜底：无选区/无输入连接时取系统剪贴板
        runCatching {
            if (::clipboardManager.isInitialized) {
                clipboardManager.getCurrentClipboardText()?.takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return ""
    }

    private fun ensureClipboardManagerInitialized() {
        if (!::clipboardManager.isInitialized) {
            Log.d(TAG, "ensureClipboardManagerInitialized: Initializing clipboard manager synchronously")
            try {
                clipboardManager = ClipboardManager.getInstance(this)
                clipboardManager.onExternalClipboardChange = clearImageHint
                clipboardItemsState.value = clipboardManager.clipboardItems.value
                quickSendItemsState.value = clipboardManager.quickSendItems.value
                Log.d(TAG, "ensureClipboardManagerInitialized: Clipboard manager initialized")
            } catch (e: Exception) {
                FileLogger.e(TAG, "ensureClipboardManagerInitialized: Failed to initialize clipboard manager", e)
            }
        }
    }

    override fun onCreateInputView(): View {
        ImeLatencyTrace.onCreateInputView()
        keyboardContainer = VoiceKeyboardContainer(
            context = this,
            uiStateProvider = { uiState.value },
            onUiStateChanged = { newState -> uiState.value = newState },
            onPerformVibration = { view -> feedbackManager.hapticFeedback(view) },
            onPerformUndo = { pendingVoiceAction = { textCommit.performUndo() } },
            onPerformSearch = { pendingVoiceAction = { textCommit.performSearch() } },
            onStopRecognition = {
                endVoiceSession()
            },
            isRecording = { voiceRecordingStarted },
            setRecording = { voiceRecordingStarted = it },
            onVoiceFinishNow = {
                // 面板停在"正在识别…"时再次按下：立即收尾（提交已识别文本、丢弃迟到结果、恢复键盘）。
                // 键盘回来后用户再长按就是一段干净的新会话；不在这里直接开录，
                // 避免提交文本触发宿主 restartInput 打断触摸流、抬手收不到导致麦克风不关。
                val ok = voiceRecognitionHandler.finishPendingNow()
                if (ok) FileLogger.i(TAG, "voiceFinishEarly: pending utterance committed, keyboard restored")
                ok
            },
            onVoiceDismiss = {
                val action = pendingVoiceAction
                pendingVoiceAction = null
                // 滑到左/右按钮抬手＝撤销/发送：动作执行前先封口。
                // 动作=发送时收尾等待中的最终结果会落在发送之后（内容重复/错位）；
                // 动作=撤销时也需先冲刷，撤销按"已上屏文本"计数才准。
                if (action != null) voiceRecognitionHandler.sealPendingForSend()
                action?.invoke()
                endVoiceSession()
            },
            onTouchCancel = {
                uiState.value = uiState.value.copy(
                    swipeCancelEpoch = uiState.value.swipeCancelEpoch + 1
                )
            }
        )
        // 编码气泡绘制在候选栏上方（栏外，drawBehind 负坐标）：insets 重构后容器
        // 物理高度 = Compose 内容总高（gravity BOTTOM），候选栏紧贴容器顶边，
        // 气泡落在容器顶边之外——关闭容器裁剪，气泡才能画进 inputArea 的空白区。
        // 仅影响越界绘制裁剪，不触碰容器高度/insets 计算路径。
        keyboardContainer.clipChildren = false

        bottomInsetPxState.value = getActiveBottomInsetPx(window.window)
        horizontalInsetPxState.value = getActiveHorizontalInsetsPx(
            window.window,
            resources.configuration.screenWidthDp > resources.configuration.screenHeightDp,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            keyboardContainer.setOnApplyWindowInsetsListener { v, insets ->
                val px = extractBottomInset(insets)
                if (px != bottomInsetPxState.value) {
                    bottomInsetPxState.value = px
                }
                val h = extractHorizontalInsets(
                    insets,
                    resources.configuration.screenWidthDp > resources.configuration.screenHeightDp,
                )
                if (h != horizontalInsetPxState.value) {
                    horizontalInsetPxState.value = h
                }
                v.onApplyWindowInsets(insets)
            }
        }
        
        val composeView = ComposeView(localizedContext()).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            composeViewRef = this
            // 键盘调节的半透明遮罩要画到 composeView 顶边之外（键盘上方的应用区域）：
            // ComposeView 默认 clipChildren=true 会把越界内容裁掉，这里必须关闭
            clipChildren = false
            setContent {
                val cand = candidateState.value
                val state = uiState.value
                val page by keyboardViewModel.page.collectAsState(com.kingzcheung.xime.keyboard.KeyboardPage.Main(com.kingzcheung.xime.keyboard.MainType.FULL))
                val isHandwritingMode = (page as? com.kingzcheung.xime.keyboard.KeyboardPage.Main)?.type == com.kingzcheung.xime.keyboard.MainType.HANDWRITING
                // 订阅服务内的系统夜间模式快照：系统切换时主动重组，
                // 不再依赖 IME 窗口是否收到 onConfigurationChanged。
                val systemDarkTheme = systemDarkState.value
                val isDarkTheme = when (state.darkMode) {
                    DARK_MODE_DARK -> true
                    DARK_MODE_LIGHT -> false
                    else -> systemDarkTheme
                }
                LaunchedEffect(state.darkMode, systemDarkTheme) {
                    loadDarkModePreference()
                }
                val screenHeightDp = resources.configuration.screenHeightDp
                val physicalScreenDp = (resources.displayMetrics.heightPixels / resources.displayMetrics.density).roundToInt()
                val statusBarHeightDp = tryGetStatusBarHeightDp(this@XimeInputMethodService, window.window)
                val navBarHeightDp = tryGetNavBarHeightDp(this@XimeInputMethodService, window.window)
                val visibleNavBarHeightDp = tryGetVisibleNavBarHeightDp(this@XimeInputMethodService, window.window)
                // 用物理屏幕高度减去状态栏，保证不同 Android 版本一致
                val effectiveScreenH = if (state.isFloatingMode) physicalScreenDp - statusBarHeightDp else screenHeightDp
                val navBarAlreadyExcluded = (physicalScreenDp - screenHeightDp) >= (navBarHeightDp + statusBarHeightDp - 3)
                val floatingMinY = if (navBarAlreadyExcluded) 0 else visibleNavBarHeightDp

                val screenWidthDp = resources.configuration.screenWidthDp
                val screenIsLandscape = screenWidthDp > screenHeightDp
                val portraitScreenHeightDp = if (screenIsLandscape) screenWidthDp else screenHeightDp
                val isLandscape = !state.isFloatingMode && screenIsLandscape
                val orientationHeight = if (state.isFloatingMode) {
                    val prefs = SettingsPreferences.getPrefsPublic(this@XimeInputMethodService)
                    val storedPortrait = prefs.getInt("keyboard_height_dp", -1)
                    if (storedPortrait > 0) storedPortrait else {
                        val storedLandscape = prefs.getInt("keyboard_height_dp_landscape", -1)
                        if (storedLandscape > 0) storedLandscape else portraitScreenHeightDp * SettingsPreferences.DEFAULT_KEYBOARD_HEIGHT_PERCENT * SettingsPreferences.DEFAULT_KEYBOARD_HEIGHT_BOOST_PERCENT / 10000
                    }
                } else {
                    SettingsPreferences.getKeyboardHeightDp(this@XimeInputMethodService, screenIsLandscape)
                }
                // 悬浮卡片有自己的尺寸：用户调过就用调过的值，没调过沿用停靠键盘高再按可用高封顶
                val displayHeight = if (state.isFloatingMode) {
                    FloatingCardGeometry.floatingKeyboardHeightDp(
                        userHeightDp = SettingsPreferences.getFloatingHeightDp(this@XimeInputMethodService),
                        dockedHeightDp = orientationHeight.coerceAtMost(portraitScreenHeightDp * 8 / 10),
                        availableHeightDp = effectiveScreenH,
                    )
                } else {
                    orientationHeight.coerceAtMost(screenHeightDp * 8 / 10)
                }
                val oneHandedActive = !state.isFloatingMode &&
                    state.oneHandedMode != com.kingzcheung.xime.settings.OneHandedMode.OFF
                // 单手模式有独立的键盘尺寸：未调整过时沿用常规高度，调整过就只认单手值，
                // 与横屏/竖屏的常规高度互不覆盖。
                val oneHandedHeightDp = state.oneHandedHeightDp
                    .takeIf { it > 0 }
                    ?.coerceIn(screenHeightDp / 4, (screenHeightDp * 3) / 4)
                val keyboardHeight = if (state.showKeyboardResize) {
                    // 悬浮调节：预览值就是卡片键盘高，直接跟手；停靠调节仍按屏高铺底预览
                    if (state.isFloatingMode) state.resizePreviewHeightDp
                    else if (screenIsLandscape) (screenHeightDp * 7) / 10
                    else displayHeight.coerceAtLeast(screenHeightDp / 2)
                } else if (isHandwritingMode) {
                    screenHeightDp / 2
                } else if (oneHandedActive) {
                    oneHandedHeightDp ?: displayHeight
                } else {
                    displayHeight
                }
                val floatScale = if (state.isFloatingMode) FloatingCardGeometry.CARD_SCALE else 1f
                val floatingDragBarHeight = if (state.isFloatingMode) FloatingCardGeometry.DRAG_BAR_HEIGHT_DP else 0

                val density = LocalDensity.current
                // 实测：根容器底边与键面底边（px，窗口内坐标），用于算底部可用空白
                var keyboardRootBottomPx by remember { mutableStateOf(0) }
                var rootHeightPx by remember { mutableStateOf(0) }
                var keyboardBgTopPx by remember { mutableStateOf(0) }
                var keyboardBgBottomPx by remember { mutableStateOf(0) }
                var keyboardContentBottomPx by remember { mutableStateOf(0) }
                // 统一使用 View 层多类型检测的 insets，避免 Compose
                // navigationBars 恒为手势条高度导致与系统栏（三键导航）差异被抹平。
                val activeBottomPx = bottomInsetPxState.value
                val rawDp = if (activeBottomPx > 0) {
                    with(density) { activeBottomPx.toDp().value.toInt() }
                } else 0
                // 底部留白整体缩减量（dp）：让键盘比系统导航栏实际高度再低一点，
                // 键盘背景已 edge-to-edge 延伸到系统栏后，留白可小于系统栏高度。
                // 横屏手势区 inset 更大（约 32dp vs 竖屏 16dp），固定减 8 会留下过厚的
                // 底条（24dp，为竖屏 3 倍）；横屏多减一档到 16dp，仍足以盖住手势条。
                val bottomInsetShrinkDp = if (isLandscape) 16 else 8
                // 标准（三键）导航栏 inset 明显大于手势条，额外多减一点，
                // 让标准模式高度更接近抬高模式，但保留可辨识的差异。
                val extraShrinkDp = if (rawDp >= 120) 8 else 0
                val bottomSpaceDp = if (rawDp > 0) (rawDp - bottomInsetShrinkDp - extraShrinkDp).coerceAtLeast(0) else 0
                // 兜底仅用于彻底检测不到任何底部 inset 的场景（全屏沉浸），
                // 不再把已有差异（标准 44dp / 手势 16dp）强行垫平。
                val minBottomDp = 18
                // 贴底开关：导航栏/手势条隐藏时，系统 inset 仍可能回退出安全留白，
                // 导致键面离屏幕底边偏高。开启后按 0 处理，键面落到屏幕底边。
                // 底部工具条是「嵌入式」的：图标直接画在系统手势条/导航栏让出的那一条
                // 留白里，不抬高键盘、不额外占高度——键盘总高与关闭时完全一致。
                // 各类面板/详情页（剪贴板、表情、设置、工具栏详情、候选展开、快捷发送表单）
                // 会全屏覆盖键盘内容区；此时底部留白属于面板，不能再挂属于主键盘的工具按钮，
                // 否则按钮会浮在面板上，看起来错位、多余。
                val panelOrOverlayActive =
                    page is com.kingzcheung.xime.keyboard.KeyboardPage.Overlay ||
                    state.showEmojiPanel ||
                    state.toolPanelVisible ||
                    state.showQuickSendForm ||
                    keyboardViewModel.candidatePageExpanded.value
                // 底部工具按钮的实际可用留白：贴底模式直接算 0。
                // 只有真实留白达到 BOTTOM_BAR_MIN_GAP_DP 才显示，避免叠到功能键上。
                // 底部可用空白：优先用"实测值"（根容器底 - 键面底），
                // 因为系统给 IME 窗口的高度常常比我们算的 totalDp 多出一条导航栏，
                // 用公式估会少算（手势导航下甚至只剩 8dp），工具条因此被判为没地方放而永久隐藏。
                val activeBottomDp = if (state.keyboardFlushBottom) 0
                    else if (bottomSpaceDp == 0) minBottomDp else bottomSpaceDp
                val measuredBottomGapDp = with(density) {
                    (keyboardRootBottomPx - keyboardContentBottomPx).coerceAtLeast(0).toDp().value.toInt()
                }
                // 留白 = 键面下留白（设置项）+ 导航栏让位，再与实测值取大：
                // 实测只覆盖"内容盒下方"那一条，盒内的 keyBottomPadding 量不到，
                // 只信实测会在手势导航下得到 8dp → 工具条永不显示。
                val reservedBottomDp = state.keyboardBottomPaddingDp + activeBottomDp
                val bottomBarGapDp = if (state.keyboardFlushBottom) 0
                else maxOf(measuredBottomGapDp, reservedBottomDp)
                val bottomBarNeeded = !state.isFloatingMode &&
                    !state.showKeyboardResize &&
                    !panelOrOverlayActive &&
                    bottomBarGapDp >= BOTTOM_BAR_MIN_GAP_DP &&
                    SettingsPreferences.isBottomBarEnabled(this@XimeInputMethodService)
                val navBarDp = activeBottomDp.dp
                val hasNavBar = navBarDp > 0.dp
                // 左右边衬区：手机上键盘内容（候选栏 logo/收起按钮与按键区）避让挖孔/横屏导航栏；
                // 平板不避让（候选栏 logo/收起按钮靠边，见 CandidateBar）；浮动键盘可拖动，同样不避让。
                val isTabletDevice = com.kingzcheung.xime.ui.isTablet()
                val horizontalInsetDp = with(density) {
                    horizontalInsetPxState.value.first.toDp() to horizontalInsetPxState.value.second.toDp()
                }

                // 快捷发送 / 工具面板为"键盘上方的撑高面板"：显示时键盘总高增加面板高度（面板在键盘上方，
                // 不遮键盘按键），同时容器物理高度同步变大（updateHeight）→ IME insets 由系统确定性重算，
                // 关闭后容器还原，彻底避免 insets 残留与白色区域。
                // Overlay 页面（menubar/剪贴板/emoji 等）全屏覆盖键盘内容区：激活期间撑高面板
                // 不参与计算，否则 Overlay 页面会带上表单/工具面板的额外高度（容器整体被撑高）。
                val isOverlayPage = page is com.kingzcheung.xime.keyboard.KeyboardPage.Overlay
                val emojiSearchMode = com.kingzcheung.xime.ui.emoji.EmojiSearchInput.searchMode
                LaunchedEffect(emojiSearchMode) {
                    if (emojiSearchMode) textCommit.onNonImageInput()
                }
                val quickSendFormExtra = if (state.showQuickSendForm && !isOverlayPage) 200 else 0
                // 需与 ToolPanel 渲染高度一致（toolPanelHeightDp：内容自适应 + 上限），
                // 否则容器比面板多/少一截，键盘被拉高。
                // PASSIVE 纯展示面板走 Overlay 全屏覆盖（键盘窗口内容区），不撑高。
                val toolPanelExtra = if (state.toolPanelVisible &&
                    state.toolPanelDisplay != "PASSIVE" &&
                    !isOverlayPage
                ) {
                    com.kingzcheung.xime.ui.keyboard.toolPanelHeightDp(
                        hasControls = !state.toolPanelUiNodes.isNullOrEmpty(),
                    )
                } else 0
                val requestedKeyboardHeight = (keyboardHeight * floatScale).toInt()
                val hostAvailableDp = with(density) { hostAreaHeightPxState.value.toDp().value.toInt() }
                val minKeyboardDp = minOf(requestedKeyboardHeight, KeyboardHostFit.MIN_CONTENT_HEIGHT_DP)
                val fixedDp = if (state.isFloatingMode) floatingDragBarHeight + floatingMinY else reservedBottomDp
                val emojiBudget = com.kingzcheung.xime.ui.emoji.emojiSearchBudgetDp(
                    effectiveScreenH, hostAvailableDp, fixedDp + quickSendFormExtra + toolPanelExtra, minKeyboardDp,
                )
                val emojiPanelExtra = com.kingzcheung.xime.ui.emoji.emojiPanelExtraHeightDp(
                    showPanel = state.showEmojiPanel,
                    searchMode = emojiSearchMode,
                    keyboardHidden = com.kingzcheung.xime.ui.emoji.EmojiSearchInput.keyboardHidden,
                    availableExtraBudget = emojiBudget,
                )
                val overlayPanelExtra = quickSendFormExtra + toolPanelExtra + emojiPanelExtra
                SideEffect {
                    val overlayActive = overlayPanelExtra > 0
                    if (glassOverlayActive != overlayActive) {
                        glassOverlayActive = overlayActive
                        if (SettingsPreferences.getGlassBlurMode(this@XimeInputMethodService) ==
                            SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW
                        ) {
                            window.window?.let(::applyMainWindowGlassBlur)
                        }
                    }
                }

                // 键盘内容高度 = 期望值 ∩ 宿主承载区预算。
                // 独立 IME 面板（如 Horizon OS 悬浮面板）只给键盘一段区域，而 configuration
                // 上报的屏高是整块虚拟屏：按屏高百分比算出的高度会超出承载区，容器贴底后
                // 顶边落到窗口外，只剩最后两行可见。手机/平板承载区 = 整屏，期望高度恒小于
                // 预算 → 结果与改动前完全一致。
                val hostConstrained = isHostConstrained()
                val effectiveKeyboardHeight = if (emojiPanelExtra > 0) {
                    minOf(requestedKeyboardHeight, minKeyboardDp + emojiBudget - emojiPanelExtra)
                } else if (state.isFloatingMode || state.showKeyboardResize) {
                    requestedKeyboardHeight
                } else {
                    KeyboardHostFit.fitContentHeightDp(
                        requestedDp = requestedKeyboardHeight,
                        hostHeightDp = hostAvailableDp,
                        reservedDp = state.keyboardBottomPaddingDp + activeBottomDp + floatingDragBarHeight,
                        extraPanelDp = overlayPanelExtra,
                    )
                }
                val floatingCardContentHeight = effectiveKeyboardHeight + floatingDragBarHeight
                val floatingWidthPercent = if (state.floatingResize && state.showKeyboardResize) {
                    FloatingCardGeometry.widthPercentForMargins(minOf(screenWidthDp, screenHeightDp), screenWidthDp, state.resizePreviewMarginStartDp, state.resizePreviewMarginEndDp)
                } else SettingsPreferences.getFloatingWidthPercent(this@XimeInputMethodService)
                // 仅夹取生效时打一行，便于无真机的验证（"是否真的被承载区收缩了"）
                LaunchedEffect(hostAvailableDp, effectiveKeyboardHeight) {
                    if (effectiveKeyboardHeight < requestedKeyboardHeight) {
                        Log.i(
                            "XimeImeGeometry",
                            "host=${hostAvailableDp}dp requested=${requestedKeyboardHeight}dp -> ${effectiveKeyboardHeight}dp"
                        )
                    }
                }
                // 兜底：承载区受限时调节页的确定/取消按钮会落到可见区外（关不掉），强制退出
                LaunchedEffect(hostConstrained) {
                    if (hostConstrained && uiState.value.showKeyboardResize) {
                        uiState.value = uiState.value.copy(showKeyboardResize = false)
                    }
                }

                XimeTheme(darkTheme = isDarkTheme, themeId = state.themeId) {
                    val minimalPowerMode = com.kingzcheung.xime.ui.theme.MinimalPowerMode.enabled
                    LaunchedEffect(minimalPowerMode) {
                        if (minimalPowerMode) {
                            glassBlurWindows.values.forEach { it.setVisible(false) }
                        } else {
                            glassSurfaceBounds.toMap().forEach { (name, bounds) ->
                                updateGlassSurface(name, bounds)
                            }
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { c ->
                                val b = c.boundsInRoot()
                                keyboardRootBottomPx = b.bottom.toInt()
                                rootHeightPx = (b.bottom - b.top).toInt()
                            },
                    ) {
                        // 窗口、背景和内容共用同一高度，浏览表情时沿用键盘尺寸。
                        val contentHeight = if (state.showKeyboardResize) state.resizePreviewHeightDp
                            else floatingCardContentHeight + overlayPanelExtra
                        val totalDp = if (state.isCompact || state.isFloatingMode) effectiveScreenH
                            else contentHeight + state.keyboardBottomPaddingDp + activeBottomDp
                        val mainGlassVisible = mainWindowGlassBlurVisible
                        val systemGlassAvailable = crossWindowGlassAvailable
                        SideEffect {
                            keyboardContainer.updateHeight(totalDp)
                            val splitConfigured = resources.configuration.orientation ==
                                android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                                SettingsPreferences.isLandscapeSplitKeyboardEnabled(this@XimeInputMethodService)
                            val canConstrainWindow = mainGlassVisible && mainWindowGlassBlurRequested &&
                                com.kingzcheung.xime.ui.theme.GlassEffect.enabled && systemGlassAvailable &&
                                currentGlassConfig().blurRadiusDp > 0f &&
                                totalDp > 0 && !splitConfigured &&
                                !state.isFloatingMode && !state.isCompact &&
                                state.oneHandedMode == com.kingzcheung.xime.settings.OneHandedMode.OFF &&
                                !glassSplitActive && !glassOverlayActive &&
                                state.keyboardMarginStartDp == 0 && state.keyboardMarginEndDp == 0 &&
                                !hostConstrained && !state.showKeyboardResize
                            val measuredHeight = with(density) { totalDp.dp.roundToPx() }
                            mainWindowGlassBlurBounds = if (canConstrainWindow && measuredHeight > 0) {
                                android.graphics.Rect(
                                    0, 0, window.window?.decorView?.width ?: 0, measuredHeight,
                                )
                            } else null
                            window.window?.let { win ->
                                applyKeyboardWindowHeight(
                                    win,
                                    mainWindowGlassBlurBounds?.height(),
                                )
                                applyMainWindowGlassBlur(win)
                                win.decorView?.requestApplyInsets()
                            }
                        }
                        val kbColors = KeysConfigHelper.getKeyboardColors()
                        val longToColor: (Long) -> androidx.compose.ui.graphics.Color = { if (it == 0L)  { androidx.compose.ui.graphics.Color(0xE61E1E1E) } else if (it > 0xFFFFFF) { androidx.compose.ui.graphics.Color(it) } else { androidx.compose.ui.graphics.Color(0xFF000000 or it) } }
                        val isDark = isDarkTheme
                        val cardBg = if (isDark) longToColor(com.kingzcheung.xime.settings.KeyboardColorsConfig.FALLBACK_BG_DARK) else longToColor(com.kingzcheung.xime.settings.KeyboardColorsConfig.FALLBACK_BG_LIGHT)
                        val candidateTextCol = com.kingzcheung.xime.ui.theme.KeyboardThemes.getCandidateTextColorOverride(state.themeId, isDark)
                            ?: if (isDark) longToColor(kbColors.candidateTextColorDark) else longToColor(kbColors.candidateTextColor)
                        val accentCol = com.kingzcheung.xime.ui.theme.KeyboardThemes.getAccentColor(state.themeId, isDark)
                        val selectedTextCol = com.kingzcheung.xime.ui.theme.KeyboardThemes.getCandidateSelectedTextColor(state.themeId, isDark)
                        val rootTheme = com.kingzcheung.xime.ui.theme.KeyboardThemes.getThemeById(state.themeId)
                        // 根背景必须跟主题走：此前固定用 FALLBACK 灰，导致自定义键盘背景/纯黑主题不生效。
                        val keyboardBgColor = if (isDark) rootTheme.keyboardBgDark else rootTheme.keyboardBgLight
                        if (state.isCompact && (cand.candidates.isNotEmpty() || cand.isShowingRecentClipboard || cand.inputText.isNotEmpty())) {
                            HardwareKeyboardCandidateBar(
                                inputText = cand.inputText,
                                preeditText = cand.preeditText,
                                // 紧凑/浮空候选栏只渲染文本：图片位替换为「图片」标签，
                                // 长度与顺序不变（点选索引仍与 recentClipboardItemsState 对齐）
                                candidates = cand.candidates.mapIndexed { i, text ->
                                    if (cand.isShowingRecentClipboard &&
                                        recentClipboardItemsState.value.getOrNull(i)?.isImage == true
                                    ) {
                                        tr(R.string.s_tupian_2)
                                    } else {
                                        text
                                    }
                                },
                                hasNextPage = cand.hasNextPage,
                                hasPrevPage = cand.hasPrevPage,
                                cursorX = state.cursorX,
                                cursorY = state.cursorY,
                                cursorVisible = state.cursorVisible,
                                highlightIndex = highlightIndex.intValue,
                                cardBackgroundColor = cardBg,
                                candidateComments = cand.candidateComments,
                                isDarkTheme = isDark,
                                candidateTextColor = candidateTextCol,
                                activeColor = accentCol,
                                selectedTextColor = selectedTextCol,
                            )
                        } else if (state.isCompact) {
                            Box(modifier = Modifier.fillMaxSize())
                        } else {
                        // 非浮动：背景与键盘内容同区域，贴底覆盖键盘内容高度 + 底部导航栏留白，
                        // 键盘内容通过 offset 上移 activeBottomDp 留出导航栏空间（对齐参考实现 bottomPaddingSpace）。
                        // 浮动模式：卡片由 KeyboardView 内部 FloatingKeyboardContainer 自绘背景与定位，此处不做背景/偏移。
                        // 键盘宽度调节：左右边距各自独立内收（可整体偏移），背景随内容同宽
                        // （调节进行中用预览值，拖动实时跟随；非调节用已保存值）
                        val keyboardMarginStartDp = if (state.showKeyboardResize) state.resizePreviewMarginStartDp else state.keyboardMarginStartDp
                        val keyboardMarginEndDp = if (state.showKeyboardResize) state.resizePreviewMarginEndDp else state.keyboardMarginEndDp
                        // 单手模式：把留白集中到另一侧，键盘整体收窄并贴边。
                        // 调节键盘尺寸时临时不生效，保证调节层按全宽测量、手柄位置不跳。
                        val oneHandedModeForLayout =
                            if (state.showKeyboardResize || state.isFloatingMode) {
                                com.kingzcheung.xime.settings.OneHandedMode.OFF
                            } else {
                                state.oneHandedMode
                            }
                        // 单手键盘宽度：调整过用专用宽度，否则默认 88% 屏宽
                        val oneHandedGapDp = if (oneHandedModeForLayout ==
                            com.kingzcheung.xime.settings.OneHandedMode.OFF
                        ) {
                            0
                        } else {
                            val width = state.oneHandedWidthDp.takeIf { it > 0 }
                                ?: (screenWidthDp * com.kingzcheung.xime.settings.OneHandedMode.WIDTH_RATIO).toInt()
                            com.kingzcheung.xime.settings.OneHandedMode.gapDpForWidth(screenWidthDp, width)
                        }
                        val (effectiveMarginStartDp, effectiveMarginEndDp) =
                            com.kingzcheung.xime.settings.OneHandedMode.marginsWithGap(
                                mode = oneHandedModeForLayout,
                                gapDp = oneHandedGapDp,
                                baseStartDp = keyboardMarginStartDp,
                                baseEndDp = keyboardMarginEndDp,
                            )
                        if (!state.isFloatingMode) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height((contentHeight + state.keyboardBottomPaddingDp + activeBottomDp).dp)
                                    .padding(start = effectiveMarginStartDp.dp, end = effectiveMarginEndDp.dp)
                                    .align(androidx.compose.ui.Alignment.BottomCenter)
                                    .onGloballyPositioned { c ->
                                        val b = c.boundsInRoot()
                                        keyboardBgTopPx = b.top.toInt()
                                        keyboardBgBottomPx = b.bottom.toInt()
                                        // 玻璃：键盘背后那块系统模糊面按"窗口坐标"跟键盘矩形走
                                        val origin = c.positionInWindow()
                                        val size = c.size
                                        // 候选栏上方 overlay 面板（工具面板/快捷发送）撑高了容器；
                                        // 模糊面只跟键盘本体，从 overlayPanelExtra 像素处才开始。
                                        val overlayOffsetPx = with(density) { overlayPanelExtra.dp.toPx() }.toInt()
                                        updateGlassBlur(
                                            android.graphics.Rect(
                                                origin.x.toInt(), origin.y.toInt() + overlayOffsetPx,
                                                origin.x.toInt() + size.width, origin.y.toInt() + size.height,
                                            )
                                        )
                                    }
                                    // 键盘顶部样式：圆角档裁上两角；柔化档在背景之上叠一层上沿渐变
                                    .clip(
                                        com.kingzcheung.xime.ui.theme.keyboardEdgeShape(
                                            com.kingzcheung.xime.ui.theme.KeyboardTopStyles.current,
                                            SettingsPreferences.roundedKeyboardBottom(this@XimeInputMethodService),
                                        )
                                    )
                                    // 玻璃效果：背板按背景不透明度透出下层应用（浅色默认 0.2、深色 0.8）
                                    // 系统关了跨窗口模糊（省电/无障碍）时没有磨砂托底，背板退回不透明，避免文字压在清晰的宿主画面上
                                    .alpha(
                                        if (com.kingzcheung.xime.ui.theme.GlassEffect.enabled && canRenderTransparentGlassBackdrop()) {
                                            currentGlassConfig().backgroundOpacity
                                        } else 1f
                                    )
                                    .keyboardBackground(rootTheme.keyboardBackground, isDark, keyboardBgColor)
                                    .then(Modifier.keyboardTopSoftEdge(keyboardBgColor))
                                    // 不加边缘描边：此前整圈 border 在深色底上显成左右两条白线；
                                    // 它的上沿本就被上层内容 Box 盖住，实际只有左右两侧露出来，去掉不影响观感。
                            )
                        }
                        Box(
                            modifier = Modifier

                                .fillMaxWidth()
                                .height(
                                    if (state.isFloatingMode) effectiveScreenH.dp
                                    else (contentHeight + state.keyboardBottomPaddingDp).dp
                                )
                                .align(androidx.compose.ui.Alignment.BottomCenter)
                                .then(if (state.isFloatingMode) Modifier else Modifier.offset(y = (-activeBottomDp).dp))
                                .onGloballyPositioned { c ->
                                    keyboardContentBottomPx = c.boundsInRoot().bottom.toInt()
                                }
                                .then(
                                    // 手机：键盘内容整体避入左右边衬区（挖孔/横屏导航栏）；平板不避让。
                                    // 宽度调节的左右边距两种设备都生效（边距为 0 时与原行为一致）
                                    if (state.isFloatingMode) Modifier
                                    else if (isTabletDevice) Modifier.padding(
                                        start = effectiveMarginStartDp.dp,
                                        end = effectiveMarginEndDp.dp,
                                    )
                                    else Modifier.padding(
                                        start = horizontalInsetDp.first + effectiveMarginStartDp.dp,
                                        end = horizontalInsetDp.second + effectiveMarginEndDp.dp,
                                    )
                                )
                        ) {
                        CompositionLocalProvider(LocalStretchFactor provides state.stretchFactor) {
                            // 注意：kbState 只承载键盘按键/布局状态，不承载候选数据。
                            // 候选数据单独通过 candidateState 传给 KeyboardView。
                            // remember 的 key 均为候选无关依赖：候选变化时 kbState 实例保持不变，
                            // KeyboardView（按键区）跳过重组，只有读取 candidateState 的候选栏重组，
                            // 避免长按退格时高频候选更新触发整个键盘重组导致候选栏闪烁。
                            val floatingOffsetY = if (state.isFloatingMode && emojiPanelExtra > 0) {
                                FloatingCardGeometry.clampOffsetY(state.floatingOffsetY, floatingMinY, effectiveScreenH, contentHeight)
                            } else state.floatingOffsetY
                            val kbState = remember(
                                state,
                                isDarkTheme,
                                effectiveKeyboardHeight,
                                hostConstrained,
                                floatingOffsetY,
                            isHandwritingMode,
                            clipboardItemsState.value,
                            quickSendItemsState.value,
                            recentClipboardItemsState.value,
                            calculatorEngine.isActive(),
                            ) {
                                KeyboardUiState(
                                    isAsciiMode = state.isAsciiMode,
                                    hasSelection = state.hasSelection,
                                    schemaName = state.schemaName,
                                    currentSchemaId = state.currentSchemaId,
                                    schemas = state.schemas,
                                    schemaSwitches = state.schemaSwitches,
                                    enterKeyText = state.enterKeyText,
                                    isDarkTheme = isDarkTheme,
                                    darkMode = state.darkMode,
                                    themeId = state.themeId,
                                    keyboardHeightDp = effectiveKeyboardHeight,
                                    keyboardBottomPaddingDp = if (state.isFloatingMode) 0 else state.keyboardBottomPaddingDp,
                                    clipboardItems = clipboardItemsState.value,
                                    quickSendItems = quickSendItemsState.value,
                                    recentClipboardItems = recentClipboardItemsState.value,
                                    isVoiceMode = state.isVoiceMode,
                                    voiceSticky = state.voiceSticky,
                                    voiceBottomActive = state.voiceButtonState.bottomActive,
                                    voiceLeftActive = state.voiceButtonState.leftActive,
                                    voiceRightActive = state.voiceButtonState.rightActive,
                                    voicePluginName = state.voicePluginName,
                                    voiceRecognitionState = state.voiceRecognitionState,
                                    voiceRecognizedText = state.voiceRecognizedText,
                                    isSttEnabled = state.isSttEnabled,
                                    privacyInputEnabled = state.privacyInputEnabled,
                                    showClearUndoPrompt = state.showClearUndoPrompt,
                                    clearNotice = state.clearNotice,
                                    toolbarButtons = state.toolbarButtons,
                                    toolbarPluginButtons = state.toolbarPluginButtons,
                                    isCalculatorMode = calculatorEngine.isActive(),
                                    inputSessionId = state.inputSessionId,
                                    isInputSessionRestarting = state.isInputSessionRestarting,
                                    isFloatingMode = state.isFloatingMode,
                                    floatingWidthPercent = floatingWidthPercent,
                                    oneHandedMode = state.oneHandedMode,
                                    isHostConstrained = hostConstrained,
                                    isHandwritingMode = isHandwritingMode,
                                    floatingOffsetX = state.floatingOffsetX,
                                    floatingOffsetY = floatingOffsetY,
                                    t9ResetSignal = state.t9ResetSignal,
                                    swipeCancelEpoch = state.swipeCancelEpoch,
                                    t9RightCandidateSelectedCount = state.t9RightCandidateSelectedCount,
                                    t9SelectedCandidatePinyin = state.t9SelectedCandidatePinyin,
                                    showEmojiPanel = state.showEmojiPanel,
                                    showQuickSendForm = state.showQuickSendForm,
                                    quickSendFormFocused = state.quickSendFormFocused,
                                    quickSendEditingItemId = state.quickSendEditingItemId,
                                    quickSendEditingItemText = state.quickSendEditingItemText,
                                    quickSendEditingItemCode = state.quickSendEditingItemCode,
                                    quickSendEditClipboardItemId = state.quickSendEditClipboardItemId,
                                    toolPanelVisible = state.toolPanelVisible,
                                    toolPanelInputFocused = state.toolPanelInputFocused,
                                    toolPanelPluginId = state.toolPanelPluginId,
                                    toolPanelTitle = state.toolPanelTitle,
                                    toolPanelPrefillText = state.toolPanelPrefillText,
                                    toolPanelItems = state.toolPanelItems,
                                    toolPanelLoading = state.toolPanelLoading,
                                    toolPanelRequestEpoch = state.toolPanelRequestEpoch,
                                    toolPanelDisplay = state.toolPanelDisplay,
                                    toolPanelUiNodes = state.toolPanelUiNodes,
                                    clipboardSyncEnabled = state.clipboardSyncEnabled,
                                )
                            }
                            // 覆盖页（菜单/剪贴板/表情等）激活时清除内联建议：
                            // InlineContentView 由独立 surface 支撑，其子 surface 合成在
                            // 窗口自身内容之上，Compose 覆盖层即使不透明也遮不住，
                            // 建议会浮在剪贴板/菜单面板上方（表现为候选栏位置内容重叠）。
                            // 与开始输入时 dismissInlineSuggestions 同语义，均含 surface
                            // 释放（InlineSuggestionViews.releaseAll）；覆盖页关闭后由
                            // 宿主 app 重新下发建议。
                            val isOverlayActive = keyboardViewModel.page
                                .collectAsState().value is KeyboardPage.Overlay
                            LaunchedEffect(isOverlayActive) {
                                if (isOverlayActive) dismissInlineSuggestions()
                            }
                            val callbacks = rememberImeKeyboardCallbacks(this@XimeInputMethodService, floatingMinY)
                            keyboardCallbacks = callbacks
                            val hapticView = LocalView.current
                            KeyboardView(
                                viewModel = keyboardViewModel,
                                state = kbState,
                                emojiPanelExtraDp = emojiPanelExtra,
                                candidateState = candidateState,
                                voiceAmplitudeState = this@XimeInputMethodService.voiceAmplitudeState,
                                voiceSpectrumState = this@XimeInputMethodService.voiceSpectrumState,
                                callbacks = callbacks,
                                inlineSuggestions = inlineSuggestionManager?.suggestions.orEmpty(),
                                // 非按键交互（符号/表情面板、菜单栏、候选栏按钮）的振动，
                                // 语义与按键按下反馈完全一致（模式/时长/振幅走同一配置）
                                onHapticFeedback = { feedbackManager.hapticFeedback(hapticView) },
                                onCardPositioned = { left: Int, top: Int, right: Int, bottom: Int ->
                                    val cardHeightPx = bottom - top
                                    if (cardHeightPx > 0) {
                                        // 实测矩形（窗口坐标）是触摸区与拖动钳制的唯一真源
                                        floatingCardBounds = FloatingCardGeometry.CardBounds(left, top, right, bottom)
                                        currentFloatingCardHeightDp = (cardHeightPx / density.density).roundToInt()
                                    }
                                },
                            )
                           }
                           clipboardHint?.let { hint ->
                               androidx.compose.runtime.DisposableEffect(state.isFloatingMode) {
                                   onDispose { imageHintBounds = null }
                               }
                               if (BuildConfig.IMAGE_COMMIT_TRACE) {
                                   LaunchedEffect(hint) { textCommit.onImageHintShown(hint) }
                               }
                               val keepRowClear = candidateState.value.isShowingRecentClipboard
                               Surface(
                                   modifier = Modifier.align(Alignment.TopCenter)
                                       .padding(top = if (keepRowClear) 48.dp else 4.dp)
                                       .onGloballyPositioned { coords ->
                                           if (!state.isFloatingMode) return@onGloballyPositioned
                                           val origin = coords.positionInWindow()
                                           val left = origin.x.roundToInt()
                                           val top = origin.y.roundToInt()
                                           imageHintBounds = android.graphics.Rect(
                                               left, top, left + coords.size.width, top + coords.size.height,
                                           )
                                       },
                                   shape = RoundedCornerShape(16.dp),
                                   color = MaterialTheme.colorScheme.inverseSurface,
                                   contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                               ) {
                                   Row(verticalAlignment = Alignment.CenterVertically) {
                                       Text(
                                           hint.message, style = MaterialTheme.typography.bodyMedium,
                                           modifier = Modifier.weight(1f, fill = false)
                                               .padding(horizontal = 16.dp, vertical = 8.dp),
                                       )
                                       hint.onPaste?.let { paste ->
                                           TextButton(onClick = paste) {
                                               Text(tr(R.string.s_zhantie), color = MaterialTheme.colorScheme.inversePrimary)
                                           }
                                       }
                                       IconButton(onClick = { hint.onDismiss?.invoke(ImageTraceDetail.CLOSE_BUTTON.name) }) {
                                           Icon(Icons.Filled.Close, contentDescription = tr(R.string.s_guanbi))
                                       }
                                   }
                               }
                           }
                           if (state.showKeyboardResize) {
                              // 键盘调节层：渲染在键盘内容 Box 内部，matchParentSize 与键盘
                              // 同一矩形——遮罩、四边手柄、三按钮与键盘像素级对齐，不存在
                              // 坐标复制误差。拖动中实时预览，「确定」才落盘；「取消」全部
                              // 还原；「重置」回默认（预览态，仍需确定）。边界收敛在
                              // KeyboardResizeBounds，覆盖层只上报合法绝对值。
                              KeyboardResizeOverlay(
                                  heightDp = state.resizePreviewHeightDp,
                                  bottomPaddingDp = if (state.isFloatingMode) 0 else state.keyboardBottomPaddingDp,
                                  floatingMode = state.isFloatingMode,
                                  marginStartDp = state.resizePreviewMarginStartDp,
                                  marginEndDp = state.resizePreviewMarginEndDp,
                                  // 悬浮卡片的高度区间按可用高算，不用停靠键盘的屏高百分比
                                  heightBoundsOverride = if (state.isFloatingMode) {
                                      FloatingCardGeometry.floatingHeightBoundsDp(effectiveScreenH)
                                  } else null,
                                  // 悬浮遮罩实际高 = 缩放后的键盘内容高，与可调高度不是同一个量
                                  overlayHeightDp = if (state.isFloatingMode) (state.resizePreviewHeightDp * FloatingCardGeometry.CARD_SCALE).roundToInt() else state.resizePreviewHeightDp,
                                  onHeightChange = { newHeight ->
                                      uiState.value = uiState.value.copy(resizePreviewHeightDp = newHeight)
                                  },
                                  onBottomPaddingChange = { newPadding ->
                                      if (!state.isFloatingMode) uiState.value = uiState.value.copy(keyboardBottomPaddingDp = newPadding)
                                  },
                                  onMarginStartChange = { newMargin ->
                                      uiState.value = uiState.value.copy(resizePreviewMarginStartDp = newMargin)
                                  },
                                  onMarginEndChange = { newMargin ->
                                      uiState.value = uiState.value.copy(resizePreviewMarginEndDp = newMargin)
                                  },
                                  onReset = {
                                      uiState.value = uiState.value.copy(
                                          resizePreviewHeightDp = if (state.isFloatingMode) {
                                              // 悬浮「重置」回到跟随停靠键盘高
                                              SettingsPreferences.getKeyboardHeightDp(this@XimeInputMethodService, false)
                                          } else SettingsPreferences.getDefaultKeyboardHeightDp(this@XimeInputMethodService, isLandscape),
                                          keyboardBottomPaddingDp = if (state.isFloatingMode) uiState.value.keyboardBottomPaddingDp else 0,
                                          resizePreviewMarginStartDp = 0,
                                          resizePreviewMarginEndDp = 0,
                                      )
                                  },
                                  onConfirm = {
                                      val snapshot = uiState.value
                                      if (snapshot.floatingResize) {
                                          // 悬浮卡片尺寸独立落盘：不动停靠键盘的高度与边距。
                                          // 左右手柄的收窄量换算成卡宽百分比（卡片始终水平居中）
                                          val portraitW = minOf(
                                              resources.configuration.screenWidthDp,
                                              resources.configuration.screenHeightDp,
                                          )
                                          val percent = FloatingCardGeometry.widthPercentForMargins(
                                              portraitW, screenWidthDp, snapshot.resizePreviewMarginStartDp, snapshot.resizePreviewMarginEndDp,
                                          )
                                          SettingsPreferences.setFloatingWidthPercent(
                                              this@XimeInputMethodService, percent)
                                          SettingsPreferences.setFloatingHeightDp(
                                              this@XimeInputMethodService, snapshot.resizePreviewHeightDp)
                                          uiState.value = snapshot.copy(
                                              showKeyboardResize = false,
                                              floatingResize = false,
                                              keyboardHeightDp = (snapshot.resizePreviewHeightDp *
                                                  FloatingCardGeometry.CARD_SCALE).roundToInt(),
                                          )
                                          return@KeyboardResizeOverlay
                                      }
                                      if (snapshot.oneHandedResize) {
                                          // 单手尺寸单独落盘：不碰横屏/竖屏的常规高度与宽度边距
                                          val screenW = resources.configuration.screenWidthDp
                                          val width = (screenW - snapshot.resizePreviewMarginStartDp -
                                              snapshot.resizePreviewMarginEndDp).coerceAtLeast(1)
                                          SettingsPreferences.setOneHandedHeightDp(
                                              this@XimeInputMethodService, snapshot.resizePreviewHeightDp)
                                          SettingsPreferences.setOneHandedWidthDp(
                                              this@XimeInputMethodService, width)
                                          uiState.value = snapshot.copy(
                                              showKeyboardResize = false,
                                              oneHandedResize = false,
                                              oneHandedHeightDp = snapshot.resizePreviewHeightDp,
                                              oneHandedWidthDp = width,
                                          )
                                          return@KeyboardResizeOverlay
                                      }
                                      schemaController.setKeyboardHeight(snapshot.resizePreviewHeightDp)
                                      SettingsPreferences.setKeyboardBottomPaddingDp(this@XimeInputMethodService, snapshot.keyboardBottomPaddingDp)
                                      SettingsPreferences.setKeyboardMarginStartDp(
                                          this@XimeInputMethodService,
                                          snapshot.resizePreviewMarginStartDp,
                                          SettingsPreferences.isLandscapeNow(this@XimeInputMethodService),
                                      )
                                      SettingsPreferences.setKeyboardMarginEndDp(
                                          this@XimeInputMethodService,
                                          snapshot.resizePreviewMarginEndDp,
                                          SettingsPreferences.isLandscapeNow(this@XimeInputMethodService),
                                      )
                                      uiState.value = snapshot.copy(
                                          showKeyboardResize = false,
                                          keyboardHeightDp = snapshot.resizePreviewHeightDp,
                                          keyboardMarginStartDp = snapshot.resizePreviewMarginStartDp,
                                          keyboardMarginEndDp = snapshot.resizePreviewMarginEndDp,
                                      )
                                  },
                                  // 单手调节只露出"内侧"边的宽度手柄：贴边那侧锁死，确认后宽度才不会被抹平
                                  allowMarginStartDrag = !state.oneHandedResize ||
                                      !com.kingzcheung.xime.settings.OneHandedMode.isKeyboardOnLeft(state.oneHandedMode),
                                  allowMarginEndDrag = !state.oneHandedResize ||
                                      com.kingzcheung.xime.settings.OneHandedMode.isKeyboardOnLeft(state.oneHandedMode),
                                  onCancel = {
                                      if (uiState.value.floatingResize) {
                                          // 悬浮尺寸取消：只清预览态，停靠键盘尺寸本来没被改过
                                          uiState.value = uiState.value.copy(
                                              showKeyboardResize = false,
                                              floatingResize = false,
                                          )
                                          return@KeyboardResizeOverlay
                                      }
                                      if (uiState.value.oneHandedResize) {
                                          uiState.value = uiState.value.copy(
                                              showKeyboardResize = false,
                                              oneHandedResize = false,
                                          )
                                          return@KeyboardResizeOverlay
                                      }
                                      val restoreHeight = SettingsPreferences.getKeyboardHeightDp(this@XimeInputMethodService, isLandscape)
                                      val restoreStart = SettingsPreferences.getKeyboardMarginStartDp(
                                          this@XimeInputMethodService,
                                          SettingsPreferences.isLandscapeNow(this@XimeInputMethodService),
                                      )
                                      val restoreEnd = SettingsPreferences.getKeyboardMarginEndDp(
                                          this@XimeInputMethodService,
                                          SettingsPreferences.isLandscapeNow(this@XimeInputMethodService),
                                      )
                                      uiState.value = uiState.value.copy(
                                          showKeyboardResize = false,
                                          keyboardHeightDp = restoreHeight,
                                          resizePreviewHeightDp = restoreHeight,
                                          keyboardBottomPaddingDp = SettingsPreferences.getKeyboardBottomPaddingDp(this@XimeInputMethodService),
                                          keyboardMarginStartDp = restoreStart,
                                          resizePreviewMarginStartDp = restoreStart,
                                          keyboardMarginEndDp = restoreEnd,
                                          resizePreviewMarginEndDp = restoreEnd,
                                      )
                                  },
                                  // 悬浮卡片可以拖到任意位置，遮罩必须跟着卡片走（与 FloatingKeyboardContainer 同款几何），
                                  // 否则调节层停在窗口底部的原停靠位置，与卡片错位
                                  modifier = if (state.isFloatingMode) {
                                      Modifier
                                          .fillMaxWidth(
                                              FloatingCardGeometry.widthFraction(
                                                  minOf(screenWidthDp, screenHeightDp),
                                                  screenWidthDp,
                                                  floatingWidthPercent,
                                              )
                                          )
                                          .height(effectiveKeyboardHeight.dp)
                                          .align(androidx.compose.ui.Alignment.BottomCenter)
                                          .offset(x = state.floatingOffsetX.dp, y = (-(state.floatingOffsetY + floatingDragBarHeight)).dp)
                                  } else Modifier.matchParentSize()
                              )
                          }
                           }
                            // 方案部署（编译词库）期间：键盘上盖一层 loading，
                            // 让用户知道是「在编译」而不是「卡死」
                            val deployingNow = com.kingzcheung.xime.rime.RimeDeploymentState
                                .deploying.collectAsState().value
                            if (deployingNow) {
                                Box(
                                    modifier = Modifier
                                        .matchParentSize()
                                        .background(Color.Black.copy(alpha = 0.45f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        CircularProgressIndicator(color = Color.White)
                                        Spacer(Modifier.height(12.dp))
                                        Text(text = "正在部署词库，请稍候…", color = Color.White)
                                    }
                                }
                            }
                            if (!state.isFloatingMode && navBarDp > 0.dp) {
                                Spacer(modifier = Modifier.fillMaxWidth().height(navBarDp))
                            }
                            // 底部工具条（嵌入式）：画在根 Box 的最后层，位于键盘内容之上，
                            // 只占用系统手势条/导航栏让出的留白，不改变键盘高度。
                            if (bottomBarNeeded) {
                                // 高度严格取真实可用留白（不超过设计上限）：按钮永远落在留白里，
                                // 不会上溢压到功能键。留白越大按钮越大，但上限 44dp。
                                // 用满整条留白（上限 56dp）：工具条与留白同高，图标才会真正居中，
                                // 而不是贴在留白底部。
                                val bottomBarBandDp = bottomBarGapDp.coerceAtMost(BOTTOM_BAR_BAND_DP)
                                // 工具条与键盘同宽：单手模式下跟着键盘收窄，不留按钮在留白里
                                val barOneHandedGapDp = if (state.oneHandedMode ==
                                    com.kingzcheung.xime.settings.OneHandedMode.OFF
                                ) {
                                    0
                                } else {
                                    val width = state.oneHandedWidthDp.takeIf { it > 0 }
                                        ?: (screenWidthDp * com.kingzcheung.xime.settings.OneHandedMode.WIDTH_RATIO).toInt()
                                    com.kingzcheung.xime.settings.OneHandedMode.gapDpForWidth(screenWidthDp, width)
                                }
                                val (bottomBarStartDp, bottomBarEndDp) =
                                    com.kingzcheung.xime.settings.OneHandedMode.marginsWithGap(
                                        mode = state.oneHandedMode,
                                        gapDp = barOneHandedGapDp,
                                        baseStartDp = state.keyboardMarginStartDp,
                                        baseEndDp = state.keyboardMarginEndDp,
                                    )
                                com.kingzcheung.xime.ui.keyboard.BottomToolBar(
                                    left = com.kingzcheung.xime.settings.BottomBarAction.fromName(
                                        SettingsPreferences.bottomBarLeft(this@XimeInputMethodService)
                                    ),
                                    right = com.kingzcheung.xime.settings.BottomBarAction.fromName(
                                        SettingsPreferences.bottomBarRight(this@XimeInputMethodService)
                                    ),
                                    tint = candidateTextCol,
                                    onAction = { action -> onBottomBarAction(action) },
                                    // 中间留白横向滑动移动光标
                                    onCursorMove = { step -> moveCursor(step) },
                                    barHeightDp = bottomBarBandDp.toFloat(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(bottomBarBandDp.dp)
                                        .padding(start = bottomBarStartDp.dp, end = bottomBarEndDp.dp)
                                        .align(androidx.compose.ui.Alignment.BottomCenter),
                                )
                            }
                            // 单手模式控制钮：四角箭头(退出)/换边/调大小，画在键盘留白里。
                            // 垂直居中要排除键盘底部那条留白（设置留白 + 导航栏让位），
                            // 否则居中会整体偏下；故先铺一个"去底部留白"的全高容器再居中。
                            if (!state.isFloatingMode && !state.showKeyboardResize &&
                                state.oneHandedMode != com.kingzcheung.xime.settings.OneHandedMode.OFF
                            ) {
                                val keyboardOnLeft = com.kingzcheung.xime.settings.OneHandedMode
                                    .isKeyboardOnLeft(state.oneHandedMode)
                                // 居中基准 = 键盘背景块（用户看到的那一整块）的垂直中点。
                                // 根 Box 只是它的一部分（候选栏在根 Box 之上、底部 inset 在其下方），
                                // 直接按根 Box 居中会随导航方式/候选栏高度偏移。
                                val oneHandedCenterShiftDp = with(density) {
                                    val blockCenterPx = (keyboardBgTopPx + keyboardBgBottomPx) / 2f
                                    // 容器去掉底部留白后才是按钮列的中心
                                    val padPx = (state.keyboardBottomPaddingDp + activeBottomDp).dp.toPx()
                                    ((blockCenterPx - rootHeightPx / 2f - padPx / 2f).toDp().value)
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(
                                            bottom = (state.keyboardBottomPaddingDp + activeBottomDp).dp
                                        )
                                ) {
                                    com.kingzcheung.xime.ui.keyboard.OneHandedControls(
                                        keyboardOnLeft = keyboardOnLeft,
                                        tint = candidateTextCol,
                                        onToggleSide = {
                                            setOneHandedMode(
                                                com.kingzcheung.xime.settings.OneHandedMode
                                                    .nextSide(state.oneHandedMode)
                                            )
                                        },
                                        onExit = {
                                            setOneHandedMode(com.kingzcheung.xime.settings.OneHandedMode.OFF)
                                        },
                                        onResize = { startOneHandedResize() },
                                        modifier = Modifier
                                            .align(
                                                if (keyboardOnLeft) androidx.compose.ui.Alignment.CenterEnd
                                                else androidx.compose.ui.Alignment.CenterStart
                                            )
                                            .offset(y = oneHandedCenterShiftDp.dp)
                                            .padding(
                                                start = if (keyboardOnLeft) 0.dp else 16.dp,
                                                end = if (keyboardOnLeft) 16.dp else 0.dp,
                                            ),
                                    )
                                }
                            }
                            // 悬浮拖到底部的停靠提示光：必须是根 Box 最后一个子级
                            // （画在键盘内容之上）——第一版画在卡片后面，手势导航设备上
                            // minY=0、卡片底边贴住窗口底边，光晕几乎全被卡片挡住而不可见。
                            // 颜色取主题强调色；x 含 offsetX 与卡片对齐。
                            if (state.isFloatingMode && floatingExitHintState.value) {
                                FloatingExitGlow(
                                    offsetXdp = state.floatingOffsetX,
                                    cardWidthDp = FloatingCardGeometry.floatingCardWidthDp(
                            minOf(screenWidthDp, screenHeightDp), screenWidthDp,
                            SettingsPreferences.getFloatingWidthPercent(this@XimeInputMethodService),
                        ),
                                    bottomGapDp = floatingMinY,
                                    glowColor = accentCol,
                                    modifier = Modifier
                                        .align(androidx.compose.ui.Alignment.BottomCenter)
                                        .offset(x = state.floatingOffsetX.dp),
                                )
                            }
                       }
                      }
                 }
             }
         }
        
        keyboardContainer.addView(composeView)

        applyWindowBackground()

        ImeLatencyTrace.onCreateInputViewDone()
        return keyboardContainer
    }

    private fun applyKeyboardWindowHeight(win: Window, heightPx: Int? = null) {
        val target = heightPx?.takeIf {
            mainWindowGlassBlurVisible && mainWindowGlassBlurRequested && it > 0 &&
                com.kingzcheung.xime.ui.theme.GlassEffect.enabled && windowBlurAvailable() &&
                currentGlassConfig().blurRadiusDp > 0f
        }
            ?: android.view.ViewGroup.LayoutParams.MATCH_PARENT
        if (win.attributes.height != target) {
            win.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, target)
        }
    }

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        applyKeyboardWindowHeight(win, mainWindowGlassBlurBounds?.height())
        win.decorView?.requestApplyInsets()
    }

    override fun setInputView(view: View) {
        super.setInputView(view)
        try {
            window.window?.decorView
                ?.findViewById<FrameLayout>(android.R.id.inputArea)
                ?.let { area ->
                    area.updateLayoutParams<android.view.ViewGroup.LayoutParams> {
                        height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    }
                    // 栏外编码气泡越出容器顶边后进入 inputArea 空白区，
                    // inputArea 默认 clipChildren=true 会把越界部分裁掉。
                    area.clipChildren = false
                    // 承载区高度变化（面板/分屏/旋转）实时同步给键盘高度预算
                    if (hostAreaView !== area) {
                        hostAreaView?.removeOnLayoutChangeListener(hostAreaLayoutListener)
                        area.addOnLayoutChangeListener(hostAreaLayoutListener)
                        hostAreaView = area
                    }
                    if (area.height > 0) hostAreaHeightPxState.value = area.height
                }
            // 容器在 inputArea 内底部对齐（gravity BOTTOM）：
            // 容器物理高度 = Compose 内容总高，小于全屏窗口时若默认 top-left
            // 对齐会让键盘跑到屏顶。高度由 SideEffect 的 updateHeight 动态设置。
            view.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                gravity = android.view.Gravity.BOTTOM
            }
            val state = uiState.value
            if (state.isFloatingMode || state.isCompact) {
                view.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                    height = android.view.ViewGroup.LayoutParams.MATCH_PARENT
                }
            } else {
                // 首显前预设容器高度：容器初始 MATCH_PARENT（贴底 → 顶部 y=0）会让窗口
                // 第一次 traversal 的 onComputeInsets 报告"键盘占满全屏"，而 SideEffect 的
                // updateHeight 下一帧才生效；部分应用按首次 inset 布局后不再响应修正，
                // 输入框被顶到屏顶、与键盘间留大片空白（重进时容器已带正确高度故不复现）。
                // 按偏好高度预设首帧真实几何，之后仍由 SideEffect 统一维护。
                val isLandscape =
                    resources.configuration.screenWidthDp > resources.configuration.screenHeightDp
                val displayHeight = SettingsPreferences.getKeyboardHeightDp(this, isLandscape)
                    .coerceAtMost((resources.configuration.screenHeightDp * 8) / 10)
                val density = resources.displayMetrics.density
                val rawDp = if (bottomInsetPxState.value > 0)
                    (bottomInsetPxState.value / density).toInt() else 0
                val extraShrink = if (rawDp >= 120) 8 else 0
                val bottomSpace = if (rawDp > 0) (rawDp - 8 - extraShrink).coerceAtLeast(0) else 0
                val activeBottomDp = if (SettingsPreferences.isKeyboardFlushBottom(this)) 0
                    else if (bottomSpace == 0) 18 else bottomSpace
                // 独立 IME 面板：承载区比屏高小得多，首帧高度同样要装得下
                val fittedHeight = KeyboardHostFit.fitContentHeightDp(
                    requestedDp = displayHeight,
                    hostHeightDp = hostAreaHeightDp(),
                    reservedDp = state.keyboardBottomPaddingDp + activeBottomDp,
                )
                view.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                    height = ((fittedHeight + state.keyboardBottomPaddingDp + activeBottomDp) * density).toInt()
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * 宿主承载区高度（dp）：优先用 `inputArea` 实测值；未测得（首帧前）退回 displayMetrics。
     * 独立面板下二者一致（decor 已被系统裁到面板大小），手机上都是整屏 → 不产生额外约束。
     */
    private fun hostAreaHeightDp(): Int {
        val density = resources.displayMetrics.density
        if (density <= 0f) return 0
        val px = hostAreaHeightPxState.value.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        return (px / density).toInt()
    }

    /**
     * 承载区受限：按配置屏高算出的键盘高度装不进系统实际给的空间（独立 IME 面板、极小窗口）。
     *
     * 此时 `configuration` 上报的屏幕尺寸不代表可用空间，依赖屏幕尺寸的
     * 「浮动键盘」「键盘调节」都无法正确工作 —— 入口隐藏、调用直接拒绝。
     * 普通手机/平板上键盘恒小于承载区，判定恒为 false，行为不变。
     */
    internal fun isHostConstrained(): Boolean {
        val px = hostAreaHeightPxState.value
        if (px <= 0) return false
        val density = resources.displayMetrics.density
        if (density <= 0f) return false
        val config = resources.configuration
        val isLandscape = config.screenWidthDp > config.screenHeightDp
        val requested = SettingsPreferences.getKeyboardHeightDp(this, isLandscape)
            .coerceAtMost(config.screenHeightDp * 8 / 10)
        return KeyboardHostFit.isHostConstrained(requested, (px / density).toInt())
    }

    // ── ActionExecutor 实现 ──

    override fun cycleSchema() {
        schemaController.cycleSchema()
    }

    internal fun resetImagePasteContext() {
        resetCorrectionFeedback()
        predictionManager.resetContext()
    }

    internal fun dispatchImagePaste(ic: InputConnection, uri: Uri, stamp: Long, valid: () -> Boolean): Boolean? {
        fun canDispatch() = currentInputConnection === ic && !isInternalEditorFocused() && valid()
        if (!canDispatch()) return null
        resetImagePasteContext()
        if (!canDispatch() || clipboardManager.verifySharedImage(uri, stamp) != SharedImageCheck.MATCH) return null
        if (!canDispatch()) return null
        return ic.performContextMenuAction(android.R.id.paste)
    }

    override fun performEditorMenuAction(actionId: Int) {
        if (actionId != android.R.id.copy) {
            correctionSession.reset()
            predictionManager.resetContext()
        }
        when (actionId) {
            android.R.id.undo -> dispatchKey("undo")
            android.R.id.redo -> dispatchKey("redo")
            else -> currentInputConnection?.performContextMenuAction(actionId)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val e = event ?: return super.onKeyDown(keyCode, event)
        textCommit.onNonImageInput()
        if (keyCode == KeyEvent.KEYCODE_BACK && uiState.value.showEmojiPanel &&
            com.kingzcheung.xime.ui.emoji.EmojiSearchInput.searchMode &&
            !com.kingzcheung.xime.ui.emoji.EmojiSearchInput.keyboardHidden) {
            e.startTracking()
            return true
        }
        // 物理 Shift 单击切中英文的组合检测：Shift 按下重置标记，期间任何其他键按下即视为组合
        // （如 Shift+字母大写），抬起时不再触发切换。
        if (isShiftKeyCode(keyCode)) {
            if (e.repeatCount == 0) shiftComboDetected = false
        } else {
            shiftComboDetected = true
        }
        // Ctrl 编辑快捷键（复制/剪切/粘贴/全选/撤销）：必须在 rime 路由之前拦截，
        // 否则字母会被当作拼音吞掉（如 Ctrl+C 变成向引擎输入 c，复制失效）。
        // 执行链路与软键盘工具栏按钮一致（performEditorMenuAction）。
        if (e.isCtrlPressed) {
            val actionId = when (keyCode) {
                KeyEvent.KEYCODE_C -> android.R.id.copy
                KeyEvent.KEYCODE_X -> android.R.id.cut
                KeyEvent.KEYCODE_V -> android.R.id.paste
                KeyEvent.KEYCODE_A -> android.R.id.selectAll
                KeyEvent.KEYCODE_Z -> if (e.isShiftPressed) android.R.id.redo else android.R.id.undo
                KeyEvent.KEYCODE_Y -> android.R.id.redo
                else -> 0
            }
            if (actionId != 0) {
                performEditorMenuAction(actionId)
                return true
            }
            // 其余 Ctrl 组合（Ctrl+方向键词移动、Ctrl+Shift 系列等）交还系统与目标应用处理
            return super.onKeyDown(keyCode, event)
        }
        // Caps Lock 的 meta state 由系统自动维护，与 Shift 同效（物理键盘大小写切换）
        val isShifted = e.isShiftPressed || e.isCapsLockOn
        if (hasHardwareKeyboard && candidateState.value.candidates.isNotEmpty()) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (keyboardViewModel.candidatePageExpanded.value) {
                        expandedPageScroll(1); highlightIndex.intValue = 0; return true
                    }
                    if (candidateState.value.hasNextPage) { keyRouter.pageDown(); highlightIndex.intValue = 0; return true }
                }
                KeyEvent.KEYCODE_DPAD_UP -> {
                    if (keyboardViewModel.candidatePageExpanded.value) {
                        expandedPageScroll(-1); highlightIndex.intValue = 0; return true
                    }
                    if (candidateState.value.hasPrevPage) { keyRouter.pageUp(); highlightIndex.intValue = 0; return true }
                }
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    val maxIdx = candidateState.value.candidates.size - 1
                    highlightIndex.intValue = (highlightIndex.intValue + 1).coerceAtMost(maxIdx)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    highlightIndex.intValue = (highlightIndex.intValue - 1).coerceAtLeast(0)
                    return true
                }
                KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER -> {
                    if (candidateState.value.candidates.isNotEmpty()) {
                        keyRouter.selectCandidate(highlightIndex.intValue)
                        highlightIndex.intValue = 0
                        return true
                    }
                }
                // 组合态 Shift+数字是打符号（如 Shift+1 = ！），放行到 Shift 转换路径，不选候选
                KeyEvent.KEYCODE_1 -> if (!isShifted) { keyRouter.selectCandidate(0); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_2 -> if (!isShifted) { keyRouter.selectCandidate(1); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_3 -> if (!isShifted) { keyRouter.selectCandidate(2); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_4 -> if (!isShifted) { keyRouter.selectCandidate(3); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_5 -> if (!isShifted) { keyRouter.selectCandidate(4); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_6 -> if (!isShifted) { keyRouter.selectCandidate(5); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_7 -> if (!isShifted) { keyRouter.selectCandidate(6); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_8 -> if (!isShifted) { keyRouter.selectCandidate(7); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_9 -> if (!isShifted) { keyRouter.selectCandidate(8); highlightIndex.intValue = 0; return true }
                KeyEvent.KEYCODE_0 -> if (!isShifted) { keyRouter.selectCandidate(9); highlightIndex.intValue = 0; return true }
            }
        }
        val key = keyCodeToKey(keyCode, isShifted)
        if (key != null) {
            // 硬件 Shift+符号：keyCodeToKey 不转换 Shift，系统 keyCharacterMap 已被消费，在此补转换
            val effKey = if (isShifted) (shiftedSymbol(key, !uiState.value.isAsciiMode) ?: key) else key
            keyRouter.physicalKey(effKey, isShifted, e.repeatCount > 0)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && event?.isTracking == true && !event.isCanceled &&
            uiState.value.showEmojiPanel &&
            com.kingzcheung.xime.ui.emoji.EmojiSearchInput.searchMode &&
            !com.kingzcheung.xime.ui.emoji.EmojiSearchInput.keyboardHidden) {
            hideKeyboard()
            return true
        }
        // 物理 Shift 单击（按下到抬起间无其他按键）切换中英文，与 PC 中文输入法习惯一致；
        // 复用软键盘 earth 键的 ime_switch 链路（USER_TOGGLE，会话级不持久化）。
        // 组合使用（Shift+字母等）时放行 super；CapsLock 按住时按 Shift 是换挡意图，不切。
        if (isShiftKeyCode(keyCode) && !shiftComboDetected && event?.isCapsLockOn != true) {
            dispatchKey("ime_switch")
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_DEL) keyRouter.finishDeleteBatch()
        return super.onKeyUp(keyCode, event)
    }

    override fun sendKeyEvent(keyCode: Int) {
        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        currentInputConnection?.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    override fun moveCursor(direction: Int) {
        if (direction == 0) return
        englishCorrection.reset()
        correctionSession.reset()
        predictionManager.resetContext()
        if (candidateState.value.isComposing && !isT9Schema(uiState.value.currentSchemaId)) {
            // 组合态（仅全键盘）：移动编码编辑光标。光标由宿主维护、仅是插入/删除
            // 位置——librime caret 恒在编码末尾，候选始终针对整个编码转换；编辑操作
            // （退格/字母）由路由层按此位置拦截处理。上屏（空闲态）后走下方编辑器光标逻辑
            val input = rimeEngine.getInput()
            if (input.isNotEmpty()) {
                val base = if (editingCaretPos < 0) input.length else editingCaretPos
                val target = (base + direction).coerceIn(0, input.length)
                editingCaretPos = if (target >= input.length) -1 else target
                // 编码快照供 displayCaretOffset 失同步自愈比对
                editingCaretInput = if (editingCaretPos >= 0) input else ""
                updateUI()
            }
        } else {
            val ic = currentInputConnection ?: return
            var movedBySelection = false
            try {
                val req = android.view.inputmethod.ExtractedTextRequest()
                val extracted = ic.getExtractedText(req, 0)
                if (extracted != null && extracted.selectionStart >= 0) {
                    val newPos = (extracted.selectionStart + direction)
                        .coerceIn(0, extracted.text?.length ?: 0)
                    ic.setSelection(newPos, newPos)
                    movedBySelection = true
                }
            } catch (_: Exception) {}
            if (!movedBySelection) {
                val keyCode = if (direction < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
                repeat(abs(direction)) {
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                }
            }
            // 部分宿主不回报 setSelection 引起的选区变化，这里直接收口一次：
            // 光标已经离开原位置，联想必须退出（重复调用是幂等的）。
            dismissAssociations()
        }
    }

    override fun executeCommand(name: String) {
        when (name) {
            "clear_composition" -> {
                keyRouter.postRimeJob {
                    rimeEngine.clearComposition()
                    withContext(Dispatchers.Main) {
                        mainHandler.post { updateUI() }
                    }
                }
            }
            "show_ime_picker" -> {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                @Suppress("DEPRECATION")
                imm.showInputMethodPicker()
            }
            "smart_quote" -> {
                commitText(smartQuoteCycle.next())
            }
            "smart_single_quote" -> {
                commitText(smartSingleQuoteCycle.next())
            }
            else -> FileLogger.w(TAG, "Unknown command: $name")
        }
    }

    override fun repeatLastInput() {
        val lastText = predictionManager.lastCommittedText
        if (lastText.isNotEmpty()) {
            correctionSession.reset()
            predictionManager.resetContext()
            currentInputConnection?.commitText(lastText, 1)
        }
    }

    override fun dispatchKey(key: String) {
        // 与物理键盘 onKeyDown 同一入口：handleKeyPress 内部自行调度到 key-processing 线程
        keyRouter.handleKeyPress(key, false)
    }

    // ── 原有方法 ──

    
    private fun resetCorrectionSession() {
        correctionSession.reset()
        KeyTapLogger.sensitiveInput = editorRestricted || editorSecret || pluginEvents.isCurrentEditorSensitive ||
            SettingsPreferences.isPrivacyInputEnabled(this)
        CorrectionPriors.clear()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        typingAnalytics.end()
        ImeLatencyTrace.onStartInput()
        super.onStartInput(attribute, restarting)
        textCommit.finishImageSession(ImageTraceDetail.START_INPUT)
        // 上一个输入框里没删掉的行内拼音记成遗留（要在下面覆盖选区字段之前）
        orphanInlineOnInputSwitch()
        editorUndoSession++
        englishCorrection.finishSession()
        resetEditorUndo()
        editorSelectionStart = attribute?.initialSelStart ?: -1
        editorSelectionEnd = attribute?.initialSelEnd ?: -1
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        loadDarkModePreference()

        // 敏感输入框（密码等）判定 + composing 去重标志重置（详见 PluginEventDispatcher）
        pluginEvents.onStartInput(attribute)

        // 受限输入框判定（密码/终端/NO_SUGGESTIONS）：供英文联想等补全功能短路
        editorRestricted = EditorInfoClassifier.isRestrictedEditor(attribute)
        // 秘密输入框判定（密码/终端，不含 NO_SUGGESTIONS）：英文联想/回删替换的禁用线
        editorSecret = EditorInfoClassifier.isSecretEditor(attribute)
        com.kingzcheung.xime.settings.PrivacyInput.editorChanged(this, attribute, editorSecret, editorRestricted)
        clearGlideSession()
        resetCorrectionSession()
        // 行内拼音：密码框、TYPE_NULL 退回气泡（isSecretEditor 恰好覆盖这两类）
        inlineComposingSupported = !editorSecret
        editorComposingStart = -1
        editorComposingEnd = -1
        // 上次断开前留在这个输入框里的行内拼音：回来时删掉
        cleanOrphanInlineOnStart(attribute)

        // 输入 target 变化：旧编辑框的 composing 区域不再可达，复位标记。
        // 防御 stale 标记导致 endComposingInputBox 对新编辑框执行 setComposingText("")
        // （无 composing 时会在光标处插入空串，选中文字时等于删除选区）。
        if (!restarting) {
            inputBoxComposingActive = false
            lastSpaceCommitAt = 0L
            smartQuoteCycle.reset()
            smartSingleQuoteCycle.reset()
        }

        predictionManager.clearCommittedText()
        selfWriteCaret.reset()
        // 新输入会话清空 partial commit 累积：外部 UI（如设置页输入框"清除"按钮仅清 Compose
        // state）会触发 restartInput → 此处重建 T9，若残留累积会被 buildT9DisplayState 拼进
        // preedit 回灌输入框（2026-08-07 日志实证：清除后 testText 从 '' 回灌为 '几乎'）。
        t9PartialSegments.clear()
        debugLog("onStartInput: cleared lastCommittedText")

        // 跨进程同步文件日志开关（开关在主进程设置页切换）。
        // 同步到 native：控制 rime JNI 的按键/候选 logcat 日志（tag XimeRime），
        // postRimeJob 在 key-processing 线程执行，避免主线程等 rimeLock。
        val verboseLogging = SettingsPreferences.isVerboseLoggingEnabled(this)
        FileLogger.setVerboseLoggingEnabled(verboseLogging)
        keyRouter.postRimeJob { rimeEngine.setVerboseLogging(verboseLogging) }
        
        if (RimeEngine.isInitialized()) {
            // 部署/全量编译进行中：不执行 schema 切换（switchSchema 会等待 rimeLock，
            // 60MB 词库编译可达 30s+，主线程等待会导致 ANR）。部署完成后
            // initRimeEngine 的流程会自动切换到正确方案，这里只做 UI 状态恢复。
            if (!rimeEngine.isMaintaining()) {
                val savedSchema = SettingsPreferences.getCurrentSchema(this)
                val currentSchema = rimeEngine.getCurrentSchema()
                val availableSchemas = rimeEngine.getAvailableSchemas()
                debugLog("onStartInput: saved=$savedSchema, current=$currentSchema, available=${availableSchemas.joinToString()}")
                
                val actualSchema: String
                when {
                    isHandwritingSchema(savedSchema) -> {
                        debugLog("onStartInput: saved schema is handwriting, checking model files")
                        val hwDir = com.kingzcheung.xime.model.ModelStorage.getModelDir(this, "ochwpro")
                        com.kingzcheung.xime.model.ModelStorage.migrateLegacyForModel(this, "ochwpro")
                        val modelFile = java.io.File(hwDir, com.kingzcheung.xime.model.ModelStorage.HANDWRITING_MODEL_FILE)
                        val charIndexFile = java.io.File(hwDir, "char_index.json")
                        if (!modelFile.exists() || !charIndexFile.exists()) {
                            FileLogger.w(TAG, "Handwriting model not found, falling back to first available schema")
                            android.widget.Toast.makeText(
                                this, tr(R.string.s_qingxianxiazaishouxiemoxing), android.widget.Toast.LENGTH_LONG
                            ).show()
                            val fallbackSchema = if (availableSchemas.isNotEmpty()) {
                                availableSchemas.first()
                            } else {
                                savedSchema
                            }
                            schemaController.applyPageSizeSetting(fallbackSchema)
                            rimeEngine.switchSchema(fallbackSchema)
                            SettingsPreferences.setCurrentSchema(this, fallbackSchema)
                            actualSchema = fallbackSchema
                        } else {
                            debugLog("onStartInput: saved schema is handwriting, keeping handwriting mode")
                            keyboardViewModel.switchMain(com.kingzcheung.xime.keyboard.MainType.HANDWRITING)
                            // 手写模型按"用键盘时加载"管理：不在此加载/重载，
                            // 布局创建（LaunchedEffect）与落笔时的 predict 自愈兜底
                            actualSchema = savedSchema
                        }
                    }
                    savedSchema in availableSchemas -> {
                        if (savedSchema != currentSchema) {
                            debugLog("onStartInput: Switching to saved schema: $savedSchema")
                            schemaController.applyPageSizeSetting(savedSchema)
                            rimeEngine.switchSchema(savedSchema)
                        } else {
                            // 方案未变：select_schema 会重建全部 processor/translator（连用户词典一起重开），
                            // 而 current==saved 已证明当前会话的引擎应用了该方案（会话重建后 current 是
                            // ".default"）。这里跳过重建，只兜底清一次上轮可能残留的组合态
                            //（原实现靠 ApplySchema 的 context.Clear 顺带完成）。
                            debugLog("onStartInput: Schema already active, skip redundant switch")
                            rimeEngine.clearComposition()
                        }
                        actualSchema = savedSchema
                    }
                    SchemaManager.isSchemaCompiled(this@XimeInputMethodService, savedSchema) -> {
                        debugLog("onStartInput: Schema compiled but not in get_schema_list, switching anyway")
                        schemaController.applyPageSizeSetting(savedSchema)
                        rimeEngine.switchSchema(savedSchema)
                        actualSchema = savedSchema
                    }
                    availableSchemas.isNotEmpty() -> {
                        val fallbackSchema = availableSchemas.first()
                        debugLog("onStartInput: savedSchema '$savedSchema' not available, falling back to '$fallbackSchema'")
                        schemaController.applyPageSizeSetting(fallbackSchema)
                        rimeEngine.switchSchema(fallbackSchema)
                        SettingsPreferences.setCurrentSchema(this, fallbackSchema)
                        actualSchema = fallbackSchema
                    }
                    else -> actualSchema = savedSchema
                }
                sessionController.updateSchemaName()
                
                // 从 user.yaml 恢复方案选项（中/西、简/繁等，含 ascii_mode）
                sessionController.restorePersistedSchemaOptions()
                updateUI()
            } else {
                debugLog("onStartInput: deployment in progress, skipping schema switch")
            }
        }

        // ascii 决策：新会话按 App 记录（没有或超 30 天 → 英文）；restarting 或「键盘没收起、同一输入框被重新发起」保持当前中英
        val startDecision = asciiModeController.applyStartDecision(attribute, restarting)
        uiState.value = uiState.value.copy(
            inputSessionId = System.nanoTime(),
            // 同一输入框续接也按 restarting 对待：键盘界面不清 ascii 记忆
            isInputSessionRestarting = startDecision.continuing,
            isSttEnabled = SettingsPreferences.isSttEnabled(this@XimeInputMethodService),
        )

        // 重置键盘布局到初始状态，避免切换应用后仍残留之前的布局（如英文、数字、符号）。
        // 必须携带当前 schemaId，否则 T9/笔画等专用布局会被错误重置为默认全键盘。
        // restarting=true 表示同一输入会话内的状态刷新（应用 restartInput），此时不应
        // 重置布局，否则数字/符号面板会在输入中被切回全键盘。
        if (RimeEngine.isInitialized() && !restarting) {
            val startAscii = startDecision.ascii
            FileLogger.i(TAG, "onStartInput: reset keyboard, startAscii=$startAscii, continuing=${startDecision.continuing}")
            uiState.value = uiState.value.copy(isAsciiMode = startAscii)
            // currentSchemaId 为空（如引擎重建后 updateSchemaName 尚未完成）时，
            // 用持久化方案兜底，避免布局退化为 26 键全键盘
            val schemaId = uiState.value.currentSchemaId
                .ifBlank { SettingsPreferences.getCurrentSchema(this) }
            // 纯数字输入框（号码/验证码等）自动进入数字面板，可由设置关闭
            val forceNumberPanel = EditorInfoClassifier.isNumberEditor(attribute) &&
                SettingsPreferences.isAutoNumberKeyboardEnabled(this)
            keyboardViewModel.resetKeyboard(startAscii, schemaId, forceNumberPanel)
        } else {
            val rimeAscii = if (RimeEngine.isInitialized()) rimeEngine.isAsciiMode() else "n/a"
            FileLogger.i(TAG, "onStartInput: skip keyboard reset, restarting=$restarting, rimeAscii=$rimeAscii, ui=${uiState.value.isAsciiMode}")
            // 不重置键盘时界面中英也要跟决策走（BRO-493）：冷启动引擎没就绪时按 App 记录先画对中英；
            // restarting 时输入框变成了密码框（强制英文）也跟着切，别出现「引擎英文、键盘画中文」
            if (!restarting || startDecision.ascii != uiState.value.isAsciiMode) {
                uiState.value = uiState.value.copy(isAsciiMode = startDecision.ascii)
                keyboardViewModel.dispatch(
                    com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(
                        startDecision.ascii,
                        uiState.value.currentSchemaId.ifBlank { SettingsPreferences.getCurrentSchema(this) },
                    )
                )
            }
        }

        typingAnalytics.start(attribute)
        // 先重置候选状态到初始值，避免前一 session 的残留状态影响新输入
        candidateState.value = CandidateState()

        clipboardCollectorJob?.cancel()
        recentClipboardItemsState.value = emptyList()
        attribute?.let { updateEnterKeyText(it) }
        clipboardRowLoading = true
        predictionManager.start(isInputViewShown)
    }

    // 部分系统在通知权限关闭时会直接丢弃输入法的 Toast。
    private var imageHintTimer: Job? = null
    private var currentImageHint by mutableStateOf<ClipboardHint?>(null)
    internal var clipboardHint: ClipboardHint?
        get() = currentImageHint
        set(value) {
            imageHintTimer?.cancel()
            currentImageHint = value
            imageHintTimer = value?.let { hint ->
                serviceScope.launch {
                    delay(if (hint.canPaste) 5000L else 2500L)
                    if (clipboardHint === hint) hint.onDismiss?.invoke(ImageTraceDetail.TIMEOUT.name)
                }
            }
        }
    private var sessionDismissal = ClipboardRow.Dismissal()

    // 编码期间收到的内容暂不显示，上屏时也要记住收起位置。
    private var clipboardRowPending = false
    private var clipboardRowLoading = true
    internal var clipboardRowUse: ClipboardRow.Dismissal? = null

    /** 地球键 / 面板中英键切换进行中（按键线程写、主线程读）。 */
    @Volatile
    internal var languageSwitching = false

    /** 切中英、进出 ?123 面板重建候选栏时保留剪贴板一排（切换不算收起）。 */
    internal fun keepClipboardRow(next: CandidateState, switching: Boolean = languageSwitching): CandidateState {
        val current = candidateState.value
        val composing = next.isComposing || next.inputText.isNotEmpty() || next.pendingEnglishText.isNotEmpty()
        if (!ClipboardRow.keepsOnRebuild(switching, current.isShowingRecentClipboard, clipboardRowPending, composing)) {
            return next
        }
        return next.copy(
            candidates = current.candidates, candidateComments = emptyList(), candidateActions = emptyList(),
            associationCandidates = emptyList(), isShowingRecentClipboard = true
        )
    }

    internal fun dismissClipboardOnInput(key: String = "", committed: String = "") {
        if (ClipboardRow.shouldDismissOnInput(clipboardRowPending, key, committed)) closeClipboardRow()
    }

    internal fun closeClipboardRow() {
        sessionDismissal = ClipboardRow.dismissal(RecentMediaCollector.items.value, System.currentTimeMillis())
        clipboardManager.dismissRow(sessionDismissal)
        clearClipboardRow()
    }

    private fun clearClipboardRow() {
        clipboardRowUse = null
        clipboardRowPending = false
        if (candidateState.value.isShowingRecentClipboard) {
            candidateState.value = candidateState.value.copy(
                candidates = emptyList(), candidateComments = emptyList(),
                isShowingRecentClipboard = false, candidateActions = emptyList()
            )
        }
        recentClipboardItemsState.value = emptyList()
    }

    private fun watchClipboardRow() {
        clipboardCollectorJob?.cancel()
        clipboardRowPending = false
        clipboardRowLoading = true
        if (editorSecret) return
        sessionDismissal = clipboardManager.rowDismissal()
        val extractLinks = SettingsPreferences.isClipboardLinkExtractionEnabled(this)
        clipboardCollectorJob = serviceScope.launch {
            combine(
                clipboardManager.clipboardItems, RecentMediaCollector.items,
                clipboardManager.rowLoading, RecentMediaCollector.scanning,
            ) { history, media, loading, scanning ->
                if (loading || scanning) null else history + media
            }.collectLatest { all ->
                clipboardRowLoading = all == null
                if (all == null) {
                    if (candidateState.value.associationOrigin.personal) predictionManager.withdraw()
                    return@collectLatest
                }
                if (ClipboardRow.latestTrigger(all, sessionDismissal, System.currentTimeMillis()) == null) {
                    clearClipboardRow()
                    predictionManager.retryStarter()
                    return@collectLatest
                }
                clipboardRowPending = true
                englishCorrection.cancelPrediction()
                predictionManager.withdraw()
                val (items, previews) = withContext(Dispatchers.Default) {
                    val cards = ClipboardRow.cards(all.sortedWith(ClipboardRow.order), extractLinks)
                    cards to cards.map(ClipboardLinkExtractor::preview)
                }
                // 异步查询返回时再看一次输入态，不能覆盖正在输入的拼音或英文。
                val state = candidateState.value
                if (state.isComposing || state.inputText.isNotEmpty() || state.pendingEnglishText.isNotEmpty() ||
                    state.isGlideDecoding || calculatorEngine.isActive() ||
                    !clipboardRowPending
                ) return@collectLatest
                recentClipboardItemsState.value = items
                candidateState.value = state.copy(
                    candidates = previews, candidateComments = emptyList(), candidateActions = emptyList(),
                    associationCandidates = emptyList(), isShowingRecentClipboard = true
                )
            }
        }
    }

    private val highlightIndex = mutableIntStateOf(0)

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        // 收起后再点同一个输入框（系统不再发 onStartInput）：按新会话（App 记录）定中英并重置键盘
        asciiModeController.applyShowDecision(info, restarting)?.let { showAscii ->
            FileLogger.i(TAG, "onStartInputView: keyboard re-shown, reset keyboard, startAscii=$showAscii")
            uiState.value = uiState.value.copy(
                inputSessionId = System.nanoTime(),
                isInputSessionRestarting = false,
                isAsciiMode = showAscii,
            )
            if (RimeEngine.isInitialized()) {
                val schemaId = uiState.value.currentSchemaId
                    .ifBlank { SettingsPreferences.getCurrentSchema(this) }
                val forceNumberPanel = EditorInfoClassifier.isNumberEditor(info) &&
                    SettingsPreferences.isAutoNumberKeyboardEnabled(this)
                keyboardViewModel.resetKeyboard(showAscii, schemaId, forceNumberPanel)
            }
        }
        clipboardRowLoading = true
        // 每次弹出补查系统剪贴板和相册。
        runCatching {
            ensureClipboardManagerInitialized()
            clipboardManager.catchUpClipboard()
            RecentMediaCollector.onKeyboardShown(this)
            watchClipboardRow()
        }.onFailure { FileLogger.w(TAG, "recent media scan failed", it) }
        predictionManager.shown()
        englishCorrection.refreshCaps()
        mainWindowGlassBlurVisible = true
        // 玻璃模糊面随键盘显示；区域用最近一次上报的键盘矩形
        // 先拆掉模糊子窗口再重建：输入法重新显示时让系统重新采样当前页面（避免切页后拍到旧内容）
        runCatching {
            glassBlurWindows.values.forEach { it.recreate() }
            setGlassSurfacesVisible(true)
        }
        ImeLatencyTrace.onShown()
        // 符号提示风格改过：重载配置并重建输入视图，避免"再呼出键盘还是老样式"
        if (SettingsPreferences.isSymbolHintPending(this)) {
            SettingsPreferences.clearSymbolHintPending(this)
            runCatching {
                KeysConfigHelper.loadConfig(this)
                setInputView(onCreateInputView())
            }.onFailure { FileLogger.w(TAG, "rebuild input view for symbol hint failed", it) }
        }
        info?.let { updateEnterKeyText(it) }
        hasHardwareKeyboard = SettingsPreferences.isHardwareKeyboardDetectionEnabled(this) &&
            resources.configuration.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS
        applyCompactMode()
        applyWindowBackground()
        updateCursorUpdateMonitoring()
    }

    /** 根据当前硬件键盘状态管理光标位置更新监听。 */
    private fun updateCursorUpdateMonitoring() {
        currentInputConnection?.requestCursorUpdates(
            if (hasHardwareKeyboard) {
                InputConnection.CURSOR_UPDATE_MONITOR or InputConnection.CURSOR_UPDATE_IMMEDIATE
            } else {
                0
            }
        )
    }

    private var anchorCoords = floatArrayOf(0f, 0f, 0f, 0f)

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        if (!hasHardwareKeyboard) return
        try {
            val bounds = info.getCharacterBounds(0)
            if (bounds != null) {
                anchorCoords[0] = bounds.left
                anchorCoords[1] = bounds.bottom
                anchorCoords[2] = bounds.left
                anchorCoords[3] = bounds.top
            } else {
                anchorCoords[0] = info.insertionMarkerHorizontal
                anchorCoords[1] = info.insertionMarkerBottom
                anchorCoords[2] = info.insertionMarkerHorizontal
                anchorCoords[3] = info.insertionMarkerTop
            }
            if (anchorCoords.any(Float::isNaN)) return
            info.matrix.mapPoints(anchorCoords)
            val screenY = anchorCoords[1].toInt().coerceIn(0, resources.displayMetrics.heightPixels)
            val screenX = anchorCoords[0].toInt().coerceIn(0, resources.displayMetrics.widthPixels)
            uiState.value = uiState.value.copy(
                cursorX = screenX,
                cursorY = screenY,
                cursorVisible = true,
            )
        } catch (e: Exception) {
            FileLogger.e(TAG, "onUpdateCursorAnchorInfo failed", e)
        }
    }

    /** onUpdateSelection 重入闸门（见 SelectionUpdateGate）。 */
    private val selectionUpdateGate = SelectionUpdateGate()

    /** 自身写入引起的光标位移识别（见 [SelfWriteCaretGuard]）。 */
    private val selfWriteCaret = SelfWriteCaretGuard()

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val moved = editorSelectionStart != newSelStart || editorSelectionEnd != newSelEnd
        editorComposingStart = candidatesStart
        editorComposingEnd = candidatesEnd
        editorSelectionStart = newSelStart
        editorSelectionEnd = newSelEnd
        textCommit.onImageSelectionChanged()
        // 选区状态供编辑面板切换「全选 / 剪切」；变化时才写，避免高频重组
        val hasSelectionNow = newSelStart != newSelEnd
        if (uiState.value.hasSelection != hasSelectionNow) {
            uiState.value = uiState.value.copy(hasSelection = hasSelectionNow)
        }
        if (hasSelectionNow || newSelStart < 0) {
            englishCorrection.reset()
            correctionSession.reset()
            predictionManager.resetContext()
        } else if (moved) predictionManager.selectionChanged()
        if (candidatesStart >= 0 && candidateState.value.associationOrigin.personal) predictionManager.withdraw()
        if (applyingEditorUndo) return
        // 自身写入 InputConnection 会同步触发本回调，处理中直接忽略，避免递归
        if (!selectionUpdateGate.tryEnter()) return
        try {
            // 自身写入（上屏/删除）回传的光标变化：不是用户移动光标，不清组合态
            if (selfWriteCaret.consumedBySelfWrite(
                    oldSelStart, newSelStart, android.os.SystemClock.uptimeMillis()
                )
            ) {
                return
            }
            if (!hasSelectionNow && newSelStart >= 0 && (moved || candidatesStart >= 0)) {
                englishCorrection.reset()
                if (!hasSelectionNow && candidatesStart < 0) englishCorrection.refreshCaps()
            }
            if (!shouldBreakCompositionOnSelectionChange(
                    oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd
                )
            ) {
                return
            }
            if (!hasPendingComposition()) {
                // 空闲态移动光标：上屏时那批联想针对的是旧位置，光标一动即失效
                val sinceWrite = android.os.SystemClock.uptimeMillis() - lastSelfWriteAtMs
                if (shouldDismissAssociationsOnCaretMove(
                        oldSelStart, oldSelEnd, newSelStart, newSelEnd,
                        hasPendingComposition = false,
                        msSinceSelfWrite = sinceWrite,
                        quietWindowMs = SELF_WRITE_QUIET_MS,
                    )
                ) {
                    resetCorrectionFeedback()
                    dismissAssociations()
                }
                return
            }
            FileLogger.i(
                TAG,
                "onUpdateSelection: 丢弃待上屏组合态 ($oldSelStart,$oldSelEnd)->($newSelStart,$newSelEnd)"
            )
            correctionSession.reset()
            predictionManager.moved()
            breakPendingCompositionForCaretMove(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        } finally {
            selectionUpdateGate.exit()
        }
    }

    /**
     * 空闲态移动光标后退出联想。
     *
     * 上屏时算出的联想针对的是"刚上屏的那个词之后"；光标一移到词句中间，它已经不代表
     * 当前位置，继续挂着就是错误信息，还会白占一行候选。因此光标一动立即撤掉联想，
     * 并作废在途结果（[PredictionManager.invalidatePendingPredictions]），
     * 避免迟到的旧结果又把候选栏填回来；等用户下一次真实输入再重新联想。
     */
    private fun dismissAssociations() {
        predictionManager.moved()
        val current = candidateState.value
        val cleared = current.withoutAssociations()
        if (cleared !== current) {
            candidateState.value = cleared
            FileLogger.d(TAG, "caret moved: associations dismissed")
        }
    }

    /** 是否存在未上屏的组合态（输入框 composing / t9 半提交 / 引擎输入）。 */
    private fun hasPendingComposition(): Boolean {
        val state = candidateState.value
        return inputBoxComposingActive ||
            t9PartialSegments.isNotEmpty() ||
            state.isComposing ||
            state.preeditText.isNotEmpty() ||
            rimeEngine.getInput().isNotEmpty()
    }

    /**
     * 光标移动后丢弃未上屏组合态：引擎输入 / t9 半提交 / 输入框编码全部作废，
     * 下一键从新光标处重新开始，避免旧编码与新输入合并上屏到错误位置。
     */
    private fun breakPendingCompositionForCaretMove(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        keyRouter.postRimeJob {
            rimeEngine.clearComposition()
            withContext(Dispatchers.Main) {
                mainHandler.post { updateUI() }
            }
        }
        t9PartialSegments.clear()
        val ic = currentInputConnection
        val wasInputBoxComposing = inputBoxComposingActive
        inputBoxComposingActive = false
        val restoreCaret = restoreCaretAfterInputBoxComposingRemoval(
            newSelStart, newSelEnd, candidatesStart, candidatesEnd
        )
        if (wasInputBoxComposing && ic != null && restoreCaret != null) {
            // 编码在输入框里以 composing 区域存在：setComposingText("") 原地删除（丢弃），
            // 随后把被带到编码起点的光标恢复到用户点击位置
            ic.beginBatchEdit()
            try {
                ic.setComposingText("", 0)
                ic.finishComposingText()
                ic.setSelection(restoreCaret, restoreCaret)
            } finally {
                ic.endBatchEdit()
            }
        } else {
            // 无组合区可删/拖动选区：只 finish 不定案清空（setComposingText("") 会误删光标处选区）
            ic?.finishComposingText()
        }
        uiState.value = uiState.value.copy(
            t9ResetSignal = uiState.value.t9ResetSignal + 1,
            t9RightCandidateSelectedCount = 0,
            t9SelectedCandidatePinyin = ""
        )
        candidateState.value = candidateState.value.copy(
            candidates = emptyList(),
            candidateComments = emptyList(),
            inputText = "",
            preeditText = "",
            isComposing = false,
            associationCandidates = emptyList(),
            hasNextPage = false,
            hasPrevPage = false,
            candidateActions = emptyList(),
            preeditCaretPos = -1
        )
    }

    override fun onEvaluateFullscreenMode(): Boolean {
        return false
    }

    override fun onEvaluateInputViewShown(): Boolean {
        return true
    }

    override fun onShowInputRequested(flags: Int, configChange: Boolean): Boolean {
        return true
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        // sysNight 来自系统新配置，resNight 是 service 实际读到的值；深浅色跟随失效时两者会不一致
        val sysNight = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val resNight =
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        FileLogger.i(TAG, "onConfigurationChanged: sysNight=$sysNight resNight=$resNight darkMode=${uiState.value.darkMode}")
        val localeChanged = newConfig.locales != lastLocales
        lastLocales = newConfig.locales
        hasHardwareKeyboard = SettingsPreferences.isHardwareKeyboardDetectionEnabled(this) &&
            newConfig.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS
        super.onConfigurationChanged(newConfig)
        typingAnalytics.update(newConfig.orientation)
        if (newConfig.screenWidthDp > newConfig.screenHeightDp) {
            closeToolPanel()
        }
        applyCompactMode()
        systemDarkState.value = systemDarkNow()
        loadDarkModePreference()
        applyWindowBackground()
        updateCursorUpdateMonitoring()
        if (localeChanged) {
            // 系统语言变化：刷新全局取词并重建键盘，Compose 才能取到新语言资源
            com.kingzcheung.xime.i18n.UiText.init(AppLocale.wrap(this))
            if (isInputViewShown) setInputView(onCreateInputView())
        }
    }

    /** 键盘背后的系统模糊面（安卓 12+，玻璃开启时才有）；按名字分块，与参考实现同构。 */
    private val glassBlurWindows = mutableMapOf<String, ImeGlassBlurWindow>()
    /** 每块模糊面最近一次上报的矩形（窗口坐标）。 */
    private val glassSurfaceBounds = mutableMapOf<String, android.graphics.Rect>()
    /** 最近一次键盘矩形：键盘显示/隐藏时用它同步模糊面的显隐。 */
    private var glassBlurRect: android.graphics.Rect? = null
    private var glassOverlayActive = false
    private var glassSplitActive = false
    private var mainWindowGlassBlurVisible by androidx.compose.runtime.mutableStateOf(false)
    private var mainWindowGlassBlurActive by androidx.compose.runtime.mutableStateOf(false)
    private var mainWindowGlassBlurRequested = false
    private var mainWindowGlassBlurBounds: android.graphics.Rect? = null

    /** 键盘容器此刻在输入法窗口里的位置（参考实现同款锚点）。 */
    private fun glassAnchorOrigin(): androidx.compose.ui.unit.IntOffset? {
        if (!::keyboardContainer.isInitialized || !keyboardContainer.isAttachedToWindow) return null
        val location = IntArray(2)
        keyboardContainer.getLocationInWindow(location)
        return androidx.compose.ui.unit.IntOffset(location[0], location[1])
    }

    /** 跨窗口模糊可用性监听：系统开关变化时重算模糊面（参考实现同款）。 */
    private var glassBlurAvailabilityListener: java.util.function.Consumer<Boolean>? = null
    private var crossWindowGlassAvailable by androidx.compose.runtime.mutableStateOf(false)

    private fun ensureGlassBlurAvailabilityListener() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        if (glassBlurAvailabilityListener != null) return
        runCatching {
            val manager = getSystemService(android.view.WindowManager::class.java) ?: return
            crossWindowGlassAvailable = manager.isCrossWindowBlurEnabled
            val listener = java.util.function.Consumer<Boolean> { available ->
                crossWindowGlassAvailable = available
                glassBlurRect?.let(::updateGlassBlur)
                window.window?.let { win ->
                    applyKeyboardWindowHeight(win, if (available) mainWindowGlassBlurBounds?.height() else null)
                }
            }
            glassBlurAvailabilityListener = listener
            manager.addCrossWindowBlurEnabledListener(mainExecutor, listener)
        }
    }

    /** 自定义"我的图片"底图：玻璃下不模糊、不淡化，用户选的图要看得见（与参考实现一致）。 */
    private fun isCustomImageBackground(background: com.kingzcheung.xime.settings.BackgroundConfig?): Boolean {
        if (background?.type != "image") return false
        val src = background.src ?: return false
        return src.startsWith("/") || src.contains("backgrounds") || src.startsWith("content://") ||
            src.startsWith("file://")
    }

    /** 当前生效的玻璃参数（含自定义图片底图的特例）。 */
    private fun currentGlassConfig(): com.kingzcheung.xime.settings.FrostedGlassConfig {
        val cfg = com.kingzcheung.xime.settings.FrostedGlassPreferences.read(this, isDarkTheme())
        val bg = com.kingzcheung.xime.ui.theme.KeyboardThemes
            .getThemeById(uiState.value.themeId).keyboardBackground
        return if (isCustomImageBackground(bg)) cfg.copy(blurRadiusDp = 0f, backgroundOpacity = 1f) else cfg
    }

    /** 系统是否开着跨窗口模糊（省电/无障碍设置会关掉）；关着时保留透明背板兜底。 */
    private fun windowBlurAvailable(): Boolean = runCatching {
        getSystemService(android.view.WindowManager::class.java)?.isCrossWindowBlurEnabled == true
    }.getOrDefault(false)

    /** 主窗口方式复用上游 Xime 的窗口模糊 API；其它模式清零，避免切换后残留。 */
    private fun clearMainWindowGlassBlur() {
        mainWindowGlassBlurActive = false
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            runCatching { window.window?.setBackgroundBlurRadius(0) }
        }
    }

    private fun canUseImeWindowGlassBlur(): Boolean {
        if (!mainWindowGlassBlurVisible) return false
        val state = uiState.value
        val activeSplit = glassSplitActive || (
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                SettingsPreferences.isLandscapeSplitKeyboardEnabled(this)
        )
        return com.kingzcheung.xime.ui.theme.canUseMainWindowGlassBlur(
            apiLevel = android.os.Build.VERSION.SDK_INT,
            crossWindowBlurEnabled = windowBlurAvailable(),
            glassEnabled = com.kingzcheung.xime.ui.theme.GlassEffect.enabled,
            floating = state.isFloatingMode,
            compact = state.isCompact,
            oneHanded = state.oneHandedMode != com.kingzcheung.xime.settings.OneHandedMode.OFF,
            split = activeSplit,
            overlayActive = glassOverlayActive,
            windowConstrained = mainWindowGlassBlurBounds != null,
            fullWidth = mainWindowGlassBlurBounds?.let { bounds ->
                val windowWidth = window.window?.decorView?.width ?: 0
                windowWidth > 0 && bounds.left <= 0 && bounds.right >= windowWidth
            } == true,
        )
    }

    private fun canRenderTransparentGlassBackdrop(): Boolean =
        windowBlurAvailable() && (
            SettingsPreferences.getGlassBlurMode(this) != SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW ||
                (canUseImeWindowGlassBlur() && mainWindowGlassBlurActive)
        )

    private fun applyMainWindowGlassBlur(win: android.view.Window) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        val mode = SettingsPreferences.getGlassBlurMode(this)
        val cfg = currentGlassConfig()
        val radius = if (mode == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW && canUseImeWindowGlassBlur()) {
            com.kingzcheung.xime.ui.theme.mainWindowBlurRadius(
                apiLevel = android.os.Build.VERSION.SDK_INT,
                crossWindowBlurEnabled = windowBlurAvailable(),
                glassEnabled = com.kingzcheung.xime.ui.theme.GlassEffect.enabled,
                floating = uiState.value.isFloatingMode,
                compact = uiState.value.isCompact,
                oneHanded = uiState.value.oneHandedMode != com.kingzcheung.xime.settings.OneHandedMode.OFF,
                split = glassSplitActive || (
                    resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
                        SettingsPreferences.isLandscapeSplitKeyboardEnabled(this)
                ),
                overlayActive = glassOverlayActive,
                windowConstrained = mainWindowGlassBlurBounds != null,
                fullWidth = mainWindowGlassBlurBounds?.let { bounds ->
                    val width = win.decorView?.width ?: 0
                    width > 0 && bounds.left <= 0 && bounds.right >= width
                } == true,
                blurRadiusDp = cfg.blurRadiusDp,
                density = resources.displayMetrics.density,
            )
        } else 0
        val applied = runCatching {
            win.setBackgroundBlurRadius(radius)
            radius > 0
        }.onFailure { FileLogger.w(TAG, "IME window blur unavailable", it) }.getOrDefault(false)
        mainWindowGlassBlurActive = applied && mode == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW &&
            canUseImeWindowGlassBlur()
        if (mainWindowGlassBlurActive) {
            glassBlurWindows.values.forEach { it.setVisible(false) }
        }
    }

    /**
     * 按名字更新一块键盘背后的系统模糊面（子窗口），与参考实现同一套：
     * 名字 → 矩形；矩形为空或玻璃关闭时把这块撤掉。
     */
    private fun updateGlassSurface(name: String, rect: android.graphics.Rect?, alphaScale: Float = 1f) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        if (SettingsPreferences.getGlassBlurMode(this) == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW) {
            glassSurfaceBounds.remove(name)
            glassBlurWindows[name]?.setVisible(false)
            return
        }
        val enabled = com.kingzcheung.xime.ui.theme.GlassEffect.enabled
        if (!enabled || rect == null || rect.isEmpty) {
            glassSurfaceBounds.remove(name)
            glassBlurWindows[name]?.setVisible(false)
            return
        }
        glassSurfaceBounds[name] = android.graphics.Rect(rect)
        val available = windowBlurAvailable()
        if (!available) {
            glassBlurWindows[name]?.setVisible(false)
            return
        }
        val win = glassBlurWindows[name] ?: ImeGlassBlurWindow(
            this, name, anchorOrigin = { glassAnchorOrigin() }
        ).also { glassBlurWindows[name] = it }
        val cfg = currentGlassConfig()
        val density = resources.displayMetrics.density
        // 模糊窗口的圆角与键盘背景一致：顶部「圆角」或底部圆角时才有圆角，否则直角；
        // 否则模糊矩形会在键盘圆角外侧露出一块方的磨砂，圆角看起来就不明显
        val roundCorner = com.kingzcheung.xime.ui.theme.KeyboardTopStyles.current ==
            com.kingzcheung.xime.ui.theme.KeyboardTopStyle.ROUNDED ||
            SettingsPreferences.roundedKeyboardBottom(this)
        win.configure(
            true,
            (cfg.blurRadiusDp * density).toInt(),
            // 模糊子窗口的圆角比键盘圆角再大 8dp：磨砂块在键盘圆角"里面"收弧，
            // 这样系统按矩形裁的模糊不会溢出到键盘圆角外侧（露出方块磨砂）；
            // 代价只是圆角内侧有一圈 8dp 的轻微清晰边，肉眼几乎看不出。
            if (roundCorner) 32f * density else 0f,
        )
        win.setRegion(rect, glassAnchorOrigin())
        // 参考实现里模糊跟着"键盘整体透明度"（glassOpacity）走，不是背板不透明度；
        // 背板 0.2 时模糊仍是满强度，否则会露出清晰的应用画面
        win.setOpacity(alphaScale.coerceIn(0f, 1f))
        win.setVisible(isInputViewShown)
        win.update(window?.window?.decorView, window?.window?.decorView?.windowToken)
    }

    /** 键盘主模糊面。底部圆角（导航栏透明）时延伸到屏幕底，覆盖导航条区域。 */
    internal fun updateGlassBlur(rect: android.graphics.Rect) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        // 悬浮卡片不走玻璃背板：停靠位置的模糊面若留着，会糊住卡片下方的宿主
        if (uiState.value.isFloatingMode) {
            clearGlassBlur()
            return
        }
        ensureGlassBlurAvailabilityListener()
        glassBlurRect = android.graphics.Rect(rect)
        if (SettingsPreferences.getGlassBlurMode(this) == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW) {
            window.window?.let(::applyMainWindowGlassBlur)
            return
        }
        val densityPx = resources.displayMetrics.density
        val surfaceRect = when {
            SettingsPreferences.roundedKeyboardBottom(this) ->
                android.graphics.Rect(rect).apply { bottom = resources.displayMetrics.heightPixels }
            else -> rect
        }
        // 柔化顶部：上沿 16dp 切成几条细模糊窗口，透明度一级级升上去；
        // 整块模糊从这段下面开始，和 Compose 里顶部渐变对齐
        val featherPx = (com.kingzcheung.xime.ui.theme.GLASS_TOP_FEATHER_HEIGHT.value *
            resources.displayMetrics.density).toInt()
        val featherOn = com.kingzcheung.xime.ui.theme.KeyboardTopStyles.current ==
            com.kingzcheung.xime.ui.theme.KeyboardTopStyle.SOFT
        val bands = if (featherOn) {
            com.kingzcheung.xime.ui.theme.glassTopFeatherBands(
                surfaceRect.left, surfaceRect.top, surfaceRect.right, surfaceRect.bottom, featherPx,
            )
        } else emptyList()
        val mainRect = if (bands.isEmpty()) surfaceRect else android.graphics.Rect(
            surfaceRect.left, surfaceRect.top + featherPx, surfaceRect.right, surfaceRect.bottom,
        )
        updateGlassSurface("keyboard", mainRect)
        for (i in 0 until com.kingzcheung.xime.ui.theme.GLASS_TOP_FEATHER_STEPS) {
            val band = bands.getOrNull(i)
            if (band == null) {
                updateGlassSurface("keyboard-edge-$i", null)
            } else {
                updateGlassSurface(
                    "keyboard-edge-$i",
                    android.graphics.Rect(band.left, band.top, band.right, band.bottom),
                    band.alpha,
                )
            }
        }
    }

    /**
     * 分体键盘：左右两半各一块模糊，中缝保持清晰；任一为空表示未分体，恢复整块模糊。
     */
    internal fun updateGlassSplit(
        left: androidx.compose.ui.geometry.Rect?,
        right: androidx.compose.ui.geometry.Rect?,
    ) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        glassSplitActive = left != null && right != null
        if (SettingsPreferences.getGlassBlurMode(this) == SettingsPreferences.GLASS_BLUR_MODE_IME_WINDOW) {
            window.window?.let(::applyMainWindowGlassBlur)
        }
        if (left == null || right == null) {
            updateGlassSurface("keyboard-left", null)
            updateGlassSurface("keyboard-right", null)
            glassBlurRect?.let(::updateGlassBlur)
            return
        }
        val nav = SettingsPreferences.roundedKeyboardBottom(this)
        fun androidRect(r: androidx.compose.ui.geometry.Rect) = android.graphics.Rect(
            r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt(),
        ).apply { if (nav) bottom = resources.displayMetrics.heightPixels }
        // 分体时上方工具栏那条仍是一整块（参考实现的 "keyboard" 顶条），从键盘顶到左右两半的顶
        val card = glassBlurRect
        val topBottom = minOf(left.top.toInt(), right.top.toInt())
        val topStrip = if (card != null && topBottom > card.top) {
            android.graphics.Rect(card.left, card.top, card.right, topBottom)
        } else {
            null
        }
        updateGlassSurface("keyboard", topStrip)
        updateGlassSurface("keyboard-left", androidRect(left))
        updateGlassSurface("keyboard-right", androidRect(right))
    }

    /** 撤掉全部模糊面并忘记停靠矩形（切到悬浮时调用，之后不会被显隐同步重新点亮）。 */
    internal fun clearGlassBlur() {
        clearMainWindowGlassBlur()
        glassBlurRect = null
        glassSurfaceBounds.clear()
        glassBlurWindows.values.forEach { it.setVisible(false) }
    }

    private fun setGlassSurfacesVisible(visible: Boolean) {
        glassBlurWindows.values.forEach { win ->
            if (visible) {
                val rect = glassSurfaceBounds["keyboard"]
                if (rect != null) updateGlassBlur(rect) else win.setVisible(false)
            } else {
                win.setVisible(false)
            }
        }
    }

    internal fun applyWindowBackground() {
        val state = uiState.value
        val isDark = isDarkTheme()
        try {
            val theme = com.kingzcheung.xime.ui.theme.KeyboardThemes.getThemeById(state.themeId)
            // 图片背景无法映射到 window 层，用主题主色作为导航栏/窗口兜底色；
            // solid / gradient 用解析出的键盘背景兜底色。
            val bgColor = if (theme.keyboardBackground?.type == "image") {
                com.kingzcheung.xime.ui.theme.KeyboardThemes.getPrimaryColor(state.themeId, isDark)
            } else {
                com.kingzcheung.xime.ui.theme.KeyboardThemes.getKeyboardBackgroundColor(state.themeId, isDark)
            }
            val argb = (bgColor.alpha * 255).toInt() shl 24 or
                (bgColor.red * 255).toInt() shl 16 or
                (bgColor.green * 255).toInt() shl 8 or
                (bgColor.blue * 255).toInt()
            window.window?.let { win ->
                if (state.isCompact) {
                    // 硬件键盘候选栏模式：窗口透明
                    win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                    win.setDimAmount(0f)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        win.setNavigationBarColor(android.graphics.Color.TRANSPARENT)
                    }
                } else if (state.isFloatingMode) {
                    win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                    win.setDimAmount(0f)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        win.setNavigationBarColor(android.graphics.Color.TRANSPARENT)
                    }
                } else {
                    // 非浮动模式：参考成熟输入法 FULL 方案的背景/高度布局。
                    // 1) edge-to-edge：窗口绘制到系统导航栏后面，键盘背景（渐变/图片）可延伸到底部；
                    // 2) 窗口背景透明：键盘内容由 Compose 绘制，键盘上方露出应用内容而不是白色/主题色块；
                    // 3) 导航栏透明 + 关闭强制对比度：底部导航栏区域由键盘背景覆盖，不会露出系统白色。
                    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(win, false)
                    win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
                    win.setDimAmount(0f)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        win.isNavigationBarContrastEnforced = false
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        // 导航栏一律透明：键盘背景自己延伸到屏幕底；用主题色兜底会在浅色/图片主题下
                        // 露一条亮青色（已复现），且与玻璃开关无关。
                        win.setNavigationBarColor(android.graphics.Color.TRANSPARENT)
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    win.decorView?.let { decor ->
                        val controller = androidx.core.view.WindowInsetsControllerCompat(win, decor)
                        controller.isAppearanceLightNavigationBars = !isDark
                    }
                }
                // setDecorFitsSystemWindows(false) 后必须重新分发 insets，
                // 否则 onApplyWindowInsets 不会触发、底部导航栏高度检测不到。
                win.decorView?.requestApplyInsets()
                applyMainWindowGlassBlur(win)
            }
        } catch (e: Exception) {
            FileLogger.e(TAG, "applyWindowBackground failed", e)
        }
    }

    private fun applyCompactMode() {
        val current = uiState.value
        val detectionEnabled = SettingsPreferences.isHardwareKeyboardDetectionEnabled(this)
        val isCompact = detectionEnabled && hasHardwareKeyboard
        FileLogger.i(
            TAG,
            "applyCompactMode: keyboardCfg=${keyboardConfigName(resources.configuration.keyboard)}, " +
                "hasHardwareKeyboard=$hasHardwareKeyboard, isCompact=$isCompact (was ${current.isCompact})"
        )
        if (current.isCompact != isCompact) {
            textCommit.onNonImageInput()
            uiState.value = current.copy(isCompact = isCompact)
            if (isCompact) {
                window.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            }
        }
    }

    private fun keyboardConfigName(value: Int): String = when (value) {
        android.content.res.Configuration.KEYBOARD_UNDEFINED -> "UNDEFINED"
        android.content.res.Configuration.KEYBOARD_NOKEYS -> "NOKEYS"
        android.content.res.Configuration.KEYBOARD_QWERTY -> "QWERTY"
        android.content.res.Configuration.KEYBOARD_12KEY -> "12KEY"
        else -> "UNKNOWN($value)"
    }

    private fun updateEnterKeyText(editorInfo: EditorInfo) {
        val imeOptions = editorInfo.imeOptions
        val action = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        val enterText = when {
            noEnterAction -> tr(R.string.s_huanxing)
            action == EditorInfo.IME_ACTION_GO -> tr(R.string.s_qianwang)
            action == EditorInfo.IME_ACTION_SEARCH -> tr(R.string.s_sousuo)
            action == EditorInfo.IME_ACTION_SEND -> tr(R.string.s_fasong)
            action == EditorInfo.IME_ACTION_NEXT -> tr(R.string.s_xiayixiang)
            action == EditorInfo.IME_ACTION_DONE -> tr(R.string.s_wancheng)
            else -> tr(R.string.s_huanxing)
        }
        uiState.value = uiState.value.copy(enterKeyText = enterText)
    }

    override fun onFinishInput() {
        typingAnalytics.end()
        correctionSession.reset()
        predictionManager.finish()
        com.kingzcheung.xime.settings.PrivacyInput.editorChanged(this, null, true, true)
        textCommit.finishImageSession(ImageTraceDetail.FINISH_INPUT)
        super.onFinishInput()
        KeyTapLogger.sensitiveInput = true
        CorrectionPriors.clear()
        editorUndoSession++
        englishCorrection.finishSession()
        resetEditorUndo()
        inlineSuggestionManager?.clear()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        // 会话结束不动引擎 ascii：同一输入框被宿主重新发起时要保持中文，
        // 新会话的英文由 onStartInput / onStartInputView 的决策负责
        clearInputState()
        recentClipboardItemsState.value = emptyList()
    }
    
    override fun onFinishInputView(finishingInput: Boolean) {
        correctionSession.flush()
        predictionManager.finish()
        englishCorrection.finishSession()
        super.onFinishInputView(finishingInput)
        clipboardCollectorJob?.cancel()
        // 只收起最后一次点选前的内容，保留之后的新复制和同秒新截图。
        clipboardRowUse?.let { clipboardManager.dismissRow(it) }
        clearClipboardRow()
        RecentMediaCollector.onKeyboardHidden(this)
        textCommit.finishImageSession(ImageTraceDetail.FINISH_INPUT_VIEW)
        mainWindowGlassBlurVisible = false
        // 键盘收起：结算速度并后台写盘
        com.kingzcheung.xime.stats.TypingStats.flush()
        // 键盘收起：模糊面一并撤掉，避免糊住宿主
        runCatching { setGlassSurfacesVisible(false) }
        clearMainWindowGlassBlur()
        mainWindowGlassBlurBounds = null
        applyKeyboardWindowHeight(window.window ?: return)
        window.window?.decorView?.requestApplyInsets()
        // 手写模型轻量，按"用键盘时加载、键盘收起即卸载"管理：输入会话结束
        // （收起键盘/焦点离开）即释放，:inference 侧同步卸载模型；未初始化时
        // release() 幂等空操作。下次落笔由 predict 自愈或布局重建重载。
        com.kingzcheung.xime.handwriting.HandwritingEngine.release()
    }

    override fun onWindowHidden() {
        textCommit.onImageWindowHidden()
        correctionSession.flush()
        predictionManager.finish()
        super.onWindowHidden()
        // 键盘收起：下次弹出按新会话（App 记录）定中英；刷新这个 App 记录的时间
        asciiModeController.onKeyboardHidden()
        mainWindowGlassBlurVisible = false
        clearInputState()
        recentClipboardItemsState.value = emptyList()
        // 键盘隐藏时重置快捷发送表单临时态：表单开启状态下直接隐藏键盘（未走 onClose）
        // 会把 showQuickSendForm 残留到下次弹窗，候选栏上方渲染出残留表单背景造成遮挡；
        // 回车键文案也需一并还原（打开表单时被改为"确定"）。
        if (uiState.value.showQuickSendForm || uiState.value.quickSendFormFocused) {
            uiState.value = uiState.value.copy(
                showQuickSendForm = false,
                quickSendFormFocused = false,
                quickSendCodeFocused = false,
                quickSendEditingItemId = null,
                quickSendEditingItemText = "",
                quickSendEditingItemCode = "",
                quickSendEditClipboardItemId = null,
                enterKeyText = tr(R.string.s_fasong),
            )
            QuickSendFormEditTextHolder.editText = null
            QuickSendFormCodeEditTextHolder.editText = null
        }
        // 表情面板同理：键盘隐藏后残留展开态会让下次弹出直接少一截键盘
        if (uiState.value.showEmojiPanel) closeEmojiPanel()
        clearMainWindowGlassBlur()
        mainWindowGlassBlurBounds = null
        applyKeyboardWindowHeight(window.window ?: return)
        window.window?.decorView?.requestApplyInsets()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        mainWindowGlassBlurVisible = true
        // 窗口重新显示：拆掉旧的模糊子窗口，让系统重新采样当前页面
        applyWindowBackground()
        runCatching {
            glassBlurWindows.values.forEach { it.recreate() }
            glassBlurRect?.let(::updateGlassBlur)
        }
        // 键盘弹出时对比系统取色与缓存的动态主题色，壁纸取色变化则重建主题并热更新 UI。
        // 每次弹出只做两次资源读取对比，取色未变时零成本。
        KeyboardThemes.refreshDynamicSchemes(this)
        // 键盘弹出也视为一次「打开」：内置引擎优先，插件桥回落
        if (ClipboardObjectStoreSync.isBuiltinEnabled(this)) {
            ObjectStorageSyncCoordinator.of(this).requestAutomatic(throttle = true)
        } else {
            clipboardSyncBridge?.pullOnce()
        }
    }
    
    private fun clearInputState() {
        englishCorrection.reset()
        closeToolPanel()
        lastSpaceCommitAt = 0L
        // 输入会话结束：展开候选页回到收起态，避免下次弹出残留空页。
        keyboardViewModel.setCandidatePageExpanded(false)
        // 输入会话结束：关闭残留的面板页面（表情/符号等 overlay），
        // 避免下次键盘弹出时在候选栏上方渲染上次的面板背景
        var page = keyboardViewModel.page.value
        while (page is com.kingzcheung.xime.keyboard.KeyboardPage.Overlay) {
            keyboardViewModel.closeOverlay()
            page = keyboardViewModel.page.value
        }
        calculatorEngine.clear()
        rimeEngine.clearComposition()
        t9PartialSegments.clear()
        // 输入法隐藏/结束输入：静默停止语音会话，丢弃未识别文本，避免迟到结果写入新输入框
        if (uiState.value.isVoiceMode || voiceRecordingStarted) {
            voiceRecognitionHandler.abandonSession()
            voiceRecognitionHandler.stopRecognition()
            voiceRecognitionHandler.cancelPreStart()
            isTrackingVoiceButtons = false
            voiceRecordingStarted = false
            voiceAmplitudeState.floatValue = 0f
            uiState.value = uiState.value.copy(
                isVoiceMode = false,
                voiceSticky = false,
                voiceButtonState = VoiceButtonState(),
                voiceRecognitionState = RecognitionState.IDLE,
                voiceRecognizedText = "",
                voiceAmplitude = 0f
            )
            keyboardViewModel.exitVoice()
        }
        uiState.value = uiState.value.copy(
            t9ResetSignal = uiState.value.t9ResetSignal + 1,
            t9RightCandidateSelectedCount = 0,
            t9SelectedCandidatePinyin = ""
        )
        candidateState.value = candidateState.value.copy(
            candidates = emptyList(),
            candidateComments = emptyList(),
            inputText = "",
            isComposing = false,
            isShowingRecentClipboard = false,
            associationCandidates = emptyList(),
            pendingEnglishText = "",
            hasNextPage = false,
            hasPrevPage = false,
            englishReplaceSupported = true,
            candidateActions = emptyList()
        )
        // 收键盘 / 结束输入：宿主可能已把行内拼音定案，按区间收回再删（BRO-518）
        endComposingInputBox(reclaimCommitted = true)
    }

    /**
     * 输入框是否存在 IME 写入的 composing 区域（拼音编码回显 / 语音识别临时文本）。
     * Android 无法查询宿主编辑器的 composing 状态，由写入点主动标记。
     */
    private var inputBoxComposingActive = false

    /** 图片提交前已结束宿主组合区，不能再写空串覆盖选区。 */
    internal fun finishImageComposition(stillCurrent: () -> Boolean) {
        inputBoxComposingActive = false
        lastInlineComposingText = ""
        t9PartialSegments.clear()
        keyRouter.postRimeJob {
            if (!stillCurrent()) return@postRimeJob
            rimeEngine.clearComposition()
            withContext(Dispatchers.Main) { if (stillCurrent()) updateUI() }
        }
    }

    /** 标记刚向输入框写入了 composing 文本（showInputBoxComposition / 语音 partial）。 */
    internal fun markInputBoxComposing() {
        inputBoxComposingActive = true
        lastInlineComposingText = ""
    }

    /**
     * 当前输入框能否显示行内拼音（BRO-518）。onStartInput 按输入框类型初始化：
     * 密码框、TYPE_NULL（终端等）为 false；写 composing 时宿主返回 false 也置 false，
     * 本输入框余下的时间退回候选栏气泡。
     */
    internal var inlineComposingSupported = true

    /** 拼音编码此刻是否显示在输入框里：设置选「输入框内」且当前输入框支持。 */
    internal fun preeditInInputBox(): Boolean =
        inlineComposingSupported && isHostEditorTarget() &&
            SettingsPreferences.getInputTextLocation(this) == SettingsPreferences.INPUT_TEXT_INPUT_BOX

    /** 宿主拒绝 composing（setComposingText 返回 false）：本输入框改用气泡，并让候选栏马上显示气泡。 */
    internal fun onInlineComposingRejected() {
        inlineComposingSupported = false
        inputBoxComposingActive = false
        FileLogger.i(TAG, "inline composing rejected by editor, fallback to bubble")
        candidateState.value = candidateState.value.copy(preeditInInputBox = false)
    }

    /**
     * 清理输入框中的 composing 区域（未上屏的拼音编码 / 语音临时文本）。
     *
     * 无论输入位置设置（输入框/候选栏）都执行。
     * 注意：composing 区域不存在时 [InputConnection.setComposingText] 并非空操作——
     * 它会在光标处"插入"空串，光标处有选中文字时等于删除整个选区
     * （收起键盘/焦点切换误删选中文字的根因）。因此仅在标记过 composing 时才清空，
     * 否则只调用 finishComposingText（无 composing 时是无害空操作，仅兜底清理残留 span）。
     */
    internal fun endComposingInputBox(reclaimCommitted: Boolean = false) {
        currentInputConnection?.let {
            if (inputBoxComposingActive) {
                if (reclaimCommitted) reclaimInlineComposing(it)
                it.setComposingText("", 0)
                it.finishComposingText()
            } else {
                it.finishComposingText()
            }
        }
        inputBoxComposingActive = false
        lastInlineComposingText = ""
    }

    /** 最近一次写进输入框的行内拼音（BRO-518）；语音等其他写入点写 composing 时清空。 */
    internal var lastInlineComposingText = ""
    /** 写这段拼音时的输入框（App + fieldId）：换框后 currentInputEditorInfo 已是新框，只能写入时记。 */
    private var lastInlinePkg = ""
    private var lastInlineFieldId = 0

    /** 宿主最近一次 onUpdateSelection 报的 composing 区间（-1 = 没有）。 */
    private var editorComposingStart = -1
    private var editorComposingEnd = -1

    /** 行内拼音写进输入框且宿主接受后调用：记下原文和所在输入框。 */
    internal fun noteInlineComposingWritten(text: String) {
        lastInlineComposingText = text
        val info = currentInputEditorInfo
        lastInlinePkg = info?.packageName.orEmpty()
        lastInlineFieldId = info?.fieldId ?: 0
    }

    /** 这段拼音在输入框里的末尾位置：宿主报的 composing 区间长度对得上用它，否则用光标。 */
    private fun lastInlineEnd(): Int {
        val len = lastInlineComposingText.length
        return if (editorComposingEnd >= 0 && editorComposingEnd - editorComposingStart == len) {
            editorComposingEnd
        } else {
            editorSelectionStart
        }
    }

    /**
     * 收键盘 / 回桌面 / 结束输入时，宿主可能已经先把 composing 定案（模拟器实测：
     * Android 14 收键盘时拼音被留在输入框里，我们随后的 setComposingText("") 删不到）。
     * 宿主最后报的 composing 区间正好是我们写的拼音、光标在它末尾、光标前文字也对得上时，
     * 把这段重新标成 composing，交给随后的 setComposingText("") 删掉。对不上就什么都不做。
     */
    private fun reclaimInlineComposing(ic: InputConnection) {
        val text = lastInlineComposingText
        val end = editorSelectionStart
        if (text.isEmpty() || end != editorSelectionEnd || end < text.length) return
        if (editorComposingStart != end - text.length || editorComposingEnd != end) return
        val before = runCatching { ic.getTextBeforeCursor(text.length, 0)?.toString() }.getOrNull()
        if (before == null) {
            // 连接已被宿主关掉（回桌面 / 换 App 时系统先定案再断开，模拟器实测读回 null）：
            // 这时删不了，记下来，等回到同一个输入框时再删（见 cleanOrphanInlineOnStart）
            orphanLastInline()
            return
        }
        if (before != text) return
        ic.setComposingRegion(end - text.length, end)
    }

    /** 最多记 [ORPHAN_INLINE_MAX] 段（网页里在几个框之间来回点，每个框各留一段）。 */
    private val orphanInlines = ArrayDeque<OrphanInline>()

    private fun orphanLastInline() {
        val text = lastInlineComposingText
        if (text.isEmpty()) return
        if (orphanInlines.size >= ORPHAN_INLINE_MAX) orphanInlines.removeFirst()
        orphanInlines.addLast(OrphanInline(lastInlinePkg, lastInlineFieldId, text, lastInlineEnd(), SystemClock.uptimeMillis()))
        FileLogger.i(TAG, "inline composing orphaned (len=${text.length}), clean on return")
    }

    /**
     * onStartInput 开头调用（选区字段被新输入框覆盖之前）：上一个输入框里还挂着行内拼音、
     * 我们没来得及删——典型是网页里换输入框（restarting=true，onFinishInput 不来，
     * 浏览器换焦点时已把它定案）。记成遗留，复位标记，免得之后对新输入框执行 setComposingText("")。
     */
    private fun orphanInlineOnInputSwitch() {
        if (!inputBoxComposingActive || lastInlineComposingText.isEmpty()) return
        orphanLastInline()
        inputBoxComposingActive = false
        lastInlineComposingText = ""
    }

    /**
     * 回到留下拼音的那个输入框时删掉它（BRO-518）：同一 App、同一 fieldId、光标正好在那段拼音末尾、
     * 光标前文字一字不差才删（删掉就作废）。别的输入框、光标不在那里都不动，留着等下次
     * （网页里几个输入框共用一个 fieldId，回到别的框时不能作废）。超过 10 分钟作废。
     */
    private fun cleanOrphanInlineOnStart(attribute: EditorInfo?) {
        if (orphanInlines.isEmpty() || attribute == null) return
        val now = SystemClock.uptimeMillis()
        orphanInlines.removeAll { now - it.at > ORPHAN_INLINE_TTL_MS }
        val ic = currentInputConnection ?: return
        // 同一 App、同一 fieldId、光标在末尾的几条里从新到旧逐条比文字，第一条对得上的才删
        val o = pickOrphanInline(
            orphanInlines, attribute.packageName, attribute.fieldId,
            attribute.initialSelStart, attribute.initialSelEnd,
        ) { n -> runCatching { ic.getTextBeforeCursor(n, 0)?.toString() }.getOrNull() } ?: return
        orphanInlines.remove(o)
        ic.deleteSurroundingText(o.text.length, 0)
        FileLogger.i(TAG, "orphan inline composing removed (len=${o.text.length})")
    }

    /**
     * 当前输入框是否受限（密码/终端/NO_SUGGESTIONS，见 EditorInfoClassifier）：
     * 英文联想等补全类功能应短路。
     */
    internal fun isEditorRestricted(): Boolean = editorRestricted

    internal fun isSecretEditor(): Boolean = editorSecret

    /**
     * 当前宿主是否支持英文候选的"回删替换"机制。
     *
     * 英文直接上屏模式下，选中候选词需要 deleteSurroundingText 回删已上屏编码再提交候选词；
     * 终端等受限宿主对该能力（含文本探测接口）通常不支持，探针返回 null。
     * 此类宿主直接不提供英文联想候选。
     */
    internal fun supportsEnglishCandidateReplace(): Boolean {
        if (!englishContextAllowed()) return false
        val ic = currentInputConnection ?: return false
        return runCatching { ic.getTextBeforeCursor(1, 0) != null }.getOrDefault(false)
    }

    override fun onDestroy() {
        typingAnalytics.end()
        correctionSession.flush()
        textCommit.finishImageSession(ImageTraceDetail.DESTROY)
        if (::clipboardManager.isInitialized && clipboardManager.onExternalClipboardChange === clearImageHint) {
            clipboardManager.onExternalClipboardChange = null
        }
        predictionManager.finish()
        editorUndoSession++
        englishCorrection.release()
        RecentMediaCollector.onKeyboardHidden(this)
        clearMainWindowGlassBlur()
        super.onDestroy()
        // 模糊子窗口随输入法服务一起销毁
        runCatching { glassBlurWindows.values.forEach { it.dispose() } }
        glassBlurWindows.clear()
        glassSurfaceBounds.clear()
        glassBlurAvailabilityListener?.let { listener ->
            runCatching {
                getSystemService(android.view.WindowManager::class.java)
                    ?.removeCrossWindowBlurEnabledListener(listener)
            }
        }
        glassBlurAvailabilityListener = null
        try {
            contentResolver.unregisterContentObserver(uiNightModeObserver)
        } catch (_: Exception) {
        }
        sharedPrefsListener?.let {
            SettingsPreferences.getPrefsPublic(this).unregisterOnSharedPreferenceChangeListener(it)
        }
        RimeEngine.setDeploymentCallback { _, _ -> }
        stopClipboardSync()
        if (::clipboardManager.isInitialized) {
            clipboardManager.release()
        }
        _viewModelStore.clear()
        feedbackManager.release()
        rimeEngine.destroy()
        AssociationManager.release()
        voiceRecognitionHandler.release()
        com.kingzcheung.xime.handwriting.HandwritingEngine.release()
        ExtensionManager.release()
        com.kingzcheung.xime.association.MnnPredictionEngine.releaseSharedEnv()
        serviceScope.cancel()
        keyProcessingDispatcher.close()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }
    
    internal fun hideKeyboard() {
        if (uiState.value.showEmojiPanel &&
            com.kingzcheung.xime.ui.emoji.EmojiSearchInput.hideSearchKeyboard()) return
        clearInputState()
        requestHideSelf(0)
    }
    
    internal fun updateUI() {
        val composition = rimeEngine.getComposition()
        // 候选词变换（hotPath 插件能力）：仅 key-processing 线程同步等插件（至多 15ms），
        // 主线程调用点（联想上屏/光标移动/剪贴板点选后的刷新）一律跳过——主线程永不等待插件；
        // 这些调用点组合态已清空（input 为空），正常不触发，Looper 判定仅为防御
        val transformed = if (composition.input.isNotEmpty() &&
            android.os.Looper.myLooper() != android.os.Looper.getMainLooper()
        ) {
            candidateTransform.transform(
                inputText = composition.input,
                preedit = composition.preedit,
                engineCandidates = composition.candidates.toList(),
                asciiMode = composition.isAsciiMode,
            )
        } else {
            null
        }
        val display = correctionSession.display(
            transformed?.candidates ?: composition.candidates.toList(),
            transformed?.actions.orEmpty(), composition.input,
            !composition.isAsciiMode && !composition.hasPrevPage && composition.preedit.all { it.code < 128 }
        )
        sessionController.applyComposition(
            composition.copy(candidates = display.candidates.toTypedArray()), display.actions
        )
    }

    /**
     * 用户开始输入时清除候选栏中的 inline suggestions，让位于正常输入候选。
     */
    internal fun dismissInlineSuggestions() {
        inlineSuggestionManager?.clear()
    }


    

    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (inlineSuggestionManager == null) return null
        updateInlineSuggestionTheme()
        val result = inlineSuggestionManager.onCreateInlineSuggestionsRequest(uiExtras)
        return result
    }

    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        predictionManager.withdraw()
        val accepted = inlineSuggestionManager?.onInlineSuggestionsResponse(response) ?: false
        if (inlineSuggestionManager?.suggestions?.isNotEmpty() == true) englishCorrection.cancelPrediction()
        return accepted
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun updateInlineSuggestionTheme() {
        val state = uiState.value
        val isDark = when (state.darkMode) {
            1 -> true
            2 -> (resources.configuration.uiMode.and(
                android.content.res.Configuration.UI_MODE_NIGHT_MASK
            )) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            else -> false
        }
        val t = com.kingzcheung.xime.ui.theme.KeyboardThemes
        inlineSuggestionManager?.apply {
            val c = t.getCandidateTextColor(state.themeId, isDark)
            candidateTextColorArgb = (c.alpha * 255).toInt() shl 24 or
                (c.red * 255).toInt() shl 16 or
                (c.green * 255).toInt() shl 8 or
                (c.blue * 255).toInt()
            val label = c.copy(alpha = 0.6f)
            labelTextColorArgb = (label.alpha * 255).toInt() shl 24 or
                (label.red * 255).toInt() shl 16 or
                (label.green * 255).toInt() shl 8 or
                (label.blue * 255).toInt()
            isDarkTheme = isDark
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        val state = uiState.value
        if (state.isCompact) {
            try {
                val decor = window.window?.decorView
                if (decor != null) {
                    val navBarBg = decor.findViewById<View>(android.R.id.navigationBarBackground)
                    val navBarH = navBarBg?.height ?: 0
                    val h = (decor.height - navBarH).coerceAtLeast(0)
                    outInsets.contentTopInsets = h
                    outInsets.visibleTopInsets = h
                    outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
                    return
                }
            } catch (_: Exception) { }
            super.onComputeInsets(outInsets)
        } else if (state.isFloatingMode) {
            outInsets.apply {
                contentTopInsets = resources.displayMetrics.heightPixels
                visibleTopInsets = resources.displayMetrics.heightPixels
                touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                // 卡片矩形以 onCardPositioned 实测（窗口坐标）为唯一真源；
                // 首帧实测前用 FloatingCardGeometry 兜底推算。此前在这里按
                // "0.85×窗口宽 + 公式卡高"重推，横屏下宽度直接错（0.85×长边
                // ≠ 实际 0.85×短边）、高度随公式值漂移，触摸区与卡片错位。
                val bounds = floatingCardBounds?.takeIf { it.heightPx > 0 } ?: run {
                    val density = resources.displayMetrics.density
                    val decor = window.window?.decorView
                    val windowWidthPx = decor?.width?.takeIf { it > 0 }
                        ?: resources.displayMetrics.widthPixels
                    val statusBarHeightDp = tryGetStatusBarHeightDp(this@XimeInputMethodService, window.window)
                    val windowHeightPx = (resources.displayMetrics.heightPixels -
                        (statusBarHeightDp * density).toInt()).coerceAtLeast(1)
                    val config = resources.configuration
                    val portraitWidthDp = minOf(config.screenWidthDp, config.screenHeightDp)
                    FloatingCardGeometry.fallbackBounds(
                        windowWidthPx = windowWidthPx,
                        windowHeightPx = windowHeightPx,
                        offsetXdp = state.floatingOffsetX,
                        offsetYdp = state.floatingOffsetY,
                        cardWidthDp = FloatingCardGeometry.floatingCardWidthDp(
                            portraitWidthDp, config.screenWidthDp,
                            SettingsPreferences.getFloatingWidthPercent(this@XimeInputMethodService),
                        ),
                        cardHeightDp = FloatingCardGeometry.fallbackCardHeightDp(
                            FloatingCardGeometry.floatingKeyboardHeightDp(
                                userHeightDp = SettingsPreferences.getFloatingHeightDp(this@XimeInputMethodService),
                                dockedHeightDp = SettingsPreferences.getKeyboardHeightDp(this@XimeInputMethodService, false)
                                    .coerceAtMost((config.screenHeightDp * 8) / 10),
                                availableHeightDp = (windowHeightPx / density).toInt(),
                            ),
                            state.keyboardBottomPaddingDp,
                        ),
                        density = density,
                    )
                }
                touchableRegion.set(bounds.left, bounds.top, bounds.right, bounds.bottom)
                if (clipboardHint != null) imageHintBounds?.let { touchableRegion.union(it) }
            }
        } else {
            // 非浮动模式：窗口全屏，容器物理高度 = Compose 内容总高（含底部留白），
            // 容器在窗口内底部对齐（gravity BOTTOM）。
            // contentTopInsets 直接用容器顶部在窗口中的 y 同步计算：
            // 容器高度变化（面板撑高/收起）→ View relayout → traversal → 本方法
            // 自动以新几何重算并上报，无需 hack；窗口全屏时 super 会误判键盘占满
            // 全屏导致布局下沉，故必须显式报告容器顶部。
            if (::keyboardContainer.isInitialized && keyboardContainer.height > 0) {
                val loc = IntArray(2)
                keyboardContainer.getLocationInWindow(loc)
                val topPx = loc[1].coerceAtLeast(0)
                outInsets.contentTopInsets = topPx
                outInsets.visibleTopInsets = topPx
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            } else {
                super.onComputeInsets(outInsets)
            }
        }
    }

    /** 插件下行事件投递器（input_changed / text_committed，敏感输入豁免）。 */
    internal val pluginEvents = PluginEventDispatcher(this)

    /** 候选词变换协调器（插件 candidate_transform 能力，hotPath：key-processing 线程同步调用）。 */
    internal val candidateTransform = CandidateTransformCoordinator(this)

    /** 五笔连打的累积缓冲：满码不逐字上屏，先攒在这里（见 [commitText]）。 */
    internal val chainedCommit = ChainedCommitBuffer()

    /** 当前方案是否开启了连打。 */
    internal fun isChainedInputActive(): Boolean =
        WubiSchemas.isChainedEnabledFor(this, SettingsPreferences.getCurrentSchema(this))

    /**
     * 连打模式下把文本攒进缓冲并刷新候选栏，而不是直接落盘。
     *
     * 返回 true 表示已被连打接管（调用方不要再 commitText）。
     */
    internal fun appendToChainedBuffer(text: String): Boolean {
        if (!isChainedInputActive() || text.isEmpty()) return false
        chainedCommit.append(text)
        refreshChainedCandidates()
        return true
    }

    /** 把连打缓冲刷新到候选栏：整句作为唯一"候选"，同时保留引擎的后续候选。 */
    internal fun refreshChainedCandidates() {
        val staged = chainedCommit.text
        val current = candidateState.value
        candidateState.value = current.copy(
            associationCandidates = if (staged.isEmpty()) emptyList() else listOf(staged),
            // 连打时编码区显示已攒内容，用户能直观看到"这句话还差什么"
            preeditText = staged,
        )
    }

    /** 提交连打缓冲（空格/回车/选词时调用）；返回实际上屏的文本。 */
    internal fun drainChainedBuffer(): String {
        val text = chainedCommit.drain()
        if (text.isNotEmpty()) {
            commitText(text)
            refreshChainedCandidates()
        }
        return text
    }

    /** 连打模式下退格：删缓冲末尾一个字；缓冲空时返回 false 交给常规退格。 */
    internal fun deleteChainedLast(): Boolean {
        if (!isChainedInputActive() || chainedCommit.isEmpty) return false
        chainedCommit.deleteLast()
        refreshChainedCandidates()
        return true
    }

    internal fun commitEnglishText(text: String, target: EditorTarget) =
        commitTextAndPredict(text, target, isPaste = false)

    override fun commitText(text: String) {
        englishCorrection.reset()
        val target = captureEditor()
        if (!isCurrent(target)) return
        if (textCommit.commitEmojiSearchText(text)) {
            CorrectionPriors.clear()
            predictionManager.resetContext()
            return
        }
        commitTextAndPredict(text, target, isPaste = false)
    }

    /**
     * 粘贴性质上屏（键盘剪贴板点选/编辑面板提交）：与 [commitText] 相同的宿主上屏路径，
     * 不参与个人习惯学习或预测， text_committed 事件带 is_paste 标记——事件语义是"文本上屏"
     * （照常投递给所有订阅插件），是否把粘贴计入打字量由插件自行决定
     * （typing-stats 过滤，用户反馈"一天一万多字"的主要来源即长文本粘贴）。
     */
    internal fun commitPastedText(text: String) {
        englishCorrection.reset()
        correctionSession.reset()
        val target = captureEditor()
        if (!isCurrent(target)) return
        predictionManager.resetContext()
        commitTextAndPredict(text, target, isPaste = true)
    }

    internal fun commitRimeText(
        text: String, origin: CommitOrigin = CommitOrigin.RIME_SELECTED, segments: List<String> = listOf(text),
        target: EditorTarget = captureEditor(), partial: Boolean = false, correctionPick: CorrectionPick? = null,
    ): Boolean {
        if (!isCurrent(target)) return false
        if (textCommit.commitEmojiSearchText(text)) {
            if (!partial) CorrectionPriors.clear()
            predictionManager.resetContext()
            return false
        }
        return commitTextAndPredict(text, target, false, origin, segments, partial, correctionPick)
    }

    internal fun commitKeyText(text: String) {
        if (text.isSentenceEnd(true)) commitRimeText(text, CommitOrigin.PUNCTUATION) else commitText(text)
    }

    private fun commitTextAndPredict(
        text: String, target: EditorTarget, isPaste: Boolean, origin: CommitOrigin = CommitOrigin.UNKNOWN,
        segments: List<String> = listOf(text), partial: Boolean = false, correctionPick: CorrectionPick? = null,
    ): Boolean {
        if (!isCurrent(target)) return false
        com.kingzcheung.xime.stats.TypingStats.onCommit(
            text, isPaste, com.kingzcheung.xime.stats.TypingStatsData.Source.OTHER,
        )
        return commitTextSilently(text, target, isPaste, origin, segments, partial, correctionPick)
    }

    /**
     * 快捷发送表单内退格：按焦点路由到文本框/触发编码框，删除光标前字符或选区。
     * 与原行为对齐：表单显示即处理（未聚焦时删文本框），焦点在编码框时删编码框。
     * 需在主线程调用；返回 false 表示表单未显示（调用方继续常规退格流程）。
     */
    internal fun deleteInQuickSendForm(): Boolean {
        if (!uiState.value.showQuickSendForm) return false
        val et = if (uiState.value.quickSendFormFocused && uiState.value.quickSendCodeFocused)
            QuickSendFormCodeEditTextHolder.editText
        else QuickSendFormEditTextHolder.editText
        et?.let { box ->
            val start = box.selectionStart.coerceAtLeast(0)
            val end = box.selectionEnd.coerceAtLeast(start)
            if (end > start) {
                box.text?.delete(start, end)
                try { box.setSelection(start) } catch (_: Exception) {}
            } else if (start > 0) {
                box.text?.delete(start - 1, start)
                try { box.setSelection(start - 1) } catch (_: Exception) {}
            }
        }
        return true
    }

    /**
     * 静默上屏：与 [commitText] 相同的落盘路径（内部编辑器重定向、InputConnection、
     * text_committed 事件、联想上下文/输入统计），但不触发联想推理。
     * 手写叠写自动上屏/替换使用——笔画替换频率高，逐次推理既浪费又会闪烁候选栏。
     * [isPaste] 标记粘贴性质上屏，透传到 text_committed payload（见 commitPastedText）。
     * 需在主线程调用。
     */
    internal fun commitTextSilently(
        text: String, target: EditorTarget, isPaste: Boolean = false, origin: CommitOrigin = CommitOrigin.UNKNOWN,
        segments: List<String> = listOf(text), partial: Boolean = false, correctionPick: CorrectionPick? = null,
    ): Boolean {
        if (!isCurrent(target)) return false
        val pick = correctionPick?.takeIf {
            !isPaste && !partial && origin == CommitOrigin.RIME_SELECTED && it.text == text &&
                CorrectionPriors.matchesInput(uiState.value.currentSchemaId, it.code)
        }
        if (isPaste || !isHostEditorTarget()) correctionSession.reset()
        if (text.isNotEmpty()) {
            textCommit.onNonImageInput()
            invalidateEditorUndo()
            if (!partial) CorrectionPriors.clear()
        }
        // 会话日志：上屏文本（用于把按键序列与其最终结果对齐）
        KeyTapLogger.recordCommit(text, isPaste)
        if (target.kind != EditorKind.HOST) {
            val box = target.instance as? android.widget.EditText ?: return false
            mainHandler.post {
                if (!isCurrent(target)) return@post
                val start = box.selectionStart.coerceAtLeast(0)
                box.text?.replace(start, box.selectionEnd.coerceAtLeast(start), text)
                runCatching { box.setSelection(start + text.length) }
            }
            predictionManager.resetContext()
            return false
        }
        if (!isPaste || !candidateState.value.isShowingRecentClipboard) dismissClipboardOnInput(committed = text)
        // 上屏会让光标前进 text.length，属自身写入
        val start = editorComposingStart.takeIf { it >= 0 } ?: minOf(editorSelectionStart, editorSelectionEnd)
        noteSelfWrite(text.length)
        if (!isCurrent(target)) return false
        val committed = runCatching { target.connection?.commitText(text, 1) == true }.getOrDefault(false)
        if (!isCurrent(target)) return false
        if (!committed) {
            predictionManager.resetContext()
            return false
        }
        typingAnalytics.commit(target, text, if (isPaste) CommitOrigin.PASTE else origin)
        if (!isPaste && origin == CommitOrigin.RIME_AUTO_COMMIT) {
            val state = candidateState.value
            val index = state.candidates.indexOf(text)
            if (index >= 0) typingAnalytics.zhPick(target, state, index, "auto_commit")
        }
        if (!isPaste) correctionSession.committed(target, pick, start)
        if (canLearn(target)) {
            predictionManager.committed(
                text, if (isPaste) CommitOrigin.PASTE else origin, segments,
                expectedCaret = start.takeIf { it >= 0 }?.plus(text.length),
            )
        } else predictionManager.resetContext()

        // text_committed 事件：真实上屏才累计/投递（内部编辑器分支已在上方 return；
        // 敏感输入框（密码）不计不投；粘贴性质上屏带 is_paste 标记，见 commitPastedText；
        // 详见 PluginEventDispatcher）
        pluginEvents.onTextCommitted(text, isPaste)

        if (isChineseMode && canLearn(target)) predictionManager.appendCommittedText(text)
        return true
    }

    // ── 删除会话撤回（下滑撤回删除，2026-10-02）────────────────────────
    // 设计见 [deleteSessionActive] 字段注释：删除是 30ms 级热路径，只在会话首尾
    // 各读一次输入框，靠两次快照之差还原"这次删掉了什么"，写入 lastClearedText，
    // 由既有 undo_clear 分支回插，不改动撤回通道本身。

    /** 编码串是否显示在输入框内（候选栏模式需单独记编码，输入框模式已含在文本差里）。 */
    private fun isInputTextInInputBox(): Boolean = preeditInInputBox()

    /** 读取光标前文本（受限窗口，见 [UNDO_TEXT_WINDOW]）。需主线程；读不到返回 null。 */
    private fun readTextBeforeCursorWindowed(): String? = runCatching {
        currentInputConnection?.getTextBeforeCursor(UNDO_TEXT_WINDOW, 0)?.toString()
    }.getOrNull()

    /** 完整快照优先用 extracted text，不完整窗口只在已知绝对光标能校验时接受。 */
    private fun readEditorSnapshot(): EditorSnapshot? = runCatching {
        if (!isHostEditorTarget() || editorSecret) return@runCatching null
        val ic = currentInputConnection ?: return@runCatching null
        val request = android.view.inputmethod.ExtractedTextRequest().apply {
            hintMaxChars = SAFE_TEXT_LIMIT
            flags = android.view.inputmethod.InputConnection.GET_TEXT_WITH_STYLES
        }
        val extracted = ic.getExtractedText(request, 0)
        if (extracted != null && extracted.startOffset == 0 && extracted.partialStartOffset < 0) {
            val text = extracted.text?.toString() ?: return@runCatching null
            val snapshot = EditorSnapshot(text, extracted.selectionStart, extracted.selectionEnd).apply {
                styledText = android.text.SpannedString(extracted.text)
            }
            if (text.length <= SAFE_TEXT_LIMIT && snapshot.valid) return@runCatching snapshot
        }
        val styleFlags = android.view.inputmethod.InputConnection.GET_TEXT_WITH_STYLES
        val before = ic.getTextBeforeCursor(SAFE_TEXT_LIMIT, styleFlags) ?: return@runCatching null
        val after = ic.getTextAfterCursor(SAFE_TEXT_LIMIT, styleFlags) ?: return@runCatching null
        val selected = ic.getSelectedText(styleFlags) ?: ""
        val start = minOf(editorSelectionStart, editorSelectionEnd)
        val end = maxOf(editorSelectionStart, editorSelectionEnd)
        if (start != before.length || end - start != selected.length || after.length >= SAFE_TEXT_LIMIT) {
            return@runCatching null
        }
        val styled = android.text.SpannableStringBuilder().append(before).append(selected).append(after)
        EditorSnapshot(styled.toString(), editorSelectionStart, editorSelectionEnd).apply {
            styledText = android.text.SpannedString(styled)
        }.takeIf { it.valid && it.text.length <= SAFE_TEXT_LIMIT }
    }.getOrNull()

    internal fun isHostEditorTarget(): Boolean =
        !isInternalEditorFocused() &&
            !(uiState.value.showEmojiPanel && com.kingzcheung.xime.ui.emoji.EmojiSearchInput.searchMode)

    internal fun dismissClearUndoPrompt() {
        editorUndoHistory.prompt?.let { editorUndoHistory.dismissPrompt(it.id) }
        syncClearUndoPrompt()
    }

    /** 撤回状态一变（打字、撤回、点 ×、换输入框）就同步「撤销」提示，并收起上滑清空的结果提示。 */
    private fun syncClearUndoPrompt() {
        val show = editorUndoHistory.prompt?.canUndo == true
        if (uiState.value.showClearUndoPrompt != show || uiState.value.clearNotice.isNotEmpty()) {
            uiState.value = uiState.value.copy(showClearUndoPrompt = show, clearNotice = "")
        }
    }

    private var clearNoticeToken = 0

    /** 上滑清空的结果提示放在候选栏：输入法没有通知权限，Android 13+ 上 Toast 会被系统吞掉。 */
    private fun showClearNotice(resId: Int) {
        val token = ++clearNoticeToken
        uiState.value = uiState.value.copy(showClearUndoPrompt = false, clearNotice = tr(resId))
        mainHandler.postDelayed({
            if (token == clearNoticeToken && uiState.value.clearNotice.isNotEmpty()) {
                uiState.value = uiState.value.copy(clearNotice = "")
            }
        }, CLEAR_NOTICE_MS)
    }

    internal fun resetEditorUndo() {
        keyRouter.cancelDeleteBatch()
        editorUndoHistory.clear()
        lastClearedText = ""
        lastUndoAnchorText = null
        deleteSessionActive = false
        deleteSessionSnapshot = null
        deleteRequestCount = 0
        deleteLongPress = false
        deletePressDownAt = 0L
        syncClearUndoPrompt()
    }

    /** 除撤销/重做外的输入会使最近删除事务失效。 */
    internal fun invalidateEditorUndo() {
        editorUndoHistory.clear()
        lastClearedText = ""
        lastUndoAnchorText = null
        syncClearUndoPrompt()
    }

    private fun replaceEditorSnapshot(expected: EditorSnapshot, target: EditorSnapshot): Boolean {
        val ic = currentInputConnection ?: return false
        if (readEditorSnapshot() != expected) return false
        applyingEditorUndo = true
        ic.beginBatchEdit()
        try {
            val hasStyles = listOf(expected.styledText, target.styledText).any { value ->
                value is android.text.Spanned && value.getSpans(0, value.length, Any::class.java).isNotEmpty()
            }
            val prefix = if (hasStyles) 0 else expected.text.commonPrefixWith(target.text).length
            val suffix = if (hasStyles) 0 else expected.text.substring(prefix)
                .commonSuffixWith(target.text.substring(prefix)).length
            if (!ic.setSelection(prefix, expected.text.length - suffix)) return false
            noteSelfWriteCaretDelta(target.selectionStart - expected.selectionStart)
            val replacement = target.styledText.subSequence(prefix, target.text.length - suffix)
            if (!ic.commitText(replacement, 1)) {
                ic.setSelection(expected.selectionStart, expected.selectionEnd)
                return false
            }
            // 某些宿主不支持 setSelection，文本替换已成功时仍须消费本次事务。
            ic.setSelection(target.selectionStart, target.selectionEnd)
            editorSelectionStart = target.selectionStart
            editorSelectionEnd = target.selectionEnd
            return true
        } finally {
            ic.endBatchEdit()
            applyingEditorUndo = false
        }
    }

    /**
     * 删除键上滑：清空整个输入框（BRO-509）。分支见 [EditorClear]：
     * 读得到全文的照旧记录、可下滑撤回；读不到全文或密码框也清，清完提示不能撤回；
     * 没清成一律提示，不静默失败。
     */
    internal fun clearEditorText() {
        correctionSession.reset()
        predictionManager.resetContext()
        if (!isHostEditorTarget()) {
            // 输入法自己的输入框（快捷发送表单 / 工具面板）：直接清对应 EditText
            val et = when {
                uiState.value.toolPanelInputFocused -> ToolPanelEditTextHolder.editText
                uiState.value.quickSendFormFocused && uiState.value.quickSendCodeFocused ->
                    QuickSendFormCodeEditTextHolder.editText
                uiState.value.quickSendFormFocused -> QuickSendFormEditTextHolder.editText
                else -> null
            }
            et?.text?.clear()
            return
        }
        val ic = currentInputConnection
        if (ic == null) {
            showClearNotice(R.string.s_qingkong_shibai)
            return
        }
        val io = object : EditorClear.Io {
            override fun snapshot() = readEditorSnapshot()
            override fun replace(expected: EditorSnapshot, target: EditorSnapshot) =
                replaceEditorSnapshot(expected, target)
            override fun textBefore(max: Int) = runCatching { ic.getTextBeforeCursor(max, 0) }.getOrNull()
            override fun textAfter(max: Int) = runCatching { ic.getTextAfterCursor(max, 0) }.getOrNull()
            override fun selectedText() = runCatching { ic.getSelectedText(0) }.getOrNull()
            override fun selectAll() =
                runCatching { ic.performContextMenuAction(android.R.id.selectAll) }.getOrDefault(false)
            override fun commitEmpty(caretDelta: Int): Boolean {
                noteSelfWriteCaretDelta(caretDelta)
                return runCatching { ic.commitText("", 1) }.getOrDefault(false)
            }
            override fun deleteSurrounding(before: Int, after: Int): Boolean {
                noteSelfWriteCaretDelta(-before)
                return runCatching { ic.deleteSurroundingText(before, after) }.getOrDefault(false)
            }
        }
        val result = EditorClear.clear(io, editorSecret)
        if (result.outcome != EditorClear.Outcome.ALREADY_EMPTY) invalidateEditorUndo()
        when (result.outcome) {
            EditorClear.Outcome.ALREADY_EMPTY -> Unit
            EditorClear.Outcome.CLEARED_UNDOABLE -> {
                editorUndoHistory.record(editorUndoSession, result.before!!, EditorSnapshot("", 0, 0), showPrompt = true)
                syncClearUndoPrompt()
            }
            EditorClear.Outcome.CLEARED_NO_UNDO -> showClearNotice(R.string.s_qingkong_buzhichi_chehui)
            EditorClear.Outcome.FAILED -> showClearNotice(R.string.s_qingkong_shibai)
            EditorClear.Outcome.UNVERIFIED -> showClearNotice(R.string.s_qingkong_wufaqueren)
        }
        Log.i(TAG, "clear_all: ${result.outcome} secret=$editorSecret")
    }

    /** 已在按键 FIFO 中，返回 true 表示本地事务已接管本次请求。 */
    internal fun performEditorUndo(redo: Boolean): Boolean {
        correctionSession.reset()
        if (!isHostEditorTarget()) {
            resetEditorUndo()
            return false
        }
        val handled = editorUndoHistory.apply(editorUndoSession, readEditorSnapshot(), redo, ::replaceEditorSnapshot)
        if (handled) {
            lastClearedText = ""
            lastUndoAnchorText = null
            predictionManager.clearCommittedText()
            dismissAssociations()
        }
        syncClearUndoPrompt()
        return handled
    }

    internal fun sendNativeEditorUndo(redo: Boolean) {
        correctionSession.reset()
        val action = if (redo) android.R.id.redo else android.R.id.undo
        if (!isHostEditorTarget()) {
            if (com.kingzcheung.xime.ui.emoji.EmojiSearchInput.searchMode) return
            val editor = when {
                uiState.value.toolPanelInputFocused -> ToolPanelEditTextHolder.editText
                uiState.value.quickSendCodeFocused -> QuickSendFormCodeEditTextHolder.editText
                else -> QuickSendFormEditTextHolder.editText
            }
            editor?.onTextContextMenuItem(action)
            return
        }
        val ic = currentInputConnection ?: return
        if (ic.performContextMenuAction(action)) return
        val now = SystemClock.uptimeMillis()
        val meta = KeyEvent.META_CTRL_ON or if (redo) KeyEvent.META_SHIFT_ON else 0
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_Z, 0, meta))
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_Z, 0, meta))
    }

    /** 首次退格实际执行前开账，避免记录尚在 FIFO 前方的输入。 */
    internal fun noteDeletePressDown() {
        deletePressDownAt = SystemClock.uptimeMillis()
    }

    internal fun consumeDeleteLongPress(): Boolean {
        val downAt = deletePressDownAt
        deletePressDownAt = 0L
        return downAt > 0L && SystemClock.uptimeMillis() - downAt >= android.view.ViewConfiguration.getLongPressTimeout()
    }

    internal fun beginDeleteSession(longPress: Boolean = false) {
        if (deleteSessionActive) {
            deleteRequestCount++
            deleteLongPress = deleteLongPress || longPress
            return
        }
        if (!isHostEditorTarget() || editorSecret || SettingsPreferences.isPrivacyInputEnabled(this) ||
            (currentInputEditorInfo?.inputType?.and(android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT &&
                !englishContextAllowed())
        ) return
        // 预编辑仅交给 Rime 删除。后续退格落到宿主时再建立完整事务。
        val candidates = candidateState.value
        if (candidates.inputText.isNotEmpty() || candidates.isComposing) return
        invalidateEditorUndo()
        val snapshot = readEditorSnapshot()
        val before = snapshot?.text?.take(minOf(snapshot.selectionStart, snapshot.selectionEnd))?.takeLast(UNDO_TEXT_WINDOW)
            ?: readTextBeforeCursorWindowed()
            ?: run {
                correctionSession.reset()
                return predictionManager.resetContext()
            }
        deleteSessionActive = true
        deleteRequestCount = 1
        deleteLongPress = longPress
        deleteSessionId = editorUndoSession
        deleteSessionBeforeText = before
        deleteSessionBeforeCode = if (isInputTextInInputBox()) "" else candidateState.value.inputText
        deleteSessionSnapshot = snapshot
    }

    /** 在退格批次排空后结算，一次长按生成一个事务。 */
    internal fun finishDeleteSession(eventTime: Long, firstDeleteTime: Long) {
        if (!deleteSessionActive) return
        deleteSessionActive = false
        val requestCount = deleteRequestCount
        val longPress = deleteLongPress
        deleteRequestCount = 0
        deleteLongPress = false
        val before = deleteSessionSnapshot
        deleteSessionSnapshot = null
        if (deleteSessionId != editorUndoSession || !isHostEditorTarget()) return
        val afterSnapshot = readEditorSnapshot()
        val afterCode = if (isInputTextInInputBox()) "" else candidateState.value.inputText
        if (before != null && afterSnapshot != null && before.text != afterSnapshot.text) {
            val start = afterSnapshot.selectionStart
            val end = before.selectionStart
            if (start in 0 until end && end <= before.text.length &&
                before.selectionEnd == end && afterSnapshot.selectionEnd == start &&
                before.text.removeRange(start, end) == afterSnapshot.text
            ) {
                val removed = before.text.substring(start, end)
                correctionSession.deleted(removed, firstDeleteTime, end)
                predictionManager.deleted(removed, eventTime)
            } else {
                correctionSession.reset()
                predictionManager.resetContext()
            }
            editorUndoHistory.record(editorUndoSession, before, afterSnapshot,
                showPrompt = before.text.isNotEmpty() && afterSnapshot.text.isEmpty() &&
                    DeleteUndo.shouldShowClearPrompt(requestCount, longPress))
            syncClearUndoPrompt()
            return
        }
        val after = afterSnapshot?.text?.take(minOf(afterSnapshot.selectionStart, afterSnapshot.selectionEnd))
            ?.takeLast(UNDO_TEXT_WINDOW) ?: readTextBeforeCursorWindowed() ?: run {
            correctionSession.reset()
            return predictionManager.resetContext()
        }
        val deleted = DeleteUndo.removedPrefix(deleteSessionBeforeText, after)
        correctionSession.deleted(deleted, firstDeleteTime, before?.selectionStart)
        predictionManager.deleted(deleted, eventTime)
        val removed = deleted +
            DeleteUndo.removedPrefix(deleteSessionBeforeCode, afterCode)
        if (removed.isEmpty()) return
        lastClearedText = removed
        lastUndoAnchorText = after
    }

    internal fun isUndoAnchorValid(): Boolean =
        isHostEditorTarget() && DeleteUndo.anchorMatches(lastUndoAnchorText, readTextBeforeCursorWindowed())

    /**
     * 删除光标前 count 个字符。
     * 焦点在输入法内部编辑器（快捷发送/工具面板）时作用于对应 EditText，
     * 否则作用于宿主 InputConnection。需在主线程调用。
     */
    internal fun deleteBeforeCursor(count: Int) {
        val quickSendFocused = uiState.value.showQuickSendForm
        if (quickSendFocused || uiState.value.toolPanelInputFocused) {
            val et = when {
                quickSendFocused && uiState.value.quickSendCodeFocused ->
                    QuickSendFormCodeEditTextHolder.editText
                quickSendFocused -> QuickSendFormEditTextHolder.editText
                else -> ToolPanelEditTextHolder.editText
            }
            et?.let { box ->
                val end = box.selectionStart.coerceAtLeast(0)
                val start = (end - count).coerceAtLeast(0)
                box.text?.replace(start, end, "")
            }
            return
        }
        // 删除会让光标后退 count，属自身写入
        selfWriteCaret.noteWrite(-count, android.os.SystemClock.uptimeMillis())
        currentInputConnection?.deleteSurroundingText(count, 0)
    }

    /**
     * 光标前文本与 expected 相同时替换为 replacement，返回是否替换成功。
     * 焦点在输入法内部编辑器时作用于对应 EditText，否则宿主 InputConnection。
     * 不匹配时不做任何操作（调用方决定降级策略）。需在主线程调用。
     */
    internal fun replaceBeforeCursor(
        expected: String, replacement: String, eligible: () -> Boolean = { true },
    ): Boolean {
        val target = captureEditor()
        if (!isCurrent(target)) return false
        val quickSendFocused = uiState.value.showQuickSendForm
        if (quickSendFocused || uiState.value.toolPanelInputFocused) {
            val et = when {
                quickSendFocused && uiState.value.quickSendCodeFocused ->
                    QuickSendFormCodeEditTextHolder.editText
                quickSendFocused -> QuickSendFormEditTextHolder.editText
                else -> ToolPanelEditTextHolder.editText
            } ?: return false
            val selStart = et.selectionStart
            if (selStart < 0 || selStart != et.selectionEnd) return false
            val start = (selStart - expected.length).coerceAtLeast(0)
            val before = et.text?.substring(start, selStart)
            if (before != expected || !eligible()) return false
            et.text?.replace(start, selStart, replacement)
            try { et.setSelection(start + replacement.length) } catch (_: Exception) {}
            return true
        }
        if (!englishRangeAllowed() || !eligible()) return false
        val ic = target.connection ?: return false
        val before = runCatching {
            ic.getTextBeforeCursor(expected.length, 0)?.toString()
        }.getOrNull()
        if (before != expected || !isCurrent(target) || !englishRangeAllowed() || !eligible()) return false
        predictionManager.resetContext()
        var replaced = false
        // 批量替换的净光标位移 = 新长度 - 旧长度
        selfWriteCaret.noteWrite(
            replacement.length - expected.length, android.os.SystemClock.uptimeMillis()
        )
        ic.beginBatchEdit()
        try {
            replaced = ic.deleteSurroundingText(expected.length, 0) && isCurrent(target) &&
                ic.commitText(replacement, 1)
        } finally {
            ic.endBatchEdit()
        }
        return replaced
    }

    /** 最近一次自身写入的时间：紧随其后的光标回调不算用户移动光标。 */
    private var lastSelfWriteAtMs = 0L

    /** 登记一次自身写入后的预期光标位移（见 [SelfWriteCaretGuard]），供直写 InputConnection 的路径调用。 */
    internal fun noteSelfWriteCaretDelta(delta: Int) {
        noteSelfWrite(delta)
    }

    private fun noteSelfWrite(delta: Int) {
        englishEditVersion++
        predictionManager.textChanged()
        val now = android.os.SystemClock.uptimeMillis()
        lastSelfWriteAtMs = now
        selfWriteCaret.noteWrite(delta, now)
    }

    /** DEL 键回退一个字符，同属自身写入。 */
    override fun sendDownUpKeyEvents(keyEventCode: Int) {
        if (keyEventCode == KeyEvent.KEYCODE_DEL) {
            noteSelfWrite(-1)
        }
        super.sendDownUpKeyEvents(keyEventCode)
        if (keyEventCode == KeyEvent.KEYCODE_ENTER) {
            predictionManager.newline()
            englishCorrection.refreshCaps()
        }
    }

    
    
}
