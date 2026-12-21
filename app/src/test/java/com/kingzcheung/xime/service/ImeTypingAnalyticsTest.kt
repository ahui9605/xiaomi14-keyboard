package com.kingzcheung.xime.service

import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.mutableStateOf
import com.kingzcheung.xime.analytics.TypingBehaviorRecorder
import com.kingzcheung.xime.service.english.XimeKeyboardGeometry
import com.kingzcheung.xime.settings.SettingsPreferences
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.*

class ImeTypingAnalyticsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun sessionRecordsAllKindsAndFailsClosedAcrossSwitches() {
        val service = mock<XimeInputMethodService>()
        val prefs = mock<SharedPreferences>()
        val resources = mock<Resources>()
        val ui = mutableStateOf(InputUIState(isAsciiMode = false))
        val state = CandidateState(
            candidates = listOf("猫", "毛", "帽", "冒", "贸", "矛", "茅"),
            candidateComments = listOf(CORRECTION_PRIMARY_COMMENT), inputText = "mao", preeditText = "mao",
        )
        val info = EditorInfo().apply { packageName = "test.host"; inputType = InputType.TYPE_CLASS_TEXT }
        val target = EditorTarget(1, null, info.packageName, false)
        whenever(service.editorUndoSession).thenReturn(1)
        whenever(service.resources).thenReturn(resources)
        whenever(resources.configuration).thenReturn(Configuration())
        whenever(service.uiState).thenReturn(ui)
        whenever(service.candidateState).thenReturn(mutableStateOf(state))
        whenever(service.isCurrent(target)).thenReturn(true)
        whenever(service.isHostEditorTarget()).thenReturn(true)
        whenever(service.getSharedPreferences(any(), any())).thenReturn(prefs)
        whenever(prefs.getBoolean(SettingsPreferences.KEY_TYPING_ANALYTICS_ENABLED, false)).thenReturn(true)
        val geometry = XimeKeyboardGeometry
        val generation = geometry.beginLayout()
        listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").forEachIndexed { row, keys ->
            keys.forEachIndexed { i, c ->
                geometry.reportKey(generation, c.code, 10f * i, 10f * row, 10f * i + 10, 10f * row + 10)
            }
        }
        geometry.finishLayout(generation)
        TypingBehaviorRecorder(folder.root, enabled = true, minFreeBytes = 0).use { recorder ->
            val events = ImeTypingAnalytics(service, recorder)
            events.start(info)
            events.update()
            val touch = TypingContact(5, 100, 2f, 8f, 22f, 18f, 10f, 10f)
            for (time in listOf(100L, 152L)) TypingContact.dispatch(touch.copy(time = time)) {
                events.key(target, "m", false, false, "tap")
            }
            events.delete(target, true)
            events.zhPick(target, state, 0, "space")
            ui.value = ui.value.copy(isAsciiMode = true)
            events.update(Configuration.ORIENTATION_LANDSCAPE)
            events.english(target, "auto_commit", "teh", "the", " ", System.nanoTime(), "WRITTEN")
            events.commit(target, "a".repeat(199) + "😀", "en_word")
            events.end()
            info.inputType = 129
            events.start(info)
            events.key(target, "secret", false, false, "tap")
            events.commit(target, "secret", "en_word")
            events.end()
            info.inputType = InputType.TYPE_CLASS_TEXT
            info.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            events.start(info)
            events.delete(target, false)
            events.end()
            assertTrue(recorder.flushSync())
            val rows = recorder.listEventFiles().flatMap { it.readLines() }.map(::JSONObject)
            assertEquals(listOf("layout", "key", "key", "delete", "zh_pick", "zh_correct",
                "en_event", "commit", "session_end"), rows.map { it.getString("e") })
            assertEquals(26, rows[0].getJSONArray("keys").length())
            assertEquals(5, rows[1].getInt("ptr"))
            assertEquals(-0.3, rows[1].getDouble("dx"), 0.0001)
            assertEquals(52, rows[2].getInt("gapMs"))
            assertEquals(6, rows[4].getJSONArray("topCands").length())
            assertEquals("landscape", rows[6].getString("orient"))
            assertEquals(199, rows[7].getString("text").length)
            assertEquals(201, rows[7].getInt("len"))
            assertEquals(2, rows.last().getInt("keyCount"))
            assertEquals(1, rows.last().getInt("autoCorrectCount"))
            assertEquals(1, rows.last().getInt("zhPickCount"))
        }
    }
}
