package com.leonpin.app.ui.components

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MotionPhotosOn
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.leonpin.app.media.GalleryAlbum
import com.leonpin.app.media.GalleryMediaItem
import com.leonpin.app.media.GallerySnapshot
import com.leonpin.app.media.LocalGalleryRepository
import com.leonpin.app.ui.theme.LeonPinColors
import com.leonpin.core.layout.MAX_BATCH_SLOTS

private enum class GalleryAccessLevel {
    NONE,
    PARTIAL,
    FULL,
}

private fun requiredGalleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun resolveGalleryAccess(context: Context): GalleryAccessLevel {
    fun granted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
            if (granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO)) {
                GalleryAccessLevel.FULL
            } else if (granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) {
                GalleryAccessLevel.PARTIAL
            } else {
                GalleryAccessLevel.NONE
            }
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
            if (granted(Manifest.permission.READ_MEDIA_IMAGES) || granted(Manifest.permission.READ_MEDIA_VIDEO)) {
                GalleryAccessLevel.FULL
            } else {
                GalleryAccessLevel.NONE
            }
        }
        else -> {
            if (granted(Manifest.permission.READ_EXTERNAL_STORAGE)) {
                GalleryAccessLevel.FULL
            } else {
                GalleryAccessLevel.NONE
            }
        }
    }
}

@Composable
fun LocalGallerySheet(
    repository: LocalGalleryRepository,
    allowMultiSelect: Boolean,
    maxSelection: Int = MAX_BATCH_SLOTS,
    headerHint: String,
    onConfirm: (uris: List<Uri>, keepLive: Boolean) -> Unit,
    onFallbackSystemPicker: (keepLive: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var accessLevel by remember { mutableStateOf(resolveGalleryAccess(context)) }
    var reloadNonce by remember { mutableStateOf(0) }
    var selectedBucketId by remember { mutableStateOf<String?>(null) }
    var showAlbumDropdown by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf<GallerySnapshot?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var keepLive by remember { mutableStateOf(true) }
    val selectedUris = remember { mutableStateListOf<Uri>() }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        accessLevel = resolveGalleryAccess(context)
        reloadNonce += 1
    }

    LaunchedEffect(accessLevel, selectedBucketId, reloadNonce) {
        if (accessLevel != GalleryAccessLevel.NONE) {
            isLoading = true
            snapshot = runCatching { repository.loadGallery(bucketId = selectedBucketId) }
                .getOrElse { GallerySnapshot(emptyList(), emptyList()) }
            isLoading = false
        }
    }

    val currentAlbumName = snapshot?.albums?.firstOrNull { it.bucketId == selectedBucketId }?.name ?: "全部照片"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = LeonPinColors.Backdrop,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Surface(
                        modifier = Modifier
                            .size(34.dp)
                            .clickable(onClick = onDismiss),
                        shape = CircleShape,
                        color = LeonPinColors.Surface,
                        border = BorderStroke(1.dp, LeonPinColors.Border),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭相册",
                                tint = LeonPinColors.Ink,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    // Album selector pill
                    Surface(
                        modifier = Modifier.clickable(enabled = accessLevel != GalleryAccessLevel.NONE) {
                            showAlbumDropdown = !showAlbumDropdown
                        },
                        shape = RoundedCornerShape(50),
                        color = LeonPinColors.Surface,
                        border = BorderStroke(1.dp, LeonPinColors.Border),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = currentAlbumName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LeonPinColors.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (accessLevel != GalleryAccessLevel.NONE) {
                                Icon(
                                    imageVector = if (showAlbumDropdown) {
                                        Icons.Rounded.KeyboardArrowUp
                                    } else {
                                        Icons.Rounded.KeyboardArrowDown
                                    },
                                    contentDescription = "切换相簿",
                                    tint = LeonPinColors.InkSecondary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }

                    // Fallback system picker button
                    Surface(
                        modifier = Modifier.clickable { onFallbackSystemPicker(keepLive) },
                        shape = RoundedCornerShape(50),
                        color = LeonPinColors.PrimarySoft,
                        border = BorderStroke(1.dp, LeonPinColors.Primary.copy(alpha = 0.25f)),
                    ) {
                        Text(
                            text = "系统选图",
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LeonPinColors.Primary,
                        )
                    }
                }

                // Subtle hint strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = headerHint,
                        fontSize = 11.sp,
                        color = LeonPinColors.InkSecondary,
                    )
                    if (accessLevel == GalleryAccessLevel.PARTIAL) {
                        Text(
                            text = "管理更多照片",
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { permissionLauncher.launch(requiredGalleryPermissions()) }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = LeonPinColors.Primary,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Main content
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when {
                        accessLevel == GalleryAccessLevel.NONE -> {
                            GalleryPermissionPrompt(
                                onRequestPermission = {
                                    permissionLauncher.launch(requiredGalleryPermissions())
                                },
                                onFallbackSystemPicker = { onFallbackSystemPicker(keepLive) },
                            )
                        }
                        isLoading && snapshot == null -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    color = LeonPinColors.Primary,
                                    strokeWidth = 2.5.dp,
                                )
                            }
                        }
                        else -> {
                            val items = snapshot?.items.orEmpty()
                            if (items.isEmpty()) {
                                EmptyGalleryState(
                                    onFallbackSystemPicker = { onFallbackSystemPicker(keepLive) },
                                )
                            } else {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(4),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    items(items, key = { it.id }) { mediaItem ->
                                        val selectionIndex = selectedUris.indexOf(mediaItem.uri)
                                        GalleryGridCell(
                                            item = mediaItem,
                                            repository = repository,
                                            allowMultiSelect = allowMultiSelect,
                                            selectionOrder = if (selectionIndex >= 0) selectionIndex + 1 else null,
                                            onClick = {
                                                if (!allowMultiSelect) {
                                                    onConfirm(listOf(mediaItem.uri), keepLive)
                                                } else if (selectionIndex >= 0) {
                                                    selectedUris.removeAt(selectionIndex)
                                                } else if (selectedUris.size < maxSelection) {
                                                    selectedUris.add(mediaItem.uri)
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Album selector dropdown overlay
                    androidx.compose.animation.AnimatedVisibility(
                        visible = showAlbumDropdown && !snapshot?.albums.isNullOrEmpty(),
                    ) {
                        AlbumDropdownOverlay(
                            albums = snapshot?.albums.orEmpty(),
                            selectedBucketId = selectedBucketId,
                            repository = repository,
                            onSelectAlbum = { bucketId ->
                                selectedBucketId = bucketId
                                showAlbumDropdown = false
                            },
                            onDismiss = { showAlbumDropdown = false },
                        )
                    }
                }

                // Bottom action bar for multi-select mode
                if (allowMultiSelect && accessLevel != GalleryAccessLevel.NONE) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = LeonPinColors.Surface,
                        border = BorderStroke(1.dp, LeonPinColors.Border),
                        shadowElevation = 6.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            // Keep live/dynamic toggle pill
                            Surface(
                                modifier = Modifier.clickable { keepLive = !keepLive },
                                shape = RoundedCornerShape(50),
                                color = if (keepLive) LeonPinColors.PrimarySoft else LeonPinColors.Backdrop,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (keepLive) LeonPinColors.Primary.copy(alpha = 0.45f) else LeonPinColors.Border,
                                ),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MotionPhotosOn,
                                        contentDescription = "保留实况",
                                        tint = if (keepLive) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = if (keepLive) "保留实况/动态" else "仅导静态首帧",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = if (keepLive) LeonPinColors.Primary else LeonPinColors.InkSecondary,
                                    )
                                }
                            }

                            val hasSelection = selectedUris.isNotEmpty()
                            Surface(
                                modifier = Modifier.clickable(enabled = hasSelection) {
                                    onConfirm(selectedUris.toList(), keepLive)
                                },
                                shape = RoundedCornerShape(50),
                                color = if (hasSelection) LeonPinColors.Primary else LeonPinColors.Border,
                            ) {
                                Text(
                                    text = "导入 (${selectedUris.size}/$maxSelection)",
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (hasSelection) Color.White else LeonPinColors.InkSecondary,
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
private fun GalleryGridCell(
    item: GalleryMediaItem,
    repository: LocalGalleryRepository,
    allowMultiSelect: Boolean,
    selectionOrder: Int?,
    onClick: () -> Unit,
) {
    var thumb by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(item.id) {
        thumb = repository.loadThumbnail(item)
    }

    val isSelected = selectionOrder != null
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(8.dp))
            .background(LeonPinColors.Surface)
            .then(
                if (isSelected) {
                    Modifier.border(2.5.dp, LeonPinColors.Primary, RoundedCornerShape(8.dp))
                } else {
                    Modifier
                },
            )
            .clickable(onClick = onClick),
    ) {
        val bmp = thumb
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = item.bucketName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LeonPinColors.Border.copy(alpha = 0.45f)),
            )
        }

        if (isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LeonPinColors.Primary.copy(alpha = 0.22f)),
            )
        }

        // Video badge bottom-right
        if (item.isVideo) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.62f))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "视频",
                    tint = Color.White,
                    modifier = Modifier.size(11.dp),
                )
                Text(
                    text = formatDuration(item.durationMs),
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // Numbered order badge top-right in multi-select mode
        if (allowMultiSelect) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(5.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(
                        if (isSelected) LeonPinColors.Primary else Color.Black.copy(alpha = 0.35f),
                    )
                    .border(1.5.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (selectionOrder != null) {
                    Text(
                        text = selectionOrder.toString(),
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumDropdownOverlay(
    albums: List<GalleryAlbum>,
    selectedBucketId: String?,
    repository: LocalGalleryRepository,
    onSelectAlbum: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(onClick = onDismiss),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            shape = RoundedCornerShape(18.dp),
            color = LeonPinColors.Surface,
            shadowElevation = 10.dp,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height((albums.size.coerceAtMost(7) * 64).dp),
            ) {
                items(albums, key = { it.bucketId ?: "__all__" }) { album ->
                    var cover by remember(album.coverUri) { mutableStateOf<Bitmap?>(null) }
                    LaunchedEffect(album.coverUri) {
                        val uri = album.coverUri
                        if (uri != null) {
                            cover = repository.loadAlbumCover(uri, album.coverIsVideo)
                        }
                    }

                    val selected = album.bucketId == selectedBucketId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectAlbum(album.bucketId) }
                            .background(if (selected) LeonPinColors.PrimarySoft.copy(alpha = 0.6f) else Color.Transparent)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(46.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(LeonPinColors.Backdrop),
                            contentAlignment = Alignment.Center,
                        ) {
                            val bmp = cover
                            if (bmp != null) {
                                Image(
                                    bitmap = bmp.asImageBitmap(),
                                    contentDescription = album.name,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.PhotoLibrary,
                                    contentDescription = null,
                                    tint = LeonPinColors.InkSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = album.name,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = LeonPinColors.Ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${album.count} 项",
                                fontSize = 11.sp,
                                color = LeonPinColors.InkSecondary,
                            )
                        }

                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "当前相簿",
                                tint = LeonPinColors.Primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    HorizontalDivider(color = LeonPinColors.Border.copy(alpha = 0.5f))
                }
            }
        }
    }
}

@Composable
private fun GalleryPermissionPrompt(
    onRequestPermission: () -> Unit,
    onFallbackSystemPicker: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Surface(
            modifier = Modifier.size(64.dp),
            shape = RoundedCornerShape(18.dp),
            color = LeonPinColors.PrimarySoft,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.PhotoLibrary,
                    contentDescription = null,
                    tint = LeonPinColors.Primary,
                    modifier = Modifier.size(32.dp),
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "连接本机相册",
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            color = LeonPinColors.Ink,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "授权后可直接在来拼内浏览全部手机相簿并带序号批量多选；本应用无联网权限，所有素材仅在本地处理。",
            fontSize = 13.sp,
            color = LeonPinColors.InkSecondary,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )

        Spacer(modifier = Modifier.height(22.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onRequestPermission),
            shape = RoundedCornerShape(50),
            color = LeonPinColors.Primary,
        ) {
            Text(
                text = "允许访问本机相册",
                modifier = Modifier.padding(vertical = 12.dp),
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onFallbackSystemPicker),
            shape = RoundedCornerShape(50),
            color = LeonPinColors.Surface,
            border = BorderStroke(1.dp, LeonPinColors.Border),
        ) {
            Text(
                text = "暂不授权，改用系统选图",
                modifier = Modifier.padding(vertical = 11.dp),
                color = LeonPinColors.InkSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun EmptyGalleryState(
    onFallbackSystemPicker: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = "当前相簿暂无图片或视频",
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = LeonPinColors.InkSecondary,
        )
        Spacer(modifier = Modifier.height(12.dp))
        Surface(
            modifier = Modifier.clickable(onClick = onFallbackSystemPicker),
            shape = RoundedCornerShape(50),
            color = LeonPinColors.PrimarySoft,
        ) {
            Text(
                text = "改用系统选择器",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = LeonPinColors.Primary,
            )
        }
    }
}

private fun formatDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "$min:${sec.toString().padStart(2, '0')}"
}
