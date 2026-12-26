package com.leonpin.core

import com.leonpin.core.layout.WallLayoutEngine
import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.WallItem
import com.leonpin.core.model.WallLayoutType
import com.leonpin.core.model.WallSortMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WallLayoutEngineTest {

    private fun sampleItems(count: Int): List<WallItem> = List(count) { i ->
        WallItem(
            id = "w_$i",
            uriString = "content://media/$i",
            thumbAssetId = "thumb_$i",
            aspectRatio = if (i % 3 == 0) 0.75f else if (i % 3 == 1) 1.33f else 1.0f,
            luminance = (i % 10) / 10f,
            hue = ((i * 29) % 360).toFloat(),
            saturation = if (i % 7 == 0) 0.05f else 0.75f,
            dateTakenMs = 1_700_000_000_000L + i * 60_000L,
        )
    }

    @Test
    fun `all 5 layouts produce bounded non-empty rects for 1, 9, 36, and 128 items`() {
        for (count in listOf(1, 9, 36, 128)) {
            val items = sampleItems(count)
            for (layout in WallLayoutType.entries) {
                val rects = WallLayoutEngine.resolve(items, layout, CanvasAspect.RATIO_3_4, densityDelta = 0)
                assertEquals(count, rects.size, "count=$count layout=$layout")
                for (r in rects) {
                    assertTrue(r.left in -1e-4f..1.0001f && r.right in -1e-4f..1.0001f)
                    assertTrue(r.top in -1e-4f..1.0001f && r.bottom in -1e-4f..1.0001f)
                    assertTrue(r.width > 0.001f && r.height > 0.001f)
                }
            }
        }
    }

    @Test
    fun `hero layout places first item full width at top`() {
        val rects = WallLayoutEngine.resolve(sampleItems(24), WallLayoutType.HERO, CanvasAspect.RATIO_3_4)
        val first = rects.first()
        assertEquals("w_0", first.itemId)
        assertEquals(0f, first.left, 1e-4f)
        assertEquals(1f, first.right, 1e-4f)
        assertTrue(first.height >= 0.40f)
    }

    @Test
    fun `luminance, hue, time, and random sort modes order items deterministically`() {
        val items = sampleItems(20)
        val byLum = WallLayoutEngine.sortItems(items, WallSortMode.LUMINANCE)
        assertTrue(byLum.first().luminance >= byLum.last().luminance)

        val byHue = WallLayoutEngine.sortItems(items, WallSortMode.HUE)
        // Low-saturation monochrome items are grouped at the tail
        assertTrue(byHue.first().saturation >= 0.14f)
        assertTrue(byHue.last().saturation < 0.14f)

        val byTime = WallLayoutEngine.sortItems(items, WallSortMode.TIME)
        assertEquals("w_19", byTime.first().id)

        val randA = WallLayoutEngine.sortItems(items, WallSortMode.RANDOM, randomSeed = 1)
        val randB = WallLayoutEngine.sortItems(items, WallSortMode.RANDOM, randomSeed = 2)
        assertTrue(randA.map { it.id } != randB.map { it.id })
    }
}
