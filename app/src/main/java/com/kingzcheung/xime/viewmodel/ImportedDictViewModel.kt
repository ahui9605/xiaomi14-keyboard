package com.kingzcheung.xime.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kingzcheung.xime.settings.DictEntry
import com.kingzcheung.xime.settings.ImportedDictStore
import com.kingzcheung.xime.settings.SogouScelImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ImportedDictUiState(
    val dicts: List<ImportedDictStore.ImportedDict> = emptyList(),
    val isLoading: Boolean = true,
    /** 正在查看词条的导入词库 slug；null 表示只看列表。 */
    val openedSlug: String? = null,
    val openedName: String = "",
    val entries: List<DictEntry> = emptyList(),
    val filtered: List<DictEntry> = emptyList(),
    val query: String = "",
    val busy: Boolean = false,
    val message: String? = null,
    val messageIsError: Boolean = false,
    val pendingImport: PendingImport? = null,
    /** 多选删除：已选中的词条身份键（词 + 码）。 */
    val selectedKeys: Set<String> = emptySet(),
    val selecting: Boolean = false,
    /** 待删除的导入词库 slug 列表（整库删除确认）。 */
    val pendingDeleteSlugs: List<String>? = null,
    val editing: EditingEntry? = null,
    /** 正在「添加词汇」（复用编辑对话框，标题与行为不同）。 */
    val addingNew: Boolean = false,
) {
    data class PendingImport(
        val uri: Uri,
        val dictionaryName: String,
        val count: Int,
        val samples: List<DictEntry>,
    )

    data class EditingEntry(
        val word: String,
        val code: String,
        val newWord: String,
        val newCode: String,
    )
}

/**
 * 「导入词库」页：查看、搜索、编辑、删除用户导入的细胞词库。
 *
 * 与「用户词库」页的区别：用户词库是输入时自动积累的 .userdb，导入词库是
 * 用户主动导入的静态词表，按来源分开存，整库可整体撤销。
 */
class ImportedDictViewModel(application: Application) : AndroidViewModel(application) {
    private val context = application.applicationContext

    private val _uiState = MutableStateFlow(ImportedDictUiState())
    val uiState: StateFlow<ImportedDictUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val dicts = withContext(Dispatchers.IO) { ImportedDictStore.list(context) }
            _uiState.update { it.copy(dicts = dicts, isLoading = false) }
        }
    }

    // ── 查看 / 搜索 ──

    fun open(slug: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(busy = true, query = "", selecting = false, selectedKeys = emptySet())
            }
            val entries = withContext(Dispatchers.IO) { ImportedDictStore.readEntries(context, slug) }
            val name = _uiState.value.dicts.find { it.slug == slug }?.displayName ?: slug
            _uiState.update {
                it.copy(
                    busy = false,
                    openedSlug = slug,
                    openedName = name,
                    entries = entries,
                    filtered = entries,
                )
            }
        }
    }

    fun closeOpened() {
        _uiState.update {
            it.copy(
                openedSlug = null,
                openedName = "",
                entries = emptyList(),
                filtered = emptyList(),
                query = "",
                selecting = false,
                selectedKeys = emptySet(),
            )
        }
    }

    fun setQuery(query: String) {
        _uiState.update { it.copy(query = query, filtered = filter(it.entries, query)) }
    }

    /** 词条筛选：词或码包含关键词（忽略大小写）。纯函数。 */
    internal fun filter(entries: List<DictEntry>, query: String): List<DictEntry> {
        val q = query.trim()
        if (q.isEmpty()) return entries
        return entries.filter {
            it.word.contains(q, ignoreCase = true) || it.code.contains(q, ignoreCase = true)
        }
    }

    // ── 导入 ──

    fun previewImport(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching { SogouScelImporter.preview(context, uri) }
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    pendingImport = result.getOrNull()?.let { p ->
                        ImportedDictUiState.PendingImport(uri, p.dictionaryName, p.count, p.samples)
                    },
                    message = result.exceptionOrNull()?.let { e -> "解析细胞词库失败：" + e.message },
                    messageIsError = result.isFailure,
                )
            }
        }
    }

    fun cancelImport() {
        _uiState.update { it.copy(pendingImport = null) }
    }

    fun confirmImport() {
        val pending = _uiState.value.pendingImport ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, pendingImport = null, message = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = SogouScelImporter.readBytes(context, pending.uri)
                    val slug = ImportedDictStore.uniqueSlug(
                        context,
                        pending.dictionaryName.ifBlank { "dict" },
                    )
                    ImportedDictStore.import(context, bytes, slug)
                }
            }
            val dicts = withContext(Dispatchers.IO) { ImportedDictStore.list(context) }
            _uiState.update {
                it.copy(
                    busy = false,
                    dicts = dicts,
                    message = result.fold(
                        onSuccess = { r -> "已导入「" + r.dict.displayName + "」" + r.imported + " 条词" },
                        onFailure = { e -> "导入失败：" + e.message },
                    ),
                    messageIsError = result.isFailure,
                )
            }
        }
    }

    // ── 添加词条 / 导入导出 ──

    /** 打开「添加词汇」对话框。 */
    fun startAddEntry() {
        _uiState.update { it.copy(editing = ImportedDictUiState.EditingEntry("", "", "", ""), addingNew = true) }
    }

    /** 保存「添加词汇」：追加到当前词库末尾。 */
    fun commitAddEntry() {
        val state = _uiState.value
        val editing = state.editing ?: return
        val slug = state.openedSlug ?: return
        val word = editing.newWord.trim()
        val code = editing.newCode.trim().replace("\t", "").replace("\n", "")
        if (word.isEmpty() || code.isEmpty()) {
            _uiState.update { it.copy(message = "词和编码都不能为空", messageIsError = true, editing = null, addingNew = false) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching { ImportedDictStore.addEntry(context, slug, word, code) }
            }
            val entries = withContext(Dispatchers.IO) { ImportedDictStore.readEntries(context, slug) }
            val dicts = withContext(Dispatchers.IO) { ImportedDictStore.list(context) }
            _uiState.update {
                it.copy(
                    busy = false,
                    editing = null,
                    addingNew = false,
                    dicts = dicts,
                    entries = entries,
                    filtered = filter(entries, it.query),
                    message = result.fold(
                        onSuccess = { "已添加「$word」" },
                        onFailure = { e -> "添加失败：${e.message}" },
                    ),
                    messageIsError = result.isFailure,
                )
            }
        }
    }

    /** 导出某个导入词库到 SAF 目标。 */
    fun exportDict(slug: String, uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ImportedDictStore.exportText(context, slug)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入所选文件")
                }
            }
            _uiState.update {
                it.copy(
                    busy = false,
                    message = result.fold(
                        onSuccess = { "已导出" },
                        onFailure = { e -> "导出失败：${e.message}" },
                    ),
                    messageIsError = result.isFailure,
                )
            }
        }
    }

    /** 从文本码表导入为一个新的导入词库。 */
    fun importTextFile(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val name = com.kingzcheung.xime.settings.SogouScelImporter.fileDisplayName(context, uri)
                    val text = context.contentResolver.openInputStream(uri)?.use { input ->
                        val bytes = com.kingzcheung.xime.settings.UserDictIoManager
                            .readAllBytesLimited(input, 64 * 1024 * 1024)
                        bytes.toString(Charsets.UTF_8)
                    } ?: error("无法读取所选文件")
                    val slug = ImportedDictStore.uniqueSlug(context, name)
                    ImportedDictStore.importText(context, name, text, slug)
                }
            }
            val dicts = withContext(Dispatchers.IO) { ImportedDictStore.list(context) }
            _uiState.update {
                it.copy(
                    busy = false,
                    dicts = dicts,
                    message = result.fold(
                        onSuccess = { d -> "已导入「${d.displayName}」${d.count} 条词" },
                        onFailure = { e -> "导入失败：${e.message}" },
                    ),
                    messageIsError = result.isFailure,
                )
            }
        }
    }

    // ── 整库删除 ──

    fun requestDeleteDict(slug: String) {
        _uiState.update { it.copy(pendingDeleteSlugs = listOf(slug)) }
    }

    fun cancelDeleteDict() {
        _uiState.update { it.copy(pendingDeleteSlugs = null) }
    }

    fun confirmDeleteDict() {
        val slugs = _uiState.value.pendingDeleteSlugs ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, pendingDeleteSlugs = null, message = null) }
            val removed = withContext(Dispatchers.IO) { ImportedDictStore.delete(context, slugs) }
            val dicts = withContext(Dispatchers.IO) { ImportedDictStore.list(context) }
            _uiState.update { state ->
                val stillOpen = state.openedSlug?.takeIf { open -> dicts.any { d -> d.slug == open } }
                state.copy(
                    busy = false,
                    dicts = dicts,
                    openedSlug = stillOpen,
                    entries = if (stillOpen == null) emptyList() else state.entries,
                    filtered = if (stillOpen == null) emptyList() else state.filtered,
                    message = "已删除 " + removed + " 个导入词库",
                )
            }
        }
    }

    // ── 选词与批量删除 ──

    fun enterSelecting() {
        if (_uiState.value.filtered.isEmpty()) return
        _uiState.update { it.copy(selecting = true, selectedKeys = emptySet()) }
    }

    fun exitSelecting() {
        _uiState.update { it.copy(selecting = false, selectedKeys = emptySet()) }
    }

    fun toggleSelect(entry: DictEntry) {
        val state = _uiState.value
        if (!state.selecting) return
        val k = key(entry)
        _uiState.update {
            it.copy(
                selectedKeys = if (k in it.selectedKeys) it.selectedKeys - k else it.selectedKeys + k,
            )
        }
    }

    fun toggleSelectAll() {
        val state = _uiState.value
        if (!state.selecting) return
        val all = state.filtered.map { key(it) }.toSet()
        _uiState.update {
            it.copy(
                selectedKeys = if (all.isNotEmpty() && it.selectedKeys.containsAll(all)) {
                    it.selectedKeys - all
                } else {
                    it.selectedKeys + all
                },
            )
        }
    }

    /** 删除已选词条（只从当前导入词库中移除）。 */
    fun deleteSelected() {
        val state = _uiState.value
        val slug = state.openedSlug ?: return
        if (state.selectedKeys.isEmpty()) return
        val remaining = state.entries.filterNot { key(it) in state.selectedKeys }
        val count = state.selectedKeys.size
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            withContext(Dispatchers.IO) {
                ImportedDictStore.saveEntries(context, slug, state.openedName, remaining)
            }
            val dicts = withContext(Dispatchers.IO) { ImportedDictStore.list(context) }
            _uiState.update {
                it.copy(
                    busy = false,
                    dicts = dicts,
                    entries = remaining,
                    filtered = filter(remaining, it.query),
                    selecting = false,
                    selectedKeys = emptySet(),
                    message = "已删除 " + count + " 条词",
                )
            }
        }
    }

    // ── 单条编辑 ──

    fun startEdit(entry: DictEntry) {
        _uiState.update {
            it.copy(editing = ImportedDictUiState.EditingEntry(entry.word, entry.code, entry.word, entry.code), addingNew = false)
        }
    }

    fun updateEditing(newWord: String, newCode: String) {
        _uiState.update { s -> s.copy(editing = s.editing?.copy(newWord = newWord, newCode = newCode)) }
    }

    fun cancelEdit() {
        _uiState.update { it.copy(editing = null, addingNew = false) }
    }

    /** 保存编辑结果：词/码非空且不与同库其它条目重复。 */
    fun commitEdit() {
        val state = _uiState.value
        val editing = state.editing ?: return
        val slug = state.openedSlug ?: return
        val word = editing.newWord.trim()
        val code = editing.newCode.trim().replace("\t", "").replace("\n", "")
        if (word.isEmpty() || code.isEmpty()) {
            _uiState.update { it.copy(message = "词和编码都不能为空", messageIsError = true, editing = null) }
            return
        }
        val oldKey = editing.word + "\u0000" + editing.code
        val newKey = word + "\u0000" + code
        val duplicate = state.entries.any { key(it) == newKey && key(it) != oldKey }
        if (duplicate) {
            _uiState.update { it.copy(message = "该词与编码已存在", messageIsError = true, editing = null) }
            return
        }
        // 原地替换，保持该词在列表中的位置（顺序即候选出现顺序）
        val updated = state.entries.map {
            if (key(it) == oldKey) DictEntry(word, code, it.weight) else it
        }
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            withContext(Dispatchers.IO) { ImportedDictStore.saveEntries(context, slug, state.openedName, updated) }
            _uiState.update {
                it.copy(
                    busy = false,
                    editing = null,
                    entries = updated,
                    filtered = filter(updated, it.query),
                    message = "已保存",
                )
            }
        }
    }

    fun dismissMessage() {
        _uiState.update { it.copy(message = null, messageIsError = false) }
    }

    private fun key(entry: DictEntry): String = entry.word + "\u0000" + entry.code
}
