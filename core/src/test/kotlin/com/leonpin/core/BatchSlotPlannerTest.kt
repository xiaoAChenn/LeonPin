package com.leonpin.core

import com.leonpin.core.layout.BatchSlotPlanner
import com.leonpin.core.layout.SplitTreeLayout
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.SlotMedia
import com.leonpin.core.model.TemplatePreset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BatchSlotPlannerTest {

    @Test
    fun `empty canvas multi-select auto matches template for 2 to 9 items`() {
        val emptyDoc = CanvasDocument(template = TemplatePreset.QUAD)

        val plan2 = BatchSlotPlanner.planSlotFill(emptyDoc, selectedCount = 2, startSlotId = "slot_0")
        assertEquals(TemplatePreset.H_DUO, plan2.template)
        assertEquals(listOf("slot_0", "slot_1"), plan2.targetSlotIds)
        assertEquals(0, plan2.skippedCount)

        val plan3 = BatchSlotPlanner.planSlotFill(emptyDoc, selectedCount = 3, startSlotId = null)
        assertEquals(TemplatePreset.TRIPLE_TOP, plan3.template)
        assertEquals(3, plan3.targetSlotIds.size)

        val plan5 = BatchSlotPlanner.planSlotFill(emptyDoc, selectedCount = 5, startSlotId = null)
        assertEquals(TemplatePreset.FIVE_GRID, plan5.template)
        assertEquals(5, plan5.targetSlotIds.size)

        val plan7 = BatchSlotPlanner.planSlotFill(emptyDoc, selectedCount = 7, startSlotId = null)
        assertEquals(TemplatePreset.NINE_GRID, plan7.template)
        assertEquals(7, plan7.targetSlotIds.size)
        assertEquals(0, plan7.skippedCount)

        val plan11 = BatchSlotPlanner.planSlotFill(emptyDoc, selectedCount = 11, startSlotId = null)
        assertEquals(TemplatePreset.NINE_GRID, plan11.template)
        assertEquals(9, plan11.targetSlotIds.size)
        assertEquals(2, plan11.skippedCount)
    }

    @Test
    fun `non-empty canvas keeps current template and fills empty slots first from start slot`() {
        val doc = CanvasDocument(
            template = TemplatePreset.QUAD,
            splitRoot = SplitTreeLayout.preset(TemplatePreset.QUAD),
            slotMedia = mapOf(
                "slot_0" to SlotMedia(assetId = "a0"),
                "slot_2" to SlotMedia(assetId = "a2"),
            ),
        )

        val plan = BatchSlotPlanner.planSlotFill(
            doc = doc,
            selectedCount = 2,
            startSlotId = "slot_1",
        )

        assertEquals(TemplatePreset.QUAD, plan.template)
        assertEquals(listOf("slot_1", "slot_3"), plan.targetSlotIds)
        assertEquals(0, plan.skippedCount)
        assertFalse(plan.replacedAllSlots)
    }

    @Test
    fun `external share switches template to match shared count and replaces slots`() {
        val existing = CanvasDocument(
            template = TemplatePreset.QUAD,
            slotMedia = mapOf("slot_0" to SlotMedia(assetId = "old")),
        )

        val singleShare = BatchSlotPlanner.planSlotFill(
            doc = existing,
            selectedCount = 1,
            startSlotId = null,
            isExternalShare = true,
        )
        assertEquals(TemplatePreset.SINGLE, singleShare.template)
        assertEquals(listOf("slot_0"), singleShare.targetSlotIds)
        assertTrue(singleShare.replacedAllSlots)

        val tripleShare = BatchSlotPlanner.planSlotFill(
            doc = existing,
            selectedCount = 3,
            startSlotId = null,
            isExternalShare = true,
        )
        assertEquals(TemplatePreset.TRIPLE_TOP, tripleShare.template)
        assertEquals(listOf("slot_0", "slot_1", "slot_2"), tripleShare.targetSlotIds)
        assertTrue(tripleShare.replacedAllSlots)
    }

    @Test
    fun `dynamic quota caps at 4 and reports downgraded items cleanly`() {
        val result = BatchSlotPlanner.allocateDynamicQuota(
            isDynamicCandidates = listOf(true, false, true, true, true, true),
            keepLiveEnabled = true,
            existingDynamicCount = 1,
            replacingDynamicCount = 0,
        )
        assertEquals(listOf(true, false, true, true, false, false), result.keepDynamicFlags)
        assertEquals(2, result.downgradedCount)

        val disabled = BatchSlotPlanner.allocateDynamicQuota(
            isDynamicCandidates = listOf(true, true, true),
            keepLiveEnabled = false,
            existingDynamicCount = 0,
        )
        assertEquals(listOf(false, false, false), disabled.keepDynamicFlags)
        assertEquals(0, disabled.downgradedCount)
    }
}
