package com.example.data.search

import com.example.data.ApiMedia
import com.example.data.PiGalleryApi
import com.example.data.database.DateBucketEntity

/**
 * Prioritized, change-aware sync planner for "View by Date".
 *
 * Always checks periods in strict recency order:
 * 1. Current year + current month (most likely to have newly taken photos)
 * 2. Current year (remaining months / full year)
 * 3. Past years (newest to oldest)
 * 4. Optional older-year discovery when initial discovery is incomplete or forced
 */
object DateCacheSyncPlanner {

    const val ROOT_DISCOVERY_FINGERPRINT = "DISCOVERY_COMPLETE"
    const val ROOT_DISCOVERY_IN_PROGRESS_PREFIX = "DISCOVERY_IN_PROGRESS:"

    const val CURRENT_MONTH_TTL_MS: Long = 5L * 60L * 1000L                 // 5 minutes
    const val RECENT_MONTH_TTL_MS: Long = 6L * 60L * 60L * 1000L            // 6 hours (previous month)
    const val CURRENT_YEAR_TTL_MS: Long = 6L * 60L * 60L * 1000L            // 6 hours (year summary)
    const val EARLIER_CURRENT_YEAR_MONTH_TTL_MS: Long = 7L * 24L * 60L * 60L * 1000L // 7 days
    const val PREVIOUS_YEAR_TTL_MS: Long = 7L * 24L * 60L * 60L * 1000L     // 7 days
    const val OLDER_YEAR_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L       // 30 days
    const val ROOT_DISCOVERY_TTL_MS: Long = 30L * 24L * 60L * 60L * 1000L   // 30 days
    const val MAX_AUTO_PAST_YEARS_PER_SYNC: Int = 2

    sealed interface DateSyncStep {
        data class CheckCurrentMonth(val year: Int, val month: Int) : DateSyncStep
        data class CheckCurrentYear(val year: Int, val alreadyCheckedMonth: Int) : DateSyncStep
        data class CheckPastYear(val year: Int) : DateSyncStep
        data class DiscoverOlderYears(val beforeYearExclusive: Int) : DateSyncStep
    }

    fun formatDiscoveryInProgressFingerprint(beforeYearExclusive: Int): String =
        "$ROOT_DISCOVERY_IN_PROGRESS_PREFIX$beforeYearExclusive"

    fun parseDiscoveryCursor(bucket: DateBucketEntity?): Int? {
        val fp = bucket?.fingerprint ?: return null
        if (!fp.startsWith(ROOT_DISCOVERY_IN_PROGRESS_PREFIX)) return null
        return fp.removePrefix(ROOT_DISCOVERY_IN_PROGRESS_PREFIX)
            .toIntOrNull()
            ?.takeIf { it >= DateSearchQueryHelper.MIN_DISCOVERY_YEAR }
    }

    fun ttlForPeriod(year: Int, month: Int?, nowYear: Int, nowMonth: Int): Long {
        return when {
            year == nowYear && month == nowMonth -> CURRENT_MONTH_TTL_MS
            year == nowYear && month == nowMonth - 1 -> RECENT_MONTH_TTL_MS
            nowMonth == 1 && year == nowYear - 1 && month == 12 -> RECENT_MONTH_TTL_MS
            year == nowYear && month != null -> EARLIER_CURRENT_YEAR_MONTH_TTL_MS
            year == nowYear -> CURRENT_YEAR_TTL_MS
            year == nowYear - 1 -> PREVIOUS_YEAR_TTL_MS
            else -> OLDER_YEAR_TTL_MS
        }
    }

    fun isBucketFresh(
        lastSyncedAt: Long,
        nowMs: Long,
        year: Int,
        month: Int?,
        nowYear: Int,
        nowMonth: Int
    ): Boolean {
        if (lastSyncedAt <= 0L) return false
        val ageMs = (nowMs - lastSyncedAt).coerceAtLeast(0L)
        return ageMs < ttlForPeriod(year, month, nowYear, nowMonth)
    }

    /**
     * Computes a deterministic, order-independent content fingerprint for a media bucket so
     * unchanged server responses skip redundant SQLite writes and UI recompositions.
     */
    fun computeBucketFingerprint(media: List<ApiMedia>): String {
        if (media.isEmpty()) return "0:0"
        val entries = ArrayList<String>(media.size)
        for (item in media) {
            val cleanParent = PiGalleryApi.cleanServerPath(item.parentPath)
            val meta = item.metadata
            entries.add(
                "$cleanParent/${item.name}|${item.id ?: 0}|${meta?.creationDate ?: 0L}|${meta?.creationDateOffset.orEmpty()}|${meta?.fileSize ?: 0L}"
            )
        }
        entries.sort()
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        val prime = 1099511628211L
        for (entry in entries) {
            for (i in 0 until entry.length) {
                hash = hash xor entry[i].code.toLong()
                hash *= prime
            }
            hash = hash xor 0xFFL
            hash *= prime
        }
        return "${media.size}:${java.lang.Long.toUnsignedString(hash, 16)}"
    }

    /**
     * Builds the ordered list of sync steps:
     * 1. Current Year + Current Month (if stale or forced)
     * 2. Current Year (if stale or forced)
     * 3. Known Past Years descending (if stale or forced; capped on automatic startup syncs)
     * 4. Older-year discovery probe (resumes from saved cursor if interrupted, or probes when stale/forced)
     */
    fun buildPrioritizedSyncPlan(
        nowYear: Int,
        nowMonth: Int,
        nowMs: Long,
        currentMonthBucket: DateBucketEntity?,
        yearBuckets: List<DateBucketEntity>,
        rootDiscoveryBucket: DateBucketEntity?,
        forceRefresh: Boolean,
        maxAutoPastYears: Int = MAX_AUTO_PAST_YEARS_PER_SYNC
    ): List<DateSyncStep> {
        val steps = mutableListOf<DateSyncStep>()
        val yearBucketMap = yearBuckets.associateBy { it.year }

        // 1. Current Year + Current Month FIRST
        val currentMonthFresh = !forceRefresh && currentMonthBucket != null &&
            isBucketFresh(currentMonthBucket.lastSyncedAt, nowMs, nowYear, nowMonth, nowYear, nowMonth)
        if (!currentMonthFresh) {
            steps.add(DateSyncStep.CheckCurrentMonth(nowYear, nowMonth))
        }

        // 2. Current Year SECOND
        val currentYearBucket = yearBucketMap[nowYear]
        val currentYearFresh = !forceRefresh && currentYearBucket != null &&
            isBucketFresh(currentYearBucket.lastSyncedAt, nowMs, nowYear, null, nowYear, nowMonth)
        if (!currentYearFresh) {
            steps.add(DateSyncStep.CheckCurrentYear(nowYear, alreadyCheckedMonth = nowMonth))
        }

        // 3. Known Past Years THIRD (strictly newest -> oldest)
        val knownPastYears = yearBuckets
            .filter { it.year in 1 until nowYear }
            .sortedByDescending { it.year }

        var autoPastYearsScheduled = 0
        for (bucket in knownPastYears) {
            val isFresh = !forceRefresh &&
                isBucketFresh(bucket.lastSyncedAt, nowMs, bucket.year, null, nowYear, nowMonth)
            if (!isFresh) {
                if (!forceRefresh && autoPastYearsScheduled >= maxAutoPastYears) {
                    break
                }
                steps.add(DateSyncStep.CheckPastYear(bucket.year))
                autoPastYearsScheduled++
            }
        }

        // 4. Older-year discovery FOURTH (first time, resuming interrupted discovery, or periodic/forced check)
        val hasCompletedDiscovery = rootDiscoveryBucket?.fingerprint == ROOT_DISCOVERY_FINGERPRINT
        val savedDiscoveryCursor = parseDiscoveryCursor(rootDiscoveryBucket)
        val discoveryStale = !hasCompletedDiscovery ||
            forceRefresh ||
            (nowMs - (rootDiscoveryBucket?.lastSyncedAt ?: 0L)) >= ROOT_DISCOVERY_TTL_MS

        if (discoveryStale) {
            val oldestSyncedYear = knownPastYears
                .filter { it.lastSyncedAt > 0L }
                .minOfOrNull { it.year }
                ?: nowYear
            val resumeCursor = if (!forceRefresh && savedDiscoveryCursor != null) {
                minOf(savedDiscoveryCursor, oldestSyncedYear)
            } else {
                oldestSyncedYear
            }
            if (resumeCursor > DateSearchQueryHelper.MIN_DISCOVERY_YEAR) {
                steps.add(DateSyncStep.DiscoverOlderYears(beforeYearExclusive = resumeCursor))
            }
        }

        return steps
    }
}
