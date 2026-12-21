package com.kingzcheung.xime.settings

import com.kingzcheung.xime.R

import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.rime.RimeConfigHelper

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class FileConflictInfo(
    val fileName: String,
    val existingSha256: String,
    val newSha256: String,
    val claimedBy: List<String>,
) {
    val isRealConflict: Boolean get() = existingSha256 != newSha256
}

data class UninstallResult(
    val success: Boolean,
    val deletedFiles: Int = 0,
    val manifestExisted: Boolean = true,
    val message: String = "",
)

/**
 * 方案文件清单管理系统：
 * - 全局注册表 (.registry.json)：记录 rime/ 下每个文件被哪些方案声明拥有
 * - 方案清单 (.manifests/{schemeId}.json)：记录单个方案安装的全部文件
 *
 * 用于文件冲突检测、精准卸载、依赖共享追踪。
 */
object SchemaManifestManager {
    private const val TAG = "SchemaManifestManager"
    private const val REGISTRY_FILE = ".registry.json"
    private const val MANIFESTS_DIR = ".manifests"
    private const val REGISTRY_VERSION = 1

    fun getRegistryFile(context: Context): File = getRegistryFile(context.filesDir)

    /** 纯 JVM 变体（备份打包/恢复用，不依赖 Context）。 */
    fun getRegistryFile(filesDir: File): File = File(filesDir, REGISTRY_FILE)

    fun getManifestsDir(context: Context): File = getManifestsDir(context.filesDir)

    /** 纯 JVM 变体（备份打包/恢复用，不依赖 Context）。 */
    fun getManifestsDir(filesDir: File): File = File(filesDir, MANIFESTS_DIR)

    fun getManifestFile(context: Context, schemeId: String): File =
        File(getManifestsDir(context), "$schemeId.json")

    // ── Registry ──

    suspend fun loadRegistry(context: Context): JSONObject = withContext(Dispatchers.IO) {
        val file = getRegistryFile(context)
        if (!file.exists()) {
            JSONObject().apply {
                put("version", REGISTRY_VERSION)
                put("files", JSONObject())
            }
        } else {
            try {
                JSONObject(file.readText())
            } catch (e: Exception) {
                Log.w(TAG, "registry corrupted, resetting", e)
                JSONObject().apply {
                    put("version", REGISTRY_VERSION)
                    put("files", JSONObject())
                }
            }
        }
    }

    private suspend fun saveRegistry(context: Context, registry: JSONObject) {
        withContext(Dispatchers.IO) {
            val file = getRegistryFile(context)
            file.parentFile?.mkdirs()
            RimeConfigHelper.writeTextIfChanged(file, registry.toString(2))
        }
    }

    // ── Per-scheme Manifest ──

    suspend fun loadManifest(context: Context, schemeId: String): JSONObject? = withContext(Dispatchers.IO) {
        val file = getManifestFile(context, schemeId)
        if (!file.exists()) return@withContext null
        try {
            JSONObject(file.readText())
        } catch (e: Exception) {
            Log.w(TAG, "manifest for $schemeId corrupted", e)
            null
        }
    }

    /** 升级前备份当前包文件/manifest/registry；无旧包或备份失败返回 null。 */
    suspend fun prepareUpgradeTransaction(
        context: Context,
        schemeId: String,
    ): UpgradeTransaction? = withContext(Dispatchers.IO) {
        cleanupStaleUpgradeBackups(context)
        val manifest = loadManifest(context, schemeId) ?: return@withContext null
        val entries = manifest.optJSONObject("files") ?: return@withContext null
        val rimeDir = SchemaManager.getRimeDir(context)
        val oldFiles = entries.keys().asSequence()
            .filter { File(rimeDir, it).isFile }
            .toList()
        if (oldFiles.isEmpty()) return@withContext null
        val safeId = schemeId.replace('/', '_')
        val backupDir = File(context.cacheDir, "upgrade_backup/${safeId}_${System.currentTimeMillis()}")
        try {
            for (fn in oldFiles) {
                val src = File(rimeDir, fn)
                val dst = File(backupDir, "rime/$fn")
                dst.parentFile?.mkdirs()
                src.copyTo(dst, overwrite = true)
            }
            val manifestFile = getManifestFile(context, schemeId)
            val registryFile = getRegistryFile(context)
            UpgradeTransaction(
                filesDir = context.filesDir,
                rimeDir = rimeDir,
                packageId = schemeId,
                backupDir = backupDir,
                oldFiles = oldFiles,
                oldManifestText = manifestFile.takeIf { it.isFile }?.readText(),
                oldRegistryText = registryFile.takeIf { it.isFile }?.readText(),
            )
        } catch (e: Exception) {
            Log.w(TAG, "prepare upgrade backup failed for $schemeId", e)
            backupDir.deleteRecursively()
            null
        }
    }

    /** 清理 24 小时前遗留的升级备份（进程中断等）。 */
    fun cleanupStaleUpgradeBackups(context: Context) {
        val dir = File(context.cacheDir, "upgrade_backup")
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.deleteRecursively() }
    }

    private suspend fun saveManifest(context: Context, schemeId: String, manifest: JSONObject) {
        withContext(Dispatchers.IO) {
            val file = getManifestFile(context, schemeId)
            file.parentFile?.mkdirs()
            RimeConfigHelper.writeTextIfChanged(file, manifest.toString(2))
        }
    }

    suspend fun deleteManifest(context: Context, schemeId: String) {
        withContext(Dispatchers.IO) {
            getManifestFile(context, schemeId).delete()
        }
    }

    // ── SHA256 helper ──

    private fun fileSha256(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                DigestInputStream(input, digest).use { dis ->
                    val buffer = ByteArray(8192)
                    while (dis.read(buffer) != -1) { }
                }
            }
            digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        } catch (e: Exception) {
            Log.w(TAG, "sha256 failed for ${file.name}", e)
            null
        }
    }

    // ── Conflict Detection ──

    /**
     * 检测待安装方案与已安装方案的文件冲突。
     * 仅报告真正冲突（同名不同内容）；同内容视为共享依赖自动放行。
     *
     * @param newFileSha256 待安装方案中各目标文件的 sha256 映射。
     *   从市场包的归档内容计算得到，而非从 rime/ 目录下已有文件计算。
     */
    suspend fun detectConflicts(
        context: Context,
        schemeId: String,
        targetFiles: List<String>,
        newFileSha256: Map<String, String> = emptyMap(),
    ): List<FileConflictInfo> = withContext(Dispatchers.IO) {
        // 只返回**会阻断安装**的冲突（词库等内容差异大的文件）：
        // 方案包重复携带的公共文件（default.yaml、*.custom.yaml、algebra 等）
        // 归为可覆盖，安装后按「最后安装者生效 + 留档回滚」处理，
        // 否则装第二个同系列方案包就会被拒、或者被迫覆盖后把旧包连带弄坏。
        val analysis = analyzeConflicts(context, schemeId, targetFiles, newFileSha256)
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: return@withContext emptyList()
        analysis.blocking.mapNotNull { fileName ->
            val entry = files.optJSONObject(fileName) ?: return@mapNotNull null
            FileConflictInfo(
                fileName = fileName,
                existingSha256 = entry.optString("sha256", ""),
                newSha256 = newFileSha256[fileName].orEmpty(),
                claimedBy = jsonArrayToList(entry.optJSONArray("claimedBy")),
            )
        }
    }

    /** 完整冲突分类（共享 / 可覆盖 / 阻断），供安装流程按类别处置。 */
    suspend fun analyzeConflicts(
        context: Context,
        schemeId: String,
        targetFiles: List<String>,
        newFileSha256: Map<String, String> = emptyMap(),
    ): SchemaFileOwnership.Analysis = withContext(Dispatchers.IO) {
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: return@withContext SchemaFileOwnership.Analysis()
        SchemaFileOwnership.analyze(targetFiles, newFileSha256, files, schemeId)
    }

    /**
     * 覆盖安装：把盘上内容换成新包的版本，但**不清除旧属主的认领**。
     *
     * 历史实现会在这里把注册表条目整条移除、连旧包清单里的那条一起删掉。
     * 后果是：装 B 覆盖了 A 也在用的文件后，卸载 B 时该文件被判为"只属于 B"
     * 而直接删除，A 随即失去依赖文件再也打不出字——用户看到的就是
     * "装了 B 之后 A 就坏了 / 同名方案被顶替"。
     *
     * 现在改为只记录"当前生效内容来自本包"，归属关系保留：
     * [createManifest] 的合并逻辑会把本包追加进 claimedBy，
     * 卸载任意一方时只要还有别的包声明，文件就不会被删。
     */
    suspend fun releaseClaimedFiles(context: Context, fileNames: List<String>): Unit = withContext(Dispatchers.IO) {
        if (fileNames.isEmpty()) return@withContext
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: return@withContext
        for (fileName in fileNames) {
            val entry = files.optJSONObject(fileName) ?: continue
            val claimants = jsonArrayToList(entry.optJSONArray("claimedBy"))
            Log.i(TAG, "releaseClaimedFiles: $fileName keeps claims $claimants (overwrite in place)")
        }
        // 归属保持原样：不再删除条目，也不再改写其它包的清单。
        saveRegistry(context, registry)
    }

    // ── Create Manifest After Installation ──

    /**
     * 安装成功后，为方案创建文件清单并更新全局注册表。
     * @param extractedFiles 安装到 rime/ 的文件相对路径列表
     */
    suspend fun createManifest(
        context: Context,
        schemeId: String,
        displayName: String,
        version: String = "",
        fromMarket: Boolean = true,
        extractedFiles: List<String>,
        dependencyIds: List<String> = emptyList(),
    ): Boolean = withContext(Dispatchers.IO) {
        try {
            val rimeDir = SchemaManager.getRimeDir(context)
            val fileEntries = JSONObject()

            val sharedFiles = sharedFileNames(context)
            for (fileName in extractedFiles) {
                // 共享文件只有与基线不同才算覆盖（留档以便卸载回滚）
                if (fileName in sharedFiles &&
                    !SharedPresetOverrides.recordIfOverrides(context, schemeId, fileName)) continue
                val file = File(rimeDir, fileName)
                if (!file.exists()) continue
                val sha256 = fileSha256(file) ?: continue
                fileEntries.put(fileName, JSONObject().apply {
                    put("sha256", sha256)
                    put("size", file.length())
                })
            }

            val manifest = JSONObject().apply {
                put("schemeId", schemeId)
                put("displayName", displayName)
                put("version", version)
                put("installedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                put("fromMarket", fromMarket)
                put("legacy", false)
                put("files", fileEntries)
                if (dependencyIds.isNotEmpty()) {
                    put("dependencies", JSONArray(dependencyIds))
                }
            }
            saveManifest(context, schemeId, manifest)

            // 更新全局注册表：归属合并交给 SchemaFileOwnership，
            // 共享文件保留旧属主只追加本包（卸载时不会连带删掉别人的文件），
            // 覆盖文件才把归属收敛到本包。
            val registry = loadRegistry(context)
            val allFiles = registry.optJSONObject("files") ?: JSONObject()
            val merged = SchemaFileOwnership.mergeClaims(
                registryFiles = allFiles,
                packageId = schemeId,
                fileEntries = fileEntries,
                isShared = { it in sharedFiles },
            )
            registry.put("files", merged)
            saveRegistry(context, registry)

            Log.i(TAG, "manifest created for $schemeId: ${fileEntries.length()} files")
            true
        } catch (e: Exception) {
            Log.e(TAG, "failed to create manifest for $schemeId", e)
            false
        }
    }

    /** 旧包独有、且不属于用户数据/共享文件的文件（纯函数，便于单测）。 */
    internal fun obsoleteFilesOnlyInOld(
        oldFiles: Collection<String>,
        newFiles: Collection<String>,
        preserved: Collection<String>,
    ): List<String> = oldFiles
        .filter { it !in newFiles && it !in preserved }
        .distinct()

    /**
     * 升级后清理旧包独有文件：只删除仍由本包 claim 的文件；
     * 用户数据（userdb/custom_phrase/custom.yaml）和共享预设不删。
     */
    suspend fun pruneObsoleteFiles(
        context: Context,
        schemeId: String,
        obsolete: List<String>,
    ): Int = withContext(Dispatchers.IO) {
        if (obsolete.isEmpty()) return@withContext 0
        val rimeDir = SchemaManager.getRimeDir(context)
        val registry = loadRegistry(context)
        val allFiles = registry.optJSONObject("files") ?: return@withContext 0
        val preserved = sharedFileNames(context) + obsolete.filter { isUserDataFile(it) }
        var removed = 0
        for (fileName in obsolete.distinct()) {
            if (fileName in preserved) continue
            val entry = allFiles.optJSONObject(fileName) ?: continue
            val claimants = entry.optJSONArray("claimedBy")?.let(::jsonArrayToList) ?: emptyList()
            if (!claimants.contains(schemeId)) continue
            val remaining = claimants.filter { it != schemeId }
            if (remaining.isEmpty()) {
                val file = File(rimeDir, fileName)
                if (file.isFile) {
                    file.delete()
                    removed++
                }
                allFiles.remove(fileName)
            } else {
                entry.put("claimedBy", JSONArray(remaining))
            }
        }
        registry.put("files", allFiles)
        saveRegistry(context, registry)
        Log.i(TAG, "pruned $removed obsolete file(s) for $schemeId")
        removed
    }

    /** 在安装依赖后，把依赖包 id 追加到主方案的清单中。 */
    suspend fun appendDependencies(
        context: Context,
        schemeId: String,
        depIds: List<String>,
    ) {
        if (depIds.isEmpty()) return
        withContext(Dispatchers.IO) {
            try {
                val manifest = loadManifest(context, schemeId) ?: return@withContext
                val existing = mutableListOf<String>()
                val depsArray = manifest.optJSONArray("dependencies")
                if (depsArray != null) {
                    for (i in 0 until depsArray.length()) {
                        existing.add(depsArray.getString(i))
                    }
                }
                val merged = (existing + depIds).distinct()
                manifest.put("dependencies", JSONArray(merged))
                saveManifest(context, schemeId, manifest)
            } catch (e: Exception) {
                Log.e(TAG, "appendDependencies failed for $schemeId", e)
            }
        }
    }

    /** app 内置共享文件（见 [RimeSharedFiles]）。 */
    fun sharedFileNames(context: Context): Set<String> = RimeSharedFiles.names(context)

    // ── Uninstall Using Manifest ──

    /**
     * 基于清单卸载方案，整体删除方案所属的所有文件（不保留共享文件）。
     */
    suspend fun uninstallWithManifest(
        context: Context,
        schemeId: String,
    ): UninstallResult = withContext(Dispatchers.IO) {
        if (schemeId == BuiltinPackages.SHARED) {
            return@withContext UninstallResult(
                success = false,
                message = "内置共享资源不可单独卸载",
            )
        }
        val manifest = loadManifest(context, schemeId)
        if (manifest == null) {
            return@withContext UninstallResult(
                success = false,
                manifestExisted = false,
                message = tr(R.string.s_qingdanbucunzai_qingshiyongchu_f9baa),
            )
        }

        try {
            val files = manifest.optJSONObject("files") ?: JSONObject()
            val rimeDir = SchemaManager.getRimeDir(context)
            val registry = loadRegistry(context)
            val allFiles = registry.optJSONObject("files") ?: JSONObject()

            // 收集清单中所有方案 ID，用于后续清理衍生文件
            val schemaIds = mutableSetOf<String>()
            val keysIt = files.keys()
            while (keysIt.hasNext()) {
                val fn = keysIt.next() as String
                if (fn.endsWith(".schema.yaml")) {
                    schemaIds.add(fn.removeSuffix(".schema.yaml"))
                }
            }

            // 在删除 .custom.yaml 之前，先读取每个方案的 custom_phrase dict 名
            val customPhraseNames = schemaIds.associateWith { sid ->
                PersonalDictManager.getCustomPhraseDictName(rimeDir, sid)
            }

            var deletedCount = 0

            // 共享文件不随方案卸载删除；若生效的是本包覆盖版本则先回滚
            val builtinFiles = sharedFileNames(context)
            val overriddenShared = files.keys().asSequence().filter { it in builtinFiles }.toList()
            if (overriddenShared.isNotEmpty()) {
                SharedPresetOverrides.restoreAfterUninstall(context, schemeId, overriddenShared)
            }

            // 删除清单记录的文件（检查 registry claimedBy，多包共享时不删除）
            val keysIt2 = files.keys()
            while (keysIt2.hasNext()) {
                val fn = keysIt2.next() as String
                val claimEntry = allFiles.optJSONObject(fn)
                val claimants = if (claimEntry != null) {
                    val arr = claimEntry.optJSONArray("claimedBy")
                    if (arr != null) jsonArrayToList(arr) else emptyList()
                } else emptyList()

                if (builtinFiles.contains(fn)) {
                    // 共享文件：只解除当前包的声明，内容回滚在循环前统一处理
                    if (claimants.size <= 1) allFiles.remove(fn)
                    else claimEntry!!.put("claimedBy", JSONArray(claimants.filter { it != schemeId }))
                } else if (claimants.size <= 1 || (claimants.size == 1 && claimants[0] == schemeId)) {
                    val file = File(rimeDir, fn)
                    if (file.exists()) { file.delete(); deletedCount++ }
                    allFiles.remove(fn)
                } else {
                    // 还有其他包声明该文件：仅移除当前包，保留文件
                    val updated = claimants.filter { it != schemeId }
                    claimEntry!!.put("claimedBy", JSONArray(updated))
                }
            }

            // 清理每个方案由于 ensureSchemaPack 等生成的衍生文件
            val buildDir = SchemaManager.getBuildDir(context)
            for (sid in schemaIds) {
                val customYaml = File(rimeDir, "$sid.custom.yaml")
                if (customYaml.exists()) { customYaml.delete(); deletedCount++ }

                val mergedDict = File(rimeDir, "${sid}_merged.dict.yaml")
                if (mergedDict.exists()) { mergedDict.delete(); deletedCount++ }

                val dictName = customPhraseNames[sid] ?: "custom_phrase"
                val phraseFile = File(rimeDir, "$dictName.txt")
                if (phraseFile.exists()) {
                    // 检查 registry 确认没有其他包声明这个短语文件
                    val pfEntry = allFiles.optJSONObject("$dictName.txt")
                    val pfClaimants = if (pfEntry != null) {
                        val arr = pfEntry.optJSONArray("claimedBy")
                        if (arr != null) jsonArrayToList(arr) else emptyList()
                    } else emptyList()
                    val otherClaimants = pfClaimants.filter { it != schemeId }
                    if (otherClaimants.isEmpty()) {
                        phraseFile.delete(); deletedCount++
                    }
                }

                if (buildDir.exists()) {
                    buildDir.listFiles { f -> f.name.startsWith("$sid.") }
                        ?.forEach { it.delete(); deletedCount++ }
                }
            }

            registry.put("files", allFiles)
            saveRegistry(context, registry)
            getManifestFile(context, schemeId).delete()
            SharedPresetOverrides.removePackage(context, schemeId)

            Log.i(TAG, "uninstalled $schemeId: $deletedCount files removed")
            UninstallResult(
                success = true,
                deletedFiles = deletedCount,
                message = tr(R.string.s_yishanchu_gewenjian, deletedCount),
            )
        } catch (e: Exception) {
            Log.e(TAG, "uninstall failed for $schemeId", e)
            UninstallResult(success = false, message = tr(R.string.s_xiezaishibai, e.message))
        }
    }

    /** 检查一个文件是否列入受保护列表（不被方案覆盖和追踪）。 */
    fun isProtectedSystemFile(name: String): Boolean {
        val base = name.substringAfterLast('/')
        return base == "default.yaml" ||
               base == "xime.yaml" ||
               name.startsWith("build/")
    }

    // ── Migration ──


    /**
     * v5 迁移：解除 `builtin_pinyin_simp` 的卸载标记并恢复文件。
     *
     * 背景：该包原内容为「简体拼音全拼」，本轮删除了全拼方案、改由九键复用其词库。
     * 曾卸载过全拼的用户其 disabled 标记仍在，而禁用包的文件不会被重新复制，
     * 会导致**九键缺词库**、永久不可用。
     *
     * 只解除禁用与恢复文件，不写入启用列表——避免擅自替用户开启方案。
     */
    private suspend fun rolloverPinyinSimpPackage(context: Context) {
        if (!BuiltinSeedState.isDisabled(context, BuiltinPackages.PINYIN_SIMP)) return
        val restored = RimeConfigHelper.restoreBuiltinPackage(
            context, BuiltinPackages.PINYIN_SIMP,
        )
        android.util.Log.i(
            TAG,
            "v5 migration: builtin_pinyin_simp restored=" + restored +
                " (content changed from 全拼 to 九键)",
        )
    }
    private const val KEY_MIGRATION_VERSION = "manifest_migration_version"
    private const val MIGRATION_VERSION_CURRENT = 6
    internal const val BUILTIN_PACKAGE_ID = "builtin"

    /** 手写占位文件：归 shared，卸载「五笔 86」时不能跟着删。 */
    private const val HANDWRITING_SCHEMA_FILE = "handwriting.schema.yaml"

    /**
     * 把注册表里某个文件的属主从 [from] 换成 [to]（纯函数，便于单测）。
     *
     * 幂等且**总是剔除 [from]**：[to] 已在属主列表里时也要把 [from] 去掉，否则
     * refreshBuiltinManifest 重新认领过一遍后（两个属主并存），卸载 [from] 仍会
     * 按清单判定把文件删掉。其它属主的声明一律保留，sha256/size 不动
     * ——文件内容没有变化，变的只是"谁负责保留它"。
     *
     * @return true 表示确有改动（[from] 原本在属主列表里）。
     */
    internal fun moveFileClaim(files: JSONObject, fileName: String, from: String, to: String): Boolean {
        val entry = files.optJSONObject(fileName) ?: return false
        val claimants = jsonArrayToList(entry.optJSONArray("claimedBy"))
        if (from !in claimants) return false
        val moved = claimants.filterNot { it == from }
            .let { if (to in it) it else it + to }
        entry.put("claimedBy", JSONArray(moved))
        return true
    }

    /**
     * 把清单里的文件条目从 [from] 移到 [to]（[to] 清单不存在时按内置包补骨架）。
     *
     * 与 [moveFileClaim] 配套：注册表与各包清单必须同步，否则卸载 [from] 时
     * 仍会按清单判定归属。
     */
    private suspend fun moveFileBetweenManifests(context: Context, fileName: String, from: String, to: String) {
        val fromManifest = loadManifest(context, from)
        val fromFiles = fromManifest?.optJSONObject("files")
        if (fromManifest != null && fromFiles != null && fromFiles.has(fileName)) {
            fromFiles.remove(fileName)
            saveManifest(context, from, fromManifest)
        }
        val toManifest = loadManifest(context, to) ?: JSONObject().apply {
            put("schemeId", to)
            put("displayName", BuiltinPackages.displayName(to))
            put("version", "")
            put("installedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
            put("fromMarket", false)
            put("legacy", true)
        }
        val toFiles = toManifest.optJSONObject("files") ?: JSONObject()
        if (toFiles.has(fileName)) return
        val rimeFile = File(SchemaManager.getRimeDir(context), fileName)
        if (!rimeFile.isFile) return
        val sha = SchemaManager.fileSha256(rimeFile) ?: return
        toFiles.put(fileName, JSONObject().apply {
            put("sha256", sha)
            put("size", rimeFile.length())
        })
        toManifest.put("files", toFiles)
        saveManifest(context, to, toManifest)
    }

    /**
     * v6 迁移：把手写占位文件的归属从 `builtin_wubi86` 移到 `builtin_shared`。
     *
     * 背景：手写不经过 rime 引擎、模型在应用内管理，占位 schema 只为让方案列表发现它。
     * 旧版本把它算进五笔包，卸载「五笔 86」会连带删掉它，手写入口随之消失。
     *
     * 只改归属，不启用方案、不动用户自定义顺序。
     */
    private suspend fun migrateHandwritingSchemaOwnership(context: Context) {
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: throw IllegalStateException("registry files missing")
        val moved = moveFileClaim(files, HANDWRITING_SCHEMA_FILE, BuiltinPackages.WUBI86, BuiltinPackages.SHARED)
        if (moved) {
            registry.put("files", files)
            saveRegistry(context, registry)
        }
        // Keep both manifests consistent when the registry has already been updated.
        moveFileBetweenManifests(context, HANDWRITING_SCHEMA_FILE, BuiltinPackages.WUBI86, BuiltinPackages.SHARED)
        if (moved) Log.i(TAG, "v6 migration: handwriting schema ownership moved to builtin_shared")
    }

    /**
     * 确保 market/builtin/ 目录存在，若不存在则从已安装的内置方案文件创建。
     * 仅在首次或目录缺失时执行。
     */
    private suspend fun ensureBuiltinBackup(context: Context) {
        withContext(Dispatchers.IO) {
            val builtinDir = SchemaManager.getMarketDir(context, BUILTIN_PACKAGE_ID)
            if (builtinDir.exists() && builtinDir.listFiles()?.isNotEmpty() == true) return@withContext
            val rimeDir = SchemaManager.getRimeDir(context)
            builtinDir.mkdirs()
            val manifestFile = getManifestFile(context, BUILTIN_PACKAGE_ID)
            if (!manifestFile.exists()) return@withContext
            val manifest = JSONObject(manifestFile.readText())
            val files = manifest.optJSONObject("files") ?: return@withContext
            val keys = files.keys()
            while (keys.hasNext()) {
                val fn = keys.next() as String
                val src = File(rimeDir, fn)
                copyToBuiltinBackup(src, builtinDir, fn)
            }
        }
    }

    /** 迁移 .manifests/ 和 .registry.json 从 rime/ 到 filesDir/。 */
    private suspend fun migrateManifestsLocation(context: Context) = withContext(Dispatchers.IO) {
        val rimeDir = SchemaManager.getRimeDir(context)
        val oldManifests = File(rimeDir, MANIFESTS_DIR)
        val oldRegistry = File(rimeDir, REGISTRY_FILE)
        val newManifests = getManifestsDir(context)
        val newRegistry = getRegistryFile(context)

        if (oldManifests.exists()) {
            check(newManifests.isDirectory || newManifests.mkdirs())
            for (file in checkNotNull(oldManifests.listFiles())) {
                if (!file.isFile || file.extension != "json") continue
                mergeLegacyMetadata(file, File(newManifests, file.name), registry = false)
            }
            if (oldManifests.list()?.isEmpty() == true) check(oldManifests.delete())
        }
        if (oldRegistry.exists()) mergeLegacyMetadata(oldRegistry, newRegistry, registry = true)
    }

    internal fun mergeLegacyMetadata(source: File, target: File, registry: Boolean) {
        if (!target.exists()) {
            check(source.renameTo(target)) { "Cannot move $source" }
            return
        }
        val old = JSONObject(source.readText()).getJSONObject("files")
        val current = JSONObject(target.readText())
        val files = current.getJSONObject("files")
        for (name in old.keys()) {
            if (!files.has(name)) {
                files.put(name, old.get(name))
            } else if (registry) {
                val entry = files.getJSONObject(name)
                val owners = jsonArrayToList(entry.getJSONArray("claimedBy")) +
                    jsonArrayToList(old.getJSONObject(name).getJSONArray("claimedBy"))
                entry.put("claimedBy", JSONArray(owners.distinct()))
            }
        }
        RimeConfigHelper.writeTextIfChanged(target, current.toString(2))
        check(source.delete()) { "Cannot remove migrated $source" }
    }

    internal fun splitBuiltinClaims(allFiles: JSONObject) {
        val keyList = buildList {
            val it = allFiles.keys()
            while (it.hasNext()) add(it.next())
        }
        for (fn in keyList) {
            val entry = allFiles.getJSONObject(fn)
            val claimants = jsonArrayToList(entry.optJSONArray("claimedBy"))
            if (BUILTIN_PACKAGE_ID !in claimants) continue
            val rest = claimants.filter { it != BUILTIN_PACKAGE_ID }
            if (rest.isEmpty()) allFiles.remove(fn) else entry.put("claimedBy", JSONArray(rest))
        }
    }

    private suspend fun migrateBuiltinPackages(context: Context) {
        val registry = loadRegistry(context)
        splitBuiltinClaims(registry.getJSONObject("files"))
        saveRegistry(context, registry)
        val legacy = getManifestFile(context, BUILTIN_PACKAGE_ID)
        if (legacy.exists()) check(legacy.delete())
    }

    private val migrationMutex = Mutex()

    suspend fun migrateLegacySchemas(context: Context) {
        migrationMutex.withLock { migrateLegacySchemasLocked(context) }
    }

    internal suspend fun initializeSchemas(context: Context, copyAssets: () -> Unit) {
        migrationMutex.withLock {
            OwnerPruneMigration.runIfNeeded(context)
            val migrated = migrateLegacySchemasLocked(context, refresh = false)
            copyAssets()
            if (migrated) refreshBuiltinManifest(context)
        }
    }

    private suspend fun migrateLegacySchemasLocked(context: Context, refresh: Boolean = true): Boolean = withContext(Dispatchers.IO) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val prevVersion = prefs.getInt(KEY_MIGRATION_VERSION, 0)
        try {
            migrateManifestsLocation(context)
            // 迁移时不能让 loadRegistry 的空表兜底覆盖尚可恢复的注册表。
            val registry = getRegistryFile(context)
            if (registry.exists()) JSONObject(registry.readText()).getJSONObject("files")
            if (prevVersion < 4) migrateBuiltinPackages(context)
            if (prevVersion == 4) rolloverPinyinSimpPackage(context)
            if (prevVersion >= 4) ensureBuiltinBackup(context)
            if (refresh || prevVersion < MIGRATION_VERSION_CURRENT) refreshBuiltinManifestInternal(context)
            if (prevVersion < 6) migrateHandwritingSchemaOwnership(context)
            // v4 已拆分聚合包，不再执行会覆盖外部文件归属的 v2 重建。
            if (prevVersion < MIGRATION_VERSION_CURRENT) {
                check(prefs.edit().putInt(KEY_MIGRATION_VERSION, MIGRATION_VERSION_CURRENT).commit())
            }
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "legacy migration failed, will retry", e)
            false
        }
    }

    // ── Market Package Listing ──

    /** 判断文件是否为用户数据或系统配置（不应被清单追踪，卸载时不应被删除）。 */
    internal fun isUserDataFile(relPath: String): Boolean {
        if (relPath.startsWith("build/")) return true
        if (relPath.contains(".userdb")) return true
        if (relPath.endsWith(".custom.yaml")) return true
        if (relPath == "installation.yaml") return true
        if (relPath == "custom_phrase.txt") return true
        if (relPath == "xime.custom.yaml") return true
        // themes/ 存放用户导入或自定义的背景图片，不应被清单追踪
        if (relPath.startsWith("themes/")) return true
        return false
    }

    /** 备份文件到 market/builtin/，确保嵌套路径的父目录存在（如 lua/t9_preedit.lua）。 */
    internal fun copyToBuiltinBackup(src: File, builtinDir: File, relPath: String) {
        if (!src.exists()) return
        val dest = File(builtinDir, relPath)
        dest.parentFile?.mkdirs()
        src.copyTo(dest, overwrite = true)
    }

    /**
     * 扫描 rime/ 下未被任何包（registry）追踪的文件，追加到 builtin 清单和注册表中。
     *
     * APP 更新后新版 assets 可能新增了文件，但 builtin 清单仅在首次迁移时创建一次，
     * 新增文件不会被追踪，导致卸载 builtin 包时删不干净。每次安装前调用此函数，
     * 可确保所有内置文件都在清单中。
     *
     * 用户数据文件（.userdb/、*.custom.yaml、installation.yaml、custom_phrase.txt）
     * 不会被追踪，确保卸载时不被误删。
     */
    suspend fun refreshBuiltinManifest(context: Context) {
        withContext(Dispatchers.IO) {
            try {
                refreshBuiltinManifestInternal(context)
            } catch (e: Exception) {
                // 备份/刷新失败不应中断安装流程或导致崩溃，只记录日志
                Log.e(TAG, "refreshBuiltinManifest failed", e)
            }
        }
    }

    private suspend fun refreshBuiltinManifestInternal(context: Context) {
        val rimeDir = SchemaManager.getRimeDir(context)
        if (!rimeDir.exists()) return

        // 先纠正历史误认领：旧版本把用户手拷进 rime/ 的第三方方案包
        // 一并算进了 builtin_shared，导致分组显示错、卸载内置包时连删用户方案。
        releaseMisclaimedBuiltinFiles(context)

        val registry = loadRegistry(context)
        val allFiles = registry.optJSONObject("files") ?: JSONObject()

        // 找出 rime/ 中未被任何包追踪且非用户数据的文件
        val untracked = mutableMapOf<String, File>()
        rimeDir.walkTopDown().forEach { f ->
            if (!f.isFile) return@forEach
            val relPath = f.toRelativeString(rimeDir).replace('\\', '/')
            if (isProtectedSystemFile(relPath)) return@forEach
            if (isUserDataFile(relPath)) return@forEach
            if (allFiles.has(relPath)) return@forEach
            untracked[relPath] = f
        }

        if (untracked.isNotEmpty()) {
            // 只有出现在 app 内置资产里的文件才归内置包；其余（用户手拷进 rime/ 的第三方
            // 方案包）一律**不追踪**，否则会被塞进 builtin_shared，界面上表现为
            // 「万象拼音来自内置共享资源」这种错误分组，卸载内置包时还会误删用户方案。
            val assetNames = runCatching { RimeSharedFiles.allAssetNames(context) }.getOrNull()
            val groups = untracked.entries
                .filter { BuiltinPackages.isBuiltinAsset(it.key, assetNames) }
                .groupBy { BuiltinPackages.packageFor(it.key) }
            for ((packageId, entries) in groups) {
                val existingManifest = loadManifest(context, packageId)
                val fileEntries = existingManifest?.optJSONObject("files") ?: JSONObject()
                for ((relPath, file) in entries) {
                    val sha256 = SchemaManager.fileSha256(file) ?: continue
                    fileEntries.put(relPath, JSONObject().apply {
                        put("sha256", sha256)
                        put("size", file.length())
                    })
                    allFiles.put(relPath, JSONObject().apply {
                        put("sha256", sha256)
                        put("size", file.length())
                        put("claimedBy", JSONArray(listOf(packageId)))
                    })
                }
                val manifest = existingManifest ?: JSONObject().apply {
                    put("schemeId", packageId)
                    put("displayName", BuiltinPackages.displayName(packageId))
                    put("version", "")
                    put("installedAt",
                        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
                    put("fromMarket", false)
                    put("legacy", true)
                }
                manifest.put("version", readPackageVersion(rimeDir, packageId))
                manifest.put("files", fileEntries)
                saveManifest(context, packageId, manifest)
            }

            registry.put("files", allFiles)
            saveRegistry(context, registry)
            Log.i(TAG, "refreshBuiltinManifest: added ${untracked.size} untracked files across ${groups.size} packages")
        }

        // assets 更新但文件没变化时也同步版本号
        for (packageId in BuiltinPackages.ALL) {
            val manifest = loadManifest(context, packageId) ?: continue
            val version = readPackageVersion(rimeDir, packageId)
            val displayName = BuiltinPackages.displayName(packageId)
            if (manifest.optString("version") != version || manifest.optString("displayName") != displayName) {
                manifest.put("displayName", displayName)
                manifest.put("version", version)
                saveManifest(context, packageId, manifest)
            }
        }
    }

    /**
     * 解除内置包对**非内置文件**的认领（历史数据纠正）。
     *
     * 旧版 refreshBuiltinManifest 会把 rime/ 里所有未被追踪的文件塞进
     * builtin_shared（`packageFor` 的兜底分支）。用户手拷进来的第三方方案包
     * 因此被内置包"认领"：分组显示成「来自内置共享资源」，卸载内置包时还会
     * 连带删除用户方案。这里按 assets 实际文件表把这类误认领清掉。
     */
    private suspend fun releaseMisclaimedBuiltinFiles(context: Context) {
        val assetNames = runCatching { RimeSharedFiles.allAssetNames(context) }.getOrNull() ?: return
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: return
        var changed = false
        // 先收集再删除：JSONObject 的 keySet 是活视图，边遍历边 remove 会抛
        // ConcurrentModificationException（真机实测，整个 refresh 就此中断）
        val toDrop = mutableListOf<String>()
        val toRewrite = mutableListOf<Pair<JSONObject, List<String>>>()
        val keys = files.keys()
        while (keys.hasNext()) {
            val fn = keys.next() as String
            if (BuiltinPackages.isBuiltinAsset(fn, assetNames)) continue
            val entry = files.optJSONObject(fn) ?: continue
            val claimants = jsonArrayToList(entry.optJSONArray("claimedBy"))
            val remaining = claimants.filter { !BuiltinPackages.isBuiltin(it) }
            if (remaining.size == claimants.size) continue
            if (remaining.isEmpty()) toDrop.add(fn) else toRewrite.add(entry to remaining)
        }
        for (fn in toDrop) files.remove(fn)
        for ((entry, remaining) in toRewrite) entry.put("claimedBy", JSONArray(remaining))
        changed = toDrop.isNotEmpty() || toRewrite.isNotEmpty()
        if (changed) {
            registry.put("files", files)
            saveRegistry(context, registry)
            Log.i(TAG, "releaseMisclaimedBuiltinFiles: unclaimed non-builtin files")
        }
        // 各内置包清单同步剔除这些条目，避免卸载时仍按清单删除
        for (packageId in BuiltinPackages.ALL) {
            val manifest = loadManifest(context, packageId) ?: continue
            val mf = manifest.optJSONObject("files") ?: continue
            var dirty = false
            val fk = mf.keys()
            val toRemove = mutableListOf<String>()
            while (fk.hasNext()) {
                val fn = fk.next() as String
                if (!BuiltinPackages.isBuiltinAsset(fn, assetNames)) toRemove.add(fn)
            }
            for (fn in toRemove) {
                mf.remove(fn)
                dirty = true
            }
            if (mf.length() == 0 && (packageId == BuiltinPackages.WUBI86 || packageId == BuiltinPackages.PINYIN_SIMP)) {
                deleteManifest(context, packageId)
            } else if (dirty) {
                saveManifest(context, packageId, manifest)
            }
        }
    }

    private fun readPackageVersion(rimeDir: File, packageId: String): String {
        val schema = BuiltinPackages.versionSchema(packageId) ?: return ""
        val file = File(rimeDir, "$schema.schema.yaml")
        if (!file.isFile) return ""
        return try {
            val line = file.useLines { lines ->
                lines.firstOrNull { it.trimStart().startsWith("version:") }
            } ?: return ""
            line.substringAfter("version:").substringBefore('#').trim().trim('"')
        } catch (_: Exception) {
            ""
        }
    }

    /**
     * schemaId → 所属包 的完整映射。
     *
     * 以注册表为准（每份方案文件的 claimedBy）；未被任何包认领的方案
     * （用户直接拷进 rime/ 的）不出现在结果里，界面会归到「未归类」分组。
     * 同一 schema 被多个包声明时取**第一个**，与卸载逻辑的判定保持一致。
     */
    suspend fun schemaPackageMapping(context: Context): Map<String, String> =
        withContext(Dispatchers.IO) {
            val registry = loadRegistry(context)
            val files = registry.optJSONObject("files") ?: return@withContext emptyMap()
            val result = mutableMapOf<String, String>()
            val keys = files.keys()
            while (keys.hasNext()) {
                val fn = keys.next() as String
                if (!fn.endsWith(".schema.yaml")) continue
                val sid = fn.removeSuffix(".schema.yaml")
                if (sid.contains('/')) continue
                val entry = files.optJSONObject(fn) ?: continue
                val claimants = entry.optJSONArray("claimedBy")?.let(::jsonArrayToList).orEmpty()
                val owner = claimants.firstOrNull() ?: continue
                result[sid] = owner
            }
            result
        }

    /** 从注册表查询指定 schemaId 所属的包 ID。 */
    suspend fun getPackageIdForSchema(context: Context, schemaId: String): String? = withContext(Dispatchers.IO) {
        val registry = loadRegistry(context)
        val files = registry.optJSONObject("files") ?: return@withContext null
        val entry = files.optJSONObject("$schemaId.schema.yaml") ?: return@withContext null
        val claimants = entry.optJSONArray("claimedBy") ?: return@withContext null
        return@withContext if (claimants.length() > 0) claimants.getString(0) else null
    }

    data class MarketPackageInfo(
        val packageId: String,
        val displayName: String,
        val version: String,
        val schemaCount: Int,
        val fileCount: Int,
    )

    /** 获取所有已安装方案的包信息（从清单目录读取）。 */
    suspend fun getInstalledPackages(context: Context): List<MarketPackageInfo> = withContext(Dispatchers.IO) {
        val manifestDir = getManifestsDir(context)
        if (!manifestDir.exists()) return@withContext emptyList()

        manifestDir.listFiles { f -> f.name.endsWith(".json") }
            ?.mapNotNull { file ->
                try {
                    val manifest = JSONObject(file.readText())
                    val files = manifest.optJSONObject("files") ?: JSONObject()
                    val schemaCount = files.keys().asSequence().count { key ->
                        (key as String).endsWith(".schema.yaml")
                    }
                    val id = manifest.getString("schemeId")
                    MarketPackageInfo(
                        packageId = id,
                        displayName = manifest.optString("displayName", id),
                        version = manifest.optString("version", ""),
                        schemaCount = schemaCount,
                        fileCount = files.length(),
                    )
                } catch (_: Exception) { null }
            }?.sortedBy { it.displayName } ?: emptyList()
    }

    // ── Utilities ──

    internal fun jsonArrayToList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val result = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            result.add(arr.getString(i))
        }
        return result
    }
}
