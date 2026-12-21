package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 顶部栏提交规则：方案按钮可被拖出删除，删掉后记成隐藏，还能从功能池拖回。 */
class StripCommitTest {

    private val schema = "sys_schema_slot"

    @Test
    fun schemaRemainsVisibleWhenStillInSlots() {
        val commit = commitStripSlots(listOf("a", schema, "b"), maxItems = 5)
        assertTrue(commit.schemaVisible)
        assertEquals(1, commit.schemaIndex)
        assertEquals(listOf("a", "b"), commit.draft)
    }

    @Test
    fun draggingSchemaOutHidesIt() {
        // 拖出栏外：列表里没有它了
        val commit = commitStripSlots(listOf("a", "b"), maxItems = 5)
        assertFalse(commit.schemaVisible)
        assertEquals(listOf("a", "b"), commit.draft)
    }

    @Test
    fun schemaCanBeDraggedBackFromPool() {
        // 从功能池拖回末尾（index 用 Int.MAX_VALUE 时由调用方夹取）
        val commit = commitStripSlots(listOf("a", "b", schema), maxItems = 5)
        assertTrue(commit.schemaVisible)
        assertEquals(2, commit.schemaIndex)
    }

    @Test
    fun extraItemsAreTrimmedFromTheFront() {
        val commit = commitStripSlots(listOf("a", "b", "c", "d", "e", "f", schema), maxItems = 5)
        assertTrue(commit.schemaVisible)
        assertEquals(listOf("b", "c", "d", "e", "f"), commit.draft)
    }

    @Test
    fun schemaOnlyStripKeepsEmptyDraft() {
        val commit = commitStripSlots(listOf(schema), maxItems = 5)
        assertTrue(commit.schemaVisible)
        assertTrue(commit.draft.isEmpty())
    }

    @Test
    fun fullStripKeepsNewLeftmostToolAndPinsSchemaAfterEviction() {
        val slots = listOf("lookup", "a", "b", "c", "d", "e", schema)
        val commit = commitStripSlots(slots, 5, insertedId = "lookup")
        assertEquals(listOf("lookup", "b", "c", "d", "e"), commit.draft)
        assertEquals(5, commit.schemaIndex)
        assertTrue(commit.schemaVisible)
    }

    @Test
    fun schemaIsNeverASwapTarget() {
        val slots = listOf("a", "b", schema)
        assertFalse(canSwapStripSlot(slots, 1, 2))
        assertFalse(canSwapStripSlot(slots, 2, 0))
        assertFalse(canSwapStripSlot(slots, 1, 3))
        assertTrue(canSwapStripSlot(slots, 0, 1))
    }
}
