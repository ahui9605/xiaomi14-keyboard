package com.kingzcheung.xime.ui.keyboard

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun shouldOpticalCenterKeycap(text: String): Boolean {
    if (text.length != 1) return false
    return when (text[0]) {
        '\u3001', '\u3002', in '\u3008'..'\u3011', in '\u3014'..'\u301F',
        in '\uFF01'..'\uFF0F', in '\uFF1A'..'\uFF20',
        in '\uFF3B'..'\uFF40', in '\uFF5B'..'\uFF60',
        '\u2018', '\u2019', '\u201C', '\u201D',
        '\u2014', '\u2026', '\u2039', '\u203A',
        in '\uFE10'..'\uFE19', in '\uFE30'..'\uFE52',
        in '\uFE54'..'\uFE66', in '\uFE68'..'\uFE6B' -> true
        else -> false
    }
}

internal fun computeOpticalCenterOffsetPx(
    advancePx: Float,
    inkLeftPx: Float,
    inkRightPx: Float,
    deadzonePx: Float = 0.5f,
): Float {
    if (!advancePx.isFinite() || advancePx <= 0f ||
        !inkLeftPx.isFinite() || !inkRightPx.isFinite() || inkRightPx <= inkLeftPx
    ) return 0f

    val boxCenter = advancePx * 0.5f
    val inkCenter = (inkLeftPx + inkRightPx) * 0.5f
    val rawOffset = boxCenter - inkCenter
    if (abs(rawOffset) < deadzonePx) return 0f
    return rawOffset.coerceIn(-advancePx * 0.45f, advancePx * 0.45f)
}

private object KeycapOffsetCache {
    private const val CAPACITY = 256
    private class Entry(
        val char: Char,
        val sizeTenthsPx: Int,
        val weight: Int,
        val typefaceId: Int,
        val offset: Float,
    )

    private val entries = ArrayList<Entry>(CAPACITY)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = Rect()

    // 命中时无需分配查找键，未命中时在同一把锁内复用 Paint 和 Rect。
    @Synchronized
    fun offset(text: String, fontSizePx: Float, fontWeight: FontWeight, typeface: Typeface): Float {
        val char = text[0]
        val sizeTenthsPx = (fontSizePx * 10f).roundToInt()
        val typefaceId = System.identityHashCode(typeface)
        for (i in entries.indices) {
            val entry = entries[i]
            if (entry.char == char && entry.sizeTenthsPx == sizeTenthsPx &&
                entry.weight == fontWeight.weight && entry.typefaceId == typefaceId
            ) return entry.offset
        }

        paint.textSize = fontSizePx
        paint.typeface = when {
            fontWeight == FontWeight.Normal -> typeface
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> Typeface.create(typeface, fontWeight.weight, false)
            else -> {
                val isBold = fontWeight >= FontWeight.SemiBold
                Typeface.create(typeface, if (isBold) Typeface.BOLD else Typeface.NORMAL)
            }
        }
        paint.getTextBounds(text, 0, 1, bounds)
        val offset = computeOpticalCenterOffsetPx(
            paint.measureText(text), bounds.left.toFloat(), bounds.right.toFloat(),
        )
        if (entries.size >= CAPACITY) entries.clear()
        entries.add(Entry(char, sizeTenthsPx, fontWeight.weight, typefaceId, offset))
        return offset
    }
}

internal fun opticalKeycapOffsetXPx(
    text: String,
    fontSizePx: Float,
    fontWeight: FontWeight = FontWeight.Normal,
    typeface: Typeface = AppFonts.keyTypeface,
): Float {
    if (!shouldOpticalCenterKeycap(text) || !fontSizePx.isFinite() || fontSizePx <= 0f) return 0f
    return KeycapOffsetCache.offset(text, fontSizePx, fontWeight, typeface)
}

@Composable
internal fun Modifier.opticalPunctuationCenter(
    text: String,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
    typeface: Typeface = AppFonts.keyTypeface,
): Modifier {
    if (!shouldOpticalCenterKeycap(text) || !fontSize.isSp) return this
    val fontSizePx = with(LocalDensity.current) { fontSize.toPx() }
    val offsetX = remember(text, fontSizePx, fontWeight, typeface) {
        opticalKeycapOffsetXPx(text, fontSizePx, fontWeight, typeface)
    }
    return if (offsetX == 0f) this else graphicsLayer { translationX = offsetX }
}
