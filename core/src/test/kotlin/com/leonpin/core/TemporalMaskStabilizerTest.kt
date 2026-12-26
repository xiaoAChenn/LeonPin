package com.leonpin.core

import com.leonpin.core.cutout.TemporalMaskStabilizer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TemporalMaskStabilizerTest {

    private fun filledMask(w: Int, h: Int, value: Int): ByteArray =
        ByteArray(w * h) { value.toByte() }

    private fun filledRgb(w: Int, h: Int, color: Int): IntArray =
        IntArray(w * h) { color }

    @Test
    fun `defaultAnchorFrames returns start middle and end indices cleanly`() {
        assertEquals(Triple(0, 0, 0), TemporalMaskStabilizer.defaultAnchorFrames(1))
        assertEquals(Triple(0, 17, 35), TemporalMaskStabilizer.defaultAnchorFrames(36))
        assertEquals(Triple(0, 11, 23), TemporalMaskStabilizer.defaultAnchorFrames(24))
    }

    @Test
    fun `stabilizeAutoMasks suppresses single-frame flicker when pixel color is static`() {
        val w = 8
        val h = 8
        val m0 = filledMask(w, h, 240)
        val m1 = filledMask(w, h, 40) // noisy single-frame drop
        val m2 = filledMask(w, h, 240)
        val rgbs = List(3) { filledRgb(w, h, 0xFF556677.toInt()) }

        val stabilized = TemporalMaskStabilizer.stabilizeAutoMasks(listOf(m0, m1, m2), rgbs, w, h)
        val midAlpha = stabilized[1][0].toInt() and 0xFF
        assertTrue(midAlpha > 110, "Expected flicker to be smoothed upward, got $midAlpha")
    }

    @Test
    fun `stabilizeAutoMasks preserves sharp motion when pixel color changes strongly`() {
        val w = 8
        val h = 8
        val m0 = filledMask(w, h, 0)
        val m1 = filledMask(w, h, 255)
        val m2 = filledMask(w, h, 0)
        val rgbs = listOf(
            filledRgb(w, h, 0xFF101010.toInt()),
            filledRgb(w, h, 0xFFF5F5F5.toInt()), // sharp contrast moving object
            filledRgb(w, h, 0xFF101010.toInt()),
        )

        val stabilized = TemporalMaskStabilizer.stabilizeAutoMasks(listOf(m0, m1, m2), rgbs, w, h)
        val midAlpha = stabilized[1][0].toInt() and 0xFF
        assertTrue(midAlpha >= 230, "Expected sharp moving foreground to stay opaque, got $midAlpha")
    }

    @Test
    fun `single keyframe erase propagates across entire clip`() {
        val w = 10
        val h = 10
        val autoMasks = List(5) { filledMask(w, h, 255) }
        val rgbs = List(5) { filledRgb(w, h, 0xFF334455.toInt()) }
        val delta0 = ByteArray(w * h)
        // Erase top-left 3x3 clutter on frame 0 only
        for (y in 0 until 3) {
            for (x in 0 until 3) {
                delta0[y * w + x] = (-127).toByte()
            }
        }

        val out = TemporalMaskStabilizer.propagateAndApply(
            autoMasks = autoMasks,
            rgbSamples = rgbs,
            keyframeDeltas = mapOf(0 to delta0),
            width = w,
            height = h,
        )

        for (f in 0 until 5) {
            assertEquals(0, out[f][0].toInt() and 0xFF, "Frame $f corner should be erased")
            assertEquals(255, out[f][9 * w + 9].toInt() and 0xFF, "Frame $f untouched corner should remain 255")
        }
    }

    @Test
    fun `restore delta tracks moving subject centroid and respects color gate`() {
        val w = 20
        val h = 10
        val fgColor = 0xFFDD8844.toInt()
        val bgColor = 0xFF112233.toInt()

        fun makeFrame(offsetX: Int): Pair<ByteArray, IntArray> {
            val mask = ByteArray(w * h)
            val rgb = IntArray(w * h) { bgColor }
            // Subject body occupies [offsetX+2 .. offsetX+6] (auto-detected)
            // Missing hat occupies [offsetX .. offsetX+1] (same fgColor, missed by auto mask)
            for (y in 2..7) {
                for (x in offsetX..(offsetX + 6)) {
                    if (x in 0 until w) rgb[y * w + x] = fgColor
                }
                for (x in (offsetX + 2)..(offsetX + 6)) {
                    if (x in 0 until w) mask[y * w + x] = 255.toByte()
                }
            }
            return mask to rgb
        }

        val (m0, r0) = makeFrame(offsetX = 2)
        val (m1, r1) = makeFrame(offsetX = 6) // subject shifted right by +4px
        val (m2, r2) = makeFrame(offsetX = 10) // subject shifted right by +8px

        // User paints RESTORE on the missing hat in frame 0 (x=2..3, y=2..7)
        val delta0 = ByteArray(w * h)
        for (y in 2..7) {
            for (x in 2..3) delta0[y * w + x] = 127.toByte()
        }

        val propagated = TemporalMaskStabilizer.propagateAndApply(
            autoMasks = listOf(m0, m1, m2),
            rgbSamples = listOf(r0, r1, r2),
            keyframeDeltas = mapOf(0 to delta0),
            width = w,
            height = h,
        )

        // Frame 2: missing hat moved to x=10..11; should be restored!
        val restoredHatAlpha = propagated[2][5 * w + 10].toInt() and 0xFF
        assertTrue(restoredHatAlpha >= 200, "Expected shifted hat on frame 2 to be restored, got $restoredHatAlpha")

        // Frame 2: old position x=2 is now background; should stay transparent!
        val oldBgAlpha = propagated[2][5 * w + 2].toInt() and 0xFF
        assertEquals(0, oldBgAlpha, "Expected background at old position to remain 0")
    }
}
