package com.leonpin.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.leonpin.app.cutout.OnnxCutoutEngine
import com.leonpin.app.export.ExportFormat
import com.leonpin.app.export.ExportResult
import com.leonpin.app.export.MediaExporter
import com.leonpin.app.media.AssetStore
import com.leonpin.app.media.CutoutRefineData
import com.leonpin.app.media.DraftStore
import com.leonpin.app.media.DynamicCutoutRefineData
import com.leonpin.app.media.ExifInfo
import com.leonpin.app.media.LoadedAsset
import com.leonpin.app.media.MediaImportService
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.core.cutout.TemporalMaskStabilizer
import com.leonpin.core.layout.BatchSlotPlanner
import com.leonpin.core.layout.SplitTreeLayout
import com.leonpin.core.layout.WallLayoutEngine
import com.leonpin.core.model.BackgroundPhotoFilter
import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.DiffuseMotionPreset
import com.leonpin.core.model.ExifWatermarkConfig
import com.leonpin.core.model.FalseColorPreset
import com.leonpin.core.model.LayerItem
import com.leonpin.core.model.MAX_DYNAMIC_LAYERS
import com.leonpin.core.model.NormalizedPoint
import com.leonpin.core.model.PaperBackground
import com.leonpin.core.model.PhotoCardLayer
import com.leonpin.core.model.PhotoCardStyle
import com.leonpin.core.model.SeamStyle
import com.leonpin.core.model.SlotMedia
import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.StickerBorderStyle
import com.leonpin.core.model.TARGET_DYNAMIC_FPS
import com.leonpin.core.model.TemplatePreset
import com.leonpin.core.model.TextFillMode
import com.leonpin.core.model.TextLayer
import com.leonpin.core.model.TextPathMode
import com.leonpin.core.model.UndoStack
import com.leonpin.core.model.WallLayoutType
import com.leonpin.core.model.WallModeConfig
import com.leonpin.core.model.WallSeamStyle
import com.leonpin.core.model.WallSortMode
import com.leonpin.core.text.ColorHarmony
import com.leonpin.core.text.FreehandPathSmoother
import com.leonpin.core.text.HarmonyPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt

enum class MainTab(val label: String) {
    COLLAGE("拼图"),
    STYLE("风格"),
}

enum class StyleSubTab(val label: String) {
    ASPECT("比例"),
    SEAM("接缝"),
    BACKGROUND("背景"),
    LIGHTING("光影"),
    LIVE("实况"),
    WATERMARK("水印"),
}

enum class SubEditorMode {
    NONE,
    GRID_ADJUST,
    TEXT,
    STICKER,
    PHOTO_CARD,
    REFINE_CUTOUT,
    PHOTO_FRAME_PICK,
    RESET_CONFIRM,
    EXPORT,
    INFO,
    MOTION_CHOICE,
}

enum class PendingImportTarget {
    SLOT,
    CUTOUT_STICKER,
    PHOTO_CARD_RAW,
    PHOTO_CARD_PLAYER,
    TEXT_FILL_PHOTOS,
    WALL_PHOTOS,
}

data class PendingMotionChoice(
    val uri: Uri,
    val target: PendingImportTarget,
    val slotId: String? = null,
)

sealed interface ExportUiState {
    data object Idle : ExportUiState
    data class Exporting(val format: ExportFormat, val progress: Float) : ExportUiState
    data class Success(val result: ExportResult) : ExportUiState
    data class Error(val message: String) : ExportUiState
}

class EditorViewModel(
    private val scope: CoroutineScope,
    private val assetStore: AssetStore,
    private val mediaImportService: MediaImportService,
    private val exporter: MediaExporter,
    private val draftStore: DraftStore? = null,
) {
    private val undoStack = UndoStack(CanvasDocument())

    var doc by mutableStateOf(undoStack.current)
        private set

    var canUndo by mutableStateOf(false)
        private set

    var mainTab by mutableStateOf(MainTab.COLLAGE)
    var styleSubTab by mutableStateOf(StyleSubTab.ASPECT)

    var selectedLayerId by mutableStateOf<String?>(null)
        private set

    var selectedSlotId by mutableStateOf<String?>(null)
        private set

    var activeSubEditor by mutableStateOf(SubEditorMode.NONE)
        private set

    val isGridAdjustMode: Boolean
        get() = activeSubEditor == SubEditorMode.GRID_ADJUST

    var isPlayingAnimation by mutableStateOf(true)
        private set

    var currentFrame by mutableIntStateOf(0)
        private set

    var assetVersion by mutableIntStateOf(0)
        private set

    var busyMessage by mutableStateOf<String?>(null)
        private set

    var busyProgress by mutableStateOf<Float?>(null)
        private set

    var toastMessage by mutableStateOf<String?>(null)
        private set

    var exportState by mutableStateOf<ExportUiState>(ExportUiState.Idle)
        private set

    var pendingMotionChoice by mutableStateOf<PendingMotionChoice?>(null)
        private set

    var pendingRefineData by mutableStateOf<CutoutRefineData?>(null)
        private set

    var pendingDynamicRefineData by mutableStateOf<DynamicCutoutRefineData?>(null)
        private set

    var pendingRefineLayerId by mutableStateOf<String?>(null)
        private set

    var pendingPhotoCardAsset by mutableStateOf<LoadedAsset?>(null)
        private set

    var isEyedropperActive by mutableStateOf(false)
        private set

    var eyedropperNormPos by mutableStateOf(NormalizedPoint(0.5f, 0.5f))
        private set

    var eyedropperPalette by mutableStateOf<HarmonyPalette?>(null)
        private set

    var isFreehandDrawingActive by mutableStateOf(false)
        private set

    var showAddLayerMenu by mutableStateOf(false)

    private var subEditorSnapshot: CanvasDocument? = null
    private var hasAutoFilledExif = false
    private var toastJob: Job? = null
    private var exportJob: Job? = null
    private var playbackJob: Job? = null
    private var draftSaveJob: Job? = null
    private var pruneJob: Job? = null
    private var isForegroundActive = false
    private var hasPendingDraftSave = false
    private var hasUserMutated = false
    @Volatile
    private var lastProgressPushNs: Long = 0L

    init {
        restoreDraftIfAvailable()
    }

    fun setForegroundActive(active: Boolean) {
        if (isForegroundActive == active) return
        isForegroundActive = active
        if (active) {
            ensurePlaybackLoop()
        } else {
            playbackJob?.cancel()
            playbackJob = null
            flushDraftIfPending()
        }
    }

    private fun ensurePlaybackLoop() {
        if (!isForegroundActive || playbackJob?.isActive == true) return
        playbackJob = scope.launch {
            val frameIntervalMs = (1000L / TARGET_DYNAMIC_FPS).coerceAtLeast(50L)
            while (isActive && isForegroundActive) {
                delay(frameIntervalMs)
                if (isPlayingAnimation &&
                    doc.hasAnyAnimation() &&
                    busyMessage == null &&
                    activeSubEditor != SubEditorMode.REFINE_CUTOUT
                ) {
                    val total = effectiveTotalFrames()
                    if (total > 1) {
                        currentFrame = (currentFrame + 1) % total
                    }
                }
            }
        }
    }

    private fun resetProgressThrottle() {
        lastProgressPushNs = 0L
    }

    private fun updateBusyProgressThrottled(
        progress: Float,
        message: String? = null,
        force: Boolean = false,
    ) {
        val now = System.nanoTime()
        if (!force && progress < 0.99f && now - lastProgressPushNs < PROGRESS_THROTTLE_NS) {
            return
        }
        lastProgressPushNs = now
        busyProgress = progress.coerceIn(0f, 1f)
        if (message != null) {
            busyMessage = message
        }
    }

    private fun updateExportProgressThrottled(format: ExportFormat, progress: Float) {
        val now = System.nanoTime()
        if (progress < 0.99f && now - lastProgressPushNs < PROGRESS_THROTTLE_NS) {
            return
        }
        lastProgressPushNs = now
        exportState = ExportUiState.Exporting(format = format, progress = progress.coerceIn(0f, 1f))
    }

    private fun restoreDraftIfAvailable() {
        val store = draftStore ?: return
        scope.launch {
            val saved = withContext(Dispatchers.IO) { store.load() } ?: return@launch
            if (hasUserMutated || busyMessage != null) return@launch
            val restoredCount = withContext(Dispatchers.IO) {
                assetStore.restoreMetadataJson(saved.assetMetadataJson)
            }
            if (restoredCount <= 0 || hasUserMutated || busyMessage != null) return@launch
            val sanitized = sanitizeRestoredDocument(saved.document)
            val hasContent = sanitized.slotMedia.isNotEmpty() ||
                sanitized.wallMode.items.isNotEmpty() ||
                sanitized.layers.isNotEmpty()
            if (!hasContent) return@launch

            undoStack.reset(sanitized)
            doc = sanitized
            canUndo = false
            selectedLayerId = null
            selectedSlotId = null
            currentFrame = 0
            assetVersion += 1
            showToast("已恢复上次未完成作品")
        }
    }

    private fun sanitizeRestoredDocument(raw: CanvasDocument): CanvasDocument {
        val validSlots = SplitTreeLayout.resolve(raw.splitRoot).slots.map { it.slotId }.toSet()
        val keptSlots = raw.slotMedia.filter { (slotId, media) ->
            slotId in validSlots && assetStore.getAsset(media.assetId) != null
        }
        val keptWallItems = raw.wallMode.items.mapNotNull { item ->
            val liveId = item.liveAssetId
            if (assetStore.getAsset(item.thumbAssetId) == null) {
                null
            } else if (liveId != null && assetStore.getAsset(liveId) == null) {
                item.copy(liveAssetId = null, isDynamic = false, frameCount = 1)
            } else {
                item
            }
        }
        val keptLayers = raw.layers.mapNotNull { layer ->
            when (layer) {
                is CutoutStickerLayer ->
                    if (assetStore.getAsset(layer.assetId) != null) layer else null
                is PhotoCardLayer ->
                    if (assetStore.getAsset(layer.assetId) != null) layer else null
                is TextLayer -> {
                    val keptFillIds = layer.fillPhotoAssetIds.filter { assetStore.getAsset(it) != null }
                    if (keptFillIds.size == layer.fillPhotoAssetIds.size) {
                        layer
                    } else {
                        layer.copy(
                            fillPhotoAssetIds = keptFillIds,
                            fillMode = if (layer.fillMode == TextFillMode.PHOTO_FILL && keptFillIds.isEmpty()) {
                                TextFillMode.SOLID
                            } else {
                                layer.fillMode
                            },
                        )
                    }
                }
            }
        }
        return raw.copy(
            slotMedia = keptSlots,
            layers = keptLayers,
            wallMode = raw.wallMode.copy(items = keptWallItems),
        )
    }

    private fun scheduleDraftSave() {
        val store = draftStore ?: return
        hasPendingDraftSave = true
        draftSaveJob?.cancel()
        draftSaveJob = scope.launch {
            delay(DRAFT_SAVE_DEBOUNCE_MS)
            persistDraftNow(store)
        }
    }

    fun flushDraftIfPending() {
        val store = draftStore ?: return
        if (!hasPendingDraftSave) return
        draftSaveJob?.cancel()
        draftSaveJob = scope.launch {
            persistDraftNow(store)
        }
    }

    private suspend fun persistDraftNow(store: DraftStore) {
        val snapshotDoc = doc
        hasPendingDraftSave = false
        withContext(NonCancellable + Dispatchers.IO) {
            val metaJson = assetStore.exportMetadataJson()
            store.save(snapshotDoc, metaJson)
        }
    }

    private fun collectActiveAssetIds(): Set<String> {
        val docs = buildList {
            addAll(undoStack.allStates())
            add(doc)
            subEditorSnapshot?.let { add(it) }
        }
        val ids = LinkedHashSet(DraftStore.collectReferencedAssetIds(docs))
        pendingPhotoCardAsset?.id?.takeIf { it.isNotBlank() }?.let { ids.add(it) }
        return ids
    }

    private fun scheduleOrphanAssetPrune() {
        pruneJob?.cancel()
        pruneJob = scope.launch {
            delay(ORPHAN_PRUNE_DELAY_MS)
            if (busyMessage != null || activeSubEditor == SubEditorMode.REFINE_CUTOUT) return@launch
            val activeIds = collectActiveAssetIds()
            withContext(Dispatchers.IO) {
                assetStore.pruneUnusedAssets(activeIds)
            }
        }
    }

    companion object {
        private const val PROGRESS_THROTTLE_NS = 50_000_000L
        private const val DRAFT_SAVE_DEBOUNCE_MS = 600L
        private const val ORPHAN_PRUNE_DELAY_MS = 1500L
    }

    fun effectiveTotalFrames(): Int {
        val mediaFrames = doc.maxDynamicFrameCount()
        if (mediaFrames > 1) return mediaFrames
        return if (doc.hasAnyAnimation()) {
            ((doc.dynamicDurationMs * TARGET_DYNAMIC_FPS) / 1000L).toInt().coerceIn(12, 36)
        } else {
            1
        }
    }

    fun selectedLayer(): LayerItem? = doc.layers.firstOrNull { it.id == selectedLayerId }

    fun showToast(message: String) {
        toastJob?.cancel()
        toastMessage = message
        toastJob = scope.launch {
            delay(2600L)
            toastMessage = null
        }
    }

    private fun commitDoc(newDoc: CanvasDocument) {
        if (newDoc == doc) return
        hasUserMutated = true
        undoStack.push(newDoc)
        doc = newDoc
        canUndo = undoStack.canUndo
        scheduleDraftSave()
    }

    private fun previewDoc(newDoc: CanvasDocument) {
        hasUserMutated = true
        doc = newDoc
    }

    fun undo() {
        if (!undoStack.canUndo) return
        hasUserMutated = true
        val restored = undoStack.undo()
        doc = restored
        canUndo = undoStack.canUndo
        if (selectedLayerId != null && doc.layers.none { it.id == selectedLayerId }) {
            selectedLayerId = null
            if (activeSubEditor in setOf(SubEditorMode.TEXT, SubEditorMode.STICKER, SubEditorMode.PHOTO_CARD)) {
                activeSubEditor = SubEditorMode.NONE
            }
        }
        val validSlots = SplitTreeLayout.resolve(doc.splitRoot).slots.map { it.slotId }.toSet()
        if (selectedSlotId != null && selectedSlotId !in validSlots) {
            selectedSlotId = null
        }
        currentFrame = 0
        scheduleDraftSave()
    }

    fun requestResetConfirm() {
        showAddLayerMenu = false
        activeSubEditor = SubEditorMode.RESET_CONFIRM
    }

    fun dismissResetConfirm() {
        if (activeSubEditor == SubEditorMode.RESET_CONFIRM) {
            activeSubEditor = SubEditorMode.NONE
        }
    }

    fun resetAll() {
        draftSaveJob?.cancel()
        pruneJob?.cancel()
        hasPendingDraftSave = false
        hasUserMutated = true
        val fresh = CanvasDocument(
            template = doc.template,
            splitRoot = SplitTreeLayout.preset(doc.template),
            aspect = doc.aspect,
        )
        undoStack.reset(fresh)
        doc = fresh
        canUndo = false
        selectedLayerId = null
        selectedSlotId = null
        activeSubEditor = SubEditorMode.NONE
        subEditorSnapshot = null
        pendingPhotoCardAsset = null
        showAddLayerMenu = false
        hasAutoFilledExif = false
        currentFrame = 0
        scope.launch(Dispatchers.IO) {
            draftStore?.clear()
            assetStore.pruneUnusedAssets(emptySet())
        }
        showToast("画布已重置")
    }

    // ---- Template & Grid ----

    fun selectTemplate(preset: TemplatePreset) {
        val newRoot = SplitTreeLayout.preset(preset)
        val validIds = SplitTreeLayout.resolve(newRoot).slots.map { it.slotId }.toSet()
        val keptMedia = doc.slotMedia.filterKeys { it in validIds }
        val next = doc.copy(
            template = preset,
            splitRoot = newRoot,
            slotMedia = keptMedia,
            wallMode = doc.wallMode.copy(enabled = false),
        )
        if (selectedSlotId != null && selectedSlotId !in validIds) {
            selectedSlotId = validIds.firstOrNull()
        }
        if (isGridAdjustMode) {
            previewDoc(next)
        } else {
            commitDoc(next)
            if (keptMedia.size < doc.slotMedia.size) {
                scheduleOrphanAssetPrune()
            }
        }
    }

    fun enterGridAdjust() {
        showAddLayerMenu = false
        selectedLayerId = null
        val slots = SplitTreeLayout.resolve(doc.splitRoot).slots
        if (selectedSlotId == null || slots.none { it.slotId == selectedSlotId }) {
            selectedSlotId = slots.firstOrNull()?.slotId
        }
        subEditorSnapshot = doc
        activeSubEditor = SubEditorMode.GRID_ADJUST
    }

    fun updateDividerRatioLive(nodeId: String, newRatio: Float) {
        val updatedRoot = SplitTreeLayout.updateRatio(doc.splitRoot, nodeId, newRatio)
        previewDoc(doc.copy(splitRoot = updatedRoot))
    }

    fun splitSelectedSlot(axis: SplitAxis) {
        val targetSlot = selectedSlotId ?: SplitTreeLayout.resolve(doc.splitRoot).slots.firstOrNull()?.slotId ?: return
        val updatedRoot = SplitTreeLayout.splitSlot(doc.splitRoot, targetSlot, axis)
        previewDoc(doc.copy(splitRoot = updatedRoot))
    }

    fun removeSelectedSlot() {
        val slots = SplitTreeLayout.resolve(doc.splitRoot).slots
        if (slots.size <= 1) {
            showToast("至少保留 1 个网格")
            return
        }
        val targetSlot = selectedSlotId ?: return
        val updatedRoot = SplitTreeLayout.removeSlot(doc.splitRoot, targetSlot)
        val remainingIds = SplitTreeLayout.resolve(updatedRoot).slots.map { it.slotId }.toSet()
        val nextMedia = doc.slotMedia.filterKeys { it in remainingIds }
        selectedSlotId = remainingIds.firstOrNull()
        previewDoc(doc.copy(splitRoot = updatedRoot, slotMedia = nextMedia))
    }

    fun resetGridLayout() {
        val freshRoot = SplitTreeLayout.preset(doc.template)
        val validIds = SplitTreeLayout.resolve(freshRoot).slots.map { it.slotId }.toSet()
        val keptMedia = doc.slotMedia.filterKeys { it in validIds }
        selectedSlotId = validIds.firstOrNull()
        previewDoc(doc.copy(splitRoot = freshRoot, slotMedia = keptMedia))
    }

    // ---- Slot Selection & Transform ----

    fun selectSlot(slotId: String?) {
        selectedSlotId = slotId
        if (slotId != null) {
            selectedLayerId = null
            showAddLayerMenu = false
        }
    }

    fun updateSlotTransformLive(slotId: String, panX: Float, panY: Float, zoom: Float) {
        val existing = doc.slotMedia[slotId] ?: return
        val clampedZoom = zoom.coerceIn(1f, 4f)
        val maxPan = (clampedZoom - 1f) * 0.65f + 0.35f
        val updated = existing.copy(
            panX = panX.coerceIn(-maxPan, maxPan),
            panY = panY.coerceIn(-maxPan, maxPan),
            zoom = clampedZoom,
        )
        previewDoc(doc.copy(slotMedia = doc.slotMedia + (slotId to updated)))
    }

    fun commitGestureChanges() {
        if (doc != undoStack.current && activeSubEditor == SubEditorMode.NONE) {
            hasUserMutated = true
            undoStack.push(doc)
            canUndo = undoStack.canUndo
            scheduleDraftSave()
        }
    }

    fun resetSlotCrop(slotId: String) {
        val existing = doc.slotMedia[slotId] ?: return
        val updated = existing.copy(panX = 0f, panY = 0f, zoom = 1f)
        commitDoc(doc.copy(slotMedia = doc.slotMedia + (slotId to updated)))
    }

    fun clearSlot(slotId: String) {
        if (!doc.slotMedia.containsKey(slotId)) return
        commitDoc(doc.copy(slotMedia = doc.slotMedia - slotId))
        selectedSlotId = null
        scheduleOrphanAssetPrune()
        showToast("已移除该格照片")
    }

    fun swapSlots(fromSlotId: String, toSlotId: String) {
        if (fromSlotId == toSlotId) return
        val swapped = doc.swapSlotMedia(fromSlotId, toSlotId)
        if (swapped == doc) return
        commitDoc(swapped)
        selectedSlotId = toSlotId
        showToast("已互换格子位置")
    }

    // ---- Layer Management ----

    fun selectLayer(layerId: String?) {
        selectedLayerId = layerId
        if (layerId != null) {
            selectedSlotId = null
            showAddLayerMenu = false
        }
    }

    fun clearSelection() {
        selectedLayerId = null
        selectedSlotId = null
        showAddLayerMenu = false
    }

    fun openCutoutRefiner(layerId: String) {
        val target = doc.layers.firstOrNull { it.id == layerId } as? CutoutStickerLayer ?: return
        selectedLayerId = layerId
        selectedSlotId = null
        showAddLayerMenu = false
        scope.launch {
            busyMessage = if (target.isDynamic) "正在加载动态精修序列..." else "正在加载精修画布..."
            busyProgress = null
            if (target.isDynamic) {
                val loaded = withContext(Dispatchers.IO) {
                    assetStore.loadDynamicRefineData(
                        assetId = target.assetId,
                        maskWidth = TemporalMaskStabilizer.DEFAULT_MASK_SIZE,
                        maskHeight = TemporalMaskStabilizer.DEFAULT_MASK_SIZE,
                        rgbSampler = { bmp -> OnnxCutoutEngine.sampleRgb320(bmp) },
                    )
                }
                busyMessage = null
                if (loaded == null) {
                    showToast("该动态贴纸缺少可精修的原始帧数据")
                    return@launch
                }
                pendingRefineData = null
                pendingDynamicRefineData = loaded
                pendingRefineLayerId = layerId
                activeSubEditor = SubEditorMode.REFINE_CUTOUT
            } else {
                val loaded = withContext(Dispatchers.IO) {
                    assetStore.loadRefineData(target.assetId)
                }
                busyMessage = null
                if (loaded == null) {
                    showToast("该贴纸缺少可精修的原图数据")
                    return@launch
                }
                pendingDynamicRefineData = null
                pendingRefineData = loaded
                pendingRefineLayerId = layerId
                activeSubEditor = SubEditorMode.REFINE_CUTOUT
            }
        }
    }

    fun dismissCutoutRefiner() {
        pendingRefineData = null
        pendingDynamicRefineData = null
        pendingRefineLayerId = null
        if (activeSubEditor == SubEditorMode.REFINE_CUTOUT) {
            activeSubEditor = SubEditorMode.NONE
        }
    }

    fun commitDynamicRefinedCutout(
        keyframeDeltas: Map<Int, ByteArray>,
        onCacheInvalidated: () -> Unit,
    ) {
        val layerId = pendingRefineLayerId ?: return
        val refine = pendingDynamicRefineData ?: return
        val target = doc.layers.firstOrNull { it.id == layerId } as? CutoutStickerLayer ?: return
        pendingDynamicRefineData = null
        pendingRefineLayerId = null
        activeSubEditor = SubEditorMode.NONE

        scope.launch {
            resetProgressThrottle()
            busyMessage = "正在跨帧传播并合成动图..."
            busyProgress = 0.05f
            try {
                withContext(Dispatchers.Default) {
                    val finalMasks = TemporalMaskStabilizer.propagateAndApply(
                        autoMasks = refine.autoMasks,
                        rgbSamples = refine.rgbSamples,
                        keyframeDeltas = keyframeDeltas,
                        width = refine.maskWidth,
                        height = refine.maskHeight,
                    )
                    val croppedFrames = OnnxCutoutEngine.composeDynamicFramesFromMasks(
                        sourceFrames = refine.sourceFrames,
                        masks320 = finalMasks,
                        maskWidth = refine.maskWidth,
                        maskHeight = refine.maskHeight,
                        onProgress = { done, total ->
                            val frac = done.toFloat() / total.coerceAtLeast(1)
                            updateBusyProgressThrottled(
                                progress = 0.15f + frac * 0.80f,
                                message = "正在合成精修动图 ($done/$total)...",
                            )
                        },
                    )
                    assetStore.saveDynamicRefinedCutout(
                        assetId = target.assetId,
                        keyframeDeltas = keyframeDeltas,
                        croppedFrames = croppedFrames,
                    )
                }
                onCacheInvalidated()
                assetVersion += 1
                isPlayingAnimation = true
                currentFrame = 0
                scheduleDraftSave()
                showToast(
                    if (keyframeDeltas.isEmpty()) "已恢复自动时序抠图" else "动态精修已应用 (${keyframeDeltas.size} 关键帧)",
                )
            } catch (t: Throwable) {
                showToast("动态精修保存失败：${t.message ?: "请重试"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    fun commitRefinedCutout(
        editedMask: android.graphics.Bitmap,
        onCacheInvalidated: () -> Unit,
    ) {
        val layerId = pendingRefineLayerId ?: return
        val refine = pendingRefineData ?: return
        val target = doc.layers.firstOrNull { it.id == layerId } as? CutoutStickerLayer ?: return
        pendingRefineData = null
        pendingRefineLayerId = null
        activeSubEditor = SubEditorMode.NONE

        scope.launch {
            busyMessage = "正在应用精修结果..."
            busyProgress = null
            try {
                withContext(Dispatchers.Default) {
                    val cropped = OnnxCutoutEngine.composeCutoutFromMask(refine.source, editedMask)
                    assetStore.saveRefinedCutout(
                        assetId = target.assetId,
                        editedMask = editedMask,
                        croppedResult = cropped,
                    )
                }
                onCacheInvalidated()
                assetVersion += 1
                scheduleDraftSave()
                showToast("主体精修已应用")
            } catch (t: Throwable) {
                showToast("精修保存失败：${t.message ?: "请重试"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    fun confirmPhotoFrameChoice(style: PhotoCardStyle) {
        val asset = pendingPhotoCardAsset ?: return
        pendingPhotoCardAsset = null
        activeSubEditor = SubEditorMode.NONE
        val offset = ((doc.layers.size % 4) - 1.5f) * 0.03f
        val card = PhotoCardLayer(
            id = "card_${UUID.randomUUID().toString().take(8)}",
            assetId = asset.id,
            style = style,
            cardTitle = if (asset.isDynamic) "Live Moment" else "Now Playing",
            cardSubtitle = "来拼 · LeonPin",
            x = (0.5f + offset).coerceIn(0.25f, 0.75f),
            y = (0.48f + offset).coerceIn(0.25f, 0.75f),
            scale = 0.50f,
            isDynamic = asset.isDynamic,
            frameCount = asset.frameCount,
        )
        commitDoc(doc.copy(layers = doc.layers + card))
        selectedLayerId = card.id
        selectedSlotId = null
    }

    fun dismissPhotoFrameChoice() {
        pendingPhotoCardAsset = null
        if (activeSubEditor == SubEditorMode.PHOTO_FRAME_PICK) {
            activeSubEditor = SubEditorMode.NONE
        }
        scheduleOrphanAssetPrune()
    }

    fun openLayerEditor(layerId: String) {
        val target = doc.layers.firstOrNull { it.id == layerId } ?: return
        selectedLayerId = layerId
        selectedSlotId = null
        showAddLayerMenu = false
        subEditorSnapshot = doc
        activeSubEditor = when (target) {
            is TextLayer -> SubEditorMode.TEXT
            is CutoutStickerLayer -> SubEditorMode.STICKER
            is PhotoCardLayer -> SubEditorMode.PHOTO_CARD
        }
    }

    fun addTextLayer() {
        showAddLayerMenu = false
        val newLayer = TextLayer(
            id = "text_${UUID.randomUUID().toString().take(8)}",
            text = "来拼日常",
            x = 0.5f,
            y = 0.52f,
        )
        val next = doc.copy(layers = doc.layers + newLayer)
        commitDoc(next)
        selectedLayerId = newLayer.id
        selectedSlotId = null
        subEditorSnapshot = doc
        activeSubEditor = SubEditorMode.TEXT
    }

    fun deleteLayer(layerId: String) {
        val nextLayers = doc.layers.filterNot { it.id == layerId }
        if (nextLayers.size == doc.layers.size) return
        commitDoc(doc.copy(layers = nextLayers))
        if (selectedLayerId == layerId) {
            selectedLayerId = null
            if (activeSubEditor in setOf(SubEditorMode.TEXT, SubEditorMode.STICKER, SubEditorMode.PHOTO_CARD)) {
                activeSubEditor = SubEditorMode.NONE
                subEditorSnapshot = null
            }
        }
        scheduleOrphanAssetPrune()
    }

    /** Moves layer toward front (higher z-index). */
    fun moveLayerUp(layerId: String) {
        val idx = doc.layers.indexOfFirst { it.id == layerId }
        if (idx < 0 || idx >= doc.layers.lastIndex) return
        val mutable = doc.layers.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(idx + 1, item)
        commitDoc(doc.copy(layers = mutable))
    }

    /** Moves layer toward back (lower z-index), enabling subject-over-text occlusion. */
    fun moveLayerDown(layerId: String) {
        val idx = doc.layers.indexOfFirst { it.id == layerId }
        if (idx <= 0) return
        val mutable = doc.layers.toMutableList()
        val item = mutable.removeAt(idx)
        mutable.add(idx - 1, item)
        commitDoc(doc.copy(layers = mutable))
    }

    fun updateLayerTransformLive(
        layerId: String,
        x: Float,
        y: Float,
        scale: Float,
        rotationDeg: Float,
    ) {
        val clampedX = x.coerceIn(0.04f, 0.96f)
        val clampedY = y.coerceIn(0.04f, 0.96f)
        val clampedScale = scale.coerceIn(0.15f, 2.6f)
        val wrappedRot = ((rotationDeg + 180f) % 360f + 360f) % 360f - 180f
        updateLayerLive(layerId) { layer ->
            when (layer) {
                is CutoutStickerLayer -> layer.copy(
                    x = clampedX,
                    y = clampedY,
                    scale = clampedScale,
                    rotationDeg = wrappedRot,
                )
                is PhotoCardLayer -> layer.copy(
                    x = clampedX,
                    y = clampedY,
                    scale = clampedScale,
                    rotationDeg = wrappedRot,
                )
                is TextLayer -> layer.copy(
                    x = clampedX,
                    y = clampedY,
                    scale = clampedScale,
                    rotationDeg = wrappedRot,
                )
            }
        }
    }

    fun updateLayerLive(layerId: String, transform: (LayerItem) -> LayerItem) {
        val updated = doc.layers.map { if (it.id == layerId) transform(it) else it }
        previewDoc(doc.copy(layers = updated))
    }

    fun cancelSubEditor() {
        isEyedropperActive = false
        isFreehandDrawingActive = false
        subEditorSnapshot?.let { snapshot ->
            doc = snapshot
        }
        subEditorSnapshot = null
        activeSubEditor = SubEditorMode.NONE
    }

    fun confirmSubEditor() {
        isEyedropperActive = false
        isFreehandDrawingActive = false
        val baseline = subEditorSnapshot
        subEditorSnapshot = null
        activeSubEditor = SubEditorMode.NONE
        if (baseline != null && doc != baseline) {
            hasUserMutated = true
            undoStack.push(doc)
            canUndo = undoStack.canUndo
            scheduleDraftSave()
            scheduleOrphanAssetPrune()
        }
    }

    // ---- Phase 2 Text Interactive Modes (Eyedropper, Freehand Path, Photo Fill) ----

    fun startEyedropper(compositor: CanvasCompositor) {
        isFreehandDrawingActive = false
        isEyedropperActive = true
        sampleEyedropperAt(eyedropperNormPos.x, eyedropperNormPos.y, compositor)
    }

    fun sampleEyedropperAt(nx: Float, ny: Float, compositor: CanvasCompositor) {
        val clampedX = nx.coerceIn(0.02f, 0.98f)
        val clampedY = ny.coerceIn(0.02f, 0.98f)
        eyedropperNormPos = NormalizedPoint(clampedX, clampedY)
        val sampled = compositor.sampleCanvasColorAt(
            doc = doc,
            assetStore = assetStore,
            frameIndex = currentFrame,
            totalFrames = effectiveTotalFrames(),
            nx = clampedX,
            ny = clampedY,
        )
        val palette = ColorHarmony.buildHarmonyPalette(sampled)
        eyedropperPalette = palette
        val layerId = selectedLayerId ?: return
        updateLayerLive(layerId) { layer ->
            if (layer is TextLayer) layer.copy(fillMode = TextFillMode.SOLID, textColorArgb = palette.exactArgb) else layer
        }
    }

    fun stopEyedropper() {
        isEyedropperActive = false
    }

    fun startFreehandPathDraw() {
        isEyedropperActive = false
        isFreehandDrawingActive = true
        val layerId = selectedLayerId ?: return
        updateLayerLive(layerId) { layer ->
            if (layer is TextLayer) layer.copy(pathMode = TextPathMode.FREEHAND_PATH) else layer
        }
    }

    fun updateFreehandPathLive(rawPoints: List<NormalizedPoint>) {
        val layerId = selectedLayerId ?: return
        val smoothed = FreehandPathSmoother.smooth(rawPoints)
        updateLayerLive(layerId) { layer ->
            if (layer is TextLayer) layer.copy(pathMode = TextPathMode.FREEHAND_PATH, freehandPoints = smoothed) else layer
        }
    }

    fun clearFreehandPath() {
        val layerId = selectedLayerId ?: return
        updateLayerLive(layerId) { layer ->
            if (layer is TextLayer) layer.copy(freehandPoints = emptyList()) else layer
        }
    }

    fun stopFreehandPathDraw() {
        isFreehandDrawingActive = false
    }

    fun onTextFillPhotosPicked(uris: List<Uri>) {
        val layerId = selectedLayerId ?: return
        if (uris.isEmpty() || busyMessage != null) return
        scope.launch {
            resetProgressThrottle()
            busyMessage = "正在装填 ${uris.size} 张笔画照片..."
            busyProgress = 0.05f
            try {
                val ids = withContext(Dispatchers.IO) {
                    mediaImportService.importTextFillPhotos(uris) { p ->
                        updateBusyProgressThrottled(0.05f + p * 0.90f)
                    }
                }
                if (ids.isNotEmpty()) {
                    assetVersion += 1
                    updateLayerLive(layerId) { layer ->
                        if (layer is TextLayer) {
                            layer.copy(
                                fillMode = TextFillMode.PHOTO_FILL,
                                fillPhotoAssetIds = ids,
                            )
                        } else layer
                    }
                    showToast("已将 ${ids.size} 张照片填入文字笔画")
                }
            } catch (t: Throwable) {
                showToast("文字填图导入失败：${t.message ?: "请重试"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    // ---- Phase 3 Freeform 128-Photo Wall ----

    fun enterWallMode() {
        showAddLayerMenu = false
        selectedSlotId = null
        if (!doc.wallMode.enabled) {
            commitDoc(doc.copy(wallMode = doc.wallMode.copy(enabled = true)))
        }
    }

    fun setWallLayout(layout: WallLayoutType) {
        commitDoc(doc.copy(wallMode = doc.wallMode.copy(enabled = true, layout = layout)))
    }

    fun setWallSeam(seam: WallSeamStyle) {
        commitDoc(doc.copy(wallMode = doc.wallMode.copy(enabled = true, seam = seam)))
    }

    fun setWallSort(sort: WallSortMode) {
        val nextSeed = if (sort == WallSortMode.RANDOM) doc.wallMode.randomSeed + 1 else doc.wallMode.randomSeed
        commitDoc(doc.copy(wallMode = doc.wallMode.copy(enabled = true, sort = sort, randomSeed = nextSeed)))
    }

    fun adjustWallDensity(deltaStep: Int) {
        val next = (doc.wallMode.densityDelta + deltaStep).coerceIn(-2, 2)
        if (next == doc.wallMode.densityDelta) return
        commitDoc(doc.copy(wallMode = doc.wallMode.copy(enabled = true, densityDelta = next)))
    }

    fun clearWallPhotos() {
        if (doc.wallMode.items.isEmpty()) return
        commitDoc(doc.copy(wallMode = WallModeConfig(enabled = true)))
        scheduleOrphanAssetPrune()
        showToast("已清空自由拼图墙")
    }

    fun onWallPhotosPicked(uris: List<Uri>, keepLive: Boolean, append: Boolean = true) {
        if (uris.isEmpty() || busyMessage != null) return
        showAddLayerMenu = false
        val existingItems = if (append && doc.wallMode.enabled) doc.wallMode.items else emptyList()
        val remainingCap = (WallLayoutEngine.MAX_WALL_ITEMS - existingItems.size).coerceAtLeast(0)
        if (remainingCap <= 0) {
            showToast("自由拼图墙已达 ${WallLayoutEngine.MAX_WALL_ITEMS} 张上限")
            return
        }
        val toImport = uris.take(remainingCap)
        val existingLive = existingItems.count { it.isDynamic }

        scope.launch {
            resetProgressThrottle()
            busyMessage = "正在导入自由拼图墙 (0/${toImport.size})..."
            busyProgress = 0.02f
            try {
                val res = withContext(Dispatchers.IO) {
                    mediaImportService.importWallItems(
                        uris = toImport,
                        keepLive = keepLive,
                        existingLiveCount = existingLive,
                        onProgress = { p ->
                            val done = (p * toImport.size).roundToInt().coerceIn(1, toImport.size)
                            updateBusyProgressThrottled(
                                progress = p,
                                message = "正在导入自由拼图墙 ($done/${toImport.size})...",
                            )
                        },
                    )
                }
                if (res.items.isNotEmpty()) {
                    assetVersion += 1
                    val merged = existingItems + res.items
                    commitDoc(
                        doc.copy(
                            wallMode = doc.wallMode.copy(
                                enabled = true,
                                items = merged,
                            ),
                        ),
                    )
                    selectedSlotId = null
                    selectedLayerId = null
                    if (res.liveCount > 0) {
                        isPlayingAnimation = true
                        currentFrame = 0
                    }
                    val toast = when {
                        res.downgradedLiveCount > 0 ->
                            "自由拼图最多支持 ${WallLayoutEngine.MAX_WALL_LIVE_ITEMS} 张实况同播，其余 ${res.downgradedLiveCount} 张已转为高清静图"
                        res.liveCount > 0 ->
                            "已拼入 ${merged.size} 张照片（含 ${existingLive + res.liveCount} 张实况）"
                        else ->
                            "已拼入 ${merged.size} 张照片，可切换 5 种布局与明度/色调排序"
                    }
                    showToast(toast)
                } else {
                    showToast("未能读取所选照片")
                }
            } catch (t: Throwable) {
                showToast("自由拼图导入失败：${t.message ?: "请重试"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    // ---- Style Actions ----

    fun setAspect(aspect: CanvasAspect) = commitDoc(doc.copy(aspect = aspect))

    fun setSeam(seam: SeamStyle) = commitDoc(doc.copy(seam = seam))

    fun setBackground(background: PaperBackground) {
        commitDoc(doc.copy(background = background, diffuseMotion = DiffuseMotionPreset.NONE))
    }

    fun setDiffuseMotion(preset: DiffuseMotionPreset) {
        val wasAnimated = doc.hasAnyAnimation()
        commitDoc(doc.copy(diffuseMotion = preset))
        if (preset != DiffuseMotionPreset.NONE && !wasAnimated) {
            isPlayingAnimation = true
            currentFrame = 0
        }
    }

    fun setBackgroundFalseColor(preset: FalseColorPreset) {
        val nextIntensity = if (doc.backgroundFilterIntensity <= 0.05f) 0.85f else doc.backgroundFilterIntensity
        commitDoc(
            doc.copy(
                backgroundFilter = BackgroundPhotoFilter.FALSE_COLOR,
                backgroundFilterIntensity = nextIntensity,
                backgroundFalseColor = preset,
            ),
        )
    }

    fun setSlotCoverFrameLive(slotId: String, frameIndex: Int) {
        val current = doc.slotMedia[slotId] ?: return
        if (!current.isDynamic || current.frameCount <= 1) return
        val clamped = frameIndex.coerceIn(0, current.frameCount - 1)
        if (isPlayingAnimation) {
            isPlayingAnimation = false
        }
        currentFrame = 0
        if (current.coverFrameIndex == clamped) return
        val nextMap = LinkedHashMap(doc.slotMedia)
        nextMap[slotId] = current.copy(coverFrameIndex = clamped)
        previewDoc(doc.copy(slotMedia = nextMap))
    }

    fun commitSlotCoverFrame() {
        commitDoc(doc)
    }

    fun setLayerCoverFrameLive(layerId: String, frameIndex: Int) {
        if (isPlayingAnimation) {
            isPlayingAnimation = false
        }
        currentFrame = 0
        updateLayerLive(layerId) { layer ->
            when (layer) {
                is CutoutStickerLayer -> {
                    val maxIdx = (layer.frameCount - 1).coerceAtLeast(0)
                    layer.copy(coverFrameIndex = frameIndex.coerceIn(0, maxIdx))
                }
                is PhotoCardLayer -> {
                    val maxIdx = (layer.frameCount - 1).coerceAtLeast(0)
                    layer.copy(coverFrameIndex = frameIndex.coerceIn(0, maxIdx))
                }
                else -> layer
            }
        }
    }

    fun setVignetteIntensityLive(value: Float) {
        previewDoc(doc.copy(vignetteIntensity = value.coerceIn(0f, 1f)))
    }

    fun setBackgroundFilter(filter: BackgroundPhotoFilter) {
        val nextIntensity = if (filter == BackgroundPhotoFilter.NONE) {
            0f
        } else if (doc.backgroundFilterIntensity <= 0.05f) {
            0.55f
        } else {
            doc.backgroundFilterIntensity
        }
        commitDoc(
            doc.copy(
                backgroundFilter = filter,
                backgroundFilterIntensity = nextIntensity,
                backgroundBlurIntensity = if (filter == BackgroundPhotoFilter.BLUR) nextIntensity else 0f,
            ),
        )
    }

    fun setBackgroundFilterIntensityLive(value: Float) {
        val clamped = value.coerceIn(0f, 1f)
        previewDoc(
            doc.copy(
                backgroundFilterIntensity = clamped,
                backgroundBlurIntensity = if (doc.backgroundFilter == BackgroundPhotoFilter.BLUR) clamped else 0f,
            ),
        )
    }

    fun commitLightingChanges() {
        if (doc != undoStack.current) {
            hasUserMutated = true
            undoStack.push(doc)
            canUndo = undoStack.canUndo
            scheduleDraftSave()
        }
    }

    fun resetLighting() {
        if (doc.vignetteIntensity == 0f &&
            doc.backgroundBlurIntensity == 0f &&
            doc.backgroundFilter == BackgroundPhotoFilter.NONE
        ) return
        commitDoc(
            doc.copy(
                vignetteIntensity = 0f,
                backgroundBlurIntensity = 0f,
                backgroundFilter = BackgroundPhotoFilter.NONE,
                backgroundFilterIntensity = 0.55f,
            ),
        )
    }

    fun extractInPlaceSubjectFromSlot(slotId: String? = null) {
        if (busyMessage != null) return
        val resolvedSlots = SplitTreeLayout.resolve(doc.splitRoot).slots
        val targetSlot = (slotId ?: selectedSlotId)?.let { id ->
            resolvedSlots.firstOrNull { it.slotId == id && doc.slotMedia.containsKey(id) }
        } ?: resolvedSlots.firstOrNull { doc.slotMedia.containsKey(it.slotId) }
        if (targetSlot == null) {
            showToast("请先在画布中放入照片")
            return
        }
        val media = doc.slotMedia[targetSlot.slotId] ?: return
        val allowDynamic = media.isDynamic && media.frameCount > 1 && doc.canAddDynamicMedia()
        val frameCount = if (allowDynamic) media.frameCount else 1

        scope.launch {
            resetProgressThrottle()
            busyMessage = if (allowDynamic) "正在原位抠取动态主体..." else "正在原位抠取主体..."
            busyProgress = 0.05f
            try {
                val canvasAspect = doc.aspect.ratioWidth / doc.aspect.ratioHeight
                val slotPixelAspect = (targetSlot.rect.width * canvasAspect) /
                    targetSlot.rect.height.coerceAtLeast(0.01f)
                val maxDim = if (allowDynamic) 720 else 1440
                val frameW: Int
                val frameH: Int
                if (slotPixelAspect >= 1f) {
                    frameW = maxDim
                    frameH = (maxDim / slotPixelAspect).roundToInt().coerceAtLeast(64)
                } else {
                    frameH = maxDim
                    frameW = (maxDim * slotPixelAspect).roundToInt().coerceAtLeast(64)
                }

                val extracted = withContext(Dispatchers.Default) {
                    val framedList = ArrayList<Bitmap>(frameCount)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    for (i in 0 until frameCount) {
                        val src = assetStore.getFrameBitmap(media.assetId, i) ?: continue
                        val out = Bitmap.createBitmap(frameW, frameH, Bitmap.Config.ARGB_8888)
                        val c = Canvas(out)
                        val bw = src.width.toFloat().coerceAtLeast(1f)
                        val bh = src.height.toFloat().coerceAtLeast(1f)
                        val clampedZoom = media.zoom.coerceIn(0.6f, 5f)
                        val scale = maxOf(frameW / bw, frameH / bh) * clampedZoom
                        val ox = frameW * 0.5f - (bw * scale) * 0.5f + media.panX * frameW
                        val oy = frameH * 0.5f - (bh * scale) * 0.5f + media.panY * frameH
                        val matrix = Matrix().apply {
                            postScale(scale, scale)
                            postTranslate(ox, oy)
                        }
                        c.drawBitmap(src, matrix, paint)
                        framedList.add(out)
                    }
                    if (framedList.isEmpty()) throw IllegalStateException("无法读取槽位画面")
                    mediaImportService.extractInPlaceSubjectFromFrames(framedList) { p ->
                        updateBusyProgressThrottled(
                            progress = 0.10f + p * 0.88f,
                            message = if (allowDynamic) {
                                "正在原位抠取动态主体 ${(p * 100f).roundToInt()}%"
                            } else {
                                "正在原位抠取主体 ${(p * 100f).roundToInt()}%"
                            },
                        )
                    }
                }

                val bounds = extracted.cropBounds
                val sw = extracted.sourceWidth.toFloat().coerceAtLeast(1f)
                val sh = extracted.sourceHeight.toFloat().coerceAtLeast(1f)
                val nr = targetSlot.rect
                val centerX = nr.left + ((bounds.left + bounds.right) * 0.5f / sw) * nr.width
                val centerY = nr.top + ((bounds.top + bounds.bottom) * 0.5f / sh) * nr.height
                val canvasUnitW = if (canvasAspect >= 1f) canvasAspect else 1f
                val canvasUnitH = if (canvasAspect >= 1f) 1f else 1f / canvasAspect
                val drawW = (bounds.width / sw) * nr.width * canvasUnitW
                val drawH = (bounds.height / sh) * nr.height * canvasUnitH
                val alignedScale = maxOf(drawW, drawH).coerceIn(0.15f, 2.6f)

                val asset = extracted.asset
                assetVersion += 1
                val sticker = CutoutStickerLayer(
                    id = "sticker_${UUID.randomUUID().toString().take(8)}",
                    assetId = asset.id,
                    label = if (asset.isDynamic) "原位动态主体" else "原位主体",
                    x = centerX.coerceIn(0.04f, 0.96f),
                    y = centerY.coerceIn(0.04f, 0.96f),
                    scale = alignedScale,
                    borderEnabled = false,
                    borderStyle = StickerBorderStyle.NONE,
                    shadowEnabled = false,
                    isDynamic = asset.isDynamic,
                    frameCount = asset.frameCount,
                )
                commitDoc(doc.copy(layers = doc.layers + sticker))
                selectedLayerId = sticker.id
                selectedSlotId = null
                if (asset.isDynamic) {
                    isPlayingAnimation = true
                    currentFrame = 0
                }
                showToast("已原位抠出主体，可直接搭配背景滤镜或文字遮挡")
            } catch (t: Throwable) {
                showToast("原位抠主体失败：${t.message ?: "请重试"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    fun updateExifWatermark(transform: (ExifWatermarkConfig) -> ExifWatermarkConfig) {
        commitDoc(doc.copy(exifWatermark = transform(doc.exifWatermark)))
    }

    fun togglePlayback() {
        isPlayingAnimation = !isPlayingAnimation
    }

    // ---- Media Import, Batch Slots & Motion Choice ----

    fun onExternalSharedMedia(uris: List<Uri>) {
        if (uris.isEmpty()) return
        onBatchSlotsPicked(
            uris = uris,
            startSlotId = null,
            keepLive = true,
            isExternalShare = true,
        )
    }

    fun onBatchSlotsPicked(
        uris: List<Uri>,
        startSlotId: String?,
        keepLive: Boolean,
        isExternalShare: Boolean = false,
    ) {
        if (uris.isEmpty() || busyMessage != null) return
        hasUserMutated = true
        showAddLayerMenu = false
        scope.launch {
            resetProgressThrottle()
            val baseDoc = doc
            val plan = BatchSlotPlanner.planSlotFill(
                doc = baseDoc,
                selectedCount = uris.size,
                startSlotId = startSlotId,
                isExternalShare = isExternalShare,
            )
            if (plan.targetSlotIds.isEmpty()) {
                showToast("当前模板没有可填入的网格")
                return@launch
            }

            val chosenUris = uris.take(plan.targetSlotIds.size)
            busyMessage = "正在解析 ${chosenUris.size} 项素材..."
            busyProgress = 0.02f

            try {
                val dynamicCandidates = if (keepLive) {
                    withContext(Dispatchers.IO) {
                        chosenUris.map { uri ->
                            runCatching { mediaImportService.probeIsDynamicOrMotionPhoto(uri) }
                                .getOrDefault(false)
                        }
                    }
                } else {
                    List(chosenUris.size) { false }
                }

                val existingDynamic = baseDoc.dynamicMediaCount()
                val replacingDynamic = if (plan.replacedAllSlots) {
                    baseDoc.slotMedia.values.count { it.isDynamic }
                } else {
                    plan.targetSlotIds.count { slotId -> baseDoc.slotMedia[slotId]?.isDynamic == true }
                }

                val quotaPlan = BatchSlotPlanner.allocateDynamicQuota(
                    isDynamicCandidates = dynamicCandidates,
                    keepLiveEnabled = keepLive,
                    existingDynamicCount = existingDynamic,
                    replacingDynamicCount = replacingDynamic,
                )

                val total = chosenUris.size
                val nextSlotMedia = if (plan.replacedAllSlots) {
                    LinkedHashMap<String, SlotMedia>()
                } else {
                    val validIds = SplitTreeLayout.resolve(plan.splitRoot).slots.map { it.slotId }.toSet()
                    LinkedHashMap(baseDoc.slotMedia.filterKeys { it in validIds })
                }

                var updatedDoc = baseDoc.copy(
                    template = plan.template,
                    splitRoot = plan.splitRoot,
                )
                var importedDynamicCount = 0
                var failedCount = 0

                for (i in chosenUris.indices) {
                    val uri = chosenUris[i]
                    val slotId = plan.targetSlotIds[i]
                    val asDynamic = quotaPlan.keepDynamicFlags[i]
                    val itemLabel = if (asDynamic) "提取实况" else "导入照片"
                    busyMessage = "正在$itemLabel (${i + 1}/$total)..."

                    val imported = try {
                        withContext(Dispatchers.IO) {
                            mediaImportService.importSlotMedia(
                                uri = uri,
                                preferDynamic = asDynamic,
                                allowDynamic = asDynamic,
                                onProgress = { p ->
                                    updateBusyProgressThrottled((i + p) / total.toFloat())
                                },
                            )
                        }
                    } catch (_: Throwable) {
                        failedCount += 1
                        null
                    }

                    if (imported != null) {
                        val asset = imported.asset
                        updatedDoc = applyExifIfNeeded(updatedDoc, asset.exif)
                        nextSlotMedia[slotId] = SlotMedia(
                            assetId = asset.id,
                            isDynamic = asset.isDynamic,
                            frameCount = asset.frameCount,
                        )
                        if (asset.isDynamic) importedDynamicCount += 1
                    }
                }

                val successCount = total - failedCount
                if (successCount > 0) {
                    assetVersion += 1
                    updatedDoc = updatedDoc.copy(slotMedia = nextSlotMedia)
                    commitDoc(updatedDoc)
                    scheduleOrphanAssetPrune()
                    selectedSlotId = plan.targetSlotIds.firstOrNull()
                    selectedLayerId = null
                    if (importedDynamicCount > 0) {
                        isPlayingAnimation = true
                        currentFrame = 0
                    }

                    val msg = buildString {
                        if (isExternalShare) {
                            append("已从图库导入 $successCount 项")
                        } else {
                            append("已导入 $successCount 张背景")
                        }
                        if (importedDynamicCount > 0) append("（含 $importedDynamicCount 个动态）")
                        if (quotaPlan.downgradedCount > 0) {
                            append("，超 $MAX_DYNAMIC_LAYERS 个的 ${quotaPlan.downgradedCount} 项已转静态")
                        }
                        if (plan.skippedCount > 0) {
                            append("，超出格数的 ${plan.skippedCount} 项已略过")
                        }
                        if (failedCount > 0) {
                            append("，$failedCount 项读取失败")
                        }
                    }
                    showToast(msg)
                } else {
                    showToast("未能读取所选素材")
                }
            } catch (t: Throwable) {
                showToast("批量导入失败：${t.message ?: "请重试"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    fun onMediaPicked(uri: Uri, target: PendingImportTarget, slotId: String? = null) {
        if (busyMessage != null) return
        showAddLayerMenu = false
        scope.launch {
            busyMessage = "正在解析素材..."
            busyProgress = null
            val isDynamic = try {
                withContext(Dispatchers.IO) {
                    mediaImportService.probeIsDynamicOrMotionPhoto(uri)
                }
            } catch (_: Throwable) {
                false
            }
            busyMessage = null

            if (isDynamic) {
                val replacingDynamicSlot =
                    target == PendingImportTarget.SLOT && slotId != null && doc.slotMedia[slotId]?.isDynamic == true
                val canAllowDynamic = replacingDynamicSlot || doc.canAddDynamicMedia()
                if (canAllowDynamic) {
                    pendingMotionChoice = PendingMotionChoice(uri = uri, target = target, slotId = slotId)
                    activeSubEditor = SubEditorMode.MOTION_CHOICE
                } else {
                    showToast("已达 $MAX_DYNAMIC_LAYERS 个动态素材上限，已自动导入静态首帧")
                    executeImport(uri, target, slotId, preferDynamic = false, allowDynamic = false)
                }
            } else {
                executeImport(uri, target, slotId, preferDynamic = false, allowDynamic = false)
            }
        }
    }

    fun confirmMotionChoice(asDynamic: Boolean) {
        val pending = pendingMotionChoice ?: return
        pendingMotionChoice = null
        activeSubEditor = SubEditorMode.NONE
        executeImport(
            uri = pending.uri,
            target = pending.target,
            slotId = pending.slotId,
            preferDynamic = asDynamic,
            allowDynamic = asDynamic,
        )
    }

    fun dismissMotionChoice() {
        pendingMotionChoice = null
        if (activeSubEditor == SubEditorMode.MOTION_CHOICE) {
            activeSubEditor = SubEditorMode.NONE
        }
    }

    private fun executeImport(
        uri: Uri,
        target: PendingImportTarget,
        slotId: String?,
        preferDynamic: Boolean,
        allowDynamic: Boolean,
    ) {
        scope.launch {
            resetProgressThrottle()
            val baseLabel = when (target) {
                PendingImportTarget.CUTOUT_STICKER -> if (preferDynamic) "正在离线抠图动态序列" else "正在离线抠图"
                else -> if (preferDynamic) "正在提取实况帧" else "正在导入照片"
            }
            busyMessage = "$baseLabel..."
            busyProgress = 0.02f
            try {
                val imported = withContext(Dispatchers.IO) {
                    when (target) {
                        PendingImportTarget.SLOT -> mediaImportService.importSlotMedia(
                            uri = uri,
                            preferDynamic = preferDynamic,
                            allowDynamic = allowDynamic,
                            onProgress = { p ->
                                updateBusyProgressThrottled(
                                    progress = p,
                                    message = "$baseLabel ${(p * 100f).roundToInt()}%",
                                )
                            },
                        )
                        PendingImportTarget.CUTOUT_STICKER -> mediaImportService.importCutoutSticker(
                            uri = uri,
                            preferDynamic = preferDynamic,
                            allowDynamic = allowDynamic,
                            onProgress = { p ->
                                updateBusyProgressThrottled(
                                    progress = p,
                                    message = "$baseLabel ${(p * 100f).roundToInt()}%",
                                )
                            },
                        )
                        PendingImportTarget.PHOTO_CARD_RAW,
                        PendingImportTarget.PHOTO_CARD_PLAYER,
                        PendingImportTarget.TEXT_FILL_PHOTOS,
                        PendingImportTarget.WALL_PHOTOS -> mediaImportService.importPhotoCard(
                            uri = uri,
                            preferDynamic = preferDynamic,
                            allowDynamic = allowDynamic,
                            onProgress = { p ->
                                updateBusyProgressThrottled(
                                    progress = p,
                                    message = "$baseLabel ${(p * 100f).roundToInt()}%",
                                )
                            },
                        )
                    }
                }

                val asset = imported.asset
                assetVersion += 1
                var updatedDoc = applyExifIfNeeded(doc, asset.exif)

                when (target) {
                    PendingImportTarget.SLOT -> {
                        val resolvedSlot = slotId
                            ?: SplitTreeLayout.resolve(updatedDoc.splitRoot).slots.firstOrNull {
                                !updatedDoc.slotMedia.containsKey(it.slotId)
                            }?.slotId
                            ?: SplitTreeLayout.resolve(updatedDoc.splitRoot).slots.first().slotId
                        val media = SlotMedia(
                            assetId = asset.id,
                            isDynamic = asset.isDynamic,
                            frameCount = asset.frameCount,
                        )
                        updatedDoc = updatedDoc.copy(
                            slotMedia = updatedDoc.slotMedia + (resolvedSlot to media),
                        )
                        commitDoc(updatedDoc)
                        selectedSlotId = resolvedSlot
                        selectedLayerId = null
                    }

                    PendingImportTarget.CUTOUT_STICKER -> {
                        val offset = ((updatedDoc.layers.size % 4) - 1.5f) * 0.03f
                        val sticker = CutoutStickerLayer(
                            id = "sticker_${UUID.randomUUID().toString().take(8)}",
                            assetId = asset.id,
                            label = if (asset.isDynamic) "动态贴纸" else "抠图贴纸",
                            x = (0.5f + offset).coerceIn(0.25f, 0.75f),
                            y = (0.52f + offset).coerceIn(0.25f, 0.75f),
                            isDynamic = asset.isDynamic,
                            frameCount = asset.frameCount,
                        )
                        updatedDoc = updatedDoc.copy(layers = updatedDoc.layers + sticker)
                        commitDoc(updatedDoc)
                        selectedLayerId = sticker.id
                        selectedSlotId = null
                    }

                    PendingImportTarget.PHOTO_CARD_RAW -> {
                        if (updatedDoc != doc) {
                            previewDoc(updatedDoc)
                        }
                        pendingPhotoCardAsset = asset
                        activeSubEditor = SubEditorMode.PHOTO_FRAME_PICK
                    }

                    PendingImportTarget.PHOTO_CARD_PLAYER -> {
                        val card = PhotoCardLayer(
                            id = "card_${UUID.randomUUID().toString().take(8)}",
                            assetId = asset.id,
                            style = PhotoCardStyle.NOW_PLAYING,
                            cardTitle = if (asset.isDynamic) "Live Moment" else "Now Playing",
                            cardSubtitle = "来拼 · LeonPin",
                            x = 0.5f,
                            y = 0.48f,
                            scale = 0.56f,
                            isDynamic = asset.isDynamic,
                            frameCount = asset.frameCount,
                        )
                        updatedDoc = updatedDoc.copy(layers = updatedDoc.layers + card)
                        commitDoc(updatedDoc)
                        selectedLayerId = card.id
                        selectedSlotId = null
                    }

                    PendingImportTarget.TEXT_FILL_PHOTOS,
                    PendingImportTarget.WALL_PHOTOS -> Unit
                }

                if (asset.isDynamic) {
                    isPlayingAnimation = true
                    currentFrame = 0
                    showToast("已导入动态素材 (${asset.frameCount} 帧)")
                }
            } catch (t: Throwable) {
                showToast("导入失败：${t.message ?: "无法读取该素材"}")
            } finally {
                busyMessage = null
                busyProgress = null
            }
        }
    }

    private fun applyExifIfNeeded(currentDoc: CanvasDocument, exif: ExifInfo?): CanvasDocument {
        if (hasAutoFilledExif || exif == null) return currentDoc
        val hasAny = !exif.coordinates.isNullOrBlank() ||
            !exif.dateTime.isNullOrBlank() ||
            !exif.focalLength.isNullOrBlank()
        if (!hasAny) return currentDoc
        hasAutoFilledExif = true
        val prev = currentDoc.exifWatermark
        return currentDoc.copy(
            exifWatermark = prev.copy(
                coordinates = exif.coordinates?.takeIf { it.isNotBlank() } ?: prev.coordinates,
                dateTime = exif.dateTime?.takeIf { it.isNotBlank() } ?: prev.dateTime,
                focalLength = exif.focalLength?.takeIf { it.isNotBlank() } ?: prev.focalLength,
            ),
        )
    }

    // ---- Info & Export ----

    fun openInfoDialog() {
        showAddLayerMenu = false
        activeSubEditor = SubEditorMode.INFO
    }

    fun dismissInfoDialog() {
        if (activeSubEditor == SubEditorMode.INFO) {
            activeSubEditor = SubEditorMode.NONE
        }
    }

    fun openExportSheet() {
        showAddLayerMenu = false
        selectedLayerId = null
        selectedSlotId = null
        exportState = ExportUiState.Idle
        activeSubEditor = SubEditorMode.EXPORT
    }

    fun dismissExportSheet() {
        if (exportState is ExportUiState.Exporting) return
        exportState = ExportUiState.Idle
        if (activeSubEditor == SubEditorMode.EXPORT) {
            activeSubEditor = SubEditorMode.NONE
        }
    }

    fun startExport(format: ExportFormat) {
        if (exportState is ExportUiState.Exporting) return
        exportJob?.cancel()
        val wasPlaying = isPlayingAnimation
        isPlayingAnimation = false
        exportState = ExportUiState.Exporting(format = format, progress = 0.02f)
        exportJob = scope.launch {
            resetProgressThrottle()
            try {
                val result = withContext(Dispatchers.IO) {
                    exporter.export(
                        doc = doc,
                        assetStore = assetStore,
                        format = format,
                        onProgress = { progress ->
                            updateExportProgressThrottled(format = format, progress = progress)
                        },
                    )
                }
                exportState = ExportUiState.Success(result)
            } catch (t: Throwable) {
                exportState = ExportUiState.Error(t.message ?: "导出时发生未知错误")
            } finally {
                isPlayingAnimation = wasPlaying
            }
        }
    }
}
