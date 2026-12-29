package com.leonpin.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leonpin.app.ui.EditorViewModel
import com.leonpin.app.ui.theme.LeonIcons
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.model.AsciiStyle
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.FalseColorPreset
import com.leonpin.core.model.PhotoCardLayer
import com.leonpin.core.model.PhotoCardStyle
import com.leonpin.core.model.PhotoFillLayout
import com.leonpin.core.model.SplitAxis
import com.leonpin.core.model.StickerBorderStyle
import com.leonpin.core.model.StickerEffectType
import com.leonpin.core.model.TemplatePreset
import com.leonpin.core.model.TextAlignMode
import com.leonpin.core.model.TextFillMode
import com.leonpin.core.model.TextFontStyle
import com.leonpin.core.model.TextLayer
import com.leonpin.core.model.TextMotionEffect
import com.leonpin.core.model.TextPathMode
import com.leonpin.core.model.TextVisualStyle
import com.leonpin.core.text.ColorHarmony
import kotlin.math.roundToInt

private val CURATED_TEXT_COLORS = listOf(
    0xFF1E2621L,
    0xFFFDFDFBL,
    0xFF2E523DL,
    0xFFC2593FL,
    0xFFD49A3AL,
    0xFF3E6585L,
    0xFFC97B84L,
    0xFF6B5B8CL,
    0xFF4F5D54L,
    0xFFE8C547L,
)

private val CURATED_BG_COLORS = listOf(
    0xFFFDFDFBL,
    0xFF2E523DL,
    0xFFDCE5DAL,
    0xFF1E2621L,
    0xFFF3E2B8L,
    0xFFF2D7D3L,
    0xFFD7E4EFL,
)

private val CURATED_BORDER_COLORS = listOf(
    0xFFFFFFFFL,
    0xFFF5F1E6L,
    0xFF2E523DL,
    0xFF1E2621L,
    0xFFE8C547L,
    0xFFD88474L,
)

@Composable
private fun SubEditorCard(
    title: String,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = LeonPinColors.Surface,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, LeonPinColors.Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Surface(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable(onClick = onCancel),
                    shape = CircleShape,
                    color = LeonPinColors.Backdrop,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "取消",
                            tint = LeonPinColors.InkSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LeonPinColors.Ink,
                )

                Surface(
                    modifier = Modifier
                        .size(32.dp)
                        .clickable(onClick = onConfirm),
                    shape = CircleShape,
                    color = LeonPinColors.Primary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "完成",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            HorizontalDivider(color = LeonPinColors.Border.copy(alpha = 0.7f))
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun GridAdjustSubEditor(state: EditorViewModel) {
    SubEditorCard(
        title = "网格调整 · 拖拽画布比例胶囊",
        onCancel = { state.cancelSubEditor() },
        onConfirm = { state.confirmSubEditor() },
    ) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(TemplatePreset.entries) { preset ->
                TemplatePresetChip(
                    preset = preset,
                    selected = state.doc.template == preset,
                    onClick = { state.selectTemplate(preset) },
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GridActionPill(
                icon = LeonIcons.ViewAgenda,
                label = "横切",
                modifier = Modifier.weight(1f),
                onClick = { state.splitSelectedSlot(SplitAxis.HORIZONTAL) },
            )
            GridActionPill(
                icon = LeonIcons.ViewColumn,
                label = "竖切",
                modifier = Modifier.weight(1f),
                onClick = { state.splitSelectedSlot(SplitAxis.VERTICAL) },
            )
            GridActionPill(
                icon = LeonIcons.DeleteOutline,
                label = "删除格",
                tint = LeonPinColors.Danger,
                modifier = Modifier.weight(1f),
                onClick = { state.removeSelectedSlot() },
            )
            GridActionPill(
                icon = Icons.Rounded.Refresh,
                label = "重置",
                modifier = Modifier.weight(1f),
                onClick = { state.resetGridLayout() },
            )
        }
    }
}

@Composable
private fun GridActionPill(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    tint: Color = LeonPinColors.Primary,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .height(40.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = LeonPinColors.SurfacePure,
        border = BorderStroke(1.dp, LeonPinColors.Border),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = tint,
            )
        }
    }
}

private enum class TextEditorTab(val label: String) {
    FONT("字体"),
    LAYOUT("排版"),
    COLOR("颜色"),
    BG("背景"),
    EFFECT("效果"),
}

private enum class TextEffectSubTab(val label: String) {
    STYLE("样式"),
    MOTION("动效"),
}

@Composable
fun TextSubEditor(
    state: EditorViewModel,
    onRequestEyedropper: () -> Unit,
    onRequestTextFillPhotos: () -> Unit,
) {
    val layer = state.selectedLayer() as? TextLayer ?: run {
        state.confirmSubEditor()
        return
    }
    var activeTab by remember { mutableStateOf(TextEditorTab.FONT) }
    var effectSubTab by remember { mutableStateOf(TextEffectSubTab.STYLE) }

    SubEditorCard(
        title = "编辑文字",
        onCancel = { state.cancelSubEditor() },
        onConfirm = { state.confirmSubEditor() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = layer.text,
                onValueChange = { text ->
                    state.updateLayerLive(layer.id) { (it as TextLayer).copy(text = text.take(60)) }
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("输入文案内容...", fontSize = 13.sp) },
                maxLines = 2,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = LeonPinColors.Primary,
                    unfocusedBorderColor = LeonPinColors.Border,
                    focusedContainerColor = LeonPinColors.SurfacePure,
                    unfocusedContainerColor = LeonPinColors.SurfacePure,
                ),
            )

            // Sub-tab selector
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TextEditorTab.entries.forEach { tab ->
                    val selected = activeTab == tab
                    PillOption(
                        label = tab.label,
                        selected = selected,
                        onClick = { activeTab = tab },
                    )
                }
            }

            when (activeTab) {
                TextEditorTab.FONT -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextFontStyle.entries.forEach { style ->
                            PillOption(
                                label = style.label,
                                selected = layer.fontStyle == style,
                                onClick = {
                                    state.updateLayerLive(layer.id) { (it as TextLayer).copy(fontStyle = style) }
                                },
                            )
                        }
                    }
                    CompactSliderRow(
                        label = "字号",
                        valueText = "${layer.fontSizeSp.roundToInt()}",
                        value = layer.fontSizeSp,
                        valueRange = 16f..96f,
                        onValueChange = { v ->
                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(fontSizeSp = v) }
                        },
                    )
                    CompactSliderRow(
                        label = "字距",
                        valueText = "${(layer.letterSpacingRatio * 100f).roundToInt()}",
                        value = layer.letterSpacingRatio,
                        valueRange = 0f..0.35f,
                        onValueChange = { v ->
                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(letterSpacingRatio = v) }
                        },
                    )
                }

                TextEditorTab.LAYOUT -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TextPathMode.entries.forEach { mode ->
                            PillOption(
                                label = mode.label,
                                selected = layer.pathMode == mode,
                                onClick = {
                                    state.updateLayerLive(layer.id) { (it as TextLayer).copy(pathMode = mode) }
                                    if (mode == TextPathMode.FREEHAND_PATH) {
                                        state.startFreehandPathDraw()
                                    } else {
                                        state.stopFreehandPathDraw()
                                    }
                                },
                            )
                        }
                    }

                    when (layer.pathMode) {
                        TextPathMode.STRAIGHT -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextAlignMode.entries.forEach { align ->
                                    PillOption(
                                        label = align.label,
                                        selected = layer.align == align,
                                        onClick = {
                                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(align = align) }
                                        },
                                    )
                                }
                            }
                        }
                        TextPathMode.CIRCULAR_ARC -> {
                            CompactSliderRow(
                                label = "弧度",
                                valueText = "${layer.arcSweepDeg.roundToInt()}°",
                                value = layer.arcSweepDeg,
                                valueRange = 60f..355f,
                                onValueChange = { v ->
                                    state.updateLayerLive(layer.id) { (it as TextLayer).copy(arcSweepDeg = v) }
                                },
                            )
                            CompactSliderRow(
                                label = "半径",
                                valueText = "${(layer.arcRadiusRatio * 100f).roundToInt()}%",
                                value = layer.arcRadiusRatio,
                                valueRange = 0.14f..0.44f,
                                onValueChange = { v ->
                                    state.updateLayerLive(layer.id) { (it as TextLayer).copy(arcRadiusRatio = v) }
                                },
                            )
                        }
                        TextPathMode.FREEHAND_PATH -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PillOption(
                                    label = if (state.isFreehandDrawingActive) "正在手绘轨迹..." else "开始手绘轨迹",
                                    selected = state.isFreehandDrawingActive,
                                    onClick = {
                                        if (state.isFreehandDrawingActive) {
                                            state.stopFreehandPathDraw()
                                        } else {
                                            state.startFreehandPathDraw()
                                        }
                                    },
                                )
                                if (layer.freehandPoints.isNotEmpty()) {
                                    PillOption(
                                        label = "清空轨迹",
                                        selected = false,
                                        onClick = { state.clearFreehandPath() },
                                    )
                                }
                            }
                        }
                        else -> Unit
                    }
                }

                TextEditorTab.COLOR -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextFillMode.entries.forEach { mode ->
                                PillOption(
                                    label = mode.label,
                                    selected = layer.fillMode == mode,
                                    onClick = {
                                        state.updateLayerLive(layer.id) { (it as TextLayer).copy(fillMode = mode) }
                                    },
                                )
                            }
                        }
                        if (layer.fillMode == TextFillMode.SOLID) {
                            PillOption(
                                label = if (state.isEyedropperActive) "吸管中" else "吸管取色",
                                selected = state.isEyedropperActive,
                                onClick = {
                                    if (state.isEyedropperActive) state.stopEyedropper() else onRequestEyedropper()
                                },
                            )
                        }
                    }

                    when (layer.fillMode) {
                        TextFillMode.SOLID -> {
                            val harmony = state.eyedropperPalette
                            if (harmony != null) {
                                val labels = listOf("精准", "柔和", "深邃", "撞色")
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    harmony.allColors().forEachIndexed { idx, argb ->
                                        val selected = layer.textColorArgb == argb
                                        Surface(
                                            modifier = Modifier.clickable {
                                                state.updateLayerLive(layer.id) { (it as TextLayer).copy(textColorArgb = argb) }
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            color = LeonPinColors.SurfacePure,
                                            border = BorderStroke(
                                                if (selected) 2.dp else 1.dp,
                                                if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                                            ),
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(16.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(argb))
                                                        .border(0.8.dp, LeonPinColors.Border, CircleShape),
                                                )
                                                Text(
                                                    text = "${labels[idx]} ${ColorHarmony.formatHex(argb)}",
                                                    fontSize = 10.sp,
                                                    color = LeonPinColors.Ink,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            ColorSwatchRow(
                                colors = CURATED_TEXT_COLORS,
                                selectedArgb = layer.textColorArgb,
                                allowNone = false,
                                onSelect = { argb ->
                                    if (argb != null) {
                                        state.updateLayerLive(layer.id) { (it as TextLayer).copy(textColorArgb = argb) }
                                    }
                                },
                            )
                        }

                        TextFillMode.GRADIENT -> {
                            ColorSwatchRow(
                                colors = CURATED_TEXT_COLORS,
                                selectedArgb = layer.textColorArgb,
                                allowNone = false,
                                onSelect = { argb ->
                                    if (argb != null) {
                                        state.updateLayerLive(layer.id) { (it as TextLayer).copy(textColorArgb = argb) }
                                    }
                                },
                            )
                            ColorSwatchRow(
                                colors = CURATED_TEXT_COLORS.reversed(),
                                selectedArgb = layer.gradientEndColorArgb,
                                allowNone = false,
                                onSelect = { argb ->
                                    if (argb != null) {
                                        state.updateLayerLive(layer.id) { (it as TextLayer).copy(gradientEndColorArgb = argb) }
                                    }
                                },
                            )
                            CompactSliderRow(
                                label = "渐变角",
                                valueText = "${layer.gradientAngleDeg.roundToInt()}°",
                                value = layer.gradientAngleDeg,
                                valueRange = 0f..360f,
                                onValueChange = { v ->
                                    state.updateLayerLive(layer.id) { (it as TextLayer).copy(gradientAngleDeg = v) }
                                },
                            )
                        }

                        TextFillMode.PHOTO_FILL -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PillOption(
                                    label = if (layer.fillPhotoAssetIds.isEmpty()) "选图填入文字(1~36)" else "重选(${layer.fillPhotoAssetIds.size}/36)",
                                    selected = true,
                                    onClick = onRequestTextFillPhotos,
                                )
                                PhotoFillLayout.entries.forEach { fl ->
                                    PillOption(
                                        label = fl.label,
                                        selected = layer.fillPhotoLayout == fl,
                                        onClick = {
                                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(fillPhotoLayout = fl) }
                                        },
                                    )
                                }
                                if (layer.fillPhotoAssetIds.size > 1) {
                                    PillOption(
                                        label = "洗牌",
                                        selected = false,
                                        onClick = {
                                            state.updateLayerLive(layer.id) {
                                                val cur = it as TextLayer
                                                cur.copy(fillPhotoSeed = cur.fillPhotoSeed + 1)
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                TextEditorTab.BG -> {
                    ColorSwatchRow(
                        colors = CURATED_BG_COLORS,
                        selectedArgb = layer.bgColorArgb,
                        allowNone = true,
                        onSelect = { argb ->
                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(bgColorArgb = argb) }
                        },
                    )
                }

                TextEditorTab.EFFECT -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextEffectSubTab.entries.forEach { sub ->
                            PillOption(
                                label = sub.label,
                                selected = effectSubTab == sub,
                                onClick = { effectSubTab = sub },
                            )
                        }
                    }

                    when (effectSubTab) {
                        TextEffectSubTab.STYLE -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TextVisualStyle.entries.forEach { style ->
                                    PillOption(
                                        label = style.label,
                                        selected = layer.visualStyle == style,
                                        onClick = {
                                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(visualStyle = style) }
                                        },
                                    )
                                }
                            }
                            if (layer.visualStyle != TextVisualStyle.NONE) {
                                CompactSliderRow(
                                    label = "样式强度",
                                    valueText = "${(layer.visualStyleIntensity * 100f).roundToInt()}%",
                                    value = layer.visualStyleIntensity,
                                    valueRange = 0.1f..1.0f,
                                    onValueChange = { v ->
                                        state.updateLayerLive(layer.id) { (it as TextLayer).copy(visualStyleIntensity = v) }
                                    },
                                )
                            }
                        }

                        TextEffectSubTab.MOTION -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                TextMotionEffect.entries.forEach { effect ->
                                    PillOption(
                                        label = effect.label,
                                        selected = layer.motionEffect == effect,
                                        onClick = {
                                            state.updateLayerLive(layer.id) { (it as TextLayer).copy(motionEffect = effect) }
                                        },
                                    )
                                }
                            }
                            if (layer.motionEffect != TextMotionEffect.NONE) {
                                CompactSliderRow(
                                    label = "动效强度",
                                    valueText = "${(layer.motionIntensity * 100f).roundToInt()}%",
                                    value = layer.motionIntensity,
                                    valueRange = 0.1f..1.0f,
                                    onValueChange = { v ->
                                        state.updateLayerLive(layer.id) { (it as TextLayer).copy(motionIntensity = v) }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class StickerEditorTab(val label: String) {
    BORDER("描边"),
    EFFECT("特效"),
}

@Composable
fun StickerSubEditor(
    state: EditorViewModel,
    onOpenRefine: (String) -> Unit,
) {
    val layer = state.selectedLayer() as? CutoutStickerLayer ?: run {
        state.confirmSubEditor()
        return
    }
    var activeTab by remember { mutableStateOf(StickerEditorTab.BORDER) }

    SubEditorCard(
        title = "编辑抠图贴纸",
        onCancel = { state.cancelSubEditor() },
        onConfirm = { state.confirmSubEditor() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StickerEditorTab.entries.forEach { tab ->
                        PillOption(
                            label = tab.label,
                            selected = activeTab == tab,
                            onClick = { activeTab = tab },
                        )
                    }
                }
                Surface(
                    modifier = Modifier.clickable {
                        state.confirmSubEditor()
                        onOpenRefine(layer.id)
                    },
                    shape = RoundedCornerShape(50),
                    color = LeonPinColors.PrimarySoft,
                    border = BorderStroke(1.dp, LeonPinColors.Primary.copy(alpha = 0.35f)),
                ) {
                    Text(
                        text = if (layer.isDynamic) "动态精修" else "精修主体",
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LeonPinColors.Primary,
                    )
                }
            }

            if (layer.isDynamic && layer.frameCount > 1) {
                CompactSliderRow(
                    label = "封面帧",
                    valueText = "${layer.coverFrameIndex + 1}/${layer.frameCount}",
                    value = layer.coverFrameIndex.coerceIn(0, layer.frameCount - 1).toFloat(),
                    valueRange = 0f..(layer.frameCount - 1).toFloat(),
                    onValueChange = { v ->
                        state.setLayerCoverFrameLive(layer.id, v.roundToInt())
                    },
                )
            }

            when (activeTab) {
                StickerEditorTab.BORDER -> {
                    val curBorderStyle = layer.effectiveBorderStyle()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            StickerBorderStyle.entries.forEach { bs ->
                                PillOption(
                                    label = bs.label,
                                    selected = curBorderStyle == bs,
                                    onClick = {
                                        state.updateLayerLive(layer.id) {
                                            (it as CutoutStickerLayer).copy(
                                                borderEnabled = bs != StickerBorderStyle.NONE,
                                                borderStyle = bs,
                                            )
                                        }
                                    },
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("投影", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = LeonPinColors.Ink)
                            Switch(
                                checked = layer.shadowEnabled,
                                onCheckedChange = { checked ->
                                    state.updateLayerLive(layer.id) {
                                        (it as CutoutStickerLayer).copy(shadowEnabled = checked)
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = LeonPinColors.Primary,
                                ),
                            )
                        }
                    }

                    if (curBorderStyle != StickerBorderStyle.NONE) {
                        CompactSliderRow(
                            label = "描边宽度",
                            valueText = "${(layer.borderWidthRatio * 1000f).roundToInt()}",
                            value = layer.borderWidthRatio,
                            valueRange = 0.01f..0.09f,
                            onValueChange = { v ->
                                state.updateLayerLive(layer.id) {
                                    (it as CutoutStickerLayer).copy(borderWidthRatio = v)
                                }
                            },
                        )
                        if (curBorderStyle == StickerBorderStyle.WHITE) {
                            ColorSwatchRow(
                                colors = CURATED_BORDER_COLORS,
                                selectedArgb = layer.borderColorArgb,
                                allowNone = false,
                                onSelect = { argb ->
                                    if (argb != null) {
                                        state.updateLayerLive(layer.id) {
                                            (it as CutoutStickerLayer).copy(borderColorArgb = argb)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }

                StickerEditorTab.EFFECT -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StickerEffectType.entries.forEach { effect ->
                            PillOption(
                                label = effect.label,
                                selected = layer.effect == effect,
                                onClick = {
                                    state.updateLayerLive(layer.id) {
                                        (it as CutoutStickerLayer).copy(effect = effect)
                                    }
                                },
                            )
                        }
                    }

                    if (layer.effect == StickerEffectType.ASCII) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                AsciiStyle.entries.forEach { st ->
                                    PillOption(
                                        label = st.label,
                                        selected = layer.asciiStyle == st,
                                        onClick = {
                                            state.updateLayerLive(layer.id) {
                                                (it as CutoutStickerLayer).copy(asciiStyle = st)
                                            }
                                        },
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            PillOption(
                                label = "反相",
                                selected = layer.asciiInvert,
                                onClick = {
                                    state.updateLayerLive(layer.id) {
                                        val cur = it as CutoutStickerLayer
                                        cur.copy(asciiInvert = !cur.asciiInvert)
                                    }
                                },
                            )
                        }
                        CompactSliderRow(
                            label = "字符密度",
                            valueText = "${(layer.asciiDensity * 100f).roundToInt()}%",
                            value = layer.asciiDensity,
                            valueRange = 0.1f..1.0f,
                            onValueChange = { v ->
                                state.updateLayerLive(layer.id) {
                                    (it as CutoutStickerLayer).copy(asciiDensity = v)
                                }
                            },
                        )
                        ColorSwatchRow(
                            colors = CURATED_BORDER_COLORS,
                            selectedArgb = layer.asciiTintArgb,
                            allowNone = true,
                            onSelect = { argb ->
                                state.updateLayerLive(layer.id) {
                                    (it as CutoutStickerLayer).copy(asciiTintArgb = argb)
                                }
                            },
                        )
                    } else if (layer.effect == StickerEffectType.FALSE_COLOR) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FalseColorPreset.entries.forEach { preset ->
                                PillOption(
                                    label = preset.label,
                                    selected = layer.falseColorPreset == preset,
                                    onClick = {
                                        state.updateLayerLive(layer.id) {
                                            (it as CutoutStickerLayer).copy(falseColorPreset = preset)
                                        }
                                    },
                                )
                            }
                        }
                        CompactSliderRow(
                            label = "伪彩强度",
                            valueText = "${(layer.effectIntensity * 100f).roundToInt()}%",
                            value = layer.effectIntensity,
                            valueRange = 0.1f..1.0f,
                            onValueChange = { v ->
                                state.updateLayerLive(layer.id) {
                                    (it as CutoutStickerLayer).copy(effectIntensity = v)
                                }
                            },
                        )
                    } else if (layer.effect != StickerEffectType.NONE) {
                        CompactSliderRow(
                            label = if (layer.effect == StickerEffectType.PIXEL_STRETCH) "拉伸长度" else "特效强度",
                            valueText = "${(layer.effectIntensity * 100f).roundToInt()}%",
                            value = layer.effectIntensity,
                            valueRange = 0.1f..1.0f,
                            onValueChange = { v ->
                                state.updateLayerLive(layer.id) {
                                    (it as CutoutStickerLayer).copy(effectIntensity = v)
                                }
                            },
                        )
                        if (layer.effect == StickerEffectType.AFTERIMAGE_SOFT ||
                            layer.effect == StickerEffectType.AFTERIMAGE_STREAK ||
                            layer.effect == StickerEffectType.PIXEL_STRETCH
                        ) {
                            CompactSliderRow(
                                label = if (layer.effect == StickerEffectType.PIXEL_STRETCH) "拉伸角度" else "拖影角度",
                                valueText = "${layer.effectAngleDeg.roundToInt()}°",
                                value = layer.effectAngleDeg,
                                valueRange = -180f..180f,
                                onValueChange = { v ->
                                    state.updateLayerLive(layer.id) {
                                        (it as CutoutStickerLayer).copy(effectAngleDeg = v)
                                    }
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
fun PhotoCardSubEditor(state: EditorViewModel) {
    val layer = state.selectedLayer() as? PhotoCardLayer ?: run {
        state.confirmSubEditor()
        return
    }

    SubEditorCard(
        title = "编辑叠加卡片",
        onCancel = { state.cancelSubEditor() },
        onConfirm = { state.confirmSubEditor() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PhotoCardStyle.entries.forEach { style ->
                        PillOption(
                            label = style.label,
                            selected = layer.style == style,
                            onClick = {
                                state.updateLayerLive(layer.id) { (it as PhotoCardLayer).copy(style = style) }
                            },
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("阴影", fontSize = 12.sp, color = LeonPinColors.Ink)
                    Switch(
                        checked = layer.shadowEnabled,
                        onCheckedChange = { checked ->
                            state.updateLayerLive(layer.id) { (it as PhotoCardLayer).copy(shadowEnabled = checked) }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = LeonPinColors.Primary,
                        ),
                    )
                }
            }

            if (layer.isDynamic && layer.frameCount > 1) {
                CompactSliderRow(
                    label = "封面帧",
                    valueText = "${layer.coverFrameIndex + 1}/${layer.frameCount}",
                    value = layer.coverFrameIndex.coerceIn(0, layer.frameCount - 1).toFloat(),
                    valueRange = 0f..(layer.frameCount - 1).toFloat(),
                    onValueChange = { v ->
                        state.setLayerCoverFrameLive(layer.id, v.roundToInt())
                    },
                )
            }

            if (layer.style == PhotoCardStyle.NOW_PLAYING) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = layer.cardTitle,
                        onValueChange = { text ->
                            state.updateLayerLive(layer.id) {
                                (it as PhotoCardLayer).copy(cardTitle = text.take(28))
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("曲目 / 标题", fontSize = 11.sp) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LeonPinColors.Primary,
                            unfocusedBorderColor = LeonPinColors.Border,
                            focusedContainerColor = LeonPinColors.SurfacePure,
                            unfocusedContainerColor = LeonPinColors.SurfacePure,
                        ),
                    )
                    OutlinedTextField(
                        value = layer.cardSubtitle,
                        onValueChange = { text ->
                            state.updateLayerLive(layer.id) {
                                (it as PhotoCardLayer).copy(cardSubtitle = text.take(28))
                            }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        label = { Text("歌手 / 副标题", fontSize = 11.sp) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LeonPinColors.Primary,
                            unfocusedBorderColor = LeonPinColors.Border,
                            focusedContainerColor = LeonPinColors.SurfacePure,
                            unfocusedContainerColor = LeonPinColors.SurfacePure,
                        ),
                    )
                }

                CompactSliderRow(
                    label = "播放进度",
                    valueText = "${(layer.progress * 100f).roundToInt()}%",
                    value = layer.progress,
                    valueRange = 0f..1f,
                    onValueChange = { v ->
                        state.updateLayerLive(layer.id) { (it as PhotoCardLayer).copy(progress = v) }
                    },
                )
            }
        }
    }
}

@Composable
private fun PillOption(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) LeonPinColors.Primary else LeonPinColors.SurfacePure,
        border = BorderStroke(1.dp, if (selected) LeonPinColors.Primary else LeonPinColors.Border),
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else LeonPinColors.Ink,
        )
    }
}

@Composable
private fun CompactSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            color = LeonPinColors.InkSecondary,
            modifier = Modifier.width(56.dp),
        )
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier
                .weight(1f)
                .height(30.dp),
            colors = SliderDefaults.colors(
                thumbColor = LeonPinColors.Primary,
                activeTrackColor = LeonPinColors.Primary,
                inactiveTrackColor = LeonPinColors.Border,
            ),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = valueText,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = LeonPinColors.Ink,
            modifier = Modifier.width(38.dp),
        )
    }
}

@Composable
private fun ColorSwatchRow(
    colors: List<Long>,
    selectedArgb: Long?,
    allowNone: Boolean,
    onSelect: (Long?) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (allowNone) {
            val isNone = selectedArgb == null
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(LeonPinColors.SurfacePure)
                    .border(
                        width = if (isNone) 2.dp else 1.dp,
                        color = if (isNone) LeonPinColors.Primary else LeonPinColors.Border,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(null) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = LeonIcons.Block,
                    contentDescription = "无背景",
                    tint = LeonPinColors.InkSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        colors.forEach { argb ->
            val selected = selectedArgb == argb
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(Color(argb))
                    .border(
                        width = if (selected) 2.5.dp else 1.dp,
                        color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                        shape = CircleShape,
                    )
                    .clickable { onSelect(argb) },
            )
        }
    }
}
