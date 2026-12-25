package com.leonpin.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object LeonPinColors {
    val Backdrop = Color(0xFFEEF0EA)
    val Surface = Color(0xFFF8F9F5)
    val SurfacePure = Color(0xFFFFFFFF)
    val Border = Color(0xFFDDE1D8)
    val Primary = Color(0xFF2E523D)
    val PrimarySoft = Color(0xFFDCE5DA)
    val PrimaryMuted = Color(0xFF476F57)
    val Ink = Color(0xFF1E2621)
    val InkSecondary = Color(0xFF626E66)
    val Danger = Color(0xFFB5483A)
    val DangerSoft = Color(0xFFF6E4E1)
}

private val LeonPinLightColorScheme = lightColorScheme(
    primary = LeonPinColors.Primary,
    onPrimary = Color.White,
    primaryContainer = LeonPinColors.PrimarySoft,
    onPrimaryContainer = LeonPinColors.Primary,
    secondary = LeonPinColors.PrimaryMuted,
    onSecondary = Color.White,
    secondaryContainer = LeonPinColors.PrimarySoft,
    onSecondaryContainer = LeonPinColors.Ink,
    background = LeonPinColors.Backdrop,
    onBackground = LeonPinColors.Ink,
    surface = LeonPinColors.Surface,
    onSurface = LeonPinColors.Ink,
    surfaceVariant = Color(0xFFE6EAE1),
    onSurfaceVariant = LeonPinColors.InkSecondary,
    outline = LeonPinColors.Border,
    outlineVariant = Color(0xFFE4E8DF),
    error = LeonPinColors.Danger,
    onError = Color.White,
)

private val LeonPinTypography = Typography(
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
        color = LeonPinColors.Ink,
    ),
    titleSmall = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.sp,
        color = LeonPinColors.Ink,
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        fontWeight = FontWeight.Normal,
        color = LeonPinColors.Ink,
    ),
    bodySmall = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Normal,
        color = LeonPinColors.InkSecondary,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = LeonPinColors.Ink,
    ),
    labelSmall = TextStyle(
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = LeonPinColors.InkSecondary,
    ),
)

@Composable
fun LeonPinTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LeonPinLightColorScheme,
        typography = LeonPinTypography,
        content = content,
    )
}

// 7-row pixel-block glyph definitions for "LeonPin"
private val PIXEL_GLYPHS: List<Array<String>> = listOf(
    // L (4 cols)
    arrayOf(
        "1000",
        "1000",
        "1000",
        "1000",
        "1000",
        "1000",
        "1111",
    ),
    // e (4 cols)
    arrayOf(
        "0000",
        "0000",
        "0110",
        "1001",
        "1111",
        "1000",
        "0111",
    ),
    // o (4 cols)
    arrayOf(
        "0000",
        "0000",
        "0110",
        "1001",
        "1001",
        "1001",
        "0110",
    ),
    // n (4 cols)
    arrayOf(
        "0000",
        "0000",
        "1010",
        "1101",
        "1001",
        "1001",
        "1001",
    ),
    // P (4 cols)
    arrayOf(
        "1110",
        "1001",
        "1001",
        "1110",
        "1000",
        "1000",
        "1000",
    ),
    // i (2 cols)
    arrayOf(
        "10",
        "00",
        "10",
        "10",
        "10",
        "10",
        "11",
    ),
    // n (4 cols)
    arrayOf(
        "0000",
        "0000",
        "1010",
        "1101",
        "1001",
        "1001",
        "1001",
    ),
)

/**
 * Crisp pixel-block wordmark rendering "LeonPin" in sage forest green.
 */
@Composable
fun LeonPinLogo(
    modifier: Modifier = Modifier,
    height: Dp = 20.dp,
    color: Color = LeonPinColors.Primary,
) {
    val totalCols = PIXEL_GLYPHS.sumOf { it[0].length } + (PIXEL_GLYPHS.size - 1)
    val rows = 7
    val aspect = totalCols.toFloat() / rows.toFloat()
    Canvas(
        modifier = modifier
            .height(height)
            .width(height * aspect)
    ) {
        val cell = size.height / rows
        val gap = cell * 0.12f
        val blockSize = cell - gap
        val corner = CornerRadius(cell * 0.18f, cell * 0.18f)

        var colOffset = 0
        for (glyph in PIXEL_GLYPHS) {
            val cols = glyph[0].length
            for (r in 0 until rows) {
                val line = glyph[r]
                for (c in 0 until cols) {
                    if (line[c] == '1') {
                        drawRoundRect(
                            color = color,
                            topLeft = Offset((colOffset + c) * cell + gap * 0.5f, r * cell + gap * 0.5f),
                            size = Size(blockSize, blockSize),
                            cornerRadius = corner,
                        )
                    }
                }
            }
            colOffset += cols + 1
        }
    }
}
