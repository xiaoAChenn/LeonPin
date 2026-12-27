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
            rawMasks320.add(generateMask320Bytes(rgb320))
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

    private fun buildRefinedMask320(rgb320: IntArray): FloatArray? {
        val rawMask = runOnnxInferenceFromRgb320(rgb320) ?: return null
        val expected = MODEL_INPUT_SIZE * MODEL_INPUT_SIZE
        if (rawMask.size < expected) return null
        val normMask = CutoutMath.normalizeMask(rawMask)
        val guidedMask = CutoutMath.guidedRefineMask(
            guideArgb = rgb320,
            mask = normMask,
            width = MODEL_INPUT_SIZE,
            height = MODEL_INPUT_SIZE,
        )
        return CutoutMath.filterDominantComponents(
            mask = guidedMask,
            width = MODEL_INPUT_SIZE,
            height = MODEL_INPUT_SIZE,
        )
    }

    private fun generateMask320Bytes(rgb320: IntArray): ByteArray {
        val refinedMask = buildRefinedMask320(rgb320)
        val expected = MODEL_INPUT_SIZE * MODEL_INPUT_SIZE

        if (refinedMask != null && refinedMask.size >= expected) {
            val bytes = ByteArray(expected) { idx ->
                CutoutMath.featherAlpha(refinedMask[idx]).toByte()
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
        val rgb320 = sampleRgb320(working)
        val refinedMask = buildRefinedMask320(rgb320)
        val w = working.width
        val h = working.height

        if (refinedMask != null && refinedMask.size >= MODEL_INPUT_SIZE * MODEL_INPUT_SIZE) {
            val maskPixels320 = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE) { idx ->
                val a = CutoutMath.featherAlpha(refinedMask[idx])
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

    private fun runOnnxInferenceFromRgb320(pixels320: IntArray): FloatArray? {
        val runtime = ensureSession() ?: return null
        val (ortEnv, ortSession, firstInput) = runtime

        val inputNchw = CutoutMath.preprocessRgbToNchw(pixels320, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE)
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
            val maskedBuffers = ArrayList<IntArray>(sourceFrames.size)
            val frameDims = ArrayList<Pair<Int, Int>>(sourceFrames.size)
            val validBoxes = ArrayList<CropBounds>(sourceFrames.size)
            var scratchSrc = IntArray(baseW * baseH)
            var scratchMask = IntArray(baseW * baseH)

            for (i in sourceFrames.indices) {
                val src = sourceFrames[i]
                val w = src.width
                val h = src.height
                val len = w * h
                if (scratchSrc.size < len) {
                    scratchSrc = IntArray(len)
                    scratchMask = IntArray(len)
                }

                val maskBytes = masks320.getOrElse(i) { masks320.last() }
                val smallMask = maskBytesToBitmap(maskBytes, maskWidth, maskHeight)
                val fullMask = if (w == maskWidth && h == maskHeight) {
                    smallMask
                } else {
                    Bitmap.createScaledBitmap(smallMask, w, h, true).also {
                        smallMask.recycle()
                    }
                }
                src.getPixels(scratchSrc, 0, w, 0, 0, w, h)
                fullMask.getPixels(scratchMask, 0, w, 0, 0, w, h)
                fullMask.recycle()

                val outPixels = IntArray(len)
                for (p in 0 until len) {
                    val ma = (scratchMask[p] ushr 24) and 0xFF
                    val sa = (scratchSrc[p] ushr 24) and 0xFF
                    outPixels[p] = (((sa * ma) / 255) shl 24) or (scratchSrc[p] and 0x00FFFFFF)
                }
                maskedBuffers.add(outPixels)
                frameDims.add(w to h)
                CutoutMath.computeForegroundBounds(outPixels, w, h)?.let {
                    validBoxes.add(it)
                }
                onProgress(i + 1, sourceFrames.size)
            }

            val unified = CutoutMath.unionBounds(validBoxes, baseW, baseH)
                ?: CropBounds(0, 0, baseW, baseH)
            val isBottomTruncated = unified.bottom >= baseH - 2

            val croppedFrames = ArrayList<Bitmap>(maskedBuffers.size)
            for (i in maskedBuffers.indices) {
                val fullPixels = maskedBuffers[i]
                val (w, h) = frameDims[i]
                val left = unified.left.coerceIn(0, (w - 1).coerceAtLeast(0))
                val top = unified.top.coerceIn(0, (h - 1).coerceAtLeast(0))
                val right = unified.right.coerceIn(left + 1, w)
                val bottom = unified.bottom.coerceIn(top + 1, h)
                val cw = right - left
                val ch = bottom - top

                val croppedPixels = if (left == 0 && top == 0 && right == w && bottom == h) {
                    fullPixels
                } else {
                    IntArray(cw * ch).also { dst ->
                        for (row in 0 until ch) {
                            System.arraycopy(fullPixels, (top + row) * w + left, dst, row * cw, cw)
                        }
                    }
                }
                CutoutMath.decontaminateEdgeColors(croppedPixels, cw, ch)
                CutoutMath.applyBottomTruncationFade(croppedPixels, cw, ch, isBottomTruncated)

                val bmp = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
                bmp.setPixels(croppedPixels, 0, cw, 0, 0, cw, ch)
                croppedFrames.add(bmp)
            }
            return croppedFrames to unified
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

            val bounds = CutoutMath.computeForegroundBounds(outPixels, w, h)
                ?: CropBounds(0, 0, w, h)
            val cw = bounds.width
            val ch = bounds.height
            val croppedPixels = if (bounds.left == 0 && bounds.top == 0 && bounds.right == w && bounds.bottom == h) {
                outPixels
            } else {
                IntArray(cw * ch).also { dst ->
                    for (row in 0 until ch) {
                        System.arraycopy(
                            outPixels,
                            (bounds.top + row) * w + bounds.left,
                            dst,
                            row * cw,
                            cw,
                        )
                    }
                }
            }
            CutoutMath.decontaminateEdgeColors(croppedPixels, cw, ch)
            val isBottomTruncated = bounds.bottom >= h - 2
            CutoutMath.applyBottomTruncationFade(croppedPixels, cw, ch, isBottomTruncated)

            val result = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
            result.setPixels(croppedPixels, 0, cw, 0, 0, cw, ch)
            return result to bounds
        }
    }
}
