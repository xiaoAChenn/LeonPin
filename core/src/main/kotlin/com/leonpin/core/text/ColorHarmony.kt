package com.leonpin.core.text

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class HarmonyPalette(
    val exactArgb: Long,
    val lighterTintArgb: Long,
    val deeperShadeArgb: Long,
    val harmoniousAccentArgb: Long,
) {
    fun allColors(): List<Long> = listOf(exactArgb, lighterTintArgb, deeperShadeArgb, harmoniousAccentArgb)
}

object ColorHarmony {

    fun rgbToHsv(argb: Long): FloatArray {
        val r = ((argb ushr 16) and 0xFFL).toFloat() / 255f
        val g = ((argb ushr 8) and 0xFFL).toFloat() / 255f
        val b = (argb and 0xFFL).toFloat() / 255f

        val maxC = max(r, max(g, b))
        val minC = min(r, min(g, b))
        val delta = maxC - minC

        val h = when {
            delta < 1e-5f -> 0f
            maxC == r -> 60f * (((g - b) / delta) % 6f)
            maxC == g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }.let { if (it < 0f) it + 360f else it }

        val s = if (maxC < 1e-5f) 0f else delta / maxC
        return floatArrayOf(h, s, maxC)
    }

    fun hsvToArgb(h: Float, s: Float, v: Float, alpha: Int = 255): Long {
        val hue = ((h % 360f) + 360f) % 360f
        val sat = s.coerceIn(0f, 1f)
        val valC = v.coerceIn(0f, 1f)
        val c = valC * sat
        val x = c * (1f - abs(((hue / 60f) % 2f) - 1f))
        val m = valC - c

        val (rf, gf, bf) = when {
            hue < 60f -> Triple(c, x, 0f)
            hue < 120f -> Triple(x, c, 0f)
            hue < 180f -> Triple(0f, c, x)
            hue < 240f -> Triple(0f, x, c)
            hue < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val r = ((rf + m) * 255f).roundToInt().coerceIn(0, 255).toLong()
        val g = ((gf + m) * 255f).roundToInt().coerceIn(0, 255).toLong()
        val b = ((bf + m) * 255f).roundToInt().coerceIn(0, 255).toLong()
        val a = alpha.coerceIn(0, 255).toLong()
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun buildHarmonyPalette(sampledArgb: Long): HarmonyPalette {
        val opaque = sampledArgb or 0xFF000000L
        val hsv = rgbToHsv(opaque)
        val h = hsv[0]
        val s = hsv[1]
        val v = hsv[2]

        val lighter = hsvToArgb(h, (s * 0.72f).coerceIn(0.05f, 1f), (v + 0.24f).coerceIn(0.25f, 0.98f))
        val deeper = hsvToArgb(h, (s * 1.15f).coerceIn(0f, 1f), (v * 0.62f).coerceIn(0.12f, 0.85f))
        val accentHue = if (s < 0.12f) 210f else (h + 180f) % 360f
        val accentSat = if (s < 0.12f) 0.45f else s.coerceIn(0.35f, 0.88f)
        val accentVal = if (v > 0.5f) (v * 0.78f).coerceIn(0.28f, 0.90f) else (v + 0.30f).coerceIn(0.35f, 0.95f)
        val accent = hsvToArgb(accentHue, accentSat, accentVal)

        return HarmonyPalette(
            exactArgb = opaque,
            lighterTintArgb = lighter,
            deeperShadeArgb = deeper,
            harmoniousAccentArgb = accent,
        )
    }

    fun formatHex(argb: Long): String {
        val rgb = (argb and 0xFFFFFFL).toInt()
        return String.format("#%06X", rgb)
    }
}
