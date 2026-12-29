package com.leonpin.core

import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.DiffuseMotionPreset
import com.leonpin.core.model.FalseColorPreset
import com.leonpin.core.model.PaperBackground
import com.leonpin.core.render.FalseColorLut
import com.leonpin.core.render.LiveFrameResolver
import com.leonpin.core.render.NineGridSlicer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MvpVisualMathTest {

    @Test
    fun falseColorLut_preservesAlphaAndRespectsIntensity() {
        val original = intArrayOf(
            0x00000000, // fully transparent
            0x80000000.toInt(), // semi-transparent black
            0xFF808080.toInt(), // opaque mid-gray
            0xFFFFFFFF.toInt(), // opaque white
        )
        val zeroCopy = original.copyOf()
        FalseColorLut.applyToPixels(zeroCopy, FalseColorPreset.THERMAL, intensity = 0f)
        assertTrue(original.contentEquals(zeroCopy))

        for (preset in FalseColorPreset.entries) {
            val buf = original.copyOf()
            FalseColorLut.applyToPixels(buf, preset, intensity = 1f)
            assertEquals(0x00000000, buf[0])
            assertEquals(0x80, (buf[1] ushr 24) and 0xFF)
            assertEquals(0xFF, (buf[2] ushr 24) and 0xFF)
            assertNotEquals(original[2], buf[2])
        }
    }

    @Test
    fun liveFrameResolver_startsAtCoverAndWrapsCleanly() {
        assertEquals(0, LiveFrameResolver.resolveFrameIndex(5, 3, 1))
        assertEquals(12, LiveFrameResolver.resolveFrameIndex(0, 12, 36))
        assertEquals(13, LiveFrameResolver.resolveFrameIndex(1, 12, 36))
        assertEquals(0, LiveFrameResolver.resolveFrameIndex(24, 12, 36))
        assertEquals(11, LiveFrameResolver.resolveFrameIndex(35, 12, 36))
        assertEquals(35, LiveFrameResolver.resolveFrameIndex(0, -1, 36))
    }

    @Test
    fun nineGridSlicer_coversFullCanvasWithoutGapsOrOverlaps() {
        val testDims = listOf(
            2160 to 2160,
            2160 to 1214, // 16:9
            1620 to 2160, // 3:4
            1001 to 1003, // prime odd dims
        )
        for ((w, h) in testDims) {
            val slices = NineGridSlicer.computeSlices(w, h, 3)
            assertEquals(9, slices.size)
            val totalArea = slices.sumOf { it.width.toLong() * it.height.toLong() }
            assertEquals(w.toLong() * h.toLong(), totalArea)
            assertEquals(0, slices.first().left)
            assertEquals(0, slices.first().top)
            assertEquals(w, slices.last().right)
            assertEquals(h, slices.last().bottom)
        }
        assertEquals(listOf(8, 7, 6, 5, 4, 3, 2, 1, 0), NineGridSlicer.writeOrderDescending(9))
    }

    @Test
    fun canvasDocument_diffuseMotionActivatesAnimationAndLandscapeAspectsExist() {
        val base = CanvasDocument()
        assertFalse(base.hasAnyAnimation())
        val diffuseDoc = base.copy(diffuseMotion = DiffuseMotionPreset.ICE_BLUE)
        assertTrue(diffuseDoc.hasAnyAnimation())
        assertTrue(diffuseDoc.maxDynamicFrameCount() >= 36)

        assertTrue(CanvasAspect.entries.any { it == CanvasAspect.RATIO_16_9 })
        assertTrue(CanvasAspect.entries.any { it == CanvasAspect.RATIO_3_2 })
        assertTrue(PaperBackground.entries.any { it == PaperBackground.TRANSPARENT })
    }
}
