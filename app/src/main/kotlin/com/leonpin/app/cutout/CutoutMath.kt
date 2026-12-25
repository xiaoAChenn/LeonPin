package com.leonpin.app.cutout

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class CropBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
}

internal object CutoutMath {
    private val IMAGENET_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val IMAGENET_STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    fun preprocessRgbToNchw(argbPixels: IntArray, width: Int, height: Int): FloatArray {
        val planeSize = width * height
        require(argbPixels.size >= planeSize) {
            "Expected at least $planeSize pixels, got ${argbPixels.size}"
        }
        val nchw = FloatArray(3 * planeSize)
        val rOffset = 0
        val gOffset = planeSize
        val bOffset = 2 * planeSize

        val meanR = IMAGENET_MEAN[0]
        val meanG = IMAGENET_MEAN[1]
        val meanB = IMAGENET_MEAN[2]
        val invStdR = 1f / IMAGENET_STD[0]
        val invStdG = 1f / IMAGENET_STD[1]
        val invStdB = 1f / IMAGENET_STD[2]
        val inv255 = 1f / 255f

        for (i in 0 until planeSize) {
            val pixel = argbPixels[i]
            val r = ((pixel ushr 16) and 0xFF) * inv255
            val g = ((pixel ushr 8) and 0xFF) * inv255
            val b = (pixel and 0xFF) * inv255
            nchw[rOffset + i] = (r - meanR) * invStdR
            nchw[gOffset + i] = (g - meanG) * invStdG
            nchw[bOffset + i] = (b - meanB) * invStdB
        }
        return nchw
    }

    fun normalizeMask(raw: FloatArray): FloatArray {
        if (raw.isEmpty()) return FloatArray(0)
        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (v in raw) {
            if (v.isNaN() || v.isInfinite()) continue
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        val out = FloatArray(raw.size)
        val range = maxVal - minVal
        if (!minVal.isFinite() || !maxVal.isFinite() || range < 1e-6f) {
            return out
        }
        val invRange = 1f / range
        for (i in raw.indices) {
            val v = raw[i]
            out[i] = if (v.isFinite()) ((v - minVal) * invRange).coerceIn(0f, 1f) else 0f
        }
        return out
    }

    /**
     * Smoothstep feathering to suppress low-alpha halo noise while keeping sticker edges crisp.
     */
    fun featherAlpha(value: Float, low: Float = 0.22f, high: Float = 0.62f): Int {
        if (value <= low) return 0
        if (value >= high) return 255
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return (smooth * 255f).roundToInt().coerceIn(0, 255)
    }

    fun computeForegroundBounds(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        alphaThreshold: Int = 16,
        padRatio: Float = 0.03f,
        minPadPx: Int = 6,
    ): CropBounds? {
        if (width <= 0 || height <= 0 || argbPixels.size < width * height) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var visibleCount = 0

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val a = (argbPixels[rowOffset + x] ushr 24) and 0xFF
                if (a >= alphaThreshold) {
                    visibleCount++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        val minVisiblePixels = (width * height * 0.004f).roundToInt().coerceAtLeast(16)
        if (maxX < minX || maxY < minY || visibleCount < minVisiblePixels) {
            return null
        }

        val padX = max(minPadPx, ((maxX - minX + 1) * padRatio).roundToInt())
        val padY = max(minPadPx, ((maxY - minY + 1) * padRatio).roundToInt())

        val left = (minX - padX).coerceAtLeast(0)
        val top = (minY - padY).coerceAtLeast(0)
        val right = (maxX + 1 + padX).coerceAtMost(width)
        val bottom = (maxY + 1 + padY).coerceAtMost(height)
        return CropBounds(left, top, right, bottom)
    }

    fun unionBounds(boxes: List<CropBounds>, maxWidth: Int, maxHeight: Int): CropBounds? {
        if (boxes.isEmpty() || maxWidth <= 0 || maxHeight <= 0) return null
        var left = maxWidth
        var top = maxHeight
        var right = 0
        var bottom = 0
        for (box in boxes) {
            left = min(left, box.left)
            top = min(top, box.top)
            right = max(right, box.right)
            bottom = max(bottom, box.bottom)
        }
        left = left.coerceIn(0, maxWidth - 1)
        top = top.coerceIn(0, maxHeight - 1)
        right = right.coerceIn(left + 1, maxWidth)
        bottom = bottom.coerceIn(top + 1, maxHeight)
        return CropBounds(left, top, right, bottom)
    }
}
