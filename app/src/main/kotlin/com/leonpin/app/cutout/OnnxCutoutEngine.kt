package com.leonpin.app.cutout

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.leonpin.app.media.AssetStoreMath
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
        val cropped = composeCutoutFromMask(working, autoMask)
        CutoutBundle(
            source = working,
            autoMask = autoMask,
            croppedResult = cropped,
        )
    }

    suspend fun cutoutFrames(
        frames: List<Bitmap>,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
    ): List<Bitmap> = withContext(Dispatchers.Default) {
        if (frames.isEmpty()) return@withContext emptyList()
        if (frames.size == 1) {
            val single = cutoutBitmap(frames.first())
            onProgress(1, 1)
            return@withContext listOf(single)
        }

        val firstWorking = prepareWorkingBitmap(frames.first(), MAX_DYNAMIC_DIM)
        val baseW = firstWorking.width
        val baseH = firstWorking.height

        val maskedFrames = ArrayList<Bitmap>(frames.size)
        val validBoxes = ArrayList<CropBounds>(frames.size)

        frames.forEachIndexed { index, frame ->
            val working = if (index == 0) {
                firstWorking
            } else {
                normalizeFrameSize(frame, baseW, baseH)
            }
            val (masked, box) = runMaskOnWorkingBitmap(working)
            maskedFrames.add(masked)
            if (box != null) {
                validBoxes.add(box)
            }
            onProgress(index + 1, frames.size)
        }

        val unified = CutoutMath.unionBounds(validBoxes, baseW, baseH)
            ?: CropBounds(0, 0, baseW, baseH)

        if (unified.left == 0 && unified.top == 0 && unified.right == baseW && unified.bottom == baseH) {
            return@withContext maskedFrames
        }

        maskedFrames.map { masked ->
            Bitmap.createBitmap(
                masked,
                unified.left,
                unified.top,
                unified.width,
                unified.height,
            )
        }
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

        fun composeCutoutFromMask(source: Bitmap, mask: Bitmap): Bitmap {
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
            return if (bounds.left == 0 && bounds.top == 0 && bounds.right == w && bounds.bottom == h) {
                full
            } else {
                Bitmap.createBitmap(full, bounds.left, bounds.top, bounds.width, bounds.height).also {
                    full.recycle()
                }
            }
        }
    }
}
