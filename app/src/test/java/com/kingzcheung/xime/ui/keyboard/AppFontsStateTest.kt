package com.kingzcheung.xime.ui.keyboard

import android.graphics.Typeface
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.font.FontFamily
import org.junit.After
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock

/**
 * 按键组合阶段直接读的字体（[AppFonts.keyFontFamily]、[AppFonts.keyLabelFontFamily]、
 * [AppFonts.keyLabelTypeface]）必须是 Compose 状态。
 *
 * 锁定：BRO-459 让按键参数稳定后，按键会被强跳过；字体若是普通变量，换字体后
 * 不按键就不重组，键面继续用旧字体（可能一半新一半旧）。是状态的话，读的地方
 * 订阅了它，换字体时立即重组。重复写入同样的值不能触发通知（打字时不多重组）。
 */
class AppFontsStateTest {

    @After
    fun reset() {
        AppFonts.publishKeyFonts(null, null, null)
        Snapshot.sendApplyNotifications()
    }

    /** 在快照观察下执行 [read]，返回读到的状态对象。 */
    private fun readsOf(read: () -> Unit): Set<Any> {
        val reads = mutableSetOf<Any>()
        Snapshot.observe(readObserver = { reads.add(it) }) { read() }
        return reads
    }

    /** 执行 [write] 后发送通知，返回本次被改动的状态对象。 */
    private fun changesOf(write: () -> Unit): Set<Any> {
        val changed = mutableSetOf<Any>()
        Snapshot.sendApplyNotifications()
        val handle = Snapshot.registerApplyObserver { set, _ -> changed.addAll(set) }
        try {
            write()
            Snapshot.sendApplyNotifications()
        } finally {
            handle.dispose()
        }
        return changed
    }

    @Test
    fun `换字体后读按键字体的地方会收到变更`() {
        AppFonts.publishKeyFonts(FontFamily.Serif, FontFamily.Monospace, mock<Typeface>())
        Snapshot.sendApplyNotifications()

        val keyReads = readsOf { AppFonts.keyFontFamily }
        val labelReads = readsOf { AppFonts.keyLabelFontFamily }
        val typefaceReads = readsOf { AppFonts.keyLabelTypeface }
        assertTrue("keyFontFamily 读了状态", keyReads.isNotEmpty())
        assertTrue("keyLabelFontFamily 读了状态", labelReads.isNotEmpty())
        assertTrue("keyLabelTypeface 读了状态", typefaceReads.isNotEmpty())

        val newTypeface = mock<Typeface>()
        val changed = changesOf {
            AppFonts.publishKeyFonts(FontFamily.Cursive, FontFamily.SansSerif, newTypeface)
        }
        assertTrue("keyFontFamily 的读者被通知", keyReads.any { it in changed })
        assertTrue("keyLabelFontFamily 的读者被通知", labelReads.any { it in changed })
        assertTrue("keyLabelTypeface 的读者被通知", typefaceReads.any { it in changed })

        assertSame(FontFamily.Cursive, AppFonts.keyFontFamily)
        assertSame(FontFamily.SansSerif, AppFonts.keyLabelFontFamily)
        assertSame(newTypeface, AppFonts.keyLabelTypeface)
    }

    @Test
    fun `未配置主字字体时回退默认字体`() {
        AppFonts.publishKeyFonts(null, FontFamily.Monospace, mock<Typeface>())
        Snapshot.sendApplyNotifications()
        assertSame(FontFamily.Default, AppFonts.keyFontFamily)
    }

    @Test
    fun `写入同样的字体不发通知`() {
        val typeface = mock<Typeface>()
        AppFonts.publishKeyFonts(FontFamily.Serif, FontFamily.Monospace, typeface)
        Snapshot.sendApplyNotifications()

        val reads = readsOf {
            AppFonts.keyFontFamily
            AppFonts.keyLabelFontFamily
            AppFonts.keyLabelTypeface
        }
        val changed = changesOf {
            AppFonts.publishKeyFonts(FontFamily.Serif, FontFamily.Monospace, typeface)
        }
        assertTrue("同值写入不能让按键重组", reads.none { it in changed })
    }
}
