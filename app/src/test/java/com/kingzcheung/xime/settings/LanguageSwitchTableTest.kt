package com.kingzcheung.xime.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanguageSwitchTableTest {
    private val english = LanguageSwitchTable.ENGLISH_ID

    @Test
    fun defaultsPreferRimeIceThenCurrentSchema() {
        // BRO-503：默认表只有雾凇 + English，当前停在五笔也一样
        assertEquals(listOf("rime_ice", english), LanguageSwitchTable.defaults("wubi86", listOf("rime_ice", "wubi86")))
        assertEquals(listOf("rime_ice", english), LanguageSwitchTable.defaults("removed", listOf("rime_ice")))
        // 雾凇不可用（自己卸了雾凇包）才退回当前方案
        assertEquals(listOf("wubi86", english), LanguageSwitchTable.defaults("wubi86", listOf("t9_pinyin", "wubi86")))
        assertEquals(listOf(english), LanguageSwitchTable.defaults("removed", emptyList()))
    }

    @Test
    fun legacyTableWithOtherSchemasIsMigratedToRimeIceAndEnglish() {
        val available = listOf("double_pinyin", "rime_ice", "t9_pinyin", "wubi86", "wubi86_pinyin")
        assertEquals(
            listOf("rime_ice", english),
            LanguageSwitchTable.migrateLegacy(
                listOf("double_pinyin", "wubi86", "wubi86_pinyin", "t9_pinyin", "rime_ice", english),
                "double_pinyin",
                available,
            ),
        )
    }

    @Test
    fun legacyTableWithOnlyRimeIceAndEnglishKeepsItsOrder() {
        val available = listOf("rime_ice", "wubi86")
        assertEquals(listOf(english, "rime_ice"), LanguageSwitchTable.migrateLegacy(listOf(english, "rime_ice", ""), "rime_ice", available))
        assertEquals(listOf("rime_ice", english), LanguageSwitchTable.migrateLegacy(listOf("rime_ice", english), "wubi86", available))
    }

    @Test
    fun newlyEnabledNonDefaultSchemaIsNotAddedToGlobeCycle() {
        // 自己在设置里开了五笔：能用，但不自动进地球键循环
        assertEquals(
            listOf("rime_ice", english),
            LanguageSwitchTable.mergeNewlyAvailable(
                entries = listOf("rime_ice", english),
                available = listOf("rime_ice", "wubi86", "t9_pinyin"),
                known = setOf("rime_ice"),
            ),
        )
    }

    @Test
    fun normalizationPreservesOrderAndSkipsRemovedOrDuplicateSchemas() {
        assertEquals(
            listOf(english, "wubi86", "rime_ice"),
            LanguageSwitchTable.normalize(listOf(english, "wubi86", "removed", "wubi86", "rime_ice"), "rime_ice", listOf("rime_ice", "wubi86")),
        )
    }

    @Test
    fun singleSelectionDoesNotReintroduceEnglish() {
        assertEquals(listOf("wubi86"), LanguageSwitchTable.normalize(listOf("wubi86"), "rime_ice", listOf("rime_ice", "wubi86")))
    }

    @Test
    fun allRemovedEntriesFallBackToCurrentAndEnglish() {
        assertEquals(listOf("rime_ice", english), LanguageSwitchTable.normalize(listOf("removed"), "rime_ice", listOf("rime_ice")))
    }

    @Test
    fun newlyDeployedSchemasAreInsertedBeforeEnglish() {
        assertEquals(
            listOf("wubi86", "rime_ice", english),
            LanguageSwitchTable.mergeNewlyAvailable(
                entries = listOf("wubi86", english),
                available = listOf("wubi86", "rime_ice"),
                known = setOf("wubi86"),
            ),
        )
    }

    @Test
    fun newlyDeployedSchemasAppendWhenEnglishIsAbsent() {
        assertEquals(
            listOf("wubi86", "rime_ice"),
            LanguageSwitchTable.mergeNewlyAvailable(
                entries = listOf("wubi86"),
                available = listOf("wubi86", "rime_ice"),
                known = setOf("wubi86"),
            ),
        )
    }

    @Test
    fun manuallyRemovedSchemaIsNotReintroduced() {
        // 用户已手动移除 rime_ice：它已在已知快照里，不应再被补回。
        assertEquals(
            listOf("wubi86", english),
            LanguageSwitchTable.mergeNewlyAvailable(
                entries = listOf("wubi86", english),
                available = listOf("wubi86", "rime_ice"),
                known = setOf("wubi86", "rime_ice"),
            ),
        )
    }

    @Test
    fun firstSnapshotAddsNothingEvenWhenSchemasAreMissing() {
        assertEquals(
            listOf("wubi86", english),
            LanguageSwitchTable.mergeNewlyAvailable(
                entries = listOf("wubi86", english),
                available = listOf("rime_ice", "wubi86", "double_pinyin"),
                known = null,
            ),
        )
    }

    @Test
    fun existingEntriesKeepOrderWhenNothingNewIsDeployed() {
        val entries = listOf(english, "wubi86", "rime_ice")
        assertEquals(
            entries,
            LanguageSwitchTable.mergeNewlyAvailable(entries, listOf("wubi86", "rime_ice"), setOf("wubi86", "rime_ice")),
        )
    }

    @Test
    fun cycleIncludesEnglishAndWrapsInConfiguredOrder() {
        val entries = listOf("wubi86", english, "rime_ice")
        assertEquals(english, LanguageSwitchTable.next(entries, "wubi86", false))
        assertEquals("rime_ice", LanguageSwitchTable.next(entries, "wubi86", true))
        assertEquals("wubi86", LanguageSwitchTable.next(entries, "rime_ice", false))
        assertEquals("wubi86", LanguageSwitchTable.next(entries, "removed", false))
        assertEquals("wubi86", LanguageSwitchTable.next(listOf("wubi86"), "wubi86", true))
        assertNull(LanguageSwitchTable.next(emptyList(), "wubi86", false))
    }
}
