package com.leonpin.app

import com.leonpin.app.cutout.CropBounds
import com.leonpin.app.cutout.CutoutMath
import com.leonpin.app.export.ExportDimensions
import com.leonpin.app.media.AssetStoreMath
import com.leonpin.app.media.ExifFormatter
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.CutoutStickerLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class EngineHelpersTest {

    @Test
    fun wrapFrameIndex_handlesPositiveNegativeAndZero() {
        assertEquals(0, AssetStoreMath.wrapFrameIndex(0, 12))
        assertEquals(5, AssetStoreMath.wrapFrameIndex(17, 12))
        assertEquals(11, AssetStoreMath.wrapFrameIndex(-1, 12))
        assertEquals(0, AssetStoreMath.wrapFrameIndex(7, 0))
    }

    @Test
    fun computeScaledDimensions_respectsMaxDimAndAspectRatio() {
        assertEquals(1000 to 500, AssetStoreMath.computeScaledDimensions(1000, 500, 1440))
        assertEquals(1440 to 720, AssetStoreMath.computeScaledDimensions(2880, 1440, 1440))
        assertEquals(540 to 720, AssetStoreMath.computeScaledDimensions(1500, 2000, 720))
    }

    @Test
    fun preprocessRgbToNchw_appliesImageNetNormalization() {
        // Pure white pixel (255,255,255) and pure black pixel (0,0,0)
        val pixels = intArrayOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt())
        val nchw = CutoutMath.preprocessRgbToNchw(pixels, width = 2, height = 1)
        assertEquals(6, nchw.size)

        // Pixel 0 (white = 1.0): (1 - mean) / std
        assertEquals((1f - 0.485f) / 0.229f, nchw[0], 1e-4f)
        assertEquals((1f - 0.456f) / 0.224f, nchw[2], 1e-4f)
        assertEquals((1f - 0.406f) / 0.225f, nchw[4], 1e-4f)

        // Pixel 1 (black = 0.0): -mean / std
        assertEquals(-0.485f / 0.229f, nchw[1], 1e-4f)
        assertEquals(-0.456f / 0.224f, nchw[3], 1e-4f)
        assertEquals(-0.406f / 0.225f, nchw[5], 1e-4f)
    }

    @Test
    fun normalizeMask_scalesToUnitIntervalAndHandlesFlatInput() {
        val normalized = CutoutMath.normalizeMask(floatArrayOf(-2f, 0f, 2f, 6f))
        assertEquals(0f, normalized[0], 1e-5f)
        assertEquals(0.25f, normalized[1], 1e-5f)
        assertEquals(0.5f, normalized[2], 1e-5f)
        assertEquals(1f, normalized[3], 1e-5f)

        val flat = CutoutMath.normalizeMask(floatArrayOf(0.5f, 0.5f, 0.5f))
        assertTrue(flat.all { it == 0f })
    }

    @Test
    fun featherAlpha_isMonotonicAndClamped() {
        assertEquals(0, CutoutMath.featherAlpha(0.0f))
        assertEquals(0, CutoutMath.featherAlpha(0.34f))
        val mid = CutoutMath.featherAlpha(0.52f)
        assertTrue(mid in 110..145)
        assertEquals(255, CutoutMath.featherAlpha(0.70f))
        assertEquals(255, CutoutMath.featherAlpha(1.0f))

        // Explicit custom thresholds remain supported
        assertEquals(0, CutoutMath.featherAlpha(0.22f, low = 0.22f, high = 0.62f))
        assertTrue(CutoutMath.featherAlpha(0.42f, low = 0.22f, high = 0.62f) in 110..145)
        assertEquals(255, CutoutMath.featherAlpha(0.62f, low = 0.22f, high = 0.62f))
    }

    @Test
    fun foregroundBoundsAndUnion_cropTightlyWithPadding() {
        val w = 100
        val h = 100
        val pixels = IntArray(w * h)
        // Paint opaque 20x20 block from (40,30) to (59,49)
        for (y in 30 until 50) {
            for (x in 40 until 60) {
                pixels[y * w + x] = 0xFF336699.toInt()
            }
        }
        val box = CutoutMath.computeForegroundBounds(pixels, w, h, alphaThreshold = 16, padRatio = 0.05f, minPadPx = 4)
        assertNotNull(box)
        assertEquals(36, box!!.left)
        assertEquals(26, box.top)
        assertEquals(64, box.right)
        assertEquals(54, box.bottom)

        // Empty image returns null
        assertNull(CutoutMath.computeForegroundBounds(IntArray(w * h), w, h))

        // Union across multiple frames prevents jitter
        val union = CutoutMath.unionBounds(
            listOf(CropBounds(36, 26, 64, 54), CropBounds(30, 32, 70, 60)),
            maxWidth = w,
            maxHeight = h,
        )
        assertEquals(CropBounds(30, 26, 70, 60), union)
    }

    @Test
    fun exifFormatter_formatsCoordinatesDateAndFocalLength() {
        assertEquals("39.91°N  116.39°E", ExifFormatter.formatCoordinates(39.912, 116.394))
        assertEquals("33.87°S  151.21°E", ExifFormatter.formatCoordinates(-33.868, 151.209))
        assertNull(ExifFormatter.formatCoordinates(120.0, 10.0))

        assertEquals("2026.12.25  16:50", ExifFormatter.formatDateTime("2026:12:25 16:50:12"))
        assertEquals("2026.12.25", ExifFormatter.formatDateTime("2026:12:25"))
        assertNull(ExifFormatter.formatDateTime("bad"))

        assertEquals("24 MM", ExifFormatter.formatFocalLength("24", "4250/1000"))
        assertEquals("4.3 MM", ExifFormatter.formatFocalLength(null, "4250/1000"))
        assertEquals("50 MM", ExifFormatter.formatFocalLength(null, "50/1"))
        assertNull(ExifFormatter.formatFocalLength(null, "0/1"))
    }

    @Test
    fun exportDimensions_satisfyCodecAlignmentRequirements() {
        for (aspect in CanvasAspect.entries) {
            val (sw, sh) = ExportDimensions.stillDimensions(aspect, longEdge = 2160)
            assertEquals(2160, maxOf(sw, sh))
            assertEquals(0, sw % 2)
            assertEquals(0, sh % 2)

            val (vw, vh) = ExportDimensions.videoDimensions(aspect, targetWidth = 720)
            assertEquals(0, vw % 16)
            assertEquals(0, vh % 16)

            val (gw, gh) = ExportDimensions.gifDimensions(aspect, targetWidth = 480)
            assertEquals(0, gw % 2)
            assertEquals(0, gh % 2)
        }

        val doc = CanvasDocument(
            layers = listOf(
                CutoutStickerLayer(id = "l1", assetId = "a1", isDynamic = true, frameCount = 24),
            ),
        )
        assertEquals(36, ExportDimensions.animationFrameCount(doc))
    }

    @Test
    fun canvasCompositor_isolatesRenderScratchPerThread() {
        val compositor = CanvasCompositor()
        val mainScratch = compositor.scratchForCurrentThread()
        assertSame(mainScratch, compositor.scratchForCurrentThread())

        val workerScratch = AtomicReference<CanvasCompositor.RenderScratch>()
        val worker = Thread {
            val s1 = compositor.scratchForCurrentThread()
            val s2 = compositor.scratchForCurrentThread()
            assertSame(s1, s2)
            workerScratch.set(s1)
        }
        worker.start()
        worker.join()

        val other = workerScratch.get()
        assertNotNull(other)
        assertNotSame(mainScratch, other)
        assertNotSame(mainScratch.bitmapPaint, other.bitmapPaint)
        assertNotSame(mainScratch.solidPaint, other.solidPaint)
        assertNotSame(mainScratch.strokePaint, other.strokePaint)
    }

    @Test
    fun normalizeMask_preservesCalibratedProbabilityInterval() {
        val probs = floatArrayOf(0.04f, 0.22f, 0.68f, 0.85f)
        val preserved = CutoutMath.normalizeMask(probs)
        assertEquals(0.04f, preserved[0], 1e-5f)
        assertEquals(0.22f, preserved[1], 1e-5f)
        assertEquals(0.68f, preserved[2], 1e-5f)
        assertEquals(0.85f, preserved[3], 1e-5f)

        // Slight numerical overshoot within [-0.05, 1.05] is clamped without stretching
        val clamped = CutoutMath.normalizeMask(floatArrayOf(-0.02f, 0.50f, 1.03f))
        assertEquals(0f, clamped[0], 1e-5f)
        assertEquals(0.50f, clamped[1], 1e-5f)
        assertEquals(1f, clamped[2], 1e-5f)

        // Very low dynamic range (max < 0.15) falls back to linear normalization
        val lowRange = CutoutMath.normalizeMask(floatArrayOf(0.02f, 0.06f, 0.10f))
        assertEquals(0f, lowRange[0], 1e-5f)
        assertEquals(0.5f, lowRange[1], 1e-5f)
        assertEquals(1f, lowRange[2], 1e-5f)
    }

    @Test
    fun filterDominantComponents_keepsDualLargeSubjectsAndDropsSmallOrWeakGhosts() {
        val w = 32
        val h = 32
        val mask = FloatArray(w * h)

        // Primary subject: 8x8 = 64px, high confidence
        for (y in 4 until 12) {
            for (x in 2 until 10) {
                mask[y * w + x] = 0.95f
            }
        }
        // Secondary large confident subject (e.g. second walnut): 6x6 = 36px (>= 22% of 64), peak 0.88
        for (y in 4 until 10) {
            for (x in 16 until 22) {
                mask[y * w + x] = 0.88f
            }
        }
        // Small ghost fragment: 2x3 = 6px (< 22% of 64), high confidence -> should be dropped
        for (y in 20 until 23) {
            for (x in 4 until 6) {
                mask[y * w + x] = 0.92f
            }
        }
        // Medium low-confidence bystander ghost: 5x5 = 25px (>= 22%), peak 0.58 (< 0.70) -> should be dropped
        for (y in 20 until 25) {
            for (x in 16 until 21) {
                mask[y * w + x] = 0.58f
            }
        }

        val filtered = CutoutMath.filterDominantComponents(mask, w, h)
        assertEquals(0.95f, filtered[6 * w + 5], 1e-5f)
        assertEquals(0.88f, filtered[6 * w + 18], 1e-5f)
        assertEquals(0f, filtered[21 * w + 4], 1e-5f)
        assertEquals(0f, filtered[22 * w + 18], 1e-5f)
    }

    @Test
    fun guidedRefineMask_snapsBlurryEdgeToSharpGuideBoundary() {
        val w = 24
        val h = 24
        val guide = IntArray(w * h)
        val blurryMask = FloatArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val isFg = x >= 12
                guide[y * w + x] = if (isFg) 0xFFF0F0F0.toInt() else 0xFF101010.toInt()
                blurryMask[y * w + x] = when {
                    x <= 9 -> 0f
                    x >= 14 -> 1f
                    else -> (x - 9) / 5f
                }
            }
        }

        val refined = CutoutMath.guidedRefineMask(guide, blurryMask, w, h, radius = 3, eps = 0.004f)
        val leftOfEdge = refined[12 * w + 11]
        val rightOfEdge = refined[12 * w + 12]
        assertTrue("Expected sharp jump across guide edge, got $leftOfEdge -> $rightOfEdge", rightOfEdge - leftOfEdge > 0.55f)
    }

    @Test
    fun decontaminateEdgeColors_replacesBackgroundBleedOnSemiTransparentEdges() {
        val w = 5
        val h = 5
        val fgColor = 0xFFA03214.toInt() // Warm brown opaque foreground (160, 50, 20)
        val bledEdge = 0x5064B4FF        // Semi-transparent alpha=80 contaminated by sky blue (100, 180, 255)
        val pixels = IntArray(w * h) { 0x00000000 }

        // Opaque 2x3 foreground block on the left
        for (y in 1..3) {
            for (x in 1..2) {
                pixels[y * w + x] = fgColor
            }
        }
        // Semi-transparent bled edge pixel directly adjacent to opaque foreground
        val edgeIdx = 2 * w + 3
        pixels[edgeIdx] = bledEdge

        CutoutMath.decontaminateEdgeColors(pixels, w, h)

        val cleaned = pixels[edgeIdx]
        val outAlpha = (cleaned ushr 24) and 0xFF
        val outR = (cleaned ushr 16) and 0xFF
        val outG = (cleaned ushr 8) and 0xFF
        val outB = cleaned and 0xFF

        assertEquals(0x50, outAlpha)
        assertTrue("Expected red channel moved toward foreground (160), got $outR", outR > 140)
        assertTrue("Expected green channel decontaminated toward 50, got $outG", outG < 90)
        assertTrue("Expected blue bleed eliminated toward 20, got $outB", outB < 80)
        // Opaque foreground interior must stay untouched
        assertEquals(fgColor, pixels[2 * w + 1])
    }

    @Test
    fun applyBottomTruncationFade_onlyFadesBottomRowsWhenTruncatedAndOccupied() {
        val w = 40
        val h = 100
        val opaquePixel = 0xFFCC8844.toInt()

        // Case 1: Truncated at bottom with full foreground occupancy across bottom row
        val truncated = IntArray(w * h) { opaquePixel }
        CutoutMath.applyBottomTruncationFade(truncated, w, h, isBottomTruncated = true)
        assertEquals(255, (truncated[50 * w + 20] ushr 24) and 0xFF)
        assertEquals(255, (truncated[89 * w + 20] ushr 24) and 0xFF)
        val midFadeAlpha = (truncated[95 * w + 20] ushr 24) and 0xFF
        assertTrue("Expected partial fade at row 95, got $midFadeAlpha", midFadeAlpha in 20..220)
        assertEquals(0, (truncated[99 * w + 20] ushr 24) and 0xFF)

        // Case 2: Not truncated -> must remain completely untouched
        val notTruncated = IntArray(w * h) { opaquePixel }
        CutoutMath.applyBottomTruncationFade(notTruncated, w, h, isBottomTruncated = false)
        assertEquals(255, (notTruncated[99 * w + 20] ushr 24) and 0xFF)

        // Case 3: Truncated flag true, but floating subject with sparse bottom row (<12% width) -> untouched
        val sparseBottom = IntArray(w * h) { 0 }
        for (y in 20 until 99) {
            for (x in 10 until 30) {
                sparseBottom[y * w + x] = opaquePixel
            }
        }
        // Only 2 pixels on bottom row (5% < 12%)
        sparseBottom[99 * w + 19] = opaquePixel
        sparseBottom[99 * w + 20] = opaquePixel
        CutoutMath.applyBottomTruncationFade(sparseBottom, w, h, isBottomTruncated = true)
        assertEquals(255, (sparseBottom[99 * w + 19] ushr 24) and 0xFF)
    }
}
