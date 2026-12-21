package com.kingzcheung.xime.ui.keyboard

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import com.kingzcheung.xime.service.english.XimeKeyboardGeometry

class EnglishKeyRectReporter internal constructor(private val view: View) {
    private class Entry(val coordinates: LayoutCoordinates, val x: Float, val y: Float)
    private val keys = mutableMapOf<Char, Entry>()
    private var scheduled = false
    private var disposed = false

    internal fun update(key: Char, coords: LayoutCoordinates?, insetX: Float, insetY: Float) {
        if (coords == null) {
            keys.remove(key)
            return
        }
        keys[key] = Entry(coords, insetX, insetY)
        if (scheduled || disposed) return
        scheduled = true
        val generation = XimeKeyboardGeometry.beginLayout()
        // 在本轮定位完成后统一读取所有仍挂载的键。
        view.post {
            scheduled = false
            if (disposed) return@post
            for ((letter, entry) in keys) {
                val c = entry.coordinates
                if (!c.isAttached) continue
                val a = c.localToRoot(Offset.Zero)
                val b = c.localToRoot(Offset(c.size.width.toFloat(), c.size.height.toFloat()))
                XimeKeyboardGeometry.reportKey(generation, letter.code, a.x, a.y, b.x, b.y, entry.x, entry.y)
            }
            XimeKeyboardGeometry.finishLayout(generation)
        }
    }

    internal fun dispose() {
        disposed = true
        keys.clear()
    }
}

@Composable
internal fun rememberEnglishLayout(enabled: Boolean): EnglishKeyRectReporter? {
    if (!enabled) return null
    val view = LocalView.current
    val reporter = remember(view) { EnglishKeyRectReporter(view) }
    DisposableEffect(reporter) { onDispose { reporter.dispose() } }
    return reporter
}

@Composable
internal fun Modifier.reportEnglishKeyRect(key: String, reporter: EnglishKeyRectReporter?): Modifier {
    val c = key.singleOrNull()?.lowercaseChar() ?: return this
    if (reporter == null || c !in 'a'..'z') return this
    val padding = LocalKeyVisualPadding.current
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val x = with(density) { padding.calculateLeftPadding(dir).toPx() }
    val y = with(density) { padding.calculateTopPadding().toPx() }
    DisposableEffect(reporter, c) { onDispose { reporter.update(c, null, x, y) } }
    return onGloballyPositioned { reporter.update(c, it, x, y) }
}
