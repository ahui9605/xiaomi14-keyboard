package com.kingzcheung.xime.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import java.io.File
import java.nio.file.Files

/**
 * Rime 数据目录切换。
 *
 * 默认是私有 files/rime；自定义目录通过把 files/rime 换成指向真实目录的
 * 符号链接实现，这样现有全部文件操作和 librime 路径都无需改动。自定义目录
 * 在应用私有目录之外时，需要 MANAGE_EXTERNAL_STORAGE（所有文件访问权限）。
 */
object RimeStorage {

    private const val PREFS = "rime_storage"
    private const val KEY_CUSTOM_DIR = "custom_dir"
    private const val BACKUP_PREFIX = "rime_default_backup_"

    fun defaultDir(context: Context): File = File(context.filesDir, "rime")

    fun customTarget(context: Context): File? {
        val path = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_DIR, null).orEmpty()
        if (path.isBlank()) return null
        return File(path).takeIf { it.isAbsolute && it.isDirectory }
    }

    fun isCustom(context: Context): Boolean =
        Files.isSymbolicLink(defaultDir(context).toPath())

    fun currentPath(context: Context): String =
        customTarget(context)?.absolutePath ?: defaultDir(context).absolutePath

    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    /** 「所有文件访问」不可用时的提示（BRO-465 起清单里去掉了这条权限）。 */
    const val ALL_FILES_ACCESS_UNAVAILABLE_HINT =
        "这个版本没有「所有文件访问」权限，数据存储位置不能改，词库照常放在应用自己的目录里。"

    /**
     * Android 11+ 上清单里没声明 MANAGE_EXTERNAL_STORAGE：系统授权页里根本没有本应用，
     * 跳过去也授权不了。入口据此直接提示，不再跳页。以后把权限加回来，这里自动变 false。
     */
    fun allFilesAccessUnavailable(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val declared = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager
                .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions
                ?.contains("android.permission.MANAGE_EXTERNAL_STORAGE") == true
        }.getOrDefault(false)
        return !declared
    }

    /**
     * 词库挪到了外部目录、但现在读不到了（典型：老用户用旧版把词库挪到 /sdcard，
     * 升级到去掉 MANAGE_EXTERNAL_STORAGE 的版本后权限被收回）。
     * 判据：files/rime 是符号链接，且通过它读不到 default.yaml。
     */
    fun customDirUnreadable(context: Context): Boolean {
        if (!isCustom(context)) return false
        return !canReadRimeDir(defaultDir(context))
    }

    /** 能从 [dir] 真正读出 default.yaml 的第一个字节才算可读（只看存在不够：权限收回后 stat 可能还成功）。 */
    internal fun canReadRimeDir(dir: File): Boolean = runCatching {
        val yaml = File(dir, "default.yaml")
        yaml.isFile && yaml.inputStream().use { it.read() } >= 0
    }.getOrDefault(false)

    /** 点「数据存储位置」时、清单里没有「所有文件访问」权限时的提示。 */
    fun allFilesAccessUnavailableHint(context: Context): String {
        if (!isCustom(context)) return ALL_FILES_ACCESS_UNAVAILABLE_HINT
        val path = customTarget(context)?.absolutePath
            ?: context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_DIR, null)
            ?: runCatching { Files.readSymbolicLink(defaultDir(context).toPath()).toString() }.getOrNull()
            ?: "?"
        return if (customDirUnreadable(context)) {
            "词库在 $path，这个版本没有「所有文件访问」权限，读不到那里，键盘会没有候选。" +
                "点下面的「恢复默认」回到应用自己的目录：内置词库会重新放好（重启后要等一两分钟准备词库）；" +
                "原来目录里的文件不会删，但自造词、自己导入的方案这个版本用不上。"
        } else {
            "词库在 $path，现在还能照常用；这个版本不能再改位置。点下面的「恢复默认」可以搬回应用自己的目录。"
        }
    }

    fun requestAllFilesAccess(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (allFilesAccessUnavailable(context)) return
        val intent = Intent(
            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
            Uri.parse("package:" + context.packageName),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** SAF 选中的目录转真实路径；只支持本地存储。 */
    fun pathFromTreeUri(uri: Uri): File? = runCatching {
        pathFromDocumentId(DocumentsContract.getTreeDocumentId(uri))
    }.getOrNull()

    internal fun pathFromDocumentId(docId: String): File? = runCatching {
        if (docId.startsWith("raw:", ignoreCase = true)) {
            return File(docId.removePrefix("raw:")).takeIf { it.isDirectory }
        }
        val parts = docId.split(':', limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val relative = parts[1].trim('/')
        val root = if (volume.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            File("/storage", volume)
        }
        if (!root.isDirectory) return null
        File(root, relative)
    }.getOrNull()

    @Synchronized
    fun switchTo(context: Context, target: File): Result<Unit> = runCatching {
        val default = defaultDir(context)
        val dest = target.canonicalFile
        require(dest.isDirectory || dest.mkdirs()) { "无法创建目标目录" }
        if (isCustom(context) && customTarget(context)?.canonicalPath == dest.path) {
            return@runCatching
        }
        val privateRoot = context.filesDir.canonicalFile
        require(!dest.path.startsWith(privateRoot.path + File.separator) && dest != privateRoot) {
            "不能选择应用私有数据目录内部"
        }

        // 把现有数据合入目标目录；不覆盖目标里已有文件，避免破坏用户手动修改
        copyTree(default, dest)

        if (!isCustom(context)) {
            val backup = File(context.filesDir, "rime_default_backup_" + System.currentTimeMillis())
            if (!default.renameTo(backup)) error("无法暂存旧数据目录")
            try {
                Files.createSymbolicLink(default.toPath(), dest.toPath())
            } catch (e: Exception) {
                backup.renameTo(default)
                throw e
            }
        } else {
            val previousTarget = customTarget(context)
            Files.deleteIfExists(default.toPath())
            try {
                Files.createSymbolicLink(default.toPath(), dest.toPath())
            } catch (e: Exception) {
                previousTarget?.let { Files.createSymbolicLink(default.toPath(), it.toPath()) }
                throw e
            }
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_CUSTOM_DIR, dest.absolutePath).apply()
        // 符号链接已经生效，切换期间暂存的私有目录副本不再需要；留着会白占几十 MB。
        deleteBackupDirs(context.filesDir)
    }

    @Synchronized
    fun restoreDefault(context: Context): Result<Unit> = runCatching {
        if (!isCustom(context)) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CUSTOM_DIR).apply()
            return@runCatching
        }
        val default = defaultDir(context)
        if (customDirUnreadable(context)) {
            // 外部目录读不到（权限被收回）：没法搬数据，只能放弃它、回到空的私有目录。
            // 下次启动 initializeRimeDataAsync 发现目录里没有方案，会按全新安装整份放内置文件；
            // 外部目录本身一个文件都不动，以后权限回来还能手动导回。
            abandonUnreadableCustomDir(context, default)
            return@runCatching
        }
        val target = customTarget(context) ?: error("自定义目录不可用")
        val temp = File(context.filesDir, "rime_restore_" + System.currentTimeMillis())
        temp.mkdirs()
        copyTree(target, temp)
        Files.deleteIfExists(default.toPath())
        if (!temp.renameTo(default)) error("恢复默认目录失败")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CUSTOM_DIR).apply()
        // 已成功回到私有目录，历史切换备份同样失去用途。
        deleteBackupDirs(context.filesDir)
    }

    /** 只删符号链接本身（不跟进外部目录），换成空的私有目录，并让下次启动重新部署。 */
    private fun abandonUnreadableCustomDir(context: Context, default: File) {
        val lost = runCatching { Files.readSymbolicLink(default.toPath()).toString() }.getOrNull()
        Files.deleteIfExists(default.toPath())
        if (!default.isDirectory && !default.mkdirs()) error("无法建立默认目录")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CUSTOM_DIR).apply()
        SettingsPreferences.setDeploymentHash(context, "")
        com.kingzcheung.xime.util.FileLogger.w(
            "RimeStorage",
            "custom rime dir unreadable (" + lost + "), reset to empty private dir; builtin assets re-seed on next start",
        )
    }

    /**
     * 清理数据目录切换时留在私有目录的旧副本（`rime_default_backup_*`）。
     *
     * 只在 `files/rime` 确实是指向可用目录的符号链接时执行：若链接缺失或目标不可用，
     * 备份可能仍是唯一可恢复的数据，不能删。启动时调用一次即可覆盖旧版本遗留。
     *
     * @return 删除的备份目录数。
     */
    fun cleanupDefaultBackups(context: Context): Int {
        val default = defaultDir(context)
        val linkValid = Files.isSymbolicLink(default.toPath()) && default.isDirectory
        if (!linkValid) return 0
        return deleteBackupDirs(context.filesDir)
    }

    /** 列出可删除的切换备份目录；[linkValid] 为 false 时一个都不能删。 */
    internal fun backupDirsToDelete(filesDir: File, linkValid: Boolean): List<File> {
        if (!linkValid || !filesDir.isDirectory) return emptyList()
        return filesDir.listFiles { f -> f.isDirectory && f.name.startsWith(BACKUP_PREFIX) }
            ?.sortedBy { it.name }
            .orEmpty()
    }

    private fun deleteBackupDirs(filesDir: File): Int {
        var removed = 0
        var freed = 0L
        for (dir in backupDirsToDelete(filesDir, linkValid = true)) {
            val size = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            if (dir.deleteRecursively()) {
                removed++
                freed += size
            }
        }
        if (removed > 0) {
            com.kingzcheung.xime.util.FileLogger.i(
                "RimeStorage",
                "removed " + removed + " stale rime backup dir(s), freed " + freed / 1024 / 1024 + "MB",
            )
        }
        return removed
    }

    private fun copyTree(source: File, dest: File) {
        if (!source.isDirectory) return
        source.walkTopDown().forEach { file ->
            val rel = file.toRelativeString(source).replace('\\', '/')
            if (rel.isEmpty()) return@forEach
            if (rel == "build" || rel.startsWith("build/")) return@forEach
            val out = File(dest, rel)
            if (file.isDirectory) {
                out.mkdirs()
            } else {
                out.parentFile?.mkdirs()
                if (!out.exists()) file.copyTo(out, overwrite = false)
            }
        }
    }
}
