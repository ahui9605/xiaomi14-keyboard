package com.kingzcheung.xime.service

import com.kingzcheung.xime.correction.PersonalCorrectionMemory
import com.kingzcheung.xime.rime.RimeCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CorrectionCandidatesTest {
    private fun normal(text: String) = RimeCandidate(text, "")
    private fun correction(text: String) = RimeCandidate(text, "纠错")

    private fun assertDisplay(
        engine: List<RimeCandidate>,
        expected: List<RimeCandidate>,
        indices: List<Int>,
        enabled: Boolean = true,
    ) {
        val result = promoteCorrectionCandidates(engine, emptyList(), enabled)
        assertEquals(expected, result.candidates)
        val mapped = result.actions.map { it.engineIndex }.ifEmpty { result.candidates.indices.toList() }
        assertEquals(indices, mapped)
        assertEquals(expected.map { it.text }, mapped.map { engine[it].text })
    }

    @Test
    fun nativeMemoryPermissionGatesConfirmedPicksIndependentlyOfEngineRank() {
        val memory = PersonalCorrectionMemory()
        val original = normal("原")
        for ((code, text) in mapOf("wmen" to "我们", "zhdao" to "知道", "mi" to "你", "hello" to "你好", "test" to "测试")) {
            val engine = listOf(original, correction(text))
            fun display() = promoteCorrectionCandidates(
                engine, emptyList(), enabled = true,
                memoryPrimary = eligibleCorrectionMemory(memory.lookupPrimary(code), "rime_ice", code, engine) {
                    it in setOf("wmen", "zhdao", "mi")
                }
            ).candidates.first()
            memory.recordAccepted(code, text, true)
            assertEquals(original, display())
            memory.recordAccepted(code, text, true)
            if (code == "hello" || code == "test") {
                assertEquals(original, display())
            } else {
                assertEquals(RimeCandidate(text, CORRECTION_MEMORY_COMMENT), display())
                memory.recordRejected(code, text)
                assertEquals(original, display())
            }
        }
    }

    @Test
    fun nativePrimaryKeepsEngineActionAndLeavesOriginalSecond() {
        val primary = RimeCandidate("你好", CORRECTION_PRIMARY_COMMENT)
        val engine = listOf(correction("你号"), normal("密好"), primary, normal("你好"), normal("米"))
        val result = promoteCorrectionCandidates(engine, emptyList(), true, listOf("你好", "你号"))
        assertEquals(listOf(primary, normal("密好"), correction("你号"), normal("米")), result.candidates)
        assertEquals(listOf(2, 1, 0, 4), result.actions.map { it.engineIndex })
        assertDisplay(engine, listOf(normal("密好"), normal("你好"), normal("米")), listOf(1, 3, 4), false)
        assertFalse(isConfirmedOriginal(true, false, "rime_ice", "你好", 0) { arrayOf(primary) })
    }

    @Test
    fun memoryWinsAndDirectCommitDoesNotAppendSpace() {
        val engine = listOf(RimeCandidate("美好", CORRECTION_PRIMARY_COMMENT), normal("密好"), correction("你好"))
        val result = promoteCorrectionCandidates(engine, emptyList(), true, listOf("你好"), "你好")
        assertEquals(listOf("你好", "密好", "美好"), result.candidates.map { it.text })
        assertEquals(CORRECTION_MEMORY_COMMENT, result.candidates[0].comment)
        assertEquals(CandidateAction.correction("你好"), result.actions.first())
        assertEquals("你好", result.actions.first().commitText)
        assertEquals(listOf(-1, 1, 0), result.actions.map { it.engineIndex })
        assertEquals(listOf(normal("密好")), promoteCorrectionCandidates(engine, emptyList(), false,
            memoryPrimary = "你好").candidates)
    }

    @Test
    fun cooldownDemotesNativePrimaryAndKeepsItsRealEngineIndex() {
        val primary = RimeCandidate("你好", CORRECTION_PRIMARY_COMMENT)
        val original = RimeCandidate("密好", "mi hao")
        val result = promoteCorrectionCandidates(
            listOf(primary, original, normal("米")), listOf(CandidateAction.engine(9), CandidateAction.engine(3)),
            enabled = true, extraAlternatives = listOf("你好"), demotePrimary = true,
        )
        assertEquals(listOf(original, correction("你好"), normal("米")), result.candidates)
        assertEquals(listOf(3, 9, 2), result.actions.map { it.engineIndex })
    }

    @Test
    fun matchingOriginalDoesNotBecomeAnInjectedWordOrYieldToAnotherPrimary() {
        val original = RimeCandidate("你好", "ni hao")
        val result = promoteCorrectionCandidates(
            listOf(RimeCandidate("美好", CORRECTION_PRIMARY_COMMENT), original, correction("你好"), normal("米")),
            emptyList(), enabled = true, memoryPrimary = "你好",
        )
        assertEquals(listOf(original, correction("美好"), normal("米")), result.candidates)
        assertEquals(listOf(1, 0, 3), result.actions.map { it.engineIndex })
    }

    @Test
    fun memoryCanPromoteAWordOutsideTheEnginePageWithoutDuplicatingTheExtras() {
        val original = RimeCandidate("密好", "mi hao")
        val result = promoteCorrectionCandidates(
            listOf(original, normal("密")), emptyList(), true, listOf("你好", "你号", "你号"), "你好"
        )
        assertEquals(listOf(RimeCandidate("你好", CORRECTION_MEMORY_COMMENT), original,
            correction("你号"), normal("密")), result.candidates)
        assertEquals(listOf(CandidateAction.correction("你好"), CandidateAction.engine(0),
            CandidateAction.correction("你号"), CandidateAction.engine(1)), result.actions)
    }

    @Test
    fun tierOneAloneKeepsFirstAndNativeSelection() {
        val engine = listOf(normal("什么"), normal("甚"), normal("身"))
        assertDisplay(engine, engine, listOf(0, 1, 2))
        assertTrue(promoteCorrectionCandidates(engine, emptyList(), true).actions.isEmpty())
    }

    @Test
    fun tierTwoAloneKeepsNormalFirstAndMovesOneAlternativeToSecond() {
        val engine = listOf(normal("米"), normal("密"), normal("迷"), correction("你"))
        assertDisplay(engine, listOf(normal("米"), correction("你"), normal("密"), normal("迷")), listOf(0, 3, 1, 2))
    }

    @Test
    fun combinedTiersPreservePrimaryAndLimitAlternativesToTwo() {
        val engine = listOf(normal("你好"), normal("米"), correction("你号"), normal("迷"), correction("拟好"), correction("逆号"))
        assertDisplay(
            engine, listOf(normal("你好"), correction("你号"), correction("拟好"), normal("米"), normal("迷")),
            listOf(0, 2, 4, 1, 3)
        )
    }

    @Test
    fun duplicatesNeverDisplaceEarlierTextOrConsumeTheSecondSlot() {
        val engine = listOf(
            normal("你"), normal("米"), correction("你"), correction("米"),
            correction("迷"), correction("迷"), correction("密"), normal("密")
        )
        assertDisplay(engine, listOf(normal("你"), correction("迷"), correction("密"), normal("米")), listOf(0, 4, 6, 1))
    }

    @Test
    fun leadingDuplicateCannotRemoveTheNormalPrimaryOrStealItsAction() {
        val engine = listOf(correction("你"), normal("你"), normal("米"), correction("拟"))
        assertDisplay(engine, listOf(normal("你"), correction("拟"), normal("米")), listOf(1, 3, 2))
        assertDisplay(engine, listOf(normal("你"), normal("米")), listOf(1, 2), enabled = false)
    }

    @Test
    fun disabledFiltersStaleMarkedItemsAndKeepsNativeOrder() {
        val engine = listOf(normal("米"), correction("你"), normal("迷"), correction("拟"))
        assertDisplay(engine, listOf(normal("米"), normal("迷")), listOf(0, 2), enabled = false)
        assertDisplay(listOf(normal("米")), listOf(normal("米")), listOf(0), enabled = false)
        assertDisplay(emptyList(), emptyList(), emptyList(), enabled = false)
    }

    @Test
    fun unmarkedTierOneAndFailedLookupDoNotTrainThePressedKey() {
        assertFalse(isConfirmedOriginal(true, false, "rime_ice", "你好", 0) { arrayOf(normal("米")) })
        assertFalse(isConfirmedOriginal(true, false, "rime_ice", "你好", 0) { emptyArray() })
        assertFalse(isConfirmedOriginal(true, false, "rime_ice", "你好", 0) { arrayOf(correction("你好")) })
        assertTrue(isConfirmedOriginal(true, false, "rime_ice", "你好", 0) { arrayOf(normal("你好")) })
        assertTrue(isConfirmedOriginal(true, false, "rime_ice", "米", 1) { count ->
            assertEquals(2, count)
            arrayOf(normal("密"), normal("米"))
        })
    }

    @Test
    fun failedWriteAndSensitiveSessionSkipEvenTheLookup() {
        assertFalse(isConfirmedOriginal(false, false, "rime_ice", "你好", 0) { error("未写入") })
        assertFalse(isConfirmedOriginal(true, true, "rime_ice", "你好", 0) { error("敏感输入") })
    }

    @Test
    fun pluginAndEngineActionsFollowDisplayedCandidatesExactly() {
        val actions = listOf(
            CandidateAction.engine(0), CandidateAction.plugin("插件词"),
            CandidateAction.engine(8), CandidateAction.engine(5)
        )
        val result = promoteCorrectionCandidates(
            listOf(normal("你好"), normal("插件词"), correction("你号"), correction("拟好")), actions, true
        )
        assertEquals(listOf("你好", "你号", "拟好", "插件词"), result.candidates.map { it.text })
        assertEquals(listOf(actions[0], actions[2], actions[3], actions[1]), result.actions)
    }

    @Test
    fun extraTier2AlternativesFillSlotTwoWithoutStealingPrimary() {
        val engine = listOf(normal("秘"), normal("密"), normal("米"))
        val result = promoteCorrectionCandidates(engine, emptyList(), true, extraAlternatives = listOf("你", "秘", "你"))
        assertEquals(listOf(normal("秘"), correction("你"), normal("密"), normal("米")), result.candidates)
        assertEquals(
            listOf(CandidateAction.engine(0), CandidateAction.correction("你"), CandidateAction.engine(1), CandidateAction.engine(2)),
            result.actions
        )
        // 关闭纠错开关时，侧信道二级候选静默不注入。
        val off = promoteCorrectionCandidates(engine, emptyList(), false, extraAlternatives = listOf("你"))
        assertEquals(engine, off.candidates)
        assertTrue(off.actions.isEmpty())
    }
}
