package com.kingzcheung.xime.settings

import android.content.Context
import com.kingzcheung.xime.util.FileLogger
import java.io.File

/**
 * 合并键方案的按需生成与落盘。
 *
 * 只生成用户当前要用的那几个（8 个基础方案 × 3 布局 × 2 排列 = 48 份，全铺开会白编几十份 prism、
 * 多占几百 MB）。文件写进 rime 目录后，[KeysConfigHelper] 在加载配置时会把它们登记到对应键面段。
 */
object GridSchemaInstaller {
    private const val TAG = "GridSchemaInstaller"

    /** 生成（或覆盖）一个派生方案文件；已是最新内容时跳过。返回是否真的写了文件。 */
    fun install(
        context: Context,
        baseId: String,
        layout: String,
        order: String,
    ): String? {
        // 异体键盘（14/17/18）只允许从内置基础方案派生：
        // 导入方案的结构（词库/棱镜/拼写规则）不可控，派生出来的方案往往编不出可用 prism。
        if (baseId !in GridSchemaGenerator.BASE_SCHEMA_IDS) {
            FileLogger.w(TAG, "install(" + baseId + "): 异体键盘只支持内置基础方案，已拒绝导入方案")
            return null
        }
        val rimeDir = SchemaManager.getRimeDir(context)
        installHintLua(context, rimeDir)
        val baseFile = File(rimeDir, baseId + ".schema.yaml")
        if (!baseFile.isFile) {
            FileLogger.w(TAG, "install(" + baseId + "): 基础方案不存在")
            return null
        }
        val targetId = GridSchemaGenerator.derivedId(baseId, layout, order)
        val groups = GridSchemaGenerator.groupsOf(layout, order)
        val text = GridSchemaGenerator.generate(
            baseText = baseFile.readText(),
            baseId = baseId,
            targetId = targetId,
            displayName = SchemaManager.getSchemaDisplayName(context, baseId).orEmpty().ifEmpty { baseId } +
                " · " + layout + " 键" +
                (if (order == KeyboardLayoutPreset.ORDER_ABCDE) " ABCDE" else ""),
            groups = groups,
        ) ?: run {
            FileLogger.w(TAG, "install(" + baseId + " -> " + targetId + "): 生成失败")
            return null
        }
        val target = File(rimeDir, targetId + ".schema.yaml")
        if (target.isFile && target.readText() == text) return targetId
        return runCatching {
            target.writeText(text)
            FileLogger.i(TAG, "installed " + target.name)
            targetId
        }.getOrElse { e ->
            FileLogger.e(TAG, "install(" + targetId + ") 写盘失败", e)
            null
        }
    }

    /**
     * 老 id 迁移：把随包的 pinyin_14jian 等换成派生的 rime_ice_14jian 等。
     *
     * 随包那 6 份方案已经删掉，老用户目录里的启用列表和当前方案还指着它们；
     * 这里一次性改写并补齐派生文件，避免方案凭空消失。
     */
    fun migrateLegacySchemas(context: Context): Int {
        var changed = 0
        val enabled = SchemaManager.getEnabledSchemas(context)
        val mapped = enabled.map { GridSchemaGenerator.legacyToDerived(it) ?: it }.distinct()
        if (mapped != enabled) {
            SchemaManager.setEnabledSchemas(context, mapped)
            changed++
            FileLogger.i(TAG, "migrated legacy grid schemas: " + (enabled - mapped.toSet()))
        }
        val current = SettingsPreferences.getCurrentSchema(context)
        GridSchemaGenerator.legacyToDerived(current)?.let {
            SettingsPreferences.setCurrentSchema(context, it)
            changed++
            FileLogger.i(TAG, "migrated current schema: " + current + " -> " + it)
        }
        if (changed > 0) installAll(context, mapped)
        return changed
    }

    /** 给一批派生 id 重新生成文件（不改变启用列表）。 */
    private fun installAll(context: Context, ids: List<String>) {
        for (id in ids) {
            if (!GridSchemaGenerator.isDerived(id)) continue
            val m = Regex("""_(14|17|18)jian(_abcde)?$""").find(id) ?: continue
            val order = if (m.groupValues[2].isNotEmpty()) KeyboardLayoutPreset.ORDER_ABCDE
            else KeyboardLayoutPreset.ORDER_QWERTY
            install(context, GridSchemaGenerator.baseOf(id), m.groupValues[1], order)
        }
    }

    /**
     * 启动时补齐：把已启用列表里的派生方案重新生成到磁盘。
     *
     * 旧版本会把这类"不在 assets 清单里的内置包文件"当残留删掉；即使删了，
     * 只要 schema_list 里还留着条目，下一次启动就应当把它们补回来，否则方案凭空消失。
     */
    fun restoreInstalled(context: Context): Int {
        val enabled = SchemaManager.getEnabledSchemas(context)
        // 当前方案可能不在启用列表里（配置被重置过）：派生方案至少要保住当前这一个
        val current = SettingsPreferences.getCurrentSchema(context)
        if (current !in GridSchemaGenerator.BASE_SCHEMA_IDS && GridSchemaGenerator.isDerived(current) && current !in enabled) {
            enable(context, current)
        }
        // 生成规则升级（如 17/18 键双拼补回 `;` 韵母键）：已有的派生文件必须重写一遍，
        // 否则老用户升级后跑的还是旧格式文件，问题照旧。install() 已做内容比对，
        // 规则没变时不改写、也不会触发多余的重部署。
        val storedFormat = SettingsPreferences.getGridSchemaFormatVersion(context)
        val upgradeFormat = storedFormat < SettingsPreferences.GRID_SCHEMA_FORMAT_VERSION

        var restored = 0
        for (id in (enabled + current).distinct()) {
            if (!GridSchemaGenerator.isDerived(id)) continue
            val m = Regex("""_(14|17|18)jian(_abcde)?$""").find(id) ?: continue
            val layout = m.groupValues[1]
            val order = if (m.groupValues[2].isNotEmpty()) KeyboardLayoutPreset.ORDER_ABCDE
            else KeyboardLayoutPreset.ORDER_QWERTY
            val base = GridSchemaGenerator.baseOf(id)
            val target = File(SchemaManager.getRimeDir(context), id + ".schema.yaml")
            val before = if (target.isFile) runCatching { target.readText() }.getOrNull() else null
            if (install(context, base, layout, order) != null) {
                restored++
                val after = if (target.isFile) runCatching { target.readText() }.getOrNull() else null
                // 内容确实变了：清部署标记，让 ensureDeployment 重编这些方案
                if (before != after) SettingsPreferences.setDeploymentHash(context, "")
            }
        }
        if (upgradeFormat) {
            // 未在启用列表里的历史派生文件同样重写，避免切回去时又踩旧格式
            rewriteOrphanDerived(context)
            SettingsPreferences.setGridSchemaFormatVersion(
                context, SettingsPreferences.GRID_SCHEMA_FORMAT_VERSION,
            )
            FileLogger.i(
                TAG,
                "grid schema format upgraded " + storedFormat + " -> " +
                    SettingsPreferences.GRID_SCHEMA_FORMAT_VERSION,
            )
        }
        if (restored > 0) FileLogger.i(TAG, "restored " + restored + " derived schema(s)")
        return restored
    }

    /** 目录里存在、但不在启用列表的历史派生方案：按当前规则重写（不启用）。 */
    private fun rewriteOrphanDerived(context: Context) {
        val rimeDir = SchemaManager.getRimeDir(context)
        val enabled = SchemaManager.getEnabledSchemas(context).toSet()
        val orphans = rimeDir.listFiles { f ->
            f.isFile && f.name.endsWith(".schema.yaml") &&
                GridSchemaGenerator.isDerived(f.name.removeSuffix(".schema.yaml"))
        } ?: return
        for (file in orphans) {
            val id = file.name.removeSuffix(".schema.yaml")
            if (id in enabled) continue
            val m = Regex("""_(14|17|18)jian(_abcde)?$""").find(id) ?: continue
            val order = if (m.groupValues[2].isNotEmpty()) KeyboardLayoutPreset.ORDER_ABCDE
            else KeyboardLayoutPreset.ORDER_QWERTY
            val before = runCatching { file.readText() }.getOrNull()
            install(context, GridSchemaGenerator.baseOf(id), m.groupValues[1], order)
            val after = runCatching { file.readText() }.getOrNull()
            if (before != after) SettingsPreferences.setDeploymentHash(context, "")
        }
    }

    /** 落盘拼音提示滤镜与读音数据模块（librime-lua 会从 lua/ 里 require 数据模块）。 */
    private fun installHintLua(context: Context, rimeDir: File) {
        copyAsset(context, "grid_hint/grid_hint.lua", File(rimeDir, "lua/grid_hint.lua"))
        copyAsset(context, "grid_hint/grid_pinyin.lua", File(rimeDir, "lua/grid_pinyin.lua"))
    }

    private fun copyAsset(context: Context, asset: String, target: File) {
        val bytes = runCatching { context.assets.open(asset).use { it.readBytes() } }.getOrNull() ?: return
        if (target.isFile && runCatching { target.readBytes().contentEquals(bytes) }.getOrDefault(false)) return
        runCatching {
            target.parentFile?.mkdirs()
            target.writeBytes(bytes)
        }
    }

    /**
     * 换方案时清理上一套：移出启用列表，并删掉它的编译产物（prism/table/reverse）。
     *
     * schema 文件本身留着（3KB，切回来可以直接重新编译），只删占空间的编译结果。
     */
    fun retireScheme(context: Context, schemaId: String): Boolean {
        if (schemaId.isBlank()) return false
        var changed = false
        val enabled = SchemaManager.getEnabledSchemas(context)
        if (schemaId in enabled) {
            SchemaManager.setEnabledSchemas(context, enabled.filterNot { it == schemaId })
            changed = true
        }
        val buildDir = File(SchemaManager.getRimeDir(context), "build")
        val files = buildDir.listFiles { f -> f.isFile && f.name.startsWith(schemaId + ".") } ?: emptyArray()
        for (f in files) {
            if (f.delete()) changed = true
        }
        if (changed) FileLogger.i(TAG, "retired scheme " + schemaId)
        return changed
    }

    /**
     * 彻底删除一套派生键盘：移出启用列表，并删掉 schema 文件与全部编译产物。
     *
     * 部署保留最近三次，更早的走这里清掉；未被启用的派生键盘在清理编译缓存时也走这里。
     */
    fun purgeScheme(context: Context, schemaId: String): Boolean {
        if (schemaId.isBlank() || schemaId == SettingsPreferences.getCurrentSchema(context)) return false
        retireScheme(context, schemaId)
        val rimeDir = SchemaManager.getRimeDir(context)
        var removed = false
        for (name in listOf(schemaId + ".schema.yaml", schemaId + ".custom.yaml")) {
            val f = File(rimeDir, name)
            if (f.isFile && f.delete()) removed = true
        }
        if (removed) FileLogger.i(TAG, "purged scheme " + schemaId)
        return removed
    }

    /** 把派生方案登记进启用列表（没有变化时原样返回）。 */
    fun enable(context: Context, targetId: String): Boolean {
        val enabled = SchemaManager.getEnabledSchemas(context)
        if (targetId in enabled) return false
        SchemaManager.setEnabledSchemas(context, enabled + targetId)
        return true
    }

    /**
     * 把当前方案换成"同一基础方案的合并键版本"；返回目标 id 或 null。
     *
     * baseId 由调用方给出（当前方案 strip 掉派生后缀），不在内置八个基础方案里时回退到 rime_ice。
     */
    fun installAndEnable(
        context: Context,
        baseSchemeId: String,
        layout: String,
        order: String,
    ): String? {
        val base = baseSchemeId.takeIf { it in GridSchemaGenerator.BASE_SCHEMA_IDS } ?: "rime_ice"
        val target = install(context, base, layout, order) ?: return null
        enable(context, target)
        return target
    }
}