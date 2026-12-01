package com.example.ui

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object DateUtils {
    fun formatMediaDate(
        timestamp: Long?,
        offset: String?,
        formatString: String = "dd.MM.yyyy HH:mm:ss",
        unknownLabel: String = "Unknown"
    ): String {
        if (timestamp == null || timestamp <= 0L) return unknownLabel
        val ms = if (timestamp < 10000000000L) timestamp * 1000L else timestamp
        return try {
            val sdf = SimpleDateFormat(formatString, Locale.getDefault())
            
            // If offset is provided (e.g., "+02:00"), use it. Otherwise fallback to UTC to prevent shifting.
            if (!offset.isNullOrEmpty()) {
                sdf.timeZone = TimeZone.getTimeZone("GMT$offset")
            } else {
                sdf.timeZone = TimeZone.getTimeZone("UTC")
            }
            
            sdf.format(Date(ms))
        } catch (e: Exception) {
            unknownLabel
        }
    }

    fun getLocalTimeMs(timestamp: Long?, offset: String?): Long {
        if (timestamp == null || timestamp <= 0L) return 0L
        val ms = if (timestamp < 10000000000L) timestamp * 1000L else timestamp
        if (offset.isNullOrEmpty()) return ms

        try {
            if (offset.length >= 5 && (offset.startsWith("+") || offset.startsWith("-"))) {
                val parts = offset.substring(1).split(":")
                val hours = Math.abs(parts[0].toInt())
                val minutes = if (parts.size > 1) parts[1].toInt() else 0
                val totalOffsetMinutes = hours * 60 + minutes
                val sign = if (offset.startsWith("-")) -1 else 1
                return ms + (sign * totalOffsetMinutes * 60 * 1000L)
            }
        } catch (e: Exception) {
            // Ignore format errors and fallback to base ms
        }
        return ms
    }

    /**
     * Allocation-free civil-from-days conversion (Howard Hinnant algorithm) returning
     * packed `(year << 8) | month` in UTC, avoiding thousands of Calendar allocations
     * during View-by-Date grouping and filtering.
     */
    fun getUtcYearAndMonth(timestamp: Long): Long {
        if (timestamp <= 0L) return 0L
        val ms = if (timestamp < 10_000_000_000L) timestamp * 1000L else timestamp
        val z = Math.floorDiv(ms, 86_400_000L) + 719468L
        val era = Math.floorDiv(z, 146097L)
        val doe = z - era * 146097L
        val yoe = (doe - doe / 1460L + doe / 36524L - doe / 146096L) / 365L
        val y = yoe + era * 400L
        val doy = doe - (365L * yoe + yoe / 4L - yoe / 100L)
        val mp = (5L * doy + 2L) / 153L
        val m = mp + if (mp < 10L) 3L else -9L
        val year = (y + if (m <= 2L) 1L else 0L).toInt()
        val month = m.toInt()
        return (year.toLong() shl 8) or (month.toLong() and 0xFFL)
    }

    fun getUtcYear(timestamp: Long): Int {
        val packed = getUtcYearAndMonth(timestamp)
        return if (packed == 0L) 0 else (packed ushr 8).toInt()
    }

    fun getUtcMonth(timestamp: Long): Int {
        val packed = getUtcYearAndMonth(timestamp)
        return if (packed == 0L) 0 else (packed and 0xFFL).toInt()
    }

    /**
     * Groups media into localized "MMMM yyyy" buckets using a single SimpleDateFormat instance
     * over local-adjusted timestamps, avoiding thousands of per-item formatter allocations.
     */
    fun groupMediaByMonthYear(
        mediaList: List<com.example.data.ApiMedia>,
        unknownLabel: String
    ): Map<String, List<com.example.data.ApiMedia>> {
        if (mediaList.isEmpty()) return emptyMap()
        val sdf = SimpleDateFormat("MMMM yyyy", Locale.getDefault()).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val reusableDate = Date()
        val grouped = LinkedHashMap<String, MutableList<com.example.data.ApiMedia>>()
        for (media in mediaList) {
            val localMs = getLocalTimeMs(media.metadata?.creationDate, media.metadata?.creationDateOffset)
            val key = if (localMs > 0L) {
                reusableDate.time = localMs
                try {
                    sdf.format(reusableDate)
                } catch (_: Exception) {
                    unknownLabel
                }
            } else {
                unknownLabel
            }
            grouped.getOrPut(key) { mutableListOf() }.add(media)
        }
        return grouped
    }
}
