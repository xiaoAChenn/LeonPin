package com.leonpin.core.layout

import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.SplitNode
import com.leonpin.core.model.TemplatePreset
import kotlin.math.roundToInt

data class NormRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

data class SlotRect(
    val slotId: String,
    val rect: NormRect,
)

data class DividerHandle(
    val nodeId: String,
    val axis: SplitAxis,
    val ratio: Float,
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float,
    val parentRect: NormRect,
) {
    val percent: Int get() = (ratio * 100f).roundToInt()
}

data class ResolvedGrid(
    val slots: List<SlotRect>,
    val dividers: List<DividerHandle>,
)

object SplitTreeLayout {
    const val MIN_RATIO = 0.15f
    const val MAX_RATIO = 0.85f

    fun preset(preset: TemplatePreset): SplitNode = when (preset) {
        TemplatePreset.SINGLE -> leaf(0)

        TemplatePreset.H_DUO -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 0.5f,
            first = leaf(0),
            second = leaf(1),
        )

        TemplatePreset.V_DUO -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.VERTICAL,
            ratio = 0.5f,
            first = leaf(0),
            second = leaf(1),
        )

        TemplatePreset.TRIPLE_TOP -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 0.5f,
            first = leaf(0),
            second = SplitNode.Split(
                id = "split_1",
                axis = SplitAxis.VERTICAL,
                ratio = 0.5f,
                first = leaf(1),
                second = leaf(2),
            ),
        )

        TemplatePreset.QUAD -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 0.5f,
            first = SplitNode.Split(
                id = "split_1",
                axis = SplitAxis.VERTICAL,
                ratio = 0.5f,
                first = leaf(0),
                second = leaf(1),
            ),
            second = SplitNode.Split(
                id = "split_2",
                axis = SplitAxis.VERTICAL,
                ratio = 0.5f,
                first = leaf(2),
                second = leaf(3),
            ),
        )

        TemplatePreset.FIVE_GRID -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 0.48f,
            first = SplitNode.Split(
                id = "split_1",
                axis = SplitAxis.VERTICAL,
                ratio = 0.5f,
                first = leaf(0),
                second = leaf(1),
            ),
            second = SplitNode.Split(
                id = "split_2",
                axis = SplitAxis.VERTICAL,
                ratio = 1f / 3f,
                first = leaf(2),
                second = SplitNode.Split(
                    id = "split_3",
                    axis = SplitAxis.VERTICAL,
                    ratio = 0.5f,
                    first = leaf(3),
                    second = leaf(4),
                ),
            ),
        )

        TemplatePreset.WIDE -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 1f / 3f,
            first = leaf(0),
            second = SplitNode.Split(
                id = "split_1",
                axis = SplitAxis.HORIZONTAL,
                ratio = 0.5f,
                first = leaf(1),
                second = leaf(2),
            ),
        )

        TemplatePreset.FILMSTRIP -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 0.5f,
            first = SplitNode.Split(
                id = "split_1",
                axis = SplitAxis.HORIZONTAL,
                ratio = 0.5f,
                first = leaf(0),
                second = leaf(1),
            ),
            second = SplitNode.Split(
                id = "split_2",
                axis = SplitAxis.HORIZONTAL,
                ratio = 0.5f,
                first = leaf(2),
                second = leaf(3),
            ),
        )

        TemplatePreset.NINE_GRID -> SplitNode.Split(
            id = "split_0",
            axis = SplitAxis.HORIZONTAL,
            ratio = 1f / 3f,
            first = rowOfThree("split_1", "split_2", 0),
            second = SplitNode.Split(
                id = "split_3",
                axis = SplitAxis.HORIZONTAL,
                ratio = 0.5f,
                first = rowOfThree("split_4", "split_5", 3),
                second = rowOfThree("split_6", "split_7", 6),
            ),
        )
    }

    fun resolve(root: SplitNode): ResolvedGrid {
        val slots = mutableListOf<SlotRect>()
        val dividers = mutableListOf<DividerHandle>()
        resolveNode(root, NormRect(0f, 0f, 1f, 1f), slots, dividers)
        return ResolvedGrid(slots = slots, dividers = dividers)
    }

    fun updateRatio(root: SplitNode, nodeId: String, newRatio: Float): SplitNode {
        val clamped = newRatio.coerceIn(MIN_RATIO, MAX_RATIO)
        return updateRatioInternal(root, nodeId, clamped)
    }

    fun splitSlot(root: SplitNode, slotId: String, axis: SplitAxis): SplitNode {
        val ids = collectIds(root)
        if (slotId !in ids.slotIds) return root

        val newSlotId = nextUniqueId("slot_", ids.slotIds)
        val newSplitId = nextUniqueId("split_", ids.nodeIds)
        val newLeafId = nextUniqueId("leaf_", ids.nodeIds + newSplitId)

        return replaceLeaf(root, slotId) { targetLeaf ->
            SplitNode.Split(
                id = newSplitId,
                axis = axis,
                ratio = 0.5f,
                first = targetLeaf,
                second = SplitNode.Leaf(id = newLeafId, slotId = newSlotId),
            )
        }
    }

    fun removeSlot(root: SplitNode, slotId: String): SplitNode = when (root) {
        is SplitNode.Leaf -> root
        is SplitNode.Split -> removeSlotFromSplit(root, slotId)
    }

    private fun leaf(index: Int): SplitNode.Leaf =
        SplitNode.Leaf(id = "leaf_$index", slotId = "slot_$index")

    private fun rowOfThree(splitA: String, splitB: String, startSlot: Int): SplitNode.Split =
        SplitNode.Split(
            id = splitA,
            axis = SplitAxis.VERTICAL,
            ratio = 1f / 3f,
            first = leaf(startSlot),
            second = SplitNode.Split(
                id = splitB,
                axis = SplitAxis.VERTICAL,
                ratio = 0.5f,
                first = leaf(startSlot + 1),
                second = leaf(startSlot + 2),
            ),
        )

    private fun resolveNode(
        node: SplitNode,
        rect: NormRect,
        slots: MutableList<SlotRect>,
        dividers: MutableList<DividerHandle>,
    ) {
        when (node) {
            is SplitNode.Leaf -> {
                slots.add(SlotRect(slotId = node.slotId, rect = rect))
            }

            is SplitNode.Split -> {
                val r = node.ratio.coerceIn(MIN_RATIO, MAX_RATIO)
                val firstRect: NormRect
                val secondRect: NormRect
                val handle: DividerHandle

                when (node.axis) {
                    SplitAxis.HORIZONTAL -> {
                        val splitY = rect.top + rect.height * r
                        firstRect = NormRect(rect.left, rect.top, rect.right, splitY)
                        secondRect = NormRect(rect.left, splitY, rect.right, rect.bottom)
                        handle = DividerHandle(
                            nodeId = node.id,
                            axis = node.axis,
                            ratio = r,
                            startX = rect.left,
                            startY = splitY,
                            endX = rect.right,
                            endY = splitY,
                            parentRect = rect,
                        )
                    }

                    SplitAxis.VERTICAL -> {
                        val splitX = rect.left + rect.width * r
                        firstRect = NormRect(rect.left, rect.top, splitX, rect.bottom)
                        secondRect = NormRect(splitX, rect.top, rect.right, rect.bottom)
                        handle = DividerHandle(
                            nodeId = node.id,
                            axis = node.axis,
                            ratio = r,
                            startX = splitX,
                            startY = rect.top,
                            endX = splitX,
                            endY = rect.bottom,
                            parentRect = rect,
                        )
                    }
                }

                dividers.add(handle)
                resolveNode(node.first, firstRect, slots, dividers)
                resolveNode(node.second, secondRect, slots, dividers)
            }
        }
    }

    private fun updateRatioInternal(node: SplitNode, nodeId: String, ratio: Float): SplitNode =
        when (node) {
            is SplitNode.Leaf -> node
            is SplitNode.Split -> {
                if (node.id == nodeId) {
                    node.copy(ratio = ratio)
                } else {
                    val newFirst = updateRatioInternal(node.first, nodeId, ratio)
                    val newSecond = updateRatioInternal(node.second, nodeId, ratio)
                    if (newFirst === node.first && newSecond === node.second) {
                        node
                    } else {
                        node.copy(first = newFirst, second = newSecond)
                    }
                }
            }
        }

    private fun replaceLeaf(
        node: SplitNode,
        slotId: String,
        transform: (SplitNode.Leaf) -> SplitNode,
    ): SplitNode = when (node) {
        is SplitNode.Leaf -> if (node.slotId == slotId) transform(node) else node
        is SplitNode.Split -> {
            val newFirst = replaceLeaf(node.first, slotId, transform)
            val newSecond = replaceLeaf(node.second, slotId, transform)
            if (newFirst === node.first && newSecond === node.second) {
                node
            } else {
                node.copy(first = newFirst, second = newSecond)
            }
        }
    }

    private fun removeSlotFromSplit(node: SplitNode.Split, slotId: String): SplitNode {
        if (node.first is SplitNode.Leaf && node.first.slotId == slotId) {
            return node.second
        }
        if (node.second is SplitNode.Leaf && node.second.slotId == slotId) {
            return node.first
        }
        val newFirst = if (node.first is SplitNode.Split) {
            removeSlotFromSplit(node.first, slotId)
        } else {
            node.first
        }
        if (newFirst !== node.first) {
            return node.copy(first = newFirst)
        }
        val newSecond = if (node.second is SplitNode.Split) {
            removeSlotFromSplit(node.second, slotId)
        } else {
            node.second
        }
        return if (newSecond !== node.second) {
            node.copy(second = newSecond)
        } else {
            node
        }
    }

    private class IdBag(
        val nodeIds: MutableSet<String> = HashSet(),
        val slotIds: MutableSet<String> = HashSet(),
    )

    private fun collectIds(root: SplitNode): IdBag {
        val bag = IdBag()
        fun visit(node: SplitNode) {
            bag.nodeIds.add(node.id)
            when (node) {
                is SplitNode.Leaf -> bag.slotIds.add(node.slotId)
                is SplitNode.Split -> {
                    visit(node.first)
                    visit(node.second)
                }
            }
        }
        visit(root)
        return bag
    }

    private fun nextUniqueId(prefix: String, existing: Set<String>): String {
        var maxIdx = -1
        for (id in existing) {
            if (id.startsWith(prefix)) {
                val n = id.substring(prefix.length).toIntOrNull()
                if (n != null && n > maxIdx) {
                    maxIdx = n
                }
            }
        }
        var candidate = maxIdx + 1
        while ("$prefix$candidate" in existing) {
            candidate++
        }
        return "$prefix$candidate"
    }
}
