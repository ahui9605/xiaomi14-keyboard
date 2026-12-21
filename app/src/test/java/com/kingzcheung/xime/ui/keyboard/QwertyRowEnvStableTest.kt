package com.kingzcheung.xime.ui.keyboard

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.keyboard.GestureAction
import com.kingzcheung.xime.viewmodel.ShiftMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 行环境稳定化（[forwarders] / [withForwarders]，[rememberStableRowEnv] 的纯逻辑部分）。
 *
 * 锁定：只差回调对象时视为同一个 env（各行可跳过重组）；值变了就不相等；
 * 原来为空的回调仍为空；转发函数总是调到最新的回调。
 */
class QwertyRowEnvStableTest {

    private val suppress = mutableStateOf(false)

    private fun env(
        isShifted: Boolean = false,
        onKeyPress: (String) -> Unit = {},
        onKeyPressDown: ((String) -> Unit)? = {},
        onGestureAction: ((GestureAction, String) -> Unit)? = { _, _ -> },
        processSwipeState: (SwipeState, Rect) -> Unit = { _, _ -> },
        onCursorMove: ((Int) -> Unit)? = null,
    ) = QwertyRowEnv(
        isAsciiMode = true,
        isShifted = isShifted,
        shiftMode = ShiftMode.OFF,
        keyBackgroundColor = Color.White,
        specialKeyBackgroundColor = Color.Gray,
        keyTextColor = Color.Black,
        specialKeyTextColor = Color.Black,
        shadowEnabled = false,
        shadowElevation = 1.dp,
        shadowShapeRadius = 8.dp,
        onKeyPress = onKeyPress,
        onKeyPressDown = onKeyPressDown,
        onKeyRelease = null,
        onCommitText = null,
        onGestureAction = onGestureAction,
        onVoiceModeChange = null,
        isSttEnabled = false,
        isVoiceMode = false,
        isVoiceSticky = false,
        schemaName = "",
        enterKeyText = "",
        suppressCursorMove = suppress,
        processSwipeState = processSwipeState,
        configVersion = 0,
        onCursorMove = onCursorMove,
    )

    @Test
    fun `只差回调对象时两次结果相等`() {
        val first = env()
        val fw = first.forwarders { first }
        // 每次重组新建的回调（新 lambda 对象）
        val a = env(onKeyPress = { }, onGestureAction = { _, _ -> }).withForwarders(fw)
        val b = env(onKeyPress = { }, onGestureAction = { _, _ -> }).withForwarders(fw)
        assertEquals(a, b)
        assertSame(a.onKeyPress, b.onKeyPress)
    }

    @Test
    fun `值变了就不相等`() {
        val first = env()
        val fw = first.forwarders { first }
        assertNotEquals(env(isShifted = false).withForwarders(fw), env(isShifted = true).withForwarders(fw))
    }

    @Test
    fun `空回调仍为空、非空的换成转发`() {
        val first = env()
        val fw = first.forwarders { first }
        val e = env(onKeyPressDown = null, onCursorMove = null).withForwarders(fw)
        assertNull(e.onKeyPressDown)
        assertNull(e.onKeyRelease)
        assertNull(e.onCursorMove)
        assertNotNull(e.onGestureAction)
        // 空与非空要算不同的 env
        assertNotEquals(e, env(onKeyPressDown = {}).withForwarders(fw))
    }

    @Test
    fun `转发调到最新的回调`() {
        val log = mutableListOf<String>()
        var latest = env(onKeyPress = { log += "old:$it" })
        val fw = latest.forwarders { latest }
        val stable = latest.withForwarders(fw)
        latest = env(
            onKeyPress = { log += "new:$it" },
            onKeyPressDown = { log += "down:$it" },
            onGestureAction = { a, v -> log += "g:$a:$v" },
            processSwipeState = { _, _ -> log += "swipe" },
            onCursorMove = { log += "move:$it" },
        )
        stable.onKeyPress("a")
        stable.onKeyPressDown!!.invoke("b")
        stable.onGestureAction!!.invoke(GestureAction.NONE, "c")
        stable.processSwipeState(SwipeState(), Rect.Zero)
        fw.onCursorMove!!.invoke(3)
        assertEquals(listOf("new:a", "down:b", "g:NONE:c", "swipe", "move:3"), log)
    }
}
