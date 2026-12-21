package com.kingzcheung.xime.settings

import android.content.Context
import com.kingzcheung.xime.rime.RimeConfigHelper
import com.kingzcheung.xime.rime.RimeEngine
import com.kingzcheung.xime.ui.keyboard.isT9Schema
import com.kingzcheung.xime.util.FileLogger
import java.io.File

/**
 * 导入的词库管理：每个导入的细胞词库独立存一份源文件，另有一份合并表供 librime 读取。
 *
 * 为什么分两层：
 * - **源文件**（`imported/<slug>.txt`）是"这个导入词库"的真实内容，可按词库单独
 *   查看、搜索、编辑、删除条目，也可整库删除；
 * - **合并表**（`imported_dicts.txt`）是全部源文件的并集，作为唯一的
 *   `table_translator@imported_dicts` 的 stabledb 交给 librime。
 *
 * 只注册一个翻译器而不是每个词库一个：每加一个 `table_translator@X` 都要改所有方案的
 * custom.yaml 并重新部署，词库增删会变成成倍的部署开销；合并表让"增删词库"退化为
 * "重写一个文本文件 + 一次部署"。
 *
 * 不用 userdb 而用 stabledb：userdb 是输入时学习的可变库，导入内容混进去就再也
 * 分不清哪些是用户自己打的、哪些是导入的，也无法按来源整库撤销。
 */
object ImportedDictStore {

    private const val TAG = "ImportedDictStore"

    /** 源文件目录（相对 rime 目录）。 */
    private const val SOURCE_DIR = "imported"

    /** 合并表名（`user_dict` 声明的名字，对应 rime 目录下的 `imported_dicts.txt`）。 */
    const val MERGED_NAME = "imported_dicts"

    /** 单库词条上限，防御性上限（官方最大包约 3 万条）。 */
    internal const val MAX_ENTRIES = 500_000

    /** 一个导入的词库。 */
    data class ImportedDict(
        /** 文件内标识（`imported/<slug>.txt` 的 slug），删除/编辑按它定位。 */
        val slug: String,
        /** 展示名：细胞词库自带的标题，缺失时用 slug。 */
        val displayName: String,
        /** 词条数。 */
        val count: Int,
        /** 源文件最近修改时间（毫秒）。 */
        val lastModified: Long,
    )

    private fun rimeDir(context: Context): File = SchemaManager.getRimeDir(context)

    private fun sourceDir(context: Context): File = File(rimeDir(context), SOURCE_DIR)

    private fun sourceFile(context: Context, slug: String): File = File(sourceDir(context), "$slug.txt")

    private fun mergedFile(context: Context): File = File(rimeDir(context), "$MERGED_NAME.txt")

    // ── 列举 / 读取 ──

    /** 列出全部导入的词库，按名称排序。 */
    fun list(context: Context): List<ImportedDict> {
        val dir = sourceDir(context)
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") } ?: return emptyList()
        return files.mapNotNull { f ->
            val slug = f.name.removeSuffix(".txt")
            if (slug.isEmpty()) return@mapNotNull null
            val entries = runCatching { parseSource(f) }.getOrNull() ?: return@mapNotNull null
            ImportedDict(
                slug = slug,
                displayName = entries.first,
                count = entries.second.size,
                lastModified = f.lastModified(),
            )
        }.sortedBy { it.displayName }
    }

    /** 读某个导入词库的全部词条。 */
    fun readEntries(context: Context, slug: String): List<DictEntry> =
        runCatching { parseSource(sourceFile(context, slug)).second }.getOrDefault(emptyList())

    /**
     * 源文件格式：第一行 `# name <展示名>`，其余为 `词<TAB>码`。
     *
     * 展示名写进文件而不是另外存偏好，是为了让"文件在手就能恢复全部信息"——
     * 用户把 rime 目录备份走再搬回来，列表里仍然显示原来的词库名。
     */
    private fun parseSource(file: File): Pair<String, List<DictEntry>> {
        var name = ""
        val entries = mutableListOf<DictEntry>()
        file.forEachLine { raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("# name ") -> name = line.removePrefix("# name ").trim()
                line.startsWith("#") -> {}
                else -> {
                    val parts = line.split('\t')
                    if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                        entries += DictEntry(parts[0], parts[1])
                    }
                }
            }
        }
        return (name.ifBlank { file.nameWithoutExtension }) to entries
    }

    private fun writeSource(context: Context, slug: String, displayName: String, entries: List<DictEntry>) {
        val dir = sourceDir(context)
        dir.mkdirs()
        sourceFile(context, slug).writeText(buildString {
            append("# name ").append(displayName.replace('\n', ' ')).append('\n')
            for (e in entries) append(e.word).append('\t').append(e.code).append('\n')
        }, Charsets.UTF_8)
    }

    // ── 导入 / 删除 ──

    /** 导入结果。 */
    data class ImportResult(val dict: ImportedDict, val imported: Int)

    /**
     * 导入一个细胞词库为独立的导入词库。
     *
     * @param bytes 已读取的 `.scel` 内容
     * @param slug  文件标识；调用方负责从词库名派生并保证唯一
     */
    fun import(context: Context, bytes: ByteArray, slug: String): ImportResult {
        val (name, entries) = SogouScelParser.parseToDictEntries(bytes)
        if (entries.isEmpty()) error("没有从这个词库里解析出任何词条")
        val unique = entries.distinctBy { it.word + "\u0000" + it.code }
        if (unique.size > MAX_ENTRIES) error("词条过多，超过 $MAX_ENTRIES 条上限")
        writeSource(context, slug, name, unique)
        rebuildMerged(context)
        registerTranslators(context)
        deploy(context)
        val dict = ImportedDict(slug, name.ifBlank { slug }, unique.size, sourceFile(context, slug).lastModified())
        FileLogger.i(TAG, "imported '$name' as $slug: ${unique.size} entries")
        return ImportResult(dict, unique.size)
    }

    /**
     * 手工往某个导入词库追加/更新一条词。
     *
     * @return 追加后该词库的条数
     */
    fun addEntry(context: Context, slug: String, word: String, code: String): Int {
        val w = word.trim()
        val c = code.trim().replace("\t", "").replace("\n", "")
        require(w.isNotEmpty()) { "词不能为空" }
        require(c.isNotEmpty()) { "编码不能为空" }
        val existing = list(context).find { it.slug == slug } ?: error("词库不存在")
        val entries = readEntries(context, slug).toMutableList()
        // 同词同码视为更新，不重复追加
        val idx = entries.indexOfFirst { it.word == w && it.code == c }
        if (idx < 0) entries += DictEntry(w, c)
        writeSource(context, slug, existing.displayName, entries)
        rebuildMerged(context)
        deploy(context)
        return entries.size
    }

    /** 删除指定的导入词库（可一次多个）。 */
    fun delete(context: Context, slugs: Collection<String>): Int {
        var removed = 0
        for (slug in slugs) {
            if (runCatching { sourceFile(context, slug).delete() }.getOrDefault(false)) removed++
        }
        if (removed > 0) {
            rebuildMerged(context)
            // 一个都不剩时把翻译器也撤掉，并删掉空的合并表
            if (list(context).isEmpty()) {
                mergedFile(context).delete()
                unregisterTranslators(context)
            }
            deploy(context)
            FileLogger.i(TAG, "deleted $removed imported dict(s)")
        }
        return removed
    }

    // ── 词条编辑 ──

    /** 保存某导入词库的完整词条列表（改词/改码/删词后调用）。 */
    fun saveEntries(context: Context, slug: String, displayName: String, entries: List<DictEntry>) {
        writeSource(context, slug, displayName, entries)
        rebuildMerged(context)
        deploy(context)
    }

    /** 把一批词库的并集写进合并表；无源文件时清空。纯文件操作，不部署。 */
    internal fun rebuildMerged(context: Context) {
        val all = list(context).flatMap { readEntries(context, it.slug) }
        val target = mergedFile(context)
        if (all.isEmpty()) {
            target.delete()
            return
        }
        val unique = all.distinctBy { it.word + "\u0000" + it.code }
        // 合并表同时写连写全拼与九键数字码：九键把数字串直接当查表键，
        // 只写全拼码的导入词在九键里永远命不中（issue #1369 的同类症状）。
        target.writeText(ImportedDictPatch.buildMergedTable(unique), Charsets.UTF_8)
    }

    // ── 导入 / 导出文本码表 ──

    /**
     * 把某个导入词库导出成文本码表（`词<TAB>码`，标准 Rime tabledb 格式）。
     * 与其它用户词库的导出格式一致，可直接再导入回来。
     */
    fun exportText(context: Context, slug: String): String {
        val name = list(context).find { it.slug == slug }?.displayName ?: slug
        return buildString {
            append("# name ").append(name).append('\n')
            for (e in readEntries(context, slug)) {
                append(e.word).append('\t').append(e.code).append('\n')
            }
        }
    }

    /**
     * 从文本码表新建一个导入词库（`词<TAB>码` 或 `词<TAB>码<TAB>频率`，`#` 开头为注释）。
     *
     * @return 新建的导入词库
     */
    fun importText(context: Context, displayName: String, text: String, slug: String): ImportedDict {
        val entries = mutableListOf<DictEntry>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val parts = line.split('\t')
            if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                entries += DictEntry(parts[0].trim(), parts[1].trim())
            }
        }
        require(entries.isNotEmpty()) { "没有从文件里解析出任何词条" }
        val unique = entries.distinctBy { it.word + "\u0000" + it.code }
        if (unique.size > MAX_ENTRIES) error("词条过多，超过 $MAX_ENTRIES 条上限")
        writeSource(context, slug, displayName.ifBlank { slug }, unique)
        rebuildMerged(context)
        registerTranslators(context)
        deploy(context)
        return ImportedDict(slug, displayName.ifBlank { slug }, unique.size, sourceFile(context, slug).lastModified())
    }

    // ── 方案注册 ──

    /**
     * 在已启用方案的 custom.yaml 里挂上 `table_translator@imported_dicts`。
     *
     * 与 [PersonalDictManager.applyCustomPhraseTranslator] 共用 `engine/translators/+`
     * 列表（见 [ImportedDictPatch]），只是配置段与质量分不同：导入词库是"补充词表"，
     * 排序应低于用户自己的快捷短语。
     */
    internal fun registerTranslators(context: Context) {
        val rimeDir = rimeDir(context)
        // 九键判定依赖 keyboard.<section>.schemas 绑定，先确保配置已载入（带缓存戳，重复调用便宜）。
        runCatching { KeysConfigHelper.loadConfig(context) }
        for (schemaId in SchemaManager.getEnabledSchemas(context)) {
            if (com.kingzcheung.xime.ui.keyboard.isHandwritingSchema(schemaId)) continue
            runCatching { patchSchema(rimeDir, schemaId, enable = true) }
                .onFailure { FileLogger.w(TAG, "register translator failed for $schemaId: ${it.message}") }
        }
    }

    /** 撤掉所有方案里的导入词库翻译器。 */
    internal fun unregisterTranslators(context: Context) {
        val rimeDir = rimeDir(context)
        for (schemaId in SchemaManager.getEnabledSchemas(context)) {
            runCatching { patchSchema(rimeDir, schemaId, enable = false) }
                .onFailure { FileLogger.w(TAG, "unregister translator failed for $schemaId: ${it.message}") }
        }
    }

    /**
     * 把导入词库翻译器补丁写进 / 摘出方案的 custom.yaml。
     *
     * 复用 [ImportedDictPatch] 的拼装：快捷短语已经占用了 `engine/translators/+` 键，
     * 这里只往那个列表里**并入**本功能的一项，不再另建同名键（重复键会静默丢一边）。
     * 写入走原子替换，避免半截文件让整份补丁被 librime 丢弃。
     */
    private fun patchSchema(rimeDir: File, schemaId: String, enable: Boolean) {
        val custom = File(rimeDir, "$schemaId.custom.yaml")
        // 读失败按空文件处理会覆盖掉用户内容，这里直接放弃本次写入。
        val existing = if (custom.isFile) {
            runCatching { custom.readText(Charsets.UTF_8) }.getOrElse { e ->
                FileLogger.w(TAG, "read $schemaId.custom.yaml failed: ${e.message}")
                return
            }
        } else {
            ""
        }
        if (existing.isBlank() && !enable) return
        val next = ImportedDictPatch.patchCustomYaml(
            existing,
            enable = enable,
            t9 = isT9Schema(schemaId),
        )
        if (next == existing) return
        ImportedDictPatch.write(custom, next)
    }

    /**
     * 触发部署让新词库生效，并重建输入会话。
     *
     * 部署会销毁 librime 的输入会话；不重建的话当前会话还挂在旧的翻译器列表上，
     * 表现为"导入成功了但打字完全不出这些词"，要等下次启动才生效。
     */
    private fun deploy(context: Context) {
        runCatching { RimeConfigHelper.ensureDeployment(context) }
            .onFailure { FileLogger.w(TAG, "deploy after imported-dict change failed: ${it.message}") }
        runCatching {
            if (RimeEngine.isInitialized()) RimeEngine.getInstance().recreateSession()
        }.onFailure { FileLogger.w(TAG, "recreate session failed: ${it.message}") }
    }

    /** 由词库名派生文件 slug：保留字母数字与汉字，其余替换为下划线。 */
    internal fun slugOf(displayName: String): String {
        val base = displayName.map { c ->
            if (c.isLetterOrDigit()) c else '_'
        }.joinToString("").trim('_')
        return base.ifBlank { "dict" }.take(48)
    }

    /** 保证 slug 不与已有词库冲突：重名时追加 -2、-3… */
    internal fun uniqueSlug(context: Context, displayName: String): String {
        val base = slugOf(displayName)
        val existing = list(context).map { it.slug }.toSet()
        if (base !in existing) return base
        var i = 2
        while ("$base-$i" in existing) i++
        return "$base-$i"
    }
}
