package com.kingzcheung.xime.settings

import android.content.Context

/** 地球键使用的有序方案表，English 表示内置英文模式。 */
object LanguageSwitchTable {
    const val ENGLISH_ID = "__english__"
    private const val KEY = "language_key_switch_table"
    private const val KNOWN_KEY = "language_key_switch_table_known"

    /**
     * 地球键表版本（BRO-503）：2 起默认只留雾凇和英文。更早存下的表如果混进了
     * 五笔、九键、双拼等（以前首装兜底写坏方案列表、新部署的方案自动插进表），迁移一次。
     */
    private const val VERSION_KEY = "language_key_switch_table_version"
    private const val TABLE_VERSION = 2

    fun availableSchemas(context: Context): List<SchemaMeta> =
        availableSchemas(context, SchemaManager.getEnabledSchemas(context).toSet())

    private fun availableSchemas(context: Context, enabled: Set<String>): List<SchemaMeta> =
        SchemaManager.discoverSchemas(context).filter {
            it.schemaId in enabled && SchemaManager.isSchemaCompiled(context, it.schemaId)
        }

    fun get(context: Context): List<String> {
        val prefs = SettingsPreferences.getPrefsPublic(context)
        val enabled = SchemaManager.getEnabledSchemas(context).toSet()
        val available = availableSchemas(context, enabled).map { it.schemaId }
        val current = SettingsPreferences.getCurrentSchema(context)
        val stored = prefs.getString(KEY, null)
        // 已知方案快照：只把「本次新部署出现」的方案补进表，
        // 用户手动移除的条目不会在下次读取时被重新加回来。
        val known = prefs.getString(KNOWN_KEY, null)
            ?.split('\n')
            ?.filter { it.isNotBlank() }
            ?.toSet()
        val migrated = prefs.getInt(VERSION_KEY, 0) >= TABLE_VERSION
        val base = when {
            stored == null -> defaults(current, available)
            migrated -> normalize(stored.split('\n'), current, available)
            else -> migrateLegacy(stored.split('\n'), current, available)
        }
        val synced = mergeNewlyAvailable(base, available, known)
        // 部署尚未完成（无可用方案）时不固化，避免留下只有 English 的表。
        // 迁移要等启用了的默认方案（雾凇）编好再固化，否则会把「当前方案」（可能是双拼）定进表里。
        val defaultsReady = SchemaManager.DEFAULT_ENABLED_SCHEMAS.all { it !in enabled || it in available }
        val canPersist = available.isNotEmpty() && (migrated || defaultsReady)
        if (canPersist && (stored == null || synced != base || known == null || !migrated)) {
            persist(context, synced, available)
        }
        return synced
    }

    fun set(context: Context, entries: List<String>) {
        val clean = entries.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return
        persist(context, clean, availableSchemas(context).map { it.schemaId })
    }

    private fun persist(context: Context, entries: List<String>, available: List<String>) {
        SettingsPreferences.getPrefsPublic(context).edit()
            .putString(KEY, entries.joinToString("\n"))
            .putString(KNOWN_KEY, available.joinToString("\n"))
            .putInt(VERSION_KEY, TABLE_VERSION)
            .apply()
    }

    /**
     * 默认地球键表：雾凇 + English（BRO-503）。雾凇不可用（比如自己卸了雾凇包）时
     * 才退回当前方案，再不行取第一个可用方案。
     */
    internal fun defaults(current: String, available: List<String>): List<String> =
        listOfNotNull(
            SchemaManager.DEFAULT_ENABLED_SCHEMAS.firstOrNull { it in available }
                ?: current.takeIf { it in available }
                ?: available.firstOrNull(),
            ENGLISH_ID,
        )

    /**
     * 迁移 BRO-503 之前存下的表：只含 English 和默认方案（雾凇）的表原样保留，
     * 混进别的方案的表换成默认表。
     */
    internal fun migrateLegacy(entries: List<String>, current: String, available: List<String>): List<String> {
        val clean = entries.filter { it.isNotBlank() }
        val compliant = clean.all { it == ENGLISH_ID || it in SchemaManager.DEFAULT_ENABLED_SCHEMAS }
        return if (compliant) normalize(clean, current, available) else defaults(current, available)
    }

    internal fun normalize(entries: List<String>, current: String, available: List<String>): List<String> =
        entries.filter { it == ENGLISH_ID || it in available }.distinct()
            .ifEmpty { defaults(current, available) }

    /**
     * 将本次新部署出现的**默认方案**（雾凇）插到 English 之前（无 English 则加到末尾）。
     * 别的方案（自己在设置里开的五笔、九键等）照样能用，但不自动进地球键循环，
     * 要进就在「地球键切换表」设置页里自己加（BRO-503）。
     *
     * [known] 为 null 表示首次记录快照：此时不补任何方案，
     * 避免升级后把用户过去手动移除的方案一次性加回来。
     */
    internal fun mergeNewlyAvailable(
        entries: List<String>,
        available: List<String>,
        known: Set<String>?,
    ): List<String> {
        if (known == null) return entries
        val newly = available.filter {
            it !in known && it !in entries && it in SchemaManager.DEFAULT_ENABLED_SCHEMAS
        }
        if (newly.isEmpty()) return entries
        val englishIndex = entries.indexOf(ENGLISH_ID)
        return if (englishIndex >= 0) {
            entries.toMutableList().apply { addAll(englishIndex, newly) }
        } else {
            entries + newly
        }
    }

    internal fun next(entries: List<String>, currentSchema: String, ascii: Boolean): String? {
        if (entries.isEmpty()) return null
        val current = if (ascii) ENGLISH_ID else currentSchema
        return entries[(entries.indexOf(current) + 1) % entries.size]
    }
}
