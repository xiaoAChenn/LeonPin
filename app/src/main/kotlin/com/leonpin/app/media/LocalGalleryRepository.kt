package com.leonpin.app.media

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

data class GalleryAlbum(
    val bucketId: String?,
    val name: String,
    val count: Int,
    val coverUri: Uri?,
    val coverIsVideo: Boolean = false,
)

data class GalleryMediaItem(
    val id: Long,
    val uri: Uri,
    val mimeType: String,
    val isVideo: Boolean,
    val durationMs: Long,
    val bucketId: String?,
    val bucketName: String,
    val dateModifiedSec: Long,
)

data class GallerySnapshot(
    val albums: List<GalleryAlbum>,
    val items: List<GalleryMediaItem>,
)

class LocalGalleryRepository(
    private val context: Context,
) {
    private val thumbCache = object : LruCache<Long, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    suspend fun loadGallery(
        bucketId: String? = null,
        maxItems: Int = 500,
    ): GallerySnapshot = withContext(Dispatchers.IO) {
        val collection = MediaStore.Files.getContentUri("external")
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.Images.Media.BUCKET_ID,
            MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
            MediaStore.Video.VideoColumns.DURATION,
        )
        val selection = "${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val selectionArgs = arrayOf(
            MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE.toString(),
            MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString(),
        )
        val sortOrder =
            "${MediaStore.MediaColumns.DATE_MODIFIED} DESC, ${MediaStore.MediaColumns.DATE_ADDED} DESC"

        val allItems = ArrayList<GalleryMediaItem>(256)
        val albumCounts = LinkedHashMap<String, MutableAlbumAcc>()

        context.contentResolver.query(
            collection,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
            val typeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
            val mimeCol = cursor.getColumnIndex(MediaStore.Files.FileColumns.MIME_TYPE)
            val dateCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
            val bucketIdCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
            val bucketNameCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            val durationCol = cursor.getColumnIndex(MediaStore.Video.VideoColumns.DURATION)

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val mediaType = cursor.getInt(typeCol)
                val isVideo = mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty() else ""
                val dateMod = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
                val bId = if (bucketIdCol >= 0) cursor.getString(bucketIdCol) ?: "default" else "default"
                val rawName = if (bucketNameCol >= 0) cursor.getString(bucketNameCol) else null
                val bName = rawName?.takeIf { it.isNotBlank() } ?: "其他相册"
                val duration = if (isVideo && durationCol >= 0) cursor.getLong(durationCol).coerceAtLeast(0L) else 0L

                val contentUri = ContentUris.withAppendedId(
                    if (isVideo) {
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    } else {
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    },
                    id,
                )

                val acc = albumCounts.getOrPut(bId) {
                    MutableAlbumAcc(
                        bucketId = bId,
                        name = bName,
                        coverUri = contentUri,
                        coverIsVideo = isVideo,
                    )
                }
                acc.count += 1

                if ((bucketId == null || bId == bucketId) && allItems.size < maxItems) {
                    allItems.add(
                        GalleryMediaItem(
                            id = id,
                            uri = contentUri,
                            mimeType = mime,
                            isVideo = isVideo,
                            durationMs = duration,
                            bucketId = bId,
                            bucketName = bName,
                            dateModifiedSec = dateMod,
                        ),
                    )
                }
            }
        }

        val totalCount = albumCounts.values.sumOf { it.count }
        val firstCover = albumCounts.values.firstOrNull()
        val albums = buildList {
            add(
                GalleryAlbum(
                    bucketId = null,
                    name = "全部照片",
                    count = totalCount,
                    coverUri = firstCover?.coverUri,
                    coverIsVideo = firstCover?.coverIsVideo ?: false,
                ),
            )
            albumCounts.values
                .sortedByDescending { it.count }
                .forEach { acc ->
                    add(
                        GalleryAlbum(
                            bucketId = acc.bucketId,
                            name = acc.name,
                            count = acc.count,
                            coverUri = acc.coverUri,
                            coverIsVideo = acc.coverIsVideo,
                        ),
                    )
                }
        }

        GallerySnapshot(albums = albums, items = allItems)
    }

    suspend fun loadThumbnail(item: GalleryMediaItem, sizePx: Int = 240): Bitmap? {
        thumbCache.get(item.id)?.let { return it }
        return withContext(Dispatchers.IO) {
            val loaded = loadThumbnailFromUri(item.uri, item.isVideo, sizePx)
            if (loaded != null) {
                thumbCache.put(item.id, loaded)
            }
            loaded
        }
    }

    suspend fun loadAlbumCover(uri: Uri, isVideo: Boolean, sizePx: Int = 140): Bitmap? =
        withContext(Dispatchers.IO) {
            loadThumbnailFromUri(uri, isVideo, sizePx)
        }

    fun clearThumbnails() {
        thumbCache.evictAll()
    }

    private fun loadThumbnailFromUri(uri: Uri, isVideo: Boolean, sizePx: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val sysThumb = runCatching {
                context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
            }.getOrNull()
            if (sysThumb != null) return sysThumb
        }

        return if (isVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        sizePx,
                        sizePx,
                    )
                } else {
                    retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }
            } catch (_: Throwable) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        } else {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                val longest = max(bounds.outWidth, bounds.outHeight)
                if (longest <= 0) return null
                var sample = 1
                while (longest / (sample * 2) >= sizePx) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }.getOrNull()
        }
    }

    private class MutableAlbumAcc(
        val bucketId: String,
        val name: String,
        val coverUri: Uri?,
        val coverIsVideo: Boolean,
        var count: Int = 0,
    )
}
