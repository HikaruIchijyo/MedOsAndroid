package com.medos.mobile.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.medos.mobile.data.AppIcon

/**
 * The icon the user picked in Settings. Every [MedLogo] in the app follows it, so the mark
 * in the Home header, the desktop sidebar and the launcher all show the same design.
 */
val LocalAppIcon = staticCompositionLocalOf { AppIcon.Shield }

/**
 * The MedOS mark, same geometry as the launcher icon (cross on a 108 grid).
 *  - [variant] picks a specific launcher design; null (the default) follows [LocalAppIcon]
 *  - default: gradient mark on the dark rounded tile (what the launcher shows)
 *  - framed = false: just the mark, scaled up (headers, sidebar)
 *  - mono = true: one colour ([tint]) with a real cut-out in [hole] colour (like the themed launcher icon)
 */
@Composable
fun MedLogo(
    logoSize: Dp = 44.dp, modifier: Modifier = Modifier, framed: Boolean = true, mono: Boolean = false,
    variant: AppIcon? = null,
    tint: Color = MaterialTheme.colorScheme.primary, hole: Color = MaterialTheme.colorScheme.surface,
) {
    val icon = variant ?: LocalAppIcon.current
    Canvas(modifier.size(logoSize)) {
        val s = this.size.minDimension
        val grid = if (framed) 108f else 64f
        val shift = if (framed) 0f else -22f
        val u = s / grid
        fun p(v: Float) = (v + shift) * u
        when (icon) {
            AppIcon.Cross -> drawCross(s, u, framed, mono, tint, hole, ::p)
            AppIcon.Shield -> drawShield(s, u, framed, mono, tint, ::p)
            AppIcon.Monogram -> drawMonogram(s, u, framed, mono, tint, ::p)
        }
    }
}

private fun DrawScope.drawCross(
    s: Float, u: Float, framed: Boolean, mono: Boolean, tint: Color, hole: Color, p: (Float) -> Float,
) {
    if (framed && !mono) drawRoundRect(
        Brush.linearGradient(listOf(Color(0xFF1A1440), Color(0xFF06222A)), Offset.Zero, Offset(s, s)),
        cornerRadius = CornerRadius(s * 0.28f),
    )
    val cross = if (mono) SolidColor(tint) else Brush.linearGradient(
        listOf(Color(0xFFA78BFA), Color(0xFF60A5FA), Color(0xFF2DD4BF)), Offset(p(24f), p(24f)), Offset(p(84f), p(84f)),
    )
    drawRoundRect(cross, Offset(p(46f), p(24f)), Size(16 * u, 60 * u), CornerRadius(8 * u))
    drawRoundRect(cross, Offset(p(24f), p(46f)), Size(60 * u, 16 * u), CornerRadius(8 * u))
    val c = Offset(p(54f), p(54f))
    drawCircle(if (mono) hole else Color(0xFF06141A), 7.5f * u, c)
    drawCircle(if (mono) tint else Color(0xFF7CF0DF), 3f * u, c)
}

private fun shieldPath(p: (Float) -> Float, inset: Float): Path = Path().apply {
    val a = inset
    moveTo(p(54f), p(24f + a * 1.2f)); lineTo(p(74f - a), p(31.5f + a * 0.6f)); lineTo(p(74f - a), p(53f))
    cubicTo(p(74f - a), p(66.5f - a * 0.6f), p(65.5f - a * 0.6f), p(76f - a * 0.6f), p(54f), p(82f - a * 0.7f))
    cubicTo(p(42.5f + a * 0.6f), p(76f - a * 0.6f), p(34f + a), p(66.5f - a * 0.6f), p(34f + a), p(53f))
    lineTo(p(34f + a), p(31.5f + a * 0.6f)); close()
}

private fun DrawScope.drawShield(s: Float, u: Float, framed: Boolean, mono: Boolean, tint: Color, p: (Float) -> Float) {
    if (framed && !mono) drawRoundRect(
        Brush.radialGradient(listOf(Color(0xFF16524B), Color(0xFF0B2427), Color(0xFF050B0D)), Offset(s * 0.5f, s * 0.28f), s * 0.85f),
        cornerRadius = CornerRadius(s * 0.28f),
    )
    val pulse = Path().apply {
        moveTo(p(41.5f), p(54f)); lineTo(p(48f), p(54f)); lineTo(p(51.5f), p(45f)); lineTo(p(56.5f), p(63.5f)); lineTo(p(60f), p(54f)); lineTo(p(66.5f), p(54f))
    }
    val cap = Stroke(width = 3.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (mono) {
        val ring = shieldPath(p, 0f).also { it.addPath(shieldPath(p, 4f)); it.fillType = PathFillType.EvenOdd }
        drawPath(ring, tint); drawPath(pulse, tint, style = cap)
    } else {
        drawPath(shieldPath(p, 0f), Brush.linearGradient(listOf(Color(0xFF7CF0DF), Color(0xFF2DD4BF), Color(0xFF0F9A8C)), Offset(p(34f), p(24f)), Offset(p(74f), p(82f))))
        drawPath(shieldPath(p, 4f), Brush.verticalGradient(listOf(Color(0xFF0A2E2B), Color(0xFF06181A)), p(28f), p(78f)))
        drawPath(pulse, Color(0xFF7CF0DF), style = cap)
        drawCircle(Color.White, 1.9f * u, Offset(p(66.5f), p(54f)))
    }
}

private fun DrawScope.drawMonogram(s: Float, u: Float, framed: Boolean, mono: Boolean, tint: Color, p: (Float) -> Float) {
    if (framed && !mono) drawRoundRect(
        Brush.verticalGradient(listOf(Color(0xFFF6FBFA), Color(0xFFCDEAE6))), cornerRadius = CornerRadius(s * 0.28f),
    )
    val pulse = Path().apply {
        moveTo(p(22f), p(60f)); lineTo(p(36f), p(60f)); lineTo(p(40f), p(50f)); lineTo(p(45f), p(70f)); lineTo(p(49f), p(60f)); lineTo(p(86f), p(60f))
    }
    val m = Path().apply { moveTo(p(34f), p(74f)); lineTo(p(34f), p(38f)); lineTo(p(54f), p(62f)); lineTo(p(74f), p(38f)); lineTo(p(74f), p(74f)) }
    val faint = if (mono) tint.copy(alpha = 0.4f) else Color(0xFF0F766E).copy(alpha = 0.28f)
    drawPath(pulse, faint, style = Stroke(2.4f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
    val stroke = Stroke(8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    if (mono) drawPath(m, tint, style = stroke)
    else drawPath(m, Brush.linearGradient(listOf(Color(0xFF0F766E), Color(0xFF12403B)), Offset(p(34f), p(38f)), Offset(p(74f), p(74f))), style = stroke)
}
