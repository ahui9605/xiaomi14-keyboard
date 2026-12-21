package com.kingzcheung.xime.settings

import com.kingzcheung.xime.analytics.TypingAnalyticsLimit
import android.content.Context
import android.content.SharedPreferences
import com.kingzcheung.xime.clipboard.ClipboardImageStore
import com.kingzcheung.xime.plugin.core.runtime.PluginManager
import com.kingzcheung.xime.speech.SttEngine

object SettingsPreferences {
    private const val PREFS_NAME = "kime_settings"
    private const val KEY_CURRENT_SCHEMA = "current_schema"
    /** 双写标记：仅新版本双写后置 true，本地值才可信（旧版本只写 rime，本地是过时迁移值） */
    private const val KEY_CURRENT_SCHEMA_DUAL = "current_schema_dual"
    private const val KEY_DEPLOYMENT_DONE = "deployment_done"
    private const val KEY_BUILTIN_SCHEMAS_MERGED = "builtin_schemas_merged"
    private const val KEY_PENDING_DICT_MERGE = "pending_dict_merge"
    private const val KEY_DEPLOYMENT_HASH = "deployment_hash"
private const val KEY_DEPLOYED_VERSION_CODE = "deployed_version_code"
    private const val KEY_RIME_ASSETS_VERSION = "rime_assets_version"
    private const val KEY_SETUP_COMPLETED = "setup_completed"
    private const val KEY_DARK_MODE = "dark_mode"
    const val KEY_MINIMAL_POWER_MODE = "minimal_power_mode"
    private const val KEY_VERBOSE_LOGGING = "verbose_logging"
    private const val KEY_PLUGIN_DEV_MODE = "plugin_dev_mode"
    /** 按键坐标日志开关（相邻键纠错数据采集，默认关闭）。 */
    private const val KEY_KEY_TAP_LOG = "key_tap_log"
    /** 滑动轨迹采集开关（glide 离线评测数据，默认关闭）。 */
    private const val KEY_GLIDE_TRACE = "glide_trace_recording"
    /** 纠错模型影子模式（只记录"会怎么改"，不改行为，默认关闭）。 */

    private const val KEY_CORRECTOR_ENABLED = "corrector_enabled"
    
    /** 公开给声明式设置层：键名与读写共用同一份数据。 */
    const val KEY_SOUND_ENABLED = "sound_enabled"
    const val KEY_SOUND_VOLUME = "sound_volume"
    /** 按键音色：touch（手机触控音，默认）/ mechanical（电脑键盘音）。 */
    const val KEY_SOUND_STYLE = "key_sound_style"
    private const val KEY_VIBRATION_ENABLED = "vibration_enabled"
    private const val KEY_VIBRATION_INTENSITY = "vibration_intensity"
    private const val KEY_KEYBOARD_THEME_LIGHT = "keyboard_theme_light"
    private const val KEY_KEYBOARD_THEME_DARK = "keyboard_theme_dark"
    /** 旧版单主题键，仅用于迁移。 */
    private const val KEY_KEYBOARD_THEME_LEGACY = "keyboard_theme"
    private const val KEY_THEME_MIX_MATCH = "theme_mix_match"
    
    const val KEY_HABIT_STARTER = "habit_starter"
    const val KEY_SMART_PREDICTION_ENABLED = "smart_prediction_enabled"

    /** 符号提示风格已改、等待重建输入视图。 */
    private const val KEY_SYMBOL_HINT_PENDING = "symbol_hint_pending"

    /** 字母键符号提示排布（fcitx5 / gboard）。 */
    const val KEY_SYMBOL_HINT_STYLE = "symbol_hint_style"

    /** 键盘布局设置里选的基础方案 id。 */
    private const val KEY_KEYBOARD_LAYOUT_BASE_SCHEMA = "keyboard_layout_base_schema"

    /** 进入合并键布局前使用的方案 id。 */
    private const val KEY_SCHEMA_BEFORE_GRID = "schema_before_grid"

    /** 内置方案补齐版本（新增内置方案时 +1，见 [SchemaManager]）。 */
    private const val KEY_BUILTIN_SCHEMAS_MERGED_VERSION = "builtin_schemas_merged_version"

    /** 键盘布局预设：26 / 14 / 17 / 18 键（[KeyboardLayoutPreset]）。 */
    const val KEY_KEYBOARD_LAYOUT_PRESET = "keyboard_layout_preset"

    /** 键帽字母排列：qwerty / abcde。 */
    const val KEY_KEYBOARD_LETTER_ORDER = "keyboard_letter_order"
    private const val KEY_PREDICTION_MODEL_REPO = "prediction_model_repo"
    private const val KEY_PREDICTION_SELECTED_MODEL = "prediction_selected_model"
/** 隐私输入：关闭学习（用户词库 + 联想记录）。公开给 IME 的偏好监听用。 */
const val KEY_PRIVACY_INPUT = "privacy_input"
/** 联想模型缺省 id：上游 small（自训模型不再占默认槽位）。 */
private const val DEFAULT_PREDICTION_MODEL_ID = "predictive-text-small"
    internal const val KEY_SPACE_COMMIT_ASSOCIATION = "space_commit_association"
    internal const val KEY_ASSOCIATION_SINGLE_MODE = "association_single_mode"
    
    const val KEY_STT_ENABLED = "stt_enabled"
    const val KEY_STT_ONLINE_PLUGIN_ID = "stt_online_plugin_id"
    const val KEY_STT_ENGINE = "stt_engine"
    const val KEY_STT_USE_LOCAL = "stt_use_local"
    const val KEY_STT_KEEP_ENGINE_ALIVE = "stt_keep_engine_alive"
    const val KEY_STT_DEBUG_RECORD = "stt_debug_record"
    const val KEY_STT_AUTO_PUNCTUATION = "stt_auto_punctuation"
    
    /** 默认浅色主题 ID，可从 xime.yaml 的 style.color_scheme 初始化。 */
    @JvmStatic
    var defaultKeyboardTheme: String = "gboard_black"

    /** 默认深色主题 ID，可从 xime.yaml 的 style.color_scheme 初始化。 */
    @JvmStatic
    var defaultDarkKeyboardTheme: String = "gboard_black"

    /** 默认显示模式，可从 xime.yaml 的 style.dark_mode 初始化。 */
    @JvmStatic
    var defaultDarkMode: Int = 2
    
    const val KEY_LANDSCAPE_SPLIT_KEYBOARD_ENABLED = "landscape_split_keyboard_enabled"
    const val KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED = "hardware_keyboard_detection_enabled"

    private const val KEY_RIME_INSTALLATION_ID = "rime_installation_id"

    private const val KEY_LAST_RIME_SYNC_AT = "last_rime_sync_at"
    private const val KEY_LAST_BACKUP_AT = "last_backup_at"
    private const val KEY_LAST_SYNC_ERROR = "last_sync_error"
    private const val KEY_LAST_SYNC_ERROR_AT = "last_sync_error_at"
    private const val KEY_LAST_BACKUP_ERROR = "last_backup_error"
    private const val KEY_LAST_BACKUP_ERROR_AT = "last_backup_error_at"

    private const val KEY_MODE_CHANGE_TARGET = "mode_change_target"

    fun getModeChangeTargetIsNumber(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_MODE_CHANGE_TARGET, false)
    }

    fun setModeChangeTargetIsNumber(context: Context, isNumber: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_MODE_CHANGE_TARGET, isNumber).apply()
    }

    const val KEY_AUTO_NUMBER_KEYBOARD = "auto_number_keyboard_for_number_fields"

    /** 进入纯数字输入框（号码/验证码等）时自动弹出数字键盘，默认开启。 */
    fun isAutoNumberKeyboardEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_AUTO_NUMBER_KEYBOARD, true)
    }

    fun setAutoNumberKeyboardEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_AUTO_NUMBER_KEYBOARD, enabled).apply()
    }

    // BRO-465：默认关。开着时只要系统报有实体键盘（模拟器自带一个）就只出底下一条、
    // 不弹软键盘；手机上平时没有实体键盘，要用的人自己去设置里打开。
    // 默认值要和 LayoutDisplaySettingsSpecs 里那个开关的 default 一致。
    fun isHardwareKeyboardDetectionEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED, false)

    fun setHardwareKeyboardDetectionEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_HARDWARE_KEYBOARD_DETECTION_ENABLED, enabled).apply()
    }
    
    private const val KEY_LAYOUT_PREFIX = "layout_pref_"
    
    private const val KEY_KEYBOARD_HEIGHT_DP = "keyboard_height_dp"
    private const val KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE = "keyboard_height_dp_landscape"
    const val DEFAULT_KEYBOARD_HEIGHT_PERCENT = 35
    /** Owner 定的默认高度：在原比例上再加高一成（手势导航 35% → 38.5%）。只作用于竖屏默认值。 */
    const val DEFAULT_KEYBOARD_HEIGHT_BOOST_PERCENT = 110
    /** 传统（三键）导航栏下的默认占比：导航栏本身占掉约 48dp，键盘收一档。 */
    const val DEFAULT_KEYBOARD_HEIGHT_PERCENT_NAVBAR = 30
    /** 横屏默认高度 = 竖屏高度（长边）× 此百分比。约等于旧值（横屏短边 × 49%），但基数稳定、与竖屏语义统一 */
    const val DEFAULT_KEYBOARD_HEIGHT_PERCENT_LANDSCAPE = 25

    private const val KEY_TOOLBAR_BUTTONS = "toolbar_buttons"
    private const val KEY_TOOLBAR_DEFAULT_MIGRATED = "toolbar_default_migrated"
    /** owner.4 默认迁移标记：只在升级后第一次读时比一次，之后用户自己选的什么都不动。 */
    private const val KEY_TOOLBAR_OWNER4_MIGRATED = "toolbar_owner4_migrated"
    private val DEFAULT_TOOLBAR_BUTTONS = com.kingzcheung.xime.keyboard.ToolbarButton.DEFAULT_VISIBLE.joinToString(",") { it.id }
    private val PREVIOUS_DEFAULT_TOOLBARS = com.kingzcheung.xime.keyboard.ToolbarButton.PREVIOUS_DEFAULTS
        .map { list -> list.map { it.id } }

    fun getToolbarButtons(context: Context): List<String> {
        val prefs = getPrefs(context)
        var raw = prefs.getString(KEY_TOOLBAR_BUTTONS, null)
        // 早期版本把默认值写成空字符串，导致首次打开菜单没有任何顶部工具。
        // 只迁移一次；用户在新版本中主动清空工具栏后仍可保持空列表。
        if (raw != null && raw.isEmpty() && !prefs.getBoolean(KEY_TOOLBAR_DEFAULT_MIGRATED, false)) {
            raw = DEFAULT_TOOLBAR_BUTTONS
            prefs.edit()
                .putString(KEY_TOOLBAR_BUTTONS, DEFAULT_TOOLBAR_BUTTONS)
                .putBoolean(KEY_TOOLBAR_DEFAULT_MIGRATED, true)
                .apply()
        }
        // owner.4：存下的列表还是以前某一版的默认（没改过），换成新默认；改过的不动。
        // 原来「一次性给老用户补设置」的迁移去掉：新默认里没有设置，补上去就不是 Owner 定的样子了。
        if (!prefs.getBoolean(KEY_TOOLBAR_OWNER4_MIGRATED, false)) {
            val editor = prefs.edit().putBoolean(KEY_TOOLBAR_OWNER4_MIGRATED, true)
            if (raw != null && raw.split(",").filter { it.isNotEmpty() } in PREVIOUS_DEFAULT_TOOLBARS) {
                raw = DEFAULT_TOOLBAR_BUTTONS
                editor.putString(KEY_TOOLBAR_BUTTONS, DEFAULT_TOOLBAR_BUTTONS)
            }
            editor.apply()
        }
        val value = raw ?: DEFAULT_TOOLBAR_BUTTONS
        return value.split(",").filter { it.isNotEmpty() }
    }

    fun setToolbarButtons(context: Context, buttons: List<String>) {
        // 用户自己存的列表：同时打上迁移标记，哪怕正好等于旧默认也不再被换掉
        getPrefs(context).edit()
            .putString(KEY_TOOLBAR_BUTTONS, buttons.joinToString(","))
            .putBoolean(KEY_TOOLBAR_OWNER4_MIGRATED, true)
            .apply()
    }


    private const val KEY_SCHEMA_IMPORT_WARNING_DISMISSED = "schema_import_warning_dismissed"

    private const val KEY_INSTALLED_MARKET_IDS = "installed_market_ids"
    private const val KEY_COMPACT_MODE = "compact_mode"
    /** 公开给键盘视图监听：候选栏与展开页共用同一开关。 */
    const val KEY_SHOW_CANDIDATE_COMMENTS = "show_candidate_comments"
    private const val KEY_INPUT_TEXT_LOCATION = "input_text_location"
    const val KEY_PAGE_SIZE = "page_size"
    private const val KEY_CANDIDATE_TEXT_SIZE = "candidate_text_size"
    const val INPUT_TEXT_INPUT_BOX = "input_box"
    const val INPUT_TEXT_CANDIDATE_BAR = "candidate_bar"
    // 手机候选栏每页候选词数。schema 自带值是 PC 版默认（5），太短；
    // 参考 fcitx5-android：虚拟键盘一次性取回全部候选横向滚动（bulk），这里用较大的
    // 页容量 + 横向滚动达到同样体验，默认 50（旧版 20）。
    const val DEFAULT_PAGE_SIZE = 50
    const val MAX_PAGE_SIZE = 100

    fun isCompactModeEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_COMPACT_MODE, true)
    }

    fun setCompactModeEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_COMPACT_MODE, enabled).apply()
    }

    /** 候选词旁的编码注释：Gboard 风格默认关闭，需要看编码时可在「布局与显示」开启。 */
    fun showCandidateComments(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SHOW_CANDIDATE_COMMENTS, false)
    }

    fun setShowCandidateComments(context: Context, show: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SHOW_CANDIDATE_COMMENTS, show).apply()
    }

    // ── 展开页布局 ──
    /** 展开候选页的排布方式：流式（按词长自适应换行）/ 网格（固定列数更整齐）。 */
    const val EXPANDED_STYLE_FLOW = "flow"
    const val EXPANDED_STYLE_GRID = "grid"
    const val DEFAULT_EXPANDED_CANDIDATE_STYLE = EXPANDED_STYLE_FLOW

    /** 展开页布局方式；非法值回落流式（旧行为）。 */
    fun expandedCandidateStyle(context: Context): String {
        val raw = getPrefs(context).getString(KEY_EXPANDED_CANDIDATE_STYLE, DEFAULT_EXPANDED_CANDIDATE_STYLE)
        return if (raw == EXPANDED_STYLE_GRID) EXPANDED_STYLE_GRID else EXPANDED_STYLE_FLOW
    }

    fun setExpandedCandidateStyle(context: Context, style: String) {
        getPrefs(context).edit().putString(KEY_EXPANDED_CANDIDATE_STYLE, style).apply()
    }

    /**
     * 候选展开页是否逐条显示编码注释。
     *
     * 默认关闭：展开后每个候选都挂拼音/字根会让长列表显得杂乱；
     * 仅在 [showCandidateComments] 总开关开启时生效（总开关关闭 → 全局不显示）。
     */
    const val KEY_SHOW_EXPANDED_CANDIDATE_COMMENTS = "show_expanded_candidate_comments"
    const val KEY_EXPANDED_CANDIDATE_STYLE = "expanded_candidate_style"

    fun showExpandedCandidateComments(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_SHOW_EXPANDED_CANDIDATE_COMMENTS, false)

    fun setShowExpandedCandidateComments(context: Context, show: Boolean) {
        getPrefs(context).edit()
            .putBoolean(KEY_SHOW_EXPANDED_CANDIDATE_COMMENTS, show)
            .apply()
    }

    /**
     * 拼音编码显示位置。默认「输入框内」（照 Gboard：带下划线的 composing 文本，BRO-518）；
     * 密码框、不支持 composing 的输入框由服务层自动退回候选栏气泡，见 preeditInInputBox()。
     */
    fun getInputTextLocation(context: Context): String {
        return getPrefs(context).getString(KEY_INPUT_TEXT_LOCATION, INPUT_TEXT_INPUT_BOX) ?: INPUT_TEXT_INPUT_BOX
    }

    fun setInputTextLocation(context: Context, location: String) {
        getPrefs(context).edit().putString(KEY_INPUT_TEXT_LOCATION, location).apply()
    }

    private var symbolHintListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private fun getPrefs(context: Context): SharedPreferences {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (symbolHintListener == null) {
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == KEY_SYMBOL_HINT_STYLE) {
                    symbolHintStyleVersion.value++
                    // 让键盘立即重组（角标在渲染时按当前偏好现算）
                    KeysConfigHelper.bumpForSymbolHintStyle()
                    // 标记"下次显示键盘时要重建输入视图"：IME 侧不重启进程也能换风格
                    prefs.edit().putBoolean(KEY_SYMBOL_HINT_PENDING, true).apply()
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            symbolHintListener = listener
        }
        return prefs
    }
    
    fun getPrefsPublic(context: Context): SharedPreferences {
        return getPrefs(context)
    }
    
    fun getCurrentSchema(context: Context): String {
        val prefs = getPrefs(context)
        // 双写标记已置：本地值是新版本写入的最新方案，进程重建后 rime 未初始化也能恢复
        if (prefs.getBoolean(KEY_CURRENT_SCHEMA_DUAL, false)) {
            val local = prefs.getString(KEY_CURRENT_SCHEMA, null)
            if (!local.isNullOrBlank()) return local
        }
        // 未双写（旧版本升级/首次）：rime user.yaml 为权威，本地仅作迁移兜底
        val fromRime = try {
            if (com.kingzcheung.xime.rime.RimeEngine.isInitialized()) {
                com.kingzcheung.xime.rime.RimeEngine.getInstance()
                    .getUserConfigString("var/previously_selected_schema")
            } else null
        } catch (_: Throwable) {
            null
        }
        if (!fromRime.isNullOrBlank()) {
            // 回写 SharedPreferences 并置双写标记，之后本地优先
            prefs.edit()
                .putString(KEY_CURRENT_SCHEMA, fromRime)
                .putBoolean(KEY_CURRENT_SCHEMA_DUAL, true)
                .apply()
            return fromRime
        }
        val legacy = prefs.getString(KEY_CURRENT_SCHEMA, null)
        if (!legacy.isNullOrBlank()) return legacy
        return "rime_ice"
    }

    fun setCurrentSchema(context: Context, schemaId: String) {
        // 双写：SharedPreferences 保证进程重建后不依赖 rime 即可恢复，
        // librime user.yaml 保持引擎侧状态一致（switchSchema 后由 librime 持久化）
        getPrefs(context).edit()
            .putString(KEY_CURRENT_SCHEMA, schemaId)
            .putBoolean(KEY_CURRENT_SCHEMA_DUAL, true)
            .apply()
        try {
            if (com.kingzcheung.xime.rime.RimeEngine.isInitialized()) {
                com.kingzcheung.xime.rime.RimeEngine.getInstance()
                    .setUserConfigString("var/previously_selected_schema", schemaId)
            }
        } catch (_: Throwable) {
        }
    }
    
    fun isDeploymentDone(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_DEPLOYMENT_DONE, false)
    }

    fun setDeploymentDone(context: Context, done: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_DEPLOYMENT_DONE, done).apply()
    }

    /**
     * 内置方案补齐已执行标记：新版本首次运行时把缺失的内置方案（如 t9_pinyin，
     * 老版本升级用户列表里没有）补进 schema_list 一次；之后用户在方案管理里
     * 移除内置方案是有效选择，getEnabledSchemas 不得再强行补回。
     */
    fun isBuiltinSchemasMerged(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_BUILTIN_SCHEMAS_MERGED, false)
    }

    fun setBuiltinSchemasMerged(context: Context, merged: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_BUILTIN_SCHEMAS_MERGED, merged).apply()
    }

    /**
     * 待合并的自造词快照标记：恢复备份时若引擎未就绪（冷启动直接进设置页），
     * 快照已落盘但无法调 `syncUserData()` 合并——由 IME 服务在引擎就绪后补做。
     */
    fun isPendingDictMerge(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_PENDING_DICT_MERGE, false)
    }

    fun setPendingDictMerge(context: Context, pending: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PENDING_DICT_MERGE, pending).apply()
    }

    /**
     * 上次成功完成部署的 versionCode（0 = 从未记录）。
     *
     * 升级 APK 后 assets 可能覆盖方案文件，而部署 hash 只看文件内容、看不出
     * 「换了版本」；用它标记一次「升级后必须重新校验产物」，避免用户装完新版
     * 还要自己去设置页手动部署。
     */
    fun getDeployedVersionCode(context: Context): Int {
        return getPrefs(context).getInt(KEY_DEPLOYED_VERSION_CODE, 0)
    }

    fun setDeployedVersionCode(context: Context, versionCode: Int) {
        getPrefs(context).edit().putInt(KEY_DEPLOYED_VERSION_CODE, versionCode).apply()
    }

    fun getDeploymentHash(context: Context): String {
        return getPrefs(context).getString(KEY_DEPLOYMENT_HASH, "") ?: ""
    }

    fun setDeploymentHash(context: Context, hash: String) {
        getPrefs(context).edit().putString(KEY_DEPLOYMENT_HASH, hash).apply()
    }

    /** 上次完成 rime assets 同步的 versionCode（0 表示从未同步）。 */
    fun getRimeAssetsVersion(context: Context): Int {
        return getPrefs(context).getInt(KEY_RIME_ASSETS_VERSION, 0)
    }

    fun setRimeAssetsVersion(context: Context, version: Int) {
        getPrefs(context).edit().putInt(KEY_RIME_ASSETS_VERSION, version).apply()
    }

    // 设置入口已移除，旧备份中的开关也不再生效。
    fun isMinimalPowerMode(context: Context): Boolean = false

    fun setMinimalPowerMode(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_MINIMAL_POWER_MODE, enabled).apply()
        com.kingzcheung.xime.ui.theme.MinimalPowerMode.enabled = enabled
    }

    /** 调试日志默认只在 Debug 构建开启。 */
    fun isVerboseLoggingEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_VERBOSE_LOGGING, com.kingzcheung.xime.BuildConfig.DEBUG)
    }

    fun setVerboseLoggingEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_VERBOSE_LOGGING, enabled).apply()
    }

    /**
     * 插件开发模式：开启后允许 adb 通道热安装插件（xipm dev，仅约束 release 包；
     * debug 包 debuggable 本就全量开放，门禁直接放行）。入口隐藏（设置 → 关于 →
     * 连点设备信息 7 次解锁），默认关闭；关闭时热安装 Activity 秒退，adb 无法注入
     * 插件代码。状态持久化（区别于解锁 flag），否则每次冷启动都要重敲一遍才能用
     * xipm dev。
     */
    fun isPluginDevModeEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_PLUGIN_DEV_MODE, false)
    }

    fun setPluginDevModeEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PLUGIN_DEV_MODE, enabled).apply()
    }

    /** 按键坐标日志（相邻键纠错采集），默认关闭。 */
    fun isKeyTapLogEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_KEY_TAP_LOG, false)
    }

    fun setKeyTapLogEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_KEY_TAP_LOG, enabled).apply()
    }

    /** 键盘底部样式：底部圆角 + 透明导航栏（false = 直角 + 导航栏跟键盘同色）。 */
    const val KEY_ROUNDED_KEYBOARD_BOTTOM = "rounded_keyboard_bottom"

    fun roundedKeyboardBottom(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_ROUNDED_KEYBOARD_BOTTOM, false)

    fun setRoundedKeyboardBottom(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_ROUNDED_KEYBOARD_BOTTOM, enabled).apply()
    }

    /** 键盘顶部样式 id（rounded/square/soft，见 KeyboardTopStyle）。 */
    const val KEY_KEYBOARD_TOP_STYLE = "keyboard_top_style"

    fun getKeyboardTopStyle(context: Context): com.kingzcheung.xime.ui.theme.KeyboardTopStyle =
        com.kingzcheung.xime.ui.theme.KeyboardTopStyle.of(
            getPrefs(context).getString(KEY_KEYBOARD_TOP_STYLE, null)
        )

    fun setKeyboardTopStyle(context: Context, style: com.kingzcheung.xime.ui.theme.KeyboardTopStyle) {
        getPrefs(context).edit().putString(KEY_KEYBOARD_TOP_STYLE, style.id).apply()
        com.kingzcheung.xime.ui.theme.KeyboardTopStyles.current = style
    }

    /** 视觉样式 id（见 [com.kingzcheung.xime.ui.theme.VisualStyle]）。 */
    const val KEY_VISUAL_STYLE = "visual_style"

    /** 玻璃效果开关：键面半透明 + 玻璃高光/亮边。 */
    const val KEY_GLASS_EFFECT = "glass_effect"

    fun isGlassEffectEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_GLASS_EFFECT, false)

    fun setGlassEffectEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_GLASS_EFFECT, enabled).apply()
        com.kingzcheung.xime.ui.theme.GlassEffect.enabled = enabled
        // 与材质参数同一开关：键面绘制读 FrostedGlassPreferences
        FrostedGlassPreferences.writeEnabled(context, enabled)
    }

    /** IME 背景模糊实现方式，默认沿用键盘区域子窗口。 */
    const val KEY_GLASS_BLUR_MODE = "glass_blur_mode"
    const val GLASS_BLUR_MODE_KEYBOARD = "keyboard"
    const val GLASS_BLUR_MODE_IME_WINDOW = "ime_window"

    fun getGlassBlurMode(context: Context): String =
        getPrefs(context).getString(KEY_GLASS_BLUR_MODE, GLASS_BLUR_MODE_KEYBOARD)
            ?.takeIf { it == GLASS_BLUR_MODE_IME_WINDOW } ?: GLASS_BLUR_MODE_KEYBOARD

    fun setGlassBlurMode(context: Context, mode: String) {
        val value = if (mode == GLASS_BLUR_MODE_IME_WINDOW) GLASS_BLUR_MODE_IME_WINDOW
        else GLASS_BLUR_MODE_KEYBOARD
        getPrefs(context).edit().putString(KEY_GLASS_BLUR_MODE, value).apply()
    }

    /** 按键形状 id（见 [com.kingzcheung.xime.ui.theme.KeyShape]）。 */
    const val KEY_KEY_SHAPE = "key_shape"

    /** 滑动轨迹采集（glide 离线评测数据），默认关闭。 */
    fun isGlideTraceEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_GLIDE_TRACE, false)
    }

    fun setGlideTraceEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_GLIDE_TRACE, enabled).apply()
    }

    /** 智能纠错（相邻键纠错候选，默认开启；已保存的关闭选择继续生效）。 */
    fun isCorrectorEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CORRECTOR_ENABLED, true)
    }

    fun setCorrectorEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CORRECTOR_ENABLED, enabled).apply()
    }

    fun isSetupCompleted(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SETUP_COMPLETED, false)
    }

    fun setSetupCompleted(context: Context, completed: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SETUP_COMPLETED, completed).apply()
    }

    fun getDarkMode(context: Context): Int {
        // 0 = 浅色, 1 = 深色, 2 = 跟随系统（默认）
        return getPrefs(context).getInt(KEY_DARK_MODE, defaultDarkMode)
    }
    
    fun setDarkMode(context: Context, mode: Int) {
        getPrefs(context).edit().putInt(KEY_DARK_MODE, mode).apply()
    }
    
    fun isSoundEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SOUND_ENABLED, true)
    }
    
    fun setSoundEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SOUND_ENABLED, enabled).apply()
    }
    
    fun getSoundVolume(context: Context): Int {
        return getPrefs(context).getInt(KEY_SOUND_VOLUME, 20)
    }
    
    fun getSoundStyle(context: Context): String =
        getPrefs(context).getString(KEY_SOUND_STYLE, "touch") ?: "touch"

    fun setSoundStyle(context: Context, style: String) {
        getPrefs(context).edit().putString(KEY_SOUND_STYLE, style).apply()
    }

    fun setSoundVolume(context: Context, volume: Int) {
        getPrefs(context).edit().putInt(KEY_SOUND_VOLUME, volume).apply()
    }
    
    fun isVibrationEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_VIBRATION_ENABLED, true)
    }
    
    fun setVibrationEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_VIBRATION_ENABLED, enabled).apply()
    }
    
    fun getVibrationIntensity(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_INTENSITY, 30)
    }
    
    fun setVibrationIntensity(context: Context, intensity: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_INTENSITY, intensity).apply()
    }


    /** 公开给声明式设置层：键名与读写共用同一份数据。 */
    const val KEY_HAPTIC_MODE = "haptic_mode"
    const val KEY_HAPTIC_ON_KEYUP = "haptic_on_keyup"
    const val KEY_VIBRATION_PRESS_DURATION = "vibration_press_duration"
    const val KEY_VIBRATION_LONG_PRESS_DURATION = "vibration_long_press_duration"
    const val KEY_VIBRATION_PRESS_AMPLITUDE = "vibration_press_amplitude"
    const val KEY_VIBRATION_LONG_PRESS_AMPLITUDE = "vibration_long_press_amplitude"

    /** 长按气泡触发时间（毫秒），默认 250ms。 */
    const val KEY_LONG_PRESS_BUBBLE_DELAY_MS = "long_press_bubble_delay_ms"
    val LONG_PRESS_BUBBLE_DELAY_RANGE = 100..600

    /** 隐藏主键盘字符键的键面文字（功能键图标不受影响）。 */
    const val KEY_HIDE_KEY_LABELS = "hide_key_labels"

    /** 在字母键右上角显示长按/上滑符号提示（默认显示）。 */
    const val KEY_SHOW_LETTER_HINT_SYMBOLS = "show_letter_hint_symbols"

    /** 双拼方案下用韵母替换字母键右上角符号（默认关闭）。 */
    const val KEY_SHOW_DOUBLE_PINYIN_FINALS = "show_double_pinyin_finals"

    /** 双拼显示原始输出：编码气泡直接显示键入串（如 vjkd）而非转换串（默认关闭）。 */
    const val KEY_DOUBLE_PINYIN_RAW_OUTPUT = "double_pinyin_raw_output"

    /** 候选之间的竖分割线（Gboard 风格，默认开启）。 */
    const val KEY_CANDIDATE_DIVIDER = "candidate_divider"

    /** 26 键中文全拼/双拼滑动输入（默认关闭）。 */
    const val KEY_GLIDE_TYPING = "glide_typing"
    /** 是否绘制滑动轨迹（滑动输入开启时有效，默认开启）。 */
    const val KEY_GLIDE_SHOW_TRAIL = "glide_show_trail"
    /** FUTO 神经滑动解码（实验，默认开启；失败自动回退几何解码）。 */
    const val KEY_GLIDE_NEURAL = "glide_neural"
    /** 滑动解码 loading 条（默认开启）：抬手到结果确定前在候选栏顶缘滚动。 */
    const val KEY_GLIDE_LOADING_BAR = "glide_loading_bar"
    /** 滑动默认项迁移版本：只用于「升级时关一次滑动输入」，之后完全尊重用户选择。 */
    const val KEY_GLIDE_DEFAULTS_VERSION = "glide_defaults_version"
    private const val GLIDE_DEFAULTS_VERSION = 2

    /** 神经解码只用于超过该字数的滑动（短词几何解码已足够，跑模型反而慢）。 */
    const val GLIDE_NEURAL_MIN_SYLLABLES = 4

    /** 键盘底部工具条（默认关闭）：手势条上方的空白区左右各放一个功能按钮。 */
    const val KEY_BOTTOM_BAR_ENABLED = "bottom_bar_enabled"
    /** 底部工具条左侧按钮功能。 */
    const val KEY_BOTTOM_BAR_LEFT = "bottom_bar_left"
    /** 底部工具条右侧按钮功能。 */
    const val KEY_BOTTOM_BAR_RIGHT = "bottom_bar_right"

    /** 五笔连打：打出的字先攒在候选栏，不逐字上屏（默认关闭）。 */
    const val KEY_WUBI_CHAINED_INPUT = "wubi_chained_input"

    /** 五笔 z 键拼音反查：输入 z 后进入全拼反查模式（默认关闭）。 */
    const val KEY_WUBI_Z_REVERSE_LOOKUP = "wubi_z_reverse_lookup"

    /** 反查模式展示五笔编码注释（默认开启）。 */
    const val KEY_WUBI_REVERSE_LOOKUP_SHOW_CODE = "wubi_reverse_lookup_show_code"

    /** 字母键显示大小写：小写 / 大写；小写时可跟随 Shift。 */
    const val KEY_LETTER_DISPLAY_CASE = "letter_display_case"
    const val KEY_LETTER_CASE_FOLLOW_SHIFT = "letter_case_follow_shift"
    const val LETTER_CASE_LOWER = "lower"
    const val LETTER_CASE_UPPER = "upper"

    /** 键盘按键字符大小（百分比，80–130，默认 100）。 */
    const val KEY_KEYBOARD_TEXT_SCALE = "keyboard_text_scale"
    const val KEYBOARD_TEXT_SCALE_MIN = 80
    const val KEYBOARD_TEXT_SCALE_MAX = 130
    const val DEFAULT_KEYBOARD_TEXT_SCALE = 110

    fun coerceKeyboardTextScale(percent: Int): Int =
        percent.coerceIn(KEYBOARD_TEXT_SCALE_MIN, KEYBOARD_TEXT_SCALE_MAX)

    fun getKeyboardTextScale(context: Context): Int =
        coerceKeyboardTextScale(
            getPrefs(context).getInt(KEY_KEYBOARD_TEXT_SCALE, DEFAULT_KEYBOARD_TEXT_SCALE)
        )

    fun setKeyboardTextScale(context: Context, percent: Int) {
        getPrefs(context).edit()
            .putInt(KEY_KEYBOARD_TEXT_SCALE, coerceKeyboardTextScale(percent))
            .apply()
    }

    fun getHapticMode(context: Context): String {
        return getPrefs(context).getString(KEY_HAPTIC_MODE, "following_system") ?: "following_system"
    }

    fun setHapticMode(context: Context, mode: String) {
        getPrefs(context).edit().putString(KEY_HAPTIC_MODE, mode).apply()
    }

    fun isHapticOnKeyUp(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_HAPTIC_ON_KEYUP, false)
    }

    fun setHapticOnKeyUp(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_HAPTIC_ON_KEYUP, enabled).apply()
    }

    fun getVibrationPressDuration(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_PRESS_DURATION, 0)
    }

    fun setVibrationPressDuration(context: Context, duration: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_PRESS_DURATION, duration).apply()
    }

    fun getVibrationLongPressDuration(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_LONG_PRESS_DURATION, 0)
    }

    fun setVibrationLongPressDuration(context: Context, duration: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_LONG_PRESS_DURATION, duration).apply()
    }

    fun getVibrationPressAmplitude(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_PRESS_AMPLITUDE, 0)
    }

    fun setVibrationPressAmplitude(context: Context, amplitude: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_PRESS_AMPLITUDE, amplitude).apply()
    }

    fun getVibrationLongPressAmplitude(context: Context): Int {
        return getPrefs(context).getInt(KEY_VIBRATION_LONG_PRESS_AMPLITUDE, 0)
    }

    fun setVibrationLongPressAmplitude(context: Context, amplitude: Int) {
        getPrefs(context).edit().putInt(KEY_VIBRATION_LONG_PRESS_AMPLITUDE, amplitude).apply()
    }

    fun getLongPressBubbleDelayMs(context: Context): Int =
        getPrefs(context).getInt(KEY_LONG_PRESS_BUBBLE_DELAY_MS, 250)
            .coerceIn(LONG_PRESS_BUBBLE_DELAY_RANGE)

    fun setLongPressBubbleDelayMs(context: Context, delayMs: Int) {
        getPrefs(context).edit()
            .putInt(KEY_LONG_PRESS_BUBBLE_DELAY_MS, delayMs.coerceIn(LONG_PRESS_BUBBLE_DELAY_RANGE))
            .apply()
    }

    fun isKeyLabelsHidden(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_HIDE_KEY_LABELS, false)

    fun setKeyLabelsHidden(context: Context, hidden: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_HIDE_KEY_LABELS, hidden).apply()
    }

    fun showLetterHintSymbols(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_SHOW_LETTER_HINT_SYMBOLS, false)

    fun setShowLetterHintSymbols(context: Context, show: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SHOW_LETTER_HINT_SYMBOLS, show).apply()
    }

    fun showDoublePinyinFinals(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_SHOW_DOUBLE_PINYIN_FINALS, false)

    /** 双拼显示原始输出：编码气泡显示键入串而非 Rime 转换串（默认关闭）。 */
    fun showDoublePinyinRawOutput(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_DOUBLE_PINYIN_RAW_OUTPUT, false)

    /**
     * 候选之间是否画竖分割线。
     *
     * 默认开启（本分支的 Gboard 风格）；关闭后候选区回到上游的紧凑排版，
     * 不再占用那 1dp 宽度，一屏能多显示一两个候选。
     */
    fun showCandidateDivider(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_CANDIDATE_DIVIDER, true)

    fun setShowCandidateDivider(context: Context, show: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CANDIDATE_DIVIDER, show).apply()
    }

    /** 滑动输入：**默认关闭**。开启后 26 键中文区域的拖动才由 glide 接管（否则仍是移动光标）。 */
    fun isGlideTypingEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_GLIDE_TYPING, false)

    /**
     * 开启滑动输入时一并打开神经解码（默认配套）；
     * 两者不强制绑定——神经解码可以单独关闭，关闭它不影响滑动输入本身。
     */
    fun setGlideTypingEnabled(context: Context, enabled: Boolean) {
        val editor = getPrefs(context).edit().putBoolean(KEY_GLIDE_TYPING, enabled)
        if (enabled) editor.putBoolean(KEY_GLIDE_NEURAL, true)
        editor.apply()
    }

    fun isGlideTrailVisible(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_GLIDE_SHOW_TRAIL, true)

    fun setGlideTrailVisible(context: Context, visible: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_GLIDE_SHOW_TRAIL, visible).apply()
    }

    /**
     * 滑动输入默认项迁移：安装/升级后执行一次，把滑动输入**关掉**。
     *
     * 历史版本曾用这里强制开启滑动输入（版本 1）；现在默认关闭，版本 2 会统一关一次，
     * 把当年"被默认打开"的用户也带回关闭态。用版本号保证只跑一次，之后完全尊重用户的开关选择
     * （用户在「键盘偏好 → 滑动输入」里打开后不会再被覆盖）。
     */
    fun applyGlideDefaultsIfNeeded(context: Context) {
        val prefs = getPrefs(context)
        if (prefs.getInt(KEY_GLIDE_DEFAULTS_VERSION, 0) >= GLIDE_DEFAULTS_VERSION) return
        prefs.edit()
            .putBoolean(KEY_GLIDE_TYPING, false)
            .putInt(KEY_GLIDE_DEFAULTS_VERSION, GLIDE_DEFAULTS_VERSION)
            .apply()
    }

    fun isGlideNeuralEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_GLIDE_NEURAL, true)

    fun setGlideNeuralEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_GLIDE_NEURAL, enabled).apply()
    }

    fun isGlideLoadingBarEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_GLIDE_LOADING_BAR, true)

    fun setGlideLoadingBarEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_GLIDE_LOADING_BAR, enabled).apply()
    }

    fun isBottomBarEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_BOTTOM_BAR_ENABLED, false)

    fun setBottomBarEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_BOTTOM_BAR_ENABLED, enabled).apply()
    }

    /** 底部工具条左/右按钮功能（存枚举名；未知值回退默认）。 */
    fun bottomBarLeft(context: Context): String =
        getPrefs(context).getString(KEY_BOTTOM_BAR_LEFT, null) ?: BOTTOM_BAR_DEFAULT_LEFT

    fun setBottomBarLeft(context: Context, action: String) {
        getPrefs(context).edit().putString(KEY_BOTTOM_BAR_LEFT, action).apply()
    }

    fun bottomBarRight(context: Context): String =
        getPrefs(context).getString(KEY_BOTTOM_BAR_RIGHT, null) ?: BOTTOM_BAR_DEFAULT_RIGHT

    fun setBottomBarRight(context: Context, action: String) {
        getPrefs(context).edit().putString(KEY_BOTTOM_BAR_RIGHT, action).apply()
    }

    /** 顶部工具栏里「输入方案」按钮的位置（-1 = 末尾；用于单独拖动设置该按钮）。 */
    const val KEY_MENU_SCHEMA_SLOT = "menu_schema_slot"

    fun getMenuSchemaSlot(context: Context): Int =
        getPrefs(context).getInt(KEY_MENU_SCHEMA_SLOT, -1)

    fun setMenuSchemaSlot(context: Context, slot: Int) {
        getPrefs(context).edit().putInt(KEY_MENU_SCHEMA_SLOT, slot).apply()
    }

    /** 顶部工具栏是否显示「输入方案」按钮（拖出去删除后为 false，可再从功能池拖回）。 */
    const val KEY_MENU_SCHEMA_VISIBLE = "menu_schema_visible"

    fun isMenuSchemaVisible(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_MENU_SCHEMA_VISIBLE, true)

    fun setMenuSchemaVisible(context: Context, visible: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_MENU_SCHEMA_VISIBLE, visible).apply()
    }

    /** 默认左「切换输入法」、右「剪贴板」。 */
    const val BOTTOM_BAR_DEFAULT_LEFT = "SWITCH_IME"
    const val BOTTOM_BAR_DEFAULT_RIGHT = "CLIPBOARD"

    /**
     * 五笔连打：满码不直接上屏，先在候选栏累积成一句，空格/回车时一次性提交。
     * 默认关闭——它与"打完一个字立刻想要那个字"的传统五笔手感不同。
     */
    fun isWubiChainedInput(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_WUBI_CHAINED_INPUT, false)

    fun setWubiChainedInput(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_WUBI_CHAINED_INPUT, enabled).apply()
    }

    fun isWubiZReverseLookupEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_WUBI_Z_REVERSE_LOOKUP, false)

    fun setWubiZReverseLookupEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_WUBI_Z_REVERSE_LOOKUP, enabled).apply()
    }

    /** 反查结果是否在候选注释里附上对应的五笔编码（默认开启）。 */
    fun isWubiReverseLookupShowCode(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_WUBI_REVERSE_LOOKUP_SHOW_CODE, true)

    fun setWubiReverseLookupShowCode(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_WUBI_REVERSE_LOOKUP_SHOW_CODE, enabled).apply()
    }

    fun setShowDoublePinyinFinals(context: Context, show: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SHOW_DOUBLE_PINYIN_FINALS, show).apply()
    }

    fun setDoublePinyinRawOutput(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_DOUBLE_PINYIN_RAW_OUTPUT, enabled).apply()
    }

    fun getLetterDisplayCase(context: Context): String =
        getPrefs(context).getString(KEY_LETTER_DISPLAY_CASE, LETTER_CASE_LOWER)
            ?.takeIf { it == LETTER_CASE_LOWER || it == LETTER_CASE_UPPER }
            ?: LETTER_CASE_LOWER

    fun setLetterDisplayCase(context: Context, case: String) {
        getPrefs(context).edit()
            .putString(KEY_LETTER_DISPLAY_CASE, if (case == LETTER_CASE_UPPER) LETTER_CASE_UPPER else LETTER_CASE_LOWER)
            .apply()
    }

    /** 小写模式下是否跟随 Shift 实时切换键面大小写；默认跟随。 */
    fun followShiftForLetterCase(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_LETTER_CASE_FOLLOW_SHIFT, true)

    fun setFollowShiftForLetterCase(context: Context, follow: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_LETTER_CASE_FOLLOW_SHIFT, follow).apply()
    }

    /**
     * 指定深/浅模式当前使用的主题 ID。
     *
     * 新配置按模式分别存储；首次读取时回退到旧版单主题键，再回退到 xime.yaml 默认值。
     */
    fun getKeyboardThemeForMode(context: Context, isDark: Boolean): String {
        val prefs = getPrefs(context)
        val key = if (isDark) KEY_KEYBOARD_THEME_DARK else KEY_KEYBOARD_THEME_LIGHT
        prefs.getString(key, null)?.let { return it }
        val fallback = if (isDark) defaultDarkKeyboardTheme else defaultKeyboardTheme
        val migrated = prefs.getString(KEY_KEYBOARD_THEME_LEGACY, null) ?: fallback
        prefs.edit().putString(key, migrated).apply()
        return migrated
    }

    fun setKeyboardThemeForMode(context: Context, isDark: Boolean, themeId: String) {
        val key = if (isDark) KEY_KEYBOARD_THEME_DARK else KEY_KEYBOARD_THEME_LIGHT
        getPrefs(context).edit().putString(key, themeId).apply()
    }

    /** 兼容旧调用：读取浅色主题。 */
    fun getKeyboardTheme(context: Context): String =
        getKeyboardThemeForMode(context, isDark = false)

    /** 兼容旧调用：同时写入深/浅两套主题（自定义调色方案含两套色板时使用）。 */
    fun setKeyboardTheme(context: Context, themeId: String) {
        getPrefs(context).edit()
            .putString(KEY_KEYBOARD_THEME_LIGHT, themeId)
            .putString(KEY_KEYBOARD_THEME_DARK, themeId)
            .apply()
    }

    /**
     * 深浅色主题自搭配：开启后浅色/深色模式可分别选不同主题（含不同文件来源）；
     * 关闭（默认）时应用主题会整套切换其浅色与深色模式。
     */
    fun getThemeMixMatch(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_THEME_MIX_MATCH, false)

    fun setThemeMixMatch(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_THEME_MIX_MATCH, enabled).apply()
    }

    
    fun isPluginEnabled(context: Context, pluginId: String): Boolean {
        val prefs = getPrefs(context)
        val key = "plugin_enabled_$pluginId"
        
        if (prefs.contains(key)) {
            return prefs.getBoolean(key, false)
        }
        
        val pluginInfo = PluginManager.getAllInstallPlugins().find { it.id == pluginId }
        return pluginInfo?.enabled ?: true
    }
    
    fun setPluginEnabled(context: Context, pluginId: String, enabled: Boolean) {
        getPrefs(context).edit().putBoolean("plugin_enabled_$pluginId", enabled).apply()
    }
    
    // ── 隐私输入（关闭词库与联想的学习） ──

    /**
     * 隐私输入开关：开启后 libly 不再把提交写进用户词库，联想也不再记录输入。
     *
     * 默认关闭（= 正常学习）。只停"学习"，不影响已有词库/模型的读取与使用。
     */
    fun isPrivacyInputEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_PRIVACY_INPUT, false)

    fun setPrivacyInputEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_PRIVACY_INPUT, enabled).apply()
    }

    fun isHabitStarterEnabled(context: Context): Boolean = getPrefs(context).getBoolean(KEY_HABIT_STARTER, true)

    fun setHabitStarterEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_HABIT_STARTER, enabled).apply()
    }

    fun isSmartPredictionEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SMART_PREDICTION_ENABLED, true)
    }
    
    fun setSmartPredictionEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SMART_PREDICTION_ENABLED, enabled).apply()
    }
    
    // ── 键盘布局预设（设置 → 布局与显示 → 键盘布局设置） ──

    fun getKeyboardLayoutPreset(context: Context): String =
        KeyboardLayoutPreset.normalizeLayout(
            getPrefs(context).getString(KEY_KEYBOARD_LAYOUT_PRESET, KeyboardLayoutPreset.LAYOUT_26)
        )

    fun setKeyboardLayoutPreset(context: Context, layout: String) {
        getPrefs(context).edit()
            .putString(KEY_KEYBOARD_LAYOUT_PRESET, KeyboardLayoutPreset.normalizeLayout(layout))
            .apply()
    }

    fun getKeyboardLetterOrder(context: Context): String =
        KeyboardLayoutPreset.normalizeOrder(
            getPrefs(context).getString(KEY_KEYBOARD_LETTER_ORDER, KeyboardLayoutPreset.ORDER_QWERTY)
        )

    fun setKeyboardLetterOrder(context: Context, order: String) {
        getPrefs(context).edit()
            .putString(KEY_KEYBOARD_LETTER_ORDER, KeyboardLayoutPreset.normalizeOrder(order))
            .apply()
    }

    // ── 内置方案补齐版本（新增内置方案后 +1，让老用户再并一次） ──

    fun builtinSchemasMergedVersion(context: Context): Int {
        val prefs = getPrefs(context)
        // 老版本只有一个布尔标记：true 视为版本 1
        if (prefs.contains(KEY_BUILTIN_SCHEMAS_MERGED_VERSION)) {
            return prefs.getInt(KEY_BUILTIN_SCHEMAS_MERGED_VERSION, 0)
        }
        return if (prefs.getBoolean(KEY_BUILTIN_SCHEMAS_MERGED, false)) 1 else 0
    }

    fun setBuiltinSchemasMergedVersion(context: Context, version: Int) {
        getPrefs(context).edit()
            .putInt(KEY_BUILTIN_SCHEMAS_MERGED_VERSION, version)
            .apply()
    }

    // ── 每个方案自己的开关取值（全角/半角、简/繁…） ──

    /**
     * 用户在某方案下改过的开关值，key 形如 `schema_option.<schemaId>.<option>`。
     *
     * librime 切方案时会按新方案声明的 reset 值重置选项，所以「用户改过什么」要自己
     * 按方案记；切回来时 [com.kingzcheung.xime.service.ImeSessionController]
     * 用这些值覆盖方案默认，保证用户的半角/繁体等选择不被切走再切回冲掉。
     */
    private const val KEY_SCHEMA_OPTION_PREFIX = "schema_option."

    fun getSchemaOption(context: Context, schemaId: String, option: String): Boolean? {
        if (schemaId.isEmpty() || option.isEmpty()) return null
        val prefs = getPrefs(context)
        val key = KEY_SCHEMA_OPTION_PREFIX + schemaId + "." + option
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    }

    fun setSchemaOption(context: Context, schemaId: String, option: String, value: Boolean) {
        if (schemaId.isEmpty() || option.isEmpty()) return
        getPrefs(context).edit()
            .putBoolean(KEY_SCHEMA_OPTION_PREFIX + schemaId + "." + option, value)
            .apply()
    }

    // ── ONNX→MNN 迁移 ──

    /** 上次执行 ONNX 清理时的 versionCode（0 表示从未执行）。 */
    fun getCheckpointVersion(context: Context): Int =
        getPrefs(context).getInt("mnn_migration_version", 0)

    fun setCheckpointVersion(context: Context, version: Int) {
        getPrefs(context).edit().putInt("mnn_migration_version", version).apply()
    }

    /** 是否需要提示用户「旧模型已清理，请重新导入/下载 MNN 模型」。 */
    fun needsMnnModelNotice(context: Context): Boolean =
        getPrefs(context).getBoolean("needs_mnn_model_notice", false)

    fun setNeedsMnnModelNotice(context: Context, needed: Boolean) {
        getPrefs(context).edit().putBoolean("needs_mnn_model_notice", needed).apply()
    }

    // ── 派生方案格式版本（生成规则变化后 +1，让老用户的派生文件重写一次） ──

    /**
     * [com.kingzcheung.xime.settings.GridSchemaGenerator] 生成格式的版本号。
     *
     * 派生方案文件是**落在用户目录里的实物**，只改生成代码不会让已有文件更新：
     * 老用户升级后仍用旧格式文件（例如 17/18 键双拼丢了 `;` 韵母键，ing 打不出来）。
     * 每次修改生成规则就把这里 +1，[com.kingzcheung.xime.settings.GridSchemaInstaller]
     * 启动时比对后会重写全部已启用派生方案并触发一次重部署。
     */
    const val GRID_SCHEMA_FORMAT_VERSION = 2

    const val KEY_GRID_SCHEMA_FORMAT_VERSION = "grid_schema_format_version"

    fun getGridSchemaFormatVersion(context: Context): Int =
        getPrefs(context).getInt(KEY_GRID_SCHEMA_FORMAT_VERSION, 0)

    fun setGridSchemaFormatVersion(context: Context, version: Int) {
        getPrefs(context).edit().putInt(KEY_GRID_SCHEMA_FORMAT_VERSION, version).apply()
    }

    /** 最近部署的异体键盘（新→旧最多保留三项，供部署时清理旧键盘）。 */
    const val KEY_GRID_DEPLOY_HISTORY = "grid_deploy_history"

    fun getGridDeployHistory(context: Context): List<String> =
        getPrefs(context).getString(KEY_GRID_DEPLOY_HISTORY, "")
            .orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    fun setGridDeployHistory(context: Context, ids: List<String>) {
        getPrefs(context).edit().putString(KEY_GRID_DEPLOY_HISTORY, ids.joinToString(",")).apply()
    }

    /** 用户词库合并（多本 → 一本）迁移标记版本，0 = 未迁移。 */
    const val KEY_USER_DICT_MERGE_VERSION = "user_dict_merge_version"

    fun getUserDictMergeVersion(context: Context): Int =
        getPrefs(context).getInt(KEY_USER_DICT_MERGE_VERSION, 0)

    fun setUserDictMergeVersion(context: Context, version: Int) {
        getPrefs(context).edit().putInt(KEY_USER_DICT_MERGE_VERSION, version).apply()
    }

    /** 当前把新词记录到哪一本词库（所有方案共用；默认 rime_ice）。 */
    const val KEY_USER_DICT_ACTIVE = "user_dict_active"

    fun getUserDictActive(context: Context): String =
        getPrefs(context).getString(KEY_USER_DICT_ACTIVE, "")
            ?.trim()?.takeIf { it.isNotEmpty() } ?: "rime_ice"

    fun setUserDictActive(context: Context, name: String) {
        getPrefs(context).edit().putString(KEY_USER_DICT_ACTIVE, name.trim()).apply()
    }

    /** 记录为多本词库（保留开关，默认关；当前版本不生效，词库始终记录为一本）。 */
    const val KEY_USER_DICT_MULTI_BOOK = "user_dict_multi_book"

    fun isUserDictMultiBook(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_USER_DICT_MULTI_BOOK, false)

    /** 从符号页面返回时跳过数字/符号键盘，直接回主键盘（默认开）。 */
    const val KEY_SYMBOL_CANCEL_SECOND_BACK = "symbol_cancel_second_back"

    /** 符号键盘取消二次返回：符号页 → 主键盘（不开则回数字/符号键盘）。 */
    fun isSymbolCancelSecondBack(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_SYMBOL_CANCEL_SECOND_BACK, true)

    /** 字母键右上角符号提示的排布：fcitx5（默认）或 gboard。 */
    const val SYMBOL_HINT_FCITX5 = "fcitx5"
    const val SYMBOL_HINT_GBOARD = "gboard"

    fun getSymbolHintStyle(context: Context): String =
        getPrefs(context).getString(KEY_SYMBOL_HINT_STYLE, SYMBOL_HINT_FCITX5)
            ?: SYMBOL_HINT_FCITX5

    fun setSymbolHintStyle(context: Context, style: String) {
        getPrefs(context).edit().putString(KEY_SYMBOL_HINT_STYLE, style).apply()
    }

    /** 符号提示风格变化计数器：键盘侧观察它来重组，改设置后立即生效，不必重启。 */
    val symbolHintStyleVersion = androidx.compose.runtime.mutableStateOf(0)

    /** 风格改了、输入视图还没重建（IME 在下次显示键盘时处理）。 */
    fun isSymbolHintPending(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_SYMBOL_HINT_PENDING, false)

    fun clearSymbolHintPending(context: Context) {
        getPrefs(context).edit().putBoolean(KEY_SYMBOL_HINT_PENDING, false).apply()
    }

    /** 键盘布局设置里选的基础方案（全拼/双拼），部署时按它派生。 */
    fun getKeyboardLayoutBaseSchema(context: Context): String =
        getPrefs(context).getString(KEY_KEYBOARD_LAYOUT_BASE_SCHEMA, "").orEmpty()

    fun setKeyboardLayoutBaseSchema(context: Context, schemaId: String) {
        getPrefs(context).edit().putString(KEY_KEYBOARD_LAYOUT_BASE_SCHEMA, schemaId).apply()
    }

    /** 进入 14/17/18 合并键布局前用的方案：切回 26 键时恢复，避免用户被留在 pinyin_14jian 上。 */
    fun getSchemaBeforeGrid(context: Context): String =
        getPrefs(context).getString(KEY_SCHEMA_BEFORE_GRID, "").orEmpty()

    fun setSchemaBeforeGrid(context: Context, schemaId: String) {
        getPrefs(context).edit().putString(KEY_SCHEMA_BEFORE_GRID, schemaId).apply()
    }

    fun getPredictionModelRepo(context: Context): String {
        return getPrefs(context).getString(KEY_PREDICTION_MODEL_REPO, "https://www.modelscope.cn/models/bikeand/predictive-text-small") 
            ?: "https://www.modelscope.cn/models/bikeand/predictive-text-small"
    }
    
    fun setPredictionModelRepo(context: Context, repo: String) {
        getPrefs(context).edit().putString(KEY_PREDICTION_MODEL_REPO, repo).apply()
    }
    
    /**
     * 当前选中的联想模型 id。
     *
     * 本分支自训模型（`ximegboard-prediction`）已不再预留槽位，缺省值回到上游 small；
     * 老装机里存过的值原样保留——已装好的模型仍能按 id 加载，只是列表里不再预置该条目。
     */
    fun getPredictionSelectedModel(context: Context): String {
        return getPrefs(context).getString(KEY_PREDICTION_SELECTED_MODEL, DEFAULT_PREDICTION_MODEL_ID)
            ?: DEFAULT_PREDICTION_MODEL_ID
    }
    
    fun setPredictionSelectedModel(context: Context, modelId: String) {
        getPrefs(context).edit().putString(KEY_PREDICTION_SELECTED_MODEL, modelId).apply()
    }

    /** 连按两次空格插入标点（默认开启，标点默认句号）。 */
    enum class EnglishOption(val key: String) {
        AUTO("english_autocorrect_enabled"),
        PUNCTUATION("english_punctuation_autocorrect_enabled"),
        CAPITALIZE("english_auto_capitalize_enabled"),
        NEXT("english_next_word_enabled"),
        APOSTROPHE("english_apostrophe_enabled"),
        PERSONAL("english_personal_learning_enabled"),
    }

    const val KEY_TYPING_ANALYTICS_ENABLED = "typing_analytics_enabled"
    private const val KEY_TYPING_ANALYTICS_LIMIT_GB = "typing_analytics_limit_gb"

    fun typingAnalyticsEnabled(context: Context) = getPrefs(context).getBoolean(KEY_TYPING_ANALYTICS_ENABLED, false)

    fun setTypingAnalyticsEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_TYPING_ANALYTICS_ENABLED, enabled).apply()
        com.kingzcheung.xime.analytics.TypingBehaviorRecorder.globalOrNull()?.setEnabled(enabled)
    }

    fun typingAnalyticsLimit(context: Context): TypingAnalyticsLimit {
        val gb = getPrefs(context).getInt(KEY_TYPING_ANALYTICS_LIMIT_GB, 10)
        return TypingAnalyticsLimit.fromName("GB_$gb")
    }

    fun setTypingAnalyticsLimit(context: Context, limit: TypingAnalyticsLimit) {
        getPrefs(context).edit().putInt(KEY_TYPING_ANALYTICS_LIMIT_GB, (limit.bytes shr 30).toInt()).apply()
        com.kingzcheung.xime.analytics.TypingBehaviorRecorder.globalOrNull()?.setLimit(limit)
    }

    fun englishEnabled(context: Context, option: EnglishOption) = getPrefs(context).getBoolean(option.key, true)

    fun setEnglishEnabled(context: Context, option: EnglishOption, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(option.key, enabled).apply()
    }

    private const val KEY_DOUBLE_SPACE_PUNCTUATION_ENABLED = "double_space_punctuation_enabled"
    private const val KEY_DOUBLE_SPACE_PUNCTUATION = "double_space_punctuation"
    const val DEFAULT_DOUBLE_SPACE_PUNCTUATION = "。"

    fun isDoubleSpacePunctuationEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_DOUBLE_SPACE_PUNCTUATION_ENABLED, true)

    fun setDoubleSpacePunctuationEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_DOUBLE_SPACE_PUNCTUATION_ENABLED, enabled).apply()
    }

    fun getDoubleSpacePunctuation(context: Context): String {
        val raw = getPrefs(context).getString(KEY_DOUBLE_SPACE_PUNCTUATION, null)?.trim()
        return raw?.takeIf { it.isNotEmpty() && it.length <= 8 } ?: DEFAULT_DOUBLE_SPACE_PUNCTUATION
    }

    fun setDoubleSpacePunctuation(context: Context, punctuation: String) {
        val value = punctuation.trim().take(8).ifEmpty { DEFAULT_DOUBLE_SPACE_PUNCTUATION }
        getPrefs(context).edit().putString(KEY_DOUBLE_SPACE_PUNCTUATION, value).apply()
    }

    /** 空格上屏联想候选：有联想候选时按空格键直接上屏第一个联想词（而非空格字符） */
    fun isSpaceCommitAssociationEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SPACE_COMMIT_ASSOCIATION, false)
    }

    fun setSpaceCommitAssociationEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SPACE_COMMIT_ASSOCIATION, enabled).apply()
    }

    /** 新用户默认单次，保留老用户明确选择的连续模式。 */
    fun isSingleAssociationMode(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_ASSOCIATION_SINGLE_MODE, true)
    }

    fun setAssociationSingleMode(context: Context, single: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_ASSOCIATION_SINGLE_MODE, single).apply()
    }
    
    fun isSttAutoPunctuationEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_STT_AUTO_PUNCTUATION, true)

    fun isSttEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_STT_ENABLED, false)
    }
    
    fun setSttEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_STT_ENABLED, enabled).apply()
    }

    fun getSttOnlinePluginId(context: Context): String {
        return getPrefs(context).getString(KEY_STT_ONLINE_PLUGIN_ID, "") ?: ""
    }

    fun setSttOnlinePluginId(context: Context, pluginId: String) {
        getPrefs(context).edit().putString(KEY_STT_ONLINE_PLUGIN_ID, pluginId).apply()
    }

    /**
     * 当前识别引擎（本地 / 内置在线 / 已装插件）。
     *
     * 历史版本只有 `stt_use_local` 布尔 + 插件 id 两个偏好，没有"内置在线"的位置；
     * 未写入新键时按旧值推导，保证升级用户的选择不丢。
     */
    fun getSttEngine(context: Context): SttEngine {
        val prefs = getPrefs(context)
        SttEngine.fromPrefValue(prefs.getString(KEY_STT_ENGINE, null))?.let { return it }
        if (prefs.getBoolean(KEY_STT_USE_LOCAL, false)) return SttEngine.LOCAL
        val pluginId = getSttOnlinePluginId(context)
        return if (pluginId.isNotBlank()) SttEngine.PLUGIN else SttEngine.BUILTIN_ONLINE
    }

    fun setSttEngine(context: Context, engine: SttEngine) {
        getPrefs(context).edit()
            .putString(KEY_STT_ENGINE, engine.prefValue)
            // 双写旧布尔：isSttKeepEngineAlive 与服务的模型预热分支仍读它
            .putBoolean(KEY_STT_USE_LOCAL, engine == SttEngine.LOCAL)
            .apply()
    }

    /** 语音转文本是否使用本地（离线）识别引擎。 */
    fun isSttUseLocal(context: Context): Boolean = getSttEngine(context) == SttEngine.LOCAL

    fun setSttUseLocal(context: Context, useLocal: Boolean) {
        setSttEngine(context, if (useLocal) SttEngine.LOCAL else SttEngine.BUILTIN_ONLINE)
    }

    /**
     * 语音结束后是否保持识别引擎常驻（不随会话结束销毁）。
     * 开启后闲置一段时间再使用无需重新加载引擎，"开始聆听"响应快。
     * 仅本地（离线）模式生效：模型本就常驻 :asr 进程，保留 wrapper 代价极小；
     * 在线插件常驻需保持 WebSocket 长连接（耗电、占用服务端资源），不提供常驻。
     */
    fun isSttKeepEngineAlive(context: Context): Boolean {
        return isSttUseLocal(context) &&
            getPrefs(context).getBoolean(KEY_STT_KEEP_ENGINE_ALIVE, false)
    }

    fun setSttKeepEngineAlive(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_STT_KEEP_ENGINE_ALIVE, enabled).apply()
    }

    /** 是否把语音识别期间的录音写入文件（调试用）。 */
    fun isSttDebugRecord(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_STT_DEBUG_RECORD, false)
    }

    fun setSttDebugRecord(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_STT_DEBUG_RECORD, enabled).apply()
    }

    // ---- 插件网络授权（per plugin per host） ----

    /** 插件已获用户授权的域名集合。 */
    fun getPluginAuthorizedHosts(context: Context, pluginId: String): Set<String> {
        val raw = getPrefs(context).getString("plugin_net_auth_$pluginId", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    /** 授权插件访问指定域名。 */
    fun authorizePluginHost(context: Context, pluginId: String, host: String) {
        val hosts = getPluginAuthorizedHosts(context, pluginId) + host
        val pending = getPluginPendingHosts(context, pluginId) - host
        getPrefs(context).edit()
            .putString("plugin_net_auth_$pluginId", hosts.joinToString(","))
            .putString("plugin_net_pending_$pluginId", pending.joinToString(","))
            .apply()
    }

    /** 撤销插件对指定域名的授权。 */
    fun revokePluginHost(context: Context, pluginId: String, host: String) {
        val hosts = getPluginAuthorizedHosts(context, pluginId) - host
        getPrefs(context).edit()
            .putString("plugin_net_auth_$pluginId", hosts.joinToString(","))
            .apply()
    }

    /** 插件运行中被拒绝访问、待用户授权的域名集合（供 UI 显眼展示并引导授权）。 */
    fun getPluginPendingHosts(context: Context, pluginId: String): Set<String> {
        val raw = getPrefs(context).getString("plugin_net_pending_$pluginId", "") ?: ""
        return raw.split(",").map { it.trim() }.filter { it.isNotBlank() }.toSet()
    }

    /** 记录插件运行中被拒绝访问的域名（去重；返回 true 表示首次记录）。 */
    fun addPluginPendingHost(context: Context, pluginId: String, host: String): Boolean {
        val pending = getPluginPendingHosts(context, pluginId)
        if (host in pending) return false
        getPrefs(context).edit()
            .putString("plugin_net_pending_$pluginId", (pending + host).joinToString(","))
            .apply()
        return true
    }

    /** 清除插件的全部待授权记录。 */
    fun clearPluginPendingHosts(context: Context, pluginId: String) {
        getPrefs(context).edit().putString("plugin_net_pending_$pluginId", "").apply()
    }
    
    /** 横屏时是否使用分体键盘，默认关闭，由用户按需开启。 */
    fun isLandscapeSplitKeyboardEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_LANDSCAPE_SPLIT_KEYBOARD_ENABLED, false)
    }

    fun setLandscapeSplitKeyboardEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_LANDSCAPE_SPLIT_KEYBOARD_ENABLED, enabled).apply()
    }

    /**
     * rime installation.yaml 的稳定安装 id（宿主接管生成）：
     * 部署会删除 installation.yaml，词库同步前以本 id 重建，保证同步快照
     * 目录（sync/<installation_id>/）不随部署轮换。
     */
    fun getRimeInstallationId(context: Context): String {
        val prefs = getPrefs(context)
        prefs.getString(KEY_RIME_INSTALLATION_ID, null)?.let { return it }
        val id = java.util.UUID.randomUUID().toString()
        prefs.edit().putString(KEY_RIME_INSTALLATION_ID, id).apply()
        return id
    }

    /** 上次词库同步完成时间（毫秒时间戳，0=从未同步）。 */
    fun getLastRimeSyncAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_RIME_SYNC_AT, 0L)

    fun setLastRimeSyncAt(context: Context, at: Long) {
        getPrefs(context).edit().putLong(KEY_LAST_RIME_SYNC_AT, at).apply()
    }

    /** 上次生成完整备份包的时间（云端立即备份或本地导出成功时更新；毫秒时间戳，0=从未）。 */
    fun getLastBackupAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_BACKUP_AT, 0L)

    fun setLastBackupAt(context: Context, at: Long) {
        getPrefs(context).edit().putLong(KEY_LAST_BACKUP_AT, at).apply()
    }

    /**
     * 最近一次云端词条同步的失败原因（null=没有未消除的失败；成功后清空）。
     *
     * 目的：失败不再只是 snackbar 一闪而过——回到「同步与备份」页仍能看到"上次失败 + 重试"。
     */
    fun getLastSyncError(context: Context): String? =
        getPrefs(context).getString(KEY_LAST_SYNC_ERROR, null)

    /** 失败发生时间（毫秒；0=无）。 */
    fun getLastSyncErrorAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_SYNC_ERROR_AT, 0L)

    fun setLastSyncError(context: Context, message: String?) =
        setOpError(context, KEY_LAST_SYNC_ERROR, KEY_LAST_SYNC_ERROR_AT, message)

    /** 最近一次云端完整备份的失败原因（语义同 [getLastSyncError]）。 */
    fun getLastBackupError(context: Context): String? =
        getPrefs(context).getString(KEY_LAST_BACKUP_ERROR, null)

    fun getLastBackupErrorAt(context: Context): Long =
        getPrefs(context).getLong(KEY_LAST_BACKUP_ERROR_AT, 0L)

    fun setLastBackupError(context: Context, message: String?) =
        setOpError(context, KEY_LAST_BACKUP_ERROR, KEY_LAST_BACKUP_ERROR_AT, message)

    private fun setOpError(context: Context, key: String, atKey: String, message: String?) {
        val editor = getPrefs(context).edit()
        if (message.isNullOrBlank()) {
            editor.remove(key).remove(atKey)
        } else {
            editor.putString(key, message).putLong(atKey, System.currentTimeMillis())
        }
        editor.apply()
    }
    
    /** 获取方案偏好的键盘布局，默认全键盘 */
    fun getLayoutPreference(context: Context, schemaId: String): String {
        return getPrefs(context).getString("$KEY_LAYOUT_PREFIX$schemaId", "full") ?: "full"
    }
    
    /** 保存方案偏好的键盘布局 */
    fun setLayoutPreference(context: Context, schemaId: String, layout: String) {
        getPrefs(context).edit().putString("$KEY_LAYOUT_PREFIX$schemaId", layout).apply()
    }
    
    fun getKeyboardHeightDp(context: Context): Int {
        return getKeyboardHeightDp(context, false)
    }

    fun getKeyboardHeightDp(context: Context, isLandscape: Boolean): Int {
        val key = if (isLandscape) KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE else KEY_KEYBOARD_HEIGHT_DP
        val stored = getPrefs(context).getInt(key, -1)
        if (stored > 0) return stored
        // 不做跨方向回退：竖屏高度（可达屏高 60%）放到横屏短边上必然超出屏幕
        // （曾表现为"横屏键盘高得离谱"），横竖屏各自用自己的键 + 自己的默认值
        return getDefaultKeyboardHeightDp(context, isLandscape)
    }

    fun setKeyboardHeightDp(context: Context, heightDp: Int, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_KEYBOARD_HEIGHT_DP_LANDSCAPE else KEY_KEYBOARD_HEIGHT_DP
        getPrefs(context).edit().putInt(key, heightDp).apply()
    }

    /**
     * 键盘默认占屏比例：全面屏手势 35%，传统（三键）导航栏 30%。
     *
     * 传统导航栏本身要吃掉约 48dp，若仍按 35% 算，键盘 + 导航栏总高会明显顶到
     * 输入区；30% + 导航栏的合计占用与手势模式基本一致。
     */
    internal fun defaultKeyboardHeightPercent(isGestureNav: Boolean): Int =
        if (isGestureNav) DEFAULT_KEYBOARD_HEIGHT_PERCENT else DEFAULT_KEYBOARD_HEIGHT_PERCENT_NAVBAR

    /** 是否全面屏手势导航（navigation_mode == 2）；读不到时按手势处理。 */
    internal fun isGestureNavigation(context: Context): Boolean = runCatching {
        android.provider.Settings.Secure.getInt(
            context.contentResolver, "navigation_mode", 2,
        ) == 2
    }.getOrDefault(true)

    fun getDefaultKeyboardHeightDp(context: Context, isLandscape: Boolean = false): Int {
        val config = context.resources.configuration
        if (!isLandscape) {
            return config.screenHeightDp *
                defaultKeyboardHeightPercent(isGestureNavigation(context)) *
                DEFAULT_KEYBOARD_HEIGHT_BOOST_PERCENT / 10000
        }
        // 横屏以竖屏高度（长边）为基数：横屏短边随宽高比/系统栏波动大，
        // 长边是设备稳定值，且与悬浮模式 fallback（portraitScreenHeightDp × 百分比）语义一致
        val portraitHeightDp = maxOf(config.screenWidthDp, config.screenHeightDp)
        return portraitHeightDp * DEFAULT_KEYBOARD_HEIGHT_PERCENT_LANDSCAPE / 100
    }

    private const val KEY_KEYBOARD_BOTTOM_PADDING_DP = "keyboard_bottom_padding_dp"
    private const val DEFAULT_KEYBOARD_BOTTOM_PADDING_DP = 0

    fun getKeyboardBottomPaddingDp(context: Context): Int {
        return getPrefs(context).getInt(KEY_KEYBOARD_BOTTOM_PADDING_DP, DEFAULT_KEYBOARD_BOTTOM_PADDING_DP)
    }

    fun setKeyboardBottomPaddingDp(context: Context, paddingDp: Int) {
        getPrefs(context).edit().putInt(KEY_KEYBOARD_BOTTOM_PADDING_DP, paddingDp).apply()
    }

    /** 键盘贴底显示：忽略底部系统 inset，把键盘内容下移到屏幕底边（隐藏导航栏/手势条时使用）。 */
    const val KEY_KEYBOARD_FLUSH_BOTTOM = "keyboard_flush_bottom"

    /** 单手模式：0 关闭 / 1 左手 / 2 右手（见 [OneHandedMode]）。 */
    const val KEY_ONE_HANDED_MODE = "one_handed_mode"

    /** 单手模式专用尺寸：与常规横/竖屏尺寸独立，互不覆盖。 */
    const val KEY_ONE_HANDED_HEIGHT_DP = "one_handed_height_dp"
    const val KEY_ONE_HANDED_WIDTH_DP = "one_handed_width_dp"

    // 以字符串存储：设置页的声明式菜单统一按文本读写，这里保持同一口径
    fun getOneHandedMode(context: Context): Int = try {
        getPrefs(context).getString(KEY_ONE_HANDED_MODE, null)
            ?.toIntOrNull()
            ?: OneHandedMode.OFF
    } catch (_: ClassCastException) {
        OneHandedMode.OFF
    }

    fun setOneHandedMode(context: Context, mode: Int) {
        getPrefs(context).edit().putString(KEY_ONE_HANDED_MODE, mode.toString()).apply()
    }

    /** 单手模式键盘高度（dp）：与横屏/竖屏的常规高度分开存，互不影响。 */
    fun getOneHandedHeightDp(context: Context): Int =
        getPrefs(context).getInt(KEY_ONE_HANDED_HEIGHT_DP, 0)

    fun setOneHandedHeightDp(context: Context, heightDp: Int) {
        getPrefs(context).edit().putInt(KEY_ONE_HANDED_HEIGHT_DP, heightDp).apply()
    }

    /** 单手模式键盘宽度（dp）：与键盘宽度调节的左右边距分开存。 */
    fun getOneHandedWidthDp(context: Context): Int =
        getPrefs(context).getInt(KEY_ONE_HANDED_WIDTH_DP, 0)

    fun setOneHandedWidthDp(context: Context, widthDp: Int) {
        getPrefs(context).edit().putInt(KEY_ONE_HANDED_WIDTH_DP, widthDp).apply()
    }

    fun isKeyboardFlushBottom(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_KEYBOARD_FLUSH_BOTTOM, false)
    }

    fun setKeyboardFlushBottom(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_KEYBOARD_FLUSH_BOTTOM, enabled).apply()
    }

    /** 键盘左边距（dp）：>0 时键盘左缘内收（宽度调节；左右独立，可整体偏移）。 */
    private const val KEY_KEYBOARD_MARGIN_START_DP = "keyboard_margin_start_dp"

    /** 键盘右边距（dp）。 */
    private const val KEY_KEYBOARD_MARGIN_END_DP = "keyboard_margin_end_dp"

    /** 横屏独立的左右边距：横屏短边有限，竖屏的宽度设置搬过去会挤掉按键。 */
    private const val KEY_KEYBOARD_MARGIN_START_DP_LANDSCAPE = "keyboard_margin_start_dp_landscape"
    private const val KEY_KEYBOARD_MARGIN_END_DP_LANDSCAPE = "keyboard_margin_end_dp_landscape"

    /** 当前界面是否横屏（键盘调节相关取值统一走这里，避免各处判断口径不一致）。 */
    fun isLandscapeNow(context: Context): Boolean {
        val config = context.resources.configuration
        return config.screenWidthDp > config.screenHeightDp
    }

    private fun marginKey(start: Boolean, isLandscape: Boolean): String = when {
        isLandscape && start -> KEY_KEYBOARD_MARGIN_START_DP_LANDSCAPE
        isLandscape -> KEY_KEYBOARD_MARGIN_END_DP_LANDSCAPE
        start -> KEY_KEYBOARD_MARGIN_START_DP
        else -> KEY_KEYBOARD_MARGIN_END_DP
    }

    fun getKeyboardMarginStartDp(context: Context, isLandscape: Boolean = false): Int {
        val key = marginKey(start = true, isLandscape = isLandscape)
        val stored = getPrefs(context).getInt(key, -1)
        if (stored >= 0) return stored
        // 不做跨方向回退：横屏可用宽度明显更小，搬竖屏边距会把键盘挤没
        return 0
    }

    fun setKeyboardMarginStartDp(context: Context, marginDp: Int, isLandscape: Boolean = false) {
        getPrefs(context).edit()
            .putInt(marginKey(start = true, isLandscape = isLandscape), marginDp).apply()
    }

    fun getKeyboardMarginEndDp(context: Context, isLandscape: Boolean = false): Int {
        val key = marginKey(start = false, isLandscape = isLandscape)
        val stored = getPrefs(context).getInt(key, -1)
        if (stored >= 0) return stored
        return 0
    }

    fun setKeyboardMarginEndDp(context: Context, marginDp: Int, isLandscape: Boolean = false) {
        getPrefs(context).edit()
            .putInt(marginKey(start = false, isLandscape = isLandscape), marginDp).apply()
    }

    fun isSchemaImportWarningDismissed(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_SCHEMA_IMPORT_WARNING_DISMISSED, false)
    }

    fun setSchemaImportWarningDismissed(context: Context, dismissed: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_SCHEMA_IMPORT_WARNING_DISMISSED, dismissed).apply()
    }

    // ── 悬浮键盘设置 ──

    private const val KEY_FLOATING_MODE = "floating_mode"
    private const val KEY_FLOATING_MODE_LANDSCAPE = "floating_mode_landscape"
    private const val KEY_FLOATING_OFFSET_X = "floating_offset_x"
    private const val KEY_FLOATING_OFFSET_X_LANDSCAPE = "floating_offset_x_landscape"
    private const val KEY_FLOATING_OFFSET_Y = "floating_offset_y"
    private const val KEY_FLOATING_OFFSET_Y_LANDSCAPE = "floating_offset_y_landscape"

    fun isFloatingMode(context: Context, isLandscape: Boolean = false): Boolean {
        val key = if (isLandscape) KEY_FLOATING_MODE_LANDSCAPE else KEY_FLOATING_MODE
        return getPrefs(context).getBoolean(key, false)
    }

    fun setFloatingMode(context: Context, enabled: Boolean, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_FLOATING_MODE_LANDSCAPE else KEY_FLOATING_MODE
        getPrefs(context).edit().putBoolean(key, enabled).apply()
    }

    private const val KEY_FLOATING_HEIGHT_DP = "floating_height_dp"
    private const val KEY_FLOATING_WIDTH_PERCENT = "floating_width_percent"

    /** 悬浮卡片键盘内容高（dp）；0 = 跟随停靠键盘高度。 */
    fun getFloatingHeightDp(context: Context): Int =
        getPrefs(context).getInt(KEY_FLOATING_HEIGHT_DP, 0)

    fun setFloatingHeightDp(context: Context, heightDp: Int) {
        getPrefs(context).edit().putInt(KEY_FLOATING_HEIGHT_DP, heightDp).apply()
    }

    /** 悬浮卡片宽度占"卡宽上限"的百分比（50~100）；100 = 现有竖屏卡宽。 */
    fun getFloatingWidthPercent(context: Context): Int =
        getPrefs(context).getInt(KEY_FLOATING_WIDTH_PERCENT, 100)

    fun setFloatingWidthPercent(context: Context, percent: Int) {
        getPrefs(context).edit().putInt(KEY_FLOATING_WIDTH_PERCENT, percent).apply()
    }

    fun getFloatingOffsetX(context: Context, isLandscape: Boolean = false): Int {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_X_LANDSCAPE else KEY_FLOATING_OFFSET_X
        return getPrefs(context).getInt(key, 0)
    }

    fun setFloatingOffsetX(context: Context, offset: Int, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_X_LANDSCAPE else KEY_FLOATING_OFFSET_X
        getPrefs(context).edit().putInt(key, offset).apply()
    }

    fun getFloatingOffsetY(context: Context, isLandscape: Boolean = false): Int {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_Y_LANDSCAPE else KEY_FLOATING_OFFSET_Y
        return getPrefs(context).getInt(key, 0)
    }

    fun setFloatingOffsetY(context: Context, offset: Int, isLandscape: Boolean = false) {
        val key = if (isLandscape) KEY_FLOATING_OFFSET_Y_LANDSCAPE else KEY_FLOATING_OFFSET_Y
        getPrefs(context).edit().putInt(key, offset).apply()
    }

    fun getPageSize(context: Context): Int {
        return getPrefs(context).getInt(KEY_PAGE_SIZE, DEFAULT_PAGE_SIZE)
    }

    fun setPageSize(context: Context, pageSize: Int) {
        getPrefs(context).edit().putInt(KEY_PAGE_SIZE, pageSize).apply()
    }

    const val DEFAULT_CANDIDATE_TEXT_SIZE = 21

    fun getCandidateTextSize(context: Context): Int {
        return getPrefs(context).getInt(KEY_CANDIDATE_TEXT_SIZE, DEFAULT_CANDIDATE_TEXT_SIZE)
    }

    fun setCandidateTextSize(context: Context, size: Int) {
        getPrefs(context).edit().putInt(KEY_CANDIDATE_TEXT_SIZE, size).apply()
    }

    // ── 方案市场「已安装」的持久记录 ──
    // 记录用户通过市场主动安装过的方案 id；与本地文件存在性解耦（方案可能仅作为依赖落盘，
    // 文件存在不代表用户装过它），且跨重启保持。
    fun getInstalledMarketIds(context: Context): Set<String> =
        getPrefs(context).getStringSet(KEY_INSTALLED_MARKET_IDS, emptySet())?.toSet() ?: emptySet()

    fun addInstalledMarketId(context: Context, id: String) {
        val cur = getInstalledMarketIds(context).toMutableSet()
        if (cur.add(id)) {
            getPrefs(context).edit().putStringSet(KEY_INSTALLED_MARKET_IDS, cur).apply()
        }
    }

    fun removeInstalledMarketId(context: Context, id: String) {
        val cur = getInstalledMarketIds(context).toMutableSet()
        if (cur.remove(id)) {
            getPrefs(context).edit().putStringSet(KEY_INSTALLED_MARKET_IDS, cur).apply()
        }
    }

    const val KEY_CLIPBOARD_SYNC_ENABLED = "clipboard_sync_enabled"
    const val KEY_CLIPBOARD_SYNC_PLUGIN_ID = "clipboard_sync_plugin_id"
    /** 传输方式：插件（WebDAV/ximed）或局域网直连。缺省 PLUGIN，升级行为零变化。 */
    const val KEY_CLIPBOARD_SYNC_TRANSPORT = "clipboard_sync_transport"

    enum class ClipboardSyncTransport { PLUGIN, P2P }

    fun getClipboardSyncTransport(context: Context): ClipboardSyncTransport {
        val raw = getPrefs(context).getString(KEY_CLIPBOARD_SYNC_TRANSPORT, null)
        return if (raw == ClipboardSyncTransport.P2P.name) {
            ClipboardSyncTransport.P2P
        } else {
            ClipboardSyncTransport.PLUGIN
        }
    }

    fun setClipboardSyncTransport(context: Context, transport: ClipboardSyncTransport) {
        getPrefs(context).edit().putString(KEY_CLIPBOARD_SYNC_TRANSPORT, transport.name).apply()
    }

    /** 配对表变更信号：输入法服务据此重启直连节点（配对/删除设备后写一次）。 */
    const val KEY_CLIPBOARD_SYNC_PEERS_REVISION = "clipboard_sync_peers_revision"

    fun bumpClipboardSyncPeersRevision(context: Context) {
        getPrefs(context).edit()
            .putLong(KEY_CLIPBOARD_SYNC_PEERS_REVISION, System.currentTimeMillis())
            .apply()
    }

    fun isClipboardSyncEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CLIPBOARD_SYNC_ENABLED, false)
    }

    fun setClipboardSyncEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_SYNC_ENABLED, enabled).apply()
    }

    fun getClipboardSyncPluginId(context: Context): String {
        return getPrefs(context).getString(KEY_CLIPBOARD_SYNC_PLUGIN_ID, "") ?: ""
    }

    fun setClipboardSyncPluginId(context: Context, pluginId: String) {
        getPrefs(context).edit().putString(KEY_CLIPBOARD_SYNC_PLUGIN_ID, pluginId).apply()
    }

    /** 「功能 × 通道」两个维度正交：剪贴板同步可任选组合，以后新增的同步功能复用同一套通道。 */
    const val KEY_CLIPBOARD_SYNC_CHANNELS = "clipboard_sync_channels"

    fun getClipboardSyncChannels(context: Context): List<String> {
        val raw = getPrefs(context).getString(KEY_CLIPBOARD_SYNC_CHANNELS, null) ?: return emptyList()
        return raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    }

    fun setClipboardSyncChannels(context: Context, channels: List<String>) {
        getPrefs(context).edit()
            .putString(KEY_CLIPBOARD_SYNC_CHANNELS, channels.distinct().joinToString(","))
            .apply()
    }

    // ── 设备互联（局域网直连） ──────────────────────────────

    /** 本机设备名：配对时写进对方配对表、显示在对方「已配对设备」列表里。 */
    const val KEY_DEVICE_LINK_NAME = "device_link_name"

    /** 读取本机设备名；空串表示尚未设置（调用方回落到机型名）。 */
    fun getDeviceLinkName(context: Context): String {
        return getPrefs(context).getString(KEY_DEVICE_LINK_NAME, "") ?: ""
    }

    fun setDeviceLinkName(context: Context, name: String) {
        getPrefs(context).edit().putString(KEY_DEVICE_LINK_NAME, name).apply()
    }

    private const val KEY_CLIPBOARD_LINK_EXTRACTION = "clipboard_link_extraction"

    fun isClipboardLinkExtractionEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_CLIPBOARD_LINK_EXTRACTION, true)

    fun setClipboardLinkExtractionEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_LINK_EXTRACTION, enabled).apply()
    }

    // ── 剪贴板图片（Phase 2：采集开关 + 单张上限可配） ──────────────

    /** 是否采集复制到剪贴板的图片（默认开，见 docs/clipboard-image-plan.md 决策 D1）。 */
    const val KEY_CLIPBOARD_IMAGE_CAPTURE = "clipboard_image_capture"

    private const val KEY_CLIPBOARD_IMAGE_MAX_MB = "clipboard_image_max_mb"

    /** 单张上限可选项区间（设置页滑块与读取校验共用，避免脏值导致滑块越界）。 */
    val CLIPBOARD_IMAGE_MAX_MB_RANGE = 1..50

    // 旧输入框失焦也会写入上限，无法可靠区分用户选择。两项一起迁移，之后尊重新选择。
    @Synchronized
    internal fun migrateClipboardLimits(prefs: SharedPreferences): SharedPreferences {
        val marker = "clipboard_limits_migrated_v2"
        if (!prefs.getBoolean(marker, false)) {
            prefs.edit()
                .remove(KEY_CLIPBOARD_MAX_ITEMS)
                .remove(KEY_CLIPBOARD_IMAGE_MAX_MB)
                .putBoolean(marker, true)
                .apply()
        }
        return prefs
    }

    fun isClipboardImageCaptureEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CLIPBOARD_IMAGE_CAPTURE, true)
    }

    fun setClipboardImageCaptureEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_IMAGE_CAPTURE, enabled).apply()
    }

    /**
     * 单张图片上限（MB），默认 [ClipboardImageStore.MAX_IMAGE_BYTES]。
     * 旧版升级后首次回到默认值。
     */
    fun getClipboardImageMaxMb(context: Context): Int {
        val default = (ClipboardImageStore.MAX_IMAGE_BYTES / 1024 / 1024).toInt()
        return migrateClipboardLimits(getPrefs(context)).getInt(KEY_CLIPBOARD_IMAGE_MAX_MB, default)
            .coerceIn(CLIPBOARD_IMAGE_MAX_MB_RANGE)
    }

    fun setClipboardImageMaxMb(context: Context, mb: Int) {
        migrateClipboardLimits(getPrefs(context)).edit()
            .putInt(KEY_CLIPBOARD_IMAGE_MAX_MB, mb.coerceIn(CLIPBOARD_IMAGE_MAX_MB_RANGE))
            .apply()
    }

    // ── 新截图 / 新照片自动进剪贴板 ──────────────

    const val KEY_CLIPBOARD_SCREENSHOT_CAPTURE = "clipboard_screenshot_capture"
    const val KEY_CLIPBOARD_PHOTO_CAPTURE = "clipboard_photo_capture"

    fun isClipboardScreenshotCaptureEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_CLIPBOARD_SCREENSHOT_CAPTURE, true)

    fun setClipboardScreenshotCaptureEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_SCREENSHOT_CAPTURE, enabled).apply()
    }

    fun isClipboardPhotoCaptureEnabled(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_CLIPBOARD_PHOTO_CAPTURE, true)

    fun setClipboardPhotoCaptureEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_PHOTO_CAPTURE, enabled).apply()
    }

    // ── 敏感剪贴板（API 33+ EXTRA_IS_SENSITIVE，默认不入库） ──────────

    /** 是否记录带敏感标记的剪贴板（密码、卡号等，默认关）。 */
    private const val KEY_CLIPBOARD_SENSITIVE_CAPTURE = "clipboard_sensitive_capture"

    fun isClipboardSensitiveCaptureEnabled(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_CLIPBOARD_SENSITIVE_CAPTURE, false)
    }

    fun setClipboardSensitiveCaptureEnabled(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_CLIPBOARD_SENSITIVE_CAPTURE, enabled).apply()
    }

    // ── 剪贴板保留策略（条数上限 + 自动过期） ─────────────────────

    private const val KEY_CLIPBOARD_MAX_ITEMS = "clipboard_max_items"
    private const val KEY_CLIPBOARD_RETENTION_MINUTES = "clipboard_retention_minutes"

    /** 旧版按天存储的键，仅用于迁移。 */
    private const val KEY_CLIPBOARD_RETENTION_DAYS_LEGACY = "clipboard_retention_days"

    /** 条数上限可选区间（滑块与手动输入校验共用）。 */
    val CLIPBOARD_MAX_ITEMS_RANGE = 50..2000

    /**
     * 自动清理时间候选（分钟），0 = 不自动删除。
     * 对齐 Gboard 剪贴板的短周期选项：1/3/6/12 小时，外加 1/3/7/30/90 天。
     */
    val CLIPBOARD_RETENTION_MINUTE_OPTIONS = listOf(
        0, 60, 180, 360, 720, 1440, 4320, 10080, 43200, 129600,
    )

    /** 缺键、异常值和 0 均不限。迁移后只接受 50–2000 的有限档。 */
    internal fun clipboardLimit(value: Int) = value.takeIf { it in CLIPBOARD_MAX_ITEMS_RANGE } ?: 0

    fun getClipboardMaxItems(context: Context): Int = try {
        clipboardLimit(migrateClipboardLimits(getPrefs(context)).getInt(KEY_CLIPBOARD_MAX_ITEMS, 0))
    } catch (_: ClassCastException) {
        0
    }

    fun setClipboardMaxItems(context: Context, count: Int) {
        migrateClipboardLimits(getPrefs(context)).edit().putInt(KEY_CLIPBOARD_MAX_ITEMS, clipboardLimit(count)).apply()
    }

    /** 超过多少分钟自动删除（0 = 永不），默认 0；旧版按天的设置自动迁移。 */
    fun getClipboardRetentionMinutes(context: Context): Int {
        val prefs = getPrefs(context)
        if (prefs.contains(KEY_CLIPBOARD_RETENTION_MINUTES)) {
            val value = prefs.getInt(KEY_CLIPBOARD_RETENTION_MINUTES, 0)
            return if (value in CLIPBOARD_RETENTION_MINUTE_OPTIONS) value else 0
        }
        val legacyDays = prefs.getInt(KEY_CLIPBOARD_RETENTION_DAYS_LEGACY, 0)
        val migrated = legacyRetentionDaysToMinutes(legacyDays)
        prefs.edit()
            .putInt(KEY_CLIPBOARD_RETENTION_MINUTES, migrated)
            .remove(KEY_CLIPBOARD_RETENTION_DAYS_LEGACY)
            .apply()
        return migrated
    }

    fun setClipboardRetentionMinutes(context: Context, minutes: Int) {
        val normalized = if (minutes in CLIPBOARD_RETENTION_MINUTE_OPTIONS) minutes else 0
        getPrefs(context).edit()
            .putInt(KEY_CLIPBOARD_RETENTION_MINUTES, normalized)
            .remove(KEY_CLIPBOARD_RETENTION_DAYS_LEGACY)
            .apply()
    }

    /** 旧版天值 → 分钟；未识别的值按「不清理」处理。 */
    internal fun legacyRetentionDaysToMinutes(days: Int): Int = when (days) {
        1 -> 1440
        7 -> 10080
        30 -> 43200
        90 -> 129600
        else -> 0
    }

    const val KEY_BACKUP_PLUGIN_ID = "backup_plugin_id"

    fun getBackupPluginId(context: Context): String {
        return getPrefs(context).getString(KEY_BACKUP_PLUGIN_ID, "") ?: ""
    }

    fun setBackupPluginId(context: Context, pluginId: String) {
        getPrefs(context).edit().putString(KEY_BACKUP_PLUGIN_ID, pluginId).apply()
    }

    // ── 键盘布局市场：当前已应用的布局 ──────────────────────────

    private const val KEY_APPLIED_LAYOUT_ID = "applied_layout_id"
    private const val KEY_APPLIED_LAYOUT_VERSION = "applied_layout_version"
    private const val KEY_APPLIED_LAYOUT_NAME = "applied_layout_name"
    private const val KEY_APPLIED_LAYOUT_FILES = "applied_layout_files"

    /** 已应用布局的 id（空表示未应用任何市场布局）。 */
    fun getAppliedLayoutId(context: Context): String =
        getPrefs(context).getString(KEY_APPLIED_LAYOUT_ID, "") ?: ""

    /** 已应用布局的版本（用于「有更新」提示）。 */
    fun getAppliedLayoutVersion(context: Context): String =
        getPrefs(context).getString(KEY_APPLIED_LAYOUT_VERSION, "") ?: ""

    /** 已应用布局的显示名称；旧偏好缺失时由调用方回退到 id。 */
    fun getAppliedLayoutName(context: Context): String =
        getPrefs(context).getString(KEY_APPLIED_LAYOUT_NAME, "") ?: ""

    /** 已应用布局释放到 rime 的相对文件清单（恢复默认时回收）。 */
    fun getAppliedLayoutFiles(context: Context): List<String> {
        val raw = getPrefs(context).getString(KEY_APPLIED_LAYOUT_FILES, "") ?: ""
        return raw.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setAppliedLayout(context: Context, id: String, version: String, files: List<String>, name: String = id) {
        getPrefs(context).edit()
            .putString(KEY_APPLIED_LAYOUT_ID, id)
            .putString(KEY_APPLIED_LAYOUT_VERSION, version)
            .putString(KEY_APPLIED_LAYOUT_NAME, name)
            .putString(KEY_APPLIED_LAYOUT_FILES, files.joinToString("\n"))
            .apply()
    }

    fun clearAppliedLayout(context: Context) {
        getPrefs(context).edit()
            .remove(KEY_APPLIED_LAYOUT_ID)
            .remove(KEY_APPLIED_LAYOUT_VERSION)
            .remove(KEY_APPLIED_LAYOUT_NAME)
            .remove(KEY_APPLIED_LAYOUT_FILES)
            .apply()
    }

    // ── 应用更新：检测仓库与下载源 ──────────────────────────────

    private const val KEY_UPDATE_REPO_GITHUB = "update_repo_github"
    private const val KEY_UPDATE_REPO_GITEE = "update_repo_gitee"
    private const val KEY_UPDATE_PROXY = "update_proxy"
    private const val KEY_UPDATE_USE_PROXY = "update_use_proxy"

    /** 更新检测用的 GitHub 仓库（owner/repo），空表示用内置默认值。 */
    fun getUpdateGithubRepo(context: Context): String =
        getPrefs(context).getString(KEY_UPDATE_REPO_GITHUB, "") ?: ""

    fun setUpdateGithubRepo(context: Context, repo: String) {
        getPrefs(context).edit().putString(KEY_UPDATE_REPO_GITHUB, repo.trim()).apply()
    }

    /** 更新检测用的 Gitee 仓库（owner/repo），空表示不检测 Gitee。 */
    fun getUpdateGiteeRepo(context: Context): String =
        getPrefs(context).getString(KEY_UPDATE_REPO_GITEE, "") ?: ""

    fun setUpdateGiteeRepo(context: Context, repo: String) {
        getPrefs(context).edit().putString(KEY_UPDATE_REPO_GITEE, repo.trim()).apply()
    }

    /** 自定义 GitHub 加速代理前缀，空表示用内置列表。 */
    fun getUpdateProxy(context: Context): String =
        getPrefs(context).getString(KEY_UPDATE_PROXY, "") ?: ""

    fun setUpdateProxy(context: Context, proxy: String) {
        getPrefs(context).edit().putString(KEY_UPDATE_PROXY, proxy.trim()).apply()
    }

    // ── 智能纠错引擎：原版（Xime）或 Gboard 仿版 ────────────────

    private const val KEY_CORRECTION_ENGINE = "correction_engine"

    /**
     * 纠错引擎版本。
     * 0 = Xime 原版（单键偏移 + channel.onnx）
     * 1 = Gboard 仿版（高斯热区 + 邻键竞争）
     * 默认 Gboard 仿版；已保存的原版选择继续生效。
     */
    fun getCorrectionEngine(context: Context): Int =
        getPrefs(context).getInt(KEY_CORRECTION_ENGINE, 1)

    fun setCorrectionEngine(context: Context, engine: Int) {
        getPrefs(context).edit().putInt(KEY_CORRECTION_ENGINE, engine).apply()
    }

    private const val KEY_ASR_PROVIDER = "asr_provider"

    /** 是否默认启用代理下载。 */
    fun isUpdateUseProxy(context: Context): Boolean =
        getPrefs(context).getBoolean(KEY_UPDATE_USE_PROXY, false)

    fun setUpdateUseProxy(context: Context, enabled: Boolean) {
        getPrefs(context).edit().putBoolean(KEY_UPDATE_USE_PROXY, enabled).apply()
    }

    /** 解析有效代理前缀：用户自定义优先，否则用内置第一个。 */
    fun resolveUpdateProxy(context: Context): String {
        val custom = getUpdateProxy(context)
        return custom.ifBlank { "https://gh-proxy.org/" }
    }

    // ── 内置在线语音识别：服务商选择与模型（Key 由 AsrKeyStore 加密保存） ──

    /** 当前选中的内置在线识别服务商 id。 */
    fun getAsrProvider(context: Context): String =
        getPrefs(context).getString(KEY_ASR_PROVIDER, "") ?: ""

    fun setAsrProvider(context: Context, id: String) {
        getPrefs(context).edit().putString(KEY_ASR_PROVIDER, id.trim()).apply()
    }

    fun getAsrModel(context: Context, providerId: String): String =
        getPrefs(context).getString("asr_model_$providerId", "") ?: ""

    fun setAsrModel(context: Context, providerId: String, model: String) {
        getPrefs(context).edit().putString("asr_model_$providerId", model.trim()).apply()
    }

    /** 自定义 Base URL（自建反代 / 区域端点 / 国际站）。 */
    fun getAsrBaseUrl(context: Context, providerId: String): String =
        getPrefs(context).getString("asr_base_$providerId", "") ?: ""

    fun setAsrBaseUrl(context: Context, providerId: String, url: String) {
        getPrefs(context).edit().putString("asr_base_$providerId", url.trim()).apply()
    }

    /** 语言提示（auto / zh / en / …）；空串表示由服务端自动判断。 */
    fun getAsrLanguage(context: Context, providerId: String): String =
        getPrefs(context).getString("asr_lang_$providerId", "") ?: ""

    fun setAsrLanguage(context: Context, providerId: String, language: String) {
        getPrefs(context).edit().putString("asr_lang_$providerId", language.trim()).apply()
    }

    /** 未设置时使用预置路径，显式留空时直接使用 Base URL。 */
    fun getAsrEndpointPath(context: Context, providerId: String): String? =
        getPrefs(context).getString("asr_endpoint_$providerId", null)

    fun setAsrEndpointPath(context: Context, providerId: String, path: String) {
        getPrefs(context).edit().putString("asr_endpoint_$providerId", path.trim()).apply()
    }
}
