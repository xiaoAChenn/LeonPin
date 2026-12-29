package com.leonpin.app.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import com.leonpin.app.media.AssetStore
import com.leonpin.app.media.AssetStoreMath
import com.leonpin.core.layout.DividerHandle
import com.leonpin.core.layout.SplitTreeLayout
import com.leonpin.core.layout.WallCellRect
import com.leonpin.core.layout.WallLayoutEngine
import com.leonpin.core.model.AsciiStyle
import com.leonpin.core.model.BackgroundPhotoFilter
import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.DiffuseMotionPreset
import com.leonpin.core.model.ExifWatermarkConfig
import com.leonpin.core.model.FalseColorPreset
import com.leonpin.core.model.PaperBackground
import com.leonpin.core.model.PhotoCardLayer
import com.leonpin.core.model.PhotoCardStyle
import com.leonpin.core.model.PhotoFillLayout
import com.leonpin.core.model.SeamStyle
import com.leonpin.core.model.SlotMedia
import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.SplitNode
import com.leonpin.core.model.StickerBorderStyle
import com.leonpin.core.model.StickerEffectType
import com.leonpin.core.model.TextAlignMode
import com.leonpin.core.model.TextFillMode
import com.leonpin.core.model.TextFontStyle
import com.leonpin.core.model.TextLayer
import com.leonpin.core.model.TextPathMode
import com.leonpin.core.model.TextVisualStyle
import com.leonpin.core.model.WallItem
import com.leonpin.core.model.WallLayoutType
import com.leonpin.core.model.WallModeConfig
import com.leonpin.core.model.WallSeamStyle
import com.leonpin.core.model.WallSortMode
import com.leonpin.core.model.WatermarkStyle
import com.leonpin.core.render.FalseColorLut
import com.leonpin.core.render.LiveFrameResolver
import com.leonpin.core.text.TextAnimationEvaluator
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class CanvasCompositor {

    internal class RenderScratch {
        val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val dotPaperPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    }

    private data class StaticBackdropKey(
        val cacheGen: Long,
        val width: Int,
        val height: Int,
        val isExport: Boolean,
        val aspect: CanvasAspect,
        val background: PaperBackground,
        val seam: SeamStyle,
        val splitRoot: SplitNode?,
        val staticSlotMedia: Map<String, SlotMedia>?,
        val hasDynamicSlots: Boolean,
        val wallEnabled: Boolean,
        val wallLayout: WallLayoutType?,
        val wallSeam: WallSeamStyle?,
        val wallSort: WallSortMode?,
        val wallDensityDelta: Int,
        val wallRandomSeed: Int,
        val wallItems: List<WallItem>?,
        val filter: BackgroundPhotoFilter,
        val filterIntensityBucket: Int,
        val falseColorPreset: FalseColorPreset,
        val diffuseMotion: DiffuseMotionPreset,
        val preserveTransparency: Boolean,
        val vignetteBucket: Int,
        val staticOnlyForDynamicFilter: Boolean,
    )

    private class BackdropSlot {
        var key: StaticBackdropKey? = null
        var bitmap: Bitmap? = null
    }

    private data class WallLayoutKey(
        val items: List<WallItem>,
        val sort: WallSortMode,
        val randomSeed: Int,
        val layout: WallLayoutType,
        val aspect: CanvasAspect,
        val densityDelta: Int,
    )

    private data class ResolvedWallLayout(
        val key: WallLayoutKey,
        val itemCount: Int,
        val staticCells: List<Pair<WallCellRect, WallItem>>,
        val dynamicCells: List<Pair<WallCellRect, WallItem>>,
    )

    private data class WallMetrics(
        val gridBounds: RectF,
        val halfGap: Float,
        val radiusF: Float,
        val matteInt: Int?,
    )

    private enum class SlotRenderMode {
        ALL,
        STATIC_ONLY,
        DYNAMIC_ONLY,
    }

    private val effectBitmapCache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private val previewBackdropSlot = BackdropSlot()
    private val exportBackdropSlot = BackdropSlot()
    private val backdropCacheGen = AtomicLong(0L)

    private val wallLayoutLock = Any()
    private var cachedWallLayout: ResolvedWallLayout? = null

    private val dotPaperShaderCache = LruCache<Long, BitmapShader>(2)
    private val checkerShaderCache = LruCache<Int, BitmapShader>(2)

    private val scratchLocal = ThreadLocal.withInitial { RenderScratch() }

    internal fun scratchForCurrentThread(): RenderScratch = scratchLocal.get()!!

    private val bitmapPaint: Paint get() = scratchForCurrentThread().bitmapPaint
    private val solidPaint: Paint get() = scratchForCurrentThread().solidPaint
    private val strokePaint: Paint get() = scratchForCurrentThread().strokePaint

    fun invalidateAssetCache() {
        backdropCacheGen.incrementAndGet()
        effectBitmapCache.evictAll()
        synchronized(previewBackdropSlot) {
            previewBackdropSlot.key = null
            previewBackdropSlot.bitmap = null
        }
        synchronized(exportBackdropSlot) {
            exportBackdropSlot.key = null
            exportBackdropSlot.bitmap = null
        }
    }

    fun renderFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        totalFrames: Int,
        isExport: Boolean = false,
        preserveTransparency: Boolean = false,
    ) {
        val allowBackdropCache = if (isExport) {
            totalFrames > 1
        } else {
            max(width, height) > 320
        }
        renderFrameInternal(
            canvas = canvas,
            width = width,
            height = height,
            doc = doc,
            assetStore = assetStore,
            frameIndex = frameIndex,
            totalFrames = totalFrames,
            isExport = isExport,
            allowBackdropCache = allowBackdropCache,
            preserveTransparency = preserveTransparency,
        )
    }

    private fun renderFrameInternal(
        canvas: Canvas,
        width: Int,
        height: Int,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        totalFrames: Int,
        isExport: Boolean,
        allowBackdropCache: Boolean,
        preserveTransparency: Boolean = false,
    ) {
        if (width <= 0 || height <= 0) return
        val wf = width.toFloat()
        val hf = height.toFloat()
        val minDim = min(wf, hf)

        val progress = if (totalFrames <= 1) {
            0f
        } else {
            val wrapped = AssetStoreMath.wrapFrameIndex(frameIndex, totalFrames)
            wrapped.toFloat() / totalFrames.toFloat()
        }

        // 1~3b. Paper background + Grid/Wall + Seams + optional Background Filter + Vignette
        val activeFilter = doc.effectiveBackgroundFilter()
        val filterAmount = doc.effectiveBackgroundFilterIntensity()
        val hasFilter = activeFilter != BackgroundPhotoFilter.NONE && filterAmount > 0.01f
        val vignetteAmount = doc.vignetteIntensity.coerceIn(0f, 1f)
        val hasVignette = vignetteAmount > 0.01f
        val hasDiffuseMotion = doc.diffuseMotion != DiffuseMotionPreset.NONE
        val effectiveAllowCache = allowBackdropCache && !hasDiffuseMotion

        val resolvedWall = if (doc.wallMode.enabled) resolveWallLayoutCached(doc) else null
        val hasDynamicBg = hasDiffuseMotion || if (doc.wallMode.enabled) {
            resolvedWall != null && resolvedWall.dynamicCells.isNotEmpty()
        } else {
            doc.slotMedia.values.any { it.isDynamic }
        }

        var vignetteBaked = false
        if (hasFilter) {
            if (!hasDynamicBg && effectiveAllowCache) {
                val (smallW, smallH) = computeFilteredBgDimensions(width, height, activeFilter, isExport)
                val key = buildStaticBackdropKey(
                    width = smallW,
                    height = smallH,
                    doc = doc,
                    isExport = isExport,
                    preserveTransparency = preserveTransparency,
                    hasDynamicSlots = false,
                    filter = activeFilter,
                    filterAmount = filterAmount,
                    vignetteAmount = vignetteAmount,
                    bakeVignette = hasVignette,
                    staticOnlyForDynamicFilter = false,
                )
                drawOrBakeStaticBackdrop(
                    targetCanvas = canvas,
                    destRect = RectF(0f, 0f, wf, hf),
                    bakeWidth = smallW,
                    bakeHeight = smallH,
                    key = key,
                    isExport = isExport,
                ) { bmp, bakeCanvas ->
                    renderBackgroundAndGrid(
                        canvas = bakeCanvas,
                        wf = smallW.toFloat(),
                        hf = smallH.toFloat(),
                        minDim = min(smallW, smallH).toFloat(),
                        doc = doc,
                        assetStore = assetStore,
                        frameIndex = 0,
                        progress = 0f,
                        isExport = isExport,
                        preserveTransparency = preserveTransparency,
                    )
                    applyBackgroundFilterInPlace(bmp, activeFilter, filterAmount, doc.backgroundFalseColor)
                    if (hasVignette) {
                        drawVignetteOverlay(bakeCanvas, smallW.toFloat(), smallH.toFloat(), vignetteAmount)
                    }
                }
                vignetteBaked = true
            } else {
                val filteredBg = getOrRenderFilteredBackground(
                    width = width,
                    height = height,
                    doc = doc,
                    assetStore = assetStore,
                    frameIndex = frameIndex,
                    progress = progress,
                    isExport = isExport,
                    preserveTransparency = preserveTransparency,
                    filter = activeFilter,
                    intensity = filterAmount,
                    allowStaticWallCache = effectiveAllowCache && doc.wallMode.enabled,
                )
                canvas.drawBitmap(filteredBg, null, RectF(0f, 0f, wf, hf), bitmapPaint)
            }
        } else if (effectiveAllowCache) {
            if (doc.wallMode.enabled) {
                val wall = doc.wallMode
                val key = buildStaticBackdropKey(
                    width = width,
                    height = height,
                    doc = doc,
                    isExport = isExport,
                    preserveTransparency = preserveTransparency,
                    hasDynamicSlots = hasDynamicBg,
                    filter = BackgroundPhotoFilter.NONE,
                    filterAmount = 0f,
                    vignetteAmount = vignetteAmount,
                    bakeVignette = !hasDynamicBg && hasVignette,
                    staticOnlyForDynamicFilter = false,
                )
                drawOrBakeStaticBackdrop(
                    targetCanvas = canvas,
                    destRect = RectF(0f, 0f, wf, hf),
                    bakeWidth = width,
                    bakeHeight = height,
                    key = key,
                    isExport = isExport,
                ) { _, bakeCanvas ->
                    drawPaperBackground(bakeCanvas, wf, hf, minDim, doc.background, isExport, preserveTransparency, doc.diffuseMotion, progress)
                    if (wall.items.isNotEmpty() && resolvedWall != null) {
                        val metrics = computeWallMetrics(wall, resolvedWall.itemCount, wf, hf, minDim)
                        val skipMatteForTransparent = doc.background == PaperBackground.TRANSPARENT && isExport && preserveTransparency
                        if (metrics.matteInt != null && !skipMatteForTransparent) {
                            solidPaint.color = metrics.matteInt
                            bakeCanvas.drawRect(0f, 0f, wf, hf, solidPaint)
                        }
                        drawWallCells(
                            canvas = bakeCanvas,
                            cells = resolvedWall.staticCells,
                            metrics = metrics,
                            assetStore = assetStore,
                            frameIndex = 0,
                            isExport = isExport,
                        )
                    }
                    if (!hasDynamicBg && hasVignette) {
                        drawVignetteOverlay(bakeCanvas, wf, hf, vignetteAmount)
                    }
                }
                if (hasDynamicBg && resolvedWall != null) {
                    val metrics = computeWallMetrics(wall, resolvedWall.itemCount, wf, hf, minDim)
                    drawWallCells(
                        canvas = canvas,
                        cells = resolvedWall.dynamicCells,
                        metrics = metrics,
                        assetStore = assetStore,
                        frameIndex = frameIndex,
                        isExport = isExport,
                    )
                } else {
                    vignetteBaked = true
                }
            } else {
                val key = buildStaticBackdropKey(
                    width = width,
                    height = height,
                    doc = doc,
                    isExport = isExport,
                    preserveTransparency = preserveTransparency,
                    hasDynamicSlots = hasDynamicBg,
                    filter = BackgroundPhotoFilter.NONE,
                    filterAmount = 0f,
                    vignetteAmount = vignetteAmount,
                    bakeVignette = !hasDynamicBg && hasVignette,
                    staticOnlyForDynamicFilter = false,
                )
                drawOrBakeStaticBackdrop(
                    targetCanvas = canvas,
                    destRect = RectF(0f, 0f, wf, hf),
                    bakeWidth = width,
                    bakeHeight = height,
                    key = key,
                    isExport = isExport,
                ) { _, bakeCanvas ->
                    renderNormalGrid(
                        canvas = bakeCanvas,
                        wf = wf,
                        hf = hf,
                        minDim = minDim,
                        doc = doc,
                        assetStore = assetStore,
                        frameIndex = 0,
                        progress = 0f,
                        isExport = isExport,
                        preserveTransparency = preserveTransparency,
                        mode = if (hasDynamicBg) SlotRenderMode.STATIC_ONLY else SlotRenderMode.ALL,
                    )
                    if (!hasDynamicBg && hasVignette) {
                        drawVignetteOverlay(bakeCanvas, wf, hf, vignetteAmount)
                    }
                }
                if (hasDynamicBg) {
                    renderNormalGrid(
                        canvas = canvas,
                        wf = wf,
                        hf = hf,
                        minDim = minDim,
                        doc = doc,
                        assetStore = assetStore,
                        frameIndex = frameIndex,
                        progress = progress,
                        isExport = isExport,
                        preserveTransparency = preserveTransparency,
                        mode = SlotRenderMode.DYNAMIC_ONLY,
                    )
                } else {
                    vignetteBaked = true
                }
            }
        } else {
            renderBackgroundAndGrid(
                canvas = canvas,
                wf = wf,
                hf = hf,
                minDim = minDim,
                doc = doc,
                assetStore = assetStore,
                frameIndex = frameIndex,
                progress = progress,
                isExport = isExport,
                preserveTransparency = preserveTransparency,
            )
        }

        // 3b. Global vignette overlay (when not already baked into static backdrop)
        if (hasVignette && !vignetteBaked) {
            drawVignetteOverlay(canvas, wf, hf, vignetteAmount)
        }

        // 4. Unified Z-ordered foreground layers
        for (layer in doc.layers) {
            when (layer) {
                is CutoutStickerLayer -> drawCutoutStickerLayer(
                    canvas = canvas,
                    width = wf,
                    height = hf,
                    minDim = minDim,
                    layer = layer,
                    assetStore = assetStore,
                    frameIndex = frameIndex,
                    progress = progress,
                    isExport = isExport,
                )
                is PhotoCardLayer -> drawPhotoCardLayer(
                    canvas = canvas,
                    width = wf,
                    height = hf,
                    minDim = minDim,
                    layer = layer,
                    assetStore = assetStore,
                    frameIndex = frameIndex,
                    isExport = isExport,
                )
                is TextLayer -> drawTextLayer(
                    canvas = canvas,
                    width = wf,
                    height = hf,
                    minDim = minDim,
                    layer = layer,
                    assetStore = assetStore,
                    frameIndex = frameIndex,
                    progress = progress,
                )
            }
        }

        // 5. EXIF watermark bar
        if (doc.exifWatermark.enabled) {
            drawExifWatermark(canvas, wf, hf, minDim, doc.exifWatermark)
        }
    }

    private fun buildStaticBackdropKey(
        width: Int,
        height: Int,
        doc: CanvasDocument,
        isExport: Boolean,
        preserveTransparency: Boolean,
        hasDynamicSlots: Boolean,
        filter: BackgroundPhotoFilter,
        filterAmount: Float,
        vignetteAmount: Float,
        bakeVignette: Boolean,
        staticOnlyForDynamicFilter: Boolean,
    ): StaticBackdropKey {
        val wall = doc.wallMode
        val filterBucket = if (filter != BackgroundPhotoFilter.NONE) {
            (filterAmount * 20f).roundToInt().coerceIn(1, 20)
        } else {
            0
        }
        val vignetteBucket = if (bakeVignette) {
            (vignetteAmount * 100f).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        return StaticBackdropKey(
            cacheGen = backdropCacheGen.get(),
            width = width,
            height = height,
            isExport = isExport,
            aspect = doc.aspect,
            background = doc.background,
            seam = doc.seam,
            splitRoot = if (wall.enabled) null else doc.splitRoot,
            staticSlotMedia = if (wall.enabled) {
                null
            } else if (hasDynamicSlots) {
                doc.slotMedia.filterValues { !it.isDynamic }
            } else {
                doc.slotMedia
            },
            hasDynamicSlots = hasDynamicSlots,
            wallEnabled = wall.enabled,
            wallLayout = if (wall.enabled) wall.layout else null,
            wallSeam = if (wall.enabled) wall.seam else null,
            wallSort = if (wall.enabled) wall.sort else null,
            wallDensityDelta = if (wall.enabled) wall.densityDelta else 0,
            wallRandomSeed = if (wall.enabled) wall.randomSeed else 0,
            wallItems = if (wall.enabled) wall.items else null,
            filter = filter,
            filterIntensityBucket = filterBucket,
            falseColorPreset = doc.backgroundFalseColor,
            diffuseMotion = doc.diffuseMotion,
            preserveTransparency = preserveTransparency,
            vignetteBucket = vignetteBucket,
            staticOnlyForDynamicFilter = staticOnlyForDynamicFilter,
        )
    }

    private inline fun drawOrBakeStaticBackdrop(
        targetCanvas: Canvas,
        destRect: RectF,
        bakeWidth: Int,
        bakeHeight: Int,
        key: StaticBackdropKey,
        isExport: Boolean,
        crossinline bake: (Bitmap, Canvas) -> Unit,
    ) {
        val slot = if (isExport) exportBackdropSlot else previewBackdropSlot
        synchronized(slot) {
            val existing = slot.bitmap
            if (slot.key == key && existing != null && !existing.isRecycled) {
                targetCanvas.drawBitmap(existing, null, destRect, bitmapPaint)
                return
            }
            val safeW = bakeWidth.coerceAtLeast(1)
            val safeH = bakeHeight.coerceAtLeast(1)
            val bmp = if (
                existing != null &&
                !existing.isRecycled &&
                existing.isMutable &&
                existing.width == safeW &&
                existing.height == safeH
            ) {
                existing.eraseColor(Color.TRANSPARENT)
                existing
            } else {
                Bitmap.createBitmap(safeW, safeH, Bitmap.Config.ARGB_8888)
            }
            val bakeCanvas = Canvas(bmp)
            bake(bmp, bakeCanvas)
            slot.key = key
            slot.bitmap = bmp
            targetCanvas.drawBitmap(bmp, null, destRect, bitmapPaint)
        }
    }

    fun renderToBitmap(
        width: Int,
        height: Int,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        totalFrames: Int,
        isExport: Boolean = false,
        preserveTransparency: Boolean = false,
    ): Bitmap {
        val out = Bitmap.createBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        renderFrameInternal(
            canvas = canvas,
            width = width,
            height = height,
            doc = doc,
            assetStore = assetStore,
            frameIndex = frameIndex,
            totalFrames = totalFrames,
            isExport = isExport,
            allowBackdropCache = isExport && totalFrames > 1,
            preserveTransparency = preserveTransparency,
        )
        return out
    }

    fun sampleCanvasColorAt(
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        totalFrames: Int,
        nx: Float,
        ny: Float,
    ): Long {
        val aspect = doc.aspect.ratioWidth / doc.aspect.ratioHeight
        val sw = if (aspect >= 1f) 240 else (240f * aspect).roundToInt().coerceAtLeast(80)
        val sh = if (aspect >= 1f) (240f / aspect).roundToInt().coerceAtLeast(80) else 240
        val key = "eyedrop_${sw}x${sh}_${doc.splitRoot.hashCode()}_${doc.slotMedia.hashCode()}_${doc.background.ordinal}_${doc.effectiveBackgroundFilter().ordinal}"
        val snap = effectBitmapCache.get(key)?.takeIf { !it.isRecycled } ?: run {
            // Render background + slots + non-text layers so eyedropper samples actual scene colors
            val bgOnlyDoc = doc.copy(layers = doc.layers.filterNot { it is TextLayer })
            val out = Bitmap.createBitmap(sw.coerceAtLeast(1), sh.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            renderFrameInternal(
                canvas = Canvas(out),
                width = sw,
                height = sh,
                doc = bgOnlyDoc,
                assetStore = assetStore,
                frameIndex = frameIndex,
                totalFrames = totalFrames,
                isExport = false,
                allowBackdropCache = false,
            )
            out.also { effectBitmapCache.put(key, it) }
        }
        val px = (nx.coerceIn(0f, 1f) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
        val py = (ny.coerceIn(0f, 1f) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
        return snap.getPixel(px, py).toLong() and 0xFFFFFFFFL
    }

    private fun renderBackgroundAndGrid(
        canvas: Canvas,
        wf: Float,
        hf: Float,
        minDim: Float,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        progress: Float,
        isExport: Boolean,
        preserveTransparency: Boolean = false,
    ) {
        if (doc.wallMode.enabled) {
            drawPaperBackground(canvas, wf, hf, minDim, doc.background, isExport, preserveTransparency, doc.diffuseMotion, progress)
            renderFreeformWall(canvas, wf, hf, minDim, doc, assetStore, frameIndex, isExport, preserveTransparency)
            return
        }
        renderNormalGrid(
            canvas = canvas,
            wf = wf,
            hf = hf,
            minDim = minDim,
            doc = doc,
            assetStore = assetStore,
            frameIndex = frameIndex,
            progress = progress,
            isExport = isExport,
            preserveTransparency = preserveTransparency,
            mode = SlotRenderMode.ALL,
        )
    }

    private fun renderNormalGrid(
        canvas: Canvas,
        wf: Float,
        hf: Float,
        minDim: Float,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        progress: Float,
        isExport: Boolean,
        preserveTransparency: Boolean = false,
        mode: SlotRenderMode,
    ) {
        if (mode != SlotRenderMode.DYNAMIC_ONLY) {
            drawPaperBackground(canvas, wf, hf, minDim, doc.background, isExport, preserveTransparency, doc.diffuseMotion, progress)
        }

        val resolved = SplitTreeLayout.resolve(doc.splitRoot)
        val seamMetrics = computeSeamMetrics(doc.seam, minDim)
        val gridBounds = RectF(
            seamMetrics.outerMargin,
            seamMetrics.outerMargin,
            wf - seamMetrics.outerMargin,
            hf - seamMetrics.outerMargin,
        )

        val skipMatteForTransparent = doc.background == PaperBackground.TRANSPARENT && isExport && preserveTransparency && doc.diffuseMotion == DiffuseMotionPreset.NONE
        if (mode != SlotRenderMode.DYNAMIC_ONLY && seamMetrics.fillMatteColor != null && !skipMatteForTransparent) {
            solidPaint.color = seamMetrics.fillMatteColor
            canvas.drawRoundRect(gridBounds, seamMetrics.cornerRadius * 1.2f, seamMetrics.cornerRadius * 1.2f, solidPaint)
        }

        val innerBounds = if (seamMetrics.fillMatteColor != null) {
            val inset = seamMetrics.gap * 0.65f
            RectF(
                gridBounds.left + inset,
                gridBounds.top + inset,
                gridBounds.right - inset,
                gridBounds.bottom - inset,
            )
        } else {
            gridBounds
        }

        for (slot in resolved.slots) {
            val media = doc.slotMedia[slot.slotId]
            val isDynamicSlot = media?.isDynamic == true
            when (mode) {
                SlotRenderMode.STATIC_ONLY -> if (isDynamicSlot) continue
                SlotRenderMode.DYNAMIC_ONLY -> if (!isDynamicSlot) continue
                SlotRenderMode.ALL -> Unit
            }

            val nr = slot.rect
            val halfGap = seamMetrics.gap * 0.5f
            val leftInset = if (nr.left > 0.001f) halfGap else 0f
            val topInset = if (nr.top > 0.001f) halfGap else 0f
            val rightInset = if (nr.right < 0.999f) halfGap else 0f
            val bottomInset = if (nr.bottom < 0.999f) halfGap else 0f

            val slotRect = RectF(
                innerBounds.left + nr.left * innerBounds.width() + leftInset,
                innerBounds.top + nr.top * innerBounds.height() + topInset,
                innerBounds.left + nr.right * innerBounds.width() - rightInset,
                innerBounds.top + nr.bottom * innerBounds.height() - bottomInset,
            )
            if (slotRect.width() <= 1f || slotRect.height() <= 1f) continue

            val bitmap = media?.let {
                val effectiveFrame = if (it.isDynamic) {
                    val count = assetStore.getAsset(it.assetId)?.frameCount ?: it.frameCount
                    LiveFrameResolver.resolveFrameIndex(frameIndex, it.coverFrameIndex, count)
                } else {
                    0
                }
                assetStore.getFrameBitmap(
                    assetId = it.assetId,
                    frameIndex = effectiveFrame,
                    allowDiskRead = isExport || !it.isDynamic,
                )
            }

            if (doc.seam == SeamStyle.TORN_PAPER) {
                val tearPath = buildTornPaperPath(
                    rect = slotRect,
                    seed = slot.slotId.hashCode(),
                    tearLeft = nr.left > 0.001f,
                    tearTop = nr.top > 0.001f,
                    tearRight = nr.right < 0.999f,
                    tearBottom = nr.bottom < 0.999f,
                    amplitude = minDim * 0.011f,
                )
                drawTornPaperSlot(canvas, slotRect, tearPath, bitmap, media, doc.background, isExport, minDim)
            } else {
                drawStandardSlot(
                    canvas = canvas,
                    slotRect = slotRect,
                    cornerRadius = seamMetrics.cornerRadius,
                    bitmap = bitmap,
                    media = media,
                    background = doc.background,
                    seam = doc.seam,
                    isExport = isExport,
                    minDim = minDim,
                )
            }
        }

        if (mode != SlotRenderMode.STATIC_ONLY && doc.seam == SeamStyle.BINDER_RINGS && resolved.dividers.isNotEmpty()) {
            drawBinderRings(canvas, innerBounds, resolved.dividers, minDim)
        }
    }

    private fun computeFilteredBgDimensions(
        width: Int,
        height: Int,
        filter: BackgroundPhotoFilter,
        isExport: Boolean,
    ): Pair<Int, Int> {
        val highDetail = filter == BackgroundPhotoFilter.FLUTED_GLASS ||
            filter == BackgroundPhotoFilter.BRUTAL_BW ||
            filter == BackgroundPhotoFilter.BRUTAL_PURPLE ||
            filter == BackgroundPhotoFilter.FALSE_COLOR
        val maxW = if (highDetail) (if (isExport) 900 else 540) else 360
        val maxH = if (highDetail) (if (isExport) 1200 else 720) else 480
        val scale = if (highDetail) (if (isExport) 0.55f else 0.72f) else (if (isExport) 0.25f else 0.28f)
        val smallW = (width * scale).roundToInt().coerceIn(48, maxW)
        val smallH = (height * scale).roundToInt().coerceIn(48, maxH)
        return smallW to smallH
    }

    private fun applyBackgroundFilterInPlace(
        buf: Bitmap,
        filter: BackgroundPhotoFilter,
        intensity: Float,
        falseColorPreset: FalseColorPreset = FalseColorPreset.COBALT_VIOLET,
    ) {
        when (filter) {
            BackgroundPhotoFilter.BLUR -> {
                val blurRadius = (intensity * 14f).roundToInt().coerceIn(1, 14)
                fastBoxBlurInPlace(buf, blurRadius, passes = 2)
            }
            BackgroundPhotoFilter.FROSTED -> {
                val blurRadius = (intensity * 8f).roundToInt().coerceIn(1, 9)
                fastBoxBlurInPlace(buf, blurRadius, passes = 2)
                applyFrostedGrainInPlace(buf, intensity)
            }
            BackgroundPhotoFilter.FLUTED_GLASS -> {
                applyFlutedGlassInPlace(buf, intensity)
            }
            BackgroundPhotoFilter.BRUTAL_BW -> {
                applyBrutalMonochromeInPlace(buf, intensity, purpleTint = false)
            }
            BackgroundPhotoFilter.BRUTAL_PURPLE -> {
                applyBrutalMonochromeInPlace(buf, intensity, purpleTint = true)
            }
            BackgroundPhotoFilter.FALSE_COLOR -> {
                val w = buf.width
                val h = buf.height
                val px = IntArray(w * h)
                buf.getPixels(px, 0, w, 0, 0, w, h)
                FalseColorLut.applyToPixels(px, falseColorPreset, intensity)
                buf.setPixels(px, 0, w, 0, 0, w, h)
            }
            BackgroundPhotoFilter.NONE -> Unit
        }
    }

    private fun getOrRenderFilteredBackground(
        width: Int,
        height: Int,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        progress: Float,
        isExport: Boolean,
        preserveTransparency: Boolean = false,
        filter: BackgroundPhotoFilter,
        intensity: Float,
        allowStaticWallCache: Boolean = false,
    ): Bitmap {
        val (smallW, smallH) = computeFilteredBgDimensions(width, height, filter, isExport)
        val intensityBucket = (intensity * 20f).roundToInt().coerceIn(1, 20)

        val bgSig = 31 * (31 * (31 * (31 * (31 * (31 * doc.splitRoot.hashCode() + doc.seam.ordinal) + doc.background.ordinal) +
            doc.slotMedia.hashCode()) + doc.wallMode.hashCode()) + doc.diffuseMotion.ordinal) + doc.backgroundFalseColor.ordinal
        val hasDynamicSlot = doc.diffuseMotion != DiffuseMotionPreset.NONE || if (doc.wallMode.enabled) {
            doc.wallMode.items.any { it.isDynamic }
        } else {
            doc.slotMedia.values.any { it.isDynamic }
        }
        val frameKey = if (hasDynamicSlot) frameIndex else 0
        val cacheKey = "fltbg_${filter.ordinal}_${smallW}x${smallH}_${bgSig}_${frameKey}_${intensityBucket}_${isExport}_${preserveTransparency}"

        effectBitmapCache.get(cacheKey)?.let { cached ->
            if (!cached.isRecycled) return cached
        }

        val buf = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        val c = Canvas(buf)
        val smallWf = smallW.toFloat()
        val smallHf = smallH.toFloat()
        val smallMin = min(smallWf, smallHf)

        if (allowStaticWallCache && doc.wallMode.enabled) {
            val resolvedWall = resolveWallLayoutCached(doc)
            val wall = doc.wallMode
            val staticKey = buildStaticBackdropKey(
                width = smallW,
                height = smallH,
                doc = doc,
                isExport = isExport,
                preserveTransparency = preserveTransparency,
                hasDynamicSlots = resolvedWall.dynamicCells.isNotEmpty(),
                filter = BackgroundPhotoFilter.NONE,
                filterAmount = 0f,
                vignetteAmount = 0f,
                bakeVignette = false,
                staticOnlyForDynamicFilter = true,
            )
            drawOrBakeStaticBackdrop(
                targetCanvas = c,
                destRect = RectF(0f, 0f, smallWf, smallHf),
                bakeWidth = smallW,
                bakeHeight = smallH,
                key = staticKey,
                isExport = isExport,
            ) { _, bakeCanvas ->
                drawPaperBackground(bakeCanvas, smallWf, smallHf, smallMin, doc.background, isExport, preserveTransparency, doc.diffuseMotion, progress)
                if (wall.items.isNotEmpty()) {
                    val metrics = computeWallMetrics(wall, resolvedWall.itemCount, smallWf, smallHf, smallMin)
                    val skipMatteForTransparent = doc.background == PaperBackground.TRANSPARENT && isExport && preserveTransparency
                    if (metrics.matteInt != null && !skipMatteForTransparent) {
                        solidPaint.color = metrics.matteInt
                        bakeCanvas.drawRect(0f, 0f, smallWf, smallHf, solidPaint)
                    }
                    drawWallCells(
                        canvas = bakeCanvas,
                        cells = resolvedWall.staticCells,
                        metrics = metrics,
                        assetStore = assetStore,
                        frameIndex = 0,
                        isExport = isExport,
                    )
                }
            }
            if (resolvedWall.dynamicCells.isNotEmpty()) {
                val metrics = computeWallMetrics(wall, resolvedWall.itemCount, smallWf, smallHf, smallMin)
                drawWallCells(
                    canvas = c,
                    cells = resolvedWall.dynamicCells,
                    metrics = metrics,
                    assetStore = assetStore,
                    frameIndex = frameIndex,
                    isExport = isExport,
                )
            }
        } else {
            renderBackgroundAndGrid(
                canvas = c,
                wf = smallWf,
                hf = smallHf,
                minDim = smallMin,
                doc = doc,
                assetStore = assetStore,
                frameIndex = frameIndex,
                progress = progress,
                isExport = isExport,
                preserveTransparency = preserveTransparency,
            )
        }
        applyBackgroundFilterInPlace(buf, filter, intensity, doc.backgroundFalseColor)
        effectBitmapCache.put(cacheKey, buf)
        return buf
    }

    private fun applyFrostedGrainInPlace(bitmap: Bitmap, intensity: Float) {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val grainAmp = (10f + intensity * 26f)
        val lift = (intensity * 18f).roundToInt()
        for (i in px.indices) {
            val p = px[i]
            val n = (((deterministicHash(i * 37 + 13) and 0xFF) / 255f) - 0.5f) * grainAmp
            val r = (((p ushr 16) and 0xFF) + lift + n).roundToInt().coerceIn(0, 255)
            val g = (((p ushr 8) and 0xFF) + lift + n).roundToInt().coerceIn(0, 255)
            val b = ((p and 0xFF) + lift + n).roundToInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        bitmap.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun applyFlutedGlassInPlace(bitmap: Bitmap, intensity: Float) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 8 || h < 8) return
        val blurR = (1f + intensity * 2.5f).roundToInt().coerceIn(1, 3)
        fastBoxBlurInPlace(bitmap, blurR, passes = 1)
        val src = IntArray(w * h)
        val out = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)

        val ribCount = (18f + (1f - intensity) * 16f).coerceIn(16f, 34f)
        val ribWidth = (w / ribCount).coerceAtLeast(4f)
        val refractAmp = ribWidth * (0.28f + intensity * 0.42f)

        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val u = (x % ribWidth) / ribWidth // 0..1 across each vertical flute
                val wave = sin((u - 0.5f) * PI).toFloat()
                val sampleX = (x + wave * refractAmp).roundToInt().coerceIn(0, w - 1)
                val p = src[row + sampleX]
                // Specular highlight along left flute shoulder + subtle dark groove at seam
                val highlight = if (u < 0.14f) (1f - u / 0.14f) * 28f * intensity else 0f
                val groove = if (u > 0.90f) -((u - 0.90f) / 0.10f) * 24f * intensity else 0f
                val delta = (highlight + groove).roundToInt()
                val r = (((p ushr 16) and 0xFF) + delta).coerceIn(0, 255)
                val g = (((p ushr 8) and 0xFF) + delta).coerceIn(0, 255)
                val b = ((p and 0xFF) + delta).coerceIn(0, 255)
                out[row + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        bitmap.setPixels(out, 0, w, 0, 0, w, h)
    }

    private fun applyBrutalMonochromeInPlace(bitmap: Bitmap, intensity: Float, purpleTint: Boolean) {
        val w = bitmap.width
        val h = bitmap.height
        val px = IntArray(w * h)
        bitmap.getPixels(px, 0, w, 0, 0, w, h)
        val contrast = 1.15f + intensity * 1.15f
        val grainAmp = 14f + intensity * 34f

        for (i in px.indices) {
            val p = px[i]
            val r0 = (p ushr 16) and 0xFF
            val g0 = (p ushr 8) and 0xFF
            val b0 = p and 0xFF
            val lum = (0.299f * r0 + 0.587f * g0 + 0.114f * b0) / 255f
            val grain = (((deterministicHash(i * 53 + 7) and 0xFF) / 255f) - 0.5f) * (grainAmp / 255f)
            val shaped = (((lum - 0.5f) * contrast + 0.5f) + grain).coerceIn(0f, 1f)
            val tr: Int
            val tg: Int
            val tb: Int
            if (purpleTint) {
                // Deep plum shadow (#221138) to crisp lavender highlight (#EDE5FA)
                tr = (34f + shaped * (237f - 34f)).roundToInt().coerceIn(0, 255)
                tg = (17f + shaped * (229f - 17f)).roundToInt().coerceIn(0, 255)
                tb = (56f + shaped * (250f - 56f)).roundToInt().coerceIn(0, 255)
            } else {
                val v = (shaped * 255f).roundToInt().coerceIn(0, 255)
                tr = v
                tg = v
                tb = v
            }
            // Blend from original by intensity (at intensity=1 full monochrome)
            val mix = (0.45f + intensity * 0.55f).coerceIn(0f, 1f)
            val fr = (r0 + (tr - r0) * mix).roundToInt().coerceIn(0, 255)
            val fg = (g0 + (tg - g0) * mix).roundToInt().coerceIn(0, 255)
            val fb = (b0 + (tb - b0) * mix).roundToInt().coerceIn(0, 255)
            px[i] = (0xFF shl 24) or (fr shl 16) or (fg shl 8) or fb
        }
        bitmap.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun fastBoxBlurInPlace(
        bitmap: Bitmap,
        radius: Int,
        passes: Int,
        blurAlpha: Boolean = false,
    ) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 3 || h < 3 || radius <= 0) return
        val src = IntArray(w * h)
        val tmp = IntArray(w * h)
        bitmap.getPixels(src, 0, w, 0, 0, w, h)
        val div = radius * 2 + 1

        if (!blurAlpha) {
            repeat(passes) {
                // Horizontal pass
                for (y in 0 until h) {
                    val row = y * w
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dx in -radius..radius) {
                        val p = src[row + dx.coerceIn(0, w - 1)]
                        rSum += (p ushr 16) and 0xFF
                        gSum += (p ushr 8) and 0xFF
                        bSum += p and 0xFF
                    }
                    for (x in 0 until w) {
                        tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val outP = src[row + (x - radius).coerceIn(0, w - 1)]
                        val inP = src[row + (x + radius + 1).coerceIn(0, w - 1)]
                        rSum += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                        gSum += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                        bSum += (inP and 0xFF) - (outP and 0xFF)
                    }
                }
                // Vertical pass
                for (x in 0 until w) {
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dy in -radius..radius) {
                        val p = tmp[dy.coerceIn(0, h - 1) * w + x]
                        rSum += (p ushr 16) and 0xFF
                        gSum += (p ushr 8) and 0xFF
                        bSum += p and 0xFF
                    }
                    for (y in 0 until h) {
                        src[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val outP = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                        val inP = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                        rSum += ((inP ushr 16) and 0xFF) - ((outP ushr 16) and 0xFF)
                        gSum += ((inP ushr 8) and 0xFF) - ((outP ushr 8) and 0xFF)
                        bSum += (inP and 0xFF) - (outP and 0xFF)
                    }
                }
            }
        } else {
            repeat(passes) {
                // Horizontal pass with alpha-weighted RGB to avoid dark transparent fringes
                for (y in 0 until h) {
                    val row = y * w
                    var aSum = 0
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dx in -radius..radius) {
                        val p = src[row + dx.coerceIn(0, w - 1)]
                        val a = (p ushr 24) and 0xFF
                        aSum += a
                        rSum += ((p ushr 16) and 0xFF) * a
                        gSum += ((p ushr 8) and 0xFF) * a
                        bSum += (p and 0xFF) * a
                    }
                    for (x in 0 until w) {
                        val aOut = (aSum / div).coerceIn(0, 255)
                        tmp[row + x] = if (aSum > 0 && aOut > 0) {
                            val rOut = (rSum / aSum).coerceIn(0, 255)
                            val gOut = (gSum / aSum).coerceIn(0, 255)
                            val bOut = (bSum / aSum).coerceIn(0, 255)
                            (aOut shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
                        } else {
                            0
                        }
                        val outP = src[row + (x - radius).coerceIn(0, w - 1)]
                        val inP = src[row + (x + radius + 1).coerceIn(0, w - 1)]
                        val outA = (outP ushr 24) and 0xFF
                        val inA = (inP ushr 24) and 0xFF
                        aSum += inA - outA
                        rSum += ((inP ushr 16) and 0xFF) * inA - ((outP ushr 16) and 0xFF) * outA
                        gSum += ((inP ushr 8) and 0xFF) * inA - ((outP ushr 8) and 0xFF) * outA
                        bSum += (inP and 0xFF) * inA - (outP and 0xFF) * outA
                    }
                }
                // Vertical pass with alpha-weighted RGB
                for (x in 0 until w) {
                    var aSum = 0
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dy in -radius..radius) {
                        val p = tmp[dy.coerceIn(0, h - 1) * w + x]
                        val a = (p ushr 24) and 0xFF
                        aSum += a
                        rSum += ((p ushr 16) and 0xFF) * a
                        gSum += ((p ushr 8) and 0xFF) * a
                        bSum += (p and 0xFF) * a
                    }
                    for (y in 0 until h) {
                        val aOut = (aSum / div).coerceIn(0, 255)
                        src[y * w + x] = if (aSum > 0 && aOut > 0) {
                            val rOut = (rSum / aSum).coerceIn(0, 255)
                            val gOut = (gSum / aSum).coerceIn(0, 255)
                            val bOut = (bSum / aSum).coerceIn(0, 255)
                            (aOut shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
                        } else {
                            0
                        }
                        val outP = tmp[(y - radius).coerceIn(0, h - 1) * w + x]
                        val inP = tmp[(y + radius + 1).coerceIn(0, h - 1) * w + x]
                        val outA = (outP ushr 24) and 0xFF
                        val inA = (inP ushr 24) and 0xFF
                        aSum += inA - outA
                        rSum += ((inP ushr 16) and 0xFF) * inA - ((outP ushr 16) and 0xFF) * outA
                        gSum += ((inP ushr 8) and 0xFF) * inA - ((outP ushr 8) and 0xFF) * outA
                        bSum += (inP and 0xFF) * inA - (outP and 0xFF) * outA
                    }
                }
            }
        }
        bitmap.setPixels(src, 0, w, 0, 0, w, h)
    }

    private fun drawVignetteOverlay(
        canvas: Canvas,
        width: Float,
        height: Float,
        intensity: Float,
    ) {
        val edgeAlpha = (intensity * 195f).roundToInt().coerceIn(0, 210)
        val midAlpha = (edgeAlpha * 0.28f).roundToInt()
        val radius = max(width, height) * 0.78f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * 0.5f,
                height * 0.5f,
                radius.coerceAtLeast(1f),
                intArrayOf(
                    Color.argb(0, 12, 18, 14),
                    Color.argb(midAlpha, 12, 18, 14),
                    Color.argb(edgeAlpha, 10, 14, 12),
                ),
                floatArrayOf(0.42f, 0.78f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private fun resolveWallLayoutCached(doc: CanvasDocument): ResolvedWallLayout {
        val wall = doc.wallMode
        val key = WallLayoutKey(
            items = wall.items,
            sort = wall.sort,
            randomSeed = wall.randomSeed,
            layout = wall.layout,
            aspect = doc.aspect,
            densityDelta = wall.densityDelta,
        )
        synchronized(wallLayoutLock) {
            val cached = cachedWallLayout
            if (cached != null && cached.key == key) return cached
        }
        val ordered = WallLayoutEngine.sortItems(wall.items, wall.sort, wall.randomSeed)
        val itemMap = ordered.associateBy { it.id }
        val rects = WallLayoutEngine.resolve(ordered, wall.layout, doc.aspect, wall.densityDelta)
        val staticCells = ArrayList<Pair<WallCellRect, WallItem>>(rects.size)
        val dynamicCells = ArrayList<Pair<WallCellRect, WallItem>>(4)
        for (cell in rects) {
            val item = itemMap[cell.itemId] ?: continue
            if (item.isDynamic) {
                dynamicCells.add(cell to item)
            } else {
                staticCells.add(cell to item)
            }
        }
        val resolved = ResolvedWallLayout(
            key = key,
            itemCount = ordered.size,
            staticCells = staticCells,
            dynamicCells = dynamicCells,
        )
        synchronized(wallLayoutLock) {
            cachedWallLayout = resolved
        }
        return resolved
    }

    private fun computeWallMetrics(
        wall: WallModeConfig,
        itemCount: Int,
        wf: Float,
        hf: Float,
        minDim: Float,
    ): WallMetrics {
        val densityFactor = when {
            itemCount >= 80 -> 0.45f
            itemCount >= 36 -> 0.65f
            else -> 1.0f
        }
        var gapF = 0f
        var marginF = 0f
        var radiusF = 0f
        var matteInt: Int? = null
        when (wall.seam) {
            WallSeamStyle.NONE -> Unit
            WallSeamStyle.THIN_WHITE -> {
                gapF = minDim * 0.007f * densityFactor
                marginF = minDim * 0.012f
                radiusF = minDim * 0.004f
                matteInt = 0xFFFDFDFB.toInt()
            }
            WallSeamStyle.WIDE_WHITE -> {
                gapF = minDim * 0.018f * densityFactor
                marginF = minDim * 0.028f
                radiusF = minDim * 0.008f
                matteInt = 0xFFFDFDFB.toInt()
            }
            WallSeamStyle.THIN_BLACK -> {
                gapF = minDim * 0.007f * densityFactor
                marginF = minDim * 0.012f
                radiusF = minDim * 0.003f
                matteInt = 0xFF171B19.toInt()
            }
            WallSeamStyle.WIDE_BLACK -> {
                gapF = minDim * 0.018f * densityFactor
                marginF = minDim * 0.028f
                radiusF = minDim * 0.006f
                matteInt = 0xFF171B19.toInt()
            }
            WallSeamStyle.ROUNDED -> {
                gapF = minDim * 0.012f * densityFactor
                marginF = minDim * 0.018f
                radiusF = minDim * 0.022f * densityFactor
            }
        }
        return WallMetrics(
            gridBounds = RectF(marginF, marginF, wf - marginF, hf - marginF),
            halfGap = gapF * 0.5f,
            radiusF = radiusF,
            matteInt = matteInt,
        )
    }

    private fun drawWallCells(
        canvas: Canvas,
        cells: List<Pair<WallCellRect, WallItem>>,
        metrics: WallMetrics,
        assetStore: AssetStore,
        frameIndex: Int,
        isExport: Boolean,
    ) {
        if (cells.isEmpty()) return
        val gridBounds = metrics.gridBounds
        val halfGap = metrics.halfGap
        val radiusF = metrics.radiusF
        val cellRect = RectF()
        val clipPath = Path()

        for ((cell, item) in cells) {
            val l = gridBounds.left + cell.left * gridBounds.width() + (if (cell.left > 0.001f) halfGap else 0f)
            val t = gridBounds.top + cell.top * gridBounds.height() + (if (cell.top > 0.001f) halfGap else 0f)
            val r = gridBounds.left + cell.right * gridBounds.width() - (if (cell.right < 0.999f) halfGap else 0f)
            val b = gridBounds.top + cell.bottom * gridBounds.height() - (if (cell.bottom < 0.999f) halfGap else 0f)
            if (r - l <= 1f || b - t <= 1f) continue
            cellRect.set(l, t, r, b)

            val streamedExportBmp = if (isExport && !item.isDynamic && item.uriString.isNotBlank()) {
                assetStore.decodeWallCellForExport(
                    uriString = item.uriString,
                    targetW = cellRect.width().roundToInt(),
                    targetH = cellRect.height().roundToInt(),
                )
            } else {
                null
            }
            val bmp = streamedExportBmp ?: assetStore.getFrameBitmap(
                assetId = if (item.isDynamic) (item.liveAssetId ?: item.thumbAssetId) else item.thumbAssetId,
                frameIndex = if (item.isDynamic) frameIndex else 0,
                allowDiskRead = isExport || !item.isDynamic,
            )
            if (bmp != null) {
                val save = canvas.save()
                if (radiusF > 0.5f) {
                    clipPath.reset()
                    clipPath.addRoundRect(cellRect, radiusF, radiusF, Path.Direction.CW)
                    canvas.clipPath(clipPath)
                } else {
                    canvas.clipRect(cellRect)
                }
                drawCenterCroppedBitmap(canvas, bmp, cellRect, 0f, 0f, 1f)
                canvas.restoreToCount(save)
            }
            if (streamedExportBmp != null && !streamedExportBmp.isRecycled) {
                streamedExportBmp.recycle()
            }
        }
    }

    private fun renderFreeformWall(
        canvas: Canvas,
        wf: Float,
        hf: Float,
        minDim: Float,
        doc: CanvasDocument,
        assetStore: AssetStore,
        frameIndex: Int,
        isExport: Boolean,
        preserveTransparency: Boolean = false,
    ) {
        val wall = doc.wallMode
        if (wall.items.isEmpty()) return

        val resolved = resolveWallLayoutCached(doc)
        val metrics = computeWallMetrics(wall, resolved.itemCount, wf, hf, minDim)
        val skipMatteForTransparent = doc.background == PaperBackground.TRANSPARENT &&
            isExport && preserveTransparency && doc.diffuseMotion == DiffuseMotionPreset.NONE
        if (metrics.matteInt != null && !skipMatteForTransparent) {
            solidPaint.color = metrics.matteInt
            canvas.drawRect(0f, 0f, wf, hf, solidPaint)
        }
        drawWallCells(canvas, resolved.staticCells, metrics, assetStore, 0, isExport)
        drawWallCells(canvas, resolved.dynamicCells, metrics, assetStore, frameIndex, isExport)
    }

    private fun getOrCreateDotPaperShader(minDim: Float): BitmapShader {
        val tileSize = (minDim / 22f).coerceAtLeast(14f).roundToInt().coerceAtLeast(14)
        val radius = (minDim * 0.0022f).coerceAtLeast(1.1f)
        val radiusKey = (radius * 10f).roundToInt()
        val key = (tileSize.toLong() shl 32) or (radiusKey.toLong() and 0xFFFFFFFFL)
        dotPaperShaderCache.get(key)?.let { return it }

        val tile = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
        val tileCanvas = Canvas(tile)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x36556455
        }
        val center = tileSize * 0.5f
        tileCanvas.drawCircle(center, center, radius, paint)
        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        dotPaperShaderCache.put(key, shader)
        return shader
    }

    private fun getOrCreateCheckerShader(minDim: Float): BitmapShader {
        val cell = (minDim / 42f).roundToInt().coerceIn(10, 28)
        checkerShaderCache.get(cell)?.let { return it }
        val size = cell * 2
        val tile = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val p = Paint()
        p.color = 0xFFF4F5F2.toInt()
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.color = 0xFFE3E7E1.toInt()
        c.drawRect(0f, 0f, cell.toFloat(), cell.toFloat(), p)
        c.drawRect(cell.toFloat(), cell.toFloat(), size.toFloat(), size.toFloat(), p)
        return BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
            checkerShaderCache.put(cell, it)
        }
    }

    private fun drawDiffuseMotionBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        preset: DiffuseMotionPreset,
        progress: Float,
    ) {
        val (baseColor, c1, c2, c3, c4) = when (preset) {
            DiffuseMotionPreset.NONE -> return
            DiffuseMotionPreset.ICE_BLUE -> intArrayOf(
                0xFFF5F8FF.toInt(), 0xCC4B7BFF.toInt(), 0xB82048D8.toInt(), 0xA89CB9FF.toInt(), 0x99DDEAFF.toInt(),
            )
            DiffuseMotionPreset.SUNSET_GLOW -> intArrayOf(
                0xFFFFF4EA.toInt(), 0xCCFF7E47.toInt(), 0xB8FF3F6E.toInt(), 0xA8FFD166.toInt(), 0x99FFA88C.toInt(),
            )
            DiffuseMotionPreset.SAGE_MIST -> intArrayOf(
                0xFFF2F7F3.toInt(), 0xCC4D9A6D.toInt(), 0xB81E5A3E.toInt(), 0xA89ED4B0.toInt(), 0x99DCEFE2.toInt(),
            )
            DiffuseMotionPreset.LAVENDER_DREAM -> intArrayOf(
                0xFFF8F4FF.toInt(), 0xCC8E6CF8.toInt(), 0xB8D072E8.toInt(), 0xA869A1FF.toInt(), 0x99E5D8FF.toInt(),
            )
            DiffuseMotionPreset.AURORA_DARK -> intArrayOf(
                0xFF10141B.toInt(), 0xCC2C66F0.toInt(), 0xB8D4A24C.toInt(), 0xA8189D8B.toInt(), 0x996B46C1.toInt(),
            )
        }
        solidPaint.color = baseColor
        canvas.drawRect(0f, 0f, width, height, solidPaint)

        val theta = (progress * 2.0 * PI).toFloat()
        val maxDim = max(width, height)
        val blobs = arrayOf(
            floatArrayOf(0.24f + 0.16f * cos(theta), 0.28f + 0.14f * sin(theta), 0.62f + 0.06f * sin(theta)),
            floatArrayOf(0.76f + 0.14f * sin(theta + 1.2f), 0.34f + 0.15f * cos(theta + 0.7f), 0.58f + 0.06f * cos(theta)),
            floatArrayOf(0.42f + 0.18f * cos(theta + 2.4f), 0.82f + 0.12f * sin(theta + 1.6f), 0.72f + 0.05f * sin(theta * 2f)),
            floatArrayOf(0.72f + 0.15f * sin(theta + 3.8f), 0.76f + 0.14f * cos(theta + 2.9f), 0.55f + 0.05f * cos(theta * 2f)),
        )
        val colors = intArrayOf(c1, c2, c3, c4)
        val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (i in blobs.indices) {
            val cx = blobs[i][0] * width
            val cy = blobs[i][1] * height
            val r = (blobs[i][2] * maxDim).coerceAtLeast(16f)
            val col = colors[i]
            val midCol = (col and 0x00FFFFFF) or (((col ushr 24) * 45 / 100) shl 24)
            val zeroCol = col and 0x00FFFFFF
            blobPaint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(col, midCol, zeroCol),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, width, height, blobPaint)
        }
    }

    // -------------------------------------------------------------------------
    // Paper backgrounds
    // -------------------------------------------------------------------------

    private fun drawPaperBackground(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        background: PaperBackground,
        isExport: Boolean = false,
        preserveTransparency: Boolean = false,
        diffuseMotion: DiffuseMotionPreset = DiffuseMotionPreset.NONE,
        progress: Float = 0f,
    ) {
        if (diffuseMotion != DiffuseMotionPreset.NONE) {
            drawDiffuseMotionBackground(canvas, width, height, diffuseMotion, progress)
            return
        }

        if (background == PaperBackground.TRANSPARENT) {
            if (isExport && preserveTransparency) {
                return
            }
            if (!isExport) {
                val p = scratchForCurrentThread().dotPaperPaint
                p.shader = getOrCreateCheckerShader(minDim)
                canvas.drawRect(0f, 0f, width, height, p)
                return
            }
            // Non-PNG exports (JPG / MP4 / GIF / Nine-grid) fall back to crisp solid white.
            solidPaint.color = PaperBackground.SOLID_WHITE.colorArgb.toInt()
            canvas.drawRect(0f, 0f, width, height, solidPaint)
            return
        }

        solidPaint.color = background.colorArgb.toInt()
        canvas.drawRect(0f, 0f, width, height, solidPaint)

        when (background) {
            PaperBackground.GRID_PAPER -> {
                val cell = (minDim / 28f).coerceAtLeast(12f)
                val minorStroke = (minDim * 0.0012f).coerceAtLeast(1f)
                val majorStroke = (minDim * 0.0020f).coerceAtLeast(1.4f)

                var idx = 1
                var x = cell
                while (x < width) {
                    val isMajor = idx % 4 == 0
                    strokePaint.strokeWidth = if (isMajor) majorStroke else minorStroke
                    strokePaint.color = if (isMajor) 0x2A586557 else 0x16586557
                    canvas.drawLine(x, 0f, x, height, strokePaint)
                    x += cell
                    idx++
                }
                idx = 1
                var y = cell
                while (y < height) {
                    val isMajor = idx % 4 == 0
                    strokePaint.strokeWidth = if (isMajor) majorStroke else minorStroke
                    strokePaint.color = if (isMajor) 0x2A586557 else 0x16586557
                    canvas.drawLine(0f, y, width, y, strokePaint)
                    y += cell
                    idx++
                }
            }

            PaperBackground.DOT_PAPER -> {
                val dotPaint = scratchForCurrentThread().dotPaperPaint
                dotPaint.shader = getOrCreateDotPaperShader(minDim)
                canvas.drawRect(0f, 0f, width, height, dotPaint)
            }

            PaperBackground.CREAM_PAPER, PaperBackground.SAGE_TINT -> {
                val vignette = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = LinearGradient(
                        0f,
                        0f,
                        0f,
                        height,
                        intArrayOf(0x0B000000, 0x00000000, 0x10000000),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP,
                    )
                }
                canvas.drawRect(0f, 0f, width, height, vignette)
            }

            PaperBackground.SOLID_WHITE, PaperBackground.CHARCOAL, PaperBackground.TRANSPARENT -> Unit
        }
    }

    // -------------------------------------------------------------------------
    // Grid slots & seam styles
    // -------------------------------------------------------------------------

    private data class SeamMetrics(
        val gap: Float,
        val outerMargin: Float,
        val cornerRadius: Float,
        val fillMatteColor: Int?,
    )

    private fun computeSeamMetrics(seam: SeamStyle, minDim: Float): SeamMetrics = when (seam) {
        SeamStyle.NONE -> SeamMetrics(
            gap = 0f,
            outerMargin = 0f,
            cornerRadius = 0f,
            fillMatteColor = null,
        )
        SeamStyle.THIN_WHITE -> SeamMetrics(
            gap = minDim * 0.009f,
            outerMargin = minDim * 0.014f,
            cornerRadius = minDim * 0.008f,
            fillMatteColor = null,
        )
        SeamStyle.WIDE_WHITE -> SeamMetrics(
            gap = minDim * 0.024f,
            outerMargin = minDim * 0.036f,
            cornerRadius = minDim * 0.016f,
            fillMatteColor = null,
        )
        SeamStyle.THIN_BLACK -> SeamMetrics(
            gap = minDim * 0.009f,
            outerMargin = minDim * 0.014f,
            cornerRadius = minDim * 0.005f,
            fillMatteColor = 0xFF191D1B.toInt(),
        )
        SeamStyle.WIDE_BLACK -> SeamMetrics(
            gap = minDim * 0.024f,
            outerMargin = minDim * 0.034f,
            cornerRadius = minDim * 0.010f,
            fillMatteColor = 0xFF191D1B.toInt(),
        )
        SeamStyle.BINDER_RINGS -> SeamMetrics(
            gap = minDim * 0.026f,
            outerMargin = minDim * 0.024f,
            cornerRadius = minDim * 0.014f,
            fillMatteColor = null,
        )
        SeamStyle.TORN_PAPER -> SeamMetrics(
            gap = minDim * 0.016f,
            outerMargin = minDim * 0.020f,
            cornerRadius = 0f,
            fillMatteColor = null,
        )
    }

    private fun drawStandardSlot(
        canvas: Canvas,
        slotRect: RectF,
        cornerRadius: Float,
        bitmap: Bitmap?,
        media: SlotMedia?,
        background: PaperBackground,
        seam: SeamStyle,
        isExport: Boolean,
        minDim: Float,
    ) {
        if (bitmap != null && media != null) {
            val saveCount = canvas.save()
            if (cornerRadius > 0.5f) {
                val clipPath = Path().apply {
                    addRoundRect(slotRect, cornerRadius, cornerRadius, Path.Direction.CW)
                }
                canvas.clipPath(clipPath)
            } else {
                canvas.clipRect(slotRect)
            }
            drawCenterCroppedBitmap(canvas, bitmap, slotRect, media.panX, media.panY, media.zoom)
            canvas.restoreToCount(saveCount)

            // Crisp white matte hairline when white seams are paired with dark charcoal paper
            if ((seam == SeamStyle.THIN_WHITE || seam == SeamStyle.WIDE_WHITE) &&
                background == PaperBackground.CHARCOAL
            ) {
                strokePaint.color = 0xE6FDFDFB.toInt()
                strokePaint.strokeWidth = (minDim * if (seam == SeamStyle.WIDE_WHITE) 0.008f else 0.004f)
                canvas.drawRoundRect(slotRect, cornerRadius, cornerRadius, strokePaint)
            }
        } else if (!isExport) {
            drawEmptySlotPlaceholder(canvas, slotRect, cornerRadius, background, minDim)
        }
    }

    private fun drawTornPaperSlot(
        canvas: Canvas,
        slotRect: RectF,
        tearPath: Path,
        bitmap: Bitmap?,
        media: SlotMedia?,
        background: PaperBackground,
        isExport: Boolean,
        minDim: Float,
    ) {
        if (bitmap != null && media != null) {
            // Subtle offset drop shadow behind torn paper photo piece
            canvas.save()
            canvas.translate(minDim * 0.004f, minDim * 0.006f)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x2E000000
                maskFilter = BlurMaskFilter((minDim * 0.009f).coerceAtLeast(2f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.drawPath(tearPath, shadowPaint)
            canvas.restore()

            // Torn white paper fiber rim
            val fiberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (minDim * 0.007f).coerceAtLeast(2f)
                color = 0xFFF7F4EC.toInt()
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawPath(tearPath, fiberPaint)

            // Clipped photo
            val saveCount = canvas.save()
            canvas.clipPath(tearPath)
            drawCenterCroppedBitmap(canvas, bitmap, slotRect, media.panX, media.panY, media.zoom)
            canvas.restoreToCount(saveCount)
        } else if (!isExport) {
            val saveCount = canvas.save()
            canvas.clipPath(tearPath)
            drawEmptySlotPlaceholder(canvas, slotRect, 0f, background, minDim)
            canvas.restoreToCount(saveCount)
        }
    }

    private fun drawEmptySlotPlaceholder(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        background: PaperBackground,
        @Suppress("UNUSED_PARAMETER") minDim: Float,
    ) {
        val isDark = background == PaperBackground.CHARCOAL
        solidPaint.color = if (isDark) 0x16FFFFFF else 0x0C2E523D
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, solidPaint)
    }

    private fun buildTornPaperPath(
        rect: RectF,
        seed: Int,
        tearLeft: Boolean,
        tearTop: Boolean,
        tearRight: Boolean,
        tearBottom: Boolean,
        amplitude: Float,
    ): Path {
        val path = Path()
        val step = (amplitude * 1.9f).coerceAtLeast(6f)
        path.moveTo(rect.left, rect.top)

        // Top edge (left -> right)
        if (tearTop) {
            appendJaggedEdge(path, rect.left, rect.top, rect.right, rect.top, step, amplitude, seed xor 0x101)
        } else {
            path.lineTo(rect.right, rect.top)
        }

        // Right edge (top -> bottom)
        if (tearRight) {
            appendJaggedEdge(path, rect.right, rect.top, rect.right, rect.bottom, step, amplitude, seed xor 0x202)
        } else {
            path.lineTo(rect.right, rect.bottom)
        }

        // Bottom edge (right -> left)
        if (tearBottom) {
            appendJaggedEdge(path, rect.right, rect.bottom, rect.left, rect.bottom, step, amplitude, seed xor 0x303)
        } else {
            path.lineTo(rect.left, rect.bottom)
        }

        // Left edge (bottom -> top)
        if (tearLeft) {
            appendJaggedEdge(path, rect.left, rect.bottom, rect.left, rect.top, step, amplitude, seed xor 0x404)
        } else {
            path.lineTo(rect.left, rect.top)
        }

        path.close()
        return path
    }

    private fun appendJaggedEdge(
        path: Path,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        step: Float,
        amplitude: Float,
        seed: Int,
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        val len = kotlin.math.hypot(dx, dy)
        if (len < step) {
            path.lineTo(x1, y1)
            return
        }
        val segments = max(3, (len / step).roundToInt())
        val nx = -dy / len
        val ny = dx / len
        for (i in 1 until segments) {
            val t = i.toFloat() / segments.toFloat()
            val hash = deterministicHash(seed + i * 7919)
            val jitter = ((hash and 0xFF) / 255f - 0.5f) * 2f * amplitude
            val px = x0 + dx * t + nx * jitter
            val py = y0 + dy * t + ny * jitter
            path.lineTo(px, py)
        }
        path.lineTo(x1, y1)
    }

    private fun deterministicHash(x: Int): Int {
        var v = x
        v = ((v ushr 16) xor v) * 0x45d9f3b
        v = ((v ushr 16) xor v) * 0x45d9f3b
        return (v ushr 16) xor v
    }

    private fun drawBinderRings(
        canvas: Canvas,
        bounds: RectF,
        dividers: List<DividerHandle>,
        minDim: Float,
    ) {
        val ringSpacing = minDim * 0.088f
        val holeRadius = minDim * 0.011f
        val holeOffset = minDim * 0.025f
        val wireWidth = (minDim * 0.0068f).coerceAtLeast(2.2f)

        val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFF2B312D.toInt()
        }
        val holeRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = (minDim * 0.002f).coerceAtLeast(1f)
            color = 0x66FFFFFF
        }
        val shadowWirePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = wireWidth * 1.2f
            color = 0x3A000000
        }
        val metallicWirePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = wireWidth
        }
        val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = wireWidth * 0.32f
            color = 0xCCFFFFFF.toInt()
        }

        for (divider in dividers) {
            val sx = bounds.left + divider.startX * bounds.width()
            val sy = bounds.top + divider.startY * bounds.height()
            val ex = bounds.left + divider.endX * bounds.width()
            val ey = bounds.top + divider.endY * bounds.height()

            val length = if (divider.axis == SplitAxis.VERTICAL) abs(ey - sy) else abs(ex - sx)
            val count = max(2, (length / ringSpacing).toInt())
            val pad = length / (count + 1f)

            for (i in 1..count) {
                val t = (pad * i) / length.coerceAtLeast(1f)
                val cx = sx + (ex - sx) * t
                val cy = sy + (ey - sy) * t

                if (divider.axis == SplitAxis.VERTICAL) {
                    // Punched holes on left & right of vertical seam
                    canvas.drawCircle(cx - holeOffset, cy, holeRadius, holePaint)
                    canvas.drawCircle(cx - holeOffset, cy, holeRadius, holeRimPaint)
                    canvas.drawCircle(cx + holeOffset, cy, holeRadius, holePaint)
                    canvas.drawCircle(cx + holeOffset, cy, holeRadius, holeRimPaint)

                    // Twin spiral metal loops arching horizontally
                    val twinOffset = holeRadius * 0.58f
                    for (deltaY in floatArrayOf(-twinOffset, twinOffset)) {
                        val yPos = cy + deltaY
                        val x1 = cx - holeOffset
                        val x2 = cx + holeOffset
                        metallicWirePaint.shader = LinearGradient(
                            x1, yPos, x2, yPos,
                            intArrayOf(0xFF6B7370.toInt(), 0xFFD9DFDC.toInt(), 0xFF8B9390.toInt()),
                            floatArrayOf(0f, 0.45f, 1f),
                            Shader.TileMode.CLAMP,
                        )
                        canvas.drawLine(x1, yPos + wireWidth * 0.5f, x2, yPos + wireWidth * 0.5f, shadowWirePaint)
                        canvas.drawLine(x1, yPos, x2, yPos, metallicWirePaint)
                        canvas.drawLine(x1 + wireWidth, yPos - wireWidth * 0.2f, x2 - wireWidth, yPos - wireWidth * 0.2f, specPaint)
                    }
                } else {
                    // Punched holes above & below horizontal seam
                    canvas.drawCircle(cx, cy - holeOffset, holeRadius, holePaint)
                    canvas.drawCircle(cx, cy - holeOffset, holeRadius, holeRimPaint)
                    canvas.drawCircle(cx, cy + holeOffset, holeRadius, holePaint)
                    canvas.drawCircle(cx, cy + holeOffset, holeRadius, holeRimPaint)

                    val twinOffset = holeRadius * 0.58f
                    for (deltaX in floatArrayOf(-twinOffset, twinOffset)) {
                        val xPos = cx + deltaX
                        val y1 = cy - holeOffset
                        val y2 = cy + holeOffset
                        metallicWirePaint.shader = LinearGradient(
                            xPos, y1, xPos, y2,
                            intArrayOf(0xFF6B7370.toInt(), 0xFFD9DFDC.toInt(), 0xFF8B9390.toInt()),
                            floatArrayOf(0f, 0.45f, 1f),
                            Shader.TileMode.CLAMP,
                        )
                        canvas.drawLine(xPos + wireWidth * 0.5f, y1, xPos + wireWidth * 0.5f, y2, shadowWirePaint)
                        canvas.drawLine(xPos, y1, xPos, y2, metallicWirePaint)
                        canvas.drawLine(xPos - wireWidth * 0.2f, y1 + wireWidth, xPos - wireWidth * 0.2f, y2 - wireWidth, specPaint)
                    }
                }
            }
        }
    }

    private fun drawCenterCroppedBitmap(
        canvas: Canvas,
        bitmap: Bitmap,
        dest: RectF,
        panX: Float,
        panY: Float,
        zoom: Float,
    ) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val clampedZoom = zoom.coerceIn(0.6f, 5f)
        val baseScale = max(dest.width() / bw, dest.height() / bh)
        val scale = baseScale * clampedZoom

        val scaledW = bw * scale
        val scaledH = bh * scale
        val offsetX = dest.centerX() - scaledW * 0.5f + panX * dest.width()
        val offsetY = dest.centerY() - scaledH * 0.5f + panY * dest.height()

        val matrix = Matrix().apply {
            postScale(scale, scale)
            postTranslate(offsetX, offsetY)
        }
        canvas.drawBitmap(bitmap, matrix, bitmapPaint)
    }

    // -------------------------------------------------------------------------
    // Cutout Sticker Layer
    // -------------------------------------------------------------------------

    private fun drawCutoutStickerLayer(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        layer: CutoutStickerLayer,
        assetStore: AssetStore,
        frameIndex: Int,
        progress: Float,
        isExport: Boolean,
    ) {
        val asset = assetStore.getAsset(layer.assetId)
        val totalAssetFrames = asset?.frameCount ?: layer.frameCount
        val resolvedFrame = if (layer.isDynamic) {
            LiveFrameResolver.resolveFrameIndex(frameIndex, layer.coverFrameIndex, totalAssetFrames)
        } else {
            0
        }
        val rawSource = assetStore.getFrameBitmap(
            assetId = layer.assetId,
            frameIndex = resolvedFrame,
            allowDiskRead = isExport || !layer.isDynamic,
        ) ?: return
        val normalizedFrame = resolvedFrame
        val source = if (layer.effect == StickerEffectType.FALSE_COLOR) {
            getOrCreateFalseColorBitmap(
                assetId = layer.assetId,
                frameIndex = normalizedFrame,
                source = rawSource,
                preset = layer.falseColorPreset,
                intensity = layer.effectIntensity,
            )
        } else {
            rawSource
        }

        val targetLong = minDim * layer.scale.coerceIn(0.08f, 3.0f)
        val srcLong = max(source.width, source.height).toFloat().coerceAtLeast(1f)
        val baseScale = targetLong / srcLong
        val drawW = source.width * baseScale
        val drawH = source.height * baseScale

        val cx = layer.x * width
        val cy = layer.y * height

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(layer.rotationDeg)

        val baseRect = RectF(-drawW * 0.5f, -drawH * 0.5f, drawW * 0.5f, drawH * 0.5f)

        // 1. Special back-layer motion / echo / stretch effects
        when (layer.effect) {
            StickerEffectType.AFTERIMAGE_SOFT -> {
                drawAfterimageEffect(
                    canvas = canvas,
                    assetId = layer.assetId,
                    frameIndex = normalizedFrame,
                    bitmap = source,
                    baseRect = baseRect,
                    targetLong = targetLong,
                    angleDeg = layer.effectAngleDeg,
                    intensity = layer.effectIntensity,
                    progress = progress,
                    isStreak = false,
                )
            }
            StickerEffectType.AFTERIMAGE_STREAK -> {
                drawAfterimageEffect(
                    canvas = canvas,
                    assetId = layer.assetId,
                    frameIndex = normalizedFrame,
                    bitmap = source,
                    baseRect = baseRect,
                    targetLong = targetLong,
                    angleDeg = layer.effectAngleDeg,
                    intensity = layer.effectIntensity,
                    progress = progress,
                    isStreak = true,
                )
            }
            StickerEffectType.PIXEL_STRETCH -> {
                drawPixelStretchEffect(
                    canvas = canvas,
                    assetId = layer.assetId,
                    frameIndex = normalizedFrame,
                    bitmap = source,
                    baseRect = baseRect,
                    angleDeg = layer.effectAngleDeg,
                    intensity = layer.effectIntensity,
                )
            }
            else -> Unit
        }

        // 2. Render ASCII style directly if active
        if (layer.effect == StickerEffectType.ASCII) {
            val asciiBmp = getOrCreateAsciiBitmap(
                assetId = layer.assetId,
                frameIndex = normalizedFrame,
                source = source,
                density = layer.asciiDensity,
                style = layer.asciiStyle,
                invert = layer.asciiInvert,
                tintArgb = layer.asciiTintArgb,
            )
            if (layer.shadowEnabled) {
                val shadowRect = RectF(baseRect).apply { offset(0f, minDim * 0.008f) }
                val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = 0x33000000
                    maskFilter = BlurMaskFilter((minDim * 0.012f).coerceAtLeast(2f), BlurMaskFilter.Blur.NORMAL)
                }
                canvas.drawRoundRect(shadowRect, minDim * 0.018f, minDim * 0.018f, shadowPaint)
            }
            canvas.drawBitmap(asciiBmp, null, baseRect, bitmapPaint)
            canvas.restore()
            return
        }

        // 3. Bordered sticker silhouette (cached) or raw cutout
        val borderStyle = layer.effectiveBorderStyle()
        val borderPx = if (borderStyle != StickerBorderStyle.NONE) {
            (srcLong * layer.borderWidthRatio.coerceIn(0.008f, 0.10f)).roundToInt().coerceIn(3, 56)
        } else if (layer.effect == StickerEffectType.EDGE_FIT) {
            (srcLong * 0.014f).roundToInt().coerceIn(2, 16)
        } else {
            0
        }

        val borderColor = if (borderStyle != StickerBorderStyle.NONE) {
            layer.borderColorArgb.toInt()
        } else {
            0xE6FFFFFF.toInt()
        }

        val effectiveStyle = if (borderStyle != StickerBorderStyle.NONE) borderStyle else StickerBorderStyle.WHITE
        val stickerBitmap = if (borderPx > 0) {
            getOrCreateBorderedSticker(
                assetId = layer.assetId,
                frameIndex = normalizedFrame,
                source = source,
                borderPx = borderPx,
                borderColor = borderColor,
                borderStyle = effectiveStyle,
                glossEdge = layer.effect == StickerEffectType.EDGE_FIT,
            )
        } else {
            source
        }

        val extraPad = if (borderPx > 0) (borderPx + 4) * baseScale else 0f
        val drawRect = RectF(
            -drawW * 0.5f - extraPad,
            -drawH * 0.5f - extraPad,
            drawW * 0.5f + extraPad,
            drawH * 0.5f + extraPad,
        )

        // 4. Soft offset drop shadow
        if (layer.shadowEnabled || layer.effect == StickerEffectType.EDGE_FIT) {
            val shadowAlpha = if (layer.effect == StickerEffectType.EDGE_FIT) 0x42 else 0x34
            val shadowOffsetY = minDim * if (layer.effect == StickerEffectType.EDGE_FIT) 0.006f else 0.011f
            val shadowBlur = (minDim * if (layer.effect == StickerEffectType.EDGE_FIT) 0.008f else 0.015f).coerceAtLeast(2f)
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = PorterDuffColorFilter(Color.argb(shadowAlpha, 18, 26, 21), PorterDuff.Mode.SRC_IN)
                maskFilter = BlurMaskFilter(shadowBlur, BlurMaskFilter.Blur.NORMAL)
            }
            val shadowRect = RectF(drawRect).apply { offset(0f, shadowOffsetY) }
            canvas.drawBitmap(stickerBitmap, null, shadowRect, shadowPaint)
        }

        // 5. Main foreground sticker
        canvas.drawBitmap(stickerBitmap, null, drawRect, bitmapPaint)
        canvas.restore()
    }

    private fun drawAfterimageEffect(
        canvas: Canvas,
        assetId: String,
        frameIndex: Int,
        bitmap: Bitmap,
        baseRect: RectF,
        targetLong: Float,
        angleDeg: Float,
        intensity: Float,
        progress: Float,
        isStreak: Boolean,
    ) {
        val strength = intensity.coerceIn(0.08f, 1.0f)
        val rad = angleDeg * (PI / 180.0)
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()
        val pulse = 0.90f + 0.10f * sin(progress * 2.0 * PI).toFloat()

        val halfW = (bitmap.width / 2).coerceIn(32, 360)
        val halfH = (bitmap.height / 2).coerceIn(32, 360)
        val blurRadius = if (isStreak) 7 else 5
        val pad = blurRadius + 3
        val glowBitmap = getOrCreateAfterimageGlowBitmap(
            assetId = assetId,
            frameIndex = frameIndex,
            source = bitmap,
            halfW = halfW,
            halfH = halfH,
            blurRadius = blurRadius,
            pad = pad,
            isStreak = isStreak,
        )

        val padX = baseRect.width() * (pad.toFloat() / halfW.toFloat())
        val padY = baseRect.height() * (pad.toFloat() / halfH.toFloat())
        val glowBaseRect = RectF(
            baseRect.left - padX,
            baseRect.top - padY,
            baseRect.right + padX,
            baseRect.bottom + padY,
        )

        val maxDistance = targetLong * (if (isStreak) 0.13f else 0.085f) * strength * pulse

        // Layer 1 (farther cool soft glow)
        val coolAlpha = ((if (isStreak) 76f else 62f) * (0.45f + 0.55f * strength)).roundToInt().coerceIn(22, 86)
        val coolRect = RectF(glowBaseRect).apply { offset(dirX * maxDistance, dirY * maxDistance) }
        val coolPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = coolAlpha
            colorFilter = PorterDuffColorFilter(
                if (isStreak) Color.argb(122, 166, 232, 224) else Color.argb(115, 158, 212, 222),
                PorterDuff.Mode.SRC_ATOP,
            )
        }
        canvas.drawBitmap(glowBitmap, null, coolRect, coolPaint)

        // Layer 2 (nearer warm soft glow)
        val warmFactor = if (isStreak) 0.48f else -0.45f
        val warmAlpha = ((if (isStreak) 102f else 82f) * (0.45f + 0.55f * strength)).roundToInt().coerceIn(28, 108)
        val warmRect = RectF(glowBaseRect).apply {
            offset(dirX * maxDistance * warmFactor, dirY * maxDistance * warmFactor)
        }
        val warmPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = warmAlpha
            colorFilter = PorterDuffColorFilter(
                if (isStreak) Color.argb(120, 255, 226, 178) else Color.argb(112, 248, 214, 176),
                PorterDuff.Mode.SRC_ATOP,
            )
        }
        canvas.drawBitmap(glowBitmap, null, warmRect, warmPaint)
    }

    private fun getOrCreateAfterimageGlowBitmap(
        assetId: String,
        frameIndex: Int,
        source: Bitmap,
        halfW: Int,
        halfH: Int,
        blurRadius: Int,
        pad: Int,
        isStreak: Boolean,
    ): Bitmap {
        val key = "afterglow_${assetId}_${frameIndex}_${System.identityHashCode(source)}_${isStreak}"
        effectBitmapCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
        }
        val outW = halfW + pad * 2
        val outH = halfH + pad * 2
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(
            source,
            null,
            RectF(pad.toFloat(), pad.toFloat(), (pad + halfW).toFloat(), (pad + halfH).toFloat()),
            bitmapPaint,
        )
        fastBoxBlurInPlace(out, blurRadius, passes = 1, blurAlpha = true)
        effectBitmapCache.put(key, out)
        return out
    }

    private fun getOrCreateBorderedSticker(
        assetId: String,
        frameIndex: Int,
        source: Bitmap,
        borderPx: Int,
        borderColor: Int,
        borderStyle: StickerBorderStyle,
        glossEdge: Boolean,
    ): Bitmap {
        val key = "border_${assetId}_${frameIndex}_${System.identityHashCode(source)}_${borderPx}_${borderColor}_${borderStyle.ordinal}_${glossEdge}"
        effectBitmapCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
        }

        val pad = borderPx + 4
        val outW = source.width + pad * 2
        val outH = source.height + pad * 2
        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)

        val alphaMask = source.extractAlpha()
        val effectiveFillColor = when (borderStyle) {
            StickerBorderStyle.PATCH_STITCH -> 0xFFF7F3E8.toInt()
            StickerBorderStyle.TORN_PAPER -> 0xFFFAF8F2.toInt()
            else -> borderColor
        }
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            color = effectiveFillColor
        }

        val outerSteps = if (borderStyle == StickerBorderStyle.TORN_PAPER) 24 else 16
        for (s in 0 until outerSteps) {
            val angle = (2.0 * PI * s) / outerSteps
            val radiusJitter = if (borderStyle == StickerBorderStyle.TORN_PAPER) {
                val h = deterministicHash(s * 97 + assetId.hashCode()) and 0xFF
                borderPx * (0.76f + (h / 255f) * 0.48f)
            } else {
                borderPx.toFloat()
            }
            val ox = (cos(angle) * radiusJitter).toFloat()
            val oy = (sin(angle) * radiusJitter).toFloat()
            c.drawBitmap(alphaMask, pad + ox, pad + oy, ringPaint)
        }
        if (borderPx > 6) {
            val innerRadius = borderPx * 0.52f
            for (s in 0 until 8) {
                val angle = (2.0 * PI * s) / 8.0
                val ox = (cos(angle) * innerRadius).toFloat()
                val oy = (sin(angle) * innerRadius).toFloat()
                c.drawBitmap(alphaMask, pad + ox, pad + oy, ringPaint)
            }
        }
        c.drawBitmap(alphaMask, pad.toFloat(), pad.toFloat(), ringPaint)

        // Embroidered stitch dots around the patch rim for PATCH_STITCH
        if (borderStyle == StickerBorderStyle.PATCH_STITCH) {
            val stitchPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = 0x99354F3E.toInt()
            }
            val stitchR = (borderPx * 0.64f).coerceAtLeast(2f)
            for (s in 0 until 12) {
                if (s % 2 == 0) {
                    val angle = (2.0 * PI * s) / 12.0
                    c.drawBitmap(
                        alphaMask,
                        pad + (cos(angle) * stitchR).toFloat(),
                        pad + (sin(angle) * stitchR).toFloat(),
                        stitchPaint,
                    )
                }
            }
            val innerClean = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                color = effectiveFillColor
            }
            val innerR = (borderPx * 0.34f).coerceAtLeast(1f)
            for (s in 0 until 8) {
                val angle = (2.0 * PI * s) / 8.0
                c.drawBitmap(
                    alphaMask,
                    pad + (cos(angle) * innerR).toFloat(),
                    pad + (sin(angle) * innerR).toFloat(),
                    innerClean,
                )
            }
        }
        alphaMask.recycle()

        // Draw crisp original foreground centered on top of the border
        c.drawBitmap(source, pad.toFloat(), pad.toFloat(), bitmapPaint)

        effectBitmapCache.put(key, out)
        return out
    }

    private fun getOrCreateAsciiBitmap(
        assetId: String,
        frameIndex: Int,
        source: Bitmap,
        density: Float,
        style: AsciiStyle,
        invert: Boolean,
        tintArgb: Long?,
    ): Bitmap {
        val bucket = (density.coerceIn(0f, 1f) * 10f).roundToInt()
        val key = "ascii_${assetId}_${frameIndex}_${System.identityHashCode(source)}_${style.ordinal}_${bucket}_${invert}_${tintArgb ?: 0L}"
        effectBitmapCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
        }

        val outW = source.width.coerceIn(120, 720)
        val outH = (source.height.toFloat() * (outW.toFloat() / source.width.coerceAtLeast(1)))
            .roundToInt()
            .coerceIn(120, 720)

        val cols = (18 + bucket * 3).coerceIn(16, 48)
        val cellW = outW.toFloat() / cols.toFloat()
        val cellH = if (style == AsciiStyle.DOTS) cellW else cellW * 1.15f
        val rows = max(8, (outH / cellH).toInt())

        val sampled = Bitmap.createScaledBitmap(source, cols, rows, true)
        val pixels = IntArray(cols * rows)
        sampled.getPixels(pixels, 0, cols, 0, 0, cols, rows)
        sampled.recycle()

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)

        val cellBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (invert) 0xDDF4F5F0.toInt() else 0xD4141A16.toInt()
        }
        val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = cellH * 0.90f
            textAlign = Paint.Align.CENTER
        }
        val ramp = when (style) {
            AsciiStyle.CLASSIC -> ASCII_RAMP_CLASSIC
            AsciiStyle.STAR -> ASCII_RAMP_STAR
            AsciiStyle.DIGITS -> ASCII_RAMP_DIGITS
            AsciiStyle.DOTS -> ASCII_RAMP_CLASSIC
        }
        val cellRect = RectF()
        val corner = cellW * 0.22f
        val tintColor = tintArgb?.toInt()

        for (r in 0 until rows) {
            val rowOffset = r * cols
            val top = r * cellH
            for (col in 0 until cols) {
                val pixel = pixels[rowOffset + col]
                val a = (pixel ushr 24) and 0xFF
                if (a < 48) continue

                val red = (pixel ushr 16) and 0xFF
                val green = (pixel ushr 8) and 0xFF
                val blue = pixel and 0xFF
                var lum = (0.299f * red + 0.587f * green + 0.114f * blue) / 255f
                if (invert) lum = 1f - lum

                val left = col * cellW
                cellRect.set(left, top, left + cellW + 0.5f, top + cellH + 0.5f)
                cellBgPaint.alpha = ((a / 255f) * 212f).roundToInt().coerceIn(40, 224)
                c.drawRoundRect(cellRect, corner, corner, cellBgPaint)

                val fgColor = if (tintColor != null) {
                    val scale = 0.45f + lum * 0.55f
                    Color.argb(
                        a,
                        (Color.red(tintColor) * scale).roundToInt().coerceIn(0, 255),
                        (Color.green(tintColor) * scale).roundToInt().coerceIn(0, 255),
                        (Color.blue(tintColor) * scale).roundToInt().coerceIn(0, 255),
                    )
                } else if (invert) {
                    Color.argb(a, (red * 0.75f).roundToInt(), (green * 0.75f).roundToInt(), (blue * 0.75f).roundToInt())
                } else {
                    Color.argb(a, (red + 42).coerceAtMost(255), (green + 42).coerceAtMost(255), (blue + 42).coerceAtMost(255))
                }
                glyphPaint.color = fgColor

                if (style == AsciiStyle.DOTS) {
                    val dotR = (min(cellW, cellH) * (0.14f + lum * 0.34f)).coerceAtLeast(1.2f)
                    c.drawCircle(left + cellW * 0.5f, top + cellH * 0.5f, dotR, glyphPaint)
                } else {
                    val charIdx = (lum * (ramp.length - 1)).roundToInt().coerceIn(0, ramp.lastIndex)
                    c.drawText(ramp[charIdx].toString(), left + cellW * 0.5f, top + cellH * 0.80f, glyphPaint)
                }
            }
        }

        effectBitmapCache.put(key, out)
        return out
    }

    private fun getOrCreateFalseColorBitmap(
        assetId: String,
        frameIndex: Int,
        source: Bitmap,
        preset: FalseColorPreset,
        intensity: Float,
    ): Bitmap {
        val bucket = (intensity * 20f).roundToInt().coerceIn(1, 20)
        val srcId = System.identityHashCode(source)
        val key = "fc_${assetId}_${frameIndex}_${srcId}_${preset.ordinal}_$bucket"
        effectBitmapCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
        }
        val maxDim = 720
        val scale = (maxDim.toFloat() / max(source.width, source.height).coerceAtLeast(1)).coerceAtMost(1f)
        val w = (source.width * scale).roundToInt().coerceAtLeast(1)
        val h = (source.height * scale).roundToInt().coerceAtLeast(1)
        val out = if (scale < 0.999f) {
            Bitmap.createScaledBitmap(source, w, h, true)
        } else {
            source.copy(Bitmap.Config.ARGB_8888, true)
        }
        val px = IntArray(w * h)
        out.getPixels(px, 0, w, 0, 0, w, h)
        FalseColorLut.applyToPixels(px, preset, intensity)
        out.setPixels(px, 0, w, 0, 0, w, h)
        effectBitmapCache.put(key, out)
        return out
    }

    private fun drawPixelStretchEffect(
        canvas: Canvas,
        assetId: String,
        frameIndex: Int,
        bitmap: Bitmap,
        baseRect: RectF,
        angleDeg: Float,
        intensity: Float,
    ) {
        val bucket = (intensity * 16f).roundToInt().coerceIn(1, 16)
        val angleBucket = (angleDeg / 5f).roundToInt() * 5
        val srcId = System.identityHashCode(bitmap)
        val key = "pstretch_${assetId}_${frameIndex}_${srcId}_${angleBucket}_$bucket"
        val stretchRatio = 0.24f + intensity.coerceIn(0.05f, 1f) * 0.72f

        val trailBmp = effectBitmapCache.get(key)?.takeIf { !it.isRecycled } ?: run {
            val proxyMax = 320
            val srcMax = max(bitmap.width, bitmap.height).coerceAtLeast(1)
            val s = (proxyMax.toFloat() / srcMax).coerceAtMost(1f)
            val pw = (bitmap.width * s).roundToInt().coerceAtLeast(8)
            val ph = (bitmap.height * s).roundToInt().coerceAtLeast(8)
            val trailLen = (max(pw, ph) * stretchRatio).roundToInt().coerceIn(16, 260)
            // Square aligned buffer so rotating by -angleDeg never clips subject corners
            val diag = kotlin.math.hypot(pw.toDouble(), ph.toDouble()).roundToInt().coerceAtLeast(16)
            val alignedW = diag + trailLen
            val alignedH = diag
            val aligned = Bitmap.createBitmap(alignedW, alignedH, Bitmap.Config.ARGB_8888)
            val ac = Canvas(aligned)
            ac.save()
            ac.translate(diag * 0.5f, diag * 0.5f)
            ac.rotate(-angleBucket.toFloat())
            ac.drawBitmap(bitmap, null, RectF(-pw * 0.5f, -ph * 0.5f, pw * 0.5f, ph * 0.5f), bitmapPaint)
            ac.restore()

            val px = IntArray(alignedW * alignedH)
            aligned.getPixels(px, 0, alignedW, 0, 0, alignedW, alignedH)
            for (y in 0 until alignedH) {
                val rowOff = y * alignedW
                // Locate rightmost opaque subject edge pixel on this scanline
                var edgeX = -1
                for (x in diag - 1 downTo 0) {
                    val a = (px[rowOff + x] ushr 24) and 0xFF
                    if (a >= 165) {
                        edgeX = x
                        break
                    }
                }
                if (edgeX < 0) continue
                // Average 3px inward for clean streak color (avoids edge noise)
                var sr = 0
                var sg = 0
                var sb = 0
                var cnt = 0
                for (k in 0..2) {
                    val sx = (edgeX - k).coerceAtLeast(0)
                    val c = px[rowOff + sx]
                    if (((c ushr 24) and 0xFF) >= 165) {
                        sr += (c ushr 16) and 0xFF
                        sg += (c ushr 8) and 0xFF
                        sb += c and 0xFF
                        cnt++
                    }
                }
                if (cnt == 0) continue
                val rgb = ((sr / cnt) shl 16) or ((sg / cnt) shl 8) or (sb / cnt)
                val endX = min(alignedW - 1, edgeX + trailLen)
                val span = (endX - edgeX).coerceAtLeast(1).toFloat()
                for (x in (edgeX + 1)..endX) {
                    val t = (x - edgeX) / span
                    val fade = (1f - t) * (1f - t)
                    val alpha = (fade * 235f).roundToInt().coerceIn(0, 255)
                    px[rowOff + x] = (alpha shl 24) or rgb
                }
            }
            aligned.setPixels(px, 0, alignedW, 0, 0, alignedW, alignedH)
            aligned.also { effectBitmapCache.put(key, it) }
        }

        val scale = max(baseRect.width(), baseRect.height()) / max(bitmap.width, bitmap.height).coerceAtLeast(1)
        val proxyMax = 320f
        val srcMax = max(bitmap.width, bitmap.height).coerceAtLeast(1).toFloat()
        val s = (proxyMax / srcMax).coerceAtMost(1f)
        val diagPx = kotlin.math.hypot((bitmap.width * s).toDouble(), (bitmap.height * s).toDouble()).toFloat()
        val invS = if (s > 0f) scale / s else scale
        val halfDiag = diagPx * 0.5f * invS
        val trailW = trailBmp.width * invS
        val trailH = trailBmp.height * invS

        canvas.save()
        canvas.rotate(angleBucket.toFloat())
        val dst = RectF(-halfDiag, -trailH * 0.5f, -halfDiag + trailW, trailH * 0.5f)
        canvas.drawBitmap(trailBmp, null, dst, bitmapPaint)
        canvas.restore()
    }

    // -------------------------------------------------------------------------
    // Photo Card Layer (Raw Photo & Now Playing music widget)
    // -------------------------------------------------------------------------

    private fun drawPhotoCardLayer(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        layer: PhotoCardLayer,
        assetStore: AssetStore,
        frameIndex: Int,
        isExport: Boolean,
    ) {
        val totalAssetFrames = assetStore.getAsset(layer.assetId)?.frameCount ?: layer.frameCount
        val resolvedFrame = if (layer.isDynamic) {
            LiveFrameResolver.resolveFrameIndex(frameIndex, layer.coverFrameIndex, totalAssetFrames)
        } else {
            0
        }
        val bitmap = assetStore.getFrameBitmap(
            assetId = layer.assetId,
            frameIndex = resolvedFrame,
            allowDiskRead = isExport || !layer.isDynamic,
        ) ?: return
        val cardW = minDim * layer.scale.coerceIn(0.18f, 1.5f)

        canvas.save()
        canvas.translate(layer.x * width, layer.y * height)
        canvas.rotate(layer.rotationDeg)

        when (layer.style) {
            PhotoCardStyle.MINIMAL -> drawMinimalPhotoCard(canvas, bitmap, cardW, layer.shadowEnabled, minDim)
            PhotoCardStyle.THIN_BORDER -> drawRawPhotoCard(canvas, bitmap, cardW, layer.shadowEnabled, minDim)
            PhotoCardStyle.POLAROID -> drawPolaroidPhotoCard(canvas, bitmap, cardW, layer.shadowEnabled, minDim)
            PhotoCardStyle.FILM -> drawFilmPhotoCard(canvas, bitmap, cardW, layer.shadowEnabled, minDim)
            PhotoCardStyle.NOW_PLAYING -> drawNowPlayingCard(canvas, bitmap, cardW, layer, minDim)
        }

        canvas.restore()
    }

    private fun drawMinimalPhotoCard(
        canvas: Canvas,
        bitmap: Bitmap,
        cardW: Float,
        shadowEnabled: Boolean,
        minDim: Float,
    ) {
        val ratio = (bitmap.height.toFloat() / bitmap.width.toFloat().coerceAtLeast(1f)).coerceIn(0.65f, 1.45f)
        val cardH = cardW * ratio
        val radius = cardW * 0.045f
        val cardRect = RectF(-cardW * 0.5f, -cardH * 0.5f, cardW * 0.5f, cardH * 0.5f)

        if (shadowEnabled) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x30000000
                maskFilter = BlurMaskFilter((minDim * 0.016f).coerceAtLeast(3f), BlurMaskFilter.Blur.NORMAL)
            }
            val shadowRect = RectF(cardRect).apply { offset(0f, minDim * 0.010f) }
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        }

        val save = canvas.save()
        val clip = Path().apply { addRoundRect(cardRect, radius, radius, Path.Direction.CW) }
        canvas.clipPath(clip)
        drawCenterCroppedBitmap(canvas, bitmap, cardRect, 0f, 0f, 1f)
        canvas.restoreToCount(save)
    }

    private fun drawPolaroidPhotoCard(
        canvas: Canvas,
        bitmap: Bitmap,
        cardW: Float,
        shadowEnabled: Boolean,
        minDim: Float,
    ) {
        val sidePad = cardW * 0.062f
        val bottomChin = cardW * 0.21f
        val photoW = cardW - sidePad * 2f
        val ratio = (bitmap.height.toFloat() / bitmap.width.toFloat().coerceAtLeast(1f)).coerceIn(0.78f, 1.18f)
        val photoH = photoW * ratio
        val cardH = sidePad + photoH + bottomChin
        val radius = cardW * 0.025f
        val cardRect = RectF(-cardW * 0.5f, -cardH * 0.5f, cardW * 0.5f, cardH * 0.5f)
        val photoRect = RectF(
            cardRect.left + sidePad,
            cardRect.top + sidePad,
            cardRect.right - sidePad,
            cardRect.top + sidePad + photoH,
        )

        if (shadowEnabled) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x3C0F1712
                maskFilter = BlurMaskFilter((minDim * 0.020f).coerceAtLeast(3f), BlurMaskFilter.Blur.NORMAL)
            }
            val shadowRect = RectF(cardRect).apply { offset(0f, minDim * 0.013f) }
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        }

        solidPaint.color = 0xFFFAF9F4.toInt()
        canvas.drawRoundRect(cardRect, radius, radius, solidPaint)

        val save = canvas.save()
        canvas.clipRect(photoRect)
        drawCenterCroppedBitmap(canvas, bitmap, photoRect, 0f, 0f, 1f)
        canvas.restoreToCount(save)

        strokePaint.color = 0x1E1E2621
        strokePaint.strokeWidth = (minDim * 0.002f).coerceAtLeast(1f)
        canvas.drawRect(photoRect, strokePaint)
        canvas.drawRoundRect(cardRect, radius, radius, strokePaint)
    }

    private fun drawFilmPhotoCard(
        canvas: Canvas,
        bitmap: Bitmap,
        cardW: Float,
        shadowEnabled: Boolean,
        minDim: Float,
    ) {
        val sideRail = cardW * 0.105f
        val topPad = cardW * 0.055f
        val bottomPad = cardW * 0.085f
        val photoW = cardW - sideRail * 2f
        val ratio = (bitmap.height.toFloat() / bitmap.width.toFloat().coerceAtLeast(1f)).coerceIn(0.68f, 1.35f)
        val photoH = photoW * ratio
        val cardH = topPad + photoH + bottomPad
        val radius = cardW * 0.025f
        val cardRect = RectF(-cardW * 0.5f, -cardH * 0.5f, cardW * 0.5f, cardH * 0.5f)
        val photoRect = RectF(
            cardRect.left + sideRail,
            cardRect.top + topPad,
            cardRect.right - sideRail,
            cardRect.top + topPad + photoH,
        )

        if (shadowEnabled) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x440A0E0C
                maskFilter = BlurMaskFilter((minDim * 0.018f).coerceAtLeast(3f), BlurMaskFilter.Blur.NORMAL)
            }
            val shadowRect = RectF(cardRect).apply { offset(0f, minDim * 0.012f) }
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        }

        solidPaint.color = 0xFF171A18.toInt()
        canvas.drawRoundRect(cardRect, radius, radius, solidPaint)

        // Sprocket holes along left and right film rails
        val holeCount = 6
        val holeW = sideRail * 0.44f
        val holeH = (cardH / (holeCount * 2f)).coerceAtLeast(4f)
        val holeStep = cardH / holeCount
        val holeR = holeW * 0.25f
        solidPaint.color = 0xDDF3F4EF.toInt()
        for (i in 0 until holeCount) {
            val cy = cardRect.top + holeStep * (i + 0.5f)
            val lx = cardRect.left + sideRail * 0.5f
            val rx = cardRect.right - sideRail * 0.5f
            canvas.drawRoundRect(lx - holeW * 0.5f, cy - holeH * 0.5f, lx + holeW * 0.5f, cy + holeH * 0.5f, holeR, holeR, solidPaint)
            canvas.drawRoundRect(rx - holeW * 0.5f, cy - holeH * 0.5f, rx + holeW * 0.5f, cy + holeH * 0.5f, holeR, holeR, solidPaint)
        }

        val save = canvas.save()
        val clip = Path().apply { addRoundRect(photoRect, radius * 0.8f, radius * 0.8f, Path.Direction.CW) }
        canvas.clipPath(clip)
        drawCenterCroppedBitmap(canvas, bitmap, photoRect, 0f, 0f, 1f)
        canvas.restoreToCount(save)

        val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCCE8B968.toInt()
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = (bottomPad * 0.46f).coerceAtLeast(7f)
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("01A · LEONPIN 400", 0f, cardRect.bottom - bottomPad * 0.28f, codePaint)
    }

    private fun drawRawPhotoCard(
        canvas: Canvas,
        bitmap: Bitmap,
        cardW: Float,
        shadowEnabled: Boolean,
        minDim: Float,
    ) {
        val ratio = (bitmap.height.toFloat() / bitmap.width.toFloat().coerceAtLeast(1f)).coerceIn(0.65f, 1.45f)
        val border = cardW * 0.045f
        val photoW = cardW - border * 2f
        val photoH = photoW * ratio
        val cardH = photoH + border * 2f
        val radius = cardW * 0.055f

        val cardRect = RectF(-cardW * 0.5f, -cardH * 0.5f, cardW * 0.5f, cardH * 0.5f)
        val photoRect = RectF(
            cardRect.left + border,
            cardRect.top + border,
            cardRect.right - border,
            cardRect.bottom - border,
        )

        if (shadowEnabled) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x36000000
                maskFilter = BlurMaskFilter((minDim * 0.018f).coerceAtLeast(3f), BlurMaskFilter.Blur.NORMAL)
            }
            val shadowRect = RectF(cardRect).apply { offset(0f, minDim * 0.012f) }
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        }

        solidPaint.color = 0xFFFDFDFB.toInt()
        canvas.drawRoundRect(cardRect, radius, radius, solidPaint)

        val save = canvas.save()
        val clip = Path().apply {
            addRoundRect(photoRect, radius * 0.6f, radius * 0.6f, Path.Direction.CW)
        }
        canvas.clipPath(clip)
        drawCenterCroppedBitmap(canvas, bitmap, photoRect, 0f, 0f, 1f)
        canvas.restoreToCount(save)

        strokePaint.color = 0x1A1E2621
        strokePaint.strokeWidth = (minDim * 0.002f).coerceAtLeast(1f)
        canvas.drawRoundRect(cardRect, radius, radius, strokePaint)
    }

    private fun drawNowPlayingCard(
        canvas: Canvas,
        bitmap: Bitmap,
        cardW: Float,
        layer: PhotoCardLayer,
        minDim: Float,
    ) {
        val cardH = cardW * 1.40f
        val radius = cardW * 0.095f
        val pad = cardW * 0.075f
        val cardRect = RectF(-cardW * 0.5f, -cardH * 0.5f, cardW * 0.5f, cardH * 0.5f)

        if (layer.shadowEnabled) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x3C0F1712
                maskFilter = BlurMaskFilter((minDim * 0.024f).coerceAtLeast(4f), BlurMaskFilter.Blur.NORMAL)
            }
            val shadowRect = RectF(cardRect).apply { offset(0f, minDim * 0.014f) }
            canvas.drawRoundRect(shadowRect, radius, radius, shadowPaint)
        }

        // Translucent frosted milk-glass card body
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                cardRect.left, cardRect.top, cardRect.right, cardRect.bottom,
                intArrayOf(0xF0F9FAF6.toInt(), 0xE2EEF1EB.toInt()),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(cardRect, radius, radius, glassPaint)

        // Subtle glass rim
        strokePaint.color = 0xCCFFFFFF.toInt()
        strokePaint.strokeWidth = (cardW * 0.006f).coerceAtLeast(1.2f)
        canvas.drawRoundRect(cardRect, radius, radius, strokePaint)

        // Square album art cover
        val coverSize = cardW - pad * 2f
        val coverRect = RectF(
            cardRect.left + pad,
            cardRect.top + pad,
            cardRect.left + pad + coverSize,
            cardRect.top + pad + coverSize,
        )
        val coverRadius = cardW * 0.06f

        val save = canvas.save()
        val clip = Path().apply {
            addRoundRect(coverRect, coverRadius, coverRadius, Path.Direction.CW)
        }
        canvas.clipPath(clip)
        drawCenterCroppedBitmap(canvas, bitmap, coverRect, 0f, 0f, 1f)
        canvas.restoreToCount(save)

        // Title & Subtitle
        val textLeft = coverRect.left
        val maxTextWidth = coverRect.width()
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1D2520.toInt()
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = cardW * 0.072f
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF647068.toInt()
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            textSize = cardW * 0.052f
        }
        val titleY = coverRect.bottom + cardW * 0.115f
        val subtitleY = titleY + cardW * 0.068f
        canvas.drawText(ellipsizeText(layer.cardTitle, titlePaint, maxTextWidth), textLeft, titleY, titlePaint)
        canvas.drawText(ellipsizeText(layer.cardSubtitle, subtitlePaint, maxTextWidth), textLeft, subtitleY, subtitlePaint)

        // Playback progress bar
        val barY = subtitleY + cardW * 0.070f
        val barHeight = cardW * 0.022f
        val barRadius = barHeight * 0.5f
        val trackRect = RectF(textLeft, barY - barRadius, coverRect.right, barY + barRadius)
        solidPaint.color = 0x262E523D
        canvas.drawRoundRect(trackRect, barRadius, barRadius, solidPaint)

        val clampedProgress = layer.progress.coerceIn(0f, 1f)
        val fillX = textLeft + coverRect.width() * clampedProgress
        val fillRect = RectF(textLeft, barY - barRadius, fillX, barY + barRadius)
        solidPaint.color = 0xFF2E523D.toInt()
        canvas.drawRoundRect(fillRect, barRadius, barRadius, solidPaint)
        canvas.drawCircle(fillX, barY, barHeight * 1.15f, solidPaint)

        // Transport controls (Prev, Pause/Play pill, Next)
        val ctrlY = cardRect.bottom - cardW * 0.115f
        val centerX = cardRect.centerX()
        val iconOffset = cardW * 0.22f
        val iconSize = cardW * 0.056f

        // Center circular sage button with pause bars
        val btnRadius = cardW * 0.072f
        solidPaint.color = 0xFF2E523D.toInt()
        canvas.drawCircle(centerX, ctrlY, btnRadius, solidPaint)

        solidPaint.color = 0xFFF8F9F5.toInt()
        val barW = btnRadius * 0.24f
        val barH = btnRadius * 0.78f
        val barGap = btnRadius * 0.20f
        canvas.drawRoundRect(
            centerX - barGap - barW, ctrlY - barH * 0.5f,
            centerX - barGap, ctrlY + barH * 0.5f,
            barW * 0.4f, barW * 0.4f, solidPaint,
        )
        canvas.drawRoundRect(
            centerX + barGap, ctrlY - barH * 0.5f,
            centerX + barGap + barW, ctrlY + barH * 0.5f,
            barW * 0.4f, barW * 0.4f, solidPaint,
        )

        // Previous icon |<
        solidPaint.color = 0xFF2B352F.toInt()
        val prevPath = Path().apply {
            val px = centerX - iconOffset
            moveTo(px + iconSize * 0.55f, ctrlY - iconSize * 0.65f)
            lineTo(px - iconSize * 0.35f, ctrlY)
            lineTo(px + iconSize * 0.55f, ctrlY + iconSize * 0.65f)
            close()
        }
        canvas.drawPath(prevPath, solidPaint)
        canvas.drawRect(
            centerX - iconOffset - iconSize * 0.62f,
            ctrlY - iconSize * 0.62f,
            centerX - iconOffset - iconSize * 0.40f,
            ctrlY + iconSize * 0.62f,
            solidPaint,
        )

        // Next icon >|
        val nextPath = Path().apply {
            val nx = centerX + iconOffset
            moveTo(nx - iconSize * 0.55f, ctrlY - iconSize * 0.65f)
            lineTo(nx + iconSize * 0.35f, ctrlY)
            lineTo(nx - iconSize * 0.55f, ctrlY + iconSize * 0.65f)
            close()
        }
        canvas.drawPath(nextPath, solidPaint)
        canvas.drawRect(
            centerX + iconOffset + iconSize * 0.40f,
            ctrlY - iconSize * 0.62f,
            centerX + iconOffset + iconSize * 0.62f,
            ctrlY + iconSize * 0.62f,
            solidPaint,
        )
    }

    private fun ellipsizeText(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        val ellipsis = "…"
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + ellipsis) > maxWidth) {
            end--
        }
        return text.substring(0, end) + ellipsis
    }

    // -------------------------------------------------------------------------
    // Text Layer (Straight, Vertical, Arc, Wave, Freehand, Photo-Fill, Gradient, Visual Styles, 10 Motions)
    // -------------------------------------------------------------------------

    private fun drawTextLayer(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        layer: TextLayer,
        assetStore: AssetStore,
        frameIndex: Int,
        progress: Float,
    ) {
        if (layer.text.isBlank()) return

        val anim = TextAnimationEvaluator.evaluate(layer.motionEffect, layer.motionIntensity, progress)
        val fontPx = layer.fontSizeSp.coerceIn(10f, 140f) * (minDim / 360f)

        val isFreehandWorld = layer.pathMode == TextPathMode.FREEHAND_PATH && layer.freehandPoints.size >= 2
        val cx = layer.x * width + anim.offsetXRatio * minDim
        val cy = layer.y * height + anim.offsetYRatio * minDim
        val finalScale = (layer.scale * anim.scale).coerceIn(0.15f, 6.0f)
        val finalRot = layer.rotationDeg + anim.rotationDeg

        // Optional trailing ghost copies (TRAIL motion effect)
        if (anim.trailCount > 0) {
            for (i in anim.trailCount downTo 1) {
                val frac = i.toFloat() / (anim.trailCount + 1f)
                val trailAlpha = (anim.alpha * (1f - frac) * 0.52f).coerceIn(0.05f, 0.7f)
                val trailPaint = createTextPaint(layer, fontPx, trailAlpha, glowAlpha = 0f, strokeBoost = 0f)
                canvas.save()
                if (isFreehandWorld) {
                    canvas.translate(anim.trailStepX * minDim * i, anim.trailStepY * minDim * i)
                    drawFreehandText(canvas, width, height, layer, trailPaint, fontPx, drawBackground = false)
                } else {
                    canvas.translate(
                        cx + anim.trailStepX * minDim * i,
                        cy + anim.trailStepY * minDim * i,
                    )
                    canvas.rotate(finalRot)
                    canvas.scale(finalScale, finalScale)
                    drawTextGeometry(canvas, layer, trailPaint, fontPx, minDim, drawBackground = false)
                }
                canvas.restore()
            }
        }

        // Main text draw (supports photo-fill, gradient, chromatic split, outline, ink stamp, glow)
        canvas.save()
        if (isFreehandWorld) {
            canvas.translate(anim.offsetXRatio * minDim, anim.offsetYRatio * minDim)
            drawStyledTextContent(
                canvas = canvas,
                layer = layer,
                fontPx = fontPx,
                minDim = minDim,
                canvasW = width,
                canvasH = height,
                alphaFactor = anim.alpha,
                glowAlpha = anim.glowAlpha,
                strokeBoost = anim.strokeBoost,
                assetStore = assetStore,
                frameIndex = frameIndex,
                isFreehandWorld = true,
            )
        } else {
            canvas.translate(cx, cy)
            canvas.rotate(finalRot)
            canvas.scale(finalScale, finalScale)
            drawStyledTextContent(
                canvas = canvas,
                layer = layer,
                fontPx = fontPx,
                minDim = minDim,
                canvasW = width,
                canvasH = height,
                alphaFactor = anim.alpha,
                glowAlpha = anim.glowAlpha,
                strokeBoost = anim.strokeBoost,
                assetStore = assetStore,
                frameIndex = frameIndex,
                isFreehandWorld = false,
            )
        }
        canvas.restore()
    }

    private fun drawStyledTextContent(
        canvas: Canvas,
        layer: TextLayer,
        fontPx: Float,
        minDim: Float,
        canvasW: Float,
        canvasH: Float,
        alphaFactor: Float,
        glowAlpha: Float,
        strokeBoost: Float,
        assetStore: AssetStore,
        frameIndex: Int,
        isFreehandWorld: Boolean,
    ) {
        val styleK = layer.visualStyleIntensity.coerceIn(0.1f, 1f)

        fun renderWithPaint(p: Paint, drawBg: Boolean) {
            if (isFreehandWorld) {
                drawFreehandText(canvas, canvasW, canvasH, layer, p, fontPx, drawBackground = drawBg)
            } else {
                drawTextGeometry(canvas, layer, p, fontPx, minDim, drawBackground = drawBg)
            }
        }

        val approxBounds = estimateLocalTextBounds(layer, fontPx, minDim, canvasW, canvasH, isFreehandWorld)

        // 1. Pre-pass visual styles (behind main glyphs)
        when (layer.visualStyle) {
            TextVisualStyle.CHROMATIC_GLOW -> {
                val shift = fontPx * (0.045f + 0.065f * styleK)
                val blurR = (fontPx * (0.06f + 0.14f * styleK)).coerceAtLeast(1.5f)
                val cyanPaint = createTextPaint(layer, fontPx, alphaFactor * 0.78f, 0f, strokeBoost).apply {
                    color = Color.argb((alphaFactor * 205f).roundToInt().coerceIn(0, 255), 56, 224, 245)
                    maskFilter = BlurMaskFilter(blurR, BlurMaskFilter.Blur.NORMAL)
                }
                val magentaPaint = createTextPaint(layer, fontPx, alphaFactor * 0.78f, 0f, strokeBoost).apply {
                    color = Color.argb((alphaFactor * 205f).roundToInt().coerceIn(0, 255), 255, 76, 130)
                    maskFilter = BlurMaskFilter(blurR, BlurMaskFilter.Blur.NORMAL)
                }
                canvas.save()
                canvas.translate(-shift, -shift * 0.35f)
                renderWithPaint(cyanPaint, false)
                canvas.restore()
                canvas.save()
                canvas.translate(shift, shift * 0.35f)
                renderWithPaint(magentaPaint, false)
                canvas.restore()
            }

            TextVisualStyle.STROKE -> {
                val strokeColor = if (isDarkColor(layer.textColorArgb)) 0xFFFDFDFB.toInt() else 0xFF18201B.toInt()
                val outlinePaint = createTextPaint(layer, fontPx, alphaFactor, 0f, 0f).apply {
                    style = Paint.Style.STROKE
                    strokeJoin = Paint.Join.ROUND
                    strokeWidth = fontPx * (0.08f + 0.14f * styleK)
                    color = strokeColor
                }
                renderWithPaint(outlinePaint, true)
            }

            TextVisualStyle.INK_STAMP -> {
                val inkPaint = createTextPaint(layer, fontPx, alphaFactor * 0.45f, 0f, 0f).apply {
                    style = Paint.Style.FILL_AND_STROKE
                    strokeWidth = fontPx * (0.06f + 0.08f * styleK)
                    maskFilter = BlurMaskFilter((fontPx * 0.09f * styleK).coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                }
                renderWithPaint(inkPaint, true)
            }

            else -> Unit
        }

        // 2. Main glyph pass (Photo Fill / Gradient / Solid / Outline / See-Through / Shadow / Bright Glow)
        val hasPhotoFill = layer.fillMode == TextFillMode.PHOTO_FILL && layer.fillPhotoAssetIds.isNotEmpty()
        if (hasPhotoFill && layer.visualStyle != TextVisualStyle.OUTLINE) {
            val layerBounds = RectF(approxBounds).apply { inset(-fontPx * 0.8f, -fontPx * 0.8f) }
            val saveLayer = canvas.saveLayer(layerBounds, null)
            val maskPaint = createTextPaint(layer, fontPx, alphaFactor, 0f, strokeBoost).apply {
                color = Color.argb((alphaFactor * 255f).roundToInt().coerceIn(0, 255), 255, 255, 255)
            }
            renderWithPaint(maskPaint, false)

            val photoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            }
            drawPhotoFillGrid(
                canvas = canvas,
                bounds = approxBounds,
                assetIds = layer.fillPhotoAssetIds,
                layout = layer.fillPhotoLayout,
                seed = layer.fillPhotoSeed,
                assetStore = assetStore,
                frameIndex = frameIndex,
                paint = photoPaint,
            )
            canvas.restoreToCount(saveLayer)
            return
        }

        val mainPaint = createTextPaint(layer, fontPx, alphaFactor, glowAlpha, strokeBoost)
        if (layer.fillMode == TextFillMode.GRADIENT) {
            val rad = Math.toRadians(layer.gradientAngleDeg.toDouble())
            val halfW = approxBounds.width() * 0.5f
            val halfH = approxBounds.height() * 0.5f
            val dx = (cos(rad) * halfW).toFloat()
            val dy = (sin(rad) * halfH).toFloat()
            val c1 = applyAlpha(layer.textColorArgb.toInt(), alphaFactor)
            val c2 = applyAlpha(layer.gradientEndColorArgb.toInt(), alphaFactor)
            mainPaint.shader = LinearGradient(
                approxBounds.centerX() - dx,
                approxBounds.centerY() - dy,
                approxBounds.centerX() + dx,
                approxBounds.centerY() + dy,
                intArrayOf(c1, c2),
                null,
                Shader.TileMode.CLAMP,
            )
        }

        when (layer.visualStyle) {
            TextVisualStyle.OUTLINE -> {
                mainPaint.style = Paint.Style.STROKE
                mainPaint.strokeJoin = Paint.Join.ROUND
                mainPaint.strokeWidth = fontPx * (0.045f + 0.065f * styleK)
            }
            TextVisualStyle.SHADOW -> {
                val shadowColor = Color.argb((alphaFactor * 165f * styleK).roundToInt().coerceIn(30, 210), 12, 18, 14)
                mainPaint.setShadowLayer(fontPx * (0.12f + 0.18f * styleK), fontPx * 0.07f, fontPx * 0.09f, shadowColor)
            }
            TextVisualStyle.SEE_THROUGH -> {
                val baseC = mainPaint.color
                mainPaint.color = Color.argb((Color.alpha(baseC) * (0.28f + 0.22f * (1f - styleK))).roundToInt().coerceIn(35, 160), Color.red(baseC), Color.green(baseC), Color.blue(baseC))
                renderWithPaint(mainPaint, true)
                val rimPaint = createTextPaint(layer, fontPx, alphaFactor * 0.92f, 0f, 0f).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = fontPx * (0.032f + 0.025f * styleK)
                    color = Color.argb((alphaFactor * 235f).roundToInt().coerceIn(0, 255), 255, 255, 255)
                }
                renderWithPaint(rimPaint, false)
                return
            }
            TextVisualStyle.BRIGHT_GLOW -> {
                val glowC = Color.argb((alphaFactor * 245f).roundToInt().coerceIn(0, 255), Color.red(mainPaint.color), Color.green(mainPaint.color), Color.blue(mainPaint.color))
                mainPaint.setShadowLayer(fontPx * (0.24f + 0.44f * styleK), 0f, 0f, glowC)
            }
            else -> Unit
        }

        val drawBgNow = layer.visualStyle != TextVisualStyle.STROKE && layer.visualStyle != TextVisualStyle.INK_STAMP
        renderWithPaint(mainPaint, drawBgNow)
    }

    private fun drawPhotoFillGrid(
        canvas: Canvas,
        bounds: RectF,
        assetIds: List<String>,
        layout: PhotoFillLayout,
        seed: Int,
        assetStore: AssetStore,
        frameIndex: Int,
        paint: Paint,
    ) {
        if (assetIds.isEmpty() || bounds.width() <= 2f || bounds.height() <= 2f) return
        val ordered = if (seed == 0 || assetIds.size <= 1) {
            assetIds
        } else {
            assetIds.indices.sortedBy { deterministicHash(it * 31 + seed * 997) }.map { assetIds[it] }
        }
        val n = ordered.size
        val aspect = (bounds.width() / bounds.height()).coerceIn(0.25f, 6f)
        val cols = kotlin.math.ceil(kotlin.math.sqrt((n * aspect).toDouble())).toInt().coerceIn(1, min(n, 8))
        val rows = kotlin.math.ceil(n.toDouble() / cols.toDouble()).toInt().coerceAtLeast(1)
        val cellW = bounds.width() / cols.toFloat()
        val cellH = bounds.height() / rows.toFloat()

        val dst = RectF()
        var idx = 0
        for (r in 0 until rows) {
            val staggerShift = if (layout == PhotoFillLayout.STAGGERED && r % 2 == 1) cellW * 0.35f else 0f
            for (c in 0 until cols) {
                val assetId = ordered[idx % n]
                idx++
                val bmp = assetStore.getFrameBitmap(assetId, frameIndex) ?: continue
                val left = bounds.left + c * cellW - staggerShift
                val top = bounds.top + r * cellH
                dst.set(left, top, left + cellW + staggerShift + 1f, top + cellH + 1f)
                val save = canvas.save()
                canvas.clipRect(dst)
                val bw = bmp.width.toFloat().coerceAtLeast(1f)
                val bh = bmp.height.toFloat().coerceAtLeast(1f)
                val scale = max(dst.width() / bw, dst.height() / bh)
                val ox = dst.centerX() - bw * scale * 0.5f
                val oy = dst.centerY() - bh * scale * 0.5f
                val m = Matrix().apply {
                    postScale(scale, scale)
                    postTranslate(ox, oy)
                }
                canvas.drawBitmap(bmp, m, paint)
                canvas.restoreToCount(save)
            }
        }
    }

    private fun estimateLocalTextBounds(
        layer: TextLayer,
        fontPx: Float,
        minDim: Float,
        canvasW: Float,
        canvasH: Float,
        isFreehandWorld: Boolean,
    ): RectF {
        if (isFreehandWorld) {
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (pt in layer.freehandPoints) {
                val px = pt.x * canvasW
                val py = pt.y * canvasH
                if (px < minX) minX = px
                if (py < minY) minY = py
                if (px > maxX) maxX = px
                if (py > maxY) maxY = py
            }
            return RectF(minX - fontPx, minY - fontPx, maxX + fontPx, maxY + fontPx)
        }
        val probe = createTextPaint(layer, fontPx, 1f, 0f, 0f)
        return when (layer.pathMode) {
            TextPathMode.STRAIGHT, TextPathMode.WAVE -> {
                val lines = layer.text.split('\n')
                val maxW = (lines.maxOfOrNull { probe.measureText(it) } ?: fontPx).coerceAtLeast(fontPx)
                val h = fontPx * 1.35f * lines.size + if (layer.pathMode == TextPathMode.WAVE) fontPx * 0.9f else 0f
                RectF(-maxW * 0.6f, -h * 0.6f, maxW * 0.6f, h * 0.6f)
            }
            TextPathMode.VERTICAL -> {
                val lines = layer.text.split('\n')
                val maxChars = lines.maxOfOrNull { it.length } ?: 1
                val w = fontPx * 1.25f * lines.size
                val h = fontPx * 1.15f * maxChars
                RectF(-w * 0.6f, -h * 0.6f, w * 0.6f, h * 0.6f)
            }
            TextPathMode.CIRCULAR_ARC, TextPathMode.FREEHAND_PATH -> {
                val r = (minDim * layer.arcRadiusRatio.coerceIn(0.10f, 0.48f)).coerceAtLeast(fontPx * 1.1f) + fontPx
                RectF(-r, -r, r, r)
            }
        }
    }

    private fun applyAlpha(color: Int, factor: Float): Int = Color.argb(
        (Color.alpha(color) * factor).roundToInt().coerceIn(0, 255),
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    private fun isDarkColor(argb: Long): Boolean {
        val c = argb.toInt()
        val lum = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
        return lum < 0.52f
    }

    private fun createTextPaint(
        layer: TextLayer,
        fontPx: Float,
        alphaFactor: Float,
        glowAlpha: Float,
        strokeBoost: Float,
    ): Paint {
        val baseColor = layer.textColorArgb.toInt()
        val effectiveColor = applyAlpha(baseColor, alphaFactor)
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = effectiveColor
            textSize = fontPx
            typeface = resolveTypeface(layer.fontStyle)
            textAlign = when (layer.align) {
                TextAlignMode.LEFT -> Paint.Align.LEFT
                TextAlignMode.CENTER -> Paint.Align.CENTER
                TextAlignMode.RIGHT -> Paint.Align.RIGHT
            }
            val extraSpacing = layer.letterSpacingRatio.coerceIn(-0.05f, 0.45f)
            if (layer.fontStyle == TextFontStyle.PIXEL) {
                letterSpacing = 0.12f + extraSpacing
                isSubpixelText = false
            } else if (abs(extraSpacing) > 0.005f) {
                letterSpacing = extraSpacing
            }
            if (strokeBoost > 0.01f) {
                style = Paint.Style.FILL_AND_STROKE
                strokeWidth = fontPx * 0.09f * strokeBoost
            }
            if (glowAlpha > 0.01f) {
                val glowColor = Color.argb(
                    (glowAlpha * 230f).roundToInt().coerceIn(0, 255),
                    Color.red(baseColor),
                    Color.green(baseColor),
                    Color.blue(baseColor),
                )
                setShadowLayer(fontPx * 0.36f, 0f, 0f, glowColor)
            }
        }
    }

    private fun resolveTypeface(style: TextFontStyle): Typeface = when (style) {
        TextFontStyle.SANS -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        TextFontStyle.SERIF -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
        TextFontStyle.MONO -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        TextFontStyle.CURSIVE -> Typeface.create("cursive", Typeface.ITALIC)
        TextFontStyle.PIXEL -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
    }

    private fun drawFreehandText(
        canvas: Canvas,
        canvasW: Float,
        canvasH: Float,
        layer: TextLayer,
        paint: Paint,
        fontPx: Float,
        drawBackground: Boolean,
    ) {
        val pts = layer.freehandPoints
        if (pts.size < 2) return
        val path = Path().apply {
            moveTo(pts.first().x * canvasW, pts.first().y * canvasH)
            for (i in 1 until pts.size) {
                lineTo(pts[i].x * canvasW, pts[i].y * canvasH)
            }
        }
        val bgColor = layer.bgColorArgb
        if (drawBackground && bgColor != null) {
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = fontPx * 1.38f
                color = bgColor.toInt()
            }
            canvas.drawPath(path, bgPaint)
        }
        val prevAlign = paint.textAlign
        paint.textAlign = Paint.Align.CENTER
        canvas.drawTextOnPath(layer.text.replace('\n', ' '), path, 0f, fontPx * 0.34f, paint)
        paint.textAlign = prevAlign
    }

    private fun drawTextGeometry(
        canvas: Canvas,
        layer: TextLayer,
        paint: Paint,
        fontPx: Float,
        minDim: Float,
        drawBackground: Boolean,
    ) {
        when (layer.pathMode) {
            TextPathMode.STRAIGHT -> {
                val lines = layer.text.split('\n')
                val fm = paint.fontMetrics
                val lineHeight = (fm.descent - fm.ascent) * 1.18f
                val totalHeight = lineHeight * lines.size
                val maxWidth = lines.maxOfOrNull { paint.measureText(it) } ?: 0f

                val bgColor = layer.bgColorArgb
                if (drawBackground && bgColor != null && maxWidth > 1f) {
                    val padX = fontPx * 0.42f
                    val padY = fontPx * 0.24f
                    val left = when (layer.align) {
                        TextAlignMode.LEFT -> -padX
                        TextAlignMode.CENTER -> -maxWidth * 0.5f - padX
                        TextAlignMode.RIGHT -> -maxWidth - padX
                    }
                    val bgRect = RectF(
                        left,
                        -totalHeight * 0.5f - padY,
                        left + maxWidth + padX * 2f,
                        totalHeight * 0.5f + padY,
                    )
                    solidPaint.color = bgColor.toInt()
                    val corner = fontPx * 0.40f
                    canvas.drawRoundRect(bgRect, corner, corner, solidPaint)
                }

                val firstBaseline = -totalHeight * 0.5f - fm.ascent + (lineHeight - (fm.descent - fm.ascent)) * 0.5f
                lines.forEachIndexed { idx, line ->
                    canvas.drawText(line, 0f, firstBaseline + idx * lineHeight, paint)
                }
            }

            TextPathMode.VERTICAL -> {
                val cols = layer.text.split('\n')
                val colStep = fontPx * 1.24f
                val charStep = fontPx * (1.08f + layer.letterSpacingRatio.coerceIn(0f, 0.4f))
                val totalW = colStep * cols.size
                val maxChars = cols.maxOfOrNull { it.length } ?: 1
                val totalH = charStep * maxChars

                val bgColor = layer.bgColorArgb
                if (drawBackground && bgColor != null) {
                    val pad = fontPx * 0.34f
                    val bgRect = RectF(
                        -totalW * 0.5f - pad,
                        -totalH * 0.5f - pad,
                        totalW * 0.5f + pad,
                        totalH * 0.5f + pad,
                    )
                    solidPaint.color = bgColor.toInt()
                    canvas.drawRoundRect(bgRect, fontPx * 0.36f, fontPx * 0.36f, solidPaint)
                }

                val prevAlign = paint.textAlign
                paint.textAlign = Paint.Align.CENTER
                cols.forEachIndexed { colIdx, colText ->
                    // Right-to-left traditional vertical editorial column order
                    val cx = totalW * 0.5f - colStep * (colIdx + 0.5f)
                    val colH = colText.length * charStep
                    val startY = -colH * 0.5f + fontPx * 0.82f
                    colText.forEachIndexed { charIdx, ch ->
                        canvas.drawText(ch.toString(), cx, startY + charIdx * charStep, paint)
                    }
                }
                paint.textAlign = prevAlign
            }

            TextPathMode.WAVE -> {
                val singleLine = layer.text.replace('\n', ' ')
                val textW = paint.measureText(singleLine).coerceAtLeast(fontPx * 3f)
                val span = textW * 1.18f
                val amp = fontPx * 0.38f
                val segments = 32
                val wavePath = Path()
                for (i in 0..segments) {
                    val t = i.toFloat() / segments.toFloat()
                    val x = -span * 0.5f + t * span
                    val y = sin(t * 2.0 * PI * 1.35).toFloat() * amp
                    if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
                }
                val bgColor = layer.bgColorArgb
                if (drawBackground && bgColor != null) {
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                        strokeWidth = fontPx * 1.38f
                        color = bgColor.toInt()
                    }
                    canvas.drawPath(wavePath, bgPaint)
                }
                val prevAlign = paint.textAlign
                paint.textAlign = Paint.Align.CENTER
                canvas.drawTextOnPath(singleLine, wavePath, 0f, fontPx * 0.34f, paint)
                paint.textAlign = prevAlign
            }

            TextPathMode.CIRCULAR_ARC, TextPathMode.FREEHAND_PATH -> {
                val singleLine = layer.text.replace('\n', ' ')
                val radius = (minDim * layer.arcRadiusRatio.coerceIn(0.10f, 0.48f)).coerceAtLeast(fontPx * 1.1f)
                val sweep = layer.arcSweepDeg.coerceIn(45f, 355f)
                val startAngle = -90f - sweep * 0.5f

                val arcRect = RectF(-radius, -radius, radius, radius)
                val arcPath = Path().apply {
                    addArc(arcRect, startAngle, sweep)
                }

                val bgColor = layer.bgColorArgb
                if (drawBackground && bgColor != null) {
                    val bgArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.STROKE
                        strokeCap = Paint.Cap.ROUND
                        strokeWidth = fontPx * 1.42f
                        color = bgColor.toInt()
                    }
                    canvas.drawPath(arcPath, bgArcPaint)
                }

                val vOffset = fontPx * 0.34f
                canvas.drawTextOnPath(singleLine, arcPath, 0f, vOffset, paint)
            }
        }
    }

    // -------------------------------------------------------------------------
    // EXIF Watermark Bar
    // -------------------------------------------------------------------------

    private fun drawExifWatermark(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        config: ExifWatermarkConfig,
    ) {
        when (config.style) {
            WatermarkStyle.BOTTOM_BAR -> drawBottomBarWatermark(canvas, width, height, minDim, config)
            WatermarkStyle.FILM_STAMP -> drawFilmDateStampWatermark(canvas, width, height, minDim, config)
            WatermarkStyle.FLOAT_TEXT -> drawFloatExifWatermark(canvas, width, height, minDim, config)
        }
    }

    private fun drawBottomBarWatermark(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        config: ExifWatermarkConfig,
    ) {
        val barH = (minDim * 0.115f).coerceAtLeast(36f)
        val barTop = height - barH
        solidPaint.color = 0xFFFAFBF8.toInt()
        canvas.drawRect(0f, barTop, width, height, solidPaint)
        strokePaint.color = 0x181E2621
        strokePaint.strokeWidth = (minDim * 0.002f).coerceAtLeast(1f)
        canvas.drawLine(0f, barTop, width, barTop, strokePaint)

        val padX = minDim * 0.042f
        val leftPrimary = config.customCaption.trim().ifEmpty { config.locationTitle.trim().ifEmpty { "LEONPIN" } }
        val leftSub = config.dateTime.trim()
        val rightPrimary = config.focalLength.trim().ifEmpty { "24 MM" }
        val rightSub = config.coordinates.trim()

        val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1C231E.toInt()
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textSize = minDim * 0.029f
            textAlign = Paint.Align.LEFT
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF707B73.toInt()
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
            textSize = minDim * 0.019f
            textAlign = Paint.Align.LEFT
        }
        val topLineY = barTop + barH * 0.46f
        val botLineY = barTop + barH * 0.78f

        canvas.drawText(leftPrimary, padX, topLineY, primaryPaint)
        if (leftSub.isNotEmpty()) {
            canvas.drawText(leftSub, padX, botLineY, subPaint)
        }

        primaryPaint.textAlign = Paint.Align.RIGHT
        subPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText(rightPrimary, width - padX, topLineY, primaryPaint)
        if (rightSub.isNotEmpty()) {
            canvas.drawText(rightSub, width - padX, botLineY, subPaint)
        }
    }

    private fun drawFilmDateStampWatermark(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        config: ExifWatermarkConfig,
    ) {
        val rawDate = config.dateTime.trim()
        val stampText = config.customCaption.trim().ifEmpty {
            val digits = Regex("\\d{2,4}").findAll(rawDate).map { it.value }.toList()
            if (digits.size >= 3) {
                val yr = digits[0].takeLast(2)
                "'$yr ${digits[1]} ${digits[2]}"
            } else {
                "'26 12 26"
            }
        }
        val padX = minDim * 0.055f
        val padY = minDim * 0.058f
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFF6A2B.toInt()
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            textSize = minDim * 0.040f
            textAlign = Paint.Align.RIGHT
            letterSpacing = 0.14f
            setShadowLayer(minDim * 0.016f, 0f, 0f, 0xCCFF4E1A.toInt())
        }
        canvas.drawText(stampText, width - padX, height - padY, glowPaint)
    }

    private fun drawFloatExifWatermark(
        canvas: Canvas,
        width: Float,
        height: Float,
        minDim: Float,
        config: ExifWatermarkConfig,
    ) {
        val textColor = config.textColorArgb.toInt()
        val lum = (0.299f * Color.red(textColor) + 0.587f * Color.green(textColor) + 0.114f * Color.blue(textColor)) / 255f
        val isLightText = lum > 0.55f

        val scrimHeight = height * 0.15f
        val scrimTop = height - scrimHeight
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f,
                scrimTop,
                0f,
                height,
                intArrayOf(
                    0x00000000,
                    if (isLightText) 0x8A101512.toInt() else 0xA8F6F5F0.toInt(),
                ),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, scrimTop, width, height, scrimPaint)

        val cx = width * 0.5f
        val telemetryParts = listOf(config.coordinates, config.dateTime, config.focalLength)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val telemetryLine = telemetryParts.joinToString("  ·  ")

        val titleText = config.customCaption.trim().ifEmpty { config.locationTitle.trim().uppercase() }
        val telemetryY = height - minDim * 0.030f
        val titleY = telemetryY - minDim * 0.044f

        if (titleText.isNotEmpty()) {
            val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = textColor
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                textSize = minDim * 0.036f
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.24f
            }
            canvas.drawText(titleText, cx, titleY, titlePaint)
        }

        if (telemetryLine.isNotEmpty()) {
            val subColor = Color.argb(
                215,
                Color.red(textColor),
                Color.green(textColor),
                Color.blue(textColor),
            )
            val telemetryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = subColor
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
                textSize = minDim * 0.022f
                textAlign = Paint.Align.CENTER
                letterSpacing = 0.08f
            }
            canvas.drawText(telemetryLine, cx, telemetryY, telemetryPaint)
        }
    }

    companion object {
        private const val ASCII_RAMP_CLASSIC = " .:-=+*#%@"
        private const val ASCII_RAMP_STAR = " .·+*✦★"
        private const val ASCII_RAMP_DIGITS = " 17420698"
    }
}
