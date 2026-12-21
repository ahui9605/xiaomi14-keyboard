package com.kingzcheung.xime.settings

import android.content.Context
import android.util.Log
import java.io.File

object SchemaConfigHelper {
    private const val TAG = "SchemaConfigHelper"
    private const val RIME_ASSETS_DIR = "rime"

    fun parseSchemaListFromDefault(context: Context): List<String> {
        val schemas = mutableListOf<String>()
        try {
            val inputStream = context.assets.open("$RIME_ASSETS_DIR/default.yaml")
            val content = inputStream.bufferedReader().readText()
            inputStream.close()
            for (line in content.lines()) {
                val trimmed = line.trim()
                if (trimmed.startsWith("- schema:")) {
                    val schemaId = trimmed.removePrefix("- schema:").trim()
                    if (schemaId.isNotEmpty()) schemas.add(schemaId)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse default.yaml", e)
        }
        return schemas
    }

    fun checkSchemaFilesExist(context: Context, schemaId: String): Pair<Boolean, Boolean> {
        val rimeDir = File(context.filesDir, "rime")
        val schemaFile = File(rimeDir, "$schemaId.schema.yaml")
        val dictFile = File(rimeDir, "$schemaId.dict.yaml")
        return Pair(schemaFile.exists(), dictFile.exists())
    }

    fun resolveLocalSchema(context: Context, schemaId: String): String {
        val schema = File(SchemaManager.getRimeDir(context), "$schemaId.schema.yaml")
        return if (schema.isFile || SchemaManager.isSchemaCompiled(context, schemaId)) schemaId else "rime_ice"
    }
}
