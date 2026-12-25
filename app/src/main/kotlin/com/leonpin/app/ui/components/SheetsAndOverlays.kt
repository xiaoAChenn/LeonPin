package com.leonpin.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Gif
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.SlowMotionVideo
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.leonpin.app.export.ExportFormat
import com.leonpin.app.ui.ExportUiState
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.model.MAX_DYNAMIC_LAYERS
import kotlin.math.roundToInt

@Composable
fun ExportSheetDialog(
    hasAnimation: Boolean,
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
                            icon = Icons.Rounded.Image,
                            title = "高清照片 JPG",
                            subtitle = "长边 2160px · 体积小，适合发小红书/朋友圈",
                            recommended = !hasAnimation,
                            onClick = { onSelectFormat(ExportFormat.IMAGE_JPG) },
                        )
                        ExportOptionRow(
                            icon = Icons.Rounded.PhotoCamera,
                            title = "无损原图 PNG",
                            subtitle = "长边 2160px · 无压缩细节更清晰",
                            recommended = false,
                            onClick = { onSelectFormat(ExportFormat.IMAGE_PNG) },
                        )
                        ExportOptionRow(
                            icon = Icons.Rounded.Movie,
                            title = "高清实况视频 MP4",
                            subtitle = "720p · 12fps 流畅循环实况视频",
                            recommended = hasAnimation,
                            onClick = { onSelectFormat(ExportFormat.VIDEO_MP4) },
                        )
                        ExportOptionRow(
                            icon = Icons.Rounded.Gif,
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
                                imageVector = Icons.Rounded.ErrorOutline,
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
                        imageVector = Icons.Rounded.SlowMotionVideo,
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
                    TipLine("1. 人物遮挡文字：点击底部图层队列选中文字，点「下移」即可让抠图主体盖在文字前面。")
                    TipLine("2. 自由网格比例：点击「网格调整」，拖动画面上的绿色百分比胶囊或横/竖切分格子。")
                    TipLine("3. 实况与动图：支持视频与安卓实况照片，单画布最多叠加 3 个动态素材，离线导出 MP4 / GIF。")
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
