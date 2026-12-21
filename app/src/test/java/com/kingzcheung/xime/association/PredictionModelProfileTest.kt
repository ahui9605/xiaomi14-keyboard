package com.kingzcheung.xime.association

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 联想模型 [BOS] 前缀判定：见 [PredictionModelProfile]。 */
class PredictionModelProfileTest {

    @Test
    fun `v1 系模型前置 BOS`() {
        listOf(
            "predictive-text-small",
            "predictive-text-base",
            "ximegboard-prediction",
        ).forEach { assertTrue("$it 应前置 BOS", PredictionModelProfile.prefixesBos(it)) }
    }

    @Test
    fun `v2 模型不加 BOS`() {
        assertFalse(PredictionModelProfile.prefixesBos("predictive-text-base-v2"))
        assertFalse(PredictionModelProfile.prefixesBos("predictive-text-small-v2"))
    }

    @Test
    fun `未知或空 id 不加 BOS`() {
        assertFalse(PredictionModelProfile.prefixesBos(null))
        assertFalse(PredictionModelProfile.prefixesBos(""))
        assertFalse(PredictionModelProfile.prefixesBos("   "))
        assertFalse(PredictionModelProfile.prefixesBos("my-own-model"))
    }

    @Test
    fun `id 前后空白不影响判定`() {
        assertTrue(PredictionModelProfile.prefixesBos(" predictive-text-base "))
    }
}
