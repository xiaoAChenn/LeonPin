package com.leonpin.core.render

import com.leonpin.core.model.FalseColorPreset
import kotlin.math.roundToInt

/**
 * Pure JVM algorithms shared across preview, export, and unit tests for MVP Top 5:
 * 1) 256-entry False-Color LUT (shared by background filter and cutout sticker effect)
 * 2) Live cover-frame offset addressing (still frame = cover; dynamic loop starts at cover)
 * 3) Seamless 3x3 nine-grid slicing with descending write order for social gallery ordering
 */
object FalseColorLut {

    private val tableCache: Map<FalseColorPreset, IntArray> = FalseColorPreset.entries.associateWith { preset ->
        buildLut(preset)
    }

    fun table(preset: FalseColorPreset): IntArray =
        tableCache[preset] ?: buildLut(preset)

    fun mapLuminance(luminance: Int, preset: FalseColorPreset): Int {
        val idx = luminance.coerceIn(0, 255)
        return table(preset)[idx]
    }

    /**
     * Applies false-color mapping in-place to an ARGB pixel buffer while preserving alpha.
     */
    fun applyToPixels(
        argb: IntArray,
        preset: FalseColorPreset,
        intensity: Float = 1f,
    ) {
        val amount = intensity.coerceIn(0f, 1f)
        if (amount <= 0.001f || argb.isEmpty()) return
        val lut = table(preset)
        val inv = 1f - amount
        for (i in argb.indices) {
            val px = argb[i]
            val a = (px ushr 24) and 0xFF
            if (a == 0) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            val lum = ((r * 77 + g * 150 + b * 29) ushr 8).coerceIn(0, 255)
            val mapped = lut[lum]
            if (amount >= 0.999f) {
                argb[i] = (a shl 24) or (mapped and 0x00FFFFFF)
            } else {
                val mr = (mapped ushr 16) and 0xFF
                val mg = (mapped ushr 8) and 0xFF
                val mb = mapped and 0xFF
                val nr = (r * inv + mr * amount).roundToInt().coerceIn(0, 255)
                val ng = (g * inv + mg * amount).roundToInt().coerceIn(0, 255)
                val nb = (b * inv + mb * amount).roundToInt().coerceIn(0, 255)
                argb[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
    }

    private fun buildLut(preset: FalseColorPreset): IntArray {
        val stops: Array<Pair<Float, Int>> = when (preset) {
            // Cobalt-violet aura inspired by Pinple's dreamy blue-violet cup showcase
            FalseColorPreset.COBALT_VIOLET -> arrayOf(
                0.00f to 0xFF14184E.toInt(),
                0.30f to 0xFF3A49D4.toInt(),
                0.62f to 0xFF8368F0.toInt(),
                0.86f to 0xFFC5B4FF.toInt(),
                1.00f to 0xFFF4F6FF.toInt(),
            )
            // Classic infrared thermal palette
            FalseColorPreset.THERMAL -> arrayOf(
                0.00f to 0xFF0A0836.toInt(),
                0.25f to 0xFF6B108C.toInt(),
                0.52f to 0xFFD92B3A.toInt(),
                0.78f to 0xFFFF9B1C.toInt(),
                1.00f to 0xFFFFF8B8.toInt(),
            )
            // Editorial retro blue-rose duotone
            FalseColorPreset.DUOTONE_ROSE -> arrayOf(
                0.00f to 0xFF13294B.toInt(),
                0.38f to 0xFF2F5E9A.toInt(),
                0.70f to 0xFFD85A7F.toInt(),
                1.00f to 0xFFFFDFD3.toInt(),
            )
            // High-contrast cyber cyan-magenta
            FalseColorPreset.CYBER_ACID -> arrayOf(
                0.00f to 0xFF09131F.toInt(),
                0.32f to 0xFF008B94.toInt(),
                0.66f to 0xFF4AF2C5.toInt(),
                0.88f to 0xFFFF5EBF.toInt(),
                1.00f to 0xFFFFF2FA.toInt(),
            )
        }
        val lut = IntArray(256)
        for (i in 0..255) {
            val t = i / 255f
            var seg = 0
            while (seg < stops.size - 2 && t > stops[seg + 1].first) {
                seg++
            }
            val (t0, c0) = stops[seg]
            val (t1, c1) = stops[seg + 1]
            val frac = if (t1 > t0) ((t - t0) / (t1 - t0)).coerceIn(0f, 1f) else 0f
            lut[i] = lerpRgb(c0, c1, frac)
        }
        return lut
    }

    private fun lerpRgb(c0: Int, c1: Int, t: Float): Int {
        val r0 = (c0 ushr 16) and 0xFF
        val g0 = (c0 ushr 8) and 0xFF
        val b0 = c0 and 0xFF
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF
        val r = (r0 + (r1 - r0) * t).roundToInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t).roundToInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

object LiveFrameResolver {
    /**
     * Resolves the effective asset frame index given a playback [frameIndex] and a user-picked
     * [coverFrameIndex]. When [frameIndex] == 0 (paused / still export), returns the cover frame;
     * during playback / MP4 / GIF export, loops starting from the cover frame so frame 0 thumbnail
     * matches the chosen cover.
     */
    fun resolveFrameIndex(frameIndex: Int, coverFrameIndex: Int, frameCount: Int): Int {
        if (frameCount <= 1) return 0
        val safeCover = ((coverFrameIndex % frameCount) + frameCount) % frameCount
        val sum = safeCover + frameIndex
        return ((sum % frameCount) + frameCount) % frameCount
    }
}

object NineGridSlicer {
    data class SliceRect(
        val index: Int,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    ) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height
    }

    /**
     * Partitions [totalWidth] x [totalHeight] into [gridSize] x [gridSize] seamless slices
     * in row-major order (index 0..8) with zero 1px gaps or overlaps.
     */
    fun computeSlices(totalWidth: Int, totalHeight: Int, gridSize: Int = 3): List<SliceRect> {
        require(totalWidth >= gridSize && totalHeight >= gridSize && gridSize >= 1) {
            "Invalid dimensions ${totalWidth}x$totalHeight for gridSize=$gridSize"
        }
        val out = ArrayList<SliceRect>(gridSize * gridSize)
        var idx = 0
        for (row in 0 until gridSize) {
            val top = (row * totalHeight) / gridSize
            val bottom = ((row + 1) * totalHeight) / gridSize
            for (col in 0 until gridSize) {
                val left = (col * totalWidth) / gridSize
                val right = ((col + 1) * totalWidth) / gridSize
                out.add(
                    SliceRect(
                        index = idx++,
                        left = left,
                        top = top,
                        width = (right - left).coerceAtLeast(1),
                        height = (bottom - top).coerceAtLeast(1),
                    ),
                )
            }
        }
        return out
    }

    /**
     * Descending order (8 down to 0) so writing slices with incrementing timestamps puts
     * tile #1 newest in MediaStore (newest-first galleries select 1..9 naturally).
     */
    fun writeOrderDescending(count: Int = 9): List<Int> =
        if (count <= 0) emptyList() else ((count - 1) downTo 0).toList()
}
