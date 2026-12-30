package com.example

import com.example.ui.DateUtils
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class DateUtilsTest {

    @Test
    fun testFormatMediaDate_validTimestamp() {
        // Timestamp for 2024-05-15 12:00:00 UTC
        val ts = 1715774400000L
        val formatted = DateUtils.formatMediaDate(ts, null, "yyyy-MM")
        assertEquals("2024-05", formatted)

        // Default format with named unknownLabel must format the actual date, not fail
        val defaultFormatted = DateUtils.formatMediaDate(
            timestamp = ts,
            offset = "+02:00",
            unknownLabel = "Unbekannt"
        )
        assertEquals("15.05.2024 14:00:00", defaultFormatted)

        // Missing timestamp returns the provided localized unknownLabel
        assertEquals("Unbekannt", DateUtils.formatMediaDate(null, null, unknownLabel = "Unbekannt"))
    }

    @Test
    fun testGetLocalTimeMs_secondsConversion() {
        val seconds = 1715774400L
        val ms = DateUtils.getLocalTimeMs(seconds, null)
        assertEquals(1715774400000L, ms)
    }

    @Test
    fun testGetLocalTimeMs_withOffset() {
        val msBase = 1715774400000L
        val offset = "+02:00"
        val localMs = DateUtils.getLocalTimeMs(msBase, offset)
        // Expected base + 2 hours (2 * 3600 * 1000 = 7,200,000)
        assertEquals(msBase + 7200000L, localMs)
    }

    @Test
    fun testGetLocalTimeMs_invalidTimestampReturnsZero() {
        assertEquals(0L, DateUtils.getLocalTimeMs(null, null))
        assertEquals(0L, DateUtils.getLocalTimeMs(-100L, null))
    }

    @Test
    fun testVideoWithoutOffsetUsesDeviceLocalTime_dstAware() {
        val originalTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))

            // Winter video: VID_20261227_115835.mp4 stores mvhd creation_time 2026-12-27 10:58:43 UTC
            val winterUtcMs = 1798369123000L
            assertEquals(
                "27.12.2026 11:58:43",
                DateUtils.formatMediaDate(winterUtcMs, null, isVideo = true)
            )
            assertEquals(
                winterUtcMs + 3_600_000L,
                DateUtils.getLocalTimeMs(winterUtcMs, null, isVideo = true)
            )

            // Photo without offset stays on UTC so EXIF wall-clock timestamps aren't double-shifted
            assertEquals(
                "27.12.2026 10:58:43",
                DateUtils.formatMediaDate(winterUtcMs, null, isVideo = false)
            )
            assertEquals(
                winterUtcMs,
                DateUtils.getLocalTimeMs(winterUtcMs, null, isVideo = false)
            )

            // Summer video: 2026-07-15 10:58:43 UTC -> 12:58:43 CEST (+02:00)
            val summerUtcMs = 1784113123000L
            assertEquals(
                "15.07.2026 12:58:43",
                DateUtils.formatMediaDate(summerUtcMs, null, isVideo = true)
            )
            assertEquals(
                summerUtcMs + 7_200_000L,
                DateUtils.getLocalTimeMs(summerUtcMs, null, isVideo = true)
            )

            // Explicit offset on video is respected without double-shifting
            assertEquals(
                "27.12.2026 10:58:43",
                DateUtils.formatMediaDate(winterUtcMs, "+00:00", isVideo = true)
            )
            assertEquals(
                winterUtcMs,
                DateUtils.getLocalTimeMs(winterUtcMs, "+00:00", isVideo = true)
            )
            assertEquals(
                "27.12.2026 12:58:43",
                DateUtils.formatMediaDate(winterUtcMs, "+02:00", isVideo = true)
            )
            assertEquals(
                winterUtcMs + 7_200_000L,
                DateUtils.getLocalTimeMs(winterUtcMs, "+02:00", isVideo = true)
            )
        } finally {
            TimeZone.setDefault(originalTz)
        }
    }
}

