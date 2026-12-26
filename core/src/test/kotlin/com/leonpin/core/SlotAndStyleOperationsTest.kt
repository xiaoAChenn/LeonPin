package com.leonpin.core

import com.leonpin.core.model.AsciiStyle
import com.leonpin.core.model.BackgroundPhotoFilter
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.ExifWatermarkConfig
import com.leonpin.core.model.PhotoCardStyle
import com.leonpin.core.model.SlotMedia
import com.leonpin.core.model.StickerBorderStyle
import com.leonpin.core.model.WatermarkStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SlotAndStyleOperationsTest {

    @Test
    fun `swapSlotMedia exchanges two filled slots preserving transforms and dynamic flags`() {
        val m0 = SlotMedia(assetId = "a0", panX = 0.1f, zoom = 1.5f, isDynamic = true, frameCount = 24)
        val m1 = SlotMedia(assetId = "a1", panY = -0.2f, zoom = 1.2f)
        val doc = CanvasDocument(slotMedia = mapOf("slot_0" to m0, "slot_1" to m1))

        val swapped = doc.swapSlotMedia("slot_0", "slot_1")
        assertEquals(m1, swapped.slotMedia["slot_0"])
        assertEquals(m0, swapped.slotMedia["slot_1"])
    }

    @Test
    fun `swapSlotMedia moves photo into empty destination slot`() {
        val m0 = SlotMedia(assetId = "a0")
        val doc = CanvasDocument(slotMedia = mapOf("slot_0" to m0))

        val moved = doc.swapSlotMedia("slot_0", "slot_3")
        assertNull(moved.slotMedia["slot_0"])
        assertEquals(m0, moved.slotMedia["slot_3"])
        assertEquals(doc, doc.swapSlotMedia("slot_0", "slot_0"))
    }

    @Test
    fun `document defaults and photo card styles expose all 5 frame options`() {
        val doc = CanvasDocument()
        assertEquals(0f, doc.vignetteIntensity)
        assertEquals(0f, doc.backgroundBlurIntensity)
        assertEquals(BackgroundPhotoFilter.NONE, doc.effectiveBackgroundFilter())
        assertEquals(0f, doc.effectiveBackgroundFilterIntensity())
        assertEquals(
            listOf(
                PhotoCardStyle.MINIMAL,
                PhotoCardStyle.THIN_BORDER,
                PhotoCardStyle.POLAROID,
                PhotoCardStyle.FILM,
                PhotoCardStyle.NOW_PLAYING,
            ),
            PhotoCardStyle.entries,
        )
    }

    @Test
    fun `legacy backgroundBlurIntensity maps to BLUR while explicit filter takes precedence`() {
        val legacyBlur = CanvasDocument(backgroundBlurIntensity = 0.7f)
        assertEquals(BackgroundPhotoFilter.BLUR, legacyBlur.effectiveBackgroundFilter())
        assertEquals(0.7f, legacyBlur.effectiveBackgroundFilterIntensity(), 1e-4f)

        val fluted = CanvasDocument(
            backgroundFilter = BackgroundPhotoFilter.FLUTED_GLASS,
            backgroundFilterIntensity = 0.8f,
        )
        assertEquals(BackgroundPhotoFilter.FLUTED_GLASS, fluted.effectiveBackgroundFilter())
        assertEquals(0.8f, fluted.effectiveBackgroundFilterIntensity(), 1e-4f)
    }

    @Test
    fun `sticker border style, ascii styles, and watermark styles cover all Phase 1 presets`() {
        val disabled = CutoutStickerLayer(id = "s1", assetId = "a1", borderEnabled = false, borderStyle = StickerBorderStyle.TORN_PAPER)
        assertEquals(StickerBorderStyle.NONE, disabled.effectiveBorderStyle())

        val stitched = CutoutStickerLayer(id = "s2", assetId = "a2", borderEnabled = true, borderStyle = StickerBorderStyle.PATCH_STITCH)
        assertEquals(StickerBorderStyle.PATCH_STITCH, stitched.effectiveBorderStyle())

        assertEquals(4, AsciiStyle.entries.size)
        assertEquals(3, WatermarkStyle.entries.size)
        assertEquals(WatermarkStyle.FLOAT_TEXT, ExifWatermarkConfig().style)
    }
}
