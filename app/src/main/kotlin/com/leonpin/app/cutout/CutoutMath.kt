package com.leonpin.app.cutout

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class CropBounds(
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
    private const val SECONDARY_COMPONENT_MIN_PEAK = 0.70f
    private const val DECONTAM_MAX_ALPHA = 235
    private const val DECONTAM_FG_MIN_ALPHA = 220
    private const val DECONTAM_PASSES = 3
    private const val BOTTOM_FADE_MIN_OCCUPANCY = 0.12f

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
            if (!v.isFinite()) continue
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        val out = FloatArray(raw.size)
        val range = maxVal - minVal
        if (!minVal.isFinite() || !maxVal.isFinite() || range < 1e-6f) {
            return out
        }
        // Preserve calibrated model probabilities instead of blindly min-max stretching noise or
        // inducing frame-to-frame drift on dynamic cutouts.
        if (minVal >= -0.05f && maxVal <= 1.05f && maxVal >= 0.15f) {
            for (i in raw.indices) {
                val v = raw[i]
                out[i] = if (v.isFinite()) v.coerceIn(0f, 1f) else 0f
            }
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
    fun featherAlpha(value: Float, low: Float = 0.34f, high: Float = 0.70f): Int {
        if (value <= low) return 0
        if (value >= high) return 255
        val t = ((value - low) / (high - low)).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return (smooth * 255f).roundToInt().coerceIn(0, 255)
    }

    /**
     * Keeps the largest foreground connected component and any confident secondary components
     * (area >= minRelativeArea * largestArea and peak confidence >= 0.70f), zeroing small/weak
     * isolated ghost artifacts while preserving a 1px soft transition around retained subjects.
     */
    fun filterDominantComponents(
        mask: FloatArray,
        width: Int,
        height: Int,
        fgThreshold: Float = 0.42f,
        minRelativeArea: Float = 0.22f,
    ): FloatArray {
        val size = width * height
        if (width <= 0 || height <= 0 || mask.size < size) return mask.copyOf()

        val labels = IntArray(size)
        val queue = IntArray(size)
        var capacity = 64
        var areas = IntArray(capacity)
        var peaks = FloatArray(capacity)
        var compCount = 0

        for (start in 0 until size) {
            if (labels[start] != 0 || mask[start] < fgThreshold) continue
            compCount++
            if (compCount >= capacity) {
                capacity *= 2
                areas = areas.copyOf(capacity)
                peaks = peaks.copyOf(capacity)
            }

            var head = 0
            var tail = 0
            queue[tail++] = start
            labels[start] = compCount
            var area = 0
            var peak = 0f

            while (head < tail) {
                val idx = queue[head++]
                area++
                val v = mask[idx]
                if (v > peak) peak = v

                val x = idx % width
                val y = idx / width
                if (x > 0) {
                    val n = idx - 1
                    if (labels[n] == 0 && mask[n] >= fgThreshold) {
                        labels[n] = compCount
                        queue[tail++] = n
                    }
                }
                if (x + 1 < width) {
                    val n = idx + 1
                    if (labels[n] == 0 && mask[n] >= fgThreshold) {
                        labels[n] = compCount
                        queue[tail++] = n
                    }
                }
                if (y > 0) {
                    val n = idx - width
                    if (labels[n] == 0 && mask[n] >= fgThreshold) {
                        labels[n] = compCount
                        queue[tail++] = n
                    }
                }
                if (y + 1 < height) {
                    val n = idx + width
                    if (labels[n] == 0 && mask[n] >= fgThreshold) {
                        labels[n] = compCount
                        queue[tail++] = n
                    }
                }
            }

            areas[compCount] = area
            peaks[compCount] = peak
        }

        if (compCount == 0) {
            return FloatArray(size) { mask[it].coerceIn(0f, 1f) }
        }

        var largestId = 1
        var maxArea = areas[1]
        var largestPeak = peaks[1]
        for (id in 2..compCount) {
            val area = areas[id]
            val peak = peaks[id]
            if (area > maxArea || (area == maxArea && peak > largestPeak)) {
                maxArea = area
                largestPeak = peak
                largestId = id
            }
        }

        val minKeepArea = (maxArea * minRelativeArea).roundToInt().coerceAtLeast(1)
        val keepComp = BooleanArray(compCount + 1)
        keepComp[largestId] = true
        for (id in 1..compCount) {
            if (id != largestId && areas[id] >= minKeepArea && peaks[id] >= SECONDARY_COMPONENT_MIN_PEAK) {
                keepComp[id] = true
            }
        }

        val keepMask = BooleanArray(size)
        for (i in 0 until size) {
            val label = labels[i]
            if (label > 0 && keepComp[label]) {
                keepMask[i] = true
            }
        }

        val out = FloatArray(size)
        for (y in 0 until height) {
            val row = y * width
            val hasUp = y > 0
            val hasDown = y + 1 < height
            for (x in 0 until width) {
                val idx = row + x
                if (keepMask[idx]) {
                    out[idx] = mask[idx].coerceIn(0f, 1f)
                } else if (labels[idx] == 0) {
                    val v = mask[idx]
                    if (v > 0f) {
                        var kept4 = 0
                        var keptDiag = 0
                        if (x > 0 && keepMask[idx - 1]) kept4++
                        if (x + 1 < width && keepMask[idx + 1]) kept4++
                        if (hasUp) {
                            val up = idx - width
                            if (keepMask[up]) kept4++
                            if (x > 0 && keepMask[up - 1]) keptDiag++
                            if (x + 1 < width && keepMask[up + 1]) keptDiag++
                        }
                        if (hasDown) {
                            val down = idx + width
                            if (keepMask[down]) kept4++
                            if (x > 0 && keepMask[down - 1]) keptDiag++
                            if (x + 1 < width && keepMask[down + 1]) keptDiag++
                        }
                        if (kept4 > 0) {
                            val weight = (0.72f + 0.04f * (kept4 * 2 + keptDiag)).coerceAtMost(1f)
                            out[idx] = (v * weight).coerceIn(0f, 1f)
                        } else if (keptDiag > 0) {
                            val weight = (0.35f + 0.15f * keptDiag).coerceAtMost(0.80f)
                            out[idx] = (v * weight).coerceIn(0f, 1f)
                        }
                    }
                }
            }
        }
        return out
    }

    /**
     * Fast O(W*H) grayscale guided filter using separable sliding box filters to snap blurry
     * segmentation boundaries to crisp edges of the RGB guide image.
     */
    fun guidedRefineMask(
        guideArgb: IntArray,
        mask: FloatArray,
        width: Int,
        height: Int,
        radius: Int = 4,
        eps: Float = 0.008f,
    ): FloatArray {
        val size = width * height
        if (width <= 0 || height <= 0 || guideArgb.size < size || mask.size < size) {
            return mask.copyOf()
        }
        if (radius <= 0) {
            return FloatArray(size) { mask[it].coerceIn(0f, 1f) }
        }

        val safeEps = eps.coerceAtLeast(1e-6f)
        val guide = FloatArray(size)
        val bufA = FloatArray(size)
        val inv255 = 1f / 255f
        for (i in 0 until size) {
            val pixel = guideArgb[i]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            guide[i] = (0.299f * r + 0.587f * g + 0.114f * b) * inv255
            val m = mask[i]
            bufA[i] = if (m.isFinite()) m.coerceIn(0f, 1f) else 0f
        }

        val meanI = FloatArray(size)
        val meanP = FloatArray(size)
        val bufB = FloatArray(size)
        val bufC = FloatArray(size)
        val bufD = FloatArray(size)
        val tmp = FloatArray(size)
        val rowPrefix = DoubleArray(width + 1)
        val colSum = DoubleArray(width)

        boxFilter(guide, width, height, radius, tmp, meanI, rowPrefix, colSum)
        boxFilter(bufA, width, height, radius, tmp, meanP, rowPrefix, colSum)

        // corrIP = boxFilter(I * P)
        for (i in 0 until size) {
            bufC[i] = guide[i] * bufA[i]
        }
        boxFilter(bufC, width, height, radius, tmp, bufD, rowPrefix, colSum)

        // corrI = boxFilter(I * I)
        for (i in 0 until size) {
            val g = guide[i]
            bufA[i] = g * g
        }
        boxFilter(bufA, width, height, radius, tmp, bufB, rowPrefix, colSum)

        // Linear coefficients a, b
        for (i in 0 until size) {
            val mi = meanI[i]
            val mp = meanP[i]
            val varI = (bufB[i] - mi * mi).coerceAtLeast(0f)
            val covIP = bufD[i] - mi * mp
            val aVal = covIP / (varI + safeEps)
            bufA[i] = aVal
            bufB[i] = mp - aVal * mi
        }

        // meanA in bufC, meanB in bufD
        boxFilter(bufA, width, height, radius, tmp, bufC, rowPrefix, colSum)
        boxFilter(bufB, width, height, radius, tmp, bufD, rowPrefix, colSum)

        // Reuse bufA as output
        for (i in 0 until size) {
            bufA[i] = (bufC[i] * guide[i] + bufD[i]).coerceIn(0f, 1f)
        }
        return bufA
    }

    /**
     * Replaces background color bleed on semi-transparent edge pixels (alpha 1..235) with the
     * average RGB of nearby high-opacity foreground pixels (alpha >= 220), eliminating bright
     * white/yellow halos and dark sky fringes.
     */
    fun decontaminateEdgeColors(argbPixels: IntArray, width: Int, height: Int) {
        val size = width * height
        if (width <= 0 || height <= 0 || argbPixels.size < size) return

        val resolved = BooleanArray(size)
        var edgeCount = 0
        for (i in 0 until size) {
            val a = (argbPixels[i] ushr 24) and 0xFF
            if (a >= DECONTAM_FG_MIN_ALPHA) {
                resolved[i] = true
            }
            if (a in 1..DECONTAM_MAX_ALPHA) {
                edgeCount++
            }
        }
        if (edgeCount == 0) return

        val pending = IntArray(edgeCount)
        var pIdx = 0
        for (i in 0 until size) {
            val a = (argbPixels[i] ushr 24) and 0xFF
            if (a in 1..DECONTAM_MAX_ALPHA) {
                pending[pIdx++] = i
            }
        }

        val refRgb = argbPixels.copyOf()
        val commitIndices = IntArray(edgeCount)
        val commitRgb = IntArray(edgeCount)
        var pendingCount = edgeCount

        for (pass in 0 until DECONTAM_PASSES) {
            if (pendingCount == 0) break
            var commitCount = 0
            var nextPendingCount = 0

            for (k in 0 until pendingCount) {
                val idx = pending[k]
                val x = idx % width
                val y = idx / width

                val yMin = max(0, y - 1)
                val yMax = min(height - 1, y + 1)
                val xMin = max(0, x - 1)
                val xMax = min(width - 1, x + 1)

                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0

                for (ny in yMin..yMax) {
                    val rowOffset = ny * width
                    for (nx in xMin..xMax) {
                        if (nx == x && ny == y) continue
                        val nIdx = rowOffset + nx
                        if (resolved[nIdx]) {
                            val np = refRgb[nIdx]
                            sumR += (np ushr 16) and 0xFF
                            sumG += (np ushr 8) and 0xFF
                            sumB += np and 0xFF
                            count++
                        }
                    }
                }

                if (count > 0) {
                    val avgR = sumR / count
                    val avgG = sumG / count
                    val avgB = sumB / count

                    val orig = argbPixels[idx]
                    val a = (orig ushr 24) and 0xFF
                    val origR = (orig ushr 16) and 0xFF
                    val origG = (orig ushr 8) and 0xFF
                    val origB = orig and 0xFF

                    val t = ((DECONTAM_MAX_ALPHA + 1 - a).toFloat() / DECONTAM_MAX_ALPHA.toFloat())
                        .coerceIn(0f, 1f)
                    val blend = 1f - (1f - t) * (1f - t)

                    val newR = (origR + (avgR - origR) * blend).roundToInt().coerceIn(0, 255)
                    val newG = (origG + (avgG - origG) * blend).roundToInt().coerceIn(0, 255)
                    val newB = (origB + (avgB - origB) * blend).roundToInt().coerceIn(0, 255)

                    argbPixels[idx] = (a shl 24) or (newR shl 16) or (newG shl 8) or newB
                    commitIndices[commitCount] = idx
                    commitRgb[commitCount] = (0xFF shl 24) or (avgR shl 16) or (avgG shl 8) or avgB
                    commitCount++
                } else {
                    pending[nextPendingCount++] = idx
                }
            }

            if (commitCount == 0) break
            for (c in 0 until commitCount) {
                val cIdx = commitIndices[c]
                resolved[cIdx] = true
                refRgb[cIdx] = commitRgb[c]
            }
            pendingCount = nextPendingCount
        }
    }

    /**
     * Softly fades the bottom edge to transparent when a subject is truncated against the bottom
     * border of the source photo (e.g. half-body portraits), preventing harsh straight-line cutoffs.
     */
    fun applyBottomTruncationFade(
        argbPixels: IntArray,
        width: Int,
        height: Int,
        isBottomTruncated: Boolean,
    ) {
        if (!isBottomTruncated || width <= 0 || height < 2 || argbPixels.size < width * height) {
            return
        }
        val bottomRowOffset = (height - 1) * width
        var bottomFgCount = 0
        for (x in 0 until width) {
            val a = (argbPixels[bottomRowOffset + x] ushr 24) and 0xFF
            if (a >= 16) bottomFgCount++
        }
        if (bottomFgCount < width * BOTTOM_FADE_MIN_OCCUPANCY) return

        val fadeRows = (height * 0.045f).roundToInt().coerceIn(10, 42).coerceAtMost(height)
        val startY = height - fadeRows
        for (y in startY until height) {
            val t = ((height - 1 - y).toFloat() / fadeRows.toFloat()).coerceIn(0f, 1f)
            val smooth = t * t * (3f - 2f * t)
            val rowOffset = y * width
            for (x in 0 until width) {
                val pixel = argbPixels[rowOffset + x]
                val a = (pixel ushr 24) and 0xFF
                if (a > 0) {
                    val newA = (a * smooth).roundToInt().coerceIn(0, 255)
                    argbPixels[rowOffset + x] = (newA shl 24) or (pixel and 0x00FFFFFF)
                }
            }
        }
    }

    private fun boxFilter(
        src: FloatArray,
        width: Int,
        height: Int,
        radius: Int,
        tmp: FloatArray,
        dst: FloatArray,
        rowPrefix: DoubleArray,
        colSum: DoubleArray,
    ) {
        for (y in 0 until height) {
            val rowOffset = y * width
            rowPrefix[0] = 0.0
            for (x in 0 until width) {
                rowPrefix[x + 1] = rowPrefix[x] + src[rowOffset + x]
            }
            for (x in 0 until width) {
                val left = max(0, x - radius)
                val right = min(width - 1, x + radius)
                tmp[rowOffset + x] = ((rowPrefix[right + 1] - rowPrefix[left]) / (right - left + 1)).toFloat()
            }
        }

        val initEnd = min(radius, height - 1)
        for (x in 0 until width) {
            var sum = 0.0
            for (y in 0..initEnd) {
                sum += tmp[y * width + x]
            }
            colSum[x] = sum
        }

        for (y in 0 until height) {
            if (y > 0) {
                val addRow = y + radius
                if (addRow < height) {
                    val addOffset = addRow * width
                    for (x in 0 until width) {
                        colSum[x] += tmp[addOffset + x]
                    }
                }
                val subRow = y - radius - 1
                if (subRow >= 0) {
                    val subOffset = subRow * width
                    for (x in 0 until width) {
                        colSum[x] -= tmp[subOffset + x]
                    }
                }
            }
            val top = max(0, y - radius)
            val bottom = min(height - 1, y + radius)
            val invCount = 1.0 / (bottom - top + 1)
            val dstOffset = y * width
            for (x in 0 until width) {
                dst[dstOffset + x] = (colSum[x] * invCount).toFloat()
            }
        }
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
