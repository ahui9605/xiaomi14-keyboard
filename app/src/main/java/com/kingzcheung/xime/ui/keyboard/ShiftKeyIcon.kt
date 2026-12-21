package com.kingzcheung.xime.ui.keyboard

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.dp
import com.kingzcheung.xime.viewmodel.ShiftMode

@Composable
internal fun ShiftKeyIcon(shiftMode: ShiftMode, color: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val unit = size.width / 24f
        val arrow = Path().apply {
            moveTo(12f * unit, 2f * unit)
            lineTo(3f * unit, 11f * unit)
            lineTo(7.5f * unit, 11f * unit)
            lineTo(7.5f * unit, 19f * unit)
            lineTo(16.5f * unit, 19f * unit)
            lineTo(16.5f * unit, 11f * unit)
            lineTo(21f * unit, 11f * unit)
            close()
        }
        if (shiftMode == ShiftMode.OFF) {
            drawPath(arrow, color, style = Stroke(width = 1.8f * unit, join = StrokeJoin.Round))
        } else {
            drawPath(arrow, color)
        }
        if (shiftMode == ShiftMode.CAPS) {
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(7.5f * unit, 22f * unit),
                end = androidx.compose.ui.geometry.Offset(16.5f * unit, 22f * unit),
                strokeWidth = 2f * unit,
            )
        }
    }
}
