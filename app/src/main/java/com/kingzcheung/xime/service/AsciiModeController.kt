package com.kingzcheung.xime.service

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr

import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ascii（中/西文）模式唯一控制入口。
 *
 * 规则（Owner 12-17，**按 App 记忆**，见 [AppLanguageMemory]）：
 * - 键盘在某个 App 里开始新会话（新输入框 / 收起后再弹 / 进程或手机重启后）：这个 App 有记录、且距最后
 *   一次在这个 App 里用键盘 ≤ 30 天 → 用他上一次在这个 App 里选的中 / 英；没有记录或过期 → 英文（过期记录删掉）。
 * - 同一输入框续接（restarting，或键盘没收起、宿主重新发起同一个框）：保持当前中英。
 * - 密码框始终英文，不读不写记录；从密码框回到普通框（WebView 里换框是 restarting）按 App 记录重新定，
 *   密码框强制的英文不带出去。
 * - 只有用户手动切换成功（[Reason.USER_TOGGLE]：中英键、地球键、菜单中西开关）才写记录；面板同步不写。
 *   弹出 / 收起只刷新记录的时间，不每个键写盘。
 *
 * 引擎状态（rime 的 ascii_mode）怎么保证和界面一致，见 [EngineAsciiSync]：设不进去（锁被占 / 没会话）不当成功，
 * 记成待设目标，下一个键处理之前在按键线程持锁补设并回读确认；引擎就绪、重新部署后按界面状态再设一次。
 *
 * 引擎 ascii 的写入场景（均收敛到本类）：
 * - [switchAscii]：切换（用户显式 / 面板同步，[Reason] 决定写不写记录）
 * - [applyStartDecision]：onStartInput 的决策（新会话按 App 记录，同一输入框续接保持）
 * - [applyShowDecision]：键盘收起后重新弹出（没有新 onStartInput）按 App 记录
 * - [applyAfterEngineReady]：冷启动引擎晚于 onStartInput 就绪时把决策设进引擎
 * - [reassertAfterRebuild]：重新部署 / 重建会话后（引擎落回方案默认的中文）按界面状态补设
 * - [syncBeforeKey]：按键队列里每个键执行前，有待设目标就补上
 */
internal class AsciiModeController(private val service: XimeInputMethodService) {

    /** onStartInput 决策结果：[continuing] = 同一输入框续接（含 restarting），键盘界面不清 ascii 记忆。 */
    internal data class StartDecision(val ascii: Boolean, val continuing: Boolean)

    /** 上一次输入会话的输入框身份。 */
    private var lastEditor: EditorInfoClassifier.EditorIdentity? = null

    /** 键盘收起过、还没重新显示（进程刚起视为收起）。 */
    private var keyboardHidden = true

    /** 收起期间 onStartInput 已做过新会话决策：随后的 onStartInputView 不必再做。 */
    private var decidedWhileHidden = false

    /** 本会话用户手动切过中英（冷启动补做决策时不覆盖用户的选择）。switchAscii 在按键线程写。 */
    @Volatile
    private var userSwitchedInSession = false

    /** 当前输入会话所在 App 和是否密码框：手动切换时按它写记录（主线程写，按键线程读）。 */
    @Volatile
    private var sessionPackage: String? = null

    @Volatile
    private var sessionIsPassword = false

    /** 本会话想要的中英（开始输入的决策、之后的切换）：冷启动引擎就绪时按它设引擎。 */
    @Volatile
    private var desiredAscii = true

    /** 按 App 的中英记录：第一次用到时才打开偏好文件（服务构造时 Context 还没就绪）。 */
    private val memory by lazy { AppLanguageMemory.forContext(service) }

    /** 引擎 ascii 的可靠设置（锁被占时记成待设，下一个键前补上）。 */
    internal val engineSync = EngineAsciiSync(RimeAsciiOps(service)) { msg ->
        FileLogger.i(XimeInputMethodService.TAG, msg)
    }

    /** 切换原因：决定写不写按 App 的记录。 */
    enum class Reason {
        /** 用户显式中英切换（主键盘切换键、地球键、菜单中西开关）：写记录 */
        USER_TOGGLE,

        /** 面板上下文同步（进/出数字·符号面板、面板内中英键）：不写记录 */
        PANEL_SYNC,
    }

    /**
     * 切换引擎 ascii 模式（toggle 语义），完成后权威同步 uiState 与键盘布局。
     * 在后台线程调用（ImeKeyRouter 的 key-processing 线程，或底部工具条的 IO 线程）：
     * 先补上待设目标，再 toggleAsciiMode（阻塞等待 rimeLock，部署/维护持锁时排队，完成后自动切换），
     * 不静默失败、不阻塞主线程。返回 false 仅表示引擎不可用（session 创建失败）。
     */
    internal suspend fun switchAscii(reason: Reason): Boolean {
        // toggle 是在引擎当前值上翻转：待设目标没补上就翻，会翻错方向
        engineSync.syncBlocking("switchAscii[$reason]")
        val candState = service.candidateState.value
        val pendingEnglish = candState.pendingEnglishText
        withContext(Dispatchers.Main) { service.englishCorrection.reset() }
        if (pendingEnglish.isNotEmpty()) {
            // 英文直接上屏模式：编码字符已逐字落盘，切模式只需结束本轮输入（清状态），
            // 不可再 commitText 否则会重复输出整个词。
            withContext(Dispatchers.Main) {
                service.candidateState.value = service.candidateState.value.copy(
                    pendingEnglishText = "",
                    associationCandidates = emptyList()
                )
            }
        } else if (candState.isComposing) {
            if (candState.candidates.isNotEmpty()) {
                service.keyRouter.selectCandidateAsync(0)
            } else {
                val input = candState.inputText
                if (input.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        service.commitText(input)
                    }
                    service.rimeEngine.clearComposition()
                }
            }
        }
        val t0 = System.nanoTime()
        if (!service.rimeEngine.toggleAsciiMode()) {
            FileLogger.e(XimeInputMethodService.TAG, "switchAscii[$reason]: toggleAsciiMode FAILED (engine unavailable)")
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(service, tr(R.string.s_shurufayinqingbukeyong_qingsha_73e8c), android.widget.Toast.LENGTH_SHORT).show()
            }
            return false
        }
        // 持锁回读：isAsciiMode() 抢不到锁会返回 false，不能拿它当引擎状态
        val ascii = engineSync.readBlocking() ?: service.rimeEngine.isAsciiMode()
        desiredAscii = ascii
        if (reason == Reason.USER_TOGGLE) {
            userSwitchedInSession = true
            recordUserChoice(reason, ascii)
        }
        FileLogger.i(
            XimeInputMethodService.TAG,
            "switchAscii[$reason]: toggleAsciiMode ok, took ${(System.nanoTime() - t0) / 1_000_000}ms, rime ascii=$ascii"
        )
        withContext(Dispatchers.Main) {
            // 显式同步 uiState.isAsciiMode（权威源 = rime 引擎状态），
            // 不依赖 updateUI 链路异步回写，避免键盘 UI 与 rime 状态脱钩。
            FileLogger.i(XimeInputMethodService.TAG, "switchAscii[$reason]: rime ascii=$ascii, ui before=${service.uiState.value.isAsciiMode}")
            service.uiState.value = service.uiState.value.copy(isAsciiMode = ascii)
            service.typingAnalytics.update()
            service.predictionManager.moved()
            service.updateUI()
            // 主线程直接权威下发键盘布局切换（与 rime 状态一致），
            // 不依赖 Compose LaunchedEffect 侦测 uiState 后再异步 dispatch（部分机型调度延迟导致 UI 不更新）。
            val schemaId = service.rimeEngine.getCurrentSchema()
            service.keyboardViewModel.dispatch(
                com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction.AsciiModeChanged(ascii, schemaId)
            )
            service.englishCorrection.refreshCaps()
        }
        return true
    }

    /**
     * 地球键（ImeSchemaController.cycleLanguageKey）：英文 → 中文那一步走切方案、不经过 [switchAscii]，
     * 这里包一层：切完界面中英变了就算用户手动切换，写记录。按键线程调用。
     */
    internal suspend fun recordingLanguageKey(block: suspend () -> Unit) {
        val before = service.uiState.value.isAsciiMode
        block()
        val after = service.uiState.value.isAsciiMode
        if (after == before) return
        desiredAscii = after
        userSwitchedInSession = true
        recordUserChoice(Reason.USER_TOGGLE, after)
    }

    private fun recordUserChoice(reason: Reason, ascii: Boolean) {
        val pkg = sessionPackage
        if (AppLanguageRule.shouldRecord(reason, sessionIsPassword, pkg)) memory.record(pkg, ascii)
    }

    /**
     * onStartInput 的 ascii 决策（主线程）：
     * - 密码框：英文（优先于续接）；
     * - restarting：同一输入框刷新，保持当前；
     * - restarting=false 但键盘没收起、还是同一个输入框（聊天发完消息等）：保持当前中英；
     * - 其余（新输入框 / 收起后 / 进程重启）：按这个 App 的记录（没有或过期 → 英文）。
     * 把目标设进引擎（设不进去记成待设，下一个键前补上），返回结果供调用方同步 uiState 与键盘布局。
     */
    internal fun applyStartDecision(attribute: EditorInfo?, restarting: Boolean): StartDecision {
        val identity = EditorInfoClassifier.identityOf(attribute)
        val sameEditor = isSameEditorContinuation(keyboardHidden, lastEditor, identity)
        lastEditor = identity
        if (!restarting && keyboardHidden) decidedWhileHidden = true
        val continuing = restarting || sameEditor
        if (!continuing) userSwitchedInSession = false
        val isPassword = EditorInfoClassifier.isPasswordEditor(attribute)
        val pkg = attribute?.packageName
        val leftPassword = sessionIsPassword && !isPassword
        sessionPackage = pkg
        sessionIsPassword = isPassword
        val current = service.uiState.value.isAsciiMode
        val target = startAscii(restarting, isPassword, sameEditor, current, leftPassword) { memory.decideOnShow(pkg, isPassword) }
        desiredAscii = target
        engineSync.request(target, "applyStartDecision")
        return StartDecision(target, continuing)
    }

    /**
     * 键盘显示（onStartInputView）：收起后重新弹出、期间没有新的 onStartInput
     * （点同一个仍有焦点的输入框）时按新会话处理：按这个 App 的记录（没有或过期 → 英文）。
     * 返回目标 ascii 表示调用方需要重置键盘界面；null 表示无需处理。
     */
    internal fun applyShowDecision(info: EditorInfo?, restarting: Boolean): Boolean? {
        val needNewSession = keyboardHidden && !decidedWhileHidden && !restarting
        keyboardHidden = false
        decidedWhileHidden = false
        if (!needNewSession) return null
        lastEditor = EditorInfoClassifier.identityOf(info)
        userSwitchedInSession = false
        val isPassword = EditorInfoClassifier.isPasswordEditor(info)
        val pkg = info?.packageName
        sessionPackage = pkg
        sessionIsPassword = isPassword
        val target = startAscii(false, isPassword, false, service.uiState.value.isAsciiMode, leftPassword = false) {
            memory.decideOnShow(pkg, isPassword)
        }
        desiredAscii = target
        engineSync.request(target, "applyShowDecision")
        return target
    }

    /** 键盘收起（onWindowHidden）：下一次弹出不再算同一会话；刷新这个 App 记录的最后使用时间。 */
    internal fun onKeyboardHidden() {
        keyboardHidden = true
        decidedWhileHidden = false
        memory.touch(sessionPackage, sessionIsPassword)
    }

    /**
     * 冷启动：第一次 onStartInput 早于引擎就绪，决策只记下没设进引擎，引擎随后按方案默认值落在中文。
     * 就绪后（主线程）把本会话的目标设进引擎并同步 uiState；返回目标供调用方同步键盘布局，没处理返回 null。
     */
    internal fun applyAfterEngineReady(attribute: EditorInfo?, inputStarted: Boolean): Boolean? {
        if (!inputStarted || attribute == null || !RimeEngine.isInitialized()) return null
        val target = if (EditorInfoClassifier.isPasswordEditor(attribute)) true else desiredAscii
        engineSync.request(target, "applyAfterEngineReady(userSwitched=$userSwitchedInSession)")
        service.uiState.value = service.uiState.value.copy(isAsciiMode = target)
        return target
    }

    /**
     * 重新部署 / 重建会话之后（主线程）：引擎会话重建后 ascii_mode 落回方案默认（中文），
     * 按本会话想要的中英（= 键盘界面显示的）补设（设不进去记成待设，下一个键前补上）。
     */
    internal fun reassertAfterRebuild(why: String) {
        if (!RimeEngine.isInitialized()) return
        val target = if (sessionIsPassword) true else desiredAscii
        engineSync.request(target, "reassertAfterRebuild($why)")
    }

    /** 按键线程：下一个键执行前补上待设目标（没有待设时只读一个 volatile，不碰引擎）。 */
    internal fun syncBeforeKey() {
        if (engineSync.hasPending) engineSync.syncBlocking("syncBeforeKey")
    }

    companion object {
        /**
         * 开始输入时的目标 ascii（纯函数）：
         * 密码框 → 英文；刚离开密码框 → [remembered]（密码框强制的英文不带出去）；restarting / 同一输入框续接 → 保持当前；
         * 其余新会话 → [remembered]（按 App 记录，只在需要时调用）。
         */
        internal inline fun startAscii(
            restarting: Boolean,
            isPassword: Boolean,
            sameEditor: Boolean,
            currentAscii: Boolean,
            leftPassword: Boolean,
            remembered: () -> Boolean,
        ): Boolean = when {
            isPassword -> true
            leftPassword -> remembered()
            restarting -> currentAscii
            sameEditor -> currentAscii
            else -> remembered()
        }

        /** 键盘没收起过、且输入框身份和上一次相同：算同一输入框续接（纯函数）。 */
        internal fun isSameEditorContinuation(
            keyboardHidden: Boolean,
            last: EditorInfoClassifier.EditorIdentity?,
            current: EditorInfoClassifier.EditorIdentity?,
        ): Boolean = !keyboardHidden && last != null && current != null && last == current
    }
}

/** 引擎 ascii 的底层读写（便于单测换假引擎）。read / write 只能在持锁时调用。 */
internal interface AsciiEngineOps {
    /** 不拿锁的快速判断：引擎已初始化且没在部署 / 维护（没就绪时不去阻塞等锁）。 */
    fun engineReady(): Boolean

    /** 非阻塞抢引擎锁；抢到返回 true，调用方必须 [unlock]。 */
    fun tryLock(): Boolean

    /** 阻塞拿引擎锁（只在后台线程用）。 */
    fun lock()

    fun unlock()

    /** 持锁时：确保有会话后读 ascii_mode；引擎没初始化 / 建不了会话返回 null。 */
    fun readAsciiLocked(): Boolean?

    /** 持锁时：设 ascii_mode。 */
    fun writeAsciiLocked(value: Boolean)
}

/**
 * rime 引擎的实现：直接用全局 rimeLock（可重入），持锁期间 RimeEngine 的 tryLocked 读写一定能进去，
 * 不会出现「isAsciiMode 抢不到锁返回 false、setOption 抢不到锁悄悄跳过」。
 */
private class RimeAsciiOps(private val service: XimeInputMethodService) : AsciiEngineOps {
    override fun engineReady(): Boolean = RimeEngine.isInitialized() && !service.rimeEngine.isMaintaining()

    override fun tryLock(): Boolean = RimeEngine.rimeLock.tryLock()

    override fun lock() = RimeEngine.rimeLock.lock()

    override fun unlock() = RimeEngine.rimeLock.unlock()

    override fun readAsciiLocked(): Boolean? {
        if (!RimeEngine.isInitialized()) return null
        val engine = service.rimeEngine
        if (!engine.ensureSession()) return null
        return engine.getOption("ascii_mode")
    }

    override fun writeAsciiLocked(value: Boolean) {
        service.rimeEngine.setOption("ascii_mode", value)
    }
}

/**
 * 引擎 ascii 的可靠设置（GPT 并发审查第 7 条）：
 * - [request]（主线程）：先记下待设目标，抢到锁就当场设并回读；抢不到 / 没会话 / 回读不一致都不算成功，目标留着。
 * - [syncBlocking]（按键线程）：有待设目标就阻塞拿锁、设好并回读，一致才清掉；服务在每个按键任务执行前调用。
 * 待设目标只在持引擎锁时取出和清除；设的过程中主线程又给了新目标，新目标留着，下一轮接着补。
 */
internal class EngineAsciiSync(
    private val ops: AsciiEngineOps,
    private val log: (String) -> Unit,
) {
    private val stateLock = Any()
    private var pending: Boolean? = null

    /** 有没补上的目标（按键路径只读这一个 volatile）。 */
    @Volatile
    var hasPending: Boolean = false
        private set

    /** 当前待设目标（单测 / 诊断用）。 */
    fun pendingTarget(): Boolean? = synchronized(stateLock) { pending }

    /** 要求引擎设成 [target]（非阻塞）。返回 true = 已当场设好并回读一致；false = 记成待设，下一个键前补。 */
    fun request(target: Boolean, why: String): Boolean {
        synchronized(stateLock) {
            pending = target
            hasPending = true
        }
        if (!ops.tryLock()) {
            log("engineAscii: $why 目标 ascii=$target，引擎锁被占，记成待设，下一个键前补")
            return false
        }
        try {
            return applyLocked(why)
        } finally {
            ops.unlock()
        }
    }

    /** 阻塞拿锁补上待设目标（只在后台线程调用）。返回 true = 没有待设或已补上并回读一致。 */
    fun syncBlocking(why: String): Boolean {
        if (!hasPending) return true
        // 引擎没初始化 / 正在部署：这时按键本来就进缓存等补发，不在按键线程上干等几十秒的部署锁；
        // 目标留着，引擎就绪（applyAfterEngineReady）或下一个键再补
        if (!ops.engineReady()) {
            log("engineAscii: $why 引擎没就绪 / 部署中，待设目标留着")
            return false
        }
        ops.lock()
        try {
            // 补的过程中主线程又给了新目标：接着补，最多几轮
            repeat(MAX_ROUNDS) {
                if (!applyLocked(why)) return false
                if (!hasPending) return true
            }
            return !hasPending
        } finally {
            ops.unlock()
        }
    }

    /** 阻塞拿锁读引擎 ascii（只在后台线程调用）；没会话返回 null。 */
    fun readBlocking(): Boolean? {
        ops.lock()
        try {
            return ops.readAsciiLocked()
        } finally {
            ops.unlock()
        }
    }

    /** 持锁时：取待设目标，设进去并回读；一致且目标没被换掉才清除。返回是否设好（没有待设也算）。 */
    private fun applyLocked(why: String): Boolean {
        val target = synchronized(stateLock) { pending } ?: return true
        val before = ops.readAsciiLocked()
        if (before == null) {
            log("engineAscii: $why 目标 ascii=$target，引擎没就绪（没会话），留着待设")
            return false
        }
        val after = if (before == target) {
            before
        } else {
            ops.writeAsciiLocked(target)
            ops.readAsciiLocked()
        }
        if (after != target) {
            log("engineAscii: $why 设 ascii=$target 后回读=$after，不一致，留着待设")
            return false
        }
        synchronized(stateLock) {
            if (pending == target) {
                pending = null
                hasPending = false
            }
        }
        if (before != target) log("engineAscii: $why ascii $before -> $target（回读一致）")
        return true
    }

    private companion object {
        const val MAX_ROUNDS = 3
    }
}
