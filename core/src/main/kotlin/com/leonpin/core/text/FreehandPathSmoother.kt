package com.leonpin.core.text

import com.leonpin.core.model.NormalizedPoint
import kotlin.math.hypot

object FreehandPathSmoother {

    /**
     * Decimates dense touch samples and applies 2 passes of Chaikin corner-cutting
     * so Canvas.drawTextOnPath flows smoothly without jitter or flipped glyphs.
     */
    fun smooth(
        rawPoints: List<NormalizedPoint>,
        minStep: Float = 0.018f,
        chaikinPasses: Int = 2,
    ): List<NormalizedPoint> {
        if (rawPoints.size < 2) return rawPoints

        // 1. Distance decimation
        val decimated = ArrayList<NormalizedPoint>(rawPoints.size)
        decimated.add(clamp(rawPoints.first()))
        for (i in 1 until rawPoints.size) {
            val pt = clamp(rawPoints[i])
            val prev = decimated.last()
            if (hypot(pt.x - prev.x, pt.y - prev.y) >= minStep) {
                decimated.add(pt)
            }
        }
        val lastClamped = clamp(rawPoints.last())
        if (decimated.size == 1 || hypot(lastClamped.x - decimated.last().x, lastClamped.y - decimated.last().y) > 0.003f) {
            decimated.add(lastClamped)
        }
        if (decimated.size < 3) return decimated

        // 2. Chaikin smoothing passes (preserving start & end anchors)
        var current: List<NormalizedPoint> = decimated
        repeat(chaikinPasses.coerceIn(0, 3)) {
            if (current.size < 3) return@repeat
            val next = ArrayList<NormalizedPoint>(current.size * 2)
            next.add(current.first())
            for (i in 0 until current.lastIndex) {
                val p0 = current[i]
                val p1 = current[i + 1]
                next.add(NormalizedPoint(0.75f * p0.x + 0.25f * p1.x, 0.75f * p0.y + 0.25f * p1.y))
                next.add(NormalizedPoint(0.25f * p0.x + 0.75f * p1.x, 0.25f * p0.y + 0.75f * p1.y))
            }
            next.add(current.last())
            current = next
        }
        return current
    }

    private fun clamp(p: NormalizedPoint): NormalizedPoint =
        NormalizedPoint(p.x.coerceIn(0.02f, 0.98f), p.y.coerceIn(0.02f, 0.98f))
}
