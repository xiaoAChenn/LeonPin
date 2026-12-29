package com.leonpin.app.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.leonpin.app.media.AssetStore
import com.leonpin.app.media.LocalGalleryRepository
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.app.ui.components.BottomDock
import com.leonpin.app.ui.components.BusyOverlay
import com.leonpin.app.ui.components.CanvasStage
import com.leonpin.app.ui.components.DynamicSubjectRefineScreen
import com.leonpin.app.ui.components.ExportSheetDialog
import com.leonpin.app.ui.components.GridAdjustSubEditor
import com.leonpin.app.ui.components.InfoDialog
import com.leonpin.app.ui.components.LocalGallerySheet
import com.leonpin.app.ui.components.MotionChoiceDialog
import com.leonpin.app.ui.components.PhotoCardSubEditor
import com.leonpin.app.ui.components.PhotoFramePickerDialog
import com.leonpin.app.ui.components.ResetConfirmDialog
import com.leonpin.app.ui.components.StickerSubEditor
import com.leonpin.app.ui.components.SubjectRefineScreen
import com.leonpin.app.ui.components.TextSubEditor
import com.leonpin.app.ui.components.ToastBanner
import com.leonpin.app.ui.theme.LeonIcons
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.app.ui.theme.LeonPinLogo
import com.leonpin.core.layout.MAX_BATCH_SLOTS
import com.leonpin.core.layout.WallLayoutEngine
import com.leonpin.core.model.DiffuseMotionPreset
import com.leonpin.core.model.PaperBackground

private data class GalleryPickerRequest(
    val target: PendingImportTarget,
    val slotId: String? = null,
    val allowMultiSelect: Boolean = false,
    val maxSelection: Int = MAX_BATCH_SLOTS,
)

@Composable
fun EditorScreen(
    state: EditorViewModel,
    compositor: CanvasCompositor,
    assetStore: AssetStore,
    galleryRepository: LocalGalleryRepository,
) {
    var galleryRequest by remember { mutableStateOf<GalleryPickerRequest?>(null) }
    var systemPickRequest by remember { mutableStateOf<GalleryPickerRequest?>(null) }
    var systemPickKeepLive by remember { mutableStateOf(true) }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, state) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            state.setForegroundActive(true)
            try {
                awaitCancellation()
            } finally {
                state.setForegroundActive(false)
            }
        }
    }

    val singleSystemPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        val req = systemPickRequest
        systemPickRequest = null
        if (uri != null && req != null) {
            state.onMediaPicked(uri = uri, target = req.target, slotId = req.slotId)
        }
    }

    val multiSystemPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(MAX_BATCH_SLOTS),
    ) { uris ->
        val req = systemPickRequest
        val keepLive = systemPickKeepLive
        systemPickRequest = null
        if (uris.isNotEmpty() && req != null) {
            when {
                req.target == PendingImportTarget.SLOT -> state.onBatchSlotsPicked(
                    uris = uris,
                    startSlotId = req.slotId,
                    keepLive = keepLive,
                )
                req.target == PendingImportTarget.TEXT_FILL_PHOTOS -> state.onTextFillPhotosPicked(uris)
                req.target == PendingImportTarget.WALL_PHOTOS -> state.onWallPhotosPicked(uris, keepLive = keepLive)
                else -> state.onMediaPicked(uri = uris.first(), target = req.target, slotId = req.slotId)
            }
        }
    }

    fun launchGallery(
        target: PendingImportTarget,
        slotId: String? = null,
        allowMultiSelect: Boolean = false,
        maxSelection: Int = MAX_BATCH_SLOTS,
    ) {
        galleryRequest = GalleryPickerRequest(
            target = target,
            slotId = slotId,
            allowMultiSelect = allowMultiSelect,
            maxSelection = maxSelection,
        )
    }

    fun launchSystemFallback(req: GalleryPickerRequest, keepLive: Boolean) {
        galleryRequest = null
        systemPickRequest = req
        systemPickKeepLive = keepLive
        val mediaReq = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
        if (req.allowMultiSelect) {
            multiSystemPicker.launch(mediaReq)
        } else {
            singleSystemPicker.launch(mediaReq)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LeonPinColors.Backdrop),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Minimalist Top Bar
            EditorTopBar(
                canUndo = state.canUndo,
                hasAnimation = state.doc.hasAnyAnimation(),
                isPlaying = state.isPlayingAnimation,
                onInfoClick = { state.openInfoDialog() },
                onUndoClick = { state.undo() },
                onTogglePlay = { state.togglePlayback() },
                onResetClick = { state.requestResetConfirm() },
                onExportClick = { state.openExportSheet() },
            )

            // 2. Center Rounded WYSIWYG Canvas Card
            CanvasStage(
                doc = state.doc,
                compositor = compositor,
                assetStore = assetStore,
                frameIndexProvider = { state.currentFrame },
                totalFrames = state.effectiveTotalFrames(),
                assetVersion = state.assetVersion,
                selectedLayerId = state.selectedLayerId,
                selectedSlotId = state.selectedSlotId,
                isGridAdjustMode = state.isGridAdjustMode,
                isEyedropperActive = state.isEyedropperActive,
                eyedropperPos = state.eyedropperNormPos,
                eyedropperColorArgb = state.eyedropperPalette?.exactArgb,
                onSampleEyedropper = { nx, ny -> state.sampleEyedropperAt(nx, ny, compositor) },
                onFinishEyedropper = { state.stopEyedropper() },
                isFreehandDrawingActive = state.isFreehandDrawingActive,
                onUpdateFreehandPath = { pts -> state.updateFreehandPathLive(pts) },
                onClearFreehandPath = { state.clearFreehandPath() },
                onFinishFreehandPath = { state.stopFreehandPathDraw() },
                onTapEmptySlot = { slotId ->
                    launchGallery(
                        target = PendingImportTarget.SLOT,
                        slotId = slotId,
                        allowMultiSelect = true,
                    )
                },
                onSelectSlot = { slotId -> state.selectSlot(slotId) },
                onReplaceSlot = { slotId ->
                    launchGallery(
                        target = PendingImportTarget.SLOT,
                        slotId = slotId,
                        allowMultiSelect = false,
                    )
                },
                onResetSlotCrop = { slotId -> state.resetSlotCrop(slotId) },
                onClearSlot = { slotId -> state.clearSlot(slotId) },
                onSwapSlots = { fromId, toId -> state.swapSlots(fromId, toId) },
                onUpdateSlotTransform = { slotId, px, py, zoom ->
                    state.updateSlotTransformLive(slotId, px, py, zoom)
                },
                onExtractInPlaceSubject = { slotId -> state.extractInPlaceSubjectFromSlot(slotId) },
                onSelectLayer = { layerId -> state.selectLayer(layerId) },
                onEditLayer = { layerId -> state.openLayerEditor(layerId) },
                onRefineCutout = { layerId -> state.openCutoutRefiner(layerId) },
                onDeleteLayer = { layerId -> state.deleteLayer(layerId) },
                onUpdateLayerTransform = { layerId, x, y, scale, rot ->
                    state.updateLayerTransformLive(layerId, x, y, scale, rot)
                },
                onUpdateDividerRatio = { nodeId, ratio ->
                    state.updateDividerRatioLive(nodeId, ratio)
                },
                onGestureFinished = { state.commitGestureChanges() },
                onClearSelection = { state.clearSelection() },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )

            // 3. Bottom Dock or Contextual Sub-Editor
            when (state.activeSubEditor) {
                SubEditorMode.GRID_ADJUST -> GridAdjustSubEditor(state = state)
                SubEditorMode.TEXT -> TextSubEditor(
                    state = state,
                    onRequestEyedropper = { state.startEyedropper(compositor) },
                    onRequestTextFillPhotos = {
                        launchGallery(
                            target = PendingImportTarget.TEXT_FILL_PHOTOS,
                            allowMultiSelect = true,
                            maxSelection = 36,
                        )
                    },
                )
                SubEditorMode.STICKER -> StickerSubEditor(
                    state = state,
                    onOpenRefine = { layerId -> state.openCutoutRefiner(layerId) },
                )
                SubEditorMode.PHOTO_CARD -> PhotoCardSubEditor(state = state)
                else -> BottomDock(
                    state = state,
                    assetStore = assetStore,
                    onRequestMediaPick = { target ->
                        launchGallery(target = target, allowMultiSelect = false)
                    },
                    onRequestBatchSlots = {
                        launchGallery(
                            target = PendingImportTarget.SLOT,
                            slotId = null,
                            allowMultiSelect = true,
                        )
                    },
                    onRequestWallPhotos = {
                        launchGallery(
                            target = PendingImportTarget.WALL_PHOTOS,
                            slotId = null,
                            allowMultiSelect = true,
                            maxSelection = WallLayoutEngine.MAX_WALL_ITEMS,
                        )
                    },
                )
            }
        }

        // Floating toast pill
        ToastBanner(
            message = state.toastMessage,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp),
        )

        // Dialogs
        when (state.activeSubEditor) {
            SubEditorMode.EXPORT -> ExportSheetDialog(
                hasAnimation = state.doc.hasAnyAnimation(),
                isTransparentBackground = state.doc.background == PaperBackground.TRANSPARENT &&
                    state.doc.diffuseMotion == DiffuseMotionPreset.NONE,
                exportState = state.exportState,
                onSelectFormat = { format -> state.startExport(format) },
                onDismiss = { state.dismissExportSheet() },
            )
            SubEditorMode.INFO -> InfoDialog(
                onDismiss = { state.dismissInfoDialog() },
            )
            SubEditorMode.MOTION_CHOICE -> MotionChoiceDialog(
                currentDynamicCount = state.doc.dynamicMediaCount(),
                onChooseDynamic = { state.confirmMotionChoice(asDynamic = true) },
                onChooseStatic = { state.confirmMotionChoice(asDynamic = false) },
                onDismiss = { state.dismissMotionChoice() },
            )
            SubEditorMode.RESET_CONFIRM -> ResetConfirmDialog(
                onConfirm = { state.resetAll() },
                onDismiss = { state.dismissResetConfirm() },
            )
            SubEditorMode.PHOTO_FRAME_PICK -> {
                val asset = state.pendingPhotoCardAsset
                PhotoFramePickerDialog(
                    previewBitmap = asset?.let { assetStore.getThumbnail(it.id) },
                    onSelectStyle = { style -> state.confirmPhotoFrameChoice(style) },
                    onDismiss = { state.dismissPhotoFrameChoice() },
                )
            }
            SubEditorMode.REFINE_CUTOUT -> {
                val dynRefine = state.pendingDynamicRefineData
                val staticRefine = state.pendingRefineData
                val refineLayerId = state.pendingRefineLayerId
                var refineBackdrop by remember(refineLayerId) { mutableStateOf<Bitmap?>(null) }

                LaunchedEffect(refineLayerId, state.doc, state.assetVersion) {
                    val snapshotDoc = state.doc.copy(
                        layers = state.doc.layers.filterNot { it.id == refineLayerId },
                    )
                    val aspect = snapshotDoc.aspect.ratioWidth / snapshotDoc.aspect.ratioHeight
                    val maxSide = 540
                    val bw = if (aspect >= 1f) maxSide else (maxSide * aspect).roundToInt().coerceAtLeast(120)
                    val bh = if (aspect >= 1f) (maxSide / aspect).roundToInt().coerceAtLeast(120) else maxSide
                    val rendered = withContext(Dispatchers.Default) {
                        runCatching {
                            compositor.renderToBitmap(
                                width = bw,
                                height = bh,
                                doc = snapshotDoc,
                                assetStore = assetStore,
                                frameIndex = 0,
                                totalFrames = 1,
                                isExport = false,
                            )
                        }.getOrNull()
                    }
                    if (!isActive) {
                        rendered?.let { if (!it.isRecycled) it.recycle() }
                        return@LaunchedEffect
                    }
                    val prev = refineBackdrop
                    refineBackdrop = rendered
                    if (prev != null && prev !== rendered && !prev.isRecycled) {
                        prev.recycle()
                    }
                }

                DisposableEffect(refineLayerId) {
                    onDispose {
                        val old = refineBackdrop
                        refineBackdrop = null
                        if (old != null && !old.isRecycled) {
                            old.recycle()
                        }
                    }
                }

                if (dynRefine != null) {
                    DynamicSubjectRefineScreen(
                        refineData = dynRefine,
                        canvasBackdrop = refineBackdrop,
                        onCancel = { state.dismissCutoutRefiner() },
                        onComplete = { keyframeDeltas ->
                            state.commitDynamicRefinedCutout(keyframeDeltas) {
                                compositor.invalidateAssetCache()
                            }
                        },
                    )
                } else if (staticRefine != null) {
                    SubjectRefineScreen(
                        refineData = staticRefine,
                        canvasBackdrop = refineBackdrop,
                        onCancel = { state.dismissCutoutRefiner() },
                        onComplete = { editedMask ->
                            state.commitRefinedCutout(editedMask) {
                                compositor.invalidateAssetCache()
                            }
                        },
                    )
                }
            }
            else -> Unit
        }

        // In-app native MediaStore gallery sheet
        val activeGallery = galleryRequest
        if (activeGallery != null) {
            val hint = when {
                activeGallery.target == PendingImportTarget.WALL_PHOTOS ->
                    "自由拼图可多选 1~${WallLayoutEngine.MAX_WALL_ITEMS} 张（最多 ${WallLayoutEngine.MAX_WALL_LIVE_ITEMS} 张实况同播）"
                activeGallery.target == PendingImportTarget.TEXT_FILL_PHOTOS -> "可多选 1~36 张照片填入文字笔画"
                activeGallery.allowMultiSelect -> "可多选 1~${activeGallery.maxSelection} 张，按序号自动填入拼图网格"
                activeGallery.target == PendingImportTarget.CUTOUT_STICKER -> "单选 1 张主体照片，将自动离线抠图"
                activeGallery.target == PendingImportTarget.PHOTO_CARD_PLAYER -> "单选 1 张照片生成播放器浮窗卡片"
                activeGallery.target == PendingImportTarget.PHOTO_CARD_RAW -> "单选 1 张原片叠拼到画布"
                else -> "单选 1 张照片替换当前格子"
            }
            LocalGallerySheet(
                repository = galleryRepository,
                allowMultiSelect = activeGallery.allowMultiSelect,
                maxSelection = activeGallery.maxSelection,
                headerHint = hint,
                onConfirm = { uris, keepLive ->
                    galleryRequest = null
                    when {
                        activeGallery.target == PendingImportTarget.TEXT_FILL_PHOTOS -> {
                            state.onTextFillPhotosPicked(uris)
                        }
                        activeGallery.target == PendingImportTarget.WALL_PHOTOS -> {
                            state.onWallPhotosPicked(uris, keepLive = keepLive)
                        }
                        activeGallery.target == PendingImportTarget.SLOT && activeGallery.allowMultiSelect -> {
                            state.onBatchSlotsPicked(
                                uris = uris,
                                startSlotId = activeGallery.slotId,
                                keepLive = keepLive,
                            )
                        }
                        else -> {
                            uris.firstOrNull()?.let { uri ->
                                state.onMediaPicked(
                                    uri = uri,
                                    target = activeGallery.target,
                                    slotId = activeGallery.slotId,
                                )
                            }
                        }
                    }
                },
                onFallbackSystemPicker = { keepLive ->
                    launchSystemFallback(activeGallery, keepLive)
                },
                onDismiss = { galleryRequest = null },
            )
        }

        // Translucent busy pill overlay during offline ONNX cutout / media extraction
        BusyOverlay(
            message = state.busyMessage,
            progress = state.busyProgress,
        )
    }
}

@Composable
private fun EditorTopBar(
    canUndo: Boolean,
    hasAnimation: Boolean,
    isPlaying: Boolean,
    onInfoClick: () -> Unit,
    onUndoClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onResetClick: () -> Unit,
    onExportClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        // Left: Pixel-style LeonPin wordmark + small (i) icon
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LeonPinLogo(height = 19.dp)
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onInfoClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = "关于来拼",
                    tint = LeonPinColors.InkSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }

        // Right: Circular Undo + Pill container (Play/Pause + 重置) + Sage • 导出 pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                modifier = Modifier
                    .size(34.dp)
                    .clickable(enabled = canUndo, onClick = onUndoClick),
                shape = CircleShape,
                color = LeonPinColors.Surface,
                border = BorderStroke(1.dp, LeonPinColors.Border),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = LeonIcons.Undo,
                        contentDescription = "撤销",
                        tint = if (canUndo) LeonPinColors.Ink else LeonPinColors.InkSecondary.copy(alpha = 0.35f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = LeonPinColors.Surface,
                border = BorderStroke(1.dp, LeonPinColors.Border),
            ) {
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (hasAnimation) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .clickable(onClick = onTogglePlay),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (isPlaying) LeonIcons.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "暂停预览" else "播放预览",
                                tint = LeonPinColors.Primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(14.dp)
                                .background(LeonPinColors.Border),
                        )
                    }

                    Text(
                        text = "重置",
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onResetClick)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = LeonPinColors.InkSecondary,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .height(34.dp)
                    .clickable(onClick = onExportClick),
                shape = RoundedCornerShape(50),
                color = LeonPinColors.Primary,
                shadowElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFC5E5CF)),
                    )
                    Text(
                        text = "导出",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
