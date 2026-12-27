package com.leonpin.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.leonpin.app.cutout.CropBounds
import com.leonpin.app.cutout.OnnxCutoutEngine
import com.leonpin.core.layout.WallLayoutEngine
import com.leonpin.core.media.MotionPhotoExtractor
import com.leonpin.core.model.MAX_DYNAMIC_DURATION_MS
import com.leonpin.core.model.TARGET_DYNAMIC_FPS
import com.leonpin.core.model.WallItem
import com.leonpin.core.text.ColorHarmony
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max

data class ImportedMedia(
    val asset: LoadedAsset,
    val hasMotionPhoto: Boolean = false,
)

data class ExtractedInPlaceSubject(
    val asset: LoadedAsset,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val cropBounds: CropBounds,
)

data class WallImportResult(
    val items: List<WallItem>,
    val liveCount: Int,
    val downgradedLiveCount: Int,
)

class MediaImportService(
    private val context: Context,
    private val assetStore: AssetStore,
    private val cutoutEngine: OnnxCutoutEngine,
) {

    suspend fun probeIsDynamicOrMotionPhoto(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        if (mime.startsWith("video/")) return@withContext true
        if (mime.isNotEmpty() && !mime.startsWith("image/")) return@withContext false

        val bytes = readUriBytesLimited(uri, MAX_PROBE_BYTES) ?: return@withContext false
        MotionPhotoExtractor.detect(bytes) != null
    }

    suspend fun importSlotMedia(
        uri: Uri,
        preferDynamic: Boolean,
        allowDynamic: Boolean,
        onProgress: (Float) -> Unit = {},
    ): ImportedMedia = importInternal(
        uri = uri,
        preferDynamic = preferDynamic,
        allowDynamic = allowDynamic,
        runCutout = false,
        maxStaticDim = MAX_SLOT_STATIC_DIM,
        onProgress = onProgress,
    )

    suspend fun importCutoutSticker(
        uri: Uri,
        preferDynamic: Boolean,
        allowDynamic: Boolean,
        onProgress: (Float) -> Unit = {},
    ): ImportedMedia = importInternal(
        uri = uri,
        preferDynamic = preferDynamic,
        allowDynamic = allowDynamic,
        runCutout = true,
        maxStaticDim = MAX_CUTOUT_STATIC_DIM,
        onProgress = onProgress,
    )

    suspend fun extractInPlaceSubjectFromFrames(
        framedBitmaps: List<Bitmap>,
        onProgress: (Float) -> Unit = {},
    ): ExtractedInPlaceSubject = withContext(Dispatchers.Default) {
        require(framedBitmaps.isNotEmpty()) { "Slot has no framed bitmap." }
        val assetId = generateAssetId()
        if (framedBitmaps.size > 1) {
            val bundle = cutoutEngine.cutoutFramesWithMasks(framedBitmaps) { done, total ->
                onProgress(0.05f + 0.90f * (done.toFloat() / total.coerceAtLeast(1)))
            }
            val asset = assetStore.putDynamicCutoutWithRefineData(
                assetId = assetId,
                sourceFrames = bundle.sourceFrames,
                autoMasks320 = bundle.autoMasks320,
                croppedFrames = bundle.croppedFrames,
                exif = null,
            )
            onProgress(1f)
            ExtractedInPlaceSubject(
                asset = asset,
                sourceWidth = bundle.sourceFrames.first().width,
                sourceHeight = bundle.sourceFrames.first().height,
                cropBounds = bundle.cropBounds,
            )
        } else {
            onProgress(0.15f)
            val bundle = cutoutEngine.cutoutBitmapWithMask(framedBitmaps.first())
            onProgress(0.85f)
            val asset = assetStore.putStaticCutoutWithRefineData(
                assetId = assetId,
                source = bundle.source,
                autoMask = bundle.autoMask,
                croppedResult = bundle.croppedResult,
                exif = null,
            )
            onProgress(1f)
            ExtractedInPlaceSubject(
                asset = asset,
                sourceWidth = bundle.source.width,
                sourceHeight = bundle.source.height,
                cropBounds = bundle.cropBounds,
            )
        }
    }

    suspend fun importWallItems(
        uris: List<Uri>,
        keepLive: Boolean,
        existingLiveCount: Int = 0,
        onProgress: (Float) -> Unit = {},
    ): WallImportResult = withContext(Dispatchers.IO) {
        val chosen = uris.take(WallLayoutEngine.MAX_WALL_ITEMS)
        val out = ArrayList<WallItem>(chosen.size)
        var liveUsed = existingLiveCount
        var downgraded = 0

        chosen.forEachIndexed { idx, uri ->
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
            val isVideo = mime.startsWith("video/")
            val rawBytes = if (!isVideo && keepLive) readUriBytesLimited(uri, MAX_PROBE_BYTES) else null
            val mp4Bytes = rawBytes?.let { MotionPhotoExtractor.extractMp4(it) }
            val isDynamicCandidate = isVideo || mp4Bytes != null
            val allowLiveHere = keepLive && isDynamicCandidate && liveUsed < WallLayoutEngine.MAX_WALL_LIVE_ITEMS
            if (keepLive && isDynamicCandidate && !allowLiveHere) {
                downgraded += 1
            }

            var liveAssetId: String? = null
            var frameCount = 1
            var thumbBmp: Bitmap? = null

            if (allowLiveHere) {
                val frames = if (isVideo) {
                    extractFramesFromVideoUri(uri, maxDim = MAX_WALL_DYNAMIC_DIM) {}
                } else {
                    extractFramesFromMp4Bytes(mp4Bytes!!, maxDim = MAX_WALL_DYNAMIC_DIM) {}
                }
                if (frames.size > 1) {
                    val liveId = generateAssetId()
                    val loaded = assetStore.putDynamicFrames(liveId, frames, isCutout = false, exif = null)
                    liveAssetId = loaded.id
                    frameCount = loaded.frameCount
                    thumbBmp = frames.first()
                    liveUsed += 1
                }
            }

            if (thumbBmp == null) {
                thumbBmp = if (isVideo) {
                    extractSingleFrameFromVideoUri(uri, MAX_WALL_THUMB_DIM)
                } else {
                    val exif = extractExifAndOrientation(uri, rawBytes)
                    decodeStaticBitmap(uri, rawBytes, MAX_WALL_THUMB_DIM, exif.orientation)
                }
            }

            if (thumbBmp != null) {
                val thumbId = generateAssetId()
                assetStore.putStaticBitmap(thumbId, thumbBmp, isCutout = false, exif = null)
                val (lum, hue, sat) = computeImageColorMetrics(thumbBmp)
                val dateTakenMs = queryDateTakenMs(uri, idx)
                val aspect = (thumbBmp.width.toFloat() / thumbBmp.height.toFloat().coerceAtLeast(1f))
                    .coerceIn(0.45f, 2.2f)
                out.add(
                    WallItem(
                        id = "wall_${UUID.randomUUID().toString().take(8)}",
                        uriString = if (isVideo) "" else uri.toString(),
                        thumbAssetId = thumbId,
                        liveAssetId = liveAssetId,
                        aspectRatio = aspect,
                        luminance = lum,
                        hue = hue,
                        saturation = sat,
                        dateTakenMs = dateTakenMs,
                        isDynamic = liveAssetId != null,
                        frameCount = frameCount,
                    ),
                )
            }
            onProgress((idx + 1).toFloat() / chosen.size.coerceAtLeast(1))
        }

        WallImportResult(
            items = out,
            liveCount = liveUsed - existingLiveCount,
            downgradedLiveCount = downgraded,
        )
    }

    private fun computeImageColorMetrics(bmp: Bitmap): Triple<Float, Float, Float> {
        val sample = Bitmap.createScaledBitmap(bmp, 16, 16, true)
        val px = IntArray(256)
        sample.getPixels(px, 0, 16, 0, 0, 16, 16)
        if (sample !== bmp) sample.recycle()

        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        for (p in px) {
            rSum += (p ushr 16) and 0xFF
            gSum += (p ushr 8) and 0xFF
            bSum += p and 0xFF
        }
        val avgR = (rSum / px.size).toInt().coerceIn(0, 255)
        val avgG = (gSum / px.size).toInt().coerceIn(0, 255)
        val avgB = (bSum / px.size).toInt().coerceIn(0, 255)
        val lum = (0.299f * avgR + 0.587f * avgG + 0.114f * avgB) / 255f
        val argb = (0xFFL shl 24) or (avgR.toLong() shl 16) or (avgG.toLong() shl 8) or avgB.toLong()
        val hsv = ColorHarmony.rgbToHsv(argb)
        return Triple(lum, hsv[0], hsv[1])
    }

    private fun queryDateTakenMs(uri: Uri, fallbackOrder: Int): Long {
        val fromStore = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(
                    android.provider.MediaStore.Images.Media.DATE_TAKEN,
                    android.provider.MediaStore.MediaColumns.DATE_MODIFIED,
                ),
                null,
                null,
                null,
            )?.use { c ->
                if (c.moveToFirst()) {
                    val taken = if (!c.isNull(0)) c.getLong(0) else 0L
                    val mod = if (!c.isNull(1)) c.getLong(1) * 1000L else 0L
                    if (taken > 0L) taken else mod
                } else 0L
            }
        }.getOrNull() ?: 0L
        return if (fromStore > 0L) fromStore else (1_700_000_000_000L - fallbackOrder * 1000L)
    }

    suspend fun importTextFillPhotos(
        uris: List<Uri>,
        onProgress: (Float) -> Unit = {},
    ): List<String> = withContext(Dispatchers.IO) {
        val chosen = uris.take(36)
        val ids = ArrayList<String>(chosen.size)
        chosen.forEachIndexed { index, uri ->
            val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
            val bmp = if (mime.startsWith("video/")) {
                extractSingleFrameFromVideoUri(uri, MAX_TEXT_FILL_DIM)
            } else {
                val rawBytes = readUriBytesLimited(uri, MAX_PROBE_BYTES)
                val exif = extractExifAndOrientation(uri, rawBytes)
                decodeStaticBitmap(uri, rawBytes, MAX_TEXT_FILL_DIM, exif.orientation)
            }
            if (bmp != null) {
                val id = generateAssetId()
                assetStore.putStaticBitmap(id, bmp, isCutout = false, exif = null)
                ids.add(id)
            }
            onProgress((index + 1).toFloat() / chosen.size.coerceAtLeast(1))
        }
        ids
    }

    suspend fun importPhotoCard(
        uri: Uri,
        preferDynamic: Boolean,
        allowDynamic: Boolean,
        onProgress: (Float) -> Unit = {},
    ): ImportedMedia = importInternal(
        uri = uri,
        preferDynamic = preferDynamic,
        allowDynamic = allowDynamic,
        runCutout = false,
        maxStaticDim = MAX_CARD_STATIC_DIM,
        onProgress = onProgress,
    )

    private suspend fun importInternal(
        uri: Uri,
        preferDynamic: Boolean,
        allowDynamic: Boolean,
        runCutout: Boolean,
        maxStaticDim: Int,
        onProgress: (Float) -> Unit,
    ): ImportedMedia = withContext(Dispatchers.IO) {
        onProgress(0.05f)
        val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
        val isVideo = mime.startsWith("video/")
        val effectiveDynamic = preferDynamic && allowDynamic
        val assetId = generateAssetId()

        if (isVideo) {
            if (effectiveDynamic) {
                val frames = extractFramesFromVideoUri(uri) { frac ->
                    val end = if (runCutout) 0.35f else 0.90f
                    onProgress(0.05f + frac * (end - 0.05f))
                }
                if (frames.isNotEmpty()) {
                    val asset = if (runCutout && frames.size > 1) {
                        val bundle = cutoutEngine.cutoutFramesWithMasks(frames) { done, total ->
                            onProgress(0.35f + 0.60f * (done.toFloat() / total.coerceAtLeast(1)))
                        }
                        assetStore.putDynamicCutoutWithRefineData(
                            assetId = assetId,
                            sourceFrames = bundle.sourceFrames,
                            autoMasks320 = bundle.autoMasks320,
                            croppedFrames = bundle.croppedFrames,
                            exif = null,
                        )
                    } else if (runCutout) {
                        val bundle = cutoutEngine.cutoutBitmapWithMask(frames.first())
                        assetStore.putStaticCutoutWithRefineData(
                            assetId = assetId,
                            source = bundle.source,
                            autoMask = bundle.autoMask,
                            croppedResult = bundle.croppedResult,
                            exif = null,
                        )
                    } else if (frames.size > 1) {
                        assetStore.putDynamicFrames(assetId, frames, isCutout = false, exif = null)
                    } else {
                        assetStore.putStaticBitmap(assetId, frames.first(), isCutout = false, exif = null)
                    }
                    onProgress(1f)
                    return@withContext ImportedMedia(asset = asset, hasMotionPhoto = false)
                }
            }

            // Static first frame fallback or user chose static from a video URI.
            val firstFrame = extractSingleFrameFromVideoUri(uri, maxStaticDim)
                ?: throw IllegalStateException("无法读取所选视频帧")
            onProgress(0.30f)
            val resultBitmap = if (runCutout) {
                cutoutEngine.cutoutBitmap(firstFrame)
            } else {
                firstFrame
            }
            val asset = assetStore.putStaticBitmap(assetId, resultBitmap, isCutout = runCutout, exif = null)
            onProgress(1f)
            return@withContext ImportedMedia(asset = asset, hasMotionPhoto = false)
        }

        // Image path (could be standard image or Motion Photo JPEG).
        val rawBytes = readUriBytesLimited(uri, MAX_PROBE_BYTES)
        val mp4Bytes = rawBytes?.let { MotionPhotoExtractor.extractMp4(it) }
        val hasMotionPhoto = mp4Bytes != null
        val exifData = extractExifAndOrientation(uri, rawBytes)

        if (effectiveDynamic && mp4Bytes != null) {
            val frames = extractFramesFromMp4Bytes(mp4Bytes) { frac ->
                val end = if (runCutout) 0.35f else 0.90f
                onProgress(0.08f + frac * (end - 0.08f))
            }
            if (frames.size > 1) {
                val asset = if (runCutout) {
                    val bundle = cutoutEngine.cutoutFramesWithMasks(frames) { done, total ->
                        onProgress(0.35f + 0.60f * (done.toFloat() / total.coerceAtLeast(1)))
                    }
                    assetStore.putDynamicCutoutWithRefineData(
                        assetId = assetId,
                        sourceFrames = bundle.sourceFrames,
                        autoMasks320 = bundle.autoMasks320,
                        croppedFrames = bundle.croppedFrames,
                        exif = exifData.info,
                    )
                } else {
                    assetStore.putDynamicFrames(
                        assetId = assetId,
                        frames = frames,
                        isCutout = false,
                        exif = exifData.info,
                    )
                }
                onProgress(1f)
                return@withContext ImportedMedia(asset = asset, hasMotionPhoto = true)
            }
        }

        val staticBitmap = decodeStaticBitmap(uri, rawBytes, maxStaticDim, exifData.orientation)
            ?: throw IllegalStateException("无法解码所选图片")
        onProgress(if (runCutout) 0.25f else 0.85f)

        val asset = if (runCutout) {
            val bundle = cutoutEngine.cutoutBitmapWithMask(staticBitmap)
            assetStore.putStaticCutoutWithRefineData(
                assetId = assetId,
                source = bundle.source,
                autoMask = bundle.autoMask,
                croppedResult = bundle.croppedResult,
                exif = exifData.info,
            )
        } else {
            assetStore.putStaticBitmap(
                assetId = assetId,
                bitmap = staticBitmap,
                isCutout = false,
                exif = exifData.info,
            )
        }
        onProgress(1f)
        ImportedMedia(asset = asset, hasMotionPhoto = hasMotionPhoto)
    }

    private data class ParsedExif(
        val orientation: Int,
        val info: ExifInfo?,
    )

    private fun extractExifAndOrientation(uri: Uri, rawBytes: ByteArray?): ParsedExif {
        return try {
            val exif = if (rawBytes != null) {
                ExifInterface(ByteArrayInputStream(rawBytes))
            } else {
                context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            } ?: return ParsedExif(ExifInterface.ORIENTATION_NORMAL, null)

            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
            val latLong = exif.latLong
            val coordinates = if (latLong != null && latLong.size >= 2) {
                ExifFormatter.formatCoordinates(latLong[0], latLong[1])
            } else {
                null
            }
            val dateTime = ExifFormatter.formatDateTime(
                exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME),
            )
            val focalLength = ExifFormatter.formatFocalLength(
                focal35mm = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM),
                rawFocal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH),
            )
            val info = if (coordinates != null || dateTime != null || focalLength != null) {
                ExifInfo(coordinates = coordinates, dateTime = dateTime, focalLength = focalLength)
            } else {
                null
            }
            ParsedExif(orientation = orientation, info = info)
        } catch (_: Throwable) {
            ParsedExif(ExifInterface.ORIENTATION_NORMAL, null)
        }
    }

    private fun decodeStaticBitmap(
        uri: Uri,
        rawBytes: ByteArray?,
        maxDim: Int,
        orientation: Int,
    ): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (rawBytes != null) {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        } else {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, boundsOpts)
            }
        }

        val srcW = boundsOpts.outWidth
        val srcH = boundsOpts.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sampleSize = 1
        val longest = max(srcW, srcH)
        while (longest / (sampleSize * 2) >= maxDim) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = if (rawBytes != null) {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
        } else {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            }
        } ?: return null

        val oriented = applyExifOrientation(decoded, orientation)
        val (targetW, targetH) = AssetStoreMath.computeScaledDimensions(oriented.width, oriented.height, maxDim)
        return if (targetW == oriented.width && targetH == oriented.height) {
            oriented
        } else {
            Bitmap.createScaledBitmap(oriented, targetW, targetH, true).also {
                if (it !== oriented) oriented.recycle()
            }
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (transformed !== bitmap) {
            bitmap.recycle()
        }
        return transformed
    }

    private fun extractFramesFromVideoUri(
        uri: Uri,
        maxDim: Int = MAX_DYNAMIC_DIM,
        onProgress: (Float) -> Unit,
    ): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            sampleFrames(retriever, maxDim, onProgress)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractSingleFrameFromVideoUri(uri: Uri, maxDim: Int): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    0L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxDim,
                    maxDim,
                )
            } else {
                retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            } ?: retriever.getFrameAtTime(0L)
            raw?.let { normalizeBitmap(it, maxDim) }
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractFramesFromMp4Bytes(
        mp4Bytes: ByteArray,
        maxDim: Int = MAX_DYNAMIC_DIM,
        onProgress: (Float) -> Unit,
    ): List<Bitmap> {
        val tempFile = File.createTempFile("leonpin_motion_", ".mp4", context.cacheDir)
        val retriever = MediaMetadataRetriever()
        return try {
            FileOutputStream(tempFile).use { it.write(mp4Bytes) }
            retriever.setDataSource(tempFile.absolutePath)
            sampleFrames(retriever, maxDim, onProgress)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            runCatching { retriever.release() }
            tempFile.delete()
        }
    }

    private fun sampleFrames(
        retriever: MediaMetadataRetriever,
        maxDim: Int = MAX_DYNAMIC_DIM,
        onProgress: (Float) -> Unit,
    ): List<Bitmap> {
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull()
            ?.coerceAtLeast(100L)
            ?: MAX_DYNAMIC_DURATION_MS

        val clipMs = durationMs.coerceIn(200L, MAX_DYNAMIC_DURATION_MS)
        val targetCount = ((clipMs * TARGET_DYNAMIC_FPS) / 1000L)
            .toInt()
            .coerceIn(2, MAX_DYNAMIC_FRAMES)

        val frames = ArrayList<Bitmap>(targetCount)
        for (i in 0 until targetCount) {
            val timeUs = (i.toLong() * clipMs * 1000L) / targetCount.toLong()
            val frame = retrieveScaledFrame(retriever, timeUs, maxDim)
            if (frame != null) {
                frames.add(frame)
            }
            onProgress((i + 1).toFloat() / targetCount.toFloat())
        }
        return frames
    }

    private fun retrieveScaledFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        maxDim: Int,
    ): Bitmap? {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST,
                maxDim,
                maxDim,
            ) ?: retriever.getScaledFrameAtTime(
                timeUs,
                MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                maxDim,
                maxDim,
            )
        } else {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
                ?: retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } ?: return null

        return normalizeBitmap(raw, maxDim)
    }

    private fun normalizeBitmap(raw: Bitmap, maxDim: Int): Bitmap {
        val software = if (raw.config == Bitmap.Config.ARGB_8888) {
            raw
        } else {
            val copy = raw.copy(Bitmap.Config.ARGB_8888, false)
            if (copy != null && copy !== raw) {
                raw.recycle()
                copy
            } else {
                raw
            }
        }
        val (tw, th) = AssetStoreMath.computeScaledDimensions(software.width, software.height, maxDim)
        if (tw == software.width && th == software.height) return software
        return Bitmap.createScaledBitmap(software, tw, th, true).also {
            if (it !== software) software.recycle()
        }
    }

    private fun readUriBytesLimited(uri: Uri, maxBytes: Int): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun generateAssetId(): String =
        "asset_${UUID.randomUUID().toString().replace("-", "").take(12)}"

    companion object {
        private const val MAX_PROBE_BYTES = 32 * 1024 * 1024
        private const val MAX_SLOT_STATIC_DIM = 2048
        private const val MAX_CARD_STATIC_DIM = 1440
        private const val MAX_CUTOUT_STATIC_DIM = 1440
        private const val MAX_TEXT_FILL_DIM = 480
        private const val MAX_WALL_THUMB_DIM = 256
        private const val MAX_WALL_DYNAMIC_DIM = 360
        private const val MAX_DYNAMIC_DIM = 720
        private const val MAX_DYNAMIC_FRAMES = 36
    }
}
