package com.kingzcheung.xime.settings

import android.content.Context
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.junit.MockitoJUnitRunner
import org.mockito.kotlin.any
import org.mockito.kotlin.eq
import org.mockito.kotlin.whenever

@RunWith(MockitoJUnitRunner::class)
class PredictionSourcePreferencesTest {
    @Mock private lateinit var context: Context
    @Mock private lateinit var prefs: SharedPreferences

    @Before
    fun setUp() {
        whenever(context.getSharedPreferences(any(), any())).thenReturn(prefs)
    }

    private fun contextWith(stored: String?): Context {
        whenever(prefs.getString(eq("prediction_engine_source"), any())).thenReturn(stored)
        return context
    }

    @Test
    fun `没有存过值时默认内置引擎`() {
        val context = contextWith(null)
        assertEquals(PredictionSourcePreferences.SOURCE_BUILTIN, PredictionSourcePreferences.getSource(context))
        assertTrue(PredictionSourcePreferences.isBuiltin(context))
    }

    @Test
    fun `非法值归一为内置`() {
        assertEquals(PredictionSourcePreferences.SOURCE_BUILTIN, PredictionSourcePreferences.normalize(null))
        assertEquals(PredictionSourcePreferences.SOURCE_BUILTIN, PredictionSourcePreferences.normalize(""))
        assertEquals(PredictionSourcePreferences.SOURCE_BUILTIN, PredictionSourcePreferences.normalize("onnx"))
        assertEquals(PredictionSourcePreferences.SOURCE_MNN, PredictionSourcePreferences.normalize("mnn"))
        assertEquals(PredictionSourcePreferences.SOURCE_BUILTIN, PredictionSourcePreferences.normalize("builtin"))
    }

    @Test
    fun `存过 mnn 时读取为模型引擎`() {
        val context = contextWith("mnn")
        assertEquals(PredictionSourcePreferences.SOURCE_MNN, PredictionSourcePreferences.getSource(context))
        assertFalse(PredictionSourcePreferences.isBuiltin(context))
    }
}
