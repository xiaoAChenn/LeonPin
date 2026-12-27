package com.leonpin.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class ExifInfo(
    val coordinates: String?,
    val dateTime: String?,
    val focalLength: String?,
)

data class CutoutRefineData(
    val source: Bitmap,
    val autoMask: Bitmap,
    val currentMask: Bitmap,
)

data class DynamicCutoutRefineData(
    val frameCount: Int,
    val maskWidth: Int,
    val maskHeight: Int,
    val sourceFrames: List<Bitmap>,
    val autoMasks: List<ByteArray>,
    val rgbSamples: List<IntArray>,
    val keyframeDeltas: Map<Int, ByteArray>,
)

data class LoadedAsset(
    val id: String,
    val isDynamic: Boolean,
    val isCutout: Boolean,
    val frameCount: Int,
    val width: Int,
    val height: Int,
    val exif: ExifInfo? = null,
)

internal object AssetStoreMath {
    fun wrapFrameIndex(frameIndex: Int, frameCount: Int): Int {
        if (frameCount <= 0) return 0
        val mod = frameIndex % frameCount
        return if (mod < 0) mod + frameCount else mod
    }

    fun computeScaledDimensions(width: Int, height: Int, maxDim: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0 || maxDim <= 0) return width to height
        val longest = max(width, height)
        if (longest <= maxDim) return width to height
        val scale = maxDim.toFloat() / longest.toFloat()
        val newW = (width * scale).roundToInt().coerceAtLeast(1)
        val newH = (height * scale).roundToInt().coerceAtLeast(1)
        return newW to newH
    }

    fun sanitizeId(assetId: String): String =
        assetId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
}

class AssetStore(private val context: Context) {

    private val cacheRoot: File
        get() = File(context.cacheDir, "leonpin_assets").apply { mkdirs() }

    private val assets = ConcurrentHashMap<String, LoadedAsset>()
    private val thumbnails: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(THUMBNAIL_CACHE_BUDGET_KB) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private val ramCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(computeCacheBudgetKb()) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.allocationByteCount / 1024).coerceAtLeast(1)
    }

    private val prefetchExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "leonpin-asset-prefetch").apply { isDaemon = true }
    }
    private val pendingPrefetches: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun getFrameBitmap(assetId: String, frameIndex: Int, allowDiskRead: Boolean = true): Bitmap? {
        val asset = assets[assetId] ?: return null
        if (asset.frameCount <= 0) return null
        val normalizedIndex = AssetStoreMath.wrapFrameIndex(frameIndex, asset.frameCount)
        val key = frameKey(assetId, normalizedIndex)

        ramCache.get(key)?.let { cached ->
            if (!cached.isRecycled) {
                if (!allowDiskRead && asset.frameCount > 1) {
                    schedulePrefetchFrames(assetId, normalizedIndex, asset.frameCount, includeCurrent = false)
                }
                return cached
            }
            ramCache.remove(key)
        }

        if (!allowDiskRead) {
            schedulePrefetchFrames(assetId, normalizedIndex, asset.frameCount, includeCurrent = true)
            return findFallbackFrameInMemory(assetId, normalizedIndex, asset.frameCount)
        }

        val file = frameFile(assetId, normalizedIndex)
        if (!file.exists()) return null

        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        ramCache.put(key, decoded)
        return decoded
    }

    private fun schedulePrefetchFrames(
        assetId: String,
        normalizedIndex: Int,
        frameCount: Int,
        includeCurrent: Boolean,
    ) {
        if (frameCount <= 0) return
        val maxOffset = minOf(2, frameCount - 1)
        val startOffset = if (includeCurrent) 0 else 1
        for (offset in startOffset..maxOffset) {
            val targetIdx = (normalizedIndex + offset) % frameCount
            val key = frameKey(assetId, targetIdx)
            val cached = ramCache.get(key)
            if (cached != null && !cached.isRecycled) continue
            if (!pendingPrefetches.add(key)) continue
            val submitted = runCatching {
                prefetchExecutor.execute {
                    try {
                        if (!assets.containsKey(assetId)) return@execute
                        val existing = ramCache.get(key)
                        if (existing != null && !existing.isRecycled) return@execute
                        val file = frameFile(assetId, targetIdx)
                        if (!file.exists()) return@execute
                        val opts = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                        }
                        val decoded = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@execute
                        if (assets.containsKey(assetId)) {
                            ramCache.put(key, decoded)
                        }
                    } catch (_: Throwable) {
                        // Ignore transient decode failure during async prefetch.
                    } finally {
                        pendingPrefetches.remove(key)
                    }
                }
            }.isSuccess
            if (!submitted) {
                pendingPrefetches.remove(key)
            }
        }
    }

    private fun findFallbackFrameInMemory(
        assetId: String,
        normalizedIndex: Int,
        frameCount: Int,
    ): Bitmap? {
        if (frameCount > 1) {
            val prevIdx = (normalizedIndex - 1 + frameCount) % frameCount
            ramCache.get(frameKey(assetId, prevIdx))?.takeIf { !it.isRecycled }?.let { return it }
        }
        ramCache.get(frameKey(assetId, 0))?.takeIf { !it.isRecycled }?.let { return it }
        for (i in 0 until frameCount) {
            if (i == normalizedIndex) continue
            ramCache.get(frameKey(assetId, i))?.takeIf { !it.isRecycled }?.let { return it }
        }
        return thumbnails.get(assetId)?.takeIf { !it.isRecycled }
    }

    fun getThumbnail(assetId: String): Bitmap? {
        thumbnails.get(assetId)?.let { existing ->
            if (!existing.isRecycled) return existing
            thumbnails.remove(assetId)
        }
        val first = getFrameBitmap(assetId, 0) ?: return null
        val thumb = createThumbnail(first)
        thumbnails.put(assetId, thumb)
        return thumb
    }

    fun getAsset(assetId: String): LoadedAsset? = assets[assetId]

    /**
     * Streaming per-cell decode for 2160px export of up to 128-photo freeform walls.
     * Caller owns and must recycle the returned Bitmap immediately after drawing.
     */
    fun decodeWallCellForExport(uriString: String, targetW: Int, targetH: Int): Bitmap? {
        if (uriString.isBlank()) return null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val targetLong = max(targetW, targetH).coerceIn(160, 1280)
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val srcLong = max(bounds.outWidth, bounds.outHeight)
            if (srcLong <= 0) return null
            var sample = 1
            while (srcLong / (sample * 2) >= targetLong) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            applyExifOrientationFromUri(uri, decoded)
        }.getOrNull()
    }

    private fun applyExifOrientationFromUri(uri: Uri, bitmap: Bitmap): Bitmap {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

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

        return runCatching {
            val transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (transformed !== bitmap) {
                bitmap.recycle()
            }
            transformed
        }.getOrDefault(bitmap)
    }

    fun putStaticCutoutWithRefineData(
        assetId: String,
        source: Bitmap,
        autoMask: Bitmap,
        croppedResult: Bitmap,
        exif: ExifInfo? = null,
    ): LoadedAsset {
        val dir = assetDir(assetId).apply { mkdirs() }
        writeBitmapToFile(File(dir, REFINE_SRC_FILE), ensureSoftwareArgb8888(source), useLossless = false)
        writeBitmapToFile(File(dir, REFINE_AUTO_MASK_FILE), ensureSoftwareArgb8888(autoMask), useLossless = true)
        writeBitmapToFile(File(dir, REFINE_CURRENT_MASK_FILE), ensureSoftwareArgb8888(autoMask), useLossless = true)
        return putStaticBitmap(assetId = assetId, bitmap = croppedResult, isCutout = true, exif = exif)
    }

    fun loadRefineData(assetId: String): CutoutRefineData? {
        val dir = assetDir(assetId)
        val srcFile = File(dir, REFINE_SRC_FILE)
        val autoFile = File(dir, REFINE_AUTO_MASK_FILE)
        val curFile = File(dir, REFINE_CURRENT_MASK_FILE)
        if (!srcFile.exists() || !autoFile.exists()) return null
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val src = BitmapFactory.decodeFile(srcFile.absolutePath, opts) ?: return null
        val auto = BitmapFactory.decodeFile(autoFile.absolutePath, opts) ?: return null
        val cur = if (curFile.exists()) {
            BitmapFactory.decodeFile(curFile.absolutePath, opts) ?: auto.copy(Bitmap.Config.ARGB_8888, true)
        } else {
            auto.copy(Bitmap.Config.ARGB_8888, true)
        }
        return CutoutRefineData(source = src, autoMask = auto, currentMask = cur)
    }

    fun saveRefinedCutout(
        assetId: String,
        editedMask: Bitmap,
        croppedResult: Bitmap,
    ): LoadedAsset? {
        val existing = assets[assetId] ?: return null
        val dir = assetDir(assetId).apply { mkdirs() }
        writeBitmapToFile(File(dir, REFINE_CURRENT_MASK_FILE), ensureSoftwareArgb8888(editedMask), useLossless = true)
        val safeCropped = ensureSoftwareArgb8888(croppedResult)
        writeFrameToDisk(assetId, 0, safeCropped, useLossless = true)
        ramCache.put(frameKey(assetId, 0), safeCropped)
        thumbnails.put(assetId, createThumbnail(safeCropped))
        val updated = existing.copy(width = safeCropped.width, height = safeCropped.height)
        assets[assetId] = updated
        return updated
    }

    fun putStaticBitmap(
        assetId: String,
        bitmap: Bitmap,
        isCutout: Boolean,
        exif: ExifInfo? = null,
    ): LoadedAsset {
        val safeBitmap = ensureSoftwareArgb8888(bitmap)
        writeFrameToDisk(assetId, 0, safeBitmap, useLossless = isCutout)
        ramCache.put(frameKey(assetId, 0), safeBitmap)
        thumbnails.put(assetId, createThumbnail(safeBitmap))

        val asset = LoadedAsset(
            id = assetId,
            isDynamic = false,
            isCutout = isCutout,
            frameCount = 1,
            width = safeBitmap.width,
            height = safeBitmap.height,
            exif = exif,
        )
        assets[assetId] = asset
        return asset
    }

    fun putDynamicCutoutWithRefineData(
        assetId: String,
        sourceFrames: List<Bitmap>,
        autoMasks320: List<ByteArray>,
        croppedFrames: List<Bitmap>,
        exif: ExifInfo? = null,
    ): LoadedAsset {
        // Persist cropped frames first because putDynamicFrames clears assetDir.
        val asset = putDynamicFrames(assetId = assetId, frames = croppedFrames, isCutout = true, exif = exif)
        val dir = assetDir(assetId).apply { mkdirs() }
        sourceFrames.forEachIndexed { i, src ->
            writeBitmapToFile(File(dir, "dyn_src_$i.img"), ensureSoftwareArgb8888(src), useLossless = false)
        }
        autoMasks320.forEachIndexed { i, mask ->
            writeGzipBytes(File(dir, "dyn_auto_$i.gz"), mask)
        }
        return asset
    }

    fun loadDynamicRefineData(
        assetId: String,
        maskWidth: Int = 320,
        maskHeight: Int = 320,
        rgbSampler: (Bitmap) -> IntArray,
    ): DynamicCutoutRefineData? {
        val asset = assets[assetId] ?: return null
        if (!asset.isDynamic || asset.frameCount <= 1) return null
        val dir = assetDir(assetId)
        val count = asset.frameCount
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }

        val sources = ArrayList<Bitmap>(count)
        val autoMasks = ArrayList<ByteArray>(count)
        val rgbSamples = ArrayList<IntArray>(count)
        val keyframes = LinkedHashMap<Int, ByteArray>()

        for (i in 0 until count) {
            val srcFile = File(dir, "dyn_src_$i.img")
            val maskFile = File(dir, "dyn_auto_$i.gz")
            if (!srcFile.exists() || !maskFile.exists()) return null
            val bmp = BitmapFactory.decodeFile(srcFile.absolutePath, opts) ?: return null
            val mask = readGzipBytes(maskFile) ?: return null
            if (mask.size < maskWidth * maskHeight) return null
            sources.add(bmp)
            autoMasks.add(mask)
            rgbSamples.add(rgbSampler(bmp))

            val kfFile = File(dir, "dyn_kf_$i.gz")
            if (kfFile.exists()) {
                readGzipBytes(kfFile)?.takeIf { it.size >= maskWidth * maskHeight }?.let {
                    keyframes[i] = it
                }
            }
        }

        return DynamicCutoutRefineData(
            frameCount = count,
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            sourceFrames = sources,
            autoMasks = autoMasks,
            rgbSamples = rgbSamples,
            keyframeDeltas = keyframes,
        )
    }

    fun saveDynamicRefinedCutout(
        assetId: String,
        keyframeDeltas: Map<Int, ByteArray>,
        croppedFrames: List<Bitmap>,
    ): LoadedAsset? {
        val existing = assets[assetId] ?: return null
        if (croppedFrames.isEmpty()) return null
        val dir = assetDir(assetId).apply { mkdirs() }

        // Replace saved keyframe deltas
        dir.listFiles { _, name -> name.startsWith("dyn_kf_") }?.forEach { it.delete() }
        keyframeDeltas.forEach { (idx, delta) ->
            writeGzipBytes(File(dir, "dyn_kf_$idx.gz"), delta)
        }

        // Overwrite rendered frames & refresh RAM/thumbnail cache
        val first = ensureSoftwareArgb8888(croppedFrames.first())
        croppedFrames.forEachIndexed { index, frame ->
            val safe = if (index == 0) first else ensureSoftwareArgb8888(frame)
            writeFrameToDisk(assetId, index, safe, useLossless = false)
            ramCache.put(frameKey(assetId, index), safe)
        }
        thumbnails.put(assetId, createThumbnail(first))

        val updated = existing.copy(
            frameCount = croppedFrames.size,
            width = first.width,
            height = first.height,
        )
        assets[assetId] = updated
        return updated
    }

    fun putDynamicFrames(
        assetId: String,
        frames: List<Bitmap>,
        isCutout: Boolean,
        exif: ExifInfo? = null,
    ): LoadedAsset {
        require(frames.isNotEmpty()) { "Dynamic asset must contain at least one frame." }
        val first = ensureSoftwareArgb8888(frames.first())
        val dir = assetDir(assetId)
        if (dir.exists()) {
            dir.listFiles()?.forEach { it.delete() }
        }
        dir.mkdirs()

        frames.forEachIndexed { index, frame ->
            val safe = if (index == 0) first else ensureSoftwareArgb8888(frame)
            writeFrameToDisk(assetId, index, safe, useLossless = false)
            ramCache.put(frameKey(assetId, index), safe)
        }
        thumbnails.put(assetId, createThumbnail(first))

        val asset = LoadedAsset(
            id = assetId,
            isDynamic = frames.size > 1,
            isCutout = isCutout,
            frameCount = frames.size,
            width = first.width,
            height = first.height,
            exif = exif,
        )
        assets[assetId] = asset
        return asset
    }

    fun pruneUnusedAssets(activeAssetIds: Set<String>) {
        val staleIds = assets.keys.filter { it !in activeAssetIds }
        for (id in staleIds) {
            val removed = assets.remove(id)
            thumbnails.remove(id)
            val count = removed?.frameCount ?: 0
            for (i in 0 until count) {
                ramCache.remove(frameKey(id, i))
            }
            val prefix = "$id#"
            pendingPrefetches.removeIf { it.startsWith(prefix) }
            runCatching { assetDir(id).deleteRecursively() }
        }
        if (staleIds.isNotEmpty()) {
            val staleSet = staleIds.toHashSet()
            for (key in ramCache.snapshot().keys) {
                val sep = key.lastIndexOf('#')
                if (sep > 0 && key.substring(0, sep) in staleSet) {
                    ramCache.remove(key)
                }
            }
        }
        val root = File(context.cacheDir, "leonpin_assets")
        if (root.exists()) {
            val keepDirNames = HashSet<String>(activeAssetIds.size + assets.size)
            for (id in activeAssetIds) keepDirNames.add(AssetStoreMath.sanitizeId(id))
            for (id in assets.keys) keepDirNames.add(AssetStoreMath.sanitizeId(id))
            root.listFiles()?.forEach { child ->
                if (child.name !in keepDirNames) {
                    runCatching { child.deleteRecursively() }
                }
            }
        }
    }

    fun exportMetadataJson(): String {
        val arr = JSONArray()
        for (asset in assets.values) {
            val obj = JSONObject()
            obj.put("id", asset.id)
            obj.put("isDynamic", asset.isDynamic)
            obj.put("isCutout", asset.isCutout)
            obj.put("frameCount", asset.frameCount)
            obj.put("width", asset.width)
            obj.put("height", asset.height)
            asset.exif?.let { exif ->
                val exifObj = JSONObject()
                if (exif.coordinates != null) exifObj.put("coordinates", exif.coordinates)
                if (exif.dateTime != null) exifObj.put("dateTime", exif.dateTime)
                if (exif.focalLength != null) exifObj.put("focalLength", exif.focalLength)
                obj.put("exif", exifObj)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun restoreMetadataJson(json: String): Int {
        if (json.isBlank()) return 0
        return runCatching {
            val arr = JSONArray(json)
            var restored = 0
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").trim()
                if (id.isEmpty()) continue
                val frameCount = obj.optInt("frameCount", 1).coerceAtLeast(1)
                val width = obj.optInt("width", 0)
                val height = obj.optInt("height", 0)
                if (width <= 0 || height <= 0) continue
                if (!frameFile(id, 0).exists()) continue

                val isDynamic = obj.optBoolean("isDynamic", frameCount > 1)
                val isCutout = obj.optBoolean("isCutout", false)
                val exif = obj.optJSONObject("exif")?.let { e ->
                    val coords = if (e.isNull("coordinates")) null else e.optString("coordinates", "").takeIf { it.isNotEmpty() }
                    val dt = if (e.isNull("dateTime")) null else e.optString("dateTime", "").takeIf { it.isNotEmpty() }
                    val fl = if (e.isNull("focalLength")) null else e.optString("focalLength", "").takeIf { it.isNotEmpty() }
                    if (coords != null || dt != null || fl != null) {
                        ExifInfo(coordinates = coords, dateTime = dt, focalLength = fl)
                    } else {
                        null
                    }
                }
                assets[id] = LoadedAsset(
                    id = id,
                    isDynamic = isDynamic,
                    isCutout = isCutout,
                    frameCount = frameCount,
                    width = width,
                    height = height,
                    exif = exif,
                )
                restored++
            }
            restored
        }.getOrDefault(0)
    }

    fun clearAll() {
        pendingPrefetches.clear()
        ramCache.evictAll()
        thumbnails.evictAll()
        assets.clear()
        val root = File(context.cacheDir, "leonpin_assets")
        if (root.exists()) {
            root.deleteRecursively()
        }
    }

    private fun frameKey(assetId: String, frameIndex: Int): String = "$assetId#$frameIndex"

    private fun assetDir(assetId: String): File =
        File(cacheRoot, AssetStoreMath.sanitizeId(assetId))

    private fun frameFile(assetId: String, frameIndex: Int): File =
        File(assetDir(assetId), "f_$frameIndex.img")

    private fun writeFrameToDisk(
        assetId: String,
        frameIndex: Int,
        bitmap: Bitmap,
        useLossless: Boolean,
    ) {
        val dir = assetDir(assetId)
        if (!dir.exists()) dir.mkdirs()
        writeBitmapToFile(frameFile(assetId, frameIndex), bitmap, useLossless)
    }

    private fun writeGzipBytes(file: File, data: ByteArray) {
        GZIPOutputStream(FileOutputStream(file)).use { it.write(data) }
    }

    private fun readGzipBytes(file: File): ByteArray? = runCatching {
        GZIPInputStream(FileInputStream(file)).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun writeBitmapToFile(
        file: File,
        bitmap: Bitmap,
        useLossless: Boolean,
    ) {
        FileOutputStream(file).use { out ->
            if (useLossless) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, out)
                } else {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, out)
                } else {
                    @Suppress("DEPRECATION")
                    bitmap.compress(Bitmap.CompressFormat.WEBP, 92, out)
                }
            }
        }
    }

    private fun ensureSoftwareArgb8888(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        return bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
    }

    private fun createThumbnail(source: Bitmap): Bitmap {
        val (tw, th) = AssetStoreMath.computeScaledDimensions(source.width, source.height, THUMBNAIL_MAX_DIM)
        if (tw == source.width && th == source.height) return source
        return Bitmap.createScaledBitmap(source, tw, th, true)
    }

    companion object {
        private const val THUMBNAIL_MAX_DIM = 240
        private const val THUMBNAIL_CACHE_BUDGET_KB = 16 * 1024
        private const val REFINE_SRC_FILE = "refine_src.img"
        private const val REFINE_AUTO_MASK_FILE = "refine_auto_mask.img"
        private const val REFINE_CURRENT_MASK_FILE = "refine_mask.img"

        private fun computeCacheBudgetKb(): Int {
            val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
            return (maxMemoryKb / 5).coerceIn(24 * 1024, 96 * 1024)
        }
    }
}
