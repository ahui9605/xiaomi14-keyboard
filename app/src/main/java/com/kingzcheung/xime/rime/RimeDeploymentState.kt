package com.kingzcheung.xime.rime

import android.content.Context
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 方案部署的后台执行与状态。
 *
 * 引导页选完方案后不该让用户盯着页面等：部署挂在应用级作用域上跑，
 * 用户切屏、退出应用页面都不会取消；编译期间拉起键盘时由键盘显示 loading。
 */
object RimeDeploymentState {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private val _deploying = MutableStateFlow(false)
    /** true 表示正在编译词库；键盘据此显示 loading 提示。 */
    val deploying: StateFlow<Boolean> = _deploying.asStateFlow()

    /** 编译期间用户又选了一次方案：等当前这次结束再跑，不能直接丢弃。 */
    private var pending: Pair<List<String>, (Boolean) -> Unit>? = null

    /**
     * 启用 [schemaIds] 并部署。
     *
     * 正在部署时不丢弃新请求，而是记下来等这次跑完再执行——否则用户改选方案
     * （例如从 26 键改成小鹤双拼）会被静默忽略，键盘仍停在旧方案上。
     * [onFinished] 在主线程回调，页面已销毁时不要依赖它做界面操作。
     */
    fun deployAsync(
        context: Context,
        schemaIds: List<String>,
        onFinished: (Boolean) -> Unit = {},
    ) {
        val appContext = context.applicationContext
        synchronized(lock) {
            if (_deploying.value) {
                pending = schemaIds to onFinished
                return
            }
            _deploying.value = true
        }
        scope.launch { run(appContext, schemaIds, onFinished) }
    }

    private suspend fun run(
        appContext: Context,
        schemaIds: List<String>,
        onFinished: (Boolean) -> Unit,
    ) {
        val ok = runCatching {
            SchemaManager.setEnabledSchemas(appContext, schemaIds)
            SettingsPreferences.setCurrentSchema(appContext, schemaIds.last())
            RimeConfigHelper.deployInstalledSchema(appContext)
        }.getOrDefault(false)
        val next = synchronized(lock) {
            val queued = pending
            pending = null
            if (queued == null) _deploying.value = false
            queued
        }
        withContext(Dispatchers.Main) { onFinished(ok) }
        if (next != null) {
            scope.launch { run(appContext, next.first, next.second) }
        }
    }
}
