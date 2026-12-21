package com.kingzcheung.xime.correction

import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeyTapLoggerTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun removesLegacyLogWithoutTouchingNewOrOtherLogs() {
        val logs = folder.newFolder("logs")
        val old = logs.resolve("key_tap.jsonl").apply { writeText("旧输入") }
        val current = logs.resolve("key_tap_v3.jsonl").apply { writeText("new") }
        val unrelated = logs.resolve("other.log").apply { writeText("keep") }

        repeat(2) { assertTrue(KeyTapLogger.removeLegacyLog(folder.root)) }
        assertFalse(old.exists())
        assertEquals("new", current.readText())
        assertEquals("keep", unrelated.readText())
    }

    @Test
    fun compositionContainsOnlyLengthAndCorrectionMetadata() {
        val payload = KeyTapLogger.run {
            buildJsonObject { compositionFields(2, false, listOf(false, true)) }
        }
        assertEquals(setOf("cl", "a", "c"), payload.keys)
        assertEquals("2", payload["cl"].toString())
        assertEquals("""[{"i":0,"corr":false},{"i":1,"corr":true}]""", payload["c"].toString())
    }
}
