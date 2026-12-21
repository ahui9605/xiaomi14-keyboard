package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SchemaPresetsTest {

    @Test
    fun `仅提供雾凇全拼预设`() {
        assertEquals(listOf("rime_ice"), SchemaPresets.ALL.map { it.schemaId })
    }

    @Test
    fun `预设 ID 不重复`() {
        val ids = SchemaPresets.ALL.map { it.schemaId }
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(ids.all { it.isNotBlank() })
    }
}
