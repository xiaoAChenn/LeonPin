package com.leonpin.core

import com.leonpin.core.model.NormalizedPoint
import com.leonpin.core.text.ColorHarmony
import com.leonpin.core.text.FreehandPathSmoother
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase2TextCoreTest {

    @Test
    fun `color harmony preserves exact color and yields distinct harmonious palette`() {
        val ginkgoGold = 0xFFE69D25L
        val palette = ColorHarmony.buildHarmonyPalette(ginkgoGold)
        assertEquals(ginkgoGold, palette.exactArgb)
        assertEquals("#E69D25", ColorHarmony.formatHex(palette.exactArgb))
        assertEquals(4, palette.allColors().size)
        assertTrue(palette.allColors().toSet().size >= 3)

        val hsv = ColorHarmony.rgbToHsv(ginkgoGold)
        val roundTrip = ColorHarmony.hsvToArgb(hsv[0], hsv[1], hsv[2])
        assertEquals(ginkgoGold, roundTrip)
    }

    @Test
    fun `freehand path smoother decimates duplicates and keeps endpoints`() {
        val raw = listOf(
            NormalizedPoint(0.1f, 0.5f),
            NormalizedPoint(0.101f, 0.501f),
            NormalizedPoint(0.5f, 0.2f),
            NormalizedPoint(0.9f, 0.5f),
        )
        val smoothed = FreehandPathSmoother.smooth(raw)
        assertTrue(smoothed.size > 3)
        assertEquals(0.1f, smoothed.first().x, 1e-4f)
        assertEquals(0.9f, smoothed.last().x, 1e-4f)
        assertTrue(smoothed.all { it.x in 0.02f..0.98f && it.y in 0.02f..0.98f })
    }
}
