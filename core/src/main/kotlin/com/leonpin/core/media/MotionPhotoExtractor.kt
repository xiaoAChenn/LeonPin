package com.leonpin.core.media

import java.nio.charset.StandardCharsets

data class MotionPhotoInfo(
    val stillLength: Int,
    val mp4Offset: Int,
    val mp4Length: Int,
)

object MotionPhotoExtractor {
    private val XMP_HEADER = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(StandardCharsets.ISO_8859_1)

    private val MICRO_VIDEO_OFFSET_ATTR = Regex("""MicroVideoOffset\s*=\s*"(\d+)"""")
    private val MICRO_VIDEO_OFFSET_ELEM = Regex("""MicroVideoOffset>(\d+)<""")
    private val ITEM_BLOCK = Regex("""<[^>]*Container:Item\b([^>]*)/?>""")
    private val ITEM_MIME_VIDEO = Regex("""Item:Mime\s*=\s*"video/(?:mp4|quicktime)"""", RegexOption.IGNORE_CASE)
    private val ITEM_LENGTH_ATTR = Regex("""Item:Length\s*=\s*"(\d+)"""")
    private val ITEM_LENGTH_ELEM = Regex(
        """Item:Mime>\s*video/(?:mp4|quicktime)\s*</[^>]+>.*?Item:Length>\s*(\d+)\s*</[^>]+>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun detect(jpegBytes: ByteArray): MotionPhotoInfo? {
        if (jpegBytes.size < 16) return null
        if (jpegBytes[0] != 0xFF.toByte() || jpegBytes[1] != 0xD8.toByte()) return null

        val scanResult = scanJpegStructure(jpegBytes)

        for (xmp in scanResult.xmpPackets) {
            parseXmpVideoLength(xmp)?.let { length ->
                val offset = jpegBytes.size - length
                if (isValidMp4Start(jpegBytes, offset, length)) {
                    val stillLen = if (scanResult.eoiEnd in 2..offset) scanResult.eoiEnd else offset
                    return MotionPhotoInfo(
                        stillLength = stillLen,
                        mp4Offset = offset,
                        mp4Length = length,
                    )
                }
            }
        }

        val searchStart = if (scanResult.eoiEnd in 2 until jpegBytes.size) {
            scanResult.eoiEnd
        } else {
            return null
        }

        val fallbackOffset = findFtypBoxOffset(jpegBytes, searchStart) ?: return null
        val mp4Length = jpegBytes.size - fallbackOffset
        if (!isValidMp4Start(jpegBytes, fallbackOffset, mp4Length)) return null

        return MotionPhotoInfo(
            stillLength = searchStart,
            mp4Offset = fallbackOffset,
            mp4Length = mp4Length,
        )
    }

    fun extractMp4(jpegBytes: ByteArray): ByteArray? {
        val info = detect(jpegBytes) ?: return null
        if (info.mp4Offset < 0 || info.mp4Length <= 0) return null
        val end = info.mp4Offset.toLong() + info.mp4Length.toLong()
        if (end > jpegBytes.size.toLong()) return null
        return jpegBytes.copyOfRange(info.mp4Offset, end.toInt())
    }

    private data class JpegScanResult(
        val xmpPackets: List<String>,
        val eoiEnd: Int,
    )

    private fun scanJpegStructure(bytes: ByteArray): JpegScanResult {
        val xmpPackets = mutableListOf<String>()
        var pos = 2
        val len = bytes.size

        while (pos + 1 < len) {
            if (bytes[pos] != 0xFF.toByte()) {
                break
            }
            while (pos < len && bytes[pos] == 0xFF.toByte()) {
                pos++
            }
            if (pos >= len) break

            val marker = bytes[pos].toInt() and 0xFF
            pos++

            if (marker == 0xD9) {
                return JpegScanResult(xmpPackets, pos)
            }
            if (marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7) {
                continue
            }

            if (pos + 1 >= len) break
            val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
            if (segLen < 2 || pos + segLen > len) break

            if (marker == 0xE1) {
                val payloadStart = pos + 2
                val payloadLen = segLen - 2
                if (payloadLen > XMP_HEADER.size && startsWith(bytes, payloadStart, XMP_HEADER)) {
                    val xmpStart = payloadStart + XMP_HEADER.size
                    val xmpLen = payloadLen - XMP_HEADER.size
                    xmpPackets.add(String(bytes, xmpStart, xmpLen, StandardCharsets.UTF_8))
                }
            }

            pos += segLen

            if (marker == 0xDA) {
                val eoiEnd = findEntropyEoi(bytes, pos)
                return JpegScanResult(xmpPackets, eoiEnd)
            }
        }

        return JpegScanResult(xmpPackets, -1)
    }

    private fun findEntropyEoi(bytes: ByteArray, start: Int): Int {
        var i = start
        val limit = bytes.size - 1
        while (i < limit) {
            if (bytes[i] == 0xFF.toByte()) {
                val next = bytes[i + 1].toInt() and 0xFF
                if (next == 0x00 || next in 0xD0..0xD7) {
                    i += 2
                    continue
                }
                if (next == 0xFF) {
                    i++
                    continue
                }
                if (next == 0xD9) {
                    return i + 2
                }
            }
            i++
        }
        return -1
    }

    private fun parseXmpVideoLength(xmp: String): Int? {
        MICRO_VIDEO_OFFSET_ATTR.find(xmp)?.groupValues?.get(1)?.toIntOrNull()?.let {
            if (it > 0) return it
        }
        MICRO_VIDEO_OFFSET_ELEM.find(xmp)?.groupValues?.get(1)?.toIntOrNull()?.let {
            if (it > 0) return it
        }
        for (match in ITEM_BLOCK.findAll(xmp)) {
            val attrs = match.groupValues[1]
            if (ITEM_MIME_VIDEO.containsMatchIn(attrs)) {
                val len = ITEM_LENGTH_ATTR.find(attrs)?.groupValues?.get(1)?.toIntOrNull()
                if (len != null && len > 0) return len
            }
        }
        ITEM_LENGTH_ELEM.find(xmp)?.groupValues?.get(1)?.toIntOrNull()?.let {
            if (it > 0) return it
        }
        return null
    }

    private fun findFtypBoxOffset(bytes: ByteArray, searchStart: Int): Int? {
        val last = bytes.size - 8
        var i = searchStart + 4
        while (i <= last) {
            if (bytes[i] == 'f'.code.toByte() &&
                bytes[i + 1] == 't'.code.toByte() &&
                bytes[i + 2] == 'y'.code.toByte() &&
                bytes[i + 3] == 'p'.code.toByte()
            ) {
                val boxStart = i - 4
                val remaining = bytes.size - boxStart
                if (isValidMp4Start(bytes, boxStart, remaining)) {
                    return boxStart
                }
            }
            i++
        }
        return null
    }

    private fun isValidMp4Start(bytes: ByteArray, offset: Int, length: Int): Boolean {
        if (offset < 2 || length < 12) return false
        if (offset.toLong() + length.toLong() > bytes.size.toLong()) return false
        if (bytes[offset + 4] != 'f'.code.toByte() ||
            bytes[offset + 5] != 't'.code.toByte() ||
            bytes[offset + 6] != 'y'.code.toByte() ||
            bytes[offset + 7] != 'p'.code.toByte()
        ) {
            return false
        }
        val boxSize = ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
        if (boxSize < 12 || boxSize > length) return false

        for (bIdx in offset + 8 until offset + 12) {
            val ch = bytes[bIdx].toInt() and 0xFF
            if (ch !in 0x20..0x7E) return false
        }
        return true
    }

    private fun startsWith(data: ByteArray, offset: Int, prefix: ByteArray): Boolean {
        if (offset + prefix.size > data.size) return false
        for (i in prefix.indices) {
            if (data[offset + i] != prefix[i]) return false
        }
        return true
    }
}
