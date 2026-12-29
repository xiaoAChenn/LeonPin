package com.leonpin.app.export

import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.TARGET_DYNAMIC_FPS
import kotlin.math.roundToInt

internal object ExportDimensions {
    fun stillDimensions(aspect: CanvasAspect, longEdge: Int = 2160): Pair<Int, Int> {
        val rw = aspect.ratioWidth
        val rh = aspect.ratioHeight
        return if (rw >= rh) {
            val w = longEdge
            val h = ((longEdge * (rh / rw)).roundToInt() / 2 * 2).coerceAtLeast(2)
            w to h
        } else {
            val h = longEdge
            val w = ((longEdge * (rw / rh)).roundToInt() / 2 * 2).coerceAtLeast(2)
            w to h
        }
    }

    fun videoDimensions(aspect: CanvasAspect, targetWidth: Int = 720): Pair<Int, Int> {
        val rw = aspect.ratioWidth
        val rh = aspect.ratioHeight
        return if (rw > rh) {
            // Landscape video (e.g. 16:9 -> 1280x720, 3:2 -> 1088x720)
            val h = alignToMultiple(targetWidth, 16)
            val rawW = (h * (rw / rh)).roundToInt()
            val w = alignToMultiple(rawW, 16)
            w to h
        } else {
            val w = alignToMultiple(targetWidth, 16)
            val rawH = (w * (rh / rw)).roundToInt()
            val h = alignToMultiple(rawH, 16)
            w to h
        }
    }

    fun gifDimensions(aspect: CanvasAspect, targetWidth: Int = 480): Pair<Int, Int> {
        val rw = aspect.ratioWidth
        val rh = aspect.ratioHeight
        return if (rw > rh) {
            val w = alignToMultiple(maxOf(targetWidth, 640), 2)
            val rawH = (w * (rh / rw)).roundToInt()
            val h = alignToMultiple(rawH, 2)
            w to h
        } else {
            val w = alignToMultiple(targetWidth, 2)
            val rawH = (w * (rh / rw)).roundToInt()
            val h = alignToMultiple(rawH, 2)
            w to h
        }
    }

    fun animationFrameCount(doc: CanvasDocument): Int {
        val fromDuration = ((doc.dynamicDurationMs * TARGET_DYNAMIC_FPS) / 1000L).toInt()
        val fromAssets = doc.maxDynamicFrameCount()
        return maxOf(fromDuration, fromAssets).coerceIn(12, 36)
    }

    private fun alignToMultiple(value: Int, multiple: Int): Int {
        if (multiple <= 1) return value.coerceAtLeast(2)
        val rounded = ((value + multiple / 2) / multiple) * multiple
        return rounded.coerceAtLeast(multiple)
    }
}
