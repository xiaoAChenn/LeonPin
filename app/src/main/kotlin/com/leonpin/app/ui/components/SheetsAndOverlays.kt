package com.leonpin.app.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.leonpin.app.export.ExportFormat
import com.leonpin.app.ui.ExportUiState
import com.leonpin.app.ui.theme.LeonIcons
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.model.MAX_DYNAMIC_LAYERS
import com.leonpin.core.model.PhotoCardStyle
import kotlin.math.roundToInt

@Composable
fun ExportSheetDialog(
    hasAnimation: Boolean,
    isTransparentBackground: Boolean = false,
    exportState: ExportUiState,
    onSelectFormat: (ExportFormat) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = {
            if (exportState !is ExportUiState.Exporting) onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = LeonPinColors.Surface,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "导出作品",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = LeonPinColors.Ink,
                        )
                        Text(
                            text = if (hasAnimation) "当前画布包含动态效果，推荐导出 MP4 或 GIF" else "本地无损渲染，直接保存到系统相册",
                            fontSize = 11.sp,
                            color = LeonPinColors.InkSecondary,
                        )
                    }
                    if (exportState !is ExportUiState.Exporting) {
                        Surface(
                            modifier = Modifier
                                .size(30.dp)
                                .clickable(onClick = onDismiss),
                            shape = CircleShape,
                            color = LeonPinColors.Backdrop,
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = LeonPinColors.InkSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                when (exportState) {
                    is ExportUiState.Idle -> {
                        ExportOptionRow(
                            icon = LeonIcons.Image,
                            title = "高清照片 JPG",
                            subtitle = if (isTransparentBackground) "长边 2160px · 透明底自动铺纯白，适合小红书/朋友圈" else "长边 2160px · 体积小，适合发小红书/朋友圈",
                            recommended = !hasAnimation && !isTransparentBackground,
                            onClick = { onSelectFormat(ExportFormat.IMAGE_JPG) },
                        )
                        ExportOptionRow(
                            icon = LeonIcons.PhotoCamera,
                            title = if (isTransparentBackground) "透明背景原图 PNG" else "无损原图 PNG",
                            subtitle = if (isTransparentBackground) "长边 2160px · 保留完整透明背景通道" else "长边 2160px · 无压缩细节更清晰",
                            recommended = isTransparentBackground && !hasAnimation,
                            onClick = { onSelectFormat(ExportFormat.IMAGE_PNG) },
                        )
                        ExportOptionRow(
                            icon = LeonIcons.GridView,
                            title = "九宫格切图 (3×3)",
                            subtitle = "一键切 9 张高清 JPG 倒序入库，朋友圈顺手点选即拼整图",
                            recommended = false,
                            onClick = { onSelectFormat(ExportFormat.GRID_NINE_JPG) },
                        )
                        ExportOptionRow(
                            icon = LeonIcons.Movie,
                            title = "高清实况视频 MP4",
                            subtitle = "720p · 12fps 流畅循环实况视频",
                            recommended = hasAnimation,
                            onClick = { onSelectFormat(ExportFormat.VIDEO_MP4) },
                        )
                        ExportOptionRow(
                            icon = LeonIcons.Gif,
                            title = "动态图 GIF",
                            subtitle = "480px · 离线编码无限循环动图",
                            recommended = false,
                            onClick = { onSelectFormat(ExportFormat.ANIMATED_GIF) },
                        )
                    }

                    is ExportUiState.Exporting -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = "正在生成 ${exportState.format.label} · ${(exportState.progress * 100f).roundToInt()}%",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LeonPinColors.Primary,
                            )
                            LinearProgressIndicator(
                                progress = { exportState.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(8.dp)
                                    .clip(RoundedCornerShape(50)),
                                color = LeonPinColors.Primary,
                                trackColor = LeonPinColors.PrimarySoft,
                            )
                            Text(
                                text = "全程本地渲染，请稍候片刻...",
                                fontSize = 11.sp,
                                color = LeonPinColors.InkSecondary,
                            )
                        }
                    }

                    is ExportUiState.Success -> {
                        val folder = if (exportState.result.format == ExportFormat.VIDEO_MP4) {
                            "Movies/LeonPin"
                        } else {
                            "Pictures/LeonPin"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(LeonPinColors.PrimarySoft.copy(alpha = 0.65f))
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "导出成功",
                                tint = LeonPinColors.Primary,
                                modifier = Modifier.size(34.dp),
                            )
                            Text(
                                text = "已保存到系统相册",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = LeonPinColors.Ink,
                            )
                            Text(
                                text = "$folder/${exportState.result.displayName}",
                                fontSize = 11.sp,
                                color = LeonPinColors.InkSecondary,
                            )
                        }
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(containerColor = LeonPinColors.Primary),
                        ) {
                            Text("完成", fontWeight = FontWeight.SemiBold)
                        }
                    }

                    is ExportUiState.Error -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(LeonPinColors.DangerSoft)
                                .padding(16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = LeonIcons.ErrorOutline,
                                contentDescription = "导出失败",
                                tint = LeonPinColors.Danger,
                                modifier = Modifier.size(30.dp),
                            )
                            Text(
                                text = "导出失败",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = LeonPinColors.Danger,
                            )
                            Text(
                                text = exportState.message,
                                fontSize = 11.sp,
                                color = LeonPinColors.Ink,
                            )
                        }
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, LeonPinColors.Border),
                        ) {
                            Text("返回画布", color = LeonPinColors.Ink)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExportOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    recommended: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (recommended) LeonPinColors.PrimarySoft.copy(alpha = 0.65f) else LeonPinColors.SurfacePure,
        border = BorderStroke(
            width = if (recommended) 1.5.dp else 1.dp,
            color = if (recommended) LeonPinColors.Primary else LeonPinColors.Border,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = RoundedCornerShape(12.dp),
                color = if (recommended) LeonPinColors.Primary else LeonPinColors.Backdrop,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = if (recommended) Color.White else LeonPinColors.Primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = LeonPinColors.Ink,
                    )
                    if (recommended) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = LeonPinColors.Primary,
                        ) {
                            Text(
                                text = "推荐",
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                            )
                        }
                    }
                }
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = LeonPinColors.InkSecondary,
                )
            }
        }
    }
}

@Composable
fun MotionChoiceDialog(
    currentDynamicCount: Int,
    onChooseDynamic: () -> Unit,
    onChooseStatic: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = LeonPinColors.Surface,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = LeonIcons.SlowMotionVideo,
                        contentDescription = null,
                        tint = LeonPinColors.Primary,
                        modifier = Modifier.size(22.dp),
                    )
                    Text(
                        text = "检测到动态 / 实况素材",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = LeonPinColors.Ink,
                    )
                }
                Text(
                    text = "可以选择保留 3 秒动态画面（当前已用 $currentDynamicCount / $MAX_DYNAMIC_LAYERS 个动态席位），或仅提取高清静态首帧。",
                    fontSize = 12.sp,
                    color = LeonPinColors.InkSecondary,
                    lineHeight = 18.sp,
                )
                Button(
                    onClick = onChooseDynamic,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = LeonPinColors.Primary),
                ) {
                    Text("作为动态导入（3秒 · 12fps）", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onChooseStatic,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, LeonPinColors.Border),
                ) {
                    Text("仅用静态首帧", color = LeonPinColors.Ink)
                }
            }
        }
    }
}

@Composable
fun InfoDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = LeonPinColors.Surface,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        modifier = Modifier.size(32.dp),
                        shape = CircleShape,
                        color = LeonPinColors.PrimarySoft,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = null,
                                tint = LeonPinColors.Primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "来拼 · LeonPin",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = LeonPinColors.Ink,
                        )
                        Text(
                            text = "100% 本地离线抠图拼图，不上传素材",
                            fontSize = 11.sp,
                            color = LeonPinColors.Primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(LeonPinColors.Backdrop)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    TipLine("1. 拼图格手势：单指按住拖格互换位置，拖到画布顶部红色区删图；双指按住可缩放平移格内构图。")
                    TipLine("2. 精修与遮挡：点抠图贴纸左上角铅笔 ✎ 可手动擦除/恢复边缘；在底栏点「下移」可做人物遮挡文字。")
                    TipLine("3. 自由网格与光影：支持网格比例拖拽、4 种原片相框、全局暗角与背景虚化、实况导出 MP4 / GIF。")
                }

                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = LeonPinColors.Primary),
                ) {
                    Text("知道了", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun TipLine(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = LeonPinColors.Ink,
        lineHeight = 16.sp,
    )
}

@Composable
fun ResetConfirmDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = LeonPinColors.Surface,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "重置画布",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = LeonPinColors.Ink,
                )
                Text(
                    text = "将清空当前画布中的所有照片、抠图贴纸与文字图层，确定重置吗？",
                    fontSize = 13.sp,
                    color = LeonPinColors.InkSecondary,
                    lineHeight = 19.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, LeonPinColors.Border),
                    ) {
                        Text("取消", color = LeonPinColors.Ink)
                    }
                    Button(
                        onClick = onConfirm,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(containerColor = LeonPinColors.Danger),
                    ) {
                        Text("确认重置", fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun PhotoFramePickerDialog(
    previewBitmap: Bitmap?,
    onSelectStyle: (PhotoCardStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    val frameStyles = listOf(
        PhotoCardStyle.MINIMAL,
        PhotoCardStyle.THIN_BORDER,
        PhotoCardStyle.POLAROID,
        PhotoCardStyle.FILM,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            shape = RoundedCornerShape(24.dp),
            color = LeonPinColors.Surface,
            shadowElevation = 12.dp,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "取消",
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onDismiss)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        fontSize = 13.sp,
                        color = LeonPinColors.InkSecondary,
                    )
                    Text(
                        text = "选择原片相框风格",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = LeonPinColors.Ink,
                    )
                    Spacer(modifier = Modifier.width(42.dp))
                }

                for (rowIdx in 0..1) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        for (colIdx in 0..1) {
                            val style = frameStyles[rowIdx * 2 + colIdx]
                            PhotoFramePreviewCard(
                                style = style,
                                bitmap = previewBitmap,
                                modifier = Modifier.weight(1f),
                                onClick = { onSelectStyle(style) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoFramePreviewCard(
    style: PhotoCardStyle,
    bitmap: Bitmap?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(LeonPinColors.Backdrop)
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.88f),
            contentAlignment = Alignment.Center,
        ) {
            val frameBg = when (style) {
                PhotoCardStyle.MINIMAL -> Color.Transparent
                PhotoCardStyle.THIN_BORDER -> Color(0xFFFDFDFB)
                PhotoCardStyle.POLAROID -> Color(0xFFFAF9F4)
                PhotoCardStyle.FILM -> Color(0xFF171A18)
                PhotoCardStyle.NOW_PLAYING -> Color(0xFFF5F7F3)
            }
            val startEndPad = when (style) {
                PhotoCardStyle.MINIMAL -> 0.dp
                PhotoCardStyle.THIN_BORDER -> 6.dp
                PhotoCardStyle.POLAROID -> 7.dp
                PhotoCardStyle.FILM -> 12.dp
                PhotoCardStyle.NOW_PLAYING -> 8.dp
            }
            val topPad = when (style) {
                PhotoCardStyle.MINIMAL -> 0.dp
                PhotoCardStyle.THIN_BORDER -> 6.dp
                PhotoCardStyle.POLAROID -> 7.dp
                PhotoCardStyle.FILM -> 7.dp
                PhotoCardStyle.NOW_PLAYING -> 8.dp
            }
            val bottomPad = when (style) {
                PhotoCardStyle.MINIMAL -> 0.dp
                PhotoCardStyle.THIN_BORDER -> 6.dp
                PhotoCardStyle.POLAROID -> 24.dp
                PhotoCardStyle.FILM -> 12.dp
                PhotoCardStyle.NOW_PLAYING -> 22.dp
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(if (style == PhotoCardStyle.MINIMAL) 8.dp else 4.dp))
                    .background(frameBg)
                    .then(
                        if (style == PhotoCardStyle.THIN_BORDER || style == PhotoCardStyle.POLAROID) {
                            Modifier.border(1.dp, LeonPinColors.Border, RoundedCornerShape(4.dp))
                        } else {
                            Modifier
                        },
                    )
                    .padding(start = startEndPad, end = startEndPad, top = topPad, bottom = bottomPad),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = style.label,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(if (style == PhotoCardStyle.MINIMAL) 8.dp else 2.dp)),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LeonPinColors.PrimarySoft),
                    )
                }
            }
        }

        Text(
            text = style.label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = LeonPinColors.Ink,
        )
    }
}

@Composable
fun BusyOverlay(
    message: String?,
    progress: Float?,
) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x331E2621)),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = LeonPinColors.Surface.copy(alpha = 0.96f),
                shadowElevation = 10.dp,
                border = BorderStroke(1.dp, LeonPinColors.Border),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.4.dp,
                            color = LeonPinColors.Primary,
                        )
                        Text(
                            text = message.orEmpty(),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LeonPinColors.Ink,
                        )
                    }
                    if (progress != null) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .width(180.dp)
                                .height(5.dp)
                                .clip(RoundedCornerShape(50)),
                            color = LeonPinColors.Primary,
                            trackColor = LeonPinColors.PrimarySoft,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ToastBanner(
    message: String?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = message != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = LeonPinColors.Ink.copy(alpha = 0.92f),
            shadowElevation = 6.dp,
        ) {
            Text(
                text = message.orEmpty(),
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
            )
        }
    }
}
