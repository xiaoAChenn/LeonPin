package com.leonpin.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leonpin.app.media.AssetStore
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.layout.DividerHandle
import com.leonpin.core.layout.SplitTreeLayout
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.LayerItem
import com.leonpin.core.model.NormalizedPoint
import com.leonpin.core.model.PhotoCardLayer
import com.leonpin.core.model.PhotoCardStyle
import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.TextLayer
import com.leonpin.core.text.ColorHarmony
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private data class SlotDragFeedback(
    val sourceSlotId: String,
    val pointerPos: Offset,
    val hoveredSlotId: String?,
    val isOverDeleteZone: Boolean,
)

@Composable
fun CanvasStage(
    doc: CanvasDocument,
    compositor: CanvasCompositor,
    assetStore: AssetStore,
    frameIndex: Int,
    totalFrames: Int,
    assetVersion: Int,
    selectedLayerId: String?,
    selectedSlotId: String?,
    isGridAdjustMode: Boolean,
    isEyedropperActive: Boolean = false,
    eyedropperPos: NormalizedPoint = NormalizedPoint(0.5f, 0.5f),
    eyedropperColorArgb: Long? = null,
    onSampleEyedropper: (Float, Float) -> Unit = { _, _ -> },
    onFinishEyedropper: () -> Unit = {},
    isFreehandDrawingActive: Boolean = false,
    onUpdateFreehandPath: (List<NormalizedPoint>) -> Unit = {},
    onClearFreehandPath: () -> Unit = {},
    onFinishFreehandPath: () -> Unit = {},
    onTapEmptySlot: (String) -> Unit,
    onSelectSlot: (String) -> Unit,
    onReplaceSlot: (String) -> Unit,
    onResetSlotCrop: (String) -> Unit,
    onClearSlot: (String) -> Unit,
    onSwapSlots: (String, String) -> Unit,
    onUpdateSlotTransform: (String, Float, Float, Float) -> Unit,
    onExtractInPlaceSubject: (String?) -> Unit,
    onSelectLayer: (String) -> Unit,
    onEditLayer: (String) -> Unit,
    onRefineCutout: (String) -> Unit,
    onDeleteLayer: (String) -> Unit,
    onUpdateLayerTransform: (String, Float, Float, Float, Float) -> Unit,
    onUpdateDividerRatio: (String, Float) -> Unit,
    onGestureFinished: () -> Unit,
    onClearSelection: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val resolvedGrid = remember(doc.splitRoot) { SplitTreeLayout.resolve(doc.splitRoot) }
    var slotDrag by remember { mutableStateOf<SlotDragFeedback?>(null) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val availW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val availH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val aspect = doc.aspect.ratioWidth / doc.aspect.ratioHeight

        val (canvasPxW, canvasPxH) = if (availW / availH > aspect) {
            val h = availH
            (h * aspect) to h
        } else {
            val w = availW
            w to (w / aspect)
        }

        val canvasDpW = with(density) { canvasPxW.toDp() }
        val canvasDpH = with(density) { canvasPxH.toDp() }

        val latestDoc by rememberUpdatedState(doc)
        val latestSelectedLayerId by rememberUpdatedState(selectedLayerId)
        val latestSelectedSlotId by rememberUpdatedState(selectedSlotId)
        val latestIsGridMode by rememberUpdatedState(isGridAdjustMode)
        val latestGrid by rememberUpdatedState(resolvedGrid)

        Surface(
            modifier = Modifier
                .size(width = canvasDpW, height = canvasDpH)
                .shadow(
                    elevation = 10.dp,
                    shape = RoundedCornerShape(16.dp),
                    ambientColor = Color(0x221E2621),
                    spotColor = Color(0x221E2621),
                ),
            shape = RoundedCornerShape(16.dp),
            color = LeonPinColors.SurfacePure,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(16.dp))
                    .pointerInput(canvasPxW, canvasPxH) {
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            val downPos = firstDown.position
                            var totalMove = 0f
                            var didTransform = false
                            var prevMultiTouch = false

                            // Decide active drag target up front
                            val nx = (downPos.x / canvasPxW).coerceIn(0f, 1f)
                            val ny = (downPos.y / canvasPxH).coerceIn(0f, 1f)

                            val hitLayer = if (!latestIsGridMode) {
                                hitTestLayer(latestDoc.layers, nx, ny, canvasPxW, canvasPxH)
                            } else {
                                null
                            }

                            val activeLayerId = when {
                                latestIsGridMode -> null
                                hitLayer != null -> {
                                    if (hitLayer.id != latestSelectedLayerId) {
                                        onSelectLayer(hitLayer.id)
                                    }
                                    hitLayer.id
                                }
                                else -> null
                            }

                            val downSlotId = latestGrid.slots.firstOrNull { s ->
                                nx in s.rect.left..s.rect.right && ny in s.rect.top..s.rect.bottom
                            }?.slotId
                            val downSlotHasMedia = downSlotId != null && latestDoc.slotMedia.containsKey(downSlotId)
                            val deleteZonePx = with(density) { 64.dp.toPx() }
                            var activeSlotDrag: SlotDragFeedback? = null

                            while (true) {
                                val event = awaitPointerEvent()
                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) break

                                if (latestIsGridMode) {
                                    val delta = event.calculatePan()
                                    totalMove += hypot(delta.x, delta.y)
                                    continue
                                }

                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                val rot = event.calculateRotation()
                                val isMulti = pressed.size >= 2
                                val moveMag = hypot(pan.x, pan.y)
                                totalMove += moveMag

                                if (activeLayerId != null) {
                                    if (isMulti || abs(zoom - 1f) > 0.002f || abs(rot) > 0.05f || totalMove > 6f) {
                                        val layer = latestDoc.layers.firstOrNull { it.id == activeLayerId }
                                        if (layer != null) {
                                            val newX = layer.x + pan.x / canvasPxW
                                            val newY = layer.y + pan.y / canvasPxH
                                            val newScale = if (isMulti) layer.scale * zoom else layer.scale
                                            val newRot = if (isMulti) layer.rotationDeg + rot else layer.rotationDeg
                                            onUpdateLayerTransform(activeLayerId, newX, newY, newScale, newRot)
                                            didTransform = true
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                    prevMultiTouch = prevMultiTouch || isMulti
                                } else if (isMulti) {
                                    // Pinple original gesture: 2 fingers pan & zoom inside filled slot
                                    if (activeSlotDrag != null) {
                                        activeSlotDrag = null
                                        slotDrag = null
                                    }
                                    prevMultiTouch = true
                                    val slotId = downSlotId ?: latestSelectedSlotId
                                    val media = slotId?.let { latestDoc.slotMedia[it] }
                                    if (slotId != null && media != null) {
                                        if (slotId != latestSelectedSlotId) {
                                            onSelectSlot(slotId)
                                        }
                                        val slotRect = latestGrid.slots.firstOrNull { it.slotId == slotId }?.rect
                                        val sw = ((slotRect?.width ?: 1f) * canvasPxW).coerceAtLeast(1f)
                                        val sh = ((slotRect?.height ?: 1f) * canvasPxH).coerceAtLeast(1f)
                                        val nextZoom = media.zoom * zoom
                                        val nextPanX = media.panX + pan.x / sw
                                        val nextPanY = media.panY + pan.y / sh
                                        onUpdateSlotTransform(slotId, nextPanX, nextPanY, nextZoom)
                                        didTransform = true
                                        event.changes.forEach { it.consume() }
                                    }
                                } else if (!prevMultiTouch && downSlotHasMedia && downSlotId != null && totalMove > 14f) {
                                    // Pinple original gesture: 1 finger drag slot to swap or drag up to delete
                                    val pos = pressed.first().position
                                    val isOverDelete = pos.y <= deleteZonePx
                                    val curNx = (pos.x / canvasPxW).coerceIn(0f, 1f)
                                    val curNy = (pos.y / canvasPxH).coerceIn(0f, 1f)
                                    val hoverSlot = if (isOverDelete) {
                                        null
                                    } else {
                                        latestGrid.slots.firstOrNull { s ->
                                            curNx in s.rect.left..s.rect.right && curNy in s.rect.top..s.rect.bottom
                                        }?.slotId
                                    }
                                    val feedback = SlotDragFeedback(
                                        sourceSlotId = downSlotId,
                                        pointerPos = pos,
                                        hoveredSlotId = hoverSlot,
                                        isOverDeleteZone = isOverDelete,
                                    )
                                    activeSlotDrag = feedback
                                    slotDrag = feedback
                                    pressed.first().consume()
                                }
                            }

                            val finishedDrag = activeSlotDrag
                            slotDrag = null

                            if (finishedDrag != null) {
                                if (finishedDrag.isOverDeleteZone) {
                                    onClearSlot(finishedDrag.sourceSlotId)
                                } else {
                                    val targetId = finishedDrag.hoveredSlotId
                                    if (targetId != null && targetId != finishedDrag.sourceSlotId) {
                                        onSwapSlots(finishedDrag.sourceSlotId, targetId)
                                    }
                                }
                            } else if (didTransform) {
                                onGestureFinished()
                            } else if (totalMove < 10f && !prevMultiTouch) {
                                // Clean tap
                                if (latestIsGridMode) {
                                    val tappedSlot = latestGrid.slots.firstOrNull { s ->
                                        nx in s.rect.left..s.rect.right && ny in s.rect.top..s.rect.bottom
                                    }
                                    if (tappedSlot != null) {
                                        onSelectSlot(tappedSlot.slotId)
                                    }
                                } else if (hitLayer != null) {
                                    onSelectLayer(hitLayer.id)
                                } else if (latestSelectedLayerId != null) {
                                    // Pinple click-through: tapping outside foreground layer releases it so user can operate background slots
                                    onClearSelection()
                                } else {
                                    val tappedSlot = latestGrid.slots.firstOrNull { s ->
                                        nx in s.rect.left..s.rect.right && ny in s.rect.top..s.rect.bottom
                                    }
                                    if (tappedSlot != null) {
                                        if (latestDoc.slotMedia.containsKey(tappedSlot.slotId)) {
                                            onSelectSlot(tappedSlot.slotId)
                                        } else {
                                            onTapEmptySlot(tappedSlot.slotId)
                                        }
                                    } else {
                                        onClearSelection()
                                    }
                                }
                            }
                        }
                    },
            ) {
                // 1. Live WYSIWYG CanvasCompositor render
                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Read reactive keys so Canvas redraws on every frame/doc/asset change
                    val currentTick = frameIndex
                    val versionKey = assetVersion
                    val currentDoc = doc
                    if (versionKey >= 0 && size.width > 1f && size.height > 1f) {
                        drawIntoCanvas { canvas ->
                            compositor.renderFrame(
                                canvas = canvas.nativeCanvas,
                                width = size.width.roundToInt(),
                                height = size.height.roundToInt(),
                                doc = currentDoc,
                                assetStore = assetStore,
                                frameIndex = currentTick,
                                totalFrames = totalFrames.coerceAtLeast(1),
                                isExport = false,
                            )
                        }
                    }

                    // 2. Subtle empty slot outlines & selected slot/layer dashed frames
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                    if (!currentDoc.wallMode.enabled) {
                    for (slot in resolvedGrid.slots) {
                        val left = slot.rect.left * size.width
                        val top = slot.rect.top * size.height
                        val w = slot.rect.width * size.width
                        val h = slot.rect.height * size.height
                        val isFilled = currentDoc.slotMedia.containsKey(slot.slotId)
                        val isSelectedSlot = slot.slotId == selectedSlotId && selectedLayerId == null

                        if (isGridAdjustMode) {
                            drawRect(
                                color = if (isSelectedSlot) LeonPinColors.Primary.copy(alpha = 0.14f) else Color.Transparent,
                                topLeft = Offset(left, top),
                                size = Size(w, h),
                            )
                            drawRect(
                                color = if (isSelectedSlot) LeonPinColors.Primary else LeonPinColors.Primary.copy(alpha = 0.35f),
                                topLeft = Offset(left + 1f, top + 1f),
                                size = Size((w - 2f).coerceAtLeast(1f), (h - 2f).coerceAtLeast(1f)),
                                style = Stroke(width = if (isSelectedSlot) 3f else 1.5f),
                            )
                        } else if (isSelectedSlot && isFilled) {
                            drawRect(
                                color = LeonPinColors.Primary,
                                topLeft = Offset(left + 2f, top + 2f),
                                size = Size((w - 4f).coerceAtLeast(1f), (h - 4f).coerceAtLeast(1f)),
                                style = Stroke(width = 4f),
                            )
                        }
                    }
                    }

                    // 2b. Slot swap hover highlight
                    val dragState = slotDrag
                    if (dragState != null) {
                        for (slot in resolvedGrid.slots) {
                            val left = slot.rect.left * size.width
                            val top = slot.rect.top * size.height
                            val w = slot.rect.width * size.width
                            val h = slot.rect.height * size.height
                            if (slot.slotId == dragState.sourceSlotId) {
                                drawRect(
                                    color = Color(0x551E2621),
                                    topLeft = Offset(left, top),
                                    size = Size(w, h),
                                )
                            } else if (slot.slotId == dragState.hoveredSlotId) {
                                drawRect(
                                    color = LeonPinColors.Primary.copy(alpha = 0.20f),
                                    topLeft = Offset(left, top),
                                    size = Size(w, h),
                                )
                                drawRect(
                                    color = LeonPinColors.Primary,
                                    topLeft = Offset(left + 3f, top + 3f),
                                    size = Size((w - 6f).coerceAtLeast(1f), (h - 6f).coerceAtLeast(1f)),
                                    style = Stroke(width = 4f, pathEffect = dashEffect),
                                )
                            }
                        }
                    }

                    // 3. Selected foreground layer dashed selection frame
                    val selectedLayer = if (!isGridAdjustMode) {
                        currentDoc.layers.firstOrNull { it.id == selectedLayerId }
                    } else null

                    if (selectedLayer != null) {
                        val (boxW, boxH) = estimateLayerBoxPx(selectedLayer, size.width, size.height)
                        val cx = selectedLayer.x * size.width
                        val cy = selectedLayer.y * size.height
                        withTransform({
                            rotate(degrees = selectedLayer.rotationDeg, pivot = Offset(cx, cy))
                        }) {
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.85f),
                                topLeft = Offset(cx - boxW / 2f, cy - boxH / 2f),
                                size = Size(boxW, boxH),
                                cornerRadius = CornerRadius(12f, 12f),
                                style = Stroke(width = 4.5f),
                            )
                            drawRoundRect(
                                color = LeonPinColors.Primary,
                                topLeft = Offset(cx - boxW / 2f, cy - boxH / 2f),
                                size = Size(boxW, boxH),
                                cornerRadius = CornerRadius(12f, 12f),
                                style = Stroke(width = 2.5f, pathEffect = dashEffect),
                            )
                        }
                    }
                }

                // 4. Interactive `+` buttons inside empty slots (when not in grid adjust or wall mode)
                if (!isGridAdjustMode && !doc.wallMode.enabled) {
                    for (slot in resolvedGrid.slots) {
                        if (!doc.slotMedia.containsKey(slot.slotId)) {
                            val cxPx = (slot.rect.centerX * canvasPxW).roundToInt()
                            val cyPx = (slot.rect.centerY * canvasPxH).roundToInt()
                            val btnSizePx = with(density) { 36.dp.roundToPx() }
                            Box(
                                modifier = Modifier
                                    .offset {
                                        IntOffset(cxPx - btnSizePx / 2, cyPx - btnSizePx / 2)
                                    }
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(LeonPinColors.Surface.copy(alpha = 0.90f))
                                    .border(1.dp, LeonPinColors.Border, CircleShape)
                                    .clickable { onTapEmptySlot(slot.slotId) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "添加照片",
                                    tint = LeonPinColors.Primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }

                // 5. Floating action pill for selected filled slot (hidden while dragging)
                if (!isGridAdjustMode && slotDrag == null && selectedLayerId == null && selectedSlotId != null) {
                    val slot = resolvedGrid.slots.firstOrNull { it.slotId == selectedSlotId }
                    if (slot != null && doc.slotMedia.containsKey(slot.slotId)) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 10.dp),
                            shape = RoundedCornerShape(50),
                            color = LeonPinColors.SurfacePure.copy(alpha = 0.94f),
                            shadowElevation = 4.dp,
                            border = BorderStroke(1.dp, LeonPinColors.Border),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SlotMiniAction(
                                    icon = Icons.Rounded.PhotoLibrary,
                                    label = "换图",
                                    onClick = { onReplaceSlot(slot.slotId) },
                                )
                                SlotMiniAction(
                                    icon = Icons.Rounded.Refresh,
                                    label = "复位",
                                    onClick = { onResetSlotCrop(slot.slotId) },
                                )
                                SlotMiniAction(
                                    icon = Icons.Rounded.DeleteOutline,
                                    label = "清空",
                                    tint = LeonPinColors.Danger,
                                    onClick = { onClearSlot(slot.slotId) },
                                )
                            }
                        }
                    }
                }

                // 5b. Pinple-style top delete drop zone & floating thumbnail while dragging a slot
                val activeDrag = slotDrag
                if (activeDrag != null) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 10.dp),
                        shape = RoundedCornerShape(50),
                        color = if (activeDrag.isOverDeleteZone) LeonPinColors.Danger else Color(0xDD1E2621),
                        shadowElevation = 6.dp,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除照片",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = if (activeDrag.isOverDeleteZone) "松手删除该格照片" else "拖到此处删除 · 拖到他格互换",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    val dragThumb = doc.slotMedia[activeDrag.sourceSlotId]?.let {
                        assetStore.getThumbnail(it.assetId)
                    }
                    if (dragThumb != null) {
                        val thumbPx = with(density) { 68.dp.roundToPx() }
                        Surface(
                            modifier = Modifier
                                .offset {
                                    IntOffset(
                                        (activeDrag.pointerPos.x - thumbPx / 2f).roundToInt(),
                                        (activeDrag.pointerPos.y - thumbPx / 2f).roundToInt(),
                                    )
                                }
                                .size(68.dp)
                                .alpha(if (activeDrag.isOverDeleteZone) 0.55f else 0.92f),
                            shape = RoundedCornerShape(14.dp),
                            shadowElevation = 10.dp,
                            border = BorderStroke(
                                2.dp,
                                if (activeDrag.isOverDeleteZone) LeonPinColors.Danger else LeonPinColors.Primary,
                            ),
                        ) {
                            Image(
                                bitmap = dragThumb.asImageBitmap(),
                                contentDescription = "拖拽预览",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }

                // 5c. Pinple-style 1-tap bottom-right "抠主体" pill when canvas has at least one filled photo
                if (!isGridAdjustMode && !doc.wallMode.enabled && slotDrag == null && selectedLayerId == null && doc.slotMedia.isNotEmpty()) {
                    val targetSlotId = selectedSlotId?.takeIf { doc.slotMedia.containsKey(it) }
                        ?: resolvedGrid.slots.firstOrNull { doc.slotMedia.containsKey(it.slotId) }?.slotId
                    if (targetSlotId != null) {
                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp)
                                .clickable { onExtractInPlaceSubject(targetSlotId) },
                            shape = RoundedCornerShape(50),
                            color = Color(0xD91E2621),
                            shadowElevation = 4.dp,
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = "原位抠主体",
                                    tint = Color(0xFFC5E5CF),
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = "抠主体",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }

                // 6. Floating delete (×) & edit (✎) badges for selected foreground layer
                if (!isGridAdjustMode && selectedLayerId != null) {
                    val layer = doc.layers.firstOrNull { it.id == selectedLayerId }
                    if (layer != null) {
                        val (boxW, boxH) = estimateLayerBoxPx(layer, canvasPxW, canvasPxH)
                        val cx = layer.x * canvasPxW
                        val cy = layer.y * canvasPxH
                        val rad = Math.toRadians(layer.rotationDeg.toDouble())
                        val cosA = cos(rad).toFloat()
                        val sinA = sin(rad).toFloat()
                        val halfW = boxW / 2f
                        val halfH = boxH / 2f

                        // Top-left corner (delete ×)
                        val tlX = cx + (-halfW * cosA - (-halfH) * sinA)
                        val tlY = cy + (-halfW * sinA + (-halfH) * cosA)
                        // Top-right corner (edit ✎)
                        val trX = cx + (halfW * cosA - (-halfH) * sinA)
                        val trY = cy + (halfW * sinA + (-halfH) * cosA)

                        val badgePx = with(density) { 28.dp.roundToPx() }
                        val clampedTlX = tlX.roundToInt().coerceIn(badgePx / 2, (canvasPxW - badgePx / 2).roundToInt())
                        val clampedTlY = tlY.roundToInt().coerceIn(badgePx / 2, (canvasPxH - badgePx / 2).roundToInt())
                        val clampedTrX = trX.roundToInt().coerceIn(badgePx / 2, (canvasPxW - badgePx / 2).roundToInt())
                        val clampedTrY = trY.roundToInt().coerceIn(badgePx / 2, (canvasPxH - badgePx / 2).roundToInt())

                        // Pinple convention: green edit/refine ✎ top-left, delete × top-right
                        val isCutout = layer is CutoutStickerLayer
                        Surface(
                            modifier = Modifier
                                .offset { IntOffset(clampedTlX - badgePx / 2, clampedTlY - badgePx / 2) }
                                .size(28.dp)
                                .clickable {
                                    if (isCutout) onRefineCutout(layer.id) else onEditLayer(layer.id)
                                },
                            shape = CircleShape,
                            color = LeonPinColors.Primary,
                            shadowElevation = 3.dp,
                            border = BorderStroke(1.5.dp, Color.White),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = if (isCutout) "精修主体" else "编辑图层",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .offset { IntOffset(clampedTrX - badgePx / 2, clampedTrY - badgePx / 2) }
                                .size(28.dp)
                                .clickable { onDeleteLayer(layer.id) },
                            shape = CircleShape,
                            color = LeonPinColors.Danger,
                            shadowElevation = 3.dp,
                            border = BorderStroke(1.5.dp, Color.White),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "删除图层",
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                // 7. Grid Adjust Mode: jitter-free full-stage drag overlay + sage-green `%` divider capsules
                if (isGridAdjustMode) {
                    val touchRadiusPx = with(density) { 36.dp.toPx() }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(canvasPxW, canvasPxH) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val pos = down.position
                                    val hitHandle = latestGrid.dividers.minByOrNull { h ->
                                        val hx = (h.startX + h.endX) * 0.5f * canvasPxW
                                        val hy = (h.startY + h.endY) * 0.5f * canvasPxH
                                        hypot(pos.x - hx, pos.y - hy)
                                    }?.takeIf { h ->
                                        val hx = (h.startX + h.endX) * 0.5f * canvasPxW
                                        val hy = (h.startY + h.endY) * 0.5f * canvasPxH
                                        hypot(pos.x - hx, pos.y - hy) <= touchRadiusPx
                                    }

                                    if (hitHandle == null) {
                                        val nx = (pos.x / canvasPxW).coerceIn(0f, 1f)
                                        val ny = (pos.y / canvasPxH).coerceIn(0f, 1f)
                                        val tappedSlot = latestGrid.slots.firstOrNull { s ->
                                            nx in s.rect.left..s.rect.right && ny in s.rect.top..s.rect.bottom
                                        }
                                        if (tappedSlot != null) {
                                            onSelectSlot(tappedSlot.slotId)
                                        }
                                        return@awaitEachGesture
                                    }

                                    val handleId = hitHandle.nodeId
                                    val axis = hitHandle.axis
                                    val parent = hitHandle.parentRect
                                    down.consume()

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!change.pressed) break
                                        val cx = (change.position.x / canvasPxW).coerceIn(0f, 1f)
                                        val cy = (change.position.y / canvasPxH).coerceIn(0f, 1f)
                                        val ratio = if (axis == SplitAxis.VERTICAL) {
                                            (cx - parent.left) / parent.width.coerceAtLeast(0.01f)
                                        } else {
                                            (cy - parent.top) / parent.height.coerceAtLeast(0.01f)
                                        }
                                        onUpdateDividerRatio(handleId, ratio)
                                        change.consume()
                                    }
                                }
                            },
                    ) {
                        for (handle in resolvedGrid.dividers) {
                            DividerHandleCapsule(
                                handle = handle,
                                canvasPxW = canvasPxW,
                                canvasPxH = canvasPxH,
                            )
                        }
                    }
                }

                // 8. Phase 2 Canvas Eyedropper overlay (pointerInput on background sibling so bottom button stays clickable)
                if (isEyedropperActive) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(canvasPxW, canvasPxH) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        onSampleEyedropper(
                                            (down.position.x / canvasPxW).coerceIn(0.02f, 0.98f),
                                            (down.position.y / canvasPxH).coerceIn(0.02f, 0.98f),
                                        )
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            onSampleEyedropper(
                                                (change.position.x / canvasPxW).coerceIn(0.02f, 0.98f),
                                                (change.position.y / canvasPxH).coerceIn(0.02f, 0.98f),
                                            )
                                            change.consume()
                                        }
                                    }
                                },
                        )
                        val px = (eyedropperPos.x * canvasPxW).roundToInt()
                        val py = (eyedropperPos.y * canvasPxH).roundToInt()
                        val sampleColor = Color(eyedropperColorArgb ?: 0xFFE69D25L)
                        val hexText = ColorHarmony.formatHex(eyedropperColorArgb ?: 0xFFE69D25L)
                        val loupePx = with(density) { 44.dp.roundToPx() }

                        Column(
                            modifier = Modifier.offset {
                                IntOffset(
                                    (px - loupePx / 2).coerceIn(8, (canvasPxW - loupePx - 8).roundToInt().coerceAtLeast(8)),
                                    (py - loupePx - 28).coerceIn(8, (canvasPxH - loupePx - 36).roundToInt().coerceAtLeast(8)),
                                )
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(sampleColor)
                                    .border(3.dp, Color.White, CircleShape)
                                    .border(1.dp, Color(0x55000000), CircleShape),
                            )
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = Color(0xCC1E2621),
                            ) {
                                Text(
                                    text = hexText,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp)
                                .clickable(onClick = onFinishEyedropper),
                            shape = RoundedCornerShape(50),
                            color = LeonPinColors.Primary,
                            shadowElevation = 4.dp,
                            border = BorderStroke(1.dp, Color.White),
                        ) {
                            Text(
                                text = "拖动取色 · 点此完成",
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                // 9. Phase 2 Freehand Text Path Drawing overlay (pointerInput on background sibling so bottom pills stay clickable)
                if (isFreehandDrawingActive) {
                    var draftPoints by remember { mutableStateOf<List<NormalizedPoint>>(emptyList()) }
                    val activeTextLayer = doc.layers.firstOrNull { it.id == selectedLayerId } as? TextLayer
                    val previewPts = if (draftPoints.size >= 2) draftPoints else activeTextLayer?.freehandPoints.orEmpty()

                    Box(modifier = Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(canvasPxW, canvasPxH) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        down.consume()
                                        val stroke = mutableListOf(
                                            NormalizedPoint(
                                                (down.position.x / canvasPxW).coerceIn(0.02f, 0.98f),
                                                (down.position.y / canvasPxH).coerceIn(0.02f, 0.98f),
                                            ),
                                        )
                                        draftPoints = stroke.toList()
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            val pt = NormalizedPoint(
                                                (change.position.x / canvasPxW).coerceIn(0.02f, 0.98f),
                                                (change.position.y / canvasPxH).coerceIn(0.02f, 0.98f),
                                            )
                                            val last = stroke.last()
                                            if (hypot(pt.x - last.x, pt.y - last.y) >= 0.012f) {
                                                stroke.add(pt)
                                                draftPoints = stroke.toList()
                                                if (stroke.size >= 2) {
                                                    onUpdateFreehandPath(stroke.toList())
                                                }
                                            }
                                            change.consume()
                                        }
                                        if (stroke.size >= 2) {
                                            onUpdateFreehandPath(stroke.toList())
                                        }
                                    }
                                },
                        )
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            if (previewPts.size >= 2) {
                                val guide = Path().apply {
                                    moveTo(previewPts.first().x * size.width, previewPts.first().y * size.height)
                                    for (i in 1 until previewPts.size) {
                                        lineTo(previewPts[i].x * size.width, previewPts[i].y * size.height)
                                    }
                                }
                                drawPath(
                                    path = guide,
                                    color = Color.White.copy(alpha = 0.85f),
                                    style = Stroke(
                                        width = 4f,
                                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f),
                                    ),
                                )
                                drawCircle(
                                    color = LeonPinColors.Primary,
                                    radius = 8f,
                                    center = Offset(previewPts.first().x * size.width, previewPts.first().y * size.height),
                                )
                                drawCircle(
                                    color = Color.White,
                                    radius = 7f,
                                    center = Offset(previewPts.last().x * size.width, previewPts.last().y * size.height),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Surface(
                                modifier = Modifier.clickable {
                                    draftPoints = emptyList()
                                    onClearFreehandPath()
                                },
                                shape = RoundedCornerShape(50),
                                color = Color(0xCC1E2621),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.4f)),
                            ) {
                                Text(
                                    text = "重画",
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            Surface(
                                modifier = Modifier.clickable(onClick = onFinishFreehandPath),
                                shape = RoundedCornerShape(50),
                                color = LeonPinColors.Primary,
                                border = BorderStroke(1.dp, Color.White),
                            ) {
                                Text(
                                    text = "在画布划曲线 · 完成",
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DividerHandleCapsule(
    handle: DividerHandle,
    canvasPxW: Float,
    canvasPxH: Float,
) {
    val density = LocalDensity.current
    val midX = ((handle.startX + handle.endX) * 0.5f * canvasPxW).roundToInt()
    val midY = ((handle.startY + handle.endY) * 0.5f * canvasPxH).roundToInt()

    val isVerticalLine = handle.axis == SplitAxis.VERTICAL
    val pillW = if (isVerticalLine) 58.dp else 46.dp
    val pillH = 24.dp
    val pillWPx = with(density) { pillW.roundToPx() }
    val pillHPx = with(density) { pillH.roundToPx() }
    val label = if (isVerticalLine) "‹ ${handle.percent}% ›" else "${handle.percent}%"

    Surface(
        modifier = Modifier
            .offset {
                val x = (midX - pillWPx / 2).coerceIn(4, (canvasPxW - pillWPx - 4).roundToInt().coerceAtLeast(4))
                val y = (midY - pillHPx / 2).coerceIn(4, (canvasPxH - pillHPx - 4).roundToInt().coerceAtLeast(4))
                IntOffset(x, y)
            }
            .size(width = pillW, height = pillH),
        shape = RoundedCornerShape(50),
        color = LeonPinColors.Primary,
        shadowElevation = 4.dp,
        border = BorderStroke(1.5.dp, Color.White),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SlotMiniAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color = LeonPinColors.Primary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun estimateLayerBoxPx(layer: LayerItem, canvasW: Float, canvasH: Float): Pair<Float, Float> {
    val base = min(canvasW, canvasH)
    return when (layer) {
        is CutoutStickerLayer -> {
            val s = (base * layer.scale).coerceIn(64f, canvasW * 0.92f)
            s to s
        }
        is PhotoCardLayer -> {
            val w = (base * layer.scale).coerceIn(84f, canvasW * 0.92f)
            val h = when (layer.style) {
                PhotoCardStyle.NOW_PLAYING -> w * 1.38f
                PhotoCardStyle.POLAROID -> w * 1.22f
                PhotoCardStyle.FILM -> w * 1.14f
                else -> w * 1.06f
            }
            w to h
        }
        is TextLayer -> {
            val w = (base * 0.48f * layer.scale).coerceIn(96f, canvasW * 0.92f)
            val h = if (layer.pathMode == com.leonpin.core.model.TextPathMode.CIRCULAR_ARC) {
                (base * (layer.arcRadiusRatio * 2.15f) * layer.scale).coerceIn(92f, canvasH * 0.85f)
            } else {
                (base * 0.14f * layer.scale).coerceIn(48f, canvasH * 0.45f)
            }
            w to h
        }
    }
}

private fun hitTestLayer(
    layers: List<LayerItem>,
    nx: Float,
    ny: Float,
    canvasW: Float,
    canvasH: Float,
): LayerItem? {
    val px = nx * canvasW
    val py = ny * canvasH
    for (i in layers.indices.reversed()) {
        val layer = layers[i]
        val (boxW, boxH) = estimateLayerBoxPx(layer, canvasW, canvasH)
        val cx = layer.x * canvasW
        val cy = layer.y * canvasH
        val dx = px - cx
        val dy = py - cy
        val rad = Math.toRadians(-layer.rotationDeg.toDouble())
        val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
        val pad = 16f
        if (abs(lx) <= boxW / 2f + pad && abs(ly) <= boxH / 2f + pad) {
            return layer
        }
    }
    return null
}
