package com.leonpin.app.media

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal object ExifFormatter {
    fun formatCoordinates(lat: Double, lon: Double): String? {
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat < -90.0 || lat > 90.0 || lon < -180.0 || lon > 180.0) return null
        val latDir = if (lat >= 0.0) "N" else "S"
        val lonDir = if (lon >= 0.0) "E" else "W"
        return String.format(Locale.US, "%.2f°%s  %.2f°%s", abs(lat), latDir, abs(lon), lonDir)
    }

    /**
     * Formats EXIF timestamps like "2026:12:25 16:50:12" into "2026.12.25  16:50".
     */
    fun formatDateTime(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.length < 10) return null
        val datePart = trimmed.substring(0, 10).replace(':', '.').replace('-', '.')
        val timePart = if (trimmed.length >= 16) trimmed.substring(11, 16) else null
        return if (!timePart.isNullOrBlank()) "$datePart  $timePart" else datePart
    }

    /**
     * Parses EXIF focal length values like "24", "24/1", "4250/1000", or "24.0".
     */
    fun formatFocalLength(focal35mm: String?, rawFocal: String?): String? {
        val mm35 = parsePositiveNumber(focal35mm)
        if (mm35 != null && mm35 >= 1.0) {
            return "${mm35.roundToInt()} MM"
        }
        val raw = parsePositiveNumber(rawFocal) ?: return null
        if (raw < 0.5) return null
        return if (raw < 10.0) {
            String.format(Locale.US, "%.1f MM", raw)
        } else {
            "${raw.roundToInt()} MM"
        }
    }

    private fun parsePositiveNumber(text: String?): Double? {
        val s = text?.trim().orEmpty()
        if (s.isEmpty()) return null
        if ('/' in s) {
            val parts = s.split('/')
            if (parts.size == 2) {
                val num = parts[0].trim().toDoubleOrNull() ?: return null
                val den = parts[1].trim().toDoubleOrNull() ?: return null
                if (den == 0.0) return null
                val value = num / den
                return if (value.isFinite() && value > 0.0) value else null
            }
        }
        val value = s.toDoubleOrNull() ?: return null
        return if (value.isFinite() && value > 0.0) value else null
    }
}
