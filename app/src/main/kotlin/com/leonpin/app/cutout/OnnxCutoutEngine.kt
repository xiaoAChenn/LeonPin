package com.leonpin.app.cutout

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.leonpin.app.media.AssetStoreMath
import com.leonpin.core.cutout.TemporalMaskStabilizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.FloatBuffer
import java.util.Collections
import kotlin.math.hypot

data class CutoutBundle(
    val source: Bitmap,
    val autoMask: Bitmap,
    val croppedResult: Bitmap,
    val cropBounds: CropBounds,
)

data class DynamicCutoutBundle(
    val sourceFrames: List<Bitmap>,
    val autoMasks320: List<ByteArray>,
    val rgbSamples320: List<IntArray>,
    val croppedFrames: List<Bitmap>,
    val cropBounds: CropBounds,
)

class OnnxCutoutEngine(private val context: Context) {

    private val sessionLock = Any()

    @Volatile
    private var closed = false
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var inputName: String? = null
    private var modelUnavailable = false

    suspend fun cutoutBitmap(source: Bitmap): Bitmap =
        cutoutBitmapWithMask(source).croppedResult

    suspend fun cutoutBitmapWithMask(source: Bitmap): CutoutBundle = withContext(Dispatchers.Default) {
        val working = prepareWorkingBitmap(source, MAX_SINGLE_DIM)
        val autoMask = generateAlphaMask(working)
        val (cropped, bounds) = composeCutoutFromMaskWithBounds(working, autoMask)
        CutoutBundle(
            source = working,
            autoMask = autoMask,
            croppedResult = cropped,
            cropBounds = bounds,
        )
    }

    suspend fun cutoutFrames(
        frames: List<Bitmap>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Bitmap> {
        if (frames.isEmpty()) return emptyList()
        if (frames.size == 1) {
            val single = cutoutBitmap(frames.first())
            onProgress(1, 1)
            return listOf(single)
        }
        return cutoutFramesWithMasks(frames, onProgress).croppedFrames
    }

    suspend fun cutoutFramesWithMasks(
        frames: List<Bitmap>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): DynamicCutoutBundle = withContext(Dispatchers.Default) {
        require(frames.isNotEmpty()) { "Dynamic cutout requires at least one frame." }
        val firstWorking = prepareWorkingBitmap(frames.first(), MAX_DYNAMIC_DIM)
        val baseW = firstWorking.width
        val baseH = firstWorking.height

        val sourceFrames = ArrayList<Bitmap>(frames.size)
        val rawMasks320 = ArrayList<ByteArray>(frames.size)
        val rgbSamples320 = ArrayList<IntArray>(frames.size)

        frames.forEachIndexed { index, frame ->
            val working = if (index == 0) {
                firstWorking
            } else {
                normalizeFrameSize(frame, baseW, baseH)
            }
            sourceFrames.add(working)
            val rgb320 = sampleRgb320(working)
            rgbSamples320.add(rgb320)
            rawMasks320.add(generateMask320Bytes(working))
            onProgress(index + 1, frames.size)
        }

        // Default automatic temporal stabilization suppresses frame-to-frame flicker
        val stabilizedMasks = TemporalMaskStabilizer.stabilizeAutoMasks(
            rawMasks = rawMasks320,
            rgbSamples = rgbSamples320,
            width = MODEL_INPUT_SIZE,
            height = MODEL_INPUT_SIZE,
        )

        val (croppedFrames, unifiedBounds) = composeDynamicFramesWithBounds(
            sourceFrames = sourceFrames,
            masks320 = stabilizedMasks,
            maskWidth = MODEL_INPUT_SIZE,
            maskHeight = MODEL_INPUT_SIZE,
        )

        DynamicCutoutBundle(
            sourceFrames = sourceFrames,
            autoMasks320 = stabilizedMasks,
            rgbSamples320 = rgbSamples320,
            croppedFrames = croppedFrames,
            cropBounds = unifiedBounds,
        )
    }

    fun close() {
        synchronized(sessionLock) {
            closed = true
            runCatching { session?.close() }
            session = null
            inputName = null
            env = null
        }
    }

    private fun ensureSession(): Triple<OrtEnvironment, OrtSession, String>? {
        synchronized(sessionLock) {
            if (closed || modelUnavailable) return null
            val existingEnv = env
            val existingSession = session
            val existingInput = inputName
            if (existingEnv != null && existingSession != null && existingInput != null) {
                return Triple(existingEnv, existingSession, existingInput)
            }

            return try {
                val modelFile = materializeModelFile()
                val ortEnv = OrtEnvironment.getEnvironment()
                val options = OrtSession.SessionOptions().apply {
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                    setIntraOpNumThreads(threads)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                val ortSession = ortEnv.createSession(modelFile.absolutePath, options)
                val firstInput = ortSession.inputNames.iterator().next()
                env = ortEnv
                session = ortSession
                inputName = firstInput
                Triple(ortEnv, ortSession, firstInput)
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to load ONNX cutout model $MODEL_ASSET_PATH; falling back to soft center mask.", t)
                modelUnavailable = true
                null
            }
        }
    }

    private fun materializeModelFile(): File {
        val dir = File(context.cacheDir, "models").apply { mkdirs() }
        val target = File(dir, "u2netp.onnx")
        if (target.exists() && target.length() > 100_000L) {
            return target
        }
        val tmp = File(dir, "u2netp.onnx.tmp")
        context.assets.open(MODEL_ASSET_PATH).use { input ->
            FileOutputStream(tmp).use { output ->
                input.copyTo(output, bufferSize = 64 * 1024)
            }
        }
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        return target
    }

    private fun generateMask320Bytes(working: Bitmap): ByteArray {
        val rawMask = runOnnxInference(working)
        val normMask = rawMask?.let { CutoutMath.normalizeMask(it) }
        val expected = MODEL_INPUT_SIZE * MODEL_INPUT_SIZE

        if (normMask != null && normMask.size >= expected) {
            val bytes = ByteArray(expected) { idx ->
                CutoutMath.featherAlpha(normMask[idx]).toByte()
            }
            // Verify mask isn't completely empty
            var visible = 0
            for (b in bytes) {
                if ((b.toInt() and 0xFF) >= 16) visible++
            }
            if (visible >= (expected * 0.004f).toInt()) {
                return bytes
            }
        }

        // Soft center ellipse fallback at 320x320
        val cx = MODEL_INPUT_SIZE * 0.5f
        val cy = MODEL_INPUT_SIZE * 0.5f
        val rx = MODEL_INPUT_SIZE * 0.44f
        val ry = MODEL_INPUT_SIZE * 0.44f
        val out = ByteArray(expected)
        for (y in 0 until MODEL_INPUT_SIZE) {
            val dy = (y - cy) / ry
            val row = y * MODEL_INPUT_SIZE
            for (x in 0 until MODEL_INPUT_SIZE) {
                val dx = (x - cx) / rx
                val dist = hypot(dx, dy)
                val factor = when {
                    dist <= 0.88f -> 1f
                    dist >= 1.0f -> 0f
                    else -> {
                        val t = (1f - dist) / 0.12f
                        t * t * (3f - 2f * t)
                    }
                }
                out[row + x] = (255f * factor).toInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    private fun generateAlphaMask(working: Bitmap): Bitmap {
        val rawMask = runOnnxInference(working)
        val normMask = rawMask?.let { CutoutMath.normalizeMask(it) }
        val w = working.width
        val h = working.height

        if (normMask != null && normMask.size >= MODEL_INPUT_SIZE * MODEL_INPUT_SIZE) {
            val maskPixels320 = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE) { idx ->
                val a = CutoutMath.featherAlpha(normMask[idx])
                (a shl 24) or 0x00FFFFFF
            }
            val mask320 = Bitmap.createBitmap(
                maskPixels320,
                MODEL_INPUT_SIZE,
                MODEL_INPUT_SIZE,
                Bitmap.Config.ARGB_8888,
            )
            val upscaledMask = if (w == MODEL_INPUT_SIZE && h == MODEL_INPUT_SIZE) {
                mask320
            } else {
                Bitmap.createScaledBitmap(mask320, w, h, true).also {
                    mask320.recycle()
                }
            }
            val maskPixels = IntArray(w * h)
            upscaledMask.getPixels(maskPixels, 0, w, 0, 0, w, h)
            if (CutoutMath.computeForegroundBounds(maskPixels, w, h) != null) {
                return upscaledMask
            }
            upscaledMask.recycle()
        }
        return createCenterEllipseMask(w, h)
    }

    private fun createCenterEllipseMask(w: Int, h: Int): Bitmap {
        val out = IntArray(w * h)
        val cx = w * 0.5f
        val cy = h * 0.5f
        val rx = (w * 0.44f).coerceAtLeast(1f)
        val ry = (h * 0.44f).coerceAtLeast(1f)
        for (y in 0 until h) {
            val dy = (y - cy) / ry
            val row = y * w
            for (x in 0 until w) {
                val dx = (x - cx) / rx
                val dist = hypot(dx, dy)
                val alphaFactor = when {
                    dist <= 0.88f -> 1f
                    dist >= 1.0f -> 0f
                    else -> {
                        val t = (1f - dist) / 0.12f
                        t * t * (3f - 2f * t)
                    }
                }
                val a = (255f * alphaFactor).toInt().coerceIn(0, 255)
                out[row + x] = (a shl 24) or 0x00FFFFFF
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun runMaskOnWorkingBitmap(working: Bitmap): Pair<Bitmap, CropBounds?> {
        val rawMask = runOnnxInference(working)
        val normMask = rawMask?.let { CutoutMath.normalizeMask(it) }
        val w = working.width
        val h = working.height

        if (normMask == null || normMask.size < MODEL_INPUT_SIZE * MODEL_INPUT_SIZE) {
            return createCenterEllipseFallback(working)
        }

        // Build 320x320 feathered alpha bitmap and bilinearly upscale to working dimensions.
        val maskPixels320 = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE) { idx ->
            val a = CutoutMath.featherAlpha(normMask[idx])
            (a shl 24) or 0x00FFFFFF
        }
        val mask320 = Bitmap.createBitmap(
            maskPixels320,
            MODEL_INPUT_SIZE,
            MODEL_INPUT_SIZE,
            Bitmap.Config.ARGB_8888,
        )
        val upscaledMask = if (w == MODEL_INPUT_SIZE && h == MODEL_INPUT_SIZE) {
            mask320
        } else {
            Bitmap.createScaledBitmap(mask320, w, h, true).also {
                mask320.recycle()
            }
        }

        val srcPixels = IntArray(w * h)
        val maskPixels = IntArray(w * h)
        working.getPixels(srcPixels, 0, w, 0, 0, w, h)
        upscaledMask.getPixels(maskPixels, 0, w, 0, 0, w, h)
        upscaledMask.recycle()

        val outPixels = IntArray(w * h)
        for (i in outPixels.indices) {
            val maskAlpha = (maskPixels[i] ushr 24) and 0xFF
            val srcAlpha = (srcPixels[i] ushr 24) and 0xFF
            val combinedAlpha = (srcAlpha * maskAlpha) / 255
            outPixels[i] = (combinedAlpha shl 24) or (srcPixels[i] and 0x00FFFFFF)
        }

        val bounds = CutoutMath.computeForegroundBounds(outPixels, w, h)
        if (bounds == null) {
            // Mask was empty or negligible; avoid producing a blank invisible sticker.
            return createCenterEllipseFallback(working)
        }

        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        result.setPixels(outPixels, 0, w, 0, 0, w, h)
        return result to bounds
    }

    private fun runOnnxInference(working: Bitmap): FloatArray? {
        val runtime = ensureSession() ?: return null
        val (ortEnv, ortSession, firstInput) = runtime

        val resized = if (working.width == MODEL_INPUT_SIZE && working.height == MODEL_INPUT_SIZE) {
            working
        } else {
            Bitmap.createScaledBitmap(working, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true)
        }

        val pixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
        resized.getPixels(pixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
        if (resized !== working) {
            resized.recycle()
        }

        val inputNchw = CutoutMath.preprocessRgbToNchw(pixels, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
        val shape = longArrayOf(1L, 3L, MODEL_INPUT_SIZE.toLong(), MODEL_INPUT_SIZE.toLong())

        return synchronized(sessionLock) {
            if (closed) return@synchronized null
            try {
                OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(inputNchw), shape).use { tensor ->
                    ortSession.run(Collections.singletonMap(firstInput, tensor)).use { results ->
                        val outputTensor = results[0] as? OnnxTensor ?: return@use null
                        val floatBuf = outputTensor.floatBuffer ?: return@use null
                        val expected = MODEL_INPUT_SIZE * MODEL_INPUT_SIZE
                        val out = FloatArray(expected)
                        val count = minOf(expected, floatBuf.remaining())
                        floatBuf.get(out, 0, count)
                        out
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ONNX inference failed; using fallback mask.", t)
                null
            }
        }
    }

    private fun createCenterEllipseFallback(working: Bitmap): Pair<Bitmap, CropBounds> {
        val w = working.width
        val h = working.height
        val srcPixels = IntArray(w * h)
        working.getPixels(srcPixels, 0, w, 0, 0, w, h)
        val outPixels = IntArray(w * h)

        val cx = w * 0.5f
        val cy = h * 0.5f
        val rx = (w * 0.44f).coerceAtLeast(1f)
        val ry = (h * 0.44f).coerceAtLeast(1f)

        for (y in 0 until h) {
            val dy = (y - cy) / ry
            val row = y * w
            for (x in 0 until w) {
                val dx = (x - cx) / rx
                val dist = hypot(dx, dy)
                val alphaFactor = when {
                    dist <= 0.88f -> 1f
                    dist >= 1.0f -> 0f
                    else -> {
                        val t = (1f - dist) / 0.12f
                        t * t * (3f - 2f * t)
                    }
                }
                val pixel = srcPixels[row + x]
                val a = (((pixel ushr 24) and 0xFF) * alphaFactor).toInt().coerceIn(0, 255)
                outPixels[row + x] = (a shl 24) or (pixel and 0x00FFFFFF)
            }
        }

        val fallbackBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        fallbackBitmap.setPixels(outPixels, 0, w, 0, 0, w, h)
        val bounds = CutoutMath.computeForegroundBounds(outPixels, w, h)
            ?: CropBounds(0, 0, w, h)
        return fallbackBitmap to bounds
    }

    private fun prepareWorkingBitmap(source: Bitmap, maxDim: Int): Bitmap {
        val software = if (source.config == Bitmap.Config.ARGB_8888) {
            source
        } else {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        }
        val (tw, th) = AssetStoreMath.computeScaledDimensions(software.width, software.height, maxDim)
        if (tw == software.width && th == software.height) return software
        return Bitmap.createScaledBitmap(software, tw, th, true)
    }

    private fun normalizeFrameSize(frame: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val software = if (frame.config == Bitmap.Config.ARGB_8888) {
            frame
        } else {
            frame.copy(Bitmap.Config.ARGB_8888, false) ?: frame
        }
        if (software.width == targetW && software.height == targetH) return software
        return Bitmap.createScaledBitmap(software, targetW, targetH, true)
    }

    companion object {
        private const val TAG = "OnnxCutoutEngine"
        private const val MODEL_ASSET_PATH = "models/u2netp.onnx"
        private const val MODEL_INPUT_SIZE = 320
        private const val MAX_SINGLE_DIM = 1440
        private const val MAX_DYNAMIC_DIM = 720

        fun sampleRgb320(bitmap: Bitmap): IntArray {
            val resized = if (bitmap.width == MODEL_INPUT_SIZE && bitmap.height == MODEL_INPUT_SIZE) {
                bitmap
            } else {
                Bitmap.createScaledBitmap(bitmap, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true)
            }
            val pixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
            resized.getPixels(pixels, 0, MODEL_INPUT_SIZE, 0, 0, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
            if (resized !== bitmap) resized.recycle()
            return pixels
        }

        fun maskBytesToBitmap(maskBytes: ByteArray, width: Int, height: Int): Bitmap {
            val pixels = IntArray(width * height) { idx ->
                val a = maskBytes[idx].toInt() and 0xFF
                (a shl 24) or 0x00FFFFFF
            }
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        }

        fun composeDynamicFramesFromMasks(
            sourceFrames: List<Bitmap>,
            masks320: List<ByteArray>,
            maskWidth: Int = MODEL_INPUT_SIZE,
            maskHeight: Int = MODEL_INPUT_SIZE,
            onProgress: (Int, Int) -> Unit = { _, _ -> },
        ): List<Bitmap> = composeDynamicFramesWithBounds(
            sourceFrames = sourceFrames,
            masks320 = masks320,
            maskWidth = maskWidth,
            maskHeight = maskHeight,
            onProgress = onProgress,
        ).first

        fun composeDynamicFramesWithBounds(
            sourceFrames: List<Bitmap>,
            masks320: List<ByteArray>,
            maskWidth: Int = MODEL_INPUT_SIZE,
            maskHeight: Int = MODEL_INPUT_SIZE,
            onProgress: (Int, Int) -> Unit = { _, _ -> },
        ): Pair<List<Bitmap>, CropBounds> {
            if (sourceFrames.isEmpty()) return emptyList<Bitmap>() to CropBounds(0, 0, 1, 1)
            val baseW = sourceFrames.first().width
            val baseH = sourceFrames.first().height
            val maskedFrames = ArrayList<Bitmap>(sourceFrames.size)
            val validBoxes = ArrayList<CropBounds>(sourceFrames.size)

            for (i in sourceFrames.indices) {
                val src = sourceFrames[i]
                val maskBytes = masks320.getOrElse(i) { masks320.last() }
                val smallMask = maskBytesToBitmap(maskBytes, maskWidth, maskHeight)
                val fullMask = if (src.width == maskWidth && src.height == maskHeight) {
                    smallMask
                } else {
                    Bitmap.createScaledBitmap(smallMask, src.width, src.height, true).also {
                        smallMask.recycle()
                    }
                }
                val srcPixels = IntArray(src.width * src.height)
                val maskPixels = IntArray(src.width * src.height)
                src.getPixels(srcPixels, 0, src.width, 0, 0, src.width, src.height)
                fullMask.getPixels(maskPixels, 0, src.width, 0, 0, src.width, src.height)
                fullMask.recycle()

                val outPixels = IntArray(srcPixels.size)
                for (p in outPixels.indices) {
                    val ma = (maskPixels[p] ushr 24) and 0xFF
                    val sa = (srcPixels[p] ushr 24) and 0xFF
                    outPixels[p] = (((sa * ma) / 255) shl 24) or (srcPixels[p] and 0x00FFFFFF)
                }
                val masked = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
                masked.setPixels(outPixels, 0, src.width, 0, 0, src.width, src.height)
                maskedFrames.add(masked)
                CutoutMath.computeForegroundBounds(outPixels, src.width, src.height)?.let {
                    validBoxes.add(it)
                }
                onProgress(i + 1, sourceFrames.size)
            }

            val unified = CutoutMath.unionBounds(validBoxes, baseW, baseH)
                ?: CropBounds(0, 0, baseW, baseH)
            if (unified.left == 0 && unified.top == 0 && unified.right == baseW && unified.bottom == baseH) {
                return maskedFrames to unified
            }
            val cropped = maskedFrames.map { masked ->
                Bitmap.createBitmap(masked, unified.left, unified.top, unified.width, unified.height).also {
                    masked.recycle()
                }
            }
            return cropped to unified
        }

        fun composeCutoutFromMask(source: Bitmap, mask: Bitmap): Bitmap =
            composeCutoutFromMaskWithBounds(source, mask).first

        fun composeCutoutFromMaskWithBounds(source: Bitmap, mask: Bitmap): Pair<Bitmap, CropBounds> {
            val w = source.width
            val h = source.height
            val alignedMask = if (mask.width == w && mask.height == h) {
                mask
            } else {
                Bitmap.createScaledBitmap(mask, w, h, true)
            }
            val srcPixels = IntArray(w * h)
            val maskPixels = IntArray(w * h)
            source.getPixels(srcPixels, 0, w, 0, 0, w, h)
            alignedMask.getPixels(maskPixels, 0, w, 0, 0, w, h)
            if (alignedMask !== mask) alignedMask.recycle()

            val outPixels = IntArray(w * h)
            for (i in outPixels.indices) {
                val maskAlpha = (maskPixels[i] ushr 24) and 0xFF
                val srcAlpha = (srcPixels[i] ushr 24) and 0xFF
                val combinedAlpha = (srcAlpha * maskAlpha) / 255
                outPixels[i] = (combinedAlpha shl 24) or (srcPixels[i] and 0x00FFFFFF)
            }

            val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            full.setPixels(outPixels, 0, w, 0, 0, w, h)
            val bounds = CutoutMath.computeForegroundBounds(outPixels, w, h)
                ?: CropBounds(0, 0, w, h)
            val result = if (bounds.left == 0 && bounds.top == 0 && bounds.right == w && bounds.bottom == h) {
                full
            } else {
                Bitmap.createBitmap(full, bounds.left, bounds.top, bounds.width, bounds.height).also {
                    full.recycle()
                }
            }
            return result to bounds
        }
    }
}
