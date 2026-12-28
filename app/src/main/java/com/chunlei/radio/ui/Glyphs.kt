package com.chunlei.radio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** 轻量矢量图标（24 单位画布，Canvas 手绘，不依赖图标库） */
enum class GlyphKind {
    PIN, GRID, HEART, PLUS, SLIDERS, SEARCH, CLOSE, CHECK, TRASH, EDIT, COPY, REFRESH,
    PLAY, PAUSE, PREV, NEXT, MORE, BOOKMARK, WAVE, EYE_OFF, BAN, GLOBE,
    REC, STOP, SHARE, TV,
}

@Composable
fun Glyph(
    kind: GlyphKind,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    filled: Boolean = false,
    strokeWidth: Dp = 1.8.dp,
) {
    Canvas(modifier.size(size)) {
        val u = this.size.minDimension / 24f
        val sw = strokeWidth.toPx()
        val color = tint

        fun ln(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), sw, StrokeCap.Round)
        }

        fun circ(cx: Float, cy: Float, r: Float, fill: Boolean = false, circleColor: Color = color) {
            if (fill) drawCircle(circleColor, r * u, Offset(cx * u, cy * u))
            else drawCircle(circleColor, r * u, Offset(cx * u, cy * u), style = Stroke(sw))
        }

        fun rr(x: Float, y: Float, w: Float, h: Float, r: Float = 1.8f, fill: Boolean = false) {
            if (fill) drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u))
            else drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u), style = Stroke(sw))
        }

        fun poly(pts: List<Pair<Float, Float>>, close: Boolean = false, fill: Boolean = false) {
            val path = Path()
            pts.forEachIndexed { i, (x, y) ->
                if (i == 0) path.moveTo(x * u, y * u) else path.lineTo(x * u, y * u)
            }
            if (close) path.close()
            if (fill) drawPath(path, color)
            else drawPath(path, color, style = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        when (kind) {
            GlyphKind.PIN -> {
                val path = Path()
                path.moveTo(12f * u, 21f * u)
                path.cubicTo(7f * u, 15.6f * u, 5f * u, 13f * u, 5f * u, 10f * u)
                path.cubicTo(5f * u, 6.1f * u, 8.1f * u, 3f * u, 12f * u, 3f * u)
                path.cubicTo(15.9f * u, 3f * u, 19f * u, 6.1f * u, 19f * u, 10f * u)
                path.cubicTo(19f * u, 13f * u, 17f * u, 15.6f * u, 12f * u, 21f * u)
                path.close()
                if (filled) drawPath(path, color) else drawPath(path, color, style = Stroke(sw, join = StrokeJoin.Round))
                circ(12f, 10f, 2.3f, fill = filled)
            }
            GlyphKind.GRID -> {
                rr(4f, 4f, 6.6f, 6.6f, 1.6f, filled)
                rr(13.4f, 4f, 6.6f, 6.6f, 1.6f, filled)
                rr(4f, 13.4f, 6.6f, 6.6f, 1.6f, filled)
                rr(13.4f, 13.4f, 6.6f, 6.6f, 1.6f, filled)
            }
            GlyphKind.HEART -> {
                val path = Path()
                path.moveTo(12f * u, 20f * u)
                path.cubicTo(12f * u, 20f * u, 4f * u, 14.8f * u, 4f * u, 9.2f * u)
                path.cubicTo(4f * u, 6.2f * u, 6.4f * u, 4f * u, 9.2f * u, 4f * u)
                path.cubicTo(10.8f * u, 4f * u, 12f * u, 4.9f * u, 12f * u, 4.9f * u)
                path.cubicTo(12f * u, 4.9f * u, 13.2f * u, 4f * u, 14.8f * u, 4f * u)
                path.cubicTo(17.6f * u, 4f * u, 20f * u, 6.2f * u, 20f * u, 9.2f * u)
                path.cubicTo(20f * u, 14.8f * u, 12f * u, 20f * u, 12f * u, 20f * u)
                path.close()
                if (filled) drawPath(path, color) else drawPath(path, color, style = Stroke(sw, join = StrokeJoin.Round))
            }
            GlyphKind.PLUS -> {
                ln(12f, 5f, 12f, 19f)
                ln(5f, 12f, 19f, 12f)
            }
            GlyphKind.SLIDERS -> {
                ln(4f, 7f, 12.6f, 7f); ln(18.6f, 7f, 20f, 7f); circ(15.6f, 7f, 2.3f)
                ln(4f, 17f, 6.4f, 17f); ln(12.4f, 17f, 20f, 17f); circ(9.4f, 17f, 2.3f)
            }
            GlyphKind.SEARCH -> {
                circ(11f, 11f, 6.3f)
                ln(15.8f, 15.8f, 20.5f, 20.5f)
            }
            GlyphKind.CLOSE -> {
                ln(6f, 6f, 18f, 18f)
                ln(18f, 6f, 6f, 18f)
            }
            GlyphKind.CHECK -> poly(listOf(5f to 12.5f, 10f to 17.5f, 19f to 7f))
            GlyphKind.TRASH -> {
                ln(4f, 7f, 20f, 7f)
                poly(listOf(9f to 7f, 9f to 4.6f, 15f to 4.6f, 15f to 7f))
                poly(listOf(6.5f to 7f, 7.5f to 20f, 16.5f to 20f, 17.5f to 7f))
                ln(10f, 11f, 10f, 16f); ln(14f, 11f, 14f, 16f)
            }
            GlyphKind.EDIT -> {
                poly(listOf(4f to 20f, 4.6f to 16f, 15.4f to 5.2f, 18.8f to 8.6f, 8f to 19.4f), close = true)
                ln(13.2f, 7.4f, 16.6f, 10.8f)
            }
            GlyphKind.COPY -> {
                rr(8.5f, 8.5f, 11.5f, 11.5f, 2f)
                poly(listOf(5.5f to 15.5f, 5.5f to 5.5f, 15.5f to 5.5f))
            }
            GlyphKind.REFRESH -> {
                drawArc(color, startAngle = -55f, sweepAngle = 290f, useCenter = false,
                    topLeft = Offset(5f * u, 5f * u), size = Size(14f * u, 14f * u),
                    style = Stroke(sw, cap = StrokeCap.Round))
                poly(listOf(8.2f to 6.6f, 4.6f to 6.4f, 5.6f to 10f))
            }
            GlyphKind.PLAY -> poly(listOf(8f to 5f, 19f to 12f, 8f to 19f), close = true, fill = true)
            GlyphKind.PAUSE -> {
                rr(6.6f, 5f, 4.4f, 14f, 1.4f, true)
                rr(13f, 5f, 4.4f, 14f, 1.4f, true)
            }
            GlyphKind.PREV -> {
                rr(5.6f, 5f, 2.4f, 14f, 1.2f, true)
                poly(listOf(19f to 5.4f, 19f to 18.6f, 9.2f to 12f), close = true, fill = true)
            }
            GlyphKind.NEXT -> {
                rr(16f, 5f, 2.4f, 14f, 1.2f, true)
                poly(listOf(5f to 5.4f, 5f to 18.6f, 14.8f to 12f), close = true, fill = true)
            }
            GlyphKind.MORE -> {
                circ(6f, 12f, 1.8f, true); circ(12f, 12f, 1.8f, true); circ(18f, 12f, 1.8f, true)
            }
            GlyphKind.BOOKMARK -> poly(listOf(7f to 4f, 17f to 4f, 17f to 20f, 12f to 16.2f, 7f to 20f), close = true, fill = filled)
            GlyphKind.WAVE -> poly(listOf(3f to 12f, 7f to 12f, 9.2f to 6f, 12f to 18f, 15f to 9f, 17f to 12f, 21f to 12f))
            GlyphKind.EYE_OFF -> {
                val path = Path()
                path.moveTo(3f * u, 12f * u)
                path.cubicTo(5.5f * u, 7.4f * u, 8.6f * u, 5.8f * u, 12f * u, 5.8f * u)
                path.cubicTo(15.4f * u, 5.8f * u, 18.6f * u, 7.4f * u, 21f * u, 12f * u)
                path.cubicTo(18.6f * u, 16.6f * u, 15.4f * u, 18.2f * u, 12f * u, 18.2f * u)
                path.cubicTo(8.6f * u, 18.2f * u, 5.5f * u, 16.6f * u, 3f * u, 12f * u)
                path.close()
                drawPath(path, color, style = Stroke(sw, join = StrokeJoin.Round))
                circ(12f, 12f, 2.6f)
                ln(4f, 4f, 20f, 20f)
            }
            GlyphKind.BAN -> {
                circ(12f, 12f, 8f)
                ln(6.4f, 6.4f, 17.6f, 17.6f)
            }
            GlyphKind.GLOBE -> {
                circ(12f, 12f, 8.6f)
                drawOval(color, topLeft = Offset(7.4f * u, 3.4f * u), size = Size(9.2f * u, 17.2f * u), style = Stroke(sw))
                ln(3.6f, 12f, 20.4f, 12f)
                ln(5.3f, 7.8f, 18.7f, 7.8f)
                ln(5.3f, 16.2f, 18.7f, 16.2f)
            }
            GlyphKind.TV -> {
                // 电视：屏幕 + 底座 + 天线
                rr(3.2f, 6.2f, 17.6f, 11.2f, 2.4f)
                ln(8.6f, 20.2f, 15.4f, 20.2f)
                ln(12f, 17.4f, 12f, 20.2f)
                ln(8.2f, 8.6f, 4.6f, 5f)
                ln(15.8f, 8.6f, 19.4f, 5f)
            }
            GlyphKind.REC -> {
                // 录制：圆环 + 实心圆点（filled 时圆点放大）
                circ(12f, 12f, 7.4f)
                circ(12f, 12f, if (filled) 4.6f else 3.8f, true)
            }
            GlyphKind.STOP -> {
                // 停止：实心圆角方块
                rr(6.4f, 6.4f, 11.2f, 11.2f, 2.4f, true)
            }
            GlyphKind.SHARE -> {
                // 分享：三个圆点 + 两条连线
                ln(8f, 11.2f, 15.6f, 6.6f)
                ln(8f, 12.8f, 15.6f, 17.4f)
                circ(6f, 12f, 2.2f, true)
                circ(17.6f, 5.4f, 2.2f, true)
                circ(17.6f, 18.6f, 2.2f, true)
            }
        }
    }
}
