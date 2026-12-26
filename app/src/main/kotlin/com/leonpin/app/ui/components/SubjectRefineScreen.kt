package com.leonpin.app.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.leonpin.app.media.CutoutRefineData
import com.leonpin.app.ui.theme.LeonPinColors
import kotlin.math.min

private enum class RefineBrushMode {
    ERASE,
    RESTORE,
}

@Composable
fun SubjectRefineScreen(
    refineData: CutoutRefineData,
    onCancel: () -> Unit,
    onComplete: (editedMask: Bitmap) -> Unit,
) {
    var workingMask by remember(refineData) {
        mutableStateOf(refineData.currentMask.copy(Bitmap.Config.ARGB_8888, true))
    }
    val undoMasks = remember(refineData) { mutableStateListOf<Bitmap>() }
    var strokeVersion by remember { mutableIntStateOf(0) }
    var brushMode by remember { mutableStateOf(RefineBrushMode.ERASE) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var brushRadiusPx by remember { mutableFloatStateOf(38f) }
    var cursorPos by remember { mutableStateOf<Offset?>(null) }

    // Small live preview bitmap updated after each stroke
    var previewThumb by remember(refineData) {
        mutableStateOf(buildRefinePreview(refineData.source, workingMask))
    }

    DisposableEffect(refineData) {
        onDispose {
            undoMasks.forEach { if (!it.isRecycled) it.recycle() }
            undoMasks.clear()
        }
    }

    val maskPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
            style = AndroidPaint.Style.STROKE
            strokeCap = AndroidPaint.Cap.ROUND
            strokeJoin = AndroidPaint.Join.ROUND
        }
    }
    val dstInPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
    }
    val srcPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
    }

    val latestMode by rememberUpdatedState(brushMode)
    val latestZoom by rememberUpdatedState(zoom)
    val latestPanX by rememberUpdatedState(panX)
    val latestPanY by rememberUpdatedState(panY)
    val latestBrushRadius by rememberUpdatedState(brushRadiusPx)
    val latestMask by rememberUpdatedState(workingMask)

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF141816),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Top bar: 取消 | 精修主体 | 完成
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "取消",
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onCancel)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        color = Color(0xFFD5DCD6),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "精修主体",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Surface(
                        modifier = Modifier.clickable {
                            onComplete(workingMask.copy(Bitmap.Config.ARGB_8888, false))
                        },
                        shape = RoundedCornerShape(50),
                        color = LeonPinColors.Primary,
                    ) {
                        Text(
                            text = "完成",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Checkerboard editing canvas
                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val density = LocalDensity.current
                    val viewW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                    val viewH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                    val imgW = refineData.source.width.toFloat().coerceAtLeast(1f)
                    val imgH = refineData.source.height.toFloat().coerceAtLeast(1f)
                    val baseScale = min(viewW / imgW, viewH / imgH)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .pointerInput(refineData, viewW, viewH) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    var snapshotPushed = false
                                    var isMultiTouch = false
                                    var lastImgPt: Offset? = null
                                    val activePath = AndroidPath()

                                    fun screenToImg(pt: Offset): Offset {
                                        val s = baseScale * latestZoom
                                        val drawW = imgW * s
                                        val drawH = imgH * s
                                        val left = (viewW - drawW) * 0.5f + latestPanX
                                        val top = (viewH - drawH) * 0.5f + latestPanY
                                        return Offset(
                                            x = (pt.x - left) / s,
                                            y = (pt.y - top) / s,
                                        )
                                    }

                                    fun pushUndoIfNeeded() {
                                        if (snapshotPushed) return
                                        snapshotPushed = true
                                        if (undoMasks.size >= 16) {
                                            undoMasks.removeAt(0).recycle()
                                        }
                                        undoMasks.add(latestMask.copy(Bitmap.Config.ARGB_8888, true))
                                    }

                                    fun configurePaint() {
                                        val s = baseScale * latestZoom
                                        maskPaint.strokeWidth = (latestBrushRadius * 2f / s).coerceAtLeast(4f)
                                        if (latestMode == RefineBrushMode.ERASE) {
                                            maskPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                                            maskPaint.color = AndroidColor.TRANSPARENT
                                        } else {
                                            maskPaint.xfermode = null
                                            maskPaint.color = AndroidColor.WHITE
                                        }
                                    }

                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val pressed = event.changes.filter { it.pressed }
                                        if (pressed.isEmpty()) break

                                        if (pressed.size >= 2) {
                                            isMultiTouch = true
                                            cursorPos = null
                                            val z = event.calculateZoom()
                                            val p = event.calculatePan()
                                            val nextZoom = (latestZoom * z).coerceIn(1f, 4f)
                                            val maxOffX = viewW * (nextZoom - 1f) * 0.55f + viewW * 0.15f
                                            val maxOffY = viewH * (nextZoom - 1f) * 0.55f + viewH * 0.15f
                                            zoom = nextZoom
                                            panX = (latestPanX + p.x).coerceIn(-maxOffX, maxOffX)
                                            panY = (latestPanY + p.y).coerceIn(-maxOffY, maxOffY)
                                            event.changes.forEach { it.consume() }
                                            continue
                                        }

                                        if (!isMultiTouch) {
                                            val ch = pressed.first()
                                            val screenPt = ch.position
                                            cursorPos = screenPt
                                            val imgPt = screenToImg(screenPt)
                                            pushUndoIfNeeded()
                                            configurePaint()

                                            val maskCanvas = AndroidCanvas(latestMask)
                                            if (lastImgPt == null) {
                                                activePath.reset()
                                                activePath.moveTo(imgPt.x, imgPt.y)
                                                activePath.lineTo(imgPt.x + 0.1f, imgPt.y + 0.1f)
                                                maskCanvas.drawPath(activePath, maskPaint)
                                            } else {
                                                activePath.lineTo(imgPt.x, imgPt.y)
                                                maskCanvas.drawLine(
                                                    lastImgPt.x,
                                                    lastImgPt.y,
                                                    imgPt.x,
                                                    imgPt.y,
                                                    maskPaint,
                                                )
                                            }
                                            lastImgPt = imgPt
                                            strokeVersion += 1
                                            ch.consume()
                                        }
                                    }

                                    cursorPos = null
                                    if (snapshotPushed) {
                                        previewThumb = buildRefinePreview(refineData.source, latestMask)
                                    }
                                }
                            },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            // Read reactive state
                            val tick = strokeVersion
                            val s = baseScale * zoom
                            val drawW = imgW * s
                            val drawH = imgH * s
                            val left = (size.width - drawW) * 0.5f + panX
                            val top = (size.height - drawH) * 0.5f + panY

                            // 1. Dark-light checkerboard backdrop
                            val tile = 24f
                            val cols = (size.width / tile).toInt() + 1
                            val rows = (size.height / tile).toInt() + 1
                            for (r in 0 until rows) {
                                for (c in 0 until cols) {
                                    drawRect(
                                        color = if ((r + c) % 2 == 0) Color(0xFF2B302D) else Color(0xFF393F3C),
                                        topLeft = Offset(c * tile, r * tile),
                                        size = Size(tile, tile),
                                    )
                                }
                            }

                            // 2. Masked subject rendered smoothly via native saveLayer + DST_IN
                            if (tick >= 0) {
                                drawIntoCanvas { composeCanvas ->
                                    val nc = composeCanvas.nativeCanvas
                                    val dstRect = android.graphics.RectF(left, top, left + drawW, top + drawH)
                                    // Faint ghost of original image when in RESTORE mode so user sees what can be painted back
                                    if (brushMode == RefineBrushMode.RESTORE) {
                                        val ghostPaint = AndroidPaint(srcPaint).apply { alpha = 68 }
                                        nc.drawBitmap(refineData.source, null, dstRect, ghostPaint)
                                    }
                                    val save = nc.saveLayer(dstRect, null)
                                    nc.drawBitmap(refineData.source, null, dstRect, srcPaint)
                                    nc.drawBitmap(workingMask, null, dstRect, dstInPaint)
                                    nc.restoreToCount(save)
                                }
                            }

                            // 3. Live brush reticle while painting
                            val cur = cursorPos
                            if (cur != null) {
                                val ringColor = if (brushMode == RefineBrushMode.ERASE) {
                                    Color(0xFFE57373)
                                } else {
                                    Color(0xFF81C784)
                                }
                                drawCircle(
                                    color = ringColor.copy(alpha = 0.22f),
                                    radius = brushRadiusPx,
                                    center = cur,
                                )
                                drawCircle(
                                    color = ringColor,
                                    radius = brushRadiusPx,
                                    center = cur,
                                    style = Stroke(width = 2.5f),
                                )
                            }
                        }
                    }
                }

                // Bottom refine toolbar (matches Pinple: hint + preview + zoom/brush sliders + 2x2 actions)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF1B201D),
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (brushMode == RefineBrushMode.ERASE) {
                                "擦除：涂抹不需要的边缘（双指可缩放平移）"
                            } else {
                                "恢复：涂抹补回被误删的主体细节（双指可缩放平移）"
                            },
                            fontSize = 11.sp,
                            color = Color(0xFFAEB9B1),
                        )

                        // Preview thumbnail + Zoom & Brush sliders
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF2D3330))
                                    .border(1.dp, Color(0xFF47524C), RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = previewThumb.asImageBitmap(),
                                    contentDescription = "实时预览",
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize().padding(3.dp),
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                DarkSliderRow(
                                    label = "缩放",
                                    value = zoom,
                                    range = 1f..4f,
                                    onValueChange = { next ->
                                        zoom = next
                                        if (next <= 1.02f) {
                                            panX = 0f
                                            panY = 0f
                                        }
                                    },
                                )
                                DarkSliderRow(
                                    label = "笔刷",
                                    value = brushRadiusPx,
                                    range = 12f..88f,
                                    onValueChange = { brushRadiusPx = it },
                                )
                            }
                        }

                        // 2x2 action grid: 擦除 | 恢复  /  撤销 | 重置回自动
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RefineActionButton(
                                icon = Icons.Rounded.CleaningServices,
                                label = "擦除",
                                active = brushMode == RefineBrushMode.ERASE,
                                modifier = Modifier.weight(1f),
                                onClick = { brushMode = RefineBrushMode.ERASE },
                            )
                            RefineActionButton(
                                icon = Icons.Rounded.Brush,
                                label = "恢复",
                                active = brushMode == RefineBrushMode.RESTORE,
                                modifier = Modifier.weight(1f),
                                onClick = { brushMode = RefineBrushMode.RESTORE },
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RefineActionButton(
                                icon = Icons.AutoMirrored.Rounded.Undo,
                                label = "撤销",
                                active = false,
                                enabled = undoMasks.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (undoMasks.isNotEmpty()) {
                                        val prev = undoMasks.removeAt(undoMasks.lastIndex)
                                        workingMask.recycle()
                                        workingMask = prev
                                        strokeVersion += 1
                                        previewThumb = buildRefinePreview(refineData.source, workingMask)
                                    }
                                },
                            )
                            RefineActionButton(
                                icon = Icons.Rounded.AutoFixHigh,
                                label = "重置回自动",
                                active = false,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (undoMasks.size >= 16) undoMasks.removeAt(0).recycle()
                                    undoMasks.add(workingMask.copy(Bitmap.Config.ARGB_8888, true))
                                    workingMask = refineData.autoMask.copy(Bitmap.Config.ARGB_8888, true)
                                    strokeVersion += 1
                                    previewThumb = buildRefinePreview(refineData.source, workingMask)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DarkSliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color(0xFFC5CFC8),
            modifier = Modifier.width(34.dp),
        )
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier
                .weight(1f)
                .height(26.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color(0xFF5FA374),
                inactiveTrackColor = Color(0xFF39423D),
            ),
        )
    }
}

@Composable
private fun RefineActionButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> Color(0xFF478A5B)
        enabled -> Color(0xFF2A312D)
        else -> Color(0xFF212623)
    }
    val fg = when {
        active -> Color.White
        enabled -> Color(0xFFE3EAE5)
        else -> Color(0xFF6B756F)
    }
    Surface(
        modifier = modifier
            .height(42.dp)
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(
            1.dp,
            if (active) Color(0xFF72B886) else Color(0xFF3A433E),
        ),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = fg,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = label,
                color = fg,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private fun buildRefinePreview(source: Bitmap, mask: Bitmap): Bitmap {
    val maxSide = 140
    val scale = min(maxSide.toFloat() / source.width.coerceAtLeast(1), maxSide.toFloat() / source.height.coerceAtLeast(1))
    val w = (source.width * scale).toInt().coerceAtLeast(16)
    val h = (source.height * scale).toInt().coerceAtLeast(16)
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(out)
    val dst = android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat())
    val p = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
    val save = c.saveLayer(dst, null)
    c.drawBitmap(source, null, dst, p)
    p.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    c.drawBitmap(mask, null, dst, p)
    c.restoreToCount(save)
    return out
}
