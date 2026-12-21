package com.kingzcheung.xime.rime

import com.kingzcheung.xime.util.FileLogger
import android.content.Context
import android.util.Log
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.settings.BuiltinPackages
import com.kingzcheung.xime.settings.BuiltinSeedState
import com.kingzcheung.xime.settings.PersonalDictManager
import com.kingzcheung.xime.settings.OwnerPruneMigration
import com.kingzcheung.xime.settings.RimeSharedFiles
import com.kingzcheung.xime.settings.SchemaManifestManager
import com.kingzcheung.xime.settings.MarketVersionStore
import com.kingzcheung.xime.settings.RimeDependencyResolver
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SharedPresetOverrides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object RimeConfigHelper {
    private const val TAG = "RimeConfigHelper"
    private const val ASSETS_RIME_DIR = "rime"
    /** 内置 OpenCC 简繁转换数据目录（相对 assets）。 */
    private const val ASSETS_OPENCC_DIR = "rime/opencc"
    /** librime 查找 OpenCC 配置的目录名（相对 rime 数据目录）。 */
    private const val RIME_OPENCC_DIR = "opencc"

    /** OpenCC 数据里需要落盘的扩展名：转换配置(json) + 词典(txt/ocd2)。 */
    private val OPENCC_ASSET_EXTS = setOf("json", "txt", "ocd2")


    /** app 固定的 default.custom.yaml 模板（assets 根，与 xime.yaml 并列，不随 submodule 分发）。 */
    private const val ASSETS_DEFAULT_CUSTOM = "default.custom.yaml"
    private const val BUFFER_SIZE = 8192

    /** 市场索引中随 app 发布的内置默认方案集条目 id（见 rimes/index.yaml 的 `builtin`）。 */
    private const val BUILTIN_MARKET_ID = "builtin"
    /** 随 app 发布的默认方案集版本：对应 kingzcheung/rime-wubi 官方 2.2.2 标签。 */
    internal const val BUILTIN_PACKAGE_VERSION = "2.2.2"

    /** 部署互斥：Application 预初始化与输入法服务初始化可能并发触发部署，串行化避免重复/并发全量编译。 */
    private val deploymentLock = Any()
    
    /** 默认用户词库名：没有显式选择时所有方案共用这一本（沿用 rime_ice，保留全拼已积累的词）。 */
    internal const val UNIFIED_USER_DICT_NAME = "rime_ice"

    /**
     * 把「当前记录词库」补丁写进一份 custom.yaml 文本。
     *
     * - 已有 translator/user_dict 且值相同：返回 null（无需改动）；
     * - 已有但值不同：就地替换（切换记录词库）；
     * - 没有：追加到 patch 块末尾（没有 patch 块就新建）。
     */
    internal fun applyUnifiedUserDictPatch(text: String, name: String): String? {
        val keyRegex = Regex("""(?m)^(\s*"?translator/user_dict"?\s*:\s*)([^\s#]+)""")
        val found = keyRegex.find(text)
        if (found != null) {
            if (found.groupValues[2] == name) return null
            return text.substring(0, found.range.first) +
                found.groupValues[1] + name +
                text.substring(found.range.last + 1)
        }
        val patchLine = "  \"translator/user_dict\": " + name
        if (text.isBlank()) return "patch:\n" + patchLine + "\n"
        val lines = text.lines().toMutableList()
        if (lines.isNotEmpty() && lines.last().isEmpty()) lines.removeAt(lines.lastIndex)
        val patchIdx = lines.indexOfFirst { it.trimEnd() == "patch:" }
        if (patchIdx < 0) {
            lines += ""
            lines += "patch:"
            lines += patchLine
        } else {
            var end = patchIdx + 1
            var i = patchIdx + 1
            while (i < lines.size) {
                val line = lines[i]
                if (line.isBlank()) { i++; continue }
                if (line.startsWith(" ") || line.startsWith("\t")) { end = i + 1; i++; continue }
                break
            }
            lines.add(end, patchLine)
        }
        return lines.joinToString("\n") + "\n"
    }

    /**
     * 把指定词库写成所有方案的 translator/user_dict（**所有** disk 上的方案，含未启用的）。
     *
     * 返回实际改动的方案文件数；调用方据此决定是否重置部署 hash。
     */
    internal fun unifyUserDictTo(context: Context, name: String): Int {
        val rimeDir = SchemaManager.getRimeDir(context)
        val schemas = rimeDir.listFiles { f -> f.isFile && f.name.endsWith(".schema.yaml") } ?: return 0
        var changed = 0
        for (schemaFile in schemas) {
            val id = schemaFile.name.removeSuffix(".schema.yaml")
            val custom = File(rimeDir, id + ".custom.yaml")
            val text = if (custom.isFile) runCatching { custom.readText() }.getOrDefault("") else ""
            val updated = applyUnifiedUserDictPatch(text, name) ?: continue
            runCatching {
                custom.parentFile?.mkdirs()
                writeTextIfChanged(custom, updated)
                changed++
            }.onFailure { FileLogger.w(TAG, "unify user dict patch failed for " + id + ": " + it.message) }
        }
        if (changed > 0) FileLogger.i(TAG, "unified user dict -> " + name + ": " + changed + " schema(s)")
        return changed
    }

    /**
     * 初始化合并（BRO-482）：冷启动时 Application 预初始化和输入法服务几乎同时调
     * [initializeRimeDataAsync]，两份一起改 rime 目录会互相踩（default.yaml 刚覆盖还没打补丁
     * 就被拿去算 hash → 每次冷启动都跑增量维护；还出现过误删雾凇文件、写坏 default.custom.yaml）。
     * 现在后到的等先到的做完、直接用它的结果；之后新来的调用照常重新跑。
     */
    internal val initFlight = SingleFlight<Pair<String, String>>()

    suspend fun initializeRimeDataAsync(context: Context): Pair<String, String> =
        initFlight.run(onJoin = { Log.i(TAG, "initializeRimeDataAsync: joined in-flight init") }) {
            doInitializeRimeData(context)
        }

    private suspend fun doInitializeRimeData(context: Context): Pair<String, String> {
        val rimeDir = SchemaManager.getRimeDir(context)
        
        // 迁移旧目录结构 (rime/shared/ + rime/user/) → 单一 rime/ 目录
        migrateOldStructure(context, rimeDir)
        
        // 迁移旧版 market 目录（rime/market/ → market/）
        migrateOldMarketDir(context)
        
        if (!rimeDir.exists()) {
            rimeDir.mkdirs()
        }
        
        SchemaManifestManager.initializeSchemas(context) { copyAssetsToRimeDir(context, rimeDir) }
        // BRO-503：资源复制完了，从这里起读启用方案才允许落盘（之前只给临时结果）
        SchemaManager.resourcesReady = true
        // 清理已安装方案的源包（历史版本安装后遗留的 market/*.zip，实测单包可达 40MB+）
        SchemaManager.cleanupInstalledArchives(context)
        // F1: assets 会用内置 default.yaml 覆盖，这里把启用方案重新写回 schema_list
        SchemaManager.applyEnabledSchemasToDefaultYaml(context)
        // 为所有启用方案打个人词库补丁
        PersonalDictManager.ensureSchemaPacks(context)
        // 方案包自带的 custom/ 补丁补到根目录（否则简拼等 speller 规则不生效）
        SchemaManager.seedCustomPatches(context)
        // 方案引用了不存在的语法模型时，librime 会在 octagram 初始化阶段卡死
        // （表现为加载方案后闪退/无响应，随后所有按键"吞拼音"）。部署前先自愈。
        // 注意顺序：必须在 assets 覆盖/补建之后再执行，否则会把自己写的补丁冲掉。
        neutraliseMissingGrammars(context)
        // 不再在初始化阶段删 build：build 是否重建统一由 ensureDeployment()
        // 按增量优先策略决定，避免配置变化即全量重编译（60MB 词库持锁 30s+）。

        return Pair(rimeDir.absolutePath, rimeDir.absolutePath)
    }

    /**
     * 统一部署入口（进程内互斥）：
     * - 部署 hash 一致 → build 已是最新，对齐 deploymentDone 标记，跳过编译；
     * - hash 缺失/不一致 → 优先增量维护（librime 按文件时间戳只编译变更），
     *   仅当 build 缺失/为空或增量失败时才清空全量编译。
     *
     * 必须由调用方保证 engine 已 initialize（deploy() 未初始化时返回 false）。
     * 该入口被 Application 预初始化与输入法服务共享，配合 deploymentLock
     * 避免两者并发触发两次全量编译。
     */
    fun ensureDeployment(context: Context, alwaysMaintain: Boolean = false): Boolean {
        synchronized(deploymentLock) {
            // 外部编辑器保存 YAML 可能写入 UTF-8 BOM，librime 不跳过 BOM，
            // 整份配置会解析失败（部署后无产物、打字无候选），部署前统一清掉。
            val bomFixed = stripBomFromUserYaml(File(context.filesDir, "rime"))
            if (bomFixed > 0) {
                FileLogger.w(TAG, "Stripped UTF-8 BOM from $bomFixed yaml file(s) before deploy")
            }
            // 解析不出 schema_id 的方案文件必定编译不出产物，提前记日志便于排查
            // 「导入的方案不可用」；不阻断部署，避免误伤语法特殊但可用的方案。
            val broken = SchemaManager.findBrokenSchemaFiles(File(context.filesDir, "rime"))
            if (broken.isNotEmpty()) {
                FileLogger.w(TAG, "Unparsable schema file(s): " + broken.joinToString())
            }
            // 升级后强制重新校验一次：assets 可能覆盖了方案文件，而部署 hash 只看文件
            // 内容，若覆盖后内容恰好一致（或增量没触发）就会沿用旧产物，用户表现为
            // 「更新完方案要重新部署」。不清 build，仍走增量维护，避免每次升级全量重编。
            val appVersion = appVersionCode(context)
            val versionUpgraded = appVersion > 0 &&
                SettingsPreferences.getDeployedVersionCode(context) != appVersion
            if (versionUpgraded) {
                FileLogger.i(TAG, "App updated to $appVersion, forcing deployment check")
                SettingsPreferences.setDeploymentHash(context, "")
            }
            // 刚补回基础文件：旧 hash 与产物已不可信，强制重编
            if (ensureBuiltinBaseFiles(context) > 0) SettingsPreferences.setDeploymentHash(context, "")
            // assets 补建可能把用户 schema 覆盖回内置版本，这里再自愈一次才算真正生效
            val healed = neutraliseMissingGrammars(context)
            if (healed > 0) SettingsPreferences.setDeploymentHash(context, "")
            // 用户词库统一记录为一本：给每个已启用方案补 translator/user_dict（已有配置不动）
            val activeBook = SettingsPreferences.getUserDictActive(context)
            if (unifyUserDictTo(context, activeBook) > 0) SettingsPreferences.setDeploymentHash(context, "")
            // 全局模型可能早于这些方案启用；补齐配置后再计算 hash，不能因旧版本标记跳过。
            val gramFailures = com.kingzcheung.xime.settings.GramActivation.syncConfigured(context)
            if (gramFailures > 0) FileLogger.w(TAG, "Grammar patch sync failed for $gramFailures schema(s)")
            val currentHash = computeDeploymentHash(context)
            // 产物也要齐全才算部署完成：只看 hash 会把「部分方案没编译出来」当成已部署永久跳过
            val missingBefore = missingCompiledSchemas(context)
            if (!alwaysMaintain &&
                currentHash.isNotEmpty() &&
                currentHash == SettingsPreferences.getDeploymentHash(context) &&
                missingBefore.isEmpty()
            ) {
                SettingsPreferences.setDeploymentDone(context, true)
                // 老版本升级上来的用户 build 里可能残留未启用方案的产物，这里补一次清理
                pruneUnusedSchemaArtifacts(context)
                if (appVersion > 0) SettingsPreferences.setDeployedVersionCode(context, appVersion)
                return true
            }
            if (missingBefore.isNotEmpty()) {
                FileLogger.w(TAG, "Missing build artifacts for enabled schemas: " + missingBefore.joinToString())
            }
            Log.i(TAG, "Deployment hash mismatch or missing")
            val buildDir = File(context.filesDir, "rime/build")
            val buildExists = buildDir.exists() && buildDir.listFiles()?.isNotEmpty() == true
            val engine = RimeEngine.getInstance()
            val deployed: Boolean
            if (buildExists) {
                // build 已就位但配置有变化：增量维护，只编译变更的 schema/dict，
                // 避免 custom.yaml 补丁等小幅改动触发 60MB 词库全量重编译（持锁 30s+）。
                Log.i(TAG, "Build exists, running incremental maintenance")
                if (engine.deployIncremental()) {
                    deployed = true
                } else {
                    FileLogger.w(TAG, "Incremental maintenance failed, falling back to full deploy")
                    buildDir.deleteRecursively()
                    buildDir.mkdirs()
                    deployed = engine.deploy()
                }
            } else {
                Log.i(TAG, "Build directory missing or empty, running full deploy")
                buildDir.mkdirs()
                deployed = engine.deploy()
            }
            if (!deployed) return false
            // 部署完成但仍有方案没产物（YAML 错误、依赖缺失等）：强制清空重建一次，
            // 否则「部署成功」会把导入的方案永久停在不可用状态。
            var stillMissing = missingCompiledSchemas(context)
            if (stillMissing.isNotEmpty()) {
                FileLogger.w(
                    TAG,
                    "Still missing after maintenance, forcing full rebuild: " + stillMissing.joinToString(),
                )
                buildDir.deleteRecursively()
                buildDir.mkdirs()
                engine.deploy()
                stillMissing = missingCompiledSchemas(context)
            }
            pruneUnusedSchemaArtifacts(context)
            storeDeploymentHash(context)
            SettingsPreferences.setDeploymentDone(context, stillMissing.isEmpty())
            // 部署成功才记录版本：失败时下次启动会再试一次，不需要用户手动部署
            if (appVersion > 0 && stillMissing.isEmpty()) {
                SettingsPreferences.setDeployedVersionCode(context, appVersion)
            }
            if (stillMissing.isNotEmpty()) {
                FileLogger.e(
                    TAG,
                    "Deployment finished but schemas are not compiled: " + stillMissing.joinToString(),
                )
                return false
            }
            return true
        }
    }
    
    /**
     * 清理**未启用**方案的编译产物。
     *
     * librime 部署会编译数据目录里所有 `*.schema.yaml`，与 `schema_list`（启用方案）无关，
     * 因此未启用方案的 table/prism/reverse.bin 会一直占空间（实测可达 30MB 以上）。
     *
     * 判定规则刻意保守：只删「不在启用列表」**且**「没有被任何启用方案的 yaml 提到」的
     * 方案产物——后者能覆盖 `dictionary:` / `prism:` / reverse_lookup 等隐式依赖
     * （例如 pinyin_simp 依赖 stroke、rime_frost 依赖 melt_eng，这些都不会被删）。
     * 产物只是缓存，日后启用该方案时增量部署会自动重建。
     */
    /**
     * 方案 `grammar/language` 指向的 `.gram` 不存在时，librime 的 octagram 初始化会卡住，
     * 用户侧表现为「加载万象拼音闪退 / 卡死」，之后按键全部吞掉（编码在涨但不出候选）。
     *
     * 这里在部署前把这类失效引用临时停用：保留原行（注释掉 language），并把 grammar 段
     * 改名成 grammar_disabled，等模型导入后重新部署即可恢复。
     *
     * @return 被临时停用的方案数。
     */
    fun neutraliseMissingGrammars(context: Context): Int {
        val rimeDir = SchemaManager.getRimeDir(context)
        val gramNames = rimeDir.listFiles { f -> f.isFile && f.name.endsWith(".gram", ignoreCase = true) }
            ?.map { f -> f.name.removeSuffix(".gram").removeSuffix(".GRAM") }
            ?.toSet()
            ?: emptySet()
        var touched = 0
        val schemaFiles = rimeDir.listFiles { f -> f.isFile && f.name.endsWith(".schema.yaml") } ?: return 0
        for (schemaFile in schemaFiles) {
            val text = try { schemaFile.readText() } catch (_: Exception) { continue }
            if (!text.contains("grammar:")) continue
            val grammarBlock = text.substringAfter("grammar:", "")
            val language = Regex("(?m)^\\s*language:\\s*(\\S+)\\s*$")
                .find(grammarBlock)?.groupValues?.getOrNull(1)
                ?.trim('\'', '"') ?: continue
            if (language in gramNames) continue
            val patched = text.lines().joinToString("\n") { line ->
                when {
                    line.trimStart().startsWith("grammar:") -> line.replace("grammar:", "grammar_disabled:")
                    line.trimStart().startsWith("language:") && line.contains(language) -> "# " + line
                    else -> line
                }
            }
            if (patched == text) continue
            try {
                writeTextIfChanged(schemaFile, patched)
                touched++
                Log.w(TAG, "grammar model '" + language + "' missing, disabled in " + schemaFile.name)
            } catch (e: Exception) {
                Log.e(TAG, "failed to disable missing grammar in " + schemaFile.name, e)
            }
        }
        return touched
    }

    /** 用户配置 BOM 扫描上限：词典等大文件不参与（体积大且不应被编辑器改写）。 */
    private const val BOM_SCAN_MAX_BYTES = 4L * 1024 * 1024

    /**
     * 去掉用户 YAML 的 UTF-8 BOM，返回实际改写的文件数。
     *
     * 文件管理器/记事本类编辑器保存时可能写入 BOM；librime 的 YAML 解析不跳过 BOM，
     * 整份配置会解析失败，表现正是「导入的方案不可用」：部署看起来成功，但方案没有
     * 编译产物，打字没有候选。幂等：无 BOM 不写盘；跳过 `*.dict.yaml` 与超大文件。
     */
    internal fun stripBomFromUserYaml(rimeDir: File): Int {
        if (!rimeDir.isDirectory) return 0
        var fixed = 0
        rimeDir.listFiles()?.forEach { file ->
            if (!file.isFile || !file.name.endsWith(".yaml")) return@forEach
            if (file.name.endsWith(".dict.yaml") || file.length() > BOM_SCAN_MAX_BYTES) return@forEach
            runCatching {
                val bytes = file.readBytes()
                if (bytes.size >= 3 &&
                    bytes[0] == 0xEF.toByte() &&
                    bytes[1] == 0xBB.toByte() &&
                    bytes[2] == 0xBF.toByte()
                ) {
                    file.writeBytes(bytes.copyOfRange(3, bytes.size))
                    fixed++
                }
            }.onFailure { FileLogger.w(TAG, "strip BOM failed: " + file.name, it) }
        }
        return fixed
    }

    /**
     * 已启用但缺少编译产物的方案 id。
     *
     * librime 部署失败只写日志、部署任务本身仍返回成功；宿主若不自行校验，
     * 「部署完成」会掩盖方案未编译（导入的方案因此表现为「不可用」）。
     */
    fun missingCompiledSchemas(context: Context): List<String> {
        val rimeDir = File(context.filesDir, "rime")
        // 只看源码还在的启用方案：源码已卸载的残留项重编也补不出产物
        val enabled = SchemaManager.getEnabledSchemas(context)
            .filter { File(rimeDir, "$it.schema.yaml").isFile }
        return missingCompiledSchemas(enabled, File(rimeDir, "build"))
    }

    /** 纯文件校验（可单测）：启用方案是否都有至少一个编译产物。 */
    internal fun missingCompiledSchemas(enabled: List<String>, buildDir: File): List<String> =
        enabled.filter { schemaId ->
            !File(buildDir, "$schemaId.prism.bin").isFile &&
                !File(buildDir, "$schemaId.schema.yaml").isFile
        }

    fun pruneUnusedSchemaArtifacts(context: Context) {
        val rimeDir = SchemaManager.getRimeDir(context)
        val buildDir = File(rimeDir, "build")
        if (!buildDir.isDirectory) return
        val enabled = SchemaManager.getEnabledSchemas(context).toSet()
        if (enabled.isEmpty()) return
        // 每次都扫描：librime 部署会编译数据目录里的**所有** schema.yaml，
        // 未启用方案的产物会在每次部署后重新出现；旧的 stamp 短路正是残留累积的原因。
        // 扫描成本只是读几份 schema.yaml（<100KB），不值得用 stamp 省。
        runCatching { File(rimeDir, ".prune_stamp").delete() }

        val enabledText = buildString {
            for (id in enabled) {
                val f = File(rimeDir, "$id.schema.yaml")
                if (f.isFile) runCatching { append(f.readText()) }
            }
        }
        val stale = rimeDir.listFiles { f -> f.isFile && f.name.endsWith(".schema.yaml") }
            ?.map { it.name.removeSuffix(".schema.yaml") }
            ?.filter { it !in enabled && !enabledText.contains(it) }
            .orEmpty()
        val dictionaryIds = rimeDir.listFiles { f -> f.isFile && f.name.endsWith(".dict.yaml") }
            ?.map { it.name.removeSuffix(".dict.yaml") }?.toSet() ?: emptySet()
        val buildNames = buildDir.listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()
        val staleDictionaryArtifacts = SchemaManager.unusedDictionaryArtifacts(
            buildNames, dictionaryIds, enabled, enabledText,
        ).toSet()
        var freed = 0L
        var removed = 0
        for (name in stale) {
            buildDir.listFiles { f -> f.isFile && SchemaManager.compiledSchemaId(f.name) == name }?.forEach { f ->
                val len = f.length()
                if (f.delete()) {
                    freed += len
                    removed++
                }
            }
        }
        for (name in staleDictionaryArtifacts) {
            val f = File(buildDir, name)
            val len = f.length()
            if (f.delete()) {
                freed += len
                removed++
            }
        }
        if (removed > 0) {
            Log.i(
                TAG,
                "Pruned $removed unused schema artifacts, freed ${freed / 1024}KB, " +
                    "enabled=${enabled.sorted()}"
            )
        }
    }

    fun initializeRimeData(context: Context): Pair<String, String> =
        runBlocking { initializeRimeDataAsync(context) }

    fun storeDeploymentHash(context: Context) {
        val hash = computeDeploymentHash(context)
        if (hash.isNotEmpty()) {
            SettingsPreferences.setDeploymentHash(context, hash)
        }
    }

    /**
     * 部署产物完整性检查（半成品检测）：librime 的 table/prism 产物文件头是固定
     * magic（"Rime::Table/" / "Rime::Prism/"，Metadata.format 位于文件偏移 0）。
     * 部署进行中进程被杀会留下空文件或截断的半成品——其 mtime 比源文件新，
     * librime 增量维护会视为"已是最新"而跳过重编，导致该方案查询永远零命中
     * （症状：九键方案切换正常、按键进 buffer，但候选恒空、候选栏恒 IDLE）。
     */
    internal fun isBrokenBuildArtifact(file: File): Boolean {
        val expectedMagic = when {
            file.name.endsWith(".prism.bin") -> "Rime::Prism/"
            file.name.endsWith(".table.bin") -> "Rime::Table/"
            // 未知类型（如 reverse.bin、日志）不判损坏，避免误删触发部署循环
            else -> return false
        }
        if (!file.isFile || file.length() == 0L) return true
        if (file.length() < expectedMagic.length) return true
        return try {
            java.io.FileInputStream(file).use { input ->
                val head = ByteArray(expectedMagic.length)
                var read = 0
                while (read < head.size) {
                    val n = input.read(head, read, head.size - read)
                    if (n < 0) return true
                    read += n
                }
                !String(head, Charsets.US_ASCII).startsWith(expectedMagic)
            }
        } catch (_: IOException) {
            // 读不了不臆断损坏，交由 librime 运行时自检兜底
            false
        }
    }

    fun isDeploymentComplete(context: Context): Boolean {
        val rimeDir = SchemaManager.getRimeDir(context)
        val buildDir = File(rimeDir, "build")
        if (!buildDir.exists()) return false

        val enabledSchemas = SchemaManager.getEnabledSchemas(context)
        if (enabledSchemas.isEmpty()) return false

        // 损坏产物统一扫描：*.prism.bin / *.table.bin 存在但 magic 不对（部署中断
        // 半成品）→ 删除并判定未完成。产物被删除后 librime 增量维护才会重建它；
        // 同时清 stored hash，避免 ensureDeployment 因 hash 一致而短路跳过重建。
        // 词典产物按 dictionary 名生成，可能与 schemaId 不同名（如 t9_pinyin 用
        // pinyin_simp 词典），故扫描整个 build 目录而非按方案枚举。
        buildDir.listFiles()?.forEach { artifact ->
            if (artifact.isFile && isBrokenBuildArtifact(artifact)) {
                artifact.delete()
                SettingsPreferences.setDeploymentHash(context, "")
                FileLogger.w(TAG, "Broken build artifact removed: ${artifact.name}")
                return false
            }
        }

        if (missingCompiledSchemas(enabledSchemas, buildDir).isNotEmpty()) return false

        val currentHash = computeDeploymentHash(context)
        if (currentHash.isEmpty()) return false

        val storedHash = SettingsPreferences.getDeploymentHash(context)
        if (storedHash.isEmpty()) return false

        if (currentHash != storedHash) {
            return false
        }

        return true
    }

    private fun fileUpdateDigest(digest: java.security.MessageDigest, file: File) {
        if (!file.exists()) return
        java.io.FileInputStream(file).use { input ->
            java.security.DigestInputStream(input, digest).use { dis ->
                val buffer = ByteArray(8192)
                while (dis.read(buffer) != -1) { }
            }
        }
    }

    /** 当前 APK 的 versionCode；取不到时返回 0（不参与升级判定）。 */
    private fun appVersionCode(context: Context): Int = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode.toInt()
    }.getOrDefault(0)

    private fun computeDeploymentHash(context: Context): String {
        val rimeDir = SchemaManager.getRimeDir(context)
        val digest = java.security.MessageDigest.getInstance("SHA-256")

        val enabledSchemas = SchemaManager.getEnabledSchemas(context)
        for (schemaId in enabledSchemas.sorted()) {
            val schemaFile = File(rimeDir, "$schemaId.schema.yaml")
            if (schemaFile.exists()) {
                digest.update(schemaId.toByteArray())
                fileUpdateDigest(digest, schemaFile)
            }
            val customFile = File(rimeDir, "$schemaId.custom.yaml")
            if (customFile.exists()) {
                fileUpdateDigest(digest, customFile)
            }
            // merged dict 由 app 生成、librime 实际编译，计入 hash 以便其变更（如转发器展开修复）触发重编译
            val mergedDictFile = File(rimeDir, "${schemaId}_merged.dict.yaml")
            if (mergedDictFile.exists()) {
                digest.update("${schemaId}_merged".toByteArray())
                fileUpdateDigest(digest, mergedDictFile)
            }
        }

        // 所有词典文件（内置词典与个人词库）纳入 hash：
        // 否则词典新增/变更（如 pinyin_simp.dict.yaml）不会改变 hash，
        // build 目录不重建、不重新部署，导致 table.bin 缺失（运行时反复报错）。
        rimeDir.walkTopDown()
            .onEnter { it == rimeDir || !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && it.name.endsWith(".dict.yaml") }
            .sortedBy { it.relativeTo(rimeDir).path }
            .forEach { dictFile ->
                val relative = dictFile.relativeTo(rimeDir).path.replace(File.separatorChar, '/')
                digest.update(relative.toByteArray())
                fileUpdateDigest(digest, dictFile)
            }

        val defaultYaml = File(rimeDir, "default.yaml")
        if (defaultYaml.exists()) {
            digest.update("default".toByteArray())
            fileUpdateDigest(digest, defaultYaml)
        }

        // default.custom.yaml 变化（patch 基线修补/方案列表启停）也要触发重部署：
        // librime 编译各方案时经 DefaultConfigPlugin include default 的 menu 等节，
        // 且其 __build_info/timestamps 记录了 default.custom.yaml 的 mtime，
        // hash 失配 → 增量维护 → 各方案配置重编 → 新 page_size 编入产物全局生效。
        val defaultCustomYaml = File(rimeDir, "default.custom.yaml")
        if (defaultCustomYaml.exists()) {
            digest.update("default.custom".toByteArray())
            fileUpdateDigest(digest, defaultCustomYaml)
        }

        // 方案普遍 __include: symbols:/，其变化也要触发重编
        val symbolsYaml = File(rimeDir, "symbols.yaml")
        if (symbolsYaml.exists()) {
            digest.update("symbols".toByteArray())
            fileUpdateDigest(digest, symbolsYaml)
        }

        return digest.digest().joinToString("") { String.format("%02x", it) }
    }


    /**
     * 补齐内置 OpenCC 简繁转换数据。
     *
     * librime 的 simplifier 按 `<user_data_dir>/opencc/<config>` 查找转换配置，
     * 缺目录时「简入繁出」（s2t / s2hk / s2tw 等）不生效，日志报
     * `opencc config not found: s2t.json`。已经装过第三方方案的用户走增量路径时
     * 不会触发全量资产复制，因此这里单独补齐。
     *
     * 只补缺失文件，不覆盖用户自有数据（方案包可能自带更新的词典）；
     * 我们的资产是文本词典（`*.txt` + `*.json`），因此按扩展名白名单放行而非只认 ocd2。
     *
     * @return 本次补齐的文件数。
     */
    internal fun ensureOpenccAssets(context: Context, rimeDir: File): Int {
        val names = try {
            context.assets.list(ASSETS_OPENCC_DIR)
        } catch (e: IOException) {
            FileLogger.e(TAG, "Failed to list opencc assets", e)
            null
        } ?: return 0

        val targetDir = File(rimeDir, RIME_OPENCC_DIR)
        var copied = 0
        for (name in names) {
            // 只落转换配置与词典；说明文件（LICENSE 等）不写进 rime 数据目录
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in OPENCC_ASSET_EXTS) continue
            val target = File(targetDir, name)
            if (target.isFile && target.length() > 0L) continue
            try {
                target.parentFile?.mkdirs()
                context.assets.open("$ASSETS_OPENCC_DIR/$name").use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                copied++
            } catch (e: IOException) {
                FileLogger.e(TAG, "Failed to copy opencc asset: $name", e)
            }
        }
        if (copied > 0) FileLogger.i(TAG, "Restored $copied builtin opencc file(s)")
        return copied
    }

    private fun copyAssetsToRimeDir(context: Context, targetDir: File): Boolean {
        // 判断 rime/ 是否已部署过任何方案（存在任意 <name>.schema.yaml）。
        // 全新安装时 rime/ 为空 → 全量复制内置默认方案与系统文件，保证开箱即用。
        // 一旦已部署过方案（内置旧版或从市场安装的第三方方案），app 更新时
        // 一律不再用内置 assets 覆盖，避免覆盖第三方同名文件造成污染；
        // 需要更新的方案统一走方案市场。此判定不依赖具体方案 id/文件名，天然鲁棒。
        val alreadyHasSchemas = targetDir.listFiles()
            ?.any { it.isFile && it.name.endsWith(".schema.yaml") } == true
        // 有内置包被卸载时也走增量路径，避免全量复制把已卸载的包灌回来。
        // 清理后可能只剩用户补丁，仍按增量路径保留它。
        if (alreadyHasSchemas || File(targetDir, ASSETS_DEFAULT_CUSTOM).isFile || BuiltinSeedState.isDisabled(context)) {
            // 旧版并发初始化写坏的 default.custom.yaml 先修回来，后面按修好的启用列表写 default.yaml
            repairBrokenDefaultCustom(context, targetDir)
            // 增量路径不会全量复制资产，opencc 简繁数据要单独补齐
            // （不是编译输入，但会话懒加载，缺了「简入繁出」就不生效）
            ensureOpenccAssets(context, targetDir)
            // 仅兜底确保 default.yaml 存在（librime 入口必需），缺失时补一份，不覆盖已有。
            ensureDefaultYaml(context, targetDir)
            // 默认方案强制更新（维护者决策）：默认方案随 app 发布、由维护者统一
            // 维护，升级时以 assets 为准覆盖用户目录残留（治老版本升级残留废弃
            // 配置——如引用已废弃 t9_translator 的旧 t9_pinyin 方案导致九键零候选）。
            // 仅覆盖 assets 清单内的文件（内容比对，不同才写），清单外的第三方
            // 方案一律跳过不处理。覆盖后文件内容变化使部署 hash 失配，后续
            // ensureDeployment 按增量优先策略只重编受影响方案。
            val updated = updateBuiltinAssets(context, targetDir)
            if (updated > 0) {
                Log.i(TAG, "Updated $updated builtin asset file(s)")
            }
            // 内置方案被下架时（例如移除 pinyin_simp 全拼方案），旧设备上的
            // .schema.yaml 不会被 updateBuiltinAssets 删掉（它只覆盖/新增），
            // 残留文件仍会被当成可用方案出现在切换列表里。这里清理
            // 「用户目录有、assets 清单没有、且属于内置包」的方案文件。
            val removed = removeObsoleteBuiltinSchemas(context, targetDir)
            if (removed > 0) {
                Log.i(TAG, "Removed $removed obsolete builtin schema file(s)")
            }
            // 方案文件可能在上一次升级就已删除（removed=0），但用户 default.custom.yaml
            // 的 schema_list 里仍留着该方案条目——运行时会被 available() 过滤掉，
            // 但配置文件留着是隐患。因此清理独立于本次是否删除了文件。
            pruneUnavailableSchemasFromCustom(context, targetDir)
            syncBuiltinDefaultCustom(context, targetDir)
            seedBuiltinPackageVersion(context)
            return false
        }
        val copied = try {
            copyAssetsRecursively(context, ASSETS_RIME_DIR, targetDir)
        } catch (e: IOException) {
            FileLogger.e(TAG, "Failed to copy assets", e)
            false
        }
        // 全量复制只认 yaml/lua/txt/json/db，编译期生成的 opencc/*.ocd2 不在其中，
        // 不补的话全新安装后「简入繁出」要等进程重启走增量路径才生效
        ensureOpenccAssets(context, targetDir)
        if (copied) {
            seedBuiltinPackageVersion(context)
        }
        syncBuiltinDefaultCustom(context, targetDir)
        return copied
    }

    /**
     * 把 app 固定的 assets/default.custom.yaml 同步/修补到用户 rime 目录。
     *
     * 背景：menu/page_size 等全局默认经 default.custom.yaml patch 进 default.yaml，
     * 再由 librime DefaultConfigPlugin 编入每个方案的编译产物。submodule 里的同名
     * 文件只在全新安装复制一次（*.custom.yaml 被排除出强制更新），且旧版
     * setEnabledSchemas 启停方案时会把整文件重写成只剩 schema_list 的空壳——
     * page_size patch 就此丢失，候选数在 5（引擎兜底）与 20（运行时内存覆盖，
     * 重启/部署后失效）之间漂移。
     *
     * 规则：文件缺失 → 复制模板；已存在 → 内容对齐 app 设置值
     * （[patchDefaultCustomContent]，.custom.yaml 可以被覆盖，不保留 PC 遗留值）。
     * 文件变化使部署 hash 失配，由 ensureDeployment 增量重编后全局生效。
     */
    private fun syncBuiltinDefaultCustom(context: Context, targetDir: File) {
        val target = File(targetDir, ASSETS_DEFAULT_CUSTOM)
        val pageSize = SettingsPreferences.getPageSize(context).coerceAtLeast(1)
        try {
            if (!target.exists()) {
                val template = context.assets.open(ASSETS_DEFAULT_CUSTOM).bufferedReader().use { it.readText() }
                writeTextIfChanged(target, patchDefaultCustomContent(template, pageSize) ?: template)
                return
            }
            val patched = patchDefaultCustomContent(target.readText(), pageSize) ?: return
            writeTextIfChanged(target, patched)
            Log.i(TAG, "Aligned ${target.name} menu/page_size=$pageSize")
        } catch (e: IOException) {
            FileLogger.e(TAG, "Failed to sync $ASSETS_DEFAULT_CUSTOM", e)
        }
    }

    /**
     * default.custom.yaml 的基线对齐（纯函数）：
     * 1. 移除抢占双拼编码键的 key_binder 绑定——`semicolon`/`apostrophe` 在微软双拼
     *    等方案中是合法编码键（`;` = ing，`'` 为音节分隔符），而 key_binder 优先级高于
     *    speller，has_menu 时绑定会拦截按键，按 `;` 直接选词上屏、无法组码（issue #884）；
     * 2. 把 page_size 强制对齐为 app 当前设置值。
     * 注意 page_size 只是磁盘配置基线——方案自带的 menu/page_size（内置与第三方
     * 方案多为 PC 遗留默认 5，不适配手机）经 librime MergeTree 语义压过 default
     * 层，运行时的实际生效靠 JNI 层 setPageSize 直接注入（rime_jni.cc）。
     * 无需变化时返回 null。
     */
    internal fun patchDefaultCustomContent(text: String, pageSize: Int): String? {
        val sep = if (text.contains("\r\n")) "\r\n" else "\n"
        val lines = text.lines()
        var changed = false
        val updated = lines.toMutableList()

        // 1. 清理与双拼编码键冲突的 key_binder 绑定（旧版模板/用户目录残留）
        val kept = updated.filterNot { isConflictingKeyBindingLine(it) }
        if (kept.size != updated.size) {
            updated.clear()
            updated.addAll(kept)
            changed = true
        }

        // 2. 对齐 menu/page_size
        val pageSizeIdx = updated.indexOfFirst { it.trimStart().startsWith("page_size:") }
        if (pageSizeIdx >= 0) {
            val raw = updated[pageSizeIdx].trimStart().removePrefix("page_size:")
                .substringBefore('#').trim()
            if (raw.toIntOrNull() != pageSize) {
                val indent = updated[pageSizeIdx].takeWhile { it == ' ' || it == '\t' }
                updated[pageSizeIdx] = "${indent}page_size: $pageSize"
                changed = true
            }
        } else {
            val patchIdx = updated.indexOfFirst { it.trim() == "patch:" }
            if (patchIdx >= 0) {
                updated.add(patchIdx + 1, "  menu:")
                updated.add(patchIdx + 2, "    page_size: $pageSize")
                changed = true
            }
        }

        return if (changed) updated.joinToString(sep) else null
    }

    /**
     * 判断一行是否为抢占分号/单引号的 key_binder 绑定（如
     * `- { when: has_menu, accept: semicolon, send: 2 }`）。这类绑定在双拼方案下
     * 会拦截 `;`（ing）/`'`（音节分隔符），必须从配置中移除。
     */
    private fun isConflictingKeyBindingLine(line: String): Boolean {
        val trimmed = line.trim()
        if (!trimmed.startsWith("-") || trimmed.startsWith("#")) return false
        if (!trimmed.contains("send:")) return false
        return trimmed.contains("accept: semicolon") || trimmed.contains("accept: apostrophe")
    }

    /**
     * 记录随 app 发布的默认方案集版本，市场条目 `builtin` 据此判断是否还有更新。
     *
     * 版本号对应 kingzcheung/rime-wubi 的 git tag。升级覆盖内置资源后同步写入，
     * 旧安装留下的占位版本也会被纠正。
     */
    private fun seedBuiltinPackageVersion(context: Context) {
        val current = MarketVersionStore.getSchemeVersion(context, BUILTIN_MARKET_ID)
        if (current == null || current != BUILTIN_PACKAGE_VERSION) {
            MarketVersionStore.setSchemeVersion(context, BUILTIN_MARKET_ID, BUILTIN_PACKAGE_VERSION)
        }
    }

    /** 兜底确保 default.yaml 存在（首次复制失败/旧结构迁移时可能缺失），缺失才补且不覆盖已有内容。 */
    private fun ensureDefaultYaml(context: Context, targetDir: File) {
        val defaultYaml = File(targetDir, "default.yaml")
        if (defaultYaml.exists()) return
        copyAssetFile(context, "$ASSETS_RIME_DIR/default.yaml", defaultYaml)
    }
    
    /**
     * 默认方案强制更新：递归遍历 assets 内置清单，对 .yaml/.lua 文件做内容比对，
     * 缺失或内容不同才覆盖。assets 清单之外的第三方文件不受影响。
     *
     * default.yaml 不整份覆盖，由 [syncBuiltinDefaultYaml] 一次写成「内置版 + 启用列表」。
     *
     * @return 覆盖（含新增）的文件数。
     */
    private fun updateBuiltinAssets(context: Context, targetDir: File): Int {
        var updated = 0
        var defaultYamlInAssets = false
        val disabled = BuiltinSeedState.disabledPackages(context)
        fun sync(assetSub: String, targetSub: File) {
            val assetPath = if (assetSub.isEmpty()) ASSETS_RIME_DIR else "$ASSETS_RIME_DIR/$assetSub"
            for (fileName in context.assets.list(assetPath) ?: return) {
                val childAsset = if (assetSub.isEmpty()) fileName else "$assetSub/$fileName"
                val childTarget = File(targetSub, fileName)
                val subFiles = context.assets.list("$ASSETS_RIME_DIR/$childAsset")
                if (!subFiles.isNullOrEmpty()) {
                    childTarget.mkdirs()
                    sync(childAsset, childTarget)
                } else if (
                    fileName.endsWith(".yaml") || fileName.endsWith(".lua") ||
                    fileName.endsWith(".txt") || fileName.endsWith(".json") ||
                    fileName.endsWith(".db")
                ) {
                    if (BuiltinPackages.packageFor(childAsset) in disabled) continue
                    // *.custom.yaml 是补丁层文件（用户定制 + app 运行时写入：
                    // setEnabledSchemas 的启用列表、DoEnsureT9SchemaPatches 的
                    // T9 注入与个人词库 packs），覆盖会抹掉用户配置与第三方方案——
                    // 一律排除出默认覆盖范围
                    if (fileName.endsWith(".custom.yaml")) continue
                    // 共享预设正被方案包覆盖：保留第三方内容
                    if (assetSub.isEmpty() && SharedPresetOverrides.hasActiveOverride(context, fileName)) continue
                    // default.yaml 放到最后一次写成「内置版 + 启用列表」（BRO-482）
                    if (assetSub.isEmpty() && fileName == DEFAULT_YAML) { defaultYamlInAssets = true; continue }
                    if (!childTarget.exists() || !assetContentEquals(context, "$ASSETS_RIME_DIR/$childAsset", childTarget)) {
                        copyAssetFile(context, "$ASSETS_RIME_DIR/$childAsset", childTarget)
                        updated++
                    }
                }
            }
        }
        sync("", targetDir)
        if (defaultYamlInAssets && syncBuiltinDefaultYaml(context, targetDir)) updated++
        return updated
    }

    private const val DEFAULT_YAML = "default.yaml"

    /**
     * 把 default.yaml 写成最终内容：内置版 + 当前启用列表（BRO-482）。
     *
     * 以前是先整份覆盖回内置版、再由 applyEnabledSchemasToDefaultYaml 打方案列表补丁：
     * 每次启动都写两遍，算 hash 的线程碰上中间状态就对不上 → 每次冷启动都跑增量维护。
     * 现在内容没变就不写，要写也一次落盘（先写临时文件再改名），不留中间状态。
     */
    private fun syncBuiltinDefaultYaml(context: Context, targetDir: File): Boolean = try {
        val builtin = context.assets.open("$ASSETS_RIME_DIR/$DEFAULT_YAML").use { it.readBytes().toString(Charsets.UTF_8) }
        val expected = composeDefaultYaml(builtin, SchemaManager.getEnabledSchemas(context))
        writeTextIfChanged(File(targetDir, DEFAULT_YAML), expected)
    } catch (e: IOException) {
        FileLogger.e(TAG, "Failed to sync $DEFAULT_YAML", e)
        false
    }

    /** default.yaml 的最终内容（纯函数）：启用列表为空时保持内置版。 */
    internal fun composeDefaultYaml(builtinText: String, enabled: List<String>): String =
        if (enabled.isEmpty()) builtinText else SchemaManager.replaceSchemaListBlock(builtinText, enabled)

    /**
     * 内容不同才写；写时先写同目录临时文件再改名，读文件的线程不会看到写了一半的内容。
     * @return 是否真的写了。
     */
    internal fun writeTextIfChanged(target: File, text: String): Boolean {
        if (target.isFile && runCatching { target.readText() }.getOrNull() == text) return false
        target.parentFile?.mkdirs()
        val tmp = File.createTempFile(".${target.name}.", ".tmp", target.absoluteFile.parentFile)
        try {
            tmp.writeText(text)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
        return true
    }

    /**
     * 清理「用户目录存在、assets 清单里已没有」的内置方案文件。
     *
     * 只处理属于内置包（[BuiltinPackages.isBuiltinAsset]）且后缀为
     * `.schema.yaml` / `.dict.yaml` 的文件：第三方方案不在 assets 清单内，
     * 会被 isBuiltinAsset 判为非内置而跳过，不会误删。
     *
     * 返回删除的文件数。
     */
    private fun removeObsoleteBuiltinSchemas(context: Context, targetDir: File): Int {
        val builtin = RimeSharedFiles.allAssetNames(context)
        if (builtin.isEmpty()) return 0
        val disabled = BuiltinSeedState.disabledPackages(context)
        var removed = 0
        val candidates = targetDir.listFiles()?.filter { f ->
            f.isFile && ".userdb" !in f.name && (f.name.endsWith(".schema.yaml") || f.name.endsWith(".dict.yaml"))
        } ?: return 0
        val doomed = obsoleteBuiltinFilesToRemove(candidates.map { it.name }, builtin, disabled) {
            builtinAssetExists(context, it).also { exists ->
                if (exists) FileLogger.w(TAG, "Asset list missed $it, keep it")
            }
        }
        if (doomed.isEmpty()) return 0
        val imported = runCatching { OwnerPruneMigration.importedFiles(targetDir) }.getOrElse { return 0 }
        for (name in doomed) {
            if (name in imported) continue
            if (File(targetDir, name).delete()) {
                removed++
                FileLogger.w(TAG, "Removed obsolete builtin asset: " + name)
            }
        }
        return removed
    }

    /**
     * 要删的「已下架内置残留」（BRO-482）：清单判定要删的，再逐个问一次 assets 里有没有；
     * 还在包里就不删。清单读不全（实测两线程并发初始化时一次少了 18 个，雾凇也在其中）
     * 时不会误删。
     */
    internal fun obsoleteBuiltinFilesToRemove(
        fileNames: List<String>,
        builtinAssets: Set<String>,
        disabledPackages: Set<String>,
        assetExists: (String) -> Boolean,
    ): List<String> = fileNames.filter { name ->
        shouldRemoveObsoleteBuiltinFile(name, builtinAssets, disabledPackages) && !assetExists(name)
    }

    /** assets/rime 下是否有这个文件；除「确实不存在」外的错误一律当存在（宁可不删）。 */
    private fun builtinAssetExists(context: Context, relPath: String): Boolean = try {
        context.assets.open("$ASSETS_RIME_DIR/$relPath").close()
        true
    } catch (e: java.io.FileNotFoundException) {
        false
    } catch (e: Exception) {
        true
    }

    /**
     * 该文件是否属于"已下架的内置方案残留"，可以删（纯函数，便于单测）。
     *
     * 关键：第三方方案（万象、雾凇……）都以文件名散落在 rime 根目录，
     * BuiltinPackages.packageFor 对未知文件兜底返回 SHARED，而 SHARED 本身也是
     * 内置包之一——早期版本因此把用户装的所有 .schema.yaml / .dict.yaml 当成
     * "下架内置残留"删掉，方案随即消失，只剩英文直出、空格键显示 Space。
     */
    internal fun shouldRemoveObsoleteBuiltinFile(
        relPath: String,
        builtinAssets: Set<String>,
        disabledPackages: Set<String>,
    ): Boolean {
        if (builtinAssets.isEmpty()) return false
        if (relPath in builtinAssets) return false
        // 仅处理一次性迁移之外的旧全拼残留，包名前缀不足以证明文件归属。
        if (relPath != "pinyin_simp.schema.yaml" && relPath != "pinyin_simp.dict.yaml") return false
        val pkg = BuiltinPackages.packageFor(relPath)
        // 该内置包已整体下架或用户主动卸载 → 不碰
        if (builtinAssets.none { BuiltinPackages.packageFor(it) == pkg }) return false
        if (pkg in disabledPackages) return false
        return true
    }

/**
     * 从用户 `default.custom.yaml` 的 schema_list 移除方案文件已不存在的条目。
     *
     * 运行时 [SchemaManager.getEnabledSchemas] 本就会按 `available()` 过滤，
     * 这里只是把配置文件同步干净，避免残留已下架方案（如移除 pinyin_simp 后）。
     * 只动 schema_list 块，保留用户其他 patch 内容与换行风格。
     */
    private fun pruneUnavailableSchemasFromCustom(context: Context, targetDir: File) {
        val file = File(targetDir, ASSETS_DEFAULT_CUSTOM)
        if (!file.isFile) return
        try {
            val text = file.readText()
            val fallback = SchemaManager.BUILTIN_SCHEMAS.filter { File(targetDir, "$it.schema.yaml").isFile }
            val updated = SchemaManager.pruneSchemaList(text, fallback) { !File(targetDir, "$it.schema.yaml").isFile }
            if (updated != text) writeTextIfChanged(file, updated)
        } catch (e: Exception) {
            FileLogger.w(TAG, "Failed to prune unavailable schemas: ${e.message}")
        }
    }
    /**
     * schema_list 被剪空时的兜底（纯函数）：
     * 若列表里已没有任何 `- schema:` 条目，就用 [fallbackIds] 补回去。
     *
     * 补的理由：librime 没有方案可用时不会报错，而是把键盘退化成英文直出，
     * 空格键显示 Space——用户看到的就是"键盘像没部署方案一样"。
     */
    internal fun refillSchemaListLines(
        kept: List<String>,
        sep: String,
        fallbackIds: List<String>,
    ): List<String> {
        if (fallbackIds.isEmpty()) return kept
        if (SchemaManager.schemaListEntries(kept)?.isEmpty() != true) return kept
        // 补在 schema_list: 下面（BRO-482）：以前补在文件末尾，落进 recognizer 等别的段里，
        // 整份 default.custom.yaml 从此解析不了
        val headerIdx = SchemaManager.schemaListHeader(kept)
        val indent = kept[headerIdx].takeWhile { it == ' ' || it == '\t' } + "  "
        val block = indent + "- schema: " + fallbackIds.joinToString(sep + indent + "- schema: ")
        return kept.subList(0, headerIdx + 1) + block + kept.subList(headerIdx + 1, kept.size)
    }

    /**
     * 修旧版并发初始化写坏的 default.custom.yaml（BRO-482）：方案列表被剪空后
     * `- schema:` 行补到了文件末尾，整份文件 librime 解析不了、方案列表退成 wubi86/t9_pinyin。
     * 只动方案列表，其余 patch（候选数、按键、标点……）原样保留。
     */
    private fun repairBrokenDefaultCustom(context: Context, targetDir: File) {
        val file = File(targetDir, ASSETS_DEFAULT_CUSTOM)
        if (!file.isFile) return
        try {
            val fixed = repairDefaultCustomText(file.readText(), SchemaManager.DEFAULT_ENABLED_SCHEMAS) ?: return
            writeTextIfChanged(file, fixed)
            FileLogger.w(TAG, "Repaired broken $ASSETS_DEFAULT_CUSTOM: schema_list -> " +
                SchemaManager.parseSchemaList(fixed).joinToString())
        } catch (e: Exception) {
            FileLogger.w(TAG, "Failed to repair $ASSETS_DEFAULT_CUSTOM: ${e.message}")
        }
    }

    /** 仅补空的 schema_list，其他段的同名条目保持原样。 */
    internal fun repairDefaultCustomText(text: String, defaults: List<String>): String? {
        val sep = if (text.contains("\r\n")) "\r\n" else "\n"
        val lines = text.lines()
        val fixed = refillSchemaListLines(lines, sep, defaults)
        return if (fixed == lines) null else fixed.joinToString(sep)
    }

    /** 当前 assets 清单里实际存在文件的内置包集合。 */
    private fun builtinPackagesOf(builtin: Set<String>): Set<String> =
        builtin.mapTo(mutableSetOf()) { BuiltinPackages.packageFor(it) }

    /** 补齐缺失/空的内置共享文件（不覆盖已有内容），返回补齐数。 */
    fun ensureBuiltinBaseFiles(context: Context): Int {
        val rimeDir = SchemaManager.getRimeDir(context)
        if (!rimeDir.exists()) rimeDir.mkdirs()
        var restored = 0
        for (name in SchemaManifestManager.sharedFileNames(context)) {
            val target = File(rimeDir, name)
            if (target.isFile && target.length() > 0L) continue
            copyAssetFile(context, "$ASSETS_RIME_DIR/$name", target)
            if (target.isFile && target.length() > 0L) {
                restored++
                FileLogger.w(TAG, "Restored missing builtin file: $name")
            }
        }
        return restored
    }

    /** 从 assets 恢复内置方案包（清掉用户卸载标记后重新复制并部署）。 */
    suspend fun restoreBuiltinSeed(context: Context): Boolean = withContext(Dispatchers.IO) {
        val rimeDir = SchemaManager.getRimeDir(context)
        if (!rimeDir.exists()) rimeDir.mkdirs()
        val previous = BuiltinSeedState.disabledPackages(context)
        BuiltinSeedState.clearAll(context)
        val copied = try {
            copyAssetsRecursively(context, ASSETS_RIME_DIR, rimeDir)
        } catch (e: IOException) {
            FileLogger.e(TAG, "Failed to restore builtin assets", e)
            false
        }
        if (!copied && !File(rimeDir, "rime_ice.schema.yaml").isFile) {
            previous.forEach { BuiltinSeedState.setDisabled(context, it, true) }
            return@withContext false
        }
        seedBuiltinPackageVersion(context)
        syncBuiltinDefaultCustom(context, rimeDir)
        SchemaManifestManager.refreshBuiltinManifest(context)
        deployInstalledSchema(context)
    }

    /**
     * 一键恢复内置方案部署：把键盘恢复到出厂部署状态。
     *
     * 与 [restoreBuiltinSeed] 的区别：那个只补文件；这里连「启用列表」和
     * 「编译产物」一起归位——导入第三方方案把部署搞乱后，点一下就能回到内置。
     *
     * 1. 清「已卸载」标记；
     * 2. 按内容比对回填内置资源（*.custom.yaml、用户短语、第三方覆盖不动）；
     * 3. 启用列表重置为内置方案；
     * 4. 清 build/ 与部署 hash，强制全量重编；
     * 5. 重新部署。
     *
     * 不会删除 rime/ 下的第三方方案文件，也不动用户词库。
     */
    suspend fun restoreBuiltinDeployment(context: Context): Boolean = withContext(Dispatchers.IO) {
        val rimeDir = SchemaManager.getRimeDir(context)
        if (!rimeDir.exists()) rimeDir.mkdirs()
        BuiltinSeedState.clearAll(context)
        runCatching { ensureOpenccAssets(context, rimeDir) }
        runCatching { ensureDefaultYaml(context, rimeDir) }
        runCatching { updateBuiltinAssets(context, rimeDir) }
        val available = (rimeDir.listFiles() ?: emptyArray())
            .map { it.name }
            .filter { it.endsWith(".schema.yaml") }
            .map { it.removeSuffix(".schema.yaml") }
            .toSet()
        val enabled = SchemaManager.builtinSchemasForRestore(available)
        if (enabled.isNotEmpty()) {
            SchemaManager.setEnabledSchemas(context, enabled)
        }
        // 清编译产物：第三方包残留的 .bin 会让重编走增量而留下旧行为
        runCatching { SchemaManager.getBuildDir(context).deleteRecursively() }
        SettingsPreferences.setDeploymentHash(context, "")
        SchemaManifestManager.refreshBuiltinManifest(context)
        deployInstalledSchema(context)
    }

    /** 从 assets 恢复单个内置包（其他已卸载包保持卸载状态）。 */
    suspend fun restoreBuiltinPackage(context: Context, packageId: String): Boolean = withContext(Dispatchers.IO) {
        if (!BuiltinPackages.isBuiltin(packageId) || packageId == BuiltinPackages.SHARED) return@withContext false
        val wasDisabled = BuiltinSeedState.isDisabled(context, packageId)
        BuiltinSeedState.setDisabled(context, packageId, false)
        val rimeDir = SchemaManager.getRimeDir(context)
        rimeDir.mkdirs()
        val copied = try {
            copyAssetsRecursively(context, ASSETS_RIME_DIR, rimeDir)
        } catch (e: IOException) {
            FileLogger.e(TAG, "Failed to restore builtin package $packageId", e)
            false
        }
        if (!copied) {
            // 文件可能已被其他包/上次残留保留：只要代表方案还在就继续补清单
            val schema = BuiltinPackages.versionSchema(packageId)
            if (schema == null || !File(rimeDir, "$schema.schema.yaml").isFile) {
                if (wasDisabled) BuiltinSeedState.setDisabled(context, packageId, true)
                return@withContext false
            }
        }
        seedBuiltinPackageVersion(context)
        syncBuiltinDefaultCustom(context, rimeDir)
        SchemaManifestManager.refreshBuiltinManifest(context)
        deployInstalledSchema(context)
    }

    /** 安装/导入后自动部署（补基线 → 词库补丁 → 增量部署，产物不完整再全量重编）。需在后台线程调用。 */
    fun deployInstalledSchema(context: Context): Boolean {
        ensureBuiltinBaseFiles(context)
        // 刚卸载过冲突方案时 schema_list 可能还指着已删方案，会让维护中断
        SchemaManager.applyEnabledSchemasToDefaultYaml(context)
        runBlocking { PersonalDictManager.ensureSchemaPacks(context) }
        val deployed = if (ensureDeployment(context) && isDeploymentComplete(context)) {
            true
        } else {
            // 产物不完整：清 hash 后全量重编一次
            SettingsPreferences.setDeploymentHash(context, "")
            RimeEngine.getInstance().deploy().also { if (it) storeDeploymentHash(context) }
        }
        if (deployed) restoreLiveSession(context)
        return deployed
    }

    /**
     * 部署后恢复运行中的输入会话。
     *
     * librime 的部署/维护会销毁当前会话。模糊音保存、方案导入、恢复备份等入口
     * 都可能在键盘正在使用时触发 [deployInstalledSchema]：不重建会话并切回用户
     * 当前方案，输入法就会停在「无会话 / 旧方案」上——症状正是开着模糊音打字
     * 无候选或候选不对，必须重启输入法才恢复。
     */
    private fun restoreLiveSession(context: Context) {
        if (!RimeEngine.isInitialized()) return
        val engine = RimeEngine.getInstance()
        // 关键：维护结束后旧会话可能已被 librime 销毁，而本地 session_id 仍非空
        // （僵死会话）。不显式重建的话，按键会一直落到死会话上——症状正是
        // 「能敲出编码、候选栏空、空格把原始编码上屏」，只能重启输入法恢复。
        engine.recreateSession()
        val schema = SettingsPreferences.getCurrentSchema(context)
        if (schema.isNotBlank() && engine.getCurrentSchema() != schema) {
            val ok = engine.switchSchema(schema)
            FileLogger.i(
                TAG,
                "restoreLiveSession: reapply $schema -> $ok, current=${engine.getCurrentSchema()}"
            )
        }
    }

    /**
     * 已启用方案引用、但缺 `build/<dict>.table.bin` 的反查词典：librime 只编译方案的
     * 主词典，反查词典要它自己的方案被部署才生成产物。返回 方案 id → 缺失词典名。
     */
    fun missingReverseLookupTables(context: Context): List<Pair<String, String>> {
        val rimeDir = SchemaManager.getRimeDir(context)
        val buildDir = File(rimeDir, "build")
        val missing = mutableListOf<Pair<String, String>>()
        for (schemaId in SchemaManager.getEnabledSchemas(context)) {
            val schemaFile = File(rimeDir, "$schemaId.schema.yaml")
            if (!schemaFile.isFile) continue
            val refs = try {
                RimeDependencyResolver.scanSchemaRefs(schemaFile.readText(), null)
            } catch (e: IOException) {
                continue
            }
            for (dict in refs.reverseDicts) {
                if (!File(buildDir, "$dict.table.bin").exists()) missing.add(schemaId to dict)
            }
        }
        return missing
    }

    /** assets 文件与本地文件内容逐块比对（流式，避免大词典整读进内存）。 */
    private fun assetContentEquals(context: Context, assetPath: String, target: File): Boolean {
        return try {
            context.assets.open(assetPath).use { assetStream ->
                java.io.FileInputStream(target).use { fileStream ->
                    val assetBuf = ByteArray(BUFFER_SIZE)
                    val fileBuf = ByteArray(BUFFER_SIZE)
                    while (true) {
                        val nAsset = assetStream.read(assetBuf)
                        val nFile = fileStream.read(fileBuf)
                        if (nAsset != nFile) return false
                        if (nAsset < 0) return true
                        for (i in 0 until nAsset) {
                            if (assetBuf[i] != fileBuf[i]) return false
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    true
                }
            }
        } catch (_: IOException) {
            false
        }
    }

    private fun copyAssetsRecursively(
        context: Context,
        assetPath: String,
        targetDir: File,
        relativePath: String = "",
        disabled: Set<String> = BuiltinSeedState.disabledPackages(context),
    ): Boolean {
        val files = context.assets.list(assetPath)
        
        if (files.isNullOrEmpty()) {
            return false
        }
        
        var copiedAny = false
        
        for (fileName in files) {
            val fullAssetPath = "$assetPath/$fileName"
            val targetFile = File(targetDir, fileName)
            val relPath = if (relativePath.isEmpty()) fileName else "$relativePath/$fileName"
            
            try {
                val subFiles = context.assets.list(fullAssetPath)
                if (!subFiles.isNullOrEmpty()) {
                    if (!targetFile.exists()) {
                        targetFile.mkdirs()
                    }
                    if (copyAssetsRecursively(context, fullAssetPath, targetFile, relPath, disabled)) {
                        copiedAny = true
                    }
                } else if (
                    fileName.endsWith(".yaml") || fileName.endsWith(".lua") ||
                    fileName.endsWith(".txt") || fileName.endsWith(".json") ||
                    fileName.endsWith(".db")
                ) {
                    // 除 yaml/lua 外，OpenCC 词典（.txt/.json）与 lua 数据（.db）也必须随
                    // assets 同步到用户 rime 目录，否则 simplifier 找不到 s2t.json/词典，
                    // 简繁切换会静默失效。
                    if (BuiltinPackages.packageFor(relPath) in disabled) continue
                    val needsCopy = !targetFile.exists() ||
                        !assetContentEquals(context, fullAssetPath, targetFile)
                    if (needsCopy) {
                        copyAssetFile(context, fullAssetPath, targetFile)
                        copiedAny = true
                    }
                }
            } catch (e: IOException) {
                FileLogger.e(TAG, "Failed to process: $fullAssetPath", e)
            }
        }
        
        return copiedAny
    }
    
    private fun copyAssetFile(context: Context, assetPath: String, targetFile: File) {
        try {
            if (targetFile.exists() && targetFile.name.contains("custom")) {
                return
            }

            if (targetFile.name == DEFAULT_YAML || targetFile.name == ASSETS_DEFAULT_CUSTOM) {
                writeTextIfChanged(targetFile, context.assets.open(assetPath).bufferedReader().use { it.readText() })
                return
            }
            targetFile.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output)
                }
            }
        } catch (e: IOException) {
            FileLogger.e(TAG, "Failed to copy: $assetPath", e)
        }
    }

    private fun migrateOldStructure(context: Context, rimeDir: File) {
        val oldSharedDir = File(context.filesDir, "rime/shared")
        val oldUserDir = File(context.filesDir, "rime/user")
        
        if (!oldSharedDir.exists() && !oldUserDir.exists()) return
        
        Log.i(TAG, "Migrating old rime directory structure to single rime/ dir...")
        
        if (!rimeDir.exists()) rimeDir.mkdirs()
        
        mergeLegacyDirectory(oldUserDir, rimeDir)
        mergeLegacyDirectory(oldSharedDir, rimeDir)
    }

    internal fun mergeLegacyDirectory(source: File, destination: File) {
        if (!source.exists() || Files.isSymbolicLink(source.toPath())) return
        val children = source.listFiles() ?: run {
            Log.w(TAG, "Cannot list $source")
            return
        }
        var complete = true
        for (file in children) {
            val target = File(destination, file.name)
            if (target.exists() || Files.isSymbolicLink(target.toPath()) || !file.renameTo(target)) {
                Log.w(TAG, "Keeping $file, conflict or move failed: $target")
                complete = false
            }
        }
        if (complete && source.list()?.isEmpty() == true && !source.delete()) {
            Log.w(TAG, "Cannot remove empty directory $source")
        }
    }

    /** 迁移旧版 market 目录（rime/market/ → market/）。 */
    private fun migrateOldMarketDir(context: Context) {
        val oldMarket = File(context.filesDir, "rime/market")
        if (!oldMarket.exists()) return

        val newMarket = SchemaManager.getMarketDir(context)
        if (!newMarket.exists()) {
            // 新位置不存在，直接重命名
            if (oldMarket.renameTo(newMarket)) {
                Log.i(TAG, "Migrated rime/market/ -> market/")
            } else {
                FileLogger.w(TAG, "Failed to rename rime/market/ to market/")
            }
        } else {
            mergeLegacyDirectory(oldMarket, newMarket)
        }
    }

}

/**
 * 同时到达的调用只真正执行一次（BRO-482）：调用排队串行；排到时如果在自己到达之后
 * 已经有一次**成功**跑完，就直接用那次的结果，不再跑。前面那次失败或被取消，
 * 后到的照常自己跑一遍。之后新来的调用（到达时没有正在跑的）照常重新跑。
 */
internal class SingleFlight<T : Any> {
    private val mutex = kotlinx.coroutines.sync.Mutex()
    @Volatile private var completed = 0L
    @Volatile private var lastResult: T? = null

    suspend fun run(onJoin: () -> Unit = {}, block: suspend () -> T): T {
        val seen = completed
        mutex.lock()
        try {
            val shared = lastResult
            if (completed != seen && shared != null) {
                onJoin()
                return shared
            }
            return block().also {
                lastResult = it
                completed++
            }
        } finally {
            mutex.unlock()
        }
    }
}