package com.leonlee.velaai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = Color(0xFFBD3E19),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE5D9),
    onPrimaryContainer = Color(0xFF492111),
    secondary = Color(0xFF765649),
    secondaryContainer = Color(0xFFF8E9E0),
    onSecondaryContainer = Color(0xFF352720),
    background = Color(0xFFF7F5F2),
    onBackground = Color(0xFF24201E),
    surface = Color(0xFFFFFEFC),
    onSurface = Color(0xFF24201E),
    surfaceVariant = Color(0xFFF1EBE6),
    onSurfaceVariant = Color(0xFF625650),
    outline = Color(0xFF83736B),
    outlineVariant = Color(0xFFE5DCD5),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFF9A76),
    onPrimary = Color(0xFF521A07),
    primaryContainer = Color(0xFF46251B),
    onPrimaryContainer = Color(0xFFFFDFD3),
    secondary = Color(0xFFDFC0B1),
    secondaryContainer = Color(0xFF442F26),
    onSecondaryContainer = Color(0xFFF4DCD1),
    background = Color(0xFF181513),
    onBackground = Color(0xFFF0E9E4),
    surface = Color(0xFF24201D),
    onSurface = Color(0xFFF0E9E4),
    surfaceVariant = Color(0xFF352D28),
    onSurfaceVariant = Color(0xFFD3C4BB),
    outline = Color(0xFFA89A90),
    outlineVariant = Color(0xFF4F453D),
)

@Composable
internal fun VelaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

@Composable
internal fun PageTitle(title: String, subtitle: String, action: @Composable (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
            Caption(subtitle)
        }
        action?.invoke()
    }
}

@Composable
internal fun DetailTitle(title: String, back: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        Text(title, Modifier.padding(start = 4.dp), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(25.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Caption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun GlyphBox(glyph: Glyph, modifier: Modifier = Modifier) {
    Box(
        modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        VelaGlyph(glyph, color = MaterialTheme.colorScheme.primary)
    }
}

internal enum class Glyph { WATCH, SLIDERS, HISTORY, CHEVRON, LOCK, CHECK, PLUS, LINK }

@Composable
internal fun VelaGlyph(glyph: Glyph, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) {
    Canvas(modifier.size(24.dp)) {
        val unit = size.minDimension / 24f
        val stroke = 1.8f * unit
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, point(x1, y1), point(x2, y2), stroke, StrokeCap.Round)
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float) =
            drawRoundRect(color, point(x, y), Size(w * unit, h * unit), CornerRadius(r * unit), style = Stroke(stroke))
        fun dot(x: Float, y: Float, radius: Float) = drawCircle(color, radius * unit, point(x, y))
        when (glyph) {
            Glyph.WATCH -> {
                box(6.5f, 6f, 11f, 12f, 3.2f)
                line(9f, 3f, 9f, 5f); line(15f, 3f, 15f, 5f)
                line(9f, 19f, 9f, 21f); line(15f, 19f, 15f, 21f)
                line(12f, 10f, 12f, 12f); line(12f, 12f, 14f, 12f)
            }
            Glyph.SLIDERS -> {
                line(4f, 7f, 9f, 7f); line(13f, 7f, 20f, 7f); dot(11f, 7f, 2.1f)
                line(4f, 12f, 14f, 12f); line(18f, 12f, 20f, 12f); dot(16f, 12f, 2.1f)
                line(4f, 17f, 7f, 17f); line(11f, 17f, 20f, 17f); dot(9f, 17f, 2.1f)
            }
            Glyph.HISTORY -> {
                drawCircle(color, 8.3f * unit, point(12f, 12f), style = Stroke(stroke))
                line(12f, 7f, 12f, 12f); line(12f, 12f, 15f, 14f)
            }
            Glyph.CHEVRON -> { line(9f, 6f, 15f, 12f); line(15f, 12f, 9f, 18f) }
            Glyph.LOCK -> {
                box(5f, 10f, 14f, 11f, 2.6f)
                drawArc(color, 180f, 180f, false, point(8f, 3f), Size(8f * unit, 10f * unit), style = Stroke(stroke))
                line(8f, 8f, 8f, 10f); line(16f, 8f, 16f, 10f)
                dot(12f, 15.5f, 1.35f)
            }
            Glyph.CHECK -> { line(5f, 12f, 10f, 17f); line(10f, 17f, 19f, 7f) }
            Glyph.PLUS -> { line(5f, 12f, 19f, 12f); line(12f, 5f, 12f, 19f) }
            Glyph.LINK -> {
                box(3f, 9f, 9f, 6f, 3f)
                box(12f, 9f, 9f, 6f, 3f)
                line(9f, 12f, 15f, 12f)
            }
        }
    }
}

