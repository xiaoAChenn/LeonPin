package com.leonpin.core.layout

import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.MAX_DYNAMIC_LAYERS
import com.leonpin.core.model.SplitNode
import com.leonpin.core.model.TemplatePreset

const val MAX_BATCH_SLOTS = 9

data class BatchFillPlan(
    val template: TemplatePreset,
    val splitRoot: SplitNode,
    val targetSlotIds: List<String>,
    val skippedCount: Int,
    val replacedAllSlots: Boolean,
)

data class DynamicQuotaPlan(
    val keepDynamicFlags: List<Boolean>,
    val downgradedCount: Int,
)

object BatchSlotPlanner {

    fun recommendedTemplateForCount(
        count: Int,
        fallback: TemplatePreset,
    ): TemplatePreset = when {
        count <= 1 -> fallback
        count == 2 -> TemplatePreset.H_DUO
        count == 3 -> TemplatePreset.TRIPLE_TOP
        count == 4 -> TemplatePreset.QUAD
        count == 5 -> TemplatePreset.FIVE_GRID
        else -> TemplatePreset.NINE_GRID
    }

    fun planSlotFill(
        doc: CanvasDocument,
        selectedCount: Int,
        startSlotId: String?,
        isExternalShare: Boolean = false,
    ): BatchFillPlan {
        if (selectedCount <= 0) {
            return BatchFillPlan(
                template = doc.template,
                splitRoot = doc.splitRoot,
                targetSlotIds = emptyList(),
                skippedCount = 0,
                replacedAllSlots = false,
            )
        }

        val autoMatchTemplate = isExternalShare || (doc.slotMedia.isEmpty() && selectedCount > 1)
        if (autoMatchTemplate) {
            val capped = selectedCount.coerceAtMost(MAX_BATCH_SLOTS)
            val targetTemplate = if (isExternalShare && capped == 1) {
                TemplatePreset.SINGLE
            } else {
                recommendedTemplateForCount(capped, doc.template)
            }
            val newRoot = if (!isExternalShare && targetTemplate == doc.template) {
                doc.splitRoot
            } else {
                SplitTreeLayout.preset(targetTemplate)
            }
            val slotIds = SplitTreeLayout.resolve(newRoot).slots.map { it.slotId }
            val takeCount = minOf(capped, slotIds.size)
            return BatchFillPlan(
                template = targetTemplate,
                splitRoot = newRoot,
                targetSlotIds = slotIds.take(takeCount),
                skippedCount = (selectedCount - takeCount).coerceAtLeast(0),
                replacedAllSlots = isExternalShare,
            )
        }

        val allSlotIds = SplitTreeLayout.resolve(doc.splitRoot).slots.map { it.slotId }
        if (allSlotIds.isEmpty()) {
            return BatchFillPlan(
                template = doc.template,
                splitRoot = doc.splitRoot,
                targetSlotIds = emptyList(),
                skippedCount = selectedCount,
                replacedAllSlots = false,
            )
        }

        val startIndex = startSlotId?.let { allSlotIds.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        val rotated = allSlotIds.drop(startIndex) + allSlotIds.take(startIndex)

        val orderedTargets = buildList {
            if (startSlotId != null && startSlotId in allSlotIds) {
                add(startSlotId)
                val rest = rotated.drop(1)
                addAll(rest.filter { !doc.slotMedia.containsKey(it) })
                addAll(rest.filter { doc.slotMedia.containsKey(it) })
            } else {
                addAll(rotated.filter { !doc.slotMedia.containsKey(it) })
                addAll(rotated.filter { doc.slotMedia.containsKey(it) })
            }
        }

        val takeCount = minOf(selectedCount, orderedTargets.size)
        return BatchFillPlan(
            template = doc.template,
            splitRoot = doc.splitRoot,
            targetSlotIds = orderedTargets.take(takeCount),
            skippedCount = (selectedCount - takeCount).coerceAtLeast(0),
            replacedAllSlots = false,
        )
    }

    fun allocateDynamicQuota(
        isDynamicCandidates: List<Boolean>,
        keepLiveEnabled: Boolean,
        existingDynamicCount: Int,
        replacingDynamicCount: Int = 0,
    ): DynamicQuotaPlan {
        if (!keepLiveEnabled) {
            return DynamicQuotaPlan(
                keepDynamicFlags = List(isDynamicCandidates.size) { false },
                downgradedCount = 0,
            )
        }

        val effectiveExisting = (existingDynamicCount - replacingDynamicCount).coerceAtLeast(0)
        var remaining = (MAX_DYNAMIC_LAYERS - effectiveExisting).coerceAtLeast(0)
        var downgraded = 0
        val flags = ArrayList<Boolean>(isDynamicCandidates.size)

        for (candidate in isDynamicCandidates) {
            if (candidate && remaining > 0) {
                flags.add(true)
                remaining -= 1
            } else {
                if (candidate) downgraded += 1
                flags.add(false)
            }
        }

        return DynamicQuotaPlan(
            keepDynamicFlags = flags,
            downgradedCount = downgraded,
        )
    }
}
