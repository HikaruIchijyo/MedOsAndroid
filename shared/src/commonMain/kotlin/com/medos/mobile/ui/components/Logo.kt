package com.medos.mobile.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The MedOS mark, same geometry as the launcher icon (cross on a 108 grid).
 *  - default: gradient cross on the dark rounded tile (what the launcher shows)
 *  - framed = false: just the cross, scaled up (headers, sidebar)
 *  - mono = true: one colour ([tint]) with a real ring cut-out in [hole] colour (use on a surface, like the themed launcher icon)
 */
@Composable
fun MedLogo(
    logoSize: Dp = 44.dp, modifier: Modifier = Modifier, framed: Boolean = true, mono: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.primary, hole: Color = MaterialTheme.colorScheme.surface,
) {
    Canvas(modifier.size(logoSize)) {
        val s = this.size.minDimension
        val grid = if (framed) 108f else 64f
        val shift = if (framed) 0f else -22f
        val u = s / grid
        fun p(v: Float) = (v + shift) * u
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
}
