package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.R
import com.kingzcheung.xime.i18n.tr
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.kingzcheung.xime.settings.DictEntry
import com.kingzcheung.xime.settings.ImportedDictStore
import com.kingzcheung.xime.viewmodel.ImportedDictUiState
import com.kingzcheung.xime.viewmodel.ImportedDictViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「导入词库」页：查看、搜索、编辑、删除用户导入的细胞词库。
 *
 * 与「用户词库」页分开是因为两者语义不同：用户词库是输入时自动积累的 .userdb，
 * 导入词库是主动导入的静态词表，按来源独立存放，可以整库撤销。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportedDictContent(onBack: () -> Unit) {
    val viewModel: ImportedDictViewModel = viewModel()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.previewImport(uri)
    }
    // 从文本码表新建一个导入词库
    val importTextLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.importTextFile(uri)
    }
    // 导出当前查看的（或要导出的）导入词库为文本码表
    var exportSlug by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val slug = exportSlug
        if (uri != null && slug != null) viewModel.exportDict(slug, uri)
        exportSlug = null
    }

    val opened = uiState.openedSlug != null
    var showMenu by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (opened) uiState.openedName else tr(R.string.s_daoruciku),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (opened) viewModel.closeOpened() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr(R.string.s_fanhui))
                    }
                },
                actions = {
                    if (opened) {
                        val allSelected = uiState.filtered.isNotEmpty() &&
                            uiState.filtered.all { inSelected(it, uiState.selectedKeys) }
                        TextButton(onClick = {
                            if (uiState.selecting) viewModel.toggleSelectAll() else viewModel.enterSelecting()
                        }) {
                            Text(
                                when {
                                    !uiState.selecting -> tr(R.string.s_duoxuan)
                                    allSelected -> tr(R.string.s_quxiao)
                                    else -> tr(R.string.s_quanxuan)
                                }
                            )
                        }
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = tr(R.string.s_gengduocaozuo))
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(tr(R.string.s_tianjia_citiao)) },
                                onClick = {
                                    showMenu = false
                                    viewModel.startAddEntry()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr(R.string.s_daochu_wenbenmabiao)) },
                                onClick = {
                                    showMenu = false
                                    exportSlug = uiState.openedSlug
                                    exportLauncher.launch((uiState.openedName.ifBlank { "dict" }) + ".txt")
                                },
                            )
                        }
                    } else {
                        IconButton(onClick = { showMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = tr(R.string.s_gengduocaozuo))
                        }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(tr(R.string.s_daoru_sougou_ciku)) },
                                onClick = {
                                    showMenu = false
                                    importLauncher.launch(arrayOf("*/*"))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(tr(R.string.s_daoru_wenbenmabiao)) },
                                onClick = {
                                    showMenu = false
                                    importTextLauncher.launch(arrayOf("*/*"))
                                },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = settingsPageContainerColor(),
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (opened) viewModel.startAddEntry() else importLauncher.launch(arrayOf("*/*"))
                },
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (opened) tr(R.string.s_tianjia_citiao)
                    else tr(R.string.s_daoru_sougou_ciku),
                )
            }
        },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            if (opened) {
                DictDetail(
                    uiState = uiState,
                    onQueryChange = viewModel::setQuery,
                    onToggleSelect = viewModel::toggleSelect,
                    onEdit = viewModel::startEdit,
                    onDeleteSelected = viewModel::deleteSelected,
                    onExitSelecting = viewModel::exitSelecting,
                )
            } else {
                DictList(
                    uiState = uiState,
                    onOpen = viewModel::open,
                    onDelete = viewModel::requestDeleteDict,
                    onImport = { importLauncher.launch(arrayOf("*/*")) },
                )
            }
            if (uiState.busy) {
                Box(
                    Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
            }
        }
    }

    uiState.message?.let { message ->
        AlertDialog(
            onDismissRequest = viewModel::dismissMessage,
            confirmButton = { TextButton(onClick = viewModel::dismissMessage) { Text(tr(R.string.s_zhidaole)) } },
            text = {
                Text(
                    message,
                    color = if (uiState.messageIsError) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurface,
                )
            },
        )
    }

    uiState.pendingImport?.let { pending ->
        ImportConfirmDialog(
            pending = pending,
            onConfirm = viewModel::confirmImport,
            onDismiss = viewModel::cancelImport,
        )
    }

    uiState.pendingDeleteSlugs?.let { slugs ->
        val name = uiState.dicts.firstOrNull { it.slug == slugs.firstOrNull() }?.displayName
            ?: slugs.joinToString()
        AlertDialog(
            onDismissRequest = viewModel::cancelDeleteDict,
            title = { Text(tr(R.string.s_shanchudaoruciku)) },
            text = { Text(tr(R.string.s_jiang_shanchu_daoruciku, name)) },
            confirmButton = {
                TextButton(onClick = viewModel::confirmDeleteDict) {
                    Text(tr(R.string.s_shanchu), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::cancelDeleteDict) { Text(tr(R.string.s_quxiao)) }
            },
        )
    }

    uiState.editing?.let { editing ->
        AlertDialog(
            onDismissRequest = viewModel::cancelEdit,
            title = {
                Text(if (uiState.addingNew) tr(R.string.s_tianjia_citiao) else tr(R.string.s_bianjicitiao))
            },
            text = {
                Column {
                    OutlinedTextField(
                        value = editing.newWord,
                        onValueChange = { viewModel.updateEditing(it, editing.newCode) },
                        label = { Text(tr(R.string.s_ci)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = editing.newCode,
                        onValueChange = { viewModel.updateEditing(editing.newWord, it) },
                        label = { Text(tr(R.string.s_bianma)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (uiState.addingNew) viewModel.commitAddEntry() else viewModel.commitEdit()
                }) { Text(tr(R.string.s_baocun)) }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelEdit) { Text(tr(R.string.s_quxiao)) } },
        )
    }
}

/** 列表页：显示"导入了什么词库、多少条、什么时候导入的"。 */
@Composable
private fun DictList(
    uiState: ImportedDictUiState,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit,
    onImport: () -> Unit,
) {
    if (uiState.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (uiState.dicts.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                tr(R.string.s_hai_meiyou_daoru_ciku),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                tr(R.string.s_daoru_sougou_ciku_shuoming_duan),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.clickable(onClick = onImport),
            ) {
                Text(
                    tr(R.string.s_daoru_sougou_ciku),
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        return
    }
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }
        items(uiState.dicts, key = { it.slug }) { dict ->
            DictRow(dict = dict, onOpen = { onOpen(dict.slug) }, onDelete = { onDelete(dict.slug) })
        }
        item { Spacer(Modifier.height(80.dp)) }
    }
}

@Composable
private fun DictRow(
    dict: ImportedDictStore.ImportedDict,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    dict.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    tr(R.string.s_gong_tiao_ciku, dict.count) + " · " + formatTime(dict.lastModified),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = tr(R.string.s_shanchu),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** 详情页：搜索、多选删除、单条编辑。 */
@Composable
private fun DictDetail(
    uiState: ImportedDictUiState,
    onQueryChange: (String) -> Unit,
    onToggleSelect: (DictEntry) -> Unit,
    onEdit: (DictEntry) -> Unit,
    onDeleteSelected: () -> Unit,
    onExitSelecting: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = uiState.query,
            onValueChange = onQueryChange,
            placeholder = { Text(tr(R.string.s_sousuo_citiao_huobianma)) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr(R.string.s_gong_tiao_ciku, uiState.filtered.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (uiState.selecting) {
                TextButton(onClick = onExitSelecting) { Text(tr(R.string.s_quxiao)) }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.clickable(enabled = uiState.selectedKeys.isNotEmpty(), onClick = onDeleteSelected),
                ) {
                    Text(
                        tr(R.string.s_shanchu_xuanzhong_tiao, uiState.selectedKeys.size),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onError,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(uiState.filtered, key = { it.word + "\u0000" + it.code }) { entry ->
                val selected = inSelected(entry, uiState.selectedKeys)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { if (uiState.selecting) onToggleSelect(entry) else onEdit(entry) }
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (uiState.selecting) {
                        Checkbox(checked = selected, onCheckedChange = { onToggleSelect(entry) })
                        Spacer(Modifier.width(4.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(entry.word, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(
                            entry.code,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!uiState.selecting) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = tr(R.string.s_bianji),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(28.dp)) }
        }
    }
}

@Composable
private fun ImportConfirmDialog(
    pending: ImportedDictUiState.PendingImport,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.s_daoru_sougou_ciku)) },
        text = {
            Column {
                Text(pending.dictionaryName.ifBlank { tr(R.string.s_weizhimingcheng) }, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(6.dp))
                Text(
                    tr(R.string.s_sougou_ciku_shuoming),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(tr(R.string.s_gong_tiao_ciku, pending.count), style = MaterialTheme.typography.bodyMedium)
                if (pending.samples.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(tr(R.string.s_yulan_qian_tiao, pending.samples.size), style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(4.dp))
                    pending.samples.forEach { sample ->
                        Text(
                            sample.word + "　" + sample.code,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(tr(R.string.s_daoru)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.s_quxiao)) } },
    )
}

private fun inSelected(entry: DictEntry, keys: Set<String>): Boolean =
    (entry.word + "\u0000" + entry.code) in keys

private fun formatTime(millis: Long): String {
    if (millis <= 0L) return ""
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}
