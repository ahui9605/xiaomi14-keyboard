package com.kingzcheung.xime.settings

/** 内置输入方案预设。 */
data class SchemaPreset(
    val schemaId: String,
    val fallbackName: String,
)

object SchemaPresets {
    val ALL: List<SchemaPreset> = listOf(
        SchemaPreset("rime_ice", "雾凇全拼"),
    )

    val schemaIds: Set<String> = ALL.map { it.schemaId }.toSet()
}
