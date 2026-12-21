package com.kingzcheung.xime.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import com.kingzcheung.xime.R
import com.kingzcheung.xime.i18n.tr
import com.kingzcheung.xime.settings.LanguageSwitchTable
import com.kingzcheung.xime.settings.SchemaMeta
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LanguageSwitchTableScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var schemas by remember { mutableStateOf<List<SchemaMeta>>(emptyList()) }
    var entries by remember { mutableStateOf<List<String>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadFailed by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }

    LaunchedEffect(context, loadAttempt) {
        isLoading = true
        loadFailed = false
        try {
            val loaded = withContext(Dispatchers.IO) {
                LanguageSwitchTable.availableSchemas(context) to LanguageSwitchTable.get(context)
            }
            schemas = loaded.first
            entries = loaded.second
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        } finally {
            isLoading = false
        }
    }

    fun save(updated: List<String>) {
        if (isSaving || updated.isEmpty()) return
        isSaving = true
        saveFailed = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    LanguageSwitchTable.set(context, updated)
                }
                entries = updated
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                isSaving = false
            }
        }
    }

    val handleBack = { if (!isSaving) onBack() }
    BackHandler(onBack = handleBack)
    val names = remember(schemas) {
        schemas.associate { it.schemaId to it.name } + (LanguageSwitchTable.ENGLISH_ID to "English")
    }
    val addOptions = remember(schemas, entries) {
        (schemas.map { SettingsChoiceOption(id = it.schemaId, title = it.name) } +
            SettingsChoiceOption(id = LanguageSwitchTable.ENGLISH_ID, title = "English"))
            .filter { it.id !in entries }
    }

    SettingsPageScaffold(
        title = tr(R.string.language_switch_table_title),
        onBack = handleBack,
    ) { paddingValues ->
        when {
            isLoading -> Box(
                modifier = Modifier.fillMaxSize().padding(paddingValues),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            loadFailed -> Box(
                modifier = Modifier.fillMaxSize().padding(paddingValues),
                contentAlignment = Alignment.Center,
            ) {
                SettingsGroup {
                    SettingsRow(title = tr(R.string.language_switch_table_load_error))
                    TextButton(onClick = { loadAttempt++ }) {
                        Text(tr(R.string.language_switch_table_retry))
                    }
                }
            }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = paddingValues,
                verticalArrangement = Arrangement.spacedBy(SettingsDimens.GroupGap),
            ) {
                item {
                    Text(
                        text = tr(R.string.language_switch_table_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                item {
                    SettingsGroup(title = tr(R.string.language_switch_table_order)) {
                        entries.forEachIndexed { index, id ->
                            val name = names[id] ?: id
                            SettingsRow(title = name) {
                                IconButton(
                                    enabled = !isSaving && index > 0,
                                    onClick = {
                                        save(entries.toMutableList().apply {
                                            add(index - 1, removeAt(index))
                                        })
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowUpward,
                                        contentDescription = tr(R.string.language_switch_table_move_up, name),
                                    )
                                }
                                IconButton(
                                    enabled = !isSaving && index < entries.lastIndex,
                                    onClick = {
                                        save(entries.toMutableList().apply {
                                            add(index + 1, removeAt(index))
                                        })
                                    },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowDownward,
                                        contentDescription = tr(R.string.language_switch_table_move_down, name),
                                    )
                                }
                                IconButton(
                                    enabled = !isSaving && entries.size > 1,
                                    onClick = { save(entries.filter { it != id }) },
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = tr(R.string.language_switch_table_remove, name),
                                    )
                                }
                            }
                        }
                        SettingsRow(
                            title = tr(R.string.language_switch_table_add),
                            icon = Icons.Default.Add,
                            enabled = !isSaving && addOptions.isNotEmpty(),
                            onClick = { showAddDialog = true },
                        )
                    }
                }
                if (saveFailed) {
                    item {
                        Text(
                            text = tr(R.string.language_switch_table_save_error),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
    if (showAddDialog) {
        SettingsSingleChoiceDialog(
            title = tr(R.string.language_switch_table_add_title),
            options = addOptions,
            selectedId = null,
            onSelect = { id ->
                showAddDialog = false
                save(entries + id)
            },
            onDismiss = { showAddDialog = false },
        )
    }
}
