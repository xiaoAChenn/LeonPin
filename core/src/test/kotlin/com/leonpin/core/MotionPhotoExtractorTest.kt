package com.leonpin.core.media

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class MotionPhotoExtractorTest {

    private fun fakeMp4(payloadSize: Int = 64): ByteArray {
        val out = ByteArrayOutputStream()
        // ftyp box: size=20, type="ftyp", brand="isom", minor=0, compat="mp42"
        out.write(byteArrayOf(0, 0, 0, 20))
        out.write("ftypisom".toByteArray(StandardCharsets.ISO_8859_1))
        out.write(byteArrayOf(0, 0, 0, 0))
        out.write("mp42".toByteArray(StandardCharsets.ISO_8859_1))
        // mdat box
        val mdatSize = payloadSize + 8
        out.write(
            byteArrayOf(
                ((mdatSize ushr 24) and 0xFF).toByte(),
                ((mdatSize ushr 16) and 0xFF).toByte(),
                ((mdatSize ushr 8) and 0xFF).toByte(),
                (mdatSize and 0xFF).toByte(),
            ),
        )
        out.write("mdat".toByteArray(StandardCharsets.ISO_8859_1))
        out.write(ByteArray(payloadSize) { (it and 0xFF).toByte() })
        return out.toByteArray()
    }

    private fun fakeJpeg(
        xmpXml: String? = null,
        includeFakeThumbnailEoiInExif: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        // SOI
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))

        if (includeFakeThumbnailEoiInExif) {
            // APP1 EXIF segment containing a thumbnail FF D8 ... FF D9
            val exifPayload = byteArrayOf(
                'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0,
                0xFF.toByte(), 0xD8.toByte(), 0x11, 0x22, 0xFF.toByte(), 0xD9.toByte(),
            )
            val segLen = exifPayload.size + 2
            out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (segLen ushr 8).toByte(), (segLen and 0xFF).toByte()))
            out.write(exifPayload)
        }

        if (xmpXml != null) {
            val header = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(StandardCharsets.ISO_8859_1)
            val body = xmpXml.toByteArray(StandardCharsets.UTF_8)
            val segLen = header.size + body.size + 2
            out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (segLen ushr 8).toByte(), (segLen and 0xFF).toByte()))
            out.write(header)
            out.write(body)
        }

        // SOS segment with 4-byte payload, followed by entropy data (including stuffed 0xFF 0x00) and EOI
        out.write(byteArrayOf(0xFF.toByte(), 0xDA.toByte(), 0x00, 0x06, 0x01, 0x02, 0x03, 0x04))
        out.write(byteArrayOf(0x12, 0xFF.toByte(), 0x00, 0x34, 0xFF.toByte(), 0xD0.toByte(), 0x56))
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    @Test
    fun `detects Google GCamera MicroVideoOffset XMP motion photo`() {
        val mp4 = fakeMp4(120)
        val xmp = """<x:xmpmeta><rdf:Description GCamera:MicroVideo="1" GCamera:MicroVideoOffset="${mp4.size}"/></x:xmpmeta>"""
        val jpeg = fakeJpeg(xmpXml = xmp, includeFakeThumbnailEoiInExif = true)
        val combined = jpeg + mp4

        val info = MotionPhotoExtractor.detect(combined)
        assertNotNull(info)
        assertEquals(jpeg.size, info!!.stillLength)
        assertEquals(jpeg.size, info.mp4Offset)
        assertEquals(mp4.size, info.mp4Length)
        assertArrayEquals(mp4, MotionPhotoExtractor.extractMp4(combined))
    }

    @Test
    fun `detects Android Motion Photo v2 Container Item video mp4 XMP`() {
        val mp4 = fakeMp4(96)
        val xmp = """
            <x:xmpmeta>
              <Container:Directory>
                <rdf:Seq>
                  <rdf:li><Container:Item Item:Mime="image/jpeg" Item:Semantic="Primary"/></rdf:li>
                  <rdf:li><Container:Item Item:Mime="video/mp4" Item:Semantic="MotionPhoto" Item:Length="${mp4.size}"/></rdf:li>
                </rdf:Seq>
              </Container:Directory>
            </x:xmpmeta>
        """.trimIndent()
        val jpeg = fakeJpeg(xmpXml = xmp)
        val combined = jpeg + mp4

        val info = MotionPhotoExtractor.detect(combined)
        assertNotNull(info)
        assertEquals(jpeg.size, info!!.mp4Offset)
        assertEquals(mp4.size, info.mp4Length)
        assertArrayEquals(mp4, MotionPhotoExtractor.extractMp4(combined))
    }

    @Test
    fun `fallback detects Samsung or vendor marker plus ftyp after EOI without XMP`() {
        val mp4 = fakeMp4(80)
        val jpeg = fakeJpeg(xmpXml = null, includeFakeThumbnailEoiInExif = true)
        val vendorSeparator = "MotionPhoto_Data".toByteArray(StandardCharsets.ISO_8859_1)
        val combined = jpeg + vendorSeparator + mp4

        val info = MotionPhotoExtractor.detect(combined)
        assertNotNull(info)
        assertEquals(jpeg.size, info!!.stillLength)
        assertEquals(jpeg.size + vendorSeparator.size, info.mp4Offset)
        assertEquals(mp4.size, info.mp4Length)
        assertArrayEquals(mp4, MotionPhotoExtractor.extractMp4(combined))
    }

    @Test
    fun `returns null safely on plain JPEG, empty, truncated, or corrupt inputs`() {
        assertNull(MotionPhotoExtractor.detect(ByteArray(0)))
        assertNull(MotionPhotoExtractor.detect(byteArrayOf(0x00, 0x01, 0x02)))
        assertNull(MotionPhotoExtractor.detect(fakeJpeg()))
        assertNull(MotionPhotoExtractor.extractMp4(fakeJpeg()))

        // Corrupt XMP claiming huge MicroVideoOffset beyond file size
        val badXmp = """<rdf:Description GCamera:MicroVideoOffset="9999999"/>"""
        assertNull(MotionPhotoExtractor.detect(fakeJpeg(xmpXml = badXmp)))

        // Truncated APP1 segment length
        val truncated = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x7F, 0xFF.toByte(), 0x00)
        assertNull(MotionPhotoExtractor.detect(truncated))
    }
}
