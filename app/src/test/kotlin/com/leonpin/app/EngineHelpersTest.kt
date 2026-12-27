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
        assertEquals(0, CutoutMath.featherAlpha(0.22f))
        val mid = CutoutMath.featherAlpha(0.42f)
        assertTrue(mid in 110..145)
        assertEquals(255, CutoutMath.featherAlpha(0.62f))
        assertEquals(255, CutoutMath.featherAlpha(1.0f))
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
}
