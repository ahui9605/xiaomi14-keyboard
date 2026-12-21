package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.glide.GlideCommitter
import com.kingzcheung.xime.glide.GlideContext
import com.kingzcheung.xime.glide.GlideCoordinator
import com.kingzcheung.xime.glide.GlideGeometryRegistry
import com.kingzcheung.xime.glide.GlideKeyboardController
import com.kingzcheung.xime.glide.GlideLookupResult
import com.kingzcheung.xime.glide.GlideSentenceLookup
import com.kingzcheung.xime.glide.LocalGlideContext
import com.kingzcheung.xime.glide.glideTouchModifier
import com.kingzcheung.xime.viewmodel.ShiftMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 真的多指触摸走 `detectLetterTouches`（BRO-540）：先落下的手指带过 touch slop、后落下的先抬，
 * 上屏顺序仍要等于落下顺序；长按菜单、横滑取消、已触发的绑定滑动不提前结算。
 */
@RunWith(AndroidJUnit4::class)
class LetterTapOrderTouchTest {
    @get:Rule val rule = createComposeRule()

    private val out = StringBuilder()
    private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")

    private fun keyboard(
        longPress: Map<Char, List<String>> = emptyMap(),
        swipeUp: Set<Char> = emptySet(),
        glide: GlideContext = GlideContext(),
        modifier: Modifier = Modifier,
    ) {
        rule.setContent {
            CompositionLocalProvider(
                LocalLetterTapOrder provides remember { LetterTapOrder() },
                LocalGlideContext provides glide,
            ) {
                Column(modifier) {
                    for (row in rows) Row {
                        for (ch in row) Box(Modifier.size(36.dp, 56.dp).testTag("k$ch")) {
                            SwipeableKeyButton(
                                text = ch.toString(),
                                onClick = { out.append(ch) },
                                backgroundColor = Color.Gray,
                                textColor = Color.Black,
                                letterKey = ch.toString(),
                                longPressItems = longPress[ch],
                                onLongPressSelect = { out.append(it) },
                                swipeText = if (ch in swipeUp) "^" else null,
                                onSwipe = if (ch in swipeUp) { _ -> out.append("[up$ch]") } else null,
                            )
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        for (ch in rows.joinToString("")) centers[ch] = rule.onNodeWithTag("k$ch").fetchSemanticsNode().boundsInRoot.center
    }

    private val centers = mutableMapOf<Char, Offset>()

    // 注入块里不查语义树：键位在 keyboard() 里一次取好。
    private fun at(ch: Char): Offset = centers.getValue(ch)

    private fun result(): String { rule.waitForIdle(); return out.toString() }

    // 走真实功能键，使用未配置的段名以固定内置动作，不读取用户改键。
    private fun actionKeyboard(composing: Boolean = false, semicolon: Boolean = false) {
        val shifted = mutableStateOf(false)
        val layout = mutableStateOf("")
        val env = QwertyRowEnv(
            isAsciiMode = !composing, isComposing = composing,
            isShifted = false, shiftMode = ShiftMode.OFF,
            keyBackgroundColor = Color.White, specialKeyBackgroundColor = Color.Gray,
            keyTextColor = Color.Black, specialKeyTextColor = Color.Black,
            shadowEnabled = false, shadowElevation = 0.dp, shadowShapeRadius = 8.dp,
            onKeyPress = { value ->
                out.append("[$value]")
                if (value == "shift_single") shifted.value = true
                if (value == "mode_change" || value == "ime_switch") layout.value = value
            },
            onKeyPressDown = null, onKeyRelease = null, onCommitText = null,
            onGestureAction = { action, _ -> out.append("[${action.name}]") },
            onVoiceModeChange = null, isSttEnabled = false, isVoiceMode = false, isVoiceSticky = false,
            schemaName = "", enterKeyText = "", suppressCursorMove = mutableStateOf(false),
            processSwipeState = { _, _ -> }, configVersion = 0, section = "touch_test",
            onCursorMove = { out.append("[move:$it]") },
        )
        val keys = listOf(
            listOf("w", "o", "a", "b", "candidate"),
            listOf("shift", "delete", "comma", "period", "enter"),
            listOf("space", "mode_change", "earth", "#"),
        )
        rule.setContent {
            CompositionLocalProvider(
                LocalLetterTapOrder provides remember { LetterTapOrder() },
                LocalSemicolonFinal provides semicolon,
            ) {
                // 切面板时销毁尚未抬手的字母键，模拟实际键盘重建。
                key(layout.value) {
                    Column {
                        for (row in keys) Row {
                            for (id in row) {
                                val modifier = Modifier.size(if (id == "space") 144.dp else 48.dp, 56.dp).testTag(id)
                                when (id) {
                                    "w", "a", "b" -> {
                                        val label = if (shifted.value) id.uppercase() else id
                                        SwipeableKeyButton(
                                            text = label, letterKey = id, onClick = { out.append(label) },
                                            backgroundColor = Color.Gray, textColor = Color.Black, modifier = modifier,
                                        )
                                    }
                                    "o", "#" -> SwipeableKeyButtonLandscape(
                                        text = id, letterKey = id.takeIf { it == "o" }, onClick = { out.append(id) },
                                        backgroundColor = Color.Gray, textColor = Color.Black, modifier = modifier,
                                    )
                                    "candidate" -> CandidateItem(
                                        text = "我", index = 0, onClick = { out.append("[candidate]") },
                                        textColor = Color.Black, modifier = modifier,
                                    )
                                    else -> FunctionKeyCell(id, env, modifier)
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        for (id in keys.flatten()) {
            actionCenters[id] = rule.onNodeWithTag(id).fetchSemanticsNode().boundsInRoot.center
        }
    }

    private val actionCenters = mutableMapOf<String, Offset>()
    private fun at(id: String): Offset = actionCenters.getValue(id)

    private fun assertAfterHeldLetter(id: String, action: String) {
        out.setLength(0)
        rule.onRoot().performTouchInput {
            down(0, at("w")); up(0)
            down(0, at("o")); down(1, at(id))
        }
        assertEquals("$id 按下", "wo", result())
        rule.onRoot().performTouchInput { up(1) }
        assertEquals("$id 抬起", "wo$action", result())
        rule.onRoot().performTouchInput { up(0) }
        assertEquals("$id 后松开字母", "wo$action", result())
    }

    @Test fun spaceDownSettlesLastLetterEvenWhenSpaceLiftsFirst() {
        actionKeyboard()
        assertAfterHeldLetter("space", "[space]")
    }

    @Test fun shiftSettlesLowercaseBeforeRecompositionAndNextLetter() {
        actionKeyboard()
        rule.onRoot().performTouchInput {
            down(0, at("a")); down(1, at("shift"))
        }
        assertEquals("a[shift_single]", result())
        rule.onRoot().performTouchInput {
            up(1); down(1, at("b")); up(1); up(0)
        }
        assertEquals("a[shift_single]B", result())
    }

    @Test fun secondShiftDownAlsoSettlesBeforeCaps() {
        actionKeyboard()
        rule.onRoot().performTouchInput {
            down(0, at("shift")); up(0)
            down(0, at("o")); down(1, at("shift")); up(1); up(0)
        }
        assertEquals("[shift_single]o[shift_caps]", result())
    }

    @Test fun deletePunctuationEnterAndCandidateSettleOnDown() {
        actionKeyboard()
        assertAfterHeldLetter("delete", "[DELETE]")
        assertAfterHeldLetter("comma", "[,]")
        assertAfterHeldLetter("period", "[.]")
        assertAfterHeldLetter("enter", "[ENTER]")
        assertAfterHeldLetter("#", "#")
        assertAfterHeldLetter("candidate", "[candidate]")
    }

    @Test fun layoutSwitchDoesNotLoseOrReplayHeldLetter() {
        actionKeyboard()
        assertAfterHeldLetter("mode_change", "[mode_change]")
        assertAfterHeldLetter("earth", "[ime_switch]")
    }

    @Test fun composingShiftSettlesBeforeWordSeparator() {
        actionKeyboard(composing = true)
        assertAfterHeldLetter("shift", "[word_separator]")
    }

    @Test fun composingShiftSettlesBeforeSemicolon() {
        actionKeyboard(composing = true, semicolon = true)
        assertAfterHeldLetter("shift", "[;]")
    }

    @Test fun spaceJitterAndDiagonalMovementStillTap() {
        actionKeyboard()
        rule.onRoot().performTouchInput {
            down(0, at("space")); moveBy(0, Offset(10f, 0f)); up(0)
            down(0, at("space")); moveBy(0, Offset(22.dp.toPx(), 18.dp.toPx())); up(0)
        }
        assertEquals("[space][space]", result())
    }

    @Test fun spaceAccumulatesSmallMovesAndDoesNotTapAfterDrag() {
        actionKeyboard()
        rule.onRoot().performTouchInput {
            down(0, at("space"))
            repeat(25) { moveBy(0, Offset(1.dp.toPx(), 0f)) }
            up(0)
            down(0, at("space")); moveBy(0, Offset(-45.dp.toPx(), 0f)); up(0)
            down(0, at("space")); up(0)
        }
        assertEquals("[move:1][move:-2][space]", result())
    }

    @Test fun spaceLongPressAndCursorDragAreMutuallyExclusive() {
        rule.setContent {
            Column {
                for (id in listOf("direct", "menu")) {
                    SpaceKey(
                        schemaName = "", isAsciiMode = true, isSttEnabled = false,
                        isVoiceMode = false, voiceSticky = false,
                        keyBackgroundColor = Color.Gray, keyTextColor = Color.Black,
                        shadowEnabled = false, shadowElevation = 0.dp, shadowShapeRadius = 8.dp,
                        modifier = Modifier.size(144.dp, 56.dp).testTag(id),
                        onKeyPress = { out.append(it) }, onKeyPressDown = null, onKeyRelease = null,
                        onVoiceModeChange = null, onLongPress = { out.append("[switch]") },
                        longPressItems = if (id == "menu") listOf("item") else null,
                        onLongPressSelect = { out.append("[$it]") },
                        onCursorMove = { out.append("[move:$it]") },
                    )
                }
            }
        }
        for (id in listOf("direct", "menu")) {
            val space = rule.onNodeWithTag(id)
            space.performTouchInput { down(0, center) }
            rule.mainClock.advanceTimeBy(1000)
            space.performTouchInput { moveBy(0, Offset(25.dp.toPx(), 0f)); up(0) }
            space.performTouchInput { down(0, center); moveBy(0, Offset(25.dp.toPx(), 0f)) }
            rule.mainClock.advanceTimeBy(1000)
            space.performTouchInput { up(0) }
        }
        assertEquals("[switch][move:1][item][move:1]", result())
    }

    @Test fun secondFingerOnSpaceCannotStealCursorOrDelayRelease() {
        actionKeyboard()
        rule.onRoot().performTouchInput {
            down(0, at("space"))
            down(1, at("space") + Offset(20.dp.toPx(), 0f))
            moveBy(1, Offset(30.dp.toPx(), 0f))
            up(0)
        }
        assertEquals("[space]", result())
        rule.onRoot().performTouchInput { up(1) }
        assertEquals("[space]", result())
    }

    @Test fun secondFingerCancelsCapturedGlideAndStillTypes() {
        val registry = GlideGeometryRegistry()
        val lookup = object : GlideSentenceLookup {
            override fun lookup(rawInput: String, maxCount: Int) = GlideLookupResult.NoCandidate
        }
        val committer = object : GlideCommitter {
            override fun installRawInput(rawInput: String) = false
            override fun selectCandidate(rawInput: String, text: String) = false
        }
        val controller = GlideKeyboardController(registry, GlideCoordinator(lookup, committer), glideEnabled = { true })
        keyboard(
            glide = GlideContext(enabled = true, registry = registry, controller = controller),
            modifier = glideTouchModifier(
                controller = controller, onGlideCode = { out.append("[code]") },
                hostToken = "test", schemaFingerprint = "test",
                onGlideCaptured = { out.append("[glide]") },
                onGestureFinished = { out.append("[end]") },
            ),
        )
        rule.onRoot().performTouchInput {
            down(0, at('w')); moveBy(0, at('r') - at('w'))
            down(1, at('o')); up(1); up(0)
        }
        assertEquals("[glide][end]o", result())
    }

    @Test fun boundVerticalSwipeInProgressSurvivesAnotherTap() {
        keyboard(swipeUp = setOf('b'))
        rule.onRoot().performTouchInput {
            down(0, at('b')); moveBy(0, Offset(0f, -28.dp.toPx()))
            down(1, at('o')); up(1)
            moveBy(0, Offset(0f, -60.dp.toPx())); up(0)
        }
        assertEquals("o[upb]", result())
    }

    @Test fun shortDiagonalAndUnboundVerticalMovesStayOrdered() {
        keyboard(swipeUp = setOf('b'))
        rule.onRoot().performTouchInput {
            for (delta in listOf(
                Offset(0f, -15.dp.toPx()), Offset(20.dp.toPx(), -27.dp.toPx()), Offset(0f, 28.dp.toPx()),
            )) {
                down(0, at('b')); moveBy(0, delta)
                down(1, at('o')); up(1); up(0)
            }
        }
        assertEquals("bobobo", result())
    }

    @Test fun draggedFirstFingerFlushesBeforeLaterFingerReleasesFirst() {
        keyboard()
        val w = at('w'); val o = at('o')
        rule.onRoot().performTouchInput {
            down(0, w); moveBy(0, Offset(9.dp.toPx(), 11.dp.toPx()))
            down(1, o); up(1); up(0)
        }
        assertEquals("wo", result())
    }

    @Test fun draggedFirstFingerReleasingFirstStillCommitsOnce() {
        keyboard()
        val w = at('w'); val o = at('o')
        rule.onRoot().performTouchInput {
            down(0, w); moveBy(0, Offset(9.dp.toPx(), 11.dp.toPx()))
            down(1, o); up(0); up(1)
        }
        assertEquals("wo", result())
    }

    @Test fun liangWithDraggedIAndAReleasedFirst() {
        keyboard()
        rule.onRoot().performTouchInput {
            down(0, at('l')); up(0)
            down(0, at('i')); moveBy(0, Offset(-7.dp.toPx(), 9.dp.toPx()))
            down(1, at('a')); up(1); up(0)
            down(0, at('n')); up(0)
            down(1, at('g')); up(1)
        }
        assertEquals("liang", result())
    }

    @Test fun earlySettledFingerIgnoresLaterSwipe() {
        keyboard(swipeUp = setOf('w'))
        val w = at('w'); val o = at('o')
        rule.onRoot().performTouchInput {
            down(0, w); moveBy(0, Offset(0f, -10.dp.toPx()))
            down(1, o)
            moveBy(0, Offset(0f, -90.dp.toPx()))
            up(1); up(0)
        }
        assertEquals("wo", result())
    }

    @Test fun singleFingerSmallDragIsStillATap() {
        keyboard()
        rule.onRoot().performTouchInput {
            down(0, at('w')); moveBy(0, Offset(10.dp.toPx(), 10.dp.toPx())); up(0)
        }
        assertEquals("w", result())
    }

    @Test fun longPressMenuFingerIsNotFlushed() {
        keyboard(longPress = mapOf('w' to listOf("2")))
        val w = at('w'); val o = at('o')
        rule.onRoot().performTouchInput { down(0, w) }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.onRoot().performTouchInput { down(1, o); up(1) }
        assertEquals("o", result())
        rule.onRoot().performTouchInput { up(0) }
        assertEquals("o2", result())
    }

    @Test fun firedSwipeIsNotFlushedAsTap() {
        keyboard(swipeUp = setOf('w'))
        val w = at('w'); val o = at('o')
        rule.onRoot().performTouchInput {
            down(0, w); moveBy(0, Offset(0f, -40.dp.toPx())); moveBy(0, Offset(0f, -50.dp.toPx()))
            down(1, o); up(1); up(0)
        }
        assertEquals("[upw]o", result())
    }

    @Test fun horizontallyCancelledFingerIsNotFlushed() {
        keyboard()
        val q = at('q'); val o = at('o')
        rule.onRoot().performTouchInput {
            down(0, q)
            for (i in 1..4) moveBy(0, Offset(20.dp.toPx(), 0f))
            down(1, o); up(1); up(0)
        }
        assertEquals("o", result())
    }

    /** 两指交替，每指落下后随机带 0～15dp（480dpi 下约 0～45px），后落下的手指随机先抬或后抬。 */
    @Test fun randomOverlappingRollsKeepDownOrder() {
        val rnd = Random(540)
        val letters = rows.joinToString("")
        keyboard(longPress = rows[0].associateWith { listOf("${rows[0].indexOf(it)}") })
        repeat(300) { n ->
            out.setLength(0)
            val word = String(CharArray(3 + rnd.nextInt(6)) { letters[rnd.nextInt(letters.length)] })
            var held: Int? = null
            rule.onRoot().performTouchInput {
                word.forEachIndexed { i, ch ->
                    val id = i % 2
                    down(id, at(ch))
                    val r = rnd.nextFloat() * 15.dp.toPx()
                    val a = rnd.nextFloat() * 6.2832f
                    if (r > 0.5f) moveBy(id, Offset(r * cos(a), r * sin(a)))
                    val prev = held
                    if (prev == null) held = id
                    else if (rnd.nextBoolean()) { up(prev); held = id }
                    else { up(id); up(prev); held = null }
                }
                held?.let { up(it) }
            }
            assertEquals("case $n", word, result())
        }
    }
}
