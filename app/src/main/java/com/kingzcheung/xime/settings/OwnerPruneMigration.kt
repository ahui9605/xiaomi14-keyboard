package com.kingzcheung.xime.settings

import android.content.Context
import android.util.Log
import com.kingzcheung.xime.rime.RimeConfigHelper
import org.json.JSONObject
import java.io.File
import java.nio.file.Files

internal object OwnerPruneMigration {
    private const val VERSION_KEY = "owner_prune_version"
    private const val VERSION = 12
    private const val FALLBACK = "rime_ice"
    private val removedFiles = setOf(
        "wubi86.schema.yaml", "wubi86.dict.yaml", "wubi86_extra.dict.yaml", "wubi86_user.dict.yaml",
        "wubi86_pinyin.schema.yaml", "wubi86_trad.schema.yaml", "wubi86_trad_pinyin.schema.yaml",
        "wubi98.schema.yaml", "wubi98.dict.yaml", "double_pinyin.schema.yaml",
        "double_pinyin_abc.schema.yaml", "double_pinyin_flypy.schema.yaml", "double_pinyin_jiajia.schema.yaml",
        "double_pinyin_mspy.schema.yaml", "double_pinyin_sogou.schema.yaml", "double_pinyin_ziguang.schema.yaml",
        "t9.schema.yaml", "t9_pinyin.schema.yaml", "pinyin_simp.dict.yaml",
    )
    private val removedSchemaIds = removedFiles.filter { it.endsWith(".schema.yaml") }
        .mapTo(mutableSetOf("pinyin_simp")) { it.removeSuffix(".schema.yaml") }
    private val derived = Regex("""(?:rime_ice|double_pinyin(?:_[a-z]+)?)_(?:14|17|18)jian(?:_abcde)?""")
    private val bilingualTable = Regex("""cn_en_(abc|double_pinyin|flypy|jiajia|mspy|sogou|ziguang)\.txt""")

    internal data class PruneReport(
        val deletedFiles: Int,
        val rewrittenCustom: Boolean,
        val retry: Boolean = false,
    )

    // Application 和 IME 可能同时开始初始化，标记必须在文件操作完成后写入。
    @Synchronized
    fun runIfNeeded(context: Context) {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        if (prefs.getInt(VERSION_KEY, 0) >= VERSION) return
        try {
            SettingsPreferences.setMinimalPowerMode(context, false)
            SettingsPreferences.setKeyboardLayoutPreset(context, KeyboardLayoutPreset.LAYOUT_26)
            SettingsPreferences.setKeyboardLetterOrder(context, KeyboardLayoutPreset.ORDER_QWERTY)
            SettingsPreferences.setGlideTypingEnabled(context, false)
            SettingsPreferences.setGlideNeuralEnabled(context, false)
            SettingsPreferences.setGlideTraceEnabled(context, false)

            val dir = SchemaManager.getRimeDir(context)
            val report = pruneRimeDirectory(dir)
            if (report.retry) return
            val schema = SettingsPreferences.getCurrentSchema(context)
            if (removedSchema(schema) && !dir.resolve("$schema.schema.yaml").isFile) {
                SettingsPreferences.setCurrentSchema(context, FALLBACK)
            }
            if (report.deletedFiles > 0 || report.rewrittenCustom) {
                SettingsPreferences.setDeploymentHash(context, "")
            }
            check(prefs.edit().putInt(VERSION_KEY, VERSION).commit())
        } catch (e: Exception) {
            Log.e("OwnerPruneMigration", "Rime cleanup failed, will retry", e)
            throw e
        }
    }

    private fun removedSchema(id: String): Boolean =
        id in removedSchemaIds || derived.matches(id)

    // 市场包和用户导入包可能与旧内置方案同名。
    internal fun importedFiles(rimeDir: File): Set<String> {
        val filesDir = checkNotNull(rimeDir.absoluteFile.parentFile)
        fun readFiles(file: File): JSONObject? {
            val text = file.readText()
            return runCatching { JSONObject(text).getJSONObject("files") }
                .onFailure { Log.w("OwnerPruneMigration", "Invalid metadata in $file", it) }
                .getOrNull()
        }
        fun isExternal(id: String) = id != SchemaManifestManager.BUILTIN_PACKAGE_ID && !BuiltinPackages.isBuiltin(id)
        val imported = mutableSetOf<String>()
        // 旧版的包清单和注册表位于 rime/ 内，升级迁移可能还没移动它们。
        for (root in listOf(filesDir, rimeDir)) {
            val registry = SchemaManifestManager.getRegistryFile(root)
            if (registry.exists()) {
                readFiles(registry)?.let { files ->
                    for (name in files.keys()) {
                        val owners = files.optJSONObject(name)?.optJSONArray("claimedBy")
                        if (owners == null || SchemaManifestManager.jsonArrayToList(owners).any(::isExternal)) {
                            imported += name
                        }
                    }
                }
            }
            val manifests = SchemaManifestManager.getManifestsDir(root)
            if (!manifests.exists()) continue
            for (manifest in checkNotNull(manifests.listFiles())) {
                if (manifest.extension != "json" || !isExternal(manifest.nameWithoutExtension)) continue
                val files = readFiles(manifest) ?: continue
                imported += files.keys().asSequence()
            }
        }
        return imported
    }

    internal fun pruneRimeDirectory(rimeDir: File): PruneReport {
        if (!rimeDir.exists() || Files.isSymbolicLink(rimeDir.toPath())) return PruneReport(0, false)
        val imported = runCatching { importedFiles(rimeDir) }.getOrElse {
            Log.w("OwnerPruneMigration", "Cannot determine file ownership, skipping cleanup", it)
            return PruneReport(0, false, retry = true)
        }
        fun isImported(id: String) = "$id.schema.yaml" in imported || "$id.dict.yaml" in imported
        var deleted = 0
        fun prune(dir: File, matches: (String) -> Boolean) {
            if (!dir.exists() || (dir != rimeDir && Files.isSymbolicLink(dir.toPath()))) return
            for (file in checkNotNull(dir.listFiles())) {
                val name = file.name
                if (!file.isFile || Files.isSymbolicLink(file.toPath()) || !matches(name)) continue
                if (file.relativeTo(rimeDir).invariantSeparatorsPath in imported) continue
                check(file.delete()) { "Cannot delete $file" }
                deleted++
            }
        }
        prune(rimeDir) { name ->
            val id = name.substringBefore('.')
            !isImported(id) && (name in removedFiles || (name == "$id.schema.yaml" && derived.matches(id)))
        }
        prune(rimeDir.resolve("en_dicts"), bilingualTable::matches)
        prune(rimeDir.resolve("build")) { name ->
            val id = SchemaManager.compiledSchemaId(name) ?: return@prune false
            val dictionary = "$id.dict.yaml" in removedFiles && (name == "$id.table.bin" || name == "$id.reverse.bin")
            (removedSchema(id) || dictionary) && !isImported(id)
        }

        val custom = rimeDir.resolve("default.custom.yaml")
        if (!custom.isFile || Files.isSymbolicLink(custom.toPath())) return PruneReport(deleted, false)
        val original = custom.readText()
        val updated = SchemaManager.pruneSchemaList(original, listOf(FALLBACK)) {
            !isImported(it) && removedSchema(it)
        }
        return PruneReport(deleted, original != updated && RimeConfigHelper.writeTextIfChanged(custom, updated))
    }

    internal fun pruneDefaultCustomYaml(content: String): String =
        SchemaManager.pruneSchemaList(content, listOf(FALLBACK), ::removedSchema)
}
