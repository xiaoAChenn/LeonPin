package com.leonpin.app.export

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import com.leonpin.app.media.AssetStore
import com.leonpin.app.render.CanvasCompositor
import com.leonpin.core.export.GifEncoder
import com.leonpin.core.model.CanvasDocument
import com.leonpin.core.model.PaperBackground
import com.leonpin.core.model.TARGET_DYNAMIC_FPS
import com.leonpin.core.render.NineGridSlicer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExportFormat(val label: String) {
    IMAGE_JPG("高清照片 (JPG)"),
    IMAGE_PNG("无损原图 (PNG)"),
    GRID_NINE_JPG("九宫格切图 (9张 JPG)"),
    VIDEO_MP4("高清实况视频 (MP4)"),
    ANIMATED_GIF("动态图 (GIF)"),
}

data class ExportResult(
    val uri: Uri,
    val displayName: String,
    val format: ExportFormat,
)

class MediaExporter(
    private val context: Context,
    private val compositor: CanvasCompositor,
) {

    suspend fun export(
        doc: CanvasDocument,
        assetStore: AssetStore,
        format: ExportFormat,
        onProgress: (Float) -> Unit = {},
    ): ExportResult = withContext(Dispatchers.IO) {
        when (format) {
            ExportFormat.IMAGE_JPG -> exportStillImage(doc, assetStore, format, isPng = false, onProgress = onProgress)
            ExportFormat.IMAGE_PNG -> exportStillImage(doc, assetStore, format, isPng = true, onProgress = onProgress)
            ExportFormat.GRID_NINE_JPG -> exportNineGridJpg(doc, assetStore, onProgress)
            ExportFormat.VIDEO_MP4 -> exportMp4Video(doc, assetStore, onProgress)
            ExportFormat.ANIMATED_GIF -> exportAnimatedGif(doc, assetStore, onProgress)
        }
    }

    private fun exportStillImage(
        doc: CanvasDocument,
        assetStore: AssetStore,
        format: ExportFormat,
        isPng: Boolean,
        onProgress: (Float) -> Unit,
    ): ExportResult {
        onProgress(0.10f)
        val (w, h) = ExportDimensions.stillDimensions(doc.aspect, longEdge = 2160)
        val preserveTransparency = isPng && doc.background == PaperBackground.TRANSPARENT
        val bitmap = compositor.renderToBitmap(
            width = w,
            height = h,
            doc = doc,
            assetStore = assetStore,
            frameIndex = 0,
            totalFrames = 1,
            isExport = true,
            preserveTransparency = preserveTransparency,
        )
        onProgress(0.65f)

        val ext = if (isPng) "png" else "jpg"
        val mime = if (isPng) "image/png" else "image/jpeg"
        val displayName = buildDisplayName(ext)

        return try {
            val uri = writeToMediaStore(
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                relativeDir = "${Environment.DIRECTORY_PICTURES}/LeonPin",
                fallbackDirType = Environment.DIRECTORY_PICTURES,
                displayName = displayName,
                mimeType = mime,
            ) { out ->
                val compressFormat = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                val quality = if (isPng) 100 else 96
                if (!bitmap.compress(compressFormat, quality, out)) {
                    throw IllegalStateException("图片编码失败")
                }
            }
            onProgress(1f)
            ExportResult(uri = uri, displayName = displayName, format = format)
        } finally {
            bitmap.recycle()
        }
    }

    private fun exportNineGridJpg(
        doc: CanvasDocument,
        assetStore: AssetStore,
        onProgress: (Float) -> Unit,
    ): ExportResult {
        onProgress(0.08f)
        val (w, h) = ExportDimensions.stillDimensions(doc.aspect, longEdge = 2160)
        val full = compositor.renderToBitmap(
            width = w,
            height = h,
            doc = doc,
            assetStore = assetStore,
            frameIndex = 0,
            totalFrames = 1,
            isExport = true,
            preserveTransparency = false,
        )
        onProgress(0.32f)

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val slices = NineGridSlicer.computeSlices(full.width, full.height, gridSize = 3)
        val writeOrder = NineGridSlicer.writeOrderDescending(slices.size)
        // Base timestamp 10s earlier so incrementing by 1s per tile stays <= now while putting #1 newest.
        val baseTimeMs = System.currentTimeMillis() - 10_000L
        var firstTileUri: Uri? = null

        return try {
            for ((step, sliceIndex) in writeOrder.withIndex()) {
                val rect = slices[sliceIndex]
                val tile = Bitmap.createBitmap(full, rect.left, rect.top, rect.width, rect.height)
                val displayName = "LeonPin_${stamp}_grid_${sliceIndex + 1}.jpg"
                val tileTimestampMs = baseTimeMs + step * 1_000L
                val uri = try {
                    writeToMediaStore(
                        collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        relativeDir = "${Environment.DIRECTORY_PICTURES}/LeonPin",
                        fallbackDirType = Environment.DIRECTORY_PICTURES,
                        displayName = displayName,
                        mimeType = "image/jpeg",
                        timestampMs = tileTimestampMs,
                    ) { out ->
                        if (!tile.compress(Bitmap.CompressFormat.JPEG, 96, out)) {
                            throw IllegalStateException("九宫格第 ${sliceIndex + 1} 张编码失败")
                        }
                    }
                } finally {
                    tile.recycle()
                }
                if (sliceIndex == 0) {
                    firstTileUri = uri
                }
                onProgress(0.32f + 0.68f * (step + 1).toFloat() / writeOrder.size.toFloat())
            }
            ExportResult(
                uri = firstTileUri ?: throw IllegalStateException("九宫格导出失败"),
                displayName = "LeonPin_${stamp}_grid_1~9.jpg (共9张)",
                format = ExportFormat.GRID_NINE_JPG,
            )
        } finally {
            full.recycle()
        }
    }

    private fun exportAnimatedGif(
        doc: CanvasDocument,
        assetStore: AssetStore,
        onProgress: (Float) -> Unit,
    ): ExportResult {
        onProgress(0.05f)
        val (w, h) = ExportDimensions.gifDimensions(doc.aspect, targetWidth = 480)
        val totalFrames = ExportDimensions.animationFrameCount(doc)
        val delayMs = (1000 / TARGET_DYNAMIC_FPS).coerceAtLeast(40)

        val frameBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)
        val pixels = IntArray(w * h)
        val encoder = GifEncoder(w, h, delayMs)

        return try {
            for (i in 0 until totalFrames) {
                frameBitmap.eraseColor(Color.TRANSPARENT)
                compositor.renderFrame(
                    canvas = frameCanvas,
                    width = w,
                    height = h,
                    doc = doc,
                    assetStore = assetStore,
                    frameIndex = i,
                    totalFrames = totalFrames,
                    isExport = true,
                )
                frameBitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                encoder.addFrame(pixels)
                onProgress(0.05f + 0.80f * (i + 1).toFloat() / totalFrames.toFloat())
            }

            val displayName = buildDisplayName("gif")
            val uri = writeToMediaStore(
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                relativeDir = "${Environment.DIRECTORY_PICTURES}/LeonPin",
                fallbackDirType = Environment.DIRECTORY_PICTURES,
                displayName = displayName,
                mimeType = "image/gif",
            ) { out ->
                encoder.finish(out)
            }
            onProgress(1f)
            ExportResult(uri = uri, displayName = displayName, format = ExportFormat.ANIMATED_GIF)
        } finally {
            frameBitmap.recycle()
        }
    }

    private fun exportMp4Video(
        doc: CanvasDocument,
        assetStore: AssetStore,
        onProgress: (Float) -> Unit,
    ): ExportResult {
        onProgress(0.05f)
        val (w, h) = ExportDimensions.videoDimensions(doc.aspect, targetWidth = 720)
        val fps = TARGET_DYNAMIC_FPS
        val totalFrames = ExportDimensions.animationFrameCount(doc)
        val frameDurationUs = 1_000_000L / fps.toLong()

        val tempFile = File.createTempFile("leonpin_export_", ".mp4", context.cacheDir)
        var codec: MediaCodec? = null
        var inputSurface: Surface? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1
        var encodedFrames = 0L

        try {
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 4_500_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(tempFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                val activeCodec = codec ?: return
                val activeMuxer = muxer ?: return
                var emptyPolls = 0
                val maxEmptyPolls = if (endOfStream) 200 else 10

                while (true) {
                    val outIndex = activeCodec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            emptyPolls++
                            if (!endOfStream || emptyPolls >= maxEmptyPolls) break
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (!muxerStarted) {
                                trackIndex = activeMuxer.addTrack(activeCodec.outputFormat)
                                activeMuxer.start()
                                muxerStarted = true
                            }
                        }
                        outIndex >= 0 -> {
                            emptyPolls = 0
                            val encodedData = activeCodec.getOutputBuffer(outIndex)
                            if (encodedData != null) {
                                val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                                if (!isConfig && bufferInfo.size > 0 && muxerStarted && trackIndex >= 0) {
                                    encodedData.position(bufferInfo.offset)
                                    encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                    // Stamp deterministic constant-FPS PTS for crisp 12fps playback.
                                    bufferInfo.presentationTimeUs = encodedFrames * frameDurationUs
                                    encodedFrames++
                                    activeMuxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                                }
                            }
                            activeCodec.releaseOutputBuffer(outIndex, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                break
                            }
                        }
                    }
                }
            }

            for (i in 0 until totalFrames) {
                val surfaceCanvas = inputSurface.lockCanvas(null)
                try {
                    compositor.renderFrame(
                        canvas = surfaceCanvas,
                        width = w,
                        height = h,
                        doc = doc,
                        assetStore = assetStore,
                        frameIndex = i,
                        totalFrames = totalFrames,
                        isExport = true,
                    )
                } finally {
                    inputSurface.unlockCanvasAndPost(surfaceCanvas)
                }
                drainEncoder(endOfStream = false)
                onProgress(0.05f + 0.80f * (i + 1).toFloat() / totalFrames.toFloat())
            }

            codec.signalEndOfInputStream()
            drainEncoder(endOfStream = true)

            if (!muxerStarted || encodedFrames == 0L) {
                throw IllegalStateException("视频编码未产生有效帧")
            }

            // Finalize muxer before reading the temp MP4 file into MediaStore.
            muxer.stop()
            muxer.release()
            muxer = null
            muxerStarted = false

            val displayName = buildDisplayName("mp4")
            val uri = writeToMediaStore(
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                relativeDir = "${Environment.DIRECTORY_MOVIES}/LeonPin",
                fallbackDirType = Environment.DIRECTORY_MOVIES,
                displayName = displayName,
                mimeType = "video/mp4",
            ) { out ->
                FileInputStream(tempFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
            }
            onProgress(1f)
            return ExportResult(uri = uri, displayName = displayName, format = ExportFormat.VIDEO_MP4)
        } finally {
            runCatching { inputSurface?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxer != null) {
                if (muxerStarted) {
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }
            }
            tempFile.delete()
        }
    }

    private fun writeToMediaStore(
        collection: Uri,
        relativeDir: String,
        fallbackDirType: String,
        displayName: String,
        mimeType: String,
        timestampMs: Long? = null,
        writer: (OutputStream) -> Unit,
    ): Uri {
        val resolver = context.contentResolver
        val tsSec = timestampMs?.let { it / 1000L }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativeDir)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
                if (timestampMs != null && tsSec != null) {
                    put(MediaStore.Images.Media.DATE_TAKEN, timestampMs)
                    put(MediaStore.MediaColumns.DATE_ADDED, tsSec)
                    put(MediaStore.MediaColumns.DATE_MODIFIED, tsSec)
                }
            }
            val uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("无法创建相册保存路径")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    writer(out)
                } ?: throw IllegalStateException("无法打开输出流")

                val publishValues = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                    if (timestampMs != null && tsSec != null) {
                        put(MediaStore.Images.Media.DATE_TAKEN, timestampMs)
                        put(MediaStore.MediaColumns.DATE_MODIFIED, tsSec)
                    }
                }
                resolver.update(uri, publishValues, null, null)
                return uri
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw t
            }
        } else {
            // API 26-28 path
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                if (timestampMs != null && tsSec != null) {
                    put(MediaStore.Images.Media.DATE_TAKEN, timestampMs)
                    put(MediaStore.MediaColumns.DATE_ADDED, tsSec)
                    put(MediaStore.MediaColumns.DATE_MODIFIED, tsSec)
                }
            }
            val inserted = runCatching { resolver.insert(collection, values) }.getOrNull()
            if (inserted != null) {
                return try {
                    resolver.openOutputStream(inserted)?.use { out ->
                        writer(out)
                    } ?: throw IllegalStateException("无法打开输出流")
                    inserted
                } catch (t: Throwable) {
                    runCatching { resolver.delete(inserted, null, null) }
                    throw t
                }
            }

            val baseDir = context.getExternalFilesDir(fallbackDirType) ?: context.filesDir
            val outDir = File(baseDir, "LeonPin").apply { mkdirs() }
            val outFile = File(outDir, displayName)
            FileOutputStream(outFile).use { out -> writer(out) }
            return Uri.fromFile(outFile)
        }
    }

    private fun buildDisplayName(ext: String): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return "LeonPin_$stamp.$ext"
    }
}
