package com.kingzcheung.xime.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ONNX → MNN 后的旧权重清理决策（纯逻辑，不依赖 Android Context）。 */
class ObsoleteModelFilesTest {

    @Test
    fun `新权重就位时删除旧 ONNX`() {
        val obsolete = ModelStorage.obsoleteToDelete(
            modelId = "ochwpro",
            present = setOf(ModelStorage.HANDWRITING_MODEL_FILE, "ochwpro.onnx", "char_index.json"),
            newModelPresent = true,
        )
        assertEquals(listOf("ochwpro.onnx"), obsolete)
    }

    @Test
    fun `新权重缺失时不删任何文件`() {
        val obsolete = ModelStorage.obsoleteToDelete(
            modelId = "ochwpro",
            present = setOf("ochwpro.onnx", "char_index.json"),
            newModelPresent = false,
        )
        assertTrue("避免把用户唯一可用的模型删掉", obsolete.isEmpty())
    }

    @Test
    fun `未知模型不动任何文件`() {
        val obsolete = ModelStorage.obsoleteToDelete(
            modelId = "some-third-party",
            present = setOf("model_int8_dynamic.onnx"),
            newModelPresent = true,
        )
        assertTrue(obsolete.isEmpty())
    }

    @Test
    fun `联想模型旧权重在新权重就位后清理`() {
        val obsolete = ModelStorage.obsoleteToDelete(
            modelId = "predictive-text-small",
            present = setOf(ModelStorage.PREDICTION_MODEL_FILE, "model_int8_dynamic.onnx"),
            newModelPresent = true,
        )
        assertEquals(listOf("model_int8_dynamic.onnx"), obsolete)
    }

    @Test
    fun `ASR 三件套一并清理`() {
        val obsolete = ModelStorage.obsoleteToDelete(
            modelId = "zipformer-zh-int8",
            present = setOf(
                "encoder.mnn", "encoder.int8.onnx", "decoder.onnx",
                "joiner.int8.onnx", "tokens.txt",
            ),
            newModelPresent = true,
        )
        assertEquals(
            listOf("encoder.int8.onnx", "decoder.onnx", "joiner.int8.onnx"),
            obsolete,
        )
    }
}
