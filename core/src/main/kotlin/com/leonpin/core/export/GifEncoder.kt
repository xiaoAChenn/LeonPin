package com.leonpin.core.export

import java.io.OutputStream

class GifEncoder(
    private val width: Int,
    private val height: Int,
    private val delayMs: Int = 83,
) {
    private val frames = mutableListOf<EncodedFrame>()

    init {
        require(width in 1..65535) { "width must be in 1..65535" }
        require(height in 1..65535) { "height must be in 1..65535" }
        require(delayMs >= 0) { "delayMs must be non-negative" }
    }

    fun addFrame(argbPixels: IntArray) {
        require(argbPixels.size == width * height) {
            "Expected ${width * height} pixels, got ${argbPixels.size}"
        }
        val quantized = quantizeFrame(argbPixels)
        frames.add(quantized)
    }

    fun finish(output: OutputStream) {
        // GIF89a header
        output.write(GIF89A_HEADER)

        // Logical Screen Descriptor (no Global Color Table; each frame carries a 256-color LCT)
        writeShortLE(output, width)
        writeShortLE(output, height)
        output.write(0x70) // GCT=0, colorRes=7 (8 bits/channel), sort=0, size=0
        output.write(0x00) // background color index
        output.write(0x00) // pixel aspect ratio

        // Netscape 2.0 Application Extension for infinite looping
        output.write(NETSCAPE_LOOP_EXT)

        val delayCentis = (delayMs / 10).coerceAtLeast(2).coerceAtMost(65535)

        for (frame in frames) {
            // Graphic Control Extension
            output.write(0x21)
            output.write(0xF9)
            output.write(0x04) // block size
            output.write(0x04) // disposal=1 (do not dispose), no transparency
            writeShortLE(output, delayCentis)
            output.write(0x00) // transparent color index
            output.write(0x00) // block terminator

            // Image Descriptor
            output.write(0x2C)
            writeShortLE(output, 0) // left
            writeShortLE(output, 0) // top
            writeShortLE(output, width)
            writeShortLE(output, height)
            output.write(0x87) // LCT=1, interlace=0, sort=0, LCT size=7 (256 colors)

            // Local Color Table (256 * 3 bytes)
            output.write(frame.palette)

            // LZW Image Data (minCodeSize = 8)
            output.write(LZW_MIN_CODE_SIZE)
            encodeLzw(frame.indices, output)
            output.write(0x00) // block terminator
        }

        // GIF Trailer
        output.write(0x3B)
        output.flush()
    }

    private class EncodedFrame(
        val palette: ByteArray,
        val indices: ByteArray,
    )

    private class ColorBox(
        val colors: IntArray,
        val start: Int,
        val end: Int,
        val hist: IntArray,
    ) {
        var rMin = 31
        var rMax = 0
        var gMin = 31
        var gMax = 0
        var bMin = 31
        var bMax = 0
        var population = 0

        init {
            for (i in start until end) {
                val c = colors[i]
                val r = (c ushr 10) and 0x1F
                val g = (c ushr 5) and 0x1F
                val b = c and 0x1F
                if (r < rMin) rMin = r
                if (r > rMax) rMax = r
                if (g < gMin) gMin = g
                if (g > gMax) gMax = g
                if (b < bMin) bMin = b
                if (b > bMax) bMax = b
                population += hist[c]
            }
        }

        val count: Int get() = end - start
        val canSplit: Boolean get() = count > 1 && longestRange() > 0

        fun longestRange(): Int = maxOf(rMax - rMin, gMax - gMin, bMax - bMin)

        fun priority(): Long = longestRange().toLong() * population.toLong()

        fun split(): Pair<ColorBox, ColorBox> {
            val rRange = rMax - rMin
            val gRange = gMax - gMin
            val bRange = bMax - bMin
            val shift = when {
                rRange >= gRange && rRange >= bRange -> 10
                gRange >= bRange -> 5
                else -> 0
            }

            // Bucket-sort slice [start, end) by 5-bit channel (0..31)
            val counts = IntArray(32)
            for (i in start until end) {
                counts[(colors[i] ushr shift) and 0x1F]++
            }
            val offsets = IntArray(32)
            var acc = 0
            for (k in 0 until 32) {
                offsets[k] = acc
                acc += counts[k]
            }
            val tmp = IntArray(end - start)
            for (i in start until end) {
                val c = colors[i]
                val ch = (c ushr shift) and 0x1F
                tmp[offsets[ch]++] = c
            }
            tmp.copyInto(colors, destinationOffset = start)

            val halfPop = population / 2
            var running = 0
            var mid = start + 1
            for (i in start until end - 1) {
                running += hist[colors[i]]
                if (running >= halfPop) {
                    mid = i + 1
                    break
                }
            }
            if (mid <= start) mid = start + 1
            if (mid >= end) mid = end - 1

            return ColorBox(colors, start, mid, hist) to ColorBox(colors, mid, end, hist)
        }

        fun averageRgb(): Triple<Int, Int, Int> {
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var total = 0L
            for (i in start until end) {
                val c = colors[i]
                val w = hist[c].toLong()
                val r = ((c ushr 10) and 0x1F) * 255 / 31
                val g = ((c ushr 5) and 0x1F) * 255 / 31
                val b = (c and 0x1F) * 255 / 31
                rSum += r * w
                gSum += g * w
                bSum += b * w
                total += w
            }
            if (total == 0L) return Triple(0, 0, 0)
            return Triple(
                (rSum / total).toInt().coerceIn(0, 255),
                (gSum / total).toInt().coerceIn(0, 255),
                (bSum / total).toInt().coerceIn(0, 255),
            )
        }
    }

    private fun quantizeFrame(argbPixels: IntArray): EncodedFrame {
        val hist = IntArray(32768)
        var uniqueCount = 0
        for (px in argbPixels) {
            val idx = rgb555(px)
            if (hist[idx] == 0) uniqueCount++
            hist[idx]++
        }

        val uniqueColors = IntArray(uniqueCount)
        var u = 0
        for (i in hist.indices) {
            if (hist[i] > 0) uniqueColors[u++] = i
        }

        val boxes = mutableListOf(ColorBox(uniqueColors, 0, uniqueCount, hist))
        while (boxes.size < 256) {
            var bestIdx = -1
            var bestScore = -1L
            for (i in boxes.indices) {
                val box = boxes[i]
                if (box.canSplit) {
                    val score = box.priority()
                    if (score > bestScore) {
                        bestScore = score
                        bestIdx = i
                    }
                }
            }
            if (bestIdx < 0) break
            val target = boxes.removeAt(bestIdx)
            val (a, b) = target.split()
            boxes.add(a)
            boxes.add(b)
        }

        val palette = ByteArray(256 * 3)
        val lut = ByteArray(32768)
        for (pIdx in boxes.indices) {
            val box = boxes[pIdx]
            val (r, g, b) = box.averageRgb()
            val base = pIdx * 3
            palette[base] = r.toByte()
            palette[base + 1] = g.toByte()
            palette[base + 2] = b.toByte()
            val pByte = pIdx.toByte()
            for (i in box.start until box.end) {
                lut[box.colors[i]] = pByte
            }
        }

        val indices = ByteArray(argbPixels.size)
        for (i in argbPixels.indices) {
            indices[i] = lut[rgb555(argbPixels[i])]
        }

        return EncodedFrame(palette = palette, indices = indices)
    }

    private fun rgb555(argb: Int): Int {
        val r5 = (argb ushr 19) and 0x1F
        val g5 = (argb ushr 11) and 0x1F
        val b5 = (argb ushr 3) and 0x1F
        return (r5 shl 10) or (g5 shl 5) or b5
    }

    private fun encodeLzw(indices: ByteArray, output: OutputStream) {
        val clearCode = 1 shl LZW_MIN_CODE_SIZE // 256
        val eoiCode = clearCode + 1 // 257
        var codeSize = LZW_MIN_CODE_SIZE + 1 // 9
        var nextCode = eoiCode + 1 // 258

        val hashKeys = IntArray(HASH_TABLE_SIZE) { -1 }
        val hashVals = IntArray(HASH_TABLE_SIZE)

        val bitWriter = GifSubBlockBitWriter(output)
        bitWriter.writeCode(clearCode, codeSize)

        if (indices.isEmpty()) {
            bitWriter.writeCode(eoiCode, codeSize)
            bitWriter.flush()
            return
        }

        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            var slot = ((key * 2654435761L).toInt() and 0x7FFFFFFF) % HASH_TABLE_SIZE
            var found = -1

            while (hashKeys[slot] != -1) {
                if (hashKeys[slot] == key) {
                    found = hashVals[slot]
                    break
                }
                slot++
                if (slot == HASH_TABLE_SIZE) slot = 0
            }

            if (found != -1) {
                prefix = found
            } else {
                bitWriter.writeCode(prefix, codeSize)
                if (nextCode < MAX_LZW_CODES) {
                    if (nextCode == (1 shl codeSize) && codeSize < 12) {
                        codeSize++
                    }
                    hashKeys[slot] = key
                    hashVals[slot] = nextCode++
                } else {
                    bitWriter.writeCode(clearCode, codeSize)
                    hashKeys.fill(-1)
                    codeSize = LZW_MIN_CODE_SIZE + 1
                    nextCode = eoiCode + 1
                }
                prefix = k
            }
        }

        bitWriter.writeCode(prefix, codeSize)
        if (nextCode == (1 shl codeSize) && codeSize < 12) {
            codeSize++
        }
        bitWriter.writeCode(eoiCode, codeSize)
        bitWriter.flush()
    }

    private class GifSubBlockBitWriter(private val output: OutputStream) {
        private val block = ByteArray(255)
        private var blockLen = 0
        private var bitBuf = 0
        private var bitCount = 0

        fun writeCode(code: Int, width: Int) {
            bitBuf = bitBuf or (code shl bitCount)
            bitCount += width
            while (bitCount >= 8) {
                emitByte(bitBuf and 0xFF)
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        fun flush() {
            if (bitCount > 0) {
                emitByte(bitBuf and 0xFF)
                bitBuf = 0
                bitCount = 0
            }
            if (blockLen > 0) {
                flushBlock()
            }
        }

        private fun emitByte(b: Int) {
            block[blockLen++] = b.toByte()
            if (blockLen == 255) {
                flushBlock()
            }
        }

        private fun flushBlock() {
            output.write(blockLen)
            output.write(block, 0, blockLen)
            blockLen = 0
        }
    }

    private fun writeShortLE(output: OutputStream, value: Int) {
        output.write(value and 0xFF)
        output.write((value ushr 8) and 0xFF)
    }

    companion object {
        private const val LZW_MIN_CODE_SIZE = 8
        private const val MAX_LZW_CODES = 4096
        private const val HASH_TABLE_SIZE = 8191

        private val GIF89A_HEADER = byteArrayOf(
            'G'.code.toByte(),
            'I'.code.toByte(),
            'F'.code.toByte(),
            '8'.code.toByte(),
            '9'.code.toByte(),
            'a'.code.toByte(),
        )

        private val NETSCAPE_LOOP_EXT = byteArrayOf(
            0x21, 0xFF.toByte(), 0x0B,
            'N'.code.toByte(), 'E'.code.toByte(), 'T'.code.toByte(), 'S'.code.toByte(),
            'C'.code.toByte(), 'A'.code.toByte(), 'P'.code.toByte(), 'E'.code.toByte(),
            '2'.code.toByte(), '.'.code.toByte(), '0'.code.toByte(),
            0x03, 0x01, 0x00, 0x00, 0x00,
        )
    }
}
