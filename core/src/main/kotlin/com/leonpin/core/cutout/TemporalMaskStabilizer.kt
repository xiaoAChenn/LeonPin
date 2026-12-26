package com.leonpin.core.cutout

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin temporal mask stabilizer and keyframe delta propagator for short dynamic cutouts
 * (typically <=36 frames at 12fps, mask resolution 320x320).
 */
object TemporalMaskStabilizer {

    const val DEFAULT_MASK_SIZE = 320

    fun defaultAnchorFrames(frameCount: Int): Triple<Int, Int, Int> {
        if (frameCount <= 1) return Triple(0, 0, 0)
        val last = frameCount - 1
        return Triple(0, last / 2, last)
    }

    /**
     * Suppresses frame-to-frame alpha flicker using a 3-frame color-guided temporal filter.
     * Pixels whose RGB barely changed across adjacent frames are smoothly blended ([0.22, 0.56, 0.22]),
     * while fast-moving boundaries decay neighbor weights automatically to avoid ghosting.
     */
    fun stabilizeAutoMasks(
        rawMasks: List<ByteArray>,
        rgbSamples: List<IntArray>,
        width: Int,
        height: Int,
    ): List<ByteArray> {
        val count = rawMasks.size
        val len = width * height
        if (count <= 1 || len <= 0) return rawMasks.map { it.copyOf() }

        val out = ArrayList<ByteArray>(count)
        for (f in 0 until count) {
            val curMask = rawMasks[f]
            val curRgb = rgbSamples.getOrNull(f)
            val prevMask = if (f > 0) rawMasks[f - 1] else null
            val nextMask = if (f + 1 < count) rawMasks[f + 1] else null
            val prevRgb = if (f > 0) rgbSamples.getOrNull(f - 1) else null
            val nextRgb = if (f + 1 < count) rgbSamples.getOrNull(f + 1) else null

            val dst = ByteArray(len)
            for (i in 0 until len) {
                val cAlpha = curMask[i].toInt() and 0xFF
                val cRgb = curRgb?.get(i) ?: 0
                var wSum = 0.56f
                var vSum = cAlpha * 0.56f

                if (prevMask != null) {
                    val sim = if (prevRgb != null && curRgb != null) colorSimilarity(cRgb, prevRgb[i]) else 1f
                    val w = 0.22f * sim
                    wSum += w
                    vSum += (prevMask[i].toInt() and 0xFF) * w
                }
                if (nextMask != null) {
                    val sim = if (nextRgb != null && curRgb != null) colorSimilarity(cRgb, nextRgb[i]) else 1f
                    val w = 0.22f * sim
                    wSum += w
                    vSum += (nextMask[i].toInt() and 0xFF) * w
                }
                dst[i] = (vSum / wSum).roundToInt().coerceIn(0, 255).toByte()
            }
            out.add(dst)
        }
        return out
    }

    /**
     * Computes foreground alpha centroids (cx, cy) per frame for subject motion compensation.
     */
    fun computeCentroids(
        masks: List<ByteArray>,
        width: Int,
        height: Int,
    ): List<Pair<Float, Float>> {
        if (masks.isEmpty() || width <= 0 || height <= 0) return emptyList()
        val result = ArrayList<Pair<Float, Float>>(masks.size)
        var lastValid = (width * 0.5f) to (height * 0.5f)

        for (mask in masks) {
            var sumW = 0.0
            var sumX = 0.0
            var sumY = 0.0
            for (y in 0 until height) {
                val row = y * width
                for (x in 0 until width) {
                    val a = mask[row + x].toInt() and 0xFF
                    if (a >= 24) {
                        val w = a.toDouble()
                        sumW += w
                        sumX += x * w
                        sumY += y * w
                    }
                }
            }
            val c = if (sumW > 1.0) {
                ((sumX / sumW).toFloat() to (sumY / sumW).toFloat()).also { lastValid = it }
            } else {
                lastValid
            }
            result.add(c)
        }
        return result
    }

    /**
     * Propagates sparse keyframe signed deltas (-127 = erase, 0 = untouched, +127 = restore)
     * across all frames with centroid motion tracking, color similarity gating, piecewise-linear
     * multi-keyframe interpolation, and a gentle final temporal smoothing pass.
     */
    fun propagateAndApply(
        autoMasks: List<ByteArray>,
        rgbSamples: List<IntArray>,
        keyframeDeltas: Map<Int, ByteArray>,
        width: Int,
        height: Int,
    ): List<ByteArray> {
        val count = autoMasks.size
        val len = width * height
        if (count == 0 || len <= 0) return emptyList()

        val validKeyframes = keyframeDeltas.entries
            .filter { (idx, arr) -> idx in 0 until count && arr.size >= len }
            .sortedBy { it.key }

        if (validKeyframes.isEmpty()) {
            return autoMasks.map { it.copyOf() }
        }

        val centroids = computeCentroids(autoMasks, width, height)
        val rawPropagated = ArrayList<ByteArray>(count)

        for (f in 0 until count) {
            val baseMask = autoMasks[f]
            val exactDelta = keyframeDeltas[f]
            if (exactDelta != null && exactDelta.size >= len) {
                val dst = ByteArray(len)
                for (i in 0 until len) {
                    val base = baseMask[i].toInt() and 0xFF
                    val d = exactDelta[i].toInt()
                    dst[i] = applySignedDelta(base, d.toFloat())
                }
                rawPropagated.add(dst)
                continue
            }

            // Locate surrounding keyframes (ka <= f <= kb)
            var prevEntry: Map.Entry<Int, ByteArray>? = null
            var nextEntry: Map.Entry<Int, ByteArray>? = null
            for (entry in validKeyframes) {
                if (entry.key < f) {
                    prevEntry = entry
                } else {
                    nextEntry = entry
                    break
                }
            }

            val curRgb = rgbSamples.getOrNull(f)
            val curCentroid = centroids[f]
            val dst = ByteArray(len)

            when {
                prevEntry != null && nextEntry != null -> {
                    val ka = prevEntry.key
                    val kb = nextEntry.key
                    val t = (f - ka).toFloat() / (kb - ka).toFloat()
                    val wa = 1f - t
                    val wb = t
                    val da = prevEntry.value
                    val db = nextEntry.value
                    val rgbA = rgbSamples.getOrNull(ka)
                    val rgbB = rgbSamples.getOrNull(kb)
                    val dxA = (centroids[ka].first - curCentroid.first).roundToInt()
                    val dyA = (centroids[ka].second - curCentroid.second).roundToInt()
                    val dxB = (centroids[kb].first - curCentroid.first).roundToInt()
                    val dyB = (centroids[kb].second - curCentroid.second).roundToInt()

                    for (y in 0 until height) {
                        val row = y * width
                        for (x in 0 until width) {
                            val idx = row + x
                            val cRgb = curRgb?.get(idx)
                            val effA = sampleWarpedDelta(da, rgbA, cRgb, x, y, dxA, dyA, width, height)
                            val effB = sampleWarpedDelta(db, rgbB, cRgb, x, y, dxB, dyB, width, height)
                            val blended = effA * wa + effB * wb
                            dst[idx] = applySignedDelta(baseMask[idx].toInt() and 0xFF, blended)
                        }
                    }
                }
                else -> {
                    val anchor = prevEntry ?: nextEntry!!
                    val k = anchor.key
                    val dk = anchor.value
                    val rgbK = rgbSamples.getOrNull(k)
                    val dx = (centroids[k].first - curCentroid.first).roundToInt()
                    val dy = (centroids[k].second - curCentroid.second).roundToInt()

                    for (y in 0 until height) {
                        val row = y * width
                        for (x in 0 until width) {
                            val idx = row + x
                            val cRgb = curRgb?.get(idx)
                            val eff = sampleWarpedDelta(dk, rgbK, cRgb, x, y, dx, dy, width, height)
                            dst[idx] = applySignedDelta(baseMask[idx].toInt() and 0xFF, eff)
                        }
                    }
                }
            }
            rawPropagated.add(dst)
        }

        // Gentle temporal smoothing on non-keyframe frames so transitions stay silky
        if (count <= 2) return rawPropagated
        val smoothed = ArrayList<ByteArray>(count)
        for (f in 0 until count) {
            if (keyframeDeltas.containsKey(f) || f == 0 || f == count - 1) {
                smoothed.add(rawPropagated[f])
            } else {
                val p = rawPropagated[f - 1]
                val c = rawPropagated[f]
                val n = rawPropagated[f + 1]
                val dst = ByteArray(len)
                for (i in 0 until len) {
                    val v = (p[i].toInt() and 0xFF) * 0.15f +
                        (c[i].toInt() and 0xFF) * 0.70f +
                        (n[i].toInt() and 0xFF) * 0.15f
                    dst[i] = v.roundToInt().coerceIn(0, 255).toByte()
                }
                smoothed.add(dst)
            }
        }
        return smoothed
    }

    private fun sampleWarpedDelta(
        keyDelta: ByteArray,
        keyRgb: IntArray?,
        curRgb: Int?,
        x: Int,
        y: Int,
        dx: Int,
        dy: Int,
        width: Int,
        height: Int,
    ): Float {
        val sx = x + dx
        val sy = y + dy
        val shiftedIdx = if (sx in 0 until width && sy in 0 until height) sy * width + sx else -1
        val staticIdx = y * width + x

        val shiftedVal = if (shiftedIdx >= 0) keyDelta[shiftedIdx].toInt() else 0
        val staticVal = keyDelta[staticIdx].toInt()

        if (shiftedVal == 0 && staticVal == 0) return 0f

        // Restore (+): strictly track moving subject via centroid shift & color similarity (no ghost at vacated static spot)
        if (shiftedVal > 0 && staticVal >= 0) {
            val sim = if (curRgb != null && keyRgb != null && shiftedIdx >= 0) {
                colorSimilarity(curRgb, keyRgb[shiftedIdx])
            } else {
                1f
            }
            return if (sim >= 0.25f) shiftedVal * sim else 0f
        }

        // Erase (-): handle both static background clutter (staticIdx) and moving attachments (shiftedIdx)
        if (staticVal < 0 && shiftedVal < 0) {
            val simStatic = if (curRgb != null && keyRgb != null) colorGate(curRgb, keyRgb[staticIdx], floor = 0.55f) else 1f
            val simShifted = if (curRgb != null && keyRgb != null && shiftedIdx >= 0) colorGate(curRgb, keyRgb[shiftedIdx], floor = 0.55f) else 1f
            return if (simStatic >= simShifted) staticVal * simStatic else shiftedVal * simShifted
        }
        if (staticVal < 0) {
            val gate = if (curRgb != null && keyRgb != null) colorGate(curRgb, keyRgb[staticIdx], floor = 0.55f) else 1f
            return staticVal * gate
        }
        if (shiftedVal < 0 && shiftedIdx >= 0) {
            val gate = if (curRgb != null && keyRgb != null) colorGate(curRgb, keyRgb[shiftedIdx], floor = 0.45f) else 1f
            return shiftedVal * gate
        }
        return 0f
    }

    private fun applySignedDelta(baseAlpha: Int, signedDelta: Float): Byte {
        // Signed delta -127..+127 maps to -255..+255 alpha adjustment
        val adjusted = baseAlpha + (signedDelta * (255f / 127f))
        return adjusted.roundToInt().coerceIn(0, 255).toByte()
    }

    private fun colorSimilarity(rgbA: Int, rgbB: Int): Float {
        val dr = abs(((rgbA ushr 16) and 0xFF) - ((rgbB ushr 16) and 0xFF))
        val dg = abs(((rgbA ushr 8) and 0xFF) - ((rgbB ushr 8) and 0xFF))
        val db = abs((rgbA and 0xFF) - (rgbB and 0xFF))
        val dist = (dr + dg + db) / 3f
        return when {
            dist <= 16f -> 1f
            dist >= 90f -> 0.08f
            else -> 1f - ((dist - 16f) / 74f) * 0.92f
        }
    }

    private fun colorGate(rgbA: Int, rgbB: Int, floor: Float): Float {
        val sim = colorSimilarity(rgbA, rgbB)
        return (floor + (1f - floor) * sim).coerceIn(floor, 1f)
    }
}
