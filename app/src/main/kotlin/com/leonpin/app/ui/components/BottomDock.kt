package com.leonpin.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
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
import kotlin.math.roundToInt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.leonpin.app.media.AssetStore
import com.leonpin.app.ui.EditorViewModel
import com.leonpin.app.ui.MainTab
import com.leonpin.app.ui.PendingImportTarget
import com.leonpin.app.ui.StyleSubTab
import com.leonpin.app.ui.theme.LeonIcons
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.layout.SplitTreeLayout
import com.leonpin.core.layout.WallLayoutEngine
import com.leonpin.core.model.BackgroundPhotoFilter
import com.leonpin.core.model.CanvasAspect
import com.leonpin.core.model.CutoutStickerLayer
import com.leonpin.core.model.DiffuseMotionPreset
import com.leonpin.core.model.FalseColorPreset
import com.leonpin.core.model.LayerItem
import com.leonpin.core.model.MAX_DYNAMIC_LAYERS
import com.leonpin.core.model.PaperBackground
import com.leonpin.core.model.PhotoCardLayer
import com.leonpin.core.model.SeamStyle
import com.leonpin.core.model.TARGET_DYNAMIC_FPS
import com.leonpin.core.model.TemplatePreset
import com.leonpin.core.model.TextLayer
import com.leonpin.core.model.WallLayoutType
import com.leonpin.core.model.WallSeamStyle
import com.leonpin.core.model.WallSortMode
import com.leonpin.core.model.WatermarkStyle

@Composable
fun BottomDock(
    state: EditorViewModel,
    assetStore: AssetStore,
    onRequestMediaPick: (PendingImportTarget) -> Unit,
    onRequestBatchSlots: () -> Unit,
    onRequestWallPhotos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = LeonPinColors.Surface,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, LeonPinColors.Border),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 12.dp, bottom = 10.dp),
        ) {
            when (state.mainTab) {
                MainTab.COLLAGE -> CollageTabContent(
                    state = state,
                    assetStore = assetStore,
                    onRequestMediaPick = onRequestMediaPick,
                    onRequestBatchSlots = onRequestBatchSlots,
                    onRequestWallPhotos = onRequestWallPhotos,
                )
                MainTab.STYLE -> StyleTabContent(state = state)
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(color = LeonPinColors.Border.copy(alpha = 0.7f))
            Spacer(modifier = Modifier.height(8.dp))

            // Bottom Pinple-style two-tab switcher: 拼图 / 风格
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MainTab.entries.forEach { tab ->
                    val selected = state.mainTab == tab
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .clickable {
                                state.mainTab = tab
                                state.showAddLayerMenu = false
                            },
                        shape = RoundedCornerShape(50),
                        color = if (selected) LeonPinColors.Primary else LeonPinColors.Backdrop,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = tab.label,
                                color = if (selected) Color.White else LeonPinColors.InkSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollageTabContent(
    state: EditorViewModel,
    assetStore: AssetStore,
    onRequestMediaPick: (PendingImportTarget) -> Unit,
    onRequestBatchSlots: () -> Unit,
    onRequestWallPhotos: () -> Unit,
) {
    val doc = state.doc

    // Row 1: 自由拼图墙 + 9 template miniatures + 批量选图 + 网格调整 buttons
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(end = 8.dp),
        ) {
            item(key = "freeform_wall") {
                FreeformWallChip(
                    selected = doc.wallMode.enabled,
                    count = doc.wallMode.items.size,
                    onClick = {
                        if (doc.wallMode.enabled && doc.wallMode.items.isEmpty()) {
                            onRequestWallPhotos()
                        } else if (!doc.wallMode.enabled) {
                            state.enterWallMode()
                            if (doc.wallMode.items.isEmpty()) {
                                onRequestWallPhotos()
                            }
                        }
                    },
                )
            }
            items(TemplatePreset.entries) { preset ->
                TemplatePresetChip(
                    preset = preset,
                    selected = !doc.wallMode.enabled && doc.template == preset,
                    onClick = { state.selectTemplate(preset) },
                )
            }
        }

        // Batch gallery pick action button
        Surface(
            modifier = Modifier
                .size(width = 56.dp, height = 54.dp)
                .clickable(
                    onClick = if (doc.wallMode.enabled) onRequestWallPhotos else onRequestBatchSlots,
                ),
            shape = RoundedCornerShape(12.dp),
            color = LeonPinColors.Primary,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = LeonIcons.PhotoLibrary,
                    contentDescription = if (doc.wallMode.enabled) "自由选图" else "批量选图",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (doc.wallMode.enabled) "加图" else "批量选图",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Grid Adjust action button
        Surface(
            modifier = Modifier
                .size(width = 56.dp, height = 54.dp)
                .clickable { state.enterGridAdjust() },
            shape = RoundedCornerShape(12.dp),
            color = LeonPinColors.PrimarySoft,
            border = BorderStroke(1.dp, LeonPinColors.Primary.copy(alpha = 0.25f)),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = LeonIcons.Tune,
                    contentDescription = "网格调整",
                    tint = LeonPinColors.Primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "网格调整",
                    color = LeonPinColors.Primary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }

    // Freeform Wall 3-row Pinple control panel (布局 / 缝隙 / 排序 + density)
    AnimatedVisibility(visible = doc.wallMode.enabled) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(LeonPinColors.Backdrop)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "自由拼图 ${doc.wallMode.items.size}/${WallLayoutEngine.MAX_WALL_ITEMS}",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LeonPinColors.Ink,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    WallMiniPill(label = "疏 -", selected = false, onClick = { state.adjustWallDensity(-1) })
                    WallMiniPill(label = "密 +", selected = false, onClick = { state.adjustWallDensity(1) })
                    if (doc.wallMode.items.isNotEmpty()) {
                        WallMiniPill(label = "清空", selected = false, onClick = { state.clearWallPhotos() })
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("布局", fontSize = 10.sp, color = LeonPinColors.InkSecondary, modifier = Modifier.width(26.dp))
                WallLayoutType.entries.forEach { lt ->
                    WallMiniPill(
                        label = lt.label,
                        selected = doc.wallMode.layout == lt,
                        onClick = { state.setWallLayout(lt) },
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("缝隙", fontSize = 10.sp, color = LeonPinColors.InkSecondary, modifier = Modifier.width(26.dp))
                WallSeamStyle.entries.forEach { sm ->
                    WallMiniPill(
                        label = sm.label,
                        selected = doc.wallMode.seam == sm,
                        onClick = { state.setWallSeam(sm) },
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("排序", fontSize = 10.sp, color = LeonPinColors.InkSecondary, modifier = Modifier.width(26.dp))
                WallSortMode.entries.forEach { st ->
                    WallMiniPill(
                        label = st.label,
                        selected = doc.wallMode.sort == st,
                        onClick = { state.setWallSort(st) },
                    )
                }
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    // Quick-add menu strip (opens when tapping +)
    AnimatedVisibility(visible = state.showAddLayerMenu) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            QuickAddButton(
                icon = LeonIcons.AutoAwesome,
                label = "抠图主体",
                onClick = { onRequestMediaPick(PendingImportTarget.CUTOUT_STICKER) },
            )
            QuickAddButton(
                icon = LeonIcons.PhotoLibrary,
                label = "原片叠拼",
                onClick = { onRequestMediaPick(PendingImportTarget.PHOTO_CARD_RAW) },
            )
            QuickAddButton(
                icon = LeonIcons.MusicNote,
                label = "播放器卡片",
                onClick = { onRequestMediaPick(PendingImportTarget.PHOTO_CARD_PLAYER) },
            )
            QuickAddButton(
                icon = LeonIcons.Title,
                label = "添加文字",
                onClick = { state.addTextLayer() },
            )
        }
    }

    // Selected dynamic slot cover-frame scrubber
    val selectedSlotId = state.selectedSlotId
    val selectedSlotMedia = if (!doc.wallMode.enabled && selectedSlotId != null) {
        doc.slotMedia[selectedSlotId]
    } else null
    AnimatedVisibility(visible = selectedSlotMedia != null && selectedSlotMedia.isDynamic && selectedSlotMedia.frameCount > 1) {
        if (selectedSlotId != null && selectedSlotMedia != null && selectedSlotMedia.frameCount > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(LeonPinColors.Backdrop)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "封面帧",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LeonPinColors.InkSecondary,
                    modifier = Modifier.width(42.dp),
                )
                Slider(
                    value = selectedSlotMedia.coverFrameIndex.coerceIn(0, selectedSlotMedia.frameCount - 1).toFloat(),
                    onValueChange = { v -> state.setSlotCoverFrameLive(selectedSlotId, v.roundToInt()) },
                    onValueChangeFinished = { state.commitSlotCoverFrame() },
                    valueRange = 0f..(selectedSlotMedia.frameCount - 1).toFloat(),
                    modifier = Modifier
                        .weight(1f)
                        .height(26.dp),
                    colors = SliderDefaults.colors(
                        thumbColor = LeonPinColors.Primary,
                        activeTrackColor = LeonPinColors.Primary,
                        inactiveTrackColor = LeonPinColors.Border,
                    ),
                )
                Text(
                    text = "${selectedSlotMedia.coverFrameIndex + 1}/${selectedSlotMedia.frameCount}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LeonPinColors.Primary,
                    modifier = Modifier.width(38.dp),
                )
            }
        }
    }

    // Selected layer inline controls (上移 / 下移 / 编辑 / 删除)
    val selectedLayer = state.selectedLayer()
    val selectedIndex = if (selectedLayer != null) doc.layers.indexOfFirst { it.id == selectedLayer.id } else -1
    AnimatedVisibility(visible = selectedLayer != null) {
        if (selectedLayer != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(LeonPinColors.Backdrop)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "图层 ${selectedIndex + 1}/${doc.layers.size}",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LeonPinColors.InkSecondary,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                ) {
                    LayerInlineAction(
                        icon = LeonIcons.ArrowDownward,
                        label = "下移",
                        enabled = selectedIndex > 0,
                        onClick = { state.moveLayerDown(selectedLayer.id) },
                    )
                    LayerInlineAction(
                        icon = LeonIcons.ArrowUpward,
                        label = "上移",
                        enabled = selectedIndex in 0 until doc.layers.lastIndex,
                        onClick = { state.moveLayerUp(selectedLayer.id) },
                    )
                    if (selectedLayer is CutoutStickerLayer) {
                        LayerInlineAction(
                            icon = LeonIcons.Brush,
                            label = "精修",
                            enabled = true,
                            onClick = { state.openCutoutRefiner(selectedLayer.id) },
                        )
                    }
                    LayerInlineAction(
                        icon = Icons.Rounded.Edit,
                        label = if (selectedLayer is CutoutStickerLayer) "特效" else "编辑",
                        enabled = true,
                        onClick = { state.openLayerEditor(selectedLayer.id) },
                    )
                    LayerInlineAction(
                        icon = LeonIcons.DeleteOutline,
                        label = "删除",
                        enabled = true,
                        tint = LeonPinColors.Danger,
                        onClick = { state.deleteLayer(selectedLayer.id) },
                    )
                }
            }
        }
    }

    // Row 2: Layer Queue Strip (+ button + layer chips)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            modifier = Modifier
                .size(46.dp)
                .clickable { state.showAddLayerMenu = !state.showAddLayerMenu },
            shape = RoundedCornerShape(14.dp),
            color = if (state.showAddLayerMenu) LeonPinColors.Primary else LeonPinColors.PrimarySoft,
            border = BorderStroke(1.dp, LeonPinColors.Primary.copy(alpha = 0.3f)),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "添加图层",
                    tint = if (state.showAddLayerMenu) Color.White else LeonPinColors.Primary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }

        if (doc.layers.isEmpty()) {
            Text(
                text = "点 + 添抠图主体、播放器卡片或文字（支持图层遮挡）",
                fontSize = 11.sp,
                color = LeonPinColors.InkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                itemsIndexed(doc.layers, key = { _, item -> item.id }) { _, layer ->
                    LayerQueueChip(
                        layer = layer,
                        selected = layer.id == state.selectedLayerId,
                        assetStore = assetStore,
                        assetVersion = state.assetVersion,
                        onClick = {
                            if (state.selectedLayerId == layer.id) {
                                state.openLayerEditor(layer.id)
                            } else {
                                state.selectLayer(layer.id)
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun StyleTabContent(state: EditorViewModel) {
    val doc = state.doc

    // Sub-tab pills: 比例 | 接缝 | 背景 | 实况 | 水印
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StyleSubTab.entries.forEach { tab ->
            val selected = state.styleSubTab == tab
            Surface(
                modifier = Modifier.clickable { state.styleSubTab = tab },
                shape = RoundedCornerShape(50),
                color = if (selected) LeonPinColors.PrimarySoft else Color.Transparent,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (selected) LeonPinColors.Primary.copy(alpha = 0.35f) else LeonPinColors.Border,
                ),
            ) {
                Text(
                    text = tab.label,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                )
            }
        }
    }

    Spacer(modifier = Modifier.height(10.dp))

    when (state.styleSubTab) {
        StyleSubTab.ASPECT -> {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(CanvasAspect.entries) { aspect ->
                    val selected = doc.aspect == aspect
                    Surface(
                        modifier = Modifier
                            .width(62.dp)
                            .height(58.dp)
                            .clickable { state.setAspect(aspect) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                        ),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            val ratio = aspect.ratioWidth / aspect.ratioHeight
                            val boxH = if (ratio > 1.25f) (26f / ratio).coerceIn(13f, 20f).dp else 20.dp
                            val boxW = if (ratio > 1.25f) 26.dp else (20f * ratio).coerceIn(12f, 26f).dp
                            Box(
                                modifier = Modifier
                                    .size(width = boxW, height = boxH)
                                    .border(
                                        width = 1.5.dp,
                                        color = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                                        shape = RoundedCornerShape(3.dp),
                                    ),
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = aspect.label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) LeonPinColors.Primary else LeonPinColors.Ink,
                            )
                        }
                    }
                }
            }
        }

        StyleSubTab.SEAM -> {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(SeamStyle.entries) { seam ->
                    SeamStyleChip(
                        seam = seam,
                        selected = doc.seam == seam,
                        onClick = { state.setSeam(seam) },
                    )
                }
            }
        }

        StyleSubTab.BACKGROUND -> {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(PaperBackground.entries) { bg ->
                        PaperBackgroundChip(
                            bg = bg,
                            selected = doc.diffuseMotion == DiffuseMotionPreset.NONE && doc.background == bg,
                            onClick = { state.setBackground(bg) },
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "弥散动态",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = LeonPinColors.InkSecondary,
                    )
                    DiffuseMotionPreset.entries.forEach { preset ->
                        val selected = doc.diffuseMotion == preset
                        val dotColor = when (preset) {
                            DiffuseMotionPreset.NONE -> LeonPinColors.Border
                            DiffuseMotionPreset.ICE_BLUE -> Color(0xFF4B7BFF)
                            DiffuseMotionPreset.SUNSET_GLOW -> Color(0xFFFF6B4A)
                            DiffuseMotionPreset.SAGE_MIST -> Color(0xFF3E8E63)
                            DiffuseMotionPreset.LAVENDER_DREAM -> Color(0xFF9C72F5)
                            DiffuseMotionPreset.AURORA_DARK -> Color(0xFF1F2B46)
                        }
                        Surface(
                            modifier = Modifier.clickable { state.setDiffuseMotion(preset) },
                            shape = RoundedCornerShape(50),
                            color = if (selected) LeonPinColors.Primary else LeonPinColors.SurfacePure,
                            border = BorderStroke(
                                1.dp,
                                if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (preset != DiffuseMotionPreset.NONE) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(dotColor),
                                    )
                                }
                                Text(
                                    text = preset.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) Color.White else LeonPinColors.Ink,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        StyleSubTab.LIGHTING -> {
            val activeFilter = doc.effectiveBackgroundFilter()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BackgroundPhotoFilter.entries.forEach { filter ->
                        val selected = activeFilter == filter
                        Surface(
                            modifier = Modifier.clickable { state.setBackgroundFilter(filter) },
                            shape = RoundedCornerShape(50),
                            color = if (selected) LeonPinColors.Primary else LeonPinColors.SurfacePure,
                            border = BorderStroke(
                                1.dp,
                                if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                            ),
                        ) {
                            Text(
                                text = filter.label,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Color.White else LeonPinColors.Ink,
                                maxLines = 1,
                            )
                        }
                    }
                }

                if (activeFilter == BackgroundPhotoFilter.FALSE_COLOR) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("伪彩色带", fontSize = 11.sp, color = LeonPinColors.InkSecondary)
                        FalseColorPreset.entries.forEach { preset ->
                            val selected = doc.backgroundFalseColor == preset
                            Surface(
                                modifier = Modifier.clickable { state.setBackgroundFalseColor(preset) },
                                shape = RoundedCornerShape(50),
                                color = if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                                ),
                            ) {
                                Text(
                                    text = preset.label,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) LeonPinColors.Primary else LeonPinColors.Ink,
                                )
                            }
                        }
                    }
                }

                if (activeFilter != BackgroundPhotoFilter.NONE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("滤镜强度", fontSize = 12.sp, color = LeonPinColors.InkSecondary, modifier = Modifier.width(54.dp))
                        Slider(
                            value = doc.effectiveBackgroundFilterIntensity(),
                            onValueChange = { state.setBackgroundFilterIntensityLive(it) },
                            onValueChangeFinished = { state.commitLightingChanges() },
                            valueRange = 0.05f..1f,
                            modifier = Modifier.weight(1f).height(26.dp),
                            colors = SliderDefaults.colors(
                                thumbColor = LeonPinColors.Primary,
                                activeTrackColor = LeonPinColors.Primary,
                                inactiveTrackColor = LeonPinColors.Border,
                            ),
                        )
                        Text(
                            text = "${(doc.effectiveBackgroundFilterIntensity() * 100f).roundToInt()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = LeonPinColors.Ink,
                            modifier = Modifier.width(36.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("四周暗角", fontSize = 12.sp, color = LeonPinColors.InkSecondary, modifier = Modifier.width(54.dp))
                    Slider(
                        value = doc.vignetteIntensity,
                        onValueChange = { state.setVignetteIntensityLive(it) },
                        onValueChangeFinished = { state.commitLightingChanges() },
                        valueRange = 0f..1f,
                        modifier = Modifier.weight(1f).height(26.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = LeonPinColors.Primary,
                            activeTrackColor = LeonPinColors.Primary,
                            inactiveTrackColor = LeonPinColors.Border,
                        ),
                    )
                    Text(
                        text = "${(doc.vignetteIntensity * 100f).roundToInt()}%",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = LeonPinColors.Ink,
                        modifier = Modifier.width(36.dp),
                    )
                }

                if (doc.vignetteIntensity > 0f || activeFilter != BackgroundPhotoFilter.NONE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        Text(
                            text = "归零光影",
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { state.resetLighting() }
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LeonPinColors.Primary,
                        )
                    }
                }
            }
        }

        StyleSubTab.LIVE -> {
            val dynamicCount = doc.dynamicMediaCount()
            val hasAnim = doc.hasAnyAnimation()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LeonPinColors.Backdrop)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "动态素材 $dynamicCount / $MAX_DYNAMIC_LAYERS",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LeonPinColors.Ink,
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = LeonPinColors.PrimarySoft,
                        ) {
                            Text(
                                text = "${doc.dynamicDurationMs / 1000}s · ${TARGET_DYNAMIC_FPS}fps",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LeonPinColors.Primary,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (hasAnim) "支持导出高清实况 MP4 或循环 GIF" else "导入视频、实况图或添加动态文字即刻激活",
                        fontSize = 11.sp,
                        color = LeonPinColors.InkSecondary,
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))
                Surface(
                    modifier = Modifier
                        .height(34.dp)
                        .clickable(enabled = hasAnim) { state.togglePlayback() },
                    shape = RoundedCornerShape(50),
                    color = if (hasAnim) LeonPinColors.Primary else LeonPinColors.Border,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (state.isPlayingAnimation) LeonIcons.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = "播放切换",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (state.isPlayingAnimation) "暂停" else "播放",
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        StyleSubTab.WATERMARK -> {
            val wm = doc.exifWatermark
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "EXIF 相机水印栏",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LeonPinColors.Ink,
                        )
                        Text(
                            text = "${wm.coordinates} · ${wm.focalLength}",
                            fontSize = 10.sp,
                            color = LeonPinColors.InkSecondary,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Light / Dark watermark text toggle
                        val isLightInk = wm.textColorArgb == 0xFFFDFDFBL
                        Surface(
                            modifier = Modifier.clickable {
                                state.updateExifWatermark {
                                    it.copy(textColorArgb = if (isLightInk) 0xFF1E2621L else 0xFFFDFDFBL)
                                }
                            },
                            shape = RoundedCornerShape(50),
                            color = if (isLightInk) LeonPinColors.Ink else LeonPinColors.SurfacePure,
                            border = BorderStroke(1.dp, LeonPinColors.Border),
                        ) {
                            Text(
                                text = if (isLightInk) "白字" else "黑字",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                fontSize = 11.sp,
                                color = if (isLightInk) Color.White else LeonPinColors.Ink,
                            )
                        }

                        Switch(
                            checked = wm.enabled,
                            onCheckedChange = { checked ->
                                state.updateExifWatermark { it.copy(enabled = checked) }
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = LeonPinColors.Primary,
                            ),
                        )
                    }
                }

                if (wm.enabled) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        WatermarkStyle.entries.forEach { ws ->
                            val selected = wm.style == ws
                            Surface(
                                modifier = Modifier.clickable {
                                    state.updateExifWatermark { it.copy(style = ws) }
                                },
                                shape = RoundedCornerShape(50),
                                color = if (selected) LeonPinColors.Primary else LeonPinColors.SurfacePure,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                                ),
                            ) {
                                Text(
                                    text = ws.label,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) Color.White else LeonPinColors.Ink,
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = wm.customCaption.ifEmpty { wm.locationTitle },
                        onValueChange = { value ->
                            state.updateExifWatermark {
                                it.copy(
                                    locationTitle = value.take(28),
                                    customCaption = value.take(28),
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = {
                            Text(
                                text = when (wm.style) {
                                    WatermarkStyle.BOTTOM_BAR -> "底栏主标题 / 自定义文案"
                                    WatermarkStyle.FILM_STAMP -> "光戳日期 / 自定义文字"
                                    WatermarkStyle.FLOAT_TEXT -> "城市 / 地点标题"
                                },
                                fontSize = 11.sp,
                            )
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = LeonPinColors.Primary,
                            unfocusedBorderColor = LeonPinColors.Border,
                            focusedContainerColor = LeonPinColors.SurfacePure,
                            unfocusedContainerColor = LeonPinColors.SurfacePure,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FreeformWallChip(
    selected: Boolean,
    count: Int,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(width = 52.dp, height = 54.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(modifier = Modifier.size(22.dp)) {
                val c = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary
                val step = size.width / 4f
                for (r in 0..3) {
                    for (col in 0..3) {
                        val alpha = if ((r + col) % 2 == 0) 0.9f else 0.45f
                        drawRoundRect(
                            color = c.copy(alpha = alpha),
                            topLeft = Offset(col * step + 0.8f, r * step + 0.8f),
                            size = Size((step - 1.6f).coerceAtLeast(1f), (step - 1.6f).coerceAtLeast(1f)),
                            cornerRadius = CornerRadius(1.2f, 1.2f),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = if (selected && count > 0) "$count/128" else "自由",
                fontSize = 9.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun WallMiniPill(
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
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.5.dp),
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = if (selected) Color.White else LeonPinColors.Ink,
            maxLines = 1,
        )
    }
}

@Composable
fun TemplatePresetChip(
    preset: TemplatePreset,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val grid = remember(preset) { SplitTreeLayout.resolve(SplitTreeLayout.preset(preset)) }
    Surface(
        modifier = Modifier
            .size(width = 50.dp, height = 54.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(modifier = Modifier.size(24.dp)) {
                val strokeColor = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary
                val fillColor = if (selected) LeonPinColors.Primary.copy(alpha = 0.14f) else LeonPinColors.Backdrop
                val gap = 1.6f
                for (slot in grid.slots) {
                    val l = slot.rect.left * size.width + gap
                    val t = slot.rect.top * size.height + gap
                    val w = (slot.rect.width * size.width - gap * 2).coerceAtLeast(2f)
                    val h = (slot.rect.height * size.height - gap * 2).coerceAtLeast(2f)
                    drawRoundRect(
                        color = fillColor,
                        topLeft = Offset(l, t),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(2.5f, 2.5f),
                    )
                    drawRoundRect(
                        color = strokeColor,
                        topLeft = Offset(l, t),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(2.5f, 2.5f),
                        style = Stroke(width = 1.3f),
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = preset.label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SeamStyleChip(
    seam: SeamStyle,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(width = 56.dp, height = 58.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(modifier = Modifier.size(26.dp)) {
                val w = size.width
                val h = size.height
                val half = w / 2f
                val cardA = Color(0xFFC8D3C6)
                val cardB = Color(0xFFB5C4B4)
                when (seam) {
                    SeamStyle.NONE -> {
                        drawRect(cardA, Offset(1f, 2f), Size(half - 1f, h - 4f))
                        drawRect(cardB, Offset(half, 2f), Size(half - 1f, h - 4f))
                    }
                    SeamStyle.THIN_WHITE -> {
                        drawRect(Color.White, Offset.Zero, size)
                        drawRect(cardA, Offset(2f, 2f), Size(half - 3f, h - 4f))
                        drawRect(cardB, Offset(half + 1f, 2f), Size(half - 3f, h - 4f))
                    }
                    SeamStyle.WIDE_WHITE -> {
                        drawRect(Color.White, Offset.Zero, size)
                        drawRect(cardA, Offset(3.5f, 3.5f), Size(half - 5.5f, h - 7f))
                        drawRect(cardB, Offset(half + 2f, 3.5f), Size(half - 5.5f, h - 7f))
                    }
                    SeamStyle.THIN_BLACK -> {
                        drawRect(Color(0xFF1E2220), Offset.Zero, size)
                        drawRect(cardA, Offset(2f, 2f), Size(half - 3f, h - 4f))
                        drawRect(cardB, Offset(half + 1f, 2f), Size(half - 3f, h - 4f))
                    }
                    SeamStyle.WIDE_BLACK -> {
                        drawRect(Color(0xFF1E2220), Offset.Zero, size)
                        drawRect(cardA, Offset(3.5f, 3.5f), Size(half - 5.5f, h - 7f))
                        drawRect(cardB, Offset(half + 2f, 3.5f), Size(half - 5.5f, h - 7f))
                    }
                    SeamStyle.BINDER_RINGS -> {
                        drawRect(cardA, Offset(1f, 2f), Size(half - 2.5f, h - 4f))
                        drawRect(cardB, Offset(half + 1.5f, 2f), Size(half - 2.5f, h - 4f))
                        val ringColor = LeonPinColors.Ink
                        for (i in 1..3) {
                            val ry = h * (i / 4f)
                            drawLine(ringColor, Offset(half - 4f, ry), Offset(half + 4f, ry), strokeWidth = 2f)
                        }
                    }
                    SeamStyle.TORN_PAPER -> {
                        drawRect(cardA, Offset(1f, 2f), Size(half - 1.5f, h - 4f))
                        drawRect(cardB, Offset(half + 1.5f, 2f), Size(half - 2.5f, h - 4f))
                        val zigzag = Path().apply {
                            moveTo(half, 1f)
                            var y = 1f
                            var dir = 1f
                            while (y < h - 1f) {
                                y += 4f
                                lineTo(half + dir * 2.5f, y.coerceAtMost(h - 1f))
                                dir = -dir
                            }
                        }
                        drawPath(zigzag, color = Color.White, style = Stroke(width = 2.6f))
                    }
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = seam.label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PaperBackgroundChip(
    bg: PaperBackground,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(width = 58.dp, height = 58.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Canvas(
                modifier = Modifier
                    .size(26.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(0.8.dp, LeonPinColors.Border, RoundedCornerShape(6.dp)),
            ) {
                when (bg) {
                    PaperBackground.TRANSPARENT -> {
                        val cell = size.width / 4f
                        for (row in 0..3) {
                            for (col in 0..3) {
                                val light = (row + col) % 2 == 0
                                drawRect(
                                    color = if (light) Color(0xFFF6F7F5) else Color(0xFFD5DBD2),
                                    topLeft = Offset(col * cell, row * cell),
                                    size = Size(cell, cell),
                                )
                            }
                        }
                    }
                    PaperBackground.GRID_PAPER -> {
                        drawRect(color = Color(bg.colorArgb))
                        val step = size.width / 4f
                        val lineColor = Color(0x28556055)
                        for (i in 1..3) {
                            drawLine(lineColor, Offset(step * i, 0f), Offset(step * i, size.height), 1f)
                            drawLine(lineColor, Offset(0f, step * i), Offset(size.width, step * i), 1f)
                        }
                    }
                    PaperBackground.DOT_PAPER -> {
                        drawRect(color = Color(bg.colorArgb))
                        val step = size.width / 4f
                        val dotColor = Color(0x444B594F)
                        for (x in 1..3) {
                            for (y in 1..3) {
                                drawCircle(dotColor, radius = 1.2f, center = Offset(step * x, step * y))
                            }
                        }
                    }
                    else -> drawRect(color = Color(bg.colorArgb))
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = bg.label,
                fontSize = 10.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun QuickAddButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = LeonPinColors.SurfacePure,
        border = BorderStroke(1.dp, LeonPinColors.Border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = LeonPinColors.Primary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = LeonPinColors.Ink,
            )
        }
    }
}

@Composable
private fun LayerInlineAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color = LeonPinColors.Primary,
    onClick: () -> Unit,
) {
    val activeTint = if (enabled) tint else LeonPinColors.InkSecondary.copy(alpha = 0.35f)
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = activeTint,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = activeTint,
            maxLines = 1,
        )
    }
}

@Composable
private fun LayerQueueChip(
    layer: LayerItem,
    selected: Boolean,
    assetStore: AssetStore,
    assetVersion: Int,
    onClick: () -> Unit,
) {
    val layerAssetId = when (layer) {
        is CutoutStickerLayer -> layer.assetId
        is PhotoCardLayer -> layer.assetId
        is TextLayer -> null
    }
    val thumbBitmap = remember(layer.id, layerAssetId, assetVersion) {
        layerAssetId?.let { assetStore.getThumbnail(it)?.asImageBitmap() }
    }

    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) LeonPinColors.PrimarySoft else LeonPinColors.SurfacePure)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) LeonPinColors.Primary else LeonPinColors.Border,
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (thumbBitmap != null) {
            Image(
                bitmap = thumbBitmap,
                contentDescription = "图层缩略图",
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(10.dp)),
            )
        } else if (layer is TextLayer) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Aa",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = LeonPinColors.Primary,
                )
                Text(
                    text = layer.text.take(3),
                    fontSize = 8.sp,
                    color = LeonPinColors.InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        } else {
            Icon(
                imageVector = LeonIcons.GridView,
                contentDescription = "图层",
                tint = LeonPinColors.Primary,
                modifier = Modifier.size(20.dp),
            )
        }

        if (layer.isDynamic) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(LeonPinColors.Primary)
                    .padding(horizontal = 3.dp, vertical = 0.5.dp),
            ) {
                Text(
                    text = "LIVE",
                    color = Color.White,
                    fontSize = 6.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 7.sp,
                )
            }
        }
    }
}
