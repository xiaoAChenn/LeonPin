package com.leonpin.core.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs

class GifEncoderTest {

    @Test
    fun `encodes valid multi-frame GIF89a readable by ImageIO with accurate colors`() {
        val width = 48
        val height = 36
        val encoder = GifEncoder(width = width, height = height, delayMs = 83)

        // Frame 0: solid red / blue split
        val frame0 = IntArray(width * height) { i ->
            val x = i % width
            if (x < width / 2) 0xFFE63946.toInt() else 0xFF1D3557.toInt()
        }
        // Frame 1: smooth multi-color gradient (exercises LZW code width growth > 9 bits)
        val frame1 = IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val r = (x * 255 / (width - 1)) and 0xFF
            val g = (y * 255 / (height - 1)) and 0xFF
            val b = ((x + y) * 255 / (width + height - 2)) and 0xFF
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        // Frame 2: noisy high-entropy frame (exercises LZW table reset / clear codes)
        val frame2 = IntArray(width * height) { i ->
            val v = (i * 1103515245 + 12345)
            (0xFF shl 24) or (v and 0x00FFFFFF)
        }

        encoder.addFrame(frame0)
        encoder.addFrame(frame1)
        encoder.addFrame(frame2)

        val out = ByteArrayOutputStream()
        encoder.finish(out)
        val bytes = out.toByteArray()

        // Verify GIF89a header, Netscape extension, and trailer
        assertEquals("GIF89a", String(bytes, 0, 6))
        assertEquals(0x3B.toByte(), bytes.last())
        assertTrue(String(bytes, Charsets.ISO_8859_1).contains("NETSCAPE2.0"))

        // Decode with JDK's real GIF ImageReader to prove LZW bitstream & blocks are 100% spec-compliant
        val readers = ImageIO.getImageReadersByFormatName("gif")
        assertTrue(readers.hasNext())
        val reader = readers.next()
        try {
            ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { iis ->
                reader.input = iis
                val numFrames = reader.getNumImages(true)
                assertEquals(3, numFrames)

                val decoded0 = reader.read(0)
                assertEquals(width, decoded0.width)
                assertEquals(height, decoded0.height)

                // Verify left half is close to #E63946 and right half is close to #1D3557
                val leftRgb = decoded0.getRGB(5, height / 2)
                assertTrue(abs(((leftRgb ushr 16) and 0xFF) - 0xE6) <= 10)
                assertTrue(abs(((leftRgb ushr 8) and 0xFF) - 0x39) <= 10)
                assertTrue(abs((leftRgb and 0xFF) - 0x46) <= 10)

                val rightRgb = decoded0.getRGB(width - 5, height / 2)
                assertTrue(abs(((rightRgb ushr 16) and 0xFF) - 0x1D) <= 10)
                assertTrue(abs(((rightRgb ushr 8) and 0xFF) - 0x35) <= 10)
                assertTrue(abs((rightRgb and 0xFF) - 0x57) <= 10)

                val decoded1 = reader.read(1)
                assertEquals(width, decoded1.width)
                val decoded2 = reader.read(2)
                assertEquals(height, decoded2.height)
            }
        } finally {
            reader.dispose()
        }
    }

    @Test
    fun `handles large noisy frame triggering LZW 12-bit clear code reset`() {
        val width = 128
        val height = 96
        val encoder = GifEncoder(width, height, delayMs = 80)
        val pixels = IntArray(width * height) { i ->
            val h = ((i * 2654435761L) xor (i.toLong() shl 7)).toInt()
            (0xFF shl 24) or (h and 0x00FFFFFF)
        }
        encoder.addFrame(pixels)

        val out = ByteArrayOutputStream()
        encoder.finish(out)
        val decoded = ImageIO.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(width, decoded.width)
        assertEquals(height, decoded.height)
    }

    @Test
    fun `rejects invalid dimensions or mismatched pixel buffer`() {
        assertThrows(IllegalArgumentException::class.java) { GifEncoder(0, 10) }
        assertThrows(IllegalArgumentException::class.java) { GifEncoder(10, -1) }
        val encoder = GifEncoder(4, 4)
        assertThrows(IllegalArgumentException::class.java) { encoder.addFrame(IntArray(10)) }
    }
}
