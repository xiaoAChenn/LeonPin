package com.leonpin.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint as AndroidPaint
import android.graphics.Path as AndroidPath
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.leonpin.app.media.CutoutRefineData
import com.leonpin.app.media.DynamicCutoutRefineData
import com.leonpin.app.ui.theme.LeonIcons
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.cutout.TemporalMaskStabilizer
import com.leonpin.core.model.TARGET_DYNAMIC_FPS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class RefineBrushMode {
    ERASE,
    RESTORE,
}

private sealed interface RefineHistoryCmd {
    data class BrushStrokeCmd(
        val mode: RefineBrushMode,
        val radiusPx: Float,
        val points: List<Offset>,
    ) : RefineHistoryCmd

    data object ResetToAutoCmd : RefineHistoryCmd
}

private class CheckerboardShaderHolder(
    val tileBitmap: Bitmap,
    val paint: AndroidPaint,
)

private fun createCheckerboardShaderHolder(tilePx: Int = 24): CheckerboardShaderHolder {
    val size = tilePx * 2
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = AndroidCanvas(bmp)
    val p = AndroidPaint()
    p.color = 0xFF2B302D.toInt()
    c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
    p.color = 0xFF393F3C.toInt()
    c.drawRect(tilePx.toFloat(), 0f, size.toFloat(), tilePx.toFloat(), p)
    c.drawRect(0f, tilePx.toFloat(), tilePx.toFloat(), size.toFloat(), p)
    val shaderPaint = AndroidPaint().apply {
        shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        isFilterBitmap = false
    }
    return CheckerboardShaderHolder(tileBitmap = bmp, paint = shaderPaint)
}

private fun drawRefineBackdrop(
    nc: AndroidCanvas,
    viewW: Float,
    viewH: Float,
    canvasBackdrop: Bitmap?,
    showCanvasBackdrop: Boolean,
    checkerPaint: AndroidPaint,
    srcPaint: AndroidPaint,
    backdropDstRect: RectF,
    backdropScrimPaint: AndroidPaint,
) {
    if (showCanvasBackdrop && canvasBackdrop != null && !canvasBackdrop.isRecycled) {
        val bw = canvasBackdrop.width.toFloat().coerceAtLeast(1f)
        val bh = canvasBackdrop.height.toFloat().coerceAtLeast(1f)
        val scale = max(viewW / bw, viewH / bh)
        val drawW = bw * scale
        val drawH = bh * scale
        val left = (viewW - drawW) * 0.5f
        val top = (viewH - drawH) * 0.5f
        backdropDstRect.set(left, top, left + drawW, top + drawH)
        nc.drawBitmap(canvasBackdrop, null, backdropDstRect, srcPaint)
        nc.drawRect(0f, 0f, viewW, viewH, backdropScrimPaint)
    } else {
        nc.drawRect(0f, 0f, viewW, viewH, checkerPaint)
    }
}

@Composable
private fun BackdropModeTogglePill(
    showBackdrop: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        modifier = Modifier.clickable(onClick = onToggle),
        shape = RoundedCornerShape(50),
        color = if (showBackdrop) Color(0xFF2C4534) else Color(0xFF2A312D),
        border = BorderStroke(
            1.dp,
            if (showBackdrop) Color(0xFF69AD7D) else Color(0xFF424C46),
        ),
    ) {
        Text(
            text = if (showBackdrop) "透视画布" else "棋盘格",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            color = if (showBackdrop) Color(0xFFC5EBD0) else Color(0xFFD5DCD6),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun configureMaskBrushPaint(
    paint: AndroidPaint,
    mode: RefineBrushMode,
    radiusImgPx: Float,
    clearXfermode: PorterDuffXfermode,
) {
    paint.strokeWidth = (radiusImgPx * 2f).coerceAtLeast(4f)
    if (mode == RefineBrushMode.ERASE) {
        paint.xfermode = clearXfermode
        paint.color = AndroidColor.TRANSPARENT
    } else {
        paint.xfermode = null
        paint.color = AndroidColor.WHITE
    }
}

private fun drawBrushCommandOnCanvas(
    canvas: AndroidCanvas,
    cmd: RefineHistoryCmd.BrushStrokeCmd,
    maskPaint: AndroidPaint,
    clearXfermode: PorterDuffXfermode,
    path: AndroidPath,
) {
    val pts = cmd.points
    if (pts.isEmpty()) return
    configureMaskBrushPaint(maskPaint, cmd.mode, cmd.radiusPx, clearXfermode)
    path.reset()
    val first = pts[0]
    path.moveTo(first.x, first.y)
    if (pts.size == 1) {
        path.lineTo(first.x + 0.1f, first.y + 0.1f)
    } else {
        for (i in 1 until pts.size) {
            path.lineTo(pts[i].x, pts[i].y)
        }
    }
    canvas.drawPath(path, maskPaint)
}

private fun replayStaticMaskCommands(
    workingCanvas: AndroidCanvas,
    baseMask: Bitmap,
    autoMask: Bitmap,
    commands: List<RefineHistoryCmd>,
    maskPaint: AndroidPaint,
    clearPaint: AndroidPaint,
    srcPaint: AndroidPaint,
    clearXfermode: PorterDuffXfermode,
    path: AndroidPath,
) {
    val lastResetIdx = commands.indexOfLast { it is RefineHistoryCmd.ResetToAutoCmd }
    val startMask = if (lastResetIdx >= 0) autoMask else baseMask
    val startIdx = if (lastResetIdx >= 0) lastResetIdx + 1 else 0

    workingCanvas.drawPaint(clearPaint)
    workingCanvas.drawBitmap(startMask, 0f, 0f, srcPaint)

    for (i in startIdx until commands.size) {
        val cmd = commands[i]
        if (cmd is RefineHistoryCmd.BrushStrokeCmd) {
            drawBrushCommandOnCanvas(workingCanvas, cmd, maskPaint, clearXfermode, path)
        }
    }
}

private fun createRefinePreviewBitmap(source: Bitmap): Bitmap {
    val maxSide = 140
    val scale = min(
        maxSide.toFloat() / source.width.coerceAtLeast(1),
        maxSide.toFloat() / source.height.coerceAtLeast(1),
    )
    val w = (source.width * scale).toInt().coerceAtLeast(16)
    val h = (source.height * scale).toInt().coerceAtLeast(16)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
}

private fun updateRefinePreviewInPlace(
    previewCanvas: AndroidCanvas,
    previewDstRect: RectF,
    source: Bitmap,
    mask: Bitmap,
    clearPaint: AndroidPaint,
    srcPaint: AndroidPaint,
    dstInPaint: AndroidPaint,
) {
    previewCanvas.drawPaint(clearPaint)
    val save = previewCanvas.saveLayer(previewDstRect, null)
    previewCanvas.drawBitmap(source, null, previewDstRect, srcPaint)
    previewCanvas.drawBitmap(mask, null, previewDstRect, dstInPaint)
    previewCanvas.restoreToCount(save)
}

@Composable
fun SubjectRefineScreen(
    refineData: CutoutRefineData,
    canvasBackdrop: Bitmap? = null,
    onCancel: () -> Unit,
    onComplete: (editedMask: Bitmap) -> Unit,
) {
    val workingMask = remember(refineData) {
        refineData.currentMask.copy(Bitmap.Config.ARGB_8888, true)
    }
    val workingCanvas = remember(workingMask) { AndroidCanvas(workingMask) }
    val commandStack = remember(refineData) { mutableStateListOf<RefineHistoryCmd>() }

    var strokeVersion by remember(refineData) { mutableIntStateOf(0) }
    var previewVersion by remember(refineData) { mutableIntStateOf(0) }
    var brushMode by remember { mutableStateOf(RefineBrushMode.ERASE) }
    var preferCanvasBackdrop by remember(refineData) { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var brushRadiusPx by remember { mutableFloatStateOf(38f) }
    var cursorPos by remember { mutableStateOf<Offset?>(null) }

    val checkerHolder = remember { createCheckerboardShaderHolder(24) }
    val clearXfermode = remember { PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    val clearPaint = remember(clearXfermode) {
        AndroidPaint().apply { xfermode = clearXfermode }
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
    val ghostPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
            alpha = 68
        }
    }
    val backdropScrimPaint = remember {
        AndroidPaint().apply { color = 0x26000000 }
    }
    val replayPath = remember { AndroidPath() }
    val dstRect = remember { RectF() }
    val backdropDstRect = remember { RectF() }

    // Reusable 140px preview bitmap updated in place after strokes / undo / reset
    val previewThumb = remember(refineData) { createRefinePreviewBitmap(refineData.source) }
    val previewCanvas = remember(previewThumb) { AndroidCanvas(previewThumb) }
    val previewDstRect = remember(previewThumb) {
        RectF(0f, 0f, previewThumb.width.toFloat(), previewThumb.height.toFloat())
    }
    val previewDrawRect = remember { RectF() }

    LaunchedEffect(refineData, workingMask) {
        updateRefinePreviewInPlace(
            previewCanvas = previewCanvas,
            previewDstRect = previewDstRect,
            source = refineData.source,
            mask = workingMask,
            clearPaint = clearPaint,
            srcPaint = srcPaint,
            dstInPaint = dstInPaint,
        )
        previewVersion += 1
    }

    DisposableEffect(refineData, workingMask, previewThumb) {
        onDispose {
            commandStack.clear()
            if (!workingMask.isRecycled) workingMask.recycle()
            if (!previewThumb.isRecycled) previewThumb.recycle()
        }
    }

    DisposableEffect(checkerHolder) {
        onDispose {
            if (!checkerHolder.tileBitmap.isRecycled) checkerHolder.tileBitmap.recycle()
        }
    }

    val hasBackdrop = canvasBackdrop != null && !canvasBackdrop.isRecycled
    val showBackdrop = preferCanvasBackdrop && hasBackdrop

    val latestMode by rememberUpdatedState(brushMode)
    val latestZoom by rememberUpdatedState(zoom)
    val latestPanX by rememberUpdatedState(panX)
    val latestPanY by rememberUpdatedState(panY)
    val latestBrushRadius by rememberUpdatedState(brushRadiusPx)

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
                // Top bar: 取消 | 精修主体 (+ 透视画布/棋盘格开关) | 完成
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "精修主体",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (hasBackdrop) {
                            BackdropModeTogglePill(
                                showBackdrop = showBackdrop,
                                onToggle = { preferCanvasBackdrop = !preferCanvasBackdrop },
                            )
                        }
                    }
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

                // Editing canvas (1-draw-call BitmapShader checkerboard or real canvas backdrop)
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
                                    awaitFirstDown(requireUnconsumed = false)
                                    var isMultiTouch = false
                                    var lastImgPt: Offset? = null
                                    var strokeMode = latestMode
                                    var strokeRadiusImgPx = 4f
                                    var strokePoints: ArrayList<Offset>? = null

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

                                            if (strokePoints == null) {
                                                val s = baseScale * latestZoom
                                                strokeMode = latestMode
                                                strokeRadiusImgPx = (latestBrushRadius / s).coerceAtLeast(2f)
                                                strokePoints = ArrayList<Offset>(32).apply { add(imgPt) }
                                                configureMaskBrushPaint(
                                                    maskPaint,
                                                    strokeMode,
                                                    strokeRadiusImgPx,
                                                    clearXfermode,
                                                )
                                                workingCanvas.drawLine(
                                                    imgPt.x,
                                                    imgPt.y,
                                                    imgPt.x + 0.1f,
                                                    imgPt.y + 0.1f,
                                                    maskPaint,
                                                )
                                                lastImgPt = imgPt
                                                strokeVersion += 1
                                            } else {
                                                val prev = lastImgPt ?: imgPt
                                                if (hypot(imgPt.x - prev.x, imgPt.y - prev.y) >= 0.5f) {
                                                    strokePoints.add(imgPt)
                                                    workingCanvas.drawLine(
                                                        prev.x,
                                                        prev.y,
                                                        imgPt.x,
                                                        imgPt.y,
                                                        maskPaint,
                                                    )
                                                    lastImgPt = imgPt
                                                    strokeVersion += 1
                                                }
                                            }
                                            ch.consume()
                                        }
                                    }

                                    cursorPos = null
                                    val finishedPoints = strokePoints
                                    if (finishedPoints != null && finishedPoints.isNotEmpty()) {
                                        if (commandStack.size >= MAX_STATIC_UNDO_COMMANDS) {
                                            commandStack.removeAt(0)
                                        }
                                        commandStack.add(
                                            RefineHistoryCmd.BrushStrokeCmd(
                                                mode = strokeMode,
                                                radiusPx = strokeRadiusImgPx,
                                                points = finishedPoints,
                                            ),
                                        )
                                        updateRefinePreviewInPlace(
                                            previewCanvas = previewCanvas,
                                            previewDstRect = previewDstRect,
                                            source = refineData.source,
                                            mask = workingMask,
                                            clearPaint = clearPaint,
                                            srcPaint = srcPaint,
                                            dstInPaint = dstInPaint,
                                        )
                                        previewVersion += 1
                                    }
                                }
                            },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val tick = strokeVersion
                            val s = baseScale * zoom
                            val drawW = imgW * s
                            val drawH = imgH * s
                            val left = (size.width - drawW) * 0.5f + panX
                            val top = (size.height - drawH) * 0.5f + panY

                            drawIntoCanvas { composeCanvas ->
                                val nc = composeCanvas.nativeCanvas

                                // 1. Single draw call backdrop (real canvas snapshot or 48x48 BitmapShader checkerboard)
                                drawRefineBackdrop(
                                    nc = nc,
                                    viewW = size.width,
                                    viewH = size.height,
                                    canvasBackdrop = canvasBackdrop,
                                    showCanvasBackdrop = showBackdrop,
                                    checkerPaint = checkerHolder.paint,
                                    srcPaint = srcPaint,
                                    backdropDstRect = backdropDstRect,
                                    backdropScrimPaint = backdropScrimPaint,
                                )

                                // 2. Masked subject rendered smoothly via native saveLayer + DST_IN
                                if (tick >= 0 && !workingMask.isRecycled) {
                                    dstRect.set(left, top, left + drawW, top + drawH)
                                    if (brushMode == RefineBrushMode.RESTORE) {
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

                // Bottom refine toolbar (hint + preview + zoom/brush sliders + 2x2 actions)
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
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(3.dp),
                                ) {
                                    val pv = previewVersion
                                    if (pv >= 0 && !previewThumb.isRecycled) {
                                        val pw = previewThumb.width.toFloat().coerceAtLeast(1f)
                                        val ph = previewThumb.height.toFloat().coerceAtLeast(1f)
                                        val fit = min(size.width / pw, size.height / ph)
                                        val dw = pw * fit
                                        val dh = ph * fit
                                        val ox = (size.width - dw) * 0.5f
                                        val oy = (size.height - dh) * 0.5f
                                        previewDrawRect.set(ox, oy, ox + dw, oy + dh)
                                        drawIntoCanvas { c ->
                                            c.nativeCanvas.drawBitmap(previewThumb, null, previewDrawRect, srcPaint)
                                        }
                                    }
                                }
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
                                icon = LeonIcons.CleaningServices,
                                label = "擦除",
                                active = brushMode == RefineBrushMode.ERASE,
                                modifier = Modifier.weight(1f),
                                onClick = { brushMode = RefineBrushMode.ERASE },
                            )
                            RefineActionButton(
                                icon = LeonIcons.Brush,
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
                                icon = LeonIcons.Undo,
                                label = "撤销",
                                active = false,
                                enabled = commandStack.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (commandStack.isNotEmpty()) {
                                        commandStack.removeAt(commandStack.lastIndex)
                                        replayStaticMaskCommands(
                                            workingCanvas = workingCanvas,
                                            baseMask = refineData.currentMask,
                                            autoMask = refineData.autoMask,
                                            commands = commandStack,
                                            maskPaint = maskPaint,
                                            clearPaint = clearPaint,
                                            srcPaint = srcPaint,
                                            clearXfermode = clearXfermode,
                                            path = replayPath,
                                        )
                                        strokeVersion += 1
                                        updateRefinePreviewInPlace(
                                            previewCanvas = previewCanvas,
                                            previewDstRect = previewDstRect,
                                            source = refineData.source,
                                            mask = workingMask,
                                            clearPaint = clearPaint,
                                            srcPaint = srcPaint,
                                            dstInPaint = dstInPaint,
                                        )
                                        previewVersion += 1
                                    }
                                },
                            )
                            RefineActionButton(
                                icon = LeonIcons.AutoFixHigh,
                                label = "重置回自动",
                                active = false,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (commandStack.size >= MAX_STATIC_UNDO_COMMANDS) {
                                        commandStack.removeAt(0)
                                    }
                                    commandStack.add(RefineHistoryCmd.ResetToAutoCmd)
                                    workingCanvas.drawPaint(clearPaint)
                                    workingCanvas.drawBitmap(refineData.autoMask, 0f, 0f, srcPaint)
                                    strokeVersion += 1
                                    updateRefinePreviewInPlace(
                                        previewCanvas = previewCanvas,
                                        previewDstRect = previewDstRect,
                                        source = refineData.source,
                                        mask = workingMask,
                                        clearPaint = clearPaint,
                                        srcPaint = srcPaint,
                                        dstInPaint = dstInPaint,
                                    )
                                    previewVersion += 1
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

private data class DynamicUndoEntry(
    val frameIndex: Int,
    val previousDelta: ByteArray?,
)

private class DynamicMaskSyncTracker {
    var lastFrame: Int = -1
    var lastStrokeVersion: Int = -1
    var lastPropagatedRef: List<ByteArray>? = null
}

private fun updateDynamicMaskBitmapInPlace(
    bitmap: Bitmap,
    pixels: IntArray,
    width: Int,
    height: Int,
    baseAuto: ByteArray,
    directDelta: ByteArray?,
    propagated: ByteArray,
) {
    val count = min(pixels.size, baseAuto.size)
    if (directDelta != null) {
        val scale = 255f / 127f
        for (i in 0 until count) {
            val base = baseAuto[i].toInt() and 0xFF
            val adj = (base + directDelta[i].toInt() * scale).roundToInt().coerceIn(0, 255)
            pixels[i] = (adj shl 24) or 0x00FFFFFF
        }
    } else {
        for (i in 0 until count) {
            val a = propagated[i].toInt() and 0xFF
            pixels[i] = (a shl 24) or 0x00FFFFFF
        }
    }
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
}

@Composable
fun DynamicSubjectRefineScreen(
    refineData: DynamicCutoutRefineData,
    canvasBackdrop: Bitmap? = null,
    onCancel: () -> Unit,
    onComplete: (keyframeDeltas: Map<Int, ByteArray>) -> Unit,
) {
    val frameCount = refineData.frameCount.coerceAtLeast(1)
    val maskW = refineData.maskWidth
    val maskH = refineData.maskHeight
    val (anchorStart, anchorMid, anchorEnd) = remember(frameCount) {
        TemporalMaskStabilizer.defaultAnchorFrames(frameCount)
    }

    val keyframeDeltas = remember(refineData) {
        mutableStateMapOf<Int, ByteArray>().apply {
            refineData.keyframeDeltas.forEach { (k, v) -> put(k, v.copyOf()) }
        }
    }
    val undoHistory = remember(refineData) { mutableStateListOf<DynamicUndoEntry>() }

    var currentFrame by remember(refineData) { mutableIntStateOf(0) }
    var isPreviewPlaying by remember(refineData) { mutableStateOf(false) }
    var keyframeVersion by remember(refineData) { mutableIntStateOf(0) }
    var strokeVersion by remember(refineData) { mutableIntStateOf(0) }
    var brushMode by remember { mutableStateOf(RefineBrushMode.ERASE) }
    var preferCanvasBackdrop by remember(refineData) { mutableStateOf(true) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var brushRadiusPx by remember { mutableFloatStateOf(34f) }
    var cursorPos by remember { mutableStateOf<Offset?>(null) }

    var propagatedMasks by remember(refineData) {
        mutableStateOf(refineData.autoMasks)
    }

    // Single reusable 320x320 mutable mask Bitmap + IntArray: 0 allocations while painting
    val activeMaskBitmap = remember(maskW, maskH) {
        Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888)
    }
    val activeMaskPixels = remember(maskW, maskH) {
        IntArray(maskW * maskH)
    }
    val maskSyncTracker = remember(refineData, activeMaskBitmap) { DynamicMaskSyncTracker() }
    val checkerHolder = remember { createCheckerboardShaderHolder(24) }

    DisposableEffect(activeMaskBitmap) {
        onDispose {
            if (!activeMaskBitmap.isRecycled) activeMaskBitmap.recycle()
        }
    }

    DisposableEffect(checkerHolder) {
        onDispose {
            if (!checkerHolder.tileBitmap.isRecycled) checkerHolder.tileBitmap.recycle()
        }
    }

    // Recompute propagated masks across all frames whenever keyframes change
    LaunchedEffect(refineData, keyframeVersion) {
        val snapshot = keyframeDeltas.mapValues { it.value.copyOf() }
        val computed = withContext(Dispatchers.Default) {
            TemporalMaskStabilizer.propagateAndApply(
                autoMasks = refineData.autoMasks,
                rgbSamples = refineData.rgbSamples,
                keyframeDeltas = snapshot,
                width = maskW,
                height = maskH,
            )
        }
        propagatedMasks = computed
        strokeVersion += 1
    }

    // 12fps preview playback loop inside the refine dialog
    LaunchedEffect(isPreviewPlaying, frameCount) {
        if (!isPreviewPlaying || frameCount <= 1) return@LaunchedEffect
        val intervalMs = (1000L / TARGET_DYNAMIC_FPS).coerceAtLeast(60L)
        while (isActive && isPreviewPlaying) {
            delay(intervalMs)
            currentFrame = (currentFrame + 1) % frameCount
        }
    }

    val safeFrameIdx = currentFrame.coerceIn(0, frameCount - 1)
    val currentSource = refineData.sourceFrames[safeFrameIdx]

    val dstInPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
    }
    val srcPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG)
    }
    val ghostPaint = remember {
        AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG or AndroidPaint.FILTER_BITMAP_FLAG).apply {
            alpha = 68
        }
    }
    val backdropScrimPaint = remember {
        AndroidPaint().apply { color = 0x26000000 }
    }
    val dstRect = remember { RectF() }
    val backdropDstRect = remember { RectF() }

    val hasBackdrop = canvasBackdrop != null && !canvasBackdrop.isRecycled
    val showBackdrop = preferCanvasBackdrop && hasBackdrop

    val latestMode by rememberUpdatedState(brushMode)
    val latestZoom by rememberUpdatedState(zoom)
    val latestPanX by rememberUpdatedState(panX)
    val latestPanY by rememberUpdatedState(panY)
    val latestBrushRadius by rememberUpdatedState(brushRadiusPx)
    val latestFrame by rememberUpdatedState(currentFrame)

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
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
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
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "精修动态主体",
                                color = Color.White,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (hasBackdrop) {
                                BackdropModeTogglePill(
                                    showBackdrop = showBackdrop,
                                    onToggle = { preferCanvasBackdrop = !preferCanvasBackdrop },
                                )
                            }
                        }
                        Text(
                            text = if (keyframeDeltas.isEmpty()) {
                                "已启用自动时序稳定 · 可修首/中/尾或任意帧"
                            } else {
                                "已修 ${keyframeDeltas.size} 个关键帧 · 自动跨帧传播"
                            },
                            color = Color(0xFF8FB89A),
                            fontSize = 10.sp,
                        )
                    }
                    Surface(
                        modifier = Modifier.clickable {
                            isPreviewPlaying = false
                            onComplete(keyframeDeltas.mapValues { it.value.copyOf() })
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

                // Editing canvas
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
                    val imgW = currentSource.width.toFloat().coerceAtLeast(1f)
                    val imgH = currentSource.height.toFloat().coerceAtLeast(1f)
                    val baseScale = min(viewW / imgW, viewH / imgH)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .pointerInput(refineData, viewW, viewH) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    var snapshotPushed = false
                                    var isMultiTouch = false
                                    var lastMaskPt: Offset? = null
                                    val frameIdx = latestFrame
                                    var activeDelta: ByteArray? = null

                                    fun screenToMask(pt: Offset): Offset {
                                        val s = baseScale * latestZoom
                                        val drawW = imgW * s
                                        val drawH = imgH * s
                                        val left = (viewW - drawW) * 0.5f + latestPanX
                                        val top = (viewH - drawH) * 0.5f + latestPanY
                                        val nx = ((pt.x - left) / drawW).coerceIn(0f, 1f)
                                        val ny = ((pt.y - top) / drawH).coerceIn(0f, 1f)
                                        return Offset(nx * maskW, ny * maskH)
                                    }

                                    fun beginStrokeIfNeeded() {
                                        if (snapshotPushed) return
                                        snapshotPushed = true
                                        isPreviewPlaying = false
                                        val prev = keyframeDeltas[frameIdx]?.copyOf()
                                        if (undoHistory.size >= 20) undoHistory.removeAt(0)
                                        undoHistory.add(DynamicUndoEntry(frameIdx, prev))
                                        activeDelta = keyframeDeltas[frameIdx] ?: ByteArray(maskW * maskH).also {
                                            keyframeDeltas[frameIdx] = it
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
                                            beginStrokeIfNeeded()

                                            val maskPt = screenToMask(screenPt)
                                            val s = baseScale * latestZoom
                                            val drawW = imgW * s
                                            val maskRadius = (latestBrushRadius * (maskW / drawW)).coerceAtLeast(2f)
                                            val paintByte: Byte = if (latestMode == RefineBrushMode.ERASE) {
                                                (-127).toByte()
                                            } else {
                                                127.toByte()
                                            }
                                            val target = activeDelta
                                            if (target != null) {
                                                val prev = lastMaskPt ?: maskPt
                                                paintStrokeOnDelta(
                                                    delta = target,
                                                    w = maskW,
                                                    h = maskH,
                                                    x0 = prev.x,
                                                    y0 = prev.y,
                                                    x1 = maskPt.x,
                                                    y1 = maskPt.y,
                                                    radius = maskRadius,
                                                    value = paintByte,
                                                )
                                                lastMaskPt = maskPt
                                                strokeVersion += 1
                                            }
                                            ch.consume()
                                        }
                                    }

                                    cursorPos = null
                                    if (snapshotPushed) {
                                        keyframeVersion += 1
                                    }
                                }
                            },
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val tick = strokeVersion
                            val frameIdx = safeFrameIdx
                            val masks = propagatedMasks

                            // Sync reusable 320x320 mask Bitmap in place only when frame/stroke/propagation changed
                            if (!activeMaskBitmap.isRecycled &&
                                (maskSyncTracker.lastFrame != frameIdx ||
                                    maskSyncTracker.lastStrokeVersion != tick ||
                                    maskSyncTracker.lastPropagatedRef !== masks)
                            ) {
                                val baseAuto = refineData.autoMasks[frameIdx]
                                val directDelta = keyframeDeltas[frameIdx]
                                val prop = masks.getOrElse(frameIdx) { baseAuto }
                                updateDynamicMaskBitmapInPlace(
                                    bitmap = activeMaskBitmap,
                                    pixels = activeMaskPixels,
                                    width = maskW,
                                    height = maskH,
                                    baseAuto = baseAuto,
                                    directDelta = directDelta,
                                    propagated = prop,
                                )
                                maskSyncTracker.lastFrame = frameIdx
                                maskSyncTracker.lastStrokeVersion = tick
                                maskSyncTracker.lastPropagatedRef = masks
                            }

                            val s = baseScale * zoom
                            val drawW = imgW * s
                            val drawH = imgH * s
                            val left = (size.width - drawW) * 0.5f + panX
                            val top = (size.height - drawH) * 0.5f + panY

                            drawIntoCanvas { composeCanvas ->
                                val nc = composeCanvas.nativeCanvas

                                drawRefineBackdrop(
                                    nc = nc,
                                    viewW = size.width,
                                    viewH = size.height,
                                    canvasBackdrop = canvasBackdrop,
                                    showCanvasBackdrop = showBackdrop,
                                    checkerPaint = checkerHolder.paint,
                                    srcPaint = srcPaint,
                                    backdropDstRect = backdropDstRect,
                                    backdropScrimPaint = backdropScrimPaint,
                                )

                                if (tick >= 0 && !activeMaskBitmap.isRecycled) {
                                    dstRect.set(left, top, left + drawW, top + drawH)
                                    if (brushMode == RefineBrushMode.RESTORE && !isPreviewPlaying) {
                                        nc.drawBitmap(currentSource, null, dstRect, ghostPaint)
                                    }
                                    val save = nc.saveLayer(dstRect, null)
                                    nc.drawBitmap(currentSource, null, dstRect, srcPaint)
                                    nc.drawBitmap(activeMaskBitmap, null, dstRect, dstInPaint)
                                    nc.restoreToCount(save)
                                }
                            }

                            val cur = cursorPos
                            if (cur != null) {
                                val ringColor = if (brushMode == RefineBrushMode.ERASE) {
                                    Color(0xFFE57373)
                                } else {
                                    Color(0xFF81C784)
                                }
                                drawCircle(ringColor.copy(alpha = 0.22f), brushRadiusPx, cur)
                                drawCircle(ringColor, brushRadiusPx, cur, style = Stroke(width = 2.5f))
                            }
                        }
                    }
                }

                // Bottom toolbar with timeline anchors + preview + brush controls
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = Color(0xFF1B201D),
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Row 1: ▶ 预览 + 首帧 / 中帧 / 尾帧 anchor buttons + 清除本帧
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Surface(
                                modifier = Modifier.clickable { isPreviewPlaying = !isPreviewPlaying },
                                shape = RoundedCornerShape(50),
                                color = if (isPreviewPlaying) Color(0xFF478A5B) else Color(0xFF2D3530),
                                border = BorderStroke(1.dp, Color(0xFF5FA374).copy(alpha = 0.6f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewPlaying) LeonIcons.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "预览动图",
                                        tint = Color.White,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = if (isPreviewPlaying) "暂停" else "预览",
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            AnchorPill(
                                label = "首帧",
                                selected = currentFrame == anchorStart,
                                hasKeyframe = keyframeDeltas.containsKey(anchorStart),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    isPreviewPlaying = false
                                    currentFrame = anchorStart
                                },
                            )
                            AnchorPill(
                                label = "中帧",
                                selected = currentFrame == anchorMid,
                                hasKeyframe = keyframeDeltas.containsKey(anchorMid),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    isPreviewPlaying = false
                                    currentFrame = anchorMid
                                },
                            )
                            AnchorPill(
                                label = "尾帧",
                                selected = currentFrame == anchorEnd,
                                hasKeyframe = keyframeDeltas.containsKey(anchorEnd),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    isPreviewPlaying = false
                                    currentFrame = anchorEnd
                                },
                            )

                            if (keyframeDeltas.containsKey(currentFrame)) {
                                Text(
                                    text = "清本帧",
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .clickable {
                                            val prev = keyframeDeltas.remove(currentFrame)
                                            if (prev != null) {
                                                if (undoHistory.size >= 20) undoHistory.removeAt(0)
                                                undoHistory.add(DynamicUndoEntry(currentFrame, prev))
                                                keyframeVersion += 1
                                                strokeVersion += 1
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    color = Color(0xFFE58A8A),
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        // Row 2: Scrubbable frame timeline slider + green keyframe markers
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                Slider(
                                    value = currentFrame.toFloat(),
                                    onValueChange = { v ->
                                        isPreviewPlaying = false
                                        currentFrame = v.roundToInt().coerceIn(0, frameCount - 1)
                                    },
                                    valueRange = 0f..(frameCount - 1).coerceAtLeast(1).toFloat(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(26.dp),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color(0xFF5FA374),
                                        inactiveTrackColor = Color(0xFF39423D),
                                    ),
                                )
                                // Keyframe indicator ticks along slider
                                if (keyframeDeltas.isNotEmpty() && frameCount > 1) {
                                    Canvas(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 10.dp),
                                    ) {
                                        for (kf in keyframeDeltas.keys) {
                                            val x = (kf.toFloat() / (frameCount - 1).toFloat()) * size.width
                                            drawCircle(
                                                color = Color(0xFF7CE09B),
                                                radius = 3.5f,
                                                center = Offset(x, size.height * 0.5f),
                                            )
                                        }
                                    }
                                }
                            }
                            Text(
                                text = "${currentFrame + 1}/$frameCount",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color(0xFFC5CFC8),
                                modifier = Modifier.width(42.dp),
                            )
                        }

                        // Compact zoom + brush sliders
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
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
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                DarkSliderRow(
                                    label = "笔刷",
                                    value = brushRadiusPx,
                                    range = 12f..84f,
                                    onValueChange = { brushRadiusPx = it },
                                )
                            }
                        }

                        // 2x2 action grid
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RefineActionButton(
                                icon = LeonIcons.CleaningServices,
                                label = "擦除",
                                active = brushMode == RefineBrushMode.ERASE,
                                modifier = Modifier.weight(1f),
                                onClick = { brushMode = RefineBrushMode.ERASE },
                            )
                            RefineActionButton(
                                icon = LeonIcons.Brush,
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
                                icon = LeonIcons.Undo,
                                label = "撤销",
                                active = false,
                                enabled = undoHistory.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (undoHistory.isNotEmpty()) {
                                        isPreviewPlaying = false
                                        val entry = undoHistory.removeAt(undoHistory.lastIndex)
                                        if (entry.previousDelta == null) {
                                            keyframeDeltas.remove(entry.frameIndex)
                                        } else {
                                            keyframeDeltas[entry.frameIndex] = entry.previousDelta
                                        }
                                        currentFrame = entry.frameIndex
                                        keyframeVersion += 1
                                        strokeVersion += 1
                                    }
                                },
                            )
                            RefineActionButton(
                                icon = LeonIcons.AutoFixHigh,
                                label = "重置回自动",
                                active = false,
                                enabled = keyframeDeltas.isNotEmpty(),
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    isPreviewPlaying = false
                                    keyframeDeltas.clear()
                                    undoHistory.clear()
                                    keyframeVersion += 1
                                    strokeVersion += 1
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
private fun AnchorPill(
    label: String,
    selected: Boolean,
    hasKeyframe: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) Color(0xFF478A5B) else Color(0xFF2A312D),
        border = BorderStroke(
            1.dp,
            if (selected) Color(0xFF7CE09B) else Color(0xFF3D4741),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasKeyframe) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF7CE09B)),
                )
            }
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFFD5DFD8),
                fontSize = 11.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        }
    }
}

private fun paintStrokeOnDelta(
    delta: ByteArray,
    w: Int,
    h: Int,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    radius: Float,
    value: Byte,
) {
    val dist = hypot(x1 - x0, y1 - y0)
    val steps = max(1, ceil(dist / (radius * 0.35f).coerceAtLeast(1f)).toInt())
    val r2 = radius * radius
    for (s in 0..steps) {
        val t = s.toFloat() / steps.toFloat()
        val cx = x0 + (x1 - x0) * t
        val cy = y0 + (y1 - y0) * t
        val minX = floor(cx - radius).toInt().coerceIn(0, w - 1)
        val maxX = ceil(cx + radius).toInt().coerceIn(0, w - 1)
        val minY = floor(cy - radius).toInt().coerceIn(0, h - 1)
        val maxY = ceil(cy + radius).toInt().coerceIn(0, h - 1)
        for (y in minY..maxY) {
            val dy = y - cy
            val dy2 = dy * dy
            val row = y * w
            for (x in minX..maxX) {
                val dx = x - cx
                if (dx * dx + dy2 <= r2) {
                    delta[row + x] = value
                }
            }
        }
    }
}

private const val MAX_STATIC_UNDO_COMMANDS = 64
