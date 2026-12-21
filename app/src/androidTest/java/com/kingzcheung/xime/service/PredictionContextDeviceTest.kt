package com.kingzcheung.xime.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.association.Boundary
import com.kingzcheung.xime.association.BuiltinWordPredictEngine
import com.kingzcheung.xime.association.HabitContext
import com.kingzcheung.xime.association.HabitSnapshot
import com.kingzcheung.xime.association.PersonalHabitPredictor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PredictionContextDeviceTest {
    @Test fun digitEndingContextReturnsNothing() {
        assertFalse(PredictionManager.isValidPredictionContext("2024"))
    }

    @Test fun validChineseContextWithoutPersonalHistoryStaysQuiet() {
        assertTrue(PredictionManager.isValidPredictionContext("今天天气"))
        val context = HabitContext(1, "test", prev1 = "天气", boundary = Boundary.AFTER_WORD)
        assertNull(PersonalHabitPredictor.predict(HabitSnapshot(), context, 0L))
    }

    @Test fun bundledDictionaryCanStillRecallAnExactKey() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(BuiltinWordPredictEngine.isAvailable(app))
        assertTrue(BuiltinWordPredictEngine.predict("天气", 20).any { it.text == "预报" })
    }
}
