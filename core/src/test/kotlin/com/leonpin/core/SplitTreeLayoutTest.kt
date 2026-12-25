package com.leonpin.core.layout

import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.SplitNode
import com.leonpin.core.model.TemplatePreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class SplitTreeLayoutTest {

    @Test
    fun `all 9 presets resolve to full unit square without overlap or gaps`() {
        val expectedCounts = mapOf(
            TemplatePreset.SINGLE to 1,
            TemplatePreset.H_DUO to 2,
            TemplatePreset.V_DUO to 2,
            TemplatePreset.TRIPLE_TOP to 3,
            TemplatePreset.QUAD to 4,
            TemplatePreset.FIVE_GRID to 5,
            TemplatePreset.WIDE to 3,
            TemplatePreset.FILMSTRIP to 4,
            TemplatePreset.NINE_GRID to 9,
        )

        for (preset in TemplatePreset.entries) {
            val root = SplitTreeLayout.preset(preset)
            val resolved = SplitTreeLayout.resolve(root)
            val count = expectedCounts.getValue(preset)

            assertEquals(count, resolved.slots.size, "Preset $preset slot count")
            assertEquals(count - 1, resolved.dividers.size, "Preset $preset divider count")

            val expectedSlotIds = (0 until count).map { "slot_$it" }
            assertEquals(expectedSlotIds, resolved.slots.map { it.slotId }, "Preset $preset slot IDs")

            val totalArea = resolved.slots.sumOf { (it.rect.width * it.rect.height).toDouble() }
            assertEquals(1.0, totalArea, 1e-4, "Preset $preset total area")

            for (slot in resolved.slots) {
                assertTrue(slot.rect.left >= -1e-5f && slot.rect.right <= 1f + 1e-5f)
                assertTrue(slot.rect.top >= -1e-5f && slot.rect.bottom <= 1f + 1e-5f)
                assertTrue(slot.rect.width > 0f && slot.rect.height > 0f)
            }

            // Ensure pairwise non-overlapping
            for (i in resolved.slots.indices) {
                for (j in i + 1 until resolved.slots.size) {
                    val a = resolved.slots[i].rect
                    val b = resolved.slots[j].rect
                    val overlapX = minOf(a.right, b.right) - maxOf(a.left, b.left)
                    val overlapY = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
                    assertTrue(
                        overlapX <= 1e-5f || overlapY <= 1e-5f,
                        "Preset $preset slots $i and $j overlap",
                    )
                }
            }
        }
    }

    @Test
    fun `horizontal and vertical axes split top-bottom and left-right respectively`() {
        val hGrid = SplitTreeLayout.resolve(SplitTreeLayout.preset(TemplatePreset.H_DUO))
        assertEquals(0.5f, hGrid.slots[0].rect.bottom, 1e-5f)
        assertEquals(0.5f, hGrid.slots[1].rect.top, 1e-5f)
        assertEquals(0f, hGrid.dividers[0].startX, 1e-5f)
        assertEquals(1f, hGrid.dividers[0].endX, 1e-5f)
        assertEquals(0.5f, hGrid.dividers[0].startY, 1e-5f)
        assertEquals(50, hGrid.dividers[0].percent)

        val vGrid = SplitTreeLayout.resolve(SplitTreeLayout.preset(TemplatePreset.V_DUO))
        assertEquals(0.5f, vGrid.slots[0].rect.right, 1e-5f)
        assertEquals(0.5f, vGrid.slots[1].rect.left, 1e-5f)
        assertEquals(0.5f, vGrid.dividers[0].startX, 1e-5f)
        assertEquals(0f, vGrid.dividers[0].startY, 1e-5f)
        assertEquals(1f, vGrid.dividers[0].endY, 1e-5f)
    }

    @Test
    fun `updateRatio clamps to 0_15 to 0_85`() {
        val root = SplitTreeLayout.preset(TemplatePreset.H_DUO)
        val low = SplitTreeLayout.updateRatio(root, "split_0", 0.01f)
        assertEquals(0.15f, SplitTreeLayout.resolve(low).dividers.first().ratio, 1e-5f)

        val high = SplitTreeLayout.updateRatio(root, "split_0", 0.99f)
        assertEquals(0.85f, SplitTreeLayout.resolve(high).dividers.first().ratio, 1e-5f)

        val mid = SplitTreeLayout.updateRatio(root, "split_0", 0.62f)
        assertEquals(0.62f, SplitTreeLayout.resolve(mid).dividers.first().ratio, 1e-5f)
        assertEquals(62, SplitTreeLayout.resolve(mid).dividers.first().percent)
    }

    @Test
    fun `splitSlot adds unique slot and divider and removeSlot preserves at least one leaf`() {
        var root = SplitTreeLayout.preset(TemplatePreset.SINGLE)
        // Removing the only leaf is a no-op
        assertEquals(root, SplitTreeLayout.removeSlot(root, "slot_0"))

        root = SplitTreeLayout.splitSlot(root, "slot_0", SplitAxis.VERTICAL)
        var grid = SplitTreeLayout.resolve(root)
        assertEquals(2, grid.slots.size)
        assertEquals(setOf("slot_0", "slot_1"), grid.slots.map { it.slotId }.toSet())

        root = SplitTreeLayout.splitSlot(root, "slot_1", SplitAxis.HORIZONTAL)
        grid = SplitTreeLayout.resolve(root)
        assertEquals(3, grid.slots.size)
        assertEquals(3, grid.slots.map { it.slotId }.toSet().size)
        assertEquals(2, grid.dividers.map { it.nodeId }.toSet().size)

        // Remove slot_0 -> leaves 2 slots covering full area
        val afterRemove = SplitTreeLayout.removeSlot(root, "slot_0")
        val afterGrid = SplitTreeLayout.resolve(afterRemove)
        assertEquals(2, afterGrid.slots.size)
        val area = afterGrid.slots.sumOf { (it.rect.width * it.rect.height).toDouble() }
        assertTrue(abs(1.0 - area) < 1e-4)

        // Remove again down to 1 leaf, then attempt to remove last leaf
        val lastTwoIds = afterGrid.slots.map { it.slotId }
        val single = SplitTreeLayout.removeSlot(afterRemove, lastTwoIds[0])
        assertTrue(single is SplitNode.Leaf)
        assertEquals(single, SplitTreeLayout.removeSlot(single, lastTwoIds[1]))
    }

    @Test
    fun `NormRect computed properties are accurate`() {
        val r = NormRect(0.2f, 0.1f, 0.8f, 0.9f)
        assertEquals(0.6f, r.width, 1e-5f)
        assertEquals(0.8f, r.height, 1e-5f)
        assertEquals(0.5f, r.centerX, 1e-5f)
        assertEquals(0.5f, r.centerY, 1e-5f)
    }
}
