package com.leonpin.core.layout

import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.MAX_DYNAMIC_LAYERS
import com.leonpin.core.model.WallItem
import com.leonpin.core.model.WallLayoutType
import com.leonpin.core.model.WallSortMode
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class WallCellRect(
    val itemId: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
}

object WallLayoutEngine {

    const val MAX_WALL_ITEMS = 128
    const val MAX_WALL_LIVE_ITEMS = MAX_DYNAMIC_LAYERS

    fun sortItems(
        items: List<WallItem>,
        mode: WallSortMode,
        randomSeed: Int = 0,
    ): List<WallItem> {
        if (items.size <= 1) return items
        return when (mode) {
            WallSortMode.DEFAULT -> items
            WallSortMode.LUMINANCE -> items.sortedByDescending { it.luminance }
            WallSortMode.HUE -> items.sortedWith(
                compareBy<WallItem>(
                    // Put low-saturation monochrome/gray photos cleanly at the tail
                    { if (it.saturation < 0.14f) 1 else 0 },
                    { if (it.saturation < 0.14f) (1f - it.luminance) else (it.hue / 360f) },
                    { -it.luminance },
                ),
            )
            WallSortMode.TIME -> items.sortedByDescending { it.dateTakenMs }
            WallSortMode.RANDOM -> items.sortedBy { deterministicHash(it.id.hashCode() xor (randomSeed * 1664525 + 1013904223)) }
        }
    }

    fun resolve(
        items: List<WallItem>,
        layout: WallLayoutType,
        aspect: CanvasAspect,
        densityDelta: Int = 0,
    ): List<WallCellRect> {
        if (items.isEmpty()) return emptyList()
        if (items.size == 1) {
            return listOf(WallCellRect(items.first().id, 0f, 0f, 1f, 1f))
        }
        val canvasAspect = (aspect.ratioWidth / aspect.ratioHeight).coerceIn(0.4f, 2.5f)
        val delta = densityDelta.coerceIn(-2, 2)

        return when (layout) {
            WallLayoutType.UNIFORM -> resolveUniform(items, canvasAspect, delta)
            WallLayoutType.ADAPTIVE -> resolveAdaptiveRows(items, canvasAspect, delta)
            WallLayoutType.HERO -> resolveHero(items, canvasAspect, delta)
            WallLayoutType.MASONRY -> resolveMasonry(items, canvasAspect, delta)
            WallLayoutType.FILMSTRIP -> resolveFilmstrip(items, canvasAspect, delta)
        }
    }

    private fun resolveUniform(
        items: List<WallItem>,
        canvasAspect: Float,
        delta: Int,
    ): List<WallCellRect> {
        val n = items.size
        val baseCols = sqrt(n * canvasAspect).roundToInt().coerceAtLeast(1)
        val cols = (baseCols + delta).coerceIn(1, min(n, 16))
        val rows = ceil(n.toDouble() / cols.toDouble()).toInt().coerceAtLeast(1)
        val rowH = 1f / rows.toFloat()

        val out = ArrayList<WallCellRect>(n)
        for (r in 0 until rows) {
            val start = r * cols
            val end = min(start + cols, n)
            val rowCount = end - start
            val cellW = 1f / rowCount.toFloat()
            val top = r * rowH
            val bottom = if (r == rows - 1) 1f else (r + 1) * rowH
            for (c in 0 until rowCount) {
                val left = c * cellW
                val right = if (c == rowCount - 1) 1f else (c + 1) * cellW
                out.add(WallCellRect(items[start + c].id, left, top, right, bottom))
            }
        }
        return out
    }

    private fun resolveAdaptiveRows(
        items: List<WallItem>,
        canvasAspect: Float,
        delta: Int,
    ): List<WallCellRect> {
        val n = items.size
        val avgAspect = items.map { it.aspectRatio.coerceIn(0.55f, 1.9f) }.average().toFloat()
        val idealCols = sqrt((n * canvasAspect / avgAspect).toDouble()).roundToInt().coerceAtLeast(1)
        val targetCols = (idealCols + delta).coerceIn(1, min(n, 16))
        val targetRowAspectSum = targetCols * avgAspect

        val rows = ArrayList<MutableList<WallItem>>()
        var curRow = ArrayList<WallItem>()
        var curSum = 0f
        for (item in items) {
            val ar = item.aspectRatio.coerceIn(0.55f, 1.9f)
            if (curRow.isNotEmpty() && curSum + ar > targetRowAspectSum * 1.12f) {
                rows.add(curRow)
                curRow = ArrayList()
                curSum = 0f
            }
            curRow.add(item)
            curSum += ar
        }
        if (curRow.isNotEmpty()) rows.add(curRow)

        // Height of each row proportional to 1 / sum(aspectRatios) so aspect ratios stay balanced
        val weights = rows.map { row ->
            val sumAr = row.sumOf { it.aspectRatio.coerceIn(0.55f, 1.9f).toDouble() }.toFloat().coerceAtLeast(0.5f)
            1f / sumAr
        }
        val totalW = weights.sum().coerceAtLeast(0.001f)
        val out = ArrayList<WallCellRect>(n)
        var y = 0f
        rows.forEachIndexed { rIdx, row ->
            val h = if (rIdx == rows.lastIndex) (1f - y).coerceAtLeast(0.001f) else weights[rIdx] / totalW
            val sumAr = row.sumOf { it.aspectRatio.coerceIn(0.55f, 1.9f).toDouble() }.toFloat().coerceAtLeast(0.5f)
            var x = 0f
            row.forEachIndexed { cIdx, item ->
                val ar = item.aspectRatio.coerceIn(0.55f, 1.9f)
                val w = if (cIdx == row.lastIndex) (1f - x).coerceAtLeast(0.001f) else ar / sumAr
                out.add(WallCellRect(item.id, x, y, (x + w).coerceAtMost(1f), (y + h).coerceAtMost(1f)))
                x += w
            }
            y += h
        }
        return out
    }

    private fun resolveHero(
        items: List<WallItem>,
        canvasAspect: Float,
        delta: Int,
    ): List<WallCellRect> {
        val heroHeight = when {
            items.size <= 5 -> 0.54f
            items.size <= 20 -> 0.48f
            else -> 0.44f
        }
        val out = ArrayList<WallCellRect>(items.size)
        out.add(WallCellRect(items.first().id, 0f, 0f, 1f, heroHeight))
        val rest = items.drop(1)
        val subHeight = 1f - heroHeight
        val subAspect = canvasAspect / subHeight.coerceAtLeast(0.1f)
        val subRects = resolveUniform(rest, subAspect, delta)
        for (r in subRects) {
            out.add(
                WallCellRect(
                    itemId = r.itemId,
                    left = r.left,
                    top = heroHeight + r.top * subHeight,
                    right = r.right,
                    bottom = heroHeight + r.bottom * subHeight,
                ),
            )
        }
        return out
    }

    private fun resolveMasonry(
        items: List<WallItem>,
        canvasAspect: Float,
        delta: Int,
    ): List<WallCellRect> {
        val n = items.size
        val baseCols = sqrt(n * canvasAspect).roundToInt().coerceAtLeast(2)
        val cols = (baseCols + delta).coerceIn(2, min(n, 14))
        val colWidth = 1f / cols.toFloat()

        val colHeights = FloatArray(cols)
        val colBuckets = Array(cols) { ArrayList<Pair<WallItem, Float>>() }

        for (item in items) {
            var bestCol = 0
            for (c in 1 until cols) {
                if (colHeights[c] < colHeights[bestCol]) bestCol = c
            }
            val ar = item.aspectRatio.coerceIn(0.62f, 1.65f)
            val relH = 1f / ar
            colBuckets[bestCol].add(item to relH)
            colHeights[bestCol] += relH
        }

        // Normalize each column independently to full 0..1 height so there are no jagged blank gaps at the bottom
        val out = ArrayList<WallCellRect>(n)
        for (c in 0 until cols) {
            val bucket = colBuckets[c]
            if (bucket.isEmpty()) continue
            val totalH = colHeights[c].coerceAtLeast(0.001f)
            val left = c * colWidth
            val right = if (c == cols - 1) 1f else (c + 1) * colWidth
            var y = 0f
            bucket.forEachIndexed { idx, (item, relH) ->
                val h = if (idx == bucket.lastIndex) (1f - y).coerceAtLeast(0.001f) else relH / totalH
                out.add(WallCellRect(item.id, left, y, right, (y + h).coerceAtMost(1f)))
                y += h
            }
        }
        return out
    }

    private fun resolveFilmstrip(
        items: List<WallItem>,
        canvasAspect: Float,
        delta: Int,
    ): List<WallCellRect> {
        // Horizontal wide cinema rows (fewer cols per row than uniform -> wider landscape cells)
        val n = items.size
        val baseCols = (sqrt(n * canvasAspect * 0.65f)).roundToInt().coerceAtLeast(2)
        val cols = (baseCols + delta).coerceIn(1, min(n, 10))
        val rows = ceil(n.toDouble() / cols.toDouble()).toInt().coerceAtLeast(1)
        val rowH = 1f / rows.toFloat()

        val out = ArrayList<WallCellRect>(n)
        for (r in 0 until rows) {
            val start = r * cols
            val end = min(start + cols, n)
            val count = end - start
            val cellW = 1f / count.toFloat()
            val top = r * rowH
            val bottom = if (r == rows - 1) 1f else (r + 1) * rowH
            for (c in 0 until count) {
                val left = c * cellW
                val right = if (c == count - 1) 1f else (c + 1) * cellW
                out.add(WallCellRect(items[start + c].id, left, top, right, bottom))
            }
        }
        return out
    }

    private fun deterministicHash(x: Int): Int {
        var v = x
        v = ((v ushr 16) xor v) * 0x45d9f3b
        v = ((v ushr 16) xor v) * 0x45d9f3b
        return (v ushr 16) xor v
    }
}
