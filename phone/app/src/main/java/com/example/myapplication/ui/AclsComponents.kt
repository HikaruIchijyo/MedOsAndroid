package com.example.myapplication.ui

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.myapplication.data.Rich

/* Shared small composables for the ACLS module. */

@Composable
fun RichLine(parts: List<Rich>, baseColor: Color, boldColor: Color = baseColor) {
    val annotated = buildAnnotatedString {
        parts.forEach { p ->
            when (p) {
                is Rich.Plain -> append(p.text)
                is Rich.Bold -> withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)) { append(p.text) }
            }
        }
    }
    Text(annotated, color = baseColor, fontSize = 13.5.sp, lineHeight = 19.sp)
}

@Composable
fun MonoLabel(text: String, color: Color, fontSize: androidx.compose.ui.unit.TextUnit = 9.5.sp) {
    Text(
        text = text.uppercase(),
        color = color,
        fontSize = fontSize,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 1.5.sp,
    )
}

@Composable
fun NumBadge(n: Int?, tone: Color) {
    if (n == null) return
    Box(
        modifier = Modifier.size(22.dp).background(tone, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = n.toString(), color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}
